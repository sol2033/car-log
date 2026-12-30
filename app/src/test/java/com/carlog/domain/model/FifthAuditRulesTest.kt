package com.carlog.domain.model

import com.carlog.presentation.screens.statistics.StatsFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Расход топлива и цепочки замен: BUG-183, 184, 190, 191, 192 */
class FifthAuditRulesTest {

    // region Топливо

    private var nextId = 1L
    private fun fill(mileage: Int, liters: Double, type: String = "АИ-95", full: Boolean = false, km: Int? = null) = Refueling(
        id = nextId++, carId = 1, date = mileage * 1_000L + nextId, mileage = mileage, liters = liters, fuelType = type,
        isFullTank = full, fuelDistanceKm = km
    )

    @Test
    fun `доливка в начале отрезка в расход не идёт`() {
        val history = listOf(fill(10_000, 35.0, full = true), fill(10_000, 5.0, full = true), fill(10_500, 40.0, full = true))
        val average = FuelConsumptionCalculator.averageConsumption(history, hasGasEquipment = false, fullTankMode = true)!!
        assertEquals(8.0, average.per100Km, 0.001)
        assertTrue(average.basedOnFullTanks)
        val segment = FuelConsumptionCalculator.segmentsByRefueling(history, StatsFixtures.car(), true).values.single()
        assertEquals("средний и единственный отрезок сходятся", segment.per100Km, average.per100Km, 0.001)
    }

    @Test
    fun `доливка газа на том же пробеге не отключает точный расчёт`() {
        val gas = "Пропан"
        val exact = listOf(
            fill(10_000, 50.0, gas), fill(11_000, 70.0, gas, km = 750), fill(12_000, 70.0, gas, km = 750), fill(12_000, 10.0, gas)
        )
        val result = FuelConsumptionCalculator.averageConsumption(exact, hasGasEquipment = true)!!
        assertEquals(10.0, result.per100Km, 0.001)
        assertFalse(result.isApproximate)

        val unknown = exact.map { if (it.mileage == 11_000) it.copy(fuelDistanceKm = null) else it }
        assertTrue(FuelConsumptionCalculator.averageConsumption(unknown, hasGasEquipment = true)!!.isApproximate)
    }

    @Test
    fun `две группы топлива без галочки ГБО — расход приблизительный`() {
        val history = listOf(
            fill(10_000, 40.0, full = true), fill(10_300, 30.0, "Пропан", full = true),
            fill(10_600, 30.0, "Пропан", full = true), fill(11_000, 40.0, full = true)
        )
        val car = StatsFixtures.car()
        val groups = FuelConsumptionCalculator.summarize(history, car, fullTankMode = true)
        assertEquals(2, groups.size)
        assertTrue(groups.all { it.consumption!!.isApproximate })
        assertTrue(FuelConsumptionCalculator.segmentsByRefueling(history, car, true).getValue(history.last().id).isApproximate)

        // Дальше только бензин: отрезок без газа точен, хотя средний за всю историю — нет
        val later = history + fill(11_500, 40.0, full = true)
        val segments = FuelConsumptionCalculator.segmentsByRefueling(later, car, true)
        assertFalse(segments.getValue(later.last().id).isApproximate)

        val petrolOnly = listOf(fill(10_000, 40.0), fill(10_500, 40.0))
        assertFalse(FuelConsumptionCalculator.summarize(petrolOnly, car).single().consumption!!.isApproximate)
    }

    // endregion
    // region Цепочки

    private fun day(mileage: Int) = StatsFixtures.at(LocalDate.of(2024, 1, 1).plusDays(mileage / 100L))
    private fun item(id: Long, installed: Int, replaced: Int? = null, levelMl: Int? = null, category: String = OIL) =
        StatsFixtures.consumable(id, LocalDate.of(2024, 1, 1).plusDays(installed / 100L), 1.0, mileage = installed).copy(
            category = category, isActive = replaced == null, replacementMileage = replaced,
            replacementDate = replaced?.let(::day), oilLevelDropMl = levelMl
        )

    private fun List<Consumable>.edit(id: Long, change: (Consumable) -> Consumable): List<Consumable> {
        val original = first { it.id == id }
        val saved = ConsumableChainRepair.editPlan(this, original, change(original), 9).associateBy { it.id }
        return map { saved[it.id] ?: it }
    }

    private fun List<Consumable>.move(id: Long, mileage: Int) =
        edit(id) { it.copy(installationMileage = mileage, installationDate = day(mileage)) }

    private fun List<Consumable>.levels() = sortedBy { it.id }.map { it.oilLevelDropMl }
    private fun List<Consumable>.replaced() = sortedBy { it.id }.map { it.replacementMileage }

