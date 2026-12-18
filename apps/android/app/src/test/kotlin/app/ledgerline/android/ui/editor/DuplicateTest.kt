package app.ledgerline.android.ui.editor

import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.account
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.tag
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.overlay.ShownEntry
import app.ledgerline.android.overlay.ShownSplit
import app.ledgerline.api.SyncCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of Duplicate (ADR 0058): what a new entry or transfer takes from a saved one, and what it leaves empty. */
class DuplicateTest {
    private fun category(n: Int, name: String, kind: String = "expense", parent: Int? = null, archived: Boolean = false) =
        SyncCategory(id(n), Stamp, Stamp, null, 1, parent?.let { id(it) }, name, kind, null, null, 0, if (archived) Stamp else null)

    private val rows = changes(
        accounts = listOf(
            account(1, name = "Checking"),
            account(2, name = "Savings").copy(inboundBonusBps = 1_000, bonusCategoryId = id(24)),
            account(3, name = "Yen").copy(currency = "JPY", openingBalance = app.ledgerline.api.Money(0, "JPY")),
            account(4, name = "Client").copy(contactId = id(99)),
            account(5, name = "Old").copy(archivedAt = Stamp),
        ),
        tags = listOf(tag(30, name = "work"), tag(31, name = "trip"), tag(32, name = "old").copy(archivedAt = Stamp)),
    ).copy(
        categories = listOf(
            category(20, "Food"),
            category(21, "Fun", parent = 20),
            category(22, "Salary", "income"),
            category(23, "Fees"),
            category(24, "Bonus", "income"),
            category(25, "Closed", archived = true),
            category(26, "Closed parent", archived = true),
            category(27, "Under closed", parent = 26),
        ),
    ).toRows("ledger-a")

    private val context = CopyContext(rows.accounts, rows.categories, rows.tags, today = "2026-12-18")

    private fun shown(
        accountN: Int = 1,
        categoryN: Int? = 20,
        kind: String = "expense",
        amount: Long = -1_250,
        currency: String = "USD",
        payee: String? = "Grocer",
        tagIds: List<String> = emptyList(),
        isSplit: Boolean = false,
        splits: List<ShownSplit> = emptyList(),
    ) = ShownEntry(
        id = id(10), accountId = id(accountN), categoryId = categoryN?.let { id(it) }, kind = kind, isSplit = isSplit, date = "2026-10-01", time = "18:20",
        amount = amount, currency = currency, payee = payee, note = "weekly shop", status = "pending", tagIds = tagIds, createdAt = Stamp,
        transferId = null, unsent = false, splits = splits,
    )

    private fun leg(accountN: Int, amount: Long, currency: String = "USD") = shown(accountN = accountN, categoryN = null, kind = "transfer", amount = amount, currency = currency, payee = null)
        .copy(transferId = "t1", tagIds = listOf(id(30), id(32)))

    // ---- an entry ----

    @Test
    fun anEntryCopyKeepsKindAccountCategoryPayeeAndTagsAndStartsWithoutTheRest() {
        val form = duplicateEntryForm(shown(tagIds = listOf(id(30), id(31))), context)
        assertEquals(EntryMode.Expense, form.mode)
        assertEquals(id(1), form.accountId)
        assertEquals(id(20), form.categoryId)
        assertEquals("Grocer", form.payee)
        assertEquals(listOf(id(30), id(31)), form.tagIds)
        assertEquals("", form.amount)
        assertEquals("2026-12-18", form.date)
        assertNull(form.time)
        assertEquals("", form.note)
        assertFalse(form.pending)
        assertNull(form.splitLines)
        assertNull(form.toAccountId)
    }

    @Test
    fun anIncomeCopyIsAnIncomeAndAMissingPayeeIsEmpty() {
        val form = duplicateEntryForm(shown(categoryN = 22, kind = "income", amount = 5_000, payee = null), context)
        assertEquals(EntryMode.Income, form.mode)
        assertEquals(id(22), form.categoryId)
        assertEquals("", form.payee)
    }

    @Test
    fun anArchivedOrUnknownTagIsLeftOut() {
        val form = duplicateEntryForm(shown(tagIds = listOf(id(30), id(32), id(77), id(31))), context)
        assertEquals(listOf(id(30), id(31)), form.tagIds)
    }

