package com.carlog.presentation.screens.report

import com.carlog.util.formatVolume
import com.carlog.util.StoredValues
import com.carlog.domain.model.AccidentSeverity
import androidx.annotation.StringRes
import com.carlog.R
import com.carlog.domain.model.DocumentTypes
import kotlin.math.roundToInt
import com.carlog.domain.model.WheelRules
import com.carlog.data.preferences.Currency
import com.carlog.domain.model.Accident
import com.carlog.domain.model.Breakdown
import com.carlog.domain.model.CarStatistics
import com.carlog.domain.model.ConsumableCategories
import com.carlog.domain.model.CostDistributionItem
import com.carlog.domain.model.EventComposition
import com.carlog.domain.model.MaintenanceType
import com.carlog.domain.model.MonthlyCostItem
import com.carlog.domain.model.OilVolumeUnit
import com.carlog.domain.model.FuelConsumptionCalculator
import com.carlog.domain.model.Part
import com.carlog.domain.model.QuantityPrice
import com.carlog.domain.model.netCost
import com.carlog.presentation.screens.statistics.StatisticsSource
import com.carlog.util.ConsumableStatus
import com.carlog.util.DateUtils
import com.carlog.util.formatCurrency
import com.carlog.util.formatNumber
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Строки ресурсов на языке приложения. В тестах — заглушка, возвращающая id и аргументы */
fun interface ReportStrings {
    fun get(@StringRes id: Int, vararg args: Any): String
}

/**
 * Собирает содержимое отчёта из записей машины и уже посчитанной статистики.
 *
 * Статистику здесь не пересчитываем: её даёт `StatisticsCalculator` по тому же запросу,
 * что и экран, — иначе цифры отчёта и экрана могли бы разойтись. Журналы (списки записей)
 * фильтруются тем же диапазоном.
 *
 * Чистый класс без Android: что попало в отчёт и с какими суммами, проверяют тесты.
 */
