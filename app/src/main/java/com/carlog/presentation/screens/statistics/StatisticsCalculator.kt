package com.carlog.presentation.screens.statistics

import com.carlog.domain.model.*
import com.carlog.util.DateUtils
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.*

/**
 * Как группировать точки графиков.
 *
 * Первые шесть — для фиксированных периодов экрана статистики. [BY_DATE] и [BY_MONTH_YEAR] —
 * для произвольного диапазона (отчёт в PDF): в их подписи есть месяц или год, потому что
 * диапазон может пересекать границы месяцев и лет, и «5» или «янв» стали бы неоднозначны.
 */
enum class StatisticsGrouping {
    BY_DAY,              // Для недели (7 дней)
    BY_WEEK_TWO_WEEKS,   // Для 2 недель (2 точки)
    BY_WEEK_MONTH,       // Для месяца (4 недели)
    BY_MONTH,            // Для 3 месяцев (3 месяца)
    BY_TWO_MONTHS,       // Для 6 месяцев (3 точки по 2 месяца)
    BY_FOUR_MONTHS,      // Для года (3 точки по 4 месяца)
    BY_DATE,             // Произвольный короткий диапазон: по дням, подпись «05.03»
    BY_MONTH_YEAR        // Произвольный длинный диапазон: по месяцам, подпись «мар 25»
}

/** Все записи машины — то, из чего считается статистика */
data class StatisticsSource(
    val car: Car?,
    val accidents: List<Accident>,
    val breakdowns: List<Breakdown>,
    val consumables: List<Consumable>,
    val parts: List<Part>,
    val refuelings: List<Refueling>,
    val expenses: List<Expense>,
    val documents: List<CarDocument>,
    val fines: List<Fine>,
    val tollPayments: List<TollPayment>,
    val oilTopUps: List<OilTopUp>,
    val oilEnabled: Boolean
)

/**
 * Что считать: диапазон дат (epoch millis, включительно), группировка графиков и фильтры.
 * Фильтр по пробегу применяется логическим И к диапазону дат (§6.1 бизнес-логики).
 */
data class StatisticsQuery(
    val startDate: Long,
    val endDate: Long,
    val grouping: StatisticsGrouping,
    val mileageFilter: MileageFilter = MileageFilter.AllMileage,
    val excludeAccidents: Boolean = true
)

/**
 * Все денежные формулы статистики (§5–6 бизнес-логики) — чистая функция без IO.
 *
 * Вынесена из `StatisticsViewModel` в 1.4.1, когда у формул появился второй читатель —
 * отчёт в PDF. Две копии расчёта неизбежно разошлись бы (как расход топлива до 1.4.0),
 * поэтому экран и отчёт считают одним кодом, а отличаются только запросом [StatisticsQuery].
 */
object StatisticsCalculator {

    fun calculate(source: StatisticsSource, query: StatisticsQuery): CarStatistics {
        val car = source.car
        val accidents = source.accidents
        val breakdowns = source.breakdowns
        val consumables = source.consumables
        val parts = source.parts
        val refuelings = source.refuelings
        val expenses = source.expenses
        val documents = source.documents
        val fines = source.fines
        val tollPayments = source.tollPayments
        val oilTopUps = source.oilTopUps
        val oilEnabled = source.oilEnabled
        val startDate = query.startDate
        val endDate = query.endDate
        val mileageFilter = query.mileageFilter
        val excludeAccidents = query.excludeAccidents

        // Filter by period (time)
        // Доливы масла — деньги расходников: идут в «ТО» и во вкладку «Расходники»
        // отдельной категорией, фильтруются по дате и пробегу наравне с расходниками.
        // Учитываются и при выключенном учёте расхода: это реальные траты
        val consumablesWithTopUps =
            consumables + oilTopUps.map(OilConsumptionCalculator::asCostEntry)
        val filteredByPeriod = FilteredData(
            breakdowns = filterByPeriod(breakdowns, startDate, endDate),
            consumables = filterByPeriod(consumablesWithTopUps, startDate, endDate),
            parts = filterByPeriod(parts, startDate, endDate),
            refuelings = filterByPeriod(refuelings, startDate, endDate),
            expenses = filterByPeriod(expenses, startDate, endDate),
            accidents = filterByPeriod(accidents, startDate, endDate)
        )

        // Filter by mileage (AND logic with period filter)
        val filteredByMileage = if (mileageFilter != MileageFilter.AllMileage) {
            filterByMileage(filteredByPeriod, mileageFilter, car)
        } else {
            filteredByPeriod
        }

        val filteredAccidents =
            if (excludeAccidents) emptyList() else filteredByMileage.accidents

        // Запчасти, чья стоимость уже учтена в стоимости события, из «отдельных» исключаются:
        // иначе одни и те же деньги считались бы дважды (обслуживание — и раньше,
        // ДТП — источник двойного учёта: repairCost аварии уже включает свои запчасти)
        val partIdsInBreakdowns =
            filteredByMileage.breakdowns.flatMap { it.installedPartIds ?: emptyList() }
        // Запчасти аварий исключаются и тогда, когда сами ДТП из расчёта убраны:
        // иначе «Исключить ДТП» переносило бы их цену в «Ремонты» как отдельные
        val partIdsInAccidents =
            filteredByMileage.accidents.flatMap { it.installedPartIds ?: emptyList() }
        val countedPartIds = (partIdsInBreakdowns + partIdsInAccidents).toSet()

        // Filter parts: only those not already counted in breakdowns/accidents
        val filteredParts = filteredByMileage.parts.filter { !countedPartIds.contains(it.id) }

        // Use filtered data
        val filteredBreakdowns = filteredByMileage.breakdowns
        val filteredConsumables = filteredByMileage.consumables
        val filteredRefuelings = filteredByMileage.refuelings
        val filteredExpenses = filteredByMileage.expenses

        // Документы не имеют пробега: фильтруем только по времени,
        // а при активном фильтре по пробегу исключаем целиком (логика И)
        val filteredDocuments = if (mileageFilter != MileageFilter.AllMileage) {
            emptyList()
        } else {
            filterByPeriod(documents, startDate, endDate)
        }

        // Штрафы — второй модуль без пробега, правило то же, что у документов
        val filteredFines = if (mileageFilter != MileageFilter.AllMileage) {
            emptyList()
        } else {
            filterByPeriod(fines, startDate, endDate)
        }

        // Платные дороги — третий модуль без пробега, правило то же
        val filteredTolls = if (mileageFilter != MileageFilter.AllMileage) {
            emptyList()
        } else {
            filterByPeriod(tollPayments, startDate, endDate)
        }

        // Pre-calculate all periods once for reuse (optimization)
        val groupingType = query.grouping
        val allPeriods = generateAllPeriods(
            startDate,
            endDate,
            groupingType,
            earliestDataDate(
                filteredBreakdowns, filteredConsumables, filteredParts,
                filteredAccidents, filteredRefuelings, filteredExpenses, filteredDocuments,
                filteredFines, filteredTolls
            )
        )

        // Calculate statistics
        val fuelStats = calculateFuelStatistics(filteredRefuelings, car, allPeriods, groupingType)
        val generalStats = calculateGeneralStatistics(
            car, filteredBreakdowns, filteredConsumables, filteredParts, filteredByMileage.parts, filteredAccidents, filteredRefuelings, filteredExpenses, filteredDocuments, filteredFines, filteredTolls, allPeriods, groupingType, mileageFilter
        )
        val repairsStats = calculateRepairsStatistics(filteredBreakdowns, filteredParts, filteredAccidents, allPeriods, groupingType)
        val consumablesStats = calculateConsumablesStatistics(filteredConsumables)
        val expensesStats = calculateExpensesStatistics(filteredExpenses, allPeriods, groupingType)

        val oilStats = if (oilEnabled && car != null) {
            OilConsumptionCalculator.summarize(consumables, oilTopUps, car, car.currentMileage)
                .takeIf { it.intervals.isNotEmpty() }
        } else null

        return CarStatistics(
            general = generalStats,
            fuel = fuelStats,
            repairs = repairsStats,
            expenses = expensesStats,
            consumables = consumablesStats,
            oil = oilStats
        )
    }

