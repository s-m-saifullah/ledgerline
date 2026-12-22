package app.ledgerline.android.ui.loans

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.ui.categories.MaxCategoryName
import app.ledgerline.android.ui.clients.Hint
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.design.DatePickerStep
import app.ledgerline.android.ui.design.FoldRow
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.InputRow
import app.ledgerline.android.ui.design.LedgerSheet
import app.ledgerline.android.ui.design.PickRow
import app.ledgerline.android.ui.design.PickerCreate
import app.ledgerline.android.ui.design.PickerContent
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.Question
import app.ledgerline.android.ui.design.RowHeight
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SegmentedControl
import app.ledgerline.android.ui.design.SheetTitle
import app.ledgerline.android.ui.design.ValuePill
import app.ledgerline.android.ui.design.WriteCopy
import app.ledgerline.android.ui.design.text
import app.ledgerline.android.ui.editor.AmountField
import app.ledgerline.android.ui.editor.LocalCentsFirst
import app.ledgerline.android.ui.editor.currencyDigits
import app.ledgerline.android.ui.format.formatEntryDate
import app.ledgerline.android.ui.privacy.LocalPrivacy
import app.ledgerline.android.ui.privacy.money
import app.ledgerline.android.ui.privacy.typedMoney
import app.ledgerline.android.ui.theme.LocalPalette
import kotlin.math.abs

/** What the Lend, Borrow and Repay sheet can do, so its content stays a function of plain data. */
class LoanActions(
    val edit: ((LoanForm) -> LoanForm) -> Unit,
    val save: () -> Unit,
    val dismissAsk: () -> Unit,
    val confirm: () -> Unit,
    val close: () -> Unit,
    /** Makes the category typed in the waiver's picker. */
    val createCategory: (String) -> Unit = {},
)

private val LoanCopy = WriteCopy(
    forbidden = R.string.loan_error_forbidden,
)

private enum class LoanPicker { Who, Account, Currency, Category }

/** The choices of Add loan's "what happened", in the order shown. */
private val AddKinds = listOf(LoanKind.Lend, LoanKind.Borrow, LoanKind.Opening)

private val AmountProblems = setOf(
    LoanProblem.AmountMissing, LoanProblem.AmountInvalid, LoanProblem.AmountTooPrecise, LoanProblem.AmountZero, LoanProblem.AmountTooLarge,
    LoanProblem.MoreThanOpen,
)

/** The loan sheet (ADR 0050, slice 6 and the loans parity amendment); a swipe away or Cancel changes nothing. */
@Composable
internal fun LoanSheet(ui: LoanUi, actions: LoanActions) {
    LedgerSheet(actions.close) { LoanSheetContent(ui, actions) }
}

/**
 * What the sheet holds, apart from the sheet itself, so it can be tested and photographed (the web's `LoanDialog`): the title;
 * in Add loan, what happened and who; a short hint or what is open; who owes whom for a balance from before Ledgerline; the
 * amount; a currency when there are several; the account or a waiver's category; the date and note folded away; one button.
 * Save asks a question before money is moved or written off.
 */
