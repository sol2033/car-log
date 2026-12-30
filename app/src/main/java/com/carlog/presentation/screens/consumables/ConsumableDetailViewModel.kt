package com.carlog.presentation.screens.consumables

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.CarRepository
import com.carlog.data.local.DbTransaction
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.repository.ConsumableRepository
import com.carlog.data.repository.OilTopUpRepository
import com.carlog.domain.model.Car
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.OilConsumptionCalculator
import com.carlog.domain.model.OilInterval
import com.carlog.domain.model.OilLevelDropInput
import com.carlog.domain.model.OilTopUp
import com.carlog.util.launchToEnd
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

sealed class ConsumableDetailUiState {
    object Loading : ConsumableDetailUiState()
    data class Success(
        val consumable: Consumable,
        val statusInfo: ConsumableStatus.StatusInfo,
        val currentMileage: Int,
        val car: Car,
        // Расход масла этого интервала — только у моторного масла и при включённом учёте
        val oil: OilInterval? = null,
        // Доливы, не попавшие ни на одно масло журнала
        val unassignedTopUps: List<OilTopUp> = emptyList(),
        // Средний расход за всю историю (по завершённым интервалам), л/1000 км
        val oilOverallPer1000Km: Double? = null,
        val oilOverallIsApproximate: Boolean = false
    ) : ConsumableDetailUiState()
    data class Error(val message: UiText) : ConsumableDetailUiState()
}

private const val KEY_REPLACE_SAME = "show_replace_same_dialog"

