package app.ledgerline.android.ui.editor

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
import app.ledgerline.android.mirror.syncSplit
import app.ledgerline.android.mirror.tag
import app.ledgerline.android.mirror.tagLink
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
import app.ledgerline.android.session.SessionManager
import app.ledgerline.android.sync.FakeLedgerChoice
import app.ledgerline.android.sync.FakeLookup
import app.ledgerline.android.sync.FakeScheduler
import app.ledgerline.android.sync.HoldableSource
import app.ledgerline.android.sync.SyncCoordinator
import app.ledgerline.android.sync.SyncRunner
import app.ledgerline.android.testing.FakeClock
import app.ledgerline.android.testing.FakeTokenProtector
import app.ledgerline.api.ApiJson
import app.ledgerline.api.SyncCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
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

class FakeFormMemory(var lastAccount: String? = null, val categories: MutableMap<String, String?> = mutableMapOf()) : FormMemory {
    override fun account() = lastAccount

    override fun category(kind: String) = categories[kind]

    override fun remember(accountId: String, kind: String, categoryId: String?) {
        lastAccount = accountId
        if (kind != "transfer") categories[kind] = categoryId
    }
}

/** The editor against the real Room mirror and outbox. The session is signed out here, so nothing is sent. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EditorViewModelTest {
    private lateinit var database: MirrorDatabase
    private lateinit var outbox: OutboxStore
    private lateinit var sync: SyncCoordinator
    private lateinit var writes: app.ledgerline.android.online.CategoryWrites
    private lateinit var tagWrites: app.ledgerline.android.online.TagWrites
    private lateinit var rates: app.ledgerline.android.online.RateReads
    private val memory = FakeFormMemory()
    private val ledger = "ledger-a"
    private val clock = FakeWallClock(Instant.parse("2026-10-22T15:00:00Z"))

    private fun category(n: Int, name: String, kind: String = "expense", parent: Int? = null) =
        SyncCategory(id(n), Stamp, Stamp, null, 1, parent?.let { id(it) }, name, kind, null, null, 0, null)

    @Before
    fun open() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        database = memoryDatabase()
        outbox = outboxFor(database, clock)
        val session = SessionManager(FakeTokenProtector(), FakeClock())
        rates = app.ledgerline.android.online.RateReads(app.ledgerline.android.online.OnlineReader(app.ledgerline.android.testing.FakeServerAddressStore(null), app.ledgerline.android.session.ClientsProvider(session), session))
        writes = app.ledgerline.android.online.CategoryWrites(
            app.ledgerline.android.online.OnlineWriter(app.ledgerline.android.testing.FakeServerAddressStore(null), app.ledgerline.android.session.ClientsProvider(session), session),
            MirrorStore(database),
        )
        tagWrites = app.ledgerline.android.online.TagWrites(
            app.ledgerline.android.online.OnlineWriter(app.ledgerline.android.testing.FakeServerAddressStore(null), app.ledgerline.android.session.ClientsProvider(session), session),
            MirrorStore(database),
        )
        val lock = SyncLock()
        val engine = SyncEngine(HoldableSource { page() }, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(ledger)
        sync = SyncCoordinator(session, SyncRunner(engine, PushEngine(FakeServer(), outbox, lock), FakeLookup(), choice, session), engine, FakeScheduler(), choice, FakeClock())
        MirrorStore(database).replaceAll(
            ledger,
            changes(
                accounts = listOf(
                    account(1, name = "Checking"),
                    account(2, name = "Cash"),
                    account(3, name = "Yen").copy(currency = "JPY", openingBalance = app.ledgerline.api.Money(0, "JPY")),
                    account(4, name = "Client").copy(contactId = id(99)),
                    account(5, name = "Old").copy(archivedAt = Stamp),
                ),
                tags = listOf(tag(30, name = "work"), tag(31, name = "trip")),
                transactions = listOf(
                    entry(10, accountN = 1, amount = -1_000, payee = "Grocer").copy(categoryId = id(20), time = "18:20"),
                    entry(11, accountN = 1, amount = -3_000, payee = "Split").copy(isSplit = true),
                    entry(12, accountN = 1, amount = -100, payee = "Fee").copy(feeTransferId = "t2"),
                    entry(14, accountN = 1, amount = 500, kind = "adjustment", payee = null),
                    entry(13, accountN = 1, amount = -250, payee = "Pending shop").copy(categoryId = id(20), status = "pending"),
                    entry(40, accountN = 1, amount = -500, kind = "transfer", payee = null).copy(transferId = "t1", time = "08:30"),
                    entry(41, accountN = 2, amount = 500, kind = "transfer", payee = null).copy(transferId = "t1", time = "08:30"),
                    entry(42, accountN = 1, amount = -700, kind = "transfer", payee = null).copy(transferId = "t2"),
                    entry(43, accountN = 2, amount = 700, kind = "transfer", payee = null).copy(transferId = "t2"),
                    entry(46, accountN = 1, amount = -300, kind = "transfer", payee = null).copy(transferId = "t3"),
                    entry(47, accountN = 2, amount = 300, kind = "transfer", payee = null).copy(transferId = "t3"),
                    // t8 goes to a client's balance account; t9 and t10 have a leg that belongs to a payment.
                    entry(70, accountN = 1, amount = -300, kind = "transfer", payee = null).copy(transferId = "t8"),
                    entry(71, accountN = 4, amount = 300, kind = "transfer", payee = null).copy(transferId = "t8"),
                    entry(72, accountN = 1, amount = -300, kind = "transfer", payee = null).copy(transferId = "t9", receivablePaymentId = "p1"),
                    entry(73, accountN = 2, amount = 300, kind = "transfer", payee = null).copy(transferId = "t9"),
                    entry(74, accountN = 1, amount = -300, kind = "transfer", payee = null).copy(transferId = "t10"),
                    entry(75, accountN = 2, amount = 300, kind = "transfer", payee = null).copy(transferId = "t10", receivablePaymentId = "p1"),
                    entry(60, accountN = 1, amount = -2_000, kind = "transfer", payee = null).copy(transferId = "t6"),
                    entry(61, accountN = 2, amount = 2_000, kind = "transfer", payee = null).copy(transferId = "t6"),
                    entry(62, accountN = 2, amount = 100, kind = "income", payee = "Bonus").copy(relatedTransferId = "t6"),
                    entry(48, accountN = 1, amount = -1_000, kind = "transfer", payee = null).copy(transferId = "t5"),
                    entry(49, accountN = 3, amount = 150_000, kind = "transfer", payee = null)
                        .copy(transferId = "t5", amount = app.ledgerline.api.Money(150_000, "JPY")),
                ),
                links = listOf(tagLink(1, 46, 30), tagLink(2, 47, 30), tagLink(3, 42, 30), tagLink(4, 43, 30)),
            ).copy(
                categories = listOf(category(20, "Food"), category(21, "Fun", parent = 20), category(22, "Salary", "income")),
                transactionSplits = listOf(syncSplit(50, 11, 20, -2_000, "food"), syncSplit(51, 11, 21, -1_000, position = 1)),
            ).toRows(ledger),
            "c",
            Stamp,
        )
    }

    @After
    fun close() {
        database.close()
        Dispatchers.resetMain()
    }

    private fun editor(saved: androidx.lifecycle.SavedStateHandle = androidx.lifecycle.SavedStateHandle()) = EditorViewModel(database.reads(), database.dao(), LedgerView(database.reads(), database.dao(), database.outbox()), outbox, sync, memory, clock, writes, tagWrites, rates, saved)

    private var sessions = 0

    private suspend fun EditorViewModel.opened(target: EditorTarget, session: String = "s${++sessions}"): EditorState {
        open(target, session)
        return withTimeout(5_000) { state.first { it != null && it.session == session }!! }
    }

    private suspend fun EditorViewModel.saved() = withTimeout(5_000) { state.first { it?.done == true || it?.errors?.isNotEmpty() == true }!! }

    private suspend fun rows() = database.outbox().all()

    private fun body(row: OutboxRow) = ApiJson.parseToJsonElement(row.body).jsonObject

    @Test
    fun aNewExpenseNeedsOnlyTheAmountAndSavesASignedAmountInTheAccountsCurrency() = runBlocking {
        memory.lastAccount = id(2)
        memory.categories["expense"] = id(20)
        val vm = editor()
        val state = vm.opened(EditorTarget.New())
        assertEquals(listOf(EntryMode.Expense, EntryMode.Income, EntryMode.Transfer), state.modes)
        assertEquals(id(2), state.form.accountId)
        assertEquals(id(20), state.form.categoryId)
        assertEquals("2026-10-22", state.form.date)
        assertEquals(listOf("Cash", "Checking", "Yen"), state.accounts.map { it.label })
        assertEquals(listOf("Food", "Food › Fun"), state.categories.map { it.label })
        vm.update { it.copy(amount = "12.5", payee = " Cafe ", tagIds = listOf(id(30))) }
        vm.save()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("transaction.create", row.type)
        assertEquals(
            """{"accountId":"${id(2)}","categoryId":"${id(20)}","kind":"expense","date":"2026-10-22","time":null,"amount":{"amount":-1250,"currency":"USD"},"status":"cleared","payee":"Cafe","note":null,"tagIds":["${id(30)}"]}""",
            row.body,
        )
        assertEquals(id(2), memory.lastAccount)
    }

    @Test
    fun aNewEntryIsNotPendingAndSavesClearedUntilTheOwnerSwitchesPendingOn() = runBlocking {
        memory.categories["expense"] = id(20)
        val vm = editor()
        assertEquals(false, vm.opened(EditorTarget.New()).form.pending)
        vm.update { it.copy(amount = "3", pending = true) }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("pending", body(rows().single())["status"]!!.jsonPrimitive.content)
    }

    @Test
    fun anOpenedPendingEntryShowsPendingAndClearingItSendsOnlyTheStatus() = runBlocking {
        val vm = editor()
        assertEquals(true, vm.opened(EditorTarget.Entry(id(13))).form.pending)
        assertEquals(false, vm.opened(EditorTarget.Entry(id(10))).form.pending)
        vm.opened(EditorTarget.Entry(id(13)))
        vm.update { it.copy(pending = false) }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("""{"status":"cleared"}""", body(rows().single()).toString())
    }

    @Test
    fun anEditThatLeavesTheStatusAloneSendsNoStatus() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(13)))
        vm.update { it.copy(payee = "Renamed") }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("""{"payee":"Renamed"}""", body(rows().single()).toString())
    }

    @Test
    fun aTransferHasNoStatusWhateverTheSwitchSaid() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(amount = "5", pending = true, mode = EntryMode.Transfer) }
        vm.update { it.copy(accountId = id(1), toAccountId = id(2)) }
        vm.save()
        assertTrue(vm.saved().done)
        assertTrue("status" !in body(rows().single()))
    }

    @Test
    fun theSameEditorOpenedAgainStartsFreshAfterASave() = runBlocking {
        memory.categories["expense"] = id(20)
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(amount = "1") }
        vm.save()
        assertTrue(vm.saved().done)
        val again = vm.opened(EditorTarget.New())
        assertEquals(false, again.done)
        assertEquals("", again.form.amount)
        vm.update { it.copy(amount = "2") }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals(2, rows().size)
    }

    @Test
    fun aRotationKeepsTheFormAndAnEntryCanBeOpenedTwice() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(10)), session = "one")
        vm.update { it.copy(payee = "Typed") }
        vm.open(EditorTarget.Entry(id(10)), "one")
        assertEquals("Typed", vm.state.value!!.form.payee)
        vm.save()
        assertTrue(vm.saved().done)
        // Opened again: a fresh form showing the saved (not yet sent) edit, not the finished one.
        val again = vm.opened(EditorTarget.Entry(id(10)), session = "two")
        assertEquals(false, again.done)
        assertEquals("Typed", again.form.payee)
    }

    @Test
    fun incomeIsPositiveAndSwitchingKindPicksThatKindsCategory() = runBlocking {
        memory.categories["income"] = id(22)
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(mode = EntryMode.Income, amount = "2500") }
        assertEquals(id(22), vm.state.value!!.form.categoryId)
        assertEquals(listOf("Salary"), vm.state.value!!.categories.map { it.label })
        vm.save()
        vm.saved()
        assertEquals("""{"amount":250000,"currency":"USD"}""", body(rows().single())["amount"].toString())
    }

    @Test
    fun everyWayAnAmountCanBeWrongIsSaidAndNothingIsSaved() = runBlocking {
        memory.categories["expense"] = id(20)
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(accountId = id(3), categoryId = id(20)) }
        mapOf(
            "" to FormError.AmountMissing,
            "12abc" to FormError.AmountInvalid,
            "12.5" to FormError.AmountTooPrecise,
            "0" to FormError.AmountZero,
            "99999999999999999" to FormError.AmountTooLarge,
        ).forEach { (typed, problem) ->
            vm.update { it.copy(amount = typed) }
            vm.save()
            assertEquals("for \"$typed\"", setOf(problem), vm.saved().errors)
        }
        assertTrue(rows().isEmpty())
    }

    @Test
    fun mistakesAreShownAndNothingIsSaved() = runBlocking {
        memory.categories["expense"] = id(20)
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.save()
        assertEquals(setOf(FormError.AmountMissing), vm.saved().errors)
        vm.update { it.copy(accountId = id(3), amount = "12.5") }
        vm.save()
        assertEquals(setOf(FormError.AmountTooPrecise), vm.saved().errors)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun anExpenseOrIncomeNeedsACategoryAsOnTheWeb() = runBlocking {
        val vm = editor()
        val state = vm.opened(EditorTarget.New())
        assertNull(state.form.categoryId)
        vm.update { it.copy(amount = "5") }
        vm.save()
        assertEquals(setOf(FormError.CategoryMissing), vm.saved().errors)
        assertTrue(rows().isEmpty())
        // Choosing one clears the error and saves.
        vm.update { it.copy(categoryId = id(20)) }
        assertTrue(vm.state.value!!.errors.isEmpty())
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals(1, rows().size)
    }

    @Test
    fun aTransferNeedsNoCategory() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.New())
        // Switching kind clears the second account, so it is chosen in a second step, as on screen.
        vm.update { it.copy(mode = EntryMode.Transfer, accountId = id(1), amount = "10") }
        vm.update { it.copy(toAccountId = id(2)) }
        vm.save()
        assertTrue(vm.saved().done)
    }

    @Test
    fun anOlderEntryWithoutACategoryAsksForOneBeforeItCanBeSavedAgain() = runBlocking {
        val created = outbox.createEntry(ledger, entryCreateBody(EntryValues("expense", id(1), null, "2026-10-22", -500, "USD", "Cafe", null, emptyList())))
        val vm = editor()
        assertNull(vm.opened(EditorTarget.Entry(created)).form.categoryId)
        vm.update { it.copy(payee = "Cafe 2") }
        vm.save()
        assertEquals(setOf(FormError.CategoryMissing), vm.saved().errors)
    }

    @Test
    fun editingAnEntrySendsOnlyWhatChanged() = runBlocking {
        val vm = editor()
        val state = vm.opened(EditorTarget.Entry(id(10)))
        assertEquals("10.00", state.form.amount)
        assertEquals("Grocer", state.form.payee)
        assertEquals(listOf(EntryMode.Expense, EntryMode.Income), state.modes)
        assertTrue(state.canDelete)
        vm.update { it.copy(payee = "Baker") }
        vm.save()
        vm.saved()
        val row = rows().single()
        assertEquals("transaction.update", row.type)
        assertEquals(id(10), row.entityId)
        assertEquals("""{"payee":"Baker"}""", row.body)
    }

    @Test
    fun aNewEntryHasNoTimeUntilTheOwnerAddsOne() = runBlocking {
        memory.categories["expense"] = id(20)
        val vm = editor()
        assertNull(vm.opened(EditorTarget.New()).form.time)
        vm.update { it.copy(amount = "4", time = "07:45") }
        vm.save()
        vm.saved()
        assertTrue(rows().single().body.contains(""""date":"2026-10-22","time":"07:45","""))
    }

    @Test
    fun anEntrysTimeShowsWhenOpenedAndClearingItSendsNull() = runBlocking {
        val vm = editor()
        assertEquals("18:20", vm.opened(EditorTarget.Entry(id(10))).form.time)
        vm.update { it.copy(time = null) }
        vm.save()
        vm.saved()
        assertEquals("""{"time":null}""", rows().single().body)
    }

    @Test
    fun savingAnUnchangedEntrySendsNothing() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(10)))
        vm.save()
        assertTrue(vm.saved().done)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun deletingAnEntryQueuesADelete() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(10)))
        vm.delete()
        vm.saved()
        assertEquals("transaction.delete", rows().single().type)
    }

    @Test
    fun editingAnUnsentEntryChangesItsCreate() = runBlocking {
        val created = outbox.createEntry(ledger, entryCreateBody(EntryValues("expense", id(1), id(20), "2026-10-22", -500, "USD", "Cafe", null, emptyList())))
        val vm = editor()
        assertEquals("5.00", vm.opened(EditorTarget.Entry(created)).form.amount)
        vm.update { it.copy(amount = "6") }
        vm.save()
        vm.saved()
        val row = rows().single()
        assertEquals("transaction.create", row.type)
        assertEquals("""{"amount":-600,"currency":"USD"}""", body(row)["amount"].toString())
    }

    @Test
    fun aNewTransferOffersEveryOtherUsableAccountAndOneInTheSameCurrencyNeedsNoMore() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(mode = EntryMode.Transfer, accountId = id(1), amount = "50", note = "rent") }
        assertEquals(listOf("Cash", "Yen"), vm.state.value!!.toAccounts.map { it.label })
        vm.save()
        assertEquals(setOf(FormError.ToAccountMissing), vm.saved().errors)
        vm.update { it.copy(toAccountId = id(2)) }
        vm.save()
        vm.saved()
        assertEquals(
            """{"fromAccountId":"${id(1)}","toAccountId":"${id(2)}","amount":{"amount":5000,"currency":"USD"},"date":"2026-10-22","time":null,"note":"rent"}""",
            rows().single().body,
        )
    }

    @Test
    fun aTransferLegOpensItsTransferAndAnEditSendsTheWholeTransferKeepingItsTime() = runBlocking {
        val vm = editor()
        val state = vm.opened(EditorTarget.Entry(id(41)))
        assertEquals(EntryMode.Transfer, state.form.mode)
        assertEquals(id(1) to id(2), state.form.accountId to state.form.toAccountId)
        assertEquals("5.00", state.form.amount)
        assertEquals("08:30", state.form.time)
        vm.update { it.copy(amount = "7.25") }
        vm.save()
        vm.saved()
        val row = rows().single()
        assertEquals("transfer.update", row.type)
        assertEquals("t1", row.entityId)
        assertEquals(
            """{"fromAccountId":"${id(1)}","toAccountId":"${id(2)}","amount":{"amount":725,"currency":"USD"},"date":"2026-10-20","time":"08:30","note":null}""",
            row.body,
        )
    }

    @Test
    fun aTransfersNewTimeIsSent() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(41)))
        vm.update { it.copy(time = "21:10") }
        vm.save()
        vm.saved()
        assertTrue(rows().single().body.contains(""""time":"21:10""""))
    }

    @Test
    fun theOrdinaryEditorNeverEditsOrCopiesABalanceCorrection() = runBlocking {
        assertEquals(ReadOnly.Linked, editor().opened(EditorTarget.Entry(id(14))).readOnly)
        assertEquals(ReadOnly.Linked, editor().opened(EditorTarget.DuplicateEntry(id(14))).readOnly)
        val state = editor().opened(EditorTarget.Entry(id(14)))
        assertFalse(state.canDuplicate)
    }

    @Test
    fun aFeeEntryIsReadOnlyButItsTransferASplitAndABonusTransferAreNot() = runBlocking {
        assertNull(editor().opened(EditorTarget.Entry(id(11))).readOnly)
        assertEquals(ReadOnly.Linked, editor().opened(EditorTarget.Entry(id(12))).readOnly)
        assertNull(editor().opened(EditorTarget.Transfer("t2")).readOnly)
        assertNull(editor().opened(EditorTarget.Transfer("t6")).readOnly)
        assertEquals(ReadOnly.Gone, editor().opened(EditorTarget.Entry("missing")).readOnly)
        // Neither save nor delete starts on a read-only entry (both would mark the state as saving at once).
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(12)))
        vm.save()
        assertEquals(false, vm.state.value!!.saving || vm.state.value!!.done)
        vm.delete()
        assertEquals(false, vm.state.value!!.saving || vm.state.value!!.done)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aRejectedNewEntryCanBeCorrectedAndSentAgainAsANewChange() = runBlocking {
        val created = outbox.createEntry(ledger, entryCreateBody(EntryValues("expense", id(1), id(20), "2026-10-22", -500, "USD", "Cafe", null, emptyList())))
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(rejected(created)))
        val vm = editor()
        val state = vm.opened(EditorTarget.Fix(created))
        assertEquals("5.00", state.form.amount)
        assertEquals("Cafe", state.form.payee)
        vm.update { it.copy(accountId = id(2)) }
        vm.save()
        vm.saved()
        val row = rows().single()
        assertEquals(OutboxRow.Pending, row.state)
        assertTrue(row.id != created)
        assertEquals(id(2), body(row)["accountId"]!!.toString().trim('"'))
    }

    @Test
    fun aRejectedEditIsSentAgainAgainstTheCurrentEntry() = runBlocking {
        outbox.updateEntry(ledger, id(10), kotlinx.serialization.json.buildJsonObject { put("payee", kotlinx.serialization.json.JsonPrimitive("Bad")) })
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(rejected(batch.single().id)))
        val vm = editor()
        assertEquals("Bad", vm.opened(EditorTarget.Fix(batch.single().id)).form.payee)
        vm.update { it.copy(payee = "Good") }
        vm.save()
        vm.saved()
        val row = rows().single()
        assertEquals("transaction.update", row.type)
        assertEquals("""{"payee":"Good"}""", row.body)
        assertNull(rows().find { it.id == batch.single().id })
    }

    @Test
    fun aCorrectionThatCannotBeSavedLeavesTheRejectedChangeWhereItWas() = runBlocking {
        outbox.updateEntry(ledger, id(10), kotlinx.serialization.json.buildJsonObject { put("payee", kotlinx.serialization.json.JsonPrimitive("Bad")) })
        val batch = outbox.takeBatch(ledger)
        val rejectedId = batch.single().id
        outbox.settle(ledger, batch, listOf(rejected(rejectedId)))
        val vm = editor()
        vm.opened(EditorTarget.Fix(rejectedId))
        // Meanwhile the entry was deleted on the phone, so a new edit of it is refused.
        outbox.deleteEntry(ledger, id(10))
        vm.update { it.copy(payee = "Good") }
        vm.save()
        assertEquals(setOf(FormError.CouldNotSave), vm.saved().errors)
        val kept = rows().single { it.id == rejectedId }
        assertEquals(OutboxRow.Rejected, kept.state)
        assertEquals("""{"payee":"Bad"}""", kept.body)
    }

    // Android may end the app in the background; what was typed comes back for the same opening of the editor (WP-18b).
    private val handle = androidx.lifecycle.SavedStateHandle()

    /** What Android brings back after the process died: the same saved values in a new handle. */
    private fun restarted(from: androidx.lifecycle.SavedStateHandle = handle) = androidx.lifecycle.SavedStateHandle(from.keys().associateWith { from.get<Any>(it) })

    /** The draft is written a moment after the form changes; wait until it holds [text]. */
    private suspend fun draftHolds(text: String) = withTimeout(5_000) { while (handle.get<String>("editor")?.contains(text) != true) kotlinx.coroutines.delay(10) }

    @Test
    fun aTypedEntryComesBackForTheSameOpeningAfterTheAppIsEnded() = runBlocking {
        val vm = editor(handle)
        vm.opened(EditorTarget.New(), "s-same")
        vm.update { it.copy(amount = "12.50", payee = "Cafe", note = "with Sam", categoryId = id(20), accountId = id(2)) }
        val typed = vm.state.value!!.form
        draftHolds("Cafe")
        val back = editor(restarted()).opened(EditorTarget.New(), "s-same")
        assertEquals(typed, back.form)
        assertEquals(false, back.saving)
        assertEquals(emptySet<FormError>(), back.errors)
    }

    @Test
    fun aNewOpeningStartsEmptyEvenIfAnEarlierOneWasKept() = runBlocking {
        val vm = editor(handle)
        vm.opened(EditorTarget.New(), "s-first")
        vm.update { it.copy(amount = "99.00", payee = "Old") }
        draftHolds("Old")
        val fresh = editor(restarted()).opened(EditorTarget.New(), "s-second")
        assertEquals("", fresh.form.amount)
        assertEquals("", fresh.form.payee)
    }

    @Test
    fun aTypedChangeToASavedEntryComesBackOverTheEntryAsItWas() = runBlocking {
        val vm = editor(handle)
        vm.opened(EditorTarget.Entry(id(10)), "s-edit")
        vm.update { it.copy(payee = "Grocer, corrected", note = "typed") }
        draftHolds("Grocer, corrected")
        val back = editor(restarted()).opened(EditorTarget.Entry(id(10)), "s-edit")
        assertEquals("Grocer, corrected", back.form.payee)
        assertEquals("typed", back.form.note)
        assertEquals(false, back.isNew)
        assertEquals(true, back.canDelete)
    }

    @Test
    fun leavingTheEditorForgetsTheDraft() = runBlocking {
        val vm = editor(handle)
        vm.opened(EditorTarget.New(), "s-same")
        vm.update { it.copy(amount = "5.00") }
        draftHolds("5.00")
        vm.leave()
        assertEquals(emptySet<String>(), handle.keys())
        assertEquals("", editor(restarted()).opened(EditorTarget.New(), "s-same").form.amount)
    }

    @Test
    fun aSavedEntryLeavesNoDraftBehind() = runBlocking {
        val vm = editor(handle)
        vm.opened(EditorTarget.New(), "s-same")
        vm.update { it.copy(amount = "5.00", categoryId = id(20), accountId = id(1)) }
        draftHolds("5.00")
        vm.save()
        vm.saved()
        withTimeout(5_000) { while (handle.keys().isNotEmpty()) kotlinx.coroutines.delay(10) }
        assertEquals(emptySet<String>(), handle.keys())
    }

    @Test
    fun aDraftOfAnotherLedgerIsNeverShown() = runBlocking {
        val vm = editor(handle)
        vm.opened(EditorTarget.New(), "s-same")
        vm.update { it.copy(amount = "7.00", payee = "Private") }
        draftHolds("Private")
        val other = androidx.lifecycle.SavedStateHandle(handle.keys().associateWith { (handle.get<Any>(it) as String).replace("ledger-a", "ledger-z") })
        val back = editor(other).opened(EditorTarget.New(), "s-same")
        assertEquals("", back.form.amount)
        assertEquals("", back.form.payee)
    }

    @Test
    fun aRejectedChangeBeingCorrectedComesBackWithWhatWasTyped() = runBlocking {
        val created = outbox.createEntry(ledger, entryCreateBody(EntryValues("expense", id(1), id(20), "2026-10-22", -500, "USD", "Cafe", null, emptyList())))
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(rejected(created)))
        val vm = editor(handle)
        vm.opened(EditorTarget.Fix(created), "s-fix")
        vm.update { it.copy(payee = "Cafe, fixed") }
        draftHolds("Cafe, fixed")
        val back = editor(restarted()).opened(EditorTarget.Fix(created), "s-fix")
        assertEquals("Cafe, fixed", back.form.payee)
    }

    @Test
    fun aDraftIsNotLaidOverAnEntryThatCannotBeEditedOnThePhone() = runBlocking {
        val vm = editor(handle)
        vm.opened(EditorTarget.Entry(id(10)), "s-same")
        vm.update { it.copy(payee = "Typed over a fee") }
        draftHolds("Typed over a fee")
        // The entry opened under the same session is a fee one: shown as it is, read-only, never with another entry's draft.
        val back = editor(restarted()).opened(EditorTarget.Entry(id(12)), "s-same")
        assertEquals(ReadOnly.Linked, back.readOnly)
        assertEquals("Fee", back.form.payee)
    }

    private fun transferJson(from: Int, to: Int, minor: Long, date: String = "2026-10-20", time: String? = null, note: String? = null, tags: List<Int>? = null, received: String? = null): String =
        """{"fromAccountId":"${id(from)}","toAccountId":"${id(to)}","amount":{"amount":$minor,"currency":"USD"},""" +
            (received?.let { """"receivedAmount":$it,""" } ?: "") +
            """"date":"$date","time":${time?.let { "\"$it\"" } ?: "null"},"note":${note?.let { "\"$it\"" } ?: "null"}""" +
            (tags?.let { ""","tagIds":[${it.joinToString(",") { n -> "\"${id(n)}\"" }}]""" } ?: "") + "}"

    @Test
    fun aNewTransferCanBeTagged() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(mode = EntryMode.Transfer, accountId = id(1), amount = "50", tagIds = listOf(id(30))) }
        vm.update { it.copy(toAccountId = id(2)) }
        vm.save()
        vm.saved()
        assertEquals("transfer.create", rows().single().type)
        assertEquals(transferJson(1, 2, 5_000, date = "2026-10-22", tags = listOf(30)), rows().single().body)
    }

    @Test
    fun aTransfersTagsAreShownAndAnEditThatLeavesThemAloneSendsNoTags() = runBlocking {
        val vm = editor()
        val state = vm.opened(EditorTarget.Entry(id(47)))
        assertEquals(listOf(id(30)), state.form.tagIds)
        assertEquals(listOf("trip", "work"), state.tags.map { it.label })
        vm.update { it.copy(amount = "4") }
        vm.save()
        vm.saved()
        assertEquals(transferJson(1, 2, 400), rows().single().body)
    }

    @Test
    fun changingATransfersTagsSendsThemAndClearingThemSendsAnEmptyList() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(47)))
        vm.update { it.copy(tagIds = it.tagIds + id(31)) }
        vm.save()
        vm.saved()
        assertEquals(transferJson(1, 2, 300, tags = listOf(30, 31)), rows().single().body)
        val clearing = editor()
        clearing.opened(EditorTarget.Entry(id(47)))
        clearing.update { it.copy(tagIds = emptyList()) }
        clearing.save()
        clearing.saved()
        assertEquals(transferJson(1, 2, 300, tags = emptyList()), rows().single().body)
    }

    @Test
    fun editingATaggedUnsentTransferAgainKeepsItsTags() = runBlocking {
        val first = editor()
        first.opened(EditorTarget.New())
        first.update { it.copy(mode = EntryMode.Transfer, accountId = id(1), amount = "50", tagIds = listOf(id(30))) }
        first.update { it.copy(toAccountId = id(2)) }
        first.save()
        first.saved()
        val transferId = rows().single().entityId
        val again = editor()
        assertEquals(listOf(id(30)), again.opened(EditorTarget.Transfer(transferId)).form.tagIds)
        again.update { it.copy(note = "rent") }
        again.save()
        again.saved()
        val row = rows().single()
        assertEquals("transfer.create", row.type)
        assertEquals(transferJson(1, 2, 5_000, date = "2026-10-22", note = "rent", tags = listOf(30)), row.body)
    }

    @Test
    fun aTransferWithAFeeOpensInTheFormAndAnEditLeavesTheFeeAlone() = runBlocking {
        val vm = editor()
        val state = vm.opened(EditorTarget.Transfer("t2"))
        assertNull(state.readOnly)
        assertEquals(listOf(true, false), listOf(state.hasFee, state.hasBonus))
        assertEquals("7.00", state.form.amount)
        assertEquals(listOf(id(30)), state.form.tagIds)
        vm.update { it.copy(amount = "8") }
        vm.save()
        vm.saved()
        val row = rows().single()
        assertEquals("transfer.update", row.type)
        assertEquals("t2", row.entityId)
        assertEquals(transferJson(1, 2, 800), row.body)
    }

    @Test
    fun theFeeAndBonusOfOneTransferAreNotRememberedForTheNextEditor() = runBlocking {
        val vm = editor()
        assertEquals(true, vm.opened(EditorTarget.Transfer("t2")).hasFee)
        assertEquals(false, vm.opened(EditorTarget.New()).hasFee)
        assertEquals(true, vm.opened(EditorTarget.Transfer("t6")).hasBonus)
        assertEquals(false, vm.opened(EditorTarget.Entry(id(10))).hasBonus)
    }

    @Test
    fun aTransferTiedToAClientOrAPaymentIsReadOnlyWhicheverSideHoldsTheLink() = runBlocking {
        for (transferId in listOf("t8", "t9", "t10")) {
            assertEquals(transferId, ReadOnly.Linked, editor().opened(EditorTarget.Transfer(transferId)).readOnly)
        }
    }

    @Test
    fun theBonusSwitchDecidesWhetherTheBonusGoes() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t6"))
        vm.update { it.copy(alsoDeleteBonus = false) }
        vm.delete()
        assertTrue(vm.saved().done)
        assertEquals("{}", rows().single().body)
    }

    @Test
    fun aRejectedChangeOfABonusTransferKnowsItsBonus() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t6"))
        vm.update { it.copy(note = "x") }
        vm.save()
        vm.saved()
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(rejected(batch.single().id)))
        val state = editor().opened(EditorTarget.Fix(batch.single().id))
        assertEquals(listOf(true, false), listOf(state.hasBonus, state.hasFee))
    }

    @Test
    fun aTransferWithABonusOpensInTheFormToo() = runBlocking {
        val state = editor().opened(EditorTarget.Transfer("t6"))
        assertNull(state.readOnly)
        assertEquals(listOf(false, true), listOf(state.hasFee, state.hasBonus))
        assertEquals(listOf(false, false), editor().opened(EditorTarget.Transfer("t1")).let { listOf(it.hasFee, it.hasBonus) })
    }

    @Test
    fun aTwoCurrencyTransferOpensInTheFormWithWhatArrivedAndSendsItAgainOnAnEdit() = runBlocking {
        val vm = editor()
        val state = vm.opened(EditorTarget.Transfer("t5"))
        assertNull(state.readOnly)
        assertEquals(listOf("10.00", "150000"), listOf(state.form.amount, state.form.received))
        assertNotNull(state.cross)
        vm.update { it.copy(note = "x") }
        vm.save()
        vm.saved()
        assertEquals(
            transferJson(1, 3, 1_000, note = "x", received = """{"amount":150000,"currency":"JPY"}"""),
            rows().single().body,
        )
    }

    @Test
    fun anEditedTransferThatChangedNothingSendsNothing() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t2"))
        vm.save()
        assertTrue(vm.saved().done)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun deletingATransferWithAFeeTakesTheFeeWithItUnlessTheOwnerKeepsIt() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t2"))
        assertEquals(listOf(true, true), vm.state.value!!.form.let { listOf(it.alsoDeleteBonus, it.alsoDeleteFee) })
        vm.delete()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("transfer.delete", row.type)
        assertEquals("t2", row.entityId)
        assertEquals("""{"deleteFee":true}""", row.body)
    }

    @Test
    fun theFeeStaysWhenTheOwnerSwitchesItsDeleteOff() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t2"))
        vm.update { it.copy(alsoDeleteFee = false) }
        vm.delete()
        assertTrue(vm.saved().done)
        assertEquals("{}", rows().single().body)
    }

    @Test
    fun aBonusTransferAsksOnlyForItsBonusAndOneWithNeitherForNothing() = runBlocking {
        val bonus = editor()
        bonus.opened(EditorTarget.Transfer("t6"))
        bonus.delete()
        bonus.saved()
        assertEquals("""{"deleteBonus":true}""", rows().single().body)
        val plain = editor()
        plain.opened(EditorTarget.Transfer("t1"))
        plain.delete()
        plain.saved()
        assertEquals("{}", rows().single { it.entityId == "t1" }.body)
    }

    @Test
    fun aPendingChangeOfAFeeTransferOpensInTheFormWithTheChange() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t2"))
        vm.update { it.copy(tagIds = emptyList()) }
        vm.save()
        vm.saved()
        val again = editor().opened(EditorTarget.Transfer("t2"))
        assertNull(again.readOnly)
        assertEquals(emptyList<String>(), again.form.tagIds)
        assertEquals("7.00", again.form.amount)
    }

    @Test
    fun aRejectedChangeOfAFeeTransferOpensInTheFormAndIsSentAgainInOnePiece() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Transfer("t2"))
        vm.update { it.copy(tagIds = it.tagIds + id(31)) }
        vm.save()
        vm.saved()
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(rejected(batch.single().id)))
        val fixing = editor()
        val state = fixing.opened(EditorTarget.Fix(batch.single().id))
        assertNull(state.readOnly)
        assertEquals(true, state.hasFee)
        assertEquals(listOf(id(30), id(31)), state.form.tagIds)
        fixing.update { it.copy(amount = "9") }
        fixing.save()
        fixing.saved()
        val row = rows().single()
        assertEquals(transferJson(1, 2, 900, tags = listOf(30, 31)), row.body)
        assertNull(rows().find { it.id == batch.single().id })
    }

    @Test
    fun theSameTagsInAnotherOrderSendNothing() = runBlocking {
        val first = editor()
        first.opened(EditorTarget.New())
        first.update { it.copy(mode = EntryMode.Transfer, accountId = id(1), amount = "50", tagIds = listOf(id(30), id(31))) }
        first.update { it.copy(toAccountId = id(2)) }
        first.save()
        first.saved()
        val sent = rows().single().body
        val again = editor()
        again.opened(EditorTarget.Transfer(rows().single().entityId))
        again.update { it.copy(tagIds = listOf(id(31), id(30))) }
        again.save()
        again.saved()
        assertEquals(sent, rows().single().body)
    }
}
