package app.ledgerline.android.ui.recurring

import app.ledgerline.android.testing.OnlineHarness
import app.ledgerline.api.ApiJson
import app.ledgerline.api.LedgerList
import app.ledgerline.api.LedgerSummary
import app.ledgerline.api.Money
import app.ledgerline.api.RecurringRule
import app.ledgerline.api.RecurringRuleList
import app.ledgerline.api.RecurringRun
import app.ledgerline.api.RecurringRunList

internal const val RecurringStamp = "2026-10-01T00:00:00.000Z"

/** A rule as the server replies; the defaults are a monthly expense on the first of the month. */
internal fun recurringRule(
    id: String = "rule-1",
    title: String = "Rent",
    kind: String = "expense",
    amount: Long = -120_000,
    accountId: String = "acct-1",
    categoryId: String = "cat-1",
    frequency: String = "month",
    interval: Int = 1,
    nextDate: String? = "2026-11-01",
    paused: Boolean = false,
    pausedReason: String? = null,
    needsAttention: Long = 0,
    version: Int = 4,
) = RecurringRule(
    id = id, ledgerId = "ledger-a", title = title, kind = kind, accountId = accountId,
    toAccountId = if (kind == "transfer") "acct-2" else null,
    categoryId = if (kind == "transfer") null else categoryId,
    amount = Money(amount, "USD"), receivedAmount = null, bonus = null, fee = null, payee = null, note = null, tagIds = emptyList(),
    frequency = frequency, interval = interval, startDate = "2026-01-01", endDate = null, nextDate = nextDate,
    paused = paused, pausedReason = pausedReason, needsAttention = needsAttention, version = version,
    createdAt = RecurringStamp, updatedAt = RecurringStamp,
)

internal fun recurringRun(
    id: String = "run-1",
    ruleId: String = "rule-1",
    date: String = "2026-10-01",
    status: String = "created",
    reason: String? = null,
    version: Int = 1,
) = RecurringRun(id, ruleId, date, status, reason, if (status == "created") "tx-1" else null, null, version, RecurringStamp, RecurringStamp)

internal fun rulesJson(vararg rules: RecurringRule) = ApiJson.encodeToString(RecurringRuleList.serializer(), RecurringRuleList(rules.toList()))

internal fun runsJson(vararg runs: RecurringRun) = ApiJson.encodeToString(RecurringRunList.serializer(), RecurringRunList(runs.toList()))

internal fun recurringRuleJson(rule: RecurringRule) = ApiJson.encodeToString(RecurringRule.serializer(), rule)

internal fun recurringRunJson(run: RecurringRun) = ApiJson.encodeToString(RecurringRun.serializer(), run)

/** The ledger list as the server answers it: the one ledger, with its time zone (null until set) and the signed-in role. */
internal fun ledgersJson(timeZone: String? = "America/Chicago", role: String = "owner") = ApiJson.encodeToString(
    LedgerList.serializer(),
    LedgerList(listOf(LedgerSummary("ledger-a", "Personal", "USD", timeZone, 1, role))),
)

/** Routes the harness answers the way a signed-in server does for the Recurring screen. */
internal fun OnlineHarness.recurringRoutes(rules: String, ledgers: String = ledgersJson()) {
    route("""^/api/v1/ledgers/ledger-a/recurring-rules$""") { json(200, rules) }
    route("""^/api/v1/ledgers$""") { json(200, ledgers) }
}

internal fun recurringAccount(id: String, name: String, currency: String = "USD", archived: Boolean = false) = app.ledgerline.android.mirror.AccountRow(
    "ledger-a", id, 1, RecurringStamp, RecurringStamp, null, name, "bank", currency, 0, currency, null, null, null, null, null, null, null,
    if (archived) RecurringStamp else null,
)

internal fun recurringCategory(id: String, name: String, kind: String = "expense", archived: Boolean = false) = app.ledgerline.android.mirror.CategoryRow(
    "ledger-a", id, 1, RecurringStamp, RecurringStamp, null, null, name, kind, null, null, 1, if (archived) RecurringStamp else null,
)
