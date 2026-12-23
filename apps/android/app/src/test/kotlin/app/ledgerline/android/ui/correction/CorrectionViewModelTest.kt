package app.ledgerline.android.ui.correction

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.ledgerline.android.mirror.MirrorDatabase
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.SyncEngine
import app.ledgerline.android.mirror.SyncLock
import app.ledgerline.android.mirror.account
import app.ledgerline.android.mirror.changes
import app.ledgerline.android.mirror.entry
import app.ledgerline.android.mirror.id
import app.ledgerline.android.mirror.page
import app.ledgerline.android.mirror.toRows
import app.ledgerline.android.outbox.FakeServer
import app.ledgerline.android.outbox.FakeWallClock
import app.ledgerline.android.outbox.OutboxRow
import app.ledgerline.android.outbox.OutboxStore
import app.ledgerline.android.outbox.PushEngine
import app.ledgerline.android.outbox.memoryDatabase
import app.ledgerline.android.outbox.outboxFor
import app.ledgerline.android.outbox.rejected
import app.ledgerline.android.overlay.LedgerView
import app.ledgerline.android.session.ClientsProvider
import app.ledgerline.android.session.SessionManager
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.HoldableSource
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.FakeTokenProtector
import app.ledgerline.android.ui.editor.AmountIssue
import app.ledgerline.android.ui.editor.EntryValues
import app.ledgerline.android.ui.editor.entryCreateBody
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.concurrent.Executors

