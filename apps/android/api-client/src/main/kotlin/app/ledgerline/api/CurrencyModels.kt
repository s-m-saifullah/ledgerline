package app.ledgerline.api

import kotlinx.serialization.Serializable

/**
 * A stored exchange rate as the API replies to a write (ADR 0043, currencies PRs): [rate] is the number of base-currency
 * units one unit of [code] is worth, as exact decimal text; [source] is `api` (fetched) or `manual` (set by the owner,
 * never replaced by a fetch). The sync pull carries the same fields as [SyncRate].
 */
@Serializable
data class ExchangeRate(
    val id: String,
    val ledgerId: String,
    val code: String,
    val date: String,
    val rate: String,
    val source: String,
    val version: Int,
    val createdAt: String,
    val updatedAt: String,
)

/** A currency the ledger has added besides its base one, with its newest stored rate (null until one is stored). */
@Serializable
data class PinnedCurrency(
    val id: String,
    val ledgerId: String,
    val code: String,
    val version: Int,
    val latestRate: ExchangeRate?,
    val createdAt: String,
    val updatedAt: String,
)

/** `POST /ledgers/{ledgerId}/currencies`: the base currency cannot be added, and a currency twice is refused. */
@Serializable
data class PinCurrency(val code: String)

/** `POST /ledgers/{ledgerId}/exchange-rates/refresh`: one currency, or every added one when [code] is left out. */
@Serializable
data class RefreshRates(val code: String? = null)

/** What a refresh did: rates stored, manual rates kept, and the currencies the public source could not give. The answer is 200 either way. */
@Serializable
data class RefreshRatesResult(val updated: Long, val keptManual: Long, val failed: List<String>)

/**
 * `PUT /ledgers/{ledgerId}/exchange-rates`: sets the rate of [code] on [date] by hand. Without [expectedVersion] it makes the
 * rate (201); with the version of the stored rate for that day it edits it (200). The rate is marked `manual` and a refresh
 * never replaces it. [rate] is exact decimal text of base-currency units per unit of [code].
 */
@Serializable
data class SetExchangeRate(val code: String, val date: String, val rate: String, val expectedVersion: Int? = null)
