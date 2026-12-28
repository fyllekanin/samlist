package app.samlist.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.samlist.R
import app.samlist.data.markdown.ListGroups
import app.samlist.data.model.ListItem
import kotlinx.coroutines.delay
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.ReorderableLazyListState
import sh.calvin.reorderable.rememberReorderableLazyListState

// Changing the order by dragging, and a person's own groups (`ListGroups`): shared by the checklist and the bullet list.

/** What the list editors can ask for about order and groups */
internal class ListOrderActions(
    val moveBefore: (id: String, beforeId: String?) -> Unit,
    val moveUp: (String) -> Unit,
    val moveDown: (String) -> Unit,
    val addGroup: (String) -> Unit,
    val renameGroup: (id: String, name: String) -> Unit,
    val remove: (String) -> Unit,
    /** New items go to this group; null = last in the list */
    val addTo: (String?) -> Unit
)

/** The order on screen while a row is dragged; the list itself changes once, when it is let go */
internal class ListOrder(
    val reorderable: ReorderableLazyListState,
    val shown: List<ListItem>,
    val letGo: (String) -> Unit,
    val movingId: String?,
    val showArrows: (String?) -> Unit
)

@Composable
internal fun rememberListOrder(items: List<ListItem>, listState: LazyListState, actions: ListOrderActions): ListOrder {
    var dragged by remember { mutableStateOf<List<String>?>(null) }
    var movingId by rememberSaveable { mutableStateOf<String?>(null) }
    val current by rememberUpdatedState(items)
    val haptic = LocalHapticFeedback.current
    val reorderable = rememberReorderableLazyListState(listState) { from, to ->
        val ids = dragged ?: current.map { it.id }
        val fromAt = ids.indexOf(from.key)
        val toAt = ids.indexOf(to.key)
        if (fromAt >= 0 && toAt >= 0) {
            dragged = ids.toMutableList().apply { add(toAt, removeAt(fromAt)) }
            haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        }
    }
    // The new order comes back with the list; until then the old one must not flash by
    LaunchedEffect(items, reorderable.isAnyItemDragging) {
        if (dragged != null && !reorderable.isAnyItemDragging) {
            delay(250L)
            dragged = null
        }
    }
    val shown = remember(items, dragged) {
        dragged?.let { ids ->
            val byId = items.associateBy { it.id }
            ids.mapNotNull { byId[it] } + items.filter { it.id !in ids }
        } ?: items
    }
    val shownNow by rememberUpdatedState(shown)
    return ListOrder(
        reorderable = reorderable,
        shown = shown,
        letGo = { id ->
            if (dragged != null && current.any { it.id == id }) actions.moveBefore(id, ListGroups.droppedBefore(current, shownNow, id))
        },
        movingId = movingId,
        showArrows = { movingId = it }
    )
}

/** A row that can be dragged; [content] gets the handle to put in it (empty when there is nothing to move) */
@Composable
internal fun LazyItemScope.OrderedRow(
    item: ListItem,
    order: ListOrder,
    actions: ListOrderActions,
    canMove: Boolean,
    content: @Composable (tools: @Composable RowScope.() -> Unit) -> Unit
) {
    ReorderableItem(order.reorderable, key = item.id, enabled = canMove) { isDragging ->
        Surface(
            color = if (isDragging) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface.copy(alpha = 0f),
            shape = RoundedCornerShape(10.dp),
            shadowElevation = if (isDragging) 6.dp else 0.dp
        ) {
            content { if (canMove) MoveTools(item, order, actions, this@ReorderableItem) }
        }
    }
}

