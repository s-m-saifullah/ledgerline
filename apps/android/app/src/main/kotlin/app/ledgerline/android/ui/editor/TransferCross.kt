package app.ledgerline.android.ui.editor

import app.ledgerline.android.ui.clients.BaseCurrency
import app.ledgerline.android.ui.clients.CrossRate
import app.ledgerline.android.ui.clients.RateSource
import app.ledgerline.android.ui.clients.StoredRate
import app.ledgerline.android.ui.clients.needsRate

/**
 * A transfer between two accounts in different currencies (the web's `crossCurrency`): the amount that arrives in the
 * receiving account's currency and, when neither side is the base currency, the rate the entry is valued at. The rules
 * are the web's (`transfer/schema.ts`, `transfer-rate.tsx`); the rate is the sent currency's, as the web's is.
 */
data class TransferCross(
    val from: String,
    val to: String,
    /** What was typed for the amount sent, in [from]'s decimals. */
    val sent: String,
    /** What was typed for the amount received, in [to]'s decimals. */
    val received: String,
    /** The rate typed by hand, base currency first ("122.5" for 1 USD = 122.5 BDT); blank means use the stored one. */
    override val rateTyped: String = "",
    /** What the ledger holds for [from] on the transfer's date. */
    override val stored: StoredRate = StoredRate.Looking,
    /** An edit of a saved transfer: the rate it was saved with, which the server keeps while the sent currency stays. */
    val saved: String? = null,
) : RateSource {
    private val sentInput: AmountInput get() = parseAmount(sent, from)
    private val receivedInput: AmountInput get() = parseAmount(received, to)

    override val rateCurrency: String get() = from

    /** The amount sent in minor units of [from], or null while it is not a valid amount. */
    val sentMinor: Long? get() = (sentInput as? AmountInput.Valid)?.minor

    /** What arrives in minor units of [to], or null while it is not a valid amount. */
    val receivedMinor: Long? get() = (receivedInput as? AmountInput.Valid)?.minor

    /** What is wrong with the amount received (a blank one included), or null. */
    val receivedIssue: AmountIssue? get() = receivedInput.issue()

    /** Neither side is the base currency, so the entry's value in it comes from a rate that is stored or typed. */
    override val needsRate: Boolean get() = needsRate(from, to)

    /** The rate typed by hand as it is stored (base units per unit of [from]), or null. */
    override val manualRate: String? get() = if (needsRate) rateFromTyped(rateTyped) else null

    /** Something was typed for the rate that cannot be stored; saving waits until it is fixed or cleared. */
    override val rateTypedIssue: Boolean get() = needsRate && rateTyped.isNotBlank() && manualRate == null

    /** The rate the transfer would be valued at: the one typed, else the stored one; null when there is none to use. */
    override val rateInUse: String? get() = if (!needsRate) null else manualRate ?: (stored as? StoredRate.Found)?.rate ?: saved

    /** The rate shown is the saved one: the ledger holds none for the date and none was typed, and the server keeps the saved one. */
    override val usingSaved: Boolean get() = needsRate && manualRate == null && stored !is StoredRate.Found && saved != null

    /** The ledger holds no rate for this date, none was typed and there is no saved one to keep: the server would refuse, so the phone does not send. */
    override val rateMissing: Boolean get() = needsRate && rateTyped.isBlank() && stored is StoredRate.Missing && saved == null

    /** What was sent, worth this much in the base currency (minor units) at [rateInUse], or null while either is not there. */
    override fun baseValue(): Long? {
        val rate = rateInUse ?: return null
        val amount = sentMinor ?: return null
        return try {
            convertMinor(amount, rate, from, BaseCurrency)
        } catch (_: ArithmeticException) {
            null
        }
    }

    /** The rate the two amounts fix when one side is the base currency ("1 USD = 0.89 EUR"), or null. */
    fun rate(): CrossRate? {
        val sentNow = sentMinor ?: return null
        val receivedNow = receivedMinor ?: return null
        return when {
            from == BaseCurrency && to != BaseCurrency -> CrossRate(to, deriveRate(sentNow, receivedNow, to, BaseCurrency))
            to == BaseCurrency && from != BaseCurrency -> CrossRate(from, deriveRate(receivedNow, sentNow, from, BaseCurrency))
            else -> null
        }
    }
}

/** The form's own problem for the amount received: `Received` + the issue, as the amount sent's are `Amount` + it. */
internal fun AmountIssue.receivedProblem(): FormError = enumValueOf("Received$name")
