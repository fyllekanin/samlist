package app.samlist.ui.editor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.samlist.data.grocery.GroceryAisle
import app.samlist.data.grocery.GroceryItemFormatter
import app.samlist.data.local.GroceryHistoryItem
import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.model.ListItem
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteCollection
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.model.SavedPlace
import app.samlist.data.model.ShareDirection
import app.samlist.data.model.SyncStatus
import app.samlist.data.repository.NoteRepository
import app.samlist.data.sync.LivePeer
import app.samlist.data.sync.LivePresenceClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface ShareFeedback {
    data class SharedViaDrive(val email: String) : ShareFeedback
    data class SharedLocally(val email: String) : ShareFeedback
    data class ShareFailed(val reason: String) : ShareFeedback
    data class Removed(val email: String) : ShareFeedback
    data class RemoveFailed(val reason: String) : ShareFeedback
}

data class EditorUiState(
    val noteId: String = "",
    val isLoaded: Boolean = false,
    val title: String = "",
    val type: NoteType = NoteType.CHECKLIST,
    val color: NoteColor = NoteColor.DEFAULT,
    val category: NoteCategory = NoteCategory.NONE,
    val plainText: String = "",
    val items: List<ListItem> = emptyList(),
    val rawMarkdown: String = "",
    val isRawMode: Boolean = false,
    val isPinned: Boolean = false,
    val shareDirection: ShareDirection = ShareDirection.PERSONAL,
    val ownerName: String? = null,
    val sharedWith: List<String> = emptyList(),
    val formatWarnings: List<String> = emptyList(),
    val isCorrupted: Boolean = false,
    val syncStatus: SyncStatus = SyncStatus.LOCAL_ONLY,
    val conflictRemoteMarkdown: String? = null,
    val reminderAt: Long? = null,
    val locationAlertEnabled: Boolean = false,
    val targetPlaceId: String? = null,
    val collectionId: String? = null,
    val availableCollections: List<NoteCollection> = emptyList(),
    val savedPlaces: List<SavedPlace> = emptyList(),
    val groceryHistory: List<GroceryHistoryItem> = emptyList(),
    val groupByAisle: Boolean = true,
    val isDriveConnected: Boolean = false,
    val liveSyncActive: Boolean = false,
    val activePeers: List<LivePeer> = emptyList(),
    val remoteUpdateBannerVisible: Boolean = false,
    val remoteUpdatedBy: String? = null,
    val shareFeedback: ShareFeedback? = null
) {
    val hasConflict: Boolean
        get() = syncStatus == SyncStatus.CONFLICT && conflictRemoteMarkdown != null

    val hasAnyAlertActive: Boolean
        get() = (reminderAt != null && reminderAt > System.currentTimeMillis()) ||
            (category != NoteCategory.NONE && locationAlertEnabled)

    val isGroceryMode: Boolean
        get() = type == NoteType.CHECKLIST && category == NoteCategory.GROCERY
}

