package app.ledgerline.api

import kotlinx.serialization.Serializable

/*
 * Recurring rules (ADR 0043, recurring PRs): the rules are read online and each change is one idempotent REST call, because
 * the offline push carries only entries and transfers (ADR 0042) and the phone keeps no copy of the rules.
 */

/**
 * The fee a transfer rule charges to the sending account with every transfer (ADR 0025): a fixed [amount] in that account's
 * currency, or [basisPoints] of what is sent, worked out again each time (one of the two), and the expense [categoryId] it is
 * recorded in.
 */
@Serializable
data class RuleFee(
    // Always there in a reply; nullable only because the contract writes the fee as a union of two objects, which a class
    // can only be as one object with optional properties (as [DefaultFee]).
    val categoryId: String? = null,
    val amount: Money? = null,
    val basisPoints: Long? = null,
)

/** The bonus a transfer rule adds to the receiving account with every transfer: a fixed [amount] and its income [categoryId] (ADR 0024). */
@Serializable
data class RuleBonus(
    val amount: Money,
    val categoryId: String,
)

/**
 * A recurring rule as the API replies. [kind] is `expense`, `income` or `transfer`; [frequency] is `day`, `week`, `month` or
 * `year`, every [interval] of them from [startDate] (a calendar date) to [endDate]. [nextDate] is the next occurrence still to be
 * created (null once the rule has ended); [needsAttention] counts occurrences that could not be created and are tried again.
 * An expense's [amount] is negative, as an entry's; [receivedAmount], [bonus] and [fee] belong to transfers.
 */
@Serializable
data class RecurringRule(
    val id: String,
    val ledgerId: String,
    val title: String,
    val kind: String,
    val accountId: String,
    val toAccountId: String?,
    val categoryId: String?,
    val amount: Money,
    val receivedAmount: Money?,
    val bonus: RuleBonus?,
    val fee: RuleFee?,
    val payee: String?,
    val note: String?,
    val tagIds: List<String>,
    val frequency: String,
    val interval: Int,
    val startDate: String,
    val endDate: String?,
    val nextDate: String?,
    val paused: Boolean,
    /** `manual` (paused by a person) or `access` (the person it runs as can no longer write); null while it runs. */
    val pausedReason: String?,
    val needsAttention: Long,
    val version: Int,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable
data class RecurringRuleList(val items: List<RecurringRule>)

/** One occurrence of a rule: [status] is `created` (with what it made), `skipped` or `attention` (with a fixed, non-sensitive [reason]). */
@Serializable
data class RecurringRun(
    val id: String,
    val ruleId: String,
    val date: String,
    val status: String,
    val reason: String?,
    val transactionId: String?,
    val transferId: String?,
    val version: Int,
    val createdAt: String,
    val updatedAt: String,
)

@Serializable
data class RecurringRunList(val items: List<RecurringRun>)
