package app.ledgerline.android.ui.recurring

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.ui.clients.BaseCurrency
import app.ledgerline.android.ui.clients.ReceivedAmount
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.design.DatePickerStep
import app.ledgerline.android.ui.design.FoldRow
import app.ledgerline.android.ui.design.FormTopBar
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.InputRow
import app.ledgerline.android.ui.design.LedgerSheet
import app.ledgerline.android.ui.design.PickRow
import app.ledgerline.android.ui.design.PickerContent
import app.ledgerline.android.ui.design.PickerCreate
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.RowHeight
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SegmentedControl
import app.ledgerline.android.ui.design.SwitchRow
import app.ledgerline.android.ui.design.ValuePill
import app.ledgerline.android.ui.design.WriteCopy
import app.ledgerline.android.ui.design.text
import app.ledgerline.android.ui.editor.AmountField
import app.ledgerline.android.ui.editor.AmountIssue
import app.ledgerline.android.ui.editor.LocalCentsFirst
import app.ledgerline.android.ui.editor.NewCategorySheetContent
import app.ledgerline.android.ui.editor.FeeHint
import app.ledgerline.android.ui.editor.TagNameCheck
import app.ledgerline.android.ui.editor.TransferExtras
import app.ledgerline.android.ui.editor.feeError
import app.ledgerline.android.ui.editor.TagWriteCopy
import app.ledgerline.android.ui.editor.TagsRow
import app.ledgerline.android.ui.editor.categoryChoices
import app.ledgerline.android.ui.editor.checkTagName
import app.ledgerline.android.ui.editor.currencyDigits
import app.ledgerline.android.ui.editor.messageRes
import app.ledgerline.android.ui.format.formatDay
import app.ledgerline.android.ui.format.formatEntryDate
import app.ledgerline.android.ui.theme.LocalPalette

/** What the rule form's controls do, so its content stays a function of plain data. */
class RuleFormActions(
    val cancel: () -> Unit,
    val change: ((RuleForm) -> RuleForm) -> Unit,
    val save: () -> Unit,
    val toggleNewCategory: () -> Unit,
    val setNewCategoryName: (String) -> Unit,
    val createCategory: () -> Unit,
    val createTag: (String) -> Unit,
)

/** The words for a refused rule write (the form keeps what was typed). */
internal val RuleFormWriteCopy = WriteCopy(forbidden = R.string.recurring_error_forbidden)

private enum class RulePicker { Account, To, Category, Unit, Tag, FeeCategory, BonusCategory }

private val Units = listOf("day" to R.string.recurring_unit_day, "week" to R.string.recurring_unit_week, "month" to R.string.recurring_unit_month, "year" to R.string.recurring_unit_year)

/**
 * Add or Edit rule as a full screen (ADR 0046, the web's rule sheet): Cancel and the title; Expense or Income and the big
 * amount; one card with the name, the account and the category; one with how often (the count, the unit and the start, and an
 * existing rule's Active switch); the next dates and how many are already due; a More fold with the end, the payee, the note
 * and the tags; and Save pinned at the bottom. What is wrong with a field is said under it only once a Save has been tried.
 */
