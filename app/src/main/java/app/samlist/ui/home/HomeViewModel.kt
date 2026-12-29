package app.samlist.ui.home

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.samlist.ui.editor.AddManyInbox
import app.samlist.R
import app.samlist.data.markdown.ListInputParser
import app.samlist.data.model.DriveAccountState
import app.samlist.data.markdown.MarkdownNoteParser
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteCollection
import app.samlist.data.model.NoteType
import app.samlist.data.model.ShareDirection
import app.samlist.data.repository.CollectionLinkManager
import app.samlist.data.repository.NoteRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class HomeTab(@StringRes val labelRes: Int) {
    SHARED(R.string.tab_shared),
    PERSONAL(R.string.tab_personal),
    ALL(R.string.tab_all)
}

enum class HomeSection { PINNED, COLLECTIONS, LISTS }

sealed interface HomeEntry {
    val section: HomeSection get() = when {
        isPinned -> HomeSection.PINNED
        this is CollectionEntry -> HomeSection.COLLECTIONS
        else -> HomeSection.LISTS
    }
    val stableKey: String
    val isPinned: Boolean
    val isSharedWithMe: Boolean
    val sortTimestamp: Long

    data class CollectionEntry(
        val collection: NoteCollection,
        val childNotes: List<Note>
    ) : HomeEntry {
        override val stableKey: String = "col_${collection.id}"
        override val isPinned: Boolean = collection.isPinned
        override val isSharedWithMe: Boolean = collection.shareDirection == ShareDirection.SHARED_WITH_ME
        override val sortTimestamp: Long = maxOf(
            collection.updatedAt,
            childNotes.maxOfOrNull { it.updatedAt } ?: 0L
        )
    }

    data class NoteEntry(
        val note: Note,
        /** Set in search results for a list that lives in a collection, so it is shown where it is */
        val collectionTitle: String? = null
    ) : HomeEntry {
        override val stableKey: String = "note_${note.id}"
        override val isPinned: Boolean = note.isPinned
        override val isSharedWithMe: Boolean = note.shareDirection == ShareDirection.SHARED_WITH_ME
        override val sortTimestamp: Long = note.updatedAt
    }
}

data class HomeUiState(
    val selectedTab: HomeTab = HomeTab.ALL,
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val entries: List<HomeEntry> = emptyList(),
    val archivedNotes: List<Note> = emptyList(),
    val totalCount: Int = 0,
    val sharedCount: Int = 0,
    val personalCount: Int = 0,
    val allNotes: List<Note> = emptyList(),
    val quickTargetNote: Note? = null,
    val driveAccount: DriveAccountState = DriveAccountState()
)

private data class HomeFilterState(
    val tab: HomeTab,
    val query: String,
    val isSearchActive: Boolean
)

