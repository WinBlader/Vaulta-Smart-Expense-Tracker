package com.waleed.vaulta.android.feature.recap

import androidx.lifecycle.viewModelScope
import com.waleed.vaulta.android.base.BaseViewModel
import com.waleed.vaulta.android.base.UiEvent
import com.waleed.vaulta.android.data.repository.BudgetRepository
import com.waleed.vaulta.android.data.repository.ExpenseRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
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
    private val budgetRepository: BudgetRepository
) : BaseViewModel() {

    private val _periodType = MutableStateFlow(RecapPeriodType.MONTHLY)
    private val _selectedMonthly = MutableStateFlow<RecapPeriodOption?>(null)
    private val _selectedYearly = MutableStateFlow<RecapPeriodOption?>(null)
    private val _hideExactAmounts = MutableStateFlow(false)
    private val _pagerResetNonce = MutableStateFlow(0)

    private val dataSources = combine(
        expenseRepository.getAllExpenses(),
        expenseRepository.getAllCreditOwe(),
        expenseRepository.getAllSharedSplits(),
        budgetRepository.monthlyBudget
    ) { expenses, creditOwes, sharedSplits, budget ->
        QuadData(expenses, creditOwes, sharedSplits, budget)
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
        val (monthlyOptions, yearlyOptions) = MoneyRecapCalculator.extractPeriodOptions(
            expenses = data.expenses,
            creditOwes = data.creditOwes,
            sharedSplits = data.sharedSplits
        )

        val effectiveMonth = controls.selectedMonthly
            ?.takeIf { sel -> monthlyOptions.any { it.year == sel.year && it.month == sel.month } }
            ?: monthlyOptions.firstOrNull()
            ?: RecapPeriodOption(2026, 12, "Dec 2026")

        val effectiveYear = controls.selectedYearly
            ?.takeIf { sel -> yearlyOptions.any { it.year == sel.year } }
            ?: yearlyOptions.firstOrNull()
            ?: RecapPeriodOption(2026, null, "2026 Year in Review")

        val activeOption = if (controls.periodType == RecapPeriodType.MONTHLY) effectiveMonth else effectiveYear
        val recap = MoneyRecapCalculator.computeRecap(
            expenses = data.expenses,
            creditOwes = data.creditOwes,
            sharedSplits = data.sharedSplits,
            monthlyBudget = data.budget,
            option = activeOption
        )

        MoneyRecapUiState(
            periodType = controls.periodType,
            monthlyOptions = monthlyOptions,
            yearlyOptions = yearlyOptions,
            selectedOption = activeOption,
            recapData = recap,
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

    private data class QuadData(
        val expenses: List<com.waleed.vaulta.android.data.model.ExpenseEntity>,
        val creditOwes: List<com.waleed.vaulta.android.data.model.CreditOweEntity>,
        val sharedSplits: List<com.waleed.vaulta.android.data.model.SharedSplitEntity>,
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