@Composable
internal fun LoanSheetContent(ui: LoanUi, actions: LoanActions, modifier: Modifier = Modifier) {
    val form = ui.form
    var picker by remember { mutableStateOf<LoanPicker?>(null) }
    var foldOpen by remember { mutableStateOf(false) }
    var pickingDate by remember { mutableStateOf(false) }
    val inset = Modifier.padding(horizontal = ScreenMargin)
    // A wrong amount is said as it is typed; a missing one only once Save was pressed.
    val amountProblem = form.problems().firstOrNull { it in AmountProblems }?.takeIf { it != LoanProblem.AmountMissing || it in ui.errors }
    Column(
        // The grouped cards bring their own side margin; everything else is inset to match, so the edges line up.
        modifier = modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(inset) { SheetTitle(titleOf(form), actions.close) }
        form.add?.let { add ->
            SegmentedControl(
                listOf(stringResource(R.string.loan_kind_lent), stringResource(R.string.loan_kind_borrowed), stringResource(R.string.loan_kind_had)),
                AddKinds.indexOf(form.kind),
                { index -> actions.edit { it.withKind(AddKinds[index]) } },
                inset,
            )
            GroupedListCard {
                row {
                    PickRow(
                        stringResource(R.string.loan_who),
                        whoLabel(add),
                        stringResource(R.string.editor_choose),
                        if (LoanProblem.PersonMissing in ui.errors) stringResource(R.string.loan_error_person) else null,
                    ) { picker = LoanPicker.Who }
                }
                if (add.chosen == NewLoanPerson) {
                    row {
                        InputRow(
                            stringResource(R.string.loan_name),
                            add.newName,
                            onChange = { text -> actions.edit { it.typeName(text) } },
                            error = if (LoanProblem.NameMissing in ui.errors) stringResource(R.string.loan_error_name) else null,
                        )
                    }
                }
            }
        }
        when (form.kind) {
            LoanKind.Lend -> Hint(stringResource(R.string.loan_hint_lend))
            LoanKind.Borrow -> Hint(stringResource(R.string.loan_hint_borrow))
            LoanKind.Repay -> OpenLine(form)
            LoanKind.Waive -> {
                OpenLine(form)
                Hint(stringResource(if (form.owedToYou) R.string.loan_hint_waive_expense else R.string.loan_hint_waive_income))
            }
            LoanKind.Opening -> Hint(stringResource(R.string.loan_hint_opening))
        }
        if (form.kind == LoanKind.Opening) {
            SegmentedControl(
                listOf(
                    if (form.who.name.isEmpty()) stringResource(R.string.loan_they_owe) else stringResource(R.string.loan_named_owes, form.who.name),
                    if (form.who.name.isEmpty()) stringResource(R.string.loan_i_owe_them) else stringResource(R.string.loan_i_owe_named, form.who.name),
                ),
                if (form.iOwe) 1 else 0,
                { index -> actions.edit { it.copy(iOwe = index == 1) } },
                inset,
            )
            form.existing?.let { ReplacesLine(it) }
        }
        if (form.kind != LoanKind.Waive) {
            AmountField(
                value = form.amount,
                onValueChange = { text -> actions.edit { it.copy(amount = text) } },
                digits = currencyDigits(form.amountCurrency),
                centsFirst = LocalCentsFirst.current,
                label = stringResource(R.string.loan_amount, form.amountCurrency),
                modifier = Modifier.fillMaxWidth().then(inset),
                isError = amountProblem != null,
                supportingText = amountProblem?.let { stringResource(it.messageRes()) },
            )
        }
        if (form.currencyChoices.isNotEmpty() || form.moves || form.kind == LoanKind.Waive) {
            GroupedListCard {
                if (form.currencyChoices.isNotEmpty()) {
                    row { PickRow(stringResource(R.string.loan_currency), form.currency.orEmpty(), "", null) { picker = LoanPicker.Currency } }
                }
                if (form.moves) {
                    row {
                        PickRow(
                            stringResource(if (form.accountReceives) R.string.loan_received_into else R.string.loan_paid_from),
                            form.account?.name.orEmpty(),
                            stringResource(R.string.editor_choose),
                            if (LoanProblem.AccountMissing in ui.errors) stringResource(R.string.loan_error_account) else null,
                        ) { picker = LoanPicker.Account }
                    }
                }
                if (form.kind == LoanKind.Waive) {
                    row {
                        PickRow(
                            stringResource(if (form.owedToYou) R.string.loan_expense_category else R.string.loan_income_category),
                            ui.categories.firstOrNull { it.id == form.categoryId }?.label?.trim().orEmpty(),
                            stringResource(R.string.editor_choose),
                            if (LoanProblem.CategoryMissing in ui.errors) stringResource(R.string.editor_error_category) else null,
                        ) { picker = LoanPicker.Category }
                    }
                }
            }
        }
        if (form.kind != LoanKind.Opening) {
            GroupedListCard {
                row { FoldRow(stringResource(R.string.loan_fold), foldOpen) { foldOpen = !foldOpen } }
                if (foldOpen) {
                    row { DateRow(form.date) { pickingDate = true } }
                    row {
                        InputRow(
                            stringResource(R.string.editor_note),
                            form.note,
                            onChange = { text -> actions.edit { it.copy(note = text.take(LoanNoteMax)) } },
                            singleLine = false,
                        )
                    }
                }
            }
        }
        ui.error?.let { error ->
            Text(error.text(LoanCopy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = inset)
        }
        PrimaryButton(stringResource(saveOf(form.kind)), actions.save, Modifier.fillMaxWidth().then(inset), enabled = !ui.saving)
    }
    picker?.let { which ->
        val close = { picker = null }
        LedgerSheet(close) {
            when (which) {
                LoanPicker.Who -> PickerContent(
                    stringResource(R.string.loan_who),
                    form.add?.people.orEmpty().map { Choice(it.id, it.name, archived = it.archived) } +
                        Choice(NewLoanPerson, stringResource(R.string.loan_new_person)),
                    form.add?.chosen,
                    { id -> actions.edit { it.choosePerson(id) }; close() }, close,
                )
                LoanPicker.Account -> PickerContent(
                    stringResource(if (form.accountReceives) R.string.loan_received_into else R.string.loan_paid_from),
                    form.usable.map { Choice(it.id, it.name, it.currency) }, form.account?.id,
                    { id -> actions.edit { it.copy(accountId = id) }; close() }, close,
                )
                LoanPicker.Currency -> PickerContent(
                    stringResource(R.string.loan_currency),
                    form.currencyChoices.map { Choice(it, it) }, form.currency,
                    { code -> actions.edit { it.withCurrency(code) }; close() }, close,
                )
                LoanPicker.Category -> {
                    val create = categoryCreate(ui, actions)
                    PickerContent(
                        stringResource(if (form.owedToYou) R.string.loan_expense_category else R.string.loan_income_category),
                        ui.categories, form.categoryId,
                        { id -> actions.edit { it.copy(categoryId = id) }; close() }, close,
                        create = create,
                    )
                }
            }
        }
    }
    // A category made from the picker is chosen: the picker has done its work.
    LaunchedEffect(form.categoryId) { if (picker == LoanPicker.Category) picker = null }
    if (pickingDate) DatePickerStep(form.date, onPick = { date -> actions.edit { it.copy(date = date) } }, onClose = { pickingDate = false })
    if (ui.asking) LoanQuestion(ui, actions)
}

@Composable
private fun whoLabel(add: AddLoan): String = when (add.chosen) {
    "" -> ""
    NewLoanPerson -> stringResource(R.string.loan_new_person)
    else -> add.people.firstOrNull { it.id == add.chosen }?.let { if (it.archived) stringResource(R.string.client_archived, it.name) else it.name }.orEmpty()
}

@Composable
private fun categoryCreate(ui: LoanUi, actions: LoanActions): PickerCreate {
    val label = stringResource(R.string.loan_create_category)
    val invalid = stringResource(R.string.editor_new_category_invalid)
    return PickerCreate(
        searchLabel = stringResource(R.string.loan_category_search),
        label = { typed ->
            label.format(typed).takeIf { typed.isNotEmpty() && typed.length <= MaxCategoryName && ui.categories.none { it.label.trim().equals(typed, ignoreCase = true) } }
        },
        invalid = { typed -> invalid.takeIf { typed.length > MaxCategoryName } },
        onCreate = actions.createCategory,
        creating = ui.creatingCategory,
        creatingLabel = stringResource(R.string.editor_new_category_adding),
        error = ui.categoryError?.text(LoanCopy),
    )
}

/** What a new starting balance replaces; in privacy mode the amount is masked and said in words. */
@Composable
private fun ReplacesLine(loan: HeldLoan) {
    val amount = money(abs(loan.opening), loan.currency)
    val text = if (loan.opening < 0) R.string.loan_replaces_you_owed else R.string.loan_replaces_owed_to_you
    val line = stringResource(text, amount.text)
    val spoken = stringResource(text, amount.spoken)
    Text(
        line,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = ScreenMargin).then(if (LocalPrivacy.current) Modifier.semantics { contentDescription = spoken } else Modifier),
    )
}

