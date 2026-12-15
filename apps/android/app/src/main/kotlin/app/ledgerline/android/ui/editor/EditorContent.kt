package app.ledgerline.android.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.ui.clients.AccountRate
import app.ledgerline.android.ui.clients.BaseCurrency
import app.ledgerline.android.ui.clients.ReceivedAmount
import app.ledgerline.android.ui.design.ChipShape
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.design.DatePickerStep
import app.ledgerline.android.ui.design.EmptyState
import app.ledgerline.android.ui.design.FormTopBar
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.InputRow
import app.ledgerline.android.ui.design.LedgerSheet
import app.ledgerline.android.ui.design.LinkButton
import app.ledgerline.android.ui.design.PickRow
import app.ledgerline.android.ui.design.PickerContent
import app.ledgerline.android.ui.design.PickerCreate
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.Question
import app.ledgerline.android.ui.design.RowHeight
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SegmentedControl
import app.ledgerline.android.ui.design.SwitchRow
import app.ledgerline.android.ui.design.TouchTarget
import app.ledgerline.android.ui.design.ValuePill
import app.ledgerline.android.ui.design.WriteCopy
import app.ledgerline.android.ui.design.text
import app.ledgerline.android.ui.format.dayClock
import app.ledgerline.android.ui.format.formatClock
import app.ledgerline.android.ui.format.formatEntryDate
import app.ledgerline.android.ui.privacy.money
import app.ledgerline.android.ui.privacy.spokenWhenPrivate
import app.ledgerline.android.ui.theme.LocalPalette
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** What the editor's buttons and fields do, so its content stays a function of plain data. */
class EditorActions(
    val update: ((EditorForm) -> EditorForm) -> Unit,
    val save: () -> Unit,
    val delete: () -> Unit,
    val close: () -> Unit,
    val toggleNewCategory: () -> Unit,
    val setNewCategoryName: (String) -> Unit,
    val createCategory: () -> Unit,
    val createTag: (String) -> Unit,
)

/**
 * The editor as plain data (ADR 0046): a top bar (Cancel, the title, a red trash icon for an entry that exists), the
 * type, the big amount, one card for who, where and when, one for tags, the note and Pending, and one Save button
 * pinned at the bottom. A transfer shows From and To with a swap between them. [state] is null while it loads.
 */
@Composable
internal fun EditorContent(state: EditorState?, newCategory: NewCategory?, title: Int, actions: EditorActions, modifier: Modifier = Modifier, tagCreation: TagCreation = TagCreation()) {
    Column(modifier.fillMaxSize()) {
        EditorTopBar(stringResource(title), canDelete = state != null && state.canDelete && state.readOnly == null, transfer = state?.form?.mode == EntryMode.Transfer, actions)
        Box(Modifier.weight(1f)) {
            when {
                state == null -> Unit
                state.facts != null -> TransferTagsOnly(state, state.facts, actions, tagCreation)
                state.readOnly != null -> EmptyState(stringResource(state.readOnly.text()), stringResource(R.string.back) to actions.close)
                else -> EditorBody(state, newCategory, actions, tagCreation)
            }
        }
        if (state != null && (state.readOnly == null || state.facts != null)) SaveBar(state, actions)
    }
}

private fun ReadOnly.text() = when (this) {
    ReadOnly.Linked -> R.string.editor_readonly_linked
    ReadOnly.TransferExtras -> R.string.editor_readonly_transfer
    ReadOnly.Gone -> R.string.editor_readonly_gone
}

@Composable
private fun EditorTopBar(title: String, canDelete: Boolean, transfer: Boolean, actions: EditorActions) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    FormTopBar(
        title,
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
    if (confirming) DeleteQuestion(transfer, onDismiss = { confirming = false }, onConfirm = { confirming = false; actions.delete() })
}

@Composable
private fun DeleteQuestion(transfer: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    Question(
        title = stringResource(if (transfer) R.string.editor_delete_transfer_title else R.string.editor_delete_entry_title),
        confirm = stringResource(R.string.editor_delete),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        danger = true,
    ) { Text(stringResource(R.string.editor_delete_body)) }
}

