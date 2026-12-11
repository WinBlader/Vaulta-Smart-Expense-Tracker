package com.waleed.vaulta.android.appwidget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.waleed.vaulta.android.data.CurrencyManager
import com.waleed.vaulta.android.data.model.CurrencyItem
import com.waleed.vaulta.android.data.model.ExpenseEntity
import com.waleed.vaulta.android.data.model.UserBalanceEntity
import com.waleed.vaulta.android.utils.Utils
import java.util.Calendar

data class WidgetSummary(
    val totalBalanceFormatted: String,
    val todayExpenseFormatted: String,
    val monthExpenseFormatted: String
)

object VaultaWidgetCalculator {

    fun computeSummary(
        expenses: List<ExpenseEntity>,
        userBalance: UserBalanceEntity?,
        initialBalance: Double,
        currency: CurrencyItem,
        nowMillis: Long = System.currentTimeMillis()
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

        return WidgetSummary(
            totalBalanceFormatted = CurrencyManager.formatAmount(totalBalance, currency),
            todayExpenseFormatted = CurrencyManager.formatAmount(todayExpense, currency),
            monthExpenseFormatted = CurrencyManager.formatAmount(monthExpense, currency)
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
