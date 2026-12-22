package app.ledgerline.android.ui.loans

import android.app.Application
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.ledgerline.android.online.Online
import app.ledgerline.android.online.Paged
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.clients.contact
import app.ledgerline.android.ui.clients.homeLoans
import app.ledgerline.android.ui.clients.loan
import app.ledgerline.android.ui.clients.movement
import app.ledgerline.android.ui.clients.person
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.format.DayClock
import app.ledgerline.android.ui.format.LocalDayClock
import app.ledgerline.android.ui.privacy.LocalPrivacy
import app.ledgerline.api.LoanBalance
import app.ledgerline.api.LoanPerson
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Add loan, waiving, the starting balance, and a person's rename, archive and delete (the web's Loans page). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LoanParityContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val accounts = listOf(LoanAccount("a1", "Everyday checking", "USD"))
    private val people = listOf(LoanPersonChoice("sam", "Sam Rivera", false, listOf(HeldLoan("USD", 10_000, 2_500, 1))))
    private val adding = LoanForm.forPeople(people, accounts, listOf("USD", "EUR"), "2026-11-11")
    private val sam = LoanWho("sam", "Sam Rivera")
    private val log = mutableListOf<String>()

    private fun sheet(ui: LoanUi, private: Boolean = false) = compose.setContent {
        CompositionLocalProvider(LocalPrivacy provides private) {
            LoanSheetContent(
                ui,
                LoanActions(
                    edit = { change -> change(ui.form).let { log += "edit:${it.kind}|${it.iOwe}|${it.add?.chosen}" } },
                    save = { log += "save" }, dismissAsk = {}, confirm = { log += "confirm" }, close = {},
                ),
                Modifier.requiredHeight(3000.dp),
            )
        }
    }

    private fun there(vararg texts: String) = texts.forEach { compose.onNodeWithText(it).assertExists() }

    private fun gone(vararg texts: String) = texts.forEach { compose.onNodeWithText(it).assertDoesNotExist() }

    @Test
    fun addLoanAsksWhatHappenedAndWhoWithNobodyChosen() {
        sheet(LoanUi(adding))
        there("Add loan", "I lent", "I borrowed", "Already had", "Who", "Choose", "Paid from", "Lend")
        gone("Name", "They owe me")
        compose.onNodeWithText("I borrowed").performClick()
        assertEquals(listOf("edit:Borrow|false|"), log)
    }

    @Test
    fun aNewPersonHasANameRowAndSaveSaysWhatIsMissing() {
        sheet(LoanUi(LoanForm.forPeople(emptyList(), accounts, listOf("USD"), "2026-11-11"), errors = setOf(LoanProblem.NameMissing)))
        there("New person", "Name", "Enter the person's name.")
    }

    @Test
    fun aMissingPersonIsSaid() {
        sheet(LoanUi(adding, errors = setOf(LoanProblem.PersonMissing)))
        there("Choose who this is with.")
    }

    @Test
    fun aLoanAlreadyHadAsksWhoOwesWhomAndNoAccountOrDate() {
        sheet(LoanUi(adding.choosePerson("sam").withKind(LoanKind.Opening)))
        there("Changes no account.", "Sam Rivera owes me", "I owe Sam Rivera", "Currency", "Save existing loan", "Replaces $25.00 owed to you.")
        gone("Paid from", "Received into", "Date and note")
        compose.onNodeWithText("I owe Sam Rivera").performClick()
        assertEquals(listOf("edit:Opening|true|sam"), log)
    }

    @Test
    fun aStartingBalanceYouOwedIsReplacedInThoseWords() {
        sheet(LoanUi(LoanForm.change(sam, HeldLoan("USD", -100, -2_500, 1), "2026-11-11")))
        there("Change starting balance", "Replaces $25.00 you owed.")
        gone("Who", "I lent")
    }

    @Test
    fun hideAmountsMasksWhatIsReplaced() {
        sheet(LoanUi(adding.choosePerson("sam").withKind(LoanKind.Opening)), private = true)
        compose.onNodeWithText("$25.00", substring = true).assertDoesNotExist()
    }

    private fun waive(balance: Long) = LoanForm(sam, LoanKind.Waive, listOf(OpenLoan("USD", balance)), accounts, "2026-11-11")

    private val gifts = listOf(Choice("c1", "Gifts"))

    @Test
    fun waivingWhatTheyOweIsAnExpenseWithACategoryAndNoAmount() {
        sheet(LoanUi(waive(10_000).copy(categoryId = "c1"), expenseCategories = gifts))
        there("Waive what is left", "Sam Rivera owes you $100.00", "Recorded as an expense.", "Expense category", "Gifts", "Date and note", "Waive")
        gone("Amount (USD)", "Paid from", "Received into")
    }

    @Test
    fun waivingWhatYouOweIsIncome() {
        sheet(LoanUi(waive(-10_000), errors = setOf(LoanProblem.CategoryMissing)))
        there("Recorded as income.", "Income category", "Choose")
    }

    @Test
    fun theWaiverQuestionSaysWhatIsWrittenOff() {
        sheet(LoanUi(waive(10_000).copy(categoryId = "c1"), asking = true, expenseCategories = gifts))
        there("Waive what is left?", "Waive $100.00 that Sam Rivera owes you, as an expense in Gifts.")
        compose.onAllNodesWithText("Waive").assertCountEquals(2)
    }

    @Test
    fun hideAmountsMasksTheAmountAWaiverWritesOff() {
        // The amount was not typed, so the question keeps it hidden (only a just-typed amount is shown in full).
        sheet(LoanUi(waive(10_000).copy(categoryId = "c1"), asking = true, expenseCategories = gifts), private = true)
        compose.onNodeWithText("$100.00", substring = true).assertDoesNotExist()
    }

    private val taps = LoanPersonTaps(type = { log += "type:$it" }, confirm = { log += "confirm" }, close = { log += "close" })

    private val ask = PersonAsk(PersonTask.Delete, "sam", "Sam Rivera", null, null, null, 1, currency = "USD", dates = emptyList())

    private fun question(ui: PersonUi) = compose.setContent {
        CompositionLocalProvider(LocalDayClock provides DayClock(LocalDate.of(2026, 10, 23), is24Hour = false)) { LoanPersonSheet(ui, taps) }
    }

    @Test
    fun deletingALoanWithNoEntriesAsksFirst() {
        question(PersonUi(ask))
        there("Delete the USD loan?", "Deletes the balance with Sam Rivera, including the one from before Ledgerline. No account changes.")
        compose.onNodeWithText("Delete").performClick()
        assertEquals(listOf("confirm"), log)
    }

    @Test
    fun aLoanStillUsedListsItsDatesAndOffersOnlyClose() {
        question(PersonUi(ask.copy(dates = listOf("2026-10-02"), more = true)))
        there("The USD loan cannot be deleted yet", "and more.")
        compose.onNodeWithText("Oct 2", substring = true).assertExists()
        gone("Delete", "Cancel")
        compose.onNodeWithText("Close").performClick()
        assertEquals(listOf("close"), log)
    }

    @Test
    fun nothingCanBeDeletedWhileTheEntriesAreLookedUp() {
        question(PersonUi(ask.copy(dates = null)))
        there("Checking this loan…")
        compose.onNodeWithText("Delete").assertIsNotEnabled()
    }

    @Test
    fun archivingIsAQuestionAndARefusalShowsItsSentence() {
        question(PersonUi(ask.copy(task = PersonTask.Archive), error = WriteError.Rejected("Not now.")))
        there("Archive Sam Rivera?", "Balances and history are kept. No new loans until you unarchive.", "Not now.")
        compose.onNodeWithText("Archive").assertIsEnabled()
    }

    @Test
    fun renamingHasTheNameAndItsNote() {
        compose.setContent { RenameContent(PersonUi(ask.copy(task = PersonTask.Rename, typed = "Sam"), nameMissing = true), taps) }
        there("Rename", "Sam", "Enter the person's name.", "The name also changes on their balance account.")
        compose.onNodeWithText("Save name").performClick()
        assertEquals(listOf("confirm"), log)
    }

    // The list's + and a person's menu.

    private fun list(state: Online<Paged<LoanPerson>>) = compose.setContent {
        LoansListContent(
            Online.Ready(homeLoans(0, 0)), "", LoanFilter.Active, state,
            LoansListActions({}, {}, {}, {}, {}, {}, onAdd = { log += "add:${it.size}" }),
            Modifier.requiredHeight(3000.dp),
        )
    }

    @Test
    fun addLoanIsOfferedOnceEveryoneIsReadAndGetsThemAll() {
        list(Online.Ready(Paged(listOf(person("Sam"), person("Jo")), hasMore = false)))
        compose.onNodeWithContentDescription("Add loan").performClick()
        assertEquals(listOf("add:2"), log)
    }

    @Test
    fun addLoanWaitsWhileThereAreMorePeople() {
        list(Online.Ready(Paged(listOf(person("Sam")), hasMore = true)))
        compose.onNodeWithContentDescription("Add loan").assertDoesNotExist()
    }

    private fun personScreen(loans: List<LoanBalance>, archived: Boolean = false, lines: List<app.ledgerline.android.mirror.EntryLine> = emptyList()) = compose.setContent {
        PersonContent(
            Online.Ready(contact("Sam Rivera", origin = "loan", archived = archived)), Online.Ready(loans), lines,
            PersonActions(
                {}, {}, {}, onRepay = { log += "repay" }, onLend = { log += "lend" }, onBorrow = { log += "borrow" }, onWaive = { log += "waive" },
                onRename = { log += "rename" }, onArchive = { log += "archive" }, onUnarchive = { log += "unarchive" },
                onChangeStart = { log += "change:${it.currency}" }, onDelete = { log += "delete:${it.currency}" },
            ),
            Modifier.requiredHeight(3000.dp),
        )
    }

    private fun menu(name: String = "Sam Rivera") = compose.onNodeWithContentDescription("More actions for $name").performClick()

    @Test
    fun theMenuHasTheWebsActionsAndEachBalancesOwn() {
        personScreen(listOf(loan("USD", 10_000, opening = 2_500), loan("EUR", 0)))
        menu()
        there("Borrow money", "Waive what is left", "Rename", "Archive", "Change starting balance (USD)", "Delete the USD loan", "Delete the EUR loan")
        gone("Change starting balance (EUR)", "Unarchive")
        compose.onNodeWithText("Waive what is left").performClick()
        assertEquals(listOf("waive"), log)
    }

    @Test
    fun withNothingOpenThereIsNoWaiver() {
        personScreen(listOf(loan("USD", 0)))
        menu()
        gone("Waive what is left")
    }

    @Test
    fun anArchivedPersonHasOnlyRenameUnarchiveAndTheirBalances() {
        personScreen(listOf(loan("USD", 10_000, opening = 2_500)), archived = true)
        gone("Record repayment", "Lend money")
        menu("Sam Rivera (archived)")
        there("Rename", "Unarchive", "Change starting balance (USD)", "Delete the USD loan")
        gone("Borrow money", "Lend money", "Waive what is left")
        compose.onNodeWithText("Unarchive").performClick()
        assertEquals(listOf("unarchive"), log)
    }

    @Test
    fun theOpeningBalanceRowOpensToBeChanged() {
        personScreen(listOf(loan("USD", 10_000, opening = 2_500)))
        compose.onNodeWithText("Opening balance").performClick()
        assertEquals(listOf("change:USD"), log)
    }

    @Test
    fun aWaiverIsNotSaidAsMoneyThatMoved() {
        personScreen(
            listOf(loan("USD", 0)),
            lines = listOf(movement("a", "2026-10-02", -500).copy(kind = "expense"), movement("b", "2026-10-03", 700).copy(kind = "income")),
        )
        there("You waived", "They waived")
        gone("Sent", "Received")
    }
}
