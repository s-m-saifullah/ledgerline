package app.ledgerline.android.ui.currencies

import android.app.Application
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.ledgerline.android.mirror.CurrencyRow
import app.ledgerline.android.mirror.RateRow
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.id
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.format.DayClock
import app.ledgerline.android.ui.format.LocalDayClock
import app.ledgerline.api.RefreshRatesResult
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private fun item(n: Int, code: String, rate: String? = null, source: String = "api") = CurrencyItem(
    CurrencyRow("ledger-a", id(n), 1, Stamp, Stamp, null, code),
    rate?.let { RateRow("ledger-a", id(100 + n), 1, Stamp, Stamp, null, code, "2026-11-10", it, source) },
)

/** The Currencies screen as plain data: what each state shows and what its controls report. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CurrenciesContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val items = listOf(item(1, "EUR", "0.5"), item(2, "GBP", "0.8", source = "manual"), item(3, "JPY"))
    private val log = mutableListOf<String>()

    private fun actions() = CurrenciesActions(
        onBack = { log += "back" },
        add = { log += "add" },
        showList = { log += "showList" },
        hideList = { log += "hideList" },
        choose = { log += "choose:$it" },
        closeForm = { log += "close" },
        save = { log += "save" },
        refreshRates = { log += "refresh" },
        open = { log += "open:${it.code}" },
        closeSheet = { log += "closeSheet" },
        changeRate = { log += "rate:$it" },
        saveRate = { log += "saveRate" },
        askDelete = { log += "askDelete" },
        dismissDelete = { log += "dismissDelete" },
        confirmDelete = { log += "confirmDelete" },
    )

    private fun show(view: CurrenciesView = CurrenciesView(), all: List<CurrencyItem>? = items) =
        compose.setContent {
            CompositionLocalProvider(LocalDayClock provides DayClock(LocalDate.of(2026, 12, 17), false)) {
                CurrenciesContent(view, all, actions(), 0.dp, Modifier.requiredHeight(3000.dp))
            }
        }

    @Test
    fun beforeTheMirrorIsReadySaysSoAndHasNoAddOrRefreshButton() {
        show(all = null)
        compose.onNodeWithText("Opening your currencies…").assertExists()
        compose.onNodeWithContentDescription("Add currency").assertDoesNotExist()
        compose.onNodeWithText("Refresh rates").assertDoesNotExist()
    }

    @Test
    fun withNoCurrencyAddedItSaysOnlyTheBaseAndOffersTheAdd() {
        show(all = emptyList())
        compose.onNodeWithText("Only USD so far.").assertExists()
        compose.onNodeWithText("US Dollar").assertExists()
        compose.onNodeWithText("Refresh rates").assertDoesNotExist()
        compose.onNodeWithText("Add a currency").performClick()
        assertEquals(listOf("add"), log)
    }

    @Test
    fun theBaseCurrencyIsFirstAndMarkedBase() {
        show()
        compose.onNodeWithText("US Dollar").assertExists()
        compose.onNodeWithText("Base").assertExists()
        compose.onNodeWithText("Only USD so far.").assertDoesNotExist()
    }

    @Test
    fun eachRowHasTheNameTheCodeAndOneHintWithWhereTheRateCameFrom() {
        show()
        compose.onNodeWithText("Euro").assertExists()
        compose.onNodeWithText("EUR").assertExists()
        compose.onNodeWithText("1 USD = 2 EUR · fetched").assertExists()
        compose.onNodeWithText("British Pound").assertExists()
        compose.onNodeWithText("1 USD = 1.25 GBP · set by you").assertExists()
        compose.onNodeWithText("Japanese Yen").assertExists()
        compose.onNodeWithText("No rate yet").assertExists()
    }

    @Test
    fun theAddButtonAndTheBackArrowReport() {
        show()
        compose.onNodeWithContentDescription("Add currency").performClick()
        compose.onNodeWithText("Currencies").assertExists()
        assertEquals(listOf("add"), log)
    }

    @Test
    fun refreshRatesReportsAndSaysRefreshingWhileItWorks() {
        show()
        compose.onNodeWithText("Refresh rates").assertIsEnabled().performClick()
        assertEquals(listOf("refresh"), log)
    }

    @Test
    fun whileRefreshingTheButtonSaysSoAndIsOff() {
        show(view = CurrenciesView(refreshing = true))
        compose.onNodeWithText("Refreshing…").assertIsNotEnabled()
        compose.onNodeWithText("Refresh rates").assertDoesNotExist()
    }

    // What just happened, and why a write did not.

    @Test
    fun anAddedCurrencyIsSaid() {
        show(view = CurrenciesView(notice = CurrencyNotice.Added("JPY")))
        compose.onNodeWithText("Added JPY.").assertExists()
    }

    @Test
    fun aRefreshSaysWhatItUpdatedKeptAndCouldNotFetch() {
        show(view = CurrenciesView(notice = CurrencyNotice.Refreshed(RefreshRatesResult(2, 1, listOf("GBP", "JPY")))))
        compose.onNodeWithText("Updated 2 rates. Kept 1 you set yourself. Couldn't fetch GBP, JPY. You can set those by hand.").assertExists()
    }

    @Test
    fun aRefreshOfOneRateReadsInTheSingular() {
        show(view = CurrenciesView(notice = CurrencyNotice.Refreshed(RefreshRatesResult(1, 0, emptyList()))))
        compose.onNodeWithText("Updated 1 rate.").assertExists()
    }

    @Test
    fun aRefreshThatChangedNothingSaysTheRatesAreUpToDate() {
        show(view = CurrenciesView(notice = CurrencyNotice.Refreshed(RefreshRatesResult(0, 0, emptyList()))))
        compose.onNodeWithText("Rates are already up to date.").assertExists()
        compose.onNodeWithText("Rates are already up to date. Kept 2 you set yourself.").assertDoesNotExist()
    }

    @Test
    fun aRefreshThatOnlyKeptManualRatesSaysUpToDateAndHowManyWereKept() {
        show(view = CurrenciesView(notice = CurrencyNotice.Refreshed(RefreshRatesResult(0, 2, emptyList()))))
        compose.onNodeWithText("Rates are already up to date. Kept 2 you set yourself.").assertExists()
    }

    @Test
    fun aProblemWithNoSheetOpenIsSaidAtTheTopInTheWritesWords() {
        show(view = CurrenciesView(error = WriteError.Offline))
        compose.onNodeWithText("Needs a connection.").assertExists()
    }

    @Test
    fun aViewerIsTold() {
        show(view = CurrenciesView(error = WriteError.Forbidden))
        compose.onNodeWithText("Your account can't change currencies in this ledger.").assertExists()
    }

    @Test
    fun theServersOwnSentenceWins() {
        show(view = CurrenciesView(error = WriteError.Rejected("That currency is already added.")))
        compose.onNodeWithText("That currency is already added.").assertExists()
    }

    // A currency's sheet.

    private fun sheet(code: String = "EUR", typed: String = "3", problem: Boolean = false, deleteAsk: Boolean = false, saving: Boolean = false, error: WriteError? = null) =
        CurrenciesView(sheet = CurrencySheet(code, typed, problem), deleteAsk = deleteAsk, saving = saving, error = error)

    @Test
    fun aRowOpensItsSheet() {
        show()
        compose.onNodeWithText("Euro").performClick()
        compose.onNodeWithText("Japanese Yen").performClick()
        assertEquals(listOf("open:EUR", "open:JPY"), log)
    }

    @Test
    fun theSheetNamesTheCurrencyAndShowsTheRateBaseFirstWithItsSourceAndDay() {
        show(view = sheet())
        compose.onAllNodesWithText("Euro").assertCountEquals(2)
        compose.onNodeWithText("Rate").assertExists()
        compose.onNodeWithText("1 USD in EUR").assertExists()
        compose.onNodeWithText("2").assertExists()
        compose.onNodeWithText("Source").assertExists()
        compose.onNodeWithText("Nov 10").assertExists()
        compose.onNodeWithText("Fetched").assertExists()
    }

    @Test
    fun aRateSetByYouSaysSo() {
        show(view = sheet("GBP"))
        compose.onNodeWithText("Set by you").assertExists()
        compose.onNodeWithText("Fetched").assertDoesNotExist()
        compose.onNodeWithText("1.25").assertExists()
    }

    @Test
    fun aCurrencyWithNoRateSaysNoneYetAndHasNoSource() {
        show(view = sheet("JPY", typed = ""))
        compose.onNodeWithText("None yet").assertExists()
        compose.onNodeWithText("Source").assertDoesNotExist()
    }

    @Test
    fun theRateFieldIsLabelledBaseFirstHoldsWhatIsTypedAndReports() {
        show(view = sheet())
        compose.onNodeWithText("1 USD is worth (EUR)").assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("5")
        assertEquals(listOf("rate:5"), log)
    }

    @Test
    fun theKeyboardsDoneSavesTheRate() {
        show(view = sheet())
        compose.onNode(hasSetTextAction()).performImeAction()
        assertEquals(listOf("saveRate"), log)
    }

    @Test
    fun theProblemWithTheRateIsSaidOnlyOnceASaveFoundIt() {
        show(view = sheet(problem = false))
        compose.onNodeWithText("Enter a positive amount such as 122.5.").assertDoesNotExist()
    }

    @Test
    fun aRateASaveFoundUnusableIsSaidUnderTheField() {
        show(view = sheet(problem = true))
        compose.onNodeWithText("Enter a positive amount such as 122.5.").assertExists()
    }

    @Test
    fun saveAndDeleteCurrencyReport() {
        show(view = sheet())
        compose.onNodeWithText("Save").assertIsEnabled().performClick()
        compose.onNodeWithText("Delete currency").assertIsEnabled().performScrollTo().performClick()
        assertEquals(listOf("saveRate", "askDelete"), log)
    }

    @Test
    fun whileSavingTheButtonSaysSoAndBothAreOff() {
        show(view = sheet(saving = true))
        compose.onNodeWithText("Saving…").assertIsNotEnabled()
        compose.onNodeWithText("Delete currency").assertIsNotEnabled()
        // A box that is off takes no typing at all.
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test
    fun aProblemOfTheCurrencySheetIsSaidInTheSheetOnce() {
        show(view = sheet(error = WriteError.Failed))
        compose.onAllNodesWithText("Couldn't save this. Try again.").assertCountEquals(1)
    }

    @Test
    fun theDeleteQuestionSaysWhatIsKeptAndReports() {
        show(view = sheet(deleteAsk = true))
        compose.onNodeWithText("Delete EUR?").assertExists()
        compose.onNodeWithText("Its stored rates and the transactions in it are kept.").assertExists()
        compose.onNodeWithText("Delete").performClick()
        // The sheet behind has its own Cancel; the question's is the one on top.
        compose.onAllNodesWithText("Cancel").onLast().performClick()
        assertEquals(listOf("confirmDelete", "dismissDelete"), log)
    }

    @Test
    fun noQuestionUntilDeleteIsAsked() {
        show(view = sheet())
        compose.onNodeWithText("Delete EUR?").assertDoesNotExist()
    }

    @Test
    fun aSheetForACurrencyNoLongerListedShowsNothing() {
        show(view = sheet("CHF"))
        compose.onNodeWithText("Rate").assertDoesNotExist()
        compose.onNodeWithText("Save").assertDoesNotExist()
    }

    @Test
    fun aRateSavedAndADeletedCurrencyAreSaid() {
        show(view = CurrenciesView(notice = CurrencyNotice.RateSaved))
        compose.onNodeWithText("Rate saved.").assertExists()
    }

    @Test
    fun aDeletedCurrencyIsSaid() {
        show(view = CurrenciesView(notice = CurrencyNotice.Deleted("EUR")))
        compose.onNodeWithText("Deleted EUR.").assertExists()
    }

    // The Add currency sheet.

    @Test
    fun theAddSheetHasATitleAnEmptyCurrencyRowAndAnAddButtonThatIsOffUntilOneIsChosen() {
        show(view = CurrenciesView(form = AddCurrencyForm()))
        compose.onAllNodesWithText("Add currency").assertCountEquals(1)
        compose.onNodeWithText("Currency").assertExists()
        compose.onNodeWithText("Choose…").assertExists()
        compose.onNodeWithText("Add").assertIsNotEnabled()
    }

    @Test
    fun theChosenCurrencyIsNamedAndTheAddButtonReports() {
        show(view = CurrenciesView(form = AddCurrencyForm(code = "CAD")))
        compose.onNodeWithText("Canadian Dollar (CAD)").assertExists()
        compose.onNodeWithText("Add").assertIsEnabled().performClick()
        assertEquals(listOf("save"), log)
    }

    @Test
    fun theCurrencyRowOpensTheList() {
        show(view = CurrenciesView(form = AddCurrencyForm()))
        compose.onNodeWithText("Choose…").performClick()
        assertEquals(listOf("showList"), log)
    }

    @Test
    fun whileAddingTheButtonSaysSoAndIsOff() {
        show(view = CurrenciesView(form = AddCurrencyForm(code = "CAD"), saving = true))
        compose.onNodeWithText("Adding…").assertIsNotEnabled()
    }

    @Test
    fun aProblemOfTheSheetIsSaidInTheSheetOnce() {
        show(view = CurrenciesView(form = AddCurrencyForm(code = "CAD"), error = WriteError.Failed))
        compose.onAllNodesWithText("Couldn't save this. Try again.").assertCountEquals(1)
    }

    @Test
    fun theListOffersTheCurrenciesNotTakenAndAChoiceIsReported() {
        show(view = CurrenciesView(form = AddCurrencyForm(picking = true)))
        // The list is long: the search finds what is meant.
        compose.onNode(hasSetTextAction()).performTextReplacement("Canadian")
        compose.onNodeWithText("Canadian Dollar (CAD)").performClick()
        assertEquals(listOf("choose:CAD"), log)
    }

    @Test
    fun theBaseCurrencyIsNotOffered() {
        show(view = CurrenciesView(form = AddCurrencyForm(picking = true)))
        compose.onNode(hasSetTextAction()).performTextReplacement("US Dollar")
        compose.onNodeWithText("US Dollar (USD)").assertDoesNotExist()
    }

    @Test
    fun anAddedCurrencyIsNotOfferedAgain() {
        show(view = CurrenciesView(form = AddCurrencyForm(picking = true)))
        compose.onNode(hasSetTextAction()).performTextReplacement("Euro")
        compose.onNodeWithText("Euro (EUR)").assertDoesNotExist()
    }

    @Test
    fun theChosenCurrencyIsMarkedInTheList() {
        show(view = CurrenciesView(form = AddCurrencyForm(code = "CAD", picking = true)))
        compose.onNode(hasSetTextAction()).performTextReplacement("Canadian")
        compose.onNodeWithContentDescription("Chosen").assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("Australian")
        compose.onNodeWithContentDescription("Chosen").assertDoesNotExist()
    }

    @Test
    fun cancellingTheListGoesBackToTheForm() {
        show(view = CurrenciesView(form = AddCurrencyForm(picking = true)))
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("hideList"), log)
    }
}
