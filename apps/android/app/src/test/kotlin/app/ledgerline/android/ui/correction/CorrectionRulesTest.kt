package app.ledgerline.android.ui.correction

import app.ledgerline.android.mirror.account
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.overlay.ShownEntry
import app.ledgerline.android.ui.editor.AmountIssue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of a balance correction (ADR 0059) as the web's `lib/correction.ts` has them. */
class CorrectionRulesTest {
    private fun form(amount: String = "", negative: Boolean = false, currency: String = "USD", date: String = "2026-12-20", note: String = "") =
        CorrectionForm(currency, amount, negative, date, note)

    private fun saved(amount: Long, currency: String = "USD", note: String? = null, date: String = "2026-12-01", unsent: Boolean = false) = ShownEntry(
        "e1", "a1", null, "adjustment", false, date, null, amount, currency, null, note, "cleared", emptyList(), "2026-12-01T09:00:00Z", null, unsent = unsent,
    )

    @Test
    fun theTypedAmountIsSignedByTheDirection() {
        assertEquals(1_250L, form("12.50").signed())
        assertEquals(-1_250L, form("12.50", negative = true).signed())
        assertEquals(1_250L, form("12,50").signed())
        assertEquals(80L, form(".8").signed())
    }

    @Test
    fun zeroIsZeroWhicheverWayItPoints() {
        assertEquals(0L, form("0").signed())
        assertEquals(0L, form("0.00", negative = true).signed())
    }

    @Test
    fun anAmountThatIsNotOneAmountIsNull() {
        assertNull(form("").signed())
        assertNull(form("abc").signed())
        assertNull(form("1.234").signed())
        assertNull(form("90071992547409.92").signed())
        assertNull(form("12.5", currency = "JPY").signed())
        assertEquals(125L, form("125", currency = "JPY").signed())
    }

    @Test
    fun theIssueSaysWhatIsWrongAndZeroDependsOnTheScreen() {
        assertEquals(AmountIssue.Missing, form("").issue(zeroAllowed = true))
        assertEquals(AmountIssue.Invalid, form("x").issue(zeroAllowed = true))
        assertEquals(AmountIssue.TooPrecise, form("1.234").issue(zeroAllowed = true))
        assertEquals(AmountIssue.TooLarge, form("90071992547409.92").issue(zeroAllowed = true))
        assertNull(form("0").issue(zeroAllowed = true))
        assertEquals(AmountIssue.Zero, form("0").issue(zeroAllowed = false))
        assertNull(form("5").issue(zeroAllowed = false))
    }

    @Test
    fun theDifferenceIsTheRealBalanceMinusTheOneHeld() {
        assertEquals(4_250L, form("100.00").difference(5_750L))
        assertEquals(1_250L, form("100.00").difference(8_750L))
        assertEquals(-1_200L, form("100.00").difference(11_200L))
        assertEquals(0L, form("100.00").difference(10_000L))
    }

    @Test
    fun aBalanceThatIsOwedIsTypedAsOwed() {
        // The card holds -50.00 and really holds -20.00: money added, +30.00.
        assertEquals(3_000L, form("20.00", negative = true).difference(-5_000L))
        // Typed as a credit instead, it is +20.00 and the gap is 70.00.
        assertEquals(7_000L, form("20.00").difference(-5_000L))
    }

    @Test
    fun aRealBalanceOfZeroIsTypedAsZero() {
        assertEquals(-5_000L, form("0").difference(5_000L))
        assertEquals(5_000L, form("0.00", negative = true).difference(-5_000L))
    }

    @Test
    fun noDifferenceWhileTheAmountIsNotOne() {
        assertNull(form("").difference(100))
        assertNull(form("x").difference(100))
    }

    @Test
    fun aDifferenceTooLargeToKeepExactlyIsNull() {
        assertNull(form("90071992547409.91").difference(-9_007_199_254_740_991L))
        assertEquals(9_007_199_254_740_991L, form("90071992547409.91").difference(0))
    }

    @Test
    fun aDifferenceTooLargeBelowZeroIsNullToo() {
        assertNull(form("90071992547409.91", negative = true).difference(9_007_199_254_740_991L))
        assertEquals(-9_007_199_254_740_991L, form("90071992547409.91", negative = true).difference(0))
    }

    @Test
    fun updateBalanceStartsWhereTheBalanceIsAndOnToday() {
        assertEquals(CorrectionForm("USD", "", false, "2026-12-20", ""), updateBalanceForm(5_000, "USD", "2026-12-20"))
        assertTrue(updateBalanceForm(-1, "EUR", "2026-12-20").negative)
        assertEquals(false, updateBalanceForm(0, "USD", "2026-12-20").negative)
    }

