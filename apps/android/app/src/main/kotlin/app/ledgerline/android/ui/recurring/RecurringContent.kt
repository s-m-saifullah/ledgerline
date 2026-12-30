package app.ledgerline.android.ui.recurring

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.online.Online
import app.ledgerline.android.ui.design.CardGap
import app.ledgerline.android.ui.design.EmptyState
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.IconAvatar
import app.ledgerline.android.ui.design.LedgerCard
import app.ledgerline.android.ui.design.LedgerSheet
import app.ledgerline.android.ui.design.ListRow
import app.ledgerline.android.ui.design.LoadingNote
import app.ledgerline.android.ui.design.Question
import app.ledgerline.android.ui.design.RetryNote
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SecondaryButton
import app.ledgerline.android.ui.design.SectionLabel
import app.ledgerline.android.ui.design.SheetTitle
import app.ledgerline.android.ui.design.TopBar
import app.ledgerline.android.ui.design.TouchTarget
import app.ledgerline.android.ui.design.WriteCopy
import app.ledgerline.android.ui.design.tabular
import app.ledgerline.android.ui.design.text
import app.ledgerline.android.ui.format.formatDay
import app.ledgerline.android.ui.privacy.money
import app.ledgerline.android.ui.privacy.spokenWhenPrivate
import app.ledgerline.android.ui.theme.LocalPalette
import app.ledgerline.api.RecurringRule
import app.ledgerline.api.RecurringRun
import java.time.LocalDate
import kotlin.math.abs

/** What the Recurring screen's controls do, so its content stays a function of plain data. */
class RecurringActions(
    val onBack: () -> Unit,
    val retry: () -> Unit,
    /** A row was tapped: its sheet opens. */
    val open: (RecurringRule) -> Unit,
    val closeSheet: () -> Unit,
    val togglePaused: () -> Unit,
    val askDelete: () -> Unit,
    val dismissDelete: () -> Unit,
    val confirmDelete: () -> Unit,
    val skip: (RecurringRun) -> Unit,
    /** Add rule (the top bar's button, and the empty state's). */
    val add: () -> Unit = {},
    /** The sheet's Edit: opens the form for the rule. */
    val edit: (RecurringRule) -> Unit = {},
)

/** The words for a refused recurring write. */
internal val RecurringWriteCopy = WriteCopy(forbidden = R.string.recurring_error_forbidden, offline = R.string.write_error_offline)

/**
 * The Recurring screen as plain data (ADR 0046, the web's Recurring page): a top bar, one card of rules, each a name, one
 * hint ("Expense · Every month · Next Nov 1") and its amount with the account (or what needs attention) under it; a row
 * opens the rule's sheet, which edits it. A ledger with no time zone says so first, and makes no rule; a viewer's rows open
 * nothing and make none. While a [form] is open it is the whole screen.
 */
