package app.ledgerline.android.ui.currencies

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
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
import app.ledgerline.android.ui.design.InputRow
import app.ledgerline.android.ui.design.PrimaryButton
import app.ledgerline.android.ui.design.Question
import app.ledgerline.android.ui.design.ScreenMargin
import app.ledgerline.android.ui.design.SecondaryButton
import app.ledgerline.android.ui.design.SheetTitle
import app.ledgerline.android.ui.design.StatusPill
import app.ledgerline.android.ui.design.TopBar
import app.ledgerline.android.ui.design.tabular
import app.ledgerline.android.ui.design.TouchTarget
import app.ledgerline.android.ui.design.WriteCopy
import app.ledgerline.android.ui.design.text
import app.ledgerline.android.ui.format.dayClock
import app.ledgerline.android.ui.format.formatDay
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
    /** A currency's row was tapped: its sheet opens. */
    val open: (CurrencyItem) -> Unit = {},
    val closeSheet: () -> Unit = {},
    val changeRate: (String) -> Unit = {},
    val saveRate: () -> Unit = {},
    val askDelete: () -> Unit = {},
    val dismissDelete: () -> Unit = {},
    val confirmDelete: () -> Unit = {},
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
    // The sheet of the currency a row opened; one whose currency is no longer listed shows nothing.
    val sheetItem = view.sheet?.let { sheet -> items?.firstOrNull { it.code == sheet.code }?.let { sheet to it } }
    sheetItem?.let { (sheet, item) ->
        LedgerSheet(actions.closeSheet) { CurrencySheetContent(item, sheet, view.saving, view.error, actions) }
        if (view.deleteAsk) {
            Question(
                title = stringResource(R.string.currency_delete_title, item.code),
                confirm = stringResource(R.string.currency_delete_confirm),
                onConfirm = actions.confirmDelete,
                onDismiss = actions.dismissDelete,
                danger = true,
            ) { Text(stringResource(R.string.currency_delete_body)) }
        }
    }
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
            val problem = if (view.form == null && view.sheet == null) view.error else null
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
                        items.forEach { item -> row { CurrencyRowView(item, actions.open) } }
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

/** One added currency: its name and one hint, with its code in the tile; a tap opens its sheet. */
@Composable
private fun CurrencyRowView(item: CurrencyItem, open: (CurrencyItem) -> Unit) {
    val hint = item.latest?.let { rate ->
        val sentence = rateLine(item, BaseCurrency).orEmpty()
        stringResource(if (rate.source == "manual") R.string.currency_rate_manual else R.string.currency_rate_fetched, sentence)
    } ?: stringResource(R.string.currency_no_rate)
    ListRow(
        title = currencyName(item.code),
        subtitle = hint,
        leading = { CodeAvatar(item.code) },
        trailing = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        onClick = { open(item) },
        onClickLabel = stringResource(R.string.currency_row_open, currencyName(item.code)),
    )
}

/**
 * A currency's sheet (the web's rate sheet): its name, the stored rate read base first with where it came from and its day,
 * the box to set the rate yourself ("1 USD is worth 122.5"; what is wrong with it is said once a Save found it), Save and
 * Delete currency. A rate set by hand is kept by every refresh.
 */
@Composable
internal fun CurrencySheetContent(item: CurrencyItem, sheet: CurrencySheet, saving: Boolean, error: WriteError?, actions: CurrenciesActions, modifier: Modifier = Modifier) {
    val clock = dayClock()
    val palette = LocalPalette.current
    val side = Modifier.padding(horizontal = ScreenMargin)
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(side) { SheetTitle(currencyName(item.code), actions.closeSheet) }
        GroupedListCard {
            row {
                ListRow(
                    title = stringResource(R.string.currency_sheet_rate),
                    subtitle = stringResource(R.string.currency_sheet_rate_hint, BaseCurrency, item.code),
                    trailing = {
                        Text(rateFigure(item) ?: stringResource(R.string.currency_sheet_none), style = MaterialTheme.typography.titleMedium.tabular())
                    },
                )
            }
            item.latest?.let { rate ->
                row {
                    ListRow(
                        title = stringResource(R.string.currency_sheet_source),
                        subtitle = formatDay(rate.date, clock.today),
                        trailing = {
                            if (rate.source == "manual") StatusPill(stringResource(R.string.currency_source_manual), PillTone.Accent)
                            else Text(stringResource(R.string.currency_source_fetched), style = MaterialTheme.typography.bodyMedium, color = palette.muted)
                        },
                    )
                }
            }
            row {
                InputRow(
                    label = stringResource(R.string.payment_rate_field, BaseCurrency, item.code),
                    value = sheet.rate,
                    onChange = actions.changeRate,
                    enabled = !saving,
                    stacked = true,
                    error = if (sheet.problem) stringResource(R.string.payment_rate_invalid) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { actions.saveRate() }),
                )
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
            stringResource(if (saving) R.string.currency_saving_rate else R.string.currency_save_rate),
            onClick = actions.saveRate,
            modifier = side.fillMaxWidth(),
            enabled = !saving,
        )
        SecondaryButton(
            stringResource(R.string.currency_delete),
            onClick = actions.askDelete,
            modifier = side.fillMaxWidth(),
            enabled = !saving,
            danger = true,
        )
    }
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
    CurrencyNotice.RateSaved -> stringResource(R.string.currency_notice_rate_saved)
    is CurrencyNotice.Deleted -> stringResource(R.string.currency_notice_deleted, code)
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
