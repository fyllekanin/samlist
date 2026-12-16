package app.samlist.ui.editor

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import app.samlist.SamlistApplication
import android.net.Uri
import android.os.Build
import android.util.Patterns
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.samlist.R
import app.samlist.data.grocery.GroceryAisleClassifier
import app.samlist.data.grocery.GroceryItemFormatter
import app.samlist.data.local.GroceryHistoryItem
import app.samlist.data.location.NearbyStoreFinder
import app.samlist.data.location.StoreGeofenceManager
import app.samlist.data.markdown.ListInputParser
import app.samlist.data.model.ListItem
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.model.SavedPlace
import app.samlist.data.model.ShareDirection
import app.samlist.data.reminder.NotificationHelper
import app.samlist.data.repository.NoteRepository
import app.samlist.ui.common.ShareHistoryPreferences
import app.samlist.ui.common.cardContainerColor
import app.samlist.ui.common.formatReminderTime
import app.samlist.ui.common.icon
import app.samlist.ui.common.labelRes
import app.samlist.ui.common.swatchColor
import app.samlist.ui.places.SavedStoresBottomSheet
import java.util.Calendar

private const val GUEST_PROMPT_PREFS = "samlist_ui_prompts"
private const val KEY_GUEST_PROMPT_DISMISSED = "guest_cloud_prompt_dismissed"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    viewModel: EditorViewModel,
    repository: NoteRepository,
    geofenceManager: StoreGeofenceManager,
    nearbyStoreFinder: NearbyStoreFinder,
    isOnline: Boolean = true,
    onOpenNote: (String) -> Unit = {},
    onNavigateBack: () -> Unit,
    onConnectCloud: () -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showShareSheet by remember { mutableStateOf(false) }
    var showColorSheet by remember { mutableStateOf(false) }
    var showReminderSheet by remember { mutableStateOf(false) }
    var showStoresSheet by remember { mutableStateOf(false) }
    var showMoveCollectionSheet by remember { mutableStateOf(false) }
    var showSendToListSheet by remember { mutableStateOf(false) }
    var showConflictDialog by remember { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var editingGroceryItemId by remember { mutableStateOf<String?>(null) }
    val isEditable = uiState.canEdit && !uiState.isCorrupted

    val screenBg by animateColorAsState(
        targetValue = uiState.color.cardContainerColor(),
        animationSpec = tween(280),
        label = "editor_bg_color"
    )

    val context = LocalContext.current

    LaunchedEffect(uiState.editorFeedback) {
        val fb = uiState.editorFeedback ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        when (fb) {
            is EditorFeedback.AlreadyOnList -> {
                snackbarHostState.showSnackbar(
                    message = context.getString(R.string.snackbar_already_on_list, fb.itemText),
                    duration = SnackbarDuration.Short
                )
            }
            is EditorFeedback.UncheckedReadded -> {
                snackbarHostState.showSnackbar(
                    message = context.getString(R.string.snackbar_unchecked_readded, fb.itemText),
                    duration = SnackbarDuration.Short
                )
            }
            is EditorFeedback.AddedMultiple -> {
                snackbarHostState.showSnackbar(
                    message = context.getString(R.string.snackbar_items_pasted, fb.count),
                    duration = SnackbarDuration.Short
                )
            }
            is EditorFeedback.ItemRemoved -> {
                val msg = if (fb.isClearedChecked) {
                    context.getString(R.string.snackbar_checked_cleared, fb.count)
                } else {
                    context.getString(R.string.snackbar_item_removed)
                }
                val result = snackbarHostState.showSnackbar(
                    message = msg,
                    actionLabel = context.getString(R.string.action_undo),
                    duration = SnackbarDuration.Short
                )
                if (result == SnackbarResult.ActionPerformed) {
                    viewModel.undoLastItemsRemoval()
                }
            }
            is EditorFeedback.SentToList -> {
                snackbarHostState.showSnackbar(
                    message = context.getString(R.string.snackbar_sent_to_list, fb.count, fb.targetTitle),
                    duration = SnackbarDuration.Short
                )
            }
            is EditorFeedback.SortedAlphabetically -> {
                snackbarHostState.showSnackbar(
                    message = context.getString(R.string.snackbar_sorted_az),
                    duration = SnackbarDuration.Short
                )
            }
            is EditorFeedback.NudgeSent -> {
                snackbarHostState.showSnackbar(
                    message = context.getString(R.string.snackbar_nudge_sent),
                    duration = SnackbarDuration.Short
                )
            }
            is EditorFeedback.ArchiveToggled -> {
                snackbarHostState.showSnackbar(
                    message = context.getString(
                        if (fb.isArchived) R.string.snackbar_note_archived else R.string.snackbar_note_unarchived
                    ),
                    duration = SnackbarDuration.Short
                )
            }
        }
        viewModel.clearEditorFeedback()
    }

    // Flush debounced edits whenever the app goes to background (ON_STOP)
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                viewModel.flushSave()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    androidx.activity.compose.BackHandler(enabled = showFindBar || uiState.isRawMode) {
        if (showFindBar) {
            showFindBar = false
            findQuery = ""
        } else if (uiState.isRawMode) {
            viewModel.toggleRawMode()
        }
    }

    // Keep screen awake automatically while shopping with a Grocery checklist
    DisposableEffect(uiState.isGroceryMode) {
        val window = (context as? Activity)?.window
        if (uiState.isGroceryMode) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            viewModel.flushSave()
        }
    }

    Scaffold(
        containerColor = screenBg,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.imePadding()
            )
        },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = screenBg
                ),
                navigationIcon = {
                    IconButton(onClick = {
                        viewModel.flushSave()
                        onNavigateBack()
                    }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                title = {
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (uiState.isRawMode) {
                                    stringResource(R.string.editor_raw_title)
                                } else {
                                    stringResource(uiState.type.labelRes())
                                },
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (uiState.type == NoteType.CHECKLIST && !uiState.isRawMode && uiState.items.isNotEmpty()) {
                                val doneCount = uiState.items.count { it.isChecked }
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    shape = RoundedCornerShape(999.dp)
                                ) {
                                    Text(
                                        text = "$doneCount/${uiState.items.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        if (uiState.liveSyncActive) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                                Text(
                                    text = stringResource(R.string.editor_live_sync_active),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { showShareSheet = true }) {
                        Icon(
                            imageVector = Icons.Default.PersonAdd,
                            contentDescription = stringResource(R.string.cd_share_note)
                        )
                    }
                    IconButton(onClick = { showReminderSheet = true }) {
                        Icon(
                            imageVector = if (uiState.hasAnyAlertActive) {
                                Icons.Default.NotificationsActive
                            } else {
                                Icons.Default.NotificationsNone
                            },
                            contentDescription = stringResource(R.string.cd_reminder_button),
                            tint = if (uiState.hasAnyAlertActive) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                    IconButton(onClick = { showMoreMenu = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.cd_more_options))
                    }
                    DropdownMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        if (uiState.isPinned) R.string.cd_unpin else R.string.cd_pin
                                    )
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (uiState.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                                    contentDescription = null
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.togglePin()
                            }
                        )
                        if (uiState.canEdit) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.cd_color_picker)) },
                                leadingIcon = {
                                    Icon(Icons.Default.Palette, contentDescription = null)
                                },
                                onClick = {
                                    showMoreMenu = false
                                    showColorSheet = true
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.cd_toggle_raw)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Code,
                                    contentDescription = null,
                                    tint = if (uiState.isRawMode) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            },
                            onClick = {
                                showMoreMenu = false
                                viewModel.toggleRawMode()
                            }
                        )
                        if (uiState.canEdit) {
                            HorizontalDivider()
                            NoteType.entries
                                .filter { it != uiState.type }
                                .forEach { targetType ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(
                                                    R.string.menu_convert_to,
                                                    stringResource(targetType.labelRes())
                                                )
                                            )
                                        },
                                        onClick = {
                                            showMoreMenu = false
                                            viewModel.convertToType(targetType)
                                        }
                                    )
                                }
                        }
                        if (uiState.canEdit && (uiState.availableCollections.isNotEmpty() || uiState.collectionId != null)) {
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.menu_move_to_collection)) },
                                leadingIcon = {
                                    Icon(Icons.Default.CollectionsBookmark, contentDescription = null)
                                },
                                onClick = {
                                    showMoreMenu = false
                                    showMoveCollectionSheet = true
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_find_in_note)) },
                            leadingIcon = {
                                Icon(Icons.Default.Search, contentDescription = null)
                            },
                            onClick = {
                                showMoreMenu = false
                                showFindBar = !showFindBar
                                if (!showFindBar) findQuery = ""
                            }
                        )
                        if (uiState.canEdit && uiState.type != NoteType.TEXT && uiState.items.size >= 2) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.menu_sort_az)) },
                                leadingIcon = {
                                    Icon(Icons.Default.SortByAlpha, contentDescription = null)
                                },
                                onClick = {
                                    showMoreMenu = false
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.sortItemsAlphabetically()
                                }
                            )
                        }
                        if (uiState.otherNotes.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.menu_send_to_list)) },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null)
                                },
                                onClick = {
                                    showMoreMenu = false
                                    showSendToListSheet = true
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_share_as_text)) },
                            leadingIcon = {
                                Icon(Icons.Default.Share, contentDescription = null)
                            },
                            onClick = {
                                showMoreMenu = false
                                val shareText = viewModel.formatShareableText()
                                if (shareText.isNotBlank()) {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, shareText)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, null))
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_duplicate_note)) },
                            leadingIcon = {
                                Icon(Icons.Default.ContentCopy, contentDescription = null)
                            },
                            onClick = {
                                showMoreMenu = false
                                val suffix = context.getString(R.string.duplicate_suffix)
                                viewModel.duplicateNote(suffix, onOpenNote)
                            }
                        )
                        if (uiState.canEdit) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            if (uiState.isArchived) R.string.menu_unarchive_note else R.string.menu_archive_note
                                        )
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (uiState.isArchived) Icons.Default.Unarchive else Icons.Default.Archive,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    showMoreMenu = false
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    viewModel.toggleArchive(onArchived = onNavigateBack)
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(R.string.menu_delete_note),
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
                                showMoreMenu = false
                                showDeleteConfirmDialog = true
                            }
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            AnimatedVisibility(visible = uiState.shareLinkRevoked) {
                val revokedScope = rememberCoroutineScope()
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.share_owner_stopped),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            revokedScope.launch {
                                repository.leaveJoinedShareLink(uiState.noteId)
                                onNavigateBack()
                            }
                        }) {
                            Text(stringResource(R.string.action_remove))
                        }
                    }
                }
            }

            val guestPromptContext = LocalContext.current
            var guestPromptDismissed by remember {
                mutableStateOf(
                    guestPromptContext.getSharedPreferences(GUEST_PROMPT_PREFS, Context.MODE_PRIVATE)
                        .getBoolean(KEY_GUEST_PROMPT_DISMISSED, false)
                )
            }
            AnimatedVisibility(
                visible = uiState.isJoinedShareLink && !uiState.shareLinkRevoked &&
                    !uiState.isDriveConnected && !guestPromptDismissed
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Column(modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp)) {
                        Text(
                            text = stringResource(R.string.guest_joined_local_only),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(onClick = {
                                guestPromptContext.getSharedPreferences(GUEST_PROMPT_PREFS, Context.MODE_PRIVATE)
                                    .edit().putBoolean(KEY_GUEST_PROMPT_DISMISSED, true).apply()
                                guestPromptDismissed = true
                            }) {
                                Text(stringResource(R.string.action_dismiss))
                            }
                            TextButton(onClick = onConnectCloud) {
                                Text(stringResource(R.string.action_connect_cloud))
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = !uiState.canEdit && !uiState.shareLinkRevoked) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.editor_view_only_banner),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            AnimatedVisibility(visible = uiState.isArchived) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.editor_archived_banner),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.toggleArchive() }) {
                            Text(stringResource(R.string.menu_unarchive_note))
                        }
                    }
                }
            }
            AnimatedVisibility(visible = !isOnline) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.offline_pill_label),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = uiState.activePeers.isNotEmpty(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                val editingPeer = uiState.activePeers.firstOrNull { it.isEditing }
                val displayPeer = editingPeer ?: uiState.activePeers.firstOrNull()
                if (displayPeer != null) {
                    val peerLabel = when {
                        displayPeer.focusLine != null && uiState.type == NoteType.TEXT ->
                            stringResource(R.string.editor_peer_editing_line, displayPeer.name, displayPeer.focusLine)
                        displayPeer.isEditing ->
                            stringResource(R.string.editor_peer_editing, displayPeer.name)
                        else ->
                            stringResource(R.string.editor_peer_viewing, displayPeer.name)
                    }
                    Surface(
                        color = if (displayPeer.isEditing) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        contentColor = if (displayPeer.isEditing) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                            Text(
                                text = peerLabel,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = uiState.liveRowConflict != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                uiState.liveRowConflict?.let { conflict ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SyncProblem,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = stringResource(
                                        if (conflict.isPlainText) R.string.live_conflict_text_title
                                        else R.string.live_conflict_row_title,
                                        conflict.byName
                                    ),
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            Text(
                                text = "“${conflict.remoteText.take(120)}”",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = viewModel::resolveLiveConflictKeepBoth,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(stringResource(R.string.live_conflict_keep_both))
                                }
                                OutlinedButton(
                                    onClick = viewModel::resolveLiveConflictKeepMine,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(stringResource(R.string.live_conflict_keep_mine))
                                }
                                OutlinedButton(
                                    onClick = viewModel::resolveLiveConflictUseRemote,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(stringResource(R.string.live_conflict_use_theirs, conflict.byName))
                                }
                            }
                        }
                    }
                }
            }

            AnimatedVisibility(visible = uiState.hasConflict) {
                Column {
                    SyncConflictBanner(
                        onCompare = { showConflictDialog = true },
                        onMergeBoth = viewModel::resolveConflictMergeBoth
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }

            AnimatedVisibility(visible = uiState.formatWarnings.isNotEmpty() || uiState.isCorrupted) {
                Column {
                    ManualEditWarningBanner(
                        warnings = uiState.formatWarnings,
                        isCorrupted = uiState.isCorrupted,
                        isRawMode = uiState.isRawMode,
                        onInspectRaw = { if (!uiState.isRawMode) viewModel.toggleRawMode() },
                        onNormalize = viewModel::normalizeFormattedNote,
                        onConvertToText = { viewModel.convertToType(NoteType.TEXT) }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }

            BasicTextField(
                value = uiState.title,
                onValueChange = viewModel::updateTitle,
                enabled = isEditable,
                textStyle = MaterialTheme.typography.headlineSmall.copy(
                    color = MaterialTheme.colorScheme.onSurface
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                singleLine = true,
                decorationBox = { inner ->
                    if (uiState.title.isEmpty()) {
                        Text(
                            text = stringResource(R.string.editor_title_placeholder),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        )
                    }
                    inner()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f))
            Spacer(modifier = Modifier.height(8.dp))

            AnimatedVisibility(visible = showFindBar) {
                val matchCount = remember(findQuery, uiState.type, uiState.items, uiState.plainText) {
                    val q = findQuery.trim()
                    if (q.isEmpty()) 0
                    else if (uiState.type == NoteType.TEXT) {
                        Regex(Regex.escape(q), RegexOption.IGNORE_CASE).findAll(uiState.plainText).count()
                    } else {
                        uiState.items.count { it.text.contains(q, ignoreCase = true) }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = findQuery,
                        onValueChange = { findQuery = it },
                        placeholder = { Text(stringResource(R.string.find_in_note_placeholder)) },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        trailingIcon = {
                            if (findQuery.isNotBlank()) {
                                Text(
                                    text = stringResource(R.string.find_matches_count, matchCount),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(end = 8.dp)
                                )
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = {
                        showFindBar = false
                        findQuery = ""
                    }) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_close))
                    }
                }
            }

            when {
                uiState.isRawMode -> {
                    RawMarkdownEditor(
                        rawMarkdown = uiState.rawMarkdown,
                        enabled = uiState.canEdit,
                        onRawChanged = viewModel::updateRawMarkdown,
                        onApplyAndExit = viewModel::toggleRawMode,
                        modifier = Modifier.weight(1f)
                    )
                }

                uiState.isCorrupted -> {
                    Text(
                        text = stringResource(R.string.editor_corrupted_readonly),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }

                uiState.type == NoteType.TEXT -> {
                    val detectedUrls = remember(uiState.plainText) {
                        ListInputParser.extractUrls(uiState.plainText)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        if (detectedUrls.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(bottom = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                detectedUrls.take(6).forEach { url ->
                                    val hostLabel = remember(url) {
                                        runCatching { Uri.parse(url).host?.removePrefix("www.") }.getOrNull()
                                            ?: url.take(28)
                                    }
                                    SuggestionChip(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                            }
                                        },
                                        icon = {
                                            Icon(
                                                imageVector = Icons.Default.Link,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        },
                                        label = { Text(hostLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                    )
                                }
                            }
                        }
                        PlainTextEditor(
                            text = uiState.plainText,
                            enabled = isEditable,
                            highlightQuery = findQuery,
                            onTextChanged = viewModel::updatePlainText,
                            onCursorLineChanged = viewModel::onPlainTextCursorLineChanged,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                uiState.type == NoteType.BULLET_LIST -> {
                    val peerByIndex = remember(uiState.activePeers) {
                        uiState.activePeers
                            .mapNotNull { p -> p.focusIndex?.let { it to p.name } }
                            .toMap()
                    }
                    BulletListEditor(
                        items = uiState.items,
                        enabled = isEditable,
                        filterQuery = findQuery,
                        peerByIndex = peerByIndex,
                        peerDrafts = uiState.peerDrafts,
                        onFocusIndexChanged = viewModel::onItemFocusChanged,
                        onDraftActivity = viewModel::onDraftItemActivity,
                        onAddItem = { text ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.addListItem(text)
                        },
                        onUpdateItem = viewModel::updateListItemText,
                        onMoveUp = { id ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.moveItemUp(id)
                        },
                        onMoveDown = { id ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.moveItemDown(id)
                        },
                        onRemoveItem = viewModel::removeListItem,
                        modifier = Modifier.weight(1f)
                    )
                }

                uiState.type == NoteType.CHECKLIST -> {
                    val peerByIndex = remember(uiState.activePeers) {
                        uiState.activePeers
                            .mapNotNull { p -> p.focusIndex?.let { it to p.name } }
                            .toMap()
                    }
                    ChecklistEditor(
                        items = uiState.items,
                        enabled = isEditable,
                        filterQuery = findQuery,
                        peerByIndex = peerByIndex,
                        peerDrafts = uiState.peerDrafts,
                        onFocusIndexChanged = viewModel::onItemFocusChanged,
                        onDraftActivity = viewModel::onDraftItemActivity,
                        isGroceryMode = uiState.isGroceryMode,
                        groupByAisle = uiState.groupByAisle,
                        groceryHistory = uiState.groceryHistory,
                        onToggleGroupByAisle = viewModel::toggleGroupByAisle,
                        onAtStoreNudge = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            val sentLive = viewModel.sendAtStoreNudge()
                            if (!sentLive) {
                                val title = uiState.title.trim().ifBlank { context.getString(R.string.app_name) }
                                val msg = context.getString(R.string.at_store_sms_message, title)
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, msg)
                                }
                                context.startActivity(Intent.createChooser(sendIntent, null))
                            }
                        },
                        onAddFromHistory = { historyItem ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.addGroceryFromHistory(historyItem)
                        },
                        onEditGroceryItem = { itemId -> editingGroceryItemId = itemId },
                        onAddItem = { text ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.addListItem(text)
                        },
                        onUpdateItem = viewModel::updateListItemText,
                        onToggleItem = { id ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.toggleChecklistItem(id)
                        },
                        onMoveUp = { id ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.moveItemUp(id)
                        },
                        onMoveDown = { id ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.moveItemDown(id)
                        },
                        onRemoveItem = viewModel::removeListItem,
                        onUncheckAll = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.uncheckAllItems()
                        },
                        onClearChecked = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.clearCheckedItems()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

            // Zero-layout-shift floating Live Whisper / At-The-Store Nudge / Remote Update pill
            val activeWhisper = uiState.liveWhisper
            val showFloatingLiveNotice = activeWhisper != null || uiState.remoteUpdateBannerVisible
            val hasActiveSnackbar = snackbarHostState.currentSnackbarData != null
            AnimatedVisibility(
                visible = showFloatingLiveNotice,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(
                        start = 16.dp,
                        end = 16.dp,
                        top = 12.dp,
                        bottom = if (hasActiveSnackbar) 76.dp else 14.dp
                    )
            ) {
                val isNudge = activeWhisper is LiveActivityWhisper.AtStoreNudge
                val pillText = when (activeWhisper) {
                    is LiveActivityWhisper.Added -> stringResource(R.string.live_activity_added, activeWhisper.byName, activeWhisper.itemText)
                    is LiveActivityWhisper.Checked -> stringResource(R.string.live_activity_checked, activeWhisper.byName, activeWhisper.itemText)
                    is LiveActivityWhisper.Unchecked -> stringResource(R.string.live_activity_unchecked, activeWhisper.byName, activeWhisper.itemText)
                    is LiveActivityWhisper.Deleted -> stringResource(R.string.live_activity_deleted, activeWhisper.byName, activeWhisper.itemText)
                    is LiveActivityWhisper.Updated -> stringResource(R.string.live_activity_updated, activeWhisper.byName)
                    is LiveActivityWhisper.AtStoreNudge -> stringResource(R.string.live_nudge_at_store, activeWhisper.byName)
                    null -> uiState.remoteUpdatedBy?.let { by ->
                        stringResource(R.string.editor_live_updated_by, by)
                    } ?: stringResource(R.string.editor_live_updated_from_drive)
                }
                Surface(
                    color = if (isNudge) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.inverseSurface,
                    contentColor = if (isNudge) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.inverseOnSurface,
                    shape = RoundedCornerShape(999.dp),
                    shadowElevation = 6.dp
                ) {
                    Row(
                        modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (isNudge) Icons.Default.ShoppingCart else Icons.Default.Sync,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = pillText,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (activeWhisper != null) {
                            IconButton(
                                onClick = viewModel::dismissLiveWhisper,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.action_close),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val editingGroceryItem = editingGroceryItemId?.let { id ->
        uiState.items.firstOrNull { it.id == id }
    }
    if (editingGroceryItem != null) {
        val norm = GroceryItemFormatter.normalizeName(editingGroceryItem.text)
        val matchingHistory = uiState.groceryHistory.firstOrNull { it.normalizedName == norm }
        GroceryItemDetailBottomSheet(
            item = editingGroceryItem,
            historyItem = matchingHistory,
            onSave = { name, quantity, note, customAisle, isFavorite, recurrenceDays ->
                viewModel.updateGroceryItemDetails(
                    itemId = editingGroceryItem.id,
                    name = name,
                    quantity = quantity,
                    note = note,
                    customAisle = customAisle,
                    isFavorite = isFavorite,
                    recurrenceDays = recurrenceDays
                )
            },
            onDismiss = { editingGroceryItemId = null }
        )
    }

    if (showReminderSheet) {
        val changePrefs = remember(context) {
            (context.applicationContext as? app.samlist.SamlistApplication)?.changeAlertPreferences
        }
        val enabledChangeIds by (changePrefs?.enabledNoteIds
            ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptySet()) }).collectAsStateWithLifecycle()
        val isSharedNote = uiState.shareDirection != ShareDirection.PERSONAL || uiState.sharedWith.isNotEmpty()
        val notifyOnChanges = uiState.noteId in enabledChangeIds

        ReminderAndCategoryBottomSheet(
            category = uiState.category,
            locationAlertEnabled = uiState.locationAlertEnabled,
            targetPlaceId = uiState.targetPlaceId,
            reminderAt = uiState.reminderAt,
            savedPlaces = uiState.savedPlaces,
            isShared = isSharedNote,
            notifyOnChanges = notifyOnChanges,
            onToggleNotifyOnChanges = { enabled ->
                changePrefs?.setEnabled(uiState.noteId, enabled)
            },
            onSelectCategory = viewModel::updateCategory,
            onToggleLocationAlert = viewModel::toggleLocationAlert,
            onSelectTargetPlace = viewModel::updateTargetPlace,
            onSetReminder = viewModel::setReminder,
            onClearReminder = viewModel::clearReminder,
            onManageStores = {
                showReminderSheet = false
                showStoresSheet = true
            },
            onDismiss = { showReminderSheet = false }
        )
    }

    if (showStoresSheet) {
        SavedStoresBottomSheet(
            repository = repository,
            geofenceManager = geofenceManager,
            nearbyStoreFinder = nearbyStoreFinder,
            initialCategory = uiState.category,
            onDismiss = { showStoresSheet = false }
        )
    }

    if (showSendToListSheet) {
        SendToListBottomSheet(
            targets = uiState.otherNotes,
            onSelectTarget = { target ->
                showSendToListSheet = false
                val targetTitle = target.title.ifBlank {
                    context.getString(R.string.untitled_note, context.getString(target.type.labelRes()).lowercase())
                }
                viewModel.sendItemsToNote(target.id, targetTitle)
            },
            onDismiss = { showSendToListSheet = false }
        )
    }

    if (showMoveCollectionSheet) {
        ModalBottomSheet(onDismissRequest = { showMoveCollectionSheet = false }) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(bottom = 28.dp)
            ) {
                Text(
                    text = stringResource(R.string.move_to_collection_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.move_to_standalone)) },
                    trailingContent = {
                        if (uiState.collectionId == null) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    },
                    modifier = Modifier.clickable {
                        showMoveCollectionSheet = false
                        viewModel.moveToCollection(null)
                    }
                )
                uiState.availableCollections.forEach { col ->
                    ListItem(
                        headlineContent = { Text(col.title) },
                        leadingContent = {
                            Icon(Icons.Default.CollectionsBookmark, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        },
                        trailingContent = {
                            if (uiState.collectionId == col.id) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                        },
                        modifier = Modifier.clickable {
                            showMoveCollectionSheet = false
                            viewModel.moveToCollection(col.id)
                        }
                    )
                }
            }
        }
    }

    if (showColorSheet) {
        ColorPickerBottomSheet(
            selectedColor = uiState.color,
            onSelectColor = { color ->
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                viewModel.updateColor(color)
                showColorSheet = false
            },
            onDismiss = { showColorSheet = false }
        )
    }

    if (showConflictDialog && uiState.conflictRemoteMarkdown != null) {
        ConflictResolutionDialog(
            localMarkdown = uiState.rawMarkdown,
            remoteMarkdown = uiState.conflictRemoteMarkdown!!,
            onMergeBoth = {
                showConflictDialog = false
                viewModel.resolveConflictMergeBoth()
            },
            onKeepMine = {
                showConflictDialog = false
                viewModel.resolveConflictKeepMine()
            },
            onKeepRemote = {
                showConflictDialog = false
                viewModel.resolveConflictKeepRemote()
            },
            onDismiss = { showConflictDialog = false }
        )
    }

    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = { Text(stringResource(R.string.confirm_delete_title)) },
            text = { Text(stringResource(R.string.confirm_delete_note_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirmDialog = false
                        viewModel.deleteNote(onNavigateBack)
                    }
                ) {
                    Text(stringResource(R.string.menu_delete_note))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    if (showShareSheet) {
        val knownEmails = remember(uiState.otherNotes, uiState.availableCollections) {
            (uiState.otherNotes.flatMap { it.sharedWith } + uiState.availableCollections.flatMap { it.sharedWith })
                .map { it.trim().lowercase() }
                .filter { it.isNotBlank() && it.contains("@") }
                .distinct()
        }
        ShareNoteBottomSheet(
            noteId = uiState.noteId,
            noteTitle = uiState.title,
            shareDirection = uiState.shareDirection,
            ownerName = uiState.ownerName,
            sharedWith = uiState.sharedWith,
            knownEmails = knownEmails,
            excludedEmails = remember(uiState.collectionId, uiState.availableCollections) {
                val collectionMembers = uiState.availableCollections
                    .firstOrNull { it.id == uiState.collectionId }?.sharedWith.orEmpty()
                (collectionMembers + listOfNotNull(repository.accountState.value.email))
                    .map { it.trim().lowercase() }
                    .toSet()
            },
            isDriveConnected = uiState.isDriveConnected,
            feedback = uiState.shareFeedback,
            onAddEmail = viewModel::addCollaborator,
            onRemoveEmail = viewModel::removeCollaborator,
            onDismiss = {
                viewModel.clearShareFeedback()
                showShareSheet = false
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderAndCategoryBottomSheet(
    category: NoteCategory,
    locationAlertEnabled: Boolean,
    targetPlaceId: String?,
    reminderAt: Long?,
    savedPlaces: List<SavedPlace>,
    isShared: Boolean = false,
    notifyOnChanges: Boolean = false,
    onToggleNotifyOnChanges: (Boolean) -> Unit = {},
    onSelectCategory: (NoteCategory) -> Unit,
    onToggleLocationAlert: (Boolean) -> Unit,
    onSelectTargetPlace: (String?) -> Unit,
    onSetReminder: (Long) -> Unit,
    onClearReminder: () -> Unit,
    onManageStores: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var pendingAfterNotifPerm by remember { mutableStateOf<(() -> Unit)?>(null) }

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        pendingAfterNotifPerm?.invoke()
        pendingAfterNotifPerm = null
    }

    fun ensureNotificationPerm(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !NotificationHelper.hasNotificationPermission(context)
        ) {
            pendingAfterNotifPerm = action
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            action()
        }
    }

    fun openCustomDateTimePicker() {
        val now = Calendar.getInstance()
        val defaultTime = Calendar.getInstance().apply { add(Calendar.MINUTE, 5) }
        val dateDialog = DatePickerDialog(
            context,
            { _, year, month, day ->
                TimePickerDialog(
                    context,
                    { _, hour, minute ->
                        val chosen = Calendar.getInstance().apply {
                            set(Calendar.YEAR, year)
                            set(Calendar.MONTH, month)
                            set(Calendar.DAY_OF_MONTH, day)
                            set(Calendar.HOUR_OF_DAY, hour)
                            set(Calendar.MINUTE, minute)
                            set(Calendar.SECOND, 0)
                        }
                        if (chosen.timeInMillis > System.currentTimeMillis()) {
                            ensureNotificationPerm { onSetReminder(chosen.timeInMillis) }
                        }
                    },
                    defaultTime.get(Calendar.HOUR_OF_DAY),
                    defaultTime.get(Calendar.MINUTE),
                    true
                ).show()
            },
            now.get(Calendar.YEAR),
            now.get(Calendar.MONTH),
            now.get(Calendar.DAY_OF_MONTH)
        )
        dateDialog.datePicker.minDate = System.currentTimeMillis() - 1_000L
        dateDialog.show()
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.reminder_sheet_title),
                style = MaterialTheme.typography.titleMedium
            )

            if (isShared) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.reminder_shared_changes_title),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            text = stringResource(R.string.reminder_shared_changes_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = notifyOnChanges,
                        onCheckedChange = { checked ->
                            if (checked) {
                                ensureNotificationPerm { onToggleNotifyOnChanges(true) }
                            } else {
                                onToggleNotifyOnChanges(false)
                            }
                        }
                    )
                }
                HorizontalDivider()
            }

            Text(
                text = stringResource(R.string.reminder_category_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NoteCategory.entries.forEach { option ->
                    FilterChip(
                        selected = category == option,
                        onClick = {
                            if (option == NoteCategory.NONE) {
                                onSelectCategory(option)
                            } else {
                                ensureNotificationPerm { onSelectCategory(option) }
                            }
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = option.icon(),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(stringResource(option.labelRes())) }
                    )
                }
            }

            if (category != NoteCategory.NONE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.reminder_store_toggle_title),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            text = stringResource(
                                R.string.reminder_store_toggle_subtitle,
                                stringResource(category.labelRes()).lowercase()
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = locationAlertEnabled,
                        onCheckedChange = { checked ->
                            if (checked) {
                                ensureNotificationPerm { onToggleLocationAlert(true) }
                            } else {
                                onToggleLocationAlert(false)
                            }
                        }
                    )
                }

                val candidatePlaces = savedPlaces.filter { !it.isExcluded && it.category == category }
                if (locationAlertEnabled && candidatePlaces.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.reminder_target_store_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = targetPlaceId == null,
                            onClick = { onSelectTargetPlace(null) },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.reminder_target_any_store,
                                        stringResource(category.labelRes()).lowercase()
                                    )
                                )
                            }
                        )
                        candidatePlaces.forEach { place ->
                            FilterChip(
                                selected = targetPlaceId == place.id,
                                onClick = { onSelectTargetPlace(place.id) },
                                label = { Text(place.name) }
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = onManageStores,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Storefront, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.reminder_manage_stores_button, savedPlaces.count { !it.isExcluded }))
                }
            } else {
                Text(
                    text = stringResource(R.string.reminder_store_pick_category_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider()

            Text(
                text = stringResource(R.string.reminder_time_section_title),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (reminderAt != null && reminderAt > System.currentTimeMillis()) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.reminder_scheduled_for, formatReminderTime(reminderAt)),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        TextButton(onClick = onClearReminder) {
                            Text(stringResource(R.string.reminder_clear))
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val trigger = System.currentTimeMillis() + 60L * 60L * 1000L
                        ensureNotificationPerm { onSetReminder(trigger) }
                    }
                ) {
                    Text(stringResource(R.string.reminder_preset_1h))
                }
                OutlinedButton(
                    onClick = {
                        val cal = Calendar.getInstance().apply {
                            set(Calendar.HOUR_OF_DAY, 18)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            if (timeInMillis <= System.currentTimeMillis()) {
                                add(Calendar.DAY_OF_YEAR, 1)
                            }
                        }
                        ensureNotificationPerm { onSetReminder(cal.timeInMillis) }
                    }
                ) {
                    Text(stringResource(R.string.reminder_preset_tonight))
                }
                OutlinedButton(
                    onClick = {
                        val cal = Calendar.getInstance().apply {
                            add(Calendar.DAY_OF_YEAR, 1)
                            set(Calendar.HOUR_OF_DAY, 9)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                        }
                        ensureNotificationPerm { onSetReminder(cal.timeInMillis) }
                    }
                ) {
                    Text(stringResource(R.string.reminder_preset_tomorrow))
                }
            }

            Button(
                onClick = { openCustomDateTimePicker() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.reminder_pick_custom))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ColorPickerBottomSheet(
    selectedColor: NoteColor,
    onSelectColor: (NoteColor) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(R.string.color_sheet_title),
                style = MaterialTheme.typography.titleMedium
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                NoteColor.entries.forEach { option ->
                    val selected = option == selectedColor
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.clickable { onSelectColor(option) }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(option.swatchColor())
                                .border(
                                    border = BorderStroke(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                                        }
                                    ),
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Text(
                            text = stringResource(option.labelRes()),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncConflictBanner(
    onCompare: () -> Unit,
    onMergeBoth: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.SyncProblem,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.conflict_banner_title),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.conflict_banner_body),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onMergeBoth) {
                    Text(stringResource(R.string.action_merge_both))
                }
                OutlinedButton(onClick = onCompare) {
                    Text(stringResource(R.string.action_compare))
                }
            }
        }
    }
}