@Composable
fun RecurringContent(
    state: Online<RecurringData>,
    accountNames: Map<String, String>,
    sheet: RuleSheetUi?,
    runs: Online<List<RecurringRun>>,
    actions: RecurringActions,
    bottomSpace: Dp,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
    form: RuleFormUi? = null,
    formActions: RuleFormActions? = null,
    list: LazyListState = rememberLazyListState(),
) {
    if (form != null && formActions != null) {
        RuleFormContent(form, formActions, modifier)
        return
    }
    val openRule = openRuleOf(state, sheet)
    if (openRule != null && sheet != null) {
        LedgerSheet(actions.closeSheet) { RuleSheetContent(openRule, sheet, runs, today, actions) }
        if (sheet.askDelete) DeleteRuleQuestion(openRule, actions)
    }
    Column(modifier) {
        val canAdd = (state as? Online.Ready)?.value?.let { it.canWrite && it.timeZone != null } == true
        TopBar(
            stringResource(R.string.recurring_title),
            onBack = actions.onBack,
            action = {
                if (canAdd) {
                    val add = stringResource(R.string.recurring_add)
                    IconButton(onClick = actions.add, modifier = Modifier.size(TouchTarget).semantics { contentDescription = add }) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = LocalPalette.current.accent)
                    }
                }
            },
        )
        LazyColumn(state = list, modifier = Modifier.weight(1f), contentPadding = PaddingValues(top = CardGap, bottom = bottomSpace), verticalArrangement = Arrangement.spacedBy(CardGap)) {
            when (state) {
                Online.Loading -> item { LoadingNote(stringResource(R.string.recurring_loading)) }
                Online.Offline -> item { RetryNote(stringResource(R.string.recurring_offline), actions.retry) }
                Online.Failed -> item { RetryNote(stringResource(R.string.recurring_failed), actions.retry) }
                is Online.Ready -> {
                    val data = state.value
                    if (data.timeZone == null) item { TimeZoneNotice() }
                    if (data.rules.isEmpty()) {
                        item {
                            EmptyState(
                                stringResource(R.string.recurring_none),
                                if (data.canWrite && data.timeZone != null) stringResource(R.string.recurring_add_first) to actions.add else null,
                            )
                        }
                    } else {
                        item {
                            GroupedListCard {
                                data.rules.forEach { rule -> row { RuleRow(rule, accountNames[rule.accountId], today, if (data.canWrite) actions.open else null) } }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimeZoneNotice() {
    LedgerCard {
        Text(stringResource(R.string.recurring_timezone_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.recurring_timezone_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "Every month", "Every 2 weeks". */
@Composable
internal fun everyText(frequency: String, interval: Int): String {
    val plural = when (frequency) {
        "day" -> R.plurals.recurring_every_days
        "week" -> R.plurals.recurring_every_weeks
        "year" -> R.plurals.recurring_every_years
        else -> R.plurals.recurring_every_months
    }
    return pluralStringResource(plural, interval, interval)
}

@Composable
private fun standingText(standing: RuleStanding, today: LocalDate): String = when (standing) {
    is RuleStanding.Next -> stringResource(R.string.recurring_next, formatDay(standing.date, today))
    RuleStanding.Ended -> stringResource(R.string.recurring_ended)
    RuleStanding.Paused -> stringResource(R.string.recurring_paused)
    RuleStanding.PausedNoAccess -> stringResource(R.string.recurring_paused_no_access)
}

private fun kindLabel(kind: String) = when (kind) {
    "income" -> R.string.kind_income
    "transfer" -> R.string.kind_transfer
    else -> R.string.kind_expense
}

/** The one hint of a rule: "Expense · Every month · Next Nov 1". */
@Composable
internal fun ruleHint(rule: RecurringRule, today: LocalDate): String =
    listOf(stringResource(kindLabel(rule.kind)), everyText(rule.frequency, rule.interval), standingText(ruleStanding(rule), today)).joinToString(" · ")

@Composable
private fun RuleRow(rule: RecurringRule, accountName: String?, today: LocalDate, open: ((RecurringRule) -> Unit)?) {
    val palette = LocalPalette.current
    val amount = money(abs(rule.amount.amount), rule.amount.currency)
    val note = endNote(rule, accountName)
    ListRow(
        title = rule.title,
        subtitle = ruleHint(rule, today),
        leading = { IconAvatar(R.drawable.ic_repeat) },
        trailing = {
            Column(horizontalAlignment = Alignment.End) {
                Text(amount.text, style = MaterialTheme.typography.titleMedium.tabular(), maxLines = 1, softWrap = false, modifier = Modifier.spokenWhenPrivate(amount.spoken))
                when (note) {
                    is EndNote.Attention -> Text(
                        pluralStringResource(R.plurals.recurring_needs_attention, note.count.toInt(), note.count.toInt()),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.danger,
                    )
                    is EndNote.OnAccount -> Text(note.name, style = MaterialTheme.typography.bodySmall, color = palette.muted, maxLines = 1)
                    EndNote.None -> Unit
                }
            }
        },
        onClick = open?.let { { it(rule) } },
        onClickLabel = stringResource(R.string.recurring_open_for, rule.title),
    )
}

/** A rule's sheet: Pause or Resume and Delete rule (in red), then what the rule has done, with a way to skip what needs attention. */
@Composable
internal fun RuleSheetContent(rule: RecurringRule, sheet: RuleSheetUi, runs: Online<List<RecurringRun>>, today: LocalDate, actions: RecurringActions, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.padding(horizontal = ScreenMargin)) {
            SheetTitle(rule.title, actions.closeSheet, cancelLabel = stringResource(R.string.close))
            Text(ruleHint(rule, today), style = MaterialTheme.typography.bodySmall, color = palette.muted)
        }
        sheet.error?.let { problem ->
            Text(
                problem.text(RecurringWriteCopy),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = ScreenMargin).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        GroupedListCard {
            row { ListRow(title = stringResource(R.string.recurring_edit), enabled = !sheet.busy, onClick = { actions.edit(rule) }) }
            row {
                ListRow(
                    title = stringResource(if (rule.paused) R.string.recurring_resume else R.string.recurring_pause),
                    enabled = !sheet.busy,
                    onClick = actions.togglePaused,
                )
            }
            row {
                ListRow(
                    title = stringResource(R.string.recurring_delete),
                    titleColor = if (sheet.busy) palette.muted else palette.danger,
                    enabled = !sheet.busy,
                    onClick = actions.askDelete,
                )
            }
        }
        SectionLabel(stringResource(R.string.recurring_history))
        when (runs) {
            Online.Loading -> Padded { LoadingNote(stringResource(R.string.recurring_history_loading)) }
            Online.Offline -> Text(stringResource(R.string.recurring_history_offline), style = MaterialTheme.typography.bodyMedium, color = palette.muted, modifier = Modifier.padding(horizontal = ScreenMargin))
            Online.Failed -> Text(stringResource(R.string.recurring_history_failed), style = MaterialTheme.typography.bodyMedium, color = palette.muted, modifier = Modifier.padding(horizontal = ScreenMargin))
            is Online.Ready ->
                if (runs.value.isEmpty()) {
                    Text(stringResource(R.string.recurring_history_none), style = MaterialTheme.typography.bodyMedium, color = palette.muted, modifier = Modifier.padding(horizontal = ScreenMargin))
                } else {
                    GroupedListCard { runs.value.forEach { run -> row { RunRow(run, today, sheet.busy, actions.skip) } } }
                }
        }
    }
}

@Composable
private fun Padded(content: @Composable () -> Unit) = Column(Modifier.padding(horizontal = ScreenMargin)) { content() }

/** One occurrence: its day, how it ended with the reason when there is one, and for one that needs attention a Skip button. */
@Composable
private fun RunRow(run: RecurringRun, today: LocalDate, busy: Boolean, skip: (RecurringRun) -> Unit) {
    val outcome = when (runOutcome(run)) {
        RunOutcome.Created -> stringResource(R.string.recurring_run_created)
        RunOutcome.Skipped -> stringResource(R.string.recurring_run_skipped)
        RunOutcome.Attention -> stringResource(R.string.recurring_run_attention)
    }
    ListRow(
        title = formatDay(run.date, today),
        subtitle = listOfNotNull(outcome, run.reason).joinToString(" · "),
        subtitleColor = if (runOutcome(run) == RunOutcome.Attention) LocalPalette.current.danger else androidx.compose.ui.graphics.Color.Unspecified,
        // Under the words, not beside them: a reason can be long and the largest text leaves no room for both.
        extra = if (canSkip(run)) {
            {
                Spacer(Modifier.height(8.dp))
                SecondaryButton(stringResource(R.string.recurring_run_skip), { skip(run) }, enabled = !busy)
            }
        } else {
            null
        },
    )
}

/** Delete asks first, as the web's dialog does; the transactions the rule made stay. */
@Composable
internal fun DeleteRuleQuestion(rule: RecurringRule, actions: RecurringActions) {
    Question(
        title = stringResource(R.string.recurring_delete_title, rule.title),
        confirm = stringResource(R.string.recurring_delete_confirm),
        onConfirm = actions.confirmDelete,
        onDismiss = actions.dismissDelete,
        danger = true,
    ) { Text(stringResource(R.string.recurring_delete_body)) }
}
