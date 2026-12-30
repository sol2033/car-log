package com.carlog.presentation.screens.cardetail

import com.carlog.util.launchToEnd
import com.carlog.util.keepDraft
import com.carlog.util.restoredDraft
import androidx.lifecycle.SavedStateHandle
import com.carlog.presentation.components.ActionErrors
import kotlinx.coroutines.Job
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.CarValuationRepository
import com.carlog.domain.model.CarValuation
import com.carlog.domain.model.ValuationFormRules
import com.carlog.util.DateUtils
import com.carlog.util.toDecimalOrNull
import com.carlog.util.toMoneyInput
import java.time.LocalDate
import com.carlog.domain.model.Car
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
class CarDetailViewModel @Inject constructor(
    private val carRepository: CarRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    private val valuationRepository: CarValuationRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    /** Сбои действий, у которых нет своей формы */
    val actionErrors = ActionErrors()

    // === Рыночная стоимость (1.5.0) ===

    /** Оценки машины, свежие первыми */
    private val _valuations = MutableStateFlow<List<CarValuation>>(emptyList())
    val valuations: StateFlow<List<CarValuation>> = _valuations.asStateFlow()

    /** Открытая форма оценки; null — закрыта */
    private val _valuationForm = MutableStateFlow(savedStateHandle.restoredDraft<ValuationFormState>())
    val valuationForm: StateFlow<ValuationFormState?> = _valuationForm.asStateFlow()

    init {
        savedStateHandle.keepDraft { _valuationForm.value?.takeIf { !it.isSaving }?.copy(saveError = null) }
    }

    private var valuationsCarId: Long? = null

    private fun observeValuations(carId: Long) {
        if (valuationsCarId == carId) return
        valuationsCarId = carId
        viewModelScope.launch {
            valuationRepository.getValuationsByCarId(carId).collect { _valuations.value = it }
        }
    }

    /**
     * Новая оценка: диапазон и оценка подставляются из последней — чаще всего их лишь
     * слегка поправляют. Дата — сегодня.
     */
    fun openNewValuation() {
        val latest = _valuations.value.firstOrNull()
        _valuationForm.value = ValuationFormState(
            dateMillis = System.currentTimeMillis(),
            marketMin = latest?.marketMin?.toMoneyInput() ?: "",
            marketMax = latest?.marketMax?.toMoneyInput() ?: "",
            ownEstimate = latest?.ownEstimate?.toMoneyInput() ?: ""
        )
    }

    fun editValuation(valuation: CarValuation) {
        _valuationForm.value = ValuationFormState(
            original = valuation,
            dateMillis = valuation.date,
            marketMin = valuation.marketMin?.toMoneyInput() ?: "",
            marketMax = valuation.marketMax?.toMoneyInput() ?: "",
            ownEstimate = valuation.ownEstimate.toMoneyInput(),
            notes = valuation.notes ?: ""
        )
    }

    fun dismissValuationForm() {
        _valuationForm.value = null
    }

    fun updateValuationForm(transform: (ValuationFormState) -> ValuationFormState) {
        _valuationForm.value = _valuationForm.value?.let(transform)
    }

    fun saveValuation(carId: Long) {
        val form = _valuationForm.value ?: return
        if (form.isSaving) return
        val today = LocalDate.now()
        val checked = form.copy(
            dateError = ValuationFormRules.dateError(DateUtils.toLocalDate(form.dateMillis), today),
            marketMinError = ValuationFormRules.marketMinError(form.marketMin, form.marketMax),
            marketMaxError = ValuationFormRules.marketMaxError(form.marketMin, form.marketMax),
            estimateError = ValuationFormRules.estimateError(form.ownEstimate)
        )
        if (checked.hasErrors) {
            _valuationForm.value = checked
            return
        }
        _valuationForm.value = checked.copy(isSaving = true)
        viewModelScope.launchToEnd {
            try {
                val now = System.currentTimeMillis()
                val original = checked.original
                if (original != null) {
                    // copy, а не новая запись: createdAt и id должны уцелеть (правило 1)
                    valuationRepository.updateValuation(
                        original.copy(
                            date = checked.dateMillis,
                            marketMin = checked.marketMin.toDecimalOrNull(),
                            marketMax = checked.marketMax.toDecimalOrNull(),
                            ownEstimate = checked.ownEstimate.toDecimalOrNull()!!,
                            notes = checked.notes.ifBlank { null },
                            updatedAt = now
                        )
                    )
                } else {
                    valuationRepository.insertValuation(
                        CarValuation(
                            carId = carId,
                            date = checked.dateMillis,
                            marketMin = checked.marketMin.toDecimalOrNull(),
                            marketMax = checked.marketMax.toDecimalOrNull(),
                            ownEstimate = checked.ownEstimate.toDecimalOrNull()!!,
                            notes = checked.notes.ifBlank { null },
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                }
                dataChangeNotifier.notifyDataChanged()
                _valuationForm.value = null
            } catch (e: Exception) {
                _valuationForm.value = checked.copy(isSaving = false, saveError = e.toUiText(R.string.error_save_failed))
            }
        }
    }

    fun deleteValuation(valuation: CarValuation) {
        actionErrors.launch(viewModelScope, R.string.error_deleting) {
            valuationRepository.deleteValuation(valuation)
            dataChangeNotifier.notifyDataChanged()
        }
    }

    private val _uiState = MutableStateFlow<CarDetailUiState>(CarDetailUiState.Loading)
    val uiState: StateFlow<CarDetailUiState> = _uiState.asStateFlow()

    private val _showDeleteDialog = MutableStateFlow(false)
    val showDeleteDialog: StateFlow<Boolean> = _showDeleteDialog.asStateFlow()
    
    private val _showUpdateMileageDialog = MutableStateFlow(false)
    val showUpdateMileageDialog: StateFlow<Boolean> = _showUpdateMileageDialog.asStateFlow()
    
    private val _showMileageInputDialog = MutableStateFlow(false)
    val showMileageInputDialog: StateFlow<Boolean> = _showMileageInputDialog.asStateFlow()

    // Введённый пробег меньше текущего: ждём подтверждения пользователя (null — подтверждение не нужно)
    private val _lowerMileageConfirmation = MutableStateFlow<LowerMileageConfirmation?>(null)
    val lowerMileageConfirmation: StateFlow<LowerMileageConfirmation?> =
        _lowerMileageConfirmation.asStateFlow()

    private var carSubscription: Job? = null

    /** Экран зовёт это при каждом возврате; ViewModel у карточки своя, второй подписки не нужно */
    fun loadCar(carId: Long) {
        if (valuationsCarId == carId && carSubscription?.isActive == true) return
        carSubscription?.cancel()
        observeValuations(carId)
        carSubscription = viewModelScope.launch {
            try {
                carRepository.getCarById(carId).collect { car ->
                    if (car != null) {
                        _uiState.value = CarDetailUiState.Success(car)
                    } else {
                        _uiState.value = CarDetailUiState.Error(UiText(R.string.error_car_not_found))
                    }
                }
            } catch (e: Exception) {
                _uiState.value = CarDetailUiState.Error(e.toUiText(R.string.error_loading))
            }
        }
    }

    fun showDeleteConfirmation() {
        _showDeleteDialog.value = true
    }

    fun dismissDeleteDialog() {
        _showDeleteDialog.value = false
    }
    
    fun showUpdateMileageDialog() {
        _showUpdateMileageDialog.value = true
    }
    
    fun dismissUpdateMileageDialog() {
        _showUpdateMileageDialog.value = false
    }
    
    fun showMileageInputDialog() {
        _showMileageInputDialog.value = true
    }
    
    fun dismissMileageInputDialog() {
        _showMileageInputDialog.value = false
        _lowerMileageConfirmation.value = null
    }

    /**
     * Сохранение пробега из диалога ручного обновления.
     * Пробег больше или равный текущему сохраняется сразу; меньший — только после подтверждения
     * (диалог-предупреждение, см. [confirmLowerMileage]).
     */
    fun submitMileage(car: Car, newMileage: Int) {
        if (newMileage >= car.currentMileage) {
            updateMileage(car.id, newMileage)
            dismissMileageInputDialog()
            return
        }

        actionErrors.launch(viewModelScope, R.string.error_mileage_update) {
            _lowerMileageConfirmation.value = LowerMileageConfirmation(
                carId = car.id,
                newMileage = newMileage,
                currentMileage = car.currentMileage,
                maxRecordedMileage = carRepository.getMaxRecordedMileage(car.id),
                affectedRecordsCount = carRepository.getRecordsCountAboveMileage(car.id, newMileage)
            )
        }
    }

    fun dismissLowerMileageConfirmation() {
        _lowerMileageConfirmation.value = null
    }

    // Пользователь подтвердил уменьшение: пробег записей прижимается к новому значению
    fun confirmLowerMileage() {
        val confirmation = _lowerMileageConfirmation.value ?: return
        actionErrors.launch(viewModelScope, R.string.error_mileage_update) {
            carRepository.lowerMileageWithRecords(confirmation.carId, confirmation.newMileage)
            // Уведомляем об изменении данных для авто-бэкапа
            dataChangeNotifier.notifyDataChanged()
            _lowerMileageConfirmation.value = null
            _showMileageInputDialog.value = false
        }
    }

    // Удаление уже идёт: второе нажатие удаляло бы и возвращалось назад ещё раз
    private var isDeleting = false

    fun deleteCar(car: Car, onDeleted: () -> Unit) {
        if (isDeleting) return
        isDeleting = true
        _showDeleteDialog.value = false
        actionErrors.launch(viewModelScope, R.string.error_deleting) {
            try {
                carRepository.deleteCar(car)
                // Уведомляем об изменении данных для авто-бэкапа
                dataChangeNotifier.notifyDataChanged()
                onDeleted()
            } catch (e: Exception) {
                isDeleting = false
                throw e
            }
        }
    }

    fun updateMileage(carId: Long, newMileage: Int) {
        actionErrors.launch(viewModelScope, R.string.error_mileage_update) {
            carRepository.updateMileage(carId, newMileage)
            // Уведомляем об изменении данных для авто-бэкапа
            dataChangeNotifier.notifyDataChanged()
        }
    }
}

/**
 * Данные для предупреждения об уменьшении пробега.
 * @property affectedRecordsCount сколько записей машины имеют пробег больше нового значения —
 * их пробег будет уменьшен до него.
 */
data class LowerMileageConfirmation(
    val carId: Long,
    val newMileage: Int,
    val currentMileage: Int,
    val maxRecordedMileage: Int,
    val affectedRecordsCount: Int
)

sealed class CarDetailUiState {
    object Loading : CarDetailUiState()
    data class Success(val car: Car) : CarDetailUiState()
    data class Error(val message: UiText) : CarDetailUiState()
}

/** Форма оценки рыночной стоимости (1.5.0) */
data class ValuationFormState(
    /** Редактируемая оценка; null — новая */
    val original: CarValuation? = null,
    val dateMillis: Long = System.currentTimeMillis(),
    val marketMin: String = "",
    val marketMax: String = "",
    val ownEstimate: String = "",
    val notes: String = "",
    val dateError: UiText? = null,
    val marketMinError: UiText? = null,
    val marketMaxError: UiText? = null,
    val estimateError: UiText? = null,
    val saveError: UiText? = null,
    val isSaving: Boolean = false
) : java.io.Serializable {
    val hasErrors: Boolean
        get() = dateError != null || marketMinError != null || marketMaxError != null || estimateError != null
}
