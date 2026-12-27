package app.samlist.ui.editor

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.samlist.R
import app.samlist.data.markdown.AddManyParser
import app.samlist.data.photo.PhotoTextReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** The camera app may write to the file we give it. From Android 18 the system no longer allows that by itself. */
private class TakePictureTo : ActivityResultContracts.TakePicture() {
    override fun createIntent(context: Context, input: Uri): Intent = super.createIntent(context, input)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
}

/** [ask]: where the question can be filled in from a link; Gemini has no such link, so there it is pasted */
private class AiApp(val name: String, val packageName: String, val site: String, val ask: String?)

private val AI_APPS = listOf(
    AiApp("ChatGPT", "com.openai.chatgpt", "https://chatgpt.com/", "https://chatgpt.com/?q="),
    AiApp("Gemini", "com.google.android.apps.bard", "https://gemini.google.com/app", null),
    AiApp("Claude", "com.anthropic.claude", "https://claude.ai/new", "https://claude.ai/new?q=")
)

private const val MAX_LINK_LENGTH = 6000
private const val WRITE = "write"
private const val ASK = "ask"
private const val CHOOSE = "choose"

/**
 * "Add many": write, paste, say or photograph a lot at once (or have an AI app write it), then tick what to add.
 * Nothing goes to an AI except the text the person wrote here, and only when they pick one. Like the Web's
 * `components/add-many-modal`.
 *
 * [text] is kept by the caller, so closing the sheet by accident loses nothing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddManyBottomSheet(
    noteId: String,
    text: String,
    onTextChange: (String) -> Unit,
    isOnList: (String) -> Boolean,
    onAdd: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val andWord = stringResource(R.string.add_many_and)
    var step by rememberSaveable { mutableStateOf(WRITE) }
    var asked by rememberSaveable { mutableStateOf<String?>(null) }
    var hint by rememberSaveable { mutableStateOf<Int?>(null) }
    var flipped by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var photoPath by rememberSaveable { mutableStateOf<String?>(null) }
    var isReading by remember { mutableStateOf(false) }
    // The text before and after what was said last. While it is untouched, it can be said again instead of added to
    var beforeSpeech by rememberSaveable { mutableStateOf("") }
    var afterSpeech by rememberSaveable { mutableStateOf<String?>(null) }
    var isRedo by rememberSaveable { mutableStateOf(false) }

    fun choose(newText: String) {
        onTextChange(newText)
        hint = null
        flipped = arrayListOf()
        if (AddManyParser.parse(newText, andWord).isNotEmpty()) step = CHOOSE
    }

    fun append(more: String, to: String = text): String = if (to.isBlank()) more else to.trimEnd() + "\n" + more

    /** Pasted or shared text: the answer if an AI was asked, else more of the same */
    fun receive(incoming: String) {
        val question = asked
        when {
            incoming.isBlank() -> hint = R.string.add_many_paste_empty
            question == null -> choose(append(incoming))
            flat(incoming) == flat(question) -> hint = R.string.add_many_paste_old
            else -> {
                asked = null
                choose(incoming)
            }
        }
    }

    DisposableEffect(asked) {
        val mine = if (asked != null) AddManyInbox.Waiting(noteId, context.findActivity()?.taskId ?: -1) else null
        AddManyInbox.waiting = mine
        onDispose { if (AddManyInbox.waiting === mine) AddManyInbox.waiting = null }
    }
    val incoming by AddManyInbox.incoming.collectAsState()
    LaunchedEffect(incoming) { AddManyInbox.take(noteId)?.let { receive(it) } }

    fun readPhoto(picture: Uri) {
        hint = null
        isReading = true
        scope.launch {
            try {
                val found = PhotoTextReader.read(context.applicationContext, picture)
                if (found.isBlank()) hint = R.string.add_many_no_text else choose(append(found))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("AddMany", "Could not read the picture", e)
                hint = R.string.add_many_photo_failed
            } finally {
                isReading = false
                photoPath?.let { File(it).delete() }
                photoPath = null
            }
        }
    }

    val takePhoto = rememberLauncherForActivityResult(TakePictureTo()) { taken ->
        val file = photoPath?.let { File(it) }
        if (taken && file != null) readPhoto(Uri.fromFile(file)) else { file?.delete(); photoPath = null }
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { picture ->
        if (picture != null) readPhoto(picture)
    }
    val speak = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val said = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
        if (said.isNotBlank()) {
            hint = null
            val before = if (isRedo) beforeSpeech else text
            val after = append(AddManyParser.spokenToLines(said, andWord), to = before)
            beforeSpeech = before
            afterSpeech = after
            onTextChange(after)
        }
    }
    val speechIntent = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, resources.configuration.locales[0]?.toLanguageTag() ?: Locale.getDefault().toLanguageTag())
            .putExtra(RecognizerIntent.EXTRA_PROMPT, resources.getString(R.string.add_many_speak_hint))
    }
    val canSpeak = remember { speechIntent.resolveActivity(context.packageManager) != null }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
    ) {
        BackHandler(enabled = step != WRITE) { step = WRITE }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (step != WRITE) {
                    IconButton(onClick = { step = WRITE }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                }
                Text(
                    text = stringResource(
                        when (step) {
                            ASK -> R.string.add_many_ask_ai
                            CHOOSE -> R.string.add_many_choose
                            else -> R.string.add_many_title
                        }
                    ),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            when (step) {
                ASK -> AskStep(
                    question = stringResource(R.string.add_many_prompt, text.trim()),
                    onAsked = { question ->
                        asked = question
                        step = WRITE
                    }
                )
                CHOOSE -> ChooseStep(
                    rows = remember(text, flipped, isOnList) {
                        AddManyParser.parse(text, andWord).map { row ->
                            val onList = isOnList(row.text)
                            Choice(row.text, onList, (row.on && !onList) != (row.text in flipped))
                        }
                    },
                    onFlip = { texts -> flipped = ArrayList(flipped.filter { it !in texts } + texts.filter { it !in flipped }) },
                    onAdd = onAdd
                )
                else -> {
                    WriteStep(
                        text = text,
                        onTextChange = {
                            hint = null
                            onTextChange(it)
                        },
                        isWaiting = asked != null,
                        isReading = isReading,
                        hint = hint,
                        onPaste = { receive(readClipboard(context)) },
                        onSpeak = if (canSpeak) ({ redo -> isRedo = redo; launchSafely { speak.launch(speechIntent) } }) else null,
                        justSpoke = afterSpeech == text,
                        onTakePhoto = {
                            launchSafely {
                                val file = File(context.cacheDir, "photos").apply { mkdirs() }.resolve("list.jpg")
                                photoPath = file.path
                                takePhoto.launch(FileProvider.getUriForFile(context, "${context.packageName}.photos", file))
                            }
                        },
                        onPickPhoto = {
                            launchSafely {
                                pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }
                        },
                        onAsk = {
                            if (text.isBlank()) {
                                hint = R.string.add_many_ask_first
                            } else {
                                hint = null
                                step = ASK
                            }
                        },
                        onNext = { choose(text) }
                    )
                }
            }
        }
    }
}

