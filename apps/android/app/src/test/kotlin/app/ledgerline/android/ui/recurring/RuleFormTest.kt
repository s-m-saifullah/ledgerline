package app.ledgerline.android.ui.recurring

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.api.Money
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

private fun formAccount(id: String, name: String, currency: String = "USD", archived: Boolean = false) = AccountRow(
    "ledger-a", id, 1, RecurringStamp, RecurringStamp, null, name, "bank", currency, 0, currency, null, null, null, null, null, null, null,
    if (archived) RecurringStamp else null,
)

/** The rule form's rules, as the web's `form.ts` has them: what a new form holds, what is wrong with a form, and the request it makes. */
class RuleFormTest {
    private val today = LocalDate.of(2026, 10, 25)
    private val everyday = formAccount("acct-1", "Everyday")
    private val euro = formAccount("acct-3", "Euro jar", "EUR")
    private val old = formAccount("acct-9", "Old", archived = true)
    private val accounts = listOf(old, everyday, euro)

    /** A form that is valid: Rent, 1,200.00 a month from the first of November. */
    private val valid = RuleForm(
        kind = "expense", title = "Rent", accountId = "acct-1", categoryId = "cat-1", amount = "1200", frequency = "month",
        interval = "1", startDate = "2026-11-01",
    )

    // ---- a new form and an existing rule's

    @Test
    fun aNewFormIsAnExpenseOnTheFirstUsableAccountEveryMonthFromToday() {
        val form = ruleFormFor(null, accounts, today)
        assertEquals(RuleForm(kind = "expense", accountId = "acct-1", frequency = "month", interval = "1", startDate = "2026-10-25"), form)
        assertTrue(form.active)
    }

    @Test
    fun aNewFormWithNoUsableAccountHasNoneChosen() {
        assertNull(ruleFormFor(null, listOf(old), today).accountId)
        assertNull(ruleFormFor(null, emptyList(), today).accountId)
    }

    @Test
    fun anExistingRulesFormHoldsItsOwnFieldsWithTheAmountWithoutASign() {
        val rule = recurringRule(amount = -120_050, title = "Rent", frequency = "week", interval = 2, nextDate = "2026-11-06").copy(
            payee = "Landlord", note = "Flat 2", tagIds = listOf("t1"), endDate = "2027-06-01", startDate = "2026-01-02",
        )
        val form = ruleFormFor(rule, accounts, today)
        assertEquals(
            RuleForm(
                kind = "expense", title = "Rent", accountId = "acct-1", categoryId = "cat-1", amount = "1200.50", frequency = "week",
                interval = "2", startDate = "2026-01-02", endDate = "2027-06-01", payee = "Landlord", note = "Flat 2", tagIds = listOf("t1"), active = true,
            ),
            form,
        )
    }

    @Test
    fun aPausedRuleHasItsSwitchOff() {
        assertFalse(ruleFormFor(recurringRule(paused = true, pausedReason = "manual"), accounts, today).active)
    }

    @Test
    fun anIncomeRuleKeepsItsKind() {
        assertEquals("income", ruleFormFor(recurringRule(kind = "income", amount = 300_000), accounts, today).kind)
    }

    @Test
    fun aRuleWithNoPayeeNoteOrEndHasEmptyBoxes() {
        val form = ruleFormFor(recurringRule(), accounts, today)
        assertEquals(Triple("", "", ""), Triple(form.payee, form.note, form.endDate))
    }

    @Test
    fun anAmountInAnotherCurrencyUsesItsOwnDecimals() {
        val form = ruleFormFor(recurringRule(accountId = "acct-3", amount = -5_000).copy(amount = Money(-5_000, "JPY")), accounts, today)
        assertEquals("5000", form.amount)
    }

    // ---- which accounts

    @Test
    fun anArchivedAccountIsNotOfferedUnlessTheRuleAlreadyRunsOnIt() {
        assertEquals(listOf("acct-1", "acct-3"), usableAccounts(accounts, null).map { it.id })
        assertEquals(listOf("acct-9", "acct-1", "acct-3"), usableAccounts(accounts, recurringRule(accountId = "acct-9")).map { it.id })
    }

    @Test
    fun aClientsBalanceAccountIsNeverOffered() {
        val balance = formAccount("acct-7", "Client balance").copy(contactId = "contact-1")
        assertEquals(listOf("acct-1", "acct-3"), usableAccounts(accounts + balance, null).map { it.id })
        assertNull(ruleFormFor(null, listOf(balance), today).accountId.takeIf { false })
    }

    @Test
    fun theAccountsArePickerChoicesWithTheirCurrency() {
        assertEquals(listOf(Choice("acct-1", "Everyday", "USD"), Choice("acct-3", "Euro jar", "EUR")), listOf(everyday, euro).asChoices())
    }

    // ---- kind and counts

