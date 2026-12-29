package app.samlist.ui.editor

import app.samlist.util.quietly
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import android.app.Activity
import android.content.Context
import android.content.Intent
import app.samlist.SamlistApplication
import android.net.Uri
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsNone
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SortByAlpha
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.samlist.R
import app.samlist.ui.common.DeleteListDialog
import app.samlist.ui.common.MoveListsDialog
import app.samlist.data.grocery.GroceryItemFormatter
import app.samlist.data.location.NearbyStoreFinder
import app.samlist.data.location.StoreGeofenceManager
import app.samlist.data.markdown.ListGroups
import app.samlist.data.markdown.ListInputParser
import app.samlist.data.model.ListItem
import app.samlist.data.model.NoteType
import app.samlist.data.model.ShareDirection
import app.samlist.data.repository.NoteRepository
import app.samlist.ui.common.cardContainerColor
import app.samlist.ui.common.icon
import app.samlist.ui.common.labelRes
import app.samlist.ui.places.SavedStoresBottomSheet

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
    val scope = rememberCoroutineScope()
    var showMoreMenu by remember { mutableStateOf(false) }
    var showShareSheet by remember { mutableStateOf(false) }
    var showColorSheet by remember { mutableStateOf(false) }
    var showReminderSheet by remember { mutableStateOf(false) }
    var showStoresSheet by remember { mutableStateOf(false) }
    var showMoveCollectionSheet by remember { mutableStateOf(false) }
    var showSendToListSheet by remember { mutableStateOf(false) }
    var showAddMany by rememberSaveable { mutableStateOf(false) }
    var addManyText by rememberSaveable { mutableStateOf("") }
    var showConflictDialog by remember { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showCategorySheet by remember { mutableStateOf(false) }
    var convertTo by remember { mutableStateOf<NoteType?>(null) }
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var editingGroceryItemId by remember { mutableStateOf<String?>(null) }
    val isEditable = uiState.canEdit && !uiState.isCorrupted

    // A new list is ready to be named, and Enter goes on to its first item
    val titleFocus = remember { FocusRequester() }
    val contentFocus = remember { FocusRequester() }
    val things = remember(uiState.items) { ListGroups.withoutGroups(uiState.items) }
    val orderActions = remember(viewModel) {
        ListOrderActions(
            moveBefore = viewModel::moveBefore,
            moveUp = viewModel::moveItemUp,
            moveDown = viewModel::moveItemDown,
            addGroup = viewModel::addGroup,
            renameGroup = viewModel::renameGroup,
            remove = viewModel::removeListItem,
            addTo = { viewModel.addToGroup(it) }
        )
    }
    val isBlank = uiState.isLoaded && isEditable && !uiState.isRawMode && uiState.items.isEmpty() && uiState.plainText.isBlank()
    var opened by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(uiState.isLoaded) {
        if (!uiState.isLoaded || opened) return@LaunchedEffect
        opened = true
        if (isBlank && uiState.title.isBlank() && AddManyInbox.incoming.value?.noteId != viewModel.noteId) titleFocus.requestFocus()
    }

    val screenBg by animateColorAsState(
        targetValue = uiState.color.cardContainerColor(),
        animationSpec = tween(280),
        label = "editor_bg_color"
    )

    val context = LocalContext.current
    val resources = LocalResources.current

    LaunchedEffect(uiState.editorFeedback) {
        val fb = uiState.editorFeedback ?: return@LaunchedEffect
        snackbarHostState.currentSnackbarData?.dismiss()
        when (fb) {
            is EditorFeedback.AlreadyOnList -> {
                snackbarHostState.showSnackbar(
                    message = resources.getString(R.string.snackbar_already_on_list, fb.itemText),
                    duration = SnackbarDuration.Short
                )
            }
            is EditorFeedback.UncheckedReadded -> {
                snackbarHostState.showSnackbar(
                    message = resources.getString(R.string.snackbar_unchecked_readded, fb.itemText),
                    duration = SnackbarDuration.Short
                )
            }
            is EditorFeedback.AddedMultiple -> {
                snackbarHostState.showSnackbar(
                    message = resources.getString(R.string.snackbar_items_pasted, fb.count),
                    duration = SnackbarDuration.Short
                )
            }
            is EditorFeedback.ItemRemoved -> {
                val msg = if (fb.isClearedChecked) {
                    resources.getString(R.string.snackbar_checked_cleared, fb.count)
                } else if (fb.isGroup) {
                    resources.getString(R.string.group_removed)
                } else {
                    resources.getString(R.string.snackbar_item_removed)
                }
                val result = snackbarHostState.showSnackbar(
                    message = msg,
                    actionLabel = resources.getString(R.string.action_undo),
                    duration = SnackbarDuration.Short
                )
                if (result == SnackbarResult.ActionPerformed) {
                    viewModel.undoLastItemsRemoval()
                }
            }
            is EditorFeedback.SentToList -> {
                snackbarHostState.showSnackbar(
                    message = resources.getString(R.string.snackbar_sent_to_list, fb.count, fb.targetTitle),
                    duration = SnackbarDuration.Short
                )
            }
            is EditorFeedback.SortedAlphabetically -> {
                snackbarHostState.showSnackbar(
                    message = resources.getString(R.string.snackbar_sorted_az),
                    duration = SnackbarDuration.Short
                )
            }
            is EditorFeedback.NudgeSent -> {
                snackbarHostState.showSnackbar(
                    message = resources.getString(R.string.snackbar_nudge_sent),
                    duration = SnackbarDuration.Short
                )
            }
            is EditorFeedback.ArchiveToggled -> {
                snackbarHostState.showSnackbar(
                    message = resources.getString(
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
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (uiState.type == NoteType.CHECKLIST && !uiState.isRawMode && things.isNotEmpty()) {
                                val doneCount = things.count { it.isChecked }
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    shape = RoundedCornerShape(999.dp)
                                ) {
                                    Text(
                                        text = "$doneCount/${things.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        if (uiState.liveSyncActive && isOnline) {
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
                    IconButton(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.togglePin()
                    }) {
                        Icon(
                            imageVector = if (uiState.isPinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                            contentDescription = stringResource(if (uiState.isPinned) R.string.cd_unpin else R.string.cd_pin),
                            tint = if (uiState.isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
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
                        if (uiState.canEdit) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.reminder_category_label)) },
                                leadingIcon = { Icon(uiState.category.icon(), contentDescription = null) },
                                onClick = {
                                    showMoreMenu = false
                                    showCategorySheet = true
                                }
                            )
                        }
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
                                            if (things.any { it.isChecked }) convertTo = targetType else viewModel.convertToType(targetType)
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
                        if (uiState.canEdit && uiState.type != NoteType.TEXT && things.size >= 2) {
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
                                val suffix = resources.getString(R.string.duplicate_suffix)
                                viewModel.duplicateNote(suffix, onOpenNote)
                            }
                        )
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
                                // Someone else's list in a shared collection is removed (for everyone), not deleted
                                val inSharedCollection = uiState.isJoinedShareLink &&
                                    uiState.availableCollections.any { it.id == uiState.collectionId }
                                Text(
                                    text = stringResource(if (inSharedCollection) R.string.collection_remove else R.string.menu_delete_note),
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
                    val others = uiState.activePeers.size - 1
                    val peerName = (if (displayPeer.name in NAMELESS_PEERS) stringResource(R.string.peer_someone) else displayPeer.name) +
                        if (others > 0) " +$others" else ""
                    val peerLabel = when {
                        displayPeer.focusLine != null && uiState.type == NoteType.TEXT ->
                            stringResource(R.string.editor_peer_editing_line, peerName, displayPeer.focusLine)
                        displayPeer.isEditing ->
                            stringResource(R.string.editor_peer_editing, peerName)
                        else ->
                            stringResource(R.string.editor_peer_viewing, peerName)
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
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = if (isBlank) ImeAction.Next else ImeAction.Done
                ),
                keyboardActions = KeyboardActions(onNext = { contentFocus.requestFocus() }),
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
                    .focusRequester(titleFocus)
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
                        things.count { it.text.contains(q, ignoreCase = true) }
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

            CatchingUpLine(visible = uiState.isCatchingUp)

            when {
                // An empty list drawn first would hold its place at the add row, and the real one open scrolled to the end
                !uiState.isLoaded -> Spacer(modifier = Modifier.weight(1f))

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
                                            quietly {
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
                            focusRequester = contentFocus,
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
                        initialDraft = viewModel.heldDraft,
                        onDraftHeld = { viewModel.heldDraft = it },
                        onAddItem = { text ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.addListItem(text)
                        },
                        onAddMany = { showAddMany = true },
                        addFocus = contentFocus,
                        onUpdateItem = viewModel::updateListItemText,
                        orderActions = orderActions,
                        addToGroupId = uiState.addToGroupId,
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
                        initialDraft = viewModel.heldDraft,
                        onDraftHeld = { viewModel.heldDraft = it },
                        isGroceryMode = uiState.isGroceryMode,
                        groupByAisle = uiState.groupByAisle,
                        groceryHistory = uiState.groceryHistory,
                        onToggleGroupByAisle = viewModel::toggleGroupByAisle,
                        onAtStoreNudge = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            val sentLive = viewModel.sendAtStoreNudge()
                            if (!sentLive) {
                                val title = uiState.title.trim().ifBlank { resources.getString(R.string.app_name) }
                                val msg = resources.getString(R.string.at_store_sms_message, title)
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
                        onAddMany = { showAddMany = true },
                        addFocus = contentFocus,
                        onUpdateItem = viewModel::updateListItemText,
                        onToggleItem = { id ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.toggleChecklistItem(id)
                        },
                        orderActions = orderActions,
                        addToGroupId = uiState.addToGroupId,
                        checkedBy = uiState.checkedBy,
                        myCheckMark = uiState.myCheckMark,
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
    if (editingGroceryItem != null && !uiState.isGroceryMode) {
        val details = GroceryItemFormatter.parsePlain(editingGroceryItem.text)
        AmountBottomSheet(
            itemId = editingGroceryItem.id,
            name = details.name,
            current = details.quantity.orEmpty(),
            onSave = { viewModel.setItemAmount(editingGroceryItem.id, it) },
            onDismiss = { editingGroceryItemId = null }
        )
    } else if (editingGroceryItem != null) {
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

    // Text shared to Samlist for this list
    val addManyIncoming by AddManyInbox.incoming.collectAsStateWithLifecycle()
    val takesMany = uiState.isLoaded && uiState.canEdit && !uiState.isRawMode && !uiState.isCorrupted && uiState.type != NoteType.TEXT
    LaunchedEffect(addManyIncoming, takesMany) {
        if (addManyIncoming?.noteId == viewModel.noteId && takesMany) showAddMany = true
    }
    if (showAddMany && takesMany) {
        AddManyBottomSheet(
            noteId = viewModel.noteId,
            text = addManyText,
            onTextChange = { addManyText = it },
            isOnList = remember(uiState.items, uiState.isGroceryMode) { viewModel.onListCheck() },
            onAdd = { texts ->
                showAddMany = false
                addManyText = ""
                viewModel.addListItems(texts)
            },
            onDismiss = { showAddMany = false }
        )
    }

    if (showSendToListSheet) {
        SendToListBottomSheet(
            targets = uiState.otherNotes,
            onSelectTarget = { target ->
                showSendToListSheet = false
                val targetTitle = target.title.ifBlank {
                    resources.getString(R.string.untitled_note, resources.getString(target.type.labelRes()).lowercase())
                }
                viewModel.sendItemsToNote(target.id, targetTitle)
            },
            onDismiss = { showSendToListSheet = false }
        )
    }

    /** [undoTo]: where it was, when it can simply go back (nobody's access changed) */
    fun showMoved(target: String?, undoTo: String?, canUndo: Boolean = true) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = if (target != null) resources.getString(R.string.moved_to, target) else resources.getString(R.string.moved_out),
                actionLabel = if (canUndo) resources.getString(R.string.action_undo) else null,
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.requestMove(undoTo) {}
        }
    }

    val listGone by viewModel.listGone.collectAsStateWithLifecycle()
    LaunchedEffect(listGone) {
        val gone = listGone ?: return@LaunchedEffect
        val next = gone.nextNoteId
        if (next == null) {
            val name = gone.title.ifBlank { resources.getString(uiState.type.labelRes()) }
            Toast.makeText(context, resources.getString(R.string.taken_out, name, gone.collection), Toast.LENGTH_LONG).show()
        }
        onNavigateBack()
        if (next != null) onOpenNote(next)
    }

    val deletedElsewhere by viewModel.deletedElsewhere.collectAsStateWithLifecycle()
    LaunchedEffect(deletedElsewhere) {
        if (!deletedElsewhere) return@LaunchedEffect
        if (uiState.shareDirection != ShareDirection.SHARED_WITH_ME) { // somebody else's: you left it, it isn't deleted
            val name = uiState.title.ifBlank { resources.getString(uiState.type.labelRes()) }
            Toast.makeText(context, resources.getString(R.string.deleted_elsewhere, name), Toast.LENGTH_LONG).show()
        }
        onNavigateBack()
    }

    val moveQuestion by viewModel.moveQuestion.collectAsStateWithLifecycle()
    moveQuestion?.let { question ->
        MoveListsDialog(
            question = question,
            onConfirm = { stop -> viewModel.answerMove(stop) { showMoved(question.targetTitle, null, canUndo = false) } },
            onDismiss = { viewModel.answerMove(null) }
        )
    }

    if (showMoveCollectionSheet) {
        val canMove by produceState(initialValue = true) { value = viewModel.canMove() }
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
                if (canMove) ListItem(
                    content = { Text(stringResource(R.string.move_to_standalone)) },
                    trailingContent = {
                        if (uiState.collectionId == null) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    },
                    modifier = Modifier.clickable {
                        showMoveCollectionSheet = false
                        viewModel.requestMove(null) { previous -> showMoved(null, previous) }
                    }
                )
                uiState.availableCollections.filter { if (canMove) viewModel.canMoveTo(it) else it.id == uiState.collectionId }.forEach { col ->
                    ListItem(
                        content = { Text(col.title) },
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
                            viewModel.requestMove(col.id) { previous -> showMoved(col.title, previous) }
                        }
                    )
                }
                if (!canMove) {
                    // Someone else's list: it can only be taken out of the collection, for everyone
                    ListItem(
                        content = {
                            Text(
                                stringResource(
                                    R.string.remove_from_all,
                                    uiState.availableCollections.firstOrNull { it.id == uiState.collectionId }?.title.orEmpty()
                                ),
                                color = MaterialTheme.colorScheme.error
                            )
                        },
                        modifier = Modifier.clickable {
                            showMoveCollectionSheet = false
                            showDeleteConfirmDialog = true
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
        val question by produceState<NoteRepository.DeleteQuestion?>(null) { value = viewModel.deleteQuestion() }
        question?.let {
            DeleteListDialog(
                // As it is on screen: a name just typed may not be saved yet
                question = it.copy(title = uiState.title),
                onConfirm = {
                    showDeleteConfirmDialog = false
                    viewModel.deleteNote(onNavigateBack)
                },
                onDismiss = { showDeleteConfirmDialog = false }
            )
        }
    }

    convertTo?.let { type ->
        AlertDialog(
            onDismissRequest = { convertTo = null },
            text = { Text(stringResource(R.string.confirm_type_change_loses_checks)) },
            confirmButton = {
                Button(onClick = {
                    convertTo = null
                    viewModel.convertToType(type)
                }) { Text(stringResource(R.string.action_continue)) }
            },
            dismissButton = {
                TextButton(onClick = { convertTo = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    if (showCategorySheet) {
        CategoryBottomSheet(
            selected = uiState.category,
            onSelect = { category ->
                showCategorySheet = false
                viewModel.updateCategory(category)
            },
            onDismiss = { showCategorySheet = false }
        )
    }

    if (showShareSheet) {
        ShareNoteBottomSheet(
            noteId = uiState.noteId,
            noteTitle = uiState.title,
            shareDirection = uiState.shareDirection,
            ownerName = uiState.ownerName,
            sharedWith = uiState.sharedWith,
            isDriveConnected = uiState.isDriveConnected,
            feedback = uiState.shareFeedback,
            onRemoveEmail = viewModel::removeCollaborator,
            onDismiss = {
                viewModel.clearShareFeedback()
                showShareSheet = false
            }
        )
    }
}
