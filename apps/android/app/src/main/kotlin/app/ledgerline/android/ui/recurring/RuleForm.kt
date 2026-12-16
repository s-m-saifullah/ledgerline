package app.ledgerline.android.ui.recurring

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.clients.BaseCurrency
import app.ledgerline.android.ui.accounts.feeText as usualFeeText
import app.ledgerline.android.ui.accounts.percentText
import app.ledgerline.android.ui.editor.AmountInput
import app.ledgerline.android.ui.editor.AmountIssue
import app.ledgerline.android.ui.editor.issue
import app.ledgerline.android.ui.editor.amountProblem
import app.ledgerline.android.ui.editor.amountText
import app.ledgerline.android.ui.editor.TransferExtras
import app.ledgerline.android.ui.editor.parseAmount
import app.ledgerline.api.Money
import app.ledgerline.api.CreateRecurringRule
import app.ledgerline.api.RecurringRule
import app.ledgerline.api.RuleBonus
import app.ledgerline.api.RuleFee
import java.time.LocalDate

/** The longest name, payee and note the server takes. */
const val MaxRuleName = 80
const val MaxRulePayee = 200
const val MaxRuleNote = 2000

/**
 * What the rule form holds while it is open. [kind] is `expense`, `income` or `transfer`; a transfer rule also holds the receiving
 * account, what arrives between two currencies, its fee (typed as `2` or `2%`, ADR 0025) and its bonus (ADR 0024), the way the web's
 * `RuleFormValues` does. The fields of another kind stay as typed and are left out of the request.
 */
data class RuleForm(
    val kind: String = "expense",
    val title: String = "",
    val accountId: String? = null,
    val categoryId: String? = null,
    val amount: String = "",
    val toAccountId: String? = null,
    /** What arrives, typed in the receiving account's currency; used only between two currencies. */
    val receivedAmount: String = "",
    val feeText: String = "",
    val feeCategoryId: String? = null,
    val bonusOn: Boolean = false,
    val bonusAmount: String = "",
    val bonusCategoryId: String? = null,
    val frequency: String = "month",
    val interval: String = "1",
    val startDate: String = "",
    val endDate: String = "",
    val payee: String = "",
    val note: String = "",
    val tagIds: List<String> = emptyList(),
    /** An existing rule's Active switch (a new rule is always active). */
    val active: Boolean = true,
    /** The More fold is open. */
    val moreOpen: Boolean = false,
)

/** What is wrong with a form; each is said under its own field once a Save has been tried. */
enum class RuleIssue {
    TitleMissing, TitleLong, AccountMissing, CategoryMissing,
    AmountMissing, AmountInvalid, AmountTooPrecise, AmountZero, AmountTooLarge,
    IntervalInvalid, StartMissing, EndBeforeStart,
    /** A transfer rule: no receiving account, or the same one as the sending account. */
    ToAccountMissing, SameAccount,
    /** A transfer between two currencies: the amount that arrives (the same five problems as the amount). */
    ReceivedMissing, ReceivedInvalid, ReceivedTooPrecise, ReceivedZero, ReceivedTooLarge,
    /** The fee and the bonus, as the transfer form says them (the names match [app.ledgerline.android.ui.editor.FormError]). */
    FeeInvalid, FeeTooSmall, FeeCategoryMissing, BonusInvalid, BonusCategoryMissing,
}

/** The accounts a rule can run on: not archived, except the one it already runs on, and never a client's own balance account. */
fun usableAccounts(accounts: List<AccountRow>, editing: RecurringRule?): List<AccountRow> =
    accounts.filter { it.contactId == null && (it.archivedAt == null || it.id == editing?.accountId || it.id == editing?.toAccountId) }

