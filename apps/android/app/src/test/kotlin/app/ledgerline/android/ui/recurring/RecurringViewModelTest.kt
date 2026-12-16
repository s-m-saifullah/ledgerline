package app.ledgerline.android.ui.recurring

import androidx.lifecycle.SavedStateHandle
import app.ledgerline.android.drafts.keysDraft
import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.online.Online
import app.ledgerline.android.online.OnlineReader
import app.ledgerline.android.online.OnlineWriter
import app.ledgerline.android.online.RecurringWrites
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.testing.OnlineHarness
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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

private val KeyPattern = Regex("^[A-Za-z0-9._:-]{8,128}$")
private const val Base = "/api/v1/ledgers/ledger-a"

/** The Recurring screen's reads and writes: what is asked of the server, what the screen shows meanwhile and after. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecurringViewModelTest {
    private val harness = OnlineHarness()
    private lateinit var model: RecurringViewModel
    private val watching = mutableListOf<Job>()
    private val rent = recurringRule()
    private val saved = SavedStateHandle()

    private fun problem(status: Int, detail: String) =
        harness.json(status, """{"type":"about:blank","title":"x","status":$status,"detail":"$detail","errors":[]}""")

    /** A new view model (the screen opened again), with its own reader and writer: for the tests whose server is not there. */
    private fun restart(reader: OnlineReader = harness.reader(), writer: OnlineWriter = harness.writer()) {
        watching.forEach { it.cancel() }
        watching.clear()
        model = RecurringViewModel(reader, harness.database.reads(), RecurringWrites(writer), saved)
        watch { model.rules.collect { } }
        watch { model.sheet.collect { } }
    }

    /** Nothing more arrives: what was asked before is drained first, because the harness hands out queued requests. */
    private fun assertNothingSent() {
        while (!harness.quiet()) Unit
        assertTrue(writes().isEmpty())
    }

    private fun reads() = harness.recorded.filter { it.method == "GET" && it.target == "$Base/recurring-rules" }
    private fun runReads() = harness.recorded.filter { it.method == "GET" && it.target.endsWith("/runs") }
    private fun writes() = harness.recorded.filter { it.method != "GET" }

    @Before
    fun open() {
        harness.open()
        harness.recurringRoutes(rulesJson(rent))
        harness.route("^$Base/recurring-rules/rule-1/runs$") { harness.json(200, runsJson(recurringRun(id = "run-2", date = "2026-10-01"), recurringRun(id = "run-1", date = "2026-09-01", status = "attention", reason = "No rate"))) }
        model = RecurringViewModel(harness.reader(), harness.database.reads(), RecurringWrites(harness.writer()), saved)
        harness.pulled("2026-10-25T10:00:00.000Z")
        watch { model.rules.collect { } }
        watch { model.sheet.collect { } }
        harness.until { model.rules.value is Online.Ready }
    }

    @After
    fun close() {
        watching.forEach { it.cancel() }
        harness.close()
    }

    private fun watch(block: suspend () -> Unit) {
        watching += CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).launch { block() }
    }

    private fun data() = (model.rules.value as Online.Ready).value

    private fun opened() {
        model.open(rent)
        watch { model.runs.collect { } }
        harness.until { model.runs.value is Online.Ready }
    }

    // What is read.

    @Test
    fun theScreenReadsTheRulesAndTheLedgersTimeZoneAndRole() {
        assertEquals(listOf(rent), data().rules)
        assertEquals("America/Chicago", data().timeZone)
        assertTrue(data().canWrite)
    }

    @Test
    fun aViewerCannotWrite() {
        harness.recurringRoutes(rulesJson(rent), ledgersJson(role = "viewer"))
        model.retry()
        harness.until { !data().canWrite }
    }

    @Test
    fun aLedgerWithNoTimeZoneYetHasNone() {
        harness.recurringRoutes(rulesJson(rent), ledgersJson(timeZone = null))
        model.retry()
        harness.until { data().timeZone == null }
    }

    @Test
    fun noConnectionShowsOffline() {
        restart(reader = harness.reader(harness.closedOrigin()))
        harness.until { model.rules.value == Online.Offline }
    }

    @Test
    fun retryReadsTheRulesAgain() {
        val before = reads().size
        harness.recurringRoutes(rulesJson(rent, recurringRule(id = "rule-2", title = "Salary")))
        model.retry()
        harness.until { reads().size > before && (model.rules.value as? Online.Ready)?.value?.rules?.size == 2 }
    }

    @Test
    fun aServerErrorShowsFailed() {
        harness.route("^$Base/recurring-rules$") { harness.json(500, "{}") }
        model.retry()
        harness.until { model.rules.value == Online.Failed }
    }

    @Test
    fun accountNamesComeFromThePhonesOwnCopy() {
        runBlocking { MirrorStore(harness.database).putAccount(AccountRow("ledger-a", "acct-1", 1, Stamp, Stamp, null, "Everyday", "bank", "USD", 0, "USD", null, null, null, null, null, null, null, null)) }
        watch { model.accountNames.collect { } }
        harness.until { model.accountNames.value == mapOf("acct-1" to "Everyday") }
    }

    // The sheet.

    @Test
    fun openingARuleShowsItsSheetAndReadsItsRuns() {
        opened()
        assertEquals(RuleSheetUi("rule-1"), model.sheet.value)
        assertEquals(2, (model.runs.value as Online.Ready).value.size)
        assertEquals(1, runReads().size)
    }

    @Test
    fun closingTheSheetForgetsIt() {
        opened()
        model.close()
        assertNull(model.sheet.value)
    }

    @Test
    fun aSheetCannotBeClosedWhileAWriteIsOut() {
        opened()
        harness.delayMillis = 400
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(recurringRule(paused = true, pausedReason = "manual", version = 5))) }
        model.togglePaused()
        assertTrue(model.sheet.value!!.busy)
        model.close()
        assertEquals("rule-1", model.sheet.value?.ruleId)
        harness.until { model.sheet.value == null }
    }

    // Pause and resume.

    @Test
    fun pausingAnActiveRuleSendsPauseWithItsVersionAndAKey() {
        opened()
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(recurringRule(paused = true, pausedReason = "manual", version = 5))) }
        model.togglePaused()
        harness.until { model.sheet.value == null }
        val sent = writes().single()
        assertEquals("$Base/recurring-rules/rule-1/pause", sent.target)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertEquals("""{"expectedVersion":4}""", sent.body)
    }

    @Test
    fun resumingAPausedRuleSendsResume() {
        harness.recurringRoutes(rulesJson(recurringRule(paused = true, pausedReason = "manual", version = 7)))
        model.retry()
        harness.until { data().rules.single().paused }
        model.open(data().rules.single())
        harness.route("^$Base/recurring-rules/rule-1/resume$") { harness.json(200, recurringRuleJson(recurringRule(version = 8))) }
        model.togglePaused()
        harness.until { model.sheet.value == null }
        val sent = writes().single()
        assertEquals("$Base/recurring-rules/rule-1/resume", sent.target)
        assertEquals("""{"expectedVersion":7}""", sent.body)
    }

    @Test
    fun aPauseThatWentThroughReadsTheRulesAgain() {
        opened()
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(recurringRule(paused = true, version = 5))) }
        val before = reads().size
        harness.recurringRoutes(rulesJson(recurringRule(paused = true, pausedReason = "manual", version = 5)))
        model.togglePaused()
        harness.until { reads().size > before && data().rules.single().paused }
    }

    @Test
    fun aPauseThatCouldNotBeSentKeepsTheSheetAndSaysWhy() {
        restart(writer = harness.writer(harness.closedOrigin()))
        harness.until { model.rules.value is Online.Ready }
        opened()
        model.togglePaused()
        harness.until { model.sheet.value?.busy == false }
        assertEquals(RuleSheetUi("rule-1", error = WriteError.Offline), model.sheet.value)
    }

    @Test
    fun theSameChangeSentAgainKeepsItsKeyAndAChangedOneDoesNot() {
        opened()
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(500, "{}") }
        model.togglePaused()
        harness.until { model.sheet.value?.busy == false }
        model.togglePaused()
        harness.until { writes().size == 2 && model.sheet.value?.busy == false }
        assertEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
        // After the rule moved to another version the same tap is another change.
        harness.recurringRoutes(rulesJson(recurringRule(version = 9)))
        model.retry()
        harness.until { data().rules.single().version == 9 }
        model.open(data().rules.single())
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(500, "{}") }
        model.togglePaused()
        harness.until { writes().size == 3 && model.sheet.value?.busy == false }
        assertNotEquals(writes()[0].idempotencyKey, writes()[2].idempotencyKey)
    }

    @Test
    fun aRuleThatChangedElsewhereShowsTheServersSentenceAndIsReadAgain() {
        opened()
        harness.route("^$Base/recurring-rules/rule-1/pause$") { problem(409, "This rule changed somewhere else.") }
        val before = reads().size
        model.togglePaused()
        harness.until { model.sheet.value?.error != null && reads().size > before }
        assertEquals(WriteError.Rejected("This rule changed somewhere else."), model.sheet.value?.error)
    }

    @Test
    fun aViewersWriteIsForbidden() {
        opened()
        harness.route("^$Base/recurring-rules/rule-1/pause$") { problem(403, "no") }
        model.togglePaused()
        harness.until { model.sheet.value?.error != null }
        assertEquals(WriteError.Forbidden, model.sheet.value?.error)
    }

    @Test
    fun aSecondTapWhileTheFirstIsOutSendsNothingMore() {
        opened()
        harness.delayMillis = 300
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(recurringRule(paused = true, version = 5))) }
        model.togglePaused()
        model.togglePaused()
        harness.until { model.sheet.value == null }
        assertEquals(1, writes().size)
    }

    @Test
    fun withNoSheetOpenNothingIsSent() {
        model.togglePaused()
        model.confirmDelete()
        assertNothingSent()
    }

    // Delete.

    @Test
    fun deleteAsksFirstAndSendsNothingUntilConfirmed() {
        opened()
        model.askDelete()
        assertTrue(model.sheet.value!!.askDelete)
        assertTrue(writes().isEmpty())
        model.dismissDelete()
        assertFalse(model.sheet.value!!.askDelete)
    }

    @Test
    fun confirmingWithoutHavingAskedSendsNothing() {
        opened()
        model.confirmDelete()
        assertNothingSent()
    }

    @Test
    fun aConfirmedDeleteSendsTheVersionClosesTheSheetAndReadsAgain() {
        opened()
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(204, "") }
        val before = reads().size
        harness.recurringRoutes(rulesJson())
        model.askDelete()
        model.confirmDelete()
        harness.until { model.sheet.value == null && reads().size > before && data().rules.isEmpty() }
        val sent = writes().single()
        assertEquals("DELETE", sent.method)
        assertEquals("""{"expectedVersion":4}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
    }

    @Test
    fun aDeleteThatFailedKeepsTheSheetAndStepsTheQuestionAside() {
        opened()
        harness.route("^$Base/recurring-rules/rule-1$") { problem(409, "Gone.") }
        model.askDelete()
        model.confirmDelete()
        harness.until { model.sheet.value?.error != null }
        assertEquals(RuleSheetUi("rule-1", error = WriteError.Rejected("Gone."), askDelete = false), model.sheet.value)
    }

    // Skip.

    @Test
    fun skippingAnOccurrenceSendsItsVersionAndReadsTheRunsAndRulesAgain() {
        opened()
        val attention = (model.runs.value as Online.Ready).value.first { it.status == "attention" }
        harness.route("^$Base/recurring-runs/run-1/skip$") { harness.json(200, recurringRunJson(recurringRun(id = "run-1", status = "skipped", version = 2))) }
        val runsBefore = runReads().size
        val rulesBefore = reads().size
        model.skip(attention)
        harness.until { runReads().size > runsBefore && reads().size > rulesBefore && model.sheet.value?.busy == false }
        val sent = writes().single()
        assertEquals("$Base/recurring-runs/run-1/skip", sent.target)
        assertEquals("""{"expectedVersion":1}""", sent.body)
        assertTrue(KeyPattern.matches(sent.idempotencyKey.orEmpty()))
        assertNull(model.sheet.value?.error)
    }

    @Test
    fun anOccurrenceThatDoesNotNeedAttentionIsNeverSkipped() {
        opened()
        model.skip(recurringRun(id = "run-2", status = "created"))
        assertNothingSent()
    }

    @Test
    fun aSkipThatFailedSaysWhyAndKeepsTheSheet() {
        opened()
        harness.route("^$Base/recurring-runs/run-1/skip$") { problem(404, "That occurrence is gone.") }
        model.skip(recurringRun(id = "run-1", status = "attention"))
        harness.until { model.sheet.value?.error != null }
        assertEquals(WriteError.Rejected("That occurrence is gone."), model.sheet.value?.error)
    }

    // What the guards and the keys are for.

    private fun twoRules() {
        harness.recurringRoutes(rulesJson(rent, recurringRule(id = "rule-2", title = "Salary")))
        harness.route("^$Base/recurring-rules/rule-2/runs$") { harness.json(200, runsJson(recurringRun(id = "run-7", ruleId = "rule-2"))) }
        model.retry()
        harness.until { (model.rules.value as? Online.Ready)?.value?.rules?.size == 2 }
    }

    @Test
    fun theLedgerIsTheOneTheRulesWereReadFor() {
        val other = app.ledgerline.api.LedgerSummary("ledger-b", "Other", "USD", null, 1, "viewer")
        val mine = app.ledgerline.api.LedgerSummary("ledger-a", "Personal", "USD", "Europe/Paris", 1, "owner")
        harness.recurringRoutes(rulesJson(rent), app.ledgerline.api.ApiJson.encodeToString(app.ledgerline.api.LedgerList.serializer(), app.ledgerline.api.LedgerList(listOf(other, mine))))
        model.retry()
        harness.until { data().timeZone == "Europe/Paris" }
        assertTrue(data().canWrite)
    }

    @Test
    fun theRunsAreThoseOfTheRuleThatWasOpened() {
        twoRules()
        model.open(data().rules.last())
        watch { model.runs.collect { } }
        harness.until { (model.runs.value as? Online.Ready)?.value?.firstOrNull()?.id == "run-7" }
    }

    @Test
    fun anotherRuleCannotBeOpenedWhileAWriteIsOut() {
        twoRules()
        opened()
        harness.delayMillis = 400
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(recurringRule(paused = true, version = 5))) }
        model.togglePaused()
        model.open(data().rules.last())
        assertEquals("rule-1", model.sheet.value?.ruleId)
        harness.until { model.sheet.value == null }
    }

    @Test
    fun theDeleteQuestionCannotBeAskedWhileAWriteIsOut() {
        opened()
        harness.delayMillis = 400
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(recurringRule(paused = true, version = 5))) }
        model.togglePaused()
        model.askDelete()
        assertFalse(model.sheet.value!!.askDelete)
        harness.until { model.sheet.value == null }
    }

    @Test
    fun askingToDeleteTakesAnOldErrorAway() {
        opened()
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(500, "{}") }
        model.togglePaused()
        harness.until { model.sheet.value?.error != null }
        model.askDelete()
        assertEquals(RuleSheetUi("rule-1", askDelete = true), model.sheet.value)
    }

    @Test
    fun aNewSendTakesAnOldErrorAwayWhileItIsOut() {
        opened()
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(500, "{}") }
        model.togglePaused()
        harness.until { model.sheet.value?.error != null }
        harness.delayMillis = 400
        model.togglePaused()
        assertEquals(RuleSheetUi("rule-1", busy = true), model.sheet.value)
        harness.until { model.sheet.value?.busy == false }
    }

    @Test
    fun anOccurrenceCannotBeSkippedWithNoSheetOpen() {
        model.skip(recurringRun(id = "run-1", status = "attention"))
        assertNothingSent()
    }

    @Test
    fun aSecondSkipWhileTheFirstIsOutSendsNothingMore() {
        opened()
        harness.delayMillis = 300
        harness.route("^$Base/recurring-runs/run-1/skip$") { harness.json(200, recurringRunJson(recurringRun(id = "run-1", status = "skipped", version = 2))) }
        val attention = recurringRun(id = "run-1", status = "attention")
        model.skip(attention)
        model.skip(attention)
        harness.until { model.sheet.value?.busy == false }
        assertEquals(1, writes().size)
    }

    @Test
    fun aPauseAndADeleteThatFailedAreTwoChangesWithTwoKeys() {
        opened()
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(500, "{}") }
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(500, "{}") }
        model.togglePaused()
        harness.until { model.sheet.value?.error != null }
        model.askDelete()
        model.confirmDelete()
        harness.until { writes().size == 2 && model.sheet.value?.busy == false }
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun theSameDeleteOfTwoRulesAtOneVersionHasTwoKeys() {
        twoRules()
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(500, "{}") }
        harness.route("^$Base/recurring-rules/rule-2$") { harness.json(500, "{}") }
        model.open(data().rules.first())
        model.askDelete()
        model.confirmDelete()
        harness.until { writes().size == 1 && model.sheet.value?.busy == false }
        model.open(data().rules.last())
        model.askDelete()
        model.confirmDelete()
        harness.until { writes().size == 2 && model.sheet.value?.busy == false }
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun aSkipThatFailedAndIsSentAgainKeepsItsKey() {
        opened()
        harness.route("^$Base/recurring-runs/run-1/skip$") { harness.json(500, "{}") }
        val attention = recurringRun(id = "run-1", status = "attention")
        model.skip(attention)
        harness.until { model.sheet.value?.error != null }
        model.skip(attention)
        harness.until { writes().size == 2 && model.sheet.value?.busy == false }
        assertEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun aWriteThatWentThroughForgetsItsKeyEvenInTheKeptState() {
        opened()
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(500, "{}") }
        model.togglePaused()
        harness.until { model.sheet.value?.error != null }
        assertEquals(1, keysDraft(saved).load()?.size)
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(recurringRule(paused = true, version = 5))) }
        model.togglePaused()
        harness.until { model.sheet.value == null }
        assertNull(keysDraft(saved).load())
    }

    @Test
    fun aKeyKeptBeforeAndroidEndedTheAppIsUsedAgain() {
        opened()
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(500, "{}") }
        model.togglePaused()
        harness.until { model.sheet.value?.error != null }
        restart()
        harness.until { model.rules.value is Online.Ready }
        opened()
        model.togglePaused()
        harness.until { writes().size == 2 && model.sheet.value?.busy == false }
        assertEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun theSamePauseOfTwoRulesAtOneVersionHasTwoKeys() {
        twoRules()
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(500, "{}") }
        harness.route("^$Base/recurring-rules/rule-2/pause$") { harness.json(500, "{}") }
        model.open(data().rules.first())
        model.togglePaused()
        harness.until { writes().size == 1 && model.sheet.value?.busy == false }
        model.open(data().rules.last())
        model.togglePaused()
        harness.until { writes().size == 2 && model.sheet.value?.busy == false }
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }

    @Test
    fun twoOccurrencesSkippedAndRefusedHaveTwoKeys() {
        opened()
        harness.route("^$Base/recurring-runs/run-1/skip$") { harness.json(500, "{}") }
        harness.route("^$Base/recurring-runs/run-3/skip$") { harness.json(500, "{}") }
        model.skip(recurringRun(id = "run-1", status = "attention"))
        harness.until { writes().size == 1 && model.sheet.value?.busy == false }
        model.skip(recurringRun(id = "run-3", status = "attention"))
        harness.until { writes().size == 2 && model.sheet.value?.busy == false }
        assertNotEquals(writes()[0].idempotencyKey, writes()[1].idempotencyKey)
    }
}
