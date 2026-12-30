package com.carlog.domain.model

import com.carlog.util.toDecimalOrNull
import com.carlog.util.toMileageOrNull
import com.carlog.R
import com.carlog.util.UiText
import java.time.LocalDate

/**
 * Правила формы автомобиля. Чистые функции без IO (правило 9).
 */
object CarFormRules {

    /**
     * Ошибка поля объёма (бак, баллон, батарея).
     *
     * Обязательно только при добавлении машины: у машин, заведённых до 1.4.0, объёма нет,
     * и требовать его при любой правке карточки (сменили цвет — введи бак) незачем —
     * статистика сама попросит его указать.
     */
    fun volumeError(raw: String, required: Boolean): UiText? {
        if (raw.isBlank()) return if (required) UiText(R.string.error_required_field) else null
        val value = raw.toDecimalOrNull()
        return if (value == null || value <= 0) UiText(R.string.error_positive_number) else null
    }

    /**
     * Пробег при покупке не может быть больше текущего: иначе «пробег с покупки» отрицательный,
     * и средний пробег в день в статистике уходил в минус. Разбор ввода — на совести
     * `BreakdownFormRules.mileageError`, здесь только сравнение разобранных значений.
     */
    fun purchaseMileageError(purchaseRaw: String, currentRaw: String): UiText? {
        val purchase = purchaseRaw.toMileageOrNull() ?: return null
        val current = currentRaw.toMileageOrNull() ?: return null
        return if (purchase > current) UiText(R.string.error_above_current_mileage) else null
    }

    /**
     * Год выпуска необязателен, но введённое не числом («2015.», «15 г.») раньше молча
     * сохранялось как «не указан» и стирало прежний год.
     */
    fun yearError(raw: String, currentYear: Int = LocalDate.now().year): UiText? {
        if (raw.isBlank()) return null
        // Год вперёд: модельный год нового автомобиля опережает календарный
        val lastYear = currentYear + 1
        val year = raw.trim().toIntOrNull()
        return if (year == null || year !in FIRST_YEAR..lastYear) {
            UiText(R.string.error_car_year, FIRST_YEAR.toString(), lastYear.toString())
        } else null
    }

    /** Первый серийный автомобиль */
    private const val FIRST_YEAR = 1886

    /**
     * Цена покупки необязательна, но если указана — положительное число: на неё делятся
     * расходы в статистике («топливо — 5% стоимости машины»), и ноль дал бы деление на ноль.
     * Разбор — тот же, что у денежных полей (`toDecimalOrNull`: запятая, «1 500 000»).
     */
    fun purchasePriceError(raw: String): UiText? {
        if (raw.isBlank()) return null
        val value = raw.toDecimalOrNull()
        return if (value == null || value <= 0) UiText(R.string.error_positive_amount) else null
    }
}
