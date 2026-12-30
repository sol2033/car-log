package com.carlog.presentation.screens.statistics

import com.carlog.domain.model.StatisticsPeriod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/**
 * Подпись недель под графиком должна совпадать с точками графика.
 * Регрессия: для месяца всегда перечислялись 4 недели, а точек 5–6.
 */
class StatisticsRangeTextTest {

    private val ru = Locale("ru")

    @Test
    fun `месяц — столько строк, сколько недель на графике`() {
        val today = LocalDate.of(2026, 12, 14) // понедельник; диапазон с 14.11 (суббота)
        val lines = StatisticsRangeText.dateRange(StatisticsPeriod.MONTH, null, today, ru).lines()
        assertEquals(6, lines.size)
        assertEquals("неделя 1: 14 нояб. - 15 нояб.", lines.first())
        // Последняя неделя заканчивается сегодня, а не в воскресенье
        assertEquals("неделя 6: 14 дек. - 14 дек.", lines.last())
    }

    @Test
    fun `две недели — прошлая и текущая до сегодня`() {
        val today = LocalDate.of(2026, 12, 16)
        val lines = StatisticsRangeText.dateRange(StatisticsPeriod.TWO_WEEKS, null, today, Locale.ENGLISH).lines()
        assertEquals(listOf("week 1: 7 Dec - 13 Dec", "week 2: 14 Dec - 16 Dec"), lines)
    }

    @Test
    fun `выбранный месяц — его границы, без разбивки на недели`() {
        val text = StatisticsRangeText.dateRange(
            StatisticsPeriod.MONTH, YearMonth.of(2026, 2), LocalDate.of(2026, 12, 14), Locale.ENGLISH
        )
        assertEquals("1 Feb 2026 - 28 Feb 2026", text)
    }

    @Test
    fun `год и всё время — без подписи диапазона`() {
        assertEquals("", StatisticsRangeText.dateRange(StatisticsPeriod.YEAR, null, LocalDate.of(2026, 12, 14), ru))
    }

    @Test
    fun `выбранный месяц поверх «Всего времени» показывает графики`() {
        // Регрессия: «Всё время» — период по умолчанию, и месяц, выбранный поверх него,
        // оставался без трендов на «Общей», «Топливе» и «Ремонтах»
        val month = YearMonth.of(2026, 11)
        assertEquals(true, StatisticsRangeText.showsTrend(StatisticsPeriod.ALL_TIME, month))
        assertEquals(false, StatisticsRangeText.showsTrend(StatisticsPeriod.ALL_TIME, null))
        assertEquals(true, StatisticsRangeText.showsTrend(StatisticsPeriod.YEAR, null))
    }

    @Test
    fun `выбранный месяц подписан «по дням» при любом периоде`() {
        // Регрессия: подпись бралась у периода — после «Года» выходило «по 4 месяца»
        val month = YearMonth.of(2026, 11)
        StatisticsPeriod.entries.forEach { period ->
            assertEquals(period.name, com.carlog.R.string.stats_by_days, StatisticsRangeText.groupingLabelRes(period, month))
        }
        assertEquals(com.carlog.R.string.stats_by_four_months, StatisticsRangeText.groupingLabelRes(StatisticsPeriod.YEAR, null))
    }

    /** BUG-209: «Месяц» начинается с середины недели, а подпись называла её понедельник */
    @Test
    fun `первая неделя месяца начинается с начала диапазона`() {
        // 29.12.2026 — вторник, месяц назад — воскресенье 29.11.2026
        val text = StatisticsRangeText.dateRange(StatisticsPeriod.MONTH, null, LocalDate.of(2026, 12, 29), Locale.ENGLISH)
        val lines = text.lines()
        assertEquals(6, lines.size)
        assertTrue(lines.first(), lines.first().endsWith(": 29 Nov - 29 Nov"))
        assertTrue(lines[1], lines[1].endsWith(": 30 Nov - 6 Dec"))
    }
}
