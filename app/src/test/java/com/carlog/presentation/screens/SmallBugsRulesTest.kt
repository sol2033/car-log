package com.carlog.presentation.screens

import com.carlog.data.backup.BackupCatchUpPolicy
import com.carlog.data.backup.BackupErrorClassifier
import com.carlog.data.backup.BackupErrorType
import com.carlog.data.backup.YandexDiskException
import com.carlog.domain.model.ConsumableChainRepair
import com.carlog.domain.model.EventComposition
import com.carlog.domain.model.MaintenanceType
import com.carlog.domain.model.StatisticsPeriod
import com.carlog.presentation.screens.car.AddCarState
import com.carlog.presentation.screens.statistics.StatisticsLabels
import com.carlog.presentation.screens.statistics.StatisticsPeriodRange
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.presentation.screens.statistics.charts.pieShareText
import com.carlog.util.toDecimalInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.Month
import java.util.Locale

/** Чистые правила из повторной проверки: BUG-087, 088, 091, 097, 098, 103, 104, 106, 109 */
class SmallBugsRulesTest {

    private val day = LocalDate.of(2025, 5, 1)
    private fun filter(id: Long, mileage: Int, active: Boolean = true) =
        StatsFixtures.consumable(id, day.plusDays(mileage / 100L), 500.0).copy(
            category = "Фильтр салонный", installationMileage = mileage, isActive = active,
            replacementMileage = null, replacementDate = null
        )

    @Test
    fun `установка позже собственной замены — ошибка, в тот же день и на том же пробеге — нет`() {
        val replaced = filter(1, 10_000, active = false)
            .copy(replacementMileage = 10_000, replacementDate = filter(1, 10_000).installationDate - 1)
        assertFalse(ConsumableChainRepair.isReplacedBeforeInstalled(replaced))
        assertTrue(ConsumableChainRepair.isReplacedBeforeInstalled(replaced.copy(installationMileage = 10_001)))
        assertTrue(ConsumableChainRepair.isReplacedBeforeInstalled(replaced.copy(replacementDate = StatsFixtures.at(day.minusDays(1)))))
        assertFalse(ConsumableChainRepair.isReplacedBeforeInstalled(filter(2, 10_000)))
    }

    @Test
    fun `забытая установка до снятия последнего расходника не становится активной`() {
        val removed = filter(1, 10_000, active = false)
            .copy(replacementMileage = 30_000, replacementDate = StatsFixtures.at(day.plusDays(300)))
        val between = filter(2, 20_000)
        val plan = ConsumableChainRepair.insertPlan(listOf(removed), removed.category, 20_000, between.installationDate)
        assertFalse(plan.isActive)
        assertEquals(30_000, plan.replacementMileage)

        val later = filter(3, 40_000)
        assertTrue(ConsumableChainRepair.insertPlan(listOf(removed), removed.category, 40_000, later.installationDate).isActive)
    }

    @Test
    fun `из трёх активных каждый закрывается следующим, а не последним`() {
        val changed = ConsumableChainRepair.keepSingleActive(listOf(filter(3, 30_000), filter(1, 10_000), filter(2, 20_000)), 9)
        assertEquals(mapOf(1L to 20_000, 2L to 30_000), changed.associate { it.id to it.replacementMileage })
        assertTrue(changed.none { it.isActive })
    }

    @Test
    fun `объём щупа не проверяется там, где поля нет`() {
        assertTrue(AddCarState(oilConsumptionEnabled = true, fuelType = "Бензин").showsOilDipstick)
        assertFalse(AddCarState(oilConsumptionEnabled = true, fuelType = "Электро").showsOilDipstick)
        assertFalse(AddCarState(oilConsumptionEnabled = false, fuelType = "Бензин").showsOilDipstick)
    }

    @Test
    fun `автокопии нечего сохранять после ручной`() {
        assertFalse(BackupCatchUpPolicy.hasUnsavedChanges(lastDataChange = 100, lastBackup = 200, now = Long.MAX_VALUE))
        assertFalse(BackupCatchUpPolicy.hasUnsavedChanges(lastDataChange = 200, lastBackup = 200, now = Long.MAX_VALUE))
        assertTrue(BackupCatchUpPolicy.hasUnsavedChanges(lastDataChange = 201, lastBackup = 200, now = Long.MAX_VALUE))
        assertTrue("копий ещё не было", BackupCatchUpPolicy.hasUnsavedChanges(lastDataChange = 0, lastBackup = 0, now = Long.MAX_VALUE))
    }

    @Test
    fun `занятый Диск — повод повторить`() {
        assertEquals(BackupErrorType.SERVER, BackupErrorClassifier.classify(YandexDiskException(423)))
    }

    @Test
    fun `доли круга до десятых, мелочь не превращается в ноль`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.US)
            assertEquals("33.3%", pieShareText(1 / 3f))
            assertEquals("100%", pieShareText(1f))
            assertEquals("<0.1%", pieShareText(0.0004f))
            assertEquals("0%", pieShareText(0f))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `месяц на графике — «май», а не «мая»`() {
        assertTrue(StatisticsLabels(Locale("ru")).monthShort(Month.MAY).startsWith("май"))
        assertEquals("May", StatisticsLabels(Locale.ENGLISH).monthShort(Month.MAY))
    }

    @Test
    fun `записи до 2000 года входят во «Всё время»`() {
        val (start, _) = StatisticsPeriodRange.of(StatisticsPeriod.ALL_TIME, day)
        assertTrue(start < LocalDate.of(1985, 1, 1))
    }

    @Test
    fun `погрешность Double не создаёт строку ремонта`() {
        // 0,1 + 0,2 = 0,30000000000000004
        val split = EventComposition.split(0.1 + 0.2, null, listOf(0.3), emptyList())
        assertEquals(0.0, split.repair, 0.0)
        assertEquals("копейка — уже деньги", 0.01,
            EventComposition.split(0.31, MaintenanceType.REPAIR, listOf(0.3), emptyList()).repair, 1e-9)
    }

    @Test
    fun `число в поле правки — без хвостов и экспоненты`() {
        assertEquals("40", 40.0.toDecimalInput())
        assertEquals("41.325", 41.325.toDecimalInput())
        assertEquals("10000000", 1.0E7.toDecimalInput())
        assertEquals("0", 0.0.toDecimalInput())
    }
}
