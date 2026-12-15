package app.ledgerline.android.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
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
import app.ledgerline.android.mirror.syncCategory
import app.ledgerline.android.mirror.syncSplit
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
import app.ledgerline.api.Money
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

/** The editor's split entries against the real Room mirror and outbox, and the real screen over the real view model. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class EditorSplitsTest {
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

    // Categories: 20 Food, 21 Fun (under Food), 22 Salary (income), 23 Gas, 24 Old (archived), 25 Bonus (income).
    // Entries: 10 Grocer (one category), 11 a split of 20.00 Food ("food") and 10.00 Fun, 14 a split the phone has no lines for,
    // 15 an income split of 30.00 Salary and 20.00 Bonus, 16 a split of 6.00 Food and 4.00 Old (archived).
    @Before
    fun open() = runBlocking {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        database = memoryDatabase()
        outbox = outboxFor(database, clock)
        val session = SessionManager(FakeTokenProtector(), FakeClock())
        rates = app.ledgerline.android.online.RateReads(app.ledgerline.android.online.OnlineReader(app.ledgerline.android.testing.FakeServerAddressStore(null), app.ledgerline.android.session.ClientsProvider(session), session))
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
                accounts = listOf(account(1, name = "Checking"), account(3, name = "Yen").copy(currency = "JPY", openingBalance = Money(0, "JPY"))),
                transactions = listOf(
                    entry(10, accountN = 1, amount = -1_000, payee = "Grocer").copy(categoryId = id(20)),
                    entry(11, accountN = 1, amount = -3_000, payee = "Market").copy(isSplit = true),
                    entry(14, accountN = 1, amount = -400, payee = "No lines").copy(isSplit = true),
                    entry(15, accountN = 1, amount = 5_000, payee = "Pay", kind = "income").copy(isSplit = true),
                    entry(16, accountN = 1, amount = -1_000, payee = "Old things").copy(isSplit = true),
                ),
                categories = listOf(
                    syncCategory(20, "Food"), syncCategory(21, "Fun", parentN = 20), syncCategory(22, "Salary", "income"),
                    syncCategory(23, "Gas"), syncCategory(24, "Old", archived = true), syncCategory(25, "Bonus", "income"),
                ),
            ).copy(
                transactionSplits = listOf(
                    syncSplit(50, 11, 20, -2_000, "food", 0), syncSplit(51, 11, 21, -1_000, null, 1),
                    syncSplit(52, 15, 22, 3_000, null, 0).copy(kind = "income"), syncSplit(53, 15, 25, 2_000, null, 1).copy(kind = "income"),
                    syncSplit(54, 16, 20, -600, null, 0), syncSplit(55, 16, 24, -400, null, 1),
                ),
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

    private val handle = androidx.lifecycle.SavedStateHandle()

    private fun restarted(from: androidx.lifecycle.SavedStateHandle = handle) = androidx.lifecycle.SavedStateHandle(from.keys().associateWith { from.get<Any>(it) })

    private fun editor(saved: androidx.lifecycle.SavedStateHandle = androidx.lifecycle.SavedStateHandle()) =
        EditorViewModel(database.reads(), database.dao(), LedgerView(database.reads(), database.dao(), database.outbox()), outbox, sync, memory, clock, writes, tagWrites, rates, saved)

    private var sessions = 0

    private suspend fun EditorViewModel.opened(target: EditorTarget, session: String = "s${++sessions}"): EditorState {
        open(target, session)
        return withTimeout(5_000) { state.first { it != null && it.session == session }!! }
    }

    private suspend fun EditorViewModel.saved() = withTimeout(5_000) { state.first { it?.done == true || it?.errors?.isNotEmpty() == true }!! }

    private suspend fun rows() = database.outbox().all()

    private fun body(row: OutboxRow) = ApiJson.parseToJsonElement(row.body).jsonObject

    private fun EditorViewModel.lines() = state.value!!.form.splitLines!!

    /** A new expense of [amount], split into the given (category, amount, note) lines. */
    private suspend fun newSplit(vm: EditorViewModel, amount: String, vararg lines: Triple<Int, String, String>) {
        vm.opened(EditorTarget.New())
        vm.update { it.copy(amount = amount).splitOn() }
        while (vm.lines().size < lines.size) vm.update { it.addLine() }
        lines.forEachIndexed { i, (category, text, note) -> vm.update { it.setLine(i) { line -> line.copy(categoryId = id(category), amount = text, note = note) } } }
    }

    private fun line(category: Int, minor: Long, note: String? = null, currency: String = "USD") =
        """{"categoryId":"${id(category)}","amount":{"amount":$minor,"currency":"$currency"},"note":${note?.let { "\"$it\"" } ?: "null"}}"""

    private fun savedLine(lineId: Int, category: Int, minor: Long, note: String? = null) =
        """{"id":"${id(lineId)}","categoryId":"${id(category)}","amount":{"amount":$minor,"currency":"USD"},"note":${note?.let { "\"$it\"" } ?: "null"}}"""

    // ---- a new split entry

    @Test
    fun aNewSplitEntrySavesNoCategoryAndItsLinesWithTheExpensesSign() = runBlocking {
        memory.categories["expense"] = id(20)
        val vm = editor()
        newSplit(vm, "30.00", Triple(20, "20.00", " lunch "), Triple(23, "10.00", ""))
        vm.save()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("transaction.create", row.type)
        assertEquals(
            """{"accountId":"${id(1)}","categoryId":null,"kind":"expense","date":"2026-10-22","time":null,"amount":{"amount":-3000,"currency":"USD"},"status":"cleared","payee":null,"note":null,"tagIds":[],"splits":[${line(20, -2_000, "lunch")},${line(23, -1_000)}]}""",
            row.body,
        )
    }

    @Test
    fun anIncomeSplitIsPositive() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.New(EntryMode.Income))
        vm.update { it.copy(amount = "50.00").splitOn() }
        vm.update { it.setLine(0) { l -> l.copy(categoryId = id(22), amount = "30.00") }.setLine(1) { l -> l.copy(categoryId = id(25), amount = "20.00") } }
        vm.save()
        assertTrue(vm.saved().done)
        val sent = body(rows().single()).toString()
        assertTrue(sent.contains(""""kind":"income""""))
        assertTrue(sent.contains(""""splits":[${line(22, 3_000)},${line(25, 2_000)}]"""))
    }

    @Test
    fun aCurrencyWithoutDecimalsSavesWholeUnits() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(accountId = id(3), amount = "100").splitOn() }
        vm.update { it.setLine(0) { l -> l.copy(categoryId = id(20), amount = "60") }.setLine(1) { l -> l.copy(categoryId = id(23), amount = "40") } }
        vm.save()
        assertTrue(vm.saved().done)
        assertTrue(rows().single().body.contains(""""splits":[${line(20, -60, currency = "JPY")},${line(23, -40, currency = "JPY")}]"""))
    }

    @Test
    fun linesThatDoNotAddUpAreNotSavedAndTheFormKeepsEverything() = runBlocking {
        val vm = editor()
        newSplit(vm, "30.00", Triple(20, "20.00", ""), Triple(23, "5.00", ""))
        val before = vm.state.value!!.form
        vm.save()
        val after = vm.saved()
        assertEquals(setOf(FormError.SplitsInvalid), after.errors)
        assertFalse(after.done)
        assertEquals(before, after.form)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aLineWithoutACategoryOrWithABadAmountIsNotSaved() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(amount = "30.00").splitOn() }
        vm.update { it.setLine(0) { l -> l.copy(categoryId = null, amount = "30.00") }.setLine(1) { l -> l.copy(categoryId = id(23), amount = "x") } }
        vm.save()
        assertEquals(setOf(FormError.SplitsInvalid), vm.saved().errors)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aSplitNeedsNoCategoryOfItsOwnButAnUnsplitEntryStillDoes() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(amount = "30.00", categoryId = null) }
        vm.save()
        assertTrue(FormError.CategoryMissing in vm.saved().errors)
        vm.update { it.splitOn() }
        vm.update { it.setLine(0) { l -> l.copy(categoryId = id(20), amount = "30.00") }.setLine(1) { l -> l.copy(categoryId = id(23), amount = "0.00") } }
        vm.save()
        // Two lines, one of them zero: the split is wrong, the missing category is not what is said.
        assertEquals(setOf(FormError.SplitsInvalid), vm.saved().errors)
    }

    @Test
    fun aMissingTotalIsSaidAboutTheAmountAndTheLinesAreCheckedToo() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.splitOn() }
        vm.save()
        val errors = vm.saved().errors
        assertTrue(FormError.AmountMissing in errors)
        assertTrue(FormError.SplitsInvalid in errors)
    }

    @Test
    fun savingASplitKeepsTheCategoryTheOwnerUsedLast() = runBlocking {
        memory.categories["expense"] = id(20)
        val vm = editor()
        vm.opened(EditorTarget.New())
        vm.update { it.copy(amount = "30.00", categoryId = null).splitOn() }
        vm.update { it.setLine(0) { l -> l.copy(categoryId = id(23), amount = "20.00") }.setLine(1) { l -> l.copy(categoryId = id(21), amount = "10.00") } }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals(id(20), memory.categories["expense"])
        assertEquals(id(1), memory.lastAccount)
    }

    @Test
    fun switchingToATransferDropsTheLinesAndSwitchingKindClearsTheirCategories() = runBlocking {
        val vm = editor()
        newSplit(vm, "30.00", Triple(20, "20.00", "a"), Triple(23, "10.00", "b"))
        vm.update { it.copy(mode = EntryMode.Income) }
        assertEquals(
            listOf(SplitLine(null, null, "20.00", "a"), SplitLine(null, null, "10.00", "b")),
            vm.lines(),
        )
        vm.update { it.copy(mode = EntryMode.Transfer) }
        assertNull(vm.state.value!!.form.splitLines)
        vm.update { it.copy(mode = EntryMode.Expense) }
        assertNull(vm.state.value!!.form.splitLines)
    }

    // ---- a split entry that exists

    @Test
    fun aSplitEntryOpensEditableWithItsLinesAndNoCategory() = runBlocking {
        val state = editor().opened(EditorTarget.Entry(id(11)))
        assertNull(state.readOnly)
        assertTrue(state.canDelete)
        assertFalse(state.isNew)
        assertNull(state.form.categoryId)
        assertEquals("30.00", state.form.amount)
        assertEquals(
            listOf(SplitLine(id(50), id(20), "20.00", "food"), SplitLine(id(51), id(21), "10.00", "")),
            state.form.splitLines,
        )
        assertEquals(listOf(EntryMode.Expense, EntryMode.Income), state.modes)
    }

    @Test
    fun anIncomeSplitOpensWithPositiveLines() = runBlocking {
        val state = editor().opened(EditorTarget.Entry(id(15)))
        assertEquals(EntryMode.Income, state.form.mode)
        assertEquals(listOf("30.00", "20.00"), state.form.splitLines!!.map { it.amount })
    }

    @Test
    fun savingASplitEntryAsItIsSendsNothing() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(11)))
        vm.save()
        assertTrue(vm.saved().done)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun changingOnlyThePayeeOfASplitSendsOnlyThePayee() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(11)))
        vm.update { it.copy(payee = "Bakery") }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("""{"payee":"Bakery"}""", body(rows().single()).toString())
    }

    @Test
    fun anEditedLineSendsAllLinesWithTheIdsOfTheSavedOnesAndKeepsTheirNotes() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(11)))
        vm.update { it.setLine(0) { l -> l.copy(amount = "25.00") }.setLine(1) { l -> l.copy(amount = "5.00") } }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("""{"splits":[${savedLine(50, 20, -2_500, "food")},${savedLine(51, 21, -500)}]}""", body(rows().single()).toString())
    }

    @Test
    fun aNewLineHasNoIdAndAChangedTotalGoesWithTheLines() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(11)))
        vm.update { it.copy(amount = "40.00").addLine() }
        vm.update { it.setLine(2) { l -> l.copy(categoryId = id(23), amount = "10.00") } }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals(
            """{"amount":{"amount":-4000,"currency":"USD"},"splits":[${savedLine(50, 20, -2_000, "food")},${savedLine(51, 21, -1_000)},${line(23, -1_000)}]}""",
            body(rows().single()).toString(),
        )
    }

    @Test
    fun aRemovedLineIsLeftOutOfWhatIsSent() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(11)))
        // Two lines is the fewest, so one is added before the second goes.
        vm.update { it.addLine() }
        vm.update { it.setLine(2) { l -> l.copy(categoryId = id(23), amount = "0.50") }.removeLine(1).setLine(0) { l -> l.copy(amount = "29.50") } }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("""{"splits":[${savedLine(50, 20, -2_950, "food")},${line(23, -50)}]}""", body(rows().single()).toString())
    }

    @Test
    fun unsplittingSendsTheFirstLinesCategoryAndANullForTheLines() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(11)))
        vm.update { it.splitOff() }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("""{"categoryId":"${id(20)}","splits":null}""", body(rows().single()).toString())
    }

    @Test
    fun unsplittingThenPickingACategoryWinsOverTheFirstLine() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(11)))
        vm.update { it.splitOff().copy(categoryId = id(23)) }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("""{"categoryId":"${id(23)}","splits":null}""", body(rows().single()).toString())
    }

    @Test
    fun splittingAnEntryThatHasOneCategorySendsNoCategoryAndNewLines() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(10)))
        vm.update { it.splitOn() }
        assertEquals(listOf(SplitLine(null, id(20), "", ""), SplitLine()), vm.lines())
        vm.update { it.setLine(0) { l -> l.copy(amount = "6.00") }.setLine(1) { l -> l.copy(categoryId = id(23), amount = "4.00", note = "tank") } }
        vm.save()
        assertTrue(vm.saved().done)
        assertEquals("""{"categoryId":null,"splits":[${line(20, -600)},${line(23, -400, "tank")}]}""", body(rows().single()).toString())
    }

    @Test
    fun changingTheKindOfASplitSendsTheLinesWithTheirNewSign() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(11)))
        vm.update { it.copy(mode = EntryMode.Income) }
        vm.update { it.setLine(0) { l -> l.copy(categoryId = id(22)) }.setLine(1) { l -> l.copy(categoryId = id(25)) } }
        vm.save()
        assertTrue(vm.saved().done)
        val sent = body(rows().single()).toString()
        assertTrue(sent.contains(""""kind":"income""""))
        assertTrue(sent.contains(""""amount":{"amount":3000,"currency":"USD"}"""))
        assertTrue(sent.contains(""""splits":[${savedLine(50, 22, 2_000, "food")},${savedLine(51, 25, 1_000)}]"""))
    }

    @Test
    fun aSplitEntryCanBeDeleted() = runBlocking {
        val vm = editor()
        vm.opened(EditorTarget.Entry(id(11)))
        vm.delete()
        assertTrue(vm.saved().done)
        assertEquals("delete", rows().single().action)
    }

    @Test
    fun aSplitThePhoneHasNoLinesForIsNotEditedBlind() = runBlocking {
        val vm = editor()
        val state = vm.opened(EditorTarget.Entry(id(14)))
        assertEquals(ReadOnly.Gone, state.readOnly)
        vm.save()
        vm.delete()
        assertFalse(vm.state.value!!.saving || vm.state.value!!.done)
        assertTrue(rows().isEmpty())
    }

    @Test
    fun aLineInAnArchivedCategoryStillShowsAndSavesAsItIs() = runBlocking {
        val vm = editor()
        val state = vm.opened(EditorTarget.Entry(id(16)))
        assertTrue(state.categories.any { it.id == id(24) && it.archived })
        assertEquals(id(24), state.form.splitLines!![1].categoryId)
        vm.save()
        assertTrue(vm.saved().done)
        assertTrue(rows().isEmpty())
    }

    // ---- drafts and fixes

    @Test
    fun theLinesComeBackForTheSameOpeningAfterTheAppIsEnded() = runBlocking {
        val vm = editor(handle)
        newSplit(vm, "30.00", Triple(20, "20.00", "typed"), Triple(23, "", ""))
        val typed = vm.state.value!!.form
        withTimeout(5_000) { while (handle.get<String>("editor")?.contains("typed") != true) kotlinx.coroutines.delay(10) }
        val back = editor(restarted()).opened(EditorTarget.New(), "s-new")
        // A different opening starts empty; the same one gets its lines back.
        assertNull(back.form.splitLines)
        val vm2 = editor(handle)
        vm2.open(EditorTarget.New(), vm.state.value!!.session)
        assertEquals(typed, withTimeout(5_000) { vm2.state.first { it != null }!! }.form)
    }

    @Test
    fun aRejectedSplitIsCorrectedWithItsLinesAndSentAgainInItsPlace() = runBlocking {
        val body = entryCreateBody(
            EntryValues("expense", id(1), null, "2026-10-22", -3_000, "USD", "Market", null, emptyList(), splits = listOf(SplitValues(null, id(20), -2_000, "a"), SplitValues(null, id(23), -1_000, null))),
        )
        val created = outbox.createEntry(ledger, body)
        val batch = outbox.takeBatch(ledger)
        outbox.settle(ledger, batch, listOf(rejected(created)))
        val vm = editor()
        val state = vm.opened(EditorTarget.Fix(created))
        assertNull(state.form.categoryId)
        assertEquals(listOf(SplitLine(null, id(20), "20.00", "a"), SplitLine(null, id(23), "10.00", "")), state.form.splitLines)
        vm.update { it.setLine(0) { l -> l.copy(amount = "15.00") }.setLine(1) { l -> l.copy(amount = "15.00") } }
        vm.save()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("create", row.action)
        assertTrue(row.body.contains(""""splits":[${line(20, -1_500, "a")},${line(23, -1_500)}]"""))
        assertNull(rows().find { it.id == batch.single().id })
    }

    @Test
    fun anUnsentSplitIsOpenedWithItsLinesAndAnEditChangesItsCreate() = runBlocking {
        val created = outbox.createEntry(
            ledger,
            entryCreateBody(EntryValues("expense", id(1), null, "2026-10-22", -3_000, "USD", "Market", null, emptyList(), splits = listOf(SplitValues(null, id(20), -2_000, null), SplitValues(null, id(23), -1_000, null)))),
        )
        val vm = editor()
        val state = vm.opened(EditorTarget.Entry(created))
        assertEquals(listOf("20.00", "10.00"), state.form.splitLines!!.map { it.amount })
        vm.update { it.splitOff() }
        vm.save()
        assertTrue(vm.saved().done)
        val row = rows().single()
        assertEquals("create", row.action)
        assertFalse(row.body.contains("splits"))
        assertTrue(row.body.contains(""""categoryId":"${id(20)}""""))
    }

    // ---- the real screen over the real view model

    @Test
    fun theRealScreenSplitsAnEntryFillsTheRestAndSavesIt() {
        val vm = editor()
        compose.setContent { Box(Modifier.requiredHeight(3000.dp)) { EditorScreen(EditorTarget.New(), "wiring", onClose = {}, viewModel = vm) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Split across categories").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasSetTextAction() and androidx.compose.ui.test.hasContentDescription("Amount")).performTextReplacement("30")
        compose.onNodeWithText("Split across categories").performClick()
        compose.onNode(hasTestTag("line-1-amount")).performTextReplacement("20")
        compose.onAllNodesWithText("Category")[0].performClick()
        compose.onNodeWithText("Food").performClick()
        compose.onAllNodesWithText("Category")[1].performClick()
        compose.onNodeWithText("Gas").performClick()
        compose.onAllNodesWithText("Fill the rest")[1].performClick()
        compose.waitUntil(5_000) { vm.state.value?.form?.splitLines?.get(1)?.amount == "10.00" }
        compose.onNodeWithText("All assigned").assertExists()
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { runBlocking { rows().isNotEmpty() } }
        val sent = runBlocking { rows().single().body }
        assertTrue(sent, sent.contains(""""categoryId":null"""))
        assertTrue(sent, sent.contains(""""splits":[${line(20, -2_000)},${line(23, -1_000)}]"""))
    }

    @Test
    fun theRealScreenOpensAWebMadeSplitForEditingAndTheSwitchIsOn() {
        val vm = editor()
        compose.setContent { Box(Modifier.requiredHeight(3000.dp)) { EditorScreen(EditorTarget.Entry(id(11)), "wiring", onClose = {}, viewModel = vm) } }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Line 2").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasTestTag("line-1-amount")).performTextReplacement("25")
        compose.onNode(hasTestTag("line-2-amount")).performTextReplacement("5")
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { runBlocking { rows().isNotEmpty() } }
        assertEquals("""{"splits":[${savedLine(50, 20, -2_500, "food")},${savedLine(51, 21, -500)}]}""", runBlocking { body(rows().single()).toString() })
    }
}
