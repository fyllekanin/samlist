package app.samlist.ui.common

import android.content.Context
import android.widget.Toast
import app.samlist.data.remote.ShareLinkClient
import app.samlist.data.repository.NoteRepository
import app.samlist.R
import app.samlist.data.remote.ShareJoinException

/** Translated message for a failed share-link join; network errors keep their own (technical) message. */
fun shareJoinErrorMessage(context: Context, error: Throwable): String = when ((error as? ShareJoinException)?.reason) {
    ShareJoinException.Reason.INVALID_LINK -> context.getString(R.string.share_link_invalid)
    ShareJoinException.Reason.GONE, ShareJoinException.Reason.UNAVAILABLE -> context.getString(R.string.share_link_gone)
    null -> error.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.share_link_invalid)
}

/**
 * Joins a share link and, when it is a list new to this device, confirms it ("You joined …"). Returns the id of the
 * list to open: the joined copy, or your own list when it is your own link.
 */
suspend fun joinShareLinkWithFeedback(context: Context, repository: NoteRepository, rawLink: String): Result<String> {
    val roomId = ShareLinkClient.parseShareLinkUrl(rawLink)?.roomId
    val joinedId = roomId?.let { "${ShareLinkClient.JOINED_NOTE_ID_PREFIX}$it" }
    val existedBefore = joinedId != null && repository.getNote(joinedId) != null
    return repository.joinShareLink(rawLink).onSuccess { noteId ->
        if (noteId == joinedId && !existedBefore) {
            val title = repository.getNote(noteId)?.title.orEmpty()
            Toast.makeText(context, context.getString(R.string.join_shared_link_joined, title), Toast.LENGTH_LONG).show()
        }
    }
}
