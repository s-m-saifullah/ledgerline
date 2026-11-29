package app.ledgerline.android.mirror

/**
 * What the entries the filters find add up to in one currency, as the server's `/transactions/totals` answers it
 * and the web's Total card shows it: [moneyIn] the positive amounts, [moneyOut] the negative ones (so it is zero or
 * below), [net] their sum and [count] the entries. Minor units.
 */
data class CurrencyTotal(val currency: String, val moneyIn: Long, val moneyOut: Long, val net: Long, val count: Int)

/**
 * One row per currency, in code order, over the lines of the list: it counts what the list shows (pending entries, both
 * legs of a transfer, a split entry once by its whole amount). A currency with no lines has no row, so nothing found is
 * an empty list. Plain `Long` sums: a ledger cannot reach the end of the range (the server stops at 2^53).
 */
fun filteredTotals(lines: List<EntryLine>): List<CurrencyTotal> =
    lines.groupBy { it.currency }.toSortedMap().map { (currency, group) ->
        val moneyIn = group.sumOf { maxOf(it.amount, 0L) }
        val moneyOut = group.sumOf { minOf(it.amount, 0L) }
        CurrencyTotal(currency, moneyIn, moneyOut, moneyIn + moneyOut, group.size)
    }
