package com.carlog.presentation.screens.consumables

import com.carlog.domain.model.ConsumableFormRules
import com.carlog.presentation.components.ActionErrors
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.ConsumablePreferences
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ConsumableRepository
import com.carlog.data.repository.OilTopUpRepository
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.ConsumableCategories
import com.carlog.domain.model.OilConsumptionCalculator
import com.carlog.domain.model.OilInterval
import com.carlog.domain.model.OilTopUp
import com.carlog.util.ConsumableStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.carlog.R
import com.carlog.util.DateUtils
import java.time.LocalDate
import com.carlog.util.UiText
import com.carlog.util.toUiText

data class ConsumableWithStatus(
    val category: String,
    val consumable: Consumable?,
    val statusInfo: ConsumableStatus.StatusInfo?,
    // Текущее моторное масло при включённом учёте расхода: сколько долито и расход
    val oil: OilInterval? = null
)

sealed class ConsumablesUiState {
    object Loading : ConsumablesUiState()
    data class Success(
        val activeConsumables: List<ConsumableWithStatus>,
        val currentMileage: Int
    ) : ConsumablesUiState()
    data class Error(val message: UiText) : ConsumablesUiState()
}

@HiltViewModel
class ConsumablesViewModel @Inject constructor(
    private val consumableRepository: ConsumableRepository,
    private val carRepository: CarRepository,
    private val preferences: ConsumablePreferences,
    private val oilTopUpRepository: OilTopUpRepository,
    private val appPreferences: AppPreferences,
    private val dataChangeNotifier: DataChangeNotifier,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    /** Сбои действий, у которых нет своей формы */
    val actionErrors = ActionErrors()
    
    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L
    
    private val _uiState = MutableStateFlow<ConsumablesUiState>(ConsumablesUiState.Loading)
    val uiState: StateFlow<ConsumablesUiState> = _uiState.asStateFlow()
    
    private val _availableCategories = MutableStateFlow<List<String>>(emptyList())
    val availableCategories: StateFlow<List<String>> = _availableCategories.asStateFlow()
    
    private val _showFirstLaunchDialog = MutableStateFlow(false)
    val showFirstLaunchDialog: StateFlow<Boolean> = _showFirstLaunchDialog.asStateFlow()
    
    /** День, на который посчитаны сроки */
    private val today = MutableStateFlow(LocalDate.now())

    /** Экран снова на виду: если наступил новый день, сроки пересчитываются */
    fun refreshToday(now: LocalDate = LocalDate.now()) {
        today.value = now
    }

    init {
        loadConsumables()
        loadAvailableCategories()
        checkFirstLaunch()
    }
    
    private fun checkFirstLaunch() {
        viewModelScope.launch {
            preferences.isFirstLaunch(carId).collect { isFirst ->
                _showFirstLaunchDialog.value = isFirst
            }
        }
    }
    
    private fun loadAvailableCategories() {
        viewModelScope.launch {
            combine(carRepository.getCarById(carId), preferences.selectedCategories(carId)) { car, selected ->
                ConsumableCategories.availableFor(car, selected)
            }.collect { _availableCategories.value = it }
        }
    }
    
    private fun loadConsumables() {
        viewModelScope.launch {
            try {
                combine(
                    consumableRepository.getActiveConsumablesByCarId(carId),
                    carRepository.getCarById(carId),
                    preferences.selectedCategories(carId),
                    consumableRepository.getConsumablesByCategory(carId, OilConsumptionCalculator.ENGINE_OIL),
                    combine(oilTopUpRepository.getTopUpsByCarId(carId), appPreferences.oilConsumptionEnabled, today, ::Triple)
                ) { consumables, car, selectedCategories, oils, (topUps, oilEnabled, day) ->
                    val currentMileage = car?.currentMileage ?: 0
                    // Установленный расходник показываем, даже если его категория не выбрана:
                    // выбор хранится на телефоне и после восстановления на другом пропадал.
                    // «Другое» — разовые позиции обслуживания, плитки у них нет
                    val installed = consumables.map { it.category }
                        .filter { ConsumableFormRules.supportsReminders(it) }
                    // distinct обязателен: установленная категория обычно есть и среди выбранных
                    val allCategories =
                        (ConsumableCategories.availableFor(car, selectedCategories) + installed).distinct()
                    
                    // Группируем расходники по категориям
                    val consumablesByCategory = consumables.groupBy { it.category }
                    val oilIntervals = if (oilEnabled) {
                        OilConsumptionCalculator.intervals(oils, topUps, car, currentMileage)
                    } else emptyList()
                    
                    // Создаем карточки для всех категорий
                    val consumablesWithStatus = allCategories.map { category ->
                        val consumable = consumablesByCategory[category]?.firstOrNull()
                        ConsumableWithStatus(
                            category = category,
                            consumable = consumable,
                            statusInfo = consumable?.let { 
                                ConsumableStatus.calculateStatus(it, currentMileage, DateUtils.startOfDayMillis(day))
                            },
                            oil = consumable?.let { c -> oilIntervals.firstOrNull { it.oil.id == c.id } }
                        )
                    }
                    
                    ConsumablesUiState.Success(
                        activeConsumables = consumablesWithStatus,
                        currentMileage = currentMileage
                    )
                }.catch { e ->
                    _uiState.value = ConsumablesUiState.Error(e.toUiText(R.string.error_loading))
                }.collect { state ->
                    _uiState.value = state
                }
            } catch (e: Exception) {
                _uiState.value = ConsumablesUiState.Error(e.toUiText(R.string.error_loading))
            }
        }
    }

    /**
     * Долив прямо с плитки масла, без захода на экран масла. Шаги те же, что у
     * `ConsumableDetailViewModel.saveTopUp`: запись, пробег машины (долив мог быть на
     * пробеге выше текущего) и уведомление для авто-бэкапа (правило 5).
     */
    fun addTopUp(date: Long, mileage: Int, volume: Double, cost: Double?) {
        actionErrors.launch(viewModelScope) {
            val now = System.currentTimeMillis()
            oilTopUpRepository.insertTopUp(
                OilTopUp(
                    carId = carId,
                    date = date,
                    mileage = mileage,
                    volume = volume,
                    cost = cost,
                    createdAt = now,
                    updatedAt = now
                )
            )
            carRepository.updateCarMileageIfNeeded(carId, mileage)
            dataChangeNotifier.notifyDataChanged()
        }
    }
}