    /**
     * Группировка для произвольного диапазона: до 31 дня — по дням, длиннее — по месяцам.
     * Подписи с месяцем и годом: диапазон отчёта может пересекать границы месяцев и лет.
     */
    fun groupingForRange(start: LocalDate, end: LocalDate): StatisticsGrouping =
        if (ChronoUnit.DAYS.between(start, end) < 31) StatisticsGrouping.BY_DATE
        else StatisticsGrouping.BY_MONTH_YEAR

    private fun formatDateLabel(date: LocalDate, groupingType: StatisticsGrouping, index: Int = 0): String {
        return when (groupingType) {
            StatisticsGrouping.BY_DAY -> {
                // Только число дня
                date.dayOfMonth.toString()
            }
            StatisticsGrouping.BY_DATE -> date.format(DateTimeFormatter.ofPattern("dd.MM"))
            StatisticsGrouping.BY_MONTH_YEAR -> {
                val month = date.month.getDisplayName(TextStyle.SHORT, Locale("ru"))
                "$month ${date.year % 100}"
            }
            StatisticsGrouping.BY_WEEK_TWO_WEEKS -> {
                // Просто "неделя 1", "неделя 2"
                "неделя ${index + 1}"
            }
            StatisticsGrouping.BY_WEEK_MONTH -> {
                // Для месяца: "неделя 1", "неделя 2", "неделя 3", "неделя 4"
                "неделя ${index + 1}"
            }
            StatisticsGrouping.BY_MONTH -> {
                // Названия месяцев: дек, янв, фев
                date.month.getDisplayName(TextStyle.SHORT, Locale("ru"))
            }
            StatisticsGrouping.BY_TWO_MONTHS -> {
                // Названия месяцев для 6 месяцев (по 2 месяца)
                val month1 = date.month.getDisplayName(TextStyle.SHORT, Locale("ru"))
                val month2 = date.plusMonths(1).month.getDisplayName(TextStyle.SHORT, Locale("ru"))
                "$month1-$month2"
            }
            StatisticsGrouping.BY_FOUR_MONTHS -> {
                // Названия месяцев для года (по 4 месяца)
                val month1 = date.month.getDisplayName(TextStyle.SHORT, Locale("ru"))
                val month4 = date.plusMonths(3).month.getDisplayName(TextStyle.SHORT, Locale("ru"))
                "$month1-$month4"
            }
        }
    }
    
    /**
     * Генерация всех периодов в диапазоне (включая пустые).
     *
     * @param earliestData дата самого раннего события — нужна для «Всего времени», где
     * формальное начало диапазона (2000 год) дало бы сотни пустых точек.
     */
    private fun generateAllPeriods(
        startDate: Long,
        endDate: Long,
        groupingType: StatisticsGrouping,
        earliestData: LocalDate? = null
    ): List<LocalDate> {
        val rangeStart = DateUtils.toLocalDate(startDate)
        val end = DateUtils.toLocalDate(endDate)
        val start = if (earliestData != null && earliestData.isAfter(rangeStart)) earliestData else rangeStart
        val now = LocalDate.now()

        val periods = mutableListOf<LocalDate>()
        
        when (groupingType) {
            StatisticsGrouping.BY_DAY, StatisticsGrouping.BY_DATE -> {
                // Генерируем все дни в диапазоне
                var current = start
                while (current.isBefore(end) || current.isEqual(end)) {
                    periods.add(current)
                    current = current.plusDays(1)
                }
            }
            StatisticsGrouping.BY_WEEK_TWO_WEEKS -> {
                // 2 недели: 2 точки (неделя 1, неделя 2)
                val week1Start = start.minusDays(start.dayOfWeek.value.toLong() - 1)
                periods.add(week1Start)
                periods.add(week1Start.plusWeeks(1))
            }
            StatisticsGrouping.BY_WEEK_MONTH -> {
                // Месяц: 4 недели
                var current = start.minusDays(start.dayOfWeek.value.toLong() - 1)
                repeat(4) {
                    periods.add(current)
                    current = current.plusWeeks(1)
                }
            }
            StatisticsGrouping.BY_MONTH, StatisticsGrouping.BY_MONTH_YEAR -> {
                // Все месяцы диапазона: ключ группировки — первое число месяца записи,
                // поэтому точки должны покрывать весь диапазон. Раньше здесь жёстко брались
                // 3 последних месяца от «сегодня», и записи из неполного первого месяца
                // (диапазон начинается с now.minusMonths(3)) молча пропадали с графика.
                var current = start.withDayOfMonth(1)
                val lastMonth = end.withDayOfMonth(1)
                while (!current.isAfter(lastMonth)) {
                    periods.add(current)
                    current = current.plusMonths(1)
                }
            }
            StatisticsGrouping.BY_TWO_MONTHS -> {
                // 6 месяцев: 3 точки (по 2 месяца)
                // Последний месяц - текущий
                val currentMonth = now.withDayOfMonth(1)
                periods.add(currentMonth.minusMonths(5)) // месяцы 1-2
                periods.add(currentMonth.minusMonths(3)) // месяцы 3-4
                periods.add(currentMonth.minusMonths(1)) // месяцы 5-6
            }
            StatisticsGrouping.BY_FOUR_MONTHS -> {
                // Год: 3 точки (по 4 месяца)
                val currentMonth = now.withDayOfMonth(1)
                periods.add(currentMonth.minusMonths(11)) // месяцы 1-4
                periods.add(currentMonth.minusMonths(7))  // месяцы 5-8
                periods.add(currentMonth.minusMonths(3))  // месяцы 9-12
            }
        }
        
        return periods
    }
    
