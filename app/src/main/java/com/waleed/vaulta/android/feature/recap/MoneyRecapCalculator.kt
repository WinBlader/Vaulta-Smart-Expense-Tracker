package com.waleed.vaulta.android.feature.recap

import com.waleed.vaulta.android.data.model.CreditOweEntity
import com.waleed.vaulta.android.data.model.ExpenseEntity
import com.waleed.vaulta.android.data.model.MoneyRecapEntity
import com.waleed.vaulta.android.data.model.SharedSplitEntity
import com.waleed.vaulta.android.utils.Utils
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

enum class RecapPeriodType {
    MONTHLY,
    YEARLY
}

data class RecapPeriodOption(
    val year: Int,
    val month: Int?, // 1..12 for MONTHLY, null for YEARLY
    val label: String
)

data class CategorySpendSummary(
    val category: String,
    val amount: Double,
    val count: Int,
    val sharePercent: Double
)

data class PayeeSpendSummary(
    val payee: String,
    val count: Int,
    val totalPaid: Double
)

data class MoneyPersona(
    val title: String,
    val subtitle: String,
    val badgeTag: String,
    val accentColorHex: Long
)

data class MoneyRecapData(
    val periodOption: RecapPeriodOption,
    val periodType: RecapPeriodType,
    val hasTransactions: Boolean,
    val transactionCount: Int,
    // Slide 1: Cashflow & Savings
    val totalIncome: Double = 0.0,
    val totalExpense: Double = 0.0,
    val netSaved: Double = 0.0,
    val savingsRatePercent: Double = 0.0,
    val priorPeriodSpend: Double = 0.0,
    val spendComparisonPercent: Double? = null,
    val spendComparisonText: String = "First active period tracked",
    // Slide 2: Top Spending Category
    val topCategoryName: String = "General",
    val topCategoryAmount: Double = 0.0,
    val topCategorySharePercent: Double = 0.0,
    val topCategoryTxCount: Int = 0,
    val topCategoryAvgSpend: Double = 0.0,
    val topCategories: List<CategorySpendSummary> = emptyList(),
    // Slide 3: Peak Spend Day & Biggest Splurge
    val peakDayOfWeek: String = "—",
    val peakDayAmount: Double = 0.0,
    val busiestDateLabel: String = "—",
    val busiestDateAmount: Double = 0.0,
    val busiestDateTxCount: Int = 0,
    val biggestSplurgeTitle: String = "—",
    val biggestSplurgeAmount: Double = 0.0,
    val biggestSplurgeDate: String = "—",
    // Slide 4: Most Frequent Payee / Merchant
    val topPayeeName: String = "—",
    val topPayeeCount: Int = 0,
    val topPayeeTotalPaid: Double = 0.0,
    val topPayees: List<PayeeSpendSummary> = emptyList(),
    // Slide 5: Split & Credit/Owe Squad
    val splitBillCount: Int = 0,
    val totalSplitVolume: Double = 0.0,
    val totalLent: Double = 0.0,
    val totalBorrowed: Double = 0.0,
    val totalSettledAmount: Double = 0.0,
    val squadInteractionCount: Int = 0,
    // Slide 6: Money Persona
    val persona: MoneyPersona = MoneyPersona(
        title = "The Steady Tracker",
        subtitle = "Consistently building financial clarity every day.",
        badgeTag = "ACTIVE TRACKER",
        accentColorHex = 0xFF14B8A6
    ),
    val weekendExpenseSharePercent: Double = 0.0,
    val splitAndSettledCount: Int = 0,
    val monthlyBudget: Double = 0.0
)

/**
 * Pure Kotlin analytics engine computing Monthly and Yearly Money Recap ("Vaulta Wrapped") metrics
 * directly from in-memory RoomDB entities without altering database schemas.
 */
object MoneyRecapCalculator {

    private val knownCategories = listOf(
        "Grocery", "Food", "Dining Out", "Rent", "Shopping", "Transport",
        "Utilities", "Entertainment", "Healthcare", "Subscriptions",
        "Education", "Travel", "Debt", "Salary", "Freelance", "Investments", "Bonus"
    )

