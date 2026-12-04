package com.waleed.vaulta.android.feature.add_expense

import androidx.lifecycle.viewModelScope
import com.waleed.vaulta.android.base.AddExpenseNavigationEvent
import com.waleed.vaulta.android.base.BaseViewModel
import com.waleed.vaulta.android.base.NavigationEvent
import com.waleed.vaulta.android.base.UiEvent
import com.waleed.vaulta.android.data.model.ExpenseEntity
import com.waleed.vaulta.android.data.repository.ExpenseRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

@HiltViewModel
class AddExpenseViewModel @Inject constructor(
    private val expenseRepository: ExpenseRepository
) : BaseViewModel() {

    private val isSubmittingFlag = AtomicBoolean(false)
    private val submitMutex = Mutex()

    private val _isSubmittingState = MutableStateFlow(false)
    val isSubmittingState: StateFlow<Boolean> = _isSubmittingState.asStateFlow()

    private val _submitFailureNonce = MutableStateFlow(0)
    val submitFailureNonce: StateFlow<Int> = _submitFailureNonce.asStateFlow()

    suspend fun addExpense(expenseEntity: ExpenseEntity): Boolean {
        return expenseRepository.insertExpense(expenseEntity)
    }

    override fun onEvent(event: UiEvent) {
        when (event) {
            is AddExpenseUiEvent.OnAddExpenseClicked -> {
                if (!isSubmittingFlag.compareAndSet(false, true)) return
                _isSubmittingState.value = true
                viewModelScope.launch {
                    try {
                        val result = submitMutex.withLock {
                            withContext(Dispatchers.IO) {
                                addExpense(event.expenseEntity)
                            }
                        }
                        if (result) {
                            _navigationEvent.emit(NavigationEvent.NavigateBack)
                        } else {
                            isSubmittingFlag.set(false)
                            _isSubmittingState.value = false
                            _submitFailureNonce.value += 1
                        }
                    } catch (_: Exception) {
                        isSubmittingFlag.set(false)
                        _isSubmittingState.value = false
                        _submitFailureNonce.value += 1
                    }
                }
            }

            is AddExpenseUiEvent.OnBackPressed -> {
                viewModelScope.launch {
                    _navigationEvent.emit(NavigationEvent.NavigateBack)
                }
            }

            is AddExpenseUiEvent.OnMenuClicked -> {
                viewModelScope.launch {
                    _navigationEvent.emit(AddExpenseNavigationEvent.MenuOpenedClicked)
                }
            }
        }
    }
}

sealed class AddExpenseUiEvent : UiEvent() {
    data class OnAddExpenseClicked(val expenseEntity: ExpenseEntity) : AddExpenseUiEvent()
    data object OnBackPressed : AddExpenseUiEvent()
    data object OnMenuClicked : AddExpenseUiEvent()
}
