package app.samlist.ui.editor

import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.samlist.R
import app.samlist.data.grocery.GroceryAisleClassifier
import app.samlist.data.grocery.GroceryItemFormatter
import app.samlist.data.local.GroceryHistoryItem
import app.samlist.data.markdown.ListGroups
import app.samlist.data.markdown.RowIds
import app.samlist.data.model.ListItem
import app.samlist.data.sync.CheckMark
import app.samlist.ui.common.icon
import app.samlist.ui.common.labelRes

// Bullet list and checklist editors (grocery aisles, done section, drag/reorder, live peers). Split out of EditorScreen.kt.

/**
 * After adding an item: scrolls just enough that the add field, pushed down by the new row, stays above the keyboard,
 * with the items just added in view over it.
 */
private suspend fun LazyListState.keepAddRowInView(key: String) {
    repeat(2) { withFrameNanos { } } // the new row is there only after the next layout
    repeat(5) {
        val top = layoutInfo.viewportStartOffset
        val bottom = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
        val row = layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
        val by = when {
            row == null -> (bottom - top) / 2 // just out of sight, below
            row.offset + row.size > bottom -> minOf(row.offset + row.size - bottom, row.offset - top)
            else -> 0
        }
        if (by <= 0) return
        if (animateScrollBy(by.toFloat()) == 0f) return
    }
}