    // Заполнение пустых периодов нулями
    private fun fillEmptyPeriods(
        data: Map<LocalDate, Double>,
        allPeriods: List<LocalDate>,
        groupingType: StatisticsGrouping
    ): List<MonthlyCostItem> {
        return allPeriods.mapIndexed { index, period ->
            MonthlyCostItem(
                month = formatDateLabel(period, groupingType, index),
                amount = data[period] ?: 0.0
            )
        }
    }
    
    private data class FilteredData(
        val breakdowns: List<Breakdown>,
        val consumables: List<Consumable>,
        val parts: List<Part>,
        val refuelings: List<Refueling>,
        val expenses: List<Expense>,
        // ДТП приходят уже отфильтрованными по времени (запрос в DAO), но фильтр по пробегу
        // к ним раньше не применялся — при активном фильтре в расчёт лезли все аварии периода
        val accidents: List<Accident>
    )

    /** Дата самого раннего события в отфильтрованных данных (для границ графиков) */
    private fun earliestDataDate(
        breakdowns: List<Breakdown>,
        consumables: List<Consumable>,
        parts: List<Part>,
        accidents: List<Accident>,
        refuelings: List<Refueling>,
        expenses: List<Expense>,
        documents: List<CarDocument>,
        fines: List<Fine>,
        tolls: List<TollPayment>
    ): LocalDate? {
        val timestamps = buildList {
            addAll(breakdowns.map { it.breakdownDate })
            addAll(consumables.map { it.installationDate })
            addAll(parts.map { it.installDate })
            addAll(accidents.map { it.date })
            addAll(refuelings.map { it.date })
            addAll(expenses.map { it.date })
            addAll(documents.map { it.startDate ?: it.createdAt })
            addAll(fines.map { it.date })
            addAll(tolls.map { it.date })
        }
        return timestamps.minOrNull()?.let { DateUtils.toLocalDate(it) }
    }
    
    private fun <T> filterByPeriod(items: List<T>, startDate: Long, endDate: Long): List<T> where T : Any {
        return items.filter {
            val date = when (it) {
                is Breakdown -> it.breakdownDate
                is Consumable -> it.installationDate
                is Part -> it.installDate
                is Refueling -> it.date
                is Expense -> it.date
                is CarDocument -> it.startDate ?: it.createdAt
                is Fine -> it.date
                is TollPayment -> it.date
                is Accident -> it.date
                else -> return@filter false
            }
            date in startDate..endDate
        }
    }
    
    private fun filterByMileage(data: FilteredData, mileageFilter: MileageFilter, car: Car?): FilteredData {
        val (fromMileage, toMileage) = when (mileageFilter) {
            is MileageFilter.AllMileage -> return data
            is MileageFilter.Last10k -> {
                val currentMileage = car?.currentMileage ?: return data
                val from = (currentMileage - 10000).coerceAtLeast(0)
                from to currentMileage
            }
            is MileageFilter.CustomRange -> {
                mileageFilter.fromMileage to mileageFilter.toMileage
            }
        }
        
        return FilteredData(
            breakdowns = data.breakdowns.filter { it.breakdownMileage in fromMileage..toMileage },
            consumables = data.consumables.filter { it.installationMileage in fromMileage..toMileage },
            parts = data.parts.filter { it.installMileage in fromMileage..toMileage },
            refuelings = data.refuelings.filter { it.mileage in fromMileage..toMileage },
            expenses = data.expenses.filter { it.mileage in fromMileage..toMileage },
            accidents = data.accidents.filter { it.mileage in fromMileage..toMileage }
        )
    }
    
