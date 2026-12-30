package com.carlog.domain.model

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Поломка части позиции: из двух шаровых сломалась одна (1.4.1).
 *
 * «Сломана» относится ко всей записи, поэтому позиция делится на две: сломанные штуки
 * и рабочий остаток. Так фильтры, ресурс, отчёт и статистика продолжают работать с целой
 * записью и о частичной поломке не знают.
 *
 * Сломанная часть **остаётся исходной записью** (тот же id): карточка после отметки, как и
 * раньше, показывает сломанную запчасть, а её фото не переезжают. Рабочий остаток — новая
 * запись, ей нужны копии фото и место в привязках события (это делает `PartRepository`).
 *
 * Деньги не меняются: доли цены и стоимости установки делятся пропорционально штукам и
 * в сумме дают исходное до копейки — остаток округления уходит рабочей части.
 */
object PartBreakSplit {

    data class Result(
        /** Сломанные штуки: исходная запись с тем же id */
        val broken: Part,
        /** Рабочий остаток — новая запись (id = 0); null, если сломались все штуки */
        val remaining: Part?
    )

    fun split(
        part: Part,
        brokenCount: Int,
        breakdownDate: Long,
        breakdownMileage: Int,
        now: Long
    ): Result {
        val total = part.quantity.coerceAtLeast(1)
        val broken = brokenCount.coerceIn(1, total)
        val brokenFields = part.copy(
            isBroken = true,
            breakdownDate = breakdownDate,
            breakdownMileage = breakdownMileage,
            mileageDriven = drivenMileage(part.installMileage, breakdownMileage),
            updatedAt = now
        )
        if (broken == total) return Result(broken = brokenFields, remaining = null)

        val brokenPrice = share(part.price, broken, total)
        val brokenService = part.servicePrice?.let { share(it, broken, total) }
        return Result(
            broken = brokenFields.copy(
                quantity = broken,
                price = brokenPrice,
                servicePrice = brokenService
            ),
            remaining = part.copy(
                id = 0,
                quantity = total - broken,
                price = rest(part.price, brokenPrice),
                servicePrice = part.servicePrice?.let { rest(it, brokenService!!) },
                createdAt = now,
                updatedAt = now
            )
        )
    }

    /**
     * Сколько запчасть прошла до поломки; null — не сломана или пробег поломки не указан.
     * Не меньше нуля: пробег события могли исправить уже после отметки о поломке.
     */
    fun drivenMileage(installMileage: Int, breakdownMileage: Int?): Int? =
        breakdownMileage?.let { (it - installMileage).coerceAtLeast(0) }

    /** Доля суммы за [count] из [total] штук, до копейки */
    private fun share(amount: Double, count: Int, total: Int): Double =
        BigDecimal.valueOf(amount)
            .multiply(BigDecimal(count))
            .divide(BigDecimal(total), 2, RoundingMode.HALF_UP)
            .toDouble()

    /** Остаток суммы без доли: вычитание в BigDecimal, чтобы сумма двух записей совпала */
    private fun rest(amount: Double, share: Double): Double =
        BigDecimal.valueOf(amount).subtract(BigDecimal.valueOf(share)).toDouble()
}
