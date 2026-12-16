package app.ledgerline.android.ui.recurring

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Recurring, opened from More (ADR 0043). The system Back gesture closes what is open first (the delete question, then the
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
) {
    val state by viewModel.rules.collectAsStateWithLifecycle()
    val names by viewModel.accountNames.collectAsStateWithLifecycle()
    val sheet by viewModel.sheet.collectAsStateWithLifecycle()
    val runs by viewModel.runs.collectAsStateWithLifecycle()
    // A rule deleted elsewhere takes its sheet with it, so Back leaves the screen rather than closing a sheet nobody sees.
    val open = openRuleOf(state, sheet)
    BackHandler {
        when {
            open != null && sheet?.askDelete == true -> viewModel.dismissDelete()
            open != null -> viewModel.close()
            else -> onBack()
        }
    }
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = {
            onRefresh()
            viewModel.retry()
        },
        modifier = modifier,
    ) {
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
            ),
            bottomSpace = bottomSpace,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
