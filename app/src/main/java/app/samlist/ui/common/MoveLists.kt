package app.samlist.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.samlist.R
import app.samlist.data.model.Note
import app.samlist.data.repository.MoveQuestion

/** Asked when moving lists changes who can see them (Web: `move-lists-modal`) */
@Composable
internal fun MoveListsDialog(question: MoveQuestion, onConfirm: (stopLinks: Boolean) -> Unit, onDismiss: () -> Unit) {
    var stopLinks by remember(question) { mutableStateOf(false) }
    val name = question.title?.ifBlank { question.type?.let { stringResource(it.labelRes()) }.orEmpty() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    question.targetTitle == null ->
                        stringResource(R.string.take_out_confirm, name.orEmpty(), question.leaving.joinToString(", "))
                    name != null -> stringResource(R.string.move_confirm_one, name, question.targetTitle)
                    else -> stringResource(R.string.move_confirm_many, question.noteIds.size, question.targetTitle)
                }
            )
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (question.toShared) Text(stringResource(R.string.move_gains, question.targetTitle.orEmpty()))
                question.leaving.forEach { Text(stringResource(R.string.move_leaves, it)) }
                if (question.plan.linkChoice) {
                    Column(Modifier.selectableGroup()) {
                        LinkChoice(!stopLinks, stringResource(R.string.move_keep_link)) { stopLinks = false }
                        LinkChoice(
                            stopLinks,
                            if (question.toShared) stringResource(R.string.move_stop_shared, question.targetTitle.orEmpty())
                            else stringResource(R.string.move_stop_private)
                        ) { stopLinks = true }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(stopLinks) }) {
                Text(stringResource(if (question.targetTitle == null) R.string.action_take_out else R.string.action_move))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

@Composable
private fun LinkChoice(selected: Boolean, label: String, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Picks existing lists to put into a collection */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PickListsSheet(
    lists: List<Note>,
    collectionTitles: Map<String, String>,
    onAdd: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var picked by remember { mutableStateOf(emptySet<String>()) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = 20.dp)) {
            Text(
                text = stringResource(R.string.add_existing_lists),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
            )
            if (lists.isEmpty()) {
                Text(
                    stringResource(R.string.no_lists_to_add),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(lists, key = { it.id }) { note ->
                    val details = listOfNotNull(
                        note.collectionId?.let { collectionTitles[it] },
                        if (note.isShared) stringResource(R.string.badge_shared_generic) else null
                    ).joinToString(" · ")
                    ListItem(
                        headlineContent = { Text(note.title.ifBlank { stringResource(note.type.labelRes()) }) },
                        supportingContent = if (details.isEmpty()) null else ({ Text(details) }),
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        leadingContent = { Checkbox(checked = note.id in picked, onCheckedChange = null) },
                        modifier = Modifier.toggleable(value = note.id in picked, role = Role.Checkbox) {
                            picked = if (it) picked + note.id else picked - note.id
                        }
                    )
                }
            }
            if (lists.isNotEmpty()) {
                Button(
                    onClick = { onAdd(picked.toList()) },
                    enabled = picked.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                ) {
                    Text(stringResource(R.string.add_picked, picked.size))
                }
            }
        }
    }
}
