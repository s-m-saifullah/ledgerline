package app.ledgerline.android.ui.accounts

import android.app.Application
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.privacy.AmountMask
import app.ledgerline.android.ui.privacy.LocalPrivacy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Accounts screens as plain data: what each state shows and what its controls report. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AccountsContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val checking = item(accountRow(1, "Checking", "bank"), balance = 8_500)
    private val visa = item(accountRow(2, "Visa", "card"), balance = -5_000)
    private val old = item(accountRow(3, "Old savings", "savings", archived = true), balance = 100)
    private val groups = accountGroups(listOf(checking, visa, old))

    private val log = mutableListOf<String>()

    private fun actions() = AccountsActions(
        onBack = { log += "back" },
        add = { log += "add" },
        toggleArchived = { log += "fold" },
        open = { log += "open:${it.row.name}" },
        closeMenu = { log += "closeMenu" },
        edit = { log += "edit:${it.name}" },
        askArchive = { log += "askArchive:${it.name}" },
        askUnarchive = { log += "askUnarchive:${it.name}" },
        confirmArchive = { log += "confirmArchive" },
        dismissArchiveAsk = { log += "dismissArchive" },
        askDelete = { log += "askDelete:${it.name}" },
        confirmDelete = { log += "confirmDelete" },
        dismissDeleteAsk = { log += "dismissDelete" },
        archiveInstead = { log += "archiveInstead" },
        changeName = { log += "name:$it" },
        changeType = { log += "type:$it" },
        changeCurrency = { log += "currency:$it" },
        changeAmount = { log += "amount:$it" },
        changeNegative = { log += "negative:$it" },
        save = { log += "save" },
        closeForm = { log += "closeForm" },
    )

    private fun show(view: AccountsView = AccountsView(), groups: AccountGroups? = this.groups, privacy: Boolean = false) = compose.setContent {
        CompositionLocalProvider(LocalPrivacy provides privacy) {
            AccountsContent(view, groups, actions(), 0.dp, Modifier.requiredHeight(3000.dp))
        }
    }

    // ---- the list

    @Test
    fun beforeTheMirrorIsReadySaysSoAndHasNoAddButton() {
        show(groups = null)
        compose.onNodeWithText("Opening your accounts…").assertExists()
        compose.onNodeWithContentDescription("Add account").assertDoesNotExist()
    }

    @Test
    fun noAccountsAtAllSayNoAccountsYetAndTheAddButtonIsThere() {
        show(groups = accountGroups(emptyList()))
        compose.onNodeWithText("No accounts yet.").assertExists()
        compose.onNodeWithContentDescription("Add account").performClick()
        assertEquals(listOf("add"), log)
    }

    @Test
    fun theTwoGroupsHaveTheirCountsAndEachAccountItsNameItsOneHintAndItsBalance() {
        show()
        // Section labels are set in capitals, as on Home.
        compose.onNodeWithText("CASH AND BANKING (1)").assertExists()
        compose.onNodeWithText("CARDS AND LOANS (1)").assertExists()
        compose.onNodeWithText("Checking").assertExists()
        compose.onNodeWithText("Bank · USD").assertExists()
        compose.onNode(hasText("85.00", substring = true)).assertExists()
        compose.onNodeWithText("Visa").assertExists()
        compose.onNode(hasText("50.00", substring = true)).assertExists()
    }

    @Test
    fun theHintSaysWhatABalanceMeansWhenItIsNotPlainMoneyToHand() {
        show(
            groups = accountGroups(
                listOf(
                    item(accountRow(1, "Over", "bank"), -100), item(accountRow(2, "Owing", "card"), -100), item(accountRow(3, "Credit", "loan"), 100),
                    item(accountRow(4, "Yen", "wallet", currency = "JPY"), 0),
                ),
            ),
        )
        compose.onNodeWithText("Bank · USD · Overdrawn").assertExists()
        compose.onNodeWithText("Card · USD · Owed").assertExists()
        compose.onNodeWithText("Loan · USD · Credit").assertExists()
        compose.onNodeWithText("Wallet · JPY").assertExists()
    }

    @Test
    fun aRowOpensItsActions() {
        show()
        compose.onNodeWithText("Visa").performClick()
        assertEquals(listOf("open:Visa"), log)
    }

    @Test
    fun theBalancesAreMaskedInPrivacyMode() {
        show(privacy = true)
        compose.onNode(hasText("85.00", substring = true)).assertDoesNotExist()
        compose.onAllNodesWithText(AmountMask, substring = true).assertCountEquals(2)
    }

    @Test
    fun archivedAccountsAreInAShutFoldThatOpensOnATap() {
        show()
        compose.onNodeWithText("1 archived").assertExists()
        compose.onNodeWithText("Old savings").assertDoesNotExist()
        compose.onNodeWithText("1 archived").performClick()
        assertEquals(listOf("fold"), log)
    }

    @Test
    fun theOpenFoldListsThem() {
        show(AccountsView(archivedOpen = true))
        compose.onNodeWithText("Old savings").assertExists()
        compose.onNodeWithText("Savings · USD").assertExists()
    }

    @Test
    fun whatJustWorkedAndWhyAWriteDidNotAreSaidUnderTheToolbar() {
        show(AccountsView(notice = AccountNotice.Archived("Checking")))
        compose.onNodeWithText("Archived Checking.").assertExists()
    }

    @Test
    fun everyNoticeHasItsWords() {
        val words = mapOf(
            AccountNotice.Added("A") to "Added A.", AccountNotice.Saved("A") to "Saved A.", AccountNotice.Archived("A") to "Archived A.",
            AccountNotice.Unarchived("A") to "Unarchived A.", AccountNotice.Deleted("A") to "Deleted A.",
        )
        var shown by mutableStateOf<AccountNotice>(AccountNotice.Added("A"))
        compose.setContent { AccountsContent(AccountsView(notice = shown), groups, actions(), 0.dp, Modifier.requiredHeight(3000.dp)) }
        for ((notice, text) in words) {
            shown = notice
            compose.waitForIdle()
            compose.onNodeWithText(text).assertExists()
        }
    }

    @Test
    fun anErrorWithNoFormOpenIsSaidUnderTheToolbarInTheAccountsWords() {
        show(AccountsView(error = WriteError.Forbidden))
        compose.onNodeWithText("Your account can't change accounts in this ledger.").assertExists()
    }

    @Test
    fun backLeavesTheScreen() {
        show()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("back"), log)
    }

    // ---- the actions sheet and the questions

    @Test
    fun anActiveAccountsActionsAreEditArchiveAndDelete() {
        show(AccountsView(menu = checking))
        compose.onNodeWithText("Edit").performClick()
        compose.onNodeWithText("Archive").performClick()
        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Unarchive").assertDoesNotExist()
        assertEquals(listOf("edit:Checking", "askArchive:Checking", "askDelete:Checking"), log)
    }

    @Test
    fun anArchivedAccountsActionsHaveUnarchiveInPlaceOfArchive() {
        show(AccountsView(menu = old))
        compose.onNodeWithText("Unarchive").performClick()
        compose.onNodeWithText("Archive").assertDoesNotExist()
        assertEquals(listOf("askUnarchive:Old savings"), log)
    }

    @Test
    fun theArchiveQuestionNamesTheAccountAndConfirms() {
        show(AccountsView(archiveAsk = ArchiveAsk(checking.row, restore = false)))
        compose.onNodeWithText("Archive this account?").assertExists()
        compose.onNode(hasText("Checking", substring = true) and hasText("unarchive it", substring = true)).assertExists()
        compose.onNode(hasText("Archive") and hasClickAction()).performClick()
        assertEquals(listOf("confirmArchive"), log)
    }

    @Test
    fun theUnarchiveQuestionSaysTheAccountComesBack() {
        show(AccountsView(archiveAsk = ArchiveAsk(old.row, restore = true)))
        compose.onNodeWithText("Unarchive this account?").assertExists()
        compose.onNode(hasText("Old savings", substring = true) and hasText("comes back", substring = true)).assertExists()
        compose.onNode(hasText("Unarchive") and hasClickAction()).performClick()
        assertEquals(listOf("confirmArchive"), log)
    }

    @Test
    fun aDeleteNothingStopsAsksOnceAndSaysItHasNoUndo() {
        show(AccountsView(deleteAsk = DeleteAsk(visa.row, 0)))
        compose.onNodeWithText("Delete this account?").assertExists()
        compose.onNode(hasText("Visa", substring = true) and hasText("no Undo", substring = true)).assertExists()
        compose.onNode(hasText("Delete") and hasClickAction()).performClick()
        assertEquals(listOf("confirmDelete"), log)
    }

    @Test
    fun aDeleteThatEntriesStopSaysHowManyAndOffersArchiveInstead() {
        show(AccountsView(deleteAsk = DeleteAsk(checking.row, 2)))
        compose.onNodeWithText("Can't delete this account").assertExists()
        compose.onNode(hasText("Checking", substring = true) and hasText("2 transactions", substring = true)).assertExists()
        compose.onNodeWithText("Archive instead").performClick()
        compose.onNodeWithText("Close").performClick()
        assertEquals(listOf("archiveInstead", "dismissDelete"), log)
    }

    @Test
    fun oneEntrySaysTransactionInTheSingular() {
        show(AccountsView(deleteAsk = DeleteAsk(checking.row, 1)))
        compose.onNode(hasText("1 transaction,", substring = true)).assertExists()
    }

    @Test
    fun anArchivedAccountThatEntriesStopOnlyGetsClose() {
        show(AccountsView(deleteAsk = DeleteAsk(old.row, 3)))
        compose.onNodeWithText("Archive instead").assertDoesNotExist()
        compose.onNode(hasText("Close") and hasClickAction()).performClick()
        assertEquals(listOf("dismissDelete"), log)
    }

    // ---- the form

    private fun form(editing: AccountItem? = null, change: (AccountForm) -> AccountForm = { it }) =
        change(accountFormFor(editing?.row, "USD"))

    private fun showForm(
        form: AccountForm = form(),
        currencies: List<String> = listOf("USD"),
        showProblems: Boolean = false,
        saving: Boolean = false,
        error: WriteError? = null,
    ) = show(AccountsView(form = form, currencies = currencies, showProblems = showProblems, saving = saving, error = error))

    @Test
    fun aNewAccountFormHasANameATypeAndAnOpeningBalanceAndNoCurrencyRowWithOneCurrency() {
        showForm()
        // The title and the button both say it.
        compose.onAllNodesWithText("Add account").assertCountEquals(2)
        compose.onNode(hasSetTextAction() and hasContentDescription("Name")).assertExists()
        compose.onNodeWithText("Type").assertExists()
        compose.onNodeWithText("Bank").assertExists()
        compose.onNodeWithText("Opening balance").assertExists()
        compose.onNodeWithText("Currency").assertDoesNotExist()
        compose.onNodeWithContentDescription("Add account").assertDoesNotExist()
    }

    @Test
    fun theCurrencyRowIsThereForANewAccountWhenTheLedgerHasAnotherCurrency() {
        showForm(currencies = listOf("USD", "EUR"))
        compose.onNodeWithText("Currency").assertExists()
        // The currency row and the code beside the opening balance.
        compose.onAllNodesWithText("USD").assertCountEquals(2)
        compose.onNodeWithText("Currency").performClick()
        compose.onNodeWithText("EUR").performClick()
        assertEquals(listOf("currency:EUR"), log)
    }

    @Test
    fun anExistingAccountsCurrencyCannotBeChanged() {
        showForm(form(checking), currencies = listOf("USD", "EUR"))
        compose.onNodeWithText("Currency").assertDoesNotExist()
    }

    @Test
    fun anEditFormSaysEditAccountAndShowsTheAccountAsItIs() {
        showForm(form(checking) { it.copy(amount = "85.00") })
        compose.onNodeWithText("Edit account").assertExists()
        compose.onNode(hasTestTag("account-amount")).assert(hasText("85.00"))
    }

    @Test
    fun typingTheNameAndTheBalanceReportsThem() {
        showForm()
        compose.onNode(hasSetTextAction() and hasContentDescription("Name")).performTextReplacement("Savings jar")
        compose.onNode(hasTestTag("account-amount")).performTextReplacement("12.5")
        // A replacement clears the box and then types, so the clearing is reported as well.
        assertTrue("name:Savings jar" in log)
        assertTrue("amount:12.5" in log)
        assertTrue(log.all { it.startsWith("name:") || it.startsWith("amount:") })
    }

    @Test
    fun theTypeIsPickedFromTheSixInTheWebsOrder() {
        showForm()
        compose.onNodeWithText("Type").performClick()
        for (label in listOf("Cash", "Card", "Wallet", "Loan", "Savings")) compose.onNodeWithText(label).assertExists()
        compose.onNodeWithText("Card").performClick()
        assertEquals(listOf("type:card"), log)
    }

    @Test
    fun theDirectionControlSaysMoneyAvailableOrOverdrawnForMoneyToHand() {
        showForm()
        compose.onNodeWithText("Money available").assertIsSelected()
        compose.onNodeWithText("Overdrawn").performClick()
        assertEquals(listOf("negative:true"), log)
    }

    @Test
    fun theDirectionControlSaysCreditOrMoneyOwedForACardOrALoan() {
        showForm(form { it.withType("card") })
        compose.onNodeWithText("Money owed").assertIsSelected()
        compose.onNodeWithText("Credit").performClick()
        assertEquals(listOf("negative:false"), log)
    }

    @Test
    fun noProblemIsSaidBeforeASaveHasBeenTried() {
        showForm(form { it.copy(name = "", amount = "abc") })
        compose.onNodeWithText("Give this account a name.").assertDoesNotExist()
        compose.onNodeWithText("Enter a number, like 12.50.").assertDoesNotExist()
    }

    @Test
    fun afterASaveTriedEachProblemIsSaidUnderItsField() {
        showForm(form { it.copy(name = "", amount = "abc") }, showProblems = true)
        compose.onNodeWithText("Give this account a name.").assertExists()
        compose.onNodeWithText("Enter a number, like 12.50.").assertExists()
    }

    @Test
    fun aTooLongNameAndATooPreciseBalanceHaveTheirWords() {
        showForm(form { it.copy(name = "a".repeat(101), amount = "1.005") }, showProblems = true)
        compose.onNodeWithText("Use 100 characters or fewer.").assertExists()
        compose.onNodeWithText("This currency does not have that many decimals.").assertExists()
    }

    @Test
    fun saveSendsWhatIsTypedAndCancelLeaves() {
        showForm(form { it.copy(name = "Jar") })
        compose.onNode(hasText("Add account") and hasClickAction()).assertIsEnabled().performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("save", "closeForm"), log)
    }

    @Test
    fun anEditsSaveIsOffUntilSomethingChanges() {
        showForm(form(checking))
        compose.onNode(hasText("Save") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun anEditsSaveIsOnOnceSomethingChanged() {
        showForm(form(checking) { it.copy(name = "Main") })
        compose.onNode(hasText("Save") and hasClickAction()).assertIsEnabled().performClick()
        assertEquals(listOf("save"), log)
    }

    @Test
    fun whileSavingTheButtonSaysSoAndIsOff() {
        showForm(form { it.copy(name = "Jar") }, saving = true)
        compose.onNode(hasText("Saving…") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun aWriteErrorIsSaidInTheFormInTheAccountsWords() {
        showForm(form { it.copy(name = "Jar") }, error = WriteError.Offline)
        compose.onNodeWithText("Needs a connection.").assertExists()
    }

    @Test
    fun theServersSentenceIsShownAsItIs() {
        showForm(form { it.copy(name = "Jar") }, error = WriteError.Rejected("Choose an active account."))
        compose.onNode(hasText("Choose an active account.", substring = true)).assertExists()
    }
}
