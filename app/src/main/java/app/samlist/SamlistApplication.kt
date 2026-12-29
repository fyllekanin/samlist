package app.samlist

import android.app.Application
import android.content.Context
import app.samlist.data.grocery.GroceryAisleClassifier
import app.samlist.data.local.SamlistDatabase
import app.samlist.data.location.NearbyStoreFinder
import app.samlist.data.location.StoreAlertPreferences
import app.samlist.data.location.StoreGeofenceManager
import app.samlist.data.reminder.NoteReminderScheduler
import app.samlist.data.reminder.rescheduleAll
import app.samlist.data.reminder.NotificationHelper
import app.samlist.data.remote.DriveAuthManager
import app.samlist.data.remote.DriveRestClient
import app.samlist.data.remote.DriveSyncGateway
import app.samlist.data.repository.NoteRepository
import app.samlist.data.sync.ConnectivityMonitor
import app.samlist.data.sync.DriveSyncEngine
import app.samlist.data.sync.StartedUploads
import app.samlist.data.sync.DriveSyncScheduler
import app.samlist.data.sync.LivePresenceClient
import app.samlist.data.update.AppUpdateChecker
import app.samlist.ui.common.ThemePreferences
import app.samlist.widget.SamlistWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import app.samlist.data.local.NoteEntity
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class SamlistApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + app.samlist.data.repository.logFailures)

    /** Shared OkHttpClient so all network/WebSocket callers reuse one Dispatcher + ConnectionPool. */
    val sharedHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    lateinit var database: SamlistDatabase
        private set

    lateinit var driveAuthManager: DriveAuthManager
        private set

    lateinit var pkceOAuthManager: app.samlist.data.remote.PkceOAuthManager
        private set

    lateinit var cloudTokenRouter: app.samlist.data.remote.CloudTokenRouter
        private set

    lateinit var shareLinkClient: app.samlist.data.remote.ShareLinkClient
        private set

    lateinit var driveSyncGateway: DriveSyncGateway
        private set

    lateinit var reminderScheduler: NoteReminderScheduler
        private set

    lateinit var storeGeofenceManager: StoreGeofenceManager
        private set

    lateinit var storeAlertPreferences: StoreAlertPreferences
        private set

    lateinit var changeAlertPreferences: app.samlist.data.reminder.ChangeAlertPreferences
        private set

    lateinit var nearbyStoreFinder: NearbyStoreFinder
        private set

    lateinit var noteRepository: NoteRepository
        private set

    lateinit var themePreferences: ThemePreferences
        private set

    lateinit var connectivityMonitor: ConnectivityMonitor
        private set

    lateinit var appUpdateChecker: AppUpdateChecker
        private set

    fun createLivePresenceClient(): LivePresenceClient {
        val wsClient = sharedHttpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .build()
        return LivePresenceClient(httpClient = wsClient)
    }

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureChannels(this)
        GroceryAisleClassifier.install(this)
        appScope.launch { GroceryAisleClassifier.preload() }
        database = SamlistDatabase.getInstance(this)
        driveAuthManager = DriveAuthManager(this)
        val cloudHttp = sharedHttpClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
        pkceOAuthManager = app.samlist.data.remote.PkceOAuthManager(this, cloudHttp)
        cloudTokenRouter = app.samlist.data.remote.CloudTokenRouter(this, driveAuthManager, pkceOAuthManager)
        shareLinkClient = app.samlist.data.remote.ShareLinkClient(this, cloudHttp)
        reminderScheduler = NoteReminderScheduler(this)
        storeAlertPreferences = StoreAlertPreferences(this)
        changeAlertPreferences = app.samlist.data.reminder.ChangeAlertPreferences(this)
        storeGeofenceManager = StoreGeofenceManager(this, database.savedPlaceDao())
        nearbyStoreFinder = NearbyStoreFinder(
            httpClient = sharedHttpClient.newBuilder()
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(12, TimeUnit.SECONDS)
                .build()
        )
        appUpdateChecker = AppUpdateChecker(
            httpClient = sharedHttpClient.newBuilder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build()
        )
        val remoteRouter = app.samlist.data.remote.CloudRemoteRouter(
            googleDrive = DriveRestClient(httpClient = cloudHttp),
            dropbox = app.samlist.data.remote.DropboxRestClient(httpClient = cloudHttp),
            activeProvider = { cloudTokenRouter.activeProvider.value }
        )
        val openListChanges = app.samlist.data.sync.OpenListChanges()
        driveSyncGateway = DriveSyncEngine(
            openListChanges = openListChanges,
            noteDao = database.noteDao(),
            remoteClient = remoteRouter,
            tokenProvider = cloudTokenRouter,
            collectionDao = database.collectionDao(),
            onDataChanged = {
                SamlistWidgetProvider.requestRefresh(this)
            },
            onRemoteNoteUpdated = ::notifyIfWatched,
            canUndoDelete = { ::noteRepository.isInitialized && noteRepository.isDeletePending(it) },
            isSharedByLink = { shareLinkClient.getOwnedLink(it) != null },
            onSavingToCloud = { shareLinkClient.noteSavedToCloud(it.id, it.title, it.rawMarkdown, it.cloudBase) },
            withoutRemovedHere = shareLinkClient::withoutRemovedHere,
            withCloudCopy = { id, title, raw -> if (::noteRepository.isInitialized) noteRepository.withCloudCopy(id, title, raw) else null },
            startedUploads = StartedUploads(getSharedPreferences("samlist_started_uploads", MODE_PRIVATE)),
            isFromLink = { shareLinkClient.isFromLink(it.id, it.title, it.rawMarkdown) }
        )
        themePreferences = ThemePreferences(this)
        connectivityMonitor = ConnectivityMonitor(this) {
            if (cloudTokenRouter.accountState.value.isConnected) {
                DriveSyncScheduler.triggerImmediateSync(this)
            }
        }
        noteRepository = NoteRepository(
            noteDao = database.noteDao(),
            driveSyncGateway = driveSyncGateway,
            savedPlaceDao = database.savedPlaceDao(),
            groceryHistoryDao = database.groceryHistoryDao(),
            collectionDao = database.collectionDao(),
            reminderScheduler = reminderScheduler,
            geofenceController = storeGeofenceManager,
            shareLinkClient = shareLinkClient,
            collectionLinkStore = app.samlist.data.remote.CollectionLinkStore(this),
            onLocalChangeTriggerSync = {
                DriveSyncScheduler.triggerImmediateSync(this)
            },
            onNotesChanged = {
                SamlistWidgetProvider.requestRefresh(this)
            },
            onRemoteShareUpdate = ::notifyIfWatched,
            openListChanges = openListChanges
        )

        appScope.launch {
            reminderScheduler.rescheduleAll(database.noteDao())
            storeGeofenceManager.refreshGeofences()
            if (cloudTokenRouter.accountState.value.isConnected) {
                DriveSyncScheduler.triggerImmediateSync(this@SamlistApplication)
            }
        }
        appScope.launch {
            // Background sync runs while there is anything to sync: a connected cloud, or share links
            // (guests without a cloud still need joined lists refreshed and change notifications).
            combine(
                cloudTokenRouter.accountState,
                shareLinkClient.ownedLinks,
                shareLinkClient.joinedLinks
            ) { account, owned, joined ->
                account.isConnected || owned.isNotEmpty() || joined.values.any { !it.revoked }
            }.distinctUntilChanged().collect { needed ->
                if (needed) {
                    DriveSyncScheduler.schedulePeriodicSync(this@SamlistApplication)
                } else {
                    DriveSyncScheduler.cancelAll(this@SamlistApplication)
                }
            }
        }
    }

    /** "Notify on changes" (opt-in per list): someone else changed a shared list, via cloud sync or a share link. */
    private fun notifyIfWatched(previous: NoteEntity, updated: NoteEntity) {
        if (!changeAlertPreferences.isEnabled(updated.id) || updated.isDeletedLocally) return
        val domain = updated.toDomain()
        if (!domain.isShared || domain.isArchived) return
        val diff = app.samlist.data.reminder.ChangeAlertDiff.compute(
            oldRaw = previous.rawMarkdown,
            newRaw = updated.rawMarkdown,
            type = domain.type
        )
        if (diff.hasMeaningfulChange) {
            NotificationHelper.showSharedListChangedNotification(this, domain, diff)
        }
    }
}