@Composable
private fun ConflictResolutionDialog(
    localMarkdown: String,
    remoteMarkdown: String,
    onMergeBoth: () -> Unit,
    onKeepMine: () -> Unit,
    onKeepRemote: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.conflict_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(stringResource(R.string.conflict_local_label), style = MaterialTheme.typography.labelMedium)
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = localMarkdown.trim(),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(10.dp)
                    )
                }
                Text(stringResource(R.string.conflict_remote_label), style = MaterialTheme.typography.labelMedium)
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = remoteMarkdown.trim(),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onMergeBoth) {
                Text(stringResource(R.string.action_merge_both))
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onKeepMine) {
                    Text(stringResource(R.string.action_keep_mine))
                }
                TextButton(onClick = onKeepRemote) {
                    Text(stringResource(R.string.action_keep_drive))
                }
            }
        }
    )
}

@Composable
private fun ManualEditWarningBanner(
    warnings: List<String>,
    isCorrupted: Boolean,
    isRawMode: Boolean,
    onInspectRaw: () -> Unit,
    onNormalize: () -> Unit,
    onConvertToText: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(
                        if (isCorrupted) R.string.manual_edit_corrupted_title else R.string.manual_edit_warning_title
                    ),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            warnings.forEach { warning ->
                Text(
                    text = "• $warning",
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isRawMode) {
                    OutlinedButton(onClick = onInspectRaw) {
                        Text(stringResource(R.string.action_inspect_raw))
                    }
                }
                if (!isCorrupted) {
                    Button(onClick = onNormalize) {
                        Text(stringResource(R.string.action_clean_save))
                    }
                    TextButton(onClick = onConvertToText) {
                        Text(stringResource(R.string.action_as_text))
                    }
                }
            }
        }
    }
}