    fun extractPeriodOptions(
        expenses: List<ExpenseEntity>,
        creditOwes: List<CreditOweEntity> = emptyList(),
        sharedSplits: List<SharedSplitEntity> = emptyList(),
        nowMillis: Long = System.currentTimeMillis()
    ): Pair<List<RecapPeriodOption>, List<RecapPeriodOption>> {
        val monthYearKeys = linkedSetOf<Pair<Int, Int>>()
        val yearKeys = linkedSetOf<Int>()

        val cal = Calendar.getInstance()
        val monthFormatter = SimpleDateFormat("MMM yyyy", Locale.US)

        fun recordMillis(millis: Long) {
            if (millis <= 0L) return
            cal.timeInMillis = millis
            val y = cal.get(Calendar.YEAR)
            val m = cal.get(Calendar.MONTH) + 1
            monthYearKeys.add(y to m)
            yearKeys.add(y)
        }

        expenses.forEach { recordMillis(Utils.getMillisFromDate(it.date)) }
        creditOwes.forEach { recordMillis(it.createdAt) }
        sharedSplits.forEach { recordMillis(it.timestamp) }

        if (monthYearKeys.isEmpty()) {
            recordMillis(nowMillis)
        }

        val monthlyOptions = monthYearKeys
            .sortedWith(compareByDescending<Pair<Int, Int>> { it.first }.thenByDescending { it.second })
            .map { (y, m) ->
                cal.set(Calendar.YEAR, y)
                cal.set(Calendar.MONTH, m - 1)
                cal.set(Calendar.DAY_OF_MONTH, 1)
                RecapPeriodOption(year = y, month = m, label = monthFormatter.format(cal.time))
            }

        val yearlyOptions = yearKeys
            .sortedDescending()
            .map { y ->
                RecapPeriodOption(year = y, month = null, label = "$y Year in Review")
            }

        return Pair(monthlyOptions, yearlyOptions)
    }