class HomeViewModel(
    private val repository: NoteRepository
) : ViewModel() {

    private val selectedTab = MutableStateFlow(HomeTab.ALL)
    private val searchQuery = MutableStateFlow("")
    private val isSearchActive = MutableStateFlow(false)

    private val filterFlow = combine(selectedTab, searchQuery, isSearchActive) { tab, q, searching ->
        HomeFilterState(tab, q, searching)
    }

    val uiState: StateFlow<HomeUiState> = combine(
        repository.observeAllNotes(),
        repository.observeAllCollections(),
        repository.accountState,
        filterFlow
    ) { allNotes, allCollections, driveAccount, filter ->
        val activeNotes = allNotes.filterNot { it.isArchived }
        val archivedNotes = allNotes
            .filter { it.isArchived }
            .sortedByDescending { it.updatedAt }

        val notesByCollection = activeNotes
            .filter { it.collectionId != null }
            .groupBy { it.collectionId!! }

        val validCollectionIds = allCollections.map { it.id }.toSet()
        // Standalone notes (plus any note whose parent collection isn't loaded yet)
        val standaloneNotes = activeNotes.filter { it.collectionId == null || it.collectionId !in validCollectionIds }

        val collectionEntries = allCollections.map { col ->
            HomeEntry.CollectionEntry(
                collection = col,
                childNotes = notesByCollection[col.id].orEmpty()
            )
        }
        val standaloneEntries = standaloneNotes.map { HomeEntry.NoteEntry(it) }
        val allEntries: List<HomeEntry> = collectionEntries + standaloneEntries

        val sharedEntries = allEntries.filter { entry ->
            when (entry) {
                is HomeEntry.CollectionEntry -> entry.collection.isShared || entry.childNotes.any { it.isShared }
                is HomeEntry.NoteEntry -> entry.note.isShared
            }
        }
        val personalEntries = allEntries.filter { entry ->
            when (entry) {
                is HomeEntry.CollectionEntry -> !entry.collection.isShared
                is HomeEntry.NoteEntry -> !entry.note.isShared
            }
        }

        // Prevent getting trapped on an empty Shared tab when the last shared item is removed/unshared
        val effectiveTab = if (filter.tab == HomeTab.SHARED && sharedEntries.isEmpty()) {
            HomeTab.ALL
        } else {
            filter.tab
        }

        val tabEntries = when (effectiveTab) {
            HomeTab.SHARED -> sharedEntries.sortedWith(
                compareBy<HomeEntry> { it.section }
                    .thenBy { !it.isSharedWithMe }
                    .thenByDescending { it.sortTimestamp }
            )
            HomeTab.PERSONAL -> personalEntries.sortedWith(
                compareBy<HomeEntry> { it.section }
                    .thenByDescending { it.sortTimestamp }
            )
            HomeTab.ALL -> allEntries.sortedWith(
                compareBy<HomeEntry> { it.section }
                    .thenByDescending { it.sortTimestamp }
            )
        }

        val q = filter.query.trim()
        val visibleEntries = if (q.isEmpty()) {
            tabEntries
        } else {
            // A collection is a result when its own name (or people) match; lists inside it that match are shown
            // themselves, labelled with the collection, so one tap opens them
            val matchingActive = tabEntries.flatMap { entry ->
                when (entry) {
                    is HomeEntry.NoteEntry -> if (matchesNote(entry.note, q)) listOf(entry) else emptyList()
                    is HomeEntry.CollectionEntry -> {
                        val collectionMatches = entry.collection.title.contains(q, ignoreCase = true) ||
                            (entry.collection.ownerName?.contains(q, ignoreCase = true) == true) ||
                            entry.collection.sharedWith.any { it.contains(q, ignoreCase = true) }
                        val matchingChildren = entry.childNotes
                            .filter { matchesNote(it, q) }
                            .sortedWith(compareByDescending<Note> { it.isPinned }.thenByDescending { it.updatedAt })
                            .map { HomeEntry.NoteEntry(it, collectionTitle = entry.collection.title) }
                        (if (collectionMatches) listOf(entry) else emptyList()) + matchingChildren
                    }
                }
            }
            val matchingArchived = archivedNotes
                .filter { note ->
                    val matchesTab = when (filter.tab) {
                        HomeTab.SHARED -> note.isShared
                        HomeTab.PERSONAL -> !note.isShared
                        HomeTab.ALL -> true
                    }
                    matchesTab && matchesNote(note, q)
                }
                .map { HomeEntry.NoteEntry(it) }
            matchingActive + matchingArchived
        }

        val sortedActiveNotes = activeNotes.sortedWith(
            compareByDescending<Note> { it.isPinned }.thenByDescending { it.updatedAt }
        )
        val editableChecklists = sortedActiveNotes.filter { it.type == NoteType.CHECKLIST && it.canEdit }
        val quickTarget = editableChecklists.firstOrNull { it.category == NoteCategory.GROCERY && it.isPinned }
            ?: editableChecklists.firstOrNull { it.category == NoteCategory.GROCERY }
            ?: editableChecklists.firstOrNull()

        HomeUiState(
            selectedTab = effectiveTab,
            searchQuery = filter.query,
            isSearchActive = filter.isSearchActive,
            entries = visibleEntries,
            archivedNotes = archivedNotes,
            totalCount = allEntries.size,
            sharedCount = sharedEntries.size,
            personalCount = personalEntries.size,
            allNotes = sortedActiveNotes,
            quickTargetNote = quickTarget,
            driveAccount = driveAccount
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState()
    )

    private fun matchesNote(note: Note, query: String): Boolean {
        return note.title.contains(query, ignoreCase = true) ||
            MarkdownNoteParser.withoutHeader(note.rawMarkdown).contains(query, ignoreCase = true) ||
            (note.ownerName?.contains(query, ignoreCase = true) == true) ||
            note.sharedWith.any { it.contains(query, ignoreCase = true) }
    }

    val justArchived = repository.justArchived
    fun archivedMessageShown() = repository.archivedMessageShown()
    fun undoArchive(archived: NoteRepository.JustArchived, onOpen: (String) -> Unit = {}) {
        viewModelScope.launch {
            repository.undoArchive(archived)
            onOpen(archived.noteId)
        }
    }

    fun selectTab(tab: HomeTab) {
        selectedTab.value = tab
    }

    fun setSearchActive(active: Boolean) {
        isSearchActive.value = active
        if (!active) searchQuery.value = ""
    }

    fun updateSearchQuery(query: String) {
        searchQuery.value = query
    }

    fun syncNow(onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                repository.syncNow()
            } finally {
                onComplete()
            }
        }
    }

    fun createNote(type: NoteType, onCreated: (String) -> Unit, category: NoteCategory = NoteCategory.NONE) {
        viewModelScope.launch {
            val note = repository.createNote(type = type, category = category)
            onCreated(note.id)
        }
    }

    fun quickAddToNote(
        noteId: String,
        rawText: String,
        onResult: (NoteRepository.AppendItemsResult) -> Unit
    ) {
        val lines = ListInputParser.splitPastedItems(rawText)
        val toAdd = if (lines.isNotEmpty()) lines else listOf(rawText.trim()).filter { it.isNotEmpty() }
        if (toAdd.isEmpty()) return
        viewModelScope.launch {
            val result = repository.appendItemsToNote(noteId, toAdd)
            onResult(result)
        }
    }

    fun appendSharedTextToNote(noteId: String, rawText: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            // Several lines into a list: let them tick what to add
            val type = repository.getNote(noteId)?.type
            if (type != null && type != NoteType.TEXT && rawText.trim().contains('\n')) {
                AddManyInbox.put(noteId, rawText)
                onDone(noteId)
                return@launch
            }
            val lines = ListInputParser.splitPastedItems(rawText)
            repository.appendItemsToNote(noteId, if (lines.isNotEmpty()) lines else listOf(rawText.trim()))
            onDone(noteId)
        }
    }

    fun createNoteFromSharedText(
        type: NoteType,
        subject: String?,
        rawText: String,
        onCreated: (String) -> Unit
    ) {
        viewModelScope.launch {
            val title = subject?.trim().orEmpty()
            val note = repository.createNote(type = type, title = title)
            if (type != NoteType.TEXT && rawText.trim().contains('\n')) {
                AddManyInbox.put(note.id, rawText)
                onCreated(note.id)
                return@launch
            }
            val lines = if (type == NoteType.TEXT) {
                listOf(rawText.trim())
            } else {
                ListInputParser.splitPastedItems(rawText).ifEmpty { listOf(rawText.trim()) }
            }
            repository.appendItemsToNote(note.id, lines)
            onCreated(note.id)
        }
    }

    fun createCollection(title: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val collection = repository.createCollection(title = title)
            onCreated(collection.id)
        }
    }

    fun togglePin(noteId: String) {
        viewModelScope.launch {
            repository.togglePin(noteId)
        }
    }

    fun toggleCollectionPin(collectionId: String) {
        viewModelScope.launch {
            repository.toggleCollectionPin(collectionId)
        }
    }

    fun deleteNote(noteId: String, onDeleted: (Note) -> Unit = {}) {
        viewModelScope.launch {
            val deleted = repository.deleteNote(noteId)
            if (deleted != null) {
                onDeleted(deleted)
            }
        }
    }

    suspend fun deleteQuestion(noteId: String) = repository.deleteQuestion(noteId)

    suspend fun backupText(): String = repository.backupText()

    fun restoreNote(note: Note) {
        viewModelScope.launch {
            repository.restoreNote(note)
        }
    }

    /** How the collection is shared by link (null: it isn't); then deleting it can't be undone for the others */
    suspend fun collectionLink(collectionId: String): CollectionLinkManager.Link? =
        repository.collectionLinks?.linkFor(collectionId)

    fun leaveCollection(collectionId: String) {
        viewModelScope.launch { repository.collectionLinks?.leave(collectionId) }
    }

    fun deleteCollection(collectionId: String, onDeleted: (NoteCollection) -> Unit = {}) {
        viewModelScope.launch {
            val deleted = repository.deleteCollection(collectionId)
            if (deleted != null) {
                onDeleted(deleted)
            }
        }
    }

    fun restoreCollection(collection: NoteCollection) {
        viewModelScope.launch {
            repository.restoreCollection(collection)
        }
    }

    class Factory(private val repository: NoteRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HomeViewModel(repository) as T
        }
    }
}
