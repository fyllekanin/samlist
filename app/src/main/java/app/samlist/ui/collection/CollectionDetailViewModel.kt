package app.samlist.ui.collection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCollection
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.repository.NoteRepository
import app.samlist.ui.editor.ShareFeedback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class CollectionDetailUiState(
    val collection: NoteCollection? = null,
    val notes: List<Note> = emptyList(),
    val isDriveConnected: Boolean = false,
    val shareFeedback: ShareFeedback? = null
)

class CollectionDetailViewModel(
    private val collectionId: String,
    private val repository: NoteRepository
) : ViewModel() {

    private val shareFeedback = MutableStateFlow<ShareFeedback?>(null)

    val uiState: StateFlow<CollectionDetailUiState> = combine(
        repository.observeCollection(collectionId),
        repository.observeNotesInCollection(collectionId),
        repository.accountState,
        shareFeedback
    ) { collection, notes, account, feedback ->
        CollectionDetailUiState(
            collection = collection,
            notes = notes.filterNot { it.isArchived },
            isDriveConnected = account.isConnected,
            shareFeedback = feedback
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CollectionDetailUiState(isDriveConnected = repository.isDriveConnected)
    )

    fun createNoteInCollection(type: NoteType, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val note = repository.createNote(
                type = type,
                collectionId = collectionId
            )
            onCreated(note.id)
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