    fun computeRecap(
        expenses: List<ExpenseEntity>,
        creditOwes: List<CreditOweEntity>,
        sharedSplits: List<SharedSplitEntity>,
        monthlyBudget: Double,
        option: RecapPeriodOption
    ): MoneyRecapData {
        val periodType = if (option.month != null) RecapPeriodType.MONTHLY else RecapPeriodType.YEARLY
        val cal = Calendar.getInstance()

        fun matchesPeriod(millis: Long, targetYear: Int, targetMonth: Int?): Boolean {
            if (millis <= 0L) return false
            cal.timeInMillis = millis
            val y = cal.get(Calendar.YEAR)
            val m = cal.get(Calendar.MONTH) + 1
            return y == targetYear && (targetMonth == null || m == targetMonth)
        }

        // Personal cashflow entries (Income / Expense only)
        val periodCashflow = expenses.filter {
            matchesPeriod(Utils.getMillisFromDate(it.date), option.year, option.month)
        }
        val periodIncomeTx = periodCashflow.filter { it.type.equals("Income", ignoreCase = true) }
        val periodExpenseTx = periodCashflow.filter { it.type.equals("Expense", ignoreCase = true) }

        val periodCreditOwes = creditOwes.filter { matchesPeriod(it.createdAt, option.year, option.month) }
        val periodSplits = sharedSplits.filter { matchesPeriod(it.timestamp, option.year, option.month) }

        val hasAnyActivity = periodCashflow.isNotEmpty() || periodCreditOwes.isNotEmpty() || periodSplits.isNotEmpty()
        if (!hasAnyActivity) {
            return MoneyRecapData(
                periodOption = option,
                periodType = periodType,
                hasTransactions = false,
                transactionCount = 0,
                monthlyBudget = monthlyBudget
            )
        }

        // Slide 1: Cashflow & Savings Snapshot
        val totalIncome = periodIncomeTx.sumOf { it.amount.coerceAtLeast(0.0) }
        val totalExpense = periodExpenseTx.sumOf { it.amount.coerceAtLeast(0.0) }
        val netSaved = totalIncome - totalExpense
        val savingsRatePercent = if (totalIncome > 0.0) {
            ((netSaved / totalIncome) * 100.0).coerceIn(-999.0, 100.0)
        } else 0.0

        val (priorYear, priorMonth) = if (option.month != null) {
            if (option.month == 1) (option.year - 1) to 12 else option.year to (option.month - 1)
        } else {
            (option.year - 1) to null
        }
        val priorExpenseTx = expenses.filter {
            it.type.equals("Expense", ignoreCase = true) &&
                matchesPeriod(Utils.getMillisFromDate(it.date), priorYear, priorMonth)
        }
        val priorPeriodSpend = priorExpenseTx.sumOf { it.amount.coerceAtLeast(0.0) }
        val spendComparisonPercent: Double?
        val spendComparisonText: String
        if (priorPeriodSpend > 0.0) {
            val deltaPct = ((totalExpense - priorPeriodSpend) / priorPeriodSpend) * 100.0
            spendComparisonPercent = deltaPct
            val rounded = kotlin.math.round(abs(deltaPct)).toInt()
            spendComparisonText = when {
                rounded == 0 -> "On par with previous period"
                deltaPct > 0 -> "+$rounded% more spent vs prior period"
                else -> "$rounded% less spent vs prior period"
            }
        } else {
            spendComparisonPercent = null
            spendComparisonText = if (periodType == RecapPeriodType.MONTHLY) {
                "No spending data in prior month"
            } else {
                "No spending data in ${option.year - 1}"
            }
        }

        // Slide 2: Top Spending Category
        val byCategory = periodExpenseTx.groupBy { resolveCategory(it) }
            .map { (cat, list) ->
                val sum = list.sumOf { it.amount.coerceAtLeast(0.0) }
                val share = if (totalExpense > 0.0) (sum / totalExpense) * 100.0 else 0.0
                CategorySpendSummary(
                    category = cat,
                    amount = sum,
                    count = list.size,
                    sharePercent = share
                )
            }
            .sortedByDescending { it.amount }

        val topCat = byCategory.firstOrNull()
        val topCategoryName = topCat?.category ?: "None"
        val topCategoryAmount = topCat?.amount ?: 0.0
        val topCategorySharePercent = topCat?.sharePercent ?: 0.0
        val topCategoryTxCount = topCat?.count ?: 0
        val topCategoryAvgSpend = if (topCategoryTxCount > 0) topCategoryAmount / topCategoryTxCount else 0.0

        // Slide 3: Peak Spend Day & Biggest Splurge
        val daySums = mutableMapOf<Int, Double>()
        val dateStats = mutableMapOf<String, MutableList<ExpenseEntity>>()
        var weekendExpenseSum = 0.0

        for (tx in periodExpenseTx) {
            val millis = Utils.getMillisFromDate(tx.date)
            cal.timeInMillis = millis
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            daySums[dow] = (daySums[dow] ?: 0.0) + tx.amount.coerceAtLeast(0.0)
            if (dow == Calendar.FRIDAY || dow == Calendar.SATURDAY || dow == Calendar.SUNDAY) {
                weekendExpenseSum += tx.amount.coerceAtLeast(0.0)
            }
            val dateKey = Utils.formatDayMonthYear(millis)
            dateStats.getOrPut(dateKey) { mutableListOf() }.add(tx)
        }

        val peakDowEntry = daySums.maxByOrNull { it.value }
        val peakDayOfWeek = when (peakDowEntry?.key) {
            Calendar.MONDAY -> "Mondays"
            Calendar.TUESDAY -> "Tuesdays"
            Calendar.WEDNESDAY -> "Wednesdays"
            Calendar.THURSDAY -> "Thursdays"
            Calendar.FRIDAY -> "Fridays"
            Calendar.SATURDAY -> "Saturdays"
            Calendar.SUNDAY -> "Sundays"
            else -> "No Spend Days"
        }
        val peakDayAmount = peakDowEntry?.value ?: 0.0

        val busiestDateEntry = dateStats.maxByOrNull { it.value.sumOf { tx -> tx.amount } }
        val busiestDateLabel = busiestDateEntry?.key ?: "—"
        val busiestDateAmount = busiestDateEntry?.value?.sumOf { it.amount } ?: 0.0
        val busiestDateTxCount = busiestDateEntry?.value?.size ?: 0

        val biggestSplurge = periodExpenseTx.maxByOrNull { it.amount }
        val biggestSplurgeTitle = biggestSplurge?.let { normalizePayeeName(it.title) } ?: "None"
        val biggestSplurgeAmount = biggestSplurge?.amount ?: 0.0
        val biggestSplurgeDate = biggestSplurge?.let { Utils.formatStringDateToMonthDayYear(it.date) } ?: "—"

        // Slide 4: Most Frequent Payee / Merchant
        val specificPayeeTx = periodExpenseTx.filterNot { isGenericOrDltPayeeTitle(it.title) }
        val payeeAggregationSource = if (specificPayeeTx.isNotEmpty()) specificPayeeTx else periodExpenseTx
        val byPayee = payeeAggregationSource.groupBy { normalizePayeeName(it.title) }
            .map { (payee, list) ->
                PayeeSpendSummary(
                    payee = payee,
                    count = list.size,
                    totalPaid = list.sumOf { it.amount.coerceAtLeast(0.0) }
                )
            }
            .sortedWith(compareByDescending<PayeeSpendSummary> { it.count }.thenByDescending { it.totalPaid })

        val topPayee = byPayee.firstOrNull()
        val topPayeeName = topPayee?.payee ?: "None"
        val topPayeeCount = topPayee?.count ?: 0
        val topPayeeTotalPaid = topPayee?.totalPaid ?: 0.0

        // Slide 5: Split & Credit/Owe Squad
        val splitGroupKeys = periodSplits.map { it.groupId?.ifBlank { null } ?: it.id }.distinct()
        val splitBillCount = splitGroupKeys.size
        val totalSplitVolume = periodSplits
            .groupBy { it.groupId?.ifBlank { null } ?: it.id }
            .values
            .sumOf { group -> group.firstOrNull()?.totalAmount ?: group.sumOf { it.splitAmount } }

        val totalLent = periodCreditOwes
            .filter { it.type.equals("CREDIT", ignoreCase = true) }
            .sumOf { it.amount.coerceAtLeast(0.0) } +
            periodSplits
                .filter { it.direction == "OWED_TO_CREATOR" }
                .sumOf { it.splitAmount.coerceAtLeast(0.0) }

        val totalBorrowed = periodCreditOwes
            .filter { it.type.equals("OWE", ignoreCase = true) }
            .sumOf { it.amount.coerceAtLeast(0.0) } +
            periodSplits
                .filter { it.direction != "OWED_TO_CREATOR" }
                .sumOf { it.splitAmount.coerceAtLeast(0.0) }

        val totalSettledAmount = periodCreditOwes
            .filter { it.status.equals("SETTLED", ignoreCase = true) }
            .sumOf { it.amount.coerceAtLeast(0.0) } +
            periodSplits
                .filter { it.status.equals("SETTLED", ignoreCase = true) }
                .sumOf { it.splitAmount.coerceAtLeast(0.0) }

        val squadInteractionCount = splitBillCount + periodCreditOwes.size
        val settledCreditOweCount = periodCreditOwes.count { it.status.equals("SETTLED", ignoreCase = true) }
        val splitAndSettledCount = splitBillCount + settledCreditOweCount

        // Slide 6: Money Persona
        val weekendExpenseSharePercent = if (totalExpense > 0.0) (weekendExpenseSum / totalExpense) * 100.0 else 0.0
        val effectiveBudgetTarget = if (periodType == RecapPeriodType.MONTHLY) {
            monthlyBudget
        } else {
            if (monthlyBudget > 0.0) monthlyBudget * 12.0 else 0.0
        }

        val persona = when {
            totalIncome > 0.0 && savingsRatePercent >= 30.0 -> MoneyPersona(
                title = "The Vault Keeper",
                subtitle = "Saved ${savingsRatePercent.toInt()}% of income — building serious financial resilience.",
                badgeTag = "SAVINGS PRO",
                accentColorHex = 0xFF10B981
            )
            effectiveBudgetTarget > 0.0 && totalExpense <= effectiveBudgetTarget -> MoneyPersona(
                title = "The Budget Pro",
                subtitle = "Stayed disciplined inside your target budget limit this period.",
                badgeTag = "BUDGET MASTER",
                accentColorHex = 0xFF2F7E79
            )
            splitAndSettledCount >= 3 -> MoneyPersona(
                title = "The Split Champion",
                subtitle = "Kept $splitAndSettledCount group bills and friend settlements crystal clear.",
                badgeTag = "SQUAD LEADER",
                accentColorHex = 0xFF6366F1
            )
            totalExpense > 0.0 && weekendExpenseSharePercent >= 45.0 -> MoneyPersona(
                title = "The Weekend Spender",
                subtitle = "${weekendExpenseSharePercent.toInt()}% of your spends happened between Friday & Sunday.",
                badgeTag = "WEEKEND VIBE",
                accentColorHex = 0xFFEC4899
            )
            else -> MoneyPersona(
                title = "The Steady Tracker",
                subtitle = "Tracked ${periodCashflow.size} cashflow records with full clarity.",
                badgeTag = "CONSISTENT",
                accentColorHex = 0xFFF59E0B
            )
        }

        return MoneyRecapData(
            periodOption = option,
            periodType = periodType,
            hasTransactions = true,
            transactionCount = periodCashflow.size,
            totalIncome = totalIncome,
            totalExpense = totalExpense,
            netSaved = netSaved,
            savingsRatePercent = savingsRatePercent,
            priorPeriodSpend = priorPeriodSpend,
            spendComparisonPercent = spendComparisonPercent,
            spendComparisonText = spendComparisonText,
            topCategoryName = topCategoryName,
            topCategoryAmount = topCategoryAmount,
            topCategorySharePercent = topCategorySharePercent,
            topCategoryTxCount = topCategoryTxCount,
            topCategoryAvgSpend = topCategoryAvgSpend,
            topCategories = byCategory.take(3),
            peakDayOfWeek = peakDayOfWeek,
            peakDayAmount = peakDayAmount,
            busiestDateLabel = busiestDateLabel,
            busiestDateAmount = busiestDateAmount,
            busiestDateTxCount = busiestDateTxCount,
            biggestSplurgeTitle = biggestSplurgeTitle,
            biggestSplurgeAmount = biggestSplurgeAmount,
            biggestSplurgeDate = biggestSplurgeDate,
            topPayeeName = topPayeeName,
            topPayeeCount = topPayeeCount,
            topPayeeTotalPaid = topPayeeTotalPaid,
            topPayees = byPayee.take(3),
            splitBillCount = splitBillCount,
            totalSplitVolume = totalSplitVolume,
            totalLent = totalLent,
            totalBorrowed = totalBorrowed,
            totalSettledAmount = totalSettledAmount,
            squadInteractionCount = squadInteractionCount,
            persona = persona,
            weekendExpenseSharePercent = weekendExpenseSharePercent,
            splitAndSettledCount = splitAndSettledCount,
            monthlyBudget = monthlyBudget
        )
    }

