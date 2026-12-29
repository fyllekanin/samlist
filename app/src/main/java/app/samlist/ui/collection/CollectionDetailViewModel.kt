package app.samlist.ui.collection

import app.samlist.util.quietly
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCollection
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteType
import app.samlist.data.repository.MoveQuestion
import app.samlist.data.repository.NoteRepository
import app.samlist.data.repository.CollectionLinkManager
import app.samlist.ui.editor.ShareFeedback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class CollectionDetailUiState(
    val collection: NoteCollection? = null,
    val notes: List<Note> = emptyList(),
    val isDriveConnected: Boolean = false,
    val shareFeedback: ShareFeedback? = null,
    /** Share link of the collection (also for members, who may pass it on); null when none or stopped */
    val linkUrl: String? = null,
    /** You joined this collection by link (you can leave it, not stop it) */
    val isJoinedByLink: Boolean = false,
    /** The owner stopped sharing a collection you joined by link */
    val linkStopped: Boolean = false
)

class CollectionDetailViewModel(
    private val collectionId: String,
    private val repository: NoteRepository
) : ViewModel() {

    private val shareFeedback = MutableStateFlow<ShareFeedback?>(null)

    private val links = repository.collectionLinks
    private val linkRecords = if (links != null) combine(links.owned, links.joined) { o, j -> o to j } else flowOf(null)

    val uiState: StateFlow<CollectionDetailUiState> = combine(
        repository.observeCollection(collectionId),
        repository.observeNotesInCollection(collectionId),
        repository.accountState,
        shareFeedback,
        linkRecords
    ) { collection, notes, account, feedback, _ ->
        val link = collection?.let { links?.linkFor(it.id, it.driveFolderId) }
        val joined = link as? CollectionLinkManager.Link.Joined
        CollectionDetailUiState(
            collection = collection,
            notes = notes.filterNot { it.isArchived },
            isDriveConnected = account.isConnected,
            shareFeedback = feedback,
            linkUrl = links?.linkUrl(link),
            isJoinedByLink = joined != null,
            linkStopped = joined?.record?.revoked == true
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CollectionDetailUiState(isDriveConnected = repository.isDriveConnected)
    )

    val justArchived = repository.justArchived
    fun archivedMessageShown() = repository.archivedMessageShown()
    fun undoArchive(archived: NoteRepository.JustArchived, onOpen: (String) -> Unit = {}) {
        viewModelScope.launch {
            repository.undoArchive(archived)
            onOpen(archived.noteId)
        }
    }

    fun createNoteInCollection(
        type: NoteType,
        onCreated: (String) -> Unit,
        category: NoteCategory = NoteCategory.NONE
    ) {
        viewModelScope.launch {
            val note = repository.createNote(
                type = type,
                category = category,
                collectionId = collectionId
            )
            onCreated(note.id)
        }
    }

    /** Lists that can be put into this collection, and the titles of the collections they are in */
    val otherLists: StateFlow<Pair<List<Note>, Map<String, String>>> = combine(
        repository.observeAllNotes(),
        repository.observeAllCollections()
    ) { notes, collections ->
        notes.filter { it.canEdit && !it.isArchived && it.collectionId != collectionId && repository.canMove(it.id) } to collections.associate { it.id to it.title }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList<Note>() to emptyMap())

    /** A move that changes who can see the lists, waiting for the person's OK */
    private val _moveQuestion = MutableStateFlow<MoveQuestion?>(null)
    val moveQuestion: StateFlow<MoveQuestion?> = _moveQuestion

    fun addLists(noteIds: List<String>, onMoved: () -> Unit) {
        viewModelScope.launch {
            val question = repository.moveQuestion(noteIds, collectionId)
            if (question.noteIds.isEmpty()) return@launch
            if (question.plan.confirm) {
                _moveQuestion.value = question
            } else {
                repository.moveNotes(question.noteIds, collectionId, stopLinks = false)
                onMoved()
            }
        }
    }

    fun answerMove(stopLinks: Boolean?, onMoved: () -> Unit = {}) {
        val question = _moveQuestion.value ?: return
        _moveQuestion.value = null
        if (stopLinks == null) return
        viewModelScope.launch {
            repository.moveNotes(question.noteIds, question.targetId, stopLinks)
            onMoved()
        }
    }

    fun renameCollection(newTitle: String) {
        viewModelScope.launch {
            repository.renameCollection(collectionId, newTitle)
        }
    }

    fun updateColor(color: NoteColor) {
        viewModelScope.launch {
            repository.updateCollectionColor(collectionId, color)
        }
    }

    fun togglePin() {
        viewModelScope.launch {
            repository.toggleCollectionPin(collectionId)
        }
    }

    fun toggleNotePin(noteId: String) {
        viewModelScope.launch {
            repository.togglePin(noteId)
        }
    }

    fun deleteNote(noteId: String, onDeleted: (Note) -> Unit) {
        viewModelScope.launch {
            val deleted = repository.deleteNote(noteId)
            if (deleted != null) onDeleted(deleted)
        }
    }

    suspend fun deleteQuestion(noteId: String) = repository.deleteQuestion(noteId)

    fun restoreNote(note: Note) {
        viewModelScope.launch {
            repository.restoreNote(note)
        }
    }

    fun addCollaborator(email: String, role: String = "writer") {
        val clean = email.trim().lowercase()
        if (clean.isBlank() || !clean.contains("@")) return
        viewModelScope.launch {
            val result = repository.addCollectionCollaborator(collectionId, clean, role)
            shareFeedback.value = result.fold(
                onSuccess = {
                    if (repository.isDriveConnected) ShareFeedback.SharedViaDrive(clean)
                    else ShareFeedback.SharedLocally(clean)
                },
                onFailure = { err -> ShareFeedback.ShareFailed(err.message.orEmpty()) }
            )
        }
    }

    fun removeCollaborator(email: String) {
        viewModelScope.launch {
            val result = repository.removeCollectionCollaborator(collectionId, email)
            shareFeedback.value = result.fold(
                onSuccess = { ShareFeedback.Removed(email) },
                onFailure = { err -> ShareFeedback.RemoveFailed(err.message.orEmpty()) }
            )
        }
    }

    val linkBusy = MutableStateFlow(false)
    val linkError = MutableStateFlow<String?>(null)

    fun createLink(onCreated: (String) -> Unit = {}) {
        val manager = links ?: return
        linkBusy.value = true
        linkError.value = null
        viewModelScope.launch {
            manager.createLink(collectionId)
                .onSuccess(onCreated)
                .onFailure { linkError.value = it.message }
            linkBusy.value = false
        }
    }

    fun stopLink() {
        val manager = links ?: return
        linkBusy.value = true
        viewModelScope.launch {
            quietly { manager.stopSharing(collectionId) }
            linkBusy.value = false
        }
    }

    /** Leave a collection you joined by link (or clear one whose owner stopped sharing it) */
    fun leaveLinkedCollection(onGone: () -> Unit) {
        val manager = links ?: return
        viewModelScope.launch {
            quietly { manager.leave(collectionId) }
            if (repository.getCollection(collectionId) == null) onGone()
        }
    }

    fun clearShareFeedback() {
        shareFeedback.value = null
    }

    fun deleteCollection(onDeleted: () -> Unit) {
        viewModelScope.launch {
            repository.deleteCollection(collectionId)
            onDeleted()
        }
    }

    class Factory(
        private val collectionId: String,
        private val repository: NoteRepository
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return CollectionDetailViewModel(collectionId, repository) as T
        }
    }
}
