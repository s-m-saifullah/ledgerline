package app.ledgerline.android.ui.recurring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of a row and of the runs list, as the web's `model.ts` says them. */
class RecurringModelTest {
    @Test
    fun aRuleThatRunsStandsAtItsNextDate() {
        assertEquals(RuleStanding.Next("2026-11-01"), ruleStanding(recurringRule(nextDate = "2026-11-01")))
    }

    @Test
    fun aRuleWithNoNextDateHasEnded() {
        assertEquals(RuleStanding.Ended, ruleStanding(recurringRule(nextDate = null)))
    }

    @Test
    fun aPausedRuleIsPausedWhateverItsNextDate() {
        assertEquals(RuleStanding.Paused, ruleStanding(recurringRule(paused = true, pausedReason = "manual")))
        assertEquals(RuleStanding.Paused, ruleStanding(recurringRule(paused = true, pausedReason = null, nextDate = null)))
    }

    @Test
    fun aRulePausedForWantOfAccessSaysSo() {
        assertEquals(RuleStanding.PausedNoAccess, ruleStanding(recurringRule(paused = true, pausedReason = "access")))
    }

    @Test
    fun occurrencesThatNeedAttentionComeBeforeTheAccountName() {
        assertEquals(EndNote.Attention(1), endNote(recurringRule(needsAttention = 1), "Everyday"))
        assertEquals(EndNote.Attention(3), endNote(recurringRule(needsAttention = 3), null))
    }

    @Test
    fun otherwiseTheRowNamesItsAccount() {
        assertEquals(EndNote.OnAccount("Everyday"), endNote(recurringRule(needsAttention = 0), "Everyday"))
    }

    @Test
    fun aRuleOnAnAccountThePhoneDoesNotKnowHasNoNote() {
        assertEquals(EndNote.None, endNote(recurringRule(needsAttention = 0), null))
    }

    @Test
    fun aRunReadsAsItsStatus() {
        assertEquals(RunOutcome.Created, runOutcome(recurringRun(status = "created")))
        assertEquals(RunOutcome.Skipped, runOutcome(recurringRun(status = "skipped")))
        assertEquals(RunOutcome.Attention, runOutcome(recurringRun(status = "attention")))
    }

    @Test
    fun anUnknownStatusFromANewerServerNeedsAttention() {
        assertEquals(RunOutcome.Attention, runOutcome(recurringRun(status = "something-new")))
    }

    @Test
    fun onlyAnOccurrenceThatNeedsAttentionCanBeSkipped() {
        assertTrue(canSkip(recurringRun(status = "attention")))
        assertFalse(canSkip(recurringRun(status = "created")))
        assertFalse(canSkip(recurringRun(status = "skipped")))
    }
}
