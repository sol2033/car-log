package com.carlog

import com.carlog.data.diagnostics.DiagnosticRedactor
import com.carlog.data.integrity.DataIntegrityChecker
import com.carlog.data.integrity.IntegrityFinding
import com.carlog.data.local.dao.AccidentDao
import com.carlog.data.local.dao.BreakdownDao
import com.carlog.data.local.dao.CarDao
import com.carlog.data.local.dao.ConsumableDao
import com.carlog.data.local.dao.PartDao
import com.carlog.data.local.dao.RefuelingDao
import com.carlog.data.repository.ImmediateTransaction
import com.carlog.data.repository.RefuelingRepository
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.ConsumableChainRepair
import com.carlog.domain.model.MileageFilter
import com.carlog.presentation.screens.report.ReportFormRules
import com.carlog.presentation.screens.report.ReportRangeMode
import com.carlog.presentation.screens.statistics.StatisticsCalculator
import com.carlog.presentation.screens.statistics.StatisticsGrouping
import com.carlog.presentation.screens.statistics.StatisticsPeriodRange
import com.carlog.presentation.screens.statistics.StatisticsQuery
import com.carlog.presentation.screens.statistics.StatisticsSource
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.DateUtils
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

/** BUG-216…219, 221, 225, 229, 232: расчёты и правила без Android */
class SixthAuditRulesTest {

    // region Статистика

    private val today = LocalDate.of(2025, 12, 29)

    private fun calculate(
        source: StatisticsSource,
        from: LocalDate = today.minusMonths(3),
        grouping: StatisticsGrouping = StatisticsGrouping.BY_MONTH
    ) = StatisticsCalculator.calculate(
        source,
        StatisticsQuery(
            startDate = DateUtils.startOfDayMillis(from), endDate = DateUtils.endOfDayMillis(today),
            grouping = grouping, mileageFilter = MileageFilter.AllMileage, locale = Locale("ru")
        )
    )

    /** BUG-247 */
    @Test
    fun `разделённый на колёса комплект остаётся одной покупкой`() {
        val set = StatsFixtures.wheel(1, today, 40_000.0)
        val parts = com.carlog.domain.model.WheelPosition.entries.mapIndexed { i, position ->
            set.copy(id = 1L + i, position = position, quantity = 1, cost = 10_000.0)
        }
        listOf(listOf(set), parts).forEach { wheels ->
            val item = calculate(StatsFixtures.source(wheels = wheels)).consumables!!.averagePerCategory.single()
            assertEquals(40_000.0, item.average, 0.01)
            assertEquals(1, item.count)
        }
    }

    /** BUG-249 */
    @Test
    fun `период без заправок не прячет средний расход`() {
        val old = today.minusYears(3)
        val refuelings = listOf(StatsFixtures.refueling(1, old, 3_000.0), StatsFixtures.refueling(2, old.plusDays(9), 3_000.0))
        val fuel = calculate(StatsFixtures.source(refuelings = refuelings), from = today.minusDays(6)).fuel!!
        assertEquals(0.0, fuel.totalFuelCost, 0.0)
        assertEquals(0.0, fuel.fuelTypes.single().totalLiters, 0.0)
        val whole = calculate(StatsFixtures.source(refuelings = refuelings), from = old).fuel!!
        assertEquals("расход тот же, что за всё время", whole.fuelTypes.single().summary, fuel.fuelTypes.single().summary)
    }

    @Test
    fun `замена без цены не занижает среднюю`() {
        val priced = StatsFixtures.consumable(1, today, 3_000.0)
        val unpriced = StatsFixtures.consumable(2, today.minusDays(20), null, mileage = 50_000)
        val stats = calculate(StatsFixtures.source(consumables = listOf(priced, unpriced))).consumables!!

        assertEquals(3_000.0, stats.averageMaintenanceCost, 0.01)
        assertEquals(3_000.0, stats.averagePerCategory.single().average, 0.01)
        assertEquals("замены считаются все", 2, stats.averagePerCategory.single().count)
    }

