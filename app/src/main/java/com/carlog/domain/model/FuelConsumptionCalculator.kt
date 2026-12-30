package com.carlog.domain.model

import com.carlog.util.DateUtils
import java.time.LocalDate

/**
 * Средний расход топлива и пробег на баке — одна формула для экрана заправок и статистики.
 *
 * Раньше их было две: список заправок усреднял расход отдельных «полных баков» (а их почти
 * никто не отмечал, и среднего просто не было видно), статистика делила литры на дистанцию.
 * В 1.4.0 «полный бак» убрали, но без него расход точен, только если уровни в баке на концах
 * совпали: частичные заправки занижали его в разы. После 1.5.0 «полный бак» вернулся как
 * настройка статистики машины (по умолчанию включена) — и с погрешностью, когда его нет.
 *
 * Чистые функции без IO (правило 9).
 */
object FuelConsumptionCalculator {

    const val PETROL = "Бензин"
    const val GAS = "Газ"
    const val DIESEL = "Дизель"
    const val ELECTRIC = "Электро"

    /** Группа топлива: все АИ — один бензин, метан и пропан — газ */
    fun fuelGroup(fuelType: String): String = when {
        fuelType.contains("АИ", ignoreCase = true) || fuelType == PETROL -> PETROL
        fuelType.contains("Метан", ignoreCase = true) ||
            fuelType.contains("Пропан", ignoreCase = true) ||
            fuelType.contains("CNG", ignoreCase = true) -> GAS
        fuelType.contains("Дизель", ignoreCase = true) -> DIESEL
        fuelType.contains("Электр", ignoreCase = true) -> ELECTRIC
        else -> fuelType
    }

    /** Единица объёма: метан заправляют в кубометрах, электричество — в кВт·ч */
    fun volumeUnit(fuelType: String): String = when {
        fuelType.contains("Электр", ignoreCase = true) -> "кВт·ч"
        fuelType.contains("Метан", ignoreCase = true) ||
            fuelType.contains("CNG", ignoreCase = true) -> "м³"
        else -> "л"
    }

    /**
     * Заправки, по которым считается средний расход: с последней точки отсчёта (§4.5).
     * Записи до неё в среднее не идут — перед точкой была пропущенная заправка.
     */
    fun consumptionWindow(refuelings: List<Refueling>): List<Refueling> {
        val sorted = sortedByMileage(refuelings)
        val resetIndex = sorted.indexOfLast { it.isConsumptionResetPoint }
        return if (resetIndex > 0) sorted.drop(resetIndex) else sorted
    }

    /** Дата точки отсчёта расхода; null — расход считается по всей истории */
    fun consumptionSince(refuelings: List<Refueling>): LocalDate? =
        sortedByMileage(refuelings).lastOrNull { it.isConsumptionResetPoint }
            ?.let { DateUtils.toLocalDate(it.date) }

    /**
     * Разброс «полного бака» на одном конце отрезка — доля ёмкости бака.
     *
     * «Полный» растяжим: пистолеты на разных АЗС отсекают по-разному, кто-то льёт до штатного
     * отстрела, кто-то — до горлышка. Сам расход «от полного до полного» от этого не ломается,
     * но на каждом конце уровень может разойтись на несколько литров. 5% бака на конец
     * (≈3 л у 60-литрового) — то, что даёт разный отстрел при одной манере заправки
     */
    const val FULL_TANK_TOLERANCE = 0.05

    /**
     * Погрешность больше этой доли самого расхода — цифра ничего не говорит, и вместо неё
     * показывается «мало данных» (см. [ConsumptionResult.isTooUncertain])
     */
    const val MAX_RELATIVE_ERROR = 0.5

    /** Отрезок «полный → полный», отличающийся от среднего больше чем на эту долю, — подозрительный */
    const val SEGMENT_OUTLIER_SHARE = 0.3