    @Test
    fun theBodyThatClosesTheGapIsOnePlainEntry() {
        assertEquals(
            """{"accountId":"a1","categoryId":null,"kind":"adjustment","date":"2026-12-20","amount":{"amount":1250,"currency":"USD"},"note":null}""",
            updateBalanceBody("a1", form("100.00"), 8_750)!!.toString(),
        )
    }

    @Test
    fun theBodyOfAnAmountTakenOffIsNegativeAndKeepsTheNote() {
        assertEquals(
            """{"accountId":"a1","categoryId":null,"kind":"adjustment","date":"2026-12-20","amount":{"amount":-1200,"currency":"USD"},"note":"cash found"}""",
            updateBalanceBody("a1", form("100.00", date = "2026-12-20", note = "  cash found "), 11_200)!!.toString(),
        )
    }

    @Test
    fun aBlankNoteIsNoNote() {
        assertTrue(updateBalanceBody("a1", form("100.00", note = "   "), 8_750)!!.toString().endsWith(""""note":null}"""))
    }

    @Test
    fun theBodyHasNoCategoryTagsPayeeTimeSplitsOrStatus() {
        val body = updateBalanceBody("a1", form("1"), 0)!!
        assertEquals(setOf("accountId", "categoryId", "kind", "date", "amount", "note"), body.keys)
    }

    @Test
    fun theBodyIsInTheAccountsCurrency() {
        assertTrue(updateBalanceBody("a1", form("100", currency = "JPY"), 40)!!.toString().contains(""""amount":{"amount":60,"currency":"JPY"}"""))
    }

    @Test
    fun noBodyWhenThereIsNoGapToClose() {
        assertNull(updateBalanceBody("a1", form("100.00"), 10_000))
        assertNull(updateBalanceBody("a1", form(""), 10_000))
        assertNull(updateBalanceBody("a1", form("abc"), 10_000))
    }

    @Test
    fun aCorrectedRejectedCorrectionIsSentWithTheTypedAmountItself() {
        assertEquals(
            """{"accountId":"a1","categoryId":null,"kind":"adjustment","date":"2026-12-20","amount":{"amount":-400,"currency":"USD"},"note":"x"}""",
            correctionBody("a1", form("4", negative = true, note = "x"))!!.toString(),
        )
        assertNull(correctionBody("a1", form("0")))
        assertNull(correctionBody("a1", form("")))
    }

    @Test
    fun theEditFormShowsTheSavedDifferenceAsADirectionAndANumber() {
        assertEquals(CorrectionForm("USD", "42.50", false, "2026-12-01", ""), editForm(saved(4_250)))
        assertEquals(CorrectionForm("USD", "12.00", true, "2026-12-01", "found"), editForm(saved(-1_200, note = "found")))
        assertEquals("125", editForm(saved(-125, "JPY")).amount)
    }

    @Test
    fun anEditSendsOnlyWhatChanged() {
        val before = saved(4_250, note = "first")
        assertEquals("{}", correctionChanges(before, editForm(before))!!.toString())
        assertEquals("""{"amount":{"amount":-4250,"currency":"USD"}}""", correctionChanges(before, editForm(before).copy(negative = true))!!.toString())
        assertEquals("""{"amount":{"amount":500,"currency":"USD"}}""", correctionChanges(before, editForm(before).copy(amount = "5"))!!.toString())
        assertEquals("""{"date":"2026-12-19"}""", correctionChanges(before, editForm(before).copy(date = "2026-12-19"))!!.toString())
        assertEquals("""{"note":"second"}""", correctionChanges(before, editForm(before).copy(note = " second "))!!.toString())
        assertEquals("""{"note":null}""", correctionChanges(before, editForm(before).copy(note = ""))!!.toString())
    }

    @Test
    fun anEditKeepsTheSavedCurrencyWhenTheAmountChanges() {
        val before = saved(-125, "JPY")
        assertEquals("""{"amount":{"amount":-300,"currency":"JPY"}}""", correctionChanges(before, editForm(before).copy(amount = "300"))!!.toString())
    }

    @Test
    fun anEditToZeroOrToNothingIsNotSent() {
        val before = saved(4_250)
        assertNull(correctionChanges(before, editForm(before).copy(amount = "0")))
        assertNull(correctionChanges(before, editForm(before).copy(amount = "")))
        assertNull(correctionChanges(before, editForm(before).copy(amount = "1.234")))
    }