    @Test
    fun `цена ноль — это цена, а не её отсутствие`() {
        val stats = calculate(
            StatsFixtures.source(
                consumables = listOf(
                    StatsFixtures.consumable(1, today, 3_000.0),
                    StatsFixtures.consumable(2, today.minusDays(20), 0.0, mileage = 50_000)
                )
            )
        ).consumables!!
        assertEquals(1_500.0, stats.averageMaintenanceCost, 0.01)
        assertEquals(1_500.0, stats.averagePerCategory.single().average, 0.01)
    }

    @Test
    fun `ни одной цены — показывать в карточках нечего`() {
        val stats = calculate(StatsFixtures.source(consumables = listOf(StatsFixtures.consumable(1, today, null)))).consumables!!
        assertEquals(0.0, stats.averageMaintenanceCost, 0.0)
        assertTrue(stats.categorySpending.isEmpty() && stats.categoryDistribution.isEmpty() && stats.averagePerCategory.isEmpty())
    }

    @Test
    fun `месяцы без трат в начале периода видны нулями`() {
        val source = StatsFixtures.source(expenses = listOf(StatsFixtures.expense(1, today, 700.0)))
        assertEquals(listOf(0.0, 0.0, 0.0, 700.0), calculate(source).general!!.costTrend.map { it.amount })

        val allTime = calculate(source, from = StatisticsPeriodRange.ALL_TIME_START)
        assertEquals("«Всё время» — с первой записи", listOf(700.0), allTime.general!!.costTrend.map { it.amount })
    }

    @Test
    fun `без пробега покупки средний пробег не выдумывается`() {
        val expenses = listOf(StatsFixtures.expense(1, today, 700.0))
        fun needsInfo(mileage: Int?) = calculate(
            StatsFixtures.source(car = StatsFixtures.car(purchaseMileage = mileage), expenses = expenses)
        ).general!!.needsPurchaseDateInfo
        assertTrue(needsInfo(null))
        assertFalse(needsInfo(50_000))
    }

    // endregion

    @Test
    fun `новая точка отсчёта расхода снимает прежнюю`() = runTest {
        val dao = mockk<RefuelingDao>(relaxed = true) { coEvery { insertRefueling(any()) } returns 7 }
        val repository = RefuelingRepository(dao, ImmediateTransaction)
        val refueling = StatsFixtures.refueling(0, today, 2_000.0)

        repository.insertRefueling(refueling)
        coVerify(exactly = 0) { dao.clearConsumptionResetPoints(any(), any()) }

        val reset = refueling.copy(isConsumptionResetPoint = true)
        assertEquals(7L, repository.insertRefueling(reset))
        coVerifyOrder {
            dao.clearConsumptionResetPoints(1, any())
            dao.insertRefueling(reset)
        }
    }

    // region Дата против пробега

    private fun oil(id: Long, mileage: Int, date: LocalDate, removedAt: Int? = null, removed: LocalDate? = null) =
        StatsFixtures.consumable(id, date, 1_000.0, mileage = mileage).copy(
            category = "Масло в двигателе", isActive = removedAt == null,
            replacementMileage = removedAt, replacementDate = removed?.let(StatsFixtures::at)
        )

    private fun contradicts(chain: List<Consumable>, mileage: Int, date: LocalDate): Boolean {
        val category = "Масло в двигателе"
        val at = StatsFixtures.at(date)
        val plan = ConsumableChainRepair.insertPlan(chain, category, mileage, at)
        return ConsumableChainRepair.insertContradictsDates(chain, plan, category, mileage, at)
    }

    @Test
    fun `опечатка в годе видна, даже если прежний расходник уже снят`() {
        val removed = listOf(oil(1, 10_000, LocalDate.of(2025, 6, 1), 18_000, LocalDate.of(2025, 9, 1)))
        assertTrue("раньше установки прежнего", contradicts(removed, 25_000, LocalDate.of(2025, 2, 1)))
        assertTrue("раньше его снятия", contradicts(removed, 25_000, LocalDate.of(2025, 7, 1)))
        assertFalse(contradicts(removed, 25_000, LocalDate.of(2026, 2, 1)))
        assertFalse("в день снятия — можно", contradicts(removed, 18_000, LocalDate.of(2025, 9, 1)))
    }

