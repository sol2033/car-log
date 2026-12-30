package com.carlog.presentation.screens.consumables

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.repository.ConsumableRepository
import com.carlog.domain.model.ConsumableCategories
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import javax.inject.Inject

data class ConsumablesHistoryState(
    val categories: List<String> = emptyList(),
    val isLoading: Boolean = true
)

@HiltViewModel
class ConsumablesHistoryViewModel @Inject constructor(
    private val consumableRepository: ConsumableRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {
    
    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L
    
    private val _state = MutableStateFlow(ConsumablesHistoryState())
    val state: StateFlow<ConsumablesHistoryState> = _state.asStateFlow()
    
    init {
        loadCategories()
    }
    
    private fun loadCategories() {
        consumableRepository.getConsumablesByCarId(carId)
            .map { consumables ->
                // Категории всех расходников, а не только активных: последний в категории
                // сняли — её старые записи иначе было не открыть.
                // Разовые позиции «Другое» историей замен не обладают — пропускаем
                val categories = consumables
                    .map { it.category }
                    .filter { it != ConsumableCategories.OTHER }
                    .distinct()
                    .sorted()
                ConsumablesHistoryState(
                    categories = categories,
                    isLoading = false
                )
            }
            .catch { _ ->
                _state.value = ConsumablesHistoryState(
                    categories = emptyList(),
                    isLoading = false
                )
            }
            .onEach { state ->
                _state.value = state
            }
            .launchIn(viewModelScope)
    }
}
