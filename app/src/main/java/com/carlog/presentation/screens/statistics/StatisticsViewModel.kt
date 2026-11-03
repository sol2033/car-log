package com.carlog.presentation.screens.statistics

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.local.dao.AccidentDao
import com.carlog.data.local.dao.BreakdownDao
import com.carlog.data.local.dao.CarDocumentDao
import com.carlog.data.local.dao.ConsumableDao
import com.carlog.data.local.dao.CarDao
import com.carlog.data.local.dao.ExpenseDao
import com.carlog.data.local.dao.FineDao
import com.carlog.data.local.dao.OilTopUpDao
import com.carlog.data.local.dao.PartDao
import com.carlog.data.local.dao.RefuelingDao
import com.carlog.data.local.dao.TollPaymentDao
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.RefuelingRepository
import com.carlog.domain.model.*
import com.carlog.di.DefaultDispatcher
import com.carlog.util.DateUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

data class StatisticsUiState(
    val statistics: CarStatistics = CarStatistics(null, null, null, null, null, isEmpty = true),
    val selectedPeriod: StatisticsPeriod = StatisticsPeriod.ALL_TIME,
    val specificMonth: YearMonth? = null, // Конкретный месяц для фильтрации
    val selectedMileageFilter: MileageFilter = MileageFilter.AllMileage,
    // По умолчанию ДТП исключены (1.4.1): авария — разовое происшествие, и одна дорогая
    // авария перекрывала на круге все регулярные траты. Включить их можно галочкой
    val excludeAccidents: Boolean = true,
    // Запрошен новый отсчёт среднего расхода: точкой отсчёта станет следующая заправка
    val fuelResetPending: Boolean = false,
    val isLoading: Boolean = true,
    val error: String? = null
)