    @Test
    fun `вставка в разрыв сверяется с обоими соседями`() {
        val chain = listOf(
            oil(1, 10_000, LocalDate.of(2025, 6, 1), 18_000, LocalDate.of(2025, 9, 1)),
            oil(2, 20_000, LocalDate.of(2025, 11, 1))
        )
        assertTrue(contradicts(chain, 19_000, LocalDate.of(2025, 5, 1)))
        assertTrue(contradicts(chain, 19_000, LocalDate.of(2025, 12, 1)))
        assertFalse(contradicts(chain, 19_000, LocalDate.of(2025, 10, 1)))
    }

    @Test
    fun `давняя ошибка в истории не мешает новой замене`() {
        val chain = listOf(
            oil(1, 10_000, LocalDate.of(2027, 1, 1), 20_000, LocalDate.of(2025, 3, 1)),
            oil(2, 20_000, LocalDate.of(2025, 3, 1))
        )
        assertFalse(contradicts(chain, 30_000, LocalDate.of(2025, 12, 1)))
    }

    @Test
    fun `смена категории сверяется с соседями новой категории`() {
        val filter = StatsFixtures.consumable(1, LocalDate.of(2025, 1, 1), 500.0, mileage = 30_000)
        val all = listOf(filter, oil(2, 20_000, LocalDate.of(2025, 6, 1)))
        val moved = filter.copy(category = "Масло в двигателе")
        assertTrue(ConsumableChainRepair.editContradictsDates(all, filter, moved))
        assertFalse(ConsumableChainRepair.editContradictsDates(all, filter, filter.copy(cost = 1.0)))
    }

    // endregion

    @Test
    fun `повисший id удалённой запчасти — не повод обнулить стоимость`() = runTest {
        val event = StatsFixtures.breakdown(1, today, 5_000.0, partIds = listOf(5))
        val breakdowns = mockk<BreakdownDao>(relaxed = true) { every { getBreakdownsByCarId(1) } returns flowOf(listOf(event)) }
        val parts = mockk<PartDao>(relaxed = true) { every { getPartsByCarId(1) } returns flowOf(emptyList()) }
        val checker = DataIntegrityChecker(
            mockk<CarDao>(relaxed = true) { coEvery { getAllCarsOnce() } returns listOf(StatsFixtures.car()) },
            parts, breakdowns,
            mockk<AccidentDao>(relaxed = true) { every { getAccidentsByCarId(1) } returns flowOf(emptyList()) },
            mockk<ConsumableDao>(relaxed = true) { every { getConsumablesByCarId(1) } returns flowOf(emptyList()) },
            ImmediateTransaction
        )
        suspend fun mismatches() = checker.scan().filterIsInstance<IntegrityFinding.BreakdownCostMismatch>()
        assertTrue(mismatches().isEmpty())

        // Условие теста: с живой запчастью расхождение находится
        every { parts.getPartsByCarId(1) } returns flowOf(listOf(StatsFixtures.part(5, today, 3_000.0)))
        assertEquals(1, mismatches().size)
    }

    @Test
    fun `имя документа с пробелами скрывается целиком`() {
        listOf(
            "Missing file for primary:Download/Иванов Сергей полис.pdf at /storage/emulated/0/x" to
                "Missing file for *** at ***",
            "FileNotFoundException: 1A2B-3C4D:Мои документы/ПТС Иванов.pdf: open failed" to
                "FileNotFoundException: ***: open failed"
        ).forEach { (raw, clean) -> assertEquals(clean, DiagnosticRedactor.redact(raw)) }
        assertEquals("at home: ok", DiagnosticRedactor.redact("at home: ok"))
    }

    @Test
    fun `пустой пробег и перевёрнутый диапазон — разные ошибки`() {
        fun error(from: String, to: String) = ReportFormRules.rangeError(ReportRangeMode.MILEAGE, from, to)
        assertEquals(R.string.stats_mileage_range_error, error("1000", ""))
        assertEquals(R.string.report_range_invalid, error("5000", "1000"))
        assertEquals(R.string.report_range_invalid, ReportFormRules.rangeError(ReportRangeMode.DATES, "", ""))
    }
}
