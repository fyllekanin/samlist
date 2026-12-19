package app.samlist.ui.common

import android.content.Context
import android.widget.Toast
import app.samlist.data.remote.ShareLinkClient
import app.samlist.data.repository.NoteRepository
import app.samlist.R
import app.samlist.data.remote.ShareJoinException
import app.samlist.data.remote.CollectionLinks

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
    if (CollectionLinks.parseUrl(rawLink) != null) return joinCollectionLinkWithFeedback(context, repository, rawLink)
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

private const val COLLECTION_TARGET_PREFIX = "collection:"

/** The collection to open when a joined link was a collection link ([joinShareLinkWithFeedback]'s result), else null */
fun collectionIdFromOpenTarget(target: String): String? =
    target.takeIf { it.startsWith(COLLECTION_TARGET_PREFIX) }?.removePrefix(COLLECTION_TARGET_PREFIX)

/** Joins a collection link: every list in it appears; confirms it when the collection is new here. */
private suspend fun joinCollectionLinkWithFeedback(context: Context, repository: NoteRepository, rawLink: String): Result<String> {
    val links = repository.collectionLinks
        ?: return Result.failure(ShareJoinException(ShareJoinException.Reason.UNAVAILABLE, "Share links unavailable"))
    val roomId = CollectionLinks.parseUrl(rawLink)?.roomId
    val knownBefore = links.owned.value.any { it.roomId == roomId } || links.joined.value.any { it.roomId == roomId && !it.revoked }
    return links.join(rawLink).map { collectionId ->
        if (!knownBefore) {
            val title = repository.getCollection(collectionId)?.title.orEmpty()
            Toast.makeText(context, context.getString(R.string.collection_link_joined, title), Toast.LENGTH_LONG).show()
        }
        "$COLLECTION_TARGET_PREFIX$collectionId"
    }
}