    @Test
    fun anArchivedAccountOrAClientsBalanceAccountIsLeftEmptyAndAMissingOneToo() {
        assertNull(duplicateEntryForm(shown(accountN = 5), context).accountId)
        assertNull(duplicateEntryForm(shown(accountN = 4), context).accountId)
        assertNull(duplicateEntryForm(shown(accountN = 88), context).accountId)
        assertEquals(id(3), duplicateEntryForm(shown(accountN = 3, currency = "JPY"), context).accountId)
    }

    @Test
    fun aCategoryTheAddFormWouldNotOfferIsLeftEmpty() {
        // archived, of the other kind, not in the ledger, under an archived main category, and no category at all
        assertNull(duplicateEntryForm(shown(categoryN = 25), context).categoryId)
        assertNull(duplicateEntryForm(shown(categoryN = 22), context).categoryId)
        assertNull(duplicateEntryForm(shown(categoryN = 88), context).categoryId)
        assertNull(duplicateEntryForm(shown(categoryN = 27), context).categoryId)
        assertNull(duplicateEntryForm(shown(categoryN = null), context).categoryId)
        // a subcategory under a live main category is fine
        assertEquals(id(21), duplicateEntryForm(shown(categoryN = 21), context).categoryId)
    }

    @Test
    fun aSplitKeepsEachLinesCategoryWithEmptyAmountsAndNotes() {
        val lines = listOf(ShownSplit("s1", id(20), -2_000, "bread"), ShownSplit("s2", id(25), -1_000, "gone"), ShownSplit("s3", id(21), -500, null))
        val form = duplicateEntryForm(shown(categoryN = null, isSplit = true, amount = -3_500, splits = lines), context)
        assertEquals(listOf(SplitLine(null, id(20), "", ""), SplitLine(null, null, "", ""), SplitLine(null, id(21), "", "")), form.splitLines)
        assertNull(form.categoryId)
        assertEquals("", form.amount)
    }

    // ---- a transfer ----

    @Test
    fun aTransferCopyKeepsBothAccountsAndTheTagsAndStartsWithoutTheRest() {
        val form = duplicateTransferForm(leg(1, -500), leg(2, 500), null, null, context)
        assertEquals(EntryMode.Transfer, form.mode)
        assertEquals(id(1), form.accountId)
        assertEquals(id(2), form.toAccountId)
        assertEquals(listOf(id(30)), form.tagIds)
        assertEquals("", form.amount)
        assertEquals("", form.received)
        assertEquals("", form.rateTyped)
        assertEquals("2026-12-18", form.date)
        assertNull(form.time)
        assertEquals("", form.note)
        assertEquals("", form.payee)
        assertNull(form.categoryId)
    }

    @Test
    fun anArchivedAccountOnEitherSideIsLeftEmpty() {
        val form = duplicateTransferForm(leg(5, -500), leg(4, 500), null, null, context)
        assertNull(form.accountId)
        assertNull(form.toAccountId)
    }

    @Test
    fun aFeeIsCopiedAsAFixedAmountWithItsCategoryAndTheSendingAccountIsMarkedFilled() {
        val form = duplicateTransferForm(leg(1, -500), leg(2, 500), CopiedExtra(150, "USD", id(23)), null, context)
        assertEquals("1.50", form.feeText)
        assertEquals(id(23), form.feeCategoryId)
        assertEquals(id(1), form.feeFor)
    }

    @Test
    fun aFeeInAnotherCurrencyUsesThatCurrencysDecimals() {
        val form = duplicateTransferForm(leg(3, -500, "JPY"), leg(2, 500), CopiedExtra(220, "JPY", id(23)), null, context)
        assertEquals("220", form.feeText)
    }

    @Test
    fun aTransferWithoutAFeeHasAnEmptyFeeBoxThatTheAccountsUsualFeeDoesNotFill() {
        val usual = rows.accounts.map { if (it.id == id(1)) it.copy(feeCategoryId = id(23), defaultFeeBps = 150) else it }
        val form = duplicateTransferForm(leg(1, -500), leg(2, 500), null, null, CopyContext(usual, rows.categories, rows.tags, "2026-12-18"))
        assertEquals("", form.feeText)
        assertNull(form.feeCategoryId)
        // the new-transfer rules run on every state: the sending account is already marked, so nothing is filled in
        val shown = form.withTransferExtras(usual.find { it.id == id(1) }, usual.find { it.id == id(2) })
        assertEquals("", shown.feeText)
        assertNull(shown.feeCategoryId)
    }

