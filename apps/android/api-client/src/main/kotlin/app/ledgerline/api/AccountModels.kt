package app.ledgerline.api

import kotlinx.serialization.Serializable

/*
 * Accounts (ADR 0043, accounts PRs): the screens read the mirror, but making, editing, archiving and deleting an account go
 * through the normal REST API as one idempotent write each, because the offline push carries only entries and transfers
 * (ADR 0042).
 */

/** The usual fee on transfers out of an account: a fixed [amount] in its currency, or [basisPoints] of what is sent (one of the two). */
@Serializable
data class DefaultFee(
    val amount: Money? = null,
    val basisPoints: Long? = null,
)

/** An account as the API replies to a write: the sync pull's fields, plus the ledger, the computed balance and the fee as one object. */
@Serializable
data class Account(
    val id: String,
    val ledgerId: String,
    val name: String,
    val type: String,
    val currency: String,
    val openingBalance: Money,
    val inboundBonusBps: Long?,
    val bonusCategoryId: String?,
    val feeCategoryId: String?,
    val defaultFee: DefaultFee?,
    val contactId: String?,
    val balance: Money,
    val archivedAt: String?,
    val version: Int,
    val createdAt: String,
    val updatedAt: String,
)

/**
 * `POST /ledgers/{ledgerId}/accounts`: the opening balance's currency is the account's currency (USD, or one the ledger has
 * added). The bonus and fee settings are left out until the phone edits them.
 */
@Serializable
data class CreateAccount(
    val name: String,
    val type: String,
    val openingBalance: Money,
    val inboundBonusBps: Long? = null,
    val bonusCategoryId: String? = null,
    val feeCategoryId: String? = null,
    val defaultFee: DefaultFee? = null,
)

/** `PATCH /ledgers/{ledgerId}/accounts/{accountId}`: only what changes is sent (a null is left out); the currency never changes. */
@Serializable
data class UpdateAccount(
    val expectedVersion: Int,
    val name: String? = null,
    val type: String? = null,
    val openingBalance: Money? = null,
    val inboundBonusBps: Long? = null,
    val bonusCategoryId: String? = null,
    val feeCategoryId: String? = null,
    val defaultFee: DefaultFee? = null,
)
