package com.carlog.util

import com.carlog.R
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Единый разбор чисел из полей ввода.
 *
 * Регрессия: суммы с пробелами-разделителями («15 000» — ровно так приложение само их
 * показывает) не разбирались. Почти везде это была ошибка ввода, а в форме ДТП выплаты
 * и компенсация молча сохранялись как «не указано».
 */
class NumberInputTest {

    @Test
    fun `запятая и точка`() {
        assertEquals(1_500.5, "1500,5".toDecimalOrNull()!!, 0.0001)
        assertEquals(1_500.5, "1500.5".toDecimalOrNull()!!, 0.0001)
    }

    @Test
    fun `пробелы между разрядами, включая неразрывные`() {
        assertEquals(15_000.0, "15 000".toDecimalOrNull()!!, 0.0001)
        assertEquals(15_000.5, "15 000,5".toDecimalOrNull()!!, 0.0001)
        assertEquals(15_000.0, "15 000".toDecimalOrNull()!!, 0.0001)
        assertEquals(15_000.0, " 15000 ".toDecimalOrNull()!!, 0.0001)
    }

    @Test
    fun `мусор, пустота и нечисловые значения`() {
        assertNull("".toDecimalOrNull())
        assertNull("   ".toDecimalOrNull())
        assertNull("15к".toDecimalOrNull())
        assertNull("1,500.50".toDecimalOrNull())
        assertNull("NaN".toDecimalOrNull())
        assertNull("Infinity".toDecimalOrNull())
    }

    @Test
    fun `ошибка необязательного денежного поля`() {
        assertNull(moneyInputError(""))
        assertNull(moneyInputError("15 000"))
        assertNull(moneyInputError("0"))
        assertEquals(UiText(R.string.error_amount_number), moneyInputError("15к"))
        assertEquals(UiText(R.string.error_amount_number), moneyInputError("-500"))
    }

    /** `(54.99 * 41.4).toString()` давал «2276.5860000000002» прямо в поле суммы заправки */
    @Test
    fun `посчитанная сумма — до копеек и без хвостов`() {
        assertEquals("2276.59", (54.99 * 41.4).toMoneyInput())
        assertEquals("2300", 2300.0.toMoneyInput())
        assertEquals("1500.5", 1500.5.toMoneyInput())
        assertEquals("0.1", (0.1 + 0.2 - 0.2).toMoneyInput())
    }

    /** BUG-028: в английском интерфейсе «15,000» сохранялось как 15 рублей */
    @Test
    fun `в английском интерфейсе запятая перед тремя цифрами делит разряды`() = withLocale(Locale.ENGLISH) {
        assertEquals(15_000.0, "15,000".toDecimalOrNull()!!, 0.0001)
        assertEquals(1_234_567.5, "1,234,567.5".toDecimalOrNull()!!, 0.0001)
        assertEquals(80_000, "80,000".toMileageOrNull())
        // Не группировка — по-прежнему дробь
        assertEquals(1_500.5, "1500,5".toDecimalOrNull()!!, 0.0001)
        assertEquals(0.125, "0,125".toDecimalOrNull()!!, 0.0001)
        assertNull("1,50,000".toDecimalOrNull())
    }

    @Test
    fun `в русском интерфейсе запятая всегда дробная`() = withLocale(Locale("ru")) {
        assertEquals(15.0, "15,000".toDecimalOrNull()!!, 0.0001)
        assertNull("80,000".toMileageOrNull())
    }

    private fun withLocale(locale: Locale, block: () -> Unit) {
        val saved = Locale.getDefault()
        Locale.setDefault(locale)
        try { block() } finally { Locale.setDefault(saved) }
    }
}
