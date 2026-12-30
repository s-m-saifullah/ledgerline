package app.ledgerline.android.ui.accounts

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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.ui.design.ActionsContent
import app.ledgerline.android.ui.design.CardGap
import app.ledgerline.android.ui.design.EmptyState
import app.ledgerline.android.ui.design.FoldRow
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.LedgerSheet
import app.ledgerline.android.ui.design.LoadingNote
import app.ledgerline.android.ui.design.Question
import app.ledgerline.android.ui.design.RowHeight
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SectionLabel
import app.ledgerline.android.ui.design.SheetAction
import app.ledgerline.android.ui.design.TopBar
import app.ledgerline.android.ui.design.TouchTarget
import app.ledgerline.android.ui.design.WriteCopy
import app.ledgerline.android.ui.design.tabular
import app.ledgerline.android.ui.design.text
import app.ledgerline.android.ui.home.accountTypeLabel
import app.ledgerline.android.ui.privacy.money
import app.ledgerline.android.ui.privacy.spokenWhenPrivate
import app.ledgerline.android.ui.theme.LocalPalette

/** What the Accounts screens' controls do, so their content stays a function of plain data. */
class AccountsActions(
    val onBack: () -> Unit,
    val add: () -> Unit,
    val toggleArchived: () -> Unit,
    /** A row was tapped: its actions sheet opens. */
    val open: (AccountItem) -> Unit,
    val closeMenu: () -> Unit,
    val edit: (AccountRow) -> Unit,
    val askArchive: (AccountRow) -> Unit,
    val askUnarchive: (AccountRow) -> Unit,
    val confirmArchive: () -> Unit,
    val dismissArchiveAsk: () -> Unit,
    val askDelete: (AccountRow) -> Unit,
    val confirmDelete: () -> Unit,
    val dismissDeleteAsk: () -> Unit,
    val archiveInstead: () -> Unit,
    val changeName: (String) -> Unit,
    val changeType: (String) -> Unit,
    val changeCurrency: (String) -> Unit,
    val changeAmount: (String) -> Unit,
    val changeNegative: (Boolean) -> Unit,
    val toggleSettings: () -> Unit,
    val changeBonusRate: (String) -> Unit,
    val changeBonusCategory: (String?) -> Unit,
    val changeFee: (String) -> Unit,
    val changeFeeCategory: (String?) -> Unit,
    val save: () -> Unit,
    val closeForm: () -> Unit,
    /** Opens Update balance for an account (ADR 0059). */
    val updateBalance: (AccountRow) -> Unit = {},
)

/** The words for a refused account write. */
internal val AccountWriteCopy = WriteCopy(forbidden = R.string.account_error_forbidden, offline = R.string.write_error_offline)

/**
 * The Accounts screen as plain data (ADR 0046): a top bar with Add, two cards of accounts (money to hand, then cards and
 * loans) with the archived ones in a fold; a row opens its actions. While a form is open it is the whole screen.
 */