    @Test
    fun aNoteWithNothingBeforeAndNothingNowIsNoChange() {
        val before = saved(4_250, note = null)
        assertEquals("{}", correctionChanges(before, editForm(before).copy(note = "  "))!!.toString())
    }

    @Test
    fun anAccountThatIsArchivedOrAClientsIsRefused() {
        val rows = changes(accounts = listOf(account(1), account(2, archived = true), account(3, contactId = "c1"))).toRows("ledger-a").accounts
        assertNull(refusalFor(rows[0]))
        assertEquals(Refusal.Archived, refusalFor(rows[1]))
        assertEquals(Refusal.Client, refusalFor(rows[2]))
        assertEquals(Refusal.Gone, refusalFor(null))
        assertEquals(Refusal.Gone, refusalFor(changes(accounts = listOf(account(1, deletedAt = app.ledgerline.android.mirror.Stamp))).toRows("ledger-a").accounts.single()))
    }

    private fun state(mode: CorrectionMode, form: CorrectionForm, before: CorrectionForm? = null, balance: Long? = null) =
        CorrectionState("s", mode, "a1", "Checking", form, before = before, balance = balance)

    @Test
    fun aStateThatIsBusyFinishedOrRefusedCannotBeSavedAgain() {
        val ready = state(CorrectionMode.UpdateBalance, form("100"), balance = 9_000)
        assertTrue(ready.canSave)
        assertEquals(false, ready.copy(saving = true).canSave)
        assertEquals(false, ready.copy(done = true).canSave)
        assertEquals(false, ready.copy(refusal = Refusal.Archived).canSave)
        val change = state(CorrectionMode.Change, form("5"), before = form("4"))
        assertTrue(change.canSave)
        assertEquals(false, change.copy(saving = true).canSave)
        assertEquals(false, change.copy(done = true).canSave)
        assertEquals(false, change.copy(refusal = Refusal.Gone).canSave)
    }

    @Test
    fun aChangeCanBeSavedWhenOnlyTheAmountTheDateOrTheNoteDiffers() {
        val was = form("4", date = "2026-12-01", note = "x")
        fun can(now: CorrectionForm) = state(CorrectionMode.Change, now, before = was).canSave
        assertEquals(false, can(was))
        assertEquals(false, can(was.copy(note = " x ")))
        assertTrue(can(was.copy(amount = "5")))
        assertTrue(can(was.copy(negative = true)))
        assertTrue(can(was.copy(date = "2026-12-02")))
        assertTrue(can(was.copy(note = "y")))
        assertTrue(can(was.copy(note = "")))
        assertEquals(false, can(was.copy(amount = "0", note = "y")))
        assertEquals(false, can(was.copy(amount = "", date = "2026-12-02")))
    }

    @Test
    fun aCorrectionMadeAnewCanBeSavedWithAnyAmountThatIsOne() {
        assertTrue(state(CorrectionMode.Change, form("5"), before = null).canSave)
        assertEquals(false, state(CorrectionMode.Change, form("0"), before = null).canSave)
    }

    @Test
    fun updateBalanceWaitsForARealDifference() {
        assertEquals(false, state(CorrectionMode.UpdateBalance, form("90"), balance = 9_000).canSave)
        assertEquals(false, state(CorrectionMode.UpdateBalance, form(""), balance = 9_000).canSave)
        assertEquals(false, state(CorrectionMode.UpdateBalance, form("100"), balance = null).canSave)
        assertTrue(state(CorrectionMode.UpdateBalance, form("0"), balance = 9_000).canSave)
    }

    @Test
    fun aCorrectionRowOpensTheCorrectionScreenAndAnyOtherRowDoesNot() {
        fun line(kind: String) = app.ledgerline.android.mirror.EntryLine("e1", "2026-12-01", null, kind, false, "cleared", 100, "USD", null, "A", null, null, null, "2026-12-01T09:00:00Z")
        assertEquals(CorrectionTarget.Change("e1"), line("adjustment").correctionTarget())
        for (kind in listOf("expense", "income", "transfer")) assertNull(kind, line(kind).correctionTarget())
    }

    @Test
    fun aRejectedCorrectionIsFixedOnTheCorrectionScreenAndAnyOtherChangeIsNot() {
        fun item(correction: Boolean) = app.ledgerline.android.overlay.AttentionItem(
            "o1", "transaction.create", null, 1, "USD", app.ledgerline.android.overlay.AttentionReason.Rejected, null, canKeepMine = false, correction = correction,
        )
        assertEquals(CorrectionTarget.Fix("o1"), item(true).fixTarget())
        assertNull(item(false).fixTarget())
    }
}