    private fun calculateGeneralStatistics(
        car: Car?,
        breakdowns: List<Breakdown>,
        consumables: List<Consumable>,
        parts: List<Part>,
        // Запчасти событий сюда тоже входят: `parts` — только «отдельные», а стоимость
        // обслуживания раскладывается по категориям через его собственные позиции
        allPartsInScope: List<Part>,
        accidents: List<Accident>,
        refuelings: List<Refueling>,
        expenses: List<Expense>,
        documents: List<CarDocument>,
        fines: List<Fine>,
        tolls: List<TollPayment>,
        allPeriods: List<LocalDate>,
        groupingType: StatisticsGrouping,
        mileageFilter: MileageFilter
    ): GeneralStatistics? {
        if (car == null) return null
        
        // Calculate total costs
        // Services = breakdown service costs + part installation service costs

        // Одно обслуживание может быть сразу ТО, ремонтом и тюнингом, поэтому его стоимость
        // запчастей раскладывается по собственным позициям: расходники — это ТО, а каждая
        // запчасть несёт свой тип. Итог раскладки равен partsCost события, так что суммы
        // категорий сходятся с карточкой и при обновлении не сдвигаются (§4.3 бизнес-логики)
        val partsInScopeById = allPartsInScope.associateBy { it.id }
        val eventsSplit = breakdowns.fold(com.carlog.domain.model.EventCostSplit.EMPTY) { acc, breakdown ->
            // Расходники ищем по linkedMaintenanceId — по нему же ниже отбираются «отдельные»,
            // поэтому одни и те же деньги не могут попасть в обе группы
            val eventConsumables = consumables.filter { it.linkedMaintenanceId == breakdown.id }
            val eventParts = breakdown.installedPartIds.orEmpty().mapNotNull { partsInScopeById[it] }
            acc + com.carlog.domain.model.EventComposition.split(
                partsCost = breakdown.partsCost,
                fallbackType = com.carlog.domain.model.MaintenanceType.fromString(breakdown.maintenanceType),
                consumableCosts = eventConsumables.map { it.cost },
                partPrices = eventParts.map {
                    com.carlog.domain.model.EventComposition.typeOfPart(it.maintenanceType) to it.price
                }
            )
        }

        // ВСЕ услуги сервисов: работы обслуживаний, установка отдельных запчастей и работы
        // по отдельным расходникам. Последних раньше не было — работа, указанная в карточке
        // расходника («установлено в сервисе»), не попадала в расходы вовсе. У расходников
        // внутри ТО своих работ нет (они в стоимости работ события), поэтому только отдельные
        val servicesCost = breakdowns.sumOf { it.serviceCost ?: 0.0 } +
                          parts.sumOf { it.servicePrice ?: 0.0 } +
                          consumables.filter { it.linkedMaintenanceId == null }.sumOf { it.serviceCost ?: 0.0 }
        
        // ТО = ТО-часть обслуживаний + расходники БЕЗ привязки к обслуживанию
        val standaloneConsumablesCost = consumables
            .filter { it.linkedMaintenanceId == null }
            .sumOf { it.cost ?: 0.0 }
        val toCost = eventsSplit.scheduledService + standaloneConsumablesCost
        
        // Ремонты = ремонтная часть обслуживаний + отдельные запчасти (БЕЗ услуг)
        val repairsCost = eventsSplit.repair + parts.sumOf { it.price }
        
        // Тюнинг = тюнинговая часть обслуживаний (БЕЗ услуг)
        val modificationsCost = eventsSplit.modification
        
        // Ремонт и выплаченная компенсация минус полученные выплаты: см. Accident.netCost.
        // Страховая закрыла ремонт — из кармана по этой аварии не ушло ничего
        val accidentsCost = accidents.sumOf { it.netCost }
        val fuelCost = refuelings.sumOf { it.totalCost ?: 0.0 }
        val expensesCost = expenses.sumOf { it.cost }
        val documentsCost = documents.sumOf { it.cost ?: 0.0 }
        // Неоплаченный штраф — ещё не трата: в счёт идёт только фактически уплаченное
        // (со скидкой оно меньше выписанного), см. §4.8 бизнес-логики
        val finesCost = fines.sumOf { it.paidCost }
        // Проезд по платной дороге всегда уже оплачен — в счёт идёт вся сумма
        val tollsCost = tolls.sumOf { it.amount }
        val totalCost = toCost + repairsCost + modificationsCost + servicesCost + accidentsCost + fuelCost + expensesCost + documentsCost + finesCost + tollsCost

        if (totalCost == 0.0 && breakdowns.isEmpty() && consumables.isEmpty() && parts.isEmpty() && accidents.isEmpty() && refuelings.isEmpty() && expenses.isEmpty() && documents.isEmpty() && fines.isEmpty() && tolls.isEmpty()) {
            return null
        }

        // Calculate cost per km (always excluding accidents, fines and toll roads)
        // Штраф не отражает стоимость эксплуатации: это следствие поведения водителя,
        // а не пробега — как и аварийный ремонт, из стоимости километра он исключён.
        // Платные дороги тоже не входят: пробега у проезда нет, к километрам его не привязать
        val costForKmCalculation = toCost + repairsCost + modificationsCost + servicesCost + fuelCost + expensesCost + documentsCost
        
        // Calculate actual mileage range from filtered data
        val allMileages = buildList {
            addAll(breakdowns.map { it.breakdownMileage })
            addAll(consumables.map { it.installationMileage })
            addAll(parts.map { it.installMileage })
            addAll(refuelings.map { it.mileage })
            addAll(expenses.map { it.mileage })
        }
        
        val actualMileage = if (allMileages.isNotEmpty()) {
            val maxMileage = allMileages.maxOrNull() ?: 0
            val minMileage = allMileages.minOrNull() ?: 0
            maxMileage - minMileage
        } else {
            car.currentMileage // Fallback to total mileage if no data
        }
        
        val costPerKm = if (actualMileage > 0) {
            costForKmCalculation / actualMileage
        } else 0.0
        
        // Calculate average km per day and month
        val carAgeInDays = if (car.purchaseDate != null) {
            // Use purchase date if available
            ChronoUnit.DAYS.between(
                DateUtils.toLocalDate(car.purchaseDate),
                LocalDate.now()
            ).toDouble()
        } else {
            // Otherwise use car creation date in the app
            ChronoUnit.DAYS.between(
                DateUtils.toLocalDate(car.createdAt),
                LocalDate.now()
            ).toDouble()
        }
        
        // Calculate pробег since purchase/creation
        val mileageSincePurchase = if (car.purchaseMileage != null) {
            car.currentMileage - car.purchaseMileage
        } else {
            car.currentMileage
        }
        
        val averageKmPerDay = if (carAgeInDays > 0) mileageSincePurchase / carAgeInDays else 0.0
        val averageKmPerMonth = averageKmPerDay * 30.0
        
        // Find most expensive month
        val mostExpensiveMonth = findMostExpensiveMonth(breakdowns, consumables, parts, accidents, refuelings, expenses, documents, fines, tolls)
        
        // Cost distribution
        val costDistribution = buildList {
            if (toCost > 0) {
                add(CostDistributionItem(
                    category = "ТО",
                    amount = toCost,
                    percentage = (toCost / totalCost * 100).toFloat()
                ))
            }
            if (repairsCost > 0) {
                add(CostDistributionItem(
                    category = "Ремонты",
                    amount = repairsCost,
                    percentage = (repairsCost / totalCost * 100).toFloat()
                ))
            }
            if (modificationsCost > 0) {
                add(CostDistributionItem(
                    category = "Тюнинг",
                    amount = modificationsCost,
                    percentage = (modificationsCost / totalCost * 100).toFloat()
                ))
            }
            if (servicesCost > 0) {
                add(CostDistributionItem(
                    category = "Услуги сервисов",
                    amount = servicesCost,
                    percentage = (servicesCost / totalCost * 100).toFloat()
                ))
            }
            if (fuelCost > 0) {
                add(CostDistributionItem(
                    category = "Топливо",
                    amount = fuelCost,
                    percentage = (fuelCost / totalCost * 100).toFloat()
                ))
            }
            if (expensesCost > 0) {
                add(CostDistributionItem(
                    category = "Прочие расходы",
                    amount = expensesCost,
                    percentage = (expensesCost / totalCost * 100).toFloat()
                ))
            }
            if (documentsCost > 0) {
                add(CostDistributionItem(
                    category = "Страховка и налоги",
                    amount = documentsCost,
                    percentage = (documentsCost / totalCost * 100).toFloat()
                ))
            }
            if (finesCost > 0) {
                add(CostDistributionItem(
                    category = "Штрафы",
                    amount = finesCost,
                    percentage = (finesCost / totalCost * 100).toFloat()
                ))
            }
            if (tollsCost > 0) {
                add(CostDistributionItem(
                    category = "Платные дороги",
                    amount = tollsCost,
                    percentage = (tollsCost / totalCost * 100).toFloat()
                ))
            }
            if (accidentsCost > 0) {
                add(CostDistributionItem(
                    category = "ДТП",
                    amount = accidentsCost,
                    percentage = (accidentsCost / totalCost * 100).toFloat()
                ))
            }
        }
        
        // Cost trend (по месяцам)
        val costTrend = calculateCostTrend(breakdowns, consumables, parts, accidents, refuelings, expenses, documents, fines, tolls, allPeriods, groupingType)
        
        // Определяем, нужно ли скрыть метрику км/день
        val shouldHideKmPerDay = when (mileageFilter) {
            is MileageFilter.CustomRange -> true  // Скрываем для CustomRange
            is MileageFilter.Last10k -> true       // Скрываем для Last10k
            is MileageFilter.AllMileage -> false   // Показываем для AllMileage
        }
        
        return GeneralStatistics(
            totalCost = totalCost,
            costPerKm = costPerKm,
            averageKmPerDay = averageKmPerDay,
            averageKmPerMonth = averageKmPerMonth,
            mostExpensiveMonth = mostExpensiveMonth,
            needsPurchaseDateInfo = car.purchaseDate == null,
            shouldHideKmPerDay = shouldHideKmPerDay,
            costDistribution = costDistribution,
            costTrend = costTrend
        )
    }
    
