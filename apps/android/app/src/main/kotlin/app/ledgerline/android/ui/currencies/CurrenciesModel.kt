package app.ledgerline.android.ui.currencies

import app.ledgerline.android.mirror.CurrencyRow
import app.ledgerline.android.mirror.RateRow
import app.ledgerline.android.online.WriteError
import app.ledgerline.android.ui.design.Choice
import app.ledgerline.android.ui.editor.invertRate
import app.ledgerline.android.ui.editor.rateSentence
import app.ledgerline.api.RefreshRatesResult
import java.util.Currency
import java.util.Locale

/** One added currency with its newest stored rate (null until one is stored): a row of the Currencies screen. */
data class CurrencyItem(val row: CurrencyRow, val latest: RateRow?) {
    val code: String get() = row.code
}

/** What just worked, said once under the toolbar. */
sealed interface CurrencyNotice {
    data class Added(val code: String) : CurrencyNotice

    data class Refreshed(val result: RefreshRatesResult) : CurrencyNotice

    data object RateSaved : CurrencyNotice

    data class Deleted(val code: String) : CurrencyNotice
}

/**
 * One currency's sheet: the currency by [code] (its rate and version are read live, so a refresh or a pull while the sheet is
 * open is what a save works from), what is typed for "1 USD is worth" in [rate], and whether a Save found it unusable.
 */
data class CurrencySheet(val code: String, val rate: String, val problem: Boolean = false)

/** The Add currency sheet: the code picked so far ("" for none), and whether the list of currencies is showing in place of the form. */
data class AddCurrencyForm(val code: String = "", val picking: Boolean = false)

/** Everything the screen shows besides the currencies themselves. */
data class CurrenciesView(
    val form: AddCurrencyForm? = null,
    val saving: Boolean = false,
    val refreshing: Boolean = false,
    val error: WriteError? = null,
    val notice: CurrencyNotice? = null,
    val sheet: CurrencySheet? = null,
    /** The question "Delete EUR?" is open over the sheet. */
    val deleteAsk: Boolean = false,
)

/** The added currencies by code, each with its newest rate; [newest] holds at most one rate per code. */
fun currencyItems(currencies: List<CurrencyRow>, newest: List<RateRow>): List<CurrencyItem> {
    val byCode = newest.associateBy { it.code }
    return currencies.sortedBy { it.code }.map { CurrencyItem(it, byCode[it.code]) }
}

/** The currency's name in English ("Euro"); the code itself when the platform does not know it. */
fun currencyName(code: String): String = try {
    Currency.getInstance(code).getDisplayName(Locale.US).ifBlank { code }
} catch (_: IllegalArgumentException) {
    code
}

/** "1 USD = 0.8915 EUR", the base currency first as people say it; null when no rate is stored. */
fun rateLine(item: CurrencyItem, base: String): String? = item.latest?.let { rateSentence(item.code, it.rate, base) }

/**
 * Every currency a country uses today (so no pseudo-currency such as gold or "no currency", and no old one such as the
 * deutsche mark), minus [taken], by name: "Euro (EUR)". The web offers the browser's list the same way.
 */
fun addableCurrencies(taken: Collection<String>): List<Choice> = inUse
    .filter { it.currencyCode !in taken }
    .map { Choice(it.currencyCode, "${currencyName(it.currencyCode)} (${it.currencyCode})") }
    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })

private val inUse: List<Currency> by lazy {
    Locale.getISOCountries().mapNotNull { country -> runCatching { Currency.getInstance(Locale.Builder().setRegion(country).build()) }.getOrNull() }
        .distinctBy { it.currencyCode }
}

/** The newest stored rate read base first, as people type it ("122.5"): what the sheet shows and starts the field with; null when none is stored. */
fun rateFigure(item: CurrencyItem): String? = item.latest?.let { invertRate(it.rate) }
