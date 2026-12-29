package app.ledgerline.android.ui.tags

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
 * Tags, opened from More. The system Back gesture closes an open form first, then returns to More. Pulling down syncs
 * again (the list reads the phone's own copy, so a sync is what brings changes made elsewhere). A tag's row opens its
 * actions; the first of them opens Transactions narrowed to the tag ([onViewEntries]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagsScreen(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    onViewEntries: (String) -> Unit,
    bottomSpace: Dp,
    modifier: Modifier = Modifier,
    viewModel: TagsViewModel = hiltViewModel(),
) {
    val view by viewModel.view.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val items by viewModel.items.collectAsStateWithLifecycle()
    val usage by viewModel.usage.collectAsStateWithLifecycle()
    OnSignOut {
        viewModel.closeForm()
        viewModel.closeMenu()
        viewModel.dismissDeleteAsk()
        viewModel.dismissNotice()
    }
    BackHandler {
        when {
            view.form != null -> viewModel.closeForm()
            view.deleteAsk != null -> viewModel.dismissDeleteAsk()
            view.menu != null -> viewModel.closeMenu()
            else -> onBack()
        }
    }
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = modifier) {
        TagsContent(
            view = view,
            groups = groups,
            usage = usage,
            items = items.orEmpty(),
            actions = TagsActions(
                onBack = onBack,
                setSearch = viewModel::setSearch,
                add = viewModel::startAdd,
                changeName = viewModel::changeName,
                save = viewModel::save,
                closeForm = viewModel::closeForm,
                toggleArchived = viewModel::toggleArchived,
                open = viewModel::openMenu,
                closeMenu = viewModel::closeMenu,
                viewEntries = { tag ->
                    viewModel.closeMenu()
                    onViewEntries(tag.id)
                },
                rename = viewModel::startRename,
                archive = viewModel::archive,
                unarchive = viewModel::unarchive,
                askDelete = viewModel::askDelete,
                confirmDelete = viewModel::confirmDelete,
                dismissDeleteAsk = viewModel::dismissDeleteAsk,
                archiveInstead = viewModel::archiveInstead,
            ),
            bottomSpace = bottomSpace,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
