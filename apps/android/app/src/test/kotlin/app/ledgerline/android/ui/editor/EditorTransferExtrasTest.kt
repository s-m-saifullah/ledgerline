package app.ledgerline.android.ui.editor

import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.SyncEngine
import app.ledgerline.android.mirror.SyncLock
import app.ledgerline.android.mirror.account
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.entry
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.page
import app.ledgerline.android.mirror.syncCategory
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.online.CategoryWrites
import app.ledgerline.android.online.RateReads
import app.ledgerline.android.online.TagWrites
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.FakeWallClock
import app.ledgerline.android.outbox.OutboxRow
import app.ledgerline.android.outbox.OutboxStore
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.outbox.rejected
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.session.SessionManager
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.HoldableSource
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.FakeTokenProtector
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

private const val Ledger = "ledger-a"
private const val Today = "2026-10-22"

/**
 * The fee and the bonus of a new transfer on the phone (the web's transfer form): what the accounts fill in, what stops a
 * save, what is sent, and what is shown and kept while the transfer waits to be sent. The editor runs over the real mirror
 * and outbox.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class EditorTransferExtrasTest {
    private val harness = OnlineHarness()
    private val memory = FakeFormMemory()
    private val clock = FakeWallClock(Instant.parse("2026-10-22T15:00:00Z"))
    private lateinit var outbox: OutboxStore
    private var sessions = 0
    private val handle = androidx.lifecycle.SavedStateHandle()

    // Accounts: 1 Checking (usual fee 1.5%, filed under 10), 2 Cash, 3 Euros (bonus 10%, filed under 11), 4 Pounds,
    // 5 Savings (bonus 2.5%, filed under 11), 6 Wallet (usual fee 1.50 filed under 12), 8 Yen.
    // Categories: 10 Bank fees and 12 Other costs (expense), 11 Bonus income (income).
    @Before
    fun open() {
        harness.open()
        outbox = outboxFor(harness.database, clock)
        runBlocking {
            MirrorStore(harness.database).replaceAll(
                Ledger,
                changes(
                    accounts = listOf(
                        account(1, name = "Checking").copy(feeCategoryId = id(10), defaultFeeBps = 150),
                        account(2, name = "Cash"),
                        account(3, name = "Euros", currency = "EUR").copy(inboundBonusBps = 1_000, bonusCategoryId = id(11)),
                        account(4, name = "Pounds", currency = "GBP"),
                        account(5, name = "Savings").copy(inboundBonusBps = 250, bonusCategoryId = id(11)),
                        account(6, name = "Wallet").copy(feeCategoryId = id(12), defaultFeeAmount = app.ledgerline.api.Money(150, "USD")),
                        account(8, name = "Yen", currency = "JPY"),
                    ),
                    categories = listOf(
                        syncCategory(10, name = "Bank fees"), syncCategory(11, name = "Bonus income", kind = "income"), syncCategory(12, name = "Other costs"),
                    ),
                    transactions = listOf(
                        entry(40, accountN = 1, amount = -500, kind = "transfer", payee = null).copy(transferId = "t1"),
                        entry(41, accountN = 2, amount = 500, kind = "transfer", payee = null).copy(transferId = "t1"),
                    ),
                ).toRows(Ledger),
                "c", Stamp,
            )
        }
    }

    @After
    fun close() = harness.close()

    private fun editor(saved: androidx.lifecycle.SavedStateHandle = androidx.lifecycle.SavedStateHandle()): EditorViewModel {
        val database = harness.database
        val lock = SyncLock()
        val engine = SyncEngine(HoldableSource { page() }, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(Ledger)
        // Signed out, so a save only fills the outbox and nothing is sent; the rate look-ups use the harness's signed-in session.
        val signedOut = SessionManager(FakeTokenProtector(), FakeClock())
        val sync = SyncCoordinator(signedOut, SyncRunner(engine, PushEngine(FakeServer(), outbox, lock), FakeLookup(), choice, signedOut), engine, FakeScheduler(), choice, FakeClock())
        return EditorViewModel(
            database.reads(), database.dao(), LedgerView(database.reads(), database.dao(), database.outbox()), outbox, sync, memory, clock,
            CategoryWrites(harness.writer(), MirrorStore(database)), TagWrites(harness.writer(), MirrorStore(database)), RateReads(harness.reader()), saved,
        )
    }

    private suspend fun EditorViewModel.opened(target: EditorTarget, session: String = "s${++sessions}"): EditorState {
        open(target, session)
        return withTimeout(5_000) { state.first { it != null && it.session == session }!! }
    }

    private suspend fun EditorViewModel.saved() = withTimeout(5_000) { state.first { it?.done == true || it?.errors?.isNotEmpty() == true }!! }

    private suspend fun rows() = harness.database.outbox().all()

    private fun body(row: OutboxRow) = ApiJson.parseToJsonElement(row.body).jsonObject

    /** A new transfer from [from] to [to] with what was typed; the To account is chosen in its own step, as on the screen. */
    private suspend fun newTransfer(from: Int, to: Int, amount: String = "50", received: String = "", typedRate: String = "", saved: androidx.lifecycle.SavedStateHandle = androidx.lifecycle.SavedStateHandle()): EditorViewModel {
        val vm = editor(saved)
        vm.opened(EditorTarget.New())
        vm.update { it.copy(mode = EntryMode.Transfer, accountId = id(from), amount = amount) }
        vm.update { it.copy(toAccountId = id(to)) }
        if (received.isNotEmpty() || typedRate.isNotEmpty()) vm.update { it.copy(received = received, rateTyped = typedRate) }
        return vm
    }

    private fun EditorViewModel.extras() = state.value!!.extras

    /** A new transfer from [from] to [to] with the amount typed; the To account is chosen in its own step, as on the screen. */
    private suspend fun newTransfer(from: Int, to: Int, amount: String = "100", received: String = ""): EditorViewModel {
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(mode = EntryMode.Transfer, accountId = id(from), amount = amount) }
        vm.update { it.copy(toAccountId = id(to)) }
        if (received.isNotEmpty()) vm.update { it.copy(received = received) }
        return vm
    }

    // What the accounts fill in.
    @Test
    fun theSendingAccountsUsualFeeFillsTheFeeAndItsCategoryAsSoonAsATransferIsChosen() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(mode = EntryMode.Transfer, accountId = id(1)) }
        val form = vm.state.value!!.form
        assertEquals("1.5%", form.feeText)
        assertEquals(id(10), form.feeCategoryId)
    }

    @Test
    fun aFixedUsualFeeFillsAsAnAmountAndChoosingAnotherSendingAccountRefillsIt() = runBlocking {
        val vm = newTransfer(6, 2)
        assertEquals("1.50", vm.state.value!!.form.feeText)
        assertEquals(id(12), vm.state.value!!.form.feeCategoryId)
        vm.update { it.copy(accountId = id(1)) }
        assertEquals("1.5%", vm.state.value!!.form.feeText)
        assertEquals(id(10), vm.state.value!!.form.feeCategoryId)
        vm.update { it.copy(accountId = id(2)) }
        assertEquals("", vm.state.value!!.form.feeText)
    }

    @Test
    fun aFeeTheOwnerTypedStaysWhenOtherThingsChange() = runBlocking {
        val vm = newTransfer(1, 2)
        vm.update { it.copy(feeText = "3") }
        vm.update { it.copy(amount = "250", note = "x", toAccountId = id(5)) }
        assertEquals("3", vm.state.value!!.form.feeText)
    }

    @Test
    fun theReceivingAccountsRateSwitchesTheBonusOnAndFillsWhatItComesToAndItsCategory() = runBlocking {
        val vm = newTransfer(2, 5, amount = "100")
        val form = vm.state.value!!.form
        assertTrue(form.bonusOn)
        assertEquals("2.50", form.bonusAmount)
        assertEquals(id(11), form.bonusCategoryId)
        vm.update { it.copy(amount = "200") }
        assertEquals("5.00", vm.state.value!!.form.bonusAmount)
    }

    @Test
    fun theBonusBetweenTwoCurrenciesComesFromWhatArrives() = runBlocking {
        val vm = newTransfer(1, 3, amount = "100", received = "89.15")
        assertEquals("8.92", vm.state.value!!.form.bonusAmount)
    }

    @Test
    fun anAccountWithNoRateLeavesTheBonusOff() = runBlocking {
        val vm = newTransfer(1, 2)
        assertFalse(vm.state.value!!.form.bonusOn)
        assertEquals("", vm.state.value!!.form.bonusAmount)
    }

    @Test
    fun aNewTransferHasTheExtrasAndAnExpenseOrAnEditHasNone() = runBlocking {
        val vm = newTransfer(1, 2)
        assertNotNull(vm.extras())
        vm.update { it.copy(mode = EntryMode.Expense) }
        assertNull(vm.extras())
        assertNull(editor().opened(EditorTarget.Transfer("t1")).extras)
    }

    @Test
    fun aMissingCategoryOpensTheFoldByItself() = runBlocking {
        val vm = newTransfer(2, 5)
        assertFalse(vm.state.value!!.form.extrasOpen)
        vm.update { it.copy(feeText = "2") }
        assertTrue(vm.state.value!!.form.extrasOpen)
    }

    @Test
    fun theFeeIsFiledUnderExpenseCategoriesAndTheBonusUnderIncomeOnes() = runBlocking {
        val state = newTransfer(1, 5).state.value!!
        assertEquals(listOf("Bank fees", "Other costs"), state.feeCategories.map { it.label })
        assertEquals(listOf("Bonus income"), state.bonusCategories.map { it.label })
    }

    // Saving.
    @Test
    fun theUsualFeeAndTheBonusAreSentWithTheTransferInOneCall() = runBlocking {
        val vm = newTransfer(1, 5, amount = "100")
        vm.save()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("transfer.create", row.type)
        assertEquals("""{"basisPoints":150,"categoryId":"${id(10)}"}""", body(row)["fee"].toString())
        assertEquals("""{"amount":{"amount":250,"currency":"USD"},"categoryId":"${id(11)}"}""", body(row)["bonus"].toString())
    }

    @Test
    fun aFixedFeeIsSentInTheSendingCurrencyAndABonusInTheReceivingOne() = runBlocking {
        val vm = newTransfer(6, 3, amount = "100", received = "89.15")
        vm.update { it.copy(bonusAmount = "9", bonusEdited = true) }
        vm.save()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("""{"amount":{"amount":150,"currency":"USD"},"categoryId":"${id(12)}"}""", body(row)["fee"].toString())
        assertEquals("""{"amount":{"amount":900,"currency":"EUR"},"categoryId":"${id(11)}"}""", body(row)["bonus"].toString())
        assertEquals("""{"amount":8915,"currency":"EUR"}""", body(row)["receivedAmount"].toString())
    }

    @Test
    fun aTransferWithNoFeeAndNoBonusSendsNeither() = runBlocking {
        val vm = newTransfer(2, 6, amount = "10")
        vm.save()
        assertTrue(vm.saved().done)
        assertNull(body(rows().single())["fee"])
        assertNull(body(rows().single())["bonus"])
    }

    @Test
    fun aBonusSwitchedOffOrAFeeClearedIsNotSent() = runBlocking {
        val vm = newTransfer(1, 5)
        vm.update { it.copy(bonusOn = false, feeText = "") }
        vm.save()
        assertTrue(vm.saved().done)
        assertNull(body(rows().single())["fee"])
        assertNull(body(rows().single())["bonus"])
    }

    @Test
    fun aFeeThatIsNotAnAmountOrAPercentageStopsTheSave() = runBlocking {
        val vm = newTransfer(2, 6)
        vm.update { it.copy(feeText = "abc", feeCategoryId = id(10)) }
        vm.save()
        assertEquals(setOf(FormError.FeeInvalid), vm.saved().errors)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aFeeWithNoCategoryStopsTheSaveAndOpensTheFold() = runBlocking {
        val vm = newTransfer(2, 6)
        vm.update { it.copy(feeText = "2%", extrasOpen = false) }
        vm.save()
        assertEquals(setOf(FormError.FeeCategoryMissing), vm.saved().errors)
        assertTrue(vm.state.value!!.form.extrasOpen)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aPercentageThatComesToNothingStopsTheSave() = runBlocking {
        val vm = newTransfer(2, 6, amount = "0.10")
        vm.update { it.copy(feeText = "1%", feeCategoryId = id(10)) }
        vm.save()
        assertEquals(setOf(FormError.FeeTooSmall), vm.saved().errors)
    }

    @Test
    fun aBonusSwitchedOnWithNoAmountOrCategoryStopsTheSave() = runBlocking {
        val vm = newTransfer(2, 6)
        vm.update { it.copy(bonusOn = true) }
        vm.save()
        assertEquals(setOf(FormError.BonusInvalid, FormError.BonusCategoryMissing), vm.saved().errors)
        assertTrue(vm.state.value!!.form.extrasOpen)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun theOtherProblemsOfATransferAreSaidAlongsideTheFeeProblems() = runBlocking {
        val vm = newTransfer(2, 6, amount = "")
        vm.update { it.copy(feeText = "abc") }
        vm.save()
        assertEquals(setOf(FormError.AmountMissing, FormError.FeeInvalid), vm.saved().errors)
    }

    @Test
    fun aFeeTypedAndThenAnExpenseSavedSendsNoFee() = runBlocking {
        val vm = newTransfer(1, 2)
        vm.update { it.copy(mode = EntryMode.Expense) }
        vm.update { it.copy(amount = "5", categoryId = id(10)) }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("transaction.create", rows().single().type)
        assertNull(body(rows().single())["fee"])
    }

    // What waits to be sent.
    @Test
    fun anUnsentTransfersFeeAndBonusAreInTheLedgerViewSoTheBalancesAreRight() = runBlocking {
        val vm = newTransfer(1, 5, amount = "100")
        vm.save()
        assertTrue(vm.saved().done)
        val view = LedgerView(harness.database.reads(), harness.database.dao(), harness.database.outbox())
        val shown = view.current(Ledger, transferIds = listOf(rows().single().entityId))
        val fee = shown.values.filterNotNull().single { it.kind == "expense" }
        val bonus = shown.values.filterNotNull().single { it.kind == "income" }
        assertEquals(Pair(id(1), -150L), fee.accountId to fee.amount)
        assertEquals(Pair(id(5), 250L), bonus.accountId to bonus.amount)
    }

    @Test
    fun editingATransferNotYetSentKeepsItsFeeAndBonusThoughTheFormHidesThem() = runBlocking {
        val vm = newTransfer(1, 5, amount = "100")
        vm.save()
        assertTrue(vm.saved().done)
        val transferId = rows().single().entityId
        val edit = editor()
        val state = edit.opened(EditorTarget.Transfer(transferId))
        assertNull(state.extras)
        edit.update { it.copy(note = "moved") }
        edit.save()
        assertTrue(edit.saved().done)
        val row = rows().single()
        assertEquals("create", row.action)
        assertEquals("moved", body(row)["note"]!!.jsonPrimitive.content)
        assertEquals("""{"basisPoints":150,"categoryId":"${id(10)}"}""", body(row)["fee"].toString())
        assertEquals("""{"amount":{"amount":250,"currency":"USD"},"categoryId":"${id(11)}"}""", body(row)["bonus"].toString())
    }

    // A change the server refused comes back with them.
    @Test
    fun aRejectedNewTransferComesBackWithItsFeeAndBonusToBeCorrected() = runBlocking {
        val vm = newTransfer(1, 5, amount = "100")
        vm.update { it.copy(feeText = "2.50", feeCategoryId = id(12), bonusAmount = "4", bonusEdited = true) }
        vm.save()
        assertTrue(vm.saved().done)
        val batch = outbox.takeBatch(Ledger)
        outbox.settle(Ledger, batch, listOf(rejected(batch.single().id)))
        val fixing = editor()
        val state = fixing.opened(EditorTarget.Fix(batch.single().id))
        assertTrue(state.isNew)
        assertNotNull(state.extras)
        assertEquals(listOf("2.50", id(12)), listOf(state.form.feeText, state.form.feeCategoryId))
        assertTrue(state.form.bonusOn)
        assertEquals(listOf("4.00", id(11)), listOf(state.form.bonusAmount, state.form.bonusCategoryId))
        fixing.update { it.copy(note = "fixed") }
        fixing.save()
        assertTrue(fixing.saved().done)
        val row = rows().single()
        assertEquals("""{"amount":{"amount":250,"currency":"USD"},"categoryId":"${id(12)}"}""", body(row)["fee"].toString())
        assertEquals("""{"amount":{"amount":400,"currency":"USD"},"categoryId":"${id(11)}"}""", body(row)["bonus"].toString())
    }

    @Test
    fun aRejectedPercentageFeeComesBackAsAPercentage() = runBlocking {
        val values = TransferValues(id(2), id(6), 10_000, "USD", Today, null, null, fee = FeeValues(null, 150, "USD", id(10)))
        val created = outbox.createTransfer(Ledger, transferBody(values))
        outbox.settle(Ledger, outbox.takeBatch(Ledger), listOf(rejected(created)))
        val state = editor().opened(EditorTarget.Fix(created))
        assertEquals("1.5%", state.form.feeText)
        assertEquals(id(10), state.form.feeCategoryId)
    }

    @Test
    fun aRejectedTransferThatHadNoFeeComesBackWithNoneFilledIn() = runBlocking {
        val values = TransferValues(id(1), id(2), 10_000, "USD", Today, null, null)
        val created = outbox.createTransfer(Ledger, transferBody(values))
        outbox.settle(Ledger, outbox.takeBatch(Ledger), listOf(rejected(created)))
        val state = editor().opened(EditorTarget.Fix(created))
        // Account 1's usual fee is not put back: the transfer was sent without one.
        assertEquals("", state.form.feeText)
        assertFalse(state.form.bonusOn)
    }

    // What survives Android ending the app.
    @Test
    fun theFeeAndBonusTypedSurviveTheAppBeingEnded() = runBlocking {
        val saved = androidx.lifecycle.SavedStateHandle()
        val first = editor(saved)
        first.opened(EditorTarget.New(), session = "keep")
        first.update { it.copy(mode = EntryMode.Transfer, accountId = id(1), amount = "100") }
        first.update { it.copy(toAccountId = id(5)) }
        first.update { it.copy(feeText = "4", bonusAmount = "7", bonusEdited = true) }
        val second = editor(saved)
        val state = second.opened(EditorTarget.New(), session = "keep")
        assertEquals(listOf("4", "7"), listOf(state.form.feeText, state.form.bonusAmount))
        assertNotNull(state.extras)
    }
}
