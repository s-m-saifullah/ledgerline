package app.ledgerline.android.ui.tags

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.mirror.TagRow
import app.ledgerline.android.ui.design.CardGap
import app.ledgerline.android.ui.design.EmptyState
import app.ledgerline.android.ui.design.FoldRow
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.LedgerSheet
import app.ledgerline.android.ui.design.LoadingNote
import app.ledgerline.android.ui.design.RowHeight
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SearchBox
import app.ledgerline.android.ui.design.TopBar
import app.ledgerline.android.ui.design.TouchTarget
import app.ledgerline.android.ui.design.text
import app.ledgerline.android.ui.editor.TagWriteCopy
import app.ledgerline.android.ui.theme.LocalPalette

/** What the Tags screen's controls do, so its content stays a function of plain data. */
class TagsActions(
    val onBack: () -> Unit,
    val setSearch: (String) -> Unit,
    val add: () -> Unit,
    val changeName: (String) -> Unit,
    val save: () -> Unit,
    val closeForm: () -> Unit,
    val toggleArchived: () -> Unit,
    /** A row was tapped: its actions sheet opens. */
    val open: (TagRow) -> Unit,
    val closeMenu: () -> Unit,
    val viewEntries: (TagRow) -> Unit,
    val rename: (TagRow) -> Unit,
    val archive: (TagRow) -> Unit,
    val unarchive: (TagRow) -> Unit,
    val askDelete: (TagRow) -> Unit,
    val confirmDelete: () -> Unit,
    val dismissDeleteAsk: () -> Unit,
    val archiveInstead: () -> Unit,
)

/**
 * The Tags screen as plain data (ADR 0046): a top bar with Add, a fixed search (it never moves while the list changes
 * under it), one card of tags with how many transactions each has, and the archived ones in a fold. A tag's row opens
 * Transactions narrowed to it.
 */
@Composable
fun TagsContent(
    view: TagsView,
    groups: TagGroups?,
    usage: Map<String, Int>,
    items: List<TagRow>,
    actions: TagsActions,
    bottomSpace: Dp,
    modifier: Modifier = Modifier,
) {
    view.form?.let { form -> LedgerSheet(actions.closeForm) { TagFormContent(form, items, view.saving, view.error, actions) } }
    view.menu?.let { tag -> LedgerSheet(actions.closeMenu) { TagActionsContent(tag, actions) } }
    view.deleteAsk?.let { ask -> DeleteQuestion(ask, actions) }
    Column(modifier) {
        TopBar(
            stringResource(R.string.tags_title),
            onBack = actions.onBack,
            action = {
                if (groups != null) {
                    val add = stringResource(R.string.tags_add)
                    IconButton(onClick = actions.add, modifier = Modifier.size(TouchTarget).semantics { contentDescription = add }) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = LocalPalette.current.accent)
                    }
                }
            },
        )
        SearchBox(stringResource(R.string.tags_search), view.search, actions.setSearch, Modifier.padding(horizontal = ScreenMargin))
        // The list takes the rest of the screen, so a pull down on the empty space under a short list still refreshes.
        LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(top = CardGap, bottom = bottomSpace), verticalArrangement = Arrangement.spacedBy(CardGap)) {
            // A sheet's own error is said in the sheet; one with no sheet open (archive, delete) is said here.
            val problem = if (view.form == null) view.error else null
            if (problem != null) item { Message(problem.text(TagWriteCopy), isError = true) }
            else view.notice?.let { notice -> item { Message(notice.text(), isError = false) } }
            when {
                groups == null -> item { LoadingNote(stringResource(R.string.tags_opening)) }
                groups.active.isEmpty() && groups.archived.isEmpty() -> item {
                    EmptyState(stringResource(if (items.isEmpty()) R.string.tags_empty else R.string.tags_none_match))
                }
                else -> {
                    if (groups.active.isNotEmpty()) {
                        item { GroupedListCard { groups.active.forEach { tag -> row { TagRowView(tag, usage[tag.id] ?: 0, actions.open) } } } }
                    }
                    if (groups.archived.isNotEmpty()) {
                        // A search that finds archived tags shows them without a tap.
                        val open = view.archivedOpen || view.search.isNotBlank()
                        item {
                            GroupedListCard {
                                row { FoldRow(pluralStringResource(R.plurals.tags_archived_fold, groups.archived.size, groups.archived.size), open, onToggle = actions.toggleArchived) }
                                if (open) groups.archived.forEach { tag -> row { TagRowView(tag, usage[tag.id] ?: 0, actions.open) } }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One tag: its name and one hint, how many transactions carry it. */
@Composable
private fun TagRowView(tag: TagRow, uses: Int, open: (TagRow) -> Unit) {
    val palette = LocalPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.tag_open_for, tag.name), role = Role.Button, onClick = { open(tag) })
            .heightIn(min = RowHeight)
            .padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(tag.name, style = MaterialTheme.typography.titleMedium)
            Text(pluralStringResource(R.plurals.tag_uses, uses, uses), style = MaterialTheme.typography.bodySmall, color = palette.muted)
        }
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = palette.muted, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun TagNotice.text(): String = when (this) {
    is TagNotice.Added -> stringResource(R.string.tag_notice_added, name)
    is TagNotice.Renamed -> stringResource(R.string.tag_notice_renamed, name)
    is TagNotice.Archived -> stringResource(R.string.tag_notice_archived, name)
    is TagNotice.Unarchived -> stringResource(R.string.tag_notice_unarchived, name)
    is TagNotice.Deleted -> stringResource(R.string.tag_notice_deleted, name)
}

/** What just worked, or why a write did not, read out when it appears. */
@Composable
private fun Message(text: String, isError: Boolean) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = ScreenMargin).semantics { liveRegion = LiveRegionMode.Polite },
    )
}
