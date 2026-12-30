package com.carlog.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Количество и цена позиции (1.4.1): в БД всегда сумма за позицию, режим — только способ
 * её ввести. Главное, что проверяется: переключения не меняют сумму молча.
 */
class QuantityPriceTest {

    @Test
    fun `одна штука — цена и есть сумма в любом режиме`() {
        assertEquals(1_500.0, QuantityPriceInput(1, "1500", PriceMode.PER_UNIT).total!!, 0.001)
        assertEquals(1_500.0, QuantityPriceInput(1, "1500", PriceMode.TOTAL).total!!, 0.001)
        assertFalse(QuantityPriceInput(1, "1500").showsModeToggle)
    }

    @Test
    fun `за штуку — сумма умножается на количество`() {
        val input = QuantityPriceInput(2, "1500,50", PriceMode.PER_UNIT)
        assertEquals(3_001.0, input.total!!, 0.001)
        assertEquals(1_500.5, input.unitPrice!!, 0.001)
        assertTrue(input.showsModeToggle)
    }

    @Test
    fun `за все — сумма как введена, цена штуки выводится`() {
        val input = QuantityPriceInput(3, "1000", PriceMode.TOTAL)
        assertEquals(1_000.0, input.total!!, 0.001)
        assertEquals(333.33, input.unitPrice!!, 0.001)
    }

    @Test
    fun `умножение не оставляет хвостов двоичной арифметики`() {
        // 0.1 × 3 = 0.30000000000000004 без округления
        assertEquals(0.3, QuantityPriceInput(3, "0.1", PriceMode.PER_UNIT).total!!, 0.0)
    }

    @Test
    fun `пустая или нечисловая цена — суммы нет`() {
        assertNull(QuantityPriceInput(2, "").total)
        assertNull(QuantityPriceInput(2, "abc").total)
        assertNull(QuantityPriceInput(2, "").unitPrice)
    }

    @Test
    fun `смена режима сохраняет сумму`() {
        val total = QuantityPriceInput(2, "3000", PriceMode.TOTAL)
        val perUnit = total.withMode(PriceMode.PER_UNIT)
        assertEquals("1500", perUnit.price)
        assertEquals(3_000.0, perUnit.total!!, 0.001)

        val back = perUnit.withMode(PriceMode.TOTAL)
        assertEquals("3000", back.price)
        assertEquals(3_000.0, back.total!!, 0.001)
    }

    @Test
    fun `смена режима без введённой цены только переключает режим`() {
        val switched = QuantityPriceInput(2, "", PriceMode.PER_UNIT).withMode(PriceMode.TOTAL)
        assertEquals(PriceMode.TOTAL, switched.mode)
        assertEquals("", switched.price)
    }

    @Test
    fun `количество не выходит за границы`() {
        assertEquals(QuantityPrice.MIN, QuantityPriceInput().withQuantity(0).quantity)
        assertEquals(QuantityPrice.MIN, QuantityPriceInput().withQuantity(-5).quantity)
        assertEquals(QuantityPrice.MAX, QuantityPriceInput().withQuantity(5_000).quantity)
    }

    @Test
    fun `сохранённая позиция, делящаяся до копейки, открывается в режиме за штуку`() {
        val input = QuantityPriceInput.fromSaved(total = 3_000.0, quantity = 2)
        assertEquals(PriceMode.PER_UNIT, input.mode)
        assertEquals("1500", input.price)
        assertEquals(3_000.0, input.total!!, 0.001)
    }

    /** 1000 на 3 в режиме «за штуку» стало бы 333,33 × 3 = 999,99 — копейка потерялась бы */
    @Test
    fun `сохранённая позиция, не делящаяся до копейки, открывается в режиме за все`() {
        val input = QuantityPriceInput.fromSaved(total = 1_000.0, quantity = 3)
        assertEquals(PriceMode.TOTAL, input.mode)
        assertEquals("1000", input.price)
        assertEquals(1_000.0, input.total!!, 0.001)
    }

    @Test
    fun `старая запись без количества открывается как раньше`() {
        val input = QuantityPriceInput.fromSaved(total = 2_499.9, quantity = 1)
        assertEquals("2499.9", input.price)
        assertEquals(2_499.9, input.total!!, 0.001)
        assertFalse(input.showsModeToggle)
    }

    @Test
    fun `новая позиция без цены`() {
        val input = QuantityPriceInput.fromSaved(total = null, quantity = 1)
        assertEquals("", input.price)
        assertNull(input.total)
    }

    @Test
    fun `делимость считается в копейках`() {
        assertTrue(QuantityPrice.dividesEvenly(0.04, 4))
        assertTrue(QuantityPrice.dividesEvenly(1_234.56, 1))
        assertFalse(QuantityPrice.dividesEvenly(0.05, 4))
    }

    @Test
    fun `количество не спрашивается у жидкостей`() {
        val fluid = ConsumableCategories.FLUID_CATEGORIES.first()
        assertFalse(ConsumableFormRules.supportsQuantity(fluid))
        assertFalse(ConsumableFormRules.supportsQuantity(""))
        assertTrue(ConsumableFormRules.supportsQuantity(ConsumableCategories.OTHER))
    }

    /** BUG-038: 1 000 на 3 штуки после «за штуку» превращалось в 999,99 */
    @Test
    fun `переключение на цену за штуку не теряет копейку`() {
        val perUnit = QuantityPriceInput(3, "1000", PriceMode.TOTAL).withMode(PriceMode.PER_UNIT)
        assertEquals(1_000.0, perUnit.total!!, 0.0001)
        assertEquals("то же количество и та же цена сумму не сбрасывают", 1_000.0,
            perUnit.withQuantity(3).withPrice(perUnit.price).total!!, 0.0001)
        assertEquals(1_000.0, perUnit.withMode(PriceMode.TOTAL).total!!, 0.0001)
    }

    @Test
    fun `после правки цены или количества сумма считается заново`() {
        val perUnit = QuantityPriceInput(3, "1000", PriceMode.TOTAL).withMode(PriceMode.PER_UNIT)
        assertEquals(1_200.0, perUnit.withPrice("400").total!!, 0.0001)
        assertEquals(666.66, perUnit.withQuantity(2).total!!, 0.0001)
        assertNull(perUnit.withPrice("").total)
    }

    /** BUG-086: у новой позиции вторая штука сумму удваивала, а у сохранённой — нет */
    @Test
    fun `вторая штука удваивает сумму и у сохранённой позиции`() {
        val saved = QuantityPriceInput.fromSaved(total = 1_500.0, quantity = 1)
        assertEquals(1_500.0, saved.total!!, 0.001)
        assertEquals(3_000.0, saved.withQuantity(2).total!!, 0.001)
    }
}
