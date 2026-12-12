package com.waleed.vaulta.android.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class MoneyRecapDto(
    @SerialName("id")
    val id: String,
    @SerialName("user_id")
    val userId: String,
    @SerialName("period_type")
    val periodType: String,
    @SerialName("period_key")
    val periodKey: String,
    @SerialName("total_income")
    val totalIncome: Double,
    @SerialName("total_expense")
    val totalExpense: Double,
    @SerialName("net_saved")
    val netSaved: Double,
    @SerialName("savings_rate")
    val savingsRate: Double,
    @SerialName("top_category")
    val topCategory: String? = null,
    @SerialName("top_category_amount")
    val topCategoryAmount: Double = 0.0,
    @SerialName("top_payee")
    val topPayee: String? = null,
    @SerialName("top_payee_count")
    val topPayeeCount: Int = 0,
    @SerialName("peak_day_of_week")
    val peakDayOfWeek: String? = null,
    @SerialName("biggest_expense_title")
    val biggestExpenseTitle: String? = null,
    @SerialName("biggest_expense_amount")
    val biggestExpenseAmount: Double = 0.0,
    @SerialName("splits_count")
    val splitsCount: Int = 0,
    @SerialName("settled_amount")
    val settledAmount: Double = 0.0,
    @SerialName("persona_title")
    val personaTitle: String,
    @SerialName("updated_at")
    val updatedAt: Long
)

fun MoneyRecapEntity.toDto(
    resolvedUserId: String = userId,
    cryptoManager: com.waleed.vaulta.android.data.crypto.CloudCryptoManager? = null
): MoneyRecapDto = MoneyRecapDto(
    id = id,
    userId = resolvedUserId,
    periodType = periodType,
    periodKey = periodKey,
    totalIncome = totalIncome,
    totalExpense = totalExpense,
    netSaved = netSaved,
    savingsRate = savingsRate,
    topCategory = topCategory?.takeIf { it.isNotBlank() }?.let { cryptoManager?.encrypt(it) ?: it },
    topCategoryAmount = topCategoryAmount,
    topPayee = topPayee?.takeIf { it.isNotBlank() }?.let { cryptoManager?.encrypt(it) ?: it },
    topPayeeCount = topPayeeCount,
    peakDayOfWeek = peakDayOfWeek?.takeIf { it.isNotBlank() }?.let { cryptoManager?.encrypt(it) ?: it },
    biggestExpenseTitle = biggestExpenseTitle?.takeIf { it.isNotBlank() }?.let { cryptoManager?.encrypt(it) ?: it },
    biggestExpenseAmount = biggestExpenseAmount,
    splitsCount = splitsCount,
    settledAmount = settledAmount,
    personaTitle = cryptoManager?.encrypt(personaTitle) ?: personaTitle,
    updatedAt = updatedAt
)

fun MoneyRecapDto.toEntity(
    cryptoManager: com.waleed.vaulta.android.data.crypto.CloudCryptoManager? = null
): MoneyRecapEntity = MoneyRecapEntity(
    id = id,
    userId = userId,
    periodType = periodType,
    periodKey = periodKey,
    totalIncome = totalIncome,
    totalExpense = totalExpense,
    netSaved = netSaved,
    savingsRate = savingsRate,
    topCategory = topCategory?.let { cryptoManager?.decryptNullableSafe(it) ?: it },
    topCategoryAmount = topCategoryAmount,
    topPayee = topPayee?.let { cryptoManager?.decryptNullableSafe(it) ?: it },
    topPayeeCount = topPayeeCount,
    peakDayOfWeek = peakDayOfWeek?.let { cryptoManager?.decryptNullableSafe(it) ?: it },
    biggestExpenseTitle = biggestExpenseTitle?.let { cryptoManager?.decryptNullableSafe(it) ?: it },
    biggestExpenseAmount = biggestExpenseAmount,
    splitsCount = splitsCount,
    settledAmount = settledAmount,
    personaTitle = cryptoManager?.decryptSafe(personaTitle, "The Steady Tracker") ?: personaTitle,
    updatedAt = updatedAt
)

fun MoneyRecapDto.hasUnencryptedFields(
    cryptoManager: com.waleed.vaulta.android.data.crypto.CloudCryptoManager
): Boolean {
    return (personaTitle.isNotBlank() && !cryptoManager.isEncrypted(personaTitle)) ||
        (!topCategory.isNullOrBlank() && !cryptoManager.isEncrypted(topCategory)) ||
        (!topPayee.isNullOrBlank() && !cryptoManager.isEncrypted(topPayee)) ||
        (!peakDayOfWeek.isNullOrBlank() && !cryptoManager.isEncrypted(peakDayOfWeek)) ||
        (!biggestExpenseTitle.isNullOrBlank() && !cryptoManager.isEncrypted(biggestExpenseTitle))
}
