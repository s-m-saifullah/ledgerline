package app.ledgerline.api

import kotlinx.serialization.Serializable

/*
 * Tags (ADR 0043, tags PRs): the screens read the mirror, but making a tag goes through the normal REST API as one
 * idempotent write, because the offline push carries only entries and transfers (ADR 0042).
 */

/** A tag as the API replies to a write; the same fields the sync pull carries, plus the ledger and the live entry count. */
@Serializable
data class Tag(
    val id: String,
    val ledgerId: String,
    val name: String,
    val archivedAt: String?,
    val usageCount: Long,
    val version: Int,
    val createdAt: String,
    val updatedAt: String,
)

/** `PATCH /ledgers/{ledgerId}/tags/{tagId}`: a rename; the server refuses it when the tag changed since [expectedVersion]. */
@Serializable
data class UpdateTag(
    val name: String,
    val expectedVersion: Int,
)

/** `POST /ledgers/{ledgerId}/tags`: the name rules are the server's (1 to 40 characters, no `,` or `;`, no control characters). */
@Serializable
data class CreateTag(
    val name: String,
)