@Composable
internal fun BulletListEditor(
    items: List<ListItem>,
    enabled: Boolean = true,
    filterQuery: String = "",
    peerByIndex: Map<Int, String>,
    peerDrafts: Map<String, String>,
    onFocusIndexChanged: (Int, Boolean) -> Unit,
    onDraftActivity: (String, Boolean) -> Unit,
    initialDraft: String = "",
    onDraftHeld: (String) -> Unit = {},
    onAddItem: (String) -> Unit,
    onAddMany: () -> Unit,
    addFocus: FocusRequester,
    onUpdateItem: (String, String) -> Unit,
    orderActions: ListOrderActions,
    addToGroupId: String? = null,
    onRemoveItem: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by rememberSaveable { mutableStateOf(initialDraft) } // survives rotation
    SideEffect { onDraftHeld(draft) }
    val bulletListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val bulletScope = androidx.compose.runtime.rememberCoroutineScope()
    val q = filterQuery.trim()
    val visibleItems = remember(items, q) {
        if (q.isEmpty()) items else ListGroups.withoutGroups(items).filter { it.text.contains(q, ignoreCase = true) }
    }
    val addingTo = items.firstOrNull { it.id == addToGroupId }?.let { ListGroups.groupName(it.text) }
    val order = rememberListOrder(visibleItems, bulletListState, orderActions)
    val addHere = { groupId: String ->
        orderActions.addTo(groupId)
        addFocus.requestFocus()
    }

    LazyColumn(
        state = bulletListState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 80.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        itemsIndexed(order.shown, key = { _, item -> item.id }) { _, item ->
            OrderedRow(item, order, orderActions, canMove = enabled && q.isEmpty() && items.size > 1) { tools ->
                if (ListGroups.groupName(item.text) != null) {
                    val inside = remember(items) { ListGroups.itemsInGroup(items, item.id).size }
                    GroupRow(item, inside, enabled, orderActions, onAddHere = { addHere(item.id) }, tools = tools)
                    return@OrderedRow
                }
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
                    modifier = rowModifier,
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
                    tools()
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
        }

        if (enabled) {
            item(key = "add_bullet_row") {
                Column {
                    peerDrafts.forEach { (peerName, draftText) ->
                        PeerDraftPreviewRow(peerName = peerName, draftText = draftText)
                    }
                    if (addingTo != null) AddingToGroup(addingTo) { orderActions.addTo(null) }
                    AddListItemRow(
                        value = draft,
                        placeholder = stringResource(R.string.editor_add_bullet),
                        onValueChange = {
                            if (it.contains("\n")) {
                                onAddItem(it)
                                draft = ""
                                onDraftActivity("", true)
                                bulletScope.launch { bulletListState.keepAddRowInView("add_bullet_row") }
                            } else {
                                draft = it
                                onDraftActivity(it, true)
                            }
                        },
                        onFocusChanged = { focused -> onDraftActivity(if (focused) draft else "", focused) },
                        onAddMany = onAddMany,
                        focusRequester = addFocus,
                        onSubmit = {
                            onAddItem(draft)
                            draft = ""
                            onDraftActivity("", true)
                            bulletScope.launch { bulletListState.keepAddRowInView("add_bullet_row") }
                        }
                    )
                    if (q.isEmpty()) {
                        NewGroupRow {
                            orderActions.addGroup(it)
                            addFocus.requestFocus()
                            bulletScope.launch { bulletListState.keepAddRowInView("add_bullet_row") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChecklistEditor(
    items: List<ListItem>,
    enabled: Boolean = true,
    filterQuery: String = "",
    peerByIndex: Map<Int, String>,
    peerDrafts: Map<String, String>,
    onFocusIndexChanged: (Int, Boolean) -> Unit,
    onDraftActivity: (String, Boolean) -> Unit,
    initialDraft: String = "",
    onDraftHeld: (String) -> Unit = {},
    isGroceryMode: Boolean,
    groupByAisle: Boolean,
    groceryHistory: List<GroceryHistoryItem>,
    onToggleGroupByAisle: () -> Unit,
    onAtStoreNudge: () -> Unit = {},
    onAddFromHistory: (GroceryHistoryItem) -> Unit,
    onEditGroceryItem: (String) -> Unit,
    onAddItem: (String) -> Unit,
    onAddMany: () -> Unit,
    addFocus: FocusRequester,
    onUpdateItem: (String, String) -> Unit,
    onToggleItem: (String) -> Unit,
    orderActions: ListOrderActions,
    addToGroupId: String? = null,
    checkedBy: Map<String, CheckMark> = emptyMap(),
    myCheckMark: CheckMark = CheckMark(),
    onRemoveItem: (String) -> Unit,
    onUncheckAll: () -> Unit,
    onClearChecked: () -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by rememberSaveable { mutableStateOf(initialDraft) } // survives rotation
    SideEffect { onDraftHeld(draft) }
    var checkedExpanded by remember { mutableStateOf(false) }
    val checklistState = androidx.compose.foundation.lazy.rememberLazyListState()
    val checklistScope = androidx.compose.runtime.rememberCoroutineScope()
    val q = filterQuery.trim()
    val filteredItems = remember(items, q) {
        if (q.isEmpty()) items else ListGroups.withoutGroups(items).filter { it.text.contains(q, ignoreCase = true) }
    }
    val unchecked = filteredItems.filterNot { it.isChecked }
    val checked = filteredItems.filter { it.isChecked }
    val addingTo = items.firstOrNull { it.id == addToGroupId }?.let { ListGroups.groupName(it.text) }
    val order = rememberListOrder(unchecked, checklistState, orderActions)
    val addHere = { groupId: String ->
        orderActions.addTo(groupId)
        addFocus.requestFocus()
    }
    val things = remember(items) { ListGroups.withoutGroups(items) }
    val whoDidIt = remember(things, checkedBy) { things.zip(RowIds.keys(things)).associate { (item, key) -> item.id to checkedBy[key] } }
    val allDoneCelebration = things.isNotEmpty() && things.none { !it.isChecked } && q.isEmpty()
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
            ListGroups.withoutGroups(unchecked).groupBy { item ->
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
                        onToggle = { onToggleItem(item.id) },
                        onUpdateText = { onUpdateItem(item.id, it) },
                        onEditDetails = { onEditGroceryItem(item.id) },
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
            itemsIndexed(order.shown, key = { _, item -> item.id }) { _, item ->
                OrderedRow(item, order, orderActions, canMove = enabled && q.isEmpty() && unchecked.size > 1) { tools ->
                    if (ListGroups.groupName(item.text) != null) {
                        val left = remember(items) { ListGroups.itemsInGroup(items, item.id).count { !it.isChecked } }
                        GroupRow(item, left, enabled, orderActions, onAddHere = { addHere(item.id) }, tools = tools)
                        return@OrderedRow
                    }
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
                        onToggle = { onToggleItem(item.id) },
                        onUpdateText = { onUpdateItem(item.id, it) },
                        onEditDetails = { onEditGroceryItem(item.id) },
                        onRemove = { onRemoveItem(item.id) },
                        tools = tools
                    )
                }
            }
        }

        if (enabled) {
            item(key = "add_checklist_row") {
                Column {
                    peerDrafts.forEach { (peerName, draftText) ->
                        PeerDraftPreviewRow(peerName = peerName, draftText = draftText)
                    }
                    if (addingTo != null) AddingToGroup(addingTo) { orderActions.addTo(null) }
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
                                checklistScope.launch { checklistState.keepAddRowInView("add_checklist_row") }
                            } else {
                                draft = it
                                onDraftActivity(it, true)
                            }
                        },
                        onFocusChanged = { focused -> onDraftActivity(if (focused) draft else "", focused) },
                        onAddMany = onAddMany,
                        focusRequester = addFocus,
                        onSubmit = {
                            onAddItem(draft)
                            draft = ""
                            onDraftActivity("", true)
                            checklistScope.launch { checklistState.keepAddRowInView("add_checklist_row") }
                        }
                    )
                    if (!isGroceryMode && q.isEmpty()) {
                        NewGroupRow {
                            orderActions.addGroup(it)
                            addFocus.requestFocus()
                            checklistScope.launch { checklistState.keepAddRowInView("add_checklist_row") }
                        }
                    }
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
                            onToggle = { onToggleItem(item.id) },
                            onUpdateText = { onUpdateItem(item.id, it) },
                            onEditDetails = { onEditGroceryItem(item.id) },
                            doneBy = whoDidIt[item.id]?.let { checkedByName(it, myCheckMark) },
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