/** A new rule's form (the first usable account, every month from [today]) or an existing rule's, as the web's `ruleDefaults` and `valuesFromRule`. */
fun ruleFormFor(rule: RecurringRule?, accounts: List<AccountRow>, today: LocalDate): RuleForm {
    if (rule == null) {
        return RuleForm(accountId = accounts.firstOrNull { it.archivedAt == null }?.id, startDate = today.toString())
    }
    return RuleForm(
        kind = rule.kind,
        title = rule.title,
        accountId = rule.accountId,
        categoryId = rule.categoryId,
        amount = amountText(rule.amount.amount, rule.amount.currency),
        toAccountId = rule.toAccountId,
        receivedAmount = rule.receivedAmount?.let { amountText(it.amount, it.currency) }.orEmpty(),
        feeText = rule.fee?.let { feeTextOf(it) }.orEmpty(),
        feeCategoryId = rule.fee?.categoryId,
        bonusOn = rule.bonus != null,
        bonusAmount = rule.bonus?.let { amountText(it.amount.amount, it.amount.currency) }.orEmpty(),
        bonusCategoryId = rule.bonus?.categoryId,
        frequency = rule.frequency,
        interval = rule.interval.toString(),
        startDate = rule.startDate,
        endDate = rule.endDate.orEmpty(),
        payee = rule.payee.orEmpty(),
        note = rule.note.orEmpty(),
        tagIds = rule.tagIds,
        active = !rule.paused,
    )
}

/** A rule's fee as it would be typed into the box: "2.50", or "1.5%". */
private fun feeTextOf(fee: RuleFee): String = when {
    fee.basisPoints != null -> "${percentText(fee.basisPoints)}%"
    else -> fee.amount?.let { amountText(it.amount, it.currency) }.orEmpty()
}

/**
 * Another kind forgets the category (an expense's categories are not an income's). A new rule that becomes a transfer with no
 * fee typed starts from the sending account's usual fee ([from], when [prefillFee]).
 */
fun RuleForm.withKind(kind: String, from: AccountRow? = null, prefillFee: Boolean = false): RuleForm {
    if (kind == this.kind) return this
    val changed = copy(kind = kind, categoryId = null)
    return if (kind == "transfer" && prefillFee && feeText.isEmpty()) changed.withUsualFee(from) else changed
}

private fun RuleForm.withUsualFee(account: AccountRow?): RuleForm =
    copy(feeText = account?.let { usualFeeText(it) }.orEmpty(), feeCategoryId = account?.feeCategoryId)

/** Chooses the sending account; a new rule ([prefillFee]) takes that account's usual fee and fee category, which the owner then confirms. */
fun RuleForm.withAccount(account: AccountRow?, prefillFee: Boolean): RuleForm =
    copy(accountId = account?.id).let { if (prefillFee) it.withUsualFee(account) else it }

/** The fee and bonus as the transfer form reads them, for the accounts this form names. */
fun RuleForm.transferExtras(accounts: List<AccountRow>): TransferExtras = TransferExtras(
    feeText, feeCategoryId, amount, bonusOn, bonusAmount, bonusCategoryId,
    accounts.firstOrNull { it.id == accountId }, accounts.firstOrNull { it.id == toAccountId },
)

/** Whether a fee or a bonus category is needed and missing: the More fold, where the two live, opens by itself. */
fun RuleForm.categoriesNeeded(accounts: List<AccountRow>): Boolean =
    kind == "transfer" && transferExtras(accounts).needsCategory

/** Keeps only digits and at most three of them: a count of days, weeks, months or years, however it is typed or pasted. */
fun digitsOnly(text: String): String = text.filter { it in '0'..'9' }.take(3)

private fun RuleForm.count(): Int? = interval.toIntOrNull()?.takeIf { it in 1..365 }

