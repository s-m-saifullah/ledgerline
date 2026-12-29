package app.ledgerline.android.ui.recurring

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import app.ledgerline.android.online.Online
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ledgerline.android.ui.design.OnSignOut

/**
 * Recurring, opened from More (ADR 0043). The system Back gesture closes what is open first (the form, the delete question, then the
 * rule's sheet), then returns to More. Pulling down syncs again and reads the rules again.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecurringScreen(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    bottomSpace: Dp,
    modifier: Modifier = Modifier,
    viewModel: RecurringViewModel = hiltViewModel(),
    formModel: RuleFormViewModel = hiltViewModel(),
) {
    val state by viewModel.rules.collectAsStateWithLifecycle()
    val names by viewModel.accountNames.collectAsStateWithLifecycle()
    val sheet by viewModel.sheet.collectAsStateWithLifecycle()
    val runs by viewModel.runs.collectAsStateWithLifecycle()
    val form by formModel.ui.collectAsStateWithLifecycle()
    val changes by formModel.changes.collectAsStateWithLifecycle()
    // A rule saved (or refused because it had changed elsewhere): read the rules again.
    LaunchedEffect(changes) { if (changes > 0) viewModel.retry() }
    val timeZone = (state as? Online.Ready)?.value?.timeZone
    // A rule deleted elsewhere takes its sheet with it, so Back leaves the screen rather than closing a sheet nobody sees.
    val open = openRuleOf(state, sheet)
    OnSignOut {
        viewModel.close()
        formModel.close()
    }
    BackHandler {
        when {
            form != null -> formModel.close()
            open != null && sheet?.askDelete == true -> viewModel.dismissDelete()
            open != null -> viewModel.close()
            else -> onBack()
        }
    }
    // Held here, above the rule form, which takes the list off the screen.
    val list = rememberLazyListState()
    val content = @Composable {
        RecurringContent(
            state = state,
            accountNames = names,
            sheet = sheet,
            runs = runs,
            actions = RecurringActions(
                onBack = onBack,
                retry = viewModel::retry,
                open = viewModel::open,
                closeSheet = viewModel::close,
                togglePaused = viewModel::togglePaused,
                askDelete = viewModel::askDelete,
                dismissDelete = viewModel::dismissDelete,
                confirmDelete = viewModel::confirmDelete,
                skip = viewModel::skip,
                add = { timeZone?.let(formModel::startAdd) },
                edit = { rule ->
                    viewModel.close()
                    timeZone?.let { formModel.startEdit(rule, it) }
                },
            ),
            bottomSpace = bottomSpace,
            modifier = Modifier.fillMaxSize(),
            form = form,
            formActions = RuleFormActions(
                cancel = formModel::close,
                change = formModel::change,
                save = formModel::save,
                toggleNewCategory = formModel::toggleNewCategory,
                setNewCategoryName = formModel::setNewCategoryName,
                createCategory = formModel::createCategory,
                createTag = formModel::createTag,
            ),
            list = list,
        )
    }
    // A form is not refreshed from under the owner's thumb.
    if (form != null) {
        Box(modifier) { content() }
    } else {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                onRefresh()
                viewModel.retry()
            },
            modifier = modifier,
        ) { content() }
    }
}