@Composable
private fun WriteStep(
    text: String,
    onTextChange: (String) -> Unit,
    isWaiting: Boolean,
    isReading: Boolean,
    hint: Int?,
    onPaste: () -> Unit,
    onSpeak: ((redo: Boolean) -> Unit)?,
    justSpoke: Boolean,
    onTakePhoto: () -> Unit,
    onPickPhoto: () -> Unit,
    onAsk: () -> Unit,
    onNext: () -> Unit
) {
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (isWaiting) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(12.dp)) {
                Text(
                    text = stringResource(R.string.add_many_waiting),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(12.dp)
                )
            }
            Button(onClick = onPaste, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.add_many_paste_answer))
            }
        }
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            placeholder = { Text(stringResource(R.string.add_many_placeholder)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            shape = RoundedCornerShape(12.dp),
            minLines = 5,
            maxLines = 8,
            modifier = Modifier.fillMaxWidth()
        )
        if (isReading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.add_many_reading), style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (hint != null) {
            Text(stringResource(hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        if (onSpeak != null && justSpoke) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToolButton(Icons.Default.Replay, R.string.add_many_speak_again, { onSpeak(true) }, Modifier.weight(1f))
                ToolButton(Icons.Default.Mic, R.string.add_many_speak_more, { onSpeak(false) }, Modifier.weight(1f))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!isWaiting) ToolButton(Icons.Default.ContentPaste, R.string.add_many_paste, onPaste, Modifier.weight(1f))
            if (onSpeak != null && !justSpoke) ToolButton(Icons.Default.Mic, R.string.add_many_speak, { onSpeak(false) }, Modifier.weight(1f))
            Box(modifier = Modifier.weight(1f)) {
                var showPhotoMenu by remember { mutableStateOf(false) }
                ToolButton(Icons.Default.PhotoCamera, R.string.add_many_photo, { if (!isReading) showPhotoMenu = true }, Modifier.fillMaxWidth())
                DropdownMenu(expanded = showPhotoMenu, onDismissRequest = { showPhotoMenu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.add_many_take_photo)) },
                        onClick = { showPhotoMenu = false; onTakePhoto() }
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.add_many_pick_photo)) },
                        onClick = { showPhotoMenu = false; onPickPhoto() }
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onAsk, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(
                    text = stringResource(R.string.add_many_ask_ai),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
            Button(onClick = onNext, enabled = text.isNotBlank() && !isReading) {
                Text(stringResource(R.string.add_many_next))
            }
        }
    }
}