    /**
     * Средний расход одной группы топлива на 100 км.
     *
     * Сгоревшее между двумя заправками топливо = литры всех заправок после первой +
     * (уровень в баке после первой − уровень после последней). Литры считаются точно, уровни —
     * нет. Отсюда два режима:
     *
     * - **полный бак** ([fullTankMode] и хотя бы две заправки «до полного»): отрезок — от первой
     *   полной до последней полной, уровни на концах одинаковы с точностью до разброса
     *   отстрела ([FULL_TANK_TOLERANCE]). Отметки «полный» внутри отрезка не важны: ошибочно
     *   отмеченный ранний отстрел посередине на средний не влияет;
     * - **без полного бака** — от первой заправки до последней, уровни на концах неизвестны,
     *   и разница в пределах целого бака: погрешность `ёмкость / дистанция × 100`.
     *
     * Из двух берётся тот, где погрешность меньше: пока между полными мало километров, длинная
     * история точнее ([ConsumptionResult.fullTanksTooClose]).
     *
     * У машины с ГБО общий пробег делится между газом и бензином, поэтому, если у всех
     * учтённых заправок указано «проехано на этом топливе», делим на сумму этих км (доливка на
     * том же пробеге — ноль км, указывать его не нужно). Если хоть
     * где-то не указано — делим на общий пробег, и результат помечается приблизительным.
     *
     * @param capacity ёмкость бака (баллона, батареи) — для оценки погрешности; null — не знаем
     * @return null — данных не хватает: меньше двух заправок или нулевая дистанция
     */
    fun averageConsumption(
        groupRefuelings: List<Refueling>,
        hasGasEquipment: Boolean,
        fullTankMode: Boolean = false,
        capacity: Double? = null
    ): ConsumptionResult? {
        if (groupRefuelings.size < 2) return null
        val sorted = sortedByMileage(groupRefuelings)
        val fulls = if (fullTankMode) sorted.indices.filter { sorted[it].isFullTank } else emptyList()
        val capacityOrNull = capacity?.takeIf { it > 0 }
        val whole = spanConsumption(sorted, hasGasEquipment, capacityOrNull)
        if (fulls.size >= 2) {
            // Полные на одном пробеге (отстрелил — тут же долил) — одно начало, и отсчёт идёт от
            // последней: литры доливки сгорели до отрезка, а не на нём
            val start = fulls.last { sorted[it].mileage == sorted[fulls.first()].mileage }
            val span = sorted.subList(start, fulls.last() + 1)
            spanConsumption(span, hasGasEquipment, capacityOrNull?.let { 2 * FULL_TANK_TOLERANCE * it })
                ?.let {
                    return if (whole != null && isWholeMoreAccurate(it, whole)) whole.copy(fullTanksTooClose = true)
                    else it.copy(basedOnFullTanks = true)
                }
            // Все полные на одном пробеге (отстрелил — тут же долил, обе отмечены): отрезка
            // нет, но заправок хватает на расчёт без полного бака — не прячем расход
        }
        return whole
    }

    /**
     * Полные заправки ещё слишком близко друг к другу: разброс отстрела на коротком отрезке даёт
     * погрешность больше, чем целый бак на всей истории. Без этой проверки вторая полная заправка
     * не уточняла расход, а портила: вместо ±1 л становилось ±5. Объём бака на выбор не влияет —
     * он входит в обе погрешности. Точный отрезок ГБО на приблизительную историю не меняем.
     */
    private fun isWholeMoreAccurate(full: ConsumptionResult, whole: ConsumptionResult): Boolean =
        full.isApproximate == whole.isApproximate &&
            2 * FULL_TANK_TOLERANCE / full.distanceKm > 1.0 / whole.distanceKm

    /**
     * Расход по отрезку заправок: литры всех, кроме первой, на пройденное расстояние.
     * [levelSpread] — насколько могут разойтись уровни в баке на концах, литры
     */
    private fun spanConsumption(
        span: List<Refueling>,
        hasGasEquipment: Boolean,
        levelSpread: Double?
    ): ConsumptionResult? {
        if (span.size < 2) return null
        val counted = span.drop(1)
        val liters = counted.sumOf { it.liters }
        // Долили на том же пробеге — проехали ноль, а не «неизвестно»: форма ноль не принимает
        val exactDistance = hasGasEquipment && span.zipWithNext().all { (previous, current) ->
            (current.fuelDistanceKm ?: 0) > 0 || current.mileage == previous.mileage
        }
        val distance = if (exactDistance) {
            counted.sumOf { it.fuelDistanceKm ?: 0 }
        } else {
            span.last().mileage - span.first().mileage
        }
        if (distance <= 0) return null
        return ConsumptionResult(
            per100Km = liters / distance * 100,
            isApproximate = hasGasEquipment && !exactDistance,
            errorPer100Km = levelSpread?.let { it / distance * 100 },
            distanceKm = distance
        )
    }

