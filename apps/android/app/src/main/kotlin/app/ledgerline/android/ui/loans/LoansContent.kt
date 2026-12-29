package app.ledgerline.android.ui.loans

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.mirror.EntryLine
import app.ledgerline.android.online.Online
import app.ledgerline.android.online.Paged
import app.ledgerline.android.ui.design.ActionsButton
import app.ledgerline.android.ui.design.ActionsSheet
import app.ledgerline.android.ui.design.Avatar
import app.ledgerline.android.ui.design.CardGap
import app.ledgerline.android.ui.design.EmptyState
import app.ledgerline.android.ui.design.FilterChip
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.LedgerCard
import app.ledgerline.android.ui.design.ListRow
import app.ledgerline.android.ui.design.LoadMore
import app.ledgerline.android.ui.design.LoadingNote
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.RetryNote
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SearchBox
import app.ledgerline.android.ui.design.SectionLabel
import app.ledgerline.android.ui.design.SheetAction
import app.ledgerline.android.ui.design.SheetTitle
import app.ledgerline.android.ui.design.SummaryFigure
import app.ledgerline.android.ui.design.TopBar
import app.ledgerline.android.ui.design.TouchTarget
import app.ledgerline.android.ui.design.tabular
import app.ledgerline.android.ui.format.dayClock
import app.ledgerline.android.ui.format.formatDay
import app.ledgerline.android.ui.home.ListBottomSpace
import app.ledgerline.android.ui.home.Muted
import app.ledgerline.android.ui.home.withPlus
import app.ledgerline.android.ui.privacy.LocalPrivacy
import app.ledgerline.android.ui.privacy.money
import app.ledgerline.android.ui.theme.LocalPalette
import app.ledgerline.api.Contact
import app.ledgerline.api.HomeLoans
import app.ledgerline.api.LoanBalance
import app.ledgerline.api.LoanPerson
import kotlin.math.abs

/** What the people list's controls show and do, as plain data. */
class LoansListActions(
    val onBack: () -> Unit,
    val onSearch: (String) -> Unit,
    val onFilter: (LoanFilter) -> Unit,
    val onOpen: (String) -> Unit,
    val onMore: () -> Unit,
    val onRetry: () -> Unit,
    /** Opens Add loan; offered once every person is read, so none is missing from the choice. */
    val onAdd: ((List<LoanPerson>) -> Unit)? = null,
)

/**
 * Loans (ADR 0046), read-only: a fixed top bar with the search box (only with eight or more people) and the Active,
 * Archived and All chips (only while someone is archived) under it, then, scrolling, one card with what is lent out
 * and what is owed, and one grouped card of people. Adding loans stays on the web (ADR 0043).
 */
@Composable
internal fun LoansListContent(
    totals: Online<HomeLoans>,
    text: String,
    filter: LoanFilter,
    state: Online<Paged<LoanPerson>>,
    actions: LoansListActions,
    modifier: Modifier = Modifier,
    list: LazyListState = rememberLazyListState(),
) {
    Column(modifier) {
        val everyone = (state as? Online.Ready)?.value?.takeIf { !it.hasMore }?.items
        val add = actions.onAdd?.takeIf { everyone != null }
        val addLabel = stringResource(R.string.loan_title_add)
        TopBar(
            stringResource(R.string.loans_title),
            onBack = actions.onBack,
            action = add?.let {
                {
                    IconButton(onClick = { it(everyone.orEmpty()) }, modifier = Modifier.size(TouchTarget).semantics { contentDescription = addLabel }) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = null)
                    }
                }
            },
        )
        val loaded = (state as? Online.Ready)?.value?.items.orEmpty()
        val chips = showChips(loaded)
        val shown = if (chips) filter else LoanFilter.Active
        if (showSearch(loaded) || chips) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (showSearch(loaded)) SearchBox(stringResource(R.string.loans_search), text, actions.onSearch, Modifier.padding(horizontal = ScreenMargin))
                if (chips) {
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = ScreenMargin), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(stringResource(R.string.loans_chip_active), shown == LoanFilter.Active) { actions.onFilter(LoanFilter.Active) }
                        FilterChip(stringResource(R.string.loans_chip_archived), shown == LoanFilter.Archived) { actions.onFilter(LoanFilter.Archived) }
                        FilterChip(stringResource(R.string.loans_chip_all), shown == LoanFilter.All) { actions.onFilter(LoanFilter.All) }
                    }
                }
            }
        }
        LazyColumn(state = list, contentPadding = PaddingValues(top = CardGap, bottom = ListBottomSpace), verticalArrangement = Arrangement.spacedBy(CardGap)) {
            if (totals is Online.Ready) item { SummaryCard(totals.value, loaded) }
            when (state) {
                Online.Loading -> item { LoadingNote(stringResource(R.string.loans_loading)) }
                Online.Offline -> item { RetryNote(stringResource(R.string.loans_offline), actions.onRetry) }
                Online.Failed -> item { RetryNote(stringResource(R.string.loans_failed), actions.onRetry) }
                is Online.Ready -> peopleItems(state.value, text, shown, actions)
            }
        }
    }
}