    fun normalizePayeeName(rawTitle: String): String {
        var cleaned = rawTitle.trim()
        cleaned = cleaned.replace(Regex("(?i)^paid\\s+(?:to|at|via)\\s+"), "")
        cleaned = cleaned.replace(Regex("(?i)^received\\s+(?:from|via)\\s+"), "")
        cleaned = cleaned.replace(Regex("(?i)\\s*\\(my share\\)\\s*$"), "")
        cleaned = cleaned.trim()
        if (com.waleed.vaulta.android.data.notification.TransactionNotificationParser.isDltSenderHeader(cleaned)) {
            cleaned = com.waleed.vaulta.android.data.notification.TransactionNotificationParser
                .extractBankSourceFromDltHeader(cleaned) ?: "Bank Transfer"
        }
        return cleaned.trim().ifBlank { "General Expense" }
    }

    fun isGenericOrDltPayeeTitle(rawTitle: String): Boolean {
        val trimmed = rawTitle.trim()
        if (trimmed.startsWith("Paid via ", ignoreCase = true) ||
            trimmed.equals("Bank Debit", ignoreCase = true) ||
            trimmed.equals("Paid via UPI", ignoreCase = true)
        ) {
            return true
        }
        val stripped = trimmed
            .replace(Regex("(?i)^paid\\s+(?:to|at|via)\\s+"), "")
            .replace(Regex("(?i)^received\\s+(?:from|via)\\s+"), "")
            .replace(Regex("(?i)\\s*\\(my share\\)\\s*$"), "")
            .trim()
        return com.waleed.vaulta.android.data.notification.TransactionNotificationParser.isDltSenderHeader(stripped)
    }

