package app.ledgerline.android.ui.correction

import android.app.Application
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.ledgerline.android.ui.format.DayClock
import app.ledgerline.android.ui.format.LocalDayClock
import app.ledgerline.android.ui.privacy.LocalPrivacy
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

private fun updating(
    amount: String = "",
    negative: Boolean = false,
    balance: Long? = 9_000,
    liability: Boolean = false,
    note: String = "",
    showProblems: Boolean = false,
    failed: Boolean = false,
    currency: String = "USD",
) = CorrectionState(
    "s", CorrectionMode.UpdateBalance, "a1", "Checking", CorrectionForm(currency, amount, negative, "2026-10-23", note),
    liability = liability, balance = balance, showProblems = showProblems, failed = failed,
)

private fun changing(
    form: CorrectionForm = CorrectionForm("USD", "10.00", false, "2026-10-20", "found"),
    before: CorrectionForm? = form,
    canDelete: Boolean = true,
) = CorrectionState("s", CorrectionMode.Change, "a1", "Card", form, before = before, canDelete = canDelete)

private class Taps(start: CorrectionState?) {
    val log = mutableListOf<String>()
    var shown by mutableStateOf(start)

    fun actions() = CorrectionActions(
        update = { change -> shown = shown?.copy(form = change(shown!!.form)); log += "update" },
        save = { log += "save" },
        delete = { log += "delete" },
        close = { log += "close" },
    )
}

