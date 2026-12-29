package app.samlist.ui.editor

import app.samlist.data.remote.ShareLinkClient
import app.samlist.data.repository.CollectionLinkManager
import app.samlist.data.repository.MoveQuestion
import app.samlist.data.remote.ShareRoomWatcher
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.samlist.data.grocery.GroceryAisle
import app.samlist.data.grocery.GroceryItemFormatter
import app.samlist.data.local.GroceryHistoryItem
import app.samlist.data.markdown.ListInputParser
import app.samlist.data.markdown.ListGroups
import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.markdown.RowIds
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
import app.samlist.data.sync.CheckMark
import app.samlist.data.sync.IncomingLiveOp
import app.samlist.data.sync.LiveListOps
import app.samlist.data.sync.LiveOp
import app.samlist.data.sync.LiveOpItem
import app.samlist.data.sync.LivePeer
import app.samlist.data.sync.LivePresenceClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch

sealed interface ShareFeedback {
    data class SharedViaDrive(val email: String) : ShareFeedback
    data class SharedLocally(val email: String) : ShareFeedback
    data class ShareFailed(val reason: String) : ShareFeedback
    data class Removed(val email: String) : ShareFeedback
    data class RemoveFailed(val reason: String) : ShareFeedback
}

sealed interface EditorFeedback {
    data class AlreadyOnList(val itemText: String) : EditorFeedback
    data class UncheckedReadded(val itemText: String) : EditorFeedback
    data class AddedMultiple(val count: Int) : EditorFeedback
    data class ItemRemoved(val count: Int, val isClearedChecked: Boolean, val isGroup: Boolean = false) : EditorFeedback
    data class SentToList(val count: Int, val targetTitle: String) : EditorFeedback
    data object SortedAlphabetically : EditorFeedback
    data object NudgeSent : EditorFeedback
    data class ArchiveToggled(val isArchived: Boolean) : EditorFeedback
}

sealed interface LiveActivityWhisper {
    data class Added(val byName: String, val itemText: String) : LiveActivityWhisper
    data class Checked(val byName: String, val itemText: String) : LiveActivityWhisper
    data class Unchecked(val byName: String, val itemText: String) : LiveActivityWhisper
    data class Deleted(val byName: String, val itemText: String) : LiveActivityWhisper
    data class Updated(val byName: String) : LiveActivityWhisper
    data class AtStoreNudge(val byName: String) : LiveActivityWhisper
}

data class LiveRowConflict(
    val byName: String,
    val itemIndex: Int?,
    val myText: String,
    val remoteText: String,
    val isPlainText: Boolean = false
)