/** The correction screens against the real Room mirror and outbox (ADR 0059). The session is signed out here, so nothing is sent. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class CorrectionViewModelTest {
    private lateinit var database: MirrorDatabase
    private lateinit var outbox: OutboxStore
    private lateinit var sync: SyncCoordinator
    private val ledger = "ledger-a"
    private val clock = FakeWallClock(Instant.parse("2026-10-22T15:00:00Z"))
    private val handle = SavedStateHandle()

    /**
     * Main is one thread, as on the phone, and each test runs on it ([onMain]), so what a test calls and what the view model
     * does never overlap. With an unconfined Main the view model went on wherever Room answered, and its draft could be
     * written after `leave()` or a finished save.
     */
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    private fun onMain(test: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Main, test)

    @Before
    fun open() = runBlocking {
        Dispatchers.setMain(main)
        database = memoryDatabase()
        outbox = outboxFor(database, clock)
        val session = SessionManager(FakeTokenProtector(), FakeClock())
        val lock = SyncLock()
        val engine = SyncEngine(HoldableSource { page() }, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(ledger)
        sync = SyncCoordinator(session, SyncRunner(engine, PushEngine(FakeServer(), outbox, lock), FakeLookup(), choice, session), engine, FakeScheduler(), choice, FakeClock())
        MirrorStore(database).replaceAll(
            ledger,
            changes(
                accounts = listOf(
                    // 100.00 to start, a 10.00 expense and a pending 2.50 one that is not in the balance: 90.00
                    account(1, name = "Checking", openingAmount = 10_000),
                    // owes 50.00 to start, a correction of +10.00 and one of -3.00: owes 43.00
                    account(2, name = "Card", openingAmount = -5_000).copy(type = "card"),
                    account(3, name = "Yen", currency = "JPY", openingAmount = 0),
                    account(4, name = "Client", contactId = id(99)),
                    account(5, name = "Old", archived = true),
                ),
                transactions = listOf(
                    entry(10, accountN = 1, amount = -1_000, payee = "Grocer"),
                    entry(11, accountN = 1, amount = -250, payee = "Later").copy(status = "pending"),
                    entry(20, accountN = 2, amount = 1_000, kind = "adjustment", payee = null).copy(note = "found"),
                    entry(21, accountN = 2, amount = -300, kind = "adjustment", payee = null),
                ),
            ).toRows(ledger),
            "c",
            Stamp,
        )
    }

    @After
    fun close() {
        // The screen's own jobs follow the balance for as long as the view model lives; end them before the database and Main go.
        runBlocking { made.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        database.close()
        Dispatchers.resetMain()
        main.close()
    }

    private val made = mutableListOf<CorrectionViewModel>()

    private fun vm(saved: SavedStateHandle = SavedStateHandle()) =
        CorrectionViewModel(database.reads(), database.dao(), LedgerView(database.reads(), database.dao(), database.outbox()), outbox, sync, clock, saved).also { made += it }

    private var sessions = 0

    private suspend fun CorrectionViewModel.opened(target: CorrectionTarget, session: String = "s${++sessions}"): CorrectionState {
        open(target, session)
        return withTimeout(5_000) { state.first { it != null && it.session == session }!! }
    }

    private suspend fun CorrectionViewModel.finished() = withTimeout(5_000) { state.first { it?.done == true || it?.failed == true }!! }

    private suspend fun rows() = database.outbox().all()

    private suspend fun balanceOf(n: Int) = LedgerView(database.reads(), database.dao(), database.outbox()).accounts(ledger).first().single { it.id == id(n) }.balance

    // ---- the targets ----

    @Test
    fun theTargetsSurviveBeingEncodedAndDecoded() {
        for (target in listOf(CorrectionTarget.UpdateBalance("a-1"), CorrectionTarget.Change("e-1:x"), CorrectionTarget.Fix("o-1"))) {
            assertEquals(target, CorrectionTarget.decode(target.encode()))
        }
    }

    // ---- Update balance: opening ----

    @Test
    fun updateBalanceOpensWithWhatLedgerlineHoldsAndTodayAsTheDate() = onMain {
        val state = vm().opened(CorrectionTarget.UpdateBalance(id(1)))
        assertEquals(CorrectionMode.UpdateBalance, state.mode)
        assertEquals("Checking", state.accountName)
        assertEquals(9_000L, state.balance)
        assertEquals(CorrectionForm("USD", "", false, "2026-10-22", ""), state.form)
        assertNull(state.refusal)
        assertFalse(state.canDelete)
        assertFalse(state.liability)
    }

    @Test
    fun aBalanceThatIsOwedStartsOnTheOwedSideAndACardIsALiability() = onMain {
        val state = vm().opened(CorrectionTarget.UpdateBalance(id(2)))
        assertEquals(-4_300L, state.balance)
        assertTrue(state.form.negative)
        assertTrue(state.liability)
    }

    @Test
    fun theBalanceIsTheClearedOneWithTheChangesNotYetSentLaidOverIt() = onMain {
        outbox.createEntry(ledger, entryCreateBody(EntryValues("expense", id(1), null, "2026-10-22", -500, "USD", "Cafe", null, emptyList())))
        outbox.createEntry(ledger, entryCreateBody(EntryValues("expense", id(1), null, "2026-10-22", -700, "USD", "Later", null, emptyList(), status = "pending")))
        assertEquals(8_500L, vm().opened(CorrectionTarget.UpdateBalance(id(1))).balance)
    }

    @Test
    fun theBalanceFollowsWhatArrivesWhileTheScreenIsOpen() = onMain {
        val vm = vm()
        assertEquals(9_000L, vm.opened(CorrectionTarget.UpdateBalance(id(1))).balance)
        outbox.createEntry(ledger, entryCreateBody(EntryValues("expense", id(1), null, "2026-10-22", -500, "USD", "Cafe", null, emptyList())))
        assertEquals(8_500L, withTimeout(5_000) { vm.state.first { it?.balance == 8_500L }!! }.balance)
    }

    @Test
    fun anAccountThatIsArchivedAClientsOrMissingIsRefused() = onMain {
        assertEquals(Refusal.Archived, vm().opened(CorrectionTarget.UpdateBalance(id(5))).refusal)
        assertEquals(Refusal.Client, vm().opened(CorrectionTarget.UpdateBalance(id(4))).refusal)
        assertEquals(Refusal.Gone, vm().opened(CorrectionTarget.UpdateBalance("nope")).refusal)
    }

    @Test
    fun aRefusedAccountTakesNothing() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.UpdateBalance(id(5)))
        vm.update { it.copy(amount = "100") }
        vm.save()
        assertEquals("", vm.state.value!!.form.amount)
        assertTrue(rows().isEmpty())
        assertFalse(vm.state.value!!.done)
    }

    // ---- Update balance: the difference and saving ----

    @Test
    fun theDifferenceFollowsWhatIsTypedAndSaveWaitsForARealOne() = onMain {
        val vm = vm()
        assertFalse(vm.opened(CorrectionTarget.UpdateBalance(id(1))).canSave)
        vm.update { it.copy(amount = "100.00") }
        assertEquals(1_000L, vm.state.value!!.difference)
        assertTrue(vm.state.value!!.canSave)
        vm.update { it.copy(amount = "90.00") }
        assertEquals(0L, vm.state.value!!.difference)
        assertFalse(vm.state.value!!.canSave)
        vm.update { it.copy(amount = "80", negative = true) }
        assertEquals(-17_000L, vm.state.value!!.difference)
    }

    @Test
    fun savingQueuesOneCorrectionOfTheDifferenceAndTheBalanceMovesAtOnce() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.UpdateBalance(id(1)))
        vm.update { it.copy(amount = "100.00", note = "found a receipt") }
        vm.save()
        assertTrue(vm.finished().done)
        val row = rows().single()
        assertEquals("transaction.create", row.type)
        assertEquals(
            """{"accountId":"${id(1)}","categoryId":null,"kind":"adjustment","date":"2026-10-22","amount":{"amount":1000,"currency":"USD"},"note":"found a receipt"}""",
            row.body,
        )
        assertEquals(10_000L, balanceOf(1))
        assertFalse(vm.state.value!!.failed)
    }

    @Test
    fun aRealBalanceOfZeroIsASaveAndAnOverdrawnOneIsNegative() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.UpdateBalance(id(1)))
        vm.update { it.copy(amount = "0") }
        vm.save()
        vm.finished()
        assertTrue(rows().single().body.contains(""""amount":{"amount":-9000,"currency":"USD"}"""))
        assertEquals(0L, balanceOf(1))
    }

    @Test
    fun aCardOwedLessThanHeldIsTypedAsOwed() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.UpdateBalance(id(2)))
        // really owes 20.00: the form already points at Money owed
        vm.update { it.copy(amount = "20.00") }
        vm.save()
        vm.finished()
        assertTrue(rows().single().body.contains(""""amount":{"amount":2300,"currency":"USD"}"""))
        assertEquals(-2_000L, balanceOf(2))
    }

    @Test
    fun theCorrectionIsInTheAccountsOwnCurrency() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.UpdateBalance(id(3)))
        vm.update { it.copy(amount = "500") }
        vm.save()
        vm.finished()
        assertTrue(rows().single().body.contains(""""amount":{"amount":500,"currency":"JPY"}"""))
    }

    @Test
    fun aBalanceThatAlreadyMatchesSendsNothing() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.UpdateBalance(id(1)))
        vm.update { it.copy(amount = "90.00") }
        vm.save()
        assertTrue(rows().isEmpty())
        assertFalse(vm.state.value!!.done)
        assertFalse(vm.state.value!!.showProblems)
    }

    @Test
    fun typingTakesTheProblemsAwayAgain() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.UpdateBalance(id(1)))
        vm.save()
        assertTrue(vm.state.value!!.showProblems)
        vm.update { it.copy(amount = "1") }
        assertFalse(vm.state.value!!.showProblems)
    }

    @Test
    fun aWriteThatCannotBeQueuedIsAFailureAndNotADoneSave() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.Change(id(20)))
        // the entry is gone from the phone meanwhile, so no change to it can be queued
        MirrorStore(database).replaceAll(ledger, changes(accounts = listOf(account(2, name = "Card"))).toRows(ledger), "c2", Stamp)
        vm.update { it.copy(amount = "5") }
        vm.save()
        val failed = vm.finished()
        assertTrue(failed.failed)
        assertFalse(failed.done)
        assertFalse(failed.saving)
        assertTrue(rows().isEmpty())
        vm.delete()
        assertTrue(vm.finished().failed)
        assertFalse(vm.state.value!!.done)
    }

    @Test
    fun nothingTypedOrAnAmountThatIsNotOneSendsNothingAndSaysSo() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.UpdateBalance(id(1)))
        vm.save()
        assertTrue(vm.state.value!!.showProblems)
        assertTrue(rows().isEmpty())
        vm.update { it.copy(amount = "1.234") }
        vm.save()
        assertEquals(AmountIssue.TooPrecise, vm.state.value!!.form.issue(zeroAllowed = true))
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aSecondTapAfterTheSaveMakesNoSecondCorrection() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.UpdateBalance(id(1)))
        vm.update { it.copy(amount = "100.00") }
        vm.save()
        vm.save()
        vm.finished()
        assertEquals(1, rows().size)
    }

    @Test
    fun aSecondCorrectionOfflineIsWorkedOutAgainstTheFirst() = onMain {
        val first = vm()
        first.opened(CorrectionTarget.UpdateBalance(id(1)))
        first.update { it.copy(amount = "100.00") }
        first.save()
        first.finished()
        val second = vm()
        assertEquals(10_000L, second.opened(CorrectionTarget.UpdateBalance(id(1))).balance)
        second.update { it.copy(amount = "100.00") }
        assertFalse(second.state.value!!.canSave)
    }

    // ---- changing a saved correction ----

    @Test
    fun aSavedCorrectionOpensWithItsDirectionAmountDateAndNote() = onMain {
        val state = vm().opened(CorrectionTarget.Change(id(20)))
        assertEquals(CorrectionMode.Change, state.mode)
        assertEquals("Card", state.accountName)
        assertEquals(CorrectionForm("USD", "10.00", false, "2026-10-20", "found"), state.form)
        assertTrue(state.canDelete)
        assertNull(state.balance)
        assertNull(state.refusal)
        assertTrue(vm().opened(CorrectionTarget.Change(id(21))).form.negative)
    }

    @Test
    fun anEditSendsOnlyWhatChanged() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.Change(id(20)))
        vm.update { it.copy(amount = "5") }
        assertTrue(vm.state.value!!.canSave)
        vm.save()
        assertTrue(vm.finished().done)
        val row = rows().single()
        assertEquals("transaction.update", row.type)
        assertEquals(id(20), row.entityId)
        assertEquals("""{"amount":{"amount":500,"currency":"USD"}}""", row.body)
    }

    @Test
    fun anEditThatChangesNothingSendsNothingAndCloses() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.Change(id(20)))
        assertFalse(vm.state.value!!.canSave)
        vm.save()
        assertTrue(vm.finished().done)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aCorrectionIsNeverZero() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.Change(id(20)))
        vm.update { it.copy(amount = "0") }
        assertFalse(vm.state.value!!.canSave)
        vm.save()
        assertTrue(vm.state.value!!.showProblems)
        assertEquals(AmountIssue.Zero, vm.state.value!!.form.issue(zeroAllowed = false))
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aCorrectionNotSentYetIsChangedInPlace() = onMain {
        val first = vm()
        first.opened(CorrectionTarget.UpdateBalance(id(1)))
        first.update { it.copy(amount = "100.00") }
        first.save()
        first.finished()
        val made = rows().single().entityId
        val vm = vm()
        assertEquals("10.00", vm.opened(CorrectionTarget.Change(made)).form.amount)
        vm.update { it.copy(amount = "3") }
        vm.save()
        vm.finished()
        val row = rows().single()
        assertEquals("transaction.create", row.type)
        assertTrue(row.body.contains(""""amount":{"amount":300,"currency":"USD"}"""))
        assertEquals(9_300L, balanceOf(1))
    }

    @Test
    fun deletingQueuesTheDeleteAndDeletingOneNotSentYetRemovesIt() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.Change(id(20)))
        vm.delete()
        assertTrue(vm.finished().done)
        val row = rows().single()
        assertEquals("transaction.delete", row.type)
        assertEquals(id(20), row.entityId)
        assertEquals(-5_300L, balanceOf(2))

        val first = vm()
        first.opened(CorrectionTarget.UpdateBalance(id(1)))
        first.update { it.copy(amount = "100.00") }
        first.save()
        first.finished()
        val made = rows().single { it.type == "transaction.create" }.entityId
        val again = vm()
        again.opened(CorrectionTarget.Change(made))
        again.delete()
        again.finished()
        assertTrue(rows().none { it.type == "transaction.create" })
    }

    @Test
    fun onlySavedCorrectionsOpenForChange() = onMain {
        assertEquals(Refusal.Gone, vm().opened(CorrectionTarget.Change(id(10))).refusal)
        assertEquals(Refusal.Gone, vm().opened(CorrectionTarget.Change("nope")).refusal)
    }

    @Test
    fun aGoneCorrectionCannotBeSavedOrDeleted() = onMain {
        val vm = vm()
        vm.opened(CorrectionTarget.Change(id(10)))
        vm.update { it.copy(amount = "1") }
        vm.save()
        vm.delete()
        assertTrue(rows().isEmpty())
    }

    // ---- a rejected correction ----

    @Test
    fun aRejectedNewCorrectionComesBackAsItsDifferenceAndIsSentAgainAsANewChange() = onMain {
        val first = vm()
        first.opened(CorrectionTarget.UpdateBalance(id(1)))
        first.update { it.copy(amount = "100.00") }
        first.save()
        first.finished()
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(rejected(batch.single().id)))
        val vm = vm()
        val state = vm.opened(CorrectionTarget.Fix(batch.single().id))
        assertEquals(CorrectionMode.Change, state.mode)
        assertEquals(CorrectionForm("USD", "10.00", false, "2026-10-22", ""), state.form)
        assertFalse(state.canDelete)
        vm.update { it.copy(amount = "4") }
        vm.save()
        vm.finished()
        val row = rows().single()
        assertEquals(OutboxRow.Pending, row.state)
        assertTrue(row.id != batch.single().id)
        assertEquals("transaction.create", row.type)
        assertTrue(row.body.contains(""""amount":{"amount":400,"currency":"USD"}"""))
    }

    @Test
    fun aRejectedEditIsSentAgainAgainstTheCurrentCorrection() = onMain {
        outbox.updateEntry(ledger, id(20), buildJsonObject { put("note", "Bad") })
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(rejected(batch.single().id)))
        val vm = vm()
        assertEquals("Bad", vm.opened(CorrectionTarget.Fix(batch.single().id)).form.note)
        vm.update { it.copy(note = "Good") }
        vm.save()
        vm.finished()
        val row = rows().single()
        assertEquals("transaction.update", row.type)
        assertEquals("""{"note":"Good"}""", row.body)
    }

    private suspend fun rejectedUpdateOf20(): String {
        outbox.updateEntry(ledger, id(20), buildJsonObject { put("note", "Bad") })
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(rejected(batch.single().id)))
        return batch.single().id
    }

    @Test
    fun onlyARejectedChangeCanBeFixed() = onMain {
        // a change still waiting to be sent
        val waiting = vm().also { it.opened(CorrectionTarget.UpdateBalance(id(1))); it.update { f -> f.copy(amount = "100") }; it.save(); it.finished() }
        assertEquals(Refusal.Gone, vm().opened(CorrectionTarget.Fix(rows().single().id)).refusal)
        waiting.leave()
        // one the server answered as changed elsewhere
        outbox.updateEntry(ledger, id(20), buildJsonObject { put("note", "Mine") })
        val batch = outbox.takeBatch(ledger).filter { it.entityId == id(20) }
        outbox.settle(ledger, batch, listOf(app.ledgerline.android.outbox.superseded(batch.single().id, listOf(entry(20, accountN = 2, amount = 1_000, kind = "adjustment", payee = null)))))
        assertEquals(Refusal.Gone, vm().opened(CorrectionTarget.Fix(batch.single().id)).refusal)
    }

    @Test
    fun aRejectedDeleteIsNotFixedHere() = onMain {
        outbox.deleteEntry(ledger, id(20))
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(rejected(batch.single().id)))
        assertEquals(Refusal.Gone, vm().opened(CorrectionTarget.Fix(batch.single().id)).refusal)
    }

    @Test
    fun aRejectedEditHasNoDeleteAndDeleteDoesNothingThere() = onMain {
        val rejectedId = rejectedUpdateOf20()
        val vm = vm()
        assertFalse(vm.opened(CorrectionTarget.Fix(rejectedId)).canDelete)
        vm.delete()
        assertFalse(vm.state.value!!.saving)
        assertFalse(vm.state.value!!.done)
        assertEquals(listOf(rejectedId), rows().map { it.id })
    }

    @Test
    fun aRejectedNewCorrectionWithNoAmountIsNotSentAndStaysWhereItWas() = onMain {
        val first = vm()
        first.opened(CorrectionTarget.UpdateBalance(id(1)))
        first.update { it.copy(amount = "100.00") }
        first.save()
        first.finished()
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(rejected(batch.single().id)))
        val vm = vm()
        vm.opened(CorrectionTarget.Fix(batch.single().id))
        vm.update { it.copy(amount = "") }
        vm.save()
        assertTrue(vm.state.value!!.showProblems)
        assertFalse(vm.state.value!!.saving)
        assertEquals(listOf(OutboxRow.Rejected), rows().map { it.state })
    }

    @Test
    fun aRejectedChangeThatIsNotACorrectionIsNotOpenedHere() = onMain {
        outbox.updateEntry(ledger, id(10), buildJsonObject { put("payee", "Bad") })
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(rejected(batch.single().id)))
        assertEquals(Refusal.Gone, vm().opened(CorrectionTarget.Fix(batch.single().id)).refusal)
    }

    // ---- what was typed survives Android ending the app ----

    @Test
    fun whatWasTypedComesBackForTheSameOpeningOnly() = onMain {
        val first = vm(handle)
        first.opened(CorrectionTarget.UpdateBalance(id(1)), "same")
        first.update { it.copy(amount = "123.45", note = "typed", negative = true) }
        val restored = vm(handle).opened(CorrectionTarget.UpdateBalance(id(1)), "same")
        assertEquals("123.45", restored.form.amount)
        assertEquals("typed", restored.form.note)
        assertTrue(restored.form.negative)
        assertEquals("", vm(handle).opened(CorrectionTarget.UpdateBalance(id(1)), "another").form.amount)
    }

    @Test
    fun leavingOrFinishingForgetsIt() = onMain {
        val first = vm(handle)
        first.opened(CorrectionTarget.UpdateBalance(id(1)), "s")
        first.update { it.copy(amount = "123.45") }
        first.leave()
        assertEquals("", vm(handle).opened(CorrectionTarget.UpdateBalance(id(1)), "s").form.amount)

        // Its own saved state: the first screen still follows the balance, and would write over what the save left behind.
        val saved = SavedStateHandle()
        val second = vm(saved)
        second.opened(CorrectionTarget.UpdateBalance(id(1)), "t")
        second.update { it.copy(amount = "100.00") }
        second.save()
        second.finished()
        assertEquals("", vm(saved).opened(CorrectionTarget.UpdateBalance(id(1)), "t").form.amount)
    }

    @Test
    fun aRefusedAccountKeepsNoDraft() = onMain {
        val first = vm(handle)
        first.opened(CorrectionTarget.UpdateBalance(id(5)), "s")
        first.update { it.copy(amount = "5") }
        assertNull(handle.get<String>("correction"))
        assertEquals("", vm(handle).opened(CorrectionTarget.UpdateBalance(id(5)), "s").form.amount)
    }

    private fun kept(session: String, ledgerId: String) = SavedStateHandle().also {
        it["correction"] = kotlinx.serialization.json.Json.encodeToString(CorrectionDraft.serializer(), CorrectionDraft(session, ledgerId, CorrectionForm("USD", "77", false, "2026-10-22", "kept")))
    }

    @Test
    fun aDraftOfAnotherLedgerIsNeverShown() = onMain {
        assertEquals("", vm(kept("s", "ledger-b")).opened(CorrectionTarget.UpdateBalance(id(1)), "s").form.amount)
        assertEquals("77", vm(kept("s", ledger)).opened(CorrectionTarget.UpdateBalance(id(1)), "s").form.amount)
    }

    @Test
    fun aDraftIsNotLaidOverAnAccountThatCannotTakeACorrection() = onMain {
        val state = vm(kept("s", ledger)).opened(CorrectionTarget.UpdateBalance(id(5)), "s")
        assertEquals(Refusal.Archived, state.refusal)
        assertEquals("", state.form.amount)
    }
}
