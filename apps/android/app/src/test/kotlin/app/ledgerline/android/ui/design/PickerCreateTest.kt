package app.ledgerline.android.ui.design

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A picker that can make what was typed (a new tag): the name box, the row under the list, its hint, its error. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PickerCreateTest {
    @get:Rule
    val compose = createComposeRule()

    private val few = listOf(Choice("a", "work"), Choice("b", "trip"))
    private val log = mutableListOf<String>()

    private fun make(creating: Boolean = false, error: String? = null) = PickerCreate(
        searchLabel = "Search or add a tag",
        label = { q -> q.takeIf { it.isNotBlank() && !it.contains(",") }?.let { "Create tag “$it”" } },
        invalid = { q -> "No commas".takeIf { q.contains(",") } },
        onCreate = { log += "create:$it" },
        creating = creating,
        creatingLabel = "Adding…",
        error = error,
    )

    private fun show(choices: List<Choice> = few, create: PickerCreate? = make()) = compose.setContent {
        PickerContent("Tags", choices, null, { log += "pick:$it" }, { log += "cancel" }, create = create)
    }

    private fun type(text: String) = compose.onNode(hasSetTextAction()).performTextReplacement(text)

    @Test
    fun theNameBoxIsThereEvenWithAFewChoices() {
        show()
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
    }

    @Test
    fun withoutTheOptionAFewChoicesHaveNoBoxAndNoCreateRow() {
        show(create = null)
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test
    fun nothingTypedOffersNothingToCreate() {
        show()
        compose.onNodeWithText("Create tag", substring = true).assertDoesNotExist()
    }

    @Test
    fun aTypedNameOffersTheRowAndATapReportsTheTrimmedText() {
        show()
        type("  Holiday ")
        compose.onNodeWithText("Create tag “Holiday”").performClick()
        assertEquals(listOf("create:Holiday"), log)
    }

    @Test
    fun theListStillNarrowsWhileTyping() {
        show()
        type("tr")
        compose.onNodeWithText("trip").assertExists()
        compose.onNodeWithText("work").assertDoesNotExist()
    }

    @Test
    fun aNameThatCannotBeUsedShowsItsHintAndNoRow() {
        show()
        type("a,b")
        compose.onNodeWithText("No commas").assertExists()
        compose.onNodeWithText("Create tag", substring = true).assertDoesNotExist()
    }

    @Test
    fun whileCreatingTheRowSaysSoAndTakesNoTap() {
        show(create = make(creating = true))
        type("Holiday")
        compose.onNodeWithText("Adding…").assertExists()
        compose.onNodeWithText("Adding…").assertIsNotEnabled()
        compose.onNodeWithText("Create tag “Holiday”").assertDoesNotExist()
    }

    @Test
    fun anErrorShowsForTheNameThatWasTriedAndGoesWhenTheNameChanges() {
        show(create = make(error = "Needs a connection."))
        type("Holiday")
        // Not tried yet, so nothing to say.
        compose.onNodeWithText("Needs a connection.").assertDoesNotExist()
        compose.onNodeWithText("Create tag “Holiday”").performClick()
        compose.onNodeWithText("Needs a connection.").assertExists()
        type("Holiday 2")
        compose.onNodeWithText("Needs a connection.").assertDoesNotExist()
    }

    @Test
    fun nothingChosenAndNothingTypedSaysNothingAtAll() {
        show(choices = emptyList())
        compose.onNodeWithText("Nothing matches.").assertDoesNotExist()
        type("zzz")
        compose.onNodeWithText("Nothing matches.").assertExists()
        compose.onNodeWithText("Create tag “zzz”").assertExists()
    }

    private val twelve = (1..12).map { Choice("c$it", "Tag $it") }

    @Test
    fun theRowIsOnScreenUnderALongListInASheetOfFixedHeight() {
        compose.setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                PickerContent("Tags", twelve, null, {}, {}, create = make())
            }
        }
        type("Holiday")
        compose.onNodeWithText("Create tag “Holiday”").assertIsDisplayed()
        compose.onNodeWithText("Cancel").assertIsDisplayed()
    }

    private fun topOfSheetAfterTyping(choices: List<Choice>, typed: String): Pair<Float, Float> {
        compose.setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                PickerContent("Tags", choices, null, {}, {}, create = make())
            }
        }
        val before = compose.onNodeWithText("Tags").getUnclippedBoundsInRoot().top.value
        type(typed)
        compose.waitForIdle()
        return before to compose.onNodeWithText("Tags").getUnclippedBoundsInRoot().top.value
    }

    private fun assertBoxStays(choices: List<Choice>, typed: String) {
        val (before, after) = topOfSheetAfterTyping(choices, typed)
        assertEquals("typed '$typed'", before, after, 0.5f)
    }

    @Test
    fun theNameBoxStaysWhereItIsWhenTheListNarrows() = assertBoxStays(few, "tr")

    @Test
    fun theNameBoxStaysWhereItIsWhenNothingMatches() = assertBoxStays(few, "zzz")

    @Test
    fun theNameBoxStaysWhereItIsWhenANameTheRowAcceptsIsTyped() = assertBoxStays(few, "Holiday")

    @Test
    fun theNameBoxStaysWhereItIsWhenTheHintAppears() = assertBoxStays(few, "a,b")

    @Test
    fun theNameBoxStaysWhereItIsWithNoTagsAtAll() = assertBoxStays(emptyList(), "Holiday")

    @Test
    fun theNameBoxStaysWhereItIsWhileTypingWithManyTags() {
        val (before, after) = topOfSheetAfterTyping(twelve, "Tag 12")
        assertEquals(before, after, 0.5f)
    }
}
