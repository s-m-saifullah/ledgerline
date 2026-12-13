package app.ledgerline.android.ui.tags

import android.app.Application
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Typing in the search shortens the list below it. With the keyboard open the screen is short and the list is scrolled; a
 * shorter list must not pull the scroll position back and slide the search field under the owner's fingers. The search
 * sits in a fixed header above the list, so it must stay where it is (the rule every list with a search keeps).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TagsSearchStaysPutTest {
    @get:Rule
    val compose = createComposeRule()

    private val items = (1..30).map { tagRow(it, "Tag number $it") } + (1..4).map { tagRow(100 + it, "Old tag $it", archived = true) }

    private var search by mutableStateOf("")

    private fun searchTop() = compose.onNode(hasSetTextAction()).getUnclippedBoundsInRoot().top

    private fun show(height: Int) = compose.setContent {
        TagsContent(
            TagsView(search = search),
            tagGroups(items, search),
            items.associate { it.id to 2 },
            items,
            TagsActions({}, { search = it }, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}),
            0.dp,
            Modifier.height(height.dp),
        )
    }

    private fun scrolledThen(change: () -> Unit) {
        show(640)
        compose.onNode(hasScrollAction()).performTouchInput { swipeUp() }
        compose.waitForIdle()
        val before = searchTop()
        change()
        compose.waitForIdle()
        assertEquals(before, searchTop())
    }

    @Test
    fun theSearchFieldStaysWhereItIsWhenTheListGetsShorter() = scrolledThen { search = "number 1" }

    @Test
    fun theSearchFieldStaysWhereItIsWhenNothingMatches() = scrolledThen { search = "zzz" }

    @Test
    fun theSearchFieldStaysWhereItIsWhenOnlyArchivedTagsMatch() = scrolledThen { search = "Old tag" }

    @Test
    fun clearingTheSearchAlsoLeavesTheFieldWhereItIs() {
        show(640)
        search = "Tag"
        compose.waitForIdle()
        compose.onNode(hasScrollAction()).performTouchInput { swipeUp() }
        compose.waitForIdle()
        val before = searchTop()
        search = ""
        compose.waitForIdle()
        assertEquals(before, searchTop())
    }
}
