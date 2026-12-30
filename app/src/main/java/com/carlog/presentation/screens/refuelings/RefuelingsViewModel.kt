package com.carlog.presentation.screens.refuelings

import com.carlog.presentation.components.ActionErrors
import com.carlog.R
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.RefuelingRepository
import com.carlog.domain.model.Car
import com.carlog.domain.model.ConsumptionSegment
import com.carlog.domain.model.FuelConsumptionCalculator
import com.carlog.domain.model.FuelGroupConsumption
import com.carlog.domain.model.Refueling
import com.carlog.di.DefaultDispatcher
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class RefuelingsViewModel @Inject constructor(
    private val refuelingRepository: RefuelingRepository,
    private val carRepository: CarRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    private val appPreferences: com.carlog.data.preferences.AppPreferences,
    // Журнал за годы — тысячи заправок: в главном потоке расчёт расхода подвешивал экран
    @DefaultDispatcher private val computationDispatcher: CoroutineDispatcher
) : ViewModel() {

    /** Сбои действий, у которых нет своей формы */
    val actionErrors = ActionErrors()
    
    private val _carId = MutableStateFlow<Long?>(null)
    
    private val _car = _carId.filterNotNull().flatMapLatest { id ->
        carRepository.getCarById(id)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )
    val car: StateFlow<Car?> = _car
    
    /** null — данные ещё не пришли: без этого экран на миг показывал «Нет записей» */
    val refuelings: StateFlow<List<Refueling>?> = _carId.filterNotNull().flatMapLatest { id ->
        refuelingRepository.getRefuelingsByCarId(id)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )
    
    val refuelingsCount = _carId.filterNotNull().flatMapLatest { id ->
        refuelingRepository.getRefuelingsCountByCarId(id)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = 0
    )
    
    val totalCost = _carId.filterNotNull().flatMapLatest { id ->
        refuelingRepository.getTotalCostByCarId(id)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )
    
    val totalLiters = _carId.filterNotNull().flatMapLatest { id ->
        refuelingRepository.getTotalLitersByCarId(id)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )
    
    // Средний расход и пробег на баке по группам топлива — тем же расчётом, что в статистике.
    // Раньше здесь усреднялся расход «полных баков», которые почти никто не отмечал,
    // и строка со средним просто не появлялась
    // Учёт полного бака — настройка статистики этой машины
    private val fullTankTracking = _carId.filterNotNull().flatMapLatest { id ->
        appPreferences.statisticsSettings(id).map { it.fullTankTracking }.distinctUntilChanged()
    }

    val consumption: StateFlow<List<FuelGroupConsumption>> =
        combine(_car.filterNotNull(), refuelings.filterNotNull(), fullTankTracking) { car, list, fullTank ->
            FuelConsumptionCalculator.summarize(list, car, fullTank)
        }.flowOn(computationDispatcher).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    /** Расход отрезков «полный → полный»: id закрывающей заправки → отрезок */
    val segments: StateFlow<Map<Long, ConsumptionSegment>> =
        combine(_car.filterNotNull(), refuelings.filterNotNull(), fullTankTracking) { car, list, fullTank ->
            FuelConsumptionCalculator.segmentsByRefueling(list, car, fullTank)
        }.flowOn(computationDispatcher).stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyMap()
        )

    val consumptionSince = refuelings.filterNotNull().map { FuelConsumptionCalculator.consumptionSince(it) }
        .flowOn(computationDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null
        )
    
    fun setCarId(carId: Long) {
        _carId.value = carId
    }
    
    /** Новый отсчёт расхода: точкой отсчёта станет следующая добавленная заправка (§4.5) */
    fun requestConsumptionReset() = setResetPending(true)

    fun cancelConsumptionReset() = setResetPending(false)

    private fun setResetPending(pending: Boolean) {
        val carId = _carId.value ?: return
        actionErrors.launch(viewModelScope) {
            carRepository.setFuelResetPending(carId, pending)
            dataChangeNotifier.notifyDataChanged()
        }
    }

    /** Снимает точку отсчёта: расход снова считается по всей истории */
    fun clearConsumptionReset() {
        val carId = _carId.value ?: return
        actionErrors.launch(viewModelScope) {
            refuelingRepository.clearConsumptionResetPoints(carId)
            carRepository.setFuelResetPending(carId, false)
            dataChangeNotifier.notifyDataChanged()
        }
    }

    /** Расход с даты: точкой отсчёта станет первая заправка в этот день или позже */
    fun startConsumptionFrom(date: java.time.LocalDate) {
        val carId = _carId.value ?: return
        actionErrors.launch(viewModelScope) {
            val found = refuelingRepository.startConsumptionFrom(carId, com.carlog.util.DateUtils.startOfDayMillis(date))
            // Заправок с этой даты ещё нет — ждём следующую
            carRepository.setFuelResetPending(carId, !found)
            dataChangeNotifier.notifyDataChanged()
        }
    }

    fun deleteRefueling(refueling: Refueling) {
        actionErrors.launch(viewModelScope, R.string.error_deleting) {
            refuelingRepository.deleteRefueling(refueling)
            // Обновляем пробег автомобиля до максимального
            carRepository.updateCarMileageAfterDelete(refueling.carId, refueling.mileage)
            // Уведомляем о изменении данных
            dataChangeNotifier.notifyDataChanged()
        }
    }
}