    // Вспомогательная функция для получения ключа группировки
    private fun getGroupKey(date: LocalDate, groupingType: StatisticsGrouping, allPeriods: List<LocalDate>): LocalDate {
        return when (groupingType) {
            StatisticsGrouping.BY_DAY, StatisticsGrouping.BY_DATE -> date
            StatisticsGrouping.BY_WEEK_TWO_WEEKS -> {
                // Находим ближайший период (начало недели)
                val weekStart = date.minusDays(date.dayOfWeek.value.toLong() - 1)
                allPeriods.minByOrNull { Math.abs(ChronoUnit.DAYS.between(it, weekStart)) } ?: weekStart
            }
            StatisticsGrouping.BY_WEEK_MONTH -> {
                // Находим начало недели
                val weekStart = date.minusDays(date.dayOfWeek.value.toLong() - 1)
                allPeriods.minByOrNull { Math.abs(ChronoUnit.DAYS.between(it, weekStart)) } ?: weekStart
            }
            StatisticsGrouping.BY_MONTH, StatisticsGrouping.BY_MONTH_YEAR -> {
                // Первое число месяца
                date.withDayOfMonth(1)
            }
            StatisticsGrouping.BY_TWO_MONTHS -> {
                // Находим ближайший период (начало 2-месячного блока)
                val monthStart = date.withDayOfMonth(1)
                allPeriods.minByOrNull { Math.abs(ChronoUnit.MONTHS.between(it, monthStart)) } ?: monthStart
            }
            StatisticsGrouping.BY_FOUR_MONTHS -> {
                // Находим ближайший период (начало 4-месячного блока)
                val monthStart = date.withDayOfMonth(1)
                allPeriods.minByOrNull { Math.abs(ChronoUnit.MONTHS.between(it, monthStart)) } ?: monthStart
            }
        }
    }
    