    @Test
    fun `замер уровня остаётся при масле, которое сняли`() {
        val chain = listOf(
            item(1, 20_000, 40_000, 100), item(2, 40_000, 60_000, 200), item(3, 60_000, 80_000, 300), item(4, 80_000)
        )
        val typo = chain.move(2, 400_000)
        assertEquals(listOf(60_000, null, 80_000, 400_000), typo.replaced())
        assertEquals("перед 60 000 мерили то, что стояло", listOf(200, null, 300, null), typo.levels())

        val back = typo.move(2, 40_000)
        assertEquals(chain.replaced(), back.replaced())
        assertEquals("замер перед 60 000 вернулся", listOf(null, 200, 300, null), back.levels())
        assertEquals(listOf(4L), back.filter { it.isActive }.map { it.id })
    }

    @Test
    fun `замер не считается дважды, когда запись осталась в истории`() {
        val chain = listOf(
            item(1, 20_000, 40_000, 100), item(2, 40_000, 60_000, 200), item(3, 60_000, 80_000), item(4, 80_000)
        )
        val moved = chain.move(2, 70_000)
        assertEquals(listOf(60_000, 80_000, 70_000, null), moved.replaced())
        assertEquals(listOf(200, null, null, null), moved.levels())
    }

    /** №1 в моторном масле, №2 и №3 по ошибке записаны в коробку */
    @Test
    fun `заменённые записи переносятся в категорию в любом порядке одинаково`() {
        val wrong = listOf(item(1, 54_000), item(2, 61_000, 71_000, category = GEARBOX), item(3, 71_000, category = GEARBOX))
        listOf(listOf(2L, 3L), listOf(3L, 2L)).forEach { order ->
            val fixed = order.fold(wrong) { chain, id -> chain.edit(id) { it.copy(category = OIL) } }
            assertEquals("$order", listOf(61_000, 71_000, null), fixed.replaced())
            assertEquals("$order", listOf(3L), fixed.filter { it.isActive }.map { it.id })
            assertNull("$order", ConsumableChainRepair.staleActive(fixed))
        }
    }

    @Test
    fun `уход из середины категории смыкает соседей`() {
        val chain = listOf(
            item(1, 20_000, 40_000, 100), item(2, 40_000, 60_000, 200), item(3, 60_000), item(4, 50_000, category = GEARBOX)
        )
        val moved = chain.edit(2) { it.copy(category = GEARBOX) }
        assertEquals(listOf(60_000, 50_000, null, null), moved.replaced())
        assertEquals("замер масла — у масла", listOf(200, null, null, null), moved.levels())
        assertEquals(listOf(3L, 4L), moved.filter { it.isActive }.map { it.id })
    }

    /** BUG-197 */
    @Test
    fun `установку сдвинули раньше снятия прошлого — он снят в день новой установки`() {
        // Между снятием №1 и установкой №2 был перерыв
        val chain = listOf(item(1, 20_000, 40_000, 100), item(2, 50_000))
        val overlapping = chain.move(2, 35_000)
        assertEquals(listOf(35_000, null), overlapping.replaced())
        assertEquals("замер остаётся у снятого масла", listOf(100, null), overlapping.levels())
        assertEquals("пересечения нет — перерыв остаётся", listOf(40_000, null), chain.move(2, 45_000).replaced())
    }

    /** BUG-196 */
    @Test
    fun `правка, спорящая датой с соседом, замечена, а прежний спор исправлять не мешает`() {
        val chain = listOf(item(1, 20_000, 40_000), item(2, 40_000, 60_000), item(3, 60_000))
        fun contradicts(all: List<Consumable>, id: Long, change: (Consumable) -> Consumable) =
            all.first { it.id == id }.let { ConsumableChainRepair.editContradictsDates(all, it, change(it)) }

        assertTrue("дата позже следующего", contradicts(chain, 2) { it.copy(installationDate = day(70_000)) })
        assertTrue("дата раньше предыдущего", contradicts(chain, 3) { it.copy(installationDate = day(10_000)) })
        assertTrue("пробег за следующим, дата прежняя", contradicts(chain, 2) { it.copy(installationMileage = 65_000) })
        assertFalse(contradicts(chain, 2) { it.copy(installationMileage = 45_000, installationDate = day(45_000)) })
        assertFalse("в один день — можно", contradicts(chain, 2) { it.copy(installationDate = day(60_000)) })

        val broken = chain.map { if (it.id == 2L) it.copy(installationMileage = 400_000) else it }
        assertFalse("исправление опечатки", contradicts(broken, 2) { it.copy(installationMileage = 40_000) })
    }

    // endregion

    private companion object {
        val OIL = OilConsumptionCalculator.ENGINE_OIL
        const val GEARBOX = "Масло в КПП"
    }
}
