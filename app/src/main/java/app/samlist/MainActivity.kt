package app.samlist

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.samlist.data.reminder.NotificationHelper
import app.samlist.data.remote.DriveAuthStep
import app.samlist.data.sync.DriveSyncScheduler
import app.samlist.ui.navigation.SamlistNavHost
import app.samlist.ui.theme.SamlistTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val pendingOpenNoteId = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        captureDeepLink(intent)

        val app = application as SamlistApplication

        setContent {
            val scope = rememberCoroutineScope()
            val deepLinkNoteId by pendingOpenNoteId.collectAsStateWithLifecycle()

            val consentLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartIntentSenderForResult()
            ) { activityResult ->
                when (val step = app.driveAuthManager.handleAuthorizationResult(activityResult.data)) {
                    is DriveAuthStep.Authorized -> {
                        DriveSyncScheduler.schedulePeriodicSync(this@MainActivity)
                        scope.launch {
                            app.noteRepository.syncNow(explicitAccessToken = step.accessToken)
                        }
                    }
                    is DriveAuthStep.Failed -> Unit
                    is DriveAuthStep.NeedsConsent -> Unit
                }
            }

            SamlistTheme {
                SamlistNavHost(
                    repository = app.noteRepository,
                    geofenceManager = app.storeGeofenceManager,
                    nearbyStoreFinder = app.nearbyStoreFinder,
                    deepLinkNoteId = deepLinkNoteId,
                    onConsumeDeepLink = { pendingOpenNoteId.value = null },
                    onConnectGoogleDrive = {
                        scope.launch {
                            when (val step = app.driveAuthManager.requestAuthorization()) {
                                is DriveAuthStep.Authorized -> {
                                    DriveSyncScheduler.schedulePeriodicSync(this@MainActivity)
                                    app.noteRepository.syncNow(explicitAccessToken = step.accessToken)
                                }
                                is DriveAuthStep.NeedsConsent -> {
                                    consentLauncher.launch(
                                        IntentSenderRequest.Builder(step.intentSender).build()
                                    )
                                }
                                is DriveAuthStep.Failed -> Unit
                            }
                        }
                    },
                    onDisconnectGoogleDrive = {
                        DriveSyncScheduler.cancelAll(this@MainActivity)
                        app.driveAuthManager.disconnect()
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        captureDeepLink(intent)
    }

    private fun captureDeepLink(intent: Intent?) {
        val noteId = intent?.getStringExtra(NotificationHelper.EXTRA_NOTE_ID)
        if (!noteId.isNullOrBlank()) {
            pendingOpenNoteId.value = noteId
        }
    }
}
