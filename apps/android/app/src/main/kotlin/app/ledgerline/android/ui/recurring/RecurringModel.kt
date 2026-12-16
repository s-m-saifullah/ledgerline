package app.ledgerline.android.ui.recurring

import app.ledgerline.api.RecurringRule
import app.ledgerline.api.RecurringRun

/** What the Recurring screen reads online: the rules, the ledger's time zone (null until it is set) and whether this account may change them. */
data class RecurringData(val rules: List<RecurringRule>, val timeZone: String?, val canWrite: Boolean)

/** Where a rule stands, which is the last part of its row's hint. */
sealed interface RuleStanding {
    data class Next(val date: String) : RuleStanding

    data object Ended : RuleStanding

    data object Paused : RuleStanding

    /** Paused because the person it runs as can no longer write to the ledger. */
    data object PausedNoAccess : RuleStanding
}

fun ruleStanding(rule: RecurringRule): RuleStanding = when {
    rule.paused -> if (rule.pausedReason == "access") RuleStanding.PausedNoAccess else RuleStanding.Paused
    rule.nextDate != null -> RuleStanding.Next(rule.nextDate!!)
    else -> RuleStanding.Ended
}

/** What stands under a row's amount: occurrences that need a look first, otherwise the account the rule runs on. */
sealed interface EndNote {
    data class Attention(val count: Long) : EndNote

    data class OnAccount(val name: String) : EndNote

    data object None : EndNote
}

fun endNote(rule: RecurringRule, accountName: String?): EndNote = when {
    rule.needsAttention > 0 -> EndNote.Attention(rule.needsAttention)
    accountName != null -> EndNote.OnAccount(accountName)
    else -> EndNote.None
}

/** How an occurrence ended, as the web's runs list says it. */
enum class RunOutcome { Created, Skipped, Attention }

fun runOutcome(run: RecurringRun): RunOutcome = when (run.status) {
    "created" -> RunOutcome.Created
    "skipped" -> RunOutcome.Skipped
    else -> RunOutcome.Attention
}

/** Only an occurrence that needs attention can be skipped. */
fun canSkip(run: RecurringRun): Boolean = run.status == "attention"

/** The rule the open sheet is for, as the last read has it; null when no sheet is open, or the rule is gone (deleted elsewhere). */
fun openRuleOf(state: app.ledgerline.android.online.Online<RecurringData>, sheet: RuleSheetUi?): RecurringRule? {
    val id = sheet?.ruleId ?: return null
    return (state as? app.ledgerline.android.online.Online.Ready)?.value?.rules?.firstOrNull { it.id == id }
}
