package app.samlist.ui.common

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.samlist.R
import app.samlist.data.repository.NoteRepository.JustArchived
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** "Moved to archive · Undo" on the screen you land on when a list was archived from inside it */
@Composable
fun ArchivedMessage(
    justArchived: StateFlow<JustArchived?>,
    snackbarHostState: SnackbarHostState,
    onShown: () -> Unit,
    onUndo: (JustArchived) -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val archived by justArchived.collectAsStateWithLifecycle()
    LaunchedEffect(archived) {
        val note = archived ?: return@LaunchedEffect
        // In the screen's scope: marking it as shown restarts this effect, which would take the message away
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val result = snackbarHostState.showSnackbar(
                message = resources.getString(R.string.snackbar_note_archived),
                actionLabel = resources.getString(R.string.action_undo),
                duration = SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) onUndo(note)
        }
        onShown()
    }
}
