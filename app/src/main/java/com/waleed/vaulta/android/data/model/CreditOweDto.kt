package com.waleed.vaulta.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Primary DTO aligned strictly to public.credit_owe Postgres columns:
 * id (text), user_id (uuid), counterparty_id (uuid, nullable), person_name (text),
 * counterparty_contact (text, nullable), amount (float8), type (text), note (text, nullable),
 * date (bigint), is_settled (boolean), settled_at (bigint, nullable).
 */
@Serializable
data class CreditOweDto(
    @SerialName("id")
    val id: String,
    @SerialName("user_id")
    val userId: String,
    @SerialName("counterparty_id")
    val counterpartyId: String? = null,
    @SerialName("person_name")
    val personName: String,
    @SerialName("counterparty_contact")
    val counterpartyContact: String? = null,
    @SerialName("amount")
    val amount: Double,
    @SerialName("type")
    val type: String,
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
 * Fallback DTO for older deployments using created_at / status columns.
 */
@Serializable
data class LegacyCreditOweDto(
    @SerialName("id")
    val id: String,
    @SerialName("user_id")
    val userId: String,
    @SerialName("counterparty_id")
    val counterpartyId: String? = null,
    @SerialName("person_name")
    val personName: String,
    @SerialName("counterparty_contact")
    val counterpartyContact: String? = null,
    @SerialName("type")
    val type: String,
    @SerialName("amount")
    val amount: Double,
    @SerialName("note")
    val note: String? = null,
    @SerialName("status")
    val status: String = "PENDING",
    @SerialName("created_at")
    val createdAt: Long,
    @SerialName("settled_at")
    val settledAt: Long? = null
)

fun CreditOweEntity.toDto(
    resolvedUserId: String = userId,
    cryptoManager: com.waleed.vaulta.android.data.crypto.CloudCryptoManager? = null
): CreditOweDto = CreditOweDto(
    id = id,
    userId = resolvedUserId,
    counterpartyId = counterpartyId?.trim()?.ifBlank { null },
    personName = cryptoManager?.encrypt(personName) ?: personName,
    counterpartyContact = counterpartyContact?.trim()?.ifBlank { null },
    amount = amount,
    type = type,
    note = note?.trim()?.ifBlank { null }?.let { cryptoManager?.encrypt(it) ?: it },
    date = createdAt,
    isSettled = status.equals("SETTLED", ignoreCase = true),
    settledAt = settledAt
)

fun CreditOweEntity.toLegacyDto(
    resolvedUserId: String = userId,
    cryptoManager: com.waleed.vaulta.android.data.crypto.CloudCryptoManager? = null
): LegacyCreditOweDto = LegacyCreditOweDto(
    id = id,
    userId = resolvedUserId,
    counterpartyId = counterpartyId?.trim()?.ifBlank { null },
    personName = cryptoManager?.encrypt(personName) ?: personName,
    counterpartyContact = counterpartyContact?.trim()?.ifBlank { null },
    type = type,
    amount = amount,
    note = note?.trim()?.ifBlank { null }?.let { cryptoManager?.encrypt(it) ?: it },
    status = status,
    createdAt = createdAt,
    settledAt = settledAt
)

fun CreditOweDto.toEntity(
    cryptoManager: com.waleed.vaulta.android.data.crypto.CloudCryptoManager? = null
): CreditOweEntity = CreditOweEntity(
    id = id,
    userId = userId,
    counterpartyId = counterpartyId?.trim()?.ifBlank { null },
    personName = cryptoManager?.decryptSafe(personName, "Friend") ?: personName,
    counterpartyContact = counterpartyContact?.trim()?.ifBlank { null },
    type = type,
    amount = amount,
    note = note?.let { cryptoManager?.decryptNullableSafe(it) ?: it },
    status = if (isSettled) "SETTLED" else "PENDING",
    createdAt = date,
    settledAt = settledAt
)

/**
 * Schema-resilient JsonObject parser supporting both (date, is_settled) and (created_at, status)
 * as well as bigint epoch millis or ISO-8601 timestamp strings, transparently decrypting "enc:v1:..."
 * descriptive fields while preserving legacy plaintext rows.
 */
fun JsonObject.toCreditOweEntity(
    cryptoManager: com.waleed.vaulta.android.data.crypto.CloudCryptoManager? = null
): CreditOweEntity? {
    val id = this["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
    val userId = this["user_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
    val counterpartyId = this["counterparty_id"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
    val rawPersonName = this["person_name"]?.jsonPrimitive?.contentOrNull?.trim() ?: ""
    val personName = rawPersonName.let { cryptoManager?.decryptSafe(it, "Friend") ?: it }.trim()
    val counterpartyContact = this["counterparty_contact"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
    val amount = this["amount"]?.jsonPrimitive?.doubleOrNull
        ?: this["amount"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
        ?: 0.0
    val type = this["type"]?.jsonPrimitive?.contentOrNull ?: "CREDIT"
    val rawNote = this["note"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null }
    val note = rawNote?.let { cryptoManager?.decryptNullableSafe(it) ?: it }?.trim()?.ifBlank { null }

    val isSettledBool = this["is_settled"]?.jsonPrimitive?.booleanOrNull
    val statusStr = this["status"]?.jsonPrimitive?.contentOrNull
    val status = when {
        isSettledBool == true -> "SETTLED"
        statusStr.equals("SETTLED", ignoreCase = true) -> "SETTLED"
        else -> "PENDING"
    }

    val dateMillis = parseFlexibleTimestamp(this["date"])
        ?: parseFlexibleTimestamp(this["created_at"])
        ?: System.currentTimeMillis()
    val settledAt = parseFlexibleTimestamp(this["settled_at"])

    return CreditOweEntity(
        id = id,
        userId = userId,
        counterpartyId = counterpartyId,
        personName = personName,
        counterpartyContact = counterpartyContact,
        type = type,
        amount = amount,
        note = note,
        status = status,
        createdAt = dateMillis,
        settledAt = settledAt
    )
}

fun JsonObject.hasUnencryptedCreditOweFields(
    cryptoManager: com.waleed.vaulta.android.data.crypto.CloudCryptoManager
): Boolean {
    val rawPersonName = this["person_name"]?.jsonPrimitive?.contentOrNull?.trim()
    val rawNote = this["note"]?.jsonPrimitive?.contentOrNull?.trim()
    return (!rawPersonName.isNullOrBlank() && !cryptoManager.isEncrypted(rawPersonName)) ||
        (!rawNote.isNullOrBlank() && !cryptoManager.isEncrypted(rawNote))
}

internal fun parseFlexibleTimestamp(element: kotlinx.serialization.json.JsonElement?): Long? {
    val primitive = element?.jsonPrimitive ?: return null
    primitive.longOrNull?.let { return it }
    primitive.doubleOrNull?.let { return it.toLong() }
    val raw = primitive.contentOrNull?.trim()?.takeIf { it.isNotBlank() && it != "null" } ?: return null
    raw.toLongOrNull()?.let { return it }
    val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSSSSXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss"
    )
    for (p in patterns) {
        try {
            val sdf = SimpleDateFormat(p, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val parsed = sdf.parse(raw)
            if (parsed != null) return parsed.time
        } catch (_: Exception) {}
    }
    return null
}
