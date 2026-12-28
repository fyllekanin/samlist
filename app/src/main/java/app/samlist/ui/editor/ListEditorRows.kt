package app.samlist.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.samlist.R
import app.samlist.data.grocery.GroceryItemDetails
import app.samlist.data.grocery.GroceryItemFormatter
import app.samlist.data.model.ListItem
import app.samlist.data.sync.CheckMark

// Rows used by the list editors: checklist row, add-item row, reorder buttons, live peer badges / drafts. Split out of EditorScreen.kt.

@Composable
internal fun ChecklistRow(
    item: ListItem,
    enabled: Boolean = true,
    focusedPeerName: String? = null,
    onFocusChanged: (Boolean) -> Unit = {},
    isGroceryMode: Boolean,
    isFavorite: Boolean,
    onToggle: () -> Unit,
    onUpdateText: (String) -> Unit,
    onEditDetails: () -> Unit,
    onRemove: () -> Unit,
    /** Who ticked it off, in a shared list */
    doneBy: String? = null,
    modifier: Modifier = Modifier,
    /** The handle to drag the row by */
    tools: @Composable RowScope.() -> Unit = {}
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

    // In an ordinary list the field holds only the name; the amount is a button beside it. What follows the name
    // (" — 2 liter") is as it was when the editing began, or typing a dash would move words out of the field.
    val plain = remember(item.text, isGroceryMode) {
        if (isGroceryMode) GroceryItemDetails(item.text) else GroceryItemFormatter.parsePlain(item.text)
    }
    var restWhileEditing by remember { mutableStateOf("") }
    val rest = if (isEditingInline) restWhileEditing else item.text.removePrefix(plain.name).takeIf { item.text.startsWith(plain.name) }.orEmpty()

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
            onCheckedChange = { if (enabled) onToggle() },
            modifier = Modifier.semantics { contentDescription = item.text } // for screen readers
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
                        AmountBadge(qty)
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
                value = item.text.removeSuffix(rest),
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
                    // Not when someone else changed the amount meanwhile: the field then shows all of it
                    val keep = if (it.isNotBlank() && (item.text.isEmpty() || item.text.endsWith(rest))) rest else ""
                    if (it.contains("\n")) {
                        onUpdateText(it.replace("\n", " ").trimEnd() + keep)
                        isEditingInline = false
                        rowFocusManager.clearFocus()
                    } else {
                        onUpdateText(it + keep)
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
                        if (focus.isFocused && !isEditingInline) restWhileEditing = rest
                        isEditingInline = focus.isFocused
                        onFocusChanged(focus.isFocused)
                    }
                    .padding(vertical = 8.dp)
            )
            if (!isGroceryMode) {
                // Ends the editing first: the field knows only the amount from when it began
                val chooseAmount = {
                    rowFocusManager.clearFocus()
                    onEditDetails()
                }
                plain.note?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                }
                val amount = plain.quantity
                if (amount != null) {
                    val label = stringResource(R.string.amount) + ": " + amount
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clickable(enabled = enabled, onClickLabel = label, onClick = chooseAmount)
                            .heightIn(min = 40.dp)
                            .padding(horizontal = 4.dp)
                    ) {
                        AmountBadge(amount)
                    }
                } else if (isEditingInline && enabled) {
                    // Offered while the item is being edited, so lists without amounts stay calm
                    TextButton(onClick = chooseAmount) { Text("+ " + stringResource(R.string.amount)) }
                }
            }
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
        if (doneBy != null) {
            val label = stringResource(R.string.checked_by, doneBy)
            Text(
                text = doneBy,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 110.dp)
                    .padding(horizontal = 6.dp)
                    .semantics { contentDescription = label }
            )
        }
        tools()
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
internal fun AddListItemRow(
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    onFocusChanged: (Boolean) -> Unit = {},
    onAddMany: () -> Unit,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onSubmit: () -> Unit
) {
    // Told once, until "Add many" has been used or the hint closed
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("samlist_app_prefs", android.content.Context.MODE_PRIVATE) }
    var showHint by remember { mutableStateOf(!prefs.getBoolean("add_many_hint_seen", false)) }
    val hintSeen = {
        showHint = false
        prefs.edit().putBoolean("add_many_hint_seen", true).apply()
    }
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
                .focusRequester(focusRequester)
                .onFocusChanged { focus -> onFocusChanged(focus.isFocused) }
                .padding(vertical = 10.dp)
        )
        if (value.isNotBlank()) {
            TextButton(onClick = onSubmit) {
                Text(stringResource(R.string.action_add))
            }
        } else {
            TextButton(onClick = {
                hintSeen()
                onAddMany()
            }) {
                Text(stringResource(R.string.add_many))
            }
        }
    }
    if (showHint) AddManyHint(onSeen = hintSeen)
}

@Composable
private fun AddManyHint(onSeen: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.add_many_hint, stringResource(R.string.add_many)),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp)
            )
            TextButton(onClick = onSeen) {
                Text(stringResource(R.string.add_many_hint_ok))
            }
        }
    }
}

@Composable
internal fun checkedByName(mark: CheckMark, me: CheckMark): String = when {
    mark.by == me.by || (mark.name.isNotEmpty() && mark.name == me.name) -> stringResource(R.string.you)
    else -> mark.name.ifEmpty { stringResource(R.string.peer_someone) }
}

@Composable
internal fun ReorderButtons(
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
internal fun PeerRowBadge(name: String) {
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
internal fun PeerDraftPreviewRow(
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
