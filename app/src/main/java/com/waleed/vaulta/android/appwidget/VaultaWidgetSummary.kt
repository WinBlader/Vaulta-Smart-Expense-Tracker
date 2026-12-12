package com.waleed.vaulta.android.appwidget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.waleed.vaulta.android.data.CurrencyManager
import com.waleed.vaulta.android.data.model.CreditOweEntity
import com.waleed.vaulta.android.data.model.CurrencyItem
import com.waleed.vaulta.android.data.model.ExpenseEntity
import com.waleed.vaulta.android.data.model.SharedSplitEntity
import com.waleed.vaulta.android.data.model.UserBalanceEntity
import com.waleed.vaulta.android.utils.DisplayNameResolver
import com.waleed.vaulta.android.utils.Utils
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.roundToInt

data class WidgetSummary(
    val totalBalanceFormatted: String,
    val todayExpenseFormatted: String,
    val monthExpenseFormatted: String,
    val budgetStatusText: String = "Monthly budget: Not set",
    val budgetProgressPercent: Int = 0,
    val hasBudgetConfigured: Boolean = false,
    val owedToYouFormatted: String = "",
    val youOweFormatted: String = ""
)

object VaultaWidgetCalculator {

    fun computeSummary(
        expenses: List<ExpenseEntity>,
        userBalance: UserBalanceEntity?,
        initialBalance: Double,
        currency: CurrencyItem,
        nowMillis: Long = System.currentTimeMillis(),
        creditOwes: List<CreditOweEntity> = emptyList(),
        sharedSplits: List<SharedSplitEntity> = emptyList(),
        userKey: String = "guest",
        fallbackEmail: String = "",
        userPhone: String = "",
        monthlyBudget: Double = 0.0
    ): WidgetSummary {
        var rawNet = 0.0
        for (expense in expenses) {
            when (expense.type) {
                "Income", "Owed to You", "Credit" -> rawNet += expense.amount
                else -> rawNet -= expense.amount
            }
        }
        val totalBalance = userBalance?.currentBalance ?: (initialBalance + rawNet)

        val nowCal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val todayYear = nowCal.get(Calendar.YEAR)
        val todayMonth = nowCal.get(Calendar.MONTH)
        val todayDayOfYear = nowCal.get(Calendar.DAY_OF_YEAR)
        val expCal = Calendar.getInstance()

        var todayExpense = 0.0
        var monthExpense = 0.0

        for (expense in expenses) {
            if (expense.type.equals("Expense", ignoreCase = true)) {
                val amount = expense.amount.coerceAtLeast(0.0)
                val millis = Utils.getMillisFromDate(expense.date)
                expCal.timeInMillis = millis
                if (expCal.get(Calendar.YEAR) == todayYear && expCal.get(Calendar.MONTH) == todayMonth) {
                    monthExpense += amount
                    if (expCal.get(Calendar.DAY_OF_YEAR) == todayDayOfYear) {
                        todayExpense += amount
                    }
                }
            }
        }

        val hasBudget = monthlyBudget > 0.0
        val budgetProgressPercent = if (hasBudget) {
            ((monthExpense / monthlyBudget) * 100.0).roundToInt().coerceIn(0, 100)
        } else {
            0
        }
        val budgetStatusText = if (hasBudget) {
            val remaining = monthlyBudget - monthExpense
            val usedPct = ((monthExpense / monthlyBudget) * 100.0).roundToInt()
            if (remaining >= 0.0) {
                "Budget: ${CurrencyManager.formatAmount(remaining, currency)} left ($usedPct%)"
            } else {
                "Over budget by ${CurrencyManager.formatAmount(abs(remaining), currency)}"
            }
        } else {
            "Monthly budget: Not set"
        }

        val userPhoneLast10 = DisplayNameResolver.extractLast10Digits(userPhone)
        var owedToYou = 0.0
        var youOwe = 0.0

        for (co in creditOwes) {
            if (co.status.equals("PENDING", ignoreCase = true)) {
                val amt = if (co.amount.isNaN()) 0.0 else co.amount.coerceAtLeast(0.0)
                val isCreator = co.userId == userKey ||
                    (fallbackEmail.isNotBlank() && co.userId.equals(fallbackEmail, ignoreCase = true))
                val isOwedToMe = if (isCreator) co.type.equals("CREDIT", ignoreCase = true) else !co.type.equals("CREDIT", ignoreCase = true)
                if (isOwedToMe) {
                    owedToYou += amt
                } else {
                    youOwe += amt
                }
            }
        }

        for (ss in sharedSplits) {
            if (ss.status.equals("PENDING", ignoreCase = true)) {
                val amt = if (ss.splitAmount.isNaN()) 0.0 else ss.splitAmount.coerceAtLeast(0.0)
                val creatorLast10 = DisplayNameResolver.extractLast10Digits(ss.creatorContact)
                val isCreator = ss.creatorId == userKey ||
                    (!ss.creatorContact.isNullOrBlank() && (
                        ss.creatorContact.equals(fallbackEmail, ignoreCase = true) ||
                            (userPhoneLast10.isNotBlank() && creatorLast10 == userPhoneLast10)
                        ))
                val isOwedToMe = if (isCreator) ss.direction == "OWED_TO_CREATOR" else ss.direction != "OWED_TO_CREATOR"
                if (isOwedToMe) {
                    owedToYou += amt
                } else {
                    youOwe += amt
                }
            }
        }

        return WidgetSummary(
            totalBalanceFormatted = CurrencyManager.formatAmount(totalBalance, currency),
            todayExpenseFormatted = CurrencyManager.formatAmount(todayExpense, currency),
            monthExpenseFormatted = CurrencyManager.formatAmount(monthExpense, currency),
            budgetStatusText = budgetStatusText,
            budgetProgressPercent = budgetProgressPercent,
            hasBudgetConfigured = hasBudget,
            owedToYouFormatted = CurrencyManager.formatAmount(owedToYou, currency),
            youOweFormatted = CurrencyManager.formatAmount(youOwe, currency)
        )
    }
}

object WidgetUpdateHelper {
    fun refreshWidgets(context: Context?) {
        val appContext = context?.applicationContext ?: return
        try {
            val manager = AppWidgetManager.getInstance(appContext) ?: return
            val componentName = ComponentName(appContext, VaultaHomeWidgetProvider::class.java)
            val appWidgetIds = manager.getAppWidgetIds(componentName)
            if (appWidgetIds == null || appWidgetIds.isEmpty()) return

            val updateIntent = Intent(appContext, VaultaHomeWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, appWidgetIds)
            }
            appContext.sendBroadcast(updateIntent)
        } catch (_: Exception) {
            // Safely ignore if widgets are unsupported on this runtime
        }
    }
}
