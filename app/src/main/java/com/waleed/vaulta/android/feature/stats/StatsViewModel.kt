package com.waleed.vaulta.android.feature.stats

import androidx.lifecycle.viewModelScope
import com.waleed.vaulta.android.base.BaseViewModel
import com.waleed.vaulta.android.base.UiEvent
import com.waleed.vaulta.android.data.model.ExpenseEntity
import com.waleed.vaulta.android.data.model.ExpenseSummary
import com.waleed.vaulta.android.data.repository.ExpenseRepository
import com.waleed.vaulta.android.utils.Utils
import com.github.mikephil.charting.data.Entry
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

data class ChartData(
    val entries: List<Entry> = emptyList(),
    val secondaryEntries: List<Entry> = emptyList(), // For Credit/Owe dual chart (You Owe vs Owed to You)
    val labels: List<String> = emptyList(),
    val totalAmount: Double = 0.0,
    val secondaryTotalAmount: Double = 0.0
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class StatsViewModel @Inject constructor(
    private val expenseRepository: ExpenseRepository,
    private val sessionManager: com.waleed.vaulta.android.data.session.UserSessionManager
) : BaseViewModel() {

    val currentUser = sessionManager.currentUser

    val sharedSplits: StateFlow<List<com.waleed.vaulta.android.data.model.SharedSplitEntity>> =
        expenseRepository.getAllSharedSplits().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _selectedType = MutableStateFlow("Expense")
    val selectedType: StateFlow<String> = _selectedType.asStateFlow()

    val entries = _selectedType.flatMapLatest { type ->
        if (type == "Credit") {
            expenseRepository.getCreditOweExpenseByDate()
        } else {
            expenseRepository.getAllExpenseByDate(type)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val topEntries: StateFlow<List<ExpenseEntity>> = _selectedType.flatMapLatest { type ->
        when (type) {
            "Income" -> expenseRepository.getTopIncomes()
            "Credit" -> expenseRepository.getTopCreditOwe()
            else -> expenseRepository.getTopExpenses()
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun onTypeSelected(type: String) {
        _selectedType.value = type
    }

    fun getChartData(rawSummaries: List<ExpenseSummary>): ChartData {
        if (rawSummaries.isEmpty()) return ChartData()

        val type = _selectedType.value
        if (type == "Credit") {
            // Segregate by type: "You Owe" vs "Owed to You"
            val oweSummaries = rawSummaries.filter { it.type.equals("You Owe", ignoreCase = true) }
            val owedSummaries = rawSummaries.filter { it.type.equals("Owed to You", ignoreCase = true) }

            // Collect all unique dates sorted
            val allDates = rawSummaries.map { it.date }.distinct().sortedBy { Utils.getMillisFromDate(it) }
            val labels = mutableListOf<String>()
            val oweEntries = mutableListOf<Entry>()
            val owedEntries = mutableListOf<Entry>()
            var totalOwe = 0.0
            var totalOwed = 0.0

            allDates.forEachIndexed { index, dateStr ->
                val millis = Utils.getMillisFromDate(dateStr)
                labels.add(Utils.formatDayMonth(millis))

                val oweAmount = oweSummaries.filter { it.date == dateStr }.sumOf { if (it.total_amount.isNaN()) 0.0 else it.total_amount.coerceAtLeast(0.0) }
                val owedAmount = owedSummaries.filter { it.date == dateStr }.sumOf { if (it.total_amount.isNaN()) 0.0 else it.total_amount.coerceAtLeast(0.0) }

                oweEntries.add(Entry(index.toFloat(), oweAmount.toFloat()))
                owedEntries.add(Entry(index.toFloat(), owedAmount.toFloat()))

                totalOwe += oweAmount
                totalOwed += owedAmount
            }

            return ChartData(
                entries = oweEntries,
                secondaryEntries = owedEntries,
                labels = labels,
                totalAmount = if (totalOwe.isNaN()) 0.0 else totalOwe.coerceAtLeast(0.0),
                secondaryTotalAmount = if (totalOwed.isNaN()) 0.0 else totalOwed.coerceAtLeast(0.0)
            )
        }

        // Sort chronologically by timestamp
        val sorted = rawSummaries.sortedBy { Utils.getMillisFromDate(it.date) }
        val entries = mutableListOf<Entry>()
        val labels = mutableListOf<String>()
        var total = 0.0

        sorted.forEachIndexed { index, summary ->
            val amt = if (summary.total_amount.isNaN()) 0.0 else summary.total_amount.coerceAtLeast(0.0)
            entries.add(Entry(index.toFloat(), amt.toFloat()))
            val millis = Utils.getMillisFromDate(summary.date)
            labels.add(Utils.formatDayMonth(millis))
            total += amt
        }

        return ChartData(
            entries = entries,
            labels = labels,
            totalAmount = if (total.isNaN()) 0.0 else total.coerceAtLeast(0.0)
        )
    }

    private val operationMutex = Mutex()
    private val inFlightKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private fun launchGuarded(
        key: String,
        block: suspend () -> Unit
    ) {
        if (!inFlightKeys.add(key)) return
        viewModelScope.launch {
            try {
                operationMutex.withLock {
                    block()
                }
            } finally {
                inFlightKeys.remove(key)
            }
        }
    }

    fun deleteItem(item: ExpenseEntity) {
        val key = when {
            item.uuid.startsWith("co_") -> "delete_co_${item.uuid.removePrefix("co_")}"
            item.uuid.startsWith("sp_") -> "delete_sp_${item.uuid.removePrefix("sp_")}"
            else -> "delete_exp_${item.uuid}_${item.id}"
        }
        launchGuarded(key) {
            if (item.uuid.startsWith("co_")) {
                val realId = item.uuid.removePrefix("co_")
                expenseRepository.deleteCreditOwe(realId)
            } else if (item.uuid.startsWith("sp_")) {
                val realId = item.uuid.removePrefix("sp_")
                expenseRepository.deleteSharedSplit(realId)
            } else {
                expenseRepository.deleteExpense(item)
            }
        }
    }

    suspend fun getCreditOweById(id: String): com.waleed.vaulta.android.data.model.CreditOweEntity? {
        return expenseRepository.getCreditOweById(id)
    }

    suspend fun lookupVaultaContact(query: String): com.waleed.vaulta.android.data.model.ContactLookupResult {
        return expenseRepository.lookupVaultaContact(query)
    }

    suspend fun searchVaultaUsers(query: String): List<com.waleed.vaulta.android.data.model.VaultaUserSearchResult> {
        return expenseRepository.searchVaultaUsers(query)
    }

    fun updateCreditOwe(entry: com.waleed.vaulta.android.data.model.CreditOweEntity) {
        launchGuarded("update_co_${entry.id}") {
            expenseRepository.updateCreditOwe(entry)
        }
    }

    fun updateSharedSplit(split: com.waleed.vaulta.android.data.model.SharedSplitEntity) {
        launchGuarded("update_sp_${split.id}") {
            expenseRepository.updateSharedSplit(split)
        }
    }

    fun syncData() {
        expenseRepository.startRealtimeLedgerSync()
        viewModelScope.launch {
            expenseRepository.syncLedgerDelta()
        }
    }

    fun settleCreditOwe(id: String) {
        launchGuarded("settle_co_$id") {
            expenseRepository.settleCreditOwe(id)
        }
    }

    fun settleSharedSplit(id: String) {
        launchGuarded("settle_sp_$id") {
            expenseRepository.settleSharedSplit(id)
        }
    }

    fun settleAllInSplitGroup(groupId: String) {
        launchGuarded("settle_sp_group_$groupId") {
            val allSplits = sharedSplits.value
            val groupSplits = allSplits.filter { (it.groupId == groupId) && it.status.equals("PENDING", ignoreCase = true) }
            for (split in groupSplits) {
                expenseRepository.settleSharedSplit(split.id)
            }
        }
    }

    fun settleSplitCustom(splitsToSettle: List<com.waleed.vaulta.android.data.model.SharedSplitEntity>, customAmounts: Map<String, Double>) {
        launchGuarded("settle_sp_custom") {
            for (split in splitsToSettle) {
                val customAmt = customAmounts[split.id]
                if (customAmt != null && customAmt < split.splitAmount && customAmt > 0) {
                    val remaining = split.splitAmount - customAmt
                    expenseRepository.updateSharedSplit(split.copy(splitAmount = remaining))
                } else {
                    expenseRepository.settleSharedSplit(split.id)
                }
            }
        }
    }

    fun updateExpense(expense: ExpenseEntity) {
        launchGuarded("update_exp_${expense.uuid}_${expense.id}") {
            expenseRepository.updateExpense(expense)
        }
    }

    override fun onEvent(event: UiEvent) {
    }
}