data class EditorUiState(
    val noteId: String = "",
    val isLoaded: Boolean = false,
    /** A shared list was just opened and what others changed is still being fetched */
    val isCatchingUp: Boolean = false,
    val title: String = "",
    val type: NoteType = NoteType.CHECKLIST,
    val color: NoteColor = NoteColor.DEFAULT,
    val category: NoteCategory = NoteCategory.NONE,
    val plainText: String = "",
    val items: List<ListItem> = emptyList(),
    val rawMarkdown: String = "",
    val isRawMode: Boolean = false,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val canEdit: Boolean = true,
    /** Opened through someone else's share link (`slink_` list, never stored in your own cloud). */
    val isJoinedShareLink: Boolean = false,
    /** The owner stopped sharing this joined list. */
    val shareLinkRevoked: Boolean = false,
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
    val otherNotes: List<Note> = emptyList(),
    val savedPlaces: List<SavedPlace> = emptyList(),
    val groceryHistory: List<GroceryHistoryItem> = emptyList(),
    val groupByAisle: Boolean = true,
    val isDriveConnected: Boolean = false,
    val liveSyncActive: Boolean = false,
    val activePeers: List<LivePeer> = emptyList(),
    val peerDrafts: Map<String, String> = emptyMap(),
    /** Who ticked what off in a list shared by link (`RowIds.keys` -> who) */
    val checkedBy: Map<String, CheckMark> = emptyMap(),
    val myCheckMark: CheckMark = CheckMark(),
    /** New items go to this group; null = last in the list */
    val addToGroupId: String? = null,
    val liveRowConflict: LiveRowConflict? = null,
    val liveWhisper: LiveActivityWhisper? = null,
    val remoteUpdateBannerVisible: Boolean = false,
    val remoteUpdatedBy: String? = null,
    val shareFeedback: ShareFeedback? = null,
    val editorFeedback: EditorFeedback? = null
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
    val noteId: String,
    private val repository: NoteRepository,
    livePresenceClientFactory: () -> LivePresenceClient = { LivePresenceClient() }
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
    private var liveWhisperJob: Job? = null
    private var throttledEditOpJob: Job? = null
    private var throttledDraftOpJob: Job? = null
    private var throttledTitleOpJob: Job? = null
    private var throttledTextOpJob: Job? = null
    private var lastLocalEditAtMs: Long = 0L
    private var hasPendingChanges: Boolean = false
    private var activeDriveFileId: String? = null
    private var focusedItemIndex: Int? = null
    private var focusedPlainText: Boolean = false
    /** With where in the list they were */
    private var lastRemovedItems: List<IndexedValue<ListItem>> = emptyList()
    private val livePresenceClient = livePresenceClientFactory()
    private var shareWatcher: ShareRoomWatcher? = null
    /** Others who have the list open through its link */
    private val linkPeers = MutableStateFlow<List<LivePeer>>(emptyList())
    private var shareRefreshJob: Job? = null
    private var shareWatcherJob: Job? = null

    init {
        viewModelScope.launch {
            val note = repository.getNote(noteId) ?: return@launch
            applyLoadedNote(note)
            connectLivePresenceIfEligible(note)
            connectShareWatcherIfEligible()
        }
        viewModelScope.launch {
            repository.shareLinksChanged.collect {
                if (repository.shareLinkRoomId(noteId) == null) {
                    closeShareWatcher()
                } else {
                    connectShareWatcherIfEligible()
                }
            }
        }
        viewModelScope.launch {
            repository.shareContentChanged.collect { changedId ->
                if (changedId == noteId) scheduleShareRefresh()
            }
        }
        viewModelScope.launch {
            repository.observeCheckedBy(noteId).collect { marks ->
                _uiState.update { it.copy(checkedBy = marks, myCheckMark = repository.myCheckMark()) }
            }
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
            repository.observeAllNotes().collect { notes ->
                val targets = notes
                    .filter { it.id != noteId && !it.isArchived }
                    .sortedWith(
                        compareByDescending<Note> { it.category == NoteCategory.GROCERY }
                            .thenByDescending { it.isPinned }
                            .thenByDescending { it.updatedAt }
                    )
                _uiState.update { it.copy(otherNotes = targets) }
            }
        }
        viewModelScope.launch {
            combine(livePresenceClient.peers, linkPeers, ::everyoneWatching).collect { peers ->
                val activeNames = peers.map { it.name }.toSet()
                _uiState.update { state ->
                    state.copy(
                        activePeers = peers,
                        peerDrafts = state.peerDrafts.filterKeys { it in activeNames }
                    )
                }
            }
        }
        viewModelScope.launch {
            livePresenceClient.remoteUpdates.collect { signal ->
                pullSingleNoteAndRefresh(updatedBy = signal.byName.takeIf { it.isNotBlank() })
            }
        }
        viewModelScope.launch {
            livePresenceClient.incomingOps.collect { incoming ->
                applyIncomingLiveOp(incoming)
            }
        }
        viewModelScope.launch {
            repository.collectionLinks?.takenOut?.collect { gone ->
                if (gone.noteId != noteId) return@collect
                if (gone.nextNoteId == noteId) {
                    // Still here, only in another place
                    val collectionId = repository.getNote(noteId)?.collectionId
                    _uiState.update { it.copy(collectionId = collectionId) }
                    return@collect
                }
                isDeleted = true
                hasPendingChanges = false
                saveJob?.cancel()
                _listGone.value = gone
            }
        }
        viewModelScope.launch {
            repository.observeExists(noteId).collectLatest { exists ->
                if (exists || isDeleted) return@collectLatest
                // It may be put back at once. Somebody else's list has often only got a new link or left a collection,
                // which is told above once every collection is looked at
                delay(if (ShareLinkClient.isJoinedNoteId(noteId)) 10_000L else 1_500L)
                if (isDeleted || !_uiState.value.isLoaded) return@collectLatest
                isDeleted = true
                hasPendingChanges = false
                saveJob?.cancel()
                _deletedElsewhere.value = true
            }
        }
        startFallbackPolling()
    }

    /** Deleted on another device while open here: what is written now would go nowhere */
    private val _deletedElsewhere = MutableStateFlow(false)
    val deletedElsewhere: StateFlow<Boolean> = _deletedElsewhere.asStateFlow()

    suspend fun deleteQuestion() = repository.deleteQuestion(noteId)

    /** The open list left its shared collection: show where it went, or say that it was taken out */
    private val _listGone = MutableStateFlow<CollectionLinkManager.TakenOut?>(null)
    val listGone: StateFlow<CollectionLinkManager.TakenOut?> = _listGone.asStateFlow()

    suspend fun canMove(): Boolean = repository.canMove(noteId)

    fun onItemFocusChanged(itemIndex: Int, focused: Boolean) {
        if (focused) {
            focusedItemIndex = itemIndex
            focusedPlainText = false
        } else {
            // Avoid clearing focus if another row already claimed focus before this blur fired
            if (focusedItemIndex != itemIndex) return
            focusedItemIndex = null
        }
        shareWatcher?.setEditing(focusedItemIndex != null)
        val state = _uiState.value
        val isShared = state.shareDirection != ShareDirection.PERSONAL || state.sharedWith.isNotEmpty()
        if (!repository.isDriveConnected || !isShared) return
        livePresenceClient.setPresence(
            editing = focusedItemIndex != null,
            focusIndex = focusedItemIndex,
            focusLine = null
        )
    }

    fun onPlainTextCursorLineChanged(lineNumber: Int?) {
        focusedPlainText = lineNumber != null
        if (lineNumber != null) focusedItemIndex = null
        shareWatcher?.setEditing(lineNumber != null)
        val state = _uiState.value
        val isShared = state.shareDirection != ShareDirection.PERSONAL || state.sharedWith.isNotEmpty()
        if (!repository.isDriveConnected || !isShared) return
        livePresenceClient.setPresence(
            editing = lineNumber != null,
            focusIndex = null,
            focusLine = lineNumber
        )
    }

    fun onDraftItemActivity(draftText: String, focused: Boolean) {
        if (focused) {
            focusedItemIndex = null
            focusedPlainText = false
        }
        shareWatcher?.setEditing(focused || draftText.isNotBlank())
        val state = _uiState.value
        val isShared = state.shareDirection != ShareDirection.PERSONAL || state.sharedWith.isNotEmpty()
        if (!repository.isDriveConnected || !isShared) return

        livePresenceClient.setPresence(
            editing = focused || draftText.isNotBlank(),
            focusIndex = null,
            focusLine = null
        )

        throttledDraftOpJob?.cancel()
        val trimmed = draftText.trim()
        if (trimmed.isEmpty()) {
            emitLiveOpIfShared(LiveOp(op = "draft", text = ""))
        } else {
            throttledDraftOpJob = viewModelScope.launch {
                delay(140L)
                emitLiveOpIfShared(LiveOp(op = "draft", text = trimmed))
            }
        }
    }

    fun resolveLiveConflictKeepMine() {
        val conflict = _uiState.value.liveRowConflict ?: return
        _uiState.update { it.copy(liveRowConflict = null) }
        if (conflict.isPlainText) {
            emitLiveOpIfShared(LiveOp(op = "text", text = _uiState.value.plainText))
        } else if (conflict.itemIndex != null && conflict.itemIndex in _uiState.value.items.indices) {
            emitLiveOpIfShared(
                LiveOp(op = "edit", index = conflict.itemIndex, was = conflict.remoteText, text = _uiState.value.items[conflict.itemIndex].text)
            )
        }
        saveImmediately()
    }

    fun resolveLiveConflictUseRemote() {
        val conflict = _uiState.value.liveRowConflict ?: return
        _uiState.update { state ->
            if (conflict.isPlainText) {
                val raw = MarkdownNoteParser.serialize(
                    type = NoteType.TEXT,
                    plainText = conflict.remoteText,
                    color = state.color,
                    category = state.category,
                    isArchived = state.isArchived,
                    isPinned = state.isPinned
                )
                state.copy(plainText = conflict.remoteText, rawMarkdown = raw, liveRowConflict = null)
            } else {
                val idx = conflict.itemIndex
                if (idx == null || idx !in state.items.indices) {
                    state.copy(liveRowConflict = null)
                } else {
                    val updatedItems = state.items.mapIndexed { i, item ->
                        if (i == idx) item.copy(text = conflict.remoteText) else item
                    }
                    val raw = MarkdownNoteParser.serialize(
                        type = state.type,
                        items = updatedItems,
                        color = state.color,
                        category = state.category,
                        isArchived = state.isArchived,
                        isPinned = state.isPinned
                    )
                    state.copy(items = updatedItems, rawMarkdown = raw, liveRowConflict = null)
                }
            }
        }
        saveImmediately()
    }

    fun resolveLiveConflictKeepBoth() {
        val conflict = _uiState.value.liveRowConflict ?: return
        if (conflict.isPlainText) {
            val merged = buildString {
                append(_uiState.value.plainText.trimEnd())
                if (isNotEmpty()) append("\n\n")
                append(conflict.remoteText.trimStart())
            }
            _uiState.update { state ->
                val raw = MarkdownNoteParser.serialize(
                    type = NoteType.TEXT,
                    plainText = merged,
                    color = state.color,
                    category = state.category,
                    isArchived = state.isArchived,
                    isPinned = state.isPinned
                )
                state.copy(plainText = merged, rawMarkdown = raw, liveRowConflict = null)
            }
            emitLiveOpIfShared(LiveOp(op = "text", text = merged))
            saveImmediately()
        } else {
            val remoteClean = conflict.remoteText.trim()
            _uiState.update { state ->
                val updatedItems = if (remoteClean.isNotEmpty()) {
                    state.items + ListItem(text = remoteClean, isChecked = false)
                } else {
                    state.items
                }
                val raw = MarkdownNoteParser.serialize(
                    type = state.type,
                    items = updatedItems,
                    color = state.color,
                    category = state.category,
                    isArchived = state.isArchived,
                    isPinned = state.isPinned
                )
                state.copy(items = updatedItems, rawMarkdown = raw, liveRowConflict = null)
            }
            if (remoteClean.isNotEmpty()) {
                emitLiveOpIfShared(LiveOp(op = "add", text = remoteClean, checked = false))
            }
            if (conflict.itemIndex != null && conflict.itemIndex in _uiState.value.items.indices) {
                emitLiveOpIfShared(
                    LiveOp(op = "edit", index = conflict.itemIndex, was = conflict.remoteText, text = _uiState.value.items[conflict.itemIndex].text)
                )
            }
            saveImmediately()
        }
    }

    private var catchUpJob: Job? = null

    private fun applyIncomingLiveOp(incoming: IncomingLiveOp) {
        val currentState = _uiState.value
        if (currentState.isRawMode || currentState.hasConflict || currentState.isCorrupted) return
        if (incoming.isReplay) {
            // Missed while disconnected: the list may have moved on since, so fetch it instead of playing old messages on top
            catchUpJob?.cancel()
            catchUpJob = viewModelScope.launch {
                delay(200L)
                pullSingleNoteAndRefresh(updatedBy = null)
            }
            return
        }
        val op = incoming.op
        var changed = false
        var whisper: LiveActivityWhisper? = null
        val editedRecently = System.currentTimeMillis() - lastLocalEditAtMs < SAME_ROW_CONFLICT_WINDOW_MS
        _uiState.update { state ->
            when (op.op) {
                "nudge" -> {
                    if (op.kind == "at_store") {
                        whisper = LiveActivityWhisper.AtStoreNudge(incoming.byName)
                    }
                    state
                }
                "meta" -> {
                    val nextColor = op.color?.let { NoteColor.fromKey(it) } ?: state.color
                    val nextCategory = op.category?.let { NoteCategory.fromKey(it) } ?: state.category
                    val nextType = op.noteType?.let { NoteType.fromMarkdownTag(it) } ?: state.type
                    if (nextColor == state.color && nextCategory == state.category && nextType == state.type) {
                        return@update state
                    }
                    changed = true
                    whisper = LiveActivityWhisper.Updated(incoming.byName)
                    val raw = MarkdownNoteParser.serialize(
                        type = nextType,
                        plainText = state.plainText,
                        items = state.items,
                        color = nextColor,
                        category = nextCategory,
                        isArchived = state.isArchived,
                        isPinned = state.isPinned
                    )
                    state.copy(type = nextType, color = nextColor, category = nextCategory, rawMarkdown = raw)
                }
                "replace_items" -> {
                    val updatedItems = LiveListOps.apply(state.items, op) ?: return@update state
                    changed = true
                    whisper = LiveActivityWhisper.Updated(incoming.byName)
                    val raw = MarkdownNoteParser.serialize(
                        type = state.type,
                        items = updatedItems,
                        color = state.color,
                        category = state.category,
                        isArchived = state.isArchived,
                        isPinned = state.isPinned
                    )
                    state.copy(items = updatedItems, rawMarkdown = raw)
                }
                "title" -> {
                    val nextTitle = op.title ?: return@update state
                    if (nextTitle == state.title) return@update state
                    changed = true
                    state.copy(title = nextTitle)
                }
                "text" -> {
                    val nextText = op.text ?: return@update state
                    if (nextText == state.plainText) return@update state
                    if (focusedPlainText && editedRecently) {
                        return@update state.copy(
                            liveRowConflict = LiveRowConflict(
                                byName = incoming.byName,
                                itemIndex = null,
                                myText = state.plainText,
                                remoteText = nextText,
                                isPlainText = true
                            )
                        )
                    }
                    changed = true
                    val raw = MarkdownNoteParser.serialize(
                        type = NoteType.TEXT,
                        plainText = nextText,
                        color = state.color,
                        category = state.category,
                        isArchived = state.isArchived,
                        isPinned = state.isPinned
                    )
                    state.copy(plainText = nextText, rawMarkdown = raw)
                }
                "toggle", "delete", "reorder" -> {
                    val updatedItems = LiveListOps.apply(state.items, op) ?: return@update state
                    changed = true
                    val label = op.text.orEmpty()
                    whisper = when {
                        op.op == "delete" -> LiveActivityWhisper.Deleted(incoming.byName, label)
                        op.op == "reorder" -> null
                        op.checked == true -> LiveActivityWhisper.Checked(incoming.byName, label)
                        else -> LiveActivityWhisper.Unchecked(incoming.byName, label)
                    }
                    val raw = MarkdownNoteParser.serialize(
                        type = state.type,
                        items = updatedItems,
                        color = state.color,
                        category = state.category,
                        isArchived = state.isArchived,
                        isPinned = state.isPinned
                    )
                    state.copy(items = updatedItems, rawMarkdown = raw)
                }
                "edit" -> {
                    val newText = op.text ?: return@update state
                    // Both typing in the same row: ask, whatever it said before
                    val row = LiveListOps.target(state.items, op.index, op.was)
                    val mine = focusedItemIndex
                    val myText = mine?.let { state.items.getOrNull(it) }?.text
                    if (editedRecently && myText != null && myText != newText && (row == mine || (row < 0 && op.index == mine))) {
                        return@update state.copy(
                            liveRowConflict = LiveRowConflict(
                                byName = incoming.byName,
                                itemIndex = mine,
                                myText = myText,
                                remoteText = newText,
                                isPlainText = false
                            )
                        )
                    }
                    val updatedItems = LiveListOps.apply(state.items, op) ?: return@update state
                    changed = true
                    val raw = MarkdownNoteParser.serialize(
                        type = state.type,
                        items = updatedItems,
                        color = state.color,
                        category = state.category,
                        isArchived = state.isArchived,
                        isPinned = state.isPinned
                    )
                    state.copy(items = updatedItems, rawMarkdown = raw)
                }
                "draft" -> {
                    val draftText = op.text?.trim().orEmpty()
                    val nextDrafts = state.peerDrafts.toMutableMap()
                    if (draftText.isEmpty()) {
                        nextDrafts.remove(incoming.byName)
                    } else {
                        nextDrafts[incoming.byName] = draftText
                    }
                    state.copy(peerDrafts = nextDrafts)
                }
                "add" -> {
                    val drafts = state.peerDrafts - incoming.byName
                    val updatedItems = LiveListOps.apply(state.items, op) ?: return@update state.copy(peerDrafts = drafts)
                    changed = true
                    whisper = LiveActivityWhisper.Added(incoming.byName, op.text.orEmpty().trim())
                    val raw = MarkdownNoteParser.serialize(
                        type = state.type,
                        items = updatedItems,
                        color = state.color,
                        category = state.category,
                        isArchived = state.isArchived,
                        isPinned = state.isPinned
                    )
                    state.copy(items = updatedItems, rawMarkdown = raw, peerDrafts = drafts)
                }
                "clear_checked" -> {
                    val remaining = state.items.filterNot { it.isChecked }
                    if (remaining.size == state.items.size) return@update state
                    changed = true
                    whisper = LiveActivityWhisper.Updated(incoming.byName)
                    val raw = MarkdownNoteParser.serialize(
                        type = state.type,
                        items = remaining,
                        color = state.color,
                        category = state.category,
                        isArchived = state.isArchived,
                        isPinned = state.isPinned
                    )
                    state.copy(items = remaining, rawMarkdown = raw)
                }
                "uncheck_all" -> {
                    if (state.items.none { it.isChecked }) return@update state
                    changed = true
                    whisper = LiveActivityWhisper.Updated(incoming.byName)
                    val unchecked = state.items.map { it.copy(isChecked = false) }
                    val raw = MarkdownNoteParser.serialize(
                        type = state.type,
                        items = unchecked,
                        color = state.color,
                        category = state.category,
                        isArchived = state.isArchived,
                        isPinned = state.isPinned
                    )
                    state.copy(items = unchecked, rawMarkdown = raw)
                }
                else -> state
            }
        }
        if (changed) {
            val latestState = _uiState.value
            viewModelScope.launch {
                repository.applyRemoteLiveSnapshot(
                    noteId = noteId,
                    title = latestState.title,
                    type = latestState.type,
                    color = latestState.color,
                    category = latestState.category,
                    rawMarkdown = latestState.rawMarkdown
                )
            }
        }
        val activeWhisper = whisper
        if (activeWhisper != null) {
            showLiveWhisper(activeWhisper)
        } else if (changed) {
            showRemoteUpdatedBanner(incoming.byName)
        }
    }

    private fun showLiveWhisper(whisper: LiveActivityWhisper) {
        liveWhisperJob?.cancel()
        _uiState.update { it.copy(liveWhisper = whisper) }
        val durationMs = if (whisper is LiveActivityWhisper.AtStoreNudge) 10_000L else 3_800L
        liveWhisperJob = viewModelScope.launch {
            delay(durationMs)
            _uiState.update { it.copy(liveWhisper = null) }
        }
    }

    fun dismissLiveWhisper() {
        liveWhisperJob?.cancel()
        _uiState.update { it.copy(liveWhisper = null) }
    }

    private fun emitLiveOpIfShared(op: LiveOp) {
        sendWaitingEdit()
        val state = _uiState.value
        if (!state.canEdit) return
        val isShared = state.shareDirection != ShareDirection.PERSONAL || state.sharedWith.isNotEmpty()
        if (repository.isDriveConnected && isShared && livePresenceClient.isConnected.value) {
            livePresenceClient.sendOp(op)
        }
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

    /** Universal share links: live `snapshot_updated` pushes while this list is open. */
    private fun connectShareWatcherIfEligible() {
        val roomId = repository.shareLinkRoomId(noteId) ?: return
        val watcher = shareWatcher ?: repository.createShareRoomWatcher()?.also { created ->
            shareWatcher = created
            shareWatcherJob = viewModelScope.launch {
                launch { created.events.collect { syncShareLinkNow() } }
                launch { created.peers.collect { linkPeers.value = it } }
                // Fallback when the socket is down (offline, server restart): poll lightly
                while (true) {
                    delay(SHARE_POLL_INTERVAL_MS)
                    if (!created.isConnected.value) syncShareLinkNow()
                }
            }
        } ?: return
        watcher.watch(roomId, myDisplayName())
        // Catch up on anything missed while the list was closed; shown only when it takes a moment
        viewModelScope.launch {
            val sign = launch {
                delay(300L)
                _uiState.update { it.copy(isCatchingUp = true) }
            }
            try {
                syncShareLinkNow()
            } finally {
                sign.cancel()
                _uiState.update { it.copy(isCatchingUp = false) }
            }
        }
    }

    private suspend fun syncShareLinkNow() {
        if (repository.shareLinkRoomId(noteId) == null) {
            // Revoked / left: stop watching, reload to reflect view-only state
            repository.getNote(noteId)?.let(::applyLoadedNote)
            closeShareWatcher()
            return
        }
        repository.syncShareNote(noteId)
    }

    private fun closeShareWatcher() {
        shareWatcher?.close()
        shareWatcher = null
        shareWatcherJob?.cancel()
        shareWatcherJob = null
        linkPeers.value = emptyList()
    }

    /** Reload after share sync changed the list, but never under the user's fingers. */
    private fun scheduleShareRefresh() {
        shareRefreshJob?.cancel()
        shareRefreshJob = viewModelScope.launch {
            while (saveJob?.isActive == true ||
                System.currentTimeMillis() - lastLocalEditAtMs < LIVE_SYNC_EDIT_COOLDOWN_MS
            ) {
                delay(400L)
            }
            val latest = repository.getNote(noteId) ?: return@launch
            val current = _uiState.value
            if (latest.rawMarkdown == current.rawMarkdown && latest.title == current.title) repository.shownInEditor(latest)
            val latestCanEdit = latest.canEdit && !repository.isJoinedShareLinkRevoked(noteId)
            if (latest.rawMarkdown != current.rawMarkdown || latest.title != current.title ||
                latestCanEdit != current.canEdit || current.shareLinkRevoked != repository.isJoinedShareLinkRevoked(noteId)
            ) {
                applyLoadedNote(latest)
                showRemoteUpdatedBanner(null)
            }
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
            delay(1_400L)
            val pushResult = repository.pushSingleNote(noteId)
            if (pushResult.isSuccess) {
                if (activeDriveFileId == null) {
                    repository.getNote(noteId)?.let { connectLivePresenceIfEligible(it) }
                }
                livePresenceClient.notifyUpdated(myDisplayName())
            }
        }
    }

    /** What is typed in the add field but not added yet */
    var heldDraft: String = ""
    private var isDeleted = false

    override fun onCleared() {
        // Leaving the list (not on rotation) with something still typed adds it, instead of losing it
        val state = _uiState.value
        val isList = state.type == NoteType.CHECKLIST || state.type == NoteType.BULLET_LIST
        if (heldDraft.isNotBlank() && isList && state.isLoaded && !isDeleted && !state.isRawMode && !state.isCorrupted) {
            addListItem(heldDraft)
        }
        flushSave()
        livePresenceClient.close()
        closeShareWatcher()
    }

    private fun applyLoadedNote(note: Note) {
        repository.shownInEditor(note)
        _uiState.update {
            it.copy(
                isLoaded = true,
                title = note.title,
                type = note.type,
                color = note.color,
                category = note.category,
                collectionId = note.collectionId,
                plainText = note.parsedContent.plainText,
                items = RowIds.keep(it.items, note.parsedContent.items),
                rawMarkdown = note.rawMarkdown,
                isPinned = note.isPinned,
                isArchived = note.isArchived,
                // A stopped share link always means read-only, even if a save raced the stop and kept the flag
                canEdit = note.canEdit && !repository.isJoinedShareLinkRevoked(note.id),
                isJoinedShareLink = repository.isJoinedShareLink(note.id),
                shareLinkRevoked = repository.isJoinedShareLinkRevoked(note.id),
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
        if (!_uiState.value.canEdit) return
        _uiState.update { it.copy(title = title) }
        scheduleSave()
        throttledTitleOpJob?.cancel()
        throttledTitleOpJob = viewModelScope.launch {
            delay(200L)
            emitLiveOpIfShared(LiveOp(op = "title", title = title))
        }
    }

    fun updateColor(color: NoteColor) {
        if (!_uiState.value.canEdit) return
        _uiState.update { state ->
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                plainText = state.plainText,
                items = state.items,
                color = color,
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(color = color, rawMarkdown = raw)
        }
        emitLiveOpIfShared(LiveOp(op = "meta", color = color.key))
        saveImmediately()
    }

    fun updateCategory(category: NoteCategory) {
        if (!_uiState.value.canEdit) return
        val enableLocation = category != NoteCategory.NONE
        _uiState.update { state ->
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                plainText = state.plainText,
                items = state.items,
                color = state.color,
                category = category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(
                category = category,
                locationAlertEnabled = enableLocation,
                targetPlaceId = null,
                rawMarkdown = raw
            )
        }
        emitLiveOpIfShared(LiveOp(op = "meta", category = category.key))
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
        if (!_uiState.value.canEdit) return
        _uiState.update { state ->
            val raw = MarkdownNoteParser.serialize(
                type = NoteType.TEXT,
                plainText = text,
                color = state.color,
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(plainText = text, rawMarkdown = raw)
        }
        scheduleSave()
        throttledTextOpJob?.cancel()
        throttledTextOpJob = viewModelScope.launch {
            delay(300L)
            emitLiveOpIfShared(LiveOp(op = "text", text = text))
        }
    }

    fun toggleGroupByAisle() {
        _uiState.update { it.copy(groupByAisle = !it.groupByAisle) }
    }

    fun clearEditorFeedback() {
        _uiState.update { it.copy(editorFeedback = null) }
    }

    fun undoLastItemsRemoval() {
        val toRestore = lastRemovedItems
        if (toRestore.isEmpty()) return
        lastRemovedItems = emptyList()
        var restored: List<ListItem> = emptyList()
        _uiState.update { state ->
            // Merge restored items into current items rather than clobbering concurrent partner edits
            val existingNorm = state.items.map { it.text.trim().lowercase() }.toSet()
            val merged = state.items.toMutableList()
            val hasGroups = state.items.any { ListGroups.groupName(it.text) != null } // the same thing can be in two groups
            val existingIds = state.items.map { it.id }.toSet()
            toRestore.filter { it.value.id !in existingIds && (hasGroups || it.value.text.trim().lowercase() !in existingNorm) }
                .forEach { (index, item) -> merged.add(index.coerceAtMost(merged.size), item) }
            restored = merged
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = merged,
                color = state.color,
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(items = merged, rawMarkdown = raw, editorFeedback = null)
        }
        // The whole list, so everyone gets them back in the same place
        emitLiveOpIfShared(LiveOp(op = "replace_items", items = restored.map { LiveOpItem(it.text, it.isChecked) }))
        saveImmediately()
    }

    fun sortItemsAlphabetically() {
        if (!_uiState.value.canEdit) return
        var sortedList: List<ListItem>? = null
        _uiState.update { state ->
            if (state.type == NoteType.TEXT || state.items.size < 2) return@update state
            val combined = ListGroups.sortInGroups(state.items, compareBy(String.CASE_INSENSITIVE_ORDER) { it.text.trim() })
            sortedList = combined
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = combined,
                color = state.color,
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(
                items = combined,
                rawMarkdown = raw,
                groupByAisle = false,
                editorFeedback = EditorFeedback.SortedAlphabetically
            )
        }
        sortedList?.let { list ->
            emitLiveOpIfShared(
                LiveOp(
                    op = "replace_items",
                    items = list.map { LiveOpItem(text = it.text, checked = it.isChecked) }
                )
            )
            saveImmediately()
        }
    }

    fun sendAtStoreNudge(): Boolean {
        val state = _uiState.value
        val hasLivePeers = state.canEdit && livePresenceClient.peers.value.isNotEmpty() && livePresenceClient.isConnected.value
        if (hasLivePeers) {
            emitLiveOpIfShared(LiveOp(op = "nudge", kind = "at_store"))
            _uiState.update { it.copy(editorFeedback = EditorFeedback.NudgeSent) }
            return true
        }
        return false
    }

    fun sendItemsToNote(targetNoteId: String, targetTitle: String) {
        val state = _uiState.value
        val lines = when (state.type) {
            NoteType.CHECKLIST -> ListGroups.withoutGroups(state.items).filterNot { it.isChecked }.map { it.text }
            NoteType.BULLET_LIST -> ListGroups.withoutGroups(state.items).map { it.text }
            NoteType.TEXT -> ListInputParser.splitPastedItems(state.plainText)
        }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return
        viewModelScope.launch {
            repository.appendItemsToNote(targetNoteId, lines)
            _uiState.update {
                it.copy(editorFeedback = EditorFeedback.SentToList(lines.size, targetTitle))
            }
        }
    }

    fun toggleArchive(onArchived: () -> Unit = {}) {
        if (!_uiState.value.canEdit) return
        viewModelScope.launch {
            flushSaveSuspend()
            val archived = repository.toggleArchive(noteId)
            _uiState.update {
                it.copy(
                    isArchived = archived,
                    isPinned = if (archived) false else it.isPinned,
                    editorFeedback = EditorFeedback.ArchiveToggled(archived)
                )
            }
            if (archived) onArchived()
        }
    }

    fun formatShareableText(): String {
        val state = _uiState.value
        return ListInputParser.formatShareableText(
            title = state.title,
            type = state.type,
            plainText = state.plainText,
            items = state.items
        )
    }

    fun duplicateNote(copySuffix: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            flushSaveSuspend()
            val copy = repository.duplicateNote(noteId, copySuffix)
            if (copy != null) {
                onCreated(copy.id)
            }
        }
    }

    /** Whether something is waiting on the list already, so adding it again would do nothing */
    fun onListCheck(): (String) -> Boolean {
        val state = _uiState.value
        if (state.type != NoteType.CHECKLIST) return { false }
        val key: (String) -> String =
            if (state.isGroceryMode) GroceryItemFormatter::normalizeName else { it -> it.trim().lowercase() }
        val waiting = state.items.filterNot { it.isChecked }.map { key(it.text) }.toSet()
        return { text -> key(formatNew(text, state.isGroceryMode)) in waiting }
    }

    private fun formatNew(line: String, isGrocery: Boolean): String {
        if (!isGrocery) return line
        val parsed = GroceryItemFormatter.parseQuickInput(line)
        return GroceryItemFormatter.format(parsed.name, parsed.quantity, parsed.note)
    }

    fun addListItem(text: String) = addListItems(ListInputParser.splitPastedItems(text))

    fun addListItems(lines: List<String>) {
        if (!_uiState.value.canEdit) return
        if (lines.isEmpty()) return
        val currentState = _uiState.value
        val isChecklist = currentState.type == NoteType.CHECKLIST

        val formattedLines = lines.map { formatNew(it, currentState.isGroceryMode) }

        val addedForHistory = mutableListOf<String>()
        val opsToEmit = mutableListOf<LiveOp>()
        var feedback: EditorFeedback? = null
        var addedCount = 0
        var mutated = false

        val normKey: (String) -> String = { itemText ->
            if (currentState.isGroceryMode) {
                GroceryItemFormatter.normalizeName(itemText)
            } else {
                itemText.trim().lowercase()
            }
        }

        _uiState.update { state ->
            val working = state.items.toMutableList()
            val inGroup = if (state.isGroceryMode) null else ListGroups.idsInGroupAddedTo(working, state.addToGroupId)?.toMutableSet()
            var isInserted = false
            for (formatted in formattedLines) {
                if (isChecklist) {
                    val normTarget = normKey(formatted)
                    val activeDup = working.any {
                        !it.isChecked && (inGroup == null || it.id in inGroup) && normKey(it.text) == normTarget
                    }
                    if (activeDup) {
                        if (formattedLines.size == 1) {
                            feedback = EditorFeedback.AlreadyOnList(formatted)
                        }
                        continue
                    }
                    val checkedIdx = working.indexOfFirst {
                        it.isChecked && (inGroup == null || it.id in inGroup) && normKey(it.text) == normTarget
                    }
                    if (checkedIdx >= 0) {
                        val oldText = working[checkedIdx].text
                        working[checkedIdx] = working[checkedIdx].copy(text = formatted, isChecked = false)
                        opsToEmit += LiveOp(op = "toggle", index = checkedIdx, text = oldText, checked = false)
                        if (oldText != formatted) {
                            opsToEmit += LiveOp(op = "edit", index = checkedIdx, was = oldText, text = formatted)
                        }
                        if (formattedLines.size == 1) {
                            feedback = EditorFeedback.UncheckedReadded(formatted)
                        }
                        addedForHistory += formatted
                        addedCount++
                        mutated = true
                        continue
                    }
                }
                val item = ListItem(text = formatted, isChecked = false)
                val at = ListGroups.addPosition(working, state.addToGroupId)
                if (at < working.size) isInserted = true else opsToEmit += LiveOp(op = "add", text = formatted, checked = false)
                working.add(at, item)
                inGroup?.add(item.id)
                addedForHistory += formatted
                addedCount++
                mutated = true
            }

            if (isInserted) opsToEmit += LiveOp(op = "replace_items", items = working.map { LiveOpItem(it.text, it.isChecked) })
            if (formattedLines.size > 1 && addedCount > 0) {
                feedback = EditorFeedback.AddedMultiple(addedCount)
            }

            if (!mutated) {
                state.copy(editorFeedback = feedback ?: state.editorFeedback)
            } else {
                val raw = MarkdownNoteParser.serialize(
                    type = state.type,
                    items = working,
                    color = state.color,
                    category = state.category,
                    isArchived = state.isArchived,
                    isPinned = state.isPinned
                )
                state.copy(items = working, rawMarkdown = raw, editorFeedback = feedback)
            }
        }

        if (mutated) {
            opsToEmit.forEach { emitLiveOpIfShared(it) }
            saveImmediately()
            if (currentState.isGroceryMode) {
                viewModelScope.launch {
                    addedForHistory.forEach { repository.recordGroceryItemAdded(it) }
                }
            }
        }
    }

    fun addGroceryFromHistory(historyItem: GroceryHistoryItem) {
        if (!_uiState.value.canEdit) return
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

        var uncheckedIndex = -1
        var oldCheckedText: String? = null
        _uiState.update { state ->
            // If it was in the checked section, uncheck and refresh it instead of duplicating
            val existingCheckedIndex = state.items.indexOfFirst { item ->
                item.isChecked && GroceryItemFormatter.normalizeName(item.text) == normalizedTarget
            }
            uncheckedIndex = existingCheckedIndex
            oldCheckedText = state.items.getOrNull(existingCheckedIndex)?.text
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
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(items = updatedItems, rawMarkdown = raw)
        }
        if (uncheckedIndex >= 0) {
            emitLiveOpIfShared(
                LiveOp(op = "toggle", index = uncheckedIndex, text = oldCheckedText, checked = false)
            )
            if (oldCheckedText != formatted) {
                emitLiveOpIfShared(LiveOp(op = "edit", index = uncheckedIndex, was = oldCheckedText, text = formatted))
            }
        } else {
            emitLiveOpIfShared(LiveOp(op = "add", text = formatted, checked = false))
        }
        saveImmediately()
        viewModelScope.launch { repository.recordGroceryItemAdded(formatted) }
    }

    /** Empty = no amount */
    fun setItemAmount(itemId: String, amount: String) =
        replaceItemText(itemId) { GroceryItemFormatter.withAmount(it, amount, isGrocery = _uiState.value.isGroceryMode) }

    private fun replaceItemText(itemId: String, change: (String) -> String) {
        if (!_uiState.value.canEdit) return
        var updatedIdx = -1
        var was: String? = null
        var text: String? = null
        _uiState.update { state ->
            updatedIdx = state.items.indexOfFirst { it.id == itemId }
            was = state.items.getOrNull(updatedIdx)?.text
            val updatedItems = state.items.map { item ->
                if (item.id == itemId) item.copy(text = change(item.text)) else item
            }
            text = updatedItems.getOrNull(updatedIdx)?.text
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = updatedItems,
                color = state.color,
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(items = updatedItems, rawMarkdown = raw)
        }
        if (updatedIdx >= 0) {
            emitLiveOpIfShared(LiveOp(op = "edit", index = updatedIdx, was = was, text = text))
        }
        saveImmediately()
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
        if (!_uiState.value.canEdit) return
        replaceItemText(itemId) { GroceryItemFormatter.format(name, quantity, note) }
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

    /** An edit being typed (item id, message): sent when it pauses, or before anything else so messages arrive in order */
    private var waitingEdit: Pair<String, LiveOp>? = null

    fun updateListItemText(itemId: String, newText: String) {
        if (!_uiState.value.canEdit) return
        var editedIndex = -1
        var before: String? = null
        _uiState.update { state ->
            editedIndex = state.items.indexOfFirst { it.id == itemId }
            before = state.items.getOrNull(editedIndex)?.text
            val updatedItems = state.items.map { item ->
                if (item.id == itemId) item.copy(text = newText) else item
            }
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = updatedItems,
                color = state.color,
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(items = updatedItems, rawMarkdown = raw)
        }
        scheduleSave()
        if (editedIndex >= 0) {
            val idx = editedIndex
            val waiting = waitingEdit
            // What the others have: the text last sent, not the one a letter ago
            val was = if (waiting?.first == itemId) waiting.second.was else before
            if (waiting != null && waiting.first != itemId) sendWaitingEdit()
            throttledEditOpJob?.cancel()
            waitingEdit = itemId to LiveOp(op = "edit", index = idx, was = was, text = newText)
            throttledEditOpJob = viewModelScope.launch {
                delay(160L)
                sendWaitingEdit()
            }
        }
    }

    private fun sendWaitingEdit() {
        val op = waitingEdit?.second ?: return
        waitingEdit = null
        emitLiveOpIfShared(op)
    }

    fun toggleChecklistItem(itemId: String) {
        if (!_uiState.value.canEdit) return
        var checkedItemText: String? = null
        var toggledIndex = -1
        var toggledText: String? = null
        var toggledChecked = false
        val isGrocery = _uiState.value.isGroceryMode
        _uiState.update { state ->
            val updatedItems = state.items.mapIndexed { idx, item ->
                if (item.id == itemId) {
                    val nowChecked = !item.isChecked
                    toggledIndex = idx
                    toggledText = item.text
                    toggledChecked = nowChecked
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
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(items = updatedItems, rawMarkdown = raw)
        }
        if (toggledIndex >= 0) {
            emitLiveOpIfShared(
                LiveOp(op = "toggle", index = toggledIndex, text = toggledText, checked = toggledChecked)
            )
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

    /** The group new items go to; null = last in the list */
    fun addToGroup(groupId: String?) = _uiState.update { it.copy(addToGroupId = groupId) }

    fun addGroup(name: String) {
        if (name.isBlank()) return
        val text = ListGroups.groupText(name)
        // What is added next goes last, so into this group
        changeItems { items -> items + ListItem(text = text) }
        addToGroup(null)
        emitLiveOpIfShared(LiveOp(op = "add", text = text, checked = false))
        saveImmediately()
    }

    fun renameGroup(groupId: String, name: String) {
        if (name.isNotBlank()) replaceItemText(groupId) { ListGroups.groupText(name) }
    }

    /** Dragged to a new place: right before another item, or last. A group takes what is in it along. */
    fun moveBefore(itemId: String, beforeId: String?) {
        val before = _uiState.value.items
        val from = before.indexOfFirst { it.id == itemId }
        if (from < 0) return
        val after = changeItems { ListGroups.moveBefore(it, itemId, beforeId) }
        if (after.map { it.id } == before.map { it.id }) return
        if (ListGroups.groupName(before[from].text) != null) {
            emitLiveOpIfShared(LiveOp(op = "replace_items", items = after.map { LiveOpItem(it.text, it.isChecked) }))
        } else {
            emitLiveOpIfShared(LiveOp(op = "reorder", from = from, to = after.indexOfFirst { it.id == itemId }, text = before[from].text))
        }
        saveImmediately()
    }

    private fun changeItems(change: (List<ListItem>) -> List<ListItem>): List<ListItem> {
        if (!_uiState.value.canEdit) return _uiState.value.items
        return _uiState.updateAndGet { state ->
            val items = change(state.items)
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = items,
                color = state.color,
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(items = items, rawMarkdown = raw)
        }.items
    }

    private fun moveItem(itemId: String, direction: Int) {
        if (!_uiState.value.canEdit) return
        val groups = _uiState.value.items.filter { ListGroups.groupName(it.text) != null }
        val groupAt = groups.indexOfFirst { it.id == itemId }
        if (groupAt >= 0) {
            // Past the group above or below; the first one goes above what is in no group
            if (direction > 0 && groupAt == groups.lastIndex) return
            val beforeId = if (direction < 0 && groupAt == 0) _uiState.value.items.first().id
            else groups.getOrNull(if (direction < 0) groupAt - 1 else groupAt + 2)?.id
            return moveBefore(itemId, beforeId)
        }
        var movedFrom = -1
        var movedTo = -1
        var movedText = ""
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

            movedFrom = index
            movedTo = swapIndex
            movedText = targetItem.text
            val moved = list.removeAt(index)
            list.add(swapIndex, moved)
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = list,
                color = state.color,
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(items = list, rawMarkdown = raw)
        }
        if (movedFrom >= 0 && movedTo >= 0) {
            emitLiveOpIfShared(LiveOp(op = "reorder", from = movedFrom, to = movedTo, text = movedText))
            saveImmediately()
        }
    }

    fun removeListItem(itemId: String) {
        if (!_uiState.value.canEdit) return
        var removedIndex = -1
        var removedItem: ListItem? = null
        _uiState.update { state ->
            removedIndex = state.items.indexOfFirst { it.id == itemId }
            removedItem = state.items.getOrNull(removedIndex)
            val updatedItems = state.items.filterNot { it.id == itemId }
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = updatedItems,
                color = state.color,
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(
                items = updatedItems,
                rawMarkdown = raw,
                editorFeedback = EditorFeedback.ItemRemoved(
                    count = 1,
                    isClearedChecked = false,
                    isGroup = removedItem?.let { ListGroups.groupName(it.text) } != null
                )
            )
        }
        removedItem?.let { item ->
            lastRemovedItems = listOf(IndexedValue(removedIndex, item))
            if (removedIndex >= 0) {
                emitLiveOpIfShared(LiveOp(op = "delete", index = removedIndex, text = item.text))
            }
        }
        saveImmediately()
    }

    fun clearCheckedItems() {
        if (!_uiState.value.canEdit) return
        var cleared: List<IndexedValue<ListItem>> = emptyList()
        _uiState.update { state ->
            val checkedItems = state.items.filter { it.isChecked }
            if (checkedItems.isEmpty()) return@update state
            cleared = state.items.withIndex().filter { it.value.isChecked }
            val remaining = state.items.filterNot { it.isChecked }
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = remaining,
                color = state.color,
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(
                items = remaining,
                rawMarkdown = raw,
                editorFeedback = EditorFeedback.ItemRemoved(count = checkedItems.size, isClearedChecked = true)
            )
        }
        if (cleared.isNotEmpty()) {
            lastRemovedItems = cleared
            emitLiveOpIfShared(LiveOp(op = "clear_checked"))
            saveImmediately()
        }
    }

    fun uncheckAllItems() {
        if (!_uiState.value.canEdit) return
        _uiState.update { state ->
            val unchecked = state.items.map { it.copy(isChecked = false) }
            val raw = MarkdownNoteParser.serialize(
                type = state.type,
                items = unchecked,
                color = state.color,
                category = state.category,
                isArchived = state.isArchived,
                isPinned = state.isPinned
            )
            state.copy(items = unchecked, rawMarkdown = raw)
        }
        emitLiveOpIfShared(LiveOp(op = "uncheck_all"))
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
                    isArchived = parsed.isArchived,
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
                    category = current.category,
                    isArchived = current.isArchived,
                    isPinned = current.isPinned
                )
            }
            _uiState.update { it.copy(isRawMode = true, rawMarkdown = latestRaw) }
        }
    }

    fun updateRawMarkdown(raw: String) {
        if (!_uiState.value.canEdit) return
        lastLocalEditAtMs = System.currentTimeMillis()
        hasPendingChanges = true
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
            category = current.category,
            isArchived = current.isArchived,
            isPinned = current.isPinned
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
            category = current.category,
            isArchived = current.isArchived,
            isPinned = current.isPinned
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
        emitLiveOpIfShared(LiveOp(op = "meta", noteType = newType.markdownTag))
        if (newType == NoteType.TEXT) {
            emitLiveOpIfShared(LiveOp(op = "text", text = newPlainText))
        } else {
            emitLiveOpIfShared(
                LiveOp(
                    op = "replace_items",
                    items = newItems.map { LiveOpItem(text = it.text, checked = it.isChecked) }
                )
            )
        }
        saveImmediately()
    }

    /** A move that changes who can see the list, waiting for the person's OK */
    private val _moveQuestion = MutableStateFlow<MoveQuestion?>(null)
    val moveQuestion: StateFlow<MoveQuestion?> = _moveQuestion.asStateFlow()

    /** Collections the list can go to (and the one it is in) */
    fun canMoveTo(collection: NoteCollection): Boolean {
        val link = repository.collectionLinks?.linkFor(collection.id, collection.driveFolderId)
        val stopped = (link as? CollectionLinkManager.Link.Joined)?.record?.revoked == true
        return collection.id == _uiState.value.collectionId || (collection.canEdit && !stopped)
    }

    /** Moves right away when nobody's access changes ([onMoved] gets where it was, for undo), else asks first */
    fun requestMove(targetCollectionId: String?, onMoved: (previous: String?) -> Unit) {
        val previous = _uiState.value.collectionId
        if (previous == targetCollectionId) return
        viewModelScope.launch {
            val question = repository.moveQuestion(listOf(noteId), targetCollectionId)
            if (question.noteIds.isEmpty()) return@launch
            if (question.plan.confirm) {
                _moveQuestion.value = question
            } else {
                move(targetCollectionId, stopLinks = false)
                onMoved(previous)
            }
        }
    }

    fun answerMove(stopLinks: Boolean?, onMoved: () -> Unit = {}) {
        val question = _moveQuestion.value ?: return
        _moveQuestion.value = null
        if (stopLinks == null) return
        viewModelScope.launch {
            move(question.targetId, stopLinks)
            onMoved()
        }
    }

    private suspend fun move(targetCollectionId: String?, stopLinks: Boolean) {
        if (hasPendingChanges) {
            saveJob?.cancel()
            if (_uiState.value.isRawMode) persistRaw() else persistStructured()
        }
        repository.moveNotes(listOf(noteId), targetCollectionId, stopLinks)
        _uiState.update { it.copy(collectionId = targetCollectionId) }
    }

    fun togglePin() {
        _uiState.update { it.copy(isPinned = !it.isPinned) }
        viewModelScope.launch {
            repository.togglePin(noteId)
        }
    }

    fun addCollaborator(email: String, role: String = "writer") {
        val clean = email.trim().lowercase()
        if (clean.isBlank() || !clean.contains("@")) return
        viewModelScope.launch {
            val result = repository.addCollaborator(noteId, clean, role)
            val refreshed = repository.getNote(noteId)
            val feedback = result.fold(
                onSuccess = {
                    if (repository.isDriveConnected) ShareFeedback.SharedViaDrive(clean)
                    else ShareFeedback.SharedLocally(clean)
                },
                onFailure = { err -> ShareFeedback.ShareFailed(err.message.orEmpty()) }
            )
            _uiState.update {
                val nextShared = refreshed?.sharedWith ?: it.sharedWith
                val nextDir = refreshed?.shareDirection ?: it.shareDirection
                it.copy(
                    shareDirection = nextDir,
                    sharedWith = nextShared,
                    liveSyncActive = repository.isDriveConnected &&
                        (nextDir != ShareDirection.PERSONAL || nextShared.isNotEmpty()),
                    shareFeedback = feedback
                )
            }
            if (refreshed != null && refreshed.shareDirection == ShareDirection.PERSONAL && refreshed.sharedWith.isEmpty()) {
                activeDriveFileId = null
                livePresenceClient.disconnect()
            } else {
                refreshed?.let { connectLivePresenceIfEligible(it) }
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
                val nextShared = refreshed?.sharedWith ?: it.sharedWith
                val nextDir = refreshed?.shareDirection ?: it.shareDirection
                it.copy(
                    shareDirection = nextDir,
                    sharedWith = nextShared,
                    liveSyncActive = repository.isDriveConnected &&
                        (nextDir != ShareDirection.PERSONAL || nextShared.isNotEmpty()),
                    shareFeedback = feedback
                )
            }
            if (refreshed != null && refreshed.shareDirection == ShareDirection.PERSONAL && refreshed.sharedWith.isEmpty()) {
                activeDriveFileId = null
                livePresenceClient.disconnect()
            } else {
                refreshed?.let { connectLivePresenceIfEligible(it) }
            }
        }
    }

    fun clearShareFeedback() {
        _uiState.update { it.copy(shareFeedback = null) }
    }

    fun deleteNote(onDeleted: () -> Unit) {
        isDeleted = true
        saveJob?.cancel()
        viewModelScope.launch {
            repository.deleteNote(noteId)
            onDeleted()
        }
    }

    fun flushSave() {
        saveJob?.cancel()
        val state = _uiState.value
        if (!hasPendingChanges || !state.isLoaded) return
        if (!state.isRawMode && state.isCorrupted) return
        hasPendingChanges = false
        // Run on repository's app-scoped IO dispatcher so ViewModel.onCleared() never cancels an exit save
        repository.launchNonCancellable {
            if (state.isRawMode) {
                repository.saveRawMarkdown(
                    noteId = noteId,
                    title = state.title,
                    rawMarkdown = state.rawMarkdown
                )
            } else if (state.canEdit) {
                repository.saveStructuredNote(
                    noteId = noteId,
                    title = state.title,
                    type = state.type,
                    color = state.color,
                    category = state.category,
                    plainText = state.plainText,
                    items = state.items,
                    isArchived = state.isArchived,
                    fromEditor = true
                )
            }
        }
    }

    private suspend fun flushSaveSuspend() {
        saveJob?.cancel()
        val state = _uiState.value
        if (!hasPendingChanges || !state.isLoaded) return
        if (!state.isRawMode && state.isCorrupted) return
        hasPendingChanges = false
        if (state.isRawMode) {
            persistRaw()
        } else if (state.canEdit) {
            persistStructured()
        }
    }

    private fun scheduleSave() {
        if (!_uiState.value.canEdit) return
        lastLocalEditAtMs = System.currentTimeMillis()
        hasPendingChanges = true
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(300)
            persistStructured()
        }
    }

    private fun saveImmediately() {
        if (!_uiState.value.canEdit) return
        lastLocalEditAtMs = System.currentTimeMillis()
        hasPendingChanges = true
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            persistStructured()
        }
    }

    private fun saveRawImmediately() {
        if (!_uiState.value.canEdit) return
        lastLocalEditAtMs = System.currentTimeMillis()
        hasPendingChanges = true
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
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
            items = state.items,
            isArchived = state.isArchived,
            fromEditor = true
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
        private const val SHARE_POLL_INTERVAL_MS = 15_000L
        private const val SAME_ROW_CONFLICT_WINDOW_MS = 3_500L
    }

    class Factory(
        private val noteId: String,
        private val repository: NoteRepository,
        private val livePresenceClientFactory: () -> LivePresenceClient = { LivePresenceClient() }
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return EditorViewModel(noteId, repository, livePresenceClientFactory) as T
        }
    }
}

/** One device can be in both rooms (the link's and the cloud file's), under different ids */
internal fun everyoneWatching(byFile: List<LivePeer>, byLink: List<LivePeer>): List<LivePeer> {
    val names = byLink.map { it.name }.toSet()
    return byLink + byFile.filter { it.name !in names }
}

/** What the apps and the relay call people who are not signed in: shown as "Someone" in the person's language */
internal val NAMELESS_PEERS = setOf("Guest", "Partner", "Someone", "Owner")