    /**
     * Расход по каждому отрезку «полный → полный» группы — то, что показывается на карточке
     * заправки, закрывающей отрезок. Только в режиме полного бака: без него отрезков нет.
     *
     * Отрезок, через который проходит точка отсчёта (перед ней пропущена заправка) и любая
     * его заправка до неё, не считается — его литры заведомо неполны. Отрезок, сильно
     * отличающийся от среднего, помечается: обычно это пропущенная заправка или «полный»,
     * на котором пистолет отстрелил рано.
     *
     * @param all все заправки машины, всех групп — по ним видны точки отсчёта
     */
    fun segments(
        all: List<Refueling>,
        group: String,
        hasGasEquipment: Boolean,
        average: Double?
    ): Map<Long, ConsumptionSegment> {
        val sortedAll = sortedByMileage(all)
        val resetIds = sortedAll.filter { it.isConsumptionResetPoint }.map { it.id }.toSet()
        val groupSorted = sortedAll.filter { fuelGroup(it.fuelType) == group }
        val fulls = groupSorted.indices.filter { groupSorted[it].isFullTank }
        val result = mutableMapOf<Long, ConsumptionSegment>()
        // Полные на одном пробеге (отстрелил — тут же долил) — один конец отрезка: закрывает его
        // последняя, и следующий начинается с неё. Иначе её литры не попадали ни в один отрезок
        val ends = fulls.filterIndexed { i, index ->
            i == fulls.lastIndex || groupSorted[fulls[i + 1]].mileage != groupSorted[index].mileage
        }
        ends.zipWithNext().forEach { (from, to) ->
            val span = groupSorted.subList(from, to + 1)
            // Долитое до начала отрезка на том же пробеге к нему уже не относится
            val beforeStart = groupSorted.subList(0, from).map { it.id }.toSet()
            // Точка отсчёта любой группы между концами (включая закрывающий) рвёт отрезок
            val startMileage = span.first().mileage
            val endMileage = span.last().mileage
            val crossesReset = sortedAll.any {
                it.id in resetIds && it.id != span.first().id && it.id !in beforeStart &&
                    it.mileage in startMileage..endMileage
            }
            if (crossesReset) return@forEach
            // Топливо, залитое на закрывающем пробеге, на этом отрезке ещё не горело
            val onSpan = sortedAll.filter { it.mileage in startMileage until endMileage } + span.last()
            val dualFuel = hasGasEquipment || usesGasAndOther(onSpan)
            val consumption = spanConsumption(span, dualFuel, levelSpread = null) ?: return@forEach
            val outlier = average != null && average > 0 &&
                kotlin.math.abs(consumption.per100Km - average) / average > SEGMENT_OUTLIER_SHARE
            result[span.last().id] = ConsumptionSegment(
                per100Km = consumption.per100Km,
                distanceKm = consumption.distanceKm,
                isApproximate = consumption.isApproximate,
                isOutlier = outlier
            )
        }
        return result
    }

    /**
     * Ёмкость, на которую считается пробег на баке: бензин и дизель — бак,
     * газ — баллон, электро — батарея (лежит в том же поле, что и бак).
     */
    fun tankCapacity(group: String, car: Car?): Double? {
        if (car == null) return null
        val capacity = if (group == GAS) car.gasTankVolume else car.tankVolume
        return capacity?.takeIf { it > 0 }
    }

    /** Пробег на полном баке, км: ёмкость / расход × 100 */
    fun rangePerTank(consumptionPer100Km: Double?, capacity: Double?): Double? {
        if (consumptionPer100Km == null || consumptionPer100Km <= 0) return null
        if (capacity == null || capacity <= 0) return null
        return capacity / consumptionPer100Km * 100
    }

    /**
     * Пробег делили газ и другое топливо — видно по самим заправкам. Галочку ГБО могли снять
     * (оборудование сняли) или не поставить, и расход каждого топлива делился на общий пробег,
     * а выглядел точным.
     */
    private fun usesGasAndOther(refuelings: List<Refueling>): Boolean =
        refuelings.map { fuelGroup(it.fuelType) == GAS }.distinct().size > 1 ||
            refuelings.any { (it.fuelDistanceKm ?: 0) > 0 }

    /**
     * Сводка по группам топлива машины: то, что показывают и экран заправок, и статистика.
     * Порядок групп — по первому появлению в истории.
     *
     * @param fullTankMode учитывать ли отметки «до полного бака» (настройка статистики машины)
     */
    fun summarize(
        refuelings: List<Refueling>,
        car: Car?,
        fullTankMode: Boolean = false
    ): List<FuelGroupConsumption> {
        val counted = consumptionWindow(refuelings)
        val hasGas = car?.hasGasEquipment == true || usesGasAndOther(counted)
        val window = counted.groupBy { fuelGroup(it.fuelType) }
        return sortedByMileage(refuelings)
            .groupBy { fuelGroup(it.fuelType) }
            .map { (group, all) ->
                val capacity = tankCapacity(group, car)
                val consumption = averageConsumption(window[group].orEmpty(), hasGas, fullTankMode, capacity)
                FuelGroupConsumption(
                    group = group,
                    unit = volumeUnit(all.last().fuelType),
                    consumption = consumption,
                    tankCapacity = capacity,
                    rangeKm = consumption?.takeIf { !it.isTooUncertain }
                        ?.let { rangePerTank(it.per100Km, capacity) },
                    fullTankMode = fullTankMode
                )
            }
    }

