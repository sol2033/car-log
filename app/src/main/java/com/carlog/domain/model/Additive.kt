package com.carlog.domain.model

import com.carlog.util.moneyInputError
import com.carlog.util.toDecimalInput
import com.carlog.util.toDecimalOrNull
import com.carlog.util.toMoneyInput
import com.carlog.util.UiText

/** «Добавлена присадка» в форме масла и заправки: переключатель, название и стоимость */
data class AdditiveInput(
    val on: Boolean = false,
    val name: String = "",
    val cost: String = ""
) : java.io.Serializable {
    val error: UiText? get() = if (on) moneyInputError(cost) else null
    val savedName: String? get() = if (on) name.trim().ifBlank { null } else null
    val savedCost: Double? get() = if (on) cost.toDecimalOrNull() else null

    companion object {
        fun fromSaved(name: String?, cost: Double?) =
            AdditiveInput(name != null || cost != null, name.orEmpty(), cost?.toMoneyInput().orEmpty())
    }
}

/** «Залит AdBlue» в заправке дизеля */
data class AdBlueInput(
    val on: Boolean = false,
    val liters: String = "",
    val cost: String = ""
) : java.io.Serializable {
    val litersError: UiText? get() = if (on) CarFormRules.volumeError(liters, required = false) else null
    val costError: UiText? get() = if (on) moneyInputError(cost) else null
    val savedLiters: Double? get() = if (on) liters.toDecimalOrNull() else null
    val savedCost: Double? get() = if (on) cost.toDecimalOrNull() else null

    companion object {
        fun supports(fuelType: String): Boolean = FuelConsumptionCalculator.fuelGroup(fuelType) == FuelConsumptionCalculator.DIESEL

        fun fromSaved(liters: Double?, cost: Double?) =
            AdBlueInput(liters != null || cost != null, liters?.toDecimalInput().orEmpty(), cost?.toMoneyInput().orEmpty())
    }
}

/**
 * Присадка в масле. `Consumable.cost` хранит сумму **вместе** с присадкой: статистика, стоимость
 * ТО и сверка читают одно поле, и посчитать присадку дважды или потерять её негде. Отдельно
 * цена масла видна только в формах и карточке.
 */
object OilAdditive {
    fun supports(category: String): Boolean = category in ConsumableCategories.OILS_WITH_ADDITIVE

    /** Цена самого масла: поле «Стоимость» в форме */
    fun oilCost(total: Double?, additiveCost: Double?): Double? {
        if (total == null || additiveCost == null) return total
        return (Math.round((total - additiveCost) * 100) / 100.0).coerceAtLeast(0.0)
    }

    fun total(oilCost: Double?, additiveCost: Double?): Double? =
        if (oilCost == null && additiveCost == null) null else (oilCost ?: 0.0) + (additiveCost ?: 0.0)
}
