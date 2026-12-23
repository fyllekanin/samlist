package app.samlist.ui.common

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.samlist.R

/** [shared]: you share it by link, which ends for the others too */
@Composable
fun DeleteCollectionDialog(shared: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val body = stringResource(R.string.confirm_delete_collection_body)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.confirm_delete_collection_title)) },
        text = { Text(if (shared) "$body " + stringResource(R.string.confirm_delete_collection_shared) else body) },
        confirmButton = { Button(onClick = onConfirm) { Text(stringResource(R.string.collection_menu_delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

@Composable
fun LeaveCollectionDialog(title: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(stringResource(R.string.collection_leave_confirm, title)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.collection_leave), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}
