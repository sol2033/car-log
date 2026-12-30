package com.carlog.domain.model

/** Серьёзность ДТП, как она лежит в базе */
object AccidentSeverity {
    const val MINOR = "Незначительная"
    const val MODERATE = "Средняя"
    const val SERIOUS = "Серьезная"
    const val TOTAL = "Тотальная"

    val ALL = listOf(MINOR, MODERATE, SERIOUS, TOTAL)

    /** Английский интерфейс раньше сохранял свои подписи вместо значений */
    private val savedInEnglish = mapOf(
        "Minor" to MINOR, "Moderate" to MODERATE, "Serious" to SERIOUS, "Total Loss" to TOTAL
    )

    fun normalize(value: String): String = savedInEnglish[value] ?: value
}