@Composable
private fun ToolButton(icon: ImageVector, label: Int, onClick: () -> Unit, modifier: Modifier) {
    FilledTonalButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 8.dp),
        modifier = modifier
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(stringResource(label), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun AskStep(question: String, onAsked: (String) -> Unit) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(stringResource(R.string.add_many_ask_info), style = MaterialTheme.typography.bodyMedium)
        Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), shape = RoundedCornerShape(12.dp)) {
            Text(
                text = question,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 9,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(12.dp)
            )
        }
        AI_APPS.forEach { app ->
            AiRow(app.name) {
                copyText(context, question)
                if (openAi(context, app, question)) onAsked(question)
            }
        }
        AiRow(stringResource(R.string.add_many_other_ai)) {
            copyText(context, question)
            launchSafely {
                context.startActivity(Intent.createChooser(sendIntent(question), null))
                onAsked(question)
            }
        }
        Text(
            text = stringResource(R.string.add_many_ask_copied),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun AiRow(name: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Icon(
            Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

private data class Choice(val text: String, val onList: Boolean, val on: Boolean)

@Composable
private fun ColumnScope.ChooseStep(rows: List<Choice>, onFlip: (List<String>) -> Unit, onAdd: (List<String>) -> Unit) {
    val chosen = rows.filter { it.on }.map { it.text }
    // Takes the height that is left, so the buttons below always show
    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f, fill = false)) {
        items(rows, key = { it.text }) { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = row.on, role = Role.Checkbox) { onFlip(listOf(row.text)) }
                    .heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = row.on, onCheckedChange = null, modifier = Modifier.padding(horizontal = 8.dp))
                Column(modifier = Modifier.weight(1f).padding(vertical = 6.dp, horizontal = 6.dp)) {
                    Text(
                        text = row.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (row.on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (row.onList) {
                        Text(
                            text = stringResource(R.string.add_many_on_list),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            // Everything that isn't on the list yet, or nothing
            onClick = { onFlip(if (chosen.isEmpty()) rows.filter { !it.onList }.map { it.text } else chosen) }
        ) {
            Text(stringResource(if (chosen.isEmpty()) R.string.add_many_all else R.string.add_many_none))
        }
        Box(modifier = Modifier.weight(1f))
        Button(onClick = { onAdd(chosen) }, enabled = chosen.isNotEmpty()) {
            Text(stringResource(R.string.add_many_add, chosen.size))
        }
    }
}

private val WHITESPACE = Regex("\\s+")

private fun flat(text: String) = text.replace(WHITESPACE, " ").trim()

private fun sendIntent(text: String) = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)

/** Straight into the app when it takes shared text, otherwise its site (which opens the app if it handles links) */
private fun openAi(context: Context, app: AiApp, question: String): Boolean {
    val share = sendIntent(question).setPackage(app.packageName)
    if (share.resolveActivity(context.packageManager) != null && launchSafely { context.startActivity(share) }) return true
    val encoded = Uri.encode(question)
    val url = if (app.ask != null && encoded.length <= MAX_LINK_LENGTH) app.ask + encoded else app.site
    return launchSafely { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

/** False when the phone has no app for it */
private inline fun launchSafely(launch: () -> Unit): Boolean = try {
    launch()
    true
} catch (_: ActivityNotFoundException) {
    false
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("Samlist", text))
}

private fun readClipboard(context: Context): String {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    return clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
}
