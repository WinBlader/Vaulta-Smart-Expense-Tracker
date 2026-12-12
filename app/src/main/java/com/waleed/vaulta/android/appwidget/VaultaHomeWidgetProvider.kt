package com.waleed.vaulta.android.appwidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.Keep
import com.waleed.vaulta.android.MainActivity
import com.waleed.vaulta.android.R
import com.waleed.vaulta.android.data.CurrencyManager
import com.waleed.vaulta.android.data.ExpenseDatabase
import com.waleed.vaulta.android.data.budget.BudgetManager
import com.waleed.vaulta.android.data.session.UserSessionManager
import com.waleed.vaulta.android.utils.DisplayNameResolver
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Keep
class VaultaHomeWidgetProvider : AppWidgetProvider() {

    @Keep
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface WidgetEntryPoint {
        fun database(): ExpenseDatabase
        fun sessionManager(): UserSessionManager
        fun budgetManager(): BudgetManager
    }

    companion object {
        private const val TAG = "VaultaWidgetProvider"
        const val EXTRA_WIDGET_ACTION = "extra_widget_action"
        const val ACTION_ADD_EXPENSE = "ACTION_WIDGET_ADD_EXPENSE"
        const val ACTION_ADD_INCOME = "ACTION_WIDGET_ADD_INCOME"
        const val ACTION_SPLIT_BILL = "ACTION_WIDGET_SPLIT_BILL"
        const val ACTION_CREDIT_OWE = "ACTION_WIDGET_CREDIT_OWE"
        const val ACTION_WIDGET_PINNED = "com.waleed.vaulta.android.ACTION_WIDGET_PINNED"

        private const val INTENT_ACTION_OPEN_ADD_EXPENSE = "com.waleed.vaulta.android.OPEN_ADD_EXPENSE"
        private const val INTENT_ACTION_OPEN_ADD_INCOME = "com.waleed.vaulta.android.OPEN_ADD_INCOME"
        private const val INTENT_ACTION_OPEN_SPLIT_BILL = "com.waleed.vaulta.android.OPEN_SPLIT_BILL"
        private const val INTENT_ACTION_OPEN_CREDIT_OWE = "com.waleed.vaulta.android.OPEN_CREDIT_OWE"

        private const val REQ_CODE_OPEN_APP = 2101
        private const val REQ_CODE_ADD_EXPENSE = 2102
        private const val REQ_CODE_ADD_INCOME = 2103
        private const val REQ_CODE_SPLIT_BILL = 2104
        private const val REQ_CODE_CREDIT_OWE = 2105
        private const val COMPACT_HEIGHT_THRESHOLD_DP = 150
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_WIDGET_PINNED) {
            WidgetUpdateHelper.refreshWidgets(context)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        refreshWidgetsAsync(context, appWidgetManager, appWidgetIds, overrideOptions = null)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle?
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        refreshWidgetsAsync(context, appWidgetManager, intArrayOf(appWidgetId), overrideOptions = newOptions)
    }