class ReportComposer(
    private val strings: ReportStrings,
    private val currency: Currency,
    private val today: LocalDate,
    // Единица расхода масла из настроек — как на экранах; в данных всё в литрах
    private val oilUnit: OilVolumeUnit = OilVolumeUnit.LITERS
) {
    private val dateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    fun compose(
        source: StatisticsSource,
        statistics: CarStatistics,
        options: ReportOptions
    ): ReportDocument {
        val car = source.car
        val carName = car?.let { listOfNotNull(it.brand, it.model, it.year?.toString()).joinToString(" ") } ?: ""
        val blocks = mutableListOf<ReportBlock>()
        val index = EventIndex(source)

        // Порядок модулей — порядок перечисления, а не порядок отметок: так одинаковый набор
        // модулей всегда даёт одинаковый документ
        ReportSection.entries.filter { it in options.sections }.forEach { section ->
            if (!section.hasMileage && options.range is ReportRange.Mileage) {
                blocks += ReportBlock.SectionTitle(sectionTitle(section))
                blocks += ReportBlock.Note(s(R.string.report_note_no_mileage))
                return@forEach
            }
            when (section) {
                ReportSection.CAR_INFO -> carInfo(source, blocks)
                ReportSection.STATS_GENERAL -> generalStats(statistics, options, blocks)
                ReportSection.STATS_FUEL -> fuelStats(statistics, blocks)
                ReportSection.STATS_REPAIRS -> repairsStats(statistics, options, blocks)
                ReportSection.STATS_EXPENSES -> expensesStats(statistics, blocks)
                ReportSection.STATS_CONSUMABLES -> consumablesStats(statistics, blocks)
                ReportSection.LIST_MAINTENANCE -> maintenanceList(source, index, options, blocks)
                ReportSection.LIST_REPAIRS -> repairsList(source, index, options, blocks)
                ReportSection.LIST_ACCIDENTS -> accidentsList(source, options, blocks)
                ReportSection.LIST_PARTS -> partsList(source, options, blocks)
                ReportSection.LIST_CONSUMABLES -> consumablesList(source, blocks)
                ReportSection.LIST_REFUELINGS -> refuelingsList(source, options, blocks)
                ReportSection.LIST_EXPENSES -> expensesList(source, options, blocks)
                ReportSection.LIST_DOCUMENTS -> documentsList(source, options, blocks)
                ReportSection.LIST_FINES_TOLLS -> finesTollsList(source, options, blocks)
            }
        }

        return ReportDocument(
            title = s(R.string.report_title),
            subtitle = listOf(carName, rangeText(options.range), s(R.string.report_created, date(today)))
                .filter { it.isNotBlank() }
                .joinToString(" · "),
            footer = listOf("Car Log", carName, date(today)).filter { it.isNotBlank() }.joinToString(" · "),
            blocks = blocks
        )
    }

    fun sectionTitle(section: ReportSection): String = s(section.titleRes)

    fun rangeText(range: ReportRange): String = when (range) {
        ReportRange.AllTime -> s(R.string.report_range_all_time)
        is ReportRange.Dates -> s(R.string.report_range_dates, date(range.from), date(range.to))
        is ReportRange.Mileage -> s(R.string.report_range_mileage, formatNumber(range.from), formatNumber(range.to))
    }

    // region модули: автомобиль и статистика

    private fun carInfo(source: StatisticsSource, blocks: MutableList<ReportBlock>) {
        val car = source.car ?: return
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.CAR_INFO))
        val engine = listOfNotNull(
            car.engineModel,
            car.engineVolume?.let { s(R.string.report_engine_volume, formatNumber(it)) }
        ).joinToString(", ")
        val fuel = if (car.hasGasEquipment && car.gasType != null) "${stored(car.fuelType)} + ${stored(car.gasType)}" else stored(car.fuelType)
        blocks += ReportBlock.KeyValues(
            listOfNotNull(
                s(R.string.report_car_model) to "${car.brand} ${car.model}",
                car.year?.let { s(R.string.report_car_year) to it.toString() },
                car.licensePlate?.takeIf { it.isNotBlank() }?.let { s(R.string.report_car_plate) to it },
                car.vin?.takeIf { it.isNotBlank() }?.let { s(R.string.report_car_vin) to it },
                engine.takeIf { it.isNotBlank() }?.let { s(R.string.report_car_engine) to it },
                car.transmissionType?.takeIf { it.isNotBlank() }?.let { s(R.string.report_car_transmission) to stored(it) },
                car.driveType?.takeIf { it.isNotBlank() }?.let { s(R.string.report_car_drive) to stored(it) },
                car.bodyType?.takeIf { it.isNotBlank() }?.let { s(R.string.report_car_body) to stored(it) },
                car.color?.takeIf { it.isNotBlank() }?.let { s(R.string.report_car_color) to it },
                s(R.string.report_car_fuel) to fuel,
                s(R.string.report_car_mileage) to km(car.currentMileage),
                car.purchaseDate?.let { s(R.string.report_car_purchase_date) to date(it) },
                car.purchaseMileage?.let { s(R.string.report_car_purchase_mileage) to km(it) }
            )
        )
    }

    private fun generalStats(statistics: CarStatistics, options: ReportOptions, blocks: MutableList<ReportBlock>) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.STATS_GENERAL))
        val general = statistics.general
        if (general == null) {
            blocks += ReportBlock.Note(s(R.string.report_note_no_data))
            return
        }
        val showsAverageKm = !general.shouldHideKmPerDay && !general.needsPurchaseDateInfo
        blocks += ReportBlock.KeyValues(
            listOfNotNull(
                s(R.string.report_total_spent) to money(general.totalCost),
                s(R.string.report_cost_per_km) to (if (general.costPerKm > 0) money(general.costPerKm) else "—"),
                // Без даты покупки средний пробег выдуман: дней владения никто не знает
                if (!general.shouldHideKmPerDay && general.needsPurchaseDateInfo) {
                    s(R.string.report_km_per_day) to s(R.string.stats_no_purchase_date)
                } else null,
                if (showsAverageKm) {
                    s(R.string.report_km_per_day) to (if (general.averageKmPerDay > 0) s(R.string.report_km_value, formatNumber(general.averageKmPerDay)) else "—")
                } else null,
                if (showsAverageKm) {
                    s(R.string.report_km_per_month) to (if (general.averageKmPerMonth > 0) s(R.string.report_km_value, formatNumber(general.averageKmPerMonth)) else "—")
                } else null,
                general.mostExpensiveMonth?.let { s(R.string.report_most_expensive_month) to it }
            )
        )
        blocks += ReportBlock.Note(
            s(if (options.includeAccidentsInStatistics) R.string.report_note_accidents_included else R.string.report_note_accidents_excluded)
        )
        pie(R.string.report_chart_distribution, general.costDistribution, blocks)
        bars(R.string.report_chart_trend, general.costTrend.map { ChartPoint(it.label, it.amount) }, blocks)
    }

    private fun fuelStats(statistics: CarStatistics, blocks: MutableList<ReportBlock>) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.STATS_FUEL))
        val fuel = statistics.fuel
        if (fuel == null) {
            blocks += ReportBlock.Note(s(R.string.report_note_no_data))
            return
        }
        blocks += ReportBlock.KeyValues(listOf(s(R.string.report_fuel_total) to money(fuel.totalFuelCost)))
        fuel.consumptionSince?.let { blocks += ReportBlock.Note(s(R.string.report_fuel_since, date(it))) }
        fuel.fuelTypes.forEach { type ->
            val unit = stored(type.summary.unit)
            // «Бака» у батареи нет — подписи те же, что на экране
            val rangeLabel = when (type.summary.group) {
                FuelConsumptionCalculator.ELECTRIC -> R.string.fuel_range_battery
                FuelConsumptionCalculator.GAS -> R.string.fuel_range_gas_tank
                else -> R.string.report_fuel_range
            }
            blocks += ReportBlock.Subtitle(stored(type.fuelType))
            blocks += ReportBlock.KeyValues(
                listOfNotNull(
                    // Как на экране: с погрешностью, а слишком неточный — прочерком
                    s(R.string.report_fuel_consumption) to (type.summary.consumption?.takeIf { !it.isTooUncertain }?.let {
                        val error = it.errorPer100Km?.let { e -> " ± ${formatNumber(e)}" }.orEmpty()
                        (if (it.isApproximate) "≈ " else "") +
                            s(R.string.report_per_100_km, formatNumber(it.per100Km) + error, unit)
                    } ?: "—"),
                    type.summary.rangeKm?.let { s(rangeLabel) to km(it.roundToInt()) },
                    s(R.string.report_fuel_volume) to "${formatNumber(type.totalLiters)} $unit",
                    s(R.string.report_fuel_cost) to money(type.totalCost)
                )
            )
            bars(
                R.string.report_chart_fuel_volume,
                type.monthlyLiters.toPoints(),
                blocks,
                arg = unit,
                format = { "${formatNumber(it)} $unit" }
            )
        }
        bars(R.string.report_chart_fuel_cost, fuel.monthlyFuelCosts.toPoints(), blocks)
    }

    private fun repairsStats(statistics: CarStatistics, options: ReportOptions, blocks: MutableList<ReportBlock>) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.STATS_REPAIRS))
        val repairs = statistics.repairs
        if (repairs == null) {
            blocks += ReportBlock.Note(s(R.string.report_note_no_data))
            return
        }
        blocks += ReportBlock.KeyValues(
            listOf(
                s(R.string.report_repairs_total) to money(repairs.totalRepairsCost),
                s(R.string.report_repairs_count) to repairs.repairsCount.toString(),
                s(R.string.report_repairs_average) to money(repairs.averageRepairCost)
            )
        )
        if (!options.includeAccidentsInStatistics) {
            blocks += ReportBlock.Note(s(R.string.report_note_accidents_excluded))
        }
        pie(R.string.report_chart_parts_vs_labor, repairs.partsVsLaborDistribution, blocks)
        pie(R.string.report_chart_maintenance_types, repairs.maintenanceTypeDistribution, blocks)
        bars(R.string.report_chart_repairs_trend, repairs.monthlyRepairCosts.toPoints(), blocks)
    }

    private fun expensesStats(statistics: CarStatistics, blocks: MutableList<ReportBlock>) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.STATS_EXPENSES))
        val expenses = statistics.expenses
        if (expenses == null) {
            blocks += ReportBlock.Note(s(R.string.report_note_no_data))
            return
        }
        blocks += ReportBlock.KeyValues(listOf(s(R.string.report_expenses_total) to money(expenses.totalExpensesCost)))
        pie(R.string.report_chart_distribution, expenses.categoryDistribution, blocks)
        bars(R.string.report_chart_expenses_trend, expenses.monthlyExpenses.toPoints(), blocks)
    }

    private fun consumablesStats(statistics: CarStatistics, blocks: MutableList<ReportBlock>) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.STATS_CONSUMABLES))
        val oil = statistics.oil
        val consumables = statistics.consumables
        if (oil == null && consumables == null) {
            blocks += ReportBlock.Note(s(R.string.report_note_no_data))
            return
        }
        if (oil != null) {
            blocks += ReportBlock.Subtitle(s(R.string.oil_consumption_title))
            blocks += ReportBlock.KeyValues(
                listOfNotNull(
                    s(R.string.oil_consumption_overall) to (oil.overallPer1000Km?.let {
                        (if (oil.overallIsApproximate) "≈ " else "") + oilPer1000(it)
                    } ?: "—"),
                    oil.current?.let { current ->
                        s(R.string.oil_consumption_current) to (current.per1000Km?.let {
                            (if (current.isApproximate) "≈ " else "") + oilPer1000(it)
                        } ?: "—")
                    }
                )
            )
            blocks += ReportBlock.Note(s(R.string.report_note_oil_all_time))
        }
        if (consumables != null) {
            blocks += ReportBlock.KeyValues(
                listOf(
                    s(R.string.report_consumables_total) to money(consumables.totalConsumablesCost),
                    s(R.string.report_consumables_average) to money(consumables.averageMaintenanceCost),
                    s(R.string.report_consumables_average_service) to money(consumables.averageMaintenanceCostWithService)
                )
            )
            pie(R.string.report_chart_distribution, consumables.categoryDistribution, blocks)
            if (consumables.averagePerCategory.isNotEmpty()) {
                blocks += ReportBlock.Table(
                    headers = listOf(
                        s(R.string.report_col_category),
                        s(R.string.report_col_replacements),
                        s(R.string.report_col_average)
                    ),
                    weights = listOf(3f, 1f, 1.5f),
                    rows = consumables.averagePerCategory.map {
                        listOf(stored(it.category), it.count.toString(), money(it.average))
                    },
                    alignEnd = setOf(1, 2)
                )
            }
        }
    }

    // endregion

    // region модули: журналы

    /**
     * ТО — события с расходниками (или с типом «ТО» без единой позиции). Событие, в котором
     * были и ТО, и ремонт, есть и здесь, и в ремонтах: делить его стоимость работ не на чем.
     */
    private fun maintenanceList(
        source: StatisticsSource,
        index: EventIndex,
        options: ReportOptions,
        blocks: MutableList<ReportBlock>
    ) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.LIST_MAINTENANCE))
        val events = eventsInRange(source, options.range)
            .filter { MaintenanceType.SCHEDULED_SERVICE in index.typesOf(it) }
        if (events.isEmpty()) {
            blocks += ReportBlock.Note(s(R.string.report_note_empty))
            return
        }
        blocks += ReportBlock.Table(
            headers = listOf(
                s(R.string.report_col_date), s(R.string.report_col_mileage),
                s(R.string.report_col_work), s(R.string.report_col_service), s(R.string.report_col_cost)
            ),
            weights = listOf(1.1f, 1f, 3.6f, 1.5f, 1.3f),
            rows = events.map { event ->
                val lines = buildList {
                    add(event.title)
                    index.consumablesOf(event).forEach { consumable ->
                        add("• " + positionLine(consumable.customName ?: stored(consumable.category), consumable.manufacturer, consumable.cost, consumable.quantity))
                    }
                    // Запчасть, записанная как «ТО» (старые записи): в журнале ремонтов её нет
                    index.partsOf(event)
                        .filter { EventComposition.typeOfPart(it.maintenanceType) == MaintenanceType.SCHEDULED_SERVICE }
                        .forEach { add("• " + positionLine(it.name, it.manufacturer, it.price, it.quantity)) }
                    workLines(event).forEach { add(it) }
                }
                listOf(
                    date(event.breakdownDate),
                    km(event.breakdownMileage),
                    lines.joinToString("\n"),
                    serviceText(event),
                    money(event.totalCost)
                )
            },
            alignEnd = setOf(1, 4),
            footer = listOf(s(R.string.report_total), "", "", "", money(events.sumOf { it.totalCost }))
        )
    }

    private fun repairsList(
        source: StatisticsSource,
        index: EventIndex,
        options: ReportOptions,
        blocks: MutableList<ReportBlock>
    ) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.LIST_REPAIRS))
        val events = eventsInRange(source, options.range).filter { event ->
            index.typesOf(event).any { it == MaintenanceType.REPAIR || it == MaintenanceType.MODIFICATION }
        }
        if (events.isEmpty()) {
            blocks += ReportBlock.Note(s(R.string.report_note_empty))
            return
        }
        blocks += ReportBlock.Table(
            headers = listOf(
                s(R.string.report_col_date), s(R.string.report_col_mileage), s(R.string.report_col_type),
                s(R.string.report_col_work), s(R.string.report_col_cost)
            ),
            weights = listOf(1.1f, 1f, 1.2f, 3.9f, 1.3f),
            rows = events.map { event ->
                val types = index.typesOf(event)
                    .filter { it != MaintenanceType.SCHEDULED_SERVICE }
                    .joinToString(", ") { typeName(it) }
                val lines = buildList {
                    add(event.title)
                    event.brokenPartName?.takeIf { it.isNotBlank() }?.let { add(s(R.string.report_broken_part, it)) }
                    index.partsOf(event).forEach { part ->
                        add("• " + positionLine(part.name, part.manufacturer, part.price, part.quantity))
                    }
                    workLines(event).forEach { add(it) }
                    if (event.isWarrantyRepair) add(s(R.string.report_warranty))
                    serviceText(event).takeIf { it.isNotBlank() }?.let { add(it) }
                }
                listOf(
                    date(event.breakdownDate),
                    km(event.breakdownMileage),
                    types,
                    lines.joinToString("\n"),
                    money(event.totalCost)
                )
            },
            alignEnd = setOf(1, 4),
            footer = listOf(s(R.string.report_total), "", "", "", money(events.sumOf { it.totalCost }))
        )
        // Пояснение одно на оба журнала — после второго из них
        mixedEventsNote(events, index, options, blocks)
    }

    private fun accidentsList(source: StatisticsSource, options: ReportOptions, blocks: MutableList<ReportBlock>) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.LIST_ACCIDENTS))
        val accidents = source.accidents
            .filter { options.range.contains(it.date, it.mileage, today) }
            .sortedBy { it.date }
        if (accidents.isEmpty()) {
            blocks += ReportBlock.Note(s(R.string.report_note_empty))
            return
        }
        blocks += ReportBlock.Table(
            headers = listOf(
                s(R.string.report_col_date), s(R.string.report_col_mileage), s(R.string.report_col_description),
                s(R.string.report_col_accident_costs), s(R.string.report_col_payouts), s(R.string.report_col_net)
            ),
            weights = listOf(1.1f, 1f, 3.1f, 1.3f, 1.3f, 1.3f),
            rows = accidents.map { accident ->
                val lines = listOfNotNull(
                    accident.damageDescription,
                    accident.location?.takeIf { it.isNotBlank() },
                    "${severityName(accident.severity)} · " + s(if (accident.isUserAtFault) R.string.report_at_fault else R.string.report_not_at_fault),
                    // В колонке затрат компенсация сложена с ремонтом — без этой строки
                    // «затраты − выплаты» не сходились бы с итогом на глаз
                    accident.compensationPaid?.takeIf { it > 0 }?.let { s(R.string.report_compensation, money(it)) }
                )
                listOf(
                    date(accident.date),
                    km(accident.mileage),
                    lines.joinToString("\n"),
                    money((accident.repairCost ?: 0.0) + (accident.compensationPaid ?: 0.0)),
                    money(accident.payouts()),
                    money(accident.netCost)
                )
            },
            alignEnd = setOf(1, 3, 4, 5),
            footer = listOf(s(R.string.report_total), "", "", "", "", money(accidents.sumOf { it.netCost }))
        )
        blocks += ReportBlock.Note(s(R.string.report_note_accident_net))
    }

    private fun partsList(source: StatisticsSource, options: ReportOptions, blocks: MutableList<ReportBlock>) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.LIST_PARTS))
        // Скрытые из модуля «Запчасти» (прокладки, клипсы) и в отчёт не идут — как в самом модуле
        val parts = source.parts
            .filter { it.showInPartsList && options.range.contains(it.installDate, it.installMileage, today) }
            .sortedBy { it.installDate }
        if (parts.isEmpty()) {
            blocks += ReportBlock.Note(s(R.string.report_note_empty))
            return
        }
        blocks += ReportBlock.Table(
            headers = listOf(
                s(R.string.report_col_date), s(R.string.report_col_mileage), s(R.string.report_col_part),
                s(R.string.report_col_quantity), s(R.string.report_col_cost), s(R.string.report_col_status)
            ),
            weights = listOf(1.1f, 1f, 3f, 0.7f, 1.3f, 1.8f),
            rows = parts.map { part ->
                listOf(
                    date(part.installDate),
                    km(part.installMileage),
                    listOfNotNull(part.name, part.manufacturer, part.partNumber).filter { it.isNotBlank() }.joinToString("\n"),
                    part.quantity.toString(),
                    money(part.price + (part.servicePrice ?: 0.0)),
                    partStatus(part)
                )
            },
            alignEnd = setOf(1, 3, 4),
            footer = listOf(s(R.string.report_total), "", "", "", money(parts.sumOf { it.price + (it.servicePrice ?: 0.0) }), "")
        )
        blocks += ReportBlock.Note(s(R.string.report_note_parts_in_events))
    }

    /** Текущее состояние расходников — на сегодня, без диапазона: это остаток ресурса, а не траты */
    private fun consumablesList(source: StatisticsSource, blocks: MutableList<ReportBlock>) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.LIST_CONSUMABLES))
        val car = source.car
        val active = source.consumables
            .filter { it.isActive && it.category != ConsumableCategories.OTHER && it.id > 0 }
            .sortedBy { it.category }
        val wheels = car?.let { WheelRules.mountedAsConsumables(source.wheels, it.currentMileage) }.orEmpty()
        if ((active.isEmpty() && wheels.isEmpty()) || car == null) {
            blocks += ReportBlock.Note(s(R.string.report_note_empty))
            return
        }
        val now = DateUtils.endOfDayMillis(today)
        blocks += ReportBlock.Table(
            headers = listOf(
                s(R.string.report_col_category), s(R.string.report_col_installed),
                s(R.string.report_col_interval), s(R.string.report_col_remaining)
            ),
            weights = listOf(2.4f, 1.8f, 1.8f, 1.8f),
            rows = (active.map { Triple(it, it.manufacturer, it.installationDate to it.installationMileage) } +
                wheels.map { Triple(it.forStatus, WheelRules.title(it.item), it.usage.fromDate to it.usage.fromMileage) }
            ).map { (consumable, title, installed) ->
                val status = ConsumableStatus.calculateStatus(consumable, car.currentMileage, now)
                listOf(
                    listOfNotNull(stored(consumable.category), title?.takeIf { it.isNotBlank() }).joinToString("\n"),
                    "${date(installed.first)}\n${km(installed.second)}",
                    listOfNotNull(
                        consumable.replacementIntervalMileage?.let { km(it) },
                        consumable.replacementIntervalDays?.let { s(R.string.report_days, it) }
                    ).joinToString("\n").ifBlank { "—" },
                    listOfNotNull(
                        status.remainingMileage?.let {
                            if (it < 0) s(R.string.report_overdue, km(-it)) else km(it)
                        },
                        status.remainingDays?.let {
                            if (it < 0) s(R.string.report_overdue, s(R.string.report_days, -it)) else s(R.string.report_days, it)
                        }
                    ).joinToString("\n").ifBlank { "—" }
                )
            }
        )
        blocks += ReportBlock.Note(s(R.string.report_note_consumables_today, date(today)))
    }

    private fun refuelingsList(source: StatisticsSource, options: ReportOptions, blocks: MutableList<ReportBlock>) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.LIST_REFUELINGS))
        val refuelings = source.refuelings
            .filter { options.range.contains(it.date, it.mileage, today) }
            .sortedBy { it.date }
        if (refuelings.isEmpty()) {
            blocks += ReportBlock.Note(s(R.string.report_note_empty))
            return
        }
        blocks += ReportBlock.Table(
            headers = listOf(
                s(R.string.report_col_date), s(R.string.report_col_mileage), s(R.string.report_col_fuel),
                s(R.string.report_col_volume), s(R.string.report_col_price), s(R.string.report_col_cost),
                s(R.string.report_col_station)
            ),
            weights = listOf(1.1f, 1f, 1f, 0.9f, 0.9f, 1.2f, 1.7f),
            rows = refuelings.map {
                listOf(
                    date(it.date),
                    km(it.mileage),
                    listOfNotNull(
                        stored(it.fuelType),
                        s(R.string.report_fuel_extra_additive).takeIf { _ -> it.additiveName != null || it.additiveCost != null },
                        "+ AdBlue".takeIf { _ -> it.adBlueLiters != null || it.adBlueCost != null }
                    ).joinToString("\n"),
                    // Литры — как на чеке: 41,325, а не 41,3
                    formatVolume(it.liters),
                    // Цена литра — до копеек: formatNumber оставлял один знак, и 54,99 печаталось как 55
                    it.pricePerLiter?.let { price -> money(price) } ?: "—",
                    it.spentCost.takeIf { _ -> it.totalCost != null || it.extrasCost > 0 }?.let { cost -> money(cost) } ?: "—",
                    it.stationName ?: ""
                )
            },
            alignEnd = setOf(1, 3, 4, 5),
            footer = listOf(s(R.string.report_total), "", "", "", "", money(refuelings.sumOf { it.spentCost }), "")
        )
    }

    private fun expensesList(source: StatisticsSource, options: ReportOptions, blocks: MutableList<ReportBlock>) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.LIST_EXPENSES))
        val expenses = source.expenses
            .filter { options.range.contains(it.date, it.mileage, today) }
            .sortedBy { it.date }
        if (expenses.isEmpty()) {
            blocks += ReportBlock.Note(s(R.string.report_note_empty))
            return
        }
        blocks += ReportBlock.Table(
            headers = listOf(
                s(R.string.report_col_date), s(R.string.report_col_mileage),
                s(R.string.report_col_category), s(R.string.report_col_cost)
            ),
            weights = listOf(1.1f, 1f, 4f, 1.3f),
            rows = expenses.map {
                listOf(
                    date(it.date),
                    km(it.mileage),
                    listOfNotNull(stored(it.category), it.title?.takeIf { title -> title.isNotBlank() }).joinToString("\n"),
                    money(it.cost)
                )
            },
            alignEnd = setOf(1, 3),
            footer = listOf(s(R.string.report_total), "", "", money(expenses.sumOf { it.cost }))
        )
    }

    private fun documentsList(source: StatisticsSource, options: ReportOptions, blocks: MutableList<ReportBlock>) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.LIST_DOCUMENTS))
        // Дата траты документа — начало действия (как в статистике), иначе дата записи
        val documents = source.documents
            .filter { options.range.contains(it.startDate ?: it.createdAt, null, today) }
            .sortedBy { it.startDate ?: it.createdAt }
        if (documents.isEmpty()) {
            blocks += ReportBlock.Note(s(R.string.report_note_empty))
            return
        }
        blocks += ReportBlock.Table(
            headers = listOf(
                s(R.string.report_col_document), s(R.string.report_col_valid), s(R.string.report_col_cost),
                s(R.string.report_col_status)
            ),
            weights = listOf(3f, 2f, 1.3f, 1.2f),
            rows = documents.map {
                listOf(
                    listOfNotNull(stored(it.displayName), it.number, it.organization).filter { text -> text.isNotBlank() }.joinToString("\n"),
                    listOfNotNull(it.startDate?.let { start -> date(start) }, date(it.expiryDate)).joinToString(" – "),
                    it.cost?.let { cost -> money(cost) } ?: "—",
                    s(
                        when {
                            !it.isActive -> R.string.report_document_archived
                            // У налога хранится дата следующего начисления, а не конец срока
                            it.type != DocumentTypes.VEHICLE_TAX &&
                                DateUtils.toLocalDate(it.expiryDate) < today -> R.string.report_document_expired
                            else -> R.string.report_document_active
                        }
                    )
                )
            },
            alignEnd = setOf(2),
            footer = listOf(s(R.string.report_total), "", money(documents.sumOf { it.cost ?: 0.0 }), "")
        )
    }

    private fun finesTollsList(source: StatisticsSource, options: ReportOptions, blocks: MutableList<ReportBlock>) {
        blocks += ReportBlock.SectionTitle(sectionTitle(ReportSection.LIST_FINES_TOLLS))
        val fines = source.fines.filter { options.range.contains(it.date, null, today) }.sortedBy { it.date }
        val tolls = source.tollPayments.filter { options.range.contains(it.date, null, today) }.sortedBy { it.date }
        if (fines.isEmpty() && tolls.isEmpty()) {
            blocks += ReportBlock.Note(s(R.string.report_note_empty))
            return
        }
        if (fines.isNotEmpty()) {
            blocks += ReportBlock.Subtitle(s(R.string.report_fines))
            blocks += ReportBlock.Table(
                headers = listOf(
                    s(R.string.report_col_date), s(R.string.report_col_violation),
                    s(R.string.report_col_amount), s(R.string.report_col_paid)
                ),
                weights = listOf(1.1f, 3.5f, 1.3f, 1.6f),
                rows = fines.map {
                    listOf(
                        date(it.date),
                        listOfNotNull(stored(it.displayViolation), it.location?.takeIf { place -> place.isNotBlank() }).joinToString("\n"),
                        money(it.amount),
                        if (it.isPaid) {
                            listOfNotNull(money(it.paidCost), it.paidDate?.let { paid -> date(paid) }).joinToString("\n")
                        } else s(R.string.report_fine_unpaid)
                    )
                },
                alignEnd = setOf(2, 3),
                // Итог — фактически уплаченное: неоплаченный штраф ещё не трата (§4.8)
                footer = listOf(s(R.string.report_total_paid), "", "", money(fines.sumOf { it.paidCost }))
            )
        }
        if (tolls.isNotEmpty()) {
            blocks += ReportBlock.Subtitle(s(R.string.report_tolls))
            blocks += ReportBlock.Table(
                headers = listOf(s(R.string.report_col_date), s(R.string.report_col_road), s(R.string.report_col_amount)),
                weights = listOf(1.1f, 4f, 1.3f),
                rows = tolls.map { listOf(date(it.date), it.roadName ?: "", money(it.amount)) },
                alignEnd = setOf(2),
                footer = listOf(s(R.string.report_total), "", money(tolls.sumOf { it.amount }))
            )
        }
    }

    // endregion

    // region помощники

    private fun eventsInRange(source: StatisticsSource, range: ReportRange): List<Breakdown> =
        source.breakdowns
            .filter { range.contains(it.breakdownDate, it.breakdownMileage, today) }
            .sortedBy { it.breakdownDate }

    /**
     * Позиции и типы событий. Строится один раз на документ: раньше на каждое событие
     * заново собиралась карта всех запчастей машины и перебирались все расходники —
     * O(событий × записей), и так трижды (журнал ТО, журнал ремонтов, пояснение).
     */
    private class EventIndex(source: StatisticsSource) {
        private val partsById = source.parts.associateBy { it.id }
        // По linkedMaintenanceId — как в статистике, чтобы журнал и суммы не разошлись
        private val consumablesByEvent = source.consumables
            .filter { it.linkedMaintenanceId != null }
            .groupBy { it.linkedMaintenanceId }
        private val types = mutableMapOf<Long, List<MaintenanceType>>()

        fun partsOf(event: Breakdown): List<Part> =
            event.installedPartIds.orEmpty().mapNotNull { partsById[it] }

        fun consumablesOf(event: Breakdown) = consumablesByEvent[event.id].orEmpty()

        /** Типы события по его позициям — тем же правилом, что чипы в списке и статистика */
        fun typesOf(event: Breakdown): List<MaintenanceType> = types.getOrPut(event.id) {
            EventComposition.typesOf(
                fallbackType = MaintenanceType.fromString(event.maintenanceType),
                hasConsumables = consumablesOf(event).isNotEmpty(),
                partTypes = partsOf(event).map { EventComposition.typeOfPart(it.maintenanceType) },
                unlistedCost = event.partsCost - consumablesOf(event).sumOf { it.cost ?: 0.0 }
            )
        }
    }

    /** Заезд «ТО + ремонт» есть в обоих журналах с полной суммой — об этом стоит сказать */
    private fun mixedEventsNote(
        events: List<Breakdown>,
        index: EventIndex,
        options: ReportOptions,
        blocks: MutableList<ReportBlock>
    ) {
        if (ReportSection.LIST_MAINTENANCE !in options.sections || ReportSection.LIST_REPAIRS !in options.sections) return
        val hasMixed = events.any { event ->
            val types = index.typesOf(event)
            MaintenanceType.SCHEDULED_SERVICE in types && types.size > 1
        }
        if (hasMixed) blocks += ReportBlock.Note(s(R.string.report_note_mixed_events))
    }

    private fun workLines(event: Breakdown): List<String> =
        event.workItems.orEmpty().map { "• ${it.name} — ${money(it.cost)}" }.ifEmpty {
            event.serviceCost?.takeIf { it > 0 }?.let { listOf(s(R.string.report_work_cost, money(it))) } ?: emptyList()
        }

    /** У записей без галочки «в сервисе» сервис выдают название, адрес или оплаченные работы */
    private fun serviceText(event: Breakdown): String {
        val place = listOfNotNull(event.serviceName, event.serviceAddress).filter { it.isNotBlank() }.joinToString("\n")
        val inService = event.isServiceMaintenance || place.isNotEmpty() || (event.serviceCost ?: 0.0) > 0
        return if (inService) place.ifBlank { s(R.string.report_service) } else s(R.string.report_self)
    }

    /** «Шаровая (Lemförder) ×2 — 3 000 ₽» */
    private fun positionLine(name: String, manufacturer: String?, total: Double?, quantity: Int): String {
        val title = manufacturer?.takeIf { it.isNotBlank() }?.let { "$name ($it)" } ?: name
        val count = if (quantity > 1) " ×$quantity" else ""
        val price = total?.let {
            if (quantity > 1) " — ${money(it)} (${s(R.string.report_per_item, money(QuantityPrice.unitPrice(it, quantity)))})"
            else " — ${money(it)}"
        } ?: ""
        return title + count + price
    }

    // В базе серьёзность лежит по-русски, в отчёт идёт на языке приложения
    private fun severityName(severity: String): String = when (AccidentSeverity.normalize(severity)) {
        AccidentSeverity.MINOR -> s(R.string.severity_minor)
        AccidentSeverity.MODERATE -> s(R.string.severity_moderate)
        AccidentSeverity.SERIOUS -> s(R.string.severity_serious)
        AccidentSeverity.TOTAL -> s(R.string.severity_total)
        else -> severity
    }

    // Топливо, категории и типы документов лежат в базе по-русски — в отчёт идёт подпись
    private fun stored(value: String): String = StoredValues.labelRes(value)?.let { s(it) } ?: value

    private fun typeName(type: MaintenanceType): String = s(
        when (type) {
            MaintenanceType.REPAIR -> R.string.maintenance_type_repair
            MaintenanceType.SCHEDULED_SERVICE -> R.string.maintenance_type_scheduled_service
            MaintenanceType.MODIFICATION -> R.string.maintenance_type_modification
        }
    )

    private fun partStatus(part: Part): String = when {
        part.isBroken -> s(R.string.report_part_broken, part.mileageDriven?.let { km(it) } ?: "—")
        part.installationType == "ДТП" -> s(R.string.report_part_accident)
        else -> EventComposition.typeOfPart(part.maintenanceType)
            .takeIf { part.maintenanceType != null }?.let(::typeName) ?: ""
    }

    private fun Accident.payouts(): Double =
        (osagoPayout ?: 0.0) + (kaskoPayout ?: 0.0) + (culpritPayout ?: 0.0)

    private fun pie(@StringRes title: Int, items: List<CostDistributionItem>, blocks: MutableList<ReportBlock>) {
        val slices = items.filter { it.amount > 0 }.sortedByDescending { it.amount }
        if (slices.isEmpty()) return
        // Цветов десять: у расходников категорий бывает больше, и доли с одинаковым цветом
        // на круге не различить. Мелкие доли сворачиваются в одну «Прочее»
        val points = if (slices.size <= MAX_PIE_SLICES) {
            slices.map { ChartPoint(stored(it.category), it.amount, money(it.amount)) }
        } else {
            val head = slices.take(MAX_PIE_SLICES - 1)
            val rest = slices.drop(MAX_PIE_SLICES - 1).sumOf { it.amount }
            head.map { ChartPoint(stored(it.category), it.amount, money(it.amount)) } +
                ChartPoint(s(R.string.report_other), rest, money(rest))
        }
        blocks += ReportBlock.Subtitle(s(title))
        blocks += ReportBlock.Pie(points)
    }

    /** Столбцы показываем, только если есть хотя бы две точки и хоть одна ненулевая */
    private fun bars(
        @StringRes title: Int,
        points: List<ChartPoint>,
        blocks: MutableList<ReportBlock>,
        arg: String? = null,
        format: (Double) -> String = ::money
    ) {
        if (points.size < 2 || points.none { it.value > 0 }) return
        blocks += ReportBlock.Subtitle(if (arg != null) s(title, arg) else s(title))
        blocks += ReportBlock.Bars(points, format)
    }

    private fun List<MonthlyCostItem>.toPoints() = map { ChartPoint(it.month, it.amount) }

    private fun s(@StringRes id: Int, vararg args: Any): String = strings.get(id, *args)

    /**
     * Расход масла на 1000 км. Раньше шёл через formatNumber с одним знаком после запятой,
     * и 0,25 л/1000 км печаталось как «0,3» — для расхода масла это ошибка в 20 %.
     */
    private fun oilPer1000(litersPer1000: Double): String = s(
        R.string.report_per_1000_km,
        oilUnit.formatPer1000(litersPer1000),
        s(if (oilUnit == OilVolumeUnit.LITERS) R.string.oil_unit_l else R.string.oil_unit_ml)
    )

    private fun money(value: Double): String = formatCurrency(value, currency)

    private fun km(value: Int): String = s(R.string.report_km_value, formatNumber(value))

    private fun date(millis: Long): String = DateUtils.toLocalDate(millis).format(dateFormat)

    private fun date(value: LocalDate): String = value.format(dateFormat)

    // endregion

    private companion object {
        /** По числу цветов палитры в [PdfReportRenderer] */
        const val MAX_PIE_SLICES = 10
    }
}
