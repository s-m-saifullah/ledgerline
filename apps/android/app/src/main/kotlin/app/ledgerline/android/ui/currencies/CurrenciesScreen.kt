package app.ledgerline.android.ui.currencies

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
import app.ledgerline.android.ui.design.OnSignOut

/**
 * Currencies, opened from More and from Home's note about a currency with no rate. The system Back gesture closes the list of
 * currencies first, then the Add sheet, then returns. Pulling down syncs again (the list reads the phone's own copy, so a sync
 * is what brings a change made elsewhere).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CurrenciesScreen(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    bottomSpace: Dp,
    modifier: Modifier = Modifier,
    viewModel: CurrenciesViewModel = hiltViewModel(),
) {
    val view by viewModel.view.collectAsStateWithLifecycle()
    val items by viewModel.items.collectAsStateWithLifecycle()
    OnSignOut {
        viewModel.closeSheet()
        viewModel.closeForm()
        viewModel.dismissDelete()
        viewModel.dismissNotice()
    }
    BackHandler {
        when {
            view.deleteAsk -> viewModel.dismissDelete()
            view.sheet != null -> viewModel.closeSheet()
            view.form?.picking == true -> viewModel.hideList()
            view.form != null -> viewModel.closeForm()
            else -> onBack()
        }
    }
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = modifier) {
        CurrenciesContent(
            view = view,
            items = items,
            actions = CurrenciesActions(
                onBack = onBack,
                add = viewModel::startAdd,
                showList = viewModel::showList,
                hideList = viewModel::hideList,
                choose = viewModel::choose,
                closeForm = viewModel::closeForm,
                save = viewModel::add,
                refreshRates = viewModel::refreshRates,
                open = viewModel::open,
                closeSheet = viewModel::closeSheet,
                changeRate = viewModel::changeRate,
                saveRate = viewModel::saveRate,
                askDelete = viewModel::askDelete,
                dismissDelete = viewModel::dismissDelete,
                confirmDelete = viewModel::confirmDelete,
            ),
            bottomSpace = bottomSpace,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