    fun resolveCategory(item: ExpenseEntity): String {
        val raw = item.title.trim()
        val normalized = normalizePayeeName(raw)
        val lower = normalized.lowercase(Locale.US)

        val directMatch = knownCategories.firstOrNull { lower.contains(it.lowercase(Locale.US)) }
        if (directMatch != null) return directMatch

        return when {
            lower.contains("swiggy") || lower.contains("zomato") || lower.contains("cafe") ||
                lower.contains("restaurant") || lower.contains("pizza") || lower.contains("burger") ||
                lower.contains("starbucks") || lower.contains("chai") -> "Food & Dining"
            lower.contains("uber") || lower.contains("ola") || lower.contains("rapido") ||
                lower.contains("metro") || lower.contains("fuel") || lower.contains("petrol") -> "Transport"
            lower.contains("amazon") || lower.contains("flipkart") || lower.contains("myntra") ||
                lower.contains("zepto") || lower.contains("blinkit") || lower.contains("bigbasket") -> "Shopping"
            lower.contains("netflix") || lower.contains("spotify") || lower.contains("prime") ||
                lower.contains("hotstar") || lower.contains("youtube") -> "Subscriptions"
            lower.contains("electricity") || lower.contains("water") || lower.contains("recharge") ||
                lower.contains("jio") || lower.contains("airtel") || lower.contains("wifi") -> "Utilities"
            lower.contains("pharmacy") || lower.contains("apollo") || lower.contains("hospital") ||
                lower.contains("med") -> "Healthcare"
            raw.contains("(My Share)", ignoreCase = true) -> "Shared Split"
            else -> normalized.take(22)
        }
    }

