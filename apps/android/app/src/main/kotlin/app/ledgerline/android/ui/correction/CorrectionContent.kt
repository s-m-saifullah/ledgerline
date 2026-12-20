package app.ledgerline.android.ui.correction

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.ui.design.DatePickerStep
import app.ledgerline.android.ui.design.EmptyState
import app.ledgerline.android.ui.design.FormTopBar
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.InputRow
import app.ledgerline.android.ui.design.PickRow
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.Question
import app.ledgerline.android.ui.design.RowHeight
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SegmentedControl
import app.ledgerline.android.ui.design.TouchTarget
import app.ledgerline.android.ui.design.tabular
import app.ledgerline.android.ui.editor.AmountField
import app.ledgerline.android.ui.editor.LocalCentsFirst
import app.ledgerline.android.ui.editor.currencyDigits
import app.ledgerline.android.ui.editor.messageRes
import app.ledgerline.android.ui.format.formatEntryDate
import app.ledgerline.android.ui.home.withPlus
import app.ledgerline.android.ui.privacy.money
import app.ledgerline.android.ui.theme.LocalPalette

/** What the correction screen's controls do, so its content stays a function of plain data. */
class CorrectionActions(
    val update: ((CorrectionForm) -> CorrectionForm) -> Unit,
    val save: () -> Unit,
    val delete: () -> Unit,
    val close: () -> Unit,
)

/**
 * Update balance and a saved balance correction as plain data (ADR 0059): a top bar (Cancel, the title, a red trash icon for a
 * correction that exists), what Ledgerline holds (or the account), the big amount with its direction, one card for the date,
 * the note and, for Update balance, the Difference, and Save pinned at the bottom, off until there is something to save.
 * [state] is null while it loads.
 */
@Composable
internal fun CorrectionContent(state: CorrectionState?, actions: CorrectionActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        CorrectionTopBar(state, actions)
        Column(Modifier.weight(1f)) {
            when {
                state == null -> Unit
                state.refusal != null -> EmptyState(stringResource(state.refusal.text()), stringResource(R.string.back) to actions.close)
                else -> CorrectionBody(state, actions)
            }
        }
        if (state != null && state.refusal == null) SaveBar(state, actions)
    }
}

private fun Refusal.text() = when (this) {
    Refusal.Gone -> R.string.editor_readonly_gone
    Refusal.Archived -> R.string.correction_readonly_archived
    Refusal.Client -> R.string.correction_readonly_client
}

@Composable
private fun CorrectionTopBar(state: CorrectionState?, actions: CorrectionActions) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    val canDelete = state != null && state.canDelete && state.refusal == null
    FormTopBar(
        stringResource(if (state?.updating == false) R.string.correction_title_change else R.string.correction_title_update),
        actions.close,
        action = if (canDelete) {
            {
                val delete = stringResource(R.string.editor_delete)
                IconButton(onClick = { confirming = true }, modifier = Modifier.size(TouchTarget).semantics { contentDescription = delete }) {
                    Icon(painterResource(R.drawable.ic_trash), contentDescription = null, tint = LocalPalette.current.danger)
                }
            }
        } else {
            null
        },
    )
    if (confirming && canDelete) {
        Question(
            title = stringResource(R.string.correction_delete_title),
            confirm = stringResource(R.string.editor_delete),
            onConfirm = { confirming = false; actions.delete() },
            onDismiss = { confirming = false },
            danger = true,
        ) { Text(stringResource(R.string.editor_delete_body)) }
    }
}

@Composable
private fun SaveBar(state: CorrectionState, actions: CorrectionActions) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        HorizontalDivider(color = LocalPalette.current.border)
        Column(Modifier.padding(ScreenMargin), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.failed) Text(stringResource(R.string.write_error_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            PrimaryButton(stringResource(R.string.editor_save), actions.save, Modifier.fillMaxWidth(), enabled = state.canSave)
        }
    }
}

