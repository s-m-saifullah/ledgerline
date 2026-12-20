package app.ledgerline.android.ui.clients

import app.ledgerline.android.ui.design.Choice
import app.ledgerline.api.Service
import app.ledgerline.api.ServicePayment

/** What the copy icon of a payment row starts: nothing, a new payment, or a new receipt (the row belongs to one). */
internal enum class RowCopy { None, Payment, Receipt }

/**
 * What a payment row offers (ADR 0058): a payment that belongs to a receipt offers a new receipt while the client owes
 * something, as Record payment does; any other payment offers a new payment while its service still has something
 * outstanding and is not written off. A service paid in full, or written off, offers nothing.
 */
internal fun rowCopy(service: Service, payment: ServicePayment, clientOwes: Boolean): RowCopy = when {
    payment.receiptId != null -> if (clientOwes) RowCopy.Receipt else RowCopy.None
    service.outstanding.amount > 0 && service.status != "writtenOff" -> RowCopy.Payment
    else -> RowCopy.None
}

/** The Log service form of a new service for [client] from [service]: its description and currency; the rest starts as for any new one. */
internal fun duplicateServiceForm(client: ServiceClient, service: Service, today: String): ServiceForm =
    ServiceForm.forClient(client, today).copy(description = service.description, currency = service.amount.currency, duplicating = true)

/** What a copy of a payment keeps of its account and categories, each left empty when it is no longer offered. */
private class Kept(val accountId: String?, val accountCurrency: String?, val categoryId: String?, val tipCategoryId: String?)

private fun kept(from: ServicePayment, accounts: List<Choice>, categories: List<Choice>): Kept {
    fun String?.ifOffered(choices: List<Choice>) = takeIf { id -> choices.any { it.id == id } }
    val account = accounts.find { it.id == from.transaction.accountId }
    val liveTip = from.tip?.takeIf { it.deletedAt == null }
    return Kept(account?.id, account?.currency, from.transaction.categoryId.ifOffered(categories), liveTip?.categoryId.ifOffered(categories))
}

/**
 * The Record payment form of a new payment from [from] (a saved one of the same service): its account, category and the
 * category of its tip, never an amount, a tip amount, the time or the note. The date is today.
 */
internal fun duplicatePaymentForm(target: PaymentTarget, from: ServicePayment, today: String, accounts: List<Choice>, categories: List<Choice>): PaymentForm {
    val keep = kept(from, accounts, categories)
    return PaymentForm.forService(target, today).copy(
        amount = "",
        accountId = keep.accountId,
        accountCurrency = keep.accountCurrency,
        categoryId = keep.categoryId,
        tipCategoryId = keep.tipCategoryId,
        duplicating = true,
    )
}

/**
 * The Record payment form of a new receipt from [from], a payment that belongs to one: the same keeps as a payment. The
 * currency stays while the client still owes in it, otherwise it is the first they owe (as for any new receipt).
 */
internal fun duplicateReceiptForm(target: ReceiptTarget, from: ServicePayment, today: String, accounts: List<Choice>, categories: List<Choice>): ReceiptForm {
    val keep = kept(from, accounts, categories)
    val start = ReceiptForm.forClient(target, today)
    return start.copy(
        currency = from.amount.currency.takeIf { code -> target.owed.any { it.currency == code } } ?: start.currency,
        accountId = keep.accountId,
        accountCurrency = keep.accountCurrency,
        categoryId = keep.categoryId,
        tipCategoryId = keep.tipCategoryId,
        duplicating = true,
    )
}