    fun formatPeriodKey(option: RecapPeriodOption): String {
        return if (option.month != null) {
            "${option.year}-${String.format(Locale.US, "%02d", option.month)}"
        } else {
            option.year.toString()
        }
    }

    fun buildRecapEntityId(userIdOrGuest: String, option: RecapPeriodOption): String {
        val type = if (option.month != null) "MONTHLY" else "YEARLY"
        return "${userIdOrGuest}_${type}_${formatPeriodKey(option)}"
    }

    fun parsePeriodOption(periodType: String, periodKey: String): RecapPeriodOption? {
        return try {
            if (periodType.equals("MONTHLY", ignoreCase = true) && periodKey.contains("-")) {
                val parts = periodKey.split("-")
                val year = parts[0].toIntOrNull() ?: return null
                val month = parts[1].toIntOrNull()?.takeIf { it in 1..12 } ?: return null
                val cal = Calendar.getInstance().apply {
                    set(Calendar.YEAR, year)
                    set(Calendar.MONTH, month - 1)
                    set(Calendar.DAY_OF_MONTH, 1)
                }
                val label = SimpleDateFormat("MMM yyyy", Locale.US).format(cal.time)
                RecapPeriodOption(year = year, month = month, label = label)
            } else {
                val year = periodKey.take(4).toIntOrNull() ?: return null
                RecapPeriodOption(year = year, month = null, label = "$year Year in Review")
            }
        } catch (_: Exception) {
            null
        }
    }

