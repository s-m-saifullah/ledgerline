package app.ledgerline.android.ui.accounts

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.id
import app.ledgerline.android.ui.editor.AmountIssue
import app.ledgerline.api.CreateAccount
import app.ledgerline.api.Money
import app.ledgerline.api.UpdateAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun accountRow(
    n: Int,
    name: String = "Account $n",
    type: String = "bank",
    archived: Boolean = false,
    opening: Long = 0,
    currency: String = "USD",
    contactId: String? = null,
    version: Int = 3,
    bonusBps: Long? = null,
    bonusCategoryId: String? = null,
    feeCategoryId: String? = null,
    feeAmount: Long? = null,
    feeBps: Long? = null,
) = AccountRow(
    "ledger-a", id(n), version, Stamp, Stamp, null, name, type, currency, opening, currency, bonusBps, bonusCategoryId, feeCategoryId,
    feeAmount, feeAmount?.let { currency }, feeBps, contactId, if (archived) Stamp else null,
)

internal fun item(row: AccountRow, balance: Long = 0, pending: Int = 0) = AccountItem(row, balance, pending)

/** The Accounts screen's rules as plain functions: the groups, the hint, the form and what it sends. */
class AccountsModelTest {
    // ---- the groups

    @Test
    fun moneyToHandAndDebtsAreApartAndTheArchivedOnesAreApartFromBoth() {
        val groups = accountGroups(
            listOf(
                item(accountRow(1, "Visa", "card")), item(accountRow(2, "Wallet", "wallet")), item(accountRow(3, "Old", "bank", archived = true)),
                item(accountRow(4, "Car loan", "loan")), item(accountRow(5, "Cash", "cash")), item(accountRow(6, "Rainy day", "savings")), item(accountRow(7, "Bank", "bank")),
            ),
        )
        assertEquals(listOf("Bank", "Cash", "Rainy day", "Wallet"), groups.liquid.map { it.row.name })
        assertEquals(listOf("Car loan", "Visa"), groups.debt.map { it.row.name })
        assertEquals(listOf("Old"), groups.archived.map { it.row.name })
    }

    @Test
    fun anArchivedCardIsArchivedNotADebt() {
        val groups = accountGroups(listOf(item(accountRow(1, "Old card", "card", archived = true))))
        assertTrue(groups.debt.isEmpty())
        assertEquals(1, groups.archived.size)
    }

    @Test
    fun eachGroupIsByNameIgnoringCaseThenById() {
        val groups = accountGroups(listOf(item(accountRow(2, "beta")), item(accountRow(1, "Alpha")), item(accountRow(4, "same")), item(accountRow(3, "Same"))))
        assertEquals(listOf(id(1), id(2), id(3), id(4)), groups.liquid.map { it.row.id })
    }

    @Test
    fun aClientsBalanceAccountIsNeverListed() {
        val groups = accountGroups(listOf(item(accountRow(1, "Ana")), item(accountRow(2, "Client balance", contactId = id(9))), item(accountRow(3, "Gone client", archived = true, contactId = id(9)))))
        assertEquals(listOf("Ana"), groups.liquid.map { it.row.name })
        assertTrue(groups.archived.isEmpty())
    }

    @Test
    fun nothingListedIsEmpty() {
        assertTrue(accountGroups(emptyList()).isEmpty)
        assertTrue(accountGroups(listOf(item(accountRow(1, contactId = id(9))))).isEmpty)
        assertFalse(accountGroups(listOf(item(accountRow(1, archived = true)))).isEmpty)
        assertFalse(accountGroups(listOf(item(accountRow(1, type = "card")))).isEmpty)
    }

    // ---- the hint

    @Test
    fun moneyToHandBelowZeroIsOverdrawnAndAnythingElseSaysNothing() {
        assertEquals(BalanceNote.Overdrawn, balanceNote("bank", -1))
        assertEquals(BalanceNote.Overdrawn, balanceNote("cash", -500))
        assertEquals(BalanceNote.None, balanceNote("bank", 0))
        assertEquals(BalanceNote.None, balanceNote("savings", 10_000))
    }

    @Test
    fun aCardOrLoanBelowZeroIsWhatIsOwedAndAboveZeroACredit() {
        assertEquals(BalanceNote.Owed, balanceNote("card", -1))
        assertEquals(BalanceNote.Owed, balanceNote("loan", -90_000))
        assertEquals(BalanceNote.Credit, balanceNote("card", 1))
        assertEquals(BalanceNote.Credit, balanceNote("loan", 500))
        assertEquals(BalanceNote.None, balanceNote("card", 0))
    }

    @Test
    fun theTypesAreTheWebsInItsOrder() {
        assertEquals(listOf("bank", "cash", "card", "wallet", "loan", "savings"), AccountTypes)
        assertEquals(listOf("card", "loan"), AccountTypes.filter { isLiability(it) })
    }

    // ---- opening the form

    @Test
    fun aNewAccountStartsAsABankAccountInTheBaseCurrencyWithNoBalance() {
        val form = accountFormFor(null, "USD")
        assertEquals(AccountForm(currency = "USD"), form)
        assertNull(form.editing)
        assertEquals("", form.name)
        assertEquals("bank", form.type)
        assertEquals("", form.amount)
        assertFalse(form.negative)
    }

