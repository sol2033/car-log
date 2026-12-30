package com.carlog.presentation.screens.statistics

import com.carlog.domain.model.MileageFilter
import com.carlog.domain.model.StatisticsPeriod
import com.carlog.presentation.screens.statistics.StatsFixtures.document
import com.carlog.presentation.screens.statistics.StatsFixtures.refueling
import com.carlog.presentation.screens.statistics.StatsFixtures.source
import com.carlog.util.DateUtils
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

/** Граничные случаи статистики, найденные ревью после 1.5.0 */
class StatisticsEdgeCasesTest {

    private fun query(range: Pair<LocalDate, LocalDate>, grouping: StatisticsGrouping) = StatisticsQuery(
        startDate = DateUtils.startOfDayMillis(range.first),
        endDate = DateUtils.endOfDayMillis(range.second),
        grouping = grouping,
        mileageFilter = MileageFilter.AllMileage,
        locale = Locale("ru")
    )

    @Test
    fun `без записей с пробегом стоимость за км не считается от одометра`() {
        // За неделю — только полис. Раньше делили на весь пробег машины: 10 000 / 80 000 км
        val d = LocalDate.of(2025, 5, 10)
        val general = StatisticsCalculator.calculate(
            source(documents = listOf(document(1, d, 10_000.0))),
            query(d.minusDays(3) to d.plusDays(3), StatisticsGrouping.BY_DAY)
        ).general!!

        assertEquals(10_000.0, general.totalCost, 0.01)
        assertEquals(0.0, general.costPerKm, 0.0001)
    }

    @Test
    fun `полгода — шесть календарных месяцев, ровно три блока графика`() {
        val today = LocalDate.of(2025, 12, 21)
        val range = StatisticsPeriodRange.of(StatisticsPeriod.SIX_MONTHS, today)
        assertEquals(LocalDate.of(2025, 7, 1) to today, range)

        // Заправка в первый день диапазона — в первом блоке, а запись из июня в период не входит.
        // Раньше диапазон начинался 21 июня, и июньская заправка рисовалась в «июл-авг»
        val trend = StatisticsCalculator.calculate(
            source(refuelings = listOf(
                refueling(1, LocalDate.of(2025, 6, 25), 500.0),
                refueling(2, LocalDate.of(2025, 7, 1), 1_000.0),
                refueling(3, LocalDate.of(2025, 12, 20), 300.0)
            )),
            query(range, StatisticsGrouping.BY_TWO_MONTHS)
        ).general!!.costTrend

        assertEquals(listOf(LocalDate.of(2025, 7, 1), LocalDate.of(2025, 9, 1), LocalDate.of(2025, 11, 1)),
            trend.map { it.date })
        assertEquals(listOf(1_000.0, 0.0, 300.0), trend.map { it.amount })
    }
}
