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

fun MoneyRecapEntity.toDto(resolvedUserId: String = userId): MoneyRecapDto = MoneyRecapDto(
    id = id,
    userId = resolvedUserId,
    periodType = periodType,
    periodKey = periodKey,
    totalIncome = totalIncome,
    totalExpense = totalExpense,
    netSaved = netSaved,
    savingsRate = savingsRate,
    topCategory = topCategory,
    topCategoryAmount = topCategoryAmount,
    topPayee = topPayee,
    topPayeeCount = topPayeeCount,
    peakDayOfWeek = peakDayOfWeek,
    biggestExpenseTitle = biggestExpenseTitle,
    biggestExpenseAmount = biggestExpenseAmount,
    splitsCount = splitsCount,
    settledAmount = settledAmount,
    personaTitle = personaTitle,
    updatedAt = updatedAt
)

fun MoneyRecapDto.toEntity(): MoneyRecapEntity = MoneyRecapEntity(
    id = id,
    userId = userId,
    periodType = periodType,
    periodKey = periodKey,
    totalIncome = totalIncome,
    totalExpense = totalExpense,
    netSaved = netSaved,
    savingsRate = savingsRate,
    topCategory = topCategory,
    topCategoryAmount = topCategoryAmount,
    topPayee = topPayee,
    topPayeeCount = topPayeeCount,
    peakDayOfWeek = peakDayOfWeek,
    biggestExpenseTitle = biggestExpenseTitle,
    biggestExpenseAmount = biggestExpenseAmount,
    splitsCount = splitsCount,
    settledAmount = settledAmount,
    personaTitle = personaTitle,
    updatedAt = updatedAt
)