/** For a repayment: what is open with the person, in the loan's currency; in privacy mode the amount is masked and said in words. */
@Composable
private fun OpenLine(form: LoanForm) {
    val currency = form.currency ?: return
    val open = money(abs(form.balance), currency)
    val line = stringResource(if (form.owedToYou) R.string.loan_owes_you_now else R.string.loan_you_owe_now, form.who.name, open.text)
    val spoken = stringResource(if (form.owedToYou) R.string.loan_owes_you_now else R.string.loan_you_owe_now, form.who.name, open.spoken)
    Text(
        line,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = ScreenMargin).then(if (LocalPrivacy.current) Modifier.semantics { contentDescription = spoken } else Modifier),
    )
}

/** The date, in the web's own place under the fold; the sheet asks no time (a loan move has none). */
@Composable
private fun DateRow(date: String, onDate: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.loan_date), style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.muted, modifier = Modifier.weight(1f))
        ValuePill(formatEntryDate(date), onDate)
    }
}

/** The question before money is moved or written off: which way, how much, with whom and through which account or category. */
@Composable
private fun LoanQuestion(ui: LoanUi, actions: LoanActions) {
    val form = ui.form
    val request = form.request()
    val waiver = form.waiveRequest()
    if (request == null && waiver == null) return
    Question(
        title = stringResource(askTitleOf(form.kind)),
        confirm = stringResource(askConfirmOf(form.kind)),
        onConfirm = actions.confirm,
        onDismiss = actions.dismissAsk,
    ) {
        if (request == null) {
            WaiverWords(form, ui.categories.firstOrNull { it.id == waiver?.categoryId }?.label?.trim().orEmpty())
        } else {
            // What was just typed is shown in full, even with Hide amounts on: it is what is being confirmed (SEC-7).
            val amount = typedMoney(request.amount.amount, request.amount.currency)
            val name = form.who.name
            val account = form.account?.name.orEmpty()
            Text(
                when (form.kind) {
                    LoanKind.Lend -> stringResource(R.string.loan_ask_body_lend, amount, name, account)
                    LoanKind.Borrow -> stringResource(R.string.loan_ask_body_borrow, amount, name, account)
                    else -> stringResource(if (form.owedToYou) R.string.loan_ask_body_repay_in else R.string.loan_ask_body_repay_out, amount, name, account)
                },
            )
        }
    }
}