@Composable
private fun SaveBar(state: EditorState, actions: EditorActions) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
        HorizontalDivider(color = LocalPalette.current.border)
        Column(Modifier.padding(ScreenMargin), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.form.splitLines?.let { lines ->
                val currency = editorCurrency(state)
                val total = (parseAmount(state.form.amount, currency) as? AmountInput.Valid)?.minor
                SplitFooter(amountLeft(lines, total, currency), currency, failed = FormError.SplitsInvalid in state.errors)
            }
            if (FormError.CouldNotSave in state.errors) {
                Text(stringResource(R.string.write_error_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            // A transfer that is only tagged has nothing to save until its tags change.
            val changed = state.facts == null || state.form.tagIds.toSet() != state.facts.tagIds.toSet()
            PrimaryButton(stringResource(R.string.editor_save), actions.save, Modifier.fillMaxWidth(), enabled = !state.saving && changed)
        }
    }
}

/** The currency the form is in: its account's, or the base currency while there is none. */
private fun editorCurrency(state: EditorState) = state.accounts.find { it.id == state.form.accountId }?.currency?.ifEmpty { null } ?: BaseCurrency

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun EditorBody(state: EditorState, newCategory: NewCategory?, actions: EditorActions, tagCreation: TagCreation) {
    val form = state.form
    val isTransfer = form.mode == EntryMode.Transfer
    val amountFocus = remember { FocusRequester() }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf<Picker?>(null) }
    var splitIndex by rememberSaveable { mutableStateOf(0) }
    var categoryAtOpen by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (state.isNew) amountFocus.requestFocus() }
    // Making a category chooses it, which also closes its picker.
    LaunchedEffect(form.categoryId) { if (picker == Picker.Category && form.categoryId != categoryAtOpen) picker = null }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.modes.size > 1) {
            SegmentedControl(
                state.modes.map { stringResource(it.label()) },
                state.modes.indexOf(form.mode),
                { actions.update { f -> f.copy(mode = state.modes[it]) } },
                Modifier.padding(horizontal = ScreenMargin),
            )
        }
        val currency = editorCurrency(state)
        val amountError = amountError(state.errors)
        Column(Modifier.padding(horizontal = ScreenMargin), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(currency, style = MaterialTheme.typography.labelLarge, color = LocalPalette.current.muted)
            AmountField(
                value = form.amount,
                onValueChange = { text -> actions.update { it.copy(amount = text) } },
                digits = currencyDigits(currency),
                centsFirst = LocalCentsFirst.current,
                label = stringResource(R.string.editor_amount),
                isError = amountError != null,
                supportingText = amountError?.let { stringResource(it) },
                hero = true,
                modifier = Modifier.fillMaxWidth().focusRequester(amountFocus),
            )
        }
        val cross = state.cross.takeIf { isTransfer }
        val whenRow: @Composable () -> Unit = {
            WhenRow(
                form.date,
                form.time,
                onDate = { pickingDate = true },
                onTime = { pickingTime = true },
                onClearTime = { actions.update { it.copy(time = null) } },
            )
        }
        GroupedListCard {
            if (isTransfer) {
                row {
                    PickRow(
                        stringResource(R.string.editor_from), state.accounts.labelOf(form.accountId), stringResource(R.string.editor_choose),
                        if (FormError.AccountMissing in state.errors) stringResource(R.string.editor_error_account) else null,
                    ) { picker = Picker.Account }
                }
                row { SwapRow(enabled = form.toAccountId != null) { actions.update { it.swapped(crossCurrency = cross != null) } } }
                row {
                    PickRow(
                        stringResource(R.string.editor_to), state.toAccounts.labelOf(form.toAccountId), stringResource(R.string.editor_choose),
                        when {
                            FormError.ToAccountMissing in state.errors -> stringResource(R.string.editor_error_to)
                            FormError.SameAccount in state.errors -> stringResource(R.string.editor_error_same)
                            state.toAccounts.isEmpty() -> stringResource(R.string.editor_no_to_accounts)
                            else -> null
                        },
                    ) { picker = Picker.To }
                }
            } else {
                row { InputRow(stringResource(R.string.editor_payee), form.payee, onChange = { text -> actions.update { it.copy(payee = text) } }) }
                row {
                    PickRow(
                        stringResource(R.string.editor_account), state.accounts.labelOf(form.accountId), stringResource(R.string.editor_choose),
                        if (FormError.AccountMissing in state.errors) stringResource(R.string.editor_error_account) else null,
                    ) { picker = Picker.Account }
                }
                // With split on, each line has its own category.
                if (form.splitLines == null) {
                    row {
                        PickRow(
                            stringResource(R.string.editor_category), state.categories.labelOf(form.categoryId), stringResource(R.string.editor_choose_category),
                            if (FormError.CategoryMissing in state.errors) stringResource(R.string.editor_error_category) else null,
                        ) { categoryAtOpen = form.categoryId; picker = Picker.Category }
                    }
                }
                row { SwitchRow(stringResource(R.string.editor_split), null, form.splitLines != null) { on -> actions.update { if (on) it.splitOn() else it.splitOff() } } }
            }
            // Between two currencies, what arrives and its rate come right under the accounts; the date follows them.
            if (cross == null) row { whenRow() }
        }
        if (cross != null) {
            TransferCrossFields(state, cross, actions)
            GroupedListCard { row { whenRow() } }
        }
        form.splitLines?.let { lines ->
            val total = (parseAmount(form.amount, currency) as? AmountInput.Valid)?.minor
            // What is wrong with a line is said only after a save has failed, never while the owner is still typing.
            val issues = checkSplits(lines, total, currency, form.mode.name.lowercase()).issues.takeIf { FormError.SplitsInvalid in state.errors }
            lines.forEachIndexed { index, line ->
                SplitLineCard(
                    SplitLineCard(
                        number = index + 1,
                        line = line,
                        categoryLabel = state.categories.labelOf(line.categoryId),
                        issues = issues?.get(index),
                        currency = currency,
                        canFill = total != null && fillTheRest(lines, index, total, currency) != lines,
                        canRemove = lines.size > MinSplitLines,
                        onChange = { change -> actions.update { it.setLine(index, change) } },
                        onRemove = { actions.update { it.removeLine(index) } },
                        onFill = { actions.update { f -> f.copy(splitLines = f.splitLines?.let { fillTheRest(it, index, total, currency) }) } },
                        onPickCategory = { splitIndex = index; picker = Picker.SplitCategory },
                    ),
                )
            }
            if (lines.size < MaxSplitLines) {
                LinkButton(stringResource(R.string.editor_split_add), { actions.update { it.addLine() } }, Modifier.padding(horizontal = ScreenMargin))
            }
        }
        GroupedListCard {
            row { TagsRow(state.tags, form.tagIds, onRemove = { id -> actions.update { it.copy(tagIds = it.tagIds - id) } }, onAdd = { picker = Picker.Tag }) }
            row { InputRow(stringResource(R.string.editor_note), form.note, onChange = { text -> actions.update { it.copy(note = text) } }, singleLine = false) }
            if (!isTransfer) row { PendingRow(form.pending) { on -> actions.update { it.copy(pending = on) } } }
        }
    }
    picker?.let { which ->
        val close = { picker = null }
        LedgerSheet(close) {
            when (which) {
                Picker.Account -> PickerContent(
                    stringResource(if (isTransfer) R.string.editor_from else R.string.editor_account), state.accounts, form.accountId,
                    { id -> actions.update { it.copy(accountId = id) }; close() }, close,
                )
                Picker.To -> PickerContent(
                    stringResource(R.string.editor_to), state.toAccounts, form.toAccountId,
                    { id -> actions.update { it.copy(toAccountId = id) }; close() }, close,
                )
                Picker.Category -> if (newCategory != null) {
                    NewCategorySheetContent(newCategory, actions.setNewCategoryName, actions.createCategory, actions.toggleNewCategory)
                } else {
                    PickerContent(
                        stringResource(R.string.editor_category), state.categories, form.categoryId,
                        { id -> actions.update { it.copy(categoryId = id) }; close() }, close,
                        onNew = actions.toggleNewCategory,
                    )
                }
                Picker.Tag -> TagPickerContent(state, form, actions, tagCreation, close)
                Picker.SplitCategory -> PickerContent(
                    stringResource(R.string.editor_category), state.categories, form.splitLines?.getOrNull(splitIndex)?.categoryId,
                    { id -> actions.update { it.setLine(splitIndex) { line -> line.copy(categoryId = id) } }; close() }, close,
                )
            }
        }
    }
    if (pickingDate) DatePickerStep(form.date, onPick = { date -> actions.update { it.copy(date = date) } }, onClose = { pickingDate = false })
    if (pickingTime) TimePickerStep(form.time, onPick = { time -> actions.update { it.copy(time = time) } }, onClose = { pickingTime = false })
}

