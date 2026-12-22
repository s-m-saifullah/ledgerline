package app.ledgerline.android.ui.loans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.ui.clients.Hint
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.InputRow
import app.ledgerline.android.ui.design.LedgerSheet
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.Question
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SheetTitle
import app.ledgerline.android.ui.design.WriteCopy
import app.ledgerline.android.ui.design.text
import app.ledgerline.android.ui.format.dayClock
import app.ledgerline.android.ui.format.formatDay

private val PersonCopy = WriteCopy(forbidden = R.string.loan_error_forbidden)

/** What the rename sheet and the archive and delete questions can do. */
class LoanPersonTaps(val type: (String) -> Unit, val confirm: () -> Unit, val close: () -> Unit)

/** Rename as a sheet; archive, unarchive and delete a loan as questions (the web's `PersonDialog` and `RemoveLoanDialog`). */
@Composable
internal fun LoanPersonSheet(ui: PersonUi, taps: LoanPersonTaps) {
    if (ui.ask.task == PersonTask.Rename) LedgerSheet(taps.close) { RenameContent(ui, taps) } else PersonQuestion(ui, taps)
}

@Composable
internal fun RenameContent(ui: PersonUi, taps: LoanPersonTaps, modifier: Modifier = Modifier) {
    val inset = Modifier.padding(horizontal = ScreenMargin)
    Column(modifier = modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(inset) { SheetTitle(stringResource(R.string.loan_title_rename), taps.close) }
        GroupedListCard {
            row {
                InputRow(
                    stringResource(R.string.loan_name),
                    ui.ask.typed,
                    onChange = taps.type,
                    error = if (ui.nameMissing) stringResource(R.string.loan_error_name) else null,
                )
            }
        }
        Hint(stringResource(R.string.loan_rename_note))
        ui.error?.let { Text(it.text(PersonCopy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = inset) }
        PrimaryButton(stringResource(R.string.loan_save_name), taps.confirm, Modifier.fillMaxWidth().then(inset), enabled = !ui.saving)
    }
}

@Composable
private fun PersonQuestion(ui: PersonUi, taps: LoanPersonTaps) {
    val ask = ui.ask
    val delete = ask.task == PersonTask.Delete
    val blocked = delete && ask.dates?.isNotEmpty() == true
    val title = when {
        blocked -> stringResource(R.string.loan_delete_blocked_title, ask.currency)
        delete -> stringResource(R.string.loan_delete_title, ask.currency)
        ask.task == PersonTask.Archive -> stringResource(R.string.loan_archive_title, ask.name)
        else -> stringResource(R.string.loan_unarchive_title, ask.name)
    }
    Question(
        title = title,
        confirm = stringResource(
            when {
                blocked -> R.string.close
                delete -> R.string.loan_delete
                ask.task == PersonTask.Archive -> R.string.loan_archive
                else -> R.string.loan_unarchive
            },
        ),
        onConfirm = if (blocked) taps.close else taps.confirm,
        onDismiss = taps.close,
        danger = delete && !blocked,
        enabled = !ui.saving && (!delete || ask.dates != null),
        cancel = if (blocked) null else stringResource(R.string.cancel),
    ) {
        when {
            blocked -> BlockedDates(ask)
            delete && ask.dates == null -> Text(stringResource(R.string.loan_checking))
            delete -> Text(stringResource(R.string.loan_delete_body, ask.name))
            ask.task == PersonTask.Archive -> Text(stringResource(R.string.loan_archive_body))
            else -> Text(stringResource(R.string.loan_unarchive_body))
        }
        ui.error?.let { Text(it.text(PersonCopy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
    }
}

/** The dates of the entries still using the loan; they are deleted from Transactions first. */
@Composable
private fun BlockedDates(ask: PersonAsk) {
    val today = dayClock().today
    Text(stringResource(R.string.loan_delete_blocked_body))
    Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
        ask.dates.orEmpty().forEach { date -> Text(formatDay(date, today)) }
        if (ask.more) Text(stringResource(R.string.loan_delete_more))
    }
}
