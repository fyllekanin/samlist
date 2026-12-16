package app.samlist.ui.common

import android.content.Context
import app.samlist.R
import app.samlist.data.remote.ShareJoinException

/** Translated message for a failed share-link join; network errors keep their own (technical) message. */
fun shareJoinErrorMessage(context: Context, error: Throwable): String = when ((error as? ShareJoinException)?.reason) {
    ShareJoinException.Reason.INVALID_LINK -> context.getString(R.string.share_link_invalid)
    ShareJoinException.Reason.GONE, ShareJoinException.Reason.UNAVAILABLE -> context.getString(R.string.share_link_gone)
    null -> error.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.share_link_invalid)
}
