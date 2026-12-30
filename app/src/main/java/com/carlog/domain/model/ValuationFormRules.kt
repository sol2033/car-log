package com.carlog.domain.model

import com.carlog.util.toDecimalOrNull
import java.time.LocalDate
import com.carlog.R
import com.carlog.util.UiText

/**
 * Правила формы оценки рыночной стоимости (1.5.0). Чистые функции без IO (правило 9).
 *
 * Обязательны дата и оценка владельца. Диапазон рынка необязателен, но если начат —
 * нужны обе границы, и «от» не больше «до». Оценка владельца может быть вне диапазона:
 * машина в отличном состоянии стоит дороже рынка, и это не ошибка.
 */
object ValuationFormRules {

    fun estimateError(raw: String): UiText? {
        if (raw.isBlank()) return UiText(R.string.error_required_field)
        return positiveError(raw)
    }

    fun marketMinError(minRaw: String, maxRaw: String): UiText? = when {
        minRaw.isBlank() && maxRaw.isBlank() -> null
        minRaw.isBlank() -> UiText(R.string.error_market_both)
        else -> positiveError(minRaw)
    }

    fun marketMaxError(minRaw: String, maxRaw: String): UiText? {
        if (minRaw.isBlank() && maxRaw.isBlank()) return null
        if (maxRaw.isBlank()) return UiText(R.string.error_market_both)
        positiveError(maxRaw)?.let { return it }
        val min = minRaw.toDecimalOrNull() ?: return null
        val max = maxRaw.toDecimalOrNull() ?: return null
        return if (min > max) UiText(R.string.error_market_max_below_min) else null
    }

    fun dateError(date: LocalDate?, today: LocalDate): UiText? = when {
        date == null -> UiText(R.string.error_required_field)
        date.isAfter(today) -> UiText(R.string.error_date_future)
        else -> null
    }

    private fun positiveError(raw: String): UiText? {
        val value = raw.toDecimalOrNull()
        return if (value == null || value <= 0) UiText(R.string.error_positive_amount) else null
    }
}
