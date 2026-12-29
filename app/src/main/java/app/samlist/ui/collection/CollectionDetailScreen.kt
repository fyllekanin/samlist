package app.samlist.ui.collection

import android.content.Intent
import android.util.Patterns
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.samlist.R
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.NoteType
import app.samlist.data.model.ShareDirection
import app.samlist.data.repository.NoteRepository
import app.samlist.ui.common.ArchivedMessage
import app.samlist.ui.common.DeleteCollectionDialog
import app.samlist.ui.common.DeleteListDialog
import app.samlist.ui.common.LeaveCollectionDialog
import app.samlist.ui.common.MoveListsDialog
import app.samlist.ui.common.PickListsSheet
import app.samlist.ui.common.ShareHistoryPreferences
import app.samlist.ui.common.cardContainerColor
import app.samlist.ui.common.labelRes
import app.samlist.ui.common.swatchColor
import app.samlist.ui.editor.ShareFeedback
import app.samlist.ui.home.SwipeableNoteItem
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollectionDetailScreen(
    viewModel: CollectionDetailViewModel,
    onNavigateBack: () -> Unit,
    onOpenNote: (String) -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val collection = uiState.collection
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val context = LocalContext.current
    val resources = LocalResources.current
    ArchivedMessage(viewModel.justArchived, snackbarHostState, viewModel::archivedMessageShown) {
        // Back to the list you were in, as on the web
        viewModel.undoArchive(it, onOpenNote)
    }

    var showCreateNoteSheet by remember { mutableStateOf(false) }
    var showShareSheet by remember { mutableStateOf(false) }
    var showColorSheet by remember { mutableStateOf(false) }
    var deleteQuestion by remember { mutableStateOf<NoteRepository.DeleteQuestion?>(null) }
    val deleteWithUndo = { noteId: String ->
        viewModel.deleteNote(noteId) { deletedSnapshot ->
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                val result = snackbarHostState.showSnackbar(
                    message = resources.getString(R.string.snackbar_note_deleted),
                    actionLabel = resources.getString(R.string.action_undo),
                    duration = SnackbarDuration.Short
                )
                if (result == SnackbarResult.ActionPerformed) viewModel.restoreNote(deletedSnapshot)
            }
        }
    }
    val askDelete = { noteId: String ->
        scope.launch {
            val question = viewModel.deleteQuestion(noteId)
            if (question == null || question.effect == NoteRepository.DeleteEffect.ONLY_MINE) deleteWithUndo(noteId) else deleteQuestion = question
        }
        Unit
    }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showLeaveConfirm by remember { mutableStateOf(false) }
    var showPickLists by remember { mutableStateOf(false) }
    val linkBusy by viewModel.linkBusy.collectAsStateWithLifecycle()
    val linkError by viewModel.linkError.collectAsStateWithLifecycle()

    val screenBg by animateColorAsState(
        targetValue = (collection?.color ?: NoteColor.DEFAULT).cardContainerColor(),
        animationSpec = tween(250),
        label = "collection_bg"
    )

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
                colors = TopAppBarDefaults.topAppBarColors(containerColor = screenBg),
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                title = {
                    Text(
                        text = collection?.title.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    val canEditCol = collection?.canEdit != false
                    if (canEditCol) {
                        IconButton(onClick = { showColorSheet = true }) {
                            Icon(
                                imageVector = Icons.Default.Palette,
                                contentDescription = stringResource(R.string.cd_color_picker)
                            )
                        }
                    }
                    IconButton(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.togglePin()
                    }) {
                        Icon(
                            imageVector = if (collection?.isPinned == true) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                            contentDescription = stringResource(
                                if (collection?.isPinned == true) R.string.cd_unpin else R.string.cd_pin
                            )
                        )
                    }
                    if (!uiState.linkStopped) IconButton(onClick = { showShareSheet = true }) {
                        Icon(
                            imageVector = Icons.Default.PersonAdd,
                            contentDescription = stringResource(R.string.cd_share_collection),
                            tint = if (collection?.isShared == true) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                    if (canEditCol) {
                        IconButton(onClick = { showMoreMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.cd_more_options))
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false }
                        ) {
                          if (!uiState.linkStopped) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.add_existing_lists)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = null) },
                                onClick = {
                                    showMoreMenu = false
                                    showPickLists = true
                                }
                            )
                          }
                          if (uiState.isJoinedByLink) {
                            // A collection you joined by link: you can leave it, the owner manages it
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.collection_leave), color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                                },
                                onClick = {
                                    showMoreMenu = false
                                    if (uiState.linkStopped) viewModel.leaveLinkedCollection(onNavigateBack) else showLeaveConfirm = true
                                }
                            )
                          } else {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.collection_menu_rename)) },
                                leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                onClick = {
                                    showMoreMenu = false
                                    showRenameDialog = true
                                }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(R.string.collection_menu_delete),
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
                                    showDeleteConfirm = true
                                }
                            )
                          }
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (collection?.canEdit != false) {
                ExtendedFloatingActionButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showCreateNoteSheet = true
                    },
                    // The button's text isn't read out by screen readers, only the icon's description
                    icon = { Icon(Icons.Default.Add, contentDescription = stringResource(R.string.action_new_list)) },
                    text = { Text(stringResource(R.string.action_new_list)) }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (collection?.isShared == true) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clickable { showShareSheet = true }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Group,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        val summary = if (collection.shareDirection == ShareDirection.SHARED_WITH_ME) {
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
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (uiState.linkStopped && collection != null) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = stringResource(
                                R.string.collection_link_stopped,
                                collection.ownerName ?: stringResource(R.string.share_another_person)
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.leaveLinkedCollection(onNavigateBack) }) {
                            Text(stringResource(R.string.collection_remove))
                        }
                    }
                }
            }

            if (uiState.notes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = stringResource(R.string.collection_empty_screen_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.collection_empty_screen_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (collection?.canEdit != false && !uiState.linkStopped) {
                            TextButton(onClick = { showPickLists = true }) { Text(stringResource(R.string.add_existing_lists)) }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(uiState.notes, key = { it.id }) { note ->
                        SwipeableNoteItem(
                            note = note,
                            onOpen = { onOpenNote(note.id) },
                            onTogglePin = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.toggleNotePin(note.id)
                            },
                            onDelete = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                askDelete(note.id)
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
    }

    val showMoved = {
        scope.launch {
            snackbarHostState.showSnackbar(resources.getString(R.string.moved_to, collection?.title.orEmpty()))
        }
        Unit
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
    if (showPickLists) {
        val (lists, titles) = viewModel.otherLists.collectAsStateWithLifecycle().value
        PickListsSheet(
            lists = lists,
            collectionTitles = titles,
            onAdd = { ids ->
                showPickLists = false
                viewModel.addLists(ids, showMoved)
            },
            onDismiss = { showPickLists = false }
        )
    }
    val moveQuestion by viewModel.moveQuestion.collectAsStateWithLifecycle()
    moveQuestion?.let { question ->
        MoveListsDialog(
            question = question,
            onConfirm = { stop -> viewModel.answerMove(stop, showMoved) },
            onDismiss = { viewModel.answerMove(null) }
        )
    }

    if (showCreateNoteSheet) {
        ModalBottomSheet(onDismissRequest = { showCreateNoteSheet = false }) {
            Column(modifier = Modifier.padding(bottom = 28.dp)) {
                Text(
                    text = stringResource(R.string.create_sheet_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    content = { Text(stringResource(R.string.note_type_checklist), style = MaterialTheme.typography.titleMedium) },
                    supportingContent = { Text(stringResource(R.string.create_checklist_subtitle), style = MaterialTheme.typography.bodyMedium) },
                    leadingContent = { Icon(Icons.Default.Checklist, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable {
                        showCreateNoteSheet = false
                        viewModel.createNoteInCollection(NoteType.CHECKLIST, onOpenNote)
                    }
                )
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    content = { Text(stringResource(R.string.create_grocery_title), style = MaterialTheme.typography.titleMedium) },
                    supportingContent = { Text(stringResource(R.string.create_grocery_subtitle), style = MaterialTheme.typography.bodyMedium) },
                    leadingContent = { Icon(Icons.Default.ShoppingCart, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable {
                        showCreateNoteSheet = false
                        viewModel.createNoteInCollection(NoteType.CHECKLIST, onOpenNote, NoteCategory.GROCERY)
                    }
                )
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    content = { Text(stringResource(R.string.note_type_bullet), style = MaterialTheme.typography.titleMedium) },
                    supportingContent = { Text(stringResource(R.string.create_bullet_subtitle), style = MaterialTheme.typography.bodyMedium) },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.FormatListBulleted, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable {
                        showCreateNoteSheet = false
                        viewModel.createNoteInCollection(NoteType.BULLET_LIST, onOpenNote)
                    }
                )
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    content = { Text(stringResource(R.string.note_type_text), style = MaterialTheme.typography.titleMedium) },
                    supportingContent = { Text(stringResource(R.string.create_text_subtitle), style = MaterialTheme.typography.bodyMedium) },
                    leadingContent = { Icon(Icons.AutoMirrored.Filled.Notes, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable {
                        showCreateNoteSheet = false
                        viewModel.createNoteInCollection(NoteType.TEXT, onOpenNote)
                    }
                )
            }
        }
    }

    if (showShareSheet && collection != null) {
        ShareCollectionBottomSheet(
            collectionTitle = collection.title,
            shareDirection = collection.shareDirection,
            ownerName = collection.ownerName,
            sharedWith = collection.sharedWith,
            feedback = uiState.shareFeedback,
            linkUrl = uiState.linkUrl,
            isJoinedByLink = uiState.isJoinedByLink,
            linkBusy = linkBusy,
            linkError = linkError,
            onCreateLink = { onCreated -> viewModel.createLink(onCreated) },
            onStopLink = viewModel::stopLink,
            onLeave = { showLeaveConfirm = true },
            onRemoveEmail = viewModel::removeCollaborator,
            onDismiss = {
                viewModel.clearShareFeedback()
                showShareSheet = false
            }
        )
    }

    if (showColorSheet && collection != null) {
        ModalBottomSheet(onDismissRequest = { showColorSheet = false }) {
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
                        val selected = option == collection.color
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.updateColor(option)
                                showColorSheet = false
                            }
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(option.swatchColor())
                                    .border(
                                        border = BorderStroke(
                                            width = if (selected) 2.5.dp else 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                                        ),
                                        shape = CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                            Text(
                                text = stringResource(option.labelRes()),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    }

    if (showLeaveConfirm && collection != null) {
        LeaveCollectionDialog(
            title = collection.title,
            onConfirm = {
                showLeaveConfirm = false
                showShareSheet = false
                viewModel.leaveLinkedCollection(onNavigateBack)
            },
            onDismiss = { showLeaveConfirm = false }
        )
    }

    if (showDeleteConfirm && collection != null) {
        DeleteCollectionDialog(
            shared = uiState.linkUrl != null && !uiState.isJoinedByLink,
            onConfirm = {
                showDeleteConfirm = false
                viewModel.deleteCollection(onNavigateBack)
            },
            onDismiss = { showDeleteConfirm = false }
        )
    }

    if (showRenameDialog && collection != null) {
        // The cursor goes last in the name, ready to change it
        var draftTitle by remember(collection.title) {
            mutableStateOf(TextFieldValue(collection.title, TextRange(collection.title.length)))
        }
        val nameFocus = remember { FocusRequester() }
        val rename = {
            if (draftTitle.text.isNotBlank()) {
                viewModel.renameCollection(draftTitle.text)
                showRenameDialog = false
            }
        }
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text(stringResource(R.string.collection_rename_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = draftTitle,
                    onValueChange = { draftTitle = it },
                    placeholder = { Text(stringResource(R.string.collection_name_placeholder)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { rename() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(nameFocus)
                )
                LaunchedEffect(Unit) { nameFocus.requestFocus() }
            },
            confirmButton = {
                Button(
                    onClick = rename,
                    enabled = draftTitle.text.isNotBlank()
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ShareCollectionBottomSheet(
    collectionTitle: String,
    shareDirection: ShareDirection,
    ownerName: String?,
    sharedWith: List<String>,
    feedback: ShareFeedback?,
    linkUrl: String?,
    isJoinedByLink: Boolean,
    linkBusy: Boolean,
    linkError: String?,
    onCreateLink: (onCreated: (String) -> Unit) -> Unit,
    onStopLink: () -> Unit,
    onLeave: () -> Unit,
    onRemoveEmail: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isSharedWithMe = shareDirection == ShareDirection.SHARED_WITH_ME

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
                text = stringResource(R.string.collection_share_sheet_title),
                style = MaterialTheme.typography.titleMedium
            )

            if (!isJoinedByLink || linkUrl != null) {
                CollectionLinkSection(
                    collectionTitle = collectionTitle,
                    linkUrl = linkUrl,
                    canStop = !isJoinedByLink,
                    busy = linkBusy,
                    error = linkError,
                    onCreate = { onCreateLink {} },
                    onStop = onStopLink
                )
            }

            // The link's own text already says what sharing does: explain members once there are some
            if (isJoinedByLink || linkUrl != null) Text(
                text = stringResource(R.string.collection_members_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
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

            if (isJoinedByLink) {
                OutlinedButton(onClick = onLeave) {
                    Text(stringResource(R.string.collection_leave), color = MaterialTheme.colorScheme.error)
                }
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

            if (sharedWith.isEmpty()) {
                if (linkUrl == null && !isJoinedByLink) Text(
                    text = stringResource(R.string.collection_only_you),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
                if (!isSharedWithMe) {
                    // Shared by email earlier: that doesn't reach everyone's app, so offer the link for the same people
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(text = stringResource(R.string.share_migrate_note), style = MaterialTheme.typography.bodySmall)
                            Button(
                                enabled = !linkBusy,
                                onClick = {
                                    val send = { url: String ->
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, "$collectionTitle\n$url")
                                        }
                                        context.startActivity(Intent.createChooser(intent, null))
                                    }
                                    if (linkUrl != null) send(linkUrl) else onCreateLink(send)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(if (linkUrl != null) R.string.share_link_send else R.string.share_migrate_action))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Share the whole collection by link: create it, copy or send it, stop it (owners only). */
@Composable
private fun CollectionLinkSection(
    collectionTitle: String,
    linkUrl: String?,
    canStop: Boolean,
    busy: Boolean,
    error: String?,
    onCreate: () -> Unit,
    onStop: () -> Unit
) {
    val context = LocalContext.current
    var copied by remember(linkUrl) { mutableStateOf(false) }
    var confirmStop by remember { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = stringResource(R.string.share_link_title), style = MaterialTheme.typography.titleSmall)
            Text(
                text = stringResource(R.string.collection_link_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            error?.let { Text(text = it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (linkUrl != null) {
                OutlinedTextField(value = linkUrl, onValueChange = {}, readOnly = true, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !busy,
                        onClick = {
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Samlist Share Link", linkUrl))
                            copied = true
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(if (copied) R.string.share_link_copied else R.string.share_link_copy))
                    }
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_TEXT, "$collectionTitle\n$linkUrl")
                            }
                            context.startActivity(android.content.Intent.createChooser(send, null))
                        }
                    ) {
                        Text(stringResource(R.string.share_link_send))
                    }
                }
                if (canStop) {
                    TextButton(enabled = !busy, onClick = { confirmStop = true }) {
                        Text(stringResource(R.string.share_link_stop), color = MaterialTheme.colorScheme.error)
                    }
                }
            } else {
                Button(enabled = !busy, onClick = onCreate, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (busy) R.string.share_link_creating else R.string.share_link_create))
                }
            }
        }
    }
    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            text = { Text(stringResource(R.string.collection_link_confirm_stop)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmStop = false
                    onStop()
                }) {
                    Text(stringResource(R.string.share_link_stop), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmStop = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}