    private fun findMostExpensiveMonth(
        breakdowns: List<Breakdown>,
        consumables: List<Consumable>,
        parts: List<Part>,
        accidents: List<Accident>,
        refuelings: List<Refueling>,
        expenses: List<Expense>,
        documents: List<CarDocument>,
        fines: List<Fine>,
        tolls: List<TollPayment>
    ): String? {
        // Group all costs by month
        val monthlyCosts = mutableMapOf<String, Double>()
        
        breakdowns.forEach { breakdown ->
            val date = DateUtils.toLocalDate(breakdown.breakdownDate)
            val monthKey = "${date.year}-${date.monthValue}"
            // Use totalCost which includes both parts and service
            monthlyCosts[monthKey] = (monthlyCosts[monthKey] ?: 0.0) + breakdown.totalCost
        }
        
        // Только отдельные расходники: стоимость расходников ТО уже в totalCost события выше,
        // раньше она прибавлялась второй раз и «самым дорогим» становился месяц с ТО
        consumables.filter { it.linkedMaintenanceId == null }.forEach { consumable ->
            val date = DateUtils.toLocalDate(consumable.installationDate)
            val monthKey = "${date.year}-${date.monthValue}"
            monthlyCosts[monthKey] = (monthlyCosts[monthKey] ?: 0.0) + consumable.standaloneCost()
        }
        
        parts.forEach { part ->
            val date = DateUtils.toLocalDate(part.installDate)
            val monthKey = "${date.year}-${date.monthValue}"
            // Count standalone parts (part price + service price for installation)
            monthlyCosts[monthKey] = (monthlyCosts[monthKey] ?: 0.0) + part.price + (part.servicePrice ?: 0.0)
        }
        
        accidents.forEach { accident ->
            val date = DateUtils.toLocalDate(accident.date)
            val monthKey = "${date.year}-${date.monthValue}"
            monthlyCosts[monthKey] = (monthlyCosts[monthKey] ?: 0.0) + accident.netCost
        }
        
        refuelings.forEach { refueling ->
            val date = DateUtils.toLocalDate(refueling.date)
            val monthKey = "${date.year}-${date.monthValue}"
            monthlyCosts[monthKey] = (monthlyCosts[monthKey] ?: 0.0) + (refueling.totalCost ?: 0.0)
        }
        
        expenses.forEach { expense ->
            val date = DateUtils.toLocalDate(expense.date)
            val monthKey = "${date.year}-${date.monthValue}"
            monthlyCosts[monthKey] = (monthlyCosts[monthKey] ?: 0.0) + expense.cost
        }

        documents.forEach { document ->
            val date = DateUtils.toLocalDate(document.startDate ?: document.createdAt)
            val monthKey = "${date.year}-${date.monthValue}"
            monthlyCosts[monthKey] = (monthlyCosts[monthKey] ?: 0.0) + (document.cost ?: 0.0)
        }

        fines.forEach { fine ->
            val date = DateUtils.toLocalDate(fine.date)
            val monthKey = "${date.year}-${date.monthValue}"
            monthlyCosts[monthKey] = (monthlyCosts[monthKey] ?: 0.0) + fine.paidCost
        }

        tolls.forEach { toll ->
            val date = DateUtils.toLocalDate(toll.date)
            val monthKey = "${date.year}-${date.monthValue}"
            monthlyCosts[monthKey] = (monthlyCosts[monthKey] ?: 0.0) + toll.amount
        }

        val maxEntry = monthlyCosts.maxByOrNull { it.value } ?: return null
        val dateParts = maxEntry.key.split("-")
        val year = dateParts[0].toInt()
        val month = dateParts[1].toInt()
        val monthName = LocalDate.of(year, month, 1).month
            .getDisplayName(TextStyle.FULL_STANDALONE, Locale("ru"))
        
        return "$monthName $year"
    }
    
    private fun calculateCostTrend(
        breakdowns: List<Breakdown>,
        consumables: List<Consumable>,
        parts: List<Part>,
        accidents: List<Accident>,
        refuelings: List<Refueling>,
        expenses: List<Expense>,
        documents: List<CarDocument>,
        fines: List<Fine>,
        tolls: List<TollPayment>,
        allPeriods: List<LocalDate>,
        groupingType: StatisticsGrouping
    ): List<CostTrendItem> {
        val periodCosts = mutableMapOf<LocalDate, Double>()
        
        // Aggregate costs by period
        breakdowns.forEach { breakdown ->
            val date = DateUtils.toLocalDate(breakdown.breakdownDate)
            val groupKey = getGroupKey(date, groupingType, allPeriods)
            periodCosts[groupKey] = (periodCosts[groupKey] ?: 0.0) + breakdown.totalCost
        }
        
        // Как и в общей сумме: расходники ТО уже внутри totalCost события — иначе столбики
        // графика складывались в большую сумму, чем «Всего потрачено»
        consumables.filter { it.linkedMaintenanceId == null }.forEach { consumable ->
            val date = DateUtils.toLocalDate(consumable.installationDate)
            val groupKey = getGroupKey(date, groupingType, allPeriods)
            periodCosts[groupKey] = (periodCosts[groupKey] ?: 0.0) + consumable.standaloneCost()
        }
        
        parts.forEach { part ->
            val date = DateUtils.toLocalDate(part.installDate)
            val groupKey = getGroupKey(date, groupingType, allPeriods)
            periodCosts[groupKey] = (periodCosts[groupKey] ?: 0.0) + part.price + (part.servicePrice ?: 0.0)
        }
        
        accidents.forEach { accident ->
            val date = DateUtils.toLocalDate(accident.date)
            val groupKey = getGroupKey(date, groupingType, allPeriods)
            periodCosts[groupKey] = (periodCosts[groupKey] ?: 0.0) + accident.netCost
        }
        
        refuelings.forEach { refueling ->
            val date = DateUtils.toLocalDate(refueling.date)
            val groupKey = getGroupKey(date, groupingType, allPeriods)
            periodCosts[groupKey] = (periodCosts[groupKey] ?: 0.0) + (refueling.totalCost ?: 0.0)
        }
        
        expenses.forEach { expense ->
            val date = DateUtils.toLocalDate(expense.date)
            val groupKey = getGroupKey(date, groupingType, allPeriods)
            periodCosts[groupKey] = (periodCosts[groupKey] ?: 0.0) + expense.cost
        }

        documents.forEach { document ->
            val date = DateUtils.toLocalDate(document.startDate ?: document.createdAt)
            val groupKey = getGroupKey(date, groupingType, allPeriods)
            periodCosts[groupKey] = (periodCosts[groupKey] ?: 0.0) + (document.cost ?: 0.0)
        }

        fines.forEach { fine ->
            val date = DateUtils.toLocalDate(fine.date)
            val groupKey = getGroupKey(date, groupingType, allPeriods)
            periodCosts[groupKey] = (periodCosts[groupKey] ?: 0.0) + fine.paidCost
        }

        tolls.forEach { toll ->
            val date = DateUtils.toLocalDate(toll.date)
            val groupKey = getGroupKey(date, groupingType, allPeriods)
            periodCosts[groupKey] = (periodCosts[groupKey] ?: 0.0) + toll.amount
        }

        // Заполняем пустые периоды
        val filledData = fillEmptyPeriods(periodCosts, allPeriods, groupingType)
        
        return filledData.mapIndexed { index, item ->
            CostTrendItem(
                date = allPeriods[index],
                amount = item.amount,
                label = item.month
            )
        }
    }
    
