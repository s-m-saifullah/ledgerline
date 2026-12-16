package app.ledgerline.android.ui.budgets

import app.ledgerline.android.online.BudgetWrites
import app.ledgerline.android.online.Online
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import app.ledgerline.api.BudgetCopyResult
import app.ledgerline.api.BudgetMonth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.YearMonth

private val KeyPattern = Regex("^[A-Za-z0-9._:-]{8,128}$")

/** Copy from last month: what is sent, what the screen shows while it waits and after, and what reloads. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BudgetCopyViewModelTest {
    private val harness = OnlineHarness()
    private lateinit var model: BudgetsViewModel
    private lateinit var watching: Job
    private val now = YearMonth.now()
    private val last = now.minusMonths(1).toString()
    private val copyPath = """^/api/v1/ledgers/ledger-a/budgets/copy$"""

    // An empty month: categories with no budget, as the screen shows it with the button.
    private val empty get() = budgetMonth(now.toString(), listOf(budgetLine("Food", null, 400, month = now.toString()), budgetLine("Fun", null, 0, month = now.toString())))

    private fun created(count: Int) = ApiJson.encodeToString(
        BudgetCopyResult.serializer(),
        BudgetCopyResult((1..count).map { budgetLine("Food$it", 10_000, 0, month = now.toString()).budget!! }),
    )

    private fun problem(status: Int, detail: String) =
        harness.json(status, """{"type":"about:blank","title":"x","status":$status,"detail":"$detail","errors":[]}""")

    private fun reads() = harness.recorded.filter { it.method == "GET" && it.target.startsWith("/api/v1/ledgers/ledger-a/budgets?") }
    private fun writes() = harness.recorded.filter { it.method != "GET" }

    @Before
    fun open() {
        harness.open()
        harness.route("""^/api/v1/ledgers/ledger-a/budgets\?month=.*""") { harness.json(200, ApiJson.encodeToString(BudgetMonth.serializer(), empty)) }
        model = BudgetsViewModel(harness.reader(), harness.database.reads(), BudgetWrites(harness.writer()))
        harness.pulled("2026-10-25T10:00:00.000Z")
        // The screen collects the month while it shows, and collecting is what starts the read.
        watching = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch { model.budgets.collect { } }
        harness.until { model.budgets.value is Online.Ready }
    }

    @After
    fun close() {
        watching.cancel()
        harness.close()
    }

    private fun copy() {
        model.copyFromPrevious()
        harness.until { !model.copy.value.copying }
    }

    @Test
    fun theCopyAsksForTheMonthBeforeTheOneOnScreenAndIsSentOnceWithAKey() {
        harness.route(copyPath) { harness.json(201, created(2)) }
        copy()
        val sent = writes().single()
        assertEquals("POST", sent.method)
        assertEquals("/api/v1/ledgers/ledger-a/budgets/copy", sent.target)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertEquals("""{"fromMonth":"$last","toMonth":"$now"}""", sent.body)
    }

    @Test
    fun anotherMonthOnScreenCopiesFromTheOneBeforeIt() {
        harness.route(copyPath) { harness.json(201, created(1)) }
        model.previous()
        harness.until { model.budgets.value is Online.Ready }
        copy()
        assertEquals("""{"fromMonth":"${now.minusMonths(2)}","toMonth":"${now.minusMonths(1)}"}""", writes().single().body)
    }

    @Test
    fun aCopyThatCreatedBudgetsLeavesNoMessageAndReadsTheMonthAgain() {
        harness.route(copyPath) { harness.json(201, created(3)) }
        val readsBefore = reads().size
        copy()
        harness.until { reads().size > readsBefore }
        assertEquals(CopyUi(), model.copy.value)
    }

    @Test
    fun aCopyThatFoundNothingSaysSoAndReadsTheMonthAgainToo() {
        harness.route(copyPath) { harness.json(201, created(0)) }
        val readsBefore = reads().size
        copy()
        harness.until { reads().size > readsBefore }
        assertEquals(CopyUi(nothing = true), model.copy.value)
    }

    @Test
    fun theButtonShowsCopyingWhileItWaitsAndASecondTapSendsNothingMore() {
        harness.delayMillis = 300
        harness.route(copyPath) { harness.json(201, created(1)) }
        model.copyFromPrevious()
        assertTrue(model.copy.value.copying)
        model.copyFromPrevious()
        harness.until { !model.copy.value.copying }
        assertEquals(1, writes().size)
    }

    @Test
    fun anOfflinePhoneSaysSoAndCanTryAgain() {
        model = BudgetsViewModel(harness.reader(), harness.database.reads(), BudgetWrites(harness.writer(harness.closedOrigin())))
        copy()
        assertEquals(CopyUi(error = WriteError.Offline), model.copy.value)
    }

    @Test
    fun aViewerIsToldTheyCannotChangeBudgets() {
        harness.route(copyPath) { problem(403, "no") }
        copy()
        assertEquals(WriteError.Forbidden, model.copy.value.error)
    }

    @Test
    fun aServerErrorIsAFailure() {
        harness.route(copyPath) { problem(500, "boom") }
        copy()
        assertEquals(WriteError.Failed, model.copy.value.error)
        assertFalse(model.copy.value.nothing)
    }

    @Test
    fun theServersOwnSentenceIsShown() {
        harness.route(copyPath) { problem(400, "Choose two different months.") }
        copy()
        assertEquals(WriteError.Rejected("Choose two different months."), model.copy.value.error)
    }

    @Test
    fun aMonthThatChangedElsewhereShowsTheServersSentenceAndIsReadAgain() {
        harness.route(copyPath) { problem(409, "This budget changed. Reload and edit it.") }
        val readsBefore = reads().size
        copy()
        assertEquals(WriteError.Rejected("This budget changed. Reload and edit it."), model.copy.value.error)
        harness.until { reads().size > readsBefore }
    }

    @Test
    fun aNewTryClearsTheLastError() {
        harness.route(copyPath) { problem(500, "boom") }
        copy()
        harness.route(copyPath) { harness.json(201, created(1)) }
        copy()
        assertEquals(CopyUi(), model.copy.value)
    }

    @Test
    fun aRepeatedCopyOfTheSameMonthsReusesItsKey() {
        harness.route(copyPath) { problem(500, "boom") }
        copy()
        copy()
        val keys = writes().map { it.idempotencyKey }
        assertEquals(2, keys.size)
        assertEquals(keys[0], keys[1])
    }

    @Test
    fun aSuccessForgetsTheKeySoALaterCopyIsANewRequest() {
        harness.route(copyPath) { harness.json(201, created(1)) }
        copy()
        copy()
        val keys = writes().map { it.idempotencyKey }
        assertEquals(2, keys.size)
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun anotherMonthGetsAnotherKeyAndAClearButton() {
        harness.route(copyPath) { problem(500, "boom") }
        copy()
        model.previous()
        assertEquals(CopyUi(), model.copy.value)
        harness.until { model.budgets.value is Online.Ready }
        copy()
        val keys = writes().map { it.idempotencyKey }
        assertEquals(2, keys.size)
        assertNotEquals(keys[0], keys[1])
    }

    @Test
    fun theNextMonthAlsoStartsWithAClearButton() {
        harness.route(copyPath) { problem(500, "boom") }
        copy()
        model.next()
        assertEquals(CopyUi(), model.copy.value)
    }

    @Test
    fun aCopyAnsweredAfterTheMonthChangedLeavesTheNewMonthsButtonAlone() {
        harness.delayMillis = 300
        harness.route(copyPath) { problem(500, "boom") }
        model.copyFromPrevious()
        model.previous()
        // The answer comes 300 ms later, after the month has changed.
        Thread.sleep(600)
        assertNull(model.copy.value.error)
        assertFalse(model.copy.value.copying)
    }
}
