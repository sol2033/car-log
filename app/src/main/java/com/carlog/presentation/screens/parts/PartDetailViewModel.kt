package com.carlog.presentation.screens.parts

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.PartRepository
import com.carlog.domain.model.Part
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.carlog.R
import com.carlog.presentation.components.ActionErrors
import com.carlog.util.UiText
import com.carlog.util.toUiText

sealed class PartDetailUiState {
    object Loading : PartDetailUiState()
    data class Success(val part: Part) : PartDetailUiState()
    data class Error(val message: UiText) : PartDetailUiState()
}

@HiltViewModel
class PartDetailViewModel @Inject constructor(
    private val partRepository: PartRepository,
    private val carRepository: CarRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    savedStateHandle: SavedStateHandle
) : ViewModel() {
    
    // Открытые окна переживают выгрузку процесса: дата и пробег поломки уже введены и сохранены
    // экраном, а без окна «Добавить новую?» отметка о поломке молча терялась
    private val dialogs = savedStateHandle

    /** Сбой действия показывается сообщением, карточка остаётся на месте */
    val actionErrors = ActionErrors()

    private val _uiState = MutableStateFlow<PartDetailUiState>(PartDetailUiState.Loading)
    val uiState: StateFlow<PartDetailUiState> = _uiState.asStateFlow()
    
    val showDeleteDialog: StateFlow<Boolean> = dialogs.getStateFlow("showDeleteDialog", false)
    
    val showMarkBrokenDialog: StateFlow<Boolean> = dialogs.getStateFlow("showMarkBrokenDialog", false)
    
    val showReplacePartDialog: StateFlow<Boolean> = dialogs.getStateFlow("showReplacePartDialog", false)
    
    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L

    /** Текущий пробег машины — предзаполняет поле пробега поломки */
    private val _currentCarMileage = MutableStateFlow(0)
    val currentCarMileage: StateFlow<Int> = _currentCarMileage.asStateFlow()

    init {
        val partId = savedStateHandle.get<Long>("partId") ?: 0L
        loadPart(partId)
        viewModelScope.launch {
            // Подпиской: пробег мог вырасти, пока карточка открыта (правка, другая запись)
            carRepository.getCarById(carId).collect { _currentCarMileage.value = it?.currentMileage ?: 0 }
        }
    }
    
    private fun loadPart(partId: Long) {
        viewModelScope.launch {
            try {
                partRepository.getPartById(partId).collect { part ->
                    _uiState.value = if (part != null) {
                        PartDetailUiState.Success(part)
                    } else {
                        PartDetailUiState.Error(UiText(R.string.error_part_not_found))
                    }
                }
            } catch (e: Exception) {
                _uiState.value = PartDetailUiState.Error(e.toUiText(R.string.error_loading))
            }
        }
    }
    
    fun showDeleteConfirmation() {
        dialogs["showDeleteDialog"] = true
    }
    
    fun dismissDeleteDialog() {
        dialogs["showDeleteDialog"] = false
    }
    
    // Удаление уже идёт: второе нажатие удаляло бы и возвращалось назад ещё раз
    private var isDeleting = false

    fun deletePart(part: Part, onDeleted: () -> Unit) {
        if (isDeleting) return
        isDeleting = true
        dismissDeleteDialog()
        actionErrors.launch(viewModelScope, R.string.error_deleting) {
            try {
                partRepository.deletePart(part)
                // Обновляем пробег автомобиля до максимального
                carRepository.updateCarMileageAfterDelete(
                    part.carId, maxOf(part.installMileage, part.breakdownMileage ?: 0)
                )
                // Уведомляем о изменении данных
                dataChangeNotifier.notifyDataChanged()
                onDeleted()
            } catch (e: Exception) {
                isDeleting = false
                throw e
            }
        }
    }
    
    fun showMarkBrokenDialog() {
        dialogs["showMarkBrokenDialog"] = true
    }
    
    fun dismissMarkBrokenDialog() {
        dialogs["showMarkBrokenDialog"] = false
    }
    
    fun showReplacePartDialog() {
        dialogs["showReplacePartDialog"] = true
    }
    
    fun dismissReplacePartDialog() {
        dialogs["showReplacePartDialog"] = false
    }
    
    /**
     * Отметить запчасть сломанной. Дата и пробег поломки приходят из диалога —
     * раньше здесь молча подставлялись «сейчас» и текущий пробег машины, хотя в списке
     * запчастей их спрашивают у пользователя.
     *
     * @param onMarked всё записано, вместе с пробегом машины: форма новой запчасти берёт его оттуда
     */
    fun markPartAsBroken(part: Part, breakdownDate: Long, breakdownMileage: Int, brokenCount: Int = part.quantity, onMarked: () -> Unit = {}) {
        actionErrors.launch(viewModelScope, R.string.error_updating) {
            // Сломалась часть штук — позиция делится, см. PartRepository.markBroken
            partRepository.markBroken(part, brokenCount, breakdownDate, breakdownMileage)
            // Пробег поломки — такая же запись о пробеге машины, как и установка
            carRepository.updateCarMileageIfNeeded(part.carId, breakdownMileage)
            // Уведомляем о изменении данных
            dataChangeNotifier.notifyDataChanged()
            dialogs["showMarkBrokenDialog"] = false
            onMarked()
        }
    }

    /**
     * Показывать запчасть в модуле «Запчасти» или нет.
     *
     * Раньше галочка была только в окне позиции внутри обслуживания, а скрытая запись
     * пропадала из модуля целиком — вернуть её можно было, лишь вспомнив, из какого события
     * она заведена. Здесь же переключается и у отдельной запчасти, у которой этой галочки
     * не было вовсе.
     */
    fun toggleVisibility(part: Part) {
        actionErrors.launch(viewModelScope, R.string.error_updating) {
            partRepository.updatePart(
                part.copy(
                    showInPartsList = !part.showInPartsList,
                    updatedAt = System.currentTimeMillis()
                )
            )
            dataChangeNotifier.notifyDataChanged()
        }
    }
}