    private fun calculateRepairsStatistics(
        breakdowns: List<Breakdown>,
        parts: List<Part>,
        accidents: List<Accident>,
        allPeriods: List<LocalDate>,
        groupingType: StatisticsGrouping
    ): RepairsStatistics? {
        if (breakdowns.isEmpty() && parts.isEmpty() && accidents.isEmpty()) return null
        
        // Calculate totals (avoid duplication: breakdowns already include parts costs)
        val breakdownsCost = breakdowns.sumOf { it.totalCost }
        // Standalone parts only (not included in breakdowns)
        val partsCost = parts.sumOf { it.price + (it.servicePrice ?: 0.0) }
        val accidentsCost = accidents.sumOf { it.netCost }
        val totalRepairsCost = breakdownsCost + partsCost + accidentsCost
        val repairsCount = breakdowns.size + parts.size + accidents.size
        val averageRepairCost = if (repairsCount > 0) totalRepairsCost / repairsCount else 0.0
        
        // Period-based repair costs
        val periodRepairCosts = mutableMapOf<LocalDate, Double>()
        
        breakdowns.forEach { breakdown ->
            val date = DateUtils.toLocalDate(breakdown.breakdownDate)
            val groupKey = getGroupKey(date, groupingType, allPeriods)
            periodRepairCosts[groupKey] = (periodRepairCosts[groupKey] ?: 0.0) + breakdown.totalCost
        }
        
        parts.forEach { part ->
            val date = DateUtils.toLocalDate(part.installDate)
            val groupKey = getGroupKey(date, groupingType, allPeriods)
            periodRepairCosts[groupKey] = (periodRepairCosts[groupKey] ?: 0.0) + part.price + (part.servicePrice ?: 0.0)
        }
        
        accidents.forEach { accident ->
            val date = DateUtils.toLocalDate(accident.date)
            val groupKey = getGroupKey(date, groupingType, allPeriods)
            periodRepairCosts[groupKey] = (periodRepairCosts[groupKey] ?: 0.0) + accident.netCost
        }
        
        // Заполняем пустые периоды
        val monthlyCostItems = fillEmptyPeriods(periodRepairCosts, allPeriods, groupingType)
        
        // Parts vs Labor distribution
        // Note: 'parts' here only contains standalone parts (not from breakdowns, already filtered)
        // breakdown.partsCost already includes cost of parts installed through breakdowns
        val totalPartsCost = breakdowns.sumOf { breakdown ->
            breakdown.partsCost
        } + parts.sumOf { it.price }
        val totalLaborCost = breakdowns.sumOf { it.serviceCost ?: 0.0 } + parts.sumOf { it.servicePrice ?: 0.0 }
        val total = totalPartsCost + totalLaborCost
        
        val partsVsLabor = buildList {
            if (totalPartsCost > 0) {
                add(CostDistributionItem(
                    category = "Запчасти",
                    amount = totalPartsCost,
                    percentage = (totalPartsCost / total * 100).toFloat()
                ))
            }
            if (totalLaborCost > 0) {
                add(CostDistributionItem(
                    category = "Работа",
                    amount = totalLaborCost,
                    percentage = (totalLaborCost / total * 100).toFloat()
                ))
            }
        }
        
        // Maintenance type distribution (Ремонт/ТО/Тюнинг) - только запчасти, БЕЗ услуг
        val maintenanceTypeDistribution = buildList {
            val repairCost = breakdowns.filter { 
                it.maintenanceType?.let { type -> 
                    com.carlog.domain.model.MaintenanceType.fromString(type) == com.carlog.domain.model.MaintenanceType.REPAIR 
                } ?: true // Старые записи без типа считаем ремонтами
            }.sumOf { it.partsCost }
            
            val serviceCost = breakdowns.filter { 
                it.maintenanceType?.let { type -> 
                    com.carlog.domain.model.MaintenanceType.fromString(type) == com.carlog.domain.model.MaintenanceType.SCHEDULED_SERVICE 
                } ?: false
            }.sumOf { it.partsCost }
            
            val modificationCost = breakdowns.filter { 
                it.maintenanceType?.let { type -> 
                    com.carlog.domain.model.MaintenanceType.fromString(type) == com.carlog.domain.model.MaintenanceType.MODIFICATION 
                } ?: false
            }.sumOf { it.partsCost }
            
            // Total только для запчастей (для процентов)
            val partsOnlyTotal = repairCost + serviceCost + modificationCost
            
            if (repairCost > 0) {
                add(CostDistributionItem(
                    category = "Ремонт",
                    amount = repairCost,
                    percentage = if (partsOnlyTotal > 0) (repairCost / partsOnlyTotal * 100).toFloat() else 0f
                ))
            }
            if (serviceCost > 0) {
                add(CostDistributionItem(
                    category = "ТО",
                    amount = serviceCost,
                    percentage = if (partsOnlyTotal > 0) (serviceCost / partsOnlyTotal * 100).toFloat() else 0f
                ))
            }
            if (modificationCost > 0) {
                add(CostDistributionItem(
                    category = "Тюнинг",
                    amount = modificationCost,
                    percentage = if (partsOnlyTotal > 0) (modificationCost / partsOnlyTotal * 100).toFloat() else 0f
                ))
            }
        }
        
        return RepairsStatistics(
            totalRepairsCost = totalRepairsCost,
            repairsCount = repairsCount,
            averageRepairCost = averageRepairCost,
            monthlyRepairCosts = monthlyCostItems,
            partsVsLaborDistribution = partsVsLabor,
            maintenanceTypeDistribution = maintenanceTypeDistribution
        )
    }
    
