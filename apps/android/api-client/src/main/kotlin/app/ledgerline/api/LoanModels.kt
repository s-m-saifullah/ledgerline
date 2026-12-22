package app.ledgerline.api

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/*
 * The loan writes (ADR 0050, slice 6 and the loans parity amendment), each one idempotent call on `loans/{action}`. Lending,
 * borrowing and repaying share one body; waiving and the balance from before Ledgerline have their own.
 */

/**
 * `POST /ledgers/{ledgerId}/contacts/{contactId}/loans/lend`, `.../borrow` or `.../repay`. [amount] is in the currency of
 * the account (a `409` otherwise). The time and note are always sent, a null when empty, as the web sends them.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class LoanMove(
    val accountId: String,
    val amount: Money,
    val date: String,
    @EncodeDefault val time: String? = null,
    @EncodeDefault val note: String? = null,
)

/** The person's loan in that currency as it is now, and the transfer the move made (two entries sharing [transferId]). */
@Serializable
data class LoanResult(val balance: LoanBalance, val transferId: String?, val transactionId: String?)

/** `.../loans/waive`: writes off what is open in [currency], as an expense or income in [categoryId]. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class WaiveLoan(
    val currency: String,
    val categoryId: String,
    val date: String,
    @EncodeDefault val note: String? = null,
)

/**
 * `.../loans/opening`: the balance from before Ledgerline (positive: they owe you; negative: you owe them). No money moves.
 * [expectedVersion] is sent only when a balance in that currency exists already, and replaces its starting amount.
 */
@Serializable
data class LoanOpening(val amount: Money, val expectedVersion: Int? = null)
