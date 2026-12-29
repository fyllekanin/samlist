package app.samlist.ui.common

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.samlist.R
import app.samlist.data.repository.NoteRepository.DeleteEffect
import app.samlist.data.repository.NoteRepository.DeleteQuestion

/** Says what deleting a list does, also to the others who have it */
@Composable
fun DeleteListDialog(question: DeleteQuestion, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val title = question.title.ifBlank { stringResource(question.type.labelRes()) }
    val collection = question.collectionTitle.orEmpty()
    val deleteTitle = stringResource(R.string.confirm_delete_title, title)
    val deleteBody = stringResource(R.string.confirm_delete_note_body)
    val (body, action) = when (question.effect) {
        DeleteEffect.ONLY_MINE -> deleteBody to R.string.menu_delete_note
        DeleteEffect.LEAVES_COLLECTION -> "$deleteBody ${stringResource(R.string.move_leaves, collection)}" to R.string.menu_delete_note
        DeleteEffect.ENDS_SHARING -> "$deleteBody ${stringResource(R.string.confirm_delete_collection_shared)}" to R.string.menu_delete_note
        DeleteEffect.REMOVES_FOR_EVERYONE ->
            stringResource(R.string.confirm_remove_from_shared_collection, title, collection) to R.string.collection_remove
        DeleteEffect.LEAVES_LIST -> stringResource(R.string.confirm_leave_list, title) to R.string.leave_list
    }
    val isMine = question.effect != DeleteEffect.REMOVES_FOR_EVERYONE && question.effect != DeleteEffect.LEAVES_LIST
    AlertDialog(
        onDismissRequest = onDismiss,
        title = if (isMine) ({ Text(deleteTitle) }) else null,
        text = { Text(body) },
        confirmButton = { Button(onClick = onConfirm) { Text(stringResource(action)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}
