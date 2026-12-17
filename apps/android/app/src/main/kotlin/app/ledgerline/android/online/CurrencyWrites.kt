package app.ledgerline.android.online

import app.ledgerline.android.mirror.CurrencyRow
import app.ledgerline.android.mirror.MirrorStore
import app.ledgerline.android.mirror.RateRow
import app.ledgerline.android.mirror.toRow
import app.ledgerline.api.ExpectedVersion
import app.ledgerline.api.PinCurrency
import app.ledgerline.api.PinnedCurrency
import app.ledgerline.api.RefreshRates
import app.ledgerline.api.RefreshRatesResult
import app.ledgerline.api.SetExchangeRate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Adding a currency and fetching the rates (ADR 0043, currencies PRs). Each is one idempotent REST call with the caller's
 * key. The currency the server returns goes straight into the mirror, so the list shows it at once and the next pull brings
 * the same version and changes nothing. A refresh changes rates the phone does not hold yet: the caller pulls afterwards.
 */
@Singleton
class CurrencyWrites @Inject constructor(private val writer: OnlineWriter, private val store: MirrorStore) {
    suspend fun pin(ledgerId: String, key: String, code: String): Written<CurrencyRow> =
        keep(writer.write { pinCurrency(ledgerId, key, PinCurrency(code)) })

    /** Fetches the newest rate of [code], or of every added currency when it is null. Nothing is kept here. */
    suspend fun refresh(ledgerId: String, key: String, code: String?): Written<RefreshRatesResult> =
        writer.write { refreshRates(ledgerId, key, RefreshRates(code)) }

    /**
     * Sets the rate of [code] on [date] by hand: makes the day's rate, or edits it when [expectedVersion] is the version of the
     * one the phone holds. The rate the server returns goes straight into the mirror.
     */
    suspend fun setRate(ledgerId: String, key: String, code: String, date: String, rate: String, expectedVersion: Int?): Written<RateRow> =
        when (val result = writer.write { setRate(ledgerId, key, SetExchangeRate(code, date, rate, expectedVersion)) }) {
            is Written.Done -> {
                val row = result.value.toRow()
                store.putRate(row)
                Written.Done(row)
            }
            Written.Offline -> Written.Offline
            is Written.Rejected -> result
            Written.Forbidden -> Written.Forbidden
            Written.Failed -> Written.Failed
        }

    /** Removes a currency the phone holds at [row]'s version; once the server accepts, it is a tombstone in the mirror too. */
    suspend fun delete(ledgerId: String, row: CurrencyRow, key: String): Written<Unit> {
        val result = writer.write { unpinCurrency(ledgerId, row.id, key, ExpectedVersion(row.version)) }
        if (result is Written.Done) store.deleteCurrency(row, java.time.Instant.now().toString())
        return result
    }

    private suspend fun keep(result: Written<PinnedCurrency>): Written<CurrencyRow> = when (result) {
        is Written.Done -> {
            val row = result.value.toRow()
            store.putPinned(row, result.value.latestRate?.toRow())
            Written.Done(row)
        }
        Written.Offline -> Written.Offline
        is Written.Rejected -> result
        Written.Forbidden -> Written.Forbidden
        Written.Failed -> Written.Failed
    }
}
