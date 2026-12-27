package app.samlist.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import app.samlist.R
import app.samlist.ui.common.activeCloudName

// Banners and dialogs above the editor: sync conflict, conflict resolution, hand-edited file warning. Split out of EditorScreen.kt.

/** A thin moving line while a shared list just opened fetches what others changed. Its room is always there, so nothing jumps */
@Composable
internal fun CatchingUpLine(visible: Boolean) {
    Box(modifier = Modifier.fillMaxWidth().height(2.dp)) {
        if (!visible) return@Box
        val label = stringResource(R.string.drive_status_syncing)
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(2.dp).semantics { contentDescription = label })
    }
}

@Composable
internal fun SyncConflictBanner(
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
                text = stringResource(R.string.conflict_banner_body, activeCloudName()),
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
internal fun ConflictResolutionDialog(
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
                Text(stringResource(R.string.conflict_remote_label, activeCloudName()), style = MaterialTheme.typography.labelMedium)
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
                    Text(stringResource(R.string.action_keep_drive, activeCloudName()))
                }
            }
        }
    )
}

@Composable
internal fun ManualEditWarningBanner(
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
