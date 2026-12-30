package com.carlog.domain.model

import com.carlog.util.UiText
import com.carlog.util.moneyInputError
import com.carlog.util.toMileageOrNull

/** Поля одной записи шин или дисков: весь комплект ([position] null) или одно колесо */
data class WheelItemInput(
    val kind: WheelKind,
    val id: Long = 0,
    val splitFrom: Long? = null,
    val position: WheelPosition? = null,
    val manufacturer: String = "",
    val model: String = "",
    val sizeFormat: TireSizeFormat = TireSizeFormat.METRIC,
    val sizeDigits: String = "",
    val loadIndex: String = "",
    val speedIndex: String? = null,
    val marking: TireMarking? = null,
    val discType: DiscType? = null,
    val diameter: String = "",
    val width: String = "",
    val offset: String = "",
    val boltPattern: String = "",
    val centerBore: String = "",
    val price: QuantityPriceInput = QuantityPriceInput(quantity = WheelRules.WHEELS),
    val initialKm: String = "",
    val purchaseDate: Long,
    val purchaseMileage: String = "",
    val intervalMileage: String = "",
    val intervalDays: String = "",
    // Цена осталась в старом расходнике «Шины»: здесь её не вводят, только показывают
    val recordedCost: Double? = null
) : java.io.Serializable {

    val sizeError: UiText?
        get() = if (kind == WheelKind.TIRE && TireSize.isIncomplete(sizeFormat, sizeDigits)) {
            UiText(com.carlog.R.string.wheel_error_size)
        } else null
    val priceError: UiText? get() = moneyInputError(price.price)
    val initialKmError: UiText?
        get() = if (initialKm.isBlank() || initialKm.toMileageOrNull() != null) null
            else UiText(com.carlog.R.string.error_mileage_whole)
    val purchaseMileageError: UiText? get() = BreakdownFormRules.mileageError(purchaseMileage)
    val hasError: Boolean
        get() = listOfNotNull(
            sizeError, priceError, initialKmError, purchaseMileageError,
            ConsumableFormRules.intervalError(intervalMileage), ConsumableFormRules.intervalError(intervalDays)
        ).isNotEmpty()

    /** @param original исходная запись: всё, чего нет в форме, остаётся как было */
    fun toItem(original: WheelItem?, carId: Long, now: Long): WheelItem {
        fun String.orNull() = trim().ifBlank { null }
        val tire = kind == WheelKind.TIRE
        val base = original ?: WheelItem(
            carId = carId, setId = null, kind = kind, quantity = price.quantity,
            purchaseDate = purchaseDate, purchaseMileage = 0, createdAt = now, updatedAt = now
        )
        return base.copy(
            position = position,
            quantity = price.quantity,
            manufacturer = manufacturer.orNull(),
            model = model.orNull(),
            size = if (tire) TireSize.stored(sizeFormat, sizeDigits) else null,
            loadIndex = if (tire) loadIndex.orNull() else null,
            speedIndex = if (tire) speedIndex else null,
            marking = if (tire) marking else null,
            discType = if (tire) null else discType,
            diameter = if (tire) null else diameter.orNull(),
            width = if (tire) null else width.orNull(),
            offset = if (tire) null else offset.orNull(),
            boltPattern = if (tire) null else boltPattern.orNull(),
            centerBore = if (tire) null else centerBore.orNull(),
            cost = price.total,
            initialKm = initialKm.toMileageOrNull() ?: 0,
            purchaseDate = purchaseDate,
            purchaseMileage = purchaseMileage.toMileageOrNull() ?: 0,
            replacementIntervalMileage = ConsumableFormRules.parseInterval(intervalMileage),
            replacementIntervalDays = ConsumableFormRules.parseInterval(intervalDays),
            updatedAt = now
        )
    }

    companion object {
        fun fromSaved(item: WheelItem, recordedCost: Double? = null): WheelItemInput {
            val (format, digits) = TireSize.parse(item.size)
            return WheelItemInput(
                kind = item.kind, id = item.id, position = item.position,
                manufacturer = item.manufacturer.orEmpty(), model = item.model.orEmpty(),
                sizeFormat = format, sizeDigits = digits,
                loadIndex = item.loadIndex.orEmpty(), speedIndex = item.speedIndex, marking = item.marking,
                discType = item.discType, diameter = item.diameter.orEmpty(), width = item.width.orEmpty(),
                offset = item.offset.orEmpty(), boltPattern = item.boltPattern.orEmpty(), centerBore = item.centerBore.orEmpty(),
                price = QuantityPriceInput.fromSaved(item.cost, item.quantity),
                initialKm = item.initialKm.takeIf { it > 0 }?.toString().orEmpty(),
                purchaseDate = item.purchaseDate, purchaseMileage = item.purchaseMileage.toString(),
                intervalMileage = item.replacementIntervalMileage?.toString().orEmpty(),
                intervalDays = item.replacementIntervalDays?.toString().orEmpty(),
                recordedCost = WheelRules.costShare(recordedCost, item.position).takeIf { item.cost == null }
            )
        }

        /** Комплект — в четыре колеса с теми же данными; деньги делятся */
        fun split(whole: WheelItemInput): List<WheelItemInput> {
            val costs = WheelRules.splitCost(whole.price.total)
            return WheelPosition.entries.map { position ->
                whole.copy(
                    id = 0, splitFrom = whole.id.takeIf { it != 0L }, position = position,
                    price = QuantityPriceInput.fromSaved(costs?.get(position.ordinal), 1),
                    recordedCost = WheelRules.costShare(whole.recordedCost, position)
                )
            }
        }

        /** Четыре колеса — в комплект: поля берутся у первого, деньги складываются */
        fun merge(wheels: List<WheelItemInput>): WheelItemInput {
            val first = wheels.minBy { it.position ?: WheelPosition.FRONT_LEFT }
            val costs = wheels.mapNotNull { it.price.total }
            val recorded = wheels.mapNotNull { it.recordedCost }
            return first.copy(
                id = first.splitFrom ?: first.id, splitFrom = null, position = null,
                price = QuantityPriceInput.fromSaved(if (costs.isEmpty()) null else costs.sum(), WheelRules.WHEELS),
                recordedCost = if (recorded.isEmpty()) null else recorded.sum()
            )
        }
    }
}
