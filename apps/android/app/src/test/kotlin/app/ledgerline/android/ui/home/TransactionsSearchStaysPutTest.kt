package app.ledgerline.android.ui.home

import android.app.Application
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import app.ledgerline.android.mirror.CurrencyTotal
import app.ledgerline.android.mirror.EntryFilters
import app.ledgerline.android.mirror.EntryLine
import app.ledgerline.android.overlay.ShownLine
import app.ledgerline.android.ui.theme.LedgerlineTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Typing in the Transactions search shortens the list below it, and the Total card appears and goes with the filters.
 * With the keyboard open the screen is short and the list is scrolled; the search, the Filters button and the chips sit
 * in a fixed header above the list, so none of that may move the search field under the owner's fingers (CONTRIBUTING.md).
 * The card is the list's first row: it pushes the days down by its own height and nothing else.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TransactionsSearchStaysPutTest {
    @get:Rule
    val compose = createComposeRule()

    private fun line(n: Int) =
        ShownLine(
            EntryLine("e$n", "2026-10-%02d".format(1 + n % 28), null, "expense", false, "cleared", -100L * n, "USD", "Shop $n", "Checking", "Food", null, null, "2026-10-22T10:00:00Z"),
            unsent = false,
        )

    // Forty entries on twenty-eight different days: far taller than the short screen.
    private val all = (1..40).map(::line)
    private var shown by mutableStateOf(all)
    private var filters by mutableStateOf(EntryFilters())
    private var open by mutableStateOf(true)

    private val usd = CurrencyTotal("USD", 0, -4_000, -4_000, 40)

    private fun searchTop() = compose.onNode(hasSetTextAction()).getUnclippedBoundsInRoot().top

    private fun show(height: Int) = compose.setContent {
        LedgerlineTheme {
            TransactionsContent(
                quietSync, Mirrored.Ready(shown), false, {}, filters, FilterOptions(), false, {}, { filters = it }, {}, {},
                total = TotalCard(on = true, open = open, totals = listOf(usd)) { open = !open },
                onOpen = {},
                modifier = Modifier.height(height.dp),
            )
        }
    }

    private fun scrolled() {
        compose.onNode(hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)).performTouchInput { swipeUp() }
        compose.waitForIdle()
    }

    @Test
    fun theSearchFieldStaysWhereItIsWhenTheListGetsShorterAndTheTotalAppears() {
        show(640)
        scrolled()
        val before = searchTop()

        shown = all.take(2)
        filters = EntryFilters(text = "Shop 1")
        compose.waitForIdle()
        assertEquals(before, searchTop())
    }

    @Test
    fun theSearchFieldStaysWhereItIsWhenNothingMatches() {
        show(640)
        scrolled()
        val before = searchTop()

        shown = emptyList()
        filters = EntryFilters(text = "zzz")
        compose.waitForIdle()
        assertEquals(before, searchTop())
    }

    @Test
    fun clearingTheSearchAlsoLeavesTheFieldWhereItIsAsTheTotalGoes() {
        shown = all.take(2)
        filters = EntryFilters(text = "Shop 1")
        show(640)
        compose.waitForIdle()
        val before = searchTop()

        shown = all
        filters = EntryFilters()
        compose.waitForIdle()
        assertEquals(before, searchTop())
    }

    @Test
    fun openingAndShuttingTheTotalLeavesTheFieldWhereItIs() {
        filters = EntryFilters(status = "cleared")
        show(640)
        compose.waitForIdle()
        val before = searchTop()

        open = false
        compose.waitForIdle()
        assertEquals(before, searchTop())
        open = true
        compose.waitForIdle()
        assertEquals(before, searchTop())
    }
}