/** The problems the amount received can have; they show under its field once a save has failed, as the amount sent's do. */
private val ReceivedProblems = setOf(FormError.ReceivedMissing, FormError.ReceivedInvalid, FormError.ReceivedTooPrecise, FormError.ReceivedZero, FormError.ReceivedTooLarge)

/**
 * What a transfer between two currencies adds: the amount that arrives (with the rate the two amounts fix when one side is
 * dollars) and, when neither side is, the stored rate with a way to set it by hand. The same pieces as the payment sheets.
 */
@Composable
private fun TransferCrossFields(state: EditorState, cross: TransferCross, actions: EditorActions) {
    val form = state.form
    val shownIssue = cross.receivedIssue.takeIf { state.errors.any { it in ReceivedProblems } }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ReceivedAmount(form.received, cross.to, cross.rate(), shownIssue) { text -> actions.update { it.copy(received = text) } }
        // The rate box belongs to its two accounts: another choice starts it afresh.
        key(form.accountId, form.toAccountId) {
            AccountRate(cross, form.date, R.string.transfer_rate_missing) { text -> actions.update { it.copy(rateTyped = text) } }
        }
    }
}

/**
 * The tags not yet chosen (and not archived) to add to the entry, with a name box: a name no tag has offers "Create tag",
 * which makes it, chooses it for the entry and closes the sheet. A refusal (no connection, a viewer, the server's sentence)
 * stays in the sheet with the name still typed.
 */