@Composable
private fun CorrectionBody(state: CorrectionState, actions: CorrectionActions) {
    val form = state.form
    val amountFocus = remember { FocusRequester() }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    // Update balance starts on the amount, as Add does.
    LaunchedEffect(Unit) { if (state.updating) amountFocus.requestFocus() }
    val issue = form.issue(zeroAllowed = state.updating)?.takeIf { state.showProblems || form.amount.isNotBlank() }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GroupedListCard {
            row {
                if (state.updating) {
                    StaticRow(stringResource(R.string.correction_in_ledgerline)) { Value(money(state.balance ?: 0, form.currency).text, money(state.balance ?: 0, form.currency).spoken) }
                } else {
                    StaticRow(stringResource(R.string.editor_account)) { Value(state.accountName, state.accountName) }
                }
            }
        }
        Column(Modifier.padding(horizontal = ScreenMargin), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(form.currency, style = MaterialTheme.typography.labelLarge, color = LocalPalette.current.muted)
            AmountField(
                value = form.amount,
                onValueChange = { text -> actions.update { it.copy(amount = text) } },
                digits = currencyDigits(form.currency),
                centsFirst = LocalCentsFirst.current,
                label = stringResource(if (state.updating) R.string.correction_balance_now else R.string.correction_amount),
                isError = issue != null,
                supportingText = issue?.let { stringResource(it.messageRes()) },
                hero = true,
                modifier = Modifier.fillMaxWidth().focusRequester(amountFocus),
                fieldModifier = Modifier.testTag("correction-amount"),
            )
        }
        SegmentedControl(
            directionLabels(state),
            selected = if (form.negative) 1 else 0,
            onSelect = { choice -> actions.update { it.copy(negative = choice == 1) } },
            modifier = Modifier.padding(horizontal = ScreenMargin),
        )
        GroupedListCard {
            row { PickRow(stringResource(R.string.correction_date), formatEntryDate(form.date), "", null) { pickingDate = true } }
            row { InputRow(stringResource(R.string.editor_note), form.note, onChange = { text -> actions.update { it.copy(note = text) } }, singleLine = false) }
            if (state.updating) row { DifferenceRow(state) }
        }
    }
    if (pickingDate) DatePickerStep(form.date, onPick = { date -> actions.update { it.copy(date = date) } }, onClose = { pickingDate = false })
}

@Composable
private fun directionLabels(state: CorrectionState): List<String> = listOf(
    stringResource(
        when {
            !state.updating -> R.string.correction_added
            state.liability -> R.string.account_direction_credit
            else -> R.string.account_direction_available
        },
    ),
    stringResource(
        when {
            !state.updating -> R.string.correction_taken_off
            state.liability -> R.string.account_direction_owed
            else -> R.string.account_direction_overdrawn
        },
    ),
)

/** The correction the typed balance makes: with its sign, or "Already matches"; nothing to say until an amount is typed. */
@Composable
private fun DifferenceRow(state: CorrectionState) {
    val gap = state.difference
    StaticRow(stringResource(R.string.correction_difference), live = true) {
        when {
            gap == null -> Text("–", style = MaterialTheme.typography.titleMedium, color = LocalPalette.current.muted)
            gap == 0L -> Value(stringResource(R.string.correction_matches), stringResource(R.string.correction_matches))
            else -> money(gap, state.form.currency).withPlus(gap).let { Value(it.text, it.spoken) }
        }
    }
}

/** A label and a value that is only shown, not edited. */
@Composable
private fun StaticRow(label: String, live: Boolean = false, value: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(horizontal = 16.dp, vertical = 8.dp)
            .then(if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.muted)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) { value() }
    }
}

@Composable
private fun Value(text: String, spoken: String) {
    Text(text, style = MaterialTheme.typography.titleMedium.tabular(), modifier = Modifier.semantics { contentDescription = spoken })
}
