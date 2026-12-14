package app.samlist.ui.home

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SettingsBrightness
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.samlist.R
import app.samlist.SharedIncomingText
import app.samlist.data.location.NearbyStoreFinder
import app.samlist.data.location.StoreGeofenceManager
import app.samlist.data.markdown.ListInputParser
import app.samlist.data.model.DriveAccountState
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteCollection
import app.samlist.data.model.NoteType
import app.samlist.data.model.ShareDirection
import app.samlist.data.model.SyncStatus
import app.samlist.data.repository.NoteRepository
import app.samlist.data.update.AppUpdateChecker
import app.samlist.data.update.AppUpdateInfo
import app.samlist.ui.common.AppLanguage
import app.samlist.ui.common.AppThemeMode
import app.samlist.ui.common.ThemePreferences
import app.samlist.ui.common.cardContainerColor
import app.samlist.ui.common.formatRelativeTimestamp
import app.samlist.ui.common.formatReminderTime
import app.samlist.ui.common.icon
import app.samlist.ui.common.labelRes
import app.samlist.ui.places.SavedStoresBottomSheet
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    repository: NoteRepository,
    geofenceManager: StoreGeofenceManager,
    nearbyStoreFinder: NearbyStoreFinder,
    themePreferences: ThemePreferences,
    appUpdateChecker: AppUpdateChecker,
    isOnline: Boolean,
    pendingSharedText: SharedIncomingText?,
    onConsumeSharedText: () -> Unit,
    onOpenNote: (String) -> Unit,
    onOpenCollection: (String) -> Unit,
    onConnectGoogleDrive: () -> Unit,
    onDisconnectGoogleDrive: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current

    var showCreateSheet by remember { mutableStateOf(false) }
    var showCreateCollectionDialog by remember { mutableStateOf(false) }
    var showDriveSheet by remember { mutableStateOf(false) }
    var showLanguageSheet by remember { mutableStateOf(false) }
    var showStoresSheet by remember { mutableStateOf(false) }
    var isManualRefreshing by remember { mutableStateOf(false) }
    val onboardingPrefs = remember(context) {
        context.getSharedPreferences("samlist_app_prefs", android.content.Context.MODE_PRIVATE)
    }
    var dismissedDriveOnboarding by remember {
        mutableStateOf(onboardingPrefs.getBoolean("dismissed_drive_onboarding", false))
    }
    var archivedExpanded by remember { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<AppUpdateInfo?>(null) }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        availableUpdate = appUpdateChecker.checkForUpdate(context)
    }

    androidx.compose.runtime.LaunchedEffect(uiState.driveAccount.isSyncing) {
        if (!uiState.driveAccount.isSyncing) {
            isManualRefreshing = false
        }
    }

    val currentThemeMode by themePreferences.themeMode.collectAsStateWithLifecycle()

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                title = {
                    if (uiState.isSearchActive) {
                        OutlinedTextField(
                            value = uiState.searchQuery,
                            onValueChange = viewModel::updateSearchQuery,
                            placeholder = { Text(stringResource(R.string.search_placeholder)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                painter = painterResource(R.drawable.ic_launcher_foreground),
                                contentDescription = stringResource(R.string.app_name),
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            DriveStatusPill(
                                accountState = uiState.driveAccount,
                                onClick = { showDriveSheet = true }
                            )
                        }
                    }
                },
                actions = {
                    if (!uiState.isSearchActive && uiState.driveAccount.isConnected) {
                        IconButton(
                            onClick = viewModel::syncNow,
                            enabled = !uiState.driveAccount.isSyncing
                        ) {
                            Icon(
                                imageVector = Icons.Default.Sync,
                                contentDescription = stringResource(R.string.action_sync_drive)
                            )
                        }
                    }
                    if (!uiState.isSearchActive) {
                        IconButton(
                            onClick = {
                                val nextMode = when (currentThemeMode) {
                                    AppThemeMode.SYSTEM -> AppThemeMode.LIGHT
                                    AppThemeMode.LIGHT -> AppThemeMode.DARK
                                    AppThemeMode.DARK -> AppThemeMode.SYSTEM
                                }
                                themePreferences.setThemeMode(nextMode)
                            }
                        ) {
                            Icon(
                                imageVector = when (currentThemeMode) {
                                    AppThemeMode.LIGHT -> Icons.Default.LightMode
                                    AppThemeMode.DARK -> Icons.Default.DarkMode
                                    AppThemeMode.SYSTEM -> Icons.Default.SettingsBrightness
                                },
                                contentDescription = stringResource(R.string.theme_sheet_title)
                            )
                        }
                        IconButton(onClick = { showStoresSheet = true }) {
                            Icon(
                                imageVector = Icons.Default.Storefront,
                                contentDescription = stringResource(R.string.action_saved_stores)
                            )
                        }
                        IconButton(onClick = { showLanguageSheet = true }) {
                            Icon(
                                imageVector = Icons.Default.Language,
                                contentDescription = stringResource(R.string.action_appearance)
                            )
                        }
                    }
                    IconButton(onClick = { viewModel.setSearchActive(!uiState.isSearchActive) }) {
                        Icon(
                            imageVector = if (uiState.isSearchActive) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = stringResource(
                                if (uiState.isSearchActive) R.string.action_close_search else R.string.action_search
                            )
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    showCreateSheet = true
                },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.action_new)) }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (!isOnline) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.WifiOff,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = stringResource(R.string.offline_pill_label),
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
            if (uiState.sharedCount > 0 && uiState.searchQuery.isBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilterChip(
                        selected = uiState.selectedTab == HomeTab.ALL,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.selectTab(HomeTab.ALL)
                        },
                        label = { Text(stringResource(R.string.filter_all_lists, uiState.totalCount)) }
                    )
                    FilterChip(
                        selected = uiState.selectedTab == HomeTab.SHARED,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.selectTab(
                                if (uiState.selectedTab == HomeTab.SHARED) HomeTab.ALL else HomeTab.SHARED
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Group,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(stringResource(R.string.filter_shared_only, uiState.sharedCount)) }
                    )
                }
            }
        PullToRefreshBox(
            isRefreshing = isManualRefreshing,
            onRefresh = {
                if (uiState.driveAccount.isConnected) {
                    isManualRefreshing = true
                    viewModel.syncNow { isManualRefreshing = false }
                } else {
                    showDriveSheet = true
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            AnimatedContent(
                targetState = uiState.selectedTab,
                transitionSpec = {
                    fadeIn(animationSpec = tween(180)) togetherWith fadeOut(animationSpec = tween(150))
                },
                label = "home_tab_transition"
            ) { currentTab ->
                val showArchivedSection = currentTab == HomeTab.ALL &&
                    uiState.archivedNotes.isNotEmpty() &&
                    uiState.searchQuery.isBlank()
                if (uiState.entries.isEmpty() && !showArchivedSection) {
                    EmptyState(
                        tab = currentTab,
                        isSearching = uiState.searchQuery.isNotBlank(),
                        showImportShared = currentTab == HomeTab.SHARED &&
                            uiState.driveAccount.isConnected &&
                            uiState.searchQuery.isBlank(),
                        onImportShared = {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://samlist.app/?import=1"))
                            )
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        availableUpdate?.let { update ->
                            item(key = "app_update_banner") {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.update_available_banner, update.latestVersion),
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(
                                            onClick = {
                                                context.startActivity(
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(update.downloadUrl))
                                                )
                                            }
                                        ) {
                                            Text(stringResource(R.string.update_download_action))
                                        }
                                        IconButton(
                                            onClick = {
                                                appUpdateChecker.dismissVersion(context, update.latestVersion)
                                                availableUpdate = null
                                            },
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = stringResource(R.string.action_close),
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (!uiState.driveAccount.isConnected && !dismissedDriveOnboarding && uiState.searchQuery.isBlank()) {
                            item(key = "drive_onboarding_card") {
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = stringResource(R.string.onboarding_drive_title),
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            IconButton(
                                                onClick = {
                                                    dismissedDriveOnboarding = true
                                                    onboardingPrefs.edit().putBoolean("dismissed_drive_onboarding", true).apply()
                                                },
                                                modifier = Modifier.size(36.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = stringResource(R.string.action_close),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = stringResource(R.string.onboarding_drive_body),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Button(onClick = onConnectGoogleDrive) {
                                            Icon(
                                                imageVector = Icons.Default.CloudSync,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(stringResource(R.string.onboarding_drive_connect))
                                        }
                                    }
                                }
                            }
                        }
                        items(uiState.entries, key = { it.stableKey }) { entry ->
                            when (entry) {
                                is HomeEntry.CollectionEntry -> {
                                    SwipeableCollectionItem(
                                        collection = entry.collection,
                                        childNotes = entry.childNotes,
                                        onOpen = { onOpenCollection(entry.collection.id) },
                                        onTogglePin = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            val willPin = !entry.collection.isPinned
                                            viewModel.toggleCollectionPin(entry.collection.id)
                                            scope.launch {
                                                snackbarHostState.currentSnackbarData?.dismiss()
                                                snackbarHostState.showSnackbar(
                                                    message = context.getString(
                                                        if (willPin) R.string.snackbar_note_pinned else R.string.snackbar_note_unpinned
                                                    ),
                                                    duration = SnackbarDuration.Short
                                                )
                                            }
                                        },
                                        onDelete = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            viewModel.deleteCollection(entry.collection.id) { deletedCol ->
                                                scope.launch {
                                                    snackbarHostState.currentSnackbarData?.dismiss()
                                                    val result = snackbarHostState.showSnackbar(
                                                        message = context.getString(R.string.snackbar_collection_deleted),
                                                        actionLabel = context.getString(R.string.action_undo),
                                                        duration = SnackbarDuration.Short
                                                    )
                                                    if (result == SnackbarResult.ActionPerformed) {
                                                        viewModel.restoreCollection(deletedCol)
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier.animateItem(
                                            placementSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMediumLow
                                            )
                                        )
                                    )
                                }

                                is HomeEntry.NoteEntry -> {
                                    val note = entry.note
                                    SwipeableNoteItem(
                                        note = note,
                                        onOpen = { onOpenNote(note.id) },
                                        onTogglePin = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            val willPin = !note.isPinned
                                            viewModel.togglePin(note.id)
                                            scope.launch {
                                                snackbarHostState.currentSnackbarData?.dismiss()
                                                snackbarHostState.showSnackbar(
                                                    message = context.getString(
                                                        if (willPin) R.string.snackbar_note_pinned else R.string.snackbar_note_unpinned
                                                    ),
                                                    duration = SnackbarDuration.Short
                                                )
                                            }
                                        },
                                        onDelete = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            viewModel.deleteNote(note.id) { deletedSnapshot ->
                                                scope.launch {
                                                    snackbarHostState.currentSnackbarData?.dismiss()
                                                    val result = snackbarHostState.showSnackbar(
                                                        message = context.getString(R.string.snackbar_note_deleted),
                                                        actionLabel = context.getString(R.string.action_undo),
                                                        duration = SnackbarDuration.Short
                                                    )
                                                    if (result == SnackbarResult.ActionPerformed) {
                                                        viewModel.restoreNote(deletedSnapshot)
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier.animateItem(
                                            placementSpec = spring(
                                                dampingRatio = Spring.DampingRatioNoBouncy,
                                                stiffness = Spring.StiffnessMediumLow
                                            )
                                        )
                                    )
                                }
                            }
                        }

                        if (showArchivedSection) {
                            item(key = "archived_section_header") {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp)
                                        .clickable { archivedExpanded = !archivedExpanded }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Archive,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = stringResource(R.string.home_archived_header, uiState.archivedNotes.size),
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                        }
                                        Icon(
                                            imageVector = if (archivedExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                            if (archivedExpanded) {
                                items(uiState.archivedNotes, key = { "arch_${it.id}" }) { note ->
                                    SwipeableNoteItem(
                                        note = note,
                                        onOpen = { onOpenNote(note.id) },
                                        onTogglePin = { viewModel.togglePin(note.id) },
                                        onDelete = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            viewModel.deleteNote(note.id) { deletedSnapshot ->
                                                scope.launch {
                                                    snackbarHostState.currentSnackbarData?.dismiss()
                                                    val result = snackbarHostState.showSnackbar(
                                                        message = context.getString(R.string.snackbar_note_deleted),
                                                        actionLabel = context.getString(R.string.action_undo),
                                                        duration = SnackbarDuration.Short
                                                    )
                                                    if (result == SnackbarResult.ActionPerformed) {
                                                        viewModel.restoreNote(deletedSnapshot)
                                                    }
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    if (showCreateSheet) {
        ModalBottomSheet(onDismissRequest = { showCreateSheet = false }) {
            Column(modifier = Modifier.padding(bottom = 28.dp)) {
                Text(
                    text = stringResource(R.string.create_sheet_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
                CreateTypeOption(
                    icon = Icons.Default.Checklist,
                    title = stringResource(R.string.note_type_checklist),
                    subtitle = stringResource(R.string.create_checklist_subtitle),
                    onClick = {
                        showCreateSheet = false
                        viewModel.createNote(NoteType.CHECKLIST, onOpenNote)
                    }
                )
                CreateTypeOption(
                    icon = Icons.AutoMirrored.Filled.FormatListBulleted,
                    title = stringResource(R.string.note_type_bullet),
                    subtitle = stringResource(R.string.create_bullet_subtitle),
                    onClick = {
                        showCreateSheet = false
                        viewModel.createNote(NoteType.BULLET_LIST, onOpenNote)
                    }
                )
                CreateTypeOption(
                    icon = Icons.AutoMirrored.Filled.Notes,
                    title = stringResource(R.string.note_type_text),
                    subtitle = stringResource(R.string.create_text_subtitle),
                    onClick = {
                        showCreateSheet = false
                        viewModel.createNote(NoteType.TEXT, onOpenNote)
                    }
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                CreateTypeOption(
                    icon = Icons.Default.CollectionsBookmark,
                    title = stringResource(R.string.create_collection_title),
                    subtitle = stringResource(R.string.create_collection_subtitle),
                    onClick = {
                        showCreateSheet = false
                        showCreateCollectionDialog = true
                    }
                )
                if (uiState.driveAccount.isConnected) {
                    CreateTypeOption(
                        icon = Icons.Default.FolderOpen,
                        title = stringResource(R.string.import_shared_title),
                        subtitle = stringResource(R.string.import_shared_body),
                        onClick = {
                            showCreateSheet = false
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://samlist.app/?import=1"))
                            )
                        }
                    )
                }
            }
        }
    }

    if (showCreateCollectionDialog) {
        var collectionName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateCollectionDialog = false },
            title = { Text(stringResource(R.string.collection_create_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = collectionName,
                    onValueChange = { collectionName = it },
                    placeholder = { Text(stringResource(R.string.collection_name_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = collectionName.trim()
                        if (trimmed.isNotEmpty()) {
                            showCreateCollectionDialog = false
                            viewModel.createCollection(trimmed, onOpenCollection)
                        }
                    },
                    enabled = collectionName.isNotBlank()
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateCollectionDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showDriveSheet) {
        DriveSyncBottomSheet(
            accountState = uiState.driveAccount,
            onConnect = {
                showDriveSheet = false
                onConnectGoogleDrive()
            },
            onSyncNow = viewModel::syncNow,
            onDisconnect = {
                showDriveSheet = false
                onDisconnectGoogleDrive()
            },
            onDismiss = { showDriveSheet = false }
        )
    }

    if (showLanguageSheet) {
        AppearanceAndLanguageBottomSheet(
            currentThemeMode = currentThemeMode,
            onSelectTheme = { themePreferences.setThemeMode(it) },
            onDismiss = { showLanguageSheet = false }
        )
    }

    if (pendingSharedText != null) {
        ReceiveSharedTextBottomSheet(
            shared = pendingSharedText,
            existingNotes = uiState.allNotes,
            onAddToExisting = { noteId ->
                val raw = pendingSharedText.text
                onConsumeSharedText()
                viewModel.appendSharedTextToNote(noteId, raw, onOpenNote)
            },
            onCreateChecklist = {
                val subject = pendingSharedText.subject
                val raw = pendingSharedText.text
                onConsumeSharedText()
                viewModel.createNoteFromSharedText(NoteType.CHECKLIST, subject, raw, onOpenNote)
            },
            onCreateTextNote = {
                val subject = pendingSharedText.subject
                val raw = pendingSharedText.text
                onConsumeSharedText()
                viewModel.createNoteFromSharedText(NoteType.TEXT, subject, raw, onOpenNote)
            },
            onDismiss = onConsumeSharedText
        )
    }

    if (showStoresSheet) {
        SavedStoresBottomSheet(
            repository = repository,
            geofenceManager = geofenceManager,
            nearbyStoreFinder = nearbyStoreFinder,
            onDismiss = { showStoresSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeableNoteItem(
    note: Note,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    onTogglePin()
                    false // Spring card back into place after toggling pin
                }
                SwipeToDismissBoxValue.EndToStart -> {
                    onDelete()
                    false
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        }
    )

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val bgColor by animateColorAsState(
                targetValue = when (direction) {
                    SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.primaryContainer
                    SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.errorContainer
                    SwipeToDismissBoxValue.Settled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                },
                label = "swipe_bg"
            )
            val contentColor = when (direction) {
                SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.onPrimaryContainer
                SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.onErrorContainer
                SwipeToDismissBoxValue.Settled -> MaterialTheme.colorScheme.onSurfaceVariant
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(16.dp))
                    .background(bgColor)
                    .padding(horizontal = 20.dp),
                contentAlignment = when (direction) {
                    SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
                    else -> Alignment.CenterStart
                }
            ) {
                when (direction) {
                    SwipeToDismissBoxValue.StartToEnd -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PushPin,
                                contentDescription = null,
                                tint = contentColor
                            )
                            Text(
                                text = stringResource(if (note.isPinned) R.string.swipe_unpin else R.string.swipe_pin),
                                style = MaterialTheme.typography.titleMedium,
                                color = contentColor
                            )
                        }
                    }

                    SwipeToDismissBoxValue.EndToStart -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.swipe_delete),
                                style = MaterialTheme.typography.titleMedium,
                                color = contentColor
                            )
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = null,
                                tint = contentColor
                            )
                        }
                    }

                    SwipeToDismissBoxValue.Settled -> Unit
                }
            }
        }
    ) {
        NoteCard(
            note = note,
            onClick = onOpen,
            onTogglePin = onTogglePin
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SwipeableCollectionItem(
    collection: NoteCollection,
    childNotes: List<Note>,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    onTogglePin()
                    false
                }
                SwipeToDismissBoxValue.EndToStart -> {
                    onDelete()
                    false
                }
                SwipeToDismissBoxValue.Settled -> false
            }
        }
    )

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        backgroundContent = {
            val direction = dismissState.dismissDirection
            val bgColor by animateColorAsState(
                targetValue = when (direction) {
                    SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.primaryContainer
                    SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.errorContainer
                    SwipeToDismissBoxValue.Settled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                },
                label = "col_swipe_bg"
            )
            val contentColor = when (direction) {
                SwipeToDismissBoxValue.StartToEnd -> MaterialTheme.colorScheme.onPrimaryContainer
                SwipeToDismissBoxValue.EndToStart -> MaterialTheme.colorScheme.onErrorContainer
                SwipeToDismissBoxValue.Settled -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(16.dp))
                    .background(bgColor)
                    .padding(horizontal = 20.dp),
                contentAlignment = when (direction) {
                    SwipeToDismissBoxValue.EndToStart -> Alignment.CenterEnd
                    else -> Alignment.CenterStart
                }
            ) {
                when (direction) {
                    SwipeToDismissBoxValue.StartToEnd -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.PushPin, contentDescription = null, tint = contentColor)
                            Text(
                                text = stringResource(if (collection.isPinned) R.string.swipe_unpin else R.string.swipe_pin),
                                style = MaterialTheme.typography.titleMedium,
                                color = contentColor
                            )
                        }
                    }
                    SwipeToDismissBoxValue.EndToStart -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.swipe_delete),
                                style = MaterialTheme.typography.titleMedium,
                                color = contentColor
                            )
                            Icon(Icons.Default.Delete, contentDescription = null, tint = contentColor)
                        }
                    }
                    SwipeToDismissBoxValue.Settled -> Unit
                }
            }
        }
    ) {
        CollectionCard(
            collection = collection,
            childNotes = childNotes,
            onClick = onOpen,
            onTogglePin = onTogglePin
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CollectionCard(
    collection: NoteCollection,
    childNotes: List<Note>,
    onClick: () -> Unit,
    onTogglePin: () -> Unit
) {
    val context = LocalContext.current
    val cardBg by animateColorAsState(
        targetValue = collection.color.cardContainerColor(),
        animationSpec = tween(250),
        label = "col_card_bg"
    )
    val borderColor = if (collection.shareDirection == ShareDirection.SHARED_WITH_ME) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
        border = BorderStroke(1.5.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    contentColor = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CollectionsBookmark,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(6.dp)
                            .size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = collection.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when (childNotes.size) {
                            0 -> stringResource(R.string.collection_empty_card)
                            1 -> stringResource(R.string.collection_lists_count_one)
                            else -> stringResource(R.string.collection_lists_count_many, childNotes.size)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (collection.isPinned) {
                    IconButton(onClick = onTogglePin, modifier = Modifier.size(28.dp)) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = stringResource(R.string.cd_pinned),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (childNotes.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    childNotes.take(4).forEach { child ->
                        Surface(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = when (child.type) {
                                        NoteType.CHECKLIST -> Icons.Default.Checklist
                                        NoteType.BULLET_LIST -> Icons.AutoMirrored.Filled.FormatListBulleted
                                        NoteType.TEXT -> Icons.AutoMirrored.Filled.Notes
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = child.title.ifBlank {
                                        stringResource(child.type.labelRes())
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (collection.isShared) {
                    CollectionShareBadge(collection = collection)
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }
                val latestTs = maxOf(collection.updatedAt, childNotes.maxOfOrNull { it.updatedAt } ?: 0L)
                Text(
                    text = formatRelativeTimestamp(context, latestTs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                )
            }
        }
    }
}

@Composable
private fun CollectionShareBadge(collection: NoteCollection) {
    val isSharedWithMe = collection.shareDirection == ShareDirection.SHARED_WITH_ME
    val label = if (isSharedWithMe) {
        stringResource(
            R.string.badge_shared_by,
            collection.ownerName ?: stringResource(R.string.badge_collaborator_fallback)
        )
    } else {
        when (collection.sharedWith.size) {
            0 -> stringResource(R.string.badge_shared_generic)
            1 -> stringResource(R.string.badge_shared_with_one, collection.sharedWith.first())
            else -> stringResource(
                R.string.badge_shared_with_more,
                collection.sharedWith.first(),
                collection.sharedWith.size - 1
            )
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(Icons.Default.Group, contentDescription = null, modifier = Modifier.size(14.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AppearanceAndLanguageBottomSheet(
    currentThemeMode: AppThemeMode,
    onSelectTheme: (AppThemeMode) -> Unit,
    onDismiss: () -> Unit
) {
    val currentLanguage = remember { AppLanguage.current() }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(bottom = 28.dp)) {
            Text(
                text = stringResource(R.string.theme_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
            )
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppThemeMode.entries.forEach { mode ->
                    val icon = when (mode) {
                        AppThemeMode.SYSTEM -> Icons.Default.SettingsBrightness
                        AppThemeMode.LIGHT -> Icons.Default.LightMode
                        AppThemeMode.DARK -> Icons.Default.DarkMode
                    }
                    FilterChip(
                        selected = mode == currentThemeMode,
                        onClick = { onSelectTheme(mode) },
                        label = { Text(stringResource(mode.labelRes())) },
                        leadingIcon = {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
            Text(
                text = stringResource(R.string.language_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            AppLanguage.entries.forEach { option ->
                val isSelected = option == currentLanguage
                ListItem(
                    headlineContent = {
                        Text(
                            text = stringResource(option.labelRes),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    },
                    trailingContent = {
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    modifier = Modifier.clickable {
                        onDismiss()
                        AppLanguage.apply(option)
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReceiveSharedTextBottomSheet(
    shared: SharedIncomingText,
    existingNotes: List<Note>,
    onAddToExisting: (String) -> Unit,
    onCreateChecklist: () -> Unit,
    onCreateTextNote: () -> Unit,
    onDismiss: () -> Unit
) {
    val parsedItems = remember(shared.text) { ListInputParser.splitPastedItems(shared.text) }
    val itemCount = parsedItems.size.coerceAtLeast(1)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(bottom = 28.dp)) {
            Text(
                text = stringResource(R.string.receive_share_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
            )
            Text(
                text = if (itemCount == 1) {
                    stringResource(R.string.receive_share_subtitle_one)
                } else {
                    stringResource(R.string.receive_share_subtitle_many, itemCount)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text(
                    text = shared.text.take(220),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(12.dp)
                )
            }
            CreateTypeOption(
                icon = Icons.Default.Checklist,
                title = stringResource(R.string.receive_share_new_checklist),
                subtitle = shared.subject ?: parsedItems.firstOrNull().orEmpty(),
                onClick = onCreateChecklist
            )
            CreateTypeOption(
                icon = Icons.AutoMirrored.Filled.Notes,
                title = stringResource(R.string.receive_share_new_text),
                subtitle = stringResource(R.string.create_text_subtitle),
                onClick = onCreateTextNote
            )
            if (existingNotes.isNotEmpty()) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = stringResource(R.string.receive_share_add_to_existing),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                ) {
                    items(existingNotes, key = { it.id }) { note ->
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = note.title.ifBlank {
                                        stringResource(
                                            R.string.untitled_note,
                                            stringResource(note.type.labelRes()).lowercase()
                                        )
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            supportingContent = {
                                Text(stringResource(note.type.labelRes()))
                            },
                            leadingContent = {
                                Icon(
                                    imageVector = when (note.type) {
                                        NoteType.CHECKLIST -> Icons.Default.Checklist
                                        NoteType.BULLET_LIST -> Icons.AutoMirrored.Filled.FormatListBulleted
                                        NoteType.TEXT -> Icons.AutoMirrored.Filled.Notes
                                    },
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            },
                            modifier = Modifier.clickable { onAddToExisting(note.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DriveStatusPill(
    accountState: DriveAccountState,
    onClick: () -> Unit
) {
    val hasError = accountState.lastError != null
    val containerColor by animateColorAsState(
        targetValue = when {
            hasError -> MaterialTheme.colorScheme.errorContainer
            accountState.isConnected -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surfaceVariant
        },
        label = "drive_pill_bg"
    )
    val contentColor = when {
        hasError -> MaterialTheme.colorScheme.onErrorContainer
        accountState.isConnected -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (accountState.isSyncing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 2.dp,
                    color = contentColor
                )
            } else {
                Icon(
                    imageVector = when {
                        hasError -> Icons.Default.SyncProblem
                        accountState.isConnected -> Icons.Default.CloudDone
                        else -> Icons.Default.CloudOff
                    },
                    contentDescription = null,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = stringResource(
                    when {
                        accountState.isSyncing -> R.string.drive_status_syncing
                        hasError -> R.string.drive_status_issue
                        accountState.isConnected -> R.string.drive_status_connected
                        else -> R.string.drive_status_connect
                    }
                ),
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DriveSyncBottomSheet(
    accountState: DriveAccountState,
    onConnect: () -> Unit,
    onSyncNow: () -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (accountState.isConnected) Icons.Default.CloudSync else Icons.Default.CloudOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = stringResource(R.string.drive_sheet_title),
                    style = MaterialTheme.typography.titleMedium
                )
            }

            if (accountState.isConnected) {
                Text(
                    text = if (!accountState.email.isNullOrBlank()) {
                        stringResource(R.string.drive_connected_as, accountState.email)
                    } else {
                        stringResource(R.string.drive_connected_plain)
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                accountState.lastSyncedAt?.let { ts ->
                    val formatted = remember(ts) {
                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ts))
                    }
                    Text(
                        text = stringResource(R.string.drive_last_synced, formatted),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.drive_connect_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            accountState.lastError?.let { error ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (accountState.isConnected) {
                    Button(
                        onClick = onSyncNow,
                        enabled = !accountState.isSyncing,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            stringResource(
                                if (accountState.isSyncing) R.string.drive_status_syncing else R.string.action_sync_now
                            )
                        )
                    }
                    OutlinedButton(onClick = onDisconnect) {
                        Text(stringResource(R.string.action_disconnect))
                    }
                } else {
                    Button(
                        onClick = onConnect,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.action_connect_drive))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoteCard(
    note: Note,
    onClick: () -> Unit,
    onTogglePin: () -> Unit
) {
    val context = LocalContext.current
    val typeLabel = stringResource(note.type.labelRes())
    val cardBg by animateColorAsState(
        targetValue = note.color.cardContainerColor(),
        animationSpec = tween(250),
        label = "card_color"
    )
    val borderColor = when {
        note.hasConflict -> MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
        note.isShared -> MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
        border = BorderStroke(if (note.isShared || note.hasConflict) 1.5.dp else 1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = if (note.isShared) 2.dp else 1.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = when (note.type) {
                        NoteType.CHECKLIST -> Icons.Default.Checklist
                        NoteType.BULLET_LIST -> Icons.AutoMirrored.Filled.FormatListBulleted
                        NoteType.TEXT -> Icons.AutoMirrored.Filled.Notes
                    },
                    contentDescription = typeLabel,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = note.title.ifBlank {
                        stringResource(R.string.untitled_note, typeLabel.lowercase())
                    },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (note.syncStatus == SyncStatus.PENDING_UPLOAD) {
                    Icon(
                        imageVector = Icons.Default.CloudSync,
                        contentDescription = stringResource(R.string.cd_pending_sync),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .size(16.dp)
                    )
                }
                if (note.isPinned) {
                    IconButton(
                        onClick = onTogglePin,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = stringResource(R.string.cd_pinned),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            NotePreviewContent(note = note)

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    if (note.isShared) {
                        ShareBadge(note = note)
                    }
                    if (note.category != NoteCategory.NONE) {
                        CategoryBadge(
                            category = note.category,
                            locationAlertEnabled = note.locationAlertEnabled
                        )
                    }
                    if (note.hasActiveReminder) {
                        ReminderBadge(timestampMs = note.reminderAt!!)
                    }
                    if (note.hasConflict) {
                        StatusChip(
                            icon = Icons.Default.SyncProblem,
                            label = stringResource(R.string.badge_sync_conflict)
                        )
                    } else if (note.parsedContent.hasWarnings) {
                        StatusChip(
                            icon = Icons.Default.Warning,
                            label = stringResource(R.string.badge_format_warning)
                        )
                    }
                }
                Text(
                    text = formatRelativeTimestamp(context, note.updatedAt),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun CategoryBadge(
    category: NoteCategory,
    locationAlertEnabled: Boolean
) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = category.icon(),
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = stringResource(category.labelRes()),
                style = MaterialTheme.typography.labelMedium
            )
            if (locationAlertEnabled) {
                Icon(
                    imageVector = Icons.Default.Storefront,
                    contentDescription = stringResource(R.string.reminder_active_chip),
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }
}

@Composable
private fun ReminderBadge(timestampMs: Long) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.NotificationsActive,
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = remember(timestampMs) { formatReminderTime(timestampMs) },
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@Composable
private fun StatusChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@Composable
private fun NotePreviewContent(note: Note) {
    val parsed = note.parsedContent
    if (parsed.isCorrupted) {
        Text(
            text = stringResource(R.string.corrupted_preview),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
        return
    }

    when (note.type) {
        NoteType.CHECKLIST -> {
            val items = parsed.items
            if (items.isEmpty()) {
                Text(
                    text = stringResource(R.string.empty_checklist),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val previewItems = items.sortedBy { it.isChecked }.take(4)
                val doneCount = items.count { it.isChecked }
                val progress by animateFloatAsState(
                    targetValue = doneCount.toFloat() / items.size.coerceAtLeast(1).toFloat(),
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "checklist_progress"
                )

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    previewItems.forEach { item ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = if (item.isChecked) {
                                    Icons.Default.CheckBox
                                } else {
                                    Icons.Default.CheckBoxOutlineBlank
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (item.isChecked) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = item.text,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    textDecoration = if (item.isChecked) {
                                        TextDecoration.LineThrough
                                    } else {
                                        TextDecoration.None
                                    }
                                ),
                                color = if (item.isChecked) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        strokeCap = StrokeCap.Round,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    )

                    val remaining = items.size - previewItems.size
                    val summary = if (remaining > 0) {
                        stringResource(R.string.checklist_more_and_done, remaining, doneCount, items.size)
                    } else {
                        stringResource(R.string.checklist_done_summary, doneCount, items.size)
                    }
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        NoteType.BULLET_LIST -> {
            val items = parsed.items
            if (items.isEmpty()) {
                Text(
                    text = stringResource(R.string.empty_list),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items.take(4).forEach { item ->
                        Text(
                            text = "•  ${item.text}",
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (items.size > 4) {
                        Text(
                            text = stringResource(R.string.more_items_count, items.size - 4),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        NoteType.TEXT -> {
            val text = parsed.plainText.trim()
            Text(
                text = text.ifEmpty { stringResource(R.string.empty_note) },
                style = MaterialTheme.typography.bodyMedium,
                color = if (text.isEmpty()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ShareBadge(note: Note) {
    val isSharedWithMe = note.shareDirection == ShareDirection.SHARED_WITH_ME
    val label = if (isSharedWithMe) {
        stringResource(
            R.string.badge_shared_by,
            note.ownerName ?: stringResource(R.string.badge_collaborator_fallback)
        )
    } else {
        when (note.sharedWith.size) {
            0 -> stringResource(R.string.badge_shared_generic)
            1 -> stringResource(R.string.badge_shared_with_one, note.sharedWith.first())
            else -> stringResource(
                R.string.badge_shared_with_more,
                note.sharedWith.first(),
                note.sharedWith.size - 1
            )
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(8.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Group,
                contentDescription = null,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CreateTypeOption(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    ListItem(
        headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
        supportingContent = { Text(subtitle, style = MaterialTheme.typography.bodyMedium) },
        leadingContent = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        modifier = Modifier.clickable(onClick = onClick)
    )
}

@Composable
private fun EmptyState(
    tab: HomeTab,
    isSearching: Boolean,
    showImportShared: Boolean = false,
    onImportShared: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(
                    when {
                        isSearching -> R.string.empty_search_title
                        tab == HomeTab.SHARED -> R.string.empty_shared_title
                        tab == HomeTab.PERSONAL -> R.string.empty_personal_title
                        else -> R.string.empty_all_title
                    }
                ),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(
                    when {
                        isSearching -> R.string.empty_search_body
                        tab == HomeTab.SHARED -> R.string.empty_shared_body
                        else -> R.string.empty_create_body
                    }
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (showImportShared) {
                Spacer(modifier = Modifier.height(16.dp))
                OutlinedButton(onClick = onImportShared) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.import_shared_button))
                }
            }
        }
    }
}