    private fun calculateConsumablesStatistics(allConsumables: List<Consumable>): ConsumablesStatistics? {
        // Все расходники учитываются (включая добавленные через ТО), кроме разовых позиций
        // «Другое»: у них нет ни категории, ни интервалов — их деньги уже посчитаны в «ТО»
        val consumables = allConsumables.filter { it.category != ConsumableCategories.OTHER }
        if (consumables.isEmpty()) return null
        
        val totalCost = consumables.sumOf { it.cost ?: 0.0 }
        
        // Calculate average maintenance cost (for standard consumables only)
        val standardConsumables = consumables.filter { consumable ->
            ConsumableCategories.STANDARD_CATEGORIES.contains(consumable.category) 
        }
        
        // Средняя стоимость ТО без учета работ сервисов (только запчасти)
        val averageMaintenanceCost = if (standardConsumables.isNotEmpty()) {
            standardConsumables.sumOf { it.cost ?: 0.0 } / standardConsumables.size
        } else 0.0
        
        // Средняя стоимость ТО с учетом работ сервисов (запчасти + сервис)
        val averageMaintenanceCostWithService = if (standardConsumables.isNotEmpty()) {
            standardConsumables.sumOf { (it.cost ?: 0.0) + (it.serviceCost ?: 0.0) } / standardConsumables.size
        } else 0.0
        
        // Category spending
        val categorySpending = consumables
            .groupBy { it.category }
            .map { (category, items) ->
                MonthlyCostItem(
                    month = category, // Using month field for category name
                    amount = items.sumOf { it.cost ?: 0.0 }
                )
            }
            .sortedByDescending { it.amount }
        
        // Category distribution
        val categoryDistribution = consumables
            .groupBy { it.category }
            .map { (category, items) ->
                val amount = items.sumOf { it.cost ?: 0.0 }
                CostDistributionItem(
                    category = category,
                    amount = amount,
                    // Стоимость расходника необязательна: если она нигде не указана,
                    // без проверки получалось 0/0 = NaN и в UI выводилось «NaN%»
                    percentage = if (totalCost > 0) (amount / totalCost * 100).toFloat() else 0f
                )
            }
            .sortedByDescending { it.amount }
        
        // Average per category
        val averagePerCategory = consumables
            .groupBy { it.category }
            .map { (category, items) ->
                CategoryAverageItem(
                    category = category,
                    average = items.sumOf { it.cost ?: 0.0 } / items.size,
                    count = items.size
                )
            }
            .sortedBy { it.category }
        
        return ConsumablesStatistics(
            averageMaintenanceCost = averageMaintenanceCost,
            averageMaintenanceCostWithService = averageMaintenanceCostWithService,
            totalConsumablesCost = totalCost,
            categorySpending = categorySpending,
            categoryDistribution = categoryDistribution,
            averagePerCategory = averagePerCategory
        )
    }
    
    private fun calculateFuelStatistics(refuelings: List<Refueling>, car: Car?, allPeriods: List<LocalDate>, groupingType: StatisticsGrouping): FuelStatistics? {
        if (refuelings.isEmpty()) return null
        
        // Бензин / Газ / Дизель / Электро: все АИ — одна группа
        val refuelingsByType = refuelings.groupBy { FuelConsumptionCalculator.fuelGroup(it.fuelType) }

        // Средний расход и пробег на баке — общим расчётом с экраном заправок. Точка отсчёта
        // ограничивает только расход: литры и деньги остаются за всю историю
        val summaries = FuelConsumptionCalculator.summarize(refuelings, car).associateBy { it.group }
        val consumptionSince = FuelConsumptionCalculator.consumptionSince(refuelings)

        // Calculate statistics for each fuel type
        val fuelTypeStatistics = refuelingsByType.map { (fuelType, typeRefuelings) ->
            // Calculate total cost for this fuel type
            val totalCost = typeRefuelings.sumOf { it.totalCost ?: 0.0 }
            
            // Calculate total liters for this fuel type
            val totalLiters = typeRefuelings.sumOf { it.liters }
            
            // Period-based liters consumption for this fuel type
            val periodLiters = typeRefuelings
                .groupBy { refueling ->
                    val date = DateUtils.toLocalDate(refueling.date)
                    getGroupKey(date, groupingType, allPeriods)
                }
                .mapValues { (_, refuelingsInGroup) ->
                    refuelingsInGroup.sumOf { it.liters }
                }
            
            val monthlyLiters = fillEmptyPeriods(periodLiters, allPeriods, groupingType)
            
            FuelTypeStatistics(
                fuelType = fuelType,
                summary = summaries.getValue(fuelType),
                totalCost = totalCost,
                totalLiters = totalLiters,
                monthlyLiters = monthlyLiters
            )
        }.sortedByDescending { it.totalCost }
        
        // Calculate total fuel cost (all types)
        val totalFuelCost = refuelings.sumOf { it.totalCost ?: 0.0 }
        
        // Period-based fuel costs (all types combined)
        val periodFuelCosts = refuelings
            .groupBy { refueling ->
                val date = DateUtils.toLocalDate(refueling.date)
                getGroupKey(date, groupingType, allPeriods)
            }
            .mapValues { (_, refuelingsInGroup) ->
                refuelingsInGroup.sumOf { it.totalCost ?: 0.0 }
            }
        
        val monthlyFuelCosts = fillEmptyPeriods(periodFuelCosts, allPeriods, groupingType)
        
        return FuelStatistics(
            fuelTypes = fuelTypeStatistics,
            totalFuelCost = totalFuelCost,
            monthlyFuelCosts = monthlyFuelCosts,
            consumptionSince = consumptionSince
        )
    }

    private fun calculateExpensesStatistics(expenses: List<Expense>, allPeriods: List<LocalDate>, groupingType: StatisticsGrouping): ExpensesStatistics? {
        if (expenses.isEmpty()) return null
        
        val totalCost = expenses.sumOf { it.cost }
        
        // Category distribution
        val categoryDistribution = expenses
            .groupBy { it.category }
            .map { (category, items) ->
                val amount = items.sumOf { it.cost }
                CostDistributionItem(
                    category = category,
                    // Все расходы могут быть с нулевой стоимостью — не делим 0 на 0
                    percentage = if (totalCost > 0) (amount / totalCost * 100).toFloat() else 0f,
                    amount = amount
                )
            }
            .sortedByDescending { it.amount }
        
        // Monthly expenses
        val periodExpenses = expenses
            .groupBy { expense ->
                val date = DateUtils.toLocalDate(expense.date)
                getGroupKey(date, groupingType, allPeriods)
            }
            .mapValues { (_, expensesInGroup) ->
                expensesInGroup.sumOf { it.cost }
            }
        
        val monthlyExpenses = fillEmptyPeriods(periodExpenses, allPeriods, groupingType)
        
        // Top categories
        val topCategories = expenses
            .groupBy { it.category }
            .map { (category, items) ->
                CategoryTotalItem(
                    category = category,
                    amount = items.sumOf { it.cost }
                )
            }
            .sortedByDescending { it.amount }
            .take(5)
        
        return ExpensesStatistics(
            totalExpensesCost = totalCost,
            categoryDistribution = categoryDistribution,
            monthlyExpenses = monthlyExpenses,
            topCategories = topCategories
        )
    }

    /** Деньги отдельного расходника: сам расходник и работа сервиса по нему */
    private fun Consumable.standaloneCost(): Double = (cost ?: 0.0) + (serviceCost ?: 0.0)
}