@Composable
private fun PlainTextEditor(
    text: String,
    enabled: Boolean = true,
    highlightQuery: String = "",
    onTextChanged: (String) -> Unit,
    onCursorLineChanged: (Int?) -> Unit,
    modifier: Modifier = Modifier
) {
    var fieldValue by remember { mutableStateOf(TextFieldValue(text = text, selection = TextRange(text.length))) }
    LaunchedEffect(text) {
        if (fieldValue.text != text) {
            val clamped = fieldValue.selection.end.coerceIn(0, text.length)
            fieldValue = TextFieldValue(text = text, selection = TextRange(clamped), composition = null)
        }
    }

    val highlightBg = MaterialTheme.colorScheme.primaryContainer
    val highlightFg = MaterialTheme.colorScheme.onPrimaryContainer
    val visualTransformation = remember(highlightQuery, highlightBg, highlightFg) {
        val q = highlightQuery.trim()
        if (q.isEmpty()) {
            androidx.compose.ui.text.input.VisualTransformation.None
        } else {
            androidx.compose.ui.text.input.VisualTransformation { raw ->
                val src = raw.text
                val lowerSrc = src.lowercase()
                val lowerQ = q.lowercase()
                val annotated = androidx.compose.ui.text.buildAnnotatedString {
                    append(src)
                    var pos = 0
                    while (pos <= lowerSrc.length) {
                        val idx = lowerSrc.indexOf(lowerQ, pos)
                        if (idx < 0) break
                        addStyle(
                            style = androidx.compose.ui.text.SpanStyle(
                                background = highlightBg,
                                color = highlightFg,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                            ),
                            start = idx,
                            end = idx + q.length
                        )
                        pos = idx + q.length.coerceAtLeast(1)
                    }
                }
                androidx.compose.ui.text.input.TransformedText(
                    annotated,
                    androidx.compose.ui.text.input.OffsetMapping.Identity
                )
            }
        }
    }

    BasicTextField(
        value = fieldValue,
        enabled = enabled,
        visualTransformation = visualTransformation,
        onValueChange = { next ->
            val prevText = fieldValue.text
            fieldValue = next
            val cursorPos = next.selection.start.coerceIn(0, next.text.length)
            val lineNum = next.text.substring(0, cursorPos).count { it == '\n' } + 1
            onCursorLineChanged(lineNum)
            if (next.text != prevText) {
                onTextChanged(next.text)
            }
        },
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorationBox = { inner ->
            if (text.isEmpty()) {
                Text(
                    text = stringResource(R.string.editor_text_placeholder),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
            }
            inner()
        },
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .onFocusChanged { focus ->
                if (!focus.isFocused) {
                    onCursorLineChanged(null)
                } else {
                    val cursorPos = fieldValue.selection.start.coerceIn(0, fieldValue.text.length)
                    val lineNum = fieldValue.text.substring(0, cursorPos).count { it == '\n' } + 1
                    onCursorLineChanged(lineNum)
                }
            }
            .padding(vertical = 8.dp)
    )
}

@Composable
private fun RawMarkdownEditor(
    rawMarkdown: String,
    enabled: Boolean = true,
    onRawChanged: (String) -> Unit,
    onApplyAndExit: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.editor_raw_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onApplyAndExit) {
                Text(stringResource(R.string.editor_apply_raw_mode))
            }
        }
        OutlinedTextField(
            value = rawMarkdown,
            enabled = enabled,
            onValueChange = onRawChanged,
            textStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                color = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 16.dp)
        )
    }
}