@HiltViewModel
class ConsumableDetailViewModel @Inject constructor(
    private val consumableRepository: ConsumableRepository,
    private val carRepository: CarRepository,
    private val oilTopUpRepository: OilTopUpRepository,
    private val appPreferences: AppPreferences,
    private val dataChangeNotifier: DataChangeNotifier,
    private val transaction: DbTransaction,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {
    
    private val consumableId: Long = savedStateHandle.get<Long>("consumableId") ?: 0L
    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L
    
    private val _uiState = MutableStateFlow<ConsumableDetailUiState>(ConsumableDetailUiState.Loading)
    val uiState: StateFlow<ConsumableDetailUiState> = _uiState.asStateFlow()
    
    private val _showDeleteDialog = MutableStateFlow(false)
    val showDeleteDialog: StateFlow<Boolean> = _showDeleteDialog.asStateFlow()
    
    private val _showReplaceDialog = MutableStateFlow(false)
    val showReplaceDialog: StateFlow<Boolean> = _showReplaceDialog.asStateFlow()
    
    // Открытое окно переживает выгрузку процесса — иначе набранное в нём негде показать
    val showReplaceSameDialog: StateFlow<Boolean> = savedStateHandle.getStateFlow(KEY_REPLACE_SAME, false)

    // Ошибка действия на экране (долив, уровень масла) — показывается тостом и не заменяет
    // экран целиком. Раньше исключение здесь роняло приложение: корутина без try/catch
    private val _actionError = MutableStateFlow<UiText?>(null)
    val actionError: StateFlow<UiText?> = _actionError.asStateFlow()

    fun consumeActionError() {
        _actionError.value = null
    }

    // Замена уже идёт: второе нажатие «Заменить» создавало второй новый расходник
    private var isReplacing = false
    
    /** День, на который посчитаны сроки */
    private val today = MutableStateFlow(LocalDate.now())

    /** Экран снова на виду: если наступил новый день, сроки пересчитываются */
    fun refreshToday(now: LocalDate = LocalDate.now()) {
        today.value = now
    }

    init {
        loadConsumable()
    }
    
    private fun loadConsumable() {
        viewModelScope.launch {
            try {
                combine(
                    consumableRepository.getConsumableById(consumableId),
                    carRepository.getCarById(carId),
                    consumableRepository.getConsumablesByCategory(carId, OilConsumptionCalculator.ENGINE_OIL),
                    oilTopUpRepository.getTopUpsByCarId(carId),
                    combine(appPreferences.oilConsumptionEnabled, today, ::Pair)
                ) { consumable, car, oils, topUps, (oilEnabled, day) ->
                    if (consumable != null && car != null) {
                        val oilSummary = if (oilEnabled && OilConsumptionCalculator.isEngineOil(consumable)) {
                            OilConsumptionCalculator.summarize(oils, topUps, car, car.currentMileage)
                        } else null
                        ConsumableDetailUiState.Success(
                            consumable = consumable,
                            statusInfo = ConsumableStatus.calculateStatus(
                                consumable, car.currentMileage, DateUtils.startOfDayMillis(day)
                            ),
                            currentMileage = car.currentMileage,
                            car = car,
                            oil = oilSummary?.intervals?.firstOrNull { it.oil.id == consumable.id },
                            unassignedTopUps = oilSummary?.unassignedTopUps.orEmpty(),
                            oilOverallPer1000Km = oilSummary?.overallPer1000Km,
                            oilOverallIsApproximate = oilSummary?.overallIsApproximate == true
                        )
                    } else {
                        ConsumableDetailUiState.Error(UiText(R.string.error_consumable_not_found))
                    }
                }.catch { e ->
                    _uiState.value = ConsumableDetailUiState.Error(e.toUiText(R.string.error_loading))
                }.collect { state ->
                    _uiState.value = state
                }
            } catch (e: Exception) {
                _uiState.value = ConsumableDetailUiState.Error(e.toUiText(R.string.error_loading))
            }
        }
    }
    
    fun showDeleteDialog() {
        _showDeleteDialog.value = true
    }
    
    fun dismissDeleteDialog() {
        _showDeleteDialog.value = false
    }
    
    fun showReplaceDialog() {
        _showReplaceDialog.value = true
    }
    
    fun dismissReplaceDialog() {
        _showReplaceDialog.value = false
    }
    
    fun showReplaceSameDialog() {
        savedStateHandle[KEY_REPLACE_SAME] = true
    }
    
    fun dismissReplaceSameDialog() {
        savedStateHandle[KEY_REPLACE_SAME] = false
    }
    
    /** Можно ли после удаления вернуть в активные предыдущую установку категории */
    suspend fun deletePlan() = (_uiState.value as? ConsumableDetailUiState.Success)
        ?.let { consumableRepository.deletePlan(it.consumable) }
        ?: com.carlog.data.repository.ConsumableDeletePlan(removedCount = 1, restorable = emptyList())

    // Удаление уже идёт: второе нажатие удаляло бы и возвращалось назад ещё раз
    private var isDeleting = false

    fun deleteConsumable(restorePredecessor: Boolean = false, onDeleted: () -> Unit) {
        val consumable = (_uiState.value as? ConsumableDetailUiState.Success)?.consumable ?: return
        if (isDeleting) return
        isDeleting = true
        viewModelScope.launchToEnd {
            try {
                consumableRepository.deleteConsumable(consumable, restorePredecessor)
                // Обновляем пробег автомобиля до максимального
                val maxMileage = maxOf(consumable.installationMileage, consumable.replacementMileage ?: 0)
                carRepository.updateCarMileageAfterDelete(consumable.carId, maxMileage)
                // Уведомляем о изменении данных
                dataChangeNotifier.notifyDataChanged()
                onDeleted()
            } catch (e: Exception) {
                isDeleting = false
                _actionError.value = e.toUiText(R.string.error_deleting)
            }
        }
    }
    
    // Замена на тот же расходник с новыми параметрами
    fun replaceSameConsumable(
        newCost: Double?,
        isInstalledAtService: Boolean,
        serviceCost: Double?,
        replacementDate: Long,
        replacementMileage: Int,
        levelDrop: OilLevelDropInput? = null,
        onReplaced: () -> Unit
    ) {
        if (isReplacing) return
        isReplacing = true
        viewModelScope.launchToEnd {
            try {
                val state = _uiState.value
                if (state is ConsumableDetailUiState.Success) {
                    val currentTime = System.currentTimeMillis()
                    val oldConsumable = state.consumable
                    
                    // Обновляем старый расходник: дата замены — выбранная пользователем,
                    // а не «сейчас» (при замене задним числом история врала)
                    val updatedOld = oldConsumable.copy(
                        isActive = false,
                        // Пробег — введённый, а не текущий у машины: замену вносят задним числом
                        replacementMileage = replacementMileage,
                        replacementDate = replacementDate,
                        oilLevelDropMl = if (levelDrop != null) levelDrop.ml else oldConsumable.oilLevelDropMl,
                        oilLevelDropFraction = if (levelDrop != null) levelDrop.fraction else oldConsumable.oilLevelDropFraction,
                        updatedAt = currentTime
                    )
                    // Создаем новый с новыми параметрами
                    val newConsumable = oldConsumable.copy(
                        id = 0,
                        // Новый расходник — отдельный, даже если старый ставили в ТО. Привязка
                        // наследовалась: новый попадал в карточку старого ТО, но не в его список,
                        // и его стоимость пропадала из статистики (не «отдельный» и не в ТО)
                        linkedMaintenanceId = null,
                        // Уровень относится к старому маслу — новому его не наследовать
                        oilLevelDropMl = null,
                        oilLevelDropFraction = null,
                        installationMileage = replacementMileage,
                        installationDate = replacementDate,
                        cost = newCost,
                        // Сумму могли ввести меньше цены присадки — отдельной строкой её тогда не показать
                        additiveCost = oldConsumable.additiveCost?.takeIf { newCost != null && it <= newCost },
                        isInstalledAtService = isInstalledAtService,
                        serviceCost = serviceCost,
                        replacementMileage = null,
                        replacementDate = null,
                        isActive = true,
                        createdAt = currentTime,
                        updatedAt = currentTime
                    )
                    // Одной транзакцией: сбой посередине оставлял категорию без текущего расходника
                    transaction.run {
                        consumableRepository.updateConsumable(updatedOld)
                        consumableRepository.insertConsumable(newConsumable)
                        // Обновляем пробег автомобиля до максимального
                        carRepository.updateCarMileageIfNeeded(oldConsumable.carId, replacementMileage)
                    }
                    
                    // Уведомляем о изменении данных
                    dataChangeNotifier.notifyDataChanged()
                    
                    onReplaced()
                }
            } catch (e: Exception) {
                _actionError.value = e.toUiText(R.string.error_replacing)
            } finally {
                isReplacing = false
            }
        }
    }
    
    // Замена на другой расходник (просто деактивация)
    fun replaceWithDifferentConsumable(
        replacementDate: Long,
        replacementMileage: Int,
        levelDrop: OilLevelDropInput? = null,
        onReplaced: (date: Long, mileage: Int) -> Unit
    ) {
        if (isReplacing) return
        isReplacing = true
        viewModelScope.launchToEnd {
            try {
                val state = _uiState.value
                if (state is ConsumableDetailUiState.Success) {
                    val currentTime = System.currentTimeMillis()
                    // Дата и пробег — введённые: раньше всегда ставились «сейчас» и текущий
                    // пробег машины, даже если замену вносили задним числом
                    val updatedConsumable = state.consumable.copy(
                        isActive = false,
                        replacementMileage = replacementMileage,
                        replacementDate = replacementDate,
                        oilLevelDropMl = if (levelDrop != null) levelDrop.ml else state.consumable.oilLevelDropMl,
                        oilLevelDropFraction = if (levelDrop != null) levelDrop.fraction else state.consumable.oilLevelDropFraction,
                        updatedAt = currentTime
                    )
                    consumableRepository.updateConsumable(updatedConsumable)
                    // Обновляем пробег автомобиля до максимального
                    carRepository.updateCarMileageIfNeeded(state.consumable.carId, replacementMileage)
                    // Уведомляем о изменении данных
                    dataChangeNotifier.notifyDataChanged()
                    // Новый расходник откроется с этой же датой и пробегом установки
                    onReplaced(replacementDate, replacementMileage)
                }
            } catch (e: Exception) {
                _actionError.value = e.toUiText(R.string.error_replacing)
            } finally {
                isReplacing = false
            }
        }
    }

    // === Расход масла ===

    /** Падение уровня к замене — указать или исправить на уже заменённом масле */
    fun setOilLevelDrop(input: OilLevelDropInput) {
        val state = _uiState.value as? ConsumableDetailUiState.Success ?: return
        runAction {
            consumableRepository.updateConsumable(
                state.consumable.copy(
                    oilLevelDropMl = input.ml,
                    oilLevelDropFraction = input.fraction,
                    updatedAt = System.currentTimeMillis()
                )
            )
            dataChangeNotifier.notifyDataChanged()
        }
    }

    /**
     * Объём между MIN и MAX щупа. «Не знаю» — 1 л с пометкой: расход по щупу тогда
     * считается с погрешностью. Значение машины, а не масла: исправить его можно в любой
     * момент, и все интервалы, указанные долей щупа, пересчитаются.
     */
    fun setDipstickVolume(volume: Double, isGuess: Boolean) {
        runAction {
            carRepository.setOilDipstickVolume(carId, volume, isGuess)
            dataChangeNotifier.notifyDataChanged()
        }
    }

    /** Новый долив (existing == null) или правка — через copy, как все формы (правило 1) */
    fun saveTopUp(existing: OilTopUp?, date: Long, mileage: Int, volume: Double, cost: Double?) {
        runAction {
            val now = System.currentTimeMillis()
            if (existing == null) {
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
            } else {
                oilTopUpRepository.updateTopUp(
                    existing.copy(date = date, mileage = mileage, volume = volume, cost = cost, updatedAt = now)
                )
            }
            // Правка долива с уменьшением пробега пересчитывает пробег машины
            carRepository.updateCarMileageAfterEdit(carId, existing?.mileage, mileage)
            dataChangeNotifier.notifyDataChanged()
        }
    }

    fun deleteTopUp(topUp: OilTopUp) {
        runAction {
            oilTopUpRepository.deleteTopUp(topUp)
            carRepository.updateCarMileageAfterDelete(carId, topUp.mileage)
            dataChangeNotifier.notifyDataChanged()
        }
    }

    private fun runAction(block: suspend () -> Unit) {
        viewModelScope.launchToEnd {
            try {
                block()
            } catch (e: Exception) {
                _actionError.value = e.toUiText(R.string.error_save_failed)
            }
        }
    }
}
