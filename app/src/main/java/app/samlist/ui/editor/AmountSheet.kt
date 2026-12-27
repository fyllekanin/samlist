package app.samlist.ui.editor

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.samlist.R
import app.samlist.data.grocery.Amounts

// How much of an item: used on its own for an ordinary checklist, and inside the details of a grocery item.

@Composable
private fun appLanguage(): String = LocalConfiguration.current.locales.get(0)?.language ?: "en"

/** Plus and minus, the usual units, or typed */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AmountField(amount: String, onChange: (String) -> Unit, onDone: (() -> Unit)? = null) {
    val lang = appLanguage()
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        FilledTonalIconButton(
            onClick = { onChange(Amounts.step(amount, up = false, lang)) },
            enabled = amount.isNotBlank(),
            modifier = Modifier.size(48.dp)
        ) {
            Icon(Icons.Default.Remove, contentDescription = stringResource(R.string.amount_less))
        }
        OutlinedTextField(
            value = amount,
            onValueChange = onChange,
            label = { Text(stringResource(R.string.amount)) },
            singleLine = true,
            textStyle = MaterialTheme.typography.titleMedium.copy(textAlign = TextAlign.Center),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = if (onDone != null) KeyboardActions(onDone = { onDone() }) else KeyboardActions.Default,
            modifier = Modifier.weight(1f)
        )
        FilledTonalIconButton(
            onClick = { onChange(Amounts.step(amount, up = true, lang)) },
            modifier = Modifier.size(48.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.amount_more))
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Amounts.unitChoices(lang).forEach { choice ->
            FilterChip(
                selected = Amounts.hasUnit(amount, choice),
                onClick = { onChange(Amounts.withUnit(amount, choice, lang)) },
                label = { Text(choice.first) }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AmountBottomSheet(itemId: String, name: String, current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    val lang = appLanguage()
    // Starts at 1: most people open this to say how many
    var amount by rememberSaveable(itemId) { mutableStateOf(current.ifEmpty { Amounts.step("", up = true, lang) }) }
    val save = { value: String ->
        onSave(value)
        onDismiss()
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(text = name, style = MaterialTheme.typography.titleMedium)
            AmountField(amount, onChange = { amount = it }, onDone = { save(amount) })
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (current.isNotEmpty()) {
                    TextButton(onClick = { save("") }) { Text(stringResource(R.string.amount_remove)) }
                }
                Spacer(modifier = Modifier.weight(1f))
                Button(onClick = { save(amount) }) { Text(stringResource(R.string.action_save)) }
            }
        }
    }
}

/** An item's amount beside its name */
@Composable
internal fun AmountBadge(amount: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = RoundedCornerShape(6.dp),
        modifier = modifier
    ) {
        Text(
            text = amount,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