/** What is wrong with the form; the amount is read in the chosen account's currency (dollars while none is chosen). */
fun checkRuleForm(form: RuleForm, accounts: List<AccountRow>): Set<RuleIssue> = buildSet {
    val name = form.title.trim()
    if (name.isEmpty()) add(RuleIssue.TitleMissing) else if (name.length > MaxRuleName) add(RuleIssue.TitleLong)
    val account = accounts.firstOrNull { it.id == form.accountId }
    if (account == null) add(RuleIssue.AccountMissing)
    val transfer = form.kind == "transfer"
    val to = accounts.firstOrNull { it.id == form.toAccountId }
    if (!transfer && form.categoryId.isNullOrEmpty()) add(RuleIssue.CategoryMissing)
    if (transfer) {
        if (to == null) add(RuleIssue.ToAccountMissing) else if (account != null && account.id == to.id) add(RuleIssue.SameAccount)
    }
    parseAmount(form.amount, account?.currency ?: BaseCurrency).amountProblem<RuleIssue>()?.let { add(it) }
    if (transfer && account != null && to != null && account.currency != to.currency) {
        parseAmount(form.receivedAmount, to.currency).issue()?.let { add(it.receivedProblem()) }
    }
    if (transfer) form.transferExtras(accounts).problems.forEach { add(RuleIssue.valueOf(it.name)) }
    if (form.count() == null) add(RuleIssue.IntervalInvalid)
    if (form.startDate.isEmpty()) add(RuleIssue.StartMissing)
    if (form.endDate.isNotEmpty() && form.startDate.isNotEmpty() && form.endDate < form.startDate) add(RuleIssue.EndBeforeStart)
}

/** The request for the form, or null while something is wrong with it. */
fun RuleForm.request(accounts: List<AccountRow>): CreateRecurringRule? {
    if (checkRuleForm(this, accounts).isNotEmpty()) return null
    val account = accounts.first { it.id == accountId }
    val minor = (parseAmount(amount, account.currency) as AmountInput.Valid).minor
    val transfer = kind == "transfer"
    val to = if (transfer) accounts.first { it.id == toAccountId } else null
    val extras = transferExtras(accounts)
    val arrives = if (to != null && to.currency != account.currency) Money((parseAmount(receivedAmount, to.currency) as AmountInput.Valid).minor, to.currency) else null
    return CreateRecurringRule(
        title = title.trim(),
        kind = kind,
        accountId = account.id,
        toAccountId = to?.id,
        categoryId = if (transfer) null else categoryId,
        amount = Money(if (kind == "expense") -minor else minor, account.currency),
        receivedAmount = arrives,
        bonus = if (transfer) extras.bonusValues()?.let { RuleBonus(Money(it.amount, it.currency), it.categoryId) } else null,
        fee = if (transfer) extras.feeValues()?.let { RuleFee(it.categoryId, it.amount?.let { cents -> Money(cents, it.currency) }, it.basisPoints) } else null,
        payee = if (transfer) null else payee.trim().ifEmpty { null },
        note = note.trim().ifEmpty { null },
        tagIds = tagIds,
        frequency = frequency,
        interval = count()!!,
        startDate = startDate,
        endDate = endDate.ifEmpty { null },
    )
}

/** Whether any field but the Active switch and the fold differs from [initial]. */
fun RuleForm.fieldsChanged(initial: RuleForm): Boolean = copy(active = initial.active, moreOpen = initial.moreOpen) != initial

/** The schedule the form describes, or null while the count or the start is not usable. */
fun RuleForm.schedule(): Schedule? {
    val every = count() ?: return null
    return if (startDate.isEmpty()) null else Schedule(frequency, every, startDate)
}

/** The accounts as picker choices. */
fun List<AccountRow>.asChoices(): List<Choice> = map { Choice(it.id, it.name, it.currency) }

/** What the form says it will do: the next dates and, for a new rule, how many occurrences are already due and made at once. */
data class RulePreview(val next: List<String>, val due: Int)

/** The preview for the form's schedule as of [today] (the ledger's); null while the count or the start is not usable. */
fun RuleForm.preview(today: LocalDate, creating: Boolean): RulePreview? {
    val schedule = schedule() ?: return null
    val end = endDate.ifEmpty { null }
    return RulePreview(upcomingDates(schedule, end, today.toString()), if (creating) dueNow(schedule, end, today.toString()) else 0)
}

/** The form's own problem for the amount that arrives: `Received` + the issue, as the amount's own are `Amount` + it. */
private fun AmountIssue.receivedProblem(): RuleIssue = RuleIssue.valueOf("Received$name")
