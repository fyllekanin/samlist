package app.samlist

import app.samlist.util.quietly
import android.widget.Toast
import app.samlist.ui.editor.AddManyInbox
import app.samlist.ui.common.joinShareLinkWithFeedback
import app.samlist.ui.common.shareJoinErrorMessage
import android.app.ActivityManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import app.samlist.data.model.NoteType
import app.samlist.data.reminder.NotificationHelper
import app.samlist.data.remote.CloudProvider
import app.samlist.data.remote.DriveAuthStep
import app.samlist.data.sync.DriveSyncScheduler
import app.samlist.ui.common.AppThemeMode
import app.samlist.ui.navigation.SamlistNavHost
import app.samlist.ui.theme.SamlistTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

data class SharedIncomingText(
    val subject: String?,
    val text: String
)

class MainActivity : AppCompatActivity() {

    private val pendingOpenNoteId = MutableStateFlow<String?>(null)
    private val pendingSharedText = MutableStateFlow<SharedIncomingText?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            if (handOverAnswer(intent)) return
            captureIncomingIntent(intent)
        }

        val app = application as SamlistApplication

        // Your own list was taken out of a shared collection by someone else: say so, it now sits outside it
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.noteRepository.collectionLinks?.takenOut?.collect { gone ->
                    if (!gone.mine) return@collect
                    val name = gone.title.ifBlank { getString(R.string.app_name) }
                    Toast.makeText(this@MainActivity, getString(R.string.taken_out, name, gone.collection), Toast.LENGTH_LONG).show()
                }
            }
        }

        // While the app is on screen: pick up others' changes to shared lists and collections (new lists in a shared
        // collection, edits to lists that aren't open) right away and every 30 s, like the web app does
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Opening the app also syncs with the cloud once: what changed on other devices, and at once if
                // something here still waits to be uploaded (a background retry may be minutes away)
                var cloudSyncDue = true
                while (true) {
                    val gateway = app.driveSyncGateway
                    val sinceLastSync = System.currentTimeMillis() - (gateway.accountState.value.lastSyncedAt ?: 0L)
                    if (cloudSyncDue && gateway.isConnected &&
                        (sinceLastSync > FOREGROUND_SHARE_SYNC_MS || app.noteRepository.hasPendingCloudChanges())
                    ) {
                        // Shared lists first: what others changed shows at once, instead of after the whole cloud
                        quietly { app.noteRepository.syncAllShareLinks() }
                        // Failed: again next round. syncNow includes the share links
                        cloudSyncDue = runCatching { app.noteRepository.syncNow().isFailure }.getOrDefault(true)
                    } else {
                        quietly { app.noteRepository.syncAllShareLinks() }
                    }
                    delay(FOREGROUND_SHARE_SYNC_MS)
                }
            }
        }

        setContent {
            val scope = rememberCoroutineScope()
            val deepLinkNoteId by pendingOpenNoteId.collectAsStateWithLifecycle()
            val sharedIncoming by pendingSharedText.collectAsStateWithLifecycle()
            val themeMode by app.themePreferences.themeMode.collectAsStateWithLifecycle()
            val isOnline by app.connectivityMonitor.isOnline.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (themeMode) {
                AppThemeMode.SYSTEM -> systemDark
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }

            LaunchedEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    }
                )
            }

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

            SamlistTheme(darkTheme = darkTheme) {
                SamlistNavHost(
                    repository = app.noteRepository,
                    geofenceManager = app.storeGeofenceManager,
                    nearbyStoreFinder = app.nearbyStoreFinder,
                    themePreferences = app.themePreferences,
                    appUpdateChecker = app.appUpdateChecker,
                    livePresenceClientFactory = app::createLivePresenceClient,
                    isOnline = isOnline,
                    deepLinkNoteId = deepLinkNoteId,
                    onConsumeDeepLink = { pendingOpenNoteId.value = null },
                    pendingSharedText = sharedIncoming,
                    onConsumeSharedText = { pendingSharedText.value = null },
                    onConnectGoogleDrive = {
                        app.cloudTokenRouter.selectProvider(CloudProvider.GOOGLE_DRIVE)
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
                        // Background sync is cancelled by SamlistApplication once nothing is left to sync
                        // (share links keep it running without a cloud)
                        app.cloudTokenRouter.disconnectActive()
                        scope.launch {
                            app.noteRepository.clearDriveMetadataOnDisconnect()
                        }
                    }
                )
            }
        }
    }

    /**
     * Text shared from another app often opens a second Samlist. If a list in the first one is waiting for an AI's
     * answer ("Add many"), this is it: pass it on, bring that window back and close this one.
     */
    private fun handOverAnswer(intent: Intent?): Boolean {
        val waiting = AddManyInbox.waiting ?: return false
        val text = intent?.takeIf { it.action == Intent.ACTION_SEND }?.getStringExtra(Intent.EXTRA_TEXT) ?: return false
        if (text.isBlank()) return false
        if (waiting.taskId != taskId) {
            @Suppress("DEPRECATION") // taskInfo.taskId needs Android 10
            val asker = getSystemService(ActivityManager::class.java).appTasks.firstOrNull { it.taskInfo?.id == waiting.taskId }
                ?: return false
            asker.moveToFront()
        }
        AddManyInbox.put(waiting.noteId, text)
        finish()
        return true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureIncomingIntent(intent)
    }

    private fun captureIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val dataUri = intent.data
        if (intent.action == Intent.ACTION_VIEW && dataUri != null &&
            ((dataUri.scheme == "https" && dataUri.host == "samlist.app" &&
                (dataUri.path?.startsWith("/s/") == true || dataUri.path?.startsWith("/c/") == true)) ||
                (dataUri.scheme == "app.samlist" && (dataUri.host == "s" || dataUri.host == "c")))
        ) {
            val rawLink = dataUri.toString()
            setIntent(Intent(this, MainActivity::class.java))
            val app = application as? SamlistApplication ?: return
            lifecycleScope.launch {
                joinShareLinkWithFeedback(this@MainActivity, app.noteRepository, rawLink)
                    .onSuccess { joinedNoteId -> pendingOpenNoteId.value = joinedNoteId }
                    .onFailure { err ->
                        Toast.makeText(
                            this@MainActivity,
                            shareJoinErrorMessage(this@MainActivity, err),
                            Toast.LENGTH_LONG
                        ).show()
                    }
            }
            return
        }
        if (intent.action == Intent.ACTION_VIEW && dataUri?.scheme == "app.samlist" && dataUri.host == "oauth") {
            setIntent(Intent(this, MainActivity::class.java))
            val app = application as? SamlistApplication ?: return
            lifecycleScope.launch {
                val result = app.pkceOAuthManager.handleRedirectUri(dataUri)
                result.onSuccess { (provider, accessToken) ->
                    app.cloudTokenRouter.selectProvider(provider)
                    DriveSyncScheduler.schedulePeriodicSync(this@MainActivity)
                    app.noteRepository.syncNow(explicitAccessToken = accessToken)
                }
            }
            return
        }
        val noteId = intent.getStringExtra(NotificationHelper.EXTRA_NOTE_ID)
        if (!noteId.isNullOrBlank()) {
            pendingOpenNoteId.value = noteId
            setIntent(Intent(this, MainActivity::class.java))
            return
        }
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
            if (!sharedText.isNullOrEmpty()) {
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim()?.takeIf { it.isNotEmpty() }
                pendingSharedText.value = SharedIncomingText(subject = subject, text = sharedText)
            }
            setIntent(Intent(this, MainActivity::class.java))
            return
        }
        val app = application as? SamlistApplication ?: return
        when (intent.action) {
            ACTION_NEW_CHECKLIST -> {
                setIntent(Intent(this, MainActivity::class.java))
                lifecycleScope.launch {
                    val note = app.noteRepository.createNote(type = NoteType.CHECKLIST)
                    pendingOpenNoteId.value = note.id
                }
            }
            ACTION_NEW_NOTE -> {
                setIntent(Intent(this, MainActivity::class.java))
                lifecycleScope.launch {
                    val note = app.noteRepository.createNote(type = NoteType.TEXT)
                    pendingOpenNoteId.value = note.id
                }
            }
            ACTION_OPEN_GROCERY -> {
                setIntent(Intent(this, MainActivity::class.java))
                lifecycleScope.launch {
                    val featuredId = app.noteRepository.findFeaturedGroceryOrPinnedNoteId()
                    if (featuredId != null) {
                        pendingOpenNoteId.value = featuredId
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_NEW_CHECKLIST = "app.samlist.ACTION_NEW_CHECKLIST"
        const val ACTION_NEW_NOTE = "app.samlist.ACTION_NEW_NOTE"
        const val ACTION_OPEN_GROCERY = "app.samlist.ACTION_OPEN_GROCERY"
        private const val FOREGROUND_SHARE_SYNC_MS = 30_000L
    }
}