    @Test
    fun aBonusIsCopiedWithItsAmountAndCategoryAndAnAbsentOneLeavesTheSwitchOff() {
        val with = duplicateTransferForm(leg(1, -500), leg(2, 500), null, CopiedExtra(75, "USD", id(24)), context)
        assertTrue(with.bonusOn)
        assertEquals("0.75", with.bonusAmount)
        assertEquals(id(24), with.bonusCategoryId)
        assertEquals(id(2), with.bonusFor)
        assertFalse(with.bonusEdited)
        assertTrue(with.bonusKept)
        val without = duplicateTransferForm(leg(1, -500), leg(2, 500), null, null, context)
        assertFalse(without.bonusOn)
        assertEquals("", without.bonusAmount)
        assertEquals(id(2), without.bonusFor)
        assertFalse(without.bonusKept)
        // the receiving account has a rate, yet a copy that had no bonus keeps the switch off
        val shown = without.withTransferExtras(rows.accounts.find { it.id == id(1) }, rows.accounts.find { it.id == id(2) })
        assertFalse(shown.bonusOn)
    }

    @Test
    fun aFeeOrBonusCategoryTheFormWouldNotOfferIsLeftEmpty() {
        // the fee is an expense category and the bonus an income one: archived, deleted and the wrong kind all drop out
        val bad = duplicateTransferForm(leg(1, -500), leg(2, 500), CopiedExtra(100, "USD", id(22)), CopiedExtra(100, "USD", id(23)), context)
        assertNull(bad.feeCategoryId)
        assertNull(bad.bonusCategoryId)
        val archived = duplicateTransferForm(leg(1, -500), leg(2, 500), CopiedExtra(100, "USD", id(25)), CopiedExtra(100, "USD", null), context)
        assertNull(archived.feeCategoryId)
        assertNull(archived.bonusCategoryId)
        // the amounts are still copied: the form asks for the category
        assertEquals("1.00", bad.feeText)
        assertTrue(bad.bonusOn)
    }

    @Test
    fun anUnusableSendingOrReceivingAccountMarksNothingAsFilled() {
        val form = duplicateTransferForm(leg(5, -500), leg(4, 500), CopiedExtra(100, "USD", id(23)), CopiedExtra(100, "USD", id(24)), context)
        assertNull(form.feeFor)
        assertNull(form.bonusFor)
    }

    // ---- the bonus follows what arrives, once there is an amount ----

    @Test
    fun aCopiedBonusShowsUntilAnAmountIsTypedThenFollowsItAsOnAnyNewTransferAndBlanksWhenItIsCleared() {
        val checking = rows.accounts.find { it.id == id(1) }
        val savings = rows.accounts.find { it.id == id(2) } // pays a 10% bonus
        val copied = duplicateTransferForm(leg(1, -500), leg(2, 500), null, CopiedExtra(75, "USD", id(24)), context).withTransferExtras(checking, savings)
        assertTrue(copied.bonusOn)
        assertEquals("0.75", copied.bonusAmount)
        val typed = copied.copy(amount = "20").withTransferExtras(checking, savings)
        assertEquals("2.00", typed.bonusAmount)
        assertFalse(typed.bonusKept)
        val cleared = typed.copy(amount = "").withTransferExtras(checking, savings)
        assertEquals("", cleared.bonusAmount)
    }

    @Test
    fun aCopiedBonusIsKeptWhereTheReceivingAccountHasNoRate() {
        val checking = rows.accounts.find { it.id == id(1) }
        val noRate = rows.accounts.find { it.id == id(3) }!!.copy(currency = "USD", inboundBonusBps = null)
        val copied = duplicateTransferForm(leg(1, -500), leg(3, 500), null, CopiedExtra(75, "USD", id(24)), context).withTransferExtras(checking, noRate)
        assertEquals("0.75", copied.bonusAmount)
        assertEquals("0.75", copied.copy(amount = "20").withTransferExtras(checking, noRate).bonusAmount)
    }

    @Test
    fun choosingAnotherReceivingAccountStartsTheBonusOverAsOnAnyNewTransfer() {
        val checking = rows.accounts.find { it.id == id(1) }
        val savings = rows.accounts.find { it.id == id(2) }
        val copied = duplicateTransferForm(leg(1, -500), leg(2, 500), null, CopiedExtra(75, "USD", id(24)), context).withTransferExtras(checking, savings)
        val other = rows.accounts.find { it.id == id(3) }!!.copy(currency = "USD", inboundBonusBps = null)
        val moved = copied.copy(toAccountId = other.id).withTransferExtras(checking, other)
        assertFalse(moved.bonusOn)
        assertEquals("", moved.bonusAmount)
        assertFalse(moved.bonusKept)
    }
}
