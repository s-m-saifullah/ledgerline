package app.ledgerline.android.ui.editor

import app.ledgerline.android.mirror.AccountRow
import app.ledgerline.android.overlay.bonusFromBps
import app.ledgerline.android.overlay.feeFromBps
import app.ledgerline.android.ui.accounts.FeeInput
import app.ledgerline.android.ui.accounts.FeeIssue
import app.ledgerline.android.ui.accounts.parseFee
import app.ledgerline.android.ui.accounts.feeText as accountFeeText

/** What an added bonus sends: one income entry in the receiving account, in its currency. */
data class BonusValues(val amount: Long, val currency: String, val categoryId: String)

/** What an added fee sends: one expense entry in the sending account, a fixed [amount] or [basisPoints] of what is sent (exactly one is set). */
data class FeeValues(val amount: Long?, val basisPoints: Long?, val currency: String, val categoryId: String)

/**
 * The form with the fee and the bonus filled in from the two accounts where they have changed (the web's rules,
 * `transfer-form.tsx`); a new transfer only. The sending account's usual fee and its category fill the fee box when that
 * account is chosen, and choosing another refills it; typing never gets overwritten otherwise. The receiving account's rate
 * switches the bonus on with its category, and while the owner has not typed an amount the bonus follows what arrives.
 */
internal fun EditorForm.withTransferExtras(from: AccountRow?, to: AccountRow?): EditorForm {
    if (mode != EntryMode.Transfer) return this
    var next = this
    if (from != null && from.id != feeFor) {
        next = next.copy(feeText = accountFeeText(from), feeCategoryId = from.feeCategoryId, feeFor = from.id)
    }
    if (to != null && to.id != bonusFor) {
        next = next.copy(bonusOn = to.inboundBonusBps != null, bonusAmount = "", bonusCategoryId = to.bonusCategoryId, bonusFor = to.id, bonusEdited = false, bonusKept = false)
    }
    val bps = to?.inboundBonusBps
    if (to != null && bps != null && !next.bonusEdited) {
        // What arrives is the amount received between two currencies, and the amount itself within one.
        val arrives = if (from != null && from.currency != to.currency) next.received else next.amount
        val minor = (parseAmount(arrives, to.currency) as? AmountInput.Valid)?.minor
        // A copy of a transfer shows its copied bonus until an amount arrives; from then on the bonus follows it, as on any new transfer.
        next = when {
            minor != null -> next.copy(bonusAmount = amountText(bonusFromBps(minor, bps), to.currency), bonusKept = false)
            next.bonusKept -> next
            else -> next.copy(bonusAmount = "")
        }
    }
    // The categories live in a fold; it opens whenever one of them is needed and missing, and stays open.
    return if (!next.extrasOpen && TransferExtras(next, from, to).needsCategory) next.copy(extrasOpen = true) else next
}

/**
 * What a new transfer's fee and bonus say once read (the web's `transfer/schema.ts`): the fee preview, what is wrong, and
 * what would be sent. The fee is a plain number in the sending currency or a percentage (`2%`) of what is sent; the bonus is an
 * amount in the receiving currency, counted only while it is switched on.
 */
class TransferExtras(
    private val feeTyped: String,
    private val feeCategoryId: String?,
    private val amountTyped: String,
    private val bonusSwitch: Boolean,
    private val bonusTyped: String,
    private val bonusCategory: String?,
    val from: AccountRow?,
    val to: AccountRow?,
) {
    /** The new transfer's form read the same way (the rule form passes its own fields to the main constructor). */
    constructor(form: EditorForm, from: AccountRow?, to: AccountRow?) :
        this(form.feeText, form.feeCategoryId, form.amount, form.bonusOn, form.bonusAmount, form.bonusCategoryId, from, to)

    /** The fee box shows once there is a sending account, the bonus switch once there is a receiving one. */
    val showFee: Boolean get() = from != null
    val showBonus: Boolean get() = to != null

    val fee: FeeInput = from?.let { parseFee(feeTyped, it.currency) } ?: FeeInput.None

    /** What is sent, in the sending currency's smallest unit; null until it is a valid amount. */
    val sentMinor: Long? = from?.let { (parseAmount(amountTyped, it.currency) as? AmountInput.Valid)?.minor }

    /** What the fee comes to; null with no fee, or a percentage before the amount is known. */
    val feeCost: Long? = when (val typed = fee) {
        is FeeInput.Fixed -> typed.minor
        is FeeInput.Percent -> sentMinor?.let { feeFromBps(it, typed.bps) }
        else -> null
    }
    val feeIssue: FeeIssue? get() = (fee as? FeeInput.Invalid)?.issue
    val feeTooSmall: Boolean get() = feeCost != null && feeCost < 1
    val feeCategoryMissing: Boolean get() = (fee is FeeInput.Fixed || fee is FeeInput.Percent) && feeCategoryId == null

    val bonusOn: Boolean get() = bonusSwitch && to != null
    val bonusRateBps: Long? get() = to?.inboundBonusBps
    private val bonusMinor: Long? = to?.let { (parseAmount(bonusTyped, it.currency) as? AmountInput.Valid)?.minor }
    val bonusInvalid: Boolean get() = bonusOn && bonusMinor == null
    val bonusCategoryMissing: Boolean get() = bonusOn && bonusCategory == null

    val needsCategory: Boolean get() = feeCategoryMissing || bonusCategoryMissing

    /** What a save cannot go past. */
    val problems: Set<FormError>
        get() = buildSet {
            if (feeIssue != null) add(FormError.FeeInvalid)
            if (feeTooSmall) add(FormError.FeeTooSmall)
            if (feeCategoryMissing) add(FormError.FeeCategoryMissing)
            if (bonusInvalid) add(FormError.BonusInvalid)
            if (bonusCategoryMissing) add(FormError.BonusCategoryMissing)
        }

    /** The fee to send: a fixed amount in the sending currency or basis points; null with no fee (or one that cannot be sent). */
    fun feeValues(): FeeValues? {
        val account = from ?: return null
        val category = feeCategoryId ?: return null
        return when (val typed = fee) {
            is FeeInput.Fixed -> FeeValues(typed.minor, null, account.currency, category)
            is FeeInput.Percent -> FeeValues(null, typed.bps, account.currency, category)
            else -> null
        }
    }

    /** The bonus to send in the receiving currency; null while it is off or incomplete. */
    fun bonusValues(): BonusValues? {
        val account = to ?: return null
        val amount = bonusMinor?.takeIf { bonusOn } ?: return null
        val category = bonusCategory ?: return null
        return BonusValues(amount, account.currency, category)
    }
}
