package app.ledgerline.android.ui.editor

import app.ledgerline.android.overlay.ShownSplit
import kotlinx.serialization.Serializable

/** The fewest and the most lines a split entry has (the server's limits). */
const val MinSplitLines = 2
const val MaxSplitLines = 50

/** One line of the form: [amount] and [note] as typed. [id] is the saved line's id, kept so an edit keeps the line. */
@Serializable
data class SplitLine(
    val id: String? = null,
    val categoryId: String? = null,
    val amount: String = "",
    val note: String = "",
)

/** One line ready to send: [amount] is signed like the entry's (an expense's lines are negative). */
data class SplitValues(val id: String?, val categoryId: String, val amount: Long, val note: String?)

/** What is wrong with one line: no category, or why its amount cannot be used (null when it can). */
data class LineIssues(val categoryMissing: Boolean = false, val amount: AmountInput? = null) {
    val none: Boolean get() = !categoryMissing && amount == null
}

/**
 * [issues] has one value per line. [left] is what is still to assign: the total less every usable line (null when the
 * total is not known). [ok] means the lines can be sent; [values] holds them then.
 */
data class SplitCheck(val issues: List<LineIssues>, val left: Long?, val ok: Boolean, val values: List<SplitValues>?)

/** The web's rules: 2 to 50 lines, each with a category and an exact positive amount, adding up to the total exactly. */
fun checkSplits(lines: List<SplitLine>, totalMinor: Long?, currency: String, kind: String): SplitCheck {
    val parsed = lines.map { parseAmount(it.amount, currency) }
    val issues = lines.mapIndexed { i, line ->
        LineIssues(categoryMissing = line.categoryId == null, amount = parsed[i].takeIf { it !is AmountInput.Valid })
    }
    val left = totalMinor?.let { it - parsed.sumOf { amount -> (amount as? AmountInput.Valid)?.minor ?: 0L } }
    val ok = lines.size in MinSplitLines..MaxSplitLines && issues.all { it.none } && left == 0L
    // The lines have the entry's direction: an expense's are negative.
    val sign = if (kind == "expense") -1L else 1L
    val values = if (ok) {
        lines.mapIndexed { i, line ->
            SplitValues(line.id, line.categoryId!!, sign * (parsed[i] as AmountInput.Valid).minor, line.note.trim().ifEmpty { null })
        }
    } else {
        null
    }
    return SplitCheck(issues, left, ok, values)
}

/** What is still to assign, or null when the total is not known. */
fun amountLeft(lines: List<SplitLine>, totalMinor: Long?, currency: String): Long? =
    totalMinor?.let { it - lines.sumOf { line -> (parseAmount(line.amount, currency) as? AmountInput.Valid)?.minor ?: 0L } }

/** The line at [index] takes everything still to assign (what it holds now included); nothing changes when that is not above zero. */
fun fillTheRest(lines: List<SplitLine>, index: Int, totalMinor: Long?, currency: String): List<SplitLine> {
    if (index !in lines.indices) return lines
    val left = amountLeft(lines, totalMinor, currency) ?: return lines
    val own = (parseAmount(lines[index].amount, currency) as? AmountInput.Valid)?.minor ?: 0L
    val take = left + own
    if (take <= 0) return lines
    return lines.mapIndexed { i, line -> if (i == index) line.copy(amount = amountText(take, currency)) else line }
}

/** The form lines of a saved or unsent split entry: positive amounts as text, a missing note as empty. */
fun splitLinesOf(splits: List<ShownSplit>, currency: String): List<SplitLine> =
    splits.map { SplitLine(it.id, it.categoryId, amountText(it.amount, currency), it.note.orEmpty()) }