class EditorViewModel(
    private val noteId: String,
    private val repository: NoteRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        EditorUiState(
            noteId = noteId,
            isDriveConnected = repository.isDriveConnected
        )
    )
    val uiState: StateFlow<EditorUiState> = _uiState.asStateFlow()

    private var saveJob: Job? = null
    private var fastPushJob: Job? = null
    private var editingIdleJob: Job? = null
    private var liveBannerJob: Job? = null
    private var lastLocalEditAtMs: Long = 0L
    private var hasPendingChanges: Boolean = false
    private var activeDriveFileId: String? = null
    private val livePresenceClient = LivePresenceClient()

    init {
        viewModelScope.launch {
            val note = repository.getNote(noteId) ?: return@launch
            applyLoadedNote(note)
            connectLivePresenceIfEligible(note)
        }
        viewModelScope.launch {
            repository.observeSavedPlaces().collect { places ->
                _uiState.update { it.copy(savedPlaces = places) }
            }
        }
        viewModelScope.launch {
            repository.observeGroceryHistory().collect { history ->
                _uiState.update { it.copy(groceryHistory = history) }
            }
        }
        viewModelScope.launch {
            repository.observeAllCollections().collect { collections ->
                _uiState.update { it.copy(availableCollections = collections) }
            }
        }
        viewModelScope.launch {
            livePresenceClient.peers.collect { peers ->
                _uiState.update { it.copy(activePeers = peers) }
            }
        }
        viewModelScope.launch {
            livePresenceClient.remoteUpdates.collect { signal ->
                pullSingleNoteAndRefresh(updatedBy = signal.byName)
            }
        }
        startFallbackPolling()
    }

    private fun myDisplayName(): String {
        val account = repository.accountState.value
        val name = account.displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: account.email?.substringBefore("@")?.takeIf { it.isNotBlank() }
        return name ?: "Partner"
    }

    private fun connectLivePresenceIfEligible(note: Note) {
        val driveFileId = note.driveFileId?.takeIf { it.isNotBlank() }
        activeDriveFileId = driveFileId
        val isShared = note.shareDirection != ShareDirection.PERSONAL || note.sharedWith.isNotEmpty()
        if (repository.isDriveConnected && isShared && driveFileId != null) {
            livePresenceClient.connect(driveFileId, myDisplayName())
        }
    }

    private fun startFallbackPolling() {
        viewModelScope.launch {
            while (true) {
                delay(FALLBACK_POLL_INTERVAL_MS)
                val connected = repository.isDriveConnected
                val current = _uiState.value
                val isShared = current.shareDirection != ShareDirection.PERSONAL || current.sharedWith.isNotEmpty()
                _uiState.update { it.copy(liveSyncActive = connected && isShared) }
                if (!connected || !current.isLoaded || current.hasConflict) continue
                // When WebSocket is connected we get instant push pings; only poll lightly as fallback
                if (livePresenceClient.isConnected.value) continue
                pullSingleNoteAndRefresh(updatedBy = null)
            }
        }
    }

    private suspend fun pullSingleNoteAndRefresh(updatedBy: String?) {
        val current = _uiState.value
        if (!repository.isDriveConnected || !current.isLoaded || current.hasConflict) return
        if (saveJob?.isActive == true) return
        if (System.currentTimeMillis() - lastLocalEditAtMs < LIVE_SYNC_EDIT_COOLDOWN_MS) return

        val beforeRaw = current.rawMarkdown
        val beforeTitle = current.title
        val beforeStatus = current.syncStatus
        val beforeShared = current.sharedWith

        val pullResult = repository.pullSingleNote(noteId)
        if (pullResult.isFailure) return
        if (saveJob?.isActive == true) return
        if (System.currentTimeMillis() - lastLocalEditAtMs < LIVE_SYNC_EDIT_COOLDOWN_MS) return

        val latest = repository.getNote(noteId) ?: return
        connectLivePresenceIfEligible(latest)
        val contentChanged = latest.rawMarkdown != beforeRaw || latest.title != beforeTitle
        val metaChanged = latest.syncStatus != beforeStatus || latest.sharedWith != beforeShared
        if (contentChanged || metaChanged) {
            applyLoadedNote(latest)
            if (contentChanged && latest.syncStatus != SyncStatus.CONFLICT) {
                showRemoteUpdatedBanner(updatedBy)
            }
        }
    }

    private fun showRemoteUpdatedBanner(updatedBy: String?) {
        liveBannerJob?.cancel()
        _uiState.update { it.copy(remoteUpdateBannerVisible = true, remoteUpdatedBy = updatedBy) }
        liveBannerJob = viewModelScope.launch {
            delay(4_000L)
            _uiState.update { it.copy(remoteUpdateBannerVisible = false) }
        }
    }

    private fun signalLocalEditingAndFastPush() {
        val state = _uiState.value
        val isShared = state.shareDirection != ShareDirection.PERSONAL || state.sharedWith.isNotEmpty()
        if (!repository.isDriveConnected || !isShared) return

        livePresenceClient.setEditing(true)
        editingIdleJob?.cancel()
        editingIdleJob = viewModelScope.launch {
            delay(3_000L)
            livePresenceClient.setEditing(false)
        }

        fastPushJob?.cancel()
        fastPushJob = viewModelScope.launch {
            delay(650L)
            val pushResult = repository.pushSingleNote(noteId)
            if (pushResult.isSuccess) {
                if (activeDriveFileId == null) {
                    repository.getNote(noteId)?.let { connectLivePresenceIfEligible(it) }
                }
                livePresenceClient.notifyUpdated(myDisplayName())
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        livePresenceClient.close()
    }

    private fun applyLoadedNote(note: Note) {
        _uiState.update {
            it.copy(
                isLoaded = true,
                title = note.title,
                type = note.type,
                color = note.color,
                category = note.category,
                collectionId = note.collectionId,
                plainText = note.parsedContent.plainText,
                items = note.parsedContent.items,
                rawMarkdown = note.rawMarkdown,
                isPinned = note.isPinned,
                shareDirection = note.shareDirection,
                ownerName = note.ownerName,
                sharedWith = note.sharedWith,
                formatWarnings = note.parsedContent.formatWarnings,
                isCorrupted = note.parsedContent.isCorrupted,
                syncStatus = note.syncStatus,
                conflictRemoteMarkdown = note.conflictRemoteMarkdown,
                reminderAt = note.reminderAt,
                locationAlertEnabled = note.locationAlertEnabled,
                targetPlaceId = note.targetPlaceId,
                isDriveConnected = repository.isDriveConnected,
                liveSyncActive = repository.isDriveConnected &&
                    (note.shareDirection != ShareDirection.PERSONAL || note.sharedWith.isNotEmpty())
            )
        }
    }

    fun updateTitle(title: String) {
        _uiState.update { it.copy(title = title) }
        scheduleSave()
    }

    fun updateColor(color: NoteColor) {
        _uiState.update { state ->
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                plainText = state.plainText,
                items = state.items,
                color = color,
                category = state.category
            )
            state.copy(color = color, rawMarkdown = raw)
        }
        saveImmediately()
    }

    fun updateCategory(category: NoteCategory) {
        val enableLocation = category != NoteCategory.NONE
        _uiState.update { state ->
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                plainText = state.plainText,
                items = state.items,
                color = state.color,
                category = category
            )
            state.copy(
                category = category,
                locationAlertEnabled = enableLocation,
                targetPlaceId = null,
                rawMarkdown = raw
            )
        }
        viewModelScope.launch {
            repository.updateCategoryAndLocationAlert(noteId, category, enableLocation, targetPlaceId = null)
        }
    }

    fun toggleLocationAlert(enabled: Boolean) {
        val state = _uiState.value
        if (state.category == NoteCategory.NONE) return
        _uiState.update { it.copy(locationAlertEnabled = enabled) }
        viewModelScope.launch {
            repository.updateCategoryAndLocationAlert(noteId, state.category, enabled, state.targetPlaceId)
        }
    }

    fun updateTargetPlace(placeId: String?) {
        val state = _uiState.value
        if (state.category == NoteCategory.NONE) return
        _uiState.update { it.copy(targetPlaceId = placeId) }
        viewModelScope.launch {
            repository.updateCategoryAndLocationAlert(
                noteId = noteId,
                category = state.category,
                locationAlertEnabled = state.locationAlertEnabled,
                targetPlaceId = placeId
            )
        }
    }

    fun setReminder(triggerAtMs: Long) {
        _uiState.update { it.copy(reminderAt = triggerAtMs) }
        viewModelScope.launch {
            repository.updateReminder(noteId, triggerAtMs)
        }
    }

    fun clearReminder() {
        _uiState.update { it.copy(reminderAt = null) }
        viewModelScope.launch {
            repository.updateReminder(noteId, null)
        }
    }

    fun updatePlainText(text: String) {
        _uiState.update { state ->
            val raw = MarkdownNoteParser.serialize(
                type = NoteType.TEXT,
                plainText = text,
                color = state.color,
                category = state.category
            )
            state.copy(plainText = text, rawMarkdown = raw)
        }
        scheduleSave()
    }

    fun toggleGroupByAisle() {
        _uiState.update { it.copy(groupByAisle = !it.groupByAisle) }
    }

    fun addListItem(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        val currentState = _uiState.value
        val formattedText = if (currentState.isGroceryMode) {
            val parsed = GroceryItemFormatter.parseQuickInput(cleaned)
            GroceryItemFormatter.format(parsed.name, parsed.quantity, parsed.note)
        } else {
            cleaned
        }

        _uiState.update { state ->
            val updatedItems = state.items + ListItem(text = formattedText, isChecked = false)
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = updatedItems,
                color = state.color,
                category = state.category
            )
            state.copy(items = updatedItems, rawMarkdown = raw)
        }
        saveImmediately()
        if (currentState.isGroceryMode) {
            viewModelScope.launch { repository.recordGroceryItemAdded(formattedText) }
        }
    }

    fun addGroceryFromHistory(historyItem: GroceryHistoryItem) {
        val formatted = GroceryItemFormatter.format(
            name = historyItem.displayName,
            quantity = historyItem.defaultQuantity,
            note = historyItem.defaultNote
        )
        val normalizedTarget = historyItem.normalizedName
        val existingUnchecked = _uiState.value.items.any { item ->
            !item.isChecked && GroceryItemFormatter.normalizeName(item.text) == normalizedTarget
        }
        if (existingUnchecked) return

        _uiState.update { state ->
            // If it was in the checked section, uncheck and refresh it instead of duplicating
            val existingCheckedIndex = state.items.indexOfFirst { item ->
                item.isChecked && GroceryItemFormatter.normalizeName(item.text) == normalizedTarget
            }
            val updatedItems = if (existingCheckedIndex >= 0) {
                state.items.mapIndexed { idx, item ->
                    if (idx == existingCheckedIndex) item.copy(text = formatted, isChecked = false) else item
                }
            } else {
                state.items + ListItem(text = formatted, isChecked = false)
            }
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = updatedItems,
                color = state.color,
                category = state.category
            )
            state.copy(items = updatedItems, rawMarkdown = raw)
        }
        saveImmediately()
        viewModelScope.launch { repository.recordGroceryItemAdded(formatted) }
    }

    fun updateGroceryItemDetails(
        itemId: String,
        name: String,
        quantity: String?,
        note: String?,
        customAisle: GroceryAisle?,
        isFavorite: Boolean,
        recurrenceDays: Int?
    ) {
        val formatted = GroceryItemFormatter.format(name, quantity, note)
        _uiState.update { state ->
            val updatedItems = state.items.map { item ->
                if (item.id == itemId) item.copy(text = formatted) else item
            }
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = updatedItems,
                color = state.color,
                category = state.category
            )
            state.copy(items = updatedItems, rawMarkdown = raw)
        }
        saveImmediately()
        viewModelScope.launch {
            repository.updateGroceryItemPreferences(
                name = name,
                defaultQuantity = quantity,
                defaultNote = note,
                customAisle = customAisle,
                isFavorite = isFavorite,
                recurrenceDays = recurrenceDays
            )
        }
    }

    fun updateListItemText(itemId: String, newText: String) {
        _uiState.update { state ->
            val updatedItems = state.items.map { item ->
                if (item.id == itemId) item.copy(text = newText) else item
            }
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = updatedItems,
                color = state.color,
                category = state.category
            )
            state.copy(items = updatedItems, rawMarkdown = raw)
        }
        scheduleSave()
    }

    fun toggleChecklistItem(itemId: String) {
        var checkedItemText: String? = null
        val isGrocery = _uiState.value.isGroceryMode
        _uiState.update { state ->
            val updatedItems = state.items.map { item ->
                if (item.id == itemId) {
                    val nowChecked = !item.isChecked
                    if (nowChecked) checkedItemText = item.text
                    item.copy(isChecked = nowChecked)
                } else {
                    item
                }
            }
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = updatedItems,
                color = state.color,
                category = state.category
            )
            state.copy(items = updatedItems, rawMarkdown = raw)
        }
        saveImmediately()
        val bought = checkedItemText
        if (isGrocery && bought != null) {
            viewModelScope.launch { repository.recordGroceryItemChecked(bought) }
        }
    }

    fun moveItemUp(itemId: String) {
        moveItem(itemId, direction = -1)
    }

    fun moveItemDown(itemId: String) {
        moveItem(itemId, direction = +1)
    }

    private fun moveItem(itemId: String, direction: Int) {
        _uiState.update { state ->
            val list = state.items.toMutableList()
            val index = list.indexOfFirst { it.id == itemId }
            if (index < 0) return@update state
            val targetItem = list[index]

            var swapIndex = index + direction
            while (swapIndex in list.indices &&
                state.type == NoteType.CHECKLIST &&
                list[swapIndex].isChecked != targetItem.isChecked
            ) {
                swapIndex += direction
            }
            if (swapIndex !in list.indices) return@update state

            list[index] = list[swapIndex]
            list[swapIndex] = targetItem
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = list,
                color = state.color,
                category = state.category
            )
            state.copy(items = list, rawMarkdown = raw)
        }
        saveImmediately()
    }

    fun removeListItem(itemId: String) {
        _uiState.update { state ->
            val updatedItems = state.items.filterNot { it.id == itemId }
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = updatedItems,
                color = state.color,
                category = state.category
            )
            state.copy(items = updatedItems, rawMarkdown = raw)
        }
        saveImmediately()
    }

    fun clearCheckedItems() {
        _uiState.update { state ->
            val remaining = state.items.filterNot { it.isChecked }
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = remaining,
                color = state.color,
                category = state.category
            )
            state.copy(items = remaining, rawMarkdown = raw)
        }
        saveImmediately()
    }

    fun toggleRawMode() {
        val current = _uiState.value
        if (current.isRawMode) {
            val parsed = MarkdownNoteParser.parse(
                rawMarkdown = current.rawMarkdown,
                fallbackType = current.type,
                fallbackColor = current.color,
                fallbackCategory = current.category
            )
            _uiState.update {
                it.copy(
                    isRawMode = false,
                    type = parsed.type,
                    color = parsed.color,
                    category = parsed.category,
                    plainText = parsed.plainText,
                    items = parsed.items,
                    formatWarnings = parsed.formatWarnings,
                    isCorrupted = parsed.isCorrupted
                )
            }
            saveRawImmediately()
        } else {
            val latestRaw = if (current.formatWarnings.isNotEmpty() || current.isCorrupted) {
                current.rawMarkdown
            } else {
                MarkdownNoteParser.serialize(
                    type = current.type,
                    plainText = current.plainText,
                    items = current.items,
                    color = current.color,
                    category = current.category
                )
            }
            _uiState.update { it.copy(isRawMode = true, rawMarkdown = latestRaw) }
        }
    }

    fun updateRawMarkdown(raw: String) {
        _uiState.update { it.copy(rawMarkdown = raw) }
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(350)
            persistRaw()
        }
    }

    fun normalizeFormattedNote() {
        val current = _uiState.value
        val cleanMarkdown = MarkdownNoteParser.serialize(
            type = current.type,
            plainText = current.plainText,
            items = current.items,
            color = current.color,
            category = current.category
        )
        _uiState.update {
            it.copy(
                rawMarkdown = cleanMarkdown,
                formatWarnings = emptyList(),
                isCorrupted = false
            )
        }
        saveImmediately()
    }

    fun resolveConflictKeepMine() {
        viewModelScope.launch {
            repository.resolveConflictKeepMine(noteId)
            repository.getNote(noteId)?.let(::applyLoadedNote)
        }
    }

    fun resolveConflictKeepRemote() {
        viewModelScope.launch {
            repository.resolveConflictKeepRemote(noteId)
            repository.getNote(noteId)?.let(::applyLoadedNote)
        }
    }

    fun resolveConflictMergeBoth() {
        viewModelScope.launch {
            repository.resolveConflictMergeBoth(noteId)
            repository.getNote(noteId)?.let(::applyLoadedNote)
        }
    }

    fun convertToType(newType: NoteType) {
        val current = _uiState.value
        if (current.type == newType && !current.isCorrupted) return

        val (newPlainText, newItems) = when (newType) {
            NoteType.TEXT -> {
                val text = if (current.type == NoteType.TEXT) {
                    current.plainText
                } else {
                    current.items.joinToString("\n") { it.text }
                }
                text to emptyList()
            }

            NoteType.BULLET_LIST -> {
                val items = if (current.type == NoteType.TEXT) {
                    current.plainText.lines()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .map { ListItem(text = it) }
                } else {
                    current.items.map { it.copy(isChecked = false) }
                }
                "" to items
            }

            NoteType.CHECKLIST -> {
                val items = if (current.type == NoteType.TEXT) {
                    current.plainText.lines()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .map { ListItem(text = it, isChecked = false) }
                } else {
                    current.items
                }
                "" to items
            }
        }

        val serialized = MarkdownNoteParser.serialize(
            type = newType,
            plainText = newPlainText,
            items = newItems,
            color = current.color,
            category = current.category
        )
        _uiState.update {
            it.copy(
                type = newType,
                plainText = newPlainText,
                items = newItems,
                rawMarkdown = serialized,
                formatWarnings = emptyList(),
                isCorrupted = false,
                isRawMode = false
            )
        }
        saveImmediately()
    }

    fun moveToCollection(targetCollectionId: String?) {
        _uiState.update { it.copy(collectionId = targetCollectionId) }
        viewModelScope.launch {
            repository.moveNoteToCollection(noteId, targetCollectionId)
        }
    }

    fun togglePin() {
        _uiState.update { it.copy(isPinned = !it.isPinned) }
        viewModelScope.launch {
            repository.togglePin(noteId)
        }
    }

    fun addCollaborator(email: String) {
        val clean = email.trim().lowercase()
        if (clean.isBlank() || !clean.contains("@")) return
        viewModelScope.launch {
            val result = repository.addCollaborator(noteId, clean)
            val refreshed = repository.getNote(noteId)
            val feedback = result.fold(
                onSuccess = {
                    if (repository.isDriveConnected) ShareFeedback.SharedViaDrive(clean)
                    else ShareFeedback.SharedLocally(clean)
                },
                onFailure = { err -> ShareFeedback.ShareFailed(err.message.orEmpty()) }
            )
            _uiState.update {
                it.copy(
                    shareDirection = refreshed?.shareDirection ?: it.shareDirection,
                    sharedWith = refreshed?.sharedWith ?: it.sharedWith,
                    shareFeedback = feedback
                )
            }
        }
    }

    fun removeCollaborator(email: String) {
        viewModelScope.launch {
            val result = repository.removeCollaborator(noteId, email)
            val refreshed = repository.getNote(noteId)
            val feedback = result.fold(
                onSuccess = { ShareFeedback.Removed(email) },
                onFailure = { err -> ShareFeedback.RemoveFailed(err.message.orEmpty()) }
            )
            _uiState.update {
                it.copy(
                    shareDirection = refreshed?.shareDirection ?: it.shareDirection,
                    sharedWith = refreshed?.sharedWith ?: it.sharedWith,
                    shareFeedback = feedback
                )
            }
        }
    }

    fun clearShareFeedback() {
        _uiState.update { it.copy(shareFeedback = null) }
    }

    fun deleteNote(onDeleted: () -> Unit) {
        saveJob?.cancel()
        viewModelScope.launch {
            repository.deleteNote(noteId)
            onDeleted()
        }
    }

    fun flushSave() {
        saveJob?.cancel()
        val state = _uiState.value
        if (!hasPendingChanges || !state.isLoaded || state.isCorrupted) return
        hasPendingChanges = false
        viewModelScope.launch {
            if (state.isRawMode) {
                persistRaw()
            } else {
                persistStructured()
            }
        }
    }

    private fun scheduleSave() {
        lastLocalEditAtMs = System.currentTimeMillis()
        hasPendingChanges = true
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(300)
            persistStructured()
        }
    }

    private fun saveImmediately() {
        lastLocalEditAtMs = System.currentTimeMillis()
        hasPendingChanges = true
        saveJob?.cancel()
        viewModelScope.launch {
            persistStructured()
        }
    }

    private fun saveRawImmediately() {
        lastLocalEditAtMs = System.currentTimeMillis()
        hasPendingChanges = true
        saveJob?.cancel()
        viewModelScope.launch {
            persistRaw()
        }
    }

    private suspend fun persistStructured() {
        val state = _uiState.value
        if (!state.isLoaded || state.isCorrupted) return
        hasPendingChanges = false
        repository.saveStructuredNote(
            noteId = noteId,
            title = state.title,
            type = state.type,
            color = state.color,
            category = state.category,
            plainText = state.plainText,
            items = state.items
        )
        signalLocalEditingAndFastPush()
    }

    private suspend fun persistRaw() {
        val state = _uiState.value
        if (!state.isLoaded) return
        hasPendingChanges = false
        repository.saveRawMarkdown(
            noteId = noteId,
            title = state.title,
            rawMarkdown = state.rawMarkdown
        )
        signalLocalEditingAndFastPush()
    }

    companion object {
        private const val FALLBACK_POLL_INTERVAL_MS = 12_000L
        private const val LIVE_SYNC_EDIT_COOLDOWN_MS = 1_800L
    }

    class Factory(
        private val noteId: String,
        private val repository: NoteRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return EditorViewModel(noteId, repository) as T
        }
    }
}