@Composable
internal fun RuleFormContent(ui: RuleFormUi, actions: RuleFormActions, modifier: Modifier = Modifier) {
    val form = ui.form
    val rule = ui.editing
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    var pickingStart by rememberSaveable { mutableStateOf(false) }
    var pickingEnd by rememberSaveable { mutableStateOf(false) }
    var categoryAtOpen by remember { mutableStateOf<String?>(null) }
    // Making a category chooses it, which also closes its picker.
    LaunchedEffect(form.categoryId) { if (picker == RulePicker.Category.name && form.categoryId != categoryAtOpen) picker = null }
    val problems = ui.showProblems
    val issues = ui.issues
    val account = ui.accounts.firstOrNull { it.id == form.accountId }
    val toAccount = ui.accounts.firstOrNull { it.id == form.toAccountId }
    val transfer = form.kind == "transfer"
    val extras = form.transferExtras(ui.accounts)
    val currency = account?.currency ?: BaseCurrency
    val categories = categoryChoices(ui.categories, form.kind, form.categoryId)
    val feeCategories = categoryChoices(ui.categories, "expense", form.feeCategoryId)
    val bonusCategories = categoryChoices(ui.categories, "income", form.bonusCategoryId)
    val change = actions.change
    Column(modifier.fillMaxSize()) {
        FormTopBar(rule?.title ?: stringResource(R.string.recurring_form_new_title), actions.cancel)
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SegmentedControl(
                listOf(stringResource(R.string.kind_expense), stringResource(R.string.kind_income), stringResource(R.string.kind_transfer)),
                Kinds.indexOf(form.kind),
                // A new rule that becomes a transfer starts from the sending account's usual fee, which the owner then confirms.
                { index -> change { it.withKind(Kinds[index], account, prefillFee = rule == null) } },
                Modifier.padding(horizontal = ScreenMargin),
            )
            val amountIssue = issues.firstNotNullOfOrNull { it.amountIssue() }
            Column(Modifier.padding(horizontal = ScreenMargin), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(currency, style = MaterialTheme.typography.labelLarge, color = LocalPalette.current.muted)
                AmountField(
                    value = form.amount,
                    onValueChange = { text -> change { it.copy(amount = text) } },
                    digits = currencyDigits(currency),
                    centsFirst = LocalCentsFirst.current,
                    label = stringResource(R.string.editor_amount),
                    isError = problems && amountIssue != null,
                    supportingText = if (problems) amountIssue?.let { stringResource(it.messageRes()) } else null,
                    hero = true,
                    modifier = Modifier.fillMaxWidth(),
                    fieldModifier = Modifier.testTag("rule-amount"),
                )
            }
            GroupedListCard {
                row {
                    InputRow(
                        stringResource(R.string.recurring_name), form.title,
                        onChange = { text -> change { it.copy(title = text.take(MaxRuleName + 1)) } },
                        placeholder = stringResource(R.string.recurring_name_hint),
                        error = if (problems) {
                            when {
                                RuleIssue.TitleMissing in issues -> stringResource(R.string.recurring_error_name)
                                RuleIssue.TitleLong in issues -> stringResource(R.string.recurring_error_name_long)
                                else -> null
                            }
                        } else {
                            null
                        },
                    )
                }
                row {
                    PickRow(
                        stringResource(if (transfer) R.string.editor_from else R.string.editor_account), account?.name.orEmpty(), stringResource(R.string.editor_choose),
                        if (problems && RuleIssue.AccountMissing in issues) stringResource(R.string.recurring_error_account) else null,
                    ) { picker = RulePicker.Account.name }
                }
                if (transfer) {
                    row {
                        PickRow(
                            stringResource(R.string.editor_to), toAccount?.name.orEmpty(), stringResource(R.string.editor_choose),
                            when {
                                !problems -> null
                                RuleIssue.ToAccountMissing in issues -> stringResource(R.string.editor_error_to)
                                RuleIssue.SameAccount in issues -> stringResource(R.string.editor_error_same)
                                else -> null
                            },
                        ) { picker = RulePicker.To.name }
                    }
                } else {
                    row {
                        PickRow(
                            stringResource(R.string.editor_category), categories.firstOrNull { it.id == form.categoryId }?.label.orEmpty(), stringResource(R.string.editor_choose_category),
                            if (problems && RuleIssue.CategoryMissing in issues) stringResource(R.string.recurring_error_category) else null,
                        ) {
                            categoryAtOpen = form.categoryId
                            picker = RulePicker.Category.name
                        }
                    }
                }
            }
            // Between two currencies the same amount arrives every time (the web says so too: edit the rule if it changes).
            if (transfer && account != null && toAccount != null && account.currency != toAccount.currency) {
                val receivedIssue = issues.firstNotNullOfOrNull { it.receivedIssue() }
                ReceivedAmount(form.receivedAmount, toAccount.currency, null, receivedIssue.takeIf { problems }) { text -> change { it.copy(receivedAmount = text) } }
            }
            GroupedListCard {
                row {
                    InputRow(
                        stringResource(R.string.recurring_every), form.interval,
                        // A count of days, weeks, months or years: digits only, however it is typed or pasted.
                        onChange = { text -> change { it.copy(interval = digitsOnly(text)) } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        error = if (problems && RuleIssue.IntervalInvalid in issues) stringResource(R.string.recurring_error_interval) else null,
                    )
                }
                row {
                    PickRow(stringResource(R.string.recurring_unit), stringResource(Units.first { it.first == form.frequency }.second), "", null) { picker = RulePicker.Unit.name }
                }
                row {
                    PickRow(
                        stringResource(R.string.recurring_starts), if (form.startDate.isEmpty()) "" else formatEntryDate(form.startDate), stringResource(R.string.editor_choose),
                        if (problems && RuleIssue.StartMissing in issues) stringResource(R.string.recurring_error_start) else null,
                    ) { pickingStart = true }
                }
                if (rule != null) row { SwitchRow(stringResource(R.string.recurring_active), null, form.active) { on -> change { it.copy(active = on) } } }
            }
            ui.preview?.let { PreviewLine(it, ui.today) }
            if (transfer && (account != null || toAccount != null)) TransferRuleCard(form, extras, issues, problems, change)
            GroupedListCard {
                row { FoldRow(stringResource(R.string.recurring_more), form.moreOpen, onToggle = { change { it.copy(moreOpen = !it.moreOpen) } }) }
                if (form.moreOpen) {
                    row {
                        EndsRow(
                            form.endDate,
                            if (problems && RuleIssue.EndBeforeStart in issues) stringResource(R.string.recurring_error_end) else null,
                            onPick = { pickingEnd = true },
                            onClear = { change { it.copy(endDate = "") } },
                        )
                    }
                    if (!transfer) row { InputRow(stringResource(R.string.recurring_payee), form.payee, onChange = { text -> change { it.copy(payee = text.take(MaxRulePayee)) } }) }
                    row { InputRow(stringResource(R.string.recurring_note), form.note, onChange = { text -> change { it.copy(note = text.take(MaxRuleNote)) } }) }
                    row {
                        TagsRow(
                            ui.tags, form.tagIds,
                            onRemove = { id -> change { it.copy(tagIds = it.tagIds - id) } },
                            onAdd = { picker = RulePicker.Tag.name },
                        )
                    }
                    if (transfer) {
                        row {
                            PickRow(
                                stringResource(R.string.transfer_fee_category), feeCategories.firstOrNull { it.id == form.feeCategoryId }?.label.orEmpty(), stringResource(R.string.editor_choose),
                                if (problems && RuleIssue.FeeCategoryMissing in issues) stringResource(R.string.transfer_error_fee_category) else null,
                            ) { picker = RulePicker.FeeCategory.name }
                        }
                        if (extras.bonusOn) {
                            row {
                                PickRow(
                                    stringResource(R.string.transfer_bonus_category), bonusCategories.firstOrNull { it.id == form.bonusCategoryId }?.label.orEmpty(), stringResource(R.string.editor_choose),
                                    if (problems && RuleIssue.BonusCategoryMissing in issues) stringResource(R.string.transfer_error_bonus_category) else null,
                                ) { picker = RulePicker.BonusCategory.name }
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
            HorizontalDivider(color = LocalPalette.current.border)
            Column(Modifier.padding(ScreenMargin), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ui.error?.let { problem ->
                    Text(
                        problem.text(RuleFormWriteCopy),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                PrimaryButton(
                    stringResource(
                        when {
                            ui.saving -> R.string.recurring_form_saving
                            rule != null -> R.string.recurring_form_save
                            else -> R.string.recurring_form_save_add
                        },
                    ),
                    actions.save,
                    Modifier.fillMaxWidth(),
                    enabled = ui.canSave,
                )
            }
        }
    }
    picker?.let { which ->
        val close = { picker = null }
        LedgerSheet(close) {
            when (which) {
                RulePicker.Account.name -> PickerContent(
                    stringResource(if (transfer) R.string.editor_from else R.string.editor_account), ui.accounts.asChoices(), form.accountId,
                    { id -> change { it.withAccount(ui.accounts.firstOrNull { a -> a.id == id }, prefillFee = rule == null) }; close() }, close,
                )
                RulePicker.To.name -> PickerContent(
                    stringResource(R.string.editor_to), ui.accounts.filter { it.id != form.accountId }.asChoices(), form.toAccountId,
                    { id -> change { it.copy(toAccountId = id) }; close() }, close,
                )
                RulePicker.FeeCategory.name -> PickerContent(
                    stringResource(R.string.transfer_fee_category), feeCategories, form.feeCategoryId,
                    { id -> change { it.copy(feeCategoryId = id) }; close() }, close,
                )
                RulePicker.BonusCategory.name -> PickerContent(
                    stringResource(R.string.transfer_bonus_category), bonusCategories, form.bonusCategoryId,
                    { id -> change { it.copy(bonusCategoryId = id) }; close() }, close,
                )
                RulePicker.Category.name -> if (ui.newCategory != null) {
                    NewCategorySheetContent(ui.newCategory, actions.setNewCategoryName, actions.createCategory, actions.toggleNewCategory)
                } else {
                    PickerContent(
                        stringResource(R.string.editor_category), categories, form.categoryId,
                        { id -> change { it.copy(categoryId = id) }; close() }, close,
                        onNew = actions.toggleNewCategory,
                    )
                }
                RulePicker.Unit.name -> PickerContent(
                    stringResource(R.string.recurring_unit), Units.map { (value, label) -> Choice(value, stringResource(label)) }, form.frequency,
                    { value -> change { it.copy(frequency = value) }; close() }, close,
                )
                else -> RuleTagPicker(ui, actions, close)
            }
        }
    }
    if (pickingStart) DatePickerStep(form.startDate, onPick = { date -> change { it.copy(startDate = date) } }, onClose = { pickingStart = false })
    if (pickingEnd) DatePickerStep(form.endDate.ifEmpty { form.startDate }, onPick = { date -> change { it.copy(endDate = date) } }, onClose = { pickingEnd = false })
}

private val Kinds = listOf("expense", "income", "transfer")

/** The amount-received problems of [RuleIssue] (named `Received` and the issue) as the shared [AmountIssue]. */
private fun RuleIssue.receivedIssue(): AmountIssue? = if (name.startsWith("Received")) AmountIssue.valueOf(name.removePrefix("Received")) else null

/**
 * A transfer rule's fee and bonus (ADRs 0024 and 0025), in the transfer form's words: the Fee box with its one hint line, the
 * Add a bonus switch (off until turned on; the account's rate never fills it) and, once on, the bonus in the receiving currency.
 * Their categories are in the More fold.
 */
@Composable
private fun TransferRuleCard(form: RuleForm, extras: TransferExtras, issues: Set<RuleIssue>, problems: Boolean, change: ((RuleForm) -> RuleForm) -> Unit) {
    GroupedListCard {
        if (extras.showFee) {
            row {
                Column {
                    InputRow(
                        stringResource(R.string.transfer_fee), form.feeText, onChange = { text -> change { it.copy(feeText = text) } },
                        placeholder = stringResource(R.string.transfer_fee_hint),
                        error = if (problems) feeError(extras, RuleIssue.FeeInvalid in issues, RuleIssue.FeeTooSmall in issues) else null,
                    )
                    FeeHint(extras)
                }
            }
        }
        val to = extras.to
        if (to != null) {
            row { SwitchRow(stringResource(R.string.transfer_bonus_switch), null, form.bonusOn) { on -> change { it.copy(bonusOn = on) } } }
            if (extras.bonusOn) {
                row {
                    val invalid = problems && RuleIssue.BonusInvalid in issues
                    AmountField(
                        value = form.bonusAmount,
                        onValueChange = { text -> change { it.copy(bonusAmount = text) } },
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
    }
}

/** The amount problems of [RuleIssue] (named `Amount` and the issue) as the shared [AmountIssue], so every form says them the same way. */
private fun RuleIssue.amountIssue(): AmountIssue? = if (name.startsWith("Amount")) AmountIssue.valueOf(name.removePrefix("Amount")) else null

/** What the form will do: the next dates, and for a new rule how many are already due (made when it is saved). */
@Composable
private fun PreviewLine(preview: RulePreview, today: java.time.LocalDate) {
    val next = if (preview.next.isEmpty()) {
        stringResource(R.string.recurring_preview_none)
    } else {
        stringResource(R.string.recurring_preview_next, preview.next.joinToString(", ") { formatDay(it, today) })
    }
    val due = if (preview.due > 0) " " + pluralStringResource(R.plurals.recurring_preview_due, preview.due, preview.due) else ""
    Text(
        next + due,
        style = MaterialTheme.typography.bodySmall,
        color = LocalPalette.current.muted,
        modifier = Modifier.padding(horizontal = ScreenMargin + 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** The end date: "Add an end date" while there is none, otherwise the date with a way to take it away. */
@Composable
private fun EndsRow(endDate: String, error: String?, onPick: () -> Unit, onClear: () -> Unit) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = RowHeight - 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.recurring_ends), style = MaterialTheme.typography.bodyMedium, color = palette.muted, modifier = Modifier.weight(1f))
            if (endDate.isEmpty()) {
                ValuePill(stringResource(R.string.recurring_ends_add), onPick, dashed = true)
            } else {
                ValuePill(formatEntryDate(endDate), onPick, onClear = onClear, clearLabel = stringResource(R.string.recurring_ends_clear))
            }
        }
        if (error != null) Text(error, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 4.dp))
    }
}

/**
 * The tags not yet chosen (and not archived) to add to the rule, with a name box: a name no tag has offers "Create tag", which
 * makes it, chooses it and closes the sheet. A refusal stays in the sheet with the name still typed.
 */
@Composable
private fun RuleTagPicker(ui: RuleFormUi, actions: RuleFormActions, close: () -> Unit) {
    val resources = LocalResources.current
    // Done without an error: the tag is made and chosen, so the sheet has nothing more to do.
    var wasCreating by remember { mutableStateOf(false) }
    LaunchedEffect(ui.tagCreation) {
        if (wasCreating && !ui.tagCreation.creating && ui.tagCreation.error == null) close()
        wasCreating = ui.tagCreation.creating
    }
    val create = PickerCreate(
        searchLabel = stringResource(R.string.editor_tag_search),
        label = { typed ->
            when (val check = checkTagName(typed, ui.knownTags)) {
                is TagNameCheck.Free -> resources.getString(R.string.editor_tag_create, check.name)
                // An archived tag's name still gets the row: the answer to it says why (the server counts archived names).
                is TagNameCheck.Taken -> if (check.archived) resources.getString(R.string.editor_tag_create, typed) else null
                TagNameCheck.Blank, TagNameCheck.Invalid -> null
            }
        },
        invalid = { typed -> if (checkTagName(typed, ui.knownTags) == TagNameCheck.Invalid) resources.getString(R.string.editor_tag_invalid) else null },
        onCreate = actions.createTag,
        creating = ui.tagCreation.creating,
        creatingLabel = stringResource(R.string.editor_tag_creating),
        error = ui.tagCreation.error?.text(TagWriteCopy),
    )
    PickerContent(
        stringResource(R.string.editor_tags), ui.tags.filter { !it.archived && it.id !in ui.form.tagIds }, null,
        { id -> actions.change { it.copy(tagIds = it.tagIds + id) }; close() }, close,
        create = create,
    )
}
