package app.ledgerline.android.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.InputRow
import app.ledgerline.android.ui.design.LinkButton
import app.ledgerline.android.ui.design.PickRow
import app.ledgerline.android.ui.design.RowHeight
import app.ledgerline.android.ui.design.TouchTarget
import app.ledgerline.android.ui.privacy.money
import app.ledgerline.android.ui.privacy.spokenWhenPrivate
import app.ledgerline.android.ui.theme.LocalPalette

/** What one line's card asks of the screen: the line, what is wrong with it after a failed save, and what its controls do. */
internal class SplitLineCard(
    val number: Int,
    val line: SplitLine,
    val categoryLabel: String,
    val issues: LineIssues?,
    val currency: String,
    /** Whether "Fill the rest" would change the line (there is a total, and something is left or the line holds less). */
    val canFill: Boolean,
    val canRemove: Boolean,
    val onChange: ((SplitLine) -> SplitLine) -> Unit,
    val onRemove: () -> Unit,
    val onFill: () -> Unit,
    val onPickCategory: () -> Unit,
)

/** One line of a split entry in its own card: its number (and a remove button), its category, its amount and its note. */
@Composable
internal fun SplitLineCard(card: SplitLineCard, modifier: Modifier = Modifier) {
    val line = card.line
    val amountIssue = card.issues?.amount?.issue()
    GroupedListCard(modifier) {
        row {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = RowHeight).padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.editor_split_line, card.number),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                if (card.canRemove) {
                    val remove = stringResource(R.string.editor_split_remove, card.number)
                    Row(
                        modifier = Modifier.size(TouchTarget).clickable(onClick = card.onRemove, role = Role.Button).semantics { contentDescription = remove },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = null, tint = LocalPalette.current.muted, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        row {
            PickRow(
                stringResource(R.string.editor_category), card.categoryLabel, stringResource(R.string.editor_choose_category),
                if (card.issues?.categoryMissing == true) stringResource(R.string.editor_error_category) else null,
                card.onPickCategory,
            )
        }
        row {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = RowHeight - 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.editor_amount), style = MaterialTheme.typography.bodyMedium, color = LocalPalette.current.muted)
                    AmountField(
                        value = line.amount,
                        onValueChange = { text -> card.onChange { it.copy(amount = text) } },
                        digits = currencyDigits(card.currency),
                        centsFirst = LocalCentsFirst.current,
                        label = stringResource(R.string.editor_split_line_amount, card.number),
                        isError = amountIssue != null,
                        compact = true,
                        modifier = Modifier.weight(1f),
                        fieldModifier = Modifier.testTag("line-${card.number}-amount"),
                    )
                    if (card.canFill) LinkButton(stringResource(R.string.editor_split_fill), card.onFill)
                }
                if (amountIssue != null) {
                    Text(stringResource(amountIssue.messageRes()), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 4.dp))
                }
            }
        }
        row {
            InputRow(
                stringResource(R.string.editor_note), line.note, onChange = { text -> card.onChange { it.copy(note = text) } },
                fieldModifier = Modifier.testTag("line-${card.number}-note"),
            )
        }
    }
}

/**
 * What is still to assign, pinned above Save: "Left to assign", "All assigned" or "Over by" (the amounts masked in privacy
 * mode), and after a failed save, a sentence when the lines do not add up. Nothing while the total is not an amount.
 */
@Composable
internal fun SplitFooter(left: Long?, currency: String, failed: Boolean) {
    if (left == null) return
    val palette = LocalPalette.current
    val shown = money(kotlin.math.abs(left), currency)
    val text = when {
        left > 0 -> stringResource(R.string.editor_split_left, shown.text)
        left < 0 -> stringResource(R.string.editor_split_over, shown.text)
        else -> stringResource(R.string.editor_split_done)
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            // Over is always an error; short of the total is one only once a save has said so.
            color = if (left < 0 || (left > 0 && failed)) palette.danger else palette.muted,
            modifier = Modifier.spokenWhenPrivate(shown.spoken),
        )
        if (failed && left != 0L) {
            Text(stringResource(R.string.editor_error_split_total), style = MaterialTheme.typography.bodyMedium, color = palette.danger)
        }
    }
}
