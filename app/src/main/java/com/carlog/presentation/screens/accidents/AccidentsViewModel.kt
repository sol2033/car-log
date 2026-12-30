package com.carlog.presentation.screens.accidents

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.AccidentRepository
import com.carlog.data.repository.CarRepository
import com.carlog.domain.model.Accident
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.carlog.R
import com.carlog.presentation.components.ActionErrors
import com.carlog.util.UiText
import com.carlog.util.toUiText

data class AccidentsUiState(
    val accidents: List<Accident> = emptyList(),
    val isLoading: Boolean = true,
    val error: UiText? = null
)

@HiltViewModel
class AccidentsViewModel @Inject constructor(
    private val accidentRepository: AccidentRepository,
    private val carRepository: CarRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    savedStateHandle: SavedStateHandle
) : ViewModel() {
    
    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L
    
    /** Сбой удаления показывается сообщением, список остаётся на месте */
    val actionErrors = ActionErrors()

    private val _uiState = MutableStateFlow(AccidentsUiState())
    val uiState: StateFlow<AccidentsUiState> = _uiState.asStateFlow()
    
    init {
        loadAccidents()
    }
    
    private fun loadAccidents() {
        viewModelScope.launch {
            try {
                accidentRepository.getAccidentsByCarId(carId).collect { accidents ->
                    _uiState.value = AccidentsUiState(
                        accidents = accidents,
                        isLoading = false
                    )
                }
            } catch (e: Exception) {
                _uiState.value = AccidentsUiState(
                    isLoading = false,
                    error = e.toUiText(R.string.error_loading)
                )
            }
        }
    }
    
    /** Какие запчасти можно удалить вместе с ДТП */
    suspend fun deletePlan(accident: Accident) = accidentRepository.deletePlan(accident)

    fun deleteAccident(accident: Accident, deleteParts: Boolean = false) {
        actionErrors.launch(viewModelScope, R.string.error_deleting) {
            val removedMileage = accidentRepository.deleteAccident(accident, deleteParts)
            // Обновляем пробег автомобиля до максимального
            carRepository.updateCarMileageAfterDelete(accident.carId, removedMileage)
            // Уведомляем об изменении данных для авто-бэкапа
            dataChangeNotifier.notifyDataChanged()
        }
    }
}