    private fun refreshWidgetsAsync(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
        overrideOptions: Bundle?
    ) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        scope.launch {
            try {
                val summary = loadWidgetSummary(appContext)
                for (widgetId in appWidgetIds) {
                    val options = overrideOptions ?: appWidgetManager.getAppWidgetOptions(widgetId)
                    val views = buildRemoteViews(appContext, summary, options)
                    appWidgetManager.updateAppWidget(widgetId, views)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error updating home widget: ${e.message}")
                val zero = CurrencyManager.formatAmount(0.0)
                val fallbackSummary = WidgetSummary(
                    totalBalanceFormatted = zero,
                    todayExpenseFormatted = zero,
                    monthExpenseFormatted = zero,
                    budgetStatusText = appContext.getString(R.string.widget_budget_not_set),
                    budgetProgressPercent = 0,
                    hasBudgetConfigured = false,
                    owedToYouFormatted = zero,
                    youOweFormatted = zero
                )
                for (widgetId in appWidgetIds) {
                    val options = overrideOptions ?: appWidgetManager.getAppWidgetOptions(widgetId)
                    appWidgetManager.updateAppWidget(widgetId, buildRemoteViews(appContext, fallbackSummary, options))
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun loadWidgetSummary(appContext: Context): WidgetSummary {
        CurrencyManager.init(appContext)
        val (database, sessionManager, budgetFromDi) = try {
            val entryPoint = EntryPointAccessors.fromApplication(appContext, WidgetEntryPoint::class.java)
            Triple(entryPoint.database(), entryPoint.sessionManager(), entryPoint.budgetManager())
        } catch (_: Exception) {
            Triple(ExpenseDatabase.getInstance(appContext), UserSessionManager(appContext), null)
        }

        val userKey = sessionManager.getCurrentUserKey()
        CurrencyManager.loadCurrencyForUser(userKey)
        val currency = CurrencyManager.getSelectedCurrency()
        val currentUser = sessionManager.currentUser.value
        val fallbackEmail = currentUser?.email ?: ""
        val userPhone = currentUser?.phoneNumber ?: ""
        val userPhoneLast10 = DisplayNameResolver.extractLast10Digits(userPhone)
        val initialBalance = sessionManager.getInitialBalance(userKey)

        val monthlyBudget = budgetFromDi?.getMonthlyBudget()
            ?: (appContext.getSharedPreferences("vaulta_budget_prefs", Context.MODE_PRIVATE)
                .getString("monthly_budget_amount_$userKey", "0.0")?.toDoubleOrNull() ?: 0.0)

        val userBalance = database.userBalanceDao().getBalance(userKey)
        val expenses = database.expenseDao().getExpensesListForUser(userKey, fallbackEmail)
        val creditOwes = try {
            database.creditOweDao().getCreditOweForUser(userKey, fallbackEmail, userPhoneLast10).first()
        } catch (_: Exception) {
            emptyList()
        }
        val sharedSplits = try {
            database.sharedSplitDao().getSharedSplitsForUser(userKey, fallbackEmail, userPhoneLast10).first()
        } catch (_: Exception) {
            emptyList()
        }

        return VaultaWidgetCalculator.computeSummary(
            expenses = expenses,
            userBalance = userBalance,
            initialBalance = initialBalance,
            currency = currency,
            creditOwes = creditOwes,
            sharedSplits = sharedSplits,
            userKey = userKey,
            fallbackEmail = fallbackEmail,
            userPhone = userPhone,
            monthlyBudget = monthlyBudget
        )
    }

    private fun buildRemoteViews(
        context: Context,
        summary: WidgetSummary,
        options: Bundle?
    ): RemoteViews {
        val minHeightDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
        val useCompactLayout = minHeightDp in 1 until COMPACT_HEIGHT_THRESHOLD_DP
        val layoutId = if (useCompactLayout) {
            R.layout.widget_vaulta_home_compact
        } else {
            R.layout.widget_vaulta_home
        }

        val views = RemoteViews(context.packageName, layoutId)
        views.setTextViewText(R.id.widget_balance, summary.totalBalanceFormatted)
        views.setTextViewText(R.id.widget_today_expense, summary.todayExpenseFormatted)
        views.setTextViewText(R.id.widget_month_expense, summary.monthExpenseFormatted)

        if (!useCompactLayout) {
            views.setTextViewText(R.id.widget_budget_status, summary.budgetStatusText)
            views.setProgressBar(R.id.widget_budget_progress, 100, summary.budgetProgressPercent, false)
            views.setViewVisibility(
                R.id.widget_budget_progress,
                if (summary.hasBudgetConfigured) View.VISIBLE else View.GONE
            )
            views.setTextViewText(R.id.widget_owed_to_you, summary.owedToYouFormatted)
            views.setTextViewText(R.id.widget_you_owe, summary.youOweFormatted)
        }

        val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val openDashboardIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        views.setOnClickPendingIntent(
            R.id.widget_root,
            PendingIntent.getActivity(context, REQ_CODE_OPEN_APP, openDashboardIntent, pendingFlags)
        )

        views.setOnClickPendingIntent(
            R.id.widget_btn_add_expense,
            buildActionPendingIntent(context, INTENT_ACTION_OPEN_ADD_EXPENSE, ACTION_ADD_EXPENSE, REQ_CODE_ADD_EXPENSE, pendingFlags)
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_add_income,
            buildActionPendingIntent(context, INTENT_ACTION_OPEN_ADD_INCOME, ACTION_ADD_INCOME, REQ_CODE_ADD_INCOME, pendingFlags)
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_split,
            buildActionPendingIntent(context, INTENT_ACTION_OPEN_SPLIT_BILL, ACTION_SPLIT_BILL, REQ_CODE_SPLIT_BILL, pendingFlags)
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_credit,
            buildActionPendingIntent(context, INTENT_ACTION_OPEN_CREDIT_OWE, ACTION_CREDIT_OWE, REQ_CODE_CREDIT_OWE, pendingFlags)
        )

        return views
    }

    private fun buildActionPendingIntent(
        context: Context,
        intentAction: String,
        widgetActionExtra: String,
        requestCode: Int,
        pendingFlags: Int
    ): PendingIntent {
        val actionIntent = Intent(context, MainActivity::class.java).apply {
            action = intentAction
            putExtra(EXTRA_WIDGET_ACTION, widgetActionExtra)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(context, requestCode, actionIntent, pendingFlags)
    }
}