@Composable
private fun TagPickerContent(state: EditorState, form: EditorForm, actions: EditorActions, tagCreation: TagCreation, close: () -> Unit) {
    val resources = LocalResources.current
    // Done without an error: the tag is made and chosen, so the sheet has nothing more to do.
    var wasCreating by remember { mutableStateOf(false) }
    LaunchedEffect(tagCreation) {
        if (wasCreating && !tagCreation.creating && tagCreation.error == null) close()
        wasCreating = tagCreation.creating
    }
    val create = PickerCreate(
        searchLabel = stringResource(R.string.editor_tag_search),
        label = { typed ->
            when (val check = checkTagName(typed, state.knownTags)) {
                is TagNameCheck.Free -> resources.getString(R.string.editor_tag_create, check.name)
                // An archived tag's name still gets the row: the answer to it says why (the server counts archived names).
                is TagNameCheck.Taken -> if (check.archived) resources.getString(R.string.editor_tag_create, typed) else null
                TagNameCheck.Blank, TagNameCheck.Invalid -> null
            }
        },
        invalid = { typed -> if (checkTagName(typed, state.knownTags) == TagNameCheck.Invalid) resources.getString(R.string.editor_tag_invalid) else null },
        onCreate = actions.createTag,
        creating = tagCreation.creating,
        creatingLabel = stringResource(R.string.editor_tag_creating),
        error = tagCreation.error?.text(TagWriteCopy),
    )
    PickerContent(
        stringResource(R.string.editor_tags), state.tags.filter { !it.archived && it.id !in form.tagIds }, null,
        { id -> actions.update { it.copy(tagIds = it.tagIds + id) }; close() }, close,
        create = create,
    )
}