    @Test
    fun anotherKindForgetsTheCategory() {
        assertEquals(valid.copy(kind = "income", categoryId = null), valid.withKind("income"))
    }

    @Test
    fun theSameKindKeepsTheCategory() {
        assertEquals(valid, valid.withKind("expense"))
    }

    @Test
    fun aCountKeepsOnlyDigitsAndAtMostThreeOfThem() {
        assertEquals("12", digitsOnly("1a2"))
        assertEquals("123", digitsOnly("12345"))
        assertEquals("", digitsOnly("-.,"))
        assertEquals("5", digitsOnly("٥5"))
    }

    // ---- what is wrong

    @Test
    fun aValidFormHasNothingWrong() {
        assertEquals(emptySet<RuleIssue>(), checkRuleForm(valid, accounts))
    }

    @Test
    fun anEmptyFormSaysWhatIsMissing() {
        assertEquals(
            setOf(RuleIssue.TitleMissing, RuleIssue.CategoryMissing, RuleIssue.AmountMissing),
            checkRuleForm(ruleFormFor(null, accounts, today), accounts),
        )
    }

    @Test
    fun aNameOfOnlySpacesIsMissingAndOneOver80IsTooLong() {
        assertEquals(setOf(RuleIssue.TitleMissing), checkRuleForm(valid.copy(title = "   "), accounts))
        assertEquals(emptySet<RuleIssue>(), checkRuleForm(valid.copy(title = "x".repeat(80)), accounts))
        assertEquals(setOf(RuleIssue.TitleLong), checkRuleForm(valid.copy(title = "x".repeat(81)), accounts))
    }

    @Test
    fun noAccountChosenOrOneThatIsGoneIsMissing() {
        assertEquals(setOf(RuleIssue.AccountMissing), checkRuleForm(valid.copy(accountId = null), accounts))
        assertEquals(setOf(RuleIssue.AccountMissing), checkRuleForm(valid.copy(accountId = "acct-404"), accounts))
    }

    @Test
    fun anExpenseAndAnIncomeNeedACategory() {
        assertEquals(setOf(RuleIssue.CategoryMissing), checkRuleForm(valid.copy(categoryId = null), accounts))
        assertEquals(setOf(RuleIssue.CategoryMissing), checkRuleForm(valid.copy(kind = "income", categoryId = null), accounts))
    }

    @Test
    fun theAmountIsReadInTheAccountsCurrency() {
        assertEquals(setOf(RuleIssue.AmountInvalid), checkRuleForm(valid.copy(amount = "abc"), accounts))
        assertEquals(setOf(RuleIssue.AmountTooPrecise), checkRuleForm(valid.copy(amount = "1.234"), accounts))
        assertEquals(setOf(RuleIssue.AmountZero), checkRuleForm(valid.copy(amount = "0"), accounts))
        assertEquals(setOf(RuleIssue.AmountTooLarge), checkRuleForm(valid.copy(amount = "99999999999999999"), accounts))
        assertEquals(emptySet<RuleIssue>(), checkRuleForm(valid.copy(amount = ".8"), accounts))
        assertEquals(emptySet<RuleIssue>(), checkRuleForm(valid.copy(amount = "8."), accounts))
    }

    @Test
    fun withNoAccountTheAmountIsStillReadInDollars() {
        assertEquals(setOf(RuleIssue.AccountMissing), checkRuleForm(valid.copy(accountId = null, amount = "1.25"), accounts))
    }

    @Test
    fun theCountIsAWholeNumberFromOneTo365() {
        listOf("", "0", "366", "1000").forEach { assertEquals(it, setOf(RuleIssue.IntervalInvalid), checkRuleForm(valid.copy(interval = it), accounts)) }
        listOf("1", "365", "12").forEach { assertEquals(it, emptySet<RuleIssue>(), checkRuleForm(valid.copy(interval = it), accounts)) }
    }

    @Test
    fun aStartDateIsNeeded() {
        assertEquals(setOf(RuleIssue.StartMissing), checkRuleForm(valid.copy(startDate = ""), accounts))
    }

    @Test
    fun theEndCannotBeBeforeTheStart() {
        assertEquals(setOf(RuleIssue.EndBeforeStart), checkRuleForm(valid.copy(endDate = "2026-10-31"), accounts))
        assertEquals(emptySet<RuleIssue>(), checkRuleForm(valid.copy(endDate = "2026-11-01"), accounts))
        assertEquals(emptySet<RuleIssue>(), checkRuleForm(valid.copy(endDate = ""), accounts))
    }

    // ---- the request

