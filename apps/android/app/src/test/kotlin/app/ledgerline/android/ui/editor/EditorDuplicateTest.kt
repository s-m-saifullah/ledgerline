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
import app.ledgerline.api.Money
import app.ledgerline.api.SyncCategory
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** Duplicate in the editor (ADR 0058), against the real Room mirror and outbox: the copy is a new record and the original is never touched. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class EditorDuplicateTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var database: MirrorDatabase
    private lateinit var outbox: OutboxStore
    private lateinit var sync: SyncCoordinator
    private lateinit var writes: app.ledgerline.android.online.CategoryWrites
    private lateinit var tagWrites: app.ledgerline.android.online.TagWrites
    private lateinit var rates: app.ledgerline.android.online.RateReads
    private val memory = FakeFormMemory()
    private val ledger = "ledger-a"
    private val clock = FakeWallClock(Instant.parse("2026-10-22T15:00:00Z"))

    private fun category(n: Int, name: String, kind: String = "expense") =
        SyncCategory(id(n), Stamp, Stamp, null, 1, null, name, kind, null, null, 0, null)

    @Before
    fun open() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        database = memoryDatabase()
        outbox = outboxFor(database, clock)
        val session = SessionManager(FakeTokenProtector(), FakeClock())
        val online = app.ledgerline.android.online.OnlineReader(app.ledgerline.android.testing.FakeServerAddressStore(null), app.ledgerline.android.session.ClientsProvider(session), session)
        rates = app.ledgerline.android.online.RateReads(online)
        val writer = app.ledgerline.android.online.OnlineWriter(app.ledgerline.android.testing.FakeServerAddressStore(null), app.ledgerline.android.session.ClientsProvider(session), session)
        writes = app.ledgerline.android.online.CategoryWrites(writer, MirrorStore(database))
        tagWrites = app.ledgerline.android.online.TagWrites(writer, MirrorStore(database))
        val lock = SyncLock()
        val engine = SyncEngine(HoldableSource { page() }, MirrorStore(database), lock)
        val choice = FakeLedgerChoice(ledger)
        sync = SyncCoordinator(session, SyncRunner(engine, PushEngine(FakeServer(), outbox, lock), FakeLookup(), choice, session), engine, FakeScheduler(), choice, FakeClock())
        MirrorStore(database).replaceAll(
            ledger,
            changes(
                accounts = listOf(
                    account(1, name = "Checking").copy(feeCategoryId = id(23), defaultFeeBps = 150),
                    // pays a 10% bonus on what arrives
                    account(2, name = "Cash").copy(inboundBonusBps = 1_000, bonusCategoryId = id(24)),
                    account(3, name = "Client").copy(contactId = id(99)),
                ),
                tags = listOf(tag(30, name = "work"), tag(31, name = "trip"), tag(32, name = "old").copy(archivedAt = Stamp)),
                transactions = listOf(
                    entry(10, accountN = 1, amount = -1_000, payee = "Grocer").copy(categoryId = id(20), note = "weekly", time = "18:20", status = "pending"),
                    entry(11, accountN = 1, amount = -3_000, payee = "Split").copy(isSplit = true),
                    // t1: a transfer with a fee entry and a bonus entry of its own
                    entry(40, accountN = 1, amount = -500, kind = "transfer", payee = null).copy(transferId = "t1", note = "rent"),
                    entry(41, accountN = 2, amount = 500, kind = "transfer", payee = null).copy(transferId = "t1", note = "rent"),
                    entry(42, accountN = 1, amount = -150, payee = "Fee").copy(categoryId = id(23), feeTransferId = "t1"),
                    entry(43, accountN = 2, amount = 50, kind = "income", payee = "Bonus").copy(categoryId = id(24), relatedTransferId = "t1"),
                    // t2: neither
                    entry(44, accountN = 1, amount = -700, kind = "transfer", payee = null).copy(transferId = "t2"),
                    entry(45, accountN = 2, amount = 700, kind = "transfer", payee = null).copy(transferId = "t2"),
                    // t3: a fee that was deleted since
                    entry(46, accountN = 1, amount = -300, kind = "transfer", payee = null).copy(transferId = "t3"),
                    entry(47, accountN = 2, amount = 300, kind = "transfer", payee = null).copy(transferId = "t3"),
                    entry(48, accountN = 1, amount = -90, payee = "Fee", deletedAt = Stamp).copy(categoryId = id(23), feeTransferId = "t3"),
                    // t4: a bonus that was deleted since
                    entry(80, accountN = 1, amount = -400, kind = "transfer", payee = null).copy(transferId = "t4"),
                    entry(81, accountN = 2, amount = 400, kind = "transfer", payee = null).copy(transferId = "t4"),
                    entry(82, accountN = 2, amount = 40, kind = "income", payee = "Bonus", deletedAt = Stamp).copy(categoryId = id(24), relatedTransferId = "t4"),
                    // t8 goes to a client's balance account; entry 60 belongs to a client payment
                    entry(70, accountN = 1, amount = -300, kind = "transfer", payee = null).copy(transferId = "t8"),
                    entry(71, accountN = 3, amount = 300, kind = "transfer", payee = null).copy(transferId = "t8"),
                    entry(60, accountN = 1, amount = -300, payee = "Client").copy(receivablePaymentId = "p1"),
                ),
                links = listOf(tagLink(1, 10, 30), tagLink(2, 10, 32), tagLink(3, 40, 31), tagLink(4, 41, 31)),
            ).copy(
                categories = listOf(category(20, "Food"), category(22, "Salary", "income"), category(23, "Fees"), category(24, "Bonus", "income")),
                transactionSplits = listOf(syncSplit(50, 11, 20, -2_000, "food"), syncSplit(51, 11, 23, -1_000, position = 1)),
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

    private fun editor(saved: androidx.lifecycle.SavedStateHandle = androidx.lifecycle.SavedStateHandle()) = EditorViewModel(
        database.reads(), database.dao(), LedgerView(database.reads(), database.dao(), database.outbox()), outbox, sync, memory, clock, writes, tagWrites, rates,
        saved,
    )

    private var sessions = 0

    private suspend fun EditorViewModel.opened(target: EditorTarget, session: String = "s${++sessions}"): EditorState {
        open(target, session)
        return withTimeout(5_000) { state.first { it != null && it.session == session }!! }
    }

    private suspend fun EditorViewModel.saved() = withTimeout(5_000) { state.first { it?.done == true || it?.errors?.isNotEmpty() == true }!! }

    private suspend fun rows() = database.outbox().all()

    private fun body(row: OutboxRow) = ApiJson.parseToJsonElement(row.body).jsonObject

    // ---- the targets ----

    @Test
    fun theDuplicateTargetsSurviveBeingEncodedAndDecoded() {
        for (target in listOf(EditorTarget.DuplicateEntry("e-1"), EditorTarget.DuplicateTransfer("t-1:x"))) assertEquals(target, EditorTarget.decode(target.encode()))
        assertTrue(EditorTarget.DuplicateEntry("e").creates && EditorTarget.DuplicateTransfer("t").creates && EditorTarget.New().creates)
        assertFalse(EditorTarget.Entry("e").creates || EditorTarget.Transfer("t").creates || EditorTarget.Fix("o").creates)
    }

    // ---- an entry ----

    @Test
    fun aCopyOfAnEntryOpensAsANewEntryFilledInFromTheSavedOne() = runBlocking {
        val state = editor().opened(EditorTarget.DuplicateEntry(id(10)))
        assertTrue(state.isNew)
        assertNull(state.readOnly)
        assertEquals(listOf(EntryMode.Expense, EntryMode.Income, EntryMode.Transfer), state.modes)
        assertEquals(id(1), state.form.accountId)
        assertEquals(id(20), state.form.categoryId)
        assertEquals("Grocer", state.form.payee)
        assertEquals(listOf(id(30)), state.form.tagIds)
        assertEquals("", state.form.amount)
        assertEquals("2026-10-22", state.form.date)
        assertNull(state.form.time)
        assertEquals("", state.form.note)
        assertFalse(state.form.pending)
        // a copy is not a saved record: nothing to delete, nothing to duplicate again
        assertFalse(state.canDelete)
        assertFalse(state.canDuplicate)
        // an archived tag is not offered either, unless chosen
        assertEquals(listOf("trip", "work"), state.tags.map { it.label })
    }

    @Test
    fun savingACopyOfAnEntryCreatesANewOneAndLeavesTheOriginalAlone() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.DuplicateEntry(id(10)))
        vm.update { it.copy(amount = "12.5") }
        vm.save()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("transaction.create", row.type)
        assertEquals(
            """{"accountId":"${id(1)}","categoryId":"${id(20)}","kind":"expense","date":"2026-10-22","time":null,"amount":{"amount":-1250,"currency":"USD"},"status":"cleared","payee":"Grocer","note":null,"tagIds":["${id(30)}"]}""",
            row.body,
        )
        assertTrue(row.entityId != id(10))
        assertEquals(id(1), memory.lastAccount)
    }

    @Test
    fun aCopyStillNeedsItsOwnAmount() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.DuplicateEntry(id(10)))
        vm.save()
        assertEquals(setOf(FormError.AmountMissing), vm.saved().errors)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aCopyOfASplitKeepsEachLinesCategoryAndAsksForTheAmounts() = runBlocking {
        val vm = editor()
        val state = vm.opened(EditorTarget.DuplicateEntry(id(11)))
        assertEquals(listOf(SplitLine(null, id(20), "", ""), SplitLine(null, id(23), "", "")), state.form.splitLines)
        vm.update { it.copy(amount = "30") }
        vm.save()
        assertEquals(setOf(FormError.SplitsInvalid), vm.saved().errors)
        vm.update { it.copy(splitLines = it.splitLines!!.mapIndexed { i, line -> line.copy(amount = if (i == 0) "20" else "10") }) }
        vm.save()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("transaction.create", row.type)
        assertNotNull(body(row)["splits"])
    }

    @Test
    fun anEntryThatBelongsToAFeeOrAClientPaymentCannotBeCopiedAndASavedOneThatIsGoneEither() = runBlocking {
        assertEquals(ReadOnly.Linked, editor().opened(EditorTarget.DuplicateEntry(id(42))).readOnly)
        assertEquals(ReadOnly.Linked, editor().opened(EditorTarget.DuplicateEntry(id(60))).readOnly)
        assertEquals(ReadOnly.Gone, editor().opened(EditorTarget.DuplicateEntry(id(99))).readOnly)
        assertEquals(ReadOnly.Gone, editor().opened(EditorTarget.DuplicateTransfer("nope")).readOnly)
    }

    // ---- a transfer ----

    @Test
    fun aCopyOfATransferOpensAsANewTransferWithItsAccountsTagsFeeAndBonus() = runBlocking {
        val state = editor().opened(EditorTarget.DuplicateTransfer("t1"))
        assertTrue(state.isNew)
        assertEquals(EntryMode.Transfer, state.form.mode)
        assertEquals(id(1), state.form.accountId)
        assertEquals(id(2), state.form.toAccountId)
        assertEquals(listOf(id(31)), state.form.tagIds)
        assertEquals("", state.form.amount)
        assertEquals("", state.form.note)
        assertEquals("2026-10-22", state.form.date)
        assertEquals("1.50", state.form.feeText)
        assertEquals(id(23), state.form.feeCategoryId)
        assertTrue(state.form.bonusOn)
        assertEquals("0.50", state.form.bonusAmount)
        assertEquals(id(24), state.form.bonusCategoryId)
        // the new-transfer panels are there to take the amounts, and the copy is not a saved transfer
        assertNotNull(state.extras)
        assertFalse(state.hasFee || state.hasBonus || state.canDelete || state.canDuplicate)
    }

    @Test
    fun aCopyWithoutAFeeDoesNotPickUpTheSendingAccountsUsualFeeAndOneWithoutABonusKeepsTheSwitchOffEvenThoughTheAccountPaysOne() = runBlocking {
        val state = editor().opened(EditorTarget.DuplicateTransfer("t2"))
        assertEquals("", state.form.feeText)
        assertNull(state.form.feeCategoryId)
        assertFalse(state.form.bonusOn)
        assertEquals("", state.form.bonusAmount)
    }

    @Test
    fun aFeeThatWasDeletedSinceIsNotCopied() = runBlocking {
        val state = editor().opened(EditorTarget.DuplicateTransfer("t3"))
        assertEquals("", state.form.feeText)
        assertNull(state.form.feeCategoryId)
    }

    @Test
    fun aBonusThatWasDeletedSinceIsNotCopied() = runBlocking {
        val state = editor().opened(EditorTarget.DuplicateTransfer("t4"))
        assertFalse(state.form.bonusOn)
        assertEquals("", state.form.bonusAmount)
        assertNull(state.form.bonusCategoryId)
    }

    @Test
    fun savingACopyOfATransferCreatesANewTransferWithTheFeeAndTheBonusFollowingTheNewAmountAndLeavesTheOriginalAlone() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.DuplicateTransfer("t1"))
        vm.update { it.copy(amount = "20") }
        vm.save()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("transfer.create", row.type)
        val sent = body(row)
        assertEquals("""{"amount":{"amount":150,"currency":"USD"},"categoryId":"${id(23)}"}""", sent["fee"].toString())
        // the receiving account pays 10%, so the bonus now follows the 20.00 that arrives
        assertEquals("""{"amount":{"amount":200,"currency":"USD"},"categoryId":"${id(24)}"}""", sent["bonus"].toString())
        assertEquals(id(1).let { """"$it"""" }, sent["fromAccountId"].toString())
    }

    @Test
    fun aTransferToAClientsBalanceAccountCannotBeCopied() = runBlocking {
        assertEquals(ReadOnly.Linked, editor().opened(EditorTarget.DuplicateTransfer("t8")).readOnly)
    }

    // ---- the button ----

    @Test
    fun aSavedEntryAndASavedTransferOfferDuplicateAndOpenTheirOwnCopyTarget() = runBlocking {
        val vm = editor()
        val entry = vm.opened(EditorTarget.Entry(id(10)))
        assertTrue(entry.canDuplicate)
        assertEquals(EditorTarget.DuplicateEntry(id(10)), vm.duplicateTarget())
        assertTrue(vm.opened(EditorTarget.Transfer("t1")).canDuplicate)
        assertEquals(EditorTarget.DuplicateTransfer("t1"), vm.duplicateTarget())
        // a transfer's leg opened from a list is the transfer
        assertTrue(vm.opened(EditorTarget.Entry(id(40))).canDuplicate)
        assertEquals(EditorTarget.DuplicateTransfer("t1"), vm.duplicateTarget())
    }

    @Test
    fun theButtonIsNotThereForANewEntryACopyARejectedChangeOrAnEntryThatIsReadOnly() = runBlocking {
        val vm = editor()
        assertFalse(vm.opened(EditorTarget.New()).canDuplicate)
        assertNull(vm.duplicateTarget())
        assertFalse(vm.opened(EditorTarget.DuplicateEntry(id(10))).canDuplicate)
        assertNull(vm.duplicateTarget())
        assertFalse(vm.opened(EditorTarget.Entry(id(42))).canDuplicate)
        assertNull(vm.duplicateTarget())
        assertFalse(vm.opened(EditorTarget.Transfer("t8")).canDuplicate)
        assertNull(vm.duplicateTarget())
        assertFalse(vm.opened(EditorTarget.Entry(id(99))).canDuplicate)
        assertNull(vm.duplicateTarget())
    }

    @Test
    fun anEditorThatAndroidRestartedKeepsWhatWasTypedAndStillOffersDuplicate() = runBlocking {
        val handle = androidx.lifecycle.SavedStateHandle()
        val before = editor(handle)
        before.opened(EditorTarget.Entry(id(10)), "kept")
        before.update { it.copy(payee = "Typed, not saved") }
        val back = editor(androidx.lifecycle.SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })).opened(EditorTarget.Entry(id(10)), "kept")
        assertEquals("Typed, not saved", back.form.payee)
        assertTrue(back.canDuplicate)
        assertTrue(back.canDelete)
    }

    @Test
    fun theCopyIsMadeFromTheSavedRecordNotFromWhatWasTypedInTheEditForm() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(10)))
        vm.update { it.copy(payee = "Typed but not saved", amount = "99") }
        val copy = vm.opened(vm.duplicateTarget()!!)
        assertEquals("Grocer", copy.form.payee)
        assertEquals("", copy.form.amount)
        assertTrue(rows().isEmpty())
    }

    // ---- the real screen over the real view model ----

    @Test
    fun tappingDuplicateOnTheOpenScreenOpensACopyThatIsTitledAsOneAndOffersNoDuplicate() {
        val vm = editor()
        var target by mutableStateOf<EditorTarget>(EditorTarget.Entry(id(10)))
        var session by mutableStateOf("first")
        val asked = mutableListOf<EditorTarget>()
        compose.setContent {
            Box(Modifier.requiredHeight(3000.dp)) {
                EditorScreen(target, session, onClose = {}, onDuplicate = { asked += it; target = it; session = "copy" }, viewModel = vm)
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Duplicate").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("Edit transaction").fetchSemanticsNodes().let { assertEquals(1, it.size) }
        compose.onNodeWithContentDescription("Duplicate").performClick()
        // what the swap in the signed-in screen does: the same screen, a new session, the copy's target
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Duplicate transaction").fetchSemanticsNodes().isNotEmpty() }
        // the title comes from the target at once; the copy's form follows, and the checks below are about the loaded form
        compose.waitUntil(5_000) { vm.state.value?.session == "copy" && compose.onAllNodesWithText("Grocer").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf<EditorTarget>(EditorTarget.DuplicateEntry(id(10))), asked)
        compose.onAllNodesWithContentDescription("Duplicate").fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        compose.onAllNodesWithContentDescription("Delete").fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        compose.onAllNodesWithText("Grocer").fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) }
        assertTrue(runBlocking { rows() }.isEmpty())
    }

    @Test
    fun aTransferCopyIsTitledAsOne() {
        val vm = editor()
        compose.setContent { Box(Modifier.requiredHeight(3000.dp)) { EditorScreen(EditorTarget.DuplicateTransfer("t1"), "copy", onClose = {}, viewModel = vm) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Duplicate transfer").fetchSemanticsNodes().isNotEmpty() }
        // the form is loaded (a copy's own state), so nothing is still reading when the test ends
        compose.waitUntil(5_000) { vm.state.value?.session == "copy" }
        compose.waitForIdle()
        assertEquals("1.50", vm.state.value!!.form.feeText)
        compose.onAllNodesWithContentDescription("Duplicate").fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
    }
}