@Composable
fun AccountsContent(
    view: AccountsView,
    groups: AccountGroups?,
    actions: AccountsActions,
    bottomSpace: Dp,
    modifier: Modifier = Modifier,
    list: LazyListState = rememberLazyListState(),
) {
    view.form?.let { form ->
        AccountFormContent(form, view, actions, modifier)
        return
    }
    view.menu?.let { item -> LedgerSheet(actions.closeMenu) { AccountActionsContent(item.row, actions) } }
    view.archiveAsk?.let { ask -> ArchiveQuestion(ask, actions) }
    view.deleteAsk?.let { ask -> DeleteQuestion(ask, actions) }
    Column(modifier) {
        TopBar(
            stringResource(R.string.accounts_title),
            onBack = actions.onBack,
            action = {
                if (groups != null) {
                    val add = stringResource(R.string.accounts_add)
                    IconButton(onClick = actions.add, modifier = Modifier.size(TouchTarget).semantics { contentDescription = add }) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = LocalPalette.current.accent)
                    }
                }
            },
        )
        LazyColumn(state = list, modifier = Modifier.weight(1f), contentPadding = PaddingValues(top = CardGap, bottom = bottomSpace), verticalArrangement = Arrangement.spacedBy(CardGap)) {
            view.error?.let { problem -> item { Message(problem.text(AccountWriteCopy), isError = true) } }
                ?: view.notice?.let { notice -> item { Message(notice.text(), isError = false) } }
            when {
                groups == null -> item { LoadingNote(stringResource(R.string.accounts_opening)) }
                groups.isEmpty -> item { EmptyState(stringResource(R.string.accounts_none)) }
                else -> {
                    if (groups.liquid.isNotEmpty()) item { Group(stringResource(R.string.accounts_cash), groups.liquid, actions.open) }
                    if (groups.debt.isNotEmpty()) item { Group(stringResource(R.string.accounts_debt), groups.debt, actions.open) }
                    if (groups.archived.isNotEmpty()) {
                        item {
                            GroupedListCard {
                                row { FoldRow(pluralStringResource(R.plurals.accounts_archived_fold, groups.archived.size, groups.archived.size), view.archivedOpen, onToggle = actions.toggleArchived) }
                                if (view.archivedOpen) groups.archived.forEach { account -> row { AccountListRow(account, actions.open) } }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Group(title: String, items: List<AccountItem>, open: (AccountItem) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("$title (${items.size})")
        GroupedListCard { items.forEach { account -> row { AccountListRow(account, open) } } }
    }
}

/** One account: its name and one hint (type, currency and what a balance means when it is not plain money to hand), and its balance. */
@Composable
private fun AccountListRow(item: AccountItem, open: (AccountItem) -> Unit) {
    val palette = LocalPalette.current
    val row = item.row
    val note = balanceNote(row.type, item.balance)
    val hint = listOfNotNull(
        stringResource(accountTypeLabel(row.type)),
        row.currency,
        when (note) {
            BalanceNote.Overdrawn -> stringResource(R.string.account_note_overdrawn)
            BalanceNote.Owed -> stringResource(R.string.account_note_owed)
            BalanceNote.Credit -> stringResource(R.string.account_note_credit)
            BalanceNote.None -> null
        },
    ).joinToString(" · ")
    val balance = money(item.balance, row.currency)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.account_open_for, row.name), role = Role.Button, onClick = { open(item) })
            .heightIn(min = RowHeight)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(row.name, style = MaterialTheme.typography.titleMedium)
            // Money to hand below zero is the only red.
            Text(hint, style = MaterialTheme.typography.bodySmall, color = if (note == BalanceNote.Overdrawn) palette.danger else palette.muted)
        }
        Text(
            balance.text,
            style = MaterialTheme.typography.titleMedium.tabular(),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.spokenWhenPrivate(balance.spoken),
        )
    }
}

@Composable
private fun AccountNotice.text(): String = when (this) {
    is AccountNotice.Added -> stringResource(R.string.account_notice_added, name)
    is AccountNotice.Saved -> stringResource(R.string.account_notice_saved, name)
    is AccountNotice.Archived -> stringResource(R.string.account_notice_archived, name)
    is AccountNotice.Unarchived -> stringResource(R.string.account_notice_unarchived, name)
    is AccountNotice.Deleted -> stringResource(R.string.account_notice_deleted, name)
    AccountNotice.BalanceUpdated -> stringResource(R.string.account_notice_balance_updated)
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

/**
 * An account's actions as a sheet (ADR 0046): Update balance (not for an archived account or a client's balance, ADR 0059),
 * Edit, Archive or Unarchive, and Delete in red.
 */
@Composable
internal fun AccountActionsContent(account: AccountRow, actions: AccountsActions, modifier: Modifier = Modifier) {
    val choices = buildList {
        if (account.archivedAt == null && account.contactId == null) add(SheetAction(stringResource(R.string.account_update_balance), { actions.updateBalance(account) }))
        add(SheetAction(stringResource(R.string.account_edit), { actions.edit(account) }))
        if (account.archivedAt == null) add(SheetAction(stringResource(R.string.account_archive), { actions.askArchive(account) }))
        else add(SheetAction(stringResource(R.string.account_unarchive), { actions.askUnarchive(account) }))
        // As on the web the item is always there: the question that follows says what stops a delete, and recommends archiving.
        add(SheetAction(stringResource(R.string.account_delete), { actions.askDelete(account) }, danger = true))
    }
    ActionsContent(account.name, actions.closeMenu, choices, modifier)
}

/** Archive and Unarchive each ask once, as the web does; both are reversible. */
@Composable
internal fun ArchiveQuestion(ask: ArchiveAsk, actions: AccountsActions) {
    val name = ask.account.name
    if (ask.restore) {
        Question(
            title = stringResource(R.string.account_unarchive_title),
            confirm = stringResource(R.string.account_unarchive),
            onConfirm = actions.confirmArchive,
            onDismiss = actions.dismissArchiveAsk,
        ) { Text(stringResource(R.string.account_unarchive_body, name)) }
    } else {
        Question(
            title = stringResource(R.string.account_archive_title),
            confirm = stringResource(R.string.account_archive),
            onConfirm = actions.confirmArchive,
            onDismiss = actions.dismissArchiveAsk,
        ) { Text(stringResource(R.string.account_archive_body, name)) }
    }
}

/** Delete asks first; when entries use the account it explains and recommends archiving, and nothing is sent. */
@Composable
internal fun DeleteQuestion(ask: DeleteAsk, actions: AccountsActions) {
    val name = ask.account.name
    if (ask.uses == 0) {
        Question(
            title = stringResource(R.string.account_delete_title),
            confirm = stringResource(R.string.account_delete),
            onConfirm = actions.confirmDelete,
            onDismiss = actions.dismissDeleteAsk,
            danger = true,
        ) { Text(stringResource(R.string.account_delete_body, name)) }
        return
    }
    Question(
        title = stringResource(R.string.account_delete_blocked_title),
        confirm = stringResource(if (ask.canArchiveInstead) R.string.account_delete_archive_instead else R.string.close),
        onConfirm = if (ask.canArchiveInstead) actions.archiveInstead else actions.dismissDeleteAsk,
        onDismiss = actions.dismissDeleteAsk,
        cancel = if (ask.canArchiveInstead) stringResource(R.string.close) else null,
    ) {
        Text(pluralStringResource(R.plurals.account_delete_blocked, ask.uses, name, ask.uses))
        if (ask.canArchiveInstead) Text(stringResource(R.string.account_delete_blocked_archive))
    }
}
