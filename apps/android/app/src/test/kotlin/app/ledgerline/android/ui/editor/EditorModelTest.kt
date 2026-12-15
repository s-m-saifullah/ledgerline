package app.ledgerline.android.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class EditorModelTest {
    private val form = EditorForm(EntryMode.Transfer, "5", "a1", "a2", null, "2026-10-23", "", "", emptyList())

    @Test
    fun swappingExchangesFromAndToAndNothingElse() {
        val swapped = form.swapped()
        assertEquals("a2", swapped.accountId)
        assertEquals("a1", swapped.toAccountId)
        assertEquals(form.copy(accountId = "a2", toAccountId = "a1"), swapped)
    }

    @Test
    fun swappingATransferBetweenTwoCurrenciesKeepsEachFigureWithItsCurrencyAndDropsTheRate() {
        val typed = form.copy(amount = "100.00", received = "89.15", rateTyped = "1.1")
        val swapped = typed.swapped(crossCurrency = true)
        assertEquals("89.15", swapped.amount)
        assertEquals("100.00", swapped.received)
        assertEquals("", swapped.rateTyped)
        assertEquals("a2", swapped.accountId)
        assertEquals("a1", swapped.toAccountId)
    }

    @Test
    fun swappingATransferInOneCurrencyLeavesTheAmountAndDropsAStaleRate() {
        val swapped = form.copy(received = "7", rateTyped = "1.1").swapped()
        assertEquals("5", swapped.amount)
        assertEquals("7", swapped.received)
        assertEquals("", swapped.rateTyped)
    }

    @Test
    fun swappingTwiceIsWhereItStarted() {
        assertEquals(form, form.swapped().swapped())
    }

    private val entry = EditorForm(EntryMode.Expense, "30.00", "a1", null, "c1", "2026-10-23", "", "", emptyList())

    @Test
    fun splitOnMakesTwoLinesTheFirstInTheEntrysCategory() {
        val split = entry.splitOn()
        assertEquals(listOf(SplitLine(categoryId = "c1"), SplitLine()), split.splitLines)
        // The entry keeps its own category for when split is switched off.
        assertEquals("c1", split.categoryId)
        assertEquals(entry.copy(splitLines = split.splitLines), split)
    }

    @Test
    fun splitOnWithoutACategoryMakesTwoEmptyLines() {
        assertEquals(listOf(SplitLine(), SplitLine()), entry.copy(categoryId = null).splitOn().splitLines)
    }

    @Test
    fun splitOnKeepsTheLinesAnEntryAlreadyHas() {
        val lines = listOf(SplitLine("s1", "c1", "10.00", "a"), SplitLine("s2", "c2", "20.00", ""), SplitLine(null, "c3", "", ""))
        assertEquals(lines, entry.copy(splitLines = lines).splitOn().splitLines)
    }

    @Test
    fun splitOffGivesTheCategoryBackAndDropsTheLines() {
        val off = entry.splitOn().setLine(0) { it.copy(categoryId = "c2") }.splitOff()
        assertEquals(null, off.splitLines)
        assertEquals("c1", off.categoryId)
        assertEquals(entry, off)
    }

    @Test
    fun splitOffTakesTheFirstLinesCategoryWhenTheEntryHadNone() {
        val web = entry.copy(categoryId = null, splitLines = listOf(SplitLine("s1", "c2", "10.00", ""), SplitLine("s2", "c3", "20.00", "")))
        assertEquals("c2", web.splitOff().categoryId)
        // A first line with no category leaves it empty.
        assertEquals(null, entry.copy(categoryId = null).splitOn().splitOff().categoryId)
    }

    @Test
    fun splitOffOnAnEntryThatIsNotSplitChangesNothing() {
        assertEquals(entry, entry.splitOff())
    }

    @Test
    fun aLineIsAddedAtTheEndUpToFifty() {
        val three = entry.splitOn().addLine()
        assertEquals(3, three.splitLines!!.size)
        assertEquals(SplitLine(), three.splitLines!!.last())
        val full = entry.copy(splitLines = List(MaxSplitLines) { SplitLine(categoryId = "c$it") })
        assertEquals(full, full.addLine())
        assertEquals(MaxSplitLines, full.copy(splitLines = full.splitLines!!.drop(1)).addLine().splitLines!!.size)
        // Nothing to add to when split is off.
        assertEquals(entry, entry.addLine())
    }

    @Test
    fun aLineIsRemovedDownToTwo() {
        val lines = listOf(SplitLine("s1", "c1", "1.00", ""), SplitLine("s2", "c2", "2.00", ""), SplitLine("s3", "c3", "3.00", ""))
        val form = entry.copy(splitLines = lines)
        assertEquals(listOf(lines[0], lines[2]), form.removeLine(1).splitLines)
        assertEquals(listOf(lines[1], lines[2]), form.removeLine(0).splitLines)
        assertEquals(lines.take(2), form.removeLine(2).splitLines)
        val two = entry.copy(splitLines = lines.take(2))
        assertEquals(two, two.removeLine(0))
        assertEquals(form, form.removeLine(3))
        assertEquals(form, form.removeLine(-1))
        assertEquals(entry, entry.removeLine(0))
    }

    @Test
    fun oneLineChangesAndTheOthersStay() {
        val form = entry.splitOn()
        val changed = form.setLine(1) { it.copy(amount = "5.00", note = "x") }
        assertEquals(listOf(form.splitLines!![0], SplitLine(null, null, "5.00", "x")), changed.splitLines)
        assertEquals(form, form.setLine(2) { it.copy(amount = "9") })
        assertEquals(form, form.setLine(-1) { it.copy(amount = "9") })
        assertEquals(entry, entry.setLine(0) { it.copy(amount = "9") })
    }
}