/** The words for a refused tag write, shared by the editor's Create tag and the Tags screen. */
internal val TagWriteCopy = WriteCopy(forbidden = R.string.tag_error_forbidden, offline = R.string.write_error_offline)

/**
 * A transfer with a fee, a bonus or two currencies: its facts as plain text and its tags, which are all the phone changes
 * (the web edits the rest). Save sends the whole transfer as it is, with the new tags.
 */
@Composable
private fun TransferTagsOnly(state: EditorState, facts: TransferFacts, actions: EditorActions, tagCreation: TagCreation) {
    val form = state.form
    var picking by rememberSaveable { mutableStateOf(false) }
    val is24Hour = dayClock().is24Hour
    val sent = money(facts.sent, facts.sentCurrency)
    val received = money(facts.received, facts.receivedCurrency)
    val differs = facts.receivedCurrency != facts.sentCurrency || facts.received != facts.sent
    // The time keeps its AM or PM on its line.
    val whenText = formatEntryDate(facts.date) + (facts.time?.let { ", " + formatClock(it, is24Hour).replace(' ', '\u00A0') } ?: "")
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GroupedListCard {
            row { FactRow(stringResource(R.string.editor_from), facts.fromAccount) }
            row { FactRow(stringResource(R.string.editor_to), facts.toAccount) }
            row { FactRow(stringResource(R.string.editor_amount), sent.text, Modifier.spokenWhenPrivate(sent.spoken)) }
            if (differs) row { FactRow(stringResource(R.string.editor_received), received.text, Modifier.spokenWhenPrivate(received.spoken)) }
            row { FactRow(stringResource(R.string.editor_when), whenText) }
            if (facts.note.isNotBlank()) row { FactRow(stringResource(R.string.editor_note), facts.note) }
        }
        Text(
            stringResource(R.string.editor_readonly_transfer),
            style = MaterialTheme.typography.bodySmall,
            color = LocalPalette.current.muted,
            modifier = Modifier.padding(horizontal = ScreenMargin),
        )
        GroupedListCard {
            row { TagsRow(state.tags, form.tagIds, onRemove = { id -> actions.update { it.copy(tagIds = it.tagIds - id) } }, onAdd = { picking = true }) }
        }
    }
    if (picking) {
        val close = { picking = false }
        LedgerSheet(close) { TagPickerContent(state, form, actions, tagCreation, close) }
    }
}

/** A label and its value, as text. */
@Composable
private fun FactRow(label: String, value: String, valueModifier: Modifier = Modifier) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.muted)
        Text(value, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End, modifier = valueModifier.weight(1f))
    }
}

private fun List<Choice>.labelOf(id: String?) = find { it.id == id }?.label.orEmpty()

private fun EntryMode.label() = when (this) {
    EntryMode.Expense -> R.string.editor_mode_expense
    EntryMode.Income -> R.string.editor_mode_income
    EntryMode.Transfer -> R.string.editor_mode_transfer
}

private fun amountError(errors: Set<FormError>) = when {
    FormError.AmountMissing in errors -> R.string.editor_error_amount_missing
    FormError.AmountInvalid in errors -> R.string.editor_error_amount_invalid
    FormError.AmountTooPrecise in errors -> R.string.editor_error_amount_precise
    FormError.AmountZero in errors -> R.string.editor_error_amount_zero
    FormError.AmountTooLarge in errors -> R.string.editor_error_amount_large
    else -> null
}

/** The swap button between From and To, kept on its own line so the two rows stay whole. */
@Composable
private fun SwapRow(enabled: Boolean, onSwap: () -> Unit) {
    val swap = stringResource(R.string.editor_swap)
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.End) {
        IconButton(onClick = onSwap, enabled = enabled, modifier = Modifier.size(TouchTarget).semantics { contentDescription = swap }) {
            Icon(painterResource(R.drawable.ic_swap), contentDescription = null, tint = if (enabled) LocalPalette.current.accent else LocalPalette.current.muted)
        }
    }
}