@HiltViewModel
class StatisticsViewModel @Inject constructor(
    private val accidentDao: AccidentDao,
    private val breakdownDao: BreakdownDao,
    private val consumableDao: ConsumableDao,
    private val carDao: CarDao,
    private val partDao: PartDao,
    private val refuelingDao: RefuelingDao,
    private val expenseDao: ExpenseDao,
    private val carDocumentDao: CarDocumentDao,
    private val fineDao: FineDao,
    private val tollPaymentDao: TollPaymentDao,
    private val oilTopUpDao: OilTopUpDao,
    private val appPreferences: AppPreferences,
    private val carRepository: CarRepository,
    private val refuelingRepository: RefuelingRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    @DefaultDispatcher private val computationDispatcher: CoroutineDispatcher,
    savedStateHandle: SavedStateHandle
) : ViewModel() {
    
    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L
    
    private val _uiState = MutableStateFlow(StatisticsUiState())
    val uiState: StateFlow<StatisticsUiState> = _uiState.asStateFlow()
    
    init {
        loadStatistics()
        observeDataChanges()
    }

    /**
     * Пересчёт при изменении данных на других экранах.
     *
     * Со статистики можно уйти вперёд — в «Обслуживание» и «Расходники». ViewModel при этом
     * остаётся в бэкстеке, а данные читаются снимком (`firstOrNull`), поэтому после возврата
     * цифры оставались прежними: человек видел неверные суммы и не понимал, что они устарели.
     *
     * `collectLatest` обрывает предыдущий пересчёт, если изменения идут подряд.
     * Индикатор загрузки не показываем — экран уже с данными, и мигание было бы лишним.
     */
    private fun observeDataChanges() {
        viewModelScope.launch {
            dataChangeNotifier.dataVersion
                .drop(1)
                .collectLatest { reloadStatistics(showLoading = false) }
        }
    }
    
    fun setPeriod(period: StatisticsPeriod) {
        _uiState.value = _uiState.value.copy(selectedPeriod = period, specificMonth = null)
        loadStatistics()
    }
    
    fun setSpecificMonth(yearMonth: YearMonth) {
        _uiState.value = _uiState.value.copy(specificMonth = yearMonth)
        loadStatistics()
    }
    
    fun setMileageFilter(mileageFilter: MileageFilter) {
        _uiState.value = _uiState.value.copy(selectedMileageFilter = mileageFilter)
        loadStatistics()
    }
    
    /**
     * Пропущенная заправка навсегда сбивает средний расход, поэтому пользователь может
     * начать отсчёт заново: точкой отсчёта станет следующая добавленная заправка
     * (§4.5 бизнес-логики). Записи, литры и деньги остаются в статистике.
     */
    fun requestFuelConsumptionReset() {
        viewModelScope.launch {
            carRepository.setFuelResetPending(carId, true)
            dataChangeNotifier.notifyDataChanged()
            _uiState.value = _uiState.value.copy(fuelResetPending = true)
        }
    }

    /** Отменяет запрос: следующая заправка точкой отсчёта не станет */
    fun cancelFuelConsumptionReset() {
        viewModelScope.launch {
            carRepository.setFuelResetPending(carId, false)
            dataChangeNotifier.notifyDataChanged()
            _uiState.value = _uiState.value.copy(fuelResetPending = false)
        }
    }

    /** Снимает уже назначенную точку отсчёта: расход снова считается по всей истории */
    fun clearFuelConsumptionReset() {
        viewModelScope.launch {
            refuelingRepository.clearConsumptionResetPoints(carId)
            carRepository.setFuelResetPending(carId, false)
            dataChangeNotifier.notifyDataChanged()
            loadStatistics()
        }
    }

    fun toggleExcludeAccidents() {
        _uiState.value = _uiState.value.copy(excludeAccidents = !_uiState.value.excludeAccidents)
        loadStatistics()
    }
    
    private fun loadStatistics() {
        viewModelScope.launch { reloadStatistics(showLoading = true) }
    }

    private suspend fun reloadStatistics(showLoading: Boolean) {
        try {
            if (showLoading) _uiState.value = _uiState.value.copy(isLoading = true)
                
            val period = _uiState.value.selectedPeriod
            val specificMonth = _uiState.value.specificMonth
            val mileageFilter = _uiState.value.selectedMileageFilter
            val excludeAccidents = _uiState.value.excludeAccidents
            val (startDate, endDate) = if (specificMonth != null) {
                getSpecificMonthDates(specificMonth)
            } else {
                getPeriodDates(period)
            }
                
            // Load all data
            val car = carDao.getCarById(carId).firstOrNull()
            val accidents = accidentDao.getAccidentsByPeriod(carId, startDate, endDate).firstOrNull() ?: emptyList()
            val breakdowns = breakdownDao.getBreakdownsByCarId(carId).firstOrNull() ?: emptyList()
            val consumables = consumableDao.getConsumablesByCarId(carId).firstOrNull() ?: emptyList()
            val parts = partDao.getPartsByCarId(carId).firstOrNull() ?: emptyList()
            val refuelings = refuelingDao.getRefuelingsByCarId(carId).firstOrNull() ?: emptyList()
            val expenses = expenseDao.getExpensesByCarId(carId).firstOrNull() ?: emptyList()
            val documents = carDocumentDao.getDocumentsByCarId(carId).firstOrNull() ?: emptyList()
            val fines = fineDao.getFinesByCarId(carId).firstOrNull() ?: emptyList()
            val tollPayments = tollPaymentDao.getTollPaymentsByCarId(carId).firstOrNull() ?: emptyList()
            val oilTopUps = oilTopUpDao.getTopUpsByCarId(carId).firstOrNull() ?: emptyList()
            val oilEnabled = appPreferences.oilConsumptionEnabled.firstOrNull() ?: true
                
            // Фильтрация и агрегация — вне главного потока: списки могут быть большими,
            // а раньше всё считалось прямо в UI-потоке (индикатор загрузки не успевал отрисоваться)
            val statistics = withContext(computationDispatcher) {
                StatisticsCalculator.calculate(
                    StatisticsSource(
                        car = car,
                        accidents = accidents,
                        breakdowns = breakdowns,
                        consumables = consumables,
                        parts = parts,
                        refuelings = refuelings,
                        expenses = expenses,
                        documents = documents,
                        fines = fines,
                        tollPayments = tollPayments,
                        oilTopUps = oilTopUps,
                        oilEnabled = oilEnabled
                    ),
                    StatisticsQuery(
                        startDate = startDate,
                        endDate = endDate,
                        grouping = groupingFor(period, specificMonth),
                        mileageFilter = mileageFilter,
                        excludeAccidents = excludeAccidents
                    )
                )
            }

            _uiState.value = _uiState.value.copy(
                statistics = statistics,
                fuelResetPending = car?.fuelResetPending == true,
                isLoading = false,
                error = null
            )
                
        } catch (e: Exception) {
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                error = e.message ?: "Ошибка при загрузке статистики"
            )
        }
    }

    private fun getPeriodDates(period: StatisticsPeriod): Pair<Long, Long> {
        val now = LocalDate.now()
        
        val (startDate, endDate) = when (period) {
            StatisticsPeriod.WEEK -> {
                // Текущая неделя: понедельник - воскресенье
                val monday = now.minusDays(now.dayOfWeek.value.toLong() - 1)
                val sunday = monday.plusDays(6)
                monday to sunday
            }
            StatisticsPeriod.TWO_WEEKS -> {
                // 2 недели: предыдущая неделя + текущая неделя (до сегодня)
                val currentMonday = now.minusDays(now.dayOfWeek.value.toLong() - 1)
                val previousMonday = currentMonday.minusWeeks(1)
                previousMonday to now
            }
            StatisticsPeriod.MONTH -> {
                now.minusMonths(1) to now
            }
            StatisticsPeriod.THREE_MONTHS -> {
                now.minusMonths(3) to now
            }
            StatisticsPeriod.SIX_MONTHS -> {
                now.minusMonths(6) to now
            }
            StatisticsPeriod.YEAR -> {
                // Текущий год: с 1 января текущего года по сегодня
                val yearStart = LocalDate.of(now.year, 1, 1)
                yearStart to now
            }
            StatisticsPeriod.ALL_TIME -> {
                LocalDate.of(2000, 1, 1) to now
            }
        }
        
        return Pair(
            DateUtils.startOfDayMillis(startDate),
            DateUtils.endOfDayMillis(endDate)
        )
    }

    private fun getSpecificMonthDates(yearMonth: YearMonth): Pair<Long, Long> {
        val startDate = yearMonth.atDay(1)
        val endDate = yearMonth.atEndOfMonth()

        return Pair(
            DateUtils.startOfDayMillis(startDate),
            DateUtils.endOfDayMillis(endDate)
        )
    }
    
    private fun groupingFor(period: StatisticsPeriod, specificMonth: YearMonth?): StatisticsGrouping {
        return when {
            specificMonth != null -> StatisticsGrouping.BY_DAY
            period == StatisticsPeriod.WEEK -> StatisticsGrouping.BY_DAY
            period == StatisticsPeriod.TWO_WEEKS -> StatisticsGrouping.BY_WEEK_TWO_WEEKS
            period == StatisticsPeriod.MONTH -> StatisticsGrouping.BY_WEEK_MONTH
            period == StatisticsPeriod.THREE_MONTHS -> StatisticsGrouping.BY_MONTH
            period == StatisticsPeriod.SIX_MONTHS -> StatisticsGrouping.BY_TWO_MONTHS
            period == StatisticsPeriod.YEAR -> StatisticsGrouping.BY_FOUR_MONTHS
            else -> StatisticsGrouping.BY_MONTH // ALL_TIME
        }
    }

}
