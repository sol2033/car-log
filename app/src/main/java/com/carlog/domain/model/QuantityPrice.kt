package com.carlog.domain.model

import com.carlog.util.toDecimalOrNull
import com.carlog.util.toMoneyInput
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Как введена цена позиции, у которой больше одной штуки (две шаровые, четыре свечи).
 *
 * Хранится всегда **сумма за позицию** (`Part.price`, `Consumable.cost`), а режим — только
 * способ её ввести. Поэтому статистика, стоимость события и «Проверка данных» продолжают
 * читать одно поле и о количестве не знают: деньги не могут ни задвоиться, ни потеряться.
 */
enum class PriceMode {
    /** Введена цена одной штуки, сумма = цена × количество */
    PER_UNIT,

    /** Введена сумма за все штуки сразу (так она записана в чеке) */
    TOTAL
}

/**
 * Поля «количество + цена» в форме: что ввёл пользователь и что из этого следует.
 *
 * Чистая модель без Compose — её разделяют окно запчасти события, окно расходника ТО
 * и отдельная форма запчасти, а тесты проверяют пересчёты без устройства.
 *
 * @property price текст поля цены — за штуку или за все, смотря по [mode].
 */
data class QuantityPriceInput(
    val quantity: Int = 1,
    val price: String = "",
    val mode: PriceMode = PriceMode.PER_UNIT,
    /**
     * Точная сумма, если она пришла из режима «за все» и на штуки без остатка не делится:
     * 1 000 на 3 — это 333,33 за штуку, но в базу должны уйти 1 000, а не 999,99.
     * Живёт, пока цену или количество не изменили.
     */
    val exactTotal: Double? = null
) : java.io.Serializable {
    /** Переключатель режима нужен, только когда штук больше одной: у одной цена и есть сумма */
    val showsModeToggle: Boolean get() = quantity > 1

    private val entered: Double? get() = price.toDecimalOrNull()

    /** Сумма за позицию — то, что уходит в БД. null — цена не разобралась или не введена */
    val total: Double?
        get() = exactTotal ?: entered?.let { value ->
            if (mode == PriceMode.PER_UNIT && quantity > 1) roundMoney(value * quantity) else value
        }

    /** Цена одной штуки — для подсказки «по 1 500 ₽ за шт.» в режиме суммы */
    val unitPrice: Double? get() = total?.let { QuantityPrice.unitPrice(it, quantity) }

    fun withQuantity(value: Int): QuantityPriceInput {
        val allowed = value.coerceIn(QuantityPrice.MIN, QuantityPrice.MAX)
        return if (allowed == quantity) this else copy(quantity = allowed, exactTotal = null)
    }

    fun withPrice(value: String): QuantityPriceInput =
        if (value == price) this else copy(price = value, exactTotal = null)

    /**
     * Смена режима пересчитывает текст поля так, чтобы **сумма не изменилась**: ввёл 3 000
     * «за все», переключился на «за штуку» — в поле 1 500, а не те же 3 000 (тогда сумма
     * молча выросла бы вдвое).
     */
    fun withMode(value: PriceMode): QuantityPriceInput {
        if (value == mode) return this
        val currentTotal = total ?: return copy(mode = value)
        val text = when (value) {
            PriceMode.PER_UNIT -> QuantityPrice.unitPrice(currentTotal, quantity)
            PriceMode.TOTAL -> currentTotal
        }.toMoneyInput()
        val exact = currentTotal.takeIf {
            value == PriceMode.PER_UNIT && !QuantityPrice.dividesEvenly(it, quantity)
        }
        return copy(mode = value, price = text, exactTotal = exact)
    }

    companion object {
        /**
         * Сохранённая позиция — обратно в поля формы. Режим «за штуку», если сумма делится
         * на количество до копейки (3 000 на 2 → по 1 500), иначе «за все»: 1 000 на 3
         * в режиме «за штуку» превратилось бы в 333,33 × 3 = 999,99 и потеряло копейку.
         * У одной штуки режим тоже «за штуку», как у новой позиции: добавили вторую —
         * сумма удвоилась.
         */
        fun fromSaved(total: Double?, quantity: Int): QuantityPriceInput {
            val safeQuantity = quantity.coerceIn(QuantityPrice.MIN, QuantityPrice.MAX)
            if (total == null) return QuantityPriceInput(quantity = safeQuantity)
            val mode = if (QuantityPrice.dividesEvenly(total, safeQuantity)) {
                PriceMode.PER_UNIT
            } else {
                PriceMode.TOTAL
            }
            val text = if (mode == PriceMode.PER_UNIT) {
                QuantityPrice.unitPrice(total, safeQuantity)
            } else {
                total
            }.toMoneyInput()
            return QuantityPriceInput(quantity = safeQuantity, price = text, mode = mode)
        }
    }
}

object QuantityPrice {
    const val MIN = 1
    const val MAX = 999

    /** Цена одной штуки по сумме позиции, до копеек */
    fun unitPrice(total: Double, quantity: Int): Double =
        if (quantity <= 1) total else roundMoney(total / quantity)

    /** Делится ли сумма на количество без остатка в копейках */
    fun dividesEvenly(total: Double, quantity: Int): Boolean {
        if (quantity <= 1) return true
        val cents = BigDecimal.valueOf(total).movePointRight(2).setScale(0, RoundingMode.HALF_UP)
        return cents.remainder(BigDecimal.valueOf(quantity.toLong())).signum() == 0
    }
}

private fun roundMoney(value: Double): Double =
    BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).toDouble()
