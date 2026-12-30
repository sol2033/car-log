package com.carlog.domain.model

/**
 * Размер шины вводится одними цифрами в маску. Хранится готовой строкой.
 *
 * У внедорожного формата ширина — с одним знаком после точки: 12.50 вводится как 12.5.
 */
enum class TireSizeFormat(val mask: String) {
    METRIC("###x## R##"),
    OFF_ROAD("##x##.# R##");

    val digits: Int get() = mask.count { it == '#' }
}

object TireSize {

    /** Цифры в маске: разделители появляются, только когда до них дошли */
    fun masked(format: TireSizeFormat, digits: String): String = buildString {
        var next = 0
        for (char in format.mask) {
            if (next >= digits.length) break
            append(if (char == '#') digits[next++] else char)
        }
    }

    fun digits(format: TireSizeFormat, raw: String): String = raw.filter { it in '0'..'9' }.take(format.digits)

    /** null — поле пустое или заполнено не до конца */
    fun stored(format: TireSizeFormat, digits: String): String? =
        if (digits.length == format.digits) masked(format, digits) else null

    fun isIncomplete(format: TireSizeFormat, digits: String): Boolean = digits.isNotEmpty() && digits.length < format.digits

    /** Сохранённый размер — обратно в поле */
    fun parse(stored: String?): Pair<TireSizeFormat, String> {
        val format = if (stored != null && '.' in stored) TireSizeFormat.OFF_ROAD else TireSizeFormat.METRIC
        return format to digits(format, stored.orEmpty())
    }

    /** Посадочный диаметр: «225x75 R16» → 16 */
    fun rim(stored: String?): Int? = stored?.substringAfter('R', "")?.trim()?.toIntOrNull()
}
