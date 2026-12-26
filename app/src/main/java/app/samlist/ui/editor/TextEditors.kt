package app.samlist.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.samlist.R

// Plain-text and raw-Markdown editors. Split out of EditorScreen.kt.

@Composable
internal fun PlainTextEditor(
    text: String,
    enabled: Boolean = true,
    highlightQuery: String = "",
    onTextChanged: (String) -> Unit,
    onCursorLineChanged: (Int?) -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier
) {
    var fieldValue by remember { mutableStateOf(TextFieldValue(text = text, selection = TextRange(text.length))) }
    // Texts this field sent to the ViewModel that haven't come back as `text` yet. `text` arrives a frame or more
    // after the keystroke, so while typing fast it is often an older version of what the field already shows;
    // taking it as an outside change would reset the field and drop or move letters. Only text we did not send
    // ourselves (share sync, live peers, undo, …) replaces the field.
    val pendingEcho = remember { ArrayDeque<String>() }
    LaunchedEffect(text) {
        val echoAt = pendingEcho.indexOf(text)
        if (echoAt >= 0) {
            repeat(echoAt + 1) { pendingEcho.removeFirst() }
            return@LaunchedEffect
        }
        pendingEcho.clear()
        if (fieldValue.text != text) {
            val clamped = fieldValue.selection.end.coerceIn(0, text.length)
            fieldValue = TextFieldValue(text = text, selection = TextRange(clamped), composition = null)
        }
    }

    val highlightBg = MaterialTheme.colorScheme.primaryContainer
    val highlightFg = MaterialTheme.colorScheme.onPrimaryContainer
    val visualTransformation = remember(highlightQuery, highlightBg, highlightFg) {
        val q = highlightQuery.trim()
        if (q.isEmpty()) {
            androidx.compose.ui.text.input.VisualTransformation.None
        } else {
            androidx.compose.ui.text.input.VisualTransformation { raw ->
                val src = raw.text
                val lowerSrc = src.lowercase()
                val lowerQ = q.lowercase()
                val annotated = androidx.compose.ui.text.buildAnnotatedString {
                    append(src)
                    var pos = 0
                    while (pos <= lowerSrc.length) {
                        val idx = lowerSrc.indexOf(lowerQ, pos)
                        if (idx < 0) break
                        addStyle(
                            style = androidx.compose.ui.text.SpanStyle(
                                background = highlightBg,
                                color = highlightFg,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                            ),
                            start = idx,
                            end = idx + q.length
                        )
                        pos = idx + q.length.coerceAtLeast(1)
                    }
                }
                androidx.compose.ui.text.input.TransformedText(
                    annotated,
                    androidx.compose.ui.text.input.OffsetMapping.Identity
                )
            }
        }
    }

    BasicTextField(
        value = fieldValue,
        enabled = enabled,
        visualTransformation = visualTransformation,
        onValueChange = { next ->
            val prevText = fieldValue.text
            fieldValue = next
            val cursorPos = next.selection.start.coerceIn(0, next.text.length)
            val lineNum = next.text.substring(0, cursorPos).count { it == '\n' } + 1
            onCursorLineChanged(lineNum)
            if (next.text != prevText) {
                pendingEcho.addLast(next.text)
                if (pendingEcho.size > 200) pendingEcho.removeFirst()
                onTextChanged(next.text)
            }
        },
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = MaterialTheme.colorScheme.onSurface
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        decorationBox = { inner ->
            if (text.isEmpty()) {
                Text(
                    text = stringResource(R.string.editor_text_placeholder),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
            }
            inner()
        },
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .focusRequester(focusRequester)
            .onFocusChanged { focus ->
                if (!focus.isFocused) {
                    onCursorLineChanged(null)
                } else {
                    val cursorPos = fieldValue.selection.start.coerceIn(0, fieldValue.text.length)
                    val lineNum = fieldValue.text.substring(0, cursorPos).count { it == '\n' } + 1
                    onCursorLineChanged(lineNum)
                }
            }
            .padding(vertical = 8.dp)
    )
}

@Composable
internal fun RawMarkdownEditor(
    rawMarkdown: String,
    enabled: Boolean = true,
    onRawChanged: (String) -> Unit,
    onApplyAndExit: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.editor_raw_hint),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onApplyAndExit) {
                Text(stringResource(R.string.editor_apply_raw_mode))
            }
        }
        OutlinedTextField(
            value = rawMarkdown,
            enabled = enabled,
            onValueChange = onRawChanged,
            textStyle = TextStyle(
                fontFamily = FontFamily.Monospace,
                fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                color = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 16.dp)
        )
    }
}
