package app.ledgerline.android.ui.correction

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ledgerline.android.ui.design.OnLeaving

/**
 * Update balance, or a saved balance correction to change or delete (ADR 0059). Saving works offline: the change waits in the
 * outbox until sent. [onClose] says whether the screen closed because the change was saved (a delete counts).
 */
@Composable
fun CorrectionScreen(
    target: CorrectionTarget,
    session: String,
    onClose: (saved: Boolean) -> Unit,
    viewModel: CorrectionViewModel = hiltViewModel(key = "correction"),
) {
    LaunchedEffect(session) { viewModel.open(target, session) }
    // Leaving for good forgets what was typed; a rotation or Android ending the app does not.
    OnLeaving { viewModel.leave() }
    val latest by viewModel.state.collectAsStateWithLifecycle()
    // Only this opening's state counts: the view model may still hold the last opening's (for example a finished save).
    val state = latest?.takeIf { it.session == session }
    BackHandler { onClose(false) }
    LaunchedEffect(state?.done) { if (state?.done == true) onClose(true) }
    val actions = CorrectionActions(update = viewModel::update, save = viewModel::save, delete = viewModel::delete, close = { onClose(false) })
    Scaffold { padding -> CorrectionContent(state, actions, Modifier.padding(padding).imePadding()) }
}