/** The correction screen as plain data (ADR 0059): what each mode shows, and what its controls report. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CorrectionContentTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(state: CorrectionState?, private: Boolean = false): Taps {
        val taps = Taps(state)
        compose.setContent {
            CompositionLocalProvider(LocalDayClock provides DayClock(LocalDate.of(2026, 10, 23), false), LocalPrivacy provides private) {
                CorrectionContent(taps.shown, taps.actions(), Modifier.requiredHeight(3000.dp))
            }
        }
        return taps
    }

    // ---- Update balance ----

    @Test
    fun updateBalanceShowsWhatLedgerlineHoldsAndTheFieldsOfTheCorrection() {
        show(updating())
        compose.onNodeWithText("Update balance").assertExists()
        compose.onNodeWithText("In Ledgerline").assertExists()
        compose.onNodeWithText("$90.00").assertExists()
        compose.onNodeWithText("Money available").assertExists()
        compose.onNodeWithText("Overdrawn").assertExists()
        compose.onNodeWithText("Date").assertExists()
        compose.onNodeWithText("Note").assertExists()
        compose.onNodeWithText("Difference").assertExists()
        compose.onNodeWithText("USD").assertExists()
    }

    @Test
    fun aCardOrLoanSaysCreditAndMoneyOwed() {
        show(updating(liability = true, balance = -4_300))
        compose.onNodeWithText("Credit").assertExists()
        compose.onNodeWithText("Money owed").assertExists()
        compose.onNodeWithText("Money available").assertDoesNotExist()
    }

    @Test
    fun theDifferenceReadsWithItsSignOrSaysItAlreadyMatches() {
        show(updating(amount = "100.00"))
        compose.onNodeWithText("+$10.00").assertExists()
        compose.onNodeWithText("Already matches").assertDoesNotExist()
    }

    @Test
    fun aDifferenceDownReadsWithAMinus() {
        show(updating(amount = "80.00"))
        compose.onNodeWithText("-$10.00").assertExists()
    }

    @Test
    fun aBalanceThatMatchesSaysSo() {
        show(updating(amount = "90.00"))
        compose.onNodeWithText("Already matches").assertExists()
    }

    @Test
    fun withNothingTypedThereIsNoDifferenceYet() {
        show(updating())
        compose.onNodeWithText("Already matches").assertDoesNotExist()
        compose.onNodeWithText("+$", substring = true).assertDoesNotExist()
    }

    @Test
    fun saveWaitsForADifference() {
        val taps = show(updating())
        compose.onNodeWithText("Save").assertIsNotEnabled()
        taps.shown = updating(amount = "90.00")
        compose.onNodeWithText("Save").assertIsNotEnabled()
        taps.shown = updating(amount = "100.00")
        compose.onNodeWithText("Save").assertIsEnabled()
        compose.onNodeWithText("Save").performClick()
        assertEquals(listOf("save"), taps.log)
    }

    @Test
    fun typingAndChoosingTheDirectionAndNoteAreReported() {
        val taps = show(updating())
        compose.onNodeWithTag("correction-amount").performTextReplacement("100")
        assertEquals("100", taps.shown!!.form.amount)
        compose.onNodeWithText("Overdrawn").performClick()
        assertEquals(true, taps.shown!!.form.negative)
        compose.onNodeWithText("Money available").performClick()
        assertEquals(false, taps.shown!!.form.negative)
        compose.onNodeWithContentDescription("Note").performTextReplacement("found a receipt")
        assertEquals("found a receipt", taps.shown!!.form.note)
    }

    @Test
    fun theDateOpensThePickerAndTheChosenDayIsReported() {
        show(updating())
        compose.onNodeWithText("Date").performClick()
        compose.onNodeWithText("OK").assertExists()
    }

    @Test
    fun anAmountThatIsNotOneSaysWhatIsWrongAtOnce() {
        show(updating(amount = "1.234"))
        compose.onNodeWithText("This currency does not have that many decimals.", substring = true).assertExists()
    }

    @Test
    fun noWordsAboutTheAmountBeforeAnythingIsTyped() {
        show(updating())
        compose.onAllNodesWithText("Enter an amount", substring = true).assertCountEquals(0)
    }

    @Test
    fun aSaveThatFailedSaysSo() {
        show(updating(amount = "100", failed = true))
        compose.onNodeWithText("Couldn't save this. Try again.").assertExists()
    }

    @Test
    fun updateBalanceHasNoDeleteAndNoCopy() {
        show(updating())
        compose.onNodeWithContentDescription("Delete").assertDoesNotExist()
        compose.onNodeWithContentDescription("Duplicate").assertDoesNotExist()
    }

    @Test
    fun privacyModeMasksTheBalanceAndTheDifference() {
        show(updating(amount = "100.00"), private = true)
        compose.onNodeWithText("$90.00").assertDoesNotExist()
        compose.onNodeWithText("+$10.00").assertDoesNotExist()
        compose.onAllNodesWithText("•••••").assertCountEquals(2)
    }

    @Test
    fun aCurrencyWithNoDecimalsTakesWholeAmounts() {
        show(updating(amount = "500", currency = "JPY", balance = 40))
        compose.onNodeWithText("+¥460").assertExists()
        compose.onNodeWithText("JPY").assertExists()
        compose.onNodeWithText("USD").assertDoesNotExist()
    }

    @Test
    fun aTypedZeroIsABalanceOnUpdateBalanceAndTheDifferenceIsEverythingHeld() {
        show(updating(amount = "0"))
        compose.onNodeWithText("Enter an amount above zero.").assertDoesNotExist()
        compose.onNodeWithText("-$90.00").assertExists()
    }

    @Test
    fun aTypedZeroIsAProblemForACorrection() {
        show(changing(form = CorrectionForm("USD", "0", false, "2026-10-20", ""), before = CorrectionForm("USD", "4", false, "2026-10-20", "")))
        compose.onNodeWithText("Enter an amount above zero.").assertExists()
    }

    @Test
    fun theDirectionChosenIsTheOneSelected() {
        val taps = show(updating(negative = true))
        compose.onNodeWithText("Overdrawn").assertIsSelected()
        compose.onNodeWithText("Money available").assertIsNotSelected()
        taps.shown = updating(negative = false)
        compose.onNodeWithText("Money available").assertIsSelected()
        compose.onNodeWithText("Overdrawn").assertIsNotSelected()
    }

    @Test
    fun aDateConfirmedInThePickerIsReportedAsTheDateAndNothingElse() {
        val taps = show(updating(note = "typed"))
        compose.onNodeWithText("Date").performClick()
        compose.onNodeWithText("OK").performClick()
        assertEquals("2026-10-23", taps.shown!!.form.date)
        assertEquals("typed", taps.shown!!.form.note)
        assertEquals("", taps.shown!!.form.amount)
    }

    @Test
    fun aSaveInFlightOrDoneIsNotOfferedAgain() {
        show(updating(amount = "100").copy(saving = true))
        compose.onNodeWithText("Save").assertIsNotEnabled()
    }

    // ---- changing a saved correction ----

    @Test
    fun aSavedCorrectionShowsItsAccountAndMoneyAddedOrTakenOff() {
        show(changing())
        compose.onNodeWithText("Balance correction").assertExists()
        compose.onNodeWithText("Account").assertExists()
        compose.onNodeWithText("Card").assertExists()
        compose.onNodeWithText("Money added").assertExists()
        compose.onNodeWithText("Money taken off").assertExists()
        compose.onNodeWithText("In Ledgerline").assertDoesNotExist()
        compose.onNodeWithText("Difference").assertDoesNotExist()
    }

    @Test
    fun savingWaitsForAChange() {
        val taps = show(changing())
        compose.onNodeWithText("Save").assertIsNotEnabled()
        taps.shown = changing(form = CorrectionForm("USD", "12.00", false, "2026-10-20", "found"), before = CorrectionForm("USD", "10.00", false, "2026-10-20", "found"))
        compose.onNodeWithText("Save").assertIsEnabled()
    }

    @Test
    fun theTrashAsksBeforeDeletingAndHasNoCopyBesideIt() {
        val taps = show(changing())
        compose.onNodeWithContentDescription("Duplicate").assertDoesNotExist()
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNodeWithText("Delete this balance correction?").assertExists()
        assertEquals(emptyList<String>(), taps.log)
        compose.onAllNodesWithText("Delete")[0].assertExists()
        compose.onNode(hasText("Delete") and androidx.compose.ui.test.hasClickAction()).performClick()
        assertEquals(listOf("delete"), taps.log)
    }

    @Test
    fun cancellingTheQuestionDeletesNothing() {
        val taps = show(changing())
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onAllNodesWithText("Cancel").onLast().performClick()
        assertEquals(emptyList<String>(), taps.log)
        compose.onNodeWithText("Delete this balance correction?").assertDoesNotExist()
    }

    @Test
    fun aRejectedChangeBeingCorrectedCannotBeDeleted() {
        show(changing(canDelete = false))
        compose.onNodeWithContentDescription("Delete").assertDoesNotExist()
    }

    @Test
    fun cancelClosesWithoutSaving() {
        val taps = show(updating(amount = "100"))
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("close"), taps.log)
    }

    // ---- what cannot be done ----

    @Test
    fun aRefusedAccountSaysWhyAndHasNoForm() {
        show(updating().copy(refusal = Refusal.Archived))
        compose.onNodeWithText("This account is archived. Unarchive it to update its balance.").assertExists()
        compose.onNodeWithText("Save").assertDoesNotExist()
    }

    @Test
    fun aClientsAccountSaysWhy() {
        show(updating().copy(refusal = Refusal.Client))
        compose.onNodeWithText("A client's balance comes from its services and payments, so it can't be updated here.").assertExists()
    }

    @Test
    fun aGoneCorrectionSaysItIsNoLongerOnThePhoneAndGoesBack() {
        val taps = show(updating().copy(refusal = Refusal.Gone))
        compose.onNodeWithText("This is no longer on your phone. It may have been deleted on another device.").assertExists()
        compose.onNodeWithText("Back").performClick()
        assertEquals(listOf("close"), taps.log)
    }

    @Test
    fun whileLoadingNothingButTheBarShows() {
        show(null)
        compose.onNodeWithText("Cancel").assertExists()
        compose.onNodeWithText("Save").assertDoesNotExist()
    }
}
