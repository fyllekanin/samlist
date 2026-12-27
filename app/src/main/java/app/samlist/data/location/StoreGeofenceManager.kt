package app.samlist.data.location

import app.samlist.util.quietly
import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import app.samlist.SamlistApplication
import app.samlist.data.local.SavedPlaceDao
import app.samlist.data.reminder.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.Calendar

interface GeofenceSyncController {
    suspend fun refreshGeofences()
}

object NoOpGeofenceSyncController : GeofenceSyncController {
    override suspend fun refreshGeofences() = Unit
}

class StoreGeofenceManager(
    private val context: Context,
    private val savedPlaceDao: SavedPlaceDao
) : GeofenceSyncController {

    private val appContext = context.applicationContext
    private val geofencingClient = LocationServices.getGeofencingClient(appContext)
    private val fusedLocationClient = LocationServices.getFusedLocationProviderClient(appContext)

    fun hasForegroundLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun hasBackgroundLocationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            hasForegroundLocationPermission()
        }
    }

    @SuppressLint("MissingPermission")
    suspend fun getCurrentLocation(): Location? {
        if (!hasForegroundLocationPermission()) return null
        return try {
            val cancellation = CancellationTokenSource()
            fusedLocationClient.getCurrentLocation(
                Priority.PRIORITY_BALANCED_POWER_ACCURACY,
                cancellation.token
            ).await() ?: fusedLocationClient.lastLocation.await()
        } catch (_: Exception) {
            runCatching { fusedLocationClient.lastLocation.await() }.getOrNull()
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun refreshGeofences() {
        val pendingIntent = buildGeofencePendingIntent(appContext)
        quietly { geofencingClient.removeGeofences(pendingIntent).await() }

        if (!hasForegroundLocationPermission()) return

        // Only active, non-excluded places get registered
        val enabledPlaces = savedPlaceDao.getAllEnabled().take(MAX_GEOFENCES)
        if (enabledPlaces.isEmpty()) return

        val geofences = enabledPlaces.map { place ->
            Geofence.Builder()
                .setRequestId(place.id)
                .setCircularRegion(place.latitude, place.longitude, place.radiusMeters.coerceIn(80f, 500f))
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                // Use DWELL (2 min loitering) so driving past a store never triggers
                .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_DWELL)
                .setLoiteringDelay(StoreAlertPolicy.DWELL_DELAY_MS)
                .build()
        }

        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_DWELL)
            .addGeofences(geofences)
            .build()

        quietly { geofencingClient.addGeofences(request, pendingIntent).await() }
    }

    companion object {
        private const val MAX_GEOFENCES = 90

        fun buildGeofencePendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, StoreGeofenceReceiver::class.java)
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            return PendingIntent.getBroadcast(context, 4201, intent, flags)
        }
    }
}

class StoreGeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val geofencingEvent = GeofencingEvent.fromIntent(intent) ?: return
        if (geofencingEvent.hasError()) return
        if (geofencingEvent.geofenceTransition != Geofence.GEOFENCE_TRANSITION_DWELL) return

        // Layer 2 anti-drive-by guard: ignore if user is moving faster than brisk walking
        val triggerLocation = geofencingEvent.triggeringLocation
        if (triggerLocation != null &&
            StoreAlertPolicy.isMovingTooFast(triggerLocation.hasSpeed(), triggerLocation.speed)
        ) {
            return
        }

        val triggeringIds = geofencingEvent.triggeringGeofences?.map { it.requestId }.orEmpty()
        if (triggeringIds.isEmpty()) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? SamlistApplication ?: return@launch

                // Quiet / active hours guard (e.g. silent at 5 AM shifts)
                val settings = app.storeAlertPreferences.settings.value
                val currentHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                if (!StoreAlertPolicy.isWithinActiveHours(currentHour, settings)) {
                    return@launch
                }

                val now = System.currentTimeMillis()
                val placeDao = app.database.savedPlaceDao()
                val noteDao = app.database.noteDao()
                val allActiveNotes = noteDao.getAllNotesSnapshot()
                    .filterNot { it.isDeletedLocally }
                    .map { it.toDomain() }

                for (placeId in triggeringIds) {
                    val placeEntity = placeDao.getById(placeId) ?: continue
                    val place = placeEntity.toDomain()
                    if (!place.isEnabled || place.isExcluded) continue
                    if (StoreAlertPolicy.isOnCooldown(place.lastTriggeredAt, now)) continue

                    val matchingNotes = allActiveNotes.filter { note ->
                        StoreAlertPolicy.doesNoteMatchPlace(note, place)
                    }
                    if (matchingNotes.isEmpty()) continue

                    var sentAny = false
                    for (note in matchingNotes.take(3)) {
                        if (NotificationHelper.showStoreArrivalNotification(context, place.name, note)) {
                            sentAny = true
                        }
                    }
                    if (sentAny) {
                        placeDao.markTriggered(place.id, now)
                    }
                }
            } catch (_: Throwable) {
                // Guard BroadcastReceiver process from unexpected Room/I/O errors
            } finally {
                pendingResult.finish()
            }
        }
    }
}