/**
 * What a waiver writes off. The amount is the open balance, which was not typed, so unlike the other loan questions it stays
 * hidden with Hide amounts on, and is then read aloud in words.
 */
@Composable
private fun WaiverWords(form: LoanForm, category: String) {
    val amount = money(abs(form.balance), form.currency.orEmpty())
    val words = if (form.owedToYou) R.string.loan_ask_body_waive_expense else R.string.loan_ask_body_waive_income
    val spoken = stringResource(words, amount.spoken, form.who.name, category)
    Text(
        stringResource(words, amount.text, form.who.name, category),
        modifier = if (LocalPrivacy.current) Modifier.semantics { contentDescription = spoken } else Modifier,
    )
}

@Composable
private fun titleOf(form: LoanForm): String = when {
    form.editing -> stringResource(R.string.loan_title_change)
    form.add != null -> stringResource(R.string.loan_title_add)
    else -> when (form.kind) {
        LoanKind.Lend -> stringResource(R.string.loan_title_lend, form.who.name)
        LoanKind.Borrow -> stringResource(R.string.loan_title_borrow, form.who.name)
        LoanKind.Repay -> stringResource(R.string.loan_title_repay)
        LoanKind.Waive -> stringResource(R.string.loan_title_waive)
        LoanKind.Opening -> stringResource(R.string.loan_title_change)
    }
}

private fun saveOf(kind: LoanKind) = when (kind) {
    LoanKind.Lend -> R.string.loan_save_lend
    LoanKind.Borrow -> R.string.loan_save_borrow
    LoanKind.Repay -> R.string.loan_save_repay
    LoanKind.Waive -> R.string.loan_save_waive
    LoanKind.Opening -> R.string.loan_save_opening
}

private fun askTitleOf(kind: LoanKind) = when (kind) {
    LoanKind.Borrow -> R.string.loan_ask_title_borrow
    LoanKind.Repay -> R.string.loan_ask_title_repay
    LoanKind.Waive -> R.string.loan_ask_title_waive
    else -> R.string.loan_ask_title_lend
}

private fun askConfirmOf(kind: LoanKind) = when (kind) {
    LoanKind.Borrow -> R.string.loan_ask_confirm_borrow
    LoanKind.Repay -> R.string.loan_ask_confirm_repay
    LoanKind.Waive -> R.string.loan_ask_confirm_waive
    else -> R.string.loan_ask_confirm_lend
}

private fun LoanProblem.messageRes() = when (this) {
    LoanProblem.AmountMissing -> R.string.editor_error_amount_missing
    LoanProblem.AmountInvalid -> R.string.editor_error_amount_invalid
    LoanProblem.AmountTooPrecise -> R.string.editor_error_amount_precise
    LoanProblem.AmountZero -> R.string.editor_error_amount_zero
    LoanProblem.AmountTooLarge -> R.string.editor_error_amount_large
    LoanProblem.MoreThanOpen -> R.string.loan_error_more
    LoanProblem.AccountMissing -> R.string.loan_error_account
    LoanProblem.PersonMissing -> R.string.loan_error_person
    LoanProblem.NameMissing -> R.string.loan_error_name
    LoanProblem.CategoryMissing -> R.string.editor_error_category
}
