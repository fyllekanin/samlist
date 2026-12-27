package app.samlist.ui.places

import android.Manifest
import android.app.TimePickerDialog
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.samlist.SamlistApplication
import app.samlist.R
import app.samlist.data.location.NearbyStoreFinder
import app.samlist.data.location.StoreAlertPreferences
import app.samlist.data.location.StoreGeofenceManager
import app.samlist.data.model.DiscoveredStore
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.SavedPlace
import app.samlist.data.reminder.NotificationHelper
import app.samlist.data.repository.NoteRepository
import app.samlist.ui.common.icon
import app.samlist.ui.common.labelRes
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavedStoresBottomSheet(
    repository: NoteRepository,
    geofenceManager: StoreGeofenceManager,
    nearbyStoreFinder: NearbyStoreFinder,
    initialCategory: NoteCategory = NoteCategory.GROCERY,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val savedPlaces by repository.observeSavedPlaces().collectAsStateWithLifecycle(initialValue = emptyList())
    val alertPreferences = remember(context) {
        (context.applicationContext as? SamlistApplication)?.storeAlertPreferences
            ?: StoreAlertPreferences(context)
    }
    val alertSettings by alertPreferences.settings.collectAsStateWithLifecycle()

    var selectedCategory by remember {
        mutableStateOf(
            if (initialCategory == NoteCategory.NONE) NoteCategory.GROCERY else initialCategory
        )
    }
    var hasForegroundPerm by remember { mutableStateOf(geofenceManager.hasForegroundLocationPermission()) }
    var hasBackgroundPerm by remember { mutableStateOf(geofenceManager.hasBackgroundLocationPermission()) }
    var pendingDeletePlaceId by remember { mutableStateOf<String?>(null) }

    val storesLifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(storesLifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                hasForegroundPerm = geofenceManager.hasForegroundLocationPermission()
                hasBackgroundPerm = geofenceManager.hasBackgroundLocationPermission()
                scope.launch { geofenceManager.refreshGeofences() }
            }
        }
        storesLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { storesLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var isSearching by remember { mutableStateOf(false) }
    var discoveredStores by remember { mutableStateOf<List<DiscoveredStore>>(emptyList()) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var pendingSaveHereCoords by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var showBgLocationDisclosure by remember { mutableStateOf(false) }

    val bgLocationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasBackgroundPerm = granted || geofenceManager.hasBackgroundLocationPermission()
        scope.launch { geofenceManager.refreshGeofences() }
    }

    var pendingActionAfterPerm by remember { mutableStateOf<(() -> Unit)?>(null) }

    val foregroundPermsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasForegroundPerm = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            geofenceManager.hasForegroundLocationPermission()
        hasBackgroundPerm = geofenceManager.hasBackgroundLocationPermission()
        if (hasForegroundPerm) {
            pendingActionAfterPerm?.invoke()
        } else {
            statusMessage = resources.getString(R.string.stores_permission_needed)
        }
        pendingActionAfterPerm = null
    }

    fun ensurePermissionsAndRun(action: () -> Unit) {
        val needed = buildList {
            if (!geofenceManager.hasForegroundLocationPermission()) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !NotificationHelper.hasNotificationPermission(context)
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isEmpty()) {
            action()
        } else {
            pendingActionAfterPerm = action
            foregroundPermsLauncher.launch(needed.toTypedArray())
        }
    }

    fun runFindNearby() {
        ensurePermissionsAndRun {
            scope.launch {
                isSearching = true
                statusMessage = null
                val loc = geofenceManager.getCurrentLocation()
                if (loc == null) {
                    isSearching = false
                    statusMessage = resources.getString(R.string.stores_permission_needed)
                    return@launch
                }
                val result = nearbyStoreFinder.findNearbyStores(
                    latitude = loc.latitude,
                    longitude = loc.longitude,
                    category = selectedCategory
                )
                isSearching = false
                result.fold(
                    onSuccess = { stores ->
                        // Hide stores already saved or explicitly excluded (e.g. partner's workplace)
                        val filtered = stores.filter { candidate ->
                            savedPlaces.none { saved ->
                                saved.name.equals(candidate.name, ignoreCase = true) &&
                                    NearbyStoreFinder.haversineMeters(
                                        saved.latitude,
                                        saved.longitude,
                                        candidate.latitude,
                                        candidate.longitude
                                    ) < 150
                            }
                        }
                        discoveredStores = filtered
                        if (filtered.isEmpty()) {
                            statusMessage = resources.getString(R.string.stores_none_found)
                        }
                    },
                    onFailure = { err ->
                        statusMessage = err.message
                    }
                )
            }
        }
    }

    fun runSaveCurrentLocation() {
        ensurePermissionsAndRun {
            scope.launch {
                val loc = geofenceManager.getCurrentLocation()
                if (loc == null) {
                    statusMessage = resources.getString(R.string.stores_permission_needed)
                } else {
                    pendingSaveHereCoords = loc.latitude to loc.longitude
                }
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Storefront,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = stringResource(R.string.stores_sheet_title),
                    style = MaterialTheme.typography.titleMedium
                )
            }

            Text(
                text = stringResource(R.string.stores_sheet_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Active hours & anti-drive-by guard card
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(R.string.stores_active_hours_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                        Switch(
                            checked = alertSettings.activeHoursEnabled,
                            onCheckedChange = { enabled ->
                                alertPreferences.update { it.copy(activeHoursEnabled = enabled) }
                            }
                        )
                    }
                    if (alertSettings.activeHoursEnabled) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    TimePickerDialog(
                                        context,
                                        { _, hour, _ ->
                                            alertPreferences.update { it.copy(activeStartHour = hour) }
                                        },
                                        alertSettings.activeStartHour,
                                        0,
                                        true
                                    ).show()
                                }
                            ) {
                                Text(alertSettings.formatHour(alertSettings.activeStartHour))
                            }
                            Text("–", style = MaterialTheme.typography.bodyLarge)
                            OutlinedButton(
                                onClick = {
                                    TimePickerDialog(
                                        context,
                                        { _, hour, _ ->
                                            alertPreferences.update { it.copy(activeEndHour = hour) }
                                        },
                                        alertSettings.activeEndHour,
                                        0,
                                        true
                                    ).show()
                                }
                            ) {
                                Text(alertSettings.formatHour(alertSettings.activeEndHour))
                            }
                        }
                    }
                    Text(
                        text = stringResource(R.string.stores_active_hours_hint),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Your stores first, discovery below: adding a store from the results moves it up here, in view
            Text(
                text = stringResource(R.string.stores_saved_section, savedPlaces.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (savedPlaces.isEmpty()) {
                Text(
                    text = stringResource(R.string.stores_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                savedPlaces.forEach { place ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (place.isExcluded) Icons.Default.Block else place.category.icon(),
                            contentDescription = null,
                            tint = if (place.isExcluded) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = place.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (place.isExcluded) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (place.isExcluded) {
                                    stringResource(R.string.stores_excluded_badge)
                                } else {
                                    stringResource(place.category.labelRes())
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = if (place.isExcluded) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        if (!place.isExcluded) {
                            Switch(
                                checked = place.isEnabled,
                                onCheckedChange = {
                                    scope.launch { repository.togglePlaceEnabled(place.id) }
                                }
                            )
                        }
                        var storeMenuExpanded by remember(place.id) { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { storeMenuExpanded = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = stringResource(R.string.cd_more_options),
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            DropdownMenu(
                                expanded = storeMenuExpanded,
                                onDismissRequest = { storeMenuExpanded = false }
                            ) {
                                if (!place.isExcluded) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.stores_test_alert)) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.NotificationsActive,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        },
                                        onClick = {
                                            storeMenuExpanded = false
                                            ensurePermissionsAndRun {
                                                scope.launch {
                                                    val matching = repository.getActionableNotesForPlace(place)
                                                    if (matching.isEmpty()) {
                                                        statusMessage = resources.getString(
                                                            R.string.stores_test_no_lists,
                                                            resources.getString(place.category.labelRes())
                                                        )
                                                    } else {
                                                        matching.take(2).forEach { note ->
                                                            NotificationHelper.showStoreArrivalNotification(
                                                                context = context,
                                                                placeName = place.name,
                                                                note = note
                                                            )
                                                        }
                                                        statusMessage = resources.getString(R.string.stores_test_sent)
                                                    }
                                                }
                                            }
                                        }
                                    )
                                }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            stringResource(
                                                if (place.isExcluded) R.string.cd_unexclude_store else R.string.cd_exclude_store
                                            )
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Block,
                                            contentDescription = null,
                                            tint = if (place.isExcluded) {
                                                MaterialTheme.colorScheme.error
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            }
                                        )
                                    },
                                    onClick = {
                                        storeMenuExpanded = false
                                        scope.launch { repository.togglePlaceExcluded(place.id) }
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = stringResource(R.string.swipe_delete),
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    },
                                    onClick = {
                                        storeMenuExpanded = false
                                        pendingDeletePlaceId = place.id
                                    }
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            // Category selector for discovering/saving places
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NoteCategory.selectablePlaceCategories.forEach { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = {
                            selectedCategory = category
                            discoveredStores = emptyList()
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = category.icon(),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(stringResource(category.labelRes())) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { runFindNearby() },
                    enabled = !isSearching,
                    modifier = Modifier.weight(1f)
                ) {
                    if (isSearching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.stores_searching))
                    } else {
                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.stores_find_nearby))
                    }
                }
                OutlinedButton(onClick = { runSaveCurrentLocation() }) {
                    Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.stores_save_here))
                }
            }

            if (hasForegroundPerm && !hasBackgroundPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.stores_background_permission_hint),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        TextButton(
                            onClick = {
                                showBgLocationDisclosure = true
                            }
                        ) {
                            Text(stringResource(R.string.stores_grant_background))
                        }
                    }
                }
            }

            statusMessage?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            if (discoveredStores.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.stores_nearby_results),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(
                        onClick = {
                            scope.launch {
                                val toSave = discoveredStores.map { store ->
                                    SavedPlace(
                                        name = store.name,
                                        category = store.category,
                                        latitude = store.latitude,
                                        longitude = store.longitude
                                    )
                                }
                                repository.savePlaces(toSave)
                                discoveredStores = emptyList()
                            }
                        }
                    ) {
                        Text(stringResource(R.string.stores_add_all))
                    }
                }

                discoveredStores.take(10).forEach { store ->
                    val distanceText = if (store.distanceMeters < 1000) {
                        stringResource(R.string.stores_distance_m, store.distanceMeters)
                    } else {
                        stringResource(R.string.stores_distance_km, store.distanceMeters / 1000f)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = store.name,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = distanceText,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = {
                                scope.launch {
                                    repository.savePlace(
                                        SavedPlace(
                                            name = store.name,
                                            category = store.category,
                                            latitude = store.latitude,
                                            longitude = store.longitude
                                        )
                                    )
                                    discoveredStores = discoveredStores.filterNot {
                                        it.name == store.name && it.latitude == store.latitude
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = stringResource(R.string.action_add),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }

    if (pendingDeletePlaceId != null) {
        val deleteId = pendingDeletePlaceId!!
        AlertDialog(
            onDismissRequest = { pendingDeletePlaceId = null },
            title = { Text(stringResource(R.string.swipe_delete)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeletePlaceId = null
                        scope.launch { repository.deletePlace(deleteId) }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.swipe_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePlaceId = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showBgLocationDisclosure && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        AlertDialog(
            onDismissRequest = { showBgLocationDisclosure = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.MyLocation,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text(stringResource(R.string.bg_location_disclosure_title)) },
            text = {
                Text(
                    text = stringResource(R.string.bg_location_disclosure_body),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBgLocationDisclosure = false
                        bgLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    }
                ) {
                    Text(stringResource(R.string.bg_location_disclosure_accept))
                }
            },
            dismissButton = {
                TextButton(onClick = { showBgLocationDisclosure = false }) {
                    Text(stringResource(R.string.bg_location_disclosure_decline))
                }
            }
        )
    }

    pendingSaveHereCoords?.let { (lat, lon) ->
        var placeName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingSaveHereCoords = null },
            title = { Text(stringResource(R.string.stores_save_here_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = placeName,
                    onValueChange = { placeName = it },
                    placeholder = { Text(stringResource(R.string.stores_name_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = placeName.trim()
                        if (trimmed.isNotEmpty()) {
                            scope.launch {
                                repository.savePlace(
                                    SavedPlace(
                                        name = trimmed,
                                        category = selectedCategory,
                                        latitude = lat,
                                        longitude = lon
                                    )
                                )
                            }
                            pendingSaveHereCoords = null
                        }
                    },
                    enabled = placeName.isNotBlank()
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingSaveHereCoords = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}