@Composable
private fun BulletListEditor(
    items: List<ListItem>,
    enabled: Boolean = true,
    filterQuery: String = "",
    peerByIndex: Map<Int, String>,
    peerDrafts: Map<String, String>,
    onFocusIndexChanged: (Int, Boolean) -> Unit,
    onDraftActivity: (String, Boolean) -> Unit,
    onAddItem: (String) -> Unit,
    onUpdateItem: (String, String) -> Unit,
    onMoveUp: (String) -> Unit,
    onMoveDown: (String) -> Unit,
    onRemoveItem: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by remember { mutableStateOf("") }
    val bulletListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val bulletScope = androidx.compose.runtime.rememberCoroutineScope()
    val q = filterQuery.trim()
    val visibleItems = remember(items, q) {
        if (q.isEmpty()) items else items.filter { it.text.contains(q, ignoreCase = true) }
    }

    LazyColumn(
        state = bulletListState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        itemsIndexed(visibleItems, key = { _, item -> item.id }) { _, item ->
            val index = items.indexOfFirst { it.id == item.id }
            val focusedPeer = peerByIndex[index]
            val rowModifier = if (focusedPeer != null) {
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f))
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(end = 4.dp)
            } else {
                Modifier.fillMaxWidth()
            }
            Row(
                modifier = rowModifier
                    .animateItem(
                        placementSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "•",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 10.dp)
                )
                val bulletFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
                BasicTextField(
                    value = item.text,
                    enabled = enabled,
                    singleLine = false,
                    maxLines = 6,
                    // Enter (not a Done action) so the keyboard autocorrects the last word; Enter finishes editing
                    keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
                    keyboardActions = KeyboardActions(onDone = { bulletFocusManager.clearFocus() }),
                    onValueChange = {
                        if (it.contains("\n")) {
                            onUpdateItem(item.id, it.replace("\n", " ").trimEnd())
                            bulletFocusManager.clearFocus()
                        } else {
                            onUpdateItem(item.id, it)
                        }
                    },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { focus ->
                            onFocusIndexChanged(index, focus.isFocused)
                        }
                        .padding(vertical = 10.dp, horizontal = 2.dp)
                )
                if (focusedPeer != null) {
                    PeerRowBadge(name = focusedPeer)
                }
                if (enabled && q.isEmpty() && items.size > 1) {
                    ReorderButtons(
                        canMoveUp = index > 0,
                        canMoveDown = index < items.lastIndex,
                        onMoveUp = { onMoveUp(item.id) },
                        onMoveDown = { onMoveDown(item.id) }
                    )
                }
                if (enabled) {
                    IconButton(
                        onClick = { onRemoveItem(item.id) },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.cd_remove_item),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (enabled) {
            item(key = "add_bullet_row") {
                Column {
                    peerDrafts.forEach { (peerName, draftText) ->
                        PeerDraftPreviewRow(peerName = peerName, draftText = draftText)
                    }
                    AddListItemRow(
                        value = draft,
                        placeholder = stringResource(R.string.editor_add_bullet),
                        onValueChange = {
                            if (it.contains("\n")) {
                                onAddItem(it)
                                draft = ""
                                onDraftActivity("", true)
                            } else {
                                draft = it
                                onDraftActivity(it, true)
                            }
                        },
                        onFocusChanged = { focused -> onDraftActivity(if (focused) draft else "", focused) },
                        onSubmit = {
                            onAddItem(draft)
                            draft = ""
                            onDraftActivity("", true)
                            bulletScope.launch {
                                val targetIdx = bulletListState.layoutInfo.totalItemsCount - 1
                                if (targetIdx >= 0) bulletListState.animateScrollToItem(targetIdx)
                            }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun ChecklistEditor(
    items: List<ListItem>,
    enabled: Boolean = true,
    filterQuery: String = "",
    peerByIndex: Map<Int, String>,
    peerDrafts: Map<String, String>,
    onFocusIndexChanged: (Int, Boolean) -> Unit,
    onDraftActivity: (String, Boolean) -> Unit,
    isGroceryMode: Boolean,
    groupByAisle: Boolean,
    groceryHistory: List<GroceryHistoryItem>,
    onToggleGroupByAisle: () -> Unit,
    onAtStoreNudge: () -> Unit = {},
    onAddFromHistory: (GroceryHistoryItem) -> Unit,
    onEditGroceryItem: (String) -> Unit,
    onAddItem: (String) -> Unit,
    onUpdateItem: (String, String) -> Unit,
    onToggleItem: (String) -> Unit,
    onMoveUp: (String) -> Unit,
    onMoveDown: (String) -> Unit,
    onRemoveItem: (String) -> Unit,
    onUncheckAll: () -> Unit,
    onClearChecked: () -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by remember { mutableStateOf("") }
    var checkedExpanded by remember { mutableStateOf(false) }
    val checklistState = androidx.compose.foundation.lazy.rememberLazyListState()
    val checklistScope = androidx.compose.runtime.rememberCoroutineScope()
    val q = filterQuery.trim()
    val filteredItems = remember(items, q) {
        if (q.isEmpty()) items else items.filter { it.text.contains(q, ignoreCase = true) }
    }
    val unchecked = filteredItems.filterNot { it.isChecked }
    val checked = filteredItems.filter { it.isChecked }
    val allDoneCelebration = items.isNotEmpty() && items.none { !it.isChecked } && q.isEmpty()
    val chevronRotation by animateFloatAsState(
        targetValue = if (checkedExpanded || q.isNotEmpty()) 0f else -90f,
        label = "checked_chevron"
    )

    val historyByNorm = remember(groceryHistory) {
        groceryHistory.associateBy { it.normalizedName }
    }
    val activeUncheckedNorms = remember(unchecked) {
        unchecked.map { GroceryItemFormatter.normalizeName(it.text) }.toSet()
    }
    val nowMs = remember(groceryHistory, items.size) { System.currentTimeMillis() }

    val dueItems = remember(groceryHistory, activeUncheckedNorms, nowMs) {
        groceryHistory.filter {
            it.normalizedName !in activeUncheckedNorms &&
                (it.isDueForRestock(nowMs) || it.isAutoSuggestedRunningLow(nowMs))
        }.take(6)
    }
    val favoriteItems = remember(groceryHistory, activeUncheckedNorms, dueItems) {
        val dueNorms = dueItems.map { it.normalizedName }.toSet()
        groceryHistory.filter {
            it.isFavorite &&
                it.normalizedName !in activeUncheckedNorms &&
                it.normalizedName !in dueNorms
        }.take(8)
    }
    val autocompleteMatches = remember(draft, groceryHistory, activeUncheckedNorms) {
        val q = draft.trim().lowercase()
        if (!isGroceryMode || q.length < 2) {
            emptyList()
        } else {
            groceryHistory.filter {
                it.normalizedName !in activeUncheckedNorms &&
                    (it.displayName.lowercase().contains(q) || it.normalizedName.contains(q))
            }.take(5)
        }
    }

    val groupedUnchecked = remember(unchecked, historyByNorm, isGroceryMode, groupByAisle) {
        if (!isGroceryMode || !groupByAisle) {
            emptyList()
        } else {
            unchecked.groupBy { item ->
                val norm = GroceryItemFormatter.normalizeName(item.text)
                val customAisle = historyByNorm[norm]?.customAisle
                GroceryAisleClassifier.classify(
                    GroceryItemFormatter.parseExisting(item.text).name,
                    customAisle
                )
            }.entries.sortedBy { it.key.sortOrder }
        }
    }

    LazyColumn(
        state = checklistState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (isGroceryMode) {
            item(key = "grocery_smart_bar") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = groupByAisle,
                            onClick = onToggleGroupByAisle,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.ViewAgenda,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(stringResource(R.string.grocery_group_by_aisle)) }
                        )
                        SuggestionChip(
                            onClick = onAtStoreNudge,
                            icon = {
                                Icon(
                                    imageVector = Icons.Default.ShoppingCart,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(stringResource(R.string.action_at_store_nudge)) }
                        )
                    }

                    if (dueItems.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.grocery_running_low_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            dueItems.forEach { due ->
                                SuggestionChip(
                                    onClick = { onAddFromHistory(due) },
                                    icon = {
                                        Icon(
                                            imageVector = Icons.Default.Repeat,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            if (due.defaultQuantity != null) {
                                                "${due.displayName} · ${due.defaultQuantity}"
                                            } else {
                                                due.displayName
                                            }
                                        )
                                    }
                                )
                            }
                        }
                    }

                    if (favoriteItems.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.grocery_favorites_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            favoriteItems.forEach { fav ->
                                SuggestionChip(
                                    onClick = { onAddFromHistory(fav) },
                                    icon = {
                                        Icon(
                                            imageVector = Icons.Filled.Star,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    },
                                    label = {
                                        Text(
                                            if (fav.defaultQuantity != null) {
                                                "${fav.displayName} · ${fav.defaultQuantity}"
                                            } else {
                                                fav.displayName
                                            }
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (allDoneCelebration) {
            item(key = "all_done_celebration") {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Column {
                            Text(
                                text = stringResource(R.string.checklist_all_done_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                text = stringResource(R.string.checklist_all_done_subtitle),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }

        if (isGroceryMode && groupByAisle) {
            groupedUnchecked.forEach { (aisle, aisleItems) ->
                item(key = "aisle_header_${aisle.key}") {
                    Text(
                        text = "${stringResource(aisle.labelRes())} (${aisleItems.size})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp, start = 4.dp)
                    )
                }
                itemsIndexed(aisleItems, key = { _, item -> item.id }) { _, item ->
                    val norm = GroceryItemFormatter.normalizeName(item.text)
                    val hist = historyByNorm[norm]
                    val fullIndex = items.indexOfFirst { it.id == item.id }
                    ChecklistRow(
                        item = item,
                        enabled = enabled,
                        focusedPeerName = peerByIndex[fullIndex],
                        onFocusChanged = { focused -> if (fullIndex >= 0) onFocusIndexChanged(fullIndex, focused) },
                        isGroceryMode = true,
                        isFavorite = hist?.isFavorite == true,
                        showReorder = false,
                        canMoveUp = false,
                        canMoveDown = false,
                        onToggle = { onToggleItem(item.id) },
                        onUpdateText = { onUpdateItem(item.id, it) },
                        onEditDetails = { onEditGroceryItem(item.id) },
                        onMoveUp = {},
                        onMoveDown = {},
                        onRemove = { onRemoveItem(item.id) },
                        modifier = Modifier.animateItem(
                            placementSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        )
                    )
                }
            }
        } else {
            itemsIndexed(unchecked, key = { _, item -> item.id }) { index, item ->
                val norm = GroceryItemFormatter.normalizeName(item.text)
                val hist = historyByNorm[norm]
                val fullIndex = items.indexOfFirst { it.id == item.id }
                ChecklistRow(
                    item = item,
                    enabled = enabled,
                    focusedPeerName = peerByIndex[fullIndex],
                    onFocusChanged = { focused -> if (fullIndex >= 0) onFocusIndexChanged(fullIndex, focused) },
                    isGroceryMode = isGroceryMode,
                    isFavorite = hist?.isFavorite == true,
                    showReorder = enabled && q.isEmpty() && unchecked.size > 1,
                    canMoveUp = index > 0,
                    canMoveDown = index < unchecked.lastIndex,
                    onToggle = { onToggleItem(item.id) },
                    onUpdateText = { onUpdateItem(item.id, it) },
                    onEditDetails = { onEditGroceryItem(item.id) },
                    onMoveUp = { onMoveUp(item.id) },
                    onMoveDown = { onMoveDown(item.id) },
                    onRemove = { onRemoveItem(item.id) },
                    modifier = Modifier.animateItem(
                        placementSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                )
            }
        }

        if (enabled) {
            item(key = "add_checklist_row") {
                Column {
                    peerDrafts.forEach { (peerName, draftText) ->
                        PeerDraftPreviewRow(peerName = peerName, draftText = draftText)
                    }
                    AddListItemRow(
                        value = draft,
                        placeholder = stringResource(
                            if (isGroceryMode) R.string.grocery_add_placeholder else R.string.editor_add_checklist
                        ),
                        onValueChange = {
                            if (it.contains("\n")) {
                                onAddItem(it)
                                draft = ""
                                onDraftActivity("", true)
                            } else {
                                draft = it
                                onDraftActivity(it, true)
                            }
                        },
                        onFocusChanged = { focused -> onDraftActivity(if (focused) draft else "", focused) },
                        onSubmit = {
                            onAddItem(draft)
                            draft = ""
                            onDraftActivity("", true)
                            checklistScope.launch {
                                val addIdx = checklistState.layoutInfo.visibleItemsInfo
                                    .firstOrNull { it.key == "add_checklist_row" }?.index
                                    ?: (checklistState.layoutInfo.totalItemsCount - 1)
                                if (addIdx >= 0) checklistState.animateScrollToItem(addIdx)
                            }
                        }
                    )
                    if (autocompleteMatches.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(start = 40.dp, top = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            autocompleteMatches.forEach { suggestion ->
                                SuggestionChip(
                                    onClick = {
                                        onAddFromHistory(suggestion)
                                        draft = ""
                                        onDraftActivity("", true)
                                    },
                                    label = {
                                        Text(
                                            if (suggestion.defaultQuantity != null) {
                                                "${suggestion.displayName} · ${suggestion.defaultQuantity}"
                                            } else {
                                                suggestion.displayName
                                            }
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (checked.isNotEmpty()) {
            item(key = "checked_header") {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { checkedExpanded = !checkedExpanded }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(20.dp)
                                .rotate(chevronRotation)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.checked_section_header, checked.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (enabled) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = onUncheckAll) {
                                Text(stringResource(R.string.action_uncheck_all))
                            }
                            TextButton(onClick = onClearChecked) {
                                Text(stringResource(R.string.action_clear_checked))
                            }
                        }
                    }
                }
            }

            if (checkedExpanded || q.isNotEmpty()) {
                itemsIndexed(checked, key = { _, item -> item.id }) { _, item ->
                    AnimatedVisibility(
                        visible = true,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically()
                    ) {
                        val fullIndex = items.indexOfFirst { it.id == item.id }
                        ChecklistRow(
                            item = item,
                            enabled = enabled,
                            focusedPeerName = peerByIndex[fullIndex],
                            onFocusChanged = { focused -> if (fullIndex >= 0) onFocusIndexChanged(fullIndex, focused) },
                            isGroceryMode = isGroceryMode,
                            isFavorite = false,
                            showReorder = false,
                            canMoveUp = false,
                            canMoveDown = false,
                            onToggle = { onToggleItem(item.id) },
                            onUpdateText = { onUpdateItem(item.id, it) },
                            onEditDetails = { onEditGroceryItem(item.id) },
                            onMoveUp = {},
                            onMoveDown = {},
                            onRemove = { onRemoveItem(item.id) },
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
    }
}

@Composable
private fun PeerRowBadge(name: String) {
    Surface(
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = RoundedCornerShape(999.dp),
        modifier = Modifier.padding(horizontal = 4.dp)
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun ChecklistRow(
    item: ListItem,
    enabled: Boolean = true,
    focusedPeerName: String? = null,
    onFocusChanged: (Boolean) -> Unit = {},
    isGroceryMode: Boolean,
    isFavorite: Boolean,
    showReorder: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onToggle: () -> Unit,
    onUpdateText: (String) -> Unit,
    onEditDetails: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isEditingInline by remember { mutableStateOf(false) }
    val structured = remember(item.text, isGroceryMode, isEditingInline) {
        if (isGroceryMode && !isEditingInline) {
            GroceryItemFormatter.parseExisting(item.text)
                .takeIf { !it.quantity.isNullOrBlank() || !it.note.isNullOrBlank() }
        } else {
            null
        }
    }

    val decoratedModifier = if (focusedPeerName != null) {
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                shape = RoundedCornerShape(10.dp)
            )
            .padding(end = 4.dp)
    } else {
        modifier.fillMaxWidth()
    }

    Row(
        modifier = decoratedModifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = item.isChecked,
            enabled = enabled,
            onCheckedChange = { if (enabled) onToggle() }
        )
        if (structured != null) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = enabled, onClick = onEditDetails)
                    .padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = structured.name,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            textDecoration = if (item.isChecked) TextDecoration.LineThrough else TextDecoration.None
                        ),
                        color = if (item.isChecked) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isFavorite && !item.isChecked) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    structured.quantity?.let { qty ->
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = qty,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    structured.note?.let { brandNote ->
                        Text(
                            text = brandNote,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            val rowFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
            BasicTextField(
                value = item.text,
                enabled = enabled,
                singleLine = false,
                maxLines = 6,
                // Enter (not a Done action) so the keyboard autocorrects the last word; Enter finishes editing
                keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
                keyboardActions = KeyboardActions(onDone = {
                    isEditingInline = false
                    rowFocusManager.clearFocus()
                }),
                onValueChange = {
                    if (it.contains("\n")) {
                        onUpdateText(it.replace("\n", " ").trimEnd())
                        isEditingInline = false
                        rowFocusManager.clearFocus()
                    } else {
                        onUpdateText(it)
                    }
                },
                textStyle = MaterialTheme.typography.bodyLarge.copy(
                    color = if (item.isChecked) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    textDecoration = if (item.isChecked) {
                        TextDecoration.LineThrough
                    } else {
                        TextDecoration.None
                    }
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { focus ->
                        isEditingInline = focus.isFocused
                        onFocusChanged(focus.isFocused)
                    }
                    .padding(vertical = 8.dp)
            )
            if (isFavorite && !item.isChecked) {
                Icon(
                    imageVector = Icons.Filled.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp)
                )
            }
        }

        if (focusedPeerName != null) {
            PeerRowBadge(name = focusedPeerName)
        }

        if (enabled && isGroceryMode && !item.isChecked) {
            IconButton(
                onClick = onEditDetails,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = stringResource(R.string.cd_edit_item_details),
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (showReorder) {
            ReorderButtons(
                canMoveUp = canMoveUp,
                canMoveDown = canMoveDown,
                onMoveUp = onMoveUp,
                onMoveDown = onMoveDown
            )
        }
        if (enabled) {
            IconButton(
                onClick = onRemove,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.cd_remove_item),
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ReorderButtons(
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = onMoveUp,
            enabled = canMoveUp,
            modifier = Modifier.size(28.dp)
        ) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowUp,
                contentDescription = stringResource(R.string.cd_move_up),
                modifier = Modifier.size(18.dp),
                tint = if (canMoveUp) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
                }
            )
        }
        IconButton(
            onClick = onMoveDown,
            enabled = canMoveDown,
            modifier = Modifier.size(28.dp)
        ) {
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = stringResource(R.string.cd_move_down),
                modifier = Modifier.size(18.dp),
                tint = if (canMoveDown) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
                }
            )
        }
    }
}

@Composable
private fun PeerDraftPreviewRow(
    peerName: String,
    draftText: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                shape = RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Add,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = draftText,
            style = MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        PeerRowBadge(name = peerName)
    }
}

@Composable
private fun AddListItemRow(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    onFocusChanged: (Boolean) -> Unit = {},
    onSubmit: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Default.Add,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 12.dp)
        )
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                color = MaterialTheme.colorScheme.onSurface
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            singleLine = false,
            maxLines = 6,
            // A real Enter key (not a Next/Done action): keyboards autocorrect the last word on Enter but not on
            // action keys. The "\n" it types is turned into "add item" by the caller's onValueChange.
            keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
            keyboardActions = KeyboardActions(
                onNext = { if (value.isNotBlank()) onSubmit() },
                onDone = { if (value.isNotBlank()) onSubmit() }
            ),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                    )
                }
                inner()
            },
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { focus -> onFocusChanged(focus.isFocused) }
                .padding(vertical = 10.dp)
        )
        if (value.isNotBlank()) {
            TextButton(onClick = onSubmit) {
                Text(stringResource(R.string.action_add))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ShareNoteBottomSheet(
    noteId: String,
    noteTitle: String,
    shareDirection: ShareDirection,
    ownerName: String?,
    sharedWith: List<String>,
    knownEmails: List<String>,
    excludedEmails: Set<String>,
    isDriveConnected: Boolean,
    feedback: ShareFeedback?,
    onAddEmail: (String, String) -> Unit,
    onRemoveEmail: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var emailInput by remember { mutableStateOf("") }
    var selectedRole by remember { mutableStateOf("writer") }
    var recentEmails by remember { mutableStateOf(ShareHistoryPreferences.loadEmails(context)) }
    val isSharedWithMe = shareDirection == ShareDirection.SHARED_WITH_ME
    val alreadySharedSet = remember(sharedWith) { sharedWith.map { it.lowercase() }.toSet() }
    val suggestedEmails = remember(recentEmails, knownEmails, alreadySharedSet, excludedEmails, emailInput) {
        val q = emailInput.trim().lowercase()
        (recentEmails + knownEmails)
            .distinct()
            .filter { email ->
                email !in alreadySharedSet && email !in excludedEmails && (q.isEmpty() || email.contains(q))
            }
            .take(6)
    }
    val isEmailValid = remember(emailInput) {
        val trimmed = emailInput.trim()
        trimmed.isNotEmpty() && Patterns.EMAIL_ADDRESS.matcher(trimmed).matches()
    }

    val feedbackMessage = when (feedback) {
        is ShareFeedback.SharedViaDrive -> stringResource(R.string.share_feedback_shared_drive, feedback.email)
        is ShareFeedback.SharedLocally -> stringResource(R.string.share_feedback_shared_local, feedback.email)
        is ShareFeedback.ShareFailed -> stringResource(R.string.share_feedback_share_failed, feedback.reason)
        is ShareFeedback.Removed -> stringResource(R.string.share_feedback_removed, feedback.email)
        is ShareFeedback.RemoveFailed -> stringResource(R.string.share_feedback_remove_failed, feedback.reason)
        null -> null
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (noteTitle.isNotBlank()) "${stringResource(R.string.action_share)} · $noteTitle"
                else stringResource(R.string.share_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (isSharedWithMe) {
                Text(
                    text = stringResource(
                        R.string.share_owned_by,
                        ownerName ?: stringResource(R.string.share_another_person)
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            feedbackMessage?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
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

            val shareApp = context.applicationContext as? SamlistApplication
            var activeShareUrl by remember(noteId) {
                mutableStateOf(shareApp?.noteRepository?.getShareLinkUrl(noteId))
            }
            if (!isSharedWithMe) {
                val shareScope = rememberCoroutineScope()
                var shareLinkBusy by remember { mutableStateOf(false) }
                var shareLinkCopied by remember { mutableStateOf(false) }
                var shareLinkError by remember { mutableStateOf<String?>(null) }
                var confirmLinkAction by remember { mutableStateOf<String?>(null) } // "reset" | "stop"
                val cloudProviderName = if (isDriveConnected) {
                    shareApp?.cloudTokenRouter?.activeProvider?.value?.displayName
                } else {
                    null
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.share_link_title),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = stringResource(R.string.share_link_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        shareLinkError?.let { err ->
                            Text(
                                text = err,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (activeShareUrl != null) {
                            OutlinedTextField(
                                value = activeShareUrl!!,
                                onValueChange = {},
                                readOnly = true,
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    enabled = !shareLinkBusy,
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                        cm?.setPrimaryClip(ClipData.newPlainText("Samlist Share Link", activeShareUrl))
                                        shareLinkCopied = true
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(stringResource(if (shareLinkCopied) R.string.share_link_copied else R.string.share_link_copy))
                                }
                                OutlinedButton(
                                    enabled = !shareLinkBusy,
                                    onClick = {
                                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, "$noteTitle\n$activeShareUrl")
                                        }
                                        context.startActivity(Intent.createChooser(sendIntent, null))
                                    }
                                ) {
                                    Text(stringResource(R.string.share_link_send))
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TextButton(
                                    enabled = !shareLinkBusy,
                                    onClick = { confirmLinkAction = "reset" }
                                ) {
                                    Text(stringResource(R.string.share_link_reset))
                                }
                                TextButton(
                                    enabled = !shareLinkBusy,
                                    onClick = { confirmLinkAction = "stop" }
                                ) {
                                    Text(stringResource(R.string.share_link_stop), color = MaterialTheme.colorScheme.error)
                                }
                            }
                        } else {
                            Button(
                                enabled = !shareLinkBusy,
                                onClick = {
                                    shareLinkBusy = true
                                    shareLinkError = null
                                    shareScope.launch {
                                        shareApp?.noteRepository?.createOrGetShareLink(noteId)
                                            ?.onSuccess { activeShareUrl = it }
                                            ?.onFailure { shareLinkError = it.message }
                                        shareLinkBusy = false
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(if (shareLinkBusy) R.string.share_link_creating else R.string.share_link_create))
                            }
                        }
                    }
                }

                confirmLinkAction?.let { action ->
                    AlertDialog(
                        onDismissRequest = { confirmLinkAction = null },
                        text = {
                            Text(
                                stringResource(
                                    if (action == "reset") R.string.share_link_confirm_reset else R.string.share_link_confirm_stop
                                )
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                confirmLinkAction = null
                                shareLinkBusy = true
                                shareLinkError = null
                                shareScope.launch {
                                    if (action == "reset") {
                                        shareApp?.noteRepository?.resetShareLink(noteId)
                                            ?.onSuccess { activeShareUrl = it; shareLinkCopied = false }
                                            ?.onFailure { shareLinkError = it.message }
                                    } else {
                                        shareApp?.noteRepository?.revokeShareLink(noteId)
                                        activeShareUrl = null
                                        shareLinkCopied = false
                                    }
                                    shareLinkBusy = false
                                }
                            }) {
                                Text(
                                    stringResource(if (action == "reset") R.string.share_link_reset else R.string.share_link_stop),
                                    color = if (action == "stop") MaterialTheme.colorScheme.error else Color.Unspecified
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmLinkAction = null }) {
                                Text(stringResource(R.string.action_cancel))
                            }
                        }
                    )
                }

                Text(
                    text = stringResource(R.string.share_invite_email_title),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 4.dp)
                )
                Text(
                    text = cloudProviderName?.let { stringResource(R.string.share_invite_email_provider_note, it) }
                        ?: stringResource(R.string.share_invite_email_not_connected),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Email invites go through the connected cloud: off until one is connected (the note above says so)
                    FilterChip(
                        enabled = cloudProviderName != null,
                        selected = selectedRole == "writer",
                        onClick = { selectedRole = "writer" },
                        label = { Text(stringResource(R.string.share_role_editor)) }
                    )
                    FilterChip(
                        enabled = cloudProviderName != null,
                        selected = selectedRole == "reader",
                        onClick = { selectedRole = "reader" },
                        label = { Text(stringResource(R.string.share_role_viewer)) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = emailInput,
                        onValueChange = { emailInput = it },
                        enabled = cloudProviderName != null,
                        placeholder = { Text(stringResource(R.string.share_email_placeholder)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Email,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (isEmailValid) {
                                    val clean = emailInput.trim().lowercase()
                                    ShareHistoryPreferences.recordEmail(context, clean)
                                    recentEmails = ShareHistoryPreferences.loadEmails(context)
                                    onAddEmail(clean, selectedRole)
                                    emailInput = ""
                                }
                            }
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val clean = emailInput.trim().lowercase()
                            ShareHistoryPreferences.recordEmail(context, clean)
                            recentEmails = ShareHistoryPreferences.loadEmails(context)
                            onAddEmail(clean, selectedRole)
                            emailInput = ""
                        },
                        enabled = isEmailValid && cloudProviderName != null
                    ) {
                        Text(stringResource(R.string.action_share))
                    }
                }

                if (suggestedEmails.isNotEmpty() && cloudProviderName != null) {
                    Text(
                        text = stringResource(R.string.share_recent_recipients),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        suggestedEmails.forEach { email ->
                            FilterChip(
                                selected = false,
                                onClick = {
                                    ShareHistoryPreferences.recordEmail(context, email)
                                    recentEmails = ShareHistoryPreferences.loadEmails(context)
                                    onAddEmail(email, selectedRole)
                                    emailInput = ""
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = { Text(email) }
                            )
                        }
                    }
                }
            }

            if (sharedWith.isEmpty()) {
                // With an active link, "only you" would be wrong: anyone with the link has access
                if (activeShareUrl == null) {
                    Text(
                        text = stringResource(R.string.share_only_you),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.share_people_with_access),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                sharedWith.forEach { email ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = email,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (!isSharedWithMe) {
                            IconButton(onClick = { onRemoveEmail(email) }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.cd_remove_collaborator),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                OutlinedButton(
                    onClick = {
                        val displayTitle = noteTitle.trim().ifBlank { context.getString(R.string.app_name) }
                        val inviteText = context.getString(R.string.share_invite_message, displayTitle)
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, inviteText)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, null))
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.share_send_invite_btn))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SendToListBottomSheet(
    targets: List<Note>,
    onSelectTarget: (Note) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(bottom = 28.dp)) {
            Text(
                text = stringResource(R.string.send_to_list_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
            )
            Text(
                text = stringResource(R.string.send_to_list_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            Spacer(modifier = Modifier.height(6.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp)
            ) {
                itemsIndexed(targets, key = { _, n -> n.id }) { _, target ->
                    ListItem(
                        headlineContent = {
                            Text(
                                text = target.title.ifBlank {
                                    stringResource(
                                        R.string.untitled_note,
                                        stringResource(target.type.labelRes()).lowercase()
                                    )
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        supportingContent = { Text(stringResource(target.type.labelRes())) },
                        leadingContent = {
                            Icon(
                                imageVector = if (target.category == NoteCategory.GROCERY) {
                                    Icons.Default.ShoppingCart
                                } else {
                                    Icons.Default.Checklist
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        },
                        modifier = Modifier.clickable { onSelectTarget(target) }
                    )
                }
            }
        }
    }
}
