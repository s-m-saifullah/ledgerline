package app.ledgerline.android.online

import app.ledgerline.api.CreateRecurringRule
import app.ledgerline.api.ExpectedVersion
import app.ledgerline.api.RecurringRule
import app.ledgerline.api.RecurringRun
import app.ledgerline.api.UpdateRecurringRule
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Making, editing, pausing, resuming and deleting a recurring rule, and skipping one occurrence (ADR 0043, recurring PRs). Each is one
 * idempotent REST call with the caller's key and the version the phone read. Rules are read online and never kept on the
 * phone, so there is no mirror to update: the screen reads them again after a write.
 */
@Singleton
class RecurringWrites @Inject constructor(private val writer: OnlineWriter) {
    /** Makes a rule; the server makes the occurrences already due at once (at most 100), so a repeat must carry the key it had. */
    suspend fun create(ledgerId: String, key: String, body: CreateRecurringRule): Written<RecurringRule> =
        writer.write { createRule(ledgerId, key, body) }

    /** Edits a rule with the version the phone read; only occurrences not yet made change. */
    suspend fun update(ledgerId: String, ruleId: String, key: String, body: UpdateRecurringRule): Written<RecurringRule> =
        writer.write { updateRule(ledgerId, ruleId, key, body) }

    suspend fun pause(ledgerId: String, ruleId: String, key: String, expectedVersion: Int): Written<RecurringRule> =
        writer.write { pauseRule(ledgerId, ruleId, key, ExpectedVersion(expectedVersion)) }

    suspend fun resume(ledgerId: String, ruleId: String, key: String, expectedVersion: Int): Written<RecurringRule> =
        writer.write { resumeRule(ledgerId, ruleId, key, ExpectedVersion(expectedVersion)) }

    suspend fun delete(ledgerId: String, ruleId: String, key: String, expectedVersion: Int): Written<Unit> =
        writer.write { deleteRule(ledgerId, ruleId, key, ExpectedVersion(expectedVersion)) }

    suspend fun skip(ledgerId: String, runId: String, key: String, expectedVersion: Int): Written<RecurringRun> =
        writer.write { skipRun(ledgerId, runId, key, ExpectedVersion(expectedVersion)) }
}
