package com.carlog.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Единица масла (1.4.1) — только ввод и показ, в базе литры. Главное: введённое в мл
 * сохраняется в литрах без потерь, а перевод туда и обратно не искажает число.
 */
class OilVolumeUnitTest {

    private val ml = OilVolumeUnit.MILLILITERS
    private val l = OilVolumeUnit.LITERS

    @Test
    fun `ввод в миллилитрах сохраняется в литрах`() {
        assertEquals(0.3, ml.parseToLiters("300")!!, 1e-9)
        assertEquals(1.5, ml.parseToLiters("1 500")!!, 1e-9)
        assertEquals(0.25, ml.parseToLiters("250,0")!!, 1e-9)
    }

    @Test
    fun `ввод в литрах — как раньше`() {
        assertEquals(0.3, l.parseToLiters("0,3")!!, 1e-9)
        assertEquals(1.0, l.parseToLiters("1")!!, 1e-9)
    }

    @Test
    fun `пустой, нулевой и нечисловой ввод не принимается`() {
        listOf("", "0", "-100", "abc").forEach { raw ->
            assertNull(raw, ml.parseToLiters(raw))
            assertNull(raw, l.parseToLiters(raw))
        }
    }

    /** Правка сохранённого долива: в поле то же число, что ввели, и сохранение его не меняет */
    @Test
    fun `текст поля при правке переводится туда и обратно без искажений`() {
        val stored = 0.3
        assertEquals("300", ml.inputText(stored))
        assertEquals(stored, ml.parseToLiters(ml.inputText(stored))!!, 1e-9)
        assertEquals("0.3", l.inputText(stored))
        assertEquals(stored, l.parseToLiters(l.inputText(stored))!!, 1e-9)
    }

    @Test
    fun `показ объёма — литры с сотыми, миллилитры целыми`() {
        assertEquals("250", ml.formatVolume(0.25))
        assertEquals(java.text.DecimalFormat("0.##").format(0.25), l.formatVolume(0.25))
        // Дробных миллилитров не показываем: 0,2504 л — это «250 мл», а не «250,4»
        assertEquals("250", ml.formatVolume(0.2504))
    }

    /** «0,25» мл/1000 км вместо 250 было бы ошибкой на три порядка */
    @Test
    fun `расход на 1000 км в миллилитрах — в тысячу раз больше числа в литрах`() {
        assertEquals("250", ml.formatPer1000(0.25))
        assertEquals(java.text.DecimalFormat("0.00").format(0.25), l.formatPer1000(0.25))
    }

    @Test
    fun `неизвестное значение настройки — литры, как до 1_4_1`() {
        assertEquals(l, OilVolumeUnit.fromStored(null))
        assertEquals(l, OilVolumeUnit.fromStored(""))
        assertEquals(l, OilVolumeUnit.fromStored("GALLONS"))
        assertEquals(ml, OilVolumeUnit.fromStored("MILLILITERS"))
    }
}