    /**
     * Расход по отрезкам для всех групп машины: id закрывающей заправки → отрезок.
     * Пусто, если режим полного бака выключен.
     */
    fun segmentsByRefueling(
        refuelings: List<Refueling>,
        car: Car?,
        fullTankMode: Boolean
    ): Map<Long, ConsumptionSegment> {
        if (!fullTankMode) return emptyMap()
        val hasGas = car?.hasGasEquipment == true
        return summarize(refuelings, car, fullTankMode).fold(emptyMap()) { acc, summary ->
            // С недостоверным средним не сравниваем: экран его даже не показывает, а отрезки
            // помечались бы подозрительными все подряд
            val average = summary.consumption?.takeIf { !it.isTooUncertain }?.per100Km
            acc + segments(refuelings, summary.group, hasGas, average)
        }
    }

    /**
     * Отметка «до полного» для новой заправки — как в последней заправке той же группы
     * топлива (по дате). Раньше переключатель всегда стоял выключенным, и его почти никто не
     * трогал; теперь достаточно включить один раз. Первая заправка группы — без отметки.
     */
    fun lastFullTankChoice(refuelings: List<Refueling>, fuelType: String): Boolean {
        val group = fuelGroup(fuelType)
        return refuelings.filter { fuelGroup(it.fuelType) == group }
            .maxWithOrNull(compareBy({ it.date }, { it.mileage }, { it.id }))
            ?.isFullTank ?: false
    }

    /** Топливо последней (по дате) заправки из тех, что ещё подходят машине; null — таких нет */
    fun lastFuelType(refuelings: List<Refueling>, available: List<String>): String? =
        refuelings.filter { it.fuelType in available }
            .maxWithOrNull(compareBy({ it.date }, { it.mileage }, { it.id }))
            ?.fuelType

    /** Насколько заправка может превысить паспортный объём бака: горловина и запас — до 15% */
    const val TANK_OVERFILL_SHARE = 1.15

    /** Залито заметно больше объёма бака — скорее всего опечатка (предупреждение, не ошибка) */
    fun exceedsTank(liters: Double?, capacity: Double?): Boolean =
        liters != null && capacity != null && capacity > 0 && liters > capacity * TANK_OVERFILL_SHARE

    /**
     * Заправка, с которой начать расход «с даты»: первая в этот день или позже (по дате, затем
     * по пробегу). null — таких ещё нет, точкой отсчёта станет следующая добавленная.
     */
    fun firstOnOrAfter(refuelings: List<Refueling>, fromMillis: Long): Refueling? =
        refuelings.filter { it.date >= fromMillis }
            .minWithOrNull(compareBy({ it.date }, { it.mileage }, { it.id }))

    private fun sortedByMileage(refuelings: List<Refueling>) =
        refuelings.sortedWith(compareBy({ it.mileage }, { it.date }, { it.id }))
}

data class ConsumptionResult(
    val per100Km: Double,
    // Машина с ГБО, а км на этом топливе указаны не везде: делили на общий пробег
    val isApproximate: Boolean,
    /**
     * Наибольшая ошибка из-за уровня в баке на концах, л/100 км: без полного бака — целый бак
     * на дистанцию, с полным — разброс отстрела. null — объём бака не указан, оценить нечем
     */
    val errorPer100Km: Double? = null,
    /** Посчитан от полного бака до полного */
    val basedOnFullTanks: Boolean = false,
    /** Полных уже две, но между ними мало километров — расход по всей истории пока точнее */
    val fullTanksTooClose: Boolean = false,
    /** Дистанция, на которую делились литры, км */
    val distanceKm: Int = 0
) {
    /** Погрешность сравнима с самим расходом — показывать цифру бессмысленно */
    val isTooUncertain: Boolean
        get() = errorPer100Km != null && errorPer100Km >= per100Km * FuelConsumptionCalculator.MAX_RELATIVE_ERROR
}

/** Расход одного отрезка «полный → полный» */
data class ConsumptionSegment(
    val per100Km: Double,
    val distanceKm: Int,
    val isApproximate: Boolean,
    /** Сильно отличается от среднего: пропущенная заправка или рано отстреливший пистолет */
    val isOutlier: Boolean
)

data class FuelGroupConsumption(
    val group: String,
    val unit: String,
    val consumption: ConsumptionResult?,
    // null — объём бака (баллона, батареи) не указан: пробег на баке не посчитать
    val tankCapacity: Double?,
    val rangeKm: Double?,
    /** Включён ли учёт полного бака — от этого зависят подсказки блока */
    val fullTankMode: Boolean = false
)
