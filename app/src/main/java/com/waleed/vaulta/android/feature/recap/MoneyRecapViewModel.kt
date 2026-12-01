package com.waleed.vaulta.android.feature.recap

import androidx.lifecycle.viewModelScope
import com.waleed.vaulta.android.base.BaseViewModel
import com.waleed.vaulta.android.base.UiEvent
import com.waleed.vaulta.android.data.model.CreditOweEntity
import com.waleed.vaulta.android.data.model.ExpenseEntity
import com.waleed.vaulta.android.data.model.MoneyRecapEntity
import com.waleed.vaulta.android.data.model.SharedSplitEntity
import com.waleed.vaulta.android.data.repository.BudgetRepository
import com.waleed.vaulta.android.data.repository.ExpenseRepository
import com.waleed.vaulta.android.data.session.UserSessionManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class MoneyRecapUiState(
    val periodType: RecapPeriodType = RecapPeriodType.MONTHLY,
    val monthlyOptions: List<RecapPeriodOption> = emptyList(),
    val yearlyOptions: List<RecapPeriodOption> = emptyList(),
    val selectedOption: RecapPeriodOption = RecapPeriodOption(2026, 12, "Dec 2026"),
    val recapData: MoneyRecapData? = null,
    val hideExactAmounts: Boolean = false,
    val pagerResetNonce: Int = 0
)

@HiltViewModel
class MoneyRecapViewModel @Inject constructor(
    private val expenseRepository: ExpenseRepository,
    private val budgetRepository: BudgetRepository,
    private val sessionManager: UserSessionManager
) : BaseViewModel() {

    private val _periodType = MutableStateFlow(RecapPeriodType.MONTHLY)
    private val _selectedMonthly = MutableStateFlow<RecapPeriodOption?>(null)
    private val _selectedYearly = MutableStateFlow<RecapPeriodOption?>(null)
    private val _hideExactAmounts = MutableStateFlow(false)
    private val _pagerResetNonce = MutableStateFlow(0)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            expenseRepository.syncMoneyRecaps()
        }
    }

    private val dataSources = combine(
        expenseRepository.getAllExpenses(),
        expenseRepository.getAllCreditOwe(),
        expenseRepository.getAllSharedSplits(),
        expenseRepository.getAllMoneyRecaps(),
        budgetRepository.monthlyBudget
    ) { expenses, creditOwes, sharedSplits, savedRecaps, budget ->
        RecapSources(expenses, creditOwes, sharedSplits, savedRecaps, budget)
    }

    private val uiControls = combine(
        _periodType,
        _selectedMonthly,
        _selectedYearly,
        _hideExactAmounts,
        _pagerResetNonce
    ) { periodType, selMonth, selYear, privacy, nonce ->
        ControlsData(periodType, selMonth, selYear, privacy, nonce)
    }

    val uiState: StateFlow<MoneyRecapUiState> = combine(dataSources, uiControls) { data, controls ->
        val (txMonthly, txYearly) = MoneyRecapCalculator.extractPeriodOptions(
            expenses = data.expenses,
            creditOwes = data.creditOwes,
            sharedSplits = data.sharedSplits
        )

        val savedOptions = data.savedRecaps.mapNotNull {
            MoneyRecapCalculator.parsePeriodOption(it.periodType, it.periodKey)
        }
        val monthlyOptions = (txMonthly + savedOptions.filter { it.month != null })
            .distinctBy { "${it.year}_${it.month}" }
            .sortedWith(compareByDescending<RecapPeriodOption> { it.year }.thenByDescending { it.month ?: 0 })

        val yearlyOptions = (txYearly + savedOptions.filter { it.month == null })
            .distinctBy { it.year }
            .sortedByDescending { it.year }

        val effectiveMonth = controls.selectedMonthly
            ?.takeIf { sel -> monthlyOptions.any { it.year == sel.year && it.month == sel.month } }
            ?: monthlyOptions.firstOrNull()
            ?: RecapPeriodOption(2026, 12, "Dec 2026")

        val effectiveYear = controls.selectedYearly
            ?.takeIf { sel -> yearlyOptions.any { it.year == sel.year } }
            ?: yearlyOptions.firstOrNull()
            ?: RecapPeriodOption(2026, null, "2026 Year in Review")

        val activeOption = if (controls.periodType == RecapPeriodType.MONTHLY) effectiveMonth else effectiveYear
        val computed = MoneyRecapCalculator.computeRecap(
            expenses = data.expenses,
            creditOwes = data.creditOwes,
            sharedSplits = data.sharedSplits,
            monthlyBudget = data.budget,
            option = activeOption
        )

        val userKey = sessionManager.getCurrentUserKey()
        val expectedId = MoneyRecapCalculator.buildRecapEntityId(userKey, activeOption)
        val existingSaved = data.savedRecaps.firstOrNull { it.id == expectedId }

        val displayRecap = when {
            computed.hasTransactions -> {
                val freshEntity = computed.toEntity(userIdOrGuest = userKey)
                if (existingSaved == null || !MoneyRecapCalculator.hasSameMetrics(existingSaved, freshEntity)) {
                    viewModelScope.launch(Dispatchers.IO) {
                        expenseRepository.upsertMoneyRecap(freshEntity)
                    }
                }
                computed
            }
            existingSaved != null -> existingSaved.toMoneyRecapData(data.budget)
            else -> computed
        }

        MoneyRecapUiState(
            periodType = controls.periodType,
            monthlyOptions = monthlyOptions,
            yearlyOptions = yearlyOptions,
            selectedOption = activeOption,
            recapData = displayRecap,
            hideExactAmounts = controls.hideExactAmounts,
            pagerResetNonce = controls.pagerResetNonce
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MoneyRecapUiState())

    fun selectPeriodType(type: RecapPeriodType) {
        if (_periodType.value != type) {
            _periodType.value = type
            _pagerResetNonce.value += 1
        }
    }

    fun selectPeriod(option: RecapPeriodOption) {
        if (option.month != null) {
            _periodType.value = RecapPeriodType.MONTHLY
            _selectedMonthly.value = option
        } else {
            _periodType.value = RecapPeriodType.YEARLY
            _selectedYearly.value = option
        }
        _pagerResetNonce.value += 1
    }

    fun togglePrivacyMode(enabled: Boolean) {
        _hideExactAmounts.value = enabled
    }

    override fun onEvent(event: UiEvent) {}

    private data class RecapSources(
        val expenses: List<ExpenseEntity>,
        val creditOwes: List<CreditOweEntity>,
        val sharedSplits: List<SharedSplitEntity>,
        val savedRecaps: List<MoneyRecapEntity>,
        val budget: Double
    )

    private data class ControlsData(
        val periodType: RecapPeriodType,
        val selectedMonthly: RecapPeriodOption?,
        val selectedYearly: RecapPeriodOption?,
        val hideExactAmounts: Boolean,
        val pagerResetNonce: Int
    )
}
