package app.samlist.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import app.samlist.SamlistApplication
import app.samlist.data.remote.CloudProvider

/** "Google Drive" or "Dropbox": the cloud in use, for texts that mention it */
@Composable
internal fun activeCloudName(): String =
    ((LocalContext.current.applicationContext as? SamlistApplication)?.cloudTokenRouter?.activeProvider?.value
        ?: CloudProvider.GOOGLE_DRIVE).displayName
