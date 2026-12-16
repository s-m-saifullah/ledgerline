package app.ledgerline.android.online

import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.CreateRecurringRule
import app.ledgerline.api.Money
import app.ledgerline.api.UpdateRecurringRule
import app.ledgerline.android.ui.recurring.recurringRule
import app.ledgerline.android.ui.recurring.recurringRuleJson
import app.ledgerline.android.ui.recurring.recurringRun
import app.ledgerline.android.ui.recurring.recurringRunJson
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private val Base = "/api/v1/ledgers/ledger-a"

/** Pausing, resuming, deleting a rule and skipping one occurrence: one idempotent call each, with the version the phone read. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecurringWritesTest {
    private val harness = OnlineHarness()

    @Before
    fun open() = harness.open()

    @After
    fun close() = harness.close()

    private fun writes() = RecurringWrites(harness.writer())

    private fun problem(status: Int, detail: String) =
        harness.json(status, """{"type":"about:blank","title":"x","status":$status,"detail":"$detail","errors":[]}""")

    private val rentBody = CreateRecurringRule(
        "Rent", "expense", "acct-1", null, "cat-1", Money(-120_000, "USD"), null, null, null, null, null,
        frequency = "month", interval = 1, startDate = "2026-11-01", endDate = null,
    )

    @Test
    fun makingARulePostsItsBodyWithTheKeyAndReturnsTheRule() {
        harness.route("^$Base/recurring-rules$") { harness.json(201, recurringRuleJson(recurringRule(version = 1))) }
        val result = runBlocking { writes().create("ledger-a", "rec-key-0010", rentBody) }
        assertEquals(Written.Done(recurringRule(version = 1)), result)
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals("$Base/recurring-rules", sent.target)
        assertEquals("rec-key-0010", sent.idempotencyKey)
        assertTrue(sent.body.startsWith("""{"title":"Rent","kind":"expense","accountId":"acct-1","toAccountId":null"""))
    }

    @Test
    fun editingARulePatchesItsBodyWithTheVersion() {
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(200, recurringRuleJson(recurringRule(version = 5))) }
        val body = with(rentBody) { UpdateRecurringRule(title, kind, accountId, toAccountId, categoryId, amount, receivedAmount, bonus, fee, payee, note, tagIds, frequency, interval, startDate, endDate, 4) }
        val result = runBlocking { writes().update("ledger-a", "rule-1", "rec-key-0011", body) }
        assertEquals(Written.Done(recurringRule(version = 5)), result)
        val sent = harness.recorded.single()
        assertEquals("PATCH", sent.method)
        assertEquals("rec-key-0011", sent.idempotencyKey)
        assertTrue(sent.body.endsWith(""","expectedVersion":4}"""))
    }

    @Test
    fun aRuleTheServerRefusesCarriesItsSentence() {
        harness.route("^$Base/recurring-rules$") { problem(409, "Set the ledger time zone first.") }
        assertEquals(Written.Rejected(409, "Set the ledger time zone first."), runBlocking { writes().create("ledger-a", "rec-key-0012", rentBody) })
    }

    @Test
    fun pausingPostsTheVersionWithTheKeyAndReturnsTheRule() {
        harness.route("^$Base/recurring-rules/rule-1/pause$") { harness.json(200, recurringRuleJson(recurringRule(paused = true, pausedReason = "manual", version = 5))) }
        val result = runBlocking { writes().pause("ledger-a", "rule-1", "rec-key-0001", 4) }
        assertEquals(Written.Done(recurringRule(paused = true, pausedReason = "manual", version = 5)), result)
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals("$Base/recurring-rules/rule-1/pause", sent.target)
        assertEquals("rec-key-0001", sent.idempotencyKey)
        assertEquals("""{"expectedVersion":4}""", sent.body)
    }

    @Test
    fun resumingPostsToResume() {
        harness.route("^$Base/recurring-rules/rule-1/resume$") { harness.json(200, recurringRuleJson(recurringRule(version = 6))) }
        val result = runBlocking { writes().resume("ledger-a", "rule-1", "rec-key-0002", 5) }
        assertTrue(result is Written.Done)
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals("$Base/recurring-rules/rule-1/resume", sent.target)
        assertEquals("""{"expectedVersion":5}""", sent.body)
    }

    @Test
    fun deletingSendsTheVersionAndTakesA204() {
        harness.route("^$Base/recurring-rules/rule-1$") { harness.json(204, "") }
        val result = runBlocking { writes().delete("ledger-a", "rule-1", "rec-key-0003", 4) }
        assertEquals(Written.Done(Unit), result)
        val sent = harness.recorded.single()
        assertEquals("DELETE", sent.method)
        assertEquals("rec-key-0003", sent.idempotencyKey)
        assertEquals("""{"expectedVersion":4}""", sent.body)
    }

    @Test
    fun skippingAnOccurrencePostsToItsRun() {
        harness.route("^$Base/recurring-runs/run-9/skip$") { harness.json(200, recurringRunJson(recurringRun(id = "run-9", status = "skipped", version = 2))) }
        val result = runBlocking { writes().skip("ledger-a", "run-9", "rec-key-0004", 1) }
        assertEquals(Written.Done(recurringRun(id = "run-9", status = "skipped", version = 2)), result)
        val sent = harness.recorded.single()
        assertEquals("POST", sent.method)
        assertEquals("$Base/recurring-runs/run-9/skip", sent.target)
        assertEquals("rec-key-0004", sent.idempotencyKey)
        assertEquals("""{"expectedVersion":1}""", sent.body)
    }

    @Test
    fun aRefusalCarriesTheServersSentence() {
        harness.route("^$Base/recurring-rules/rule-1/pause$") { problem(409, "This rule changed somewhere else.") }
        val result = runBlocking { writes().pause("ledger-a", "rule-1", "rec-key-0005", 4) }
        assertEquals(Written.Rejected(409, "This rule changed somewhere else."), result)
    }

    @Test
    fun aViewerIsForbidden() {
        harness.route("^$Base/recurring-rules/rule-1$") { problem(403, "no") }
        assertEquals(Written.Forbidden, runBlocking { writes().delete("ledger-a", "rule-1", "rec-key-0006", 4) })
    }

    @Test
    fun noConnectionIsOffline() {
        val offline = RecurringWrites(harness.writer(harness.closedOrigin()))
        assertEquals(Written.Offline, runBlocking { offline.resume("ledger-a", "rule-1", "rec-key-0007", 4) })
    }
}
