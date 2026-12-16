package app.ledgerline.android.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.ui.accounts.FeeInput
import app.ledgerline.android.ui.accounts.FeeIssue
import app.ledgerline.android.ui.accounts.percentText
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.design.FoldRow
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.InputRow
import app.ledgerline.android.ui.design.PickRow
import app.ledgerline.android.ui.design.SwitchRow
import app.ledgerline.android.ui.privacy.money
import app.ledgerline.android.ui.privacy.spokenWhenPrivate

/**
 * A new transfer's fee and bonus (the web's `renderFeeAndBonus`): the Fee box, the Add a bonus switch with its amount, and a
 * fold with the two categories. What is wrong with a box is said under it once a Save has been tried. An edit of a saved
 * transfer has none of this: the fee and the bonus are separate entries (the web says so too).
 */
@Composable
internal fun TransferExtrasCard(state: EditorState, extras: TransferExtras, actions: EditorActions, pick: (Picker) -> Unit) {
    val form = state.form
    val shownProblems = state.errors
    GroupedListCard {
        if (extras.showFee) {
            row {
                Column {
                    InputRow(
                        stringResource(R.string.transfer_fee), form.feeText, onChange = { text -> actions.update { it.copy(feeText = text) } },
                        placeholder = stringResource(R.string.transfer_fee_hint),
                        error = feeError(extras, FormError.FeeInvalid in shownProblems, FormError.FeeTooSmall in shownProblems),
                    )
                    FeeHint(extras)
                }
            }
        }
        val to = extras.to
        if (to != null) {
            row {
                SwitchRow(
                    stringResource(R.string.transfer_bonus_switch),
                    extras.bonusRateBps?.let { stringResource(R.string.transfer_bonus_rate, percentText(it)) },
                    extras.bonusOn,
                ) { on -> actions.update { it.copy(bonusOn = on) } }
            }
            if (extras.bonusOn) {
                row {
                    val invalid = FormError.BonusInvalid in shownProblems
                    AmountField(
                        value = form.bonusAmount,
                        onValueChange = { text -> actions.update { it.copy(bonusAmount = text, bonusEdited = true) } },
                        digits = currencyDigits(to.currency),
                        centsFirst = LocalCentsFirst.current,
                        label = stringResource(R.string.transfer_bonus_amount, to.currency),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        isError = invalid,
                        supportingText = if (invalid) stringResource(R.string.transfer_error_bonus, to.currency) else null,
                    )
                }
            }
        }
        row {
            FoldRow(
                stringResource(if (extras.bonusOn || extras.bonusRateBps != null) R.string.transfer_more_fee_bonus else R.string.transfer_more_fee),
                form.extrasOpen,
            ) { actions.update { it.copy(extrasOpen = !it.extrasOpen) } }
        }
        if (form.extrasOpen) {
            row {
                PickRow(
                    stringResource(R.string.transfer_fee_category), state.feeCategories.labelOf(form.feeCategoryId), stringResource(R.string.editor_choose),
                    if (FormError.FeeCategoryMissing in shownProblems) stringResource(R.string.transfer_error_fee_category) else null,
                ) { pick(Picker.FeeCategory) }
            }
            if (extras.bonusOn) {
                row {
                    PickRow(
                        stringResource(R.string.transfer_bonus_category), state.bonusCategories.labelOf(form.bonusCategoryId), stringResource(R.string.editor_choose),
                        if (FormError.BonusCategoryMissing in shownProblems) stringResource(R.string.transfer_error_bonus_category) else null,
                    ) { pick(Picker.BonusCategory) }
                }
            }
        }
    }
}

/** What is wrong with the Fee box, said once a Save has found it (the web's sentences); shared with the recurring rule form. */
@Composable
internal fun feeError(extras: TransferExtras, invalid: Boolean, tooSmall: Boolean): String? = when {
    invalid -> extras.feeIssue?.let { stringResource(it.messageRes(extras.from?.currency?.let(::currencyDigits) ?: 2)) }
    tooSmall -> stringResource(R.string.transfer_error_fee_tiny)
    else -> null
}

private fun FeeIssue.messageRes(digits: Int): Int = when (this) {
    FeeIssue.Percent -> R.string.account_error_fee_percent
    FeeIssue.TooLarge -> R.string.account_error_fee_large
    FeeIssue.Amount -> if (digits == 0) R.string.account_error_fee_whole else R.string.account_error_fee_amount
}

/**
 * The one line under the Fee box: what to type while the box is empty or wrong, what the fee comes to and what leaves the
 * account once it is read (the web shows the help and the preview as two lines; the phone keeps one hint per row).
 */
@Composable
internal fun FeeHint(extras: TransferExtras) {
    val from = extras.from ?: return
    val fee = extras.fee
    val style = MaterialTheme.typography.bodyMedium
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val inset = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
    val cost = extras.feeCost
    when {
        // A percentage that comes to nothing has no preview worth showing: the help stays, and a Save says why.
        fee is FeeInput.None || fee is FeeInput.Invalid || extras.feeTooSmall -> Text(stringResource(R.string.transfer_fee_help), style = style, color = color, modifier = inset)
        cost == null -> Text(stringResource(R.string.transfer_fee_amount_first), style = style, color = color, modifier = inset)
        else -> {
            val sent = extras.sentMinor
            val feeShown = money(cost, from.currency)
            if (sent == null) {
                Text(feeShown.text, style = style, color = color, modifier = inset.spokenWhenPrivate(feeShown.spoken))
            } else {
                val leaves = money(sent + cost, from.currency)
                Text(
                    stringResource(R.string.transfer_fee_preview, feeShown.text, leaves.text, from.name),
                    style = style,
                    color = color,
                    modifier = inset.spokenWhenPrivate(stringResource(R.string.transfer_fee_preview, feeShown.spoken, leaves.spoken, from.name)),
                )
            }
        }
    }
}

private fun List<Choice>.labelOf(id: String?): String = firstOrNull { it.id == id }?.label.orEmpty()
