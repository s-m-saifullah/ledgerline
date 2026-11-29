package app.ledgerline.android.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.mirror.CurrencyTotal
import app.ledgerline.android.ui.design.FoldRow
import app.ledgerline.android.ui.design.LedgerCard
import app.ledgerline.android.ui.design.tabular
import app.ledgerline.android.ui.privacy.money
import app.ledgerline.android.ui.privacy.spokenWhenPrivate
import app.ledgerline.android.ui.theme.LocalPalette

/**
 * The Total card's state (the web's, ADR 0043 polish): [on] is Settings > Transactions > Show the total, [open] how the
 * owner left it, [totals] what the filtered list adds up to (null while the card is shut or not yet read), [onToggle]
 * opens or shuts it. [Off] is no card at all.
 */
data class TotalCard(val on: Boolean, val open: Boolean, val totals: List<CurrencyTotal>?, val onToggle: () -> Unit) {
    companion object {
        val Off = TotalCard(on = false, open = false, totals = null) {}
    }
}

/**
 * What everything the filters find adds up to: a shut "Total" row that opens to In, Out and Net, one block per currency
 * (a block carries its code only when there is more than one). Money in and a positive net are the accent, money out is
 * plain, and every figure goes through [money], so privacy mode hides it. The caller shows it only while a filter is
 * applied and something matches.
 */
@Composable
internal fun TotalCardView(card: TotalCard, modifier: Modifier = Modifier) {
    LedgerCard(modifier = modifier, padding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
        FoldRow(stringResource(R.string.total_title), card.open, onToggle = card.onToggle)
        val totals = card.totals
        if (card.open && !totals.isNullOrEmpty()) {
            HorizontalDivider(color = LocalPalette.current.border)
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                totals.forEach { total -> TotalBlock(total, named = totals.size > 1) }
            }
        }
    }
}

@Composable
private fun TotalBlock(total: CurrencyTotal, named: Boolean) {
    Column(modifier = Modifier.fillMaxWidth()) {
        if (named) Text(total.currency, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TotalLine(stringResource(R.string.insights_in), total.moneyIn, total.currency, plus = true)
        TotalLine(stringResource(R.string.insights_out), total.moneyOut, total.currency, plus = false)
        TotalLine(stringResource(R.string.insights_net), total.net, total.currency, plus = true)
    }
}

/** One labelled figure: the word at the left, the amount semibold and tabular at the right. */
@Composable
private fun TotalLine(label: String, amount: Long, currency: String, plus: Boolean) {
    val shown = money(amount, currency).let { if (plus) it.withPlus(amount) else it }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 32.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            shown.text,
            style = MaterialTheme.typography.titleMedium.tabular().copy(fontWeight = FontWeight.SemiBold),
            color = if (plus && amount > 0) MaterialTheme.colorScheme.primary else Color.Unspecified,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.spokenWhenPrivate(shown.spoken),
        )
    }
}
