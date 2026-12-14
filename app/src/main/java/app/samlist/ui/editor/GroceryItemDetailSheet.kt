package app.samlist.ui.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.samlist.R
import app.samlist.data.grocery.GroceryAisle
import app.samlist.data.grocery.GroceryAisleClassifier
import app.samlist.data.grocery.GroceryItemFormatter
import app.samlist.data.local.GroceryHistoryItem
import app.samlist.data.model.ListItem
import app.samlist.ui.common.labelRes

private val QUICK_QUANTITIES_SV = listOf(
    "1 st", "2 st", "3 st", "500 g", "800 g", "1 kg", "1 liter", "2 liter", "1 paket", "2 paket", "3 paket"
)
private val QUICK_QUANTITIES_EN = listOf(
    "1 pc", "2 pcs", "3 pcs", "500 g", "800 g", "1 kg", "1 liter", "2 liters", "1 pack", "2 packs", "3 packs"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroceryItemDetailBottomSheet(
    item: ListItem,
    historyItem: GroceryHistoryItem?,
    onSave: (
        name: String,
        quantity: String?,
        note: String?,
        customAisle: GroceryAisle?,
        isFavorite: Boolean,
        recurrenceDays: Int?
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val parsed = remember(item.text) { GroceryItemFormatter.parseExisting(item.text) }
    var name by remember(item.id) { mutableStateOf(parsed.name) }
    var quantity by remember(item.id) { mutableStateOf(parsed.quantity ?: historyItem?.defaultQuantity.orEmpty()) }
    var comment by remember(item.id) { mutableStateOf(parsed.note ?: historyItem?.defaultNote.orEmpty()) }
    val autoAisle = remember(name) { GroceryAisleClassifier.classify(name) }
    var selectedAisle by remember(item.id) { mutableStateOf(historyItem?.customAisle ?: autoAisle) }
    var aisleTouched by remember(item.id) { mutableStateOf(historyItem?.customAisle != null) }
    var isFavorite by remember(item.id) { mutableStateOf(historyItem?.isFavorite ?: false) }
    var recurrenceDays by remember(item.id) { mutableStateOf(historyItem?.recurrenceDays) }

    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val isSwedish = remember(configuration) {
        val locale = configuration.locales.get(0) ?: java.util.Locale.getDefault()
        locale.language.equals("sv", ignoreCase = true)
    }
    val quickQuantities = if (isSwedish) QUICK_QUANTITIES_SV else QUICK_QUANTITIES_EN

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .heightIn(max = 620.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.grocery_item_sheet_title),
                style = MaterialTheme.typography.titleMedium
            )

            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    if (!aisleTouched) {
                        selectedAisle = GroceryAisleClassifier.classify(it)
                    }
                },
                label = { Text(stringResource(R.string.grocery_item_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = quantity,
                onValueChange = { quantity = it },
                label = { Text(stringResource(R.string.grocery_quantity_label)) },
                placeholder = { Text(stringResource(R.string.grocery_quantity_placeholder)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                quickQuantities.forEach { preset ->
                    SuggestionChip(
                        onClick = { quantity = preset },
                        label = { Text(preset) }
                    )
                }
            }

            OutlinedTextField(
                value = comment,
                onValueChange = { comment = it },
                label = { Text(stringResource(R.string.grocery_comment_label)) },
                placeholder = { Text(stringResource(R.string.grocery_comment_placeholder)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = stringResource(R.string.grocery_aisle_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GroceryAisle.entries.forEach { aisle ->
                    FilterChip(
                        selected = selectedAisle == aisle,
                        onClick = {
                            selectedAisle = aisle
                            aisleTouched = true
                        },
                        label = { Text(stringResource(aisle.labelRes())) }
                    )
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                    contentDescription = null,
                    tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.grocery_favorite_toggle),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = stringResource(R.string.grocery_favorite_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = isFavorite,
                    onCheckedChange = { isFavorite = it }
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Repeat,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.grocery_recurrence_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val options = listOf(
                    null to R.string.grocery_recurrence_none,
                    7 to R.string.grocery_recurrence_weekly,
                    14 to R.string.grocery_recurrence_biweekly,
                    30 to R.string.grocery_recurrence_monthly
                )
                options.forEach { (days, labelRes) ->
                    FilterChip(
                        selected = recurrenceDays == days,
                        onClick = { recurrenceDays = days },
                        label = { Text(stringResource(labelRes)) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = {
                        val cleanName = name.trim()
                        if (cleanName.isNotEmpty()) {
                            onSave(
                                cleanName,
                                quantity.trim().takeIf { it.isNotEmpty() },
                                comment.trim().takeIf { it.isNotEmpty() },
                                if (aisleTouched) selectedAisle else null,
                                isFavorite,
                                recurrenceDays
                            )
                            onDismiss()
                        }
                    },
                    enabled = name.isNotBlank()
                ) {
                    Text(stringResource(R.string.action_save))
                }
            }
        }
    }
}