    fun hasSameMetrics(a: MoneyRecapEntity, b: MoneyRecapEntity): Boolean {
        return a.id == b.id &&
            a.userId == b.userId &&
            a.periodType == b.periodType &&
            a.periodKey == b.periodKey &&
            abs(a.totalIncome - b.totalIncome) < 0.01 &&
            abs(a.totalExpense - b.totalExpense) < 0.01 &&
            abs(a.netSaved - b.netSaved) < 0.01 &&
            abs(a.savingsRate - b.savingsRate) < 0.01 &&
            a.topCategory == b.topCategory &&
            abs(a.topCategoryAmount - b.topCategoryAmount) < 0.01 &&
            a.topPayee == b.topPayee &&
            a.topPayeeCount == b.topPayeeCount &&
            a.peakDayOfWeek == b.peakDayOfWeek &&
            a.biggestExpenseTitle == b.biggestExpenseTitle &&
            abs(a.biggestExpenseAmount - b.biggestExpenseAmount) < 0.01 &&
            a.splitsCount == b.splitsCount &&
            abs(a.settledAmount - b.settledAmount) < 0.01 &&
            a.personaTitle == b.personaTitle
    }
}

fun MoneyRecapData.toEntity(
    userIdOrGuest: String,
    nowMs: Long = System.currentTimeMillis()
): MoneyRecapEntity {
    val typeStr = if (periodType == RecapPeriodType.MONTHLY) "MONTHLY" else "YEARLY"
    val pKey = MoneyRecapCalculator.formatPeriodKey(periodOption)
    return MoneyRecapEntity(
        id = "${userIdOrGuest}_${typeStr}_$pKey",
        userId = userIdOrGuest,
        periodType = typeStr,
        periodKey = pKey,
        totalIncome = totalIncome,
        totalExpense = totalExpense,
        netSaved = netSaved,
        savingsRate = savingsRatePercent,
        topCategory = topCategoryName,
        topCategoryAmount = topCategoryAmount,
        topPayee = topPayeeName,
        topPayeeCount = topPayeeCount,
        peakDayOfWeek = peakDayOfWeek,
        biggestExpenseTitle = biggestSplurgeTitle,
        biggestExpenseAmount = biggestSplurgeAmount,
        splitsCount = squadInteractionCount,
        settledAmount = totalSettledAmount,
        personaTitle = persona.title,
        updatedAt = nowMs
    )
}

fun MoneyRecapEntity.toMoneyRecapData(monthlyBudget: Double = 0.0): MoneyRecapData {
    val option = MoneyRecapCalculator.parsePeriodOption(periodType, periodKey)
        ?: RecapPeriodOption(2026, null, periodKey)
    val pType = if (periodType.equals("MONTHLY", ignoreCase = true)) RecapPeriodType.MONTHLY else RecapPeriodType.YEARLY
    val accentHex = when (personaTitle) {
        "The Vault Keeper" -> 0xFF10B981
        "The Budget Pro" -> 0xFF2F7E79
        "The Split Champion" -> 0xFF6366F1
        "The Weekend Spender" -> 0xFFEC4899
        else -> 0xFFF59E0B
    }
    return MoneyRecapData(
        periodOption = option,
        periodType = pType,
        hasTransactions = totalIncome > 0.0 || totalExpense > 0.0 || splitsCount > 0,
        transactionCount = topPayeeCount.coerceAtLeast(if (totalExpense > 0 || totalIncome > 0) 1 else 0),
        totalIncome = totalIncome,
        totalExpense = totalExpense,
        netSaved = netSaved,
        savingsRatePercent = savingsRate,
        topCategoryName = topCategory ?: "General",
        topCategoryAmount = topCategoryAmount,
        topCategorySharePercent = if (totalExpense > 0.0) (topCategoryAmount / totalExpense) * 100.0 else 0.0,
        peakDayOfWeek = peakDayOfWeek ?: "—",
        biggestSplurgeTitle = biggestExpenseTitle ?: "—",
        biggestSplurgeAmount = biggestExpenseAmount,
        topPayeeName = topPayee ?: "—",
        topPayeeCount = topPayeeCount,
        splitBillCount = splitsCount,
        totalSettledAmount = settledAmount,
        squadInteractionCount = splitsCount,
        persona = MoneyPersona(
            title = personaTitle,
            subtitle = "Synced Money Recap snapshot for ${option.label}.",
            badgeTag = "SAVED RECAP",
            accentColorHex = accentHex
        ),
        monthlyBudget = monthlyBudget
    )
}