/** When: the date, and a time that is optional (a ✕ clears it; "+ Add time" brings it back). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WhenRow(date: String, time: String?, onDate: () -> Unit, onTime: () -> Unit, onClearTime: () -> Unit) {
    val palette = LocalPalette.current
    val is24Hour = dayClock().is24Hour
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.editor_when), style = MaterialTheme.typography.bodyMedium, color = palette.muted)
        FlowRow(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.Center) {
            ValuePill(if (date.isEmpty()) "" else formatEntryDate(date), onDate)
            if (time != null) {
                // The cross is inside the pill, so the time and its cross always wrap together.
                ValuePill(formatClock(time, is24Hour), onTime, onClear = onClearTime, clearLabel = stringResource(R.string.editor_time_clear))
            } else {
                ValuePill(stringResource(R.string.editor_add_time), onTime, dashed = true)
            }
        }
    }
}

/** Tags: a chip for each chosen tag (a tap removes it) and "+ Tag" to add another, up to the most one entry can have. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagsRow(tags: List<Choice>, chosen: List<String>, onRemove: (String) -> Unit, onAdd: () -> Unit) {
    val palette = LocalPalette.current
    val shown = chosen.mapNotNull { id -> tags.find { it.id == id } }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.editor_tags), style = MaterialTheme.typography.bodyMedium, color = palette.muted)
        FlowRow(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalArrangement = Arrangement.Center) {
            shown.forEach { tag ->
                val name = if (tag.archived) stringResource(R.string.editor_archived, tag.label) else tag.label
                val remove = stringResource(R.string.editor_tag_remove, tag.label)
                Box(modifier = Modifier.clickable(onClick = { onRemove(tag.id) }, role = Role.Button).heightIn(min = TouchTarget).semantics { contentDescription = remove }, contentAlignment = Alignment.Center) {
                    Row(
                        modifier = Modifier.height(36.dp).background(palette.accentSoft, ChipShape).padding(start = 14.dp, end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(name, style = MaterialTheme.typography.labelLarge, color = palette.text, maxLines = 1)
                        Icon(painterResource(R.drawable.ic_close), contentDescription = null, tint = palette.muted, modifier = Modifier.size(14.dp))
                    }
                }
            }
            if (chosen.size >= MaxTagsPerEntry) {
                Text(stringResource(R.string.editor_tags_full), style = MaterialTheme.typography.labelMedium, color = palette.muted)
            } else {
                // Always offered, even with nothing left to pick: the picker is also where a new tag is made.
                ValuePill(stringResource(R.string.editor_tag_add), onAdd, dashed = true)
            }
        }
    }
}

/** The web's Status: off is cleared (the default), on is pending, which stays out of the posted balance. */
@Composable
private fun PendingRow(pending: Boolean, onChange: (Boolean) -> Unit) =
    SwitchRow(stringResource(R.string.editor_pending), stringResource(R.string.editor_pending_hint), pending, onChange)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimePickerStep(time: String?, onPick: (String) -> Unit, onClose: () -> Unit) {
    val start = time?.let { runCatching { LocalTime.parse(it) }.getOrNull() } ?: LocalTime.now()
    val picker = rememberTimePickerState(start.hour, start.minute, dayClock().is24Hour)
    val choose = { chosen: LocalTime ->
        onPick("%02d:%02d".format(chosen.hour, chosen.minute))
        onClose()
    }
    TimePickerDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.editor_time_add)) },
        confirmButton = {
            TextButton(shape = MaterialTheme.shapes.small, onClick = { choose(LocalTime.of(picker.hour, picker.minute)) }) { Text(stringResource(R.string.editor_date_ok)) }
        },
        dismissButton = {
            TextButton(shape = MaterialTheme.shapes.small, onClick = { choose(LocalTime.now()) }) { Text(stringResource(R.string.editor_time_now)) }
            TextButton(shape = MaterialTheme.shapes.small, onClick = onClose) { Text(stringResource(R.string.cancel)) }
        },
    ) { TimePicker(state = picker) }
}
