package app.ledgerline.android.ui.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.design.FoldRow
import app.ledgerline.android.ui.design.FormTopBar
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.InputRow
import app.ledgerline.android.ui.design.LedgerSheet
import app.ledgerline.android.ui.design.LinkButton
import app.ledgerline.android.ui.design.PickRow
import app.ledgerline.android.ui.design.PickerContent
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.RowHeight
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SegmentedControl
import app.ledgerline.android.ui.design.TouchTarget
import app.ledgerline.android.ui.design.text
import app.ledgerline.android.ui.editor.AmountField
import app.ledgerline.android.ui.editor.LocalCentsFirst
import app.ledgerline.android.ui.editor.currencyDigits
import app.ledgerline.android.ui.editor.messageRes
import app.ledgerline.android.ui.home.accountTypeLabel
import app.ledgerline.android.ui.theme.LocalPalette

/**
 * Add or Edit account as a full screen (ADR 0046): Cancel and the title, one card with the name, the type, the currency (a
 * new account in a ledger with a second currency only; an account's currency never changes), the opening balance and which
 * way it goes, and Save pinned at the bottom. What is wrong with a field is said under it only once a Save has been tried.
 */
@Composable
internal fun AccountFormContent(form: AccountForm, view: AccountsView, actions: AccountsActions, modifier: Modifier = Modifier) {
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    val check = checkAccountForm(form)
    val problems = view.showProblems
    val editing = form.editing != null
    Column(modifier.fillMaxSize()) {
        FormTopBar(stringResource(if (editing) R.string.account_form_edit_title else R.string.account_form_add_title), actions.closeForm)
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GroupedListCard {
                row {
                    InputRow(
                        stringResource(R.string.account_name), form.name, onChange = actions.changeName,
                        error = if (problems) check.nameIssue?.let { stringResource(if (it == NameIssue.Missing) R.string.account_error_name_missing else R.string.account_error_name_long) } else null,
                    )
                }
                row { PickRow(stringResource(R.string.account_type), stringResource(accountTypeLabel(form.type)), "", null) { picker = "type" } }
                if (!editing && view.currencies.size > 1) {
                    row { PickRow(stringResource(R.string.account_currency), form.currency, "", null) { picker = "currency" } }
                }
                row {
                    // At a large text size the label goes above the amount, so a long balance keeps its room (as the segments stack).
                    val stacked = LocalDensity.current.fontScale > 1.3f
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                        if (stacked) Text(stringResource(R.string.account_opening), style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.muted, modifier = Modifier.padding(top = 8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = RowHeight - 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (!stacked) Text(stringResource(R.string.account_opening), style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.muted)
                            AmountField(
                                value = form.amount,
                                onValueChange = actions.changeAmount,
                                digits = currencyDigits(form.currency),
                                centsFirst = LocalCentsFirst.current,
                                label = stringResource(R.string.account_opening),
                                isError = problems && check.amountIssue != null,
                                compact = true,
                                modifier = Modifier.weight(1f),
                                fieldModifier = Modifier.testTag("account-amount"),
                            )
                            Text(form.currency, style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.muted)
                        }
                        if (problems) check.amountIssue?.let {
                            Text(stringResource(it.messageRes()), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 4.dp))
                        }
                    }
                }
                row {
                    val liability = isLiability(form.type)
                    SegmentedControl(
                        listOf(
                            stringResource(if (liability) R.string.account_direction_credit else R.string.account_direction_available),
                            stringResource(if (liability) R.string.account_direction_owed else R.string.account_direction_overdrawn),
                        ),
                        selected = if (form.negative) 1 else 0,
                        onSelect = { actions.changeNegative(it == 1) },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            SettingsCard(form, view, check, actions) { picker = it }
        }
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
            HorizontalDivider(color = LocalPalette.current.border)
            Column(Modifier.padding(ScreenMargin), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                view.error?.let { problem ->
                    Text(problem.text(AccountWriteCopy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                }
                PrimaryButton(
                    stringResource(
                        when {
                            view.saving -> R.string.account_saving
                            editing -> R.string.account_save
                            else -> R.string.account_save_add
                        },
                    ),
                    actions.save,
                    Modifier.fillMaxWidth(),
                    enabled = !view.saving && form.changed(check),
                )
            }
        }
    }
    picker?.let { which ->
        val close = { picker = null }
        LedgerSheet(close) {
            when (which) {
                "feeCategory" -> PickerContent(
                    stringResource(R.string.account_fee_category),
                    listOf(Choice("", stringResource(R.string.account_fee_category_none))) + view.expenseCategories,
                    form.feeCategoryId.orEmpty(),
                    { id -> actions.changeFeeCategory(id.ifEmpty { null }); close() },
                    close,
                )
                "bonusCategory" -> PickerContent(
                    stringResource(R.string.account_bonus_category), view.incomeCategories, form.bonusCategoryId,
                    { id -> actions.changeBonusCategory(id); close() }, close,
                )
                "type" -> PickerContent(
                    stringResource(R.string.account_type),
                    AccountTypes.map { Choice(it, stringResource(accountTypeLabel(it))) },
                    form.type,
                    { type -> actions.changeType(type); close() },
                    close,
                )
                else -> PickerContent(
                    stringResource(R.string.account_currency),
                    view.currencies.map { Choice(it, it) },
                    form.currency,
                    { code -> actions.changeCurrency(code); close() },
                    close,
                )
            }
        }
    }
}

/**
 * The Transfer settings fold (the web's "More"): the bonus on money coming in and the usual fee on money going out, with the
 * categories they are filed under. The Bonus category row shows only while a rate is typed. What is wrong with a box is said under
 * it once a Save has been tried, and a Save that found a problem here opens the fold.
 */
@Composable
private fun SettingsCard(form: AccountForm, view: AccountsView, check: AccountCheck, actions: AccountsActions, pick: (String) -> Unit) {
    val problems = view.showProblems
    GroupedListCard {
        row { FoldRow(stringResource(R.string.account_settings), form.settingsOpen, onToggle = actions.toggleSettings) }
        if (!form.settingsOpen) return@GroupedListCard
        row {
            InputRow(
                stringResource(R.string.account_bonus_rate), form.bonusRate, onChange = actions.changeBonusRate,
                placeholder = stringResource(R.string.account_bonus_rate_hint),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                error = if (problems && check.bonusRateIssue) stringResource(R.string.account_error_rate) else null,
            )
        }
        row {
            InputRow(
                stringResource(R.string.account_fee), form.fee, onChange = actions.changeFee,
                placeholder = stringResource(R.string.account_fee_hint),
                error = if (problems) check.feeIssue?.let { stringResource(it.messageRes(currencyDigits(form.currency))) } else null,
            )
        }
        row {
            PickRow(
                stringResource(R.string.account_fee_category), view.expenseCategories.labelOf(form.feeCategoryId),
                stringResource(R.string.account_fee_category_hint), null,
            ) { pick("feeCategory") }
        }
        if (form.bonusRate.isNotBlank()) {
            row {
                PickRow(
                    stringResource(R.string.account_bonus_category), view.incomeCategories.labelOf(form.bonusCategoryId),
                    stringResource(R.string.account_bonus_category_hint), null,
                ) { pick("bonusCategory") }
            }
        }
    }
}

private fun List<Choice>.labelOf(id: String?): String = firstOrNull { it.id == id }?.label.orEmpty()

private fun FeeIssue.messageRes(digits: Int): Int = when (this) {
    FeeIssue.Percent -> R.string.account_error_fee_percent
    FeeIssue.TooLarge -> R.string.account_error_fee_large
    FeeIssue.Amount -> if (digits == 0) R.string.account_error_fee_whole else R.string.account_error_fee_amount
}
