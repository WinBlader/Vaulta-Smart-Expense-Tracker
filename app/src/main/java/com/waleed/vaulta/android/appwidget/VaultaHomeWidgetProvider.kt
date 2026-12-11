package com.waleed.vaulta.android.appwidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import android.widget.RemoteViews
import androidx.annotation.Keep
import com.waleed.vaulta.android.MainActivity
import com.waleed.vaulta.android.R
import com.waleed.vaulta.android.data.CurrencyManager
import com.waleed.vaulta.android.data.ExpenseDatabase
import com.waleed.vaulta.android.data.session.UserSessionManager
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

@Keep
class VaultaHomeWidgetProvider : AppWidgetProvider() {

    @Keep
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface WidgetEntryPoint {
        fun database(): ExpenseDatabase
        fun sessionManager(): UserSessionManager
    }

    companion object {
        private const val TAG = "VaultaWidgetProvider"
        const val EXTRA_WIDGET_ACTION = "extra_widget_action"
        const val ACTION_ADD_EXPENSE = "ACTION_WIDGET_ADD_EXPENSE"
        private const val INTENT_ACTION_OPEN_ADD_EXPENSE = "com.waleed.vaulta.android.OPEN_ADD_EXPENSE"
        private const val REQ_CODE_OPEN_APP = 2101
        private const val REQ_CODE_ADD_EXPENSE = 2102
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        scope.launch {
            try {
                val summary = loadWidgetSummary(appContext)
                for (widgetId in appWidgetIds) {
                    val views = buildRemoteViews(appContext, summary)
                    appWidgetManager.updateAppWidget(widgetId, views)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error updating home widget: ${e.message}")
                val fallbackSummary = WidgetSummary(
                    totalBalanceFormatted = CurrencyManager.formatAmount(0.0),
                    todayExpenseFormatted = CurrencyManager.formatAmount(0.0),
                    monthExpenseFormatted = CurrencyManager.formatAmount(0.0)
                )
                for (widgetId in appWidgetIds) {
                    appWidgetManager.updateAppWidget(widgetId, buildRemoteViews(appContext, fallbackSummary))
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun loadWidgetSummary(appContext: Context): WidgetSummary {
        CurrencyManager.init(appContext)
        val (database, sessionManager) = try {
            val entryPoint = EntryPointAccessors.fromApplication(appContext, WidgetEntryPoint::class.java)
            entryPoint.database() to entryPoint.sessionManager()
        } catch (_: Exception) {
            ExpenseDatabase.getInstance(appContext) to UserSessionManager(appContext)
        }

        val userKey = sessionManager.getCurrentUserKey()
        CurrencyManager.loadCurrencyForUser(userKey)
        val currency = CurrencyManager.getSelectedCurrency()
        val fallbackEmail = sessionManager.currentUser.value?.email ?: ""
        val initialBalance = sessionManager.getInitialBalance(userKey)

        val userBalance = database.userBalanceDao().getBalance(userKey)
        val expenses = database.expenseDao().getExpensesListForUser(userKey, fallbackEmail)

        return VaultaWidgetCalculator.computeSummary(
            expenses = expenses,
            userBalance = userBalance,
            initialBalance = initialBalance,
            currency = currency
        )
    }

    private fun buildRemoteViews(context: Context, summary: WidgetSummary): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_vaulta_home)
        views.setTextViewText(R.id.widget_balance, summary.totalBalanceFormatted)
        views.setTextViewText(R.id.widget_today_expense, summary.todayExpenseFormatted)
        views.setTextViewText(R.id.widget_month_expense, summary.monthExpenseFormatted)

        val pendingFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val openDashboardIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openDashboardPending = PendingIntent.getActivity(
            context,
            REQ_CODE_OPEN_APP,
            openDashboardIntent,
            pendingFlags
        )
        views.setOnClickPendingIntent(R.id.widget_root, openDashboardPending)

        val addExpenseIntent = Intent(context, MainActivity::class.java).apply {
            action = INTENT_ACTION_OPEN_ADD_EXPENSE
            putExtra(EXTRA_WIDGET_ACTION, ACTION_ADD_EXPENSE)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val addExpensePending = PendingIntent.getActivity(
            context,
            REQ_CODE_ADD_EXPENSE,
            addExpenseIntent,
            pendingFlags
        )
        views.setOnClickPendingIntent(R.id.widget_btn_add_expense, addExpensePending)

        return views
    }
}
