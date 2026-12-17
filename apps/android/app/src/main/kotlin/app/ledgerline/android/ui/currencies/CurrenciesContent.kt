package app.ledgerline.android.ui.currencies

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ledgerline.android.R
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.clients.BaseCurrency
import app.ledgerline.android.ui.design.CardGap
import app.ledgerline.android.ui.design.CodeAvatar
import app.ledgerline.android.ui.design.EmptyState
import app.ledgerline.android.ui.design.GroupedListCard
import app.ledgerline.android.ui.design.LedgerSheet
import app.ledgerline.android.ui.design.ListRow
import app.ledgerline.android.ui.design.LoadingNote
import app.ledgerline.android.ui.design.PickRow
import app.ledgerline.android.ui.design.PickerContent
import app.ledgerline.android.ui.design.PillTone
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SecondaryButton
import app.ledgerline.android.ui.design.SheetTitle
import app.ledgerline.android.ui.design.StatusPill
import app.ledgerline.android.ui.design.TopBar
import app.ledgerline.android.ui.design.TouchTarget
import app.ledgerline.android.ui.design.WriteCopy
import app.ledgerline.android.ui.design.text
import app.ledgerline.android.ui.theme.LocalPalette

internal val CurrencyWriteCopy = WriteCopy(forbidden = R.string.currency_error_forbidden, offline = R.string.write_error_offline)

/** What the Currencies screen's controls do, so its content stays a function of plain data. */
class CurrenciesActions(
    val onBack: () -> Unit,
    val add: () -> Unit,
    val showList: () -> Unit,
    val hideList: () -> Unit,
    val choose: (String) -> Unit,
    val closeForm: () -> Unit,
    val save: () -> Unit,
    val refreshRates: () -> Unit,
)

/**
 * The Currencies screen as plain data (ADR 0046): a top bar with Add, one card with the base currency first and each added
 * currency under it with its name and one hint (the newest rate, base first, and where it came from), and Refresh rates under
 * the card. The list is the phone's own copy, so it reads offline; adding and refreshing need a connection.
 */
@Composable
fun CurrenciesContent(
    view: CurrenciesView,
    items: List<CurrencyItem>?,
    actions: CurrenciesActions,
    bottomSpace: Dp,
    modifier: Modifier = Modifier,
) {
    view.form?.let { form ->
        LedgerSheet(actions.closeForm) {
            if (form.picking) {
                PickerContent(
                    title = stringResource(R.string.currency_form_currency),
                    choices = addableCurrencies(listOf(BaseCurrency) + items.orEmpty().map { it.code }),
                    selected = form.code.ifEmpty { null },
                    onSelect = actions.choose,
                    onCancel = actions.hideList,
                )
            } else {
                AddCurrencyContent(form, view.saving, view.error, actions)
            }
        }
    }
    Column(modifier) {
        TopBar(
            stringResource(R.string.currencies_title),
            onBack = actions.onBack,
            action = {
                if (items != null) {
                    val add = stringResource(R.string.currencies_add)
                    IconButton(onClick = actions.add, modifier = Modifier.size(TouchTarget).semantics { contentDescription = add }) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = null, tint = LocalPalette.current.accent)
                    }
                }
            },
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(top = CardGap, bottom = bottomSpace),
            verticalArrangement = Arrangement.spacedBy(CardGap),
        ) {
            // A sheet's own error is said in the sheet; one with no sheet open (a refresh) is said here.
            val problem = if (view.form == null) view.error else null
            if (problem != null) item { Message(problem.text(CurrencyWriteCopy), isError = true) }
            else view.notice?.let { notice -> item { Message(notice.text(), isError = false) } }
            if (items == null) {
                item { LoadingNote(stringResource(R.string.currencies_opening)) }
            } else {
                item {
                    GroupedListCard {
                        row {
                            ListRow(
                                title = currencyName(BaseCurrency),
                                leading = { CodeAvatar(BaseCurrency) },
                                badge = { StatusPill(stringResource(R.string.currency_base), PillTone.Accent) },
                            )
                        }
                        items.forEach { item -> row { CurrencyRowView(item) } }
                    }
                }
                if (items.isEmpty()) {
                    item { EmptyState(stringResource(R.string.currencies_only_base, BaseCurrency), stringResource(R.string.currencies_add_first) to actions.add) }
                } else {
                    item {
                        SecondaryButton(
                            stringResource(if (view.refreshing) R.string.currencies_refreshing else R.string.currencies_refresh),
                            onClick = actions.refreshRates,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = ScreenMargin),
                            enabled = !view.refreshing,
                        )
                    }
                }
            }
        }
    }
}

/** One added currency: its name and one hint, with its code in the tile. */
@Composable
private fun CurrencyRowView(item: CurrencyItem) {
    val hint = item.latest?.let { rate ->
        val sentence = rateLine(item, BaseCurrency).orEmpty()
        stringResource(if (rate.source == "manual") R.string.currency_rate_manual else R.string.currency_rate_fetched, sentence)
    } ?: stringResource(R.string.currency_no_rate)
    ListRow(title = currencyName(item.code), subtitle = hint, leading = { CodeAvatar(item.code) })
}

/** The Add currency sheet's content: a title, the Currency row that opens the list, and one button that is off until one is chosen. */
@Composable
internal fun AddCurrencyContent(form: AddCurrencyForm, saving: Boolean, error: WriteError?, actions: CurrenciesActions, modifier: Modifier = Modifier) {
    val side = Modifier.padding(horizontal = ScreenMargin)
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(side) { SheetTitle(stringResource(R.string.currency_form_title), actions.closeForm) }
        Column(side) {
            GroupedListCard {
                row {
                    PickRow(
                        stringResource(R.string.currency_form_currency),
                        form.code.takeIf { it.isNotEmpty() }?.let { "${currencyName(it)} ($it)" }.orEmpty(),
                        stringResource(R.string.currency_form_choose),
                        null,
                        actions.showList,
                    )
                }
            }
        }
        error?.let {
            Text(
                it.text(CurrencyWriteCopy),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
                modifier = side.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        PrimaryButton(
            stringResource(if (saving) R.string.currency_saving else R.string.currency_save_add),
            onClick = actions.save,
            modifier = side.fillMaxWidth(),
            enabled = !saving && form.code.isNotEmpty(),
        )
    }
}

@Composable
private fun CurrencyNotice.text(): String = when (this) {
    is CurrencyNotice.Added -> stringResource(R.string.currency_notice_added, code)
    is CurrencyNotice.Refreshed -> buildList {
        val updated = result.updated.toInt()
        add(if (updated > 0) pluralStringResource(R.plurals.currency_refresh_updated, updated, updated) else stringResource(R.string.currency_refresh_current))
        if (result.keptManual > 0) add(stringResource(R.string.currency_refresh_kept, result.keptManual.toInt()))
        if (result.failed.isNotEmpty()) add(stringResource(R.string.currency_refresh_failed, result.failed.joinToString(", ")))
    }.joinToString(" ")
}

/** What just worked, or why a write did not, read out when it appears. */
@Composable
private fun Message(text: String, isError: Boolean) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = ScreenMargin).semantics { liveRegion = LiveRegionMode.Polite },
    )
}
