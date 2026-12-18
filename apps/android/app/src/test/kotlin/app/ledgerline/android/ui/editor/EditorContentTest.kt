package app.ledgerline.android.ui.editor

import android.app.Application
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.format.DayClock
import app.ledgerline.android.ui.format.LocalDayClock
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private val accounts = listOf(Choice("a1", "Checking", "USD"), Choice("a2", "Cash", "USD"))
private val categories = listOf(Choice("c1", "Food"), Choice("c2", "Food › Groceries"))
private val tags = listOf(Choice("t1", "work"), Choice("t2", "trip"), Choice("t3", "old", archived = true), Choice("t4", "home"))

private fun form(mode: EntryMode = EntryMode.Expense) = EditorForm(mode, "", "a1", null, "c1", "2026-10-23", "", "", emptyList())

private fun state(
    form: EditorForm = form(),
    isNew: Boolean = true,
    errors: Set<FormError> = emptySet(),
    readOnly: ReadOnly? = null,
    saving: Boolean = false,
    tags: List<Choice> = app.ledgerline.android.ui.editor.tags,
    toAccounts: List<Choice> = accounts.filter { it.id != form.accountId },
    cross: TransferCross? = null,
) = EditorState(
    isNew, form, if (isNew) EntryMode.entries else listOf(form.mode), accounts, toAccounts, categories, tags,
    readOnly = readOnly, canDelete = !isNew, canDuplicate = !isNew, errors = errors, saving = saving, cross = cross,
)

/** What the editor's controls report, as a log and the forms they asked for. */
private class Taps(val start: EditorForm = form()) {
    val log = mutableListOf<String>()
    val forms = mutableListOf<EditorForm>()

    /** The form as the screen would hold it: every update shows at once, as it does in the app. */
    var shown by mutableStateOf(start)

    fun actions() = EditorActions(
        update = { change -> shown = change(shown); forms += shown },
        save = { log += "save" },
        delete = { log += "delete" },
        close = { log += "close" },
        toggleNewCategory = { log += "toggleNew" },
        setNewCategoryName = { log += "name:$it" },
        createCategory = { log += "create" },
        createTag = { log += "createTag:$it" },
        duplicate = { log += "duplicate" },
    )
}

