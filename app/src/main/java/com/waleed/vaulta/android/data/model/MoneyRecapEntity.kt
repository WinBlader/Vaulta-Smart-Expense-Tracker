package com.waleed.vaulta.android.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "money_recaps")
data class MoneyRecapEntity(
    @PrimaryKey
    val id: String, // e.g. "${userIdOrGuest}_${periodType}_${periodKey}"
    val userId: String,
    val periodType: String, // "MONTHLY" or "YEARLY"
    val periodKey: String, // "2026-11" or "2026"
    val totalIncome: Double,
    val totalExpense: Double,
    val netSaved: Double,
    val savingsRate: Double,
    val topCategory: String? = null,
    val topCategoryAmount: Double = 0.0,
    val topPayee: String? = null,
    val topPayeeCount: Int = 0,
    val peakDayOfWeek: String? = null,
    val biggestExpenseTitle: String? = null,
    val biggestExpenseAmount: Double = 0.0,
    val splitsCount: Int = 0,
    val settledAmount: Double = 0.0,
    val personaTitle: String,
    val updatedAt: Long,
    val isSynced: Boolean = true
)
