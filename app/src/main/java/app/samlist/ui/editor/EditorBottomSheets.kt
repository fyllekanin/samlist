package app.samlist.ui.editor

import kotlinx.coroutines.launch
import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.samlist.R
import app.samlist.data.model.ListItem
import app.samlist.data.model.Note
import app.samlist.data.model.NoteCategory
import app.samlist.data.model.NoteColor
import app.samlist.data.model.SavedPlace
import app.samlist.data.reminder.NotificationHelper
import app.samlist.ui.common.formatReminderTime
import app.samlist.ui.common.icon
import app.samlist.ui.common.labelRes
import app.samlist.ui.common.swatchColor
import java.util.Calendar

// Editor bottom sheets: reminder & category (incl. store alerts), color picker, send items to another list. Split out of EditorScreen.kt.

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReminderAndCategoryBottomSheet(
    category: NoteCategory,
    locationAlertEnabled: Boolean,
    targetPlaceId: String?,
    reminderAt: Long?,
    savedPlaces: List<SavedPlace>,
    isShared: Boolean = false,
    notifyOnChanges: Boolean = false,
    onToggleNotifyOnChanges: (Boolean) -> Unit = {},
    onSelectCategory: (NoteCategory) -> Unit,
    onToggleLocationAlert: (Boolean) -> Unit,
    onSelectTargetPlace: (String?) -> Unit,
    onSetReminder: (Long) -> Unit,
    onClearReminder: () -> Unit,
    onManageStores: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var pendingAfterNotifPerm by remember { mutableStateOf<(() -> Unit)?>(null) }

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        pendingAfterNotifPerm?.invoke()
        pendingAfterNotifPerm = null
    }

    fun ensureNotificationPerm(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !NotificationHelper.hasNotificationPermission(context)
        ) {
            pendingAfterNotifPerm = action
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            action()
        }
    }

    fun openCustomDateTimePicker() {
        val now = Calendar.getInstance()
        val defaultTime = Calendar.getInstance().apply { add(Calendar.MINUTE, 5) }
        val dateDialog = DatePickerDialog(
            context,
            { _, year, month, day ->
                TimePickerDialog(
                    context,
                    { _, hour, minute ->
                        val chosen = Calendar.getInstance().apply {
                            set(Calendar.YEAR, year)
                            set(Calendar.MONTH, month)
                            set(Calendar.DAY_OF_MONTH, day)
                            set(Calendar.HOUR_OF_DAY, hour)
                            set(Calendar.MINUTE, minute)
                            set(Calendar.SECOND, 0)
                        }
                        if (chosen.timeInMillis > System.currentTimeMillis()) {
                            ensureNotificationPerm { onSetReminder(chosen.timeInMillis) }
                        }
                    },
                    defaultTime.get(Calendar.HOUR_OF_DAY),
                    defaultTime.get(Calendar.MINUTE),
                    true
                ).show()
            },
            now.get(Calendar.YEAR),
            now.get(Calendar.MONTH),
            now.get(Calendar.DAY_OF_MONTH)
        )
        dateDialog.datePicker.minDate = System.currentTimeMillis() - 1_000L
        dateDialog.show()
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.reminder_sheet_title),
                style = MaterialTheme.typography.titleMedium
            )

            if (isShared) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.reminder_shared_changes_title),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            text = stringResource(R.string.reminder_shared_changes_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = notifyOnChanges,
                        onCheckedChange = { checked ->
                            if (checked) {
                                ensureNotificationPerm { onToggleNotifyOnChanges(true) }
                            } else {
                                onToggleNotifyOnChanges(false)
                            }
                        }
                    )
                }
                HorizontalDivider()
            }

            Text(
                text = stringResource(R.string.reminder_category_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                NoteCategory.entries.forEach { option ->
                    FilterChip(
                        selected = category == option,
                        onClick = {
                            if (option == NoteCategory.NONE) {
                                onSelectCategory(option)
                            } else {
                                ensureNotificationPerm { onSelectCategory(option) }
                            }
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = option.icon(),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text(stringResource(option.labelRes())) }
                    )
                }
            }

            if (category != NoteCategory.NONE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.reminder_store_toggle_title),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            text = stringResource(
                                R.string.reminder_store_toggle_subtitle,
                                stringResource(category.labelRes()).lowercase()
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = locationAlertEnabled,
                        onCheckedChange = { checked ->
                            if (checked) {
                                ensureNotificationPerm { onToggleLocationAlert(true) }
                            } else {
                                onToggleLocationAlert(false)
                            }
                        }
                    )
                }

                val candidatePlaces = savedPlaces.filter { !it.isExcluded && it.category == category }
                if (locationAlertEnabled && candidatePlaces.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.reminder_target_store_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = targetPlaceId == null,
                            onClick = { onSelectTargetPlace(null) },
                            label = {
                                Text(
                                    stringResource(
                                        R.string.reminder_target_any_store,
                                        stringResource(category.labelRes()).lowercase()
                                    )
                                )
                            }
                        )
                        candidatePlaces.forEach { place ->
                            FilterChip(
                                selected = targetPlaceId == place.id,
                                onClick = { onSelectTargetPlace(place.id) },
                                label = { Text(place.name) }
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = onManageStores,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Storefront, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.reminder_manage_stores_button, savedPlaces.count { !it.isExcluded }))
                }
            } else {
                Text(
                    text = stringResource(R.string.reminder_store_pick_category_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider()

            Text(
                text = stringResource(R.string.reminder_time_section_title),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (reminderAt != null && reminderAt > System.currentTimeMillis()) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.reminder_scheduled_for, formatReminderTime(reminderAt)),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        TextButton(onClick = onClearReminder) {
                            Text(stringResource(R.string.reminder_clear))
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val trigger = System.currentTimeMillis() + 60L * 60L * 1000L
                        ensureNotificationPerm { onSetReminder(trigger) }
                    }
                ) {
                    Text(stringResource(R.string.reminder_preset_1h))
                }
                OutlinedButton(
                    onClick = {
                        val cal = Calendar.getInstance().apply {
                            set(Calendar.HOUR_OF_DAY, 18)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            if (timeInMillis <= System.currentTimeMillis()) {
                                add(Calendar.DAY_OF_YEAR, 1)
                            }
                        }
                        ensureNotificationPerm { onSetReminder(cal.timeInMillis) }
                    }
                ) {
                    Text(stringResource(R.string.reminder_preset_tonight))
                }
                OutlinedButton(
                    onClick = {
                        val cal = Calendar.getInstance().apply {
                            add(Calendar.DAY_OF_YEAR, 1)
                            set(Calendar.HOUR_OF_DAY, 9)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                        }
                        ensureNotificationPerm { onSetReminder(cal.timeInMillis) }
                    }
                ) {
                    Text(stringResource(R.string.reminder_preset_tomorrow))
                }
            }

            Button(
                onClick = { openCustomDateTimePicker() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.reminder_pick_custom))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ColorPickerBottomSheet(
    selectedColor: NoteColor,
    onSelectColor: (NoteColor) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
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
                    val selected = option == selectedColor
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.clickable { onSelectColor(option) }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(option.swatchColor())
                                .border(
                                    border = BorderStroke(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                                        }
                                    ),
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Text(
                            text = stringResource(option.labelRes()),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SendToListBottomSheet(
    targets: List<Note>,
    onSelectTarget: (Note) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(bottom = 28.dp)) {
            Text(
                text = stringResource(R.string.send_to_list_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
            )
            Text(
                text = stringResource(R.string.send_to_list_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            Spacer(modifier = Modifier.height(6.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp)
            ) {
                itemsIndexed(targets, key = { _, n -> n.id }) { _, target ->
                    ListItem(
                        content = {
                            Text(
                                text = target.title.ifBlank {
                                    stringResource(
                                        R.string.untitled_note,
                                        stringResource(target.type.labelRes()).lowercase()
                                    )
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        supportingContent = { Text(stringResource(target.type.labelRes())) },
                        leadingContent = {
                            Icon(
                                imageVector = if (target.category == NoteCategory.GROCERY) {
                                    Icons.Default.ShoppingCart
                                } else {
                                    Icons.Default.Checklist
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                        },
                        modifier = Modifier.clickable { onSelectTarget(target) }
                    )
                }
            }
        }
    }
}

/** What the list is for; a grocery list is sorted by aisle, and the others can remind you at the store */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CategoryBottomSheet(selected: NoteCategory, onSelect: (NoteCategory) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 28.dp)) {
            Text(
                text = stringResource(R.string.reminder_category_label),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
            )
            NoteCategory.entries.forEach { option ->
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    content = { Text(stringResource(option.labelRes())) },
                    leadingContent = { Icon(option.icon(), contentDescription = null) },
                    trailingContent = {
                        if (option == selected) Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier.selectable(selected = option == selected, onClick = { onSelect(option) })
                )
            }
        }
    }
}