private fun LazyListScope.peopleItems(paged: Paged<LoanPerson>, text: String, filter: LoanFilter, actions: LoansListActions) {
    val people = visiblePeople(paged.items, filter, text)
    if (people.isEmpty()) {
        item {
            EmptyState(
                stringResource(
                    when {
                        text.isNotBlank() && showSearch(paged.items) -> R.string.loans_empty_none
                        paged.items.isEmpty() -> R.string.loans_empty
                        filter == LoanFilter.Archived -> R.string.loans_no_archived
                        else -> R.string.loans_empty
                    },
                ),
            )
        }
    } else {
        item { GroupedListCard { people.forEach { person -> row { PersonRow(person) { actions.onOpen(person.id) } } } } }
    }
    if (paged.hasMore) {
        item { LoadMore(stringResource(R.string.load_more_people), paged.loadingMore, paged.moreFailed, actions.onMore) }
    }
}

/**
 * What is lent out (and how many people owe you) beside what you owe (or that you are debt-free), from Home's own
 * figures, so the card agrees with Home; the counts come from the people read. The two sit side by side when there
 * is room (see [summaryInColumns]) and one above the other when not; a debt of nothing is muted.
 */
@Composable
private fun SummaryCard(totals: HomeLoans, people: List<LoanPerson>) {
    val palette = LocalPalette.current
    val lent = money(totals.lent.amount, totals.lent.currency)
    val borrowed = money(totals.borrowed.amount, totals.borrowed.currency)
    val owed = owesYouCount(people)
    val owing = youOweCount(people)
    val lentLabel = stringResource(R.string.loans_lent)
    val borrowedLabel = stringResource(R.string.loans_borrowed)
    val owedHint = if (owed > 0) pluralStringResource(R.plurals.loans_owe_you_count, owed, owed) else null
    val debtFree = totals.borrowed.amount <= 0
    val owingHint = when {
        debtFree -> stringResource(R.string.loans_debt_free)
        owing > 0 -> pluralStringResource(R.plurals.loans_you_owe_count, owing, owing)
        else -> null
    }
    val spoken = listOfNotNull(lentLabel, lent.spoken, owedHint, borrowedLabel, borrowed.spoken, owingHint).joinToString(", ")
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    LedgerCard(
        modifier = if (LocalPrivacy.current) Modifier.clearAndSetSemantics { contentDescription = spoken } else Modifier,
        padding = PaddingValues(16.dp),
    ) {
        BoxWithConstraints {
            val side = summaryInColumns(maxWidth.value, LocalDensity.current.fontScale, maxOf(lent.text.length, borrowed.text.length))
            val left = @Composable { modifier: Modifier ->
                SummaryFigure(lentLabel, lent.text, listOfNotNull(owedHint), modifier, labelColor = palette.accent, amountColor = MaterialTheme.colorScheme.onSurface, hintColor = muted)
            }
            val right = @Composable { modifier: Modifier ->
                SummaryFigure(
                    borrowedLabel, borrowed.text, listOfNotNull(owingHint), modifier,
                    labelColor = muted, amountColor = if (debtFree) muted else MaterialTheme.colorScheme.onSurface, hintColor = if (debtFree) palette.accent else muted,
                )
            }
            if (side) {
                Row(modifier = Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    left(Modifier.weight(1f))
                    Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(palette.border))
                    right(Modifier.weight(1f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    left(Modifier)
                    right(Modifier)
                }
            }
        }
    }
}

@Composable
private fun standingWord(standing: LoanStanding): String = stringResource(
    when (standing) {
        LoanStanding.OwesYou -> R.string.loans_owes_you
        LoanStanding.YouOwe -> R.string.loans_you_owe
        LoanStanding.Both -> R.string.loans_standing_both
        LoanStanding.Settled -> R.string.loans_settled
        LoanStanding.None -> R.string.loans_none
    },
)

/** A person: their initials, the name with how they stand (one word), and what is left on each loan. */
@Composable
internal fun PersonRow(person: LoanPerson, onClick: () -> Unit) {
    val name = if (person.archivedAt != null) stringResource(R.string.client_archived, person.name) else person.name
    val standing = standing(person)
    val hint = standingWord(standing)
    val open = person.balances.filter { it.balance.amount != 0L }
    // One direction needs no sign (the hint says it); mixed currencies keep theirs. What is owed to you is in the accent colour.
    val amounts = open.map { loan ->
        val shown = if (standing == LoanStanding.Both) money(loan.balance.amount, loan.balance.currency).withPlus(loan.balance.amount) else money(abs(loan.balance.amount), loan.balance.currency)
        shown to isOwedToYou(loan)
    }
    ListRow(
        title = name,
        subtitle = hint,
        leading = { Avatar(person.name) },
        trailing = if (amounts.isNotEmpty()) {
            {
                Column(horizontalAlignment = Alignment.End) {
                    amounts.forEach { (amount, owedToYou) ->
                        Text(amount.text, style = MaterialTheme.typography.titleMedium.tabular(), color = if (owedToYou) MaterialTheme.colorScheme.primary else Color.Unspecified, maxLines = 1, softWrap = false)
                    }
                }
            }
        } else {
            null
        },
        onClick = onClick,
        described = if (LocalPrivacy.current) listOf(name, hint, amounts.joinToString(", ") { it.first.spoken }).filter { it.isNotEmpty() }.joinToString(", ") else null,
    )
}

/**
 * What one person's screen does, as plain data. The three money moves (ADR 0050, slice 6) are offered only when the screen
 * gives them: a screen that only looks leaves them out.
 */
class PersonActions(
    val onBack: () -> Unit,
    val onRetryPerson: () -> Unit,
    val onRetryLoans: () -> Unit,
    /** Opens the Record repayment sheet; the card's one filled button while something is open. */
    val onRepay: (() -> Unit)? = null,
    /** Opens the Lend money sheet; the card's one filled button while nothing is open, else a row of its menu. */
    val onLend: (() -> Unit)? = null,
    /** Opens the Borrow money sheet; a row of the card's menu. */
    val onBorrow: (() -> Unit)? = null,
    /** Opens the Waive sheet; offered while something is open. */
    val onWaive: (() -> Unit)? = null,
    val onRename: (() -> Unit)? = null,
    val onArchive: (() -> Unit)? = null,
    val onUnarchive: (() -> Unit)? = null,
    /** Changes the balance from before Ledgerline of a loan that has one. */
    val onChangeStart: ((LoanBalance) -> Unit)? = null,
    /** Asks to delete a loan. */
    val onDelete: ((LoanBalance) -> Unit)? = null,
)

/**
 * One person (ADR 0046): a top bar with their name, a balance card (what they owe you or you owe them, once per currency)
 * with the one filled button, Record repayment while anything is open and else Lend money, and a ⋮ menu for the other
 * moves (ADR 0050, slice 6), then History: the latest moves on their loan accounts, from the phone's own entries, and the
 * balance from before Ledgerline as the last line, which opens to be changed. An archived person has no money moves, only
 * Rename, Unarchive and their balances' own actions; nothing is offered until both the person and the balance are read.
 */
@Composable
internal fun PersonContent(
    person: Online<Contact>,
    loans: Online<List<LoanBalance>>,
    movements: List<EntryLine>,
    actions: PersonActions,
    modifier: Modifier = Modifier,
) {
    Column(modifier) {
        val name = (person as? Online.Ready)?.value?.let { if (it.archivedAt != null) stringResource(R.string.client_archived, it.name) else it.name }
        TopBar(name ?: stringResource(R.string.loans_title), onBack = actions.onBack)
        LazyColumn(contentPadding = PaddingValues(top = CardGap, bottom = ListBottomSpace), verticalArrangement = Arrangement.spacedBy(CardGap)) {
            when (person) {
                Online.Loading -> item { LoadingNote(stringResource(R.string.loans_person_loading)) }
                Online.Offline -> item { RetryNote(stringResource(R.string.loans_offline), actions.onRetryPerson) }
                Online.Failed -> item { RetryNote(stringResource(R.string.loans_person_failed), actions.onRetryPerson) }
                is Online.Ready -> Unit
            }
            when (loans) {
                // One note while the person's screen loads: the balances' own line waits until the person is there.
                Online.Loading -> if (person !is Online.Loading) item { LoadingNote(stringResource(R.string.loans_person_loading)) }
                Online.Offline -> item { RetryNote(stringResource(R.string.loans_offline), actions.onRetryLoans) }
                Online.Failed -> item { RetryNote(stringResource(R.string.loans_balance_failed), actions.onRetryLoans) }
                is Online.Ready -> {
                    val shown = (person as? Online.Ready)?.value
                    item { BalanceCard(loans.value, name.orEmpty(), shown?.let { actions }, shown?.archivedAt != null) }
                }
            }
            val opening = (loans as? Online.Ready)?.value.orEmpty().filter { it.openingBalance.amount != 0L }
            val latest = latestMovements(movements)
            if (latest.isNotEmpty() || opening.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SectionLabel(stringResource(R.string.loans_history))
                        GroupedListCard {
                            latest.forEach { line -> row { MovementRow(line) } }
                            opening.forEach { loan ->
                                row { OpeningRow(loan, actions.onChangeStart?.takeIf { person is Online.Ready }?.let { change -> { change(loan) } }) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * What they owe you, or you owe them, once per currency: the word, then the amount large (or Settled for a currency at
 * nothing); with no loan yet, one muted line. With [actions] the card ends with the one filled button and the ⋮ menu.
 */
@Composable
private fun BalanceCard(loans: List<LoanBalance>, name: String, actions: PersonActions?, archived: Boolean) {
    val lines = loans.map { loan ->
        val amount = loan.balance.amount
        val label = when {
            amount > 0 -> stringResource(R.string.loans_owes_you)
            amount < 0 -> stringResource(R.string.loans_you_owe)
            else -> stringResource(R.string.loans_line_settled, loan.currency)
        }
        val shown = if (amount != 0L) money(abs(amount), loan.balance.currency) else null
        Triple(label, shown, isOwedToYou(loan))
    }
    val spoken = lines.joinToString(", ") { (label, shown, _) -> listOfNotNull(label, shown?.spoken).joinToString(" ") }
    LedgerCard(padding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Only the figures are said in words in privacy mode: the buttons below keep their own names.
            Column(
                modifier = if (LocalPrivacy.current) Modifier.clearAndSetSemantics { contentDescription = spoken } else Modifier,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (lines.isEmpty()) Text(stringResource(R.string.loans_nothing), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                lines.forEach { (label, shown, owedToYou) ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (shown != null) {
                            Text(
                                shown.text,
                                style = MaterialTheme.typography.displaySmall.tabular(),
                                color = if (owedToYou) MaterialTheme.colorScheme.primary else Color.Unspecified,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
            if (actions != null) MoveButtons(name, loans, actions, archived)
        }
    }
}

/**
 * The one filled button of the card (the web's): Record repayment while anything is open, else Lend money, and beside it a
 * ⋮ button with the other actions. A move the screen does not offer leaves its button out, and an archived person has none.
 */
@Composable
private fun MoveButtons(name: String, loans: List<LoanBalance>, actions: PersonActions, archived: Boolean) {
    var menu by rememberSaveable { mutableStateOf(false) }
    val hasOpen = loans.any { it.balance.amount != 0L }
    val primary = if (archived) null else if (hasOpen) actions.onRepay else actions.onLend
    val rows = personActions(loans, actions, archived, hasOpen)
    if (primary == null && rows.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (primary != null) {
            PrimaryButton(stringResource(if (hasOpen) R.string.loans_record_repayment else R.string.loans_lend_money), primary, Modifier.weight(1f))
        } else {
            Box(Modifier.weight(1f))
        }
        if (rows.isNotEmpty()) {
            val label = stringResource(R.string.loans_actions_for, name)
            ActionsButton(label, { menu = true }, outlined = true)
        }
    }
    if (menu) {
        ActionsSheet(name, { menu = false }, rows.map { row -> SheetAction(row.label, { menu = false; row.onClick() }, danger = row.danger) })
    }
}

/** The ⋮ menu's rows, in the web's order, then each balance's own actions (the web's Change and Delete beside them). */
@Composable
private fun personActions(loans: List<LoanBalance>, actions: PersonActions, archived: Boolean, hasOpen: Boolean): List<SheetAction> {
    val lend = stringResource(R.string.loans_lend_money)
    val borrow = stringResource(R.string.loans_borrow_money)
    val waive = stringResource(R.string.loan_title_waive)
    val rename = stringResource(R.string.loan_title_rename)
    val archive = stringResource(if (archived) R.string.loan_unarchive else R.string.loan_archive)
    val change = stringResource(R.string.loan_change_start)
    val delete = stringResource(R.string.loan_delete_loan)
    return buildList {
        if (!archived) {
            if (hasOpen) actions.onLend?.let { add(SheetAction(lend, it)) }
            actions.onBorrow?.let { add(SheetAction(borrow, it)) }
            if (hasOpen) actions.onWaive?.let { add(SheetAction(waive, it)) }
        }
        actions.onRename?.let { add(SheetAction(rename, it)) }
        (if (archived) actions.onUnarchive else actions.onArchive)?.let { add(SheetAction(archive, it)) }
        actions.onChangeStart?.let { start ->
            loans.filter { it.openingBalance.amount != 0L }.forEach { loan -> add(SheetAction(change.format(loan.currency), { start(loan) })) }
        }
        actions.onDelete?.let { remove ->
            loans.forEach { loan -> add(SheetAction(delete.format(loan.currency), { remove(loan) }, danger = true)) }
        }
    }
}

/** One move on a loan account: Sent (money out to them) or Received (money in from them), when, and with whom or what for. */
@Composable
private fun MovementRow(line: EntryLine) {
    val clock = dayClock()
    // A waiver is not money that moved: an expense is what you gave up, income what they did.
    val title = stringResource(
        when {
            line.kind == "expense" -> R.string.loans_you_waived
            line.kind == "income" -> R.string.loans_they_waived
            isSent(line) -> R.string.loans_sent
            else -> R.string.loans_received
        },
    )
    val hint = listOfNotNull(line.payee?.takeIf { it.isNotBlank() } ?: line.note?.takeIf { it.isNotBlank() }, formatDay(line.date, clock.today)).joinToString(" · ")
    val amount = money(line.amount, line.currency).withPlus(line.amount)
    ListRow(
        title = title,
        subtitle = hint,
        trailing = { Text(amount.text, style = MaterialTheme.typography.titleMedium.tabular(), maxLines = 1, softWrap = false) },
        described = if (LocalPrivacy.current) listOf(title, amount.spoken, hint).joinToString(", ") else null,
    )
}

/** The balance from before Ledgerline: what was owed to you (plus) or what you owed (minus) when you started. */
@Composable
private fun OpeningRow(loan: LoanBalance, onClick: (() -> Unit)?) {
    val title = stringResource(R.string.loans_opening)
    val hint = stringResource(R.string.loans_before_hint)
    val amount = money(loan.openingBalance.amount, loan.openingBalance.currency).withPlus(loan.openingBalance.amount)
    ListRow(
        title = title,
        subtitle = hint,
        trailing = { Text(amount.text, style = MaterialTheme.typography.titleMedium.tabular(), maxLines = 1, softWrap = false) },
        onClick = onClick,
        described = if (LocalPrivacy.current) listOf(title, amount.spoken, hint).joinToString(", ") else null,
    )
}
