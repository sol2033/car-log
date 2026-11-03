package com.carlog.domain.model

import com.carlog.util.toDecimalOrNull
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * В чём показывать и вводить объёмы масла: доливы, падение уровня, расход на 1000 км.
 *
 * Выбирается в настройках (1.4.1): у кого масло уходит литрами, удобны литры, а у кого
 * 200–300 мл за интервал — «0,25 л» читать неудобно и вводить тоже. **Хранится всё
 * по-прежнему в литрах** (`OilTopUp.volume`, расчёты [OilConsumptionCalculator]) — единица
 * влияет только на ввод и показ, поэтому формулы, статистика и бэкапы её не знают,
 * а смена настройки ничего не пересчитывает в базе.
 *
 * Объём щупа MIN–MAX сюда не относится: это характеристика машины, он всегда в литрах.
 */
enum class OilVolumeUnit(private val litersFactor: Double) {
    LITERS(1.0),
    MILLILITERS(1000.0);

    /** Литры из базы — в число для показа в этой единице */
    fun fromLiters(liters: Double): Double = liters * litersFactor

    /** Число, введённое в этой единице, — в литры для базы */
    fun toLiters(value: Double): Double = value / litersFactor

    /**
     * Разбор поля ввода: запятая и пробелы между разрядами допустимы («1 500», «0,3»).
     * null — пусто, не число или не больше нуля.
     */
    fun parseToLiters(raw: String): Double? =
        raw.toDecimalOrNull()?.takeIf { it > 0 }?.let(::toLiters)

    /** Литры — в текст поля ввода при правке записи (без единицы, без разделителей разрядов) */
    fun inputText(liters: Double): String = inputFormat().format(fromLiters(liters))

    /** Объём для показа, без подписи единицы: «0,25» в литрах, «250» в миллилитрах */
    fun formatVolume(liters: Double): String = volumeFormat().format(fromLiters(liters))

    /**
     * Расход на 1000 км, без подписи единицы. В литрах — два знака («0,25»), в мл — целые
     * («250»): сотые доли миллилитра ничего не значат, а «0,25» мл/1000 км было бы ошибкой
     * на три порядка.
     */
    fun formatPer1000(litersPer1000: Double): String = per1000Format().format(fromLiters(litersPer1000))

    private fun volumeFormat() = DecimalFormat(if (this == LITERS) "0.##" else "#,##0")
    private fun per1000Format() = DecimalFormat(if (this == LITERS) "0.00" else "#,##0")

    /** В поле ввода — без разделителей разрядов и с точкой: разбор их всё равно понимает */
    private fun inputFormat() =
        DecimalFormat(if (this == LITERS) "0.###" else "0", DecimalFormatSymbols(Locale.ROOT))

    companion object {
        /** Значение в настройках: имя константы. Неизвестное или пустое — литры, как до 1.4.1 */
        fun fromStored(value: String?): OilVolumeUnit =
            entries.firstOrNull { it.name == value } ?: LITERS
    }
}
