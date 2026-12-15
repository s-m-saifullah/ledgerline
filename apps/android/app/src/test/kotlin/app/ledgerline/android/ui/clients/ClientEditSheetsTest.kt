package app.ledgerline.android.ui.clients

import android.app.Application
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import app.ledgerline.android.online.WriteError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Add and Edit client sheet, the client's actions sheet and its three questions, as plain data. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ClientEditSheetsTest {
    @get:Rule
    val compose = createComposeRule()

    private val log = mutableListOf<String>()

    private val formActions = ClientFormActions(
        edit = { change -> log += "edit:${change(ClientForm())}" },
        save = { log += "save" },
        close = { log += "close" },
    )

    private fun showForm(ui: ClientFormUi) = compose.setContent { ClientFormSheetContent(ui, formActions) }

    private fun box(label: String) = compose.onNode(hasSetTextAction() and hasContentDescription(label))

    private val ana = contact("Ana", phone = "555", email = "ana@example.com", note = "Hi", id = "ana", version = 4)

    // ---- the form

    @Test
    fun anAddSheetHasTheFourBoxesAndAnEnabledAddButton() {
        showForm(ClientFormUi(ClientForm()))
        // The title and the button both say it.
        compose.onAllNodesWithText("Add client").assertCountEquals(2)
        for (label in listOf("Name", "Email", "Phone", "Note")) box(label).assertExists()
        compose.onNode(hasText("Add client") and hasClickAction()).assertIsEnabled()
    }

    @Test
    fun anEditSheetHasTheClientAsItIsAndSaveIsOffUntilSomethingChanges() {
        showForm(ClientFormUi(clientFormFor(ana)))
        compose.onNodeWithText("Edit client").assertExists()
        box("Name").assert(hasText("Ana"))
        box("Email").assert(hasText("ana@example.com"))
        box("Phone").assert(hasText("555"))
        box("Note").assert(hasText("Hi"))
        compose.onNode(hasText("Save") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun anEditedSheetCanBeSaved() {
        showForm(ClientFormUi(clientFormFor(ana).withNote("Bye")))
        compose.onNode(hasText("Save") and hasClickAction()).assertIsEnabled().performClick()
        assertEquals(listOf("save"), log)
    }

    @Test
    fun cancelClosesTheSheet() {
        showForm(ClientFormUi(ClientForm()))
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("close"), log)
    }

    @Test
    fun typingInEachBoxReportsAChangeToTheFormThroughItsOwnRule() {
        showForm(ClientFormUi(ClientForm()))
        box("Name").performTextReplacement("Ana")
        box("Email").performTextReplacement("ana@example.com")
        box("Phone").performTextReplacement("555")
        box("Note").performTextReplacement("Hi")
        assertTrue(log.any { it.contains("name=Ana") })
        assertTrue(log.any { it.contains("email=ana@example.com") })
        assertTrue(log.any { it.contains("phone=555") })
        assertTrue(log.any { it.contains("note=Hi") })
    }

    @Test
    fun noProblemIsSaidBeforeASaveHasBeenTried() {
        showForm(ClientFormUi(ClientForm(email = "x")))
        compose.onNodeWithText("Give this client a name.").assertDoesNotExist()
        compose.onNodeWithText("Enter an email like you@example.com.").assertDoesNotExist()
    }

    @Test
    fun afterASaveTriedEachProblemIsSaidUnderItsBox() {
        showForm(ClientFormUi(ClientForm(email = "x"), showProblems = true))
        compose.onNodeWithText("Give this client a name.").assertExists()
        compose.onNodeWithText("Enter an email like you@example.com.").assertExists()
    }

    @Test
    fun aFormWithNoProblemSaysNoneEvenAfterASaveTried() {
        showForm(ClientFormUi(ClientForm(name = "Ana"), showProblems = true))
        compose.onNodeWithText("Give this client a name.").assertDoesNotExist()
        compose.onNodeWithText("Enter an email like you@example.com.").assertDoesNotExist()
    }

    @Test
    fun whileSavingTheButtonSaysSoAndIsOff() {
        showForm(ClientFormUi(ClientForm(name = "Ana"), saving = true))
        compose.onNode(hasText("Saving…") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun aWriteErrorIsSaidInTheClientsWordsAndTheServersSentenceAsItIs() {
        showForm(ClientFormUi(ClientForm(name = "Ana"), error = WriteError.Offline))
        compose.onNodeWithText("Needs a connection. What you entered is kept.").assertExists()
    }

    @Test
    fun aRefusalShowsTheServersSentence() {
        showForm(ClientFormUi(ClientForm(name = "Ana"), error = WriteError.Rejected("This client changed.")))
        compose.onNodeWithText("This client changed.").assertExists()
    }

    @Test
    fun aForbiddenWriteNamesClients() {
        showForm(ClientFormUi(ClientForm(name = "Ana"), error = WriteError.Forbidden))
        compose.onNodeWithText("Your account can't change clients in this ledger.").assertExists()
    }

    // ---- the actions sheet

    private val menuActions = ClientMenuActions(
        edit = { log += "edit:${it.name}" },
        ask = { log += "ask:$it" },
        close = { log += "close" },
    )

    private fun showMenu(client: app.ledgerline.api.Contact) = compose.setContent { ClientActionsContent(client, menuActions) }

    @Test
    fun anActiveClientOffersEditArchiveAndDelete() {
        showMenu(ana)
        compose.onNodeWithText("Ana").assertExists()
        compose.onNodeWithText("Unarchive client").assertDoesNotExist()
        compose.onNodeWithText("Edit client").performClick()
        compose.onNodeWithText("Archive client").performClick()
        compose.onNodeWithText("Delete client").performClick()
        assertEquals(listOf("edit:Ana", "ask:Archive", "ask:Delete"), log)
    }

    @Test
    fun anArchivedClientOffersUnarchiveInsteadOfArchive() {
        showMenu(contact("Eve", archived = true))
        compose.onNodeWithText("Archive client").assertDoesNotExist()
        compose.onNodeWithText("Unarchive client").performClick()
        assertEquals(listOf("ask:Unarchive"), log)
    }

    // ---- the questions

    private val questionActions = ClientQuestionActions(confirm = { log += "confirm" }, dismiss = { log += "dismiss" })

    private fun showQuestion(ask: ClientAsk) = compose.setContent { ClientQuestion(ask, questionActions) }

    @Test
    fun archiveAsksWithTheWebsSentenceAndTheClientsName() {
        showQuestion(ClientAsk(ClientAction.Archive, "ana", "Ana", 4))
        compose.onNodeWithText("Archive this client?").assertExists()
        compose.onNodeWithText("Ana").assertExists()
        compose.onNodeWithText("Their history stays readable.").assertExists()
        compose.onNode(hasText("Archive") and hasClickAction()).performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("confirm", "dismiss"), log)
    }

    @Test
    fun unarchiveAsksWithItsOwnSentence() {
        showQuestion(ClientAsk(ClientAction.Unarchive, "ana", "Ana", 4))
        compose.onNodeWithText("Unarchive this client?").assertExists()
        compose.onNodeWithText("Their history is active again.").assertExists()
        compose.onNode(hasText("Unarchive") and hasClickAction()).performClick()
        assertEquals(listOf("confirm"), log)
    }

    @Test
    fun deleteAsksWithTheRuleAndOffersArchiveOnlyAsWordsNotAButton() {
        showQuestion(ClientAsk(ClientAction.Delete, "ana", "Ana", 4))
        compose.onNodeWithText("Delete this client?").assertExists()
        compose.onNodeWithText("Delete a client only after their services are deleted. Archive keeps the history.").assertExists()
        compose.onNode(hasText("Archive instead") and hasClickAction()).assertDoesNotExist()
        compose.onNode(hasText("Delete") and hasClickAction()).performClick()
        assertEquals(listOf("confirm"), log)
    }

    @Test
    fun aRefusalIsShownInsideTheQuestionAsTheServersSentence() {
        showQuestion(ClientAsk(ClientAction.Delete, "ana", "Ana", 4, error = WriteError.Rejected("This client has a loan record. Archive the client instead.")))
        compose.onNodeWithText("This client has a loan record. Archive the client instead.").assertExists()
    }

    @Test
    fun whileTheWriteIsOnItsWayEveryButtonIsOff() {
        showQuestion(ClientAsk(ClientAction.Archive, "ana", "Ana", 4, saving = true))
        compose.onNode(hasText("Archive") and hasClickAction()).assertIsNotEnabled()
        compose.onNode(hasText("Cancel") and hasClickAction()).assertIsNotEnabled()
    }
}