/** Drag it, or tap it for arrows; screen readers get "move up" and "move down" */
@Composable
private fun MoveTools(item: ListItem, order: ListOrder, actions: ListOrderActions, scope: ReorderableCollectionItemScope) {
    val haptic = LocalHapticFeedback.current
    val label = stringResource(R.string.drag_to_move) + ": " + (ListGroups.groupName(item.text) ?: item.text)
    val up = stringResource(R.string.cd_move_up)
    val down = stringResource(R.string.cd_move_down)
    if (order.movingId == item.id) {
        ReorderButtons(canMoveUp = true, canMoveDown = true, onMoveUp = { actions.moveUp(item.id) }, onMoveDown = { actions.moveDown(item.id) })
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = with(scope) {
            Modifier
                .draggableHandle(
                    onDragStarted = {
                        order.showArrows(null)
                        haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                    },
                    onDragStopped = { order.letGo(item.id) }
                )
                .clip(RoundedCornerShape(8.dp))
                .clickable { order.showArrows(if (order.movingId == item.id) null else item.id) }
                .size(width = 36.dp, height = 44.dp)
                .semantics {
                    contentDescription = label
                    customActions = listOf(
                        CustomAccessibilityAction(up) { actions.moveUp(item.id); true },
                        CustomAccessibilityAction(down) { actions.moveDown(item.id); true }
                    )
                }
        }
    ) {
        Icon(
            imageVector = Icons.Default.DragIndicator,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        )
    }
}

@Composable
internal fun GroupRow(
    item: ListItem,
    left: Int,
    enabled: Boolean,
    actions: ListOrderActions,
    onAddHere: () -> Unit,
    tools: @Composable RowScope.() -> Unit
) {
    val name = ListGroups.groupName(item.text).orEmpty()
    var typed by remember(name) { mutableStateOf(name) }
    var isFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BasicTextField(
            value = typed,
            enabled = enabled,
            onValueChange = {
                typed = it.replace("\n", "")
                if (it.contains("\n")) focusManager.clearFocus()
            },
            textStyle = MaterialTheme.typography.titleSmall.copy(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { focus ->
                    if (isFocused && !focus.isFocused) {
                        if (typed.isBlank()) typed = name else if (typed.trim() != name) actions.renameGroup(item.id, typed)
                    }
                    isFocused = focus.isFocused
                }
                .semantics { heading() }
                .padding(vertical = 8.dp, horizontal = 12.dp)
        )
        Text(
            text = "$left",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp)
        )
        if (enabled) {
            IconButton(onClick = onAddHere, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(R.string.add_to_group, name),
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        tools()
        if (enabled) {
            IconButton(onClick = { actions.remove(item.id) }, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.remove_group) + ": " + name,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Above the add field while new items go into a group further up; tap to go back to the end of the list */
@Composable
internal fun AddingToGroup(name: String, onStop: () -> Unit) {
    InputChip(
        selected = true,
        onClick = onStop,
        label = { Text(stringResource(R.string.add_to_group, name), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = { Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp)) },
        modifier = Modifier.padding(start = 12.dp, top = 6.dp)
    )
}

@Composable
internal fun NewGroupRow(onAddGroup: (String) -> Unit) {
    var isNaming by rememberSaveable { mutableStateOf(false) }
    if (!isNaming) {
        TextButton(onClick = { isNaming = true }) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.new_group), modifier = Modifier.padding(start = 6.dp))
        }
        return
    }
    var name by rememberSaveable { mutableStateOf("") }
    var wasFocused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val done = {
        if (isNaming) {
            isNaming = false
            if (name.isNotBlank()) onAddGroup(name)
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp)) {
            if (name.isEmpty()) {
                Text(
                    stringResource(R.string.group_name_placeholder),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val label = stringResource(R.string.group_name_placeholder)
            BasicTextField(
                value = name,
                onValueChange = {
                    name = it.replace("\n", "")
                    if (it.contains("\n")) done()
                },
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
                keyboardActions = KeyboardActions(onDone = { done() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .onFocusChanged {
                        if (wasFocused && !it.isFocused) done()
                        wasFocused = it.isFocused
                    }
                    .semantics { contentDescription = label }
            )
        }
        TextButton(onClick = { done() }) { Text(stringResource(R.string.action_add)) }
    }
}
