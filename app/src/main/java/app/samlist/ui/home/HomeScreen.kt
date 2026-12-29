package app.samlist.ui.home

import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import app.samlist.util.quietly
import android.content.Intent
import android.net.Uri
import app.samlist.BuildConfig
import app.samlist.SamlistApplication
import app.samlist.data.remote.CloudProvider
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsBrightness
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.StarOutline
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
import androidx.compose.material3.ListItemDefaults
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
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.samlist.R
import app.samlist.ui.common.ArchivedMessage
import app.samlist.ui.common.activeCloudName
import app.samlist.ui.common.shareJoinErrorMessage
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
import app.samlist.data.repository.CollectionLinkManager
import app.samlist.ui.common.DeleteCollectionDialog
import app.samlist.ui.common.DeleteListDialog
import app.samlist.ui.common.LeaveCollectionDialog
import app.samlist.ui.common.AppLanguage
import app.samlist.ui.common.AppThemeMode
import app.samlist.ui.common.ThemePreferences
import app.samlist.ui.common.accentDotColor
import app.samlist.ui.common.cardContainerColor
import app.samlist.ui.common.formatRelativeTimestamp
import app.samlist.ui.common.formatReminderTime
import app.samlist.ui.common.icon
import app.samlist.ui.common.labelRes
import app.samlist.ui.places.SavedStoresBottomSheet
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.Download
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    onDisconnectGoogleDrive: () -> Unit,
    openCloudSheetRequested: Boolean = false,
    onCloudSheetRequestConsumed: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val resources = LocalResources.current
    ArchivedMessage(viewModel.justArchived, snackbarHostState, viewModel::archivedMessageShown) {
        // Back to the list you were in, as on the web
        viewModel.undoArchive(it, onOpenNote)
    }

    var showCreateSheet by remember { mutableStateOf(false) }
    var showCreateCollectionDialog by remember { mutableStateOf(false) }
    var deleteSharedCollection by remember { mutableStateOf<NoteCollection?>(null) }
    var leaveCollection by remember { mutableStateOf<NoteCollection?>(null) }
    var deleteQuestion by remember { mutableStateOf<NoteRepository.DeleteQuestion?>(null) }
    val deleteWithUndo = { noteId: String ->
        viewModel.deleteNote(noteId) { deletedSnapshot ->
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                val result = snackbarHostState.showSnackbar(
                    message = resources.getString(R.string.snackbar_note_deleted),
                    actionLabel = resources.getString(R.string.action_undo),
                    duration = SnackbarDuration.Long
                )
                if (result == SnackbarResult.ActionPerformed) viewModel.restoreNote(deletedSnapshot)
            }
        }
    }
    // Others have it too: ask first, saying what happens to them. Otherwise undo is enough
    val askDelete = { note: Note ->
        scope.launch {
            val question = viewModel.deleteQuestion(note.id)
            if (question == null || question.effect == NoteRepository.DeleteEffect.ONLY_MINE) deleteWithUndo(note.id) else deleteQuestion = question
        }
        Unit
    }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) scope.launch {
            val saved = runCatching {
                val text = viewModel.backupText()
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(text.toByteArray()) }
                }
            }.isSuccess
            snackbarHostState.showSnackbar(resources.getString(if (saved) R.string.export_done else R.string.export_failed))
        }
    }
    var showDriveSheet by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(openCloudSheetRequested) {
        if (openCloudSheetRequested) {
            showDriveSheet = true
            onCloudSheetRequestConsumed()
        }
    }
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

    androidx.activity.compose.BackHandler(enabled = uiState.isSearchActive) {
        viewModel.setSearchActive(false)
    }

    Scaffold(
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.imePadding()
            )
        },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                title = {
                    if (uiState.isSearchActive) {
                        val searchFocusRequester = remember { FocusRequester() }
                        androidx.compose.runtime.LaunchedEffect(Unit) {
                            searchFocusRequester.requestFocus()
                        }
                        OutlinedTextField(
                            value = uiState.searchQuery,
                            onValueChange = viewModel::updateSearchQuery,
                            placeholder = { Text(stringResource(R.string.search_placeholder)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            trailingIcon = {
                                if (uiState.searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { viewModel.updateSearchQuery("") }) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.action_close),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchFocusRequester)
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Image(
                                painter = painterResource(R.drawable.ic_launcher_foreground),
                                contentDescription = stringResource(R.string.app_name),
                                modifier = Modifier.size(34.dp)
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
                                contentDescription = stringResource(R.string.action_sync_drive, activeCloudName())
                            )
                        }
                    }
                    if (!uiState.isSearchActive) {
                        IconButton(onClick = { showStoresSheet = true }) {
                            Icon(
                                imageVector = Icons.Default.Storefront,
                                contentDescription = stringResource(R.string.action_saved_stores)
                            )
                        }
                        IconButton(onClick = { showLanguageSheet = true }) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = stringResource(R.string.action_settings)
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
                // The button's text isn't read out by screen readers, only the icon's description
                icon = { Icon(Icons.Default.Add, contentDescription = stringResource(R.string.action_new)) },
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
            uiState.quickTargetNote?.let { target ->
                if (uiState.searchQuery.isBlank()) {
                    var quickDraft by androidx.compose.runtime.saveable.rememberSaveable(target.id) { mutableStateOf("") }
                    val targetTitle = target.title.ifBlank { stringResource(target.type.labelRes()) }
                    val submitQuickAdd = {
                        val trimmed = quickDraft.trim()
                        if (trimmed.isNotEmpty()) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            quickDraft = ""
                            viewModel.quickAddToNote(target.id, trimmed) { res ->
                                scope.launch {
                                    snackbarHostState.currentSnackbarData?.dismiss()
                                    val msg = when {
                                        res.addedCount > 1 -> resources.getString(R.string.snackbar_items_pasted, res.addedCount)
                                        res.reUncheckedName != null -> resources.getString(R.string.snackbar_unchecked_readded, res.reUncheckedName)
                                        res.addedCount > 0 -> resources.getString(R.string.snackbar_quick_added, targetTitle)
                                        res.duplicateName != null -> resources.getString(R.string.snackbar_already_on_list, res.duplicateName)
                                        else -> null
                                    }
                                    if (msg != null) {
                                        val action = if (res.addedCount > 0) resources.getString(R.string.action_open) else null
                                        val snackRes = snackbarHostState.showSnackbar(
                                            message = msg,
                                            actionLabel = action,
                                            duration = SnackbarDuration.Short
                                        )
                                        if (snackRes == SnackbarResult.ActionPerformed) {
                                            onOpenNote(target.id)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(target.color.accentDotColor())
                            )
                            BasicTextField(
                                value = quickDraft,
                                onValueChange = { incoming ->
                                    if (incoming.contains("\n")) {
                                        quickDraft = incoming
                                        submitQuickAdd()
                                    } else {
                                        quickDraft = incoming
                                    }
                                },
                                // Multi-line with a real Enter key so the keyboard autocorrects the last word; the
                                // "\n" Enter types submits (above)
                                singleLine = false,
                                maxLines = 2,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
                                keyboardActions = KeyboardActions(onDone = { submitQuickAdd() }),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 8.dp),
                                decorationBox = { inner ->
                                    if (quickDraft.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.quick_capture_placeholder, targetTitle),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    inner()
                                }
                            )
                            if (quickDraft.isNotBlank()) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clickable(onClick = submitQuickAdd)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Default.Add,
                                            contentDescription = stringResource(R.string.cd_quick_add),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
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
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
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
                                                // A phone without a browser can't open it
                                                quietly {
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.downloadUrl)))
                                                }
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
                                        // Opens the provider chooser (Google Drive / Dropbox), like the header pill
                                        Button(onClick = { showDriveSheet = true }) {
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
                        // While searching, everything found is one list
                        val sections = if (uiState.searchQuery.isBlank()) uiState.entries.groupBy { it.section } else mapOf(null to uiState.entries)
                        sections.forEach { (section, entries) ->
                            if (section != null && sections.size > 1) {
                                item(key = "section_$section") { SectionTitle(section) }
                            }
                            items(entries, key = { it.stableKey }) { entry ->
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
                                                        message = resources.getString(
                                                            if (willPin) R.string.snackbar_note_pinned else R.string.snackbar_note_unpinned
                                                        ),
                                                        duration = SnackbarDuration.Short
                                                    )
                                                }
                                            },
                                            onDelete = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                scope.launch {
                                                    // Others are in it, and undo can't bring the sharing back: ask first
                                                    when (viewModel.collectionLink(entry.collection.id)) {
                                                        is CollectionLinkManager.Link.Owner -> deleteSharedCollection = entry.collection
                                                        is CollectionLinkManager.Link.Joined -> leaveCollection = entry.collection
                                                        null -> viewModel.deleteCollection(entry.collection.id) { deletedCol ->
                                                            scope.launch {
                                                                snackbarHostState.currentSnackbarData?.dismiss()
                                                                val result = snackbarHostState.showSnackbar(
                                                                    message = resources.getString(R.string.snackbar_collection_deleted),
                                                                    actionLabel = resources.getString(R.string.action_undo),
                                                                    duration = SnackbarDuration.Long
                                                                )
                                                                if (result == SnackbarResult.ActionPerformed) {
                                                                    viewModel.restoreCollection(deletedCol)
                                                                }
                                                            }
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
                                            collectionTitle = entry.collectionTitle,
                                            onOpen = { onOpenNote(note.id) },
                                            onTogglePin = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                val willPin = !note.isPinned
                                                viewModel.togglePin(note.id)
                                                scope.launch {
                                                    snackbarHostState.currentSnackbarData?.dismiss()
                                                    snackbarHostState.showSnackbar(
                                                        message = resources.getString(
                                                            if (willPin) R.string.snackbar_note_pinned else R.string.snackbar_note_unpinned
                                                        ),
                                                        duration = SnackbarDuration.Short
                                                    )
                                                }
                                            },
                                            onDelete = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                askDelete(note)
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
                                            askDelete(note)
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
                    icon = Icons.Default.ShoppingCart,
                    title = stringResource(R.string.create_grocery_title),
                    subtitle = stringResource(R.string.create_grocery_subtitle),
                    onClick = {
                        showCreateSheet = false
                        viewModel.createNote(NoteType.CHECKLIST, onOpenNote, NoteCategory.GROCERY)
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
            }
        }
    }

    deleteQuestion?.let { question ->
        DeleteListDialog(
            question = question,
            onConfirm = {
                deleteQuestion = null
                deleteWithUndo(question.noteId)
            },
            onDismiss = { deleteQuestion = null }
        )
    }

    deleteSharedCollection?.let { collection ->
        DeleteCollectionDialog(
            shared = true,
            onConfirm = {
                deleteSharedCollection = null
                viewModel.deleteCollection(collection.id)
            },
            onDismiss = { deleteSharedCollection = null }
        )
    }

    leaveCollection?.let { collection ->
        LeaveCollectionDialog(
            title = collection.title,
            onConfirm = {
                leaveCollection = null
                viewModel.leaveCollection(collection.id)
            },
            onDismiss = { leaveCollection = null }
        )
    }

    if (showCreateCollectionDialog) {
        var collectionName by remember { mutableStateOf("") }
        val nameFocus = remember { FocusRequester() }
        val create = {
            val trimmed = collectionName.trim()
            if (trimmed.isNotEmpty()) {
                showCreateCollectionDialog = false
                viewModel.createCollection(trimmed, onOpenCollection)
            }
        }
        AlertDialog(
            onDismissRequest = { showCreateCollectionDialog = false },
            title = { Text(stringResource(R.string.collection_create_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = collectionName,
                    onValueChange = { collectionName = it },
                    placeholder = { Text(stringResource(R.string.collection_name_placeholder)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { create() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(nameFocus)
                )
                androidx.compose.runtime.LaunchedEffect(Unit) { nameFocus.requestFocus() }
            },
            confirmButton = {
                Button(
                    onClick = create,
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
            onDismiss = { showDriveSheet = false },
            onOpenJoined = { target ->
                app.samlist.ui.common.collectionIdFromOpenTarget(target)?.let(onOpenCollection) ?: onOpenNote(target)
            }
        )
    }

    if (showLanguageSheet) {
        AppearanceAndLanguageBottomSheet(
            currentThemeMode = currentThemeMode,
            onSelectTheme = { themePreferences.setThemeMode(it) },
            onExport = {
                showLanguageSheet = false
                quietly { saveBackup.launch("samlist-backup-${java.time.LocalDate.now()}.md") }
            },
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

/**
 * What swiping a card does; the card then slides back. Once per swipe, and not remembered: a deleted list that comes
 * back with Undo must not still count as swiped away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberSwipeActions(onRight: () -> Unit, onLeft: () -> Unit): SwipeToDismissBoxState {
    val threshold = SwipeToDismissBoxDefaults.positionalThreshold
    val state = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold) }
    val swipedRight by rememberUpdatedState(onRight)
    val swipedLeft by rememberUpdatedState(onLeft)
    LaunchedEffect(state) {
        snapshotFlow { state.settledValue }.collect { value ->
            if (value == SwipeToDismissBoxValue.Settled) return@collect
            if (value == SwipeToDismissBoxValue.StartToEnd) swipedRight() else swipedLeft()
            state.reset()
        }
    }
    return state
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeableNoteItem(
    note: Note,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    collectionTitle: String? = null
) {
    val dismissState = rememberSwipeActions(onRight = onTogglePin, onLeft = onDelete)

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = !note.isArchived,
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
            onTogglePin = onTogglePin,
            collectionTitle = collectionTitle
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
    val dismissState = rememberSwipeActions(onRight = onTogglePin, onLeft = onDelete)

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
    val resources = LocalResources.current
    val cardBg by animateColorAsState(
        targetValue = collection.color.cardContainerColor(),
        animationSpec = tween(250),
        label = "col_card_bg"
    )
    val borderColor = if (collection.isShared) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
        border = BorderStroke(1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = if (collection.isShared) 1.5.dp else 0.5.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            if (collection.isShared) {
                Box(
                    modifier = Modifier
                        .width(3.5.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = collection.color.accentDotColor().copy(alpha = 0.16f),
                        contentColor = collection.color.accentDotColor(),
                        shape = RoundedCornerShape(7.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CollectionsBookmark,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(5.dp)
                                .size(15.dp)
                        )
                    }
                    Text(
                        text = collection.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (collection.isPinned) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = stringResource(R.string.cd_pinned),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Text(
                        text = when (childNotes.size) {
                            0 -> "0"
                            else -> "${childNotes.size}"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (childNotes.isNotEmpty()) {
                    val previewNames = childNotes.take(4).joinToString(" · ") { child ->
                        child.title.ifBlank { resources.getString(child.type.labelRes()) }
                    }
                    Text(
                        text = previewNames,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (collection.isShared) {
                        SharedPillBadge(
                            title = collection.title,
                            shareDirection = collection.shareDirection,
                            ownerName = collection.ownerName,
                            sharedWith = collection.sharedWith,
                            onOpenItem = onClick
                        )
                    } else {
                        Text(
                            text = when (childNotes.size) {
                                0 -> stringResource(R.string.collection_empty_card)
                                1 -> stringResource(R.string.collection_lists_count_one)
                                else -> stringResource(R.string.collection_lists_count_many, childNotes.size)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val latestTs = maxOf(collection.updatedAt, childNotes.maxOfOrNull { it.updatedAt } ?: 0L)
                    Text(
                        text = formatRelativeTimestamp(context, latestTs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AppearanceAndLanguageBottomSheet(
    currentThemeMode: AppThemeMode,
    onSelectTheme: (AppThemeMode) -> Unit,
    onExport: () -> Unit,
    onDismiss: () -> Unit
) {
    val currentLanguage = remember { AppLanguage.current() }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp)
        ) {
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
            HorizontalDivider(modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
            // Above the long language list, or nobody would find them
            AboutAppRows(onDone = onDismiss)
            ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                content = { Text(stringResource(R.string.export_all)) },
                leadingContent = { Icon(Icons.Default.Download, contentDescription = null) },
                modifier = Modifier.clickable(onClick = onExport)
            )
            HorizontalDivider(modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            Text(
                text = stringResource(R.string.language_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
            )
            AppLanguage.entries.forEach { option ->
                val isSelected = option == currentLanguage
                val label = option.labelRes?.let { stringResource(it) } ?: option.nativeLabel
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    content = {
                        Text(
                            text = label,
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

/** "Tell a friend", and in the Google Play version "Rate" (other installs have no rating to give). Never asked for by popup. */
@Composable
private fun AboutAppRows(onDone: () -> Unit) {
    val context = LocalContext.current
    val message = stringResource(R.string.share_app_message, "https://samlist.app")
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        content = { Text(stringResource(R.string.share_app)) },
        leadingContent = { Icon(Icons.Default.Share, contentDescription = null) },
        modifier = Modifier.clickable {
            onDone()
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, message)
            context.startActivity(Intent.createChooser(send, null))
        }
    )
    if (BuildConfig.PLAY_BUILD) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            content = { Text(stringResource(R.string.rate_app)) },
            leadingContent = { Icon(Icons.Default.StarOutline, contentDescription = null) },
            modifier = Modifier.clickable {
                onDone()
                val page = "details?id=${context.packageName}"
                quietly {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://$page"))) }
                        .getOrElse { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/$page"))) }
                }
            }
        )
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
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp)
        ) {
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
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            content = {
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
            // Connected: the actual provider (Google Drive / Dropbox); otherwise the provider-neutral "Connect cloud"
            val providerName = (androidx.compose.ui.platform.LocalContext.current.applicationContext as? SamlistApplication)
                ?.cloudTokenRouter?.activeProvider?.collectAsState()?.value?.displayName
            Text(
                text = when {
                    accountState.isSyncing -> stringResource(R.string.drive_status_syncing)
                    hasError -> stringResource(R.string.drive_status_issue)
                    accountState.isConnected -> providerName ?: stringResource(R.string.drive_status_connected)
                    else -> stringResource(R.string.action_connect_cloud)
                },
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DriveSyncBottomSheet(
    accountState: DriveAccountState,
    onConnect: () -> Unit,
    onSyncNow: () -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
    onOpenJoined: (String) -> Unit = {}
) {
    val joinFieldRequester = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val sheetScope = rememberCoroutineScope()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ) {
        // Scrolls and stays above the keyboard, so the "Open a shared link" field is visible while typing
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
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
                    imageVector = if (accountState.isConnected) Icons.Default.CloudSync else Icons.Default.CloudOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                val sheetContextHeader = LocalContext.current
                val activeProviderName = (sheetContextHeader.applicationContext as? SamlistApplication)
                    ?.cloudTokenRouter?.activeProvider?.value?.displayName
                    ?: stringResource(R.string.cloud_storage_title)
                Text(
                    text = if (accountState.isConnected) activeProviderName else stringResource(R.string.cloud_storage_title),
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
                    var confirmDisconnect by remember { mutableStateOf(false) }
                    OutlinedButton(onClick = { confirmDisconnect = true }) {
                        Text(stringResource(R.string.action_disconnect))
                    }
                    if (confirmDisconnect) {
                        AlertDialog(
                            onDismissRequest = { confirmDisconnect = false },
                            title = { Text(stringResource(R.string.action_disconnect)) },
                            text = { Text(stringResource(R.string.confirm_disconnect_drive_body, activeCloudName())) },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        confirmDisconnect = false
                                        onDisconnect()
                                    }
                                ) {
                                    Text(
                                        text = stringResource(R.string.action_disconnect),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { confirmDisconnect = false }) {
                                    Text(stringResource(R.string.action_cancel))
                                }
                            }
                        )
                    }
                } else {
                    val sheetContext = LocalContext.current
                    val samlistApp = sheetContext.applicationContext as? SamlistApplication
                    var pkceKeyPromptProvider by remember { mutableStateOf<CloudProvider?>(null) }
                    var pkceKeyInput by remember { mutableStateOf("") }

                    fun launchPkceProvider(provider: CloudProvider, key: String) {
                        val uri = samlistApp?.pkceOAuthManager?.buildAuthorizeUri(provider, key) ?: return
                        onDismiss()
                        quietly { sheetContext.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onConnect,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.action_connect_drive))
                        }
                        OutlinedButton(
                            onClick = {
                                val key = BuildConfig.DROPBOX_APP_KEY.trim()
                                if (key.isNotEmpty()) {
                                    launchPkceProvider(CloudProvider.DROPBOX, key)
                                } else {
                                    pkceKeyInput = ""
                                    pkceKeyPromptProvider = CloudProvider.DROPBOX
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Dropbox")
                        }
                    }

                    pkceKeyPromptProvider?.let { provider ->
                        AlertDialog(
                            onDismissRequest = { pkceKeyPromptProvider = null },
                            title = { Text(provider.displayName) },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "Enter your Dropbox App Key (see docs/CLOUD_PROVIDERS_SETUP.md).",
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    OutlinedTextField(
                                        value = pkceKeyInput,
                                        onValueChange = { pkceKeyInput = it },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            },
                            confirmButton = {
                                TextButton(
                                    enabled = pkceKeyInput.isNotBlank(),
                                    onClick = {
                                        val clean = pkceKeyInput.trim()
                                        pkceKeyPromptProvider = null
                                        launchPkceProvider(provider, clean)
                                    }
                                ) {
                                    Text(stringResource(R.string.action_connect_drive))
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { pkceKeyPromptProvider = null }) {
                                    Text(stringResource(R.string.action_cancel))
                                }
                            }
                        )
                    }
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            run {
                val joinContext = LocalContext.current
                val joinScope = rememberCoroutineScope()
                val joinApp = joinContext.applicationContext as? SamlistApplication
                var joinLinkText by remember { mutableStateOf("") }
                var joinError by remember { mutableStateOf<String?>(null) }
                var joinBusy by remember { mutableStateOf(false) }

                Text(
                    text = stringResource(R.string.join_shared_link_title),
                    style = MaterialTheme.typography.titleSmall
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = joinLinkText,
                        onValueChange = {
                            joinLinkText = it
                            joinError = null
                        },
                        placeholder = { Text("https://samlist.app/s/...#...") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .bringIntoViewRequester(joinFieldRequester)
                            .onFocusEvent { state ->
                                if (state.isFocused) sheetScope.launch {
                                    kotlinx.coroutines.delay(350) // after the keyboard has opened
                                    joinFieldRequester.bringIntoView()
                                }
                            }
                    )
                    Button(
                        enabled = joinLinkText.isNotBlank() && !joinBusy,
                        onClick = {
                            val clean = joinLinkText.trim()
                            joinBusy = true
                            joinError = null
                            joinScope.launch {
                                val res = joinApp?.noteRepository?.let {
                                    app.samlist.ui.common.joinShareLinkWithFeedback(joinContext, it, clean)
                                }
                                joinBusy = false
                                res?.onSuccess { noteId ->
                                    joinLinkText = ""
                                    onDismiss()
                                    onOpenJoined(noteId)
                                }?.onFailure { err ->
                                    joinError = shareJoinErrorMessage(joinContext, err)
                                }
                            }
                        }
                    ) {
                        Text(if (joinBusy) "…" else stringResource(R.string.join_shared_link_action))
                    }
                }
                joinError?.let { err ->
                    Text(
                        text = err,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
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
    onTogglePin: () -> Unit,
    collectionTitle: String? = null
) {
    val context = LocalContext.current
    val typeLabel = stringResource(note.type.labelRes())
    val cardBg by animateColorAsState(
        targetValue = note.color.cardContainerColor(),
        animationSpec = tween(220),
        label = "card_color"
    )
    val borderColor = when {
        note.hasConflict -> MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
        note.isShared -> MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)
    }

    val checklistItems = if (note.type == NoteType.CHECKLIST) note.parsedContent.things else emptyList()
    val doneCount = checklistItems.count { it.isChecked }
    val checklistProgress by animateFloatAsState(
        targetValue = if (checklistItems.isEmpty()) 0f else doneCount.toFloat() / checklistItems.size.toFloat(),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "compact_checklist_progress"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = cardBg),
        border = BorderStroke(if (note.hasConflict) 1.5.dp else 1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = if (note.isShared) 1.5.dp else 0.5.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            if (note.isShared) {
                Box(
                    modifier = Modifier
                        .width(3.5.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(note.color.accentDotColor())
                    )
                    Text(
                        text = note.title.ifBlank {
                            stringResource(R.string.untitled_note, typeLabel.lowercase())
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (note.syncStatus == SyncStatus.PENDING_UPLOAD) {
                        Icon(
                            imageVector = Icons.Default.CloudSync,
                            contentDescription = stringResource(R.string.cd_pending_sync),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    if (note.isPinned) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = stringResource(R.string.cd_pinned),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    if (checklistItems.isNotEmpty()) {
                        Text(
                            text = "$doneCount/${checklistItems.size}",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                NotePreviewContent(note = note)

                if (checklistItems.isNotEmpty()) {
                    LinearProgressIndicator(
                        progress = { checklistProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        strokeCap = StrokeCap.Round,
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        if (collectionTitle != null) {
                            CollectionTag(title = collectionTitle)
                        }
                        if (note.isShared) {
                            SharedPillBadge(
                                title = note.title.ifBlank { typeLabel },
                                shareDirection = note.shareDirection,
                                ownerName = note.ownerName,
                                sharedWith = note.sharedWith,
                                onOpenItem = onClick
                            )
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
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            }
        }
    }
}

/** Which collection a list in the search results lives in */
@Composable
private fun CollectionTag(title: String) {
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
                imageVector = Icons.Default.CollectionsBookmark,
                contentDescription = stringResource(R.string.cd_in_collection),
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SharedPillBadge(
    title: String,
    shareDirection: ShareDirection,
    ownerName: String?,
    sharedWith: List<String>,
    onOpenItem: () -> Unit
) {
    var showUsersDialog by remember { mutableStateOf(false) }

    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(999.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable { showUsersDialog = true }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Group,
                contentDescription = null,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = stringResource(R.string.badge_shared_generic),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1
            )
        }
    }

    if (showUsersDialog) {
        AlertDialog(
            onDismissRequest = { showUsersDialog = false },
            icon = { Icon(Icons.Default.Group, contentDescription = null) },
            title = { Text(text = title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (shareDirection == ShareDirection.SHARED_WITH_ME) {
                        Text(
                            text = stringResource(
                                R.string.badge_shared_by,
                                ownerName ?: stringResource(R.string.badge_collaborator_fallback)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (sharedWith.isNotEmpty()) {
                        sharedWith.forEach { email ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Person,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = email,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    } else if (shareDirection != ShareDirection.SHARED_WITH_ME) {
                        Text(
                            text = stringResource(R.string.badge_shared_generic),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showUsersDialog = false
                        onOpenItem()
                    }
                ) {
                    Text(stringResource(R.string.action_open))
                }
            },
            dismissButton = {
                TextButton(onClick = { showUsersDialog = false }) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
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
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        return
    }

    val previewText = when (note.type) {
        NoteType.CHECKLIST -> {
            val active = parsed.things.filterNot { it.isChecked }.map { it.text }
            when {
                active.isNotEmpty() -> active.take(3).joinToString(" · ")
                parsed.things.isNotEmpty() -> stringResource(R.string.checklist_all_done_title)
                else -> stringResource(R.string.empty_checklist)
            }
        }
        NoteType.BULLET_LIST -> {
            if (parsed.things.isEmpty()) {
                stringResource(R.string.empty_list)
            } else {
                parsed.things.take(3).joinToString(" · ") { it.text }
            }
        }
        NoteType.TEXT -> {
            parsed.plainText.trim().lineSequence().firstOrNull()?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.empty_note)
        }
    }

    Text(
        text = previewText,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun SectionTitle(section: HomeSection) {
    Text(
        text = stringResource(
            when (section) {
                HomeSection.PINNED -> R.string.home_section_pinned
                HomeSection.COLLECTIONS -> R.string.home_section_collections
                HomeSection.LISTS -> R.string.home_section_lists
            }
        ),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp).semantics { heading() }
    )
}

@Composable
private fun CreateTypeOption(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        content = { Text(title, style = MaterialTheme.typography.titleMedium) },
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
        }
    }
}
