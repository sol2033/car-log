package com.carlog.presentation.screens.statistics

import com.carlog.domain.model.CostCategory
import com.carlog.domain.model.MaintenanceType
import com.carlog.domain.model.RepairsAccumulation
import com.carlog.domain.model.RepairsChartMode
import com.carlog.domain.model.StatisticsBlock
import com.carlog.domain.model.StatisticsSettings
import com.carlog.presentation.screens.statistics.StatsFixtures.breakdown
import com.carlog.presentation.screens.statistics.StatsFixtures.expense
import com.carlog.presentation.screens.statistics.StatsFixtures.fine
import com.carlog.presentation.screens.statistics.StatsFixtures.source
import com.carlog.presentation.screens.statistics.charts.formatChartValue
import com.carlog.domain.model.MileageFilter
import com.carlog.util.DateUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

/** BUG-167, 169 — 173 */
class FourthAuditStatisticsTest {

    private val bought = LocalDate.of(2024, 3, 15)
    private val inspection = CostEntry(bought.minusDays(20), CostCategory.REPAIRS, 1_000.0)
    private val repair = CostEntry(bought.plusDays(30), CostCategory.REPAIRS, 500.0)

    @Test
    fun `траты до покупки входят в первый год стоимости 1000 км`() {
        val today = bought.plusMonths(18)
        val years = OwnershipCalculator.ownershipYears(
            bought, today, listOf(inspection, repair), listOf(bought to 10_000, today to 28_000)
        )
        assertEquals(listOf(1_500.0, 0.0), years.map { it.runningCost })
    }

    @Test
    fun `ремонты до покупки — в первой точке графика`() {
        fun chart(mode: RepairsChartMode, settings: StatisticsSettings = StatisticsSettings()) = RepairsCumulative.build(
            listOf(inspection, repair), bought, LocalDate.of(2024, 5, 1), null, settings, mode, null
        )
        assertEquals(listOf(1_500.0), chart(RepairsChartMode.YEARS).points.map { it.amount })
        val months = chart(RepairsChartMode.MONTHS, StatisticsSettings(repairsAccumulation = RepairsAccumulation.RESET_EACH_YEAR))
        assertEquals(listOf(1_000.0, 1_500.0, 1_500.0), months.points.map { it.amount })
        // Осмотр в прошлом календарном году не заводит года, в котором машины ещё не было
        val old = CostEntry(LocalDate.of(2023, 12, 1), CostCategory.REPAIRS, 10.0)
        val years = RepairsCumulative.build(
            listOf(old), bought, LocalDate.of(2024, 5, 1), null, StatisticsSettings(), RepairsChartMode.MONTHS, null
        ).availableYears
        assertEquals(listOf(2024), years)
    }

    private fun general(source: StatisticsSource, start: LocalDate, today: LocalDate, grouping: StatisticsGrouping) =
        StatisticsCalculator.calculate(source, StatisticsQuery(
            startDate = DateUtils.startOfDayMillis(start), endDate = DateUtils.endOfDayMillis(today),
            grouping = grouping, mileageFilter = MileageFilter.AllMileage, locale = Locale("ru")
        )).general

    @Test
    fun `без трат самого дорогого месяца нет`() {
        val today = LocalDate.of(2025, 5, 10)
        val start = today.minusMonths(3)
        val unpaid = source(fines = listOf(fine(1, today, 500.0, paid = false)))
        assertNull(general(unpaid, start, today, StatisticsGrouping.BY_MONTH)?.mostExpensiveMonth)
        val paid = source(fines = listOf(fine(1, today, 500.0, paid = true)))
        assertEquals("май 2025", general(paid, start, today, StatisticsGrouping.BY_MONTH)?.mostExpensiveMonth?.lowercase())
    }

    @Test
    fun `год на подписи месяца — всегда две цифры`() {
        val today = LocalDate.of(2009, 2, 10)
        val labels = general(
            source(expenses = listOf(expense(1, LocalDate.of(2008, 1, 5), 10.0))),
            LocalDate.of(2008, 1, 1), today, StatisticsGrouping.BY_MONTH_YEAR
        )!!.costTrend.map { it.label }
        assertTrue(labels.toString(), labels.first().endsWith(" 08") && labels.last().endsWith(" 09"))
    }

    @Test
    fun `месяц покупки в сравнении с прошлым годом помечен неполным`() {
        val comparison = ComparisonCalculator.calculate(
            listOf(repair, inspection.copy(date = bought)), bought, LocalDate.of(2025, 3, 20), StatisticsSettings()
        )!!
        assertTrue(comparison.monthVsLastYear!!.lastYear.isPartial)
    }

    @Test
    fun `подписи делений малой шкалы не повторяются`() {
        listOf(0.4f, 1f, 2f, 3f, 5f, 8f, 20f, 150f, 900f, 4_000f, 2_000_000f).forEach { max ->
            val labels = (0..8).map { formatChartValue(max * it / 8) }
            assertEquals("$max: $labels", labels.size, labels.toSet().size)
        }
    }

    @Test
    fun `вкладка «Владение» знает, когда показать нечего`() {
        val only = { block: StatisticsBlock -> StatisticsSettings(hiddenBlocks = StatisticsBlock.entries.toSet() - block) }
        fun ownership(settings: StatisticsSettings) = OwnershipCalculator.calculate(
            source(breakdowns = listOf(breakdown(1, bought, 100.0, type = MaintenanceType.REPAIR))), emptyList(), emptyList(),
            OwnershipQuery(LocalDate.of(2025, 1, 1), false, settings)
        )!!
        val history = only(StatisticsBlock.VALUE_HISTORY)
        assertFalse(ownership(history).hasContentFor(history, hasRepairsChart = false))
        val market = only(StatisticsBlock.MARKET_VALUE)
        assertTrue("объясняет, что нужна оценка", ownership(market).hasContentFor(market, hasRepairsChart = false))
        val upkeep = only(StatisticsBlock.UPKEEP)
        assertTrue(ownership(upkeep).hasContentFor(upkeep, hasRepairsChart = false))
    }
}
