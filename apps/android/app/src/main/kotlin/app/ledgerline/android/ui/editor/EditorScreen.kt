package app.ledgerline.android.ui.editor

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
import app.ledgerline.android.R
import app.ledgerline.android.ui.design.OnLeaving

/** Add, edit or delete an entry or a transfer. Saving works offline: the change waits in the outbox until sent. */
@Composable
fun EditorScreen(target: EditorTarget, session: String, onClose: () -> Unit, onDuplicate: (EditorTarget) -> Unit = {}, viewModel: EditorViewModel = hiltViewModel(key = "editor")) {
    LaunchedEffect(session) { viewModel.open(target, session) }
    // Leaving the editor for good forgets what was typed; a rotation or Android ending the app does not.
    OnLeaving { viewModel.leave() }
    val latest by viewModel.state.collectAsStateWithLifecycle()
    // Only this opening's state counts: the view model may still hold the last opening's (for example a finished save).
    val state = latest?.takeIf { it.session == session }
    val newCategory by viewModel.newCategory.collectAsStateWithLifecycle()
    val tagCreation by viewModel.tagCreation.collectAsStateWithLifecycle()
    BackHandler(onBack = onClose)
    LaunchedEffect(state?.done) { if (state?.done == true) onClose() }
    val title = when {
        target is EditorTarget.Fix -> R.string.editor_title_fix
        target is EditorTarget.DuplicateEntry -> R.string.editor_title_duplicate_entry
        target is EditorTarget.DuplicateTransfer -> R.string.editor_title_duplicate_transfer
        state?.isNew == true -> R.string.editor_title_new
        state?.form?.mode == EntryMode.Transfer -> R.string.editor_title_transfer
        else -> R.string.editor_title_entry
    }
    val actions = EditorActions(
        update = viewModel::update,
        save = viewModel::save,
        delete = viewModel::delete,
        close = onClose,
        toggleNewCategory = viewModel::toggleNewCategory,
        setNewCategoryName = viewModel::setNewCategoryName,
        createCategory = viewModel::createCategory,
        createTag = viewModel::createTag,
        duplicate = { viewModel.duplicateTarget()?.let(onDuplicate) },
    )
    Scaffold { padding -> EditorContent(state, newCategory, title, actions, Modifier.padding(padding).imePadding(), tagCreation) }
}
