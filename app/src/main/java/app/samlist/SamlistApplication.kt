package app.samlist

import android.app.Application
import app.samlist.data.local.SamlistDatabase
import app.samlist.data.location.NearbyStoreFinder
import app.samlist.data.location.StoreAlertPreferences
import app.samlist.data.location.StoreGeofenceManager
import app.samlist.data.reminder.NoteReminderScheduler
import app.samlist.data.reminder.NotificationHelper
import app.samlist.data.remote.DriveAuthManager
import app.samlist.data.remote.DriveRestClient
import app.samlist.data.remote.DriveSyncGateway
import app.samlist.data.repository.NoteRepository
import app.samlist.data.sync.ConnectivityMonitor
import app.samlist.data.sync.DriveSyncEngine
import app.samlist.data.sync.DriveSyncScheduler
import app.samlist.ui.common.ThemePreferences
import app.samlist.widget.SamlistWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SamlistApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var database: SamlistDatabase
        private set

    lateinit var driveAuthManager: DriveAuthManager
        private set

    lateinit var driveSyncGateway: DriveSyncGateway
        private set

    lateinit var reminderScheduler: NoteReminderScheduler
        private set

    lateinit var storeGeofenceManager: StoreGeofenceManager
        private set

    lateinit var storeAlertPreferences: StoreAlertPreferences
        private set

    lateinit var nearbyStoreFinder: NearbyStoreFinder
        private set

    lateinit var noteRepository: NoteRepository
        private set

    lateinit var themePreferences: ThemePreferences
        private set

    lateinit var connectivityMonitor: ConnectivityMonitor
        private set

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureChannels(this)
        database = SamlistDatabase.getInstance(this)
        driveAuthManager = DriveAuthManager(this)
        reminderScheduler = NoteReminderScheduler(this)
        storeAlertPreferences = StoreAlertPreferences(this)
        storeGeofenceManager = StoreGeofenceManager(this, database.savedPlaceDao())
        nearbyStoreFinder = NearbyStoreFinder()
        driveSyncGateway = DriveSyncEngine(
            noteDao = database.noteDao(),
            remoteClient = DriveRestClient(),
            tokenProvider = driveAuthManager,
            collectionDao = database.collectionDao()
        )
        themePreferences = ThemePreferences(this)
        connectivityMonitor = ConnectivityMonitor(this) {
            if (driveAuthManager.accountState.value.isConnected) {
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
            onLocalChangeTriggerSync = {
                DriveSyncScheduler.triggerImmediateSync(this)
            },
            onNotesChanged = {
                SamlistWidgetProvider.requestRefresh(this)
            }
        )

        appScope.launch {
            noteRepository.seedStarterNotesIfEmpty()
            storeGeofenceManager.refreshGeofences()
            if (driveAuthManager.accountState.value.isConnected) {
                DriveSyncScheduler.schedulePeriodicSync(this@SamlistApplication)
                DriveSyncScheduler.triggerImmediateSync(this@SamlistApplication)
            }
        }
    }
}