    @Test
    fun anExpenseIsSentNegativeInTheAccountsCurrencyWithNullsForWhatIsNotItsOwn() {
        val body = valid.request(accounts)!!
        assertEquals(Money(-120_000, "USD"), body.amount)
        assertEquals("expense", body.kind)
        assertNull(body.toAccountId)
        assertNull(body.receivedAmount)
        assertNull(body.bonus)
        assertNull(body.fee)
        assertEquals("cat-1", body.categoryId)
    }

    @Test
    fun anIncomeIsSentPositive() {
        assertEquals(Money(300_000, "USD"), valid.copy(kind = "income", amount = "3000").request(accounts)!!.amount)
    }

    @Test
    fun theAmountTakesTheChosenAccountsCurrency() {
        assertEquals(Money(-120_000, "EUR"), valid.copy(accountId = "acct-3").request(accounts)!!.amount)
    }

    @Test
    fun theNameIsTrimmedAndTheOptionalBoxesAreNullWhenBlank() {
        val body = valid.copy(title = "  Rent ", payee = "  ", note = "").request(accounts)!!
        assertEquals("Rent", body.title)
        assertNull(body.payee)
        assertNull(body.note)
        assertNull(body.endDate)
    }

    @Test
    fun aPayeeANoteTagsAndAnEndAreSent() {
        val body = valid.copy(payee = " Landlord ", note = "Flat", tagIds = listOf("t1", "t2"), endDate = "2027-01-01").request(accounts)!!
        assertEquals(Triple("Landlord", "Flat", "2027-01-01"), Triple(body.payee, body.note, body.endDate))
        assertEquals(listOf("t1", "t2"), body.tagIds)
    }

    @Test
    fun theScheduleIsSent() {
        val body = valid.copy(frequency = "week", interval = "2", startDate = "2026-11-06").request(accounts)!!
        assertEquals(Triple("week", 2, "2026-11-06"), Triple(body.frequency, body.interval, body.startDate))
    }

    @Test
    fun noRequestWhileSomethingIsWrong() {
        assertNull(valid.copy(title = "").request(accounts))
        assertNull(valid.copy(amount = "").request(accounts))
        assertNull(valid.copy(accountId = null).request(accounts))
    }

    @Test
    fun anIncomeWithNoCategoryHasNoRequestEither() {
        assertNull(valid.copy(kind = "income", categoryId = null).request(accounts))
        assertNotNull(valid.copy(kind = "income").request(accounts))
    }

    // ---- what changed, and what the preview needs

    @Test
    fun theSwitchAndTheFoldAreNotFields() {
        assertFalse(valid.copy(active = false, moreOpen = true).fieldsChanged(valid))
    }

    @Test
    fun everyFieldIsOneThatCanChange() {
        listOf(
            valid.copy(kind = "income"), valid.copy(title = "Flat"), valid.copy(accountId = "acct-3"), valid.copy(categoryId = "cat-2"),
            valid.copy(amount = "1"), valid.copy(frequency = "week"), valid.copy(interval = "2"), valid.copy(startDate = "2026-12-01"),
            valid.copy(endDate = "2027-01-01"), valid.copy(payee = "x"), valid.copy(note = "x"), valid.copy(tagIds = listOf("t1")),
        ).forEach { assertTrue(it.toString(), it.fieldsChanged(valid)) }
    }

    @Test
    fun theScheduleIsWhatTheCountUnitAndStartSay() {
        assertEquals(Schedule("month", 1, "2026-11-01"), valid.schedule())
        assertEquals(Schedule("week", 2, "2026-11-01"), valid.copy(frequency = "week", interval = "2").schedule())
    }

    @Test
    fun aNewRulePreviewsItsNextDatesAndHowManyAreAlreadyDue() {
        val form = valid.copy(startDate = "2026-08-31")
        assertEquals(RulePreview(listOf("2026-10-31", "2026-11-30", "2026-12-31"), 2), form.preview(LocalDate.of(2026, 10, 25), creating = true))
    }

    @Test
    fun anExistingRuleSaysNothingIsDueNow() {
        assertEquals(0, valid.copy(startDate = "2026-08-31").preview(LocalDate.of(2026, 10, 25), creating = false)!!.due)
    }

    @Test
    fun theEndStopsThePreviewAndTheDueCount() {
        val form = valid.copy(startDate = "2026-08-31", endDate = "2026-09-30")
        assertEquals(RulePreview(emptyList(), 2), form.preview(LocalDate.of(2026, 10, 25), creating = true))
    }

    @Test
    fun noPreviewWhileTheScheduleIsNotUsable() {
        assertNull(valid.copy(interval = "").preview(LocalDate.of(2026, 10, 25), creating = true))
    }

    @Test
    fun noScheduleWhileTheCountOrTheStartIsNotUsable() {
        assertNull(valid.copy(interval = "").schedule())
        assertNull(valid.copy(interval = "0").schedule())
        assertNull(valid.copy(interval = "366").schedule())
        assertNull(valid.copy(startDate = "").schedule())
    }
}