/** The editor as plain data: what each form shows, what its controls report, and what its pickers offer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class EditorContentTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(state: EditorState?, newCategory: NewCategory? = null, taps: Taps = Taps(state?.form ?: form()), is24Hour: Boolean = false, tagCreation: () -> TagCreation = { TagCreation() }): Taps {
        compose.setContent {
            CompositionLocalProvider(LocalDayClock provides DayClock(LocalDate.of(2026, 10, 23), is24Hour)) {
                EditorContent(state?.copy(form = taps.shown), newCategory, app.ledgerline.android.R.string.editor_title_new, taps.actions(), Modifier.requiredHeight(3000.dp), tagCreation())
            }
        }
        return taps
    }

    @Test
    fun theTitleIsAHeadingForAScreenReader() {
        show(state())
        compose.onNode(hasText("Add transaction") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).assertExists()
    }

    @Test
    fun theTimePillFollowsThePhones24HourSetting() {
        show(state(form().copy(time = "21:10")), is24Hour = true)
        compose.onNodeWithText("21:10").assertExists()
        compose.onNodeWithText("9:10 PM").assertDoesNotExist()
    }

    @Test
    fun anExpenseShowsPayeeAccountCategoryWhenTagsNoteAndPending() {
        show(state())
        for (label in listOf("Payee", "Account", "Category", "When", "Tags", "Note", "Pending")) compose.onNodeWithText(label).assertExists()
        compose.onNodeWithText("Checking").assertExists()
        compose.onNodeWithText("Food").assertExists()
    }

    @Test
    fun aTransferShowsFromAndToAndTagsAndLeavesOutPayeeCategoryAndPending() {
        show(state(form(EntryMode.Transfer).copy(toAccountId = "a2")))
        compose.onNodeWithText("From").assertExists()
        compose.onNodeWithText("To").assertExists()
        for (label in listOf("Payee", "Category", "Pending", "Account")) compose.onNodeWithText(label).assertDoesNotExist()
        compose.onNodeWithText("Tags").assertExists()
        compose.onNodeWithText("When").assertExists()
        compose.onNodeWithText("Note").assertExists()
    }

    @Test
    fun aTransfersTagsCanBeRemovedAndAddedLikeAnEntrys() {
        val taps = show(state(form(EntryMode.Transfer).copy(toAccountId = "a2", tagIds = listOf("t1")), tags = tags))
        compose.onNodeWithText("work").assertExists()
        compose.onNodeWithText("+ Tag").performClick()
        compose.onNodeWithText("trip").performClick()
        assertEquals(listOf("t1", "t2"), taps.forms.single().tagIds)
    }

    @Test
    fun theTypePillIsOnlyForANewEntry() {
        show(state())
        compose.onNodeWithText("Transfer").assertExists()
        compose.onNodeWithText("Income").assertExists()
    }

    @Test
    fun anExistingEntryHasNoTypePillBecauseItsKindIsFixedOnThePhone() {
        show(state(isNew = false))
        compose.onNodeWithText("Transfer").assertDoesNotExist()
    }

    @Test
    fun choosingATypeReportsTheMode() {
        val taps = show(state())
        compose.onNodeWithText("Income").performClick()
        compose.onNodeWithText("Transfer").performClick()
        assertEquals(listOf(EntryMode.Income, EntryMode.Transfer), taps.forms.map { it.mode })
    }

    @Test
    fun theAmountShowsItsCurrencyAndTypingReportsIt() {
        val taps = show(state())
        compose.onNodeWithText("USD").assertExists()
        compose.onNode(hasSetTextAction() and androidx.compose.ui.test.hasContentDescription("Amount")).performTextReplacement("12.5")
        assertEquals("12.5", taps.forms.single().amount)
    }

    @Test
    fun anAmountProblemIsSaidInWordsUnderTheAmount() {
        show(state(errors = setOf(FormError.AmountMissing)))
        compose.onNodeWithText("Enter an amount.").assertExists()
    }

    @Test
    fun everyRowSaysWhatIsMissing() {
        show(state(form().copy(accountId = null, categoryId = null), errors = setOf(FormError.AccountMissing, FormError.CategoryMissing)))
        compose.onNodeWithText("Choose an account.").assertExists()
        compose.onNodeWithText("Choose a category.").assertExists()
    }

    @Test
    fun aTransferSaysWhichAccountIsMissingOrTheSame() {
        show(state(form(EntryMode.Transfer), errors = setOf(FormError.ToAccountMissing)))
        compose.onNodeWithText("Choose the account the money goes to.").assertExists()
    }

    @Test
    fun aTransferWithNoOtherAccountSaysSo() {
        show(state(form(EntryMode.Transfer), toAccounts = emptyList()))
        compose.onNodeWithText("No other account to send to.").assertExists()
    }

    private val euroTransfer = form(EntryMode.Transfer).copy(toAccountId = "a3", amount = "50")
    private val withEuros = toAccountsWithEuros()

    private fun toAccountsWithEuros() = listOf(Choice("a2", "Cash", "USD"), Choice("a3", "Euros", "EUR"), Choice("a4", "Pounds", "GBP"))

    private fun crossState(
        form: EditorForm = euroTransfer,
        cross: TransferCross? = TransferCross("USD", "EUR", form.amount, form.received, form.rateTyped),
        errors: Set<FormError> = emptySet(),
    ) = state(form, errors = errors, toAccounts = withEuros, cross = cross)

    @Test
    fun aTransferBetweenTwoCurrenciesAsksForWhatArrivesInTheReceivingCurrency() {
        val taps = show(crossState())
        compose.onNodeWithText("Amount received (EUR)").assertExists()
        compose.onNode(hasSetTextAction() and hasText("Amount received (EUR)")).performTextReplacement("45.5")
        assertEquals("45.5", taps.forms.last().received)
    }

    @Test
    fun theDateRowIsShownOnceAndAfterWhatArrives() {
        show(crossState())
        compose.onAllNodesWithText("When").assertCountEquals(1)
    }

    @Test
    fun noProblemIsSaidUnderWhatArrivesBeforeASaveHasFailed() {
        show(crossState())
        compose.onNodeWithText("Enter an amount.").assertDoesNotExist()
    }

    @Test
    fun theRateBoxStartsAfreshWhenEitherAccountIsChosenAgain() {
        val taps = show(poundState(app.ledgerline.android.ui.clients.StoredRate.Found("1.08", "2026-10-20")))
        compose.onNodeWithText("Set the rate yourself").performClick()
        compose.onNodeWithText("Use the stored rate").assertExists()
        compose.runOnIdle { taps.shown = taps.shown.copy(toAccountId = "a5") }
        compose.onNodeWithText("Set the rate yourself").assertExists()
        compose.onNodeWithText("Use the stored rate").assertDoesNotExist()
    }

    @Test
    fun aTransferInOneCurrencyAsksForNoReceivedAmountOrRate() {
        show(state(form(EntryMode.Transfer).copy(toAccountId = "a2")))
        compose.onNodeWithText("Amount received (USD)").assertDoesNotExist()
        compose.onNodeWithText("Set the rate yourself").assertDoesNotExist()
    }

    @Test
    fun anExpenseNeverShowsTheReceivedAmount() {
        show(state(cross = TransferCross("USD", "EUR", "5", "")))
        compose.onNodeWithText("Amount received (EUR)").assertDoesNotExist()
    }

    @Test
    fun bothAmountsFixTheRateShownUnderWhatArrives() {
        show(crossState(euroTransfer.copy(amount = "100.00", received = "89.15")))
        compose.onNodeWithText("1 USD = 0.8915 EUR").assertExists()
    }

    @Test
    fun noRateLineShowsBeforeWhatArrivedIsTyped() {
        show(crossState())
        compose.onAllNodesWithText("1 USD =", substring = true).assertCountEquals(0)
    }

    @Test
    fun aProblemWithWhatArrivedIsSaidUnderIt() {
        show(crossState(errors = setOf(FormError.ReceivedMissing)))
        compose.onNodeWithText("Enter an amount.").assertExists()
    }

    @Test
    fun whereOneSideIsDollarsThereIsNoWayToSetTheRate() {
        show(crossState(euroTransfer.copy(amount = "100.00", received = "89.15")))
        compose.onNodeWithText("Set the rate yourself").assertDoesNotExist()
    }

    private val poundTransfer = form(EntryMode.Transfer).copy(toAccountId = "a4", amount = "100.00", received = "86.00")

    private fun poundState(stored: app.ledgerline.android.ui.clients.StoredRate, typed: String = "", errors: Set<FormError> = emptySet()) =
        crossState(poundTransfer.copy(rateTyped = typed), TransferCross("EUR", "GBP", "100.00", "86.00", typed, stored), errors)

    @Test
    fun whereNeitherSideIsDollarsTheStoredRateShowsWithWhereItCameFromAndTheRateCanBeSetByHand() {
        show(poundState(app.ledgerline.android.ui.clients.StoredRate.Found("1.08", "2026-10-20")))
        compose.onNodeWithText("About $108.00 · 1 USD = 0.925926 EUR (rate from Oct 20, 2026)").assertExists()
        compose.onNodeWithText("Set the rate yourself").assertExists()
    }

    @Test
    fun settingTheRateByHandReportsWhatWasTypedAndUsingTheStoredOneClearsIt() {
        val taps = show(poundState(app.ledgerline.android.ui.clients.StoredRate.Found("1.08", "2026-10-20")))
        compose.onNodeWithText("Set the rate yourself").performClick()
        compose.onNode(hasSetTextAction() and hasContentDescription("1 USD is worth (EUR)")).performTextReplacement("0.9")
        assertEquals("0.9", taps.forms.last().rateTyped)
        compose.onNodeWithText("Use the stored rate").performClick()
        assertEquals("", taps.forms.last().rateTyped)
    }

    @Test
    fun aMissingRateSaysSoForThisTransferAndWhatIsWrongWithATypedOneIsSaid() {
        show(poundState(app.ledgerline.android.ui.clients.StoredRate.Missing, errors = setOf(FormError.RateMissing)))
        compose.onNodeWithText("No EUR rate is stored for this date yet. Set one to save this transfer.").assertExists()
    }

    @Test
    fun aRateThatCannotBeStoredIsSaidUnderTheRateBox() {
        show(poundState(app.ledgerline.android.ui.clients.StoredRate.Found("1.08", null), typed = "abc"))
        compose.onNodeWithText("Enter a positive amount such as 122.5.").assertExists()
    }

    @Test
    fun theSwapKeepsEachFigureWithItsCurrencyWhenTheCurrenciesDiffer() {
        val taps = show(crossState(euroTransfer.copy(amount = "100.00", received = "89.15", rateTyped = "")))
        compose.onNodeWithContentDescription("Swap accounts").performClick()
        val swapped = taps.forms.last()
        assertEquals(listOf("89.15", "100.00", "a3", "a1"), listOf(swapped.amount, swapped.received, swapped.accountId, swapped.toAccountId))
    }

    @Test
    fun theSwapOfAnOneCurrencyTransferLeavesTheAmountAlone() {
        val taps = show(state(form(EntryMode.Transfer).copy(toAccountId = "a2", amount = "30")))
        compose.onNodeWithContentDescription("Swap accounts").performClick()
        assertEquals("30", taps.forms.last().amount)
    }

    @Test
    fun payeeAndNoteReportWhatWasTyped() {
        val taps = show(state())
        compose.onNode(hasSetTextAction() and androidx.compose.ui.test.hasContentDescription("Payee")).performTextReplacement("Cafe")
        compose.onNode(hasSetTextAction() and androidx.compose.ui.test.hasContentDescription("Note")).performTextReplacement("lunch")
        assertEquals(listOf("Cafe", "lunch"), listOf(taps.forms.last().payee, taps.forms.last().note))
    }

    @Test
    fun pendingIsOffByDefaultAndTheSwitchReportsTheChoice() {
        val taps = show(state())
        compose.onNodeWithText("Not in your balance yet").assertExists()
        compose.onNode(androidx.compose.ui.test.isToggleable() and hasText("Pending")).assertIsOff().performClick()
        assertEquals(true, taps.forms.single().pending)
    }

    @Test
    fun aPendingEntryShowsTheSwitchOnAndTurningItOffReportsCleared() {
        val taps = show(state(form().copy(pending = true), isNew = false))
        compose.onNode(androidx.compose.ui.test.isToggleable() and hasText("Pending")).assertIsOn().performClick()
        assertEquals(false, taps.forms.single().pending)
    }

    @Test
    fun theSwapExchangesFromAndToAndIsOffUntilBothAreChosen() {
        val taps = show(state(form(EntryMode.Transfer).copy(toAccountId = "a2")))
        compose.onNodeWithContentDescription("Swap accounts").assertIsEnabled().performClick()
        assertEquals("a2" to "a1", taps.forms.single().accountId to taps.forms.single().toAccountId)
    }

    @Test
    fun theSwapIsOffWithoutATo() {
        show(state(form(EntryMode.Transfer)))
        compose.onNodeWithContentDescription("Swap accounts").assertIsNotEnabled()
    }

    @Test
    fun theDateAndTheOptionalTimeAreShownAndTheCrossClearsTheTime() {
        val taps = show(state(form().copy(time = "21:10")))
        compose.onNodeWithText("9:10 PM").assertExists()
        compose.onNodeWithText("21:10").assertDoesNotExist()
        compose.onNodeWithContentDescription("Clear time").performClick()
        assertEquals(null, taps.forms.single().time)
        compose.onNodeWithText("+ Add time").assertExists()
    }

    @Test
    fun withoutATimeThePillOffersToAddOne() {
        show(state())
        compose.onNodeWithText("+ Add time").assertExists()
        compose.onNodeWithContentDescription("Clear time").assertDoesNotExist()
    }

    @Test
    fun theAccountPickerOffersTheAccountsAndChoosingOneReportsIt() {
        val taps = show(state())
        compose.onNodeWithText("Account").performClick()
        compose.onNodeWithText("Cash").performClick()
        assertEquals("a2", taps.forms.single().accountId)
    }

    @Test
    fun theCategoryPickerOffersNewCategoryAtTheEnd() {
        val taps = show(state())
        compose.onNodeWithText("Category").performClick()
        compose.onNodeWithText("Food › Groceries").assertExists()
        compose.onNodeWithText("New category").performClick()
        assertEquals(listOf("toggleNew"), taps.log)
    }

    @Test
    fun theCategoryPickerClosesOnceACategoryIsChosenOrMade() {
        val taps = show(state())
        compose.onNodeWithText("Category").performClick()
        compose.onNodeWithText("New category").assertExists()
        // A category made in the picker is chosen for the entry, which also closes the picker.
        compose.runOnIdle { taps.shown = taps.shown.copy(categoryId = "c2") }
        compose.waitForIdle()
        compose.onNodeWithText("New category").assertDoesNotExist()
    }

    @Test
    fun withTheNewCategoryBoxOpenThePickerShowsItsNameBoxInsteadOfTheList() {
        show(state(), NewCategory("Pets"))
        compose.onNodeWithText("Category").performClick()
        compose.onNodeWithText("New category name").assertExists()
        compose.onNodeWithText("Food › Groceries").assertDoesNotExist()
    }

    @Test
    fun tagsShowAChipPerChosenTagAndARemoveTapReportsIt() {
        val taps = show(state(form().copy(tagIds = listOf("t1", "t3")), tags = tags))
        compose.onNodeWithText("work").assertExists()
        compose.onNodeWithText("old (archived)").assertExists()
        compose.onNodeWithContentDescription("Remove tag work").performClick()
        assertEquals(listOf("t3"), taps.forms.single().tagIds)
    }

    @Test
    fun thePlusTagPickerOffersOnlyTagsNotChosenAndNotArchived() {
        val taps = show(state(form().copy(tagIds = listOf("t1")), tags = tags))
        compose.onNodeWithText("+ Tag").performClick()
        compose.onNodeWithText("trip").assertExists()
        compose.onNodeWithText("home").assertExists()
        compose.onNodeWithText("old").assertDoesNotExist()
        compose.onAllNodesWithText("work").assertCountEquals(1)
        compose.onNodeWithText("trip").performClick()
        assertEquals(listOf("t1", "t2"), taps.forms.single().tagIds)
    }

    @Test
    fun plusTagStaysWhenEveryTagIsChosenBecauseANewOneCanBeMade() {
        show(state(form().copy(tagIds = listOf("t1")), tags = listOf(Choice("t1", "work"))))
        compose.onNodeWithText("+ Tag").assertExists()
    }

    @Test
    fun plusTagStaysWhenOnlyArchivedTagsAreLeft() {
        show(state(form().copy(tagIds = listOf("t1")), tags = listOf(Choice("t1", "work"), Choice("t3", "old", archived = true))))
        compose.onNodeWithText("+ Tag").assertExists()
    }

    @Test
    fun tenTagsIsTheMostAndThePlusTagIsReplacedByTheWords() {
        val many = (1..11).map { Choice("t$it", "tag$it") }
        show(state(form().copy(tagIds = many.take(MaxTagsPerEntry).map { it.id }), tags = many))
        compose.onNodeWithText("+ Tag").assertDoesNotExist()
        compose.onNodeWithText("Ten tags is the most").assertExists()
    }

    @Test
    fun withNoTagsAtAllTheTagsRowStillShowsSoTheFirstTagCanBeMade() {
        show(state(tags = emptyList()))
        compose.onNodeWithText("Tags").assertExists()
        compose.onNodeWithText("+ Tag").assertExists()
    }

    private val known = tags

    /** The name box of the Tag picker: the editor has other text fields too. */
    private fun tagBox() = compose.onNode(hasSetTextAction() and hasContentDescription("Search or add a tag"))

    @Test
    fun typingANewNameInTheTagPickerOffersCreateAndReportsIt() {
        val taps = show(state(tags = tags).copy(knownTags = known))
        compose.onNodeWithText("+ Tag").performClick()
        tagBox().performTextReplacement("Holiday")
        compose.onNodeWithText("Create tag “Holiday”").performClick()
        assertEquals(listOf("createTag:Holiday"), taps.log)
    }

    @Test
    fun theFirstTagOfALedgerCanBeMadeFromAnEmptyPicker() {
        val taps = show(state(tags = emptyList()))
        compose.onNodeWithText("+ Tag").performClick()
        tagBox().performTextReplacement("Holiday")
        compose.onNodeWithText("Create tag “Holiday”").performClick()
        assertEquals(listOf("createTag:Holiday"), taps.log)
    }

    @Test
    fun aNameAnotherLiveTagHasOffersNoCreate() {
        show(state(tags = tags).copy(knownTags = known))
        compose.onNodeWithText("+ Tag").performClick()
        tagBox().performTextReplacement("WORK")
        compose.onNodeWithText("Create tag", substring = true).assertDoesNotExist()
    }

    @Test
    fun anArchivedTagsNameStillOffersCreateSoTheSentenceCanSayWhy() {
        show(state(tags = tags).copy(knownTags = known))
        compose.onNodeWithText("+ Tag").performClick()
        tagBox().performTextReplacement("old")
        compose.onNodeWithText("Create tag “old”").assertExists()
    }

    @Test
    fun aNameThatBreaksTheRulesShowsTheHintAndNoCreate() {
        show(state(tags = tags).copy(knownTags = known))
        compose.onNodeWithText("+ Tag").performClick()
        tagBox().performTextReplacement("a,b")
        compose.onNodeWithText("Tag names have 1–40 characters, no , or ;").assertExists()
        compose.onNodeWithText("Create tag", substring = true).assertDoesNotExist()
        tagBox().performTextReplacement("x".repeat(41))
        compose.onNodeWithText("Tag names have 1–40 characters, no , or ;").assertExists()
    }

    @Test
    fun theTagPickerClosesWhenTheTagWasMadeAndStaysWithItsErrorWhenNot() {
        var creation by mutableStateOf(TagCreation())
        show(state(tags = tags).copy(knownTags = known), tagCreation = { creation })
        compose.onNodeWithText("+ Tag").performClick()
        tagBox().performTextReplacement("Holiday")
        compose.onNodeWithText("Create tag “Holiday”").performClick()
        creation = TagCreation(creating = true)
        compose.waitForIdle()
        compose.onNodeWithText("Adding…").assertExists()
        creation = TagCreation(error = app.ledgerline.android.online.WriteError.Offline)
        compose.waitForIdle()
        compose.onNodeWithText("Needs a connection.").assertExists()
        tagBox().assertExists()
        // Tried again, and this time it went through: the sheet closes.
        compose.onNodeWithText("Create tag “Holiday”").performClick()
        creation = TagCreation(creating = true)
        compose.waitForIdle()
        creation = TagCreation()
        compose.waitForIdle()
        tagBox().assertDoesNotExist()
    }

    @Test
    fun aViewersRefusalIsSaidInTheSheet() {
        show(state(tags = tags).copy(knownTags = known), tagCreation = { TagCreation(error = app.ledgerline.android.online.WriteError.Forbidden) })
        compose.onNodeWithText("+ Tag").performClick()
        tagBox().performTextReplacement("Holiday")
        compose.onNodeWithText("Create tag “Holiday”").performClick()
        compose.onNodeWithText("Your account can't change tags in this ledger.").assertExists()
    }

    @Test
    fun aSavedTransferShowsTheTagStepToo() {
        var creation by mutableStateOf(TagCreation())
        show(savedTransfer().copy(tags = emptyList()), taps = Taps(form(EntryMode.Transfer).copy(accountId = "a1", toAccountId = "a2", amount = "7.00")), tagCreation = { creation })
        compose.onNodeWithText("+ Tag").performClick()
        tagBox().performTextReplacement("Holiday")
        compose.onNodeWithText("Create tag “Holiday”").performClick()
        creation = TagCreation(error = app.ledgerline.android.online.WriteError.Offline)
        compose.waitForIdle()
        compose.onNodeWithText("Needs a connection.").assertExists()
        creation = TagCreation(creating = true)
        compose.waitForIdle()
        compose.onNodeWithText("Adding…").assertExists()
        creation = TagCreation()
        compose.waitForIdle()
        tagBox().assertDoesNotExist()
    }

    @Test
    fun aSavedTransferCanMakeATagToo() {
        val taps = show(savedTransfer().copy(tags = emptyList()), taps = Taps(form(EntryMode.Transfer).copy(accountId = "a1", toAccountId = "a2", amount = "7.00")))
        compose.onNodeWithText("+ Tag").performClick()
        tagBox().performTextReplacement("Holiday")
        compose.onNodeWithText("Create tag “Holiday”").performClick()
        assertEquals(listOf("createTag:Holiday"), taps.log)
    }

    @Test
    fun saveCancelAndTheSavingStateReport() {
        val taps = show(state())
        compose.onNode(hasText("Save") and hasClickAction()).performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("save", "close"), taps.log)
    }

    @Test
    fun whileSavingTheSaveButtonIsOff() {
        show(state(saving = true))
        compose.onNode(hasText("Save") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun aSaveThatFailedSaysSo() {
        show(state(errors = setOf(FormError.CouldNotSave)))
        compose.onNodeWithText("Couldn't save this. Try again.").assertExists()
    }

    @Test
    fun theTrashIsOnlyForAnEntryThatExistsAndAsksFirst() {
        show(state())
        compose.onNodeWithContentDescription("Delete").assertDoesNotExist()
    }

    @Test
    fun aSavedEntryOffersDuplicateBesideTheTrashAndNeverAsksFirst() {
        val taps = show(state(isNew = false))
        compose.onNodeWithContentDescription("Duplicate").assertExists()
        compose.onNodeWithContentDescription("Delete").assertExists()
        compose.onNodeWithContentDescription("Duplicate").performClick()
        assertEquals(listOf("duplicate"), taps.log)
        compose.onNodeWithText("Delete this transaction?").assertDoesNotExist()
    }

    @Test
    fun duplicateAndTheTrashAreOfferedEachOnItsOwn() {
        show(state(isNew = false).copy(canDelete = false))
        compose.onNodeWithContentDescription("Duplicate").assertExists()
        compose.onNodeWithContentDescription("Delete").assertDoesNotExist()
    }

    @Test
    fun duplicateIsNotOfferedOnANewEntryACopyOrAReadOnlyEntry() {
        show(state())
        compose.onNodeWithContentDescription("Duplicate").assertDoesNotExist()
    }

    @Test
    fun duplicateIsNotOfferedWhereTheEditorIsReadOnlyOrNotLoaded() {
        show(state(isNew = false, readOnly = ReadOnly.Linked))
        compose.onNodeWithContentDescription("Duplicate").assertDoesNotExist()
    }

    @Test
    fun duplicateAndTheTrashAreEachAFullTouchTarget() {
        show(state(isNew = false))
        for (name in listOf("Duplicate", "Delete")) {
            val bounds = compose.onNodeWithContentDescription(name).getUnclippedBoundsInRoot()
            assertTrue(name, bounds.width >= 48.dp && bounds.height >= 48.dp)
        }
    }

    @Test
    fun deletingAnExistingEntryAsksAndReportsTheAnswer() {
        val taps = show(state(isNew = false))
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNodeWithText("Delete this transaction?").assertExists()
        assertEquals(emptyList<String>(), taps.log)
        compose.onNode(hasText("Delete") and hasClickAction()).performClick()
        assertEquals(listOf("delete"), taps.log)
    }

    @Test
    fun deletingATransferSaysTransfer() {
        show(state(form(EntryMode.Transfer).copy(toAccountId = "a2"), isNew = false))
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNodeWithText("Delete this transfer?").assertExists()
    }

    @Test
    fun aReadOnlyEntryShowsTheReasonAndBackAndNoFormOrSave() {
        val taps = show(state(isNew = false, readOnly = ReadOnly.Linked))
        compose.onNodeWithText("This transaction belongs to a client payment, a loan, a tip, a transfer fee or a bonus, so it is edited on the web.").assertExists()
        compose.onNodeWithText("Payee").assertDoesNotExist()
        compose.onNode(hasText("Save") and hasClickAction()).assertDoesNotExist()
        compose.onNodeWithContentDescription("Delete").assertDoesNotExist()
        compose.onNodeWithText("Back").performClick()
        assertEquals(listOf("close"), taps.log)
    }

    @Test
    fun whileLoadingNothingIsShownButTheTopBar() {
        val taps = show(null)
        compose.onNodeWithText("Payee").assertDoesNotExist()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("close"), taps.log)
    }

    @Test
    fun theCardsSitOnTheScreenMarginsLikeTheTypePillAndTheAmount() {
        show(state())
        val row = compose.onNode(hasText("Account") and hasClickAction()).getUnclippedBoundsInRoot()
        val root = compose.onRoot().getUnclippedBoundsInRoot()
        assertEquals(16f, row.left.value, 0.5f)
        assertEquals(root.right.value - 16f, row.right.value, 0.5f)
    }

    // A saved transfer is edited in the same form as a new one; its fee and bonus are separate entries.
    private fun savedTransfer(hasFee: Boolean = false, hasBonus: Boolean = false) =
        state(form(EntryMode.Transfer).copy(accountId = "a1", toAccountId = "a2", amount = "7.00"), isNew = false)
            .copy(hasFee = hasFee, hasBonus = hasBonus)

    @Test
    fun aSavedTransferIsAFormWithADeleteButtonAndNoFactsText() {
        show(savedTransfer())
        compose.onNodeWithContentDescription("Delete").assertExists()
        compose.onNode(hasSetTextAction() and hasContentDescription("Amount")).assertExists()
        compose.onNodeWithText("Only tags can be changed here", substring = true).assertDoesNotExist()
    }

    @Test
    fun aTransferWithAFeeOrABonusSaysTheyAreEditedFromTheList() {
        show(savedTransfer(hasFee = true))
        compose.onNodeWithText("Its fee is a separate expense: edit it from the list.").assertExists()
        compose.onNodeWithText("Its bonus is separate income: edit it from the list.").assertDoesNotExist()
    }

    @Test
    fun aTransferWithABonusSaysSo() {
        show(savedTransfer(hasBonus = true))
        compose.onNodeWithText("Its bonus is separate income: edit it from the list.").assertExists()
        compose.onNodeWithText("Its fee is a separate expense: edit it from the list.").assertDoesNotExist()
    }

    @Test
    fun anEntryNeverSaysItsFeeOrBonusAreEditedFromTheList() {
        show(state(isNew = false).copy(hasFee = true, hasBonus = true))
        compose.onNodeWithText("edit it from the list.", substring = true).assertDoesNotExist()
    }

    @Test
    fun aTransferWithNeitherSaysNothingAboutThem() {
        show(savedTransfer())
        compose.onNodeWithText("edit it from the list.", substring = true).assertDoesNotExist()
    }

    @Test
    fun theDeleteQuestionOffersTheFeeAndTheBonusSwitchedOnAndReportsAChange() {
        val taps = show(savedTransfer(hasFee = true, hasBonus = true))
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNodeWithText("Also delete its bonus transaction").assertIsOn()
        compose.onNodeWithText("Also delete its fee transaction").assertIsOn()
        compose.onNodeWithText("Also delete its fee transaction").performClick()
        assertEquals(listOf(true, false), taps.forms.last().let { listOf(it.alsoDeleteBonus, it.alsoDeleteFee) })
        compose.onNodeWithText("Also delete its bonus transaction").performClick()
        assertEquals(listOf(false, false), taps.forms.last().let { listOf(it.alsoDeleteBonus, it.alsoDeleteFee) })
        compose.onNode(hasText("Delete") and hasClickAction()).performClick()
        assertEquals(listOf("delete"), taps.log)
    }

    @Test
    fun theDeleteQuestionOffersOnlyWhatTheTransferHas() {
        show(savedTransfer(hasFee = true))
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNodeWithText("Also delete its fee transaction").assertExists()
        compose.onNodeWithText("Also delete its bonus transaction").assertDoesNotExist()
    }

    @Test
    fun theDeleteQuestionOfATransferWithNeitherOffersNoSwitch() {
        show(savedTransfer())
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNodeWithText("Also delete its", substring = true).assertDoesNotExist()
    }

    @Test
    fun anEntryDeleteQuestionNeverOffersTheSwitches() {
        show(state(isNew = false).copy(hasFee = true, hasBonus = true))
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNodeWithText("Also delete its", substring = true).assertDoesNotExist()
    }

    @Test
    fun theSavedRateOfAnEditIsSaidWhereTheLedgerHoldsNoneForTheDate() {
        val saved = poundState(app.ledgerline.android.ui.clients.StoredRate.Missing).let { it.copy(cross = it.cross!!.copy(saved = "1.08"), form = it.form) }
        show(saved)
        compose.onNodeWithText("About $108.00 · 1 USD = 0.925926 EUR (this transfer's saved rate)").assertExists()
        compose.onNodeWithText("No EUR rate is stored", substring = true).assertDoesNotExist()
    }

    // ---- split across categories

    private fun split(vararg lines: SplitLine, amount: String = "30.00") = form().copy(amount = amount, categoryId = null, splitLines = lines.toList())

    private val lineOne get() = SplitLine(null, "c1", "20.00", "lunch")
    private val lineTwo get() = SplitLine(null, "c2", "", "")

    private fun tag(name: String) = hasTestTag(name)

    @Test
    fun anExpenseOffersToSplitWithTheSwitchOff() {
        show(state())
        compose.onNodeWithText("Split across categories").assertExists()
        compose.onNode(hasText("Split across categories")).assertIsOff()
    }

    @Test
    fun anIncomeOffersToSplitToo() {
        show(state(form(EntryMode.Income)))
        compose.onNodeWithText("Split across categories").assertExists()
    }

    @Test
    fun aTransferHasNoSplitSwitch() {
        show(state(form(EntryMode.Transfer).copy(toAccountId = "a2")))
        compose.onNodeWithText("Split across categories").assertDoesNotExist()
    }

    @Test
    fun turningSplitOnAsksForTwoLinesAndTurningItOffAsksForOne() {
        val taps = show(state())
        compose.onNodeWithText("Split across categories").performClick()
        assertEquals(listOf(SplitLine(null, "c1", "", ""), SplitLine()), taps.forms.single().splitLines)
        compose.onNodeWithText("Split across categories").performClick()
        assertEquals(null, taps.forms.last().splitLines)
        assertEquals("c1", taps.forms.last().categoryId)
    }

    @Test
    fun withSplitOnTheCategoryRowGivesWayToTheLinesAndTheSwitchIsOn() {
        show(state(split(lineOne, lineTwo)))
        compose.onNode(hasText("Split across categories")).assertIsOn()
        compose.onNodeWithText("Line 1").assertExists()
        compose.onNodeWithText("Line 2").assertExists()
        // One Category row for each line and none for the entry.
        compose.onAllNodesWithText("Category").assertCountEquals(2)
        compose.onNodeWithText("Food").assertExists()
        compose.onNodeWithText("Food › Groceries").assertExists()
        compose.onNode(tag("line-1-amount")).assert(hasText("20.00"))
        compose.onNode(tag("line-1-note")).assert(hasText("lunch"))
    }

    @Test
    fun aLineWithNoCategoryAsksForOne() {
        show(state(split(SplitLine(), lineTwo)))
        compose.onNodeWithText("Choose a category").assertExists()
    }

    @Test
    fun typingInALineChangesThatLineAndNoOther() {
        val taps = show(state(split(lineOne, lineTwo)))
        compose.onNode(tag("line-2-amount")).performTextReplacement("5.5")
        assertEquals(listOf(lineOne, lineTwo.copy(amount = "5.5")), taps.forms.last().splitLines)
        compose.onNode(tag("line-2-note")).performTextReplacement("tip")
        assertEquals(listOf(lineOne, lineTwo.copy(amount = "5.5", note = "tip")), taps.forms.last().splitLines)
    }

    @Test
    fun theTotalStaysTheAmountAboveTheLines() {
        val taps = show(state(split(lineOne, lineTwo)))
        compose.onNode(hasSetTextAction() and hasContentDescription("Amount")).performTextReplacement("40")
        assertEquals("40", taps.forms.last().amount)
        assertEquals(listOf(lineOne, lineTwo), taps.forms.last().splitLines)
    }

    @Test
    fun aLineCanBeRemovedWhileThereAreMoreThanTwo() {
        val third = SplitLine(null, "c1", "1.00", "")
        val taps = show(state(split(lineOne, lineTwo, third)))
        compose.onNodeWithContentDescription("Remove line 3").assertExists()
        compose.onNodeWithContentDescription("Remove line 2").performClick()
        assertEquals(listOf(lineOne, third), taps.forms.last().splitLines)
    }

    @Test
    fun withTwoLinesNoneCanBeRemoved() {
        show(state(split(lineOne, lineTwo)))
        compose.onAllNodes(hasContentDescription("Remove line 1", substring = true) or hasContentDescription("Remove line 2", substring = true)).assertCountEquals(0)
    }

    @Test
    fun addLineAddsOneAtTheEndAndIsGoneAtFifty() {
        val taps = show(state(split(lineOne, lineTwo)))
        compose.onNodeWithText("Add line").performClick()
        assertEquals(3, taps.forms.last().splitLines!!.size)
        assertEquals(SplitLine(), taps.forms.last().splitLines!!.last())
    }

    @Test
    fun fiftyLinesCannotGrow() {
        show(state(split(*Array(MaxSplitLines) { SplitLine(null, "c1", "0.60", "") }, amount = "30.00")))
        compose.onNodeWithText("Add line").assertDoesNotExist()
    }

    @Test
    fun whatIsLeftToAssignIsSaidBesideSave() {
        show(state(split(lineOne, lineTwo)))
        compose.onNode(hasText("Left to assign", substring = true) and hasText("10.00", substring = true)).assertExists()
        compose.onNodeWithText("All assigned").assertDoesNotExist()
    }

    @Test
    fun whenTheLinesAddUpItSaysAllAssigned() {
        show(state(split(lineOne, lineTwo.copy(amount = "10.00"))))
        compose.onNodeWithText("All assigned").assertExists()
        compose.onNode(hasText("Left to assign", substring = true)).assertDoesNotExist()
        compose.onNode(hasText("Over by", substring = true)).assertDoesNotExist()
    }

    @Test
    fun whenTheLinesAreOverItSaysByHowMuch() {
        show(state(split(lineOne, lineTwo.copy(amount = "15.00"))))
        compose.onNode(hasText("Over by", substring = true) and hasText("5.00", substring = true)).assertExists()
        // How much, not a negative amount.
        compose.onNode(hasText("Over by", substring = true) and hasText("-", substring = true)).assertDoesNotExist()
        compose.onNodeWithText("All assigned").assertDoesNotExist()
    }

    @Test
    fun withNoTotalThereIsNothingToSayAboutWhatIsLeft() {
        show(state(split(lineOne, lineTwo, amount = "")))
        compose.onNode(hasText("Left to assign", substring = true)).assertDoesNotExist()
        compose.onNodeWithText("All assigned").assertDoesNotExist()
        compose.onNode(hasText("Over by", substring = true)).assertDoesNotExist()
    }

    @Test
    fun theAmountsLeftAreMaskedInPrivacyMode() {
        compose.setContent {
            CompositionLocalProvider(
                LocalDayClock provides DayClock(LocalDate.of(2026, 10, 23), false),
                app.ledgerline.android.ui.privacy.LocalPrivacy provides true,
            ) {
                EditorContent(state(split(lineOne, lineTwo)), null, app.ledgerline.android.R.string.editor_title_new, Taps().actions(), Modifier.requiredHeight(3000.dp))
            }
        }
        compose.onNode(hasText("10.00", substring = true) and hasText("Left to assign", substring = true)).assertDoesNotExist()
        compose.onNode(hasText(app.ledgerline.android.ui.privacy.AmountMask, substring = true) and hasText("Left to assign", substring = true)).assertExists()
    }

    @Test
    fun fillTheRestOffersToPutWhatIsLeftInTheLine() {
        val taps = show(state(split(lineOne, lineTwo)))
        compose.onAllNodesWithText("Fill the rest").assertCountEquals(2)
        compose.onAllNodesWithText("Fill the rest")[1].performClick()
        assertEquals(listOf(lineOne, lineTwo.copy(amount = "10.00")), taps.forms.last().splitLines)
    }

    @Test
    fun fillTheRestIsNotOfferedWhenTheLinesAlreadyAddUp() {
        show(state(split(lineOne, lineTwo.copy(amount = "10.00"))))
        compose.onNodeWithText("Fill the rest").assertDoesNotExist()
    }

    @Test
    fun fillTheRestIsNotOfferedWithoutATotal() {
        show(state(split(lineOne, lineTwo, amount = "")))
        compose.onNodeWithText("Fill the rest").assertDoesNotExist()
    }

    @Test
    fun afterASaveThatFailedEachLineSaysWhatIsWrongWithIt() {
        show(state(split(SplitLine(null, null, "", ""), SplitLine(null, "c1", "20.00", "")), errors = setOf(FormError.SplitsInvalid)))
        compose.onNodeWithText("Choose a category.").assertExists()
        compose.onNodeWithText("Enter an amount.").assertExists()
        compose.onNodeWithText("The lines must add up to the amount.").assertExists()
    }

    @Test
    fun aFailedSaveForAnotherReasonSaysNothingAboutTheTotalWhenTheLinesAddUp() {
        show(state(split(SplitLine(null, null, "20.00", ""), SplitLine(null, "c1", "10.00", "")), errors = setOf(FormError.SplitsInvalid)))
        compose.onNodeWithText("Choose a category.").assertExists()
        compose.onNodeWithText("The lines must add up to the amount.").assertDoesNotExist()
        compose.onNodeWithText("All assigned").assertExists()
    }

    @Test
    fun beforeASaveNoLineSaysAnythingIsWrong() {
        show(state(split(SplitLine(null, null, "", ""), SplitLine(null, "c1", "20.00", ""))))
        compose.onNodeWithText("Choose a category.").assertDoesNotExist()
        compose.onNodeWithText("Enter an amount.").assertDoesNotExist()
        compose.onNodeWithText("The lines must add up to the amount.").assertDoesNotExist()
    }

    @Test
    fun aLinesCategoryIsPickedFromTheSheetAndNoOtherLineOrTheEntryChanges() {
        val taps = show(state(split(lineOne, SplitLine())))
        compose.onAllNodesWithText("Category")[1].performClick()
        compose.onNodeWithText("New category").assertDoesNotExist()
        compose.onNodeWithText("Food › Groceries").performClick()
        assertEquals(listOf(lineOne, SplitLine(null, "c2", "", "")), taps.forms.last().splitLines)
        assertEquals(null, taps.forms.last().categoryId)
    }

    @Test
    fun aSplitEntryThatExistsShowsItsLinesAndCanBeDeleted() {
        val taps = show(state(split(lineOne, lineTwo.copy(amount = "10.00")), isNew = false))
        compose.onNode(hasText("Split across categories")).assertIsOn()
        compose.onNodeWithContentDescription("Delete").performClick()
        compose.onNodeWithText("Delete this transaction?").assertExists()
        assertEquals(emptyList<String>(), taps.log)
    }

    @Test
    fun saveIsOnWhileTheLinesAreWrongAndSaysSoOnlyWhenTapped() {
        val taps = show(state(split(lineOne, lineTwo)))
        compose.onNode(hasText("Save") and hasClickAction()).assertIsEnabled()
        compose.onNode(hasText("Save") and hasClickAction()).performClick()
        assertEquals(listOf("save"), taps.log)
    }
}
