package app.samlist.ui.editor

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import app.samlist.SamlistApplication
import android.util.Patterns
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.samlist.R
import app.samlist.data.model.ShareDirection
import app.samlist.ui.common.ShareHistoryPreferences

// Share sheet: share link (create / copy / reset / stop); lists shared by email earlier can switch to a link. Split out of EditorScreen.kt.

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ShareNoteBottomSheet(
    noteId: String,
    noteTitle: String,
    shareDirection: ShareDirection,
    ownerName: String?,
    sharedWith: List<String>,
    isDriveConnected: Boolean,
    feedback: ShareFeedback?,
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
                                        shareApp?.noteRepository?.linkPassedOn(noteId)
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
                                        shareApp?.noteRepository?.linkPassedOn(noteId)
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
                if (!isSharedWithMe) {
                    // Shared by email (before links were the only way): email access doesn't reach everyone's app,
                    // so offer the link, ready to send to the same people
                    val migrateScope = rememberCoroutineScope()
                    var migrateBusy by remember { mutableStateOf(false) }
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(text = stringResource(R.string.share_migrate_note), style = MaterialTheme.typography.bodySmall)
                            Button(
                                enabled = !migrateBusy,
                                onClick = {
                                    migrateBusy = true
                                    migrateScope.launch {
                                        val url = activeShareUrl
                                            ?: shareApp?.noteRepository?.createOrGetShareLink(noteId)?.getOrNull()
                                        migrateBusy = false
                                        if (url != null) {
                                            activeShareUrl = url
                                            val send = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, "$noteTitle\n$url")
                                            }
                                            context.startActivity(Intent.createChooser(send, null))
                                            shareApp?.noteRepository?.linkPassedOn(noteId)
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(stringResource(if (activeShareUrl != null) R.string.share_link_send else R.string.share_migrate_action))
                            }
                        }
                    }
                }
            }
        }
    }
}
