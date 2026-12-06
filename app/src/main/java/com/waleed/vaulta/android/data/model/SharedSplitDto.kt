package com.waleed.vaulta.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Primary DTO aligned strictly to public.shared_splits Postgres columns:
 * id (text), group_id (text), title (text), total_amount (float8), split_amount (float8),
 * creator_id (uuid), counterparty_id (uuid, nullable), participant_name (text),
 * counterparty_contact (text, nullable), note (text, nullable), date (bigint),
 * is_settled (boolean), settled_at (bigint, nullable).
 */
@Serializable
data class SharedSplitDto(
    @SerialName("id")
    val id: String,
    @SerialName("group_id")
    val groupId: String,
    @SerialName("title")
    val title: String,
    @SerialName("total_amount")
    val totalAmount: Double,
    @SerialName("split_amount")
    val splitAmount: Double,
    @SerialName("creator_id")
    val creatorId: String,
    @SerialName("counterparty_id")
    val counterpartyId: String? = null,
    @SerialName("participant_name")
    val participantName: String,
    @SerialName("counterparty_contact")
    val counterpartyContact: String? = null,
    @SerialName("note")
    val note: String? = null,
    @SerialName("date")
    val date: Long,
    @SerialName("is_settled")
    val isSettled: Boolean = false,
    @SerialName("settled_at")
    val settledAt: Long? = null
)

/**
 * Fallback DTO for older deployments using creator_name / counterparty_name / timestamp / status columns.
 */
@Serializable
data class LegacySharedSplitDto(
    @SerialName("id")
    val id: String,
    @SerialName("group_id")
    val groupId: String? = null,
    @SerialName("title")
    val title: String,
    @SerialName("total_amount")
    val totalAmount: Double,
    @SerialName("split_amount")
    val splitAmount: Double,
    @SerialName("creator_id")
    val creatorId: String,
    @SerialName("creator_name")
    val creatorName: String,
    @SerialName("creator_contact")
    val creatorContact: String? = null,
    @SerialName("counterparty_id")
    val counterpartyId: String? = null,
    @SerialName("counterparty_name")
    val counterpartyName: String,
    @SerialName("counterparty_contact")
    val counterpartyContact: String? = null,
    @SerialName("direction")
    val direction: String,
    @SerialName("status")
    val status: String = "PENDING",
    @SerialName("timestamp")
    val timestamp: Long,
    @SerialName("notes")
    val notes: String? = null
)

fun SharedSplitEntity.toDto(resolvedCreatorId: String = creatorId): SharedSplitDto = SharedSplitDto(
    id = id,
    groupId = groupId?.trim()?.ifBlank { null } ?: id,
    title = title,
    totalAmount = totalAmount,
    splitAmount = splitAmount,
    creatorId = resolvedCreatorId,
    counterpartyId = counterpartyId?.trim()?.ifBlank { null },
    participantName = counterpartyName,
    counterpartyContact = counterpartyContact?.trim()?.ifBlank { null },
    note = notes?.trim()?.ifBlank { null },
    date = timestamp,
    isSettled = status.equals("SETTLED", ignoreCase = true),
    settledAt = if (status.equals("SETTLED", ignoreCase = true)) System.currentTimeMillis() else null
)

fun SharedSplitEntity.toLegacyDto(
    resolvedCreatorId: String = creatorId,
    resolvedCreatorName: String = creatorName
): LegacySharedSplitDto = LegacySharedSplitDto(
    id = id,
    groupId = groupId?.trim()?.ifBlank { null } ?: id,
    title = title,
    totalAmount = totalAmount,
    splitAmount = splitAmount,
    creatorId = resolvedCreatorId,
    creatorName = resolvedCreatorName,
    creatorContact = creatorContact?.trim()?.ifBlank { null },
    counterpartyId = counterpartyId?.trim()?.ifBlank { null },
    counterpartyName = counterpartyName,
    counterpartyContact = counterpartyContact?.trim()?.ifBlank { null },
    direction = direction,
    status = status,
    timestamp = timestamp,
    notes = notes?.trim()?.ifBlank { null }
)

/**
 * Schema-resilient JsonObject parser supporting both (participant_name, note, date, is_settled)
 * and legacy (counterparty_name, notes, timestamp, status, creator_name, direction).
 */
fun JsonObject.toSharedSplitEntity(resolvedCreatorName: String? = null): SharedSplitEntity? {
    val id = this["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
    val creatorId = this["creator_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
    val groupId = this["group_id"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
    val title = this["title"]?.jsonPrimitive?.contentOrNull ?: "Split Bill"
    val totalAmount = this["total_amount"]?.jsonPrimitive?.doubleOrNull
        ?: this["total_amount"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
        ?: 0.0
    val splitAmount = this["split_amount"]?.jsonPrimitive?.doubleOrNull
        ?: this["split_amount"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
        ?: 0.0
    val creatorName = this["creator_name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() && it != "..." && !it.equals("Vaulta User", ignoreCase = true) }
        ?: resolvedCreatorName?.trim()?.takeIf { it.isNotBlank() && it != "..." && !it.equals("Vaulta User", ignoreCase = true) }
        ?: ""
    val creatorContact = this["creator_contact"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
    val counterpartyId = this["counterparty_id"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
    val participantName = this["participant_name"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
        ?: this["counterparty_name"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
        ?: "Friend"
    val counterpartyContact = this["counterparty_contact"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
    val direction = this["direction"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null } ?: "OWED_TO_CREATOR"

    val isSettledBool = this["is_settled"]?.jsonPrimitive?.booleanOrNull
    val statusStr = this["status"]?.jsonPrimitive?.contentOrNull
    val status = when {
        isSettledBool == true -> "SETTLED"
        statusStr.equals("SETTLED", ignoreCase = true) -> "SETTLED"
        else -> "PENDING"
    }

    val timestamp = parseFlexibleTimestamp(this["date"])
        ?: parseFlexibleTimestamp(this["timestamp"])
        ?: parseFlexibleTimestamp(this["created_at"])
        ?: System.currentTimeMillis()

    val notes = this["note"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
        ?: this["notes"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }

    return SharedSplitEntity(
        id = id,
        groupId = groupId,
        title = title,
        totalAmount = totalAmount,
        splitAmount = splitAmount,
        creatorId = creatorId,
        creatorName = creatorName,
        creatorContact = creatorContact,
        counterpartyId = counterpartyId,
        counterpartyName = participantName,
        counterpartyContact = counterpartyContact,
        direction = direction,
        status = status,
        timestamp = timestamp,
        notes = notes
    )
}