    @Test
    fun anAccountOpensWithItsFieldsAndItsBalanceWithoutASign() {
        val row = accountRow(1, "Everyday", "savings", opening = 2_550)
        assertEquals(AccountForm("USD", row, "Everyday", "savings", "25.50", negative = false, directionTouched = true), accountFormFor(row, "USD"))
    }

    @Test
    fun aBalanceBelowZeroOpensAsNegativeAndAZeroOneAsEmpty() {
        val owed = accountFormFor(accountRow(1, "Visa", "card", opening = -4_000), "USD")
        assertEquals("40.00", owed.amount)
        assertTrue(owed.negative)
        val zero = accountFormFor(accountRow(2), "USD")
        assertEquals("", zero.amount)
        assertFalse(zero.negative)
    }

    @Test
    fun anAccountInAnotherCurrencyOpensInItsOwnWithItsOwnDecimals() {
        val form = accountFormFor(accountRow(1, "Yen", currency = "JPY", opening = 50_000), "USD")
        assertEquals("JPY", form.currency)
        assertEquals("50000", form.amount)
    }

    // ---- the direction

    @Test
    fun aCardOrLoanStartsAsMoneyOwedAndTheOthersDoNotUntilTheOwnerChoosesTheDirection() {
        val form = accountFormFor(null, "USD")
        assertTrue(form.withType("card").negative)
        assertTrue(form.withType("loan").negative)
        assertFalse(form.withType("card").withType("bank").negative)
        assertFalse(form.withType("cash").negative)
        assertEquals("card", form.withType("card").type)
    }

    @Test
    fun onceTheOwnerChoosesTheDirectionAChangeOfTypeLeavesItAlone() {
        val chosen = accountFormFor(null, "USD").withNegative(true)
        assertTrue(chosen.directionTouched)
        assertTrue(chosen.withType("bank").negative)
        val off = accountFormFor(null, "USD").withType("card").withNegative(false)
        assertFalse(off.withType("loan").negative)
        assertFalse(off.negative)
    }

    @Test
    fun anExistingAccountKeepsItsDirectionWhenItsTypeChanges() {
        val form = accountFormFor(accountRow(1, "Visa", "card", opening = -4_000), "USD")
        assertTrue(form.withType("bank").negative)
        assertFalse(accountFormFor(accountRow(2, "Bank", "bank", opening = 4_000), "USD").withType("card").negative)
    }

    // ---- reading the form

    private fun form(name: String = "Everyday", amount: String = "", negative: Boolean = false, currency: String = "USD", type: String = "bank") =
        AccountForm(currency, null, name, type, amount, negative)

    @Test
    fun theNameIsTrimmedAndNeedsOneToAHundredCharacters() {
        assertEquals("Everyday", checkAccountForm(form(name = "  Everyday ")).name)
        assertEquals(NameIssue.Missing, checkAccountForm(form(name = "   ")).nameIssue)
        assertEquals(NameIssue.Missing, checkAccountForm(form(name = "")).nameIssue)
        assertTrue(checkAccountForm(form(name = "a".repeat(100))).ok)
        assertEquals(NameIssue.TooLong, checkAccountForm(form(name = "a".repeat(101))).nameIssue)
        assertNull(checkAccountForm(form(name = " ")).name)
        assertTrue(checkAccountForm(form(name = " " + "a".repeat(100) + " ")).ok)
    }

    @Test
    fun anEmptyOrZeroBalanceIsZero() {
        assertEquals(0L, checkAccountForm(form(amount = "")).openingMinor)
        assertEquals(0L, checkAccountForm(form(amount = "0")).openingMinor)
        assertEquals(0L, checkAccountForm(form(amount = "0.00", negative = true)).openingMinor)
        assertEquals(0L, checkAccountForm(form(amount = "", negative = true)).openingMinor)
        assertTrue(checkAccountForm(form(amount = "")).ok)
    }

    @Test
    fun theBalanceIsReadExactlyAndTheDirectionGivesItsSign() {
        assertEquals(2_550L, checkAccountForm(form(amount = "25.50")).openingMinor)
        assertEquals(-2_550L, checkAccountForm(form(amount = "25.50", negative = true)).openingMinor)
        assertEquals(2_500L, checkAccountForm(form(amount = "25")).openingMinor)
        assertEquals(80L, checkAccountForm(form(amount = ".8")).openingMinor)
        assertEquals(1_250L, checkAccountForm(form(amount = "12,50")).openingMinor)
    }

    @Test
    fun theBalanceUsesTheCurrencysDecimals() {
        assertEquals(500L, checkAccountForm(form(amount = "500", currency = "JPY")).openingMinor)
        assertEquals(AmountIssue.TooPrecise, checkAccountForm(form(amount = "1.5", currency = "JPY")).amountIssue)
        assertEquals(1_234_567L, checkAccountForm(form(amount = "1234.567", currency = "BHD")).openingMinor)
    }

