package app.ledgerline.android.ui.accounts

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ledgerline.android.ui.correction.CorrectionScreen
import app.ledgerline.android.ui.correction.CorrectionTarget
import app.ledgerline.android.ui.correction.CorrectionViewModel
import app.ledgerline.android.ui.design.OnSignOut
import java.util.UUID

/**
 * Accounts, opened from More (or from Home's empty state with [startWithAdd], which opens the Add form at once). The system
 * Back gesture closes what is open first (the form, a question, the actions sheet), then returns to More. Pulling down syncs
 * again: the list reads the phone's own copy, so a sync is what brings changes made elsewhere.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    bottomSpace: Dp,
    modifier: Modifier = Modifier,
    startWithAdd: Boolean = false,
    viewModel: AccountsViewModel = hiltViewModel(),
    correctionViewModel: CorrectionViewModel = hiltViewModel(key = "correction"),
) {
    val view by viewModel.view.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    // Once only: the screen is built again after a rotation or a lock, and the form opened then may have words in it.
    var startedAdd by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (startWithAdd && !startedAdd) {
            startedAdd = true
            viewModel.startAdd()
        }
    }
    OnSignOut {
        viewModel.closeForm()
        viewModel.closeMenu()
        viewModel.dismissArchiveAsk()
        viewModel.dismissDeleteAsk()
        viewModel.dismissNotice()
    }
    // Held here, above the form and Update balance, which both take the list off the screen.
    val list = rememberLazyListState()
    // Update balance, as "<opening>|<account>": one opening of its screen, kept through a rotation. It replaces the list, and its own Back comes first.
    var updating by rememberSaveable { mutableStateOf<String?>(null) }
    updating?.let { opened ->
        val (session, accountId) = opened.split("|", limit = 2)
        CorrectionScreen(
            CorrectionTarget.UpdateBalance(accountId), session,
            onClose = { saved -> updating = null; if (saved) viewModel.showBalanceUpdated() },
            viewModel = correctionViewModel,
        )
        return
    }
    BackHandler {
        when {
            view.form != null -> viewModel.closeForm()
            view.deleteAsk != null -> viewModel.dismissDeleteAsk()
            view.archiveAsk != null -> viewModel.dismissArchiveAsk()
            view.menu != null -> viewModel.closeMenu()
            else -> onBack()
        }
    }
    val content = @Composable {
        AccountsContent(
            view = view,
            groups = groups,
            actions = AccountsActions(
                onBack = onBack,
                add = viewModel::startAdd,
                toggleArchived = viewModel::toggleArchived,
                open = viewModel::openMenu,
                closeMenu = viewModel::closeMenu,
                edit = viewModel::startEdit,
                askArchive = viewModel::askArchive,
                askUnarchive = viewModel::askUnarchive,
                confirmArchive = viewModel::confirmArchive,
                dismissArchiveAsk = viewModel::dismissArchiveAsk,
                askDelete = viewModel::askDelete,
                confirmDelete = viewModel::confirmDelete,
                dismissDeleteAsk = viewModel::dismissDeleteAsk,
                archiveInstead = viewModel::archiveInstead,
                changeName = viewModel::changeName,
                changeType = viewModel::changeType,
                changeCurrency = viewModel::changeCurrency,
                changeAmount = viewModel::changeAmount,
                changeNegative = viewModel::changeNegative,
                toggleSettings = viewModel::toggleSettings,
                changeBonusRate = viewModel::changeBonusRate,
                changeBonusCategory = viewModel::changeBonusCategory,
                changeFee = viewModel::changeFee,
                changeFeeCategory = viewModel::changeFeeCategory,
                save = viewModel::save,
                closeForm = viewModel::closeForm,
                updateBalance = { account ->
                    viewModel.closeMenu()
                    updating = "${UUID.randomUUID()}|${account.id}"
                },
            ),
            bottomSpace = bottomSpace,
            modifier = Modifier.fillMaxSize(),
            list = list,
        )
    }
    // A form is not refreshed from under the owner's thumb.
    if (view.form != null) {
        androidx.compose.foundation.layout.Box(modifier) { content() }
    } else {
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = modifier) { content() }
    }
}
