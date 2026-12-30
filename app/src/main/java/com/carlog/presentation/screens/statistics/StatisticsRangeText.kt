package com.carlog.presentation.screens.statistics

import com.carlog.domain.model.StatisticsPeriod
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Подпись диапазона под графиком: какие даты входят в каждую точку.
 *
 * Была скопирована в три вкладки и для месяца всегда перечисляла 4 недели, хотя график
 * с 1.5.0 показывает все календарные недели диапазона (их 5–6). Теперь недели строятся
 * так же, как точки графика в [StatisticsCalculator]: каждый понедельник от недели начала
 * диапазона до недели сегодняшнего дня; первая начинается с начала диапазона, последняя неделя заканчивается сегодня.
 */
internal object StatisticsRangeText {

    fun dateRange(
        period: StatisticsPeriod,
        specificMonth: YearMonth?,
        today: LocalDate,
        locale: Locale
    ): String {
        val labels = StatisticsLabels(locale)
        val short = DateTimeFormatter.ofPattern("d MMM", locale)

        if (specificMonth == null && (period == StatisticsPeriod.TWO_WEEKS || period == StatisticsPeriod.MONTH)) {
            val rangeStart = if (period == StatisticsPeriod.TWO_WEEKS) mondayOf(today).minusWeeks(1) else today.minusMonths(1)
            val lastMonday = mondayOf(today)
            return generateSequence(mondayOf(rangeStart)) { it.plusWeeks(1) }
                .takeWhile { !it.isAfter(lastMonday) }
                .mapIndexed { index, monday ->
                    val end = minOf(monday.plusDays(6), today)
                    // «Месяц» начинается с середины недели: дни до него в точку не входят
                    val start = maxOf(monday, rangeStart)
                    "${labels.week(index + 1)}: ${start.format(short)} - ${end.format(short)}"
                }
                .joinToString("\n")
        }

        val (start, end) = when {
            specificMonth != null -> specificMonth.atDay(1) to specificMonth.atEndOfMonth()
            period == StatisticsPeriod.WEEK -> mondayOf(today) to mondayOf(today).plusDays(6)
            else -> return ""
        }
        val full = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
        return "${start.format(full)} - ${end.format(full)}"
    }

    /**
     * Показывать ли графики-тренды. «Всё время» — без трендов (§6.2), но выбранный месяц
     * важнее периода: раньше месяц, выбранный поверх «Всего времени» (а это период
     * по умолчанию), оставался без графиков, хотя точки по дням были посчитаны
     */
    fun showsTrend(period: StatisticsPeriod, specificMonth: YearMonth?): Boolean =
        specificMonth != null || period != StatisticsPeriod.ALL_TIME

    /**
     * Шаг точек графика — тот же выбор, что `StatisticsViewModel.groupingFor`: выбранный месяц
     * идёт по дням при любом периоде (раньше подпись бралась у периода — «по 4 месяца»)
     */
    fun groupingLabelRes(period: StatisticsPeriod, specificMonth: YearMonth?): Int = when {
        specificMonth != null -> com.carlog.R.string.stats_by_days
        period == StatisticsPeriod.WEEK -> com.carlog.R.string.stats_by_days
        period == StatisticsPeriod.TWO_WEEKS || period == StatisticsPeriod.MONTH -> com.carlog.R.string.stats_by_weeks
        period == StatisticsPeriod.THREE_MONTHS || period == StatisticsPeriod.ALL_TIME -> com.carlog.R.string.stats_by_months
        period == StatisticsPeriod.SIX_MONTHS -> com.carlog.R.string.stats_by_two_months
        else -> com.carlog.R.string.stats_by_four_months
    }

    private fun mondayOf(date: LocalDate): LocalDate = date.minusDays(date.dayOfWeek.value.toLong() - 1)
}

/** «по дням / по неделям / …» — шаг точек графика для выбранного периода */
@androidx.compose.runtime.Composable
internal fun statisticsGroupingLabel(period: StatisticsPeriod, specificMonth: YearMonth?): String =
    androidx.compose.ui.res.stringResource(StatisticsRangeText.groupingLabelRes(period, specificMonth))