    @Test
    fun aBalanceThatCannotBeReadSaysWhy() {
        assertEquals(AmountIssue.Invalid, checkAccountForm(form(amount = "abc")).amountIssue)
        assertEquals(AmountIssue.TooPrecise, checkAccountForm(form(amount = "1.005")).amountIssue)
        assertEquals(AmountIssue.TooLarge, checkAccountForm(form(amount = "99999999999999999")).amountIssue)
        val bad = checkAccountForm(form(amount = "abc"))
        assertFalse(bad.ok)
        assertNull(bad.openingMinor)
    }

    @Test
    fun bothProblemsAreSaidTogether() {
        val check = checkAccountForm(form(name = "", amount = "abc"))
        assertEquals(NameIssue.Missing, check.nameIssue)
        assertEquals(AmountIssue.Invalid, check.amountIssue)
        assertFalse(check.ok)
    }

    // ---- what changed

    private val saved = accountRow(1, "Everyday", "bank", opening = 2_550)

    private fun edited(change: (AccountForm) -> AccountForm): Pair<AccountForm, AccountCheck> {
        val form = change(accountFormFor(saved, "USD"))
        return form to checkAccountForm(form)
    }

    @Test
    fun anAddNeedsOnlyAValidFormAndAnEditNeedsSomethingNew() {
        val (add, addCheck) = form() to checkAccountForm(form())
        assertTrue(add.changed(addCheck))
        val (same, sameCheck) = edited { it }
        assertFalse(same.changed(sameCheck))
        val (renamed, renamedCheck) = edited { it.copy(name = "Cash") }
        assertTrue(renamed.changed(renamedCheck))
    }

    @Test
    fun aChangeOfCaseOrOfTypeOrOfBalanceCountsAndASpaceOrAReopenedZeroDoesNot() {
        assertTrue(edited { it.copy(name = "everyday") }.let { (f, c) -> f.changed(c) })
        assertTrue(edited { it.copy(type = "cash") }.let { (f, c) -> f.changed(c) })
        assertTrue(edited { it.copy(amount = "25.51") }.let { (f, c) -> f.changed(c) })
        assertTrue(edited { it.withNegative(true) }.let { (f, c) -> f.changed(c) })
        assertFalse(edited { it.copy(name = " Everyday ") }.let { (f, c) -> f.changed(c) })
        assertFalse(edited { it.copy(amount = "25.5") }.let { (f, c) -> f.changed(c) })
        val zero = accountFormFor(accountRow(2, opening = 0), "USD")
        assertFalse(zero.changed(checkAccountForm(zero.withNegative(true))))
    }

    // ---- what is sent

    @Test
    fun aNewAccountSendsItsNameItsTypeAndItsSignedBalanceInItsCurrency() {
        val f = AccountForm("JPY", null, " Yen ", "wallet", "500")
        assertEquals(CreateAccount("Yen", "wallet", Money(500, "JPY")), createAccountBody(f, checkAccountForm(f)))
        val owed = AccountForm("USD", null, "Visa", "card", "40", negative = true)
        assertEquals(CreateAccount("Visa", "card", Money(-4_000, "USD")), createAccountBody(owed, checkAccountForm(owed)))
    }

    @Test
    fun anEditSendsTheVersionAndOnlyWhatChanged() {
        val (renamed, renamedCheck) = edited { it.copy(name = "Cash") }
        assertEquals(UpdateAccount(3, name = "Cash"), updateAccountBody(saved, renamed, renamedCheck))
        val (retyped, retypedCheck) = edited { it.copy(type = "savings") }
        assertEquals(UpdateAccount(3, type = "savings"), updateAccountBody(saved, retyped, retypedCheck))
        val (rebalanced, rebalancedCheck) = edited { it.copy(amount = "10") }
        assertEquals(UpdateAccount(3, openingBalance = Money(1_000, "USD")), updateAccountBody(saved, rebalanced, rebalancedCheck))
        val (all, allCheck) = edited { it.copy(name = "N", type = "cash", amount = "1").withNegative(true) }
        assertEquals(UpdateAccount(3, "N", "cash", Money(-100, "USD")), updateAccountBody(saved, all, allCheck))
    }

    @Test
    fun anEditThatChangesNothingSendsNothing() {
        val (same, check) = edited { it }
        assertNull(updateAccountBody(saved, same, check))
        val (spaced, spacedCheck) = edited { it.copy(name = "  Everyday  ") }
        assertNull(updateAccountBody(saved, spaced, spacedCheck))
    }

    @Test
    fun theEditsVersionIsTheOneThePhoneHeld() {
        val row = accountRow(1, "Everyday", opening = 100, version = 7)
        val form = accountFormFor(row, "USD").copy(name = "Cash")
        assertEquals(7, updateAccountBody(row, form, checkAccountForm(form))!!.expectedVersion)
    }

    // ---- the questions

    @Test
    fun aDeleteThatCannotGoAheadOffersArchivingOnlyForAnActiveAccount() {
        assertTrue(DeleteAsk(accountRow(1), 3).canArchiveInstead)
        assertFalse(DeleteAsk(accountRow(2, archived = true), 3).canArchiveInstead)
    }
}
