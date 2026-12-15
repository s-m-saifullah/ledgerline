package app.ledgerline.android.ui.clients

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.InputRow
import app.ledgerline.android.ui.design.LedgerSheet
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SheetTitle
import app.ledgerline.android.ui.design.WriteCopy
import app.ledgerline.android.ui.design.text

/** What the Add and Edit client sheet can do, so its content stays a function of plain data. */
class ClientFormActions(
    val edit: ((ClientForm) -> ClientForm) -> Unit,
    val save: () -> Unit,
    val close: () -> Unit,
)

/** The words for a refused client write. */
internal val ClientWriteCopy = WriteCopy(forbidden = R.string.client_error_forbidden)

/** The Add and Edit client sheet; a swipe away or Cancel saves nothing. */
@Composable
internal fun ClientFormSheet(ui: ClientFormUi, actions: ClientFormActions) {
    LedgerSheet(actions.close) { ClientFormSheetContent(ui, actions) }
}

/**
 * What the sheet holds, apart from the sheet itself, so it can be tested and photographed: a card with the name, the email, the
 * phone and the note, and Save pinned under it. What is wrong with a box is said under it only once a Save has been tried. On an
 * edit Save stays off until something changes; nothing is asked before it sends (no money moves).
 */
@Composable
internal fun ClientFormSheetContent(ui: ClientFormUi, actions: ClientFormActions, modifier: Modifier = Modifier) {
    val form = ui.form
    val editing = form.editing != null
    val problems = if (ui.showProblems) form.problems() else emptySet()
    val inset = Modifier.padding(horizontal = ScreenMargin)
    Column(
        // The grouped cards bring their own side margin; everything else is inset to match, so the edges line up.
        modifier = modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(inset) { SheetTitle(stringResource(if (editing) R.string.client_form_edit_title else R.string.client_form_add_title), actions.close) }
        GroupedListCard {
            row {
                InputRow(
                    stringResource(R.string.client_name), form.name, onChange = { text -> actions.edit { it.withName(text) } },
                    error = if (ClientProblem.NameMissing in problems) stringResource(R.string.client_error_name) else null,
                )
            }
            row {
                InputRow(
                    stringResource(R.string.client_email), form.email, onChange = { text -> actions.edit { it.withEmail(text) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    error = if (ClientProblem.EmailInvalid in problems) stringResource(R.string.client_error_email) else null,
                )
            }
            row {
                InputRow(
                    stringResource(R.string.client_phone), form.phone, onChange = { text -> actions.edit { it.withPhone(text) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                )
            }
            row {
                InputRow(
                    stringResource(R.string.client_note), form.note, onChange = { text -> actions.edit { it.withNote(text) } },
                    singleLine = false, stacked = true,
                )
            }
        }
        ui.error?.let { error ->
            Text(error.text(ClientWriteCopy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = inset)
        }
        PrimaryButton(
            stringResource(
                when {
                    ui.saving -> R.string.client_saving
                    editing -> R.string.client_save
                    else -> R.string.client_save_add
                },
            ),
            actions.save,
            Modifier.fillMaxWidth().then(inset),
            enabled = !ui.saving && form.changed(),
        )
    }
}
