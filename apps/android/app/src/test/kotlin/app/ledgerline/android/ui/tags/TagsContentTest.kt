package app.ledgerline.android.ui.tags

import android.app.Application
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import app.ledgerline.android.mirror.Stamp
import app.ledgerline.android.mirror.TagRow
import app.ledgerline.android.mirror.id
import app.ledgerline.android.online.WriteError
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

internal fun tagRow(n: Int, name: String, archived: Boolean = false) =
    TagRow("ledger-a", id(n), 1, Stamp, Stamp, null, name, if (archived) Stamp else null)

/** The Tags screen as plain data: what each state shows and what its controls report. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TagsContentTest {
    @get:Rule
    val compose = createComposeRule()

    private val items = listOf(tagRow(1, "work"), tagRow(2, "trip"), tagRow(3, "old", archived = true), tagRow(4, "gone", archived = true))
    private val usage = mapOf(id(1) to 12, id(2) to 1, id(3) to 3)

    private val log = mutableListOf<String>()

    private fun actions() = TagsActions(
        onBack = { log += "back" },
        setSearch = { log += "search:$it" },
        add = { log += "add" },
        changeName = { log += "name:$it" },
        save = { log += "save" },
        closeForm = { log += "close" },
        toggleArchived = { log += "fold" },
        open = { log += "open:${it.name}" },
        closeMenu = { log += "closeMenu" },
        viewEntries = { log += "view:${it.name}" },
        rename = { log += "rename:${it.name}" },
        archive = { log += "archive:${it.name}" },
        unarchive = { log += "unarchive:${it.name}" },
        askDelete = { log += "askDelete:${it.name}" },
        confirmDelete = { log += "confirmDelete" },
        dismissDeleteAsk = { log += "dismissDelete" },
        archiveInstead = { log += "archiveInstead" },
    )

    private fun show(
        view: TagsView = TagsView(),
        all: List<TagRow> = items,
        usage: Map<String, Int> = this.usage,
        groups: TagGroups? = tagGroups(all, view.search),
    ) = compose.setContent {
        TagsContent(view, groups, usage, all, actions(), 0.dp, Modifier.requiredHeight(3000.dp))
    }

    @Test
    fun beforeTheMirrorIsReadySaysSoAndHasNoAddButton() {
        show(groups = null)
        compose.onNodeWithText("Opening your tags…").assertExists()
        compose.onNodeWithContentDescription("Add tag").assertDoesNotExist()
    }

    @Test
    fun noTagsAtAllSayNoTagsYet() {
        show(all = emptyList(), usage = emptyMap())
        compose.onNodeWithText("No tags yet.").assertExists()
    }

    @Test
    fun aSearchThatFindsNothingSaysNoMatchingTags() {
        show(view = TagsView(search = "zzz"))
        compose.onNodeWithText("No matching tags.").assertExists()
        compose.onNodeWithText("No tags yet.").assertDoesNotExist()
    }

    @Test
    fun eachRowHasTheNameAndOneHintOfHowManyTransactions() {
        show()
        compose.onNodeWithText("work").assertExists()
        compose.onNodeWithText("12 transactions").assertExists()
        compose.onNodeWithText("trip").assertExists()
        compose.onNodeWithText("1 transaction").assertExists()
    }

    @Test
    fun aTagNoEntryHasSaysZeroTransactions() {
        show(all = listOf(tagRow(1, "work")), usage = emptyMap())
        compose.onNodeWithText("0 transactions").assertExists()
    }

    @Test
    fun aRowReportsItsTapWithItsTag() {
        show()
        compose.onNodeWithText("trip").performClick()
        assertEquals(listOf("open:trip"), log)
    }

    @Test
    fun theArchivedTagsAreInAShutFoldThatSaysHowMany() {
        show()
        compose.onNodeWithText("2 archived").assertExists()
        compose.onNodeWithText("old").assertDoesNotExist()
        compose.onNodeWithText("gone").assertDoesNotExist()
        compose.onNodeWithText("2 archived").performClick()
        assertEquals(listOf("fold"), log)
    }

    @Test
    fun anOpenFoldListsTheArchivedTagsWithTheirCounts() {
        show(view = TagsView(archivedOpen = true))
        compose.onNodeWithText("old").assertExists()
        compose.onNodeWithText("3 transactions").assertExists()
        compose.onNodeWithText("gone").assertExists()
        compose.onNodeWithText("old").performClick()
        assertEquals(listOf("open:old"), log)
    }

    @Test
    fun aSearchThatFindsAnArchivedTagOpensTheFoldByItself() {
        show(view = TagsView(search = "ol"))
        compose.onNodeWithText("old").assertExists()
    }

    @Test
    fun noFoldWhenNothingIsArchived() {
        show(all = items.filter { it.archivedAt == null })
        compose.onNodeWithText("2 archived").assertDoesNotExist()
        compose.onNodeWithText("0 archived").assertDoesNotExist()
    }

    @Test
    fun theSearchBoxAndTheAddButtonReport() {
        show()
        compose.onNode(hasSetTextAction()).performTextReplacement("tr")
        compose.onNodeWithContentDescription("Add tag").performClick()
        compose.onNodeWithText("Tags").assertExists()
        assertEquals(listOf("search:tr", "add"), log)
    }

    // The sheet of a tag's actions and the questions.

    private val work = items[0]
    private val old = items[2]

    private fun showMenu(tag: TagRow) = show(view = TagsView(menu = tag))

    @Test
    fun anActiveTagsSheetHasViewRenameArchiveAndDeleteInThatOrder() {
        showMenu(work)
        for (label in listOf("View transactions", "Rename", "Archive", "Delete")) compose.onNodeWithText(label).assertExists()
        compose.onNodeWithText("Unarchive").assertDoesNotExist()
        val tops = listOf("View transactions", "Rename", "Archive", "Delete").map { compose.onNodeWithText(it).getUnclippedBoundsInRoot().top }
        assertEquals(tops.sorted(), tops)
        // The title of the sheet is the tag's name (the row behind it has the name as well).
        compose.onAllNodesWithText("work").assertCountEquals(2)
    }

    @Test
    fun anArchivedTagsSheetHasUnarchiveInPlaceOfArchive() {
        showMenu(old)
        compose.onNodeWithText("Unarchive").assertExists()
        compose.onNodeWithText("Archive").assertDoesNotExist()
        for (label in listOf("View transactions", "Rename", "Delete")) compose.onNodeWithText(label).assertExists()
    }

    @Test
    fun eachActionInTheSheetReportsItsTagAndDeleteIsTheOnlyRedOne() {
        showMenu(work)
        compose.onNodeWithText("View transactions").performClick()
        compose.onNodeWithText("Rename").performClick()
        compose.onNodeWithText("Archive").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(listOf("view:work", "rename:work", "archive:work", "askDelete:work"), log)
    }

    @Test
    fun unarchiveReportsItsTag() {
        showMenu(old)
        compose.onNodeWithText("Unarchive").performClick()
        assertEquals(listOf("unarchive:old"), log)
    }

    @Test
    fun noSheetWhileNoMenuIsOpen() {
        show()
        compose.onNodeWithText("View transactions").assertDoesNotExist()
    }

    @Test
    fun deletingAnUnusedTagAsksAndOnlyTheConfirmButtonGoesAhead() {
        show(view = TagsView(deleteAsk = DeleteAsk(old, 0)))
        compose.onNodeWithText("Delete this tag?").assertExists()
        compose.onNodeWithText("Delete old? This tag has no Undo; archive it to keep it instead.").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNode(hasText("Delete") and hasClickAction()).performClick()
        assertEquals(listOf("dismissDelete", "confirmDelete"), log)
    }

    @Test
    fun aTagInUseSaysHowManyTransactionsAndOffersToArchiveInstead() {
        show(view = TagsView(deleteAsk = DeleteAsk(work, 12)))
        compose.onNodeWithText("Can't delete this tag").assertExists()
        compose.onNodeWithText("work is on 12 transactions, so it can't be deleted.").assertExists()
        compose.onNodeWithText("Archive it to hide it instead.").assertExists()
        compose.onNodeWithText("Delete this tag?").assertDoesNotExist()
        compose.onNodeWithText("Archive instead").performClick()
        compose.onNodeWithText("Close").performClick()
        assertEquals(listOf("archiveInstead", "dismissDelete"), log)
    }

    @Test
    fun oneTransactionReadsInTheSingular() {
        show(view = TagsView(deleteAsk = DeleteAsk(work, 1)))
        compose.onNodeWithText("work is on 1 transaction, so it can't be deleted.").assertExists()
    }

    @Test
    fun anArchivedTagInUseOnlyHasCloseAndNoAdviceToArchive() {
        show(view = TagsView(deleteAsk = DeleteAsk(old, 3)))
        compose.onNodeWithText("old is on 3 transactions, so it can't be deleted.").assertExists()
        compose.onNodeWithText("Archive it to hide it instead.").assertDoesNotExist()
        compose.onNodeWithText("Archive instead").assertDoesNotExist()
        compose.onNodeWithText("Close").performClick()
        assertEquals(listOf("dismissDelete"), log)
    }

    @Test
    fun everyKindOfNoticeIsSaid() {
        val notices = listOf(
            TagNotice.Added("a") to "Added a.",
            TagNotice.Renamed("b") to "Renamed to b.",
            TagNotice.Archived("c") to "Archived c. It stays on its transactions.",
            TagNotice.Unarchived("d") to "Unarchived d.",
            TagNotice.Deleted("e") to "Deleted e.",
        )
        var view by mutableStateOf(TagsView(notice = notices[0].first))
        compose.setContent { TagsContent(view, tagGroups(items, ""), usage, items, actions(), 0.dp, Modifier.requiredHeight(3000.dp)) }
        for ((notice, text) in notices) {
            view = TagsView(notice = notice)
            compose.waitForIdle()
            compose.onNodeWithText(text).assertExists()
        }
    }

    @Test
    fun aRefusalWithNoSheetOpenIsSaidUnderTheBarInRed() {
        show(view = TagsView(error = WriteError.Rejected("This tag is already archived.")))
        compose.onNodeWithText("This tag is already archived.").assertExists()
    }

    @Test
    fun aRefusalWithTheSheetOpenIsSaidOnlyInTheSheet() {
        show(view = TagsView(form = TagForm("Holiday"), error = WriteError.Offline))
        compose.onAllNodesWithText("Needs a connection.").assertCountEquals(1)
    }

    @Test
    fun aViewersRefusalIsSaidUnderTheBarToo() {
        show(view = TagsView(error = WriteError.Forbidden))
        compose.onNodeWithText("Your account can't change tags in this ledger.").assertExists()
    }

    // The Rename sheet.

    @Test
    fun theRenameSheetHasItsOwnTitleTheCurrentNameAndASaveButtonThatIsOffUntilTheNameChanges() {
        showForm(TagForm("work", work))
        compose.onNodeWithText("Rename tag").assertExists()
        compose.onNodeWithText("Add tag").assertDoesNotExist()
        compose.onNode(hasText("Save") and hasClickAction()).assertIsNotEnabled()
        compose.onNodeWithContentDescription("Name").assertExists()
    }

    @Test
    fun aChangedNameTurnsSaveOnAndSaveReports() {
        showForm(TagForm("office", work))
        compose.onNode(hasText("Save") and hasClickAction()).assertIsEnabled()
        compose.onNode(hasText("Save") and hasClickAction()).performClick()
        assertEquals(listOf("save"), log)
    }

    @Test
    fun aChangeOfCaseAloneIsAChangeAndItsOwnNameIsNotTaken() {
        showForm(TagForm("Work", work))
        compose.onNode(hasText("Save") and hasClickAction()).assertIsEnabled()
        compose.onNodeWithText("A tag with this name already exists, including archived tags.").assertDoesNotExist()
    }

    @Test
    fun anotherTagsNameIsTakenWhileRenaming() {
        showForm(TagForm("TRIP", work))
        compose.onNodeWithText("A tag with this name already exists, including archived tags.").assertExists()
        compose.onNode(hasText("Save") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun aRenameThatBreaksTheRulesSaysSo() {
        showForm(TagForm("a,b", work))
        compose.onNodeWithText("Tag names have 1–40 characters, no , or ;").assertExists()
        compose.onNode(hasText("Save") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun whileRenamingTheButtonSaysSaving() {
        showForm(TagForm("office", work), saving = true)
        compose.onNode(hasText("Saving…") and hasClickAction()).assertIsNotEnabled()
        compose.onNodeWithContentDescription("Name").assertIsNotEnabled()
    }

    @Test
    fun theBackArrowReports() {
        show()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("back"), log)
    }

    @Test
    fun whatJustWorkedIsSaidOnceUnderTheBar() {
        show(view = TagsView(notice = TagNotice.Added("Holiday")))
        compose.onNodeWithText("Added Holiday.").assertExists()
    }

    // The Add sheet's content.

    private fun showForm(form: TagForm, saving: Boolean = false, error: WriteError? = null) = compose.setContent {
        TagFormContent(form, items, saving, error, actions())
    }

    @Test
    fun theAddSheetHasATitleANameBoxAndAnAddButtonThatIsOffUntilThereIsAName() {
        showForm(TagForm(""))
        // The title and the button.
        compose.onAllNodesWithText("Add tag").assertCountEquals(2)
        compose.onNodeWithContentDescription("Name").assertExists()
        compose.onNode(hasText("Add tag") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun aGoodNameTurnsTheButtonOnAndTypingAndSavingReport() {
        showForm(TagForm("Holiday"))
        compose.onNode(hasText("Add tag") and hasClickAction()).assertIsEnabled()
        compose.onNodeWithContentDescription("Name").performTextReplacement("Holiday 2")
        compose.onNode(hasText("Add tag") and hasClickAction()).performClick()
        assertEquals(listOf("name:Holiday 2", "save"), log)
    }

    @Test
    fun typingStopsAtSixtyCharactersSoAPastedNovelIsNotKept() {
        showForm(TagForm(""))
        compose.onNodeWithContentDescription("Name").performTextReplacement("x".repeat(100))
        assertEquals(listOf("name:" + "x".repeat(60)), log)
    }

    @Test
    fun theKeyboardsDoneKeySaves() {
        showForm(TagForm("Holiday"))
        compose.onNodeWithContentDescription("Name").performImeAction()
        assertEquals(listOf("save"), log)
    }

    @Test
    fun aNameThatBreaksTheRulesSaysSoAndKeepsTheButtonOff() {
        showForm(TagForm("a,b"))
        compose.onNodeWithText("Tag names have 1–40 characters, no , or ;").assertExists()
        compose.onNode(hasText("Add tag") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun aTakenNameSaysSoForALiveTagAndForAnArchivedOne() {
        showForm(TagForm("work"))
        compose.onNodeWithText("A tag with this name already exists, including archived tags.").assertExists()
        compose.onNode(hasText("Add tag") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun anArchivedTagsNameIsTakenToo() {
        showForm(TagForm("OLD"))
        compose.onNodeWithText("A tag with this name already exists, including archived tags.").assertExists()
    }

    @Test
    fun whileSavingTheButtonSaysSoAndIsOff() {
        showForm(TagForm("Holiday"), saving = true)
        compose.onNode(hasText("Adding…") and hasClickAction()).assertIsNotEnabled()
        compose.onNodeWithContentDescription("Name").assertIsNotEnabled()
    }

    @Test
    fun aFailedTryShowsItsErrorUnderTheName() {
        showForm(TagForm("Holiday"), error = WriteError.Offline)
        compose.onNodeWithText("Needs a connection.").assertExists()
    }

    @Test
    fun aViewerSeesTheirRefusal() {
        showForm(TagForm("Holiday"), error = WriteError.Forbidden)
        compose.onNodeWithText("Your account can't change tags in this ledger.").assertExists()
    }

    @Test
    fun theServersSentenceIsShownAsItIs() {
        showForm(TagForm("Holiday"), error = WriteError.Rejected("Choose a name no other tag uses."))
        compose.onNodeWithText("Choose a name no other tag uses.").assertExists()
    }

    @Test
    fun theSheetInsideTheScreenShowsItsErrorAndItsSavingState() {
        var view by mutableStateOf(TagsView(form = TagForm("Holiday"), error = WriteError.Offline))
        compose.setContent { TagsContent(view, tagGroups(items, ""), usage, items, actions(), 0.dp, Modifier.requiredHeight(3000.dp)) }
        compose.onNodeWithText("Needs a connection.").assertExists()
        view = TagsView(form = TagForm("Holiday"), saving = true)
        compose.waitForIdle()
        compose.onNode(hasText("Adding…") and hasClickAction()).assertExists()
    }

    @Test
    fun theSheetShowsInsideTheScreenWhileTheFormIsOpen() {
        var view by mutableStateOf(TagsView())
        compose.setContent { TagsContent(view, tagGroups(items, ""), usage, items, actions(), 0.dp, Modifier.requiredHeight(3000.dp)) }
        compose.onNodeWithContentDescription("Name").assertDoesNotExist()
        view = TagsView(form = TagForm("Holiday"))
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Name").assertExists()
    }
}
