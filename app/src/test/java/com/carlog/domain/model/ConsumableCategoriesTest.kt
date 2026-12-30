package com.carlog.domain.model

import com.carlog.presentation.screens.statistics.StatsFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsumableCategoriesTest {
    private val car = StatsFixtures.car()
    private fun all(car: Car) = ConsumableCategories.standardFor(car) + ConsumableCategories.additionalFor(car)

    @Test
    fun `убранные категории не предлагаются, даже если были выбраны`() {
        val removed = listOf("Жидкость омывателя", "AdBlue/DEF", "Шины", "Натяжители и ролики ремней", "Трансмиссионное масло")
        val offered = ConsumableCategories.availableFor(car, removed.toSet() + "Лампы ближнего света")
        assertTrue(offered.none { it in removed || it.startsWith("Присадк") })
        assertTrue("Лампы ближнего света" in offered)
        assertEquals("без повторов", all(car).size, all(car).toSet().size)
    }

    @Test
    fun `у убранных категорий есть подпись, куда идти, и нет напоминаний`() {
        val day = java.time.LocalDate.of(2026, 5, 1)
        ConsumableCategories.MOVED.keys.forEach { category ->
            val old = StatsFixtures.consumable(1, day, 500.0).copy(category = category, replacementIntervalDays = 1, isActive = true)
            assertTrue(category, category !in all(car))
            assertNull(category, ReminderRules.forConsumable(old, day.plusDays(5)))
        }
        assertEquals(6, ConsumableCategories.MOVED.size)
    }

    @Test
    fun `категории зависят от машины`() {
        val petrol = all(car.copy(fuelType = "Бензин", hasGasEquipment = false))
        val diesel = all(car.copy(fuelType = "Дизель"))
        val electric = all(car.copy(fuelType = "Электро"))
        assertFalse("Свечи накаливания" in petrol)
        assertTrue("Свечи зажигания" in petrol)
        assertFalse("Свечи зажигания" in diesel)
        assertTrue("Свечи накаливания" in diesel)
        assertFalse("Масло в двигателе" in electric)
        assertTrue("Колодки тормозные передние" in electric)
        assertFalse(ConsumableCategories.GAS_FILTERS in petrol)
        assertTrue(ConsumableCategories.GAS_FILTERS in all(car.copy(hasGasEquipment = true)))
    }

    @Test
    fun `общий ремень и отдельные идут подряд`() {
        val list = ConsumableCategories.ADDITIONAL_CATEGORIES
        val start = list.indexOf(ConsumableCategories.ACCESSORY_BELT)
        assertEquals(ConsumableCategories.SEPARATE_BELTS, list.subList(start + 1, start + 1 + ConsumableCategories.SEPARATE_BELTS.size))
        assertEquals(5, ConsumableCategories.SEPARATE_BELTS.size)
    }

    @Test
    fun `новая запись расходов — «Шиномонтаж» вместо «Шин» и «Дисков»`() {
        assertTrue(ExpenseCategories.TIRE_SERVICE in ExpenseCategories.ALL)
        assertTrue(ExpenseCategories.WHEELS !in ExpenseCategories.ALL && ExpenseCategories.TIRES !in ExpenseCategories.ALL)
    }

    @Test
    fun `цена масла и присадки складываются и разбираются обратно`() {
        assertEquals(3_500.0, OilAdditive.total(3_000.0, 500.0)!!, 0.0)
        assertEquals(3_000.0, OilAdditive.oilCost(3_500.0, 500.0)!!, 0.0)
        assertEquals(0.1, OilAdditive.oilCost(0.3, 0.2)!!, 0.0)
        assertEquals(500.0, OilAdditive.total(null, 500.0)!!, 0.0)
        assertNull(OilAdditive.total(null, null))
        assertFalse(OilAdditive.supports("Тормозная жидкость"))
        assertTrue(OilAdditive.supports("Масло в заднем мосту"))
    }

    @Test
    fun `выключенная присадка не сохраняется`() {
        val off = AdditiveInput(on = false, name = "MoS2", cost = "500")
        assertNull(off.savedName)
        assertNull(off.savedCost)
        assertNull(AdditiveInput(on = false, cost = "abc").error)
        assertTrue(AdditiveInput(on = true, cost = "abc").error != null)
        assertTrue(AdBlueInput.supports("Дизель") && !AdBlueInput.supports("АИ-95"))
        assertFalse(AdBlueInput().on)
    }
}
