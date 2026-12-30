package com.carlog.presentation.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.CarRepository
import com.carlog.domain.model.Car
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

data class CarListState(
    val cars: List<Car> = emptyList(),
    val isLoading: Boolean = true,
    val error: UiText? = null
)

@HiltViewModel
class CarListViewModel @Inject constructor(
    private val carRepository: CarRepository,
    private val dataChangeNotifier: DataChangeNotifier
) : ViewModel() {
    
    /** Сбой удаления показывается сообщением, список остаётся на месте */
    val actionErrors = ActionErrors()

    private val _state = MutableStateFlow(CarListState())
    val state: StateFlow<CarListState> = _state.asStateFlow()
    
    init {
        loadCars()
    }
    
    private fun loadCars() {
        viewModelScope.launch {
            try {
                carRepository.getAllCars().collect { cars ->
                    _state.value = CarListState(
                        cars = cars,
                        isLoading = false,
                        error = null
                    )
                }
            } catch (e: Exception) {
                _state.value = CarListState(
                    cars = emptyList(),
                    isLoading = false,
                    error = e.toUiText(R.string.error_loading)
                )
            }
        }
    }
    
    fun deleteCar(car: Car) {
        actionErrors.launch(viewModelScope, R.string.error_deleting) {
            carRepository.deleteCar(car)
            // Уведомляем о изменении данных
            dataChangeNotifier.notifyDataChanged()
        }
    }
}
