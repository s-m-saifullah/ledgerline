package app.ledgerline.api

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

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
 * added). The bonus and fee settings are left out when they are not set.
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

/** What an edit does to one optional setting: leave it, clear it (an explicit `null`), or set it. */
sealed interface Change<out T> {
    data object Unchanged : Change<Nothing>

    data object Clear : Change<Nothing>

    data class Set<T>(val value: T) : Change<T>
}

/** Writes nothing for [Change.Unchanged] (it is the property's default), `null` for [Change.Clear], the value for [Change.Set]. */
class ChangeSerializer<T>(private val value: KSerializer<T>) : KSerializer<Change<T>> {
    override val descriptor: SerialDescriptor = value.descriptor.nullable

    override fun serialize(encoder: Encoder, value: Change<T>) = when (value) {
        Change.Clear -> encoder.encodeNull()
        is Change.Set -> encoder.encodeSerializableValue(this.value, value.value)
        Change.Unchanged -> throw SerializationException("An unchanged setting is left out, never written")
    }

    override fun deserialize(decoder: Decoder): Change<T> =
        if (decoder.decodeNotNullMark()) Change.Set(decoder.decodeSerializableValue(value)) else Change.Clear
}

object LongChangeSerializer : KSerializer<Change<Long>> by ChangeSerializer(Long.serializer())

object TextChangeSerializer : KSerializer<Change<String>> by ChangeSerializer(String.serializer())

object FeeChangeSerializer : KSerializer<Change<DefaultFee>> by ChangeSerializer(DefaultFee.serializer())

/**
 * `PATCH /ledgers/{ledgerId}/accounts/{accountId}`: only what changes is sent (a null is left out); the currency never changes.
 * The four transfer settings say more than a null can: [Change.Clear] turns one off, so it is written as an explicit `null`.
 */
@Serializable
data class UpdateAccount(
    val expectedVersion: Int,
    val name: String? = null,
    val type: String? = null,
    val openingBalance: Money? = null,
    @Serializable(with = LongChangeSerializer::class) val inboundBonusBps: Change<Long> = Change.Unchanged,
    @Serializable(with = TextChangeSerializer::class) val bonusCategoryId: Change<String> = Change.Unchanged,
    @Serializable(with = TextChangeSerializer::class) val feeCategoryId: Change<String> = Change.Unchanged,
    @Serializable(with = FeeChangeSerializer::class) val defaultFee: Change<DefaultFee> = Change.Unchanged,
)
