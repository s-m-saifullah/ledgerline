package app.ledgerline.android.ui.recurring

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.editor.AmountInput
import app.ledgerline.android.ui.editor.amountText
import app.ledgerline.android.ui.editor.parseAmount
import app.ledgerline.api.Money
import app.ledgerline.api.CreateRecurringRule
import app.ledgerline.api.RecurringRule
import java.time.LocalDate
import kotlin.math.abs

/** The longest name, payee and note the server takes. */
const val MaxRuleName = 80
const val MaxRulePayee = 200
const val MaxRuleNote = 2000

/** What the rule form holds while it is open: an expense or income rule (transfer rules come with their own fields). */
data class RuleForm(
    val kind: String = "expense",
    val title: String = "",
    val accountId: String? = null,
    val categoryId: String? = null,
    val amount: String = "",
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
        amount = amountText(abs(rule.amount.amount), rule.amount.currency),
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

/** Another kind forgets the category (an expense's categories are not an income's). */
fun RuleForm.withKind(kind: String): RuleForm = if (kind == this.kind) this else copy(kind = kind, categoryId = null)

/** Keeps only digits and at most three of them: a count of days, weeks, months or years, however it is typed or pasted. */
fun digitsOnly(text: String): String = text.filter { it in '0'..'9' }.take(3)

private fun RuleForm.count(): Int? = interval.toIntOrNull()?.takeIf { it in 1..365 }

/** What is wrong with the form; the amount is read in the chosen account's currency (dollars while none is chosen). */
fun checkRuleForm(form: RuleForm, accounts: List<AccountRow>): Set<RuleIssue> = buildSet {
    val name = form.title.trim()
    if (name.isEmpty()) add(RuleIssue.TitleMissing) else if (name.length > MaxRuleName) add(RuleIssue.TitleLong)
    val account = accounts.firstOrNull { it.id == form.accountId }
    if (account == null) add(RuleIssue.AccountMissing)
    if (form.categoryId.isNullOrEmpty()) add(RuleIssue.CategoryMissing)
    when (parseAmount(form.amount, account?.currency ?: "USD")) {
        AmountInput.Missing -> add(RuleIssue.AmountMissing)
        AmountInput.Invalid -> add(RuleIssue.AmountInvalid)
        AmountInput.TooPrecise -> add(RuleIssue.AmountTooPrecise)
        AmountInput.Zero -> add(RuleIssue.AmountZero)
        AmountInput.TooLarge -> add(RuleIssue.AmountTooLarge)
        is AmountInput.Valid -> Unit
    }
    if (form.count() == null) add(RuleIssue.IntervalInvalid)
    if (form.startDate.isEmpty()) add(RuleIssue.StartMissing)
    if (form.endDate.isNotEmpty() && form.startDate.isNotEmpty() && form.endDate < form.startDate) add(RuleIssue.EndBeforeStart)
}

/** The request for the form, or null while something is wrong with it. */
fun RuleForm.request(accounts: List<AccountRow>): CreateRecurringRule? {
    if (checkRuleForm(this, accounts).isNotEmpty()) return null
    val account = accounts.first { it.id == accountId }
    val minor = (parseAmount(amount, account.currency) as AmountInput.Valid).minor
    return CreateRecurringRule(
        title = title.trim(),
        kind = kind,
        accountId = account.id,
        toAccountId = null,
        categoryId = categoryId,
        amount = Money(if (kind == "expense") -minor else minor, account.currency),
        receivedAmount = null,
        bonus = null,
        fee = null,
        payee = payee.trim().ifEmpty { null },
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
