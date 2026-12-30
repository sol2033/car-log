package com.carlog.presentation.screens.accidents

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.presentation.components.ActionErrors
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
import com.carlog.util.UiText
import com.carlog.util.toUiText

@HiltViewModel
class AccidentDetailViewModel @Inject constructor(
    private val accidentRepository: AccidentRepository,
    private val carRepository: CarRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    /** Сбой действия показывается сообщением, карточка остаётся на месте */
    val actionErrors = ActionErrors()

    private val _state = MutableStateFlow<AccidentDetailState>(AccidentDetailState.Loading)
    val state: StateFlow<AccidentDetailState> = _state.asStateFlow()

    private val _showDeleteDialog = MutableStateFlow(false)
    val showDeleteDialog: StateFlow<Boolean> = _showDeleteDialog.asStateFlow()

    private val accidentId: Long = checkNotNull(savedStateHandle.get<Long>("accidentId"))

    init {
        loadAccident()
    }

    private fun loadAccident() {
        viewModelScope.launch {
            try {
                _state.value = AccidentDetailState.Loading
                accidentRepository.getAccidentById(accidentId).collect { accident ->
                    if (accident != null) {
                        _state.value = AccidentDetailState.Success(accident)
                    } else {
                        _state.value = AccidentDetailState.Error(UiText(R.string.error_accident_not_found))
                    }
                }
            } catch (e: Exception) {
                _state.value = AccidentDetailState.Error(e.toUiText(R.string.error_loading))
            }
        }
    }

    fun showDeleteDialog() {
        _showDeleteDialog.value = true
    }

    fun dismissDeleteDialog() {
        _showDeleteDialog.value = false
    }

    /** Какие запчасти можно удалить вместе с ДТП */
    suspend fun deletePlan(accident: Accident) = accidentRepository.deletePlan(accident)

    // Удаление уже идёт: второе нажатие удаляло бы и возвращалось назад ещё раз
    private var isDeleting = false

    fun deleteAccident(deleteParts: Boolean = false, onDeleted: () -> Unit) {
        val accident = (_state.value as? AccidentDetailState.Success)?.accident ?: return
        if (isDeleting) return
        isDeleting = true
        actionErrors.launch(viewModelScope, R.string.error_deleting) {
            try {
                val removedMileage = accidentRepository.deleteAccident(accident, deleteParts)
                carRepository.updateCarMileageAfterDelete(accident.carId, removedMileage)
                // Уведомляем об изменении данных для авто-бэкапа
                dataChangeNotifier.notifyDataChanged()
                onDeleted()
            } catch (e: Exception) {
                isDeleting = false
                throw e
            }
        }
    }
}

sealed class AccidentDetailState {
    object Loading : AccidentDetailState()
    data class Success(val accident: Accident) : AccidentDetailState()
    data class Error(val message: UiText) : AccidentDetailState()
}
