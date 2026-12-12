package com.waleed.vaulta.android.data.budget

import android.content.Context
import android.content.SharedPreferences
import com.waleed.vaulta.android.data.model.ExpenseEntity
import com.waleed.vaulta.android.data.session.UserSessionManager
import com.waleed.vaulta.android.utils.Utils
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BudgetManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val notificationHelper: BudgetNotificationHelper,
    private val sessionManager: UserSessionManager,
    private val alertThrottleManager: NotificationAlertManager
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("vaulta_budget_prefs", Context.MODE_PRIVATE)

    private fun getBudgetKey(): String = "monthly_budget_amount_${sessionManager.getCurrentUserKey()}"
    private fun getBudgetPendingSyncKey(userKey: String = sessionManager.getCurrentUserKey()): String = "budget_pending_sync_$userKey"
    private fun getAlertLevelKey(): String = "budget_last_alert_level_${sessionManager.getCurrentUserKey()}"
    private fun getAlertMonthKey(): String = "budget_last_alert_month_${sessionManager.getCurrentUserKey()}"
    private fun getNegativeNotifiedKey(): String = "budget_last_negative_balance_notified_${sessionManager.getCurrentUserKey()}"

    private val _monthlyBudget = MutableStateFlow(loadBudgetFromPrefs())
    val monthlyBudget: StateFlow<Double> = _monthlyBudget.asStateFlow()

    init {
        CoroutineScope(Dispatchers.IO).launch {
            sessionManager.currentUser.collect {
                _monthlyBudget.value = loadBudgetFromPrefs()
            }
        }
    }

    private fun loadBudgetFromPrefs(): Double {
        return try {
            prefs.getString(getBudgetKey(), "0.0")?.toDoubleOrNull() ?: 0.0
        } catch (_: Exception) {
            0.0
        }
    }

    private fun getCurrentMonthKey(): String {
        val cal = Calendar.getInstance()
        return "${cal.get(Calendar.MONTH)}-${cal.get(Calendar.YEAR)}"
    }

    private fun getSavedAlertLevel(): Int {
        val savedMonth = prefs.getString(getAlertMonthKey(), "") ?: ""
        if (savedMonth != getCurrentMonthKey()) {
            // New month started, reset alert level
            prefs.edit()
                .putString(getAlertMonthKey(), getCurrentMonthKey())
                .putInt(getAlertLevelKey(), 0)
                .apply()
            return 0
        }
        return prefs.getInt(getAlertLevelKey(), 0)
    }

    private fun saveAlertLevel(level: Int) {
        prefs.edit()
            .putString(getAlertMonthKey(), getCurrentMonthKey())
            .putInt(getAlertLevelKey(), level)
            .apply()
    }

    fun getMonthlyBudget(): Double {
        return _monthlyBudget.value
    }

    fun hasPendingBudgetSync(userKey: String = sessionManager.getCurrentUserKey()): Boolean {
        return prefs.getBoolean(getBudgetPendingSyncKey(userKey), false)
    }

    fun applyRemoteMonthlyBudget(amount: Double, userKey: String = sessionManager.getCurrentUserKey()) {
        val validAmount = amount.coerceAtLeast(0.0)
        prefs.edit()
            .putString("monthly_budget_amount_$userKey", validAmount.toString())
            .putBoolean(getBudgetPendingSyncKey(userKey), false)
            .apply()
        if (sessionManager.getCurrentUserKey() == userKey) {
            _monthlyBudget.value = validAmount
        }
        com.waleed.vaulta.android.appwidget.WidgetUpdateHelper.refreshWidgets(context)
    }

    suspend fun syncPendingBudgetToCloud(authUid: String? = null) {
        val userKey = sessionManager.getCurrentUserKey()
        if (userKey == "guest" || userKey.isBlank()) return
        if (!hasPendingBudgetSync(userKey)) return
        if (!com.waleed.vaulta.android.data.auth.supabase.SupabaseClientProvider.isConfigured()) return
        try {
            val client = com.waleed.vaulta.android.data.auth.supabase.SupabaseClientProvider.client
            val targetId = authUid?.takeIf { it.isNotBlank() }
                ?: client.auth.currentUserOrNull()?.id
                ?: userKey
            val amount = prefs.getString("monthly_budget_amount_$userKey", "0.0")?.toDoubleOrNull() ?: _monthlyBudget.value
            client.from("profiles").update(
                mapOf("monthly_budget" to amount)
            ) {
                filter {
                    eq("id", targetId)
                }
            }
            prefs.edit().putBoolean(getBudgetPendingSyncKey(userKey), false).apply()
        } catch (_: Exception) {}
    }

    fun setMonthlyBudget(amount: Double, currentExpenses: List<ExpenseEntity> = emptyList()) {
        val validAmount = amount.coerceAtLeast(0.0)
        val userKey = sessionManager.getCurrentUserKey()
        prefs.edit()
            .putString(getBudgetKey(), validAmount.toString())
            .putInt(getAlertLevelKey(), 0) // Reset alert level so new budget is evaluated fresh
            .putString(getAlertMonthKey(), getCurrentMonthKey())
            .putBoolean(getBudgetPendingSyncKey(userKey), userKey != "guest" && userKey.isNotBlank())
            .apply()
        _monthlyBudget.value = validAmount
        com.waleed.vaulta.android.appwidget.WidgetUpdateHelper.refreshWidgets(context)

        val currentSpend = calculateCurrentMonthSpends(currentExpenses)
        if (validAmount <= 0.0 || currentSpend <= validAmount) {
            alertThrottleManager.resetBudgetExceededAlert(userKey)
        }

        if (currentExpenses.isNotEmpty() && validAmount > 0.0) {
            checkBudgetAndNotify(currentExpenses)
        }

        if (userKey != "guest" && userKey.isNotBlank() && com.waleed.vaulta.android.data.auth.supabase.SupabaseClientProvider.isConfigured()) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val client = com.waleed.vaulta.android.data.auth.supabase.SupabaseClientProvider.client
                    val currentAuthUser = client.auth.currentUserOrNull()
                    val targetId = currentAuthUser?.id ?: userKey
                    client.from("profiles").update(
                        mapOf("monthly_budget" to validAmount)
                    ) {
                        filter {
                            eq("id", targetId)
                        }
                    }
                    prefs.edit().putBoolean(getBudgetPendingSyncKey(userKey), false).apply()
                } catch (_: Exception) {
                    com.waleed.vaulta.android.data.sync.CloudSyncWorker.enqueue(context)
                }
            }
        }
    }

    fun resetBudgetForUser(userKey: String) {
        prefs.edit()
            .remove("monthly_budget_amount_$userKey")
            .remove("budget_last_alert_level_$userKey")
            .remove("budget_last_alert_month_$userKey")
            .remove("budget_last_negative_balance_notified_$userKey")
            .apply()
        alertThrottleManager.clearForUser(userKey)
        _monthlyBudget.value = 0.0

        if (userKey != "guest" && userKey.isNotBlank() && com.waleed.vaulta.android.data.auth.supabase.SupabaseClientProvider.isConfigured()) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val client = com.waleed.vaulta.android.data.auth.supabase.SupabaseClientProvider.client
                    val currentAuthUser = client.auth.currentUserOrNull()
                    val targetId = currentAuthUser?.id ?: userKey
                    client.from("profiles").update(
                        mapOf("monthly_budget" to 0.0)
                    ) {
                        filter {
                            eq("id", targetId)
                        }
                    }
                } catch (_: Exception) {}
            }
        }
    }

    fun calculateCurrentMonthSpends(expenses: List<ExpenseEntity>): Double {
        val cal = Calendar.getInstance()
        val currentMonth = cal.get(Calendar.MONTH)
        val currentYear = cal.get(Calendar.YEAR)

        var total = 0.0
        val expCal = Calendar.getInstance()

        for (expense in expenses) {
            if (expense.type != "Income") {
                val millis = Utils.getMillisFromDate(expense.date)
                expCal.timeInMillis = millis
                if (expCal.get(Calendar.MONTH) == currentMonth && expCal.get(Calendar.YEAR) == currentYear) {
                    total += expense.amount
                }
            }
        }
        // If no expenses matched the exact month (e.g. mock data or unparsed dates), fall back to summing all Expense entries
        if (total == 0.0) {
            for (expense in expenses) {
                if (expense.type != "Income") {
                    total += expense.amount
                }
            }
        }
        return total
    }

    /**
     * Checks current month expenses against budget and triggers high-priority warning/exceeded notifications.
     */
    fun checkBudgetAndNotify(expenses: List<ExpenseEntity>) {
        val budget = _monthlyBudget.value
        if (budget <= 0.0) return

        val currentSpend = calculateCurrentMonthSpends(expenses)
        val percent = (currentSpend / budget) * 100.0
        val lastLevel = getSavedAlertLevel()

        if (percent >= 100.0) {
            val userKey = sessionManager.getCurrentUserKey()
            if (alertThrottleManager.shouldSendBudgetExceededAlert(userKey)) {
                notificationHelper.sendBudgetExceededNotification(currentSpend, budget)
                saveAlertLevel(2)
            }
        } else if (percent >= 80.0) {
            val userKey = sessionManager.getCurrentUserKey()
            alertThrottleManager.resetBudgetExceededAlert(userKey)
            if (lastLevel < 1) {
                notificationHelper.sendBudgetWarningNotification(currentSpend, budget)
                saveAlertLevel(1)
            }
        } else {
            val userKey = sessionManager.getCurrentUserKey()
            alertThrottleManager.resetBudgetExceededAlert(userKey)
            if (lastLevel != 0) {
                saveAlertLevel(0)
            }
        }
    }

    /**
     * Checks if total balance is negative and sends a high-priority warning notification to the user.
     * Takes calculated total balance (inclusive of openingBalance + transactions + credit/owe/splits),
     * or computes it correctly using user's initial opening balance.
     */
    fun checkBalanceAndNotify(
        expenses: List<ExpenseEntity>,
        computedTotalBalance: Double? = null,
        forceNotifyIfNegative: Boolean = false
    ) {
        var totalIncome = 0.0
        var totalExpense = 0.0
        for (expense in expenses) {
            when (expense.type) {
                "Income" -> totalIncome += expense.amount
                "Expense" -> totalExpense += expense.amount
                "Owed to You", "Credit" -> totalIncome += expense.amount
                else -> totalExpense += expense.amount
            }
        }

        val userKey = sessionManager.getCurrentUserKey()
        val initialBalance = sessionManager.getInitialBalance(userKey)

        // Single source of truth for totalBalance
        val currentBalance = computedTotalBalance ?: (initialBalance + (totalIncome - totalExpense))

        if (currentBalance < 0.0) {
            if (alertThrottleManager.shouldSendNegativeBalanceAlert(userKey) || forceNotifyIfNegative) {
                notificationHelper.sendNegativeBalanceNotification(currentBalance, totalIncome, totalExpense)
            }
        } else {
            // Balance recovered back to zero or positive, reset throttle so future breaches alert again
            alertThrottleManager.resetNegativeBalanceAlert(userKey)
        }
    }
}
