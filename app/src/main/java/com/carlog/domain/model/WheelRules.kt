package com.carlog.domain.model

import com.carlog.R
import com.carlog.util.DateUtils
import com.carlog.util.UiText
import com.carlog.util.toDecimalOrNull
import java.time.MonthDay

/** Что записать в базу. Новые строки — вместе со своими отрезками и замерами: id у них ещё нет */
data class WheelChange(
    val updatedItems: List<WheelItem> = emptyList(),
    val newItems: List<NewWheelItem> = emptyList(),
    val updatedUsages: List<WheelUsage> = emptyList(),
    val newUsages: List<WheelUsage> = emptyList(),
    val deletedItems: List<WheelItem> = emptyList()
)

data class NewWheelItem(
    val item: WheelItem,
    val usages: List<WheelUsage> = emptyList(),
    val treads: List<TreadMeasurement> = emptyList()
)

/** Даты сезонной смены шин из настроек */
data class TireSeasonDates(val summer: MonthDay = DEFAULT_SUMMER, val winter: MonthDay = DEFAULT_WINTER) {
    companion object {
        val DEFAULT_SUMMER: MonthDay = MonthDay.of(4, 1)
        val DEFAULT_WINTER: MonthDay = MonthDay.of(11, 1)
    }
}

/**
 * Правила колёс — чистые функции: что стоит на машине, сколько проехало и что меняется.
 *
 * Отрезки «стоял с … по …» ведутся у каждой шины и каждого диска, а не у комплекта: диск
 * может перейти от летних шин к зимним, а одну шину из четырёх — заменить.
 */
object WheelRules {
    const val WHEELS = 4

    /** ПДД: предельный остаток протектора, мм */
    const val MIN_TREAD_MM = 1.6
    const val MIN_WINTER_TREAD_MM = 4.0
    const val MAX_TREAD_MM = 30.0

    val SPEED_INDEXES = listOf("L", "M", "N", "P", "Q", "R", "S", "T", "U", "H", "V", "W", "Y", "ZR")

    enum class TreadStatus { OK, LOW, WORN }

    // region Что где стоит

    fun activeSets(data: WheelData): List<WheelSet> = data.sets.filter { it.archivedDate == null }

    fun itemsOf(data: WheelData, setId: Long): List<WheelItem> = data.items
        .filter { it.setId == setId && it.retiredDate == null }
        .sortedWith(compareBy({ it.kind }, { it.position }))

    fun reserve(data: WheelData): List<WheelItem> = data.items.filter { it.setId == null && it.retiredDate == null }

    fun retired(data: WheelData): List<WheelItem> =
        data.items.filter { it.retiredDate != null }.sortedByDescending { it.retiredDate }

    fun openUsage(data: WheelData, itemId: Long): WheelUsage? =
        data.usages.firstOrNull { it.itemId == itemId && it.toMileage == null }

    /** Комплект, который сейчас на машине */
    fun mountedSet(data: WheelData): WheelSet? = activeSets(data).firstOrNull { set ->
        itemsOf(data, set.id).any { openUsage(data, it.id) != null }
    }

    /** Пробег шины или диска: прежний плюс все отрезки на машине, открытый — по текущему пробегу */
    fun itemKm(data: WheelData, item: WheelItem, currentMileage: Int): Int =
        item.initialKm + data.usages.filter { it.itemId == item.id }
            .sumOf { ((it.toMileage ?: currentMileage) - it.fromMileage).coerceAtLeast(0) }

    // endregion

    // region Смена комплекта

    /**
     * Поставить [target] вместо того, что стоит.
     *
     * @param moveDiscs у новых шин нет своих дисков — переставить их на диски снятого комплекта
     */
    fun swap(data: WheelData, target: WheelSet, date: Long, mileage: Int, moveDiscs: Boolean): WheelChange {
        val current = mountedSet(data)
        val open = data.usages.filter { it.toMileage == null }
        val moved = if (moveDiscs && current != null && current.id != target.id) {
            itemsOf(data, current.id).filter { it.kind == WheelKind.DISC }.map { it.copy(setId = target.id) }
        } else emptyList()
        val mounted = itemsOf(data, target.id) + moved
        return WheelChange(
            updatedItems = moved,
            updatedUsages = open.map { it.copy(toDate = date, toMileage = mileage) },
            newUsages = mounted.map { WheelUsage(carId = it.carId, itemId = it.id, fromDate = date, fromMileage = mileage) }
        )
    }

    /** Можно ли поставить другой комплект: у перенесённых шин сперва надо указать сезон */
    fun mountError(data: WheelData, date: Long, mileage: Int): UiText? =
        if (mountedSet(data)?.season == WheelSeason.UNKNOWN) UiText(R.string.wheel_error_season_first)
        else swapError(data, date, mileage)

    /** Смена раньше, чем поставили нынешние колёса, дала бы отрицательный пробег */
    fun swapError(data: WheelData, date: Long, mileage: Int): UiText? {
        val open = data.usages.filter { it.toMileage == null }
        val fromMileage = open.maxOfOrNull { it.fromMileage } ?: return null
        val fromDate = open.maxOf { it.fromDate }
        return when {
            mileage < fromMileage -> UiText(R.string.wheel_error_mileage_before, fromMileage)
            DateUtils.toLocalDate(date).isBefore(DateUtils.toLocalDate(fromDate)) -> UiText(R.string.wheel_error_date_before)
            else -> null
        }
    }

    /** Когда поставили то, что стоит сейчас */
    fun lastSwap(data: WheelData): Pair<Long, Int>? = data.usages.filter { it.toMileage == null }
        .maxWithOrNull(compareBy({ it.fromMileage }, { it.fromDate }))?.let { it.fromDate to it.fromMileage }

    /** Исправить дату и пробег последней смены — у снятых и у поставленных колёс сразу */
    fun editLastSwap(data: WheelData, date: Long, mileage: Int): WheelChange {
        val (oldDate, oldMileage) = lastSwap(data) ?: return WheelChange()
        // Заменённые в тот же день шины ушли в историю с этой же датой
        val retired = data.items.filter { it.retiredDate == oldDate && it.retiredMileage == oldMileage }
            .map { it.copy(retiredDate = date, retiredMileage = mileage) }
        // «Купили и сразу поставили» — одно поле в форме замены: ошибка в нём была и в покупке.
        // Покупка перенесённых шин записана в старой карточке, она правится там
        val mountedThen = data.usages.filter { it.fromDate == oldDate && it.fromMileage == oldMileage }.map { it.itemId }.toSet()
        val bought = data.items.filter {
            it.id in mountedThen && it.sourceConsumableId == null && it.purchaseDate == oldDate && it.purchaseMileage == oldMileage
        }.map { it.copy(purchaseDate = date, purchaseMileage = mileage) }
        return WheelChange(updatedItems = retired + bought, updatedUsages = data.usages.mapNotNull { usage ->
            val from = usage.fromDate == oldDate && usage.fromMileage == oldMileage
            val to = usage.toDate == oldDate && usage.toMileage == oldMileage
            if (!from && !to) null else usage.copy(
                fromDate = if (from) date else usage.fromDate,
                fromMileage = if (from) mileage else usage.fromMileage,
                toDate = if (to) date else usage.toDate,
                toMileage = if (to) mileage else usage.toMileage
            )
        })
    }

    fun editLastSwapError(data: WheelData, date: Long, mileage: Int): UiText? {
        val (oldDate, oldMileage) = lastSwap(data) ?: return null
        val before = data.usages.filter {
            it.toDate == oldDate && it.toMileage == oldMileage && !(it.fromDate == oldDate && it.fromMileage == oldMileage)
        }
        val minMileage = before.maxOfOrNull { it.fromMileage } ?: return null
        return when {
            mileage < minMileage -> UiText(R.string.wheel_error_mileage_before, minMileage)
            DateUtils.toLocalDate(date).isBefore(DateUtils.toLocalDate(before.maxOf { it.fromDate })) ->
                UiText(R.string.wheel_error_date_before)
            else -> null
        }
    }

    // endregion

    // region Замена шин и дисков

    /**
     * Снять [old] и поставить на их место новые или лежавшие в запасе.
     *
     * @param toReserve старые ещё пригодятся: остаются в запасе, а не уходят в историю
     */
    fun replace(
        data: WheelData, set: WheelSet, old: List<WheelItem>, new: List<WheelItem>,
        toReserve: Boolean, date: Long, mileage: Int
    ): WheelChange {
        val mounted = mountedSet(data)?.id == set.id
        fun usage(item: WheelItem) = WheelUsage(carId = set.carId, itemId = item.id, fromDate = date, fromMileage = mileage)
        val (fromReserve, bought) = new.map { it.copy(setId = set.id) }.partition { it.id != 0L }
        return WheelChange(
            updatedItems = old.map {
                if (toReserve) it.copy(setId = null, position = null) else it.copy(retiredDate = date, retiredMileage = mileage)
            } + fromReserve,
            newItems = bought.map { NewWheelItem(it, if (mounted) listOf(usage(it)) else emptyList()) },
            updatedUsages = old.mapNotNull { openUsage(data, it.id) }.map { it.copy(toDate = date, toMileage = mileage) },
            newUsages = if (mounted) fromReserve.map(::usage) else emptyList()
        )
    }

    fun replaceError(data: WheelData, old: List<WheelItem>, date: Long, mileage: Int): UiText? {
        val ids = old.map { it.id }.toSet()
        return swapError(data.copy(usages = data.usages.filter { it.itemId in ids }), date, mileage)
    }

    /** Весь комплект — в историю */
    fun retireSet(data: WheelData, set: WheelSet, date: Long, mileage: Int): WheelChange =
        replace(data, set, itemsOf(data, set.id), emptyList(), toReserve = false, date = date, mileage = mileage)

    /** Подходит ли лежащее в запасе на это место: четыре — вместо четырёх, одно — вместо одного */
    fun fits(item: WheelItem, kind: WheelKind, quantity: Int): Boolean = item.kind == kind && item.quantity == quantity

    // endregion

    // region Разные колёса

    /**
     * Комплект — в четыре отдельных колеса. Пробег, отрезки и замеры у всех прежние, а деньги
     * делятся так, чтобы сумма не изменилась ни на копейку.
     */
    fun split(data: WheelData, item: WheelItem): WheelChange {
        if (item.position != null || item.quantity != WHEELS) return WheelChange()
        val costs = splitCost(item.cost)
        fun part(position: WheelPosition) =
            item.copy(position = position, quantity = 1, cost = costs?.get(position.ordinal))
        return WheelChange(
            updatedItems = listOf(part(WheelPosition.FRONT_LEFT)),
            newItems = (WheelPosition.entries - WheelPosition.FRONT_LEFT).map { position ->
                NewWheelItem(
                    part(position).copy(id = 0),
                    data.usages.filter { it.itemId == item.id }.map { it.copy(id = 0) },
                    data.treads.filter { it.itemId == item.id }.map { it.copy(id = 0) }
                )
            }
        )
    }

    fun splitCost(cost: Double?): List<Double>? {
        val cents = Math.round((cost ?: return null) * 100)
        val share = cents / WHEELS
        return List(WHEELS) { if (it == 0) (cents - share * (WHEELS - 1)) / 100.0 else share / 100.0 }
    }

    /** Доля колеса в цене комплекта, записанной в старой карточке «Шины»; у целого комплекта — вся */
    fun costShare(cost: Double?, position: WheelPosition?): Double? =
        if (position == null) cost else splitCost(cost)?.get(position.ordinal)

    /** Обратно в комплект — только если колёса действительно одинаковы, включая пробег */
    fun canMerge(data: WheelData, items: List<WheelItem>): Boolean {
        if (items.size != WHEELS || items.any { it.position == null }) return false
        fun look(item: WheelItem) = item.copy(id = 0, position = null, cost = null, createdAt = 0, updatedAt = 0)
        fun usages(item: WheelItem) = data.usages.filter { it.itemId == item.id }
            .map { listOf(it.fromDate, it.fromMileage, it.toDate, it.toMileage) }.toSet()
        fun treads(item: WheelItem) = data.treads.filter { it.itemId == item.id }
            .map { listOf(it.date, it.mileage, it.depthMm) }.toSet()
        return items.map { Triple(look(it), usages(it), treads(it)) }.distinct().size == 1
    }

    fun merge(items: List<WheelItem>): WheelChange {
        val sorted = items.sortedBy { it.position }
        val costs = sorted.mapNotNull { it.cost }
        return WheelChange(
            updatedItems = listOf(sorted.first().copy(position = null, quantity = WHEELS, cost = if (costs.isEmpty()) null else costs.sum())),
            deletedItems = sorted.drop(1)
        )
    }

    enum class Rotation { FRONT_REAR, LEFT_RIGHT, CROSS }

    /** Перестановка: меняются только места, пробег у каждого колеса свой и остаётся с ним */
    fun rotate(items: List<WheelItem>, rotation: Rotation): List<WheelItem> = items.mapNotNull { item ->
        item.position?.let { item.copy(position = rotated(it, rotation)) }
    }

    private fun rotated(position: WheelPosition, rotation: Rotation): WheelPosition {
        val front = position == WheelPosition.FRONT_LEFT || position == WheelPosition.FRONT_RIGHT
        val left = position == WheelPosition.FRONT_LEFT || position == WheelPosition.REAR_LEFT
        val toFront = if (rotation == Rotation.LEFT_RIGHT) front else !front
        val toLeft = if (rotation == Rotation.FRONT_REAR) left else !left
        return when {
            toFront && toLeft -> WheelPosition.FRONT_LEFT
            toFront -> WheelPosition.FRONT_RIGHT
            toLeft -> WheelPosition.REAR_LEFT
            else -> WheelPosition.REAR_RIGHT
        }
    }

    // endregion

    /** Шина R17 на диск 16 не встанет. Диаметр диска не указан или не число — сравнивать нечего */
    fun diameterMismatch(items: List<WheelItem>): Boolean {
        val tires = items.filter { it.kind == WheelKind.TIRE }
        val discs = items.filter { it.kind == WheelKind.DISC }
        return tires.any { tire ->
            val rim = TireSize.rim(tire.size) ?: return@any false
            discs.any { disc ->
                (tire.position == null || disc.position == null || tire.position == disc.position) &&
                    disc.diameter?.toDecimalOrNull()?.let { it != rim.toDouble() } == true
            }
        }
    }

    fun lastTread(data: WheelData, itemId: Long): TreadMeasurement? = data.treads.filter { it.itemId == itemId }
        .maxWithOrNull(compareBy({ DateUtils.toLocalDate(it.date) }, { it.id }))

    fun treadStatus(depthMm: Double, season: WheelSeason?): TreadStatus {
        val min = if (season == WheelSeason.WINTER) MIN_WINTER_TREAD_MM else MIN_TREAD_MM
        return when {
            depthMm < min -> TreadStatus.WORN
            depthMm < min + 1 -> TreadStatus.LOW
            else -> TreadStatus.OK
        }
    }

    /** Производитель и модель одной строкой; null — ничего не указано */
    fun title(item: WheelItem): String? =
        listOfNotNull(item.manufacturer, item.model).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null }

    /**
     * Старый расходник «Шины» — в комплект. Отрезок закрыт заменой; цена не копируется, она уже
     * учтена в самом расходнике.
     *
     * Замены нет у шин, которые стояли при обновлении: их комплект удалили и добавляют снова. Стоят
     * до следующих колёс, а если других не ставили — до сих пор; иначе пробег обнулялся бы.
     */
    fun fromOldTires(data: WheelData, old: Consumable, now: Long): NewWheelItem {
        val item = WheelItem(
            carId = old.carId, setId = null, kind = WheelKind.TIRE, quantity = WHEELS,
            manufacturer = old.manufacturer,
            purchaseDate = old.installationDate, purchaseMileage = old.installationMileage,
            replacementIntervalMileage = old.replacementIntervalMileage,
            replacementIntervalDays = old.replacementIntervalDays,
            sourceConsumableId = old.id, createdAt = now, updatedAt = now
        )
        val open = WheelUsage(
            carId = old.carId, itemId = 0, fromDate = old.installationDate, fromMileage = old.installationMileage
        )
        val removedAt = old.replacementMileage
        if (removedAt != null) {
            if (removedAt < old.installationMileage) return NewWheelItem(item)
            return NewWheelItem(item, listOf(open.copy(toDate = old.replacementDate ?: old.installationDate, toMileage = removedAt)))
        }
        val next = data.usages.filter { it.fromMileage >= old.installationMileage }
            .minWithOrNull(compareBy({ it.fromMileage }, { it.fromDate }))
        return when {
            next != null -> NewWheelItem(
                item, listOf(open.copy(toDate = maxOf(next.fromDate, old.installationDate), toMileage = next.fromMileage))
            )
            mountedSet(data) == null -> NewWheelItem(item, listOf(open))
            else -> NewWheelItem(item)
        }
    }

    /**
     * В старой записи «Шины» исправили дату или пробег — комплект, который из неё появился,
     * исправляется следом. Только там, где стоят прежние значения: дату смены, поправленную в самих
     * «Колёсах», не трогаем. Снятие переносим, лишь когда оно было и осталось: у шин на машине его нет.
     */
    fun followOldTires(data: WheelData, old: Consumable, updated: Consumable): WheelChange {
        val items = data.items.filter { it.sourceConsumableId == old.id }
        val ids = items.map { it.id }.toSet()
        return WheelChange(
            updatedItems = items.filter {
                it.purchaseDate == old.installationDate && it.purchaseMileage == old.installationMileage
            }.map { it.copy(purchaseDate = updated.installationDate, purchaseMileage = updated.installationMileage) }
                .filter { it !in items },
            updatedUsages = data.usages.filter { it.itemId in ids }.map { usage ->
                val from = usage.fromDate == old.installationDate && usage.fromMileage == old.installationMileage
                val to = updated.replacementMileage != null && updated.replacementDate != null &&
                    usage.toMileage == old.replacementMileage && usage.toDate == old.replacementDate && usage.toMileage != null
                usage.copy(
                    fromDate = if (from) updated.installationDate else usage.fromDate,
                    fromMileage = if (from) updated.installationMileage else usage.fromMileage,
                    toDate = if (to) updated.replacementDate else usage.toDate,
                    toMileage = if (to) updated.replacementMileage else usage.toMileage
                )
            }.filter { it !in data.usages }
        )
    }

    /** Почему старую запись «Шины» нельзя сохранить такой: спорит с тем, что уже есть в «Колёсах» */
    fun oldTiresError(data: WheelData, old: Consumable, updated: Consumable): UiText? {
        val items = data.items.filter { it.sourceConsumableId == old.id }
        // Одна покупка с ценой в двух местах посчиталась бы дважды
        if ((old.cost ?: 0.0) == 0.0 && (updated.cost ?: 0.0) > 0 && items.any { (it.cost ?: 0.0) > 0 }) {
            return UiText(R.string.old_tires_price_in_wheels)
        }
        return followOldTires(data, old, updated).updatedUsages.firstOrNull {
            val toMileage = it.toMileage
            val toDate = it.toDate
            toMileage != null && (toMileage < it.fromMileage ||
                (toDate != null && DateUtils.toLocalDate(toDate).isBefore(DateUtils.toLocalDate(it.fromDate))))
        }?.let { UiText(R.string.old_tires_removed_earlier, it.toMileage!!) }
    }

    /** Старые «Шины», которых в «Колёсах» ещё нет, — свежие сверху */
    fun oldTiresToAdd(data: WheelData, old: List<Consumable>): List<Consumable> {
        val added = data.items.mapNotNull { it.sourceConsumableId }.toSet()
        return old.filter { it.category == ConsumableCategories.TIRES && it.id !in added }
            .sortedByDescending { it.installationMileage }
    }

    /** Деньги за шины и диски: без своей цены считать нечего */
    fun costEntries(items: List<WheelItem>): List<Consumable> = items.filter { it.cost != null }.map(::asCostEntry)

    /** Четыре колеса одного разделённого комплекта — снова одной покупкой, со всей её ценой */
    fun joinSplitCosts(records: List<Consumable>): List<Consumable> {
        val (parts, whole) = records.partition { it.id < 0 && it.quantity == 1 && it.category in WHEEL_CATEGORIES }
        return whole + parts.groupBy { Triple(it.installationDate, it.installationMileage, it.createdAt) }
            .map { (_, wheels) -> wheels.first().copy(cost = wheels.mapNotNull { it.cost }.takeIf { it.isNotEmpty() }?.sum()) }
    }

    private val WHEEL_CATEGORIES = setOf(ConsumableCategories.TIRES, ConsumableCategories.DISCS)

    /** Шины и диски на машине — строками таблицы «Текущие расходники»: когда поставлены и сколько уже проехали */
    fun mountedAsConsumables(data: WheelData, currentMileage: Int): List<MountedWheel> {
        val set = mountedSet(data) ?: return emptyList()
        return itemsOf(data, set.id).mapNotNull { item ->
            val usage = openUsage(data, item.id) ?: return@mapNotNull null
            MountedWheel(
                item, usage,
                asCostEntry(item).copy(
                    isActive = true, installationMileage = currentMileage - itemKm(data, item, currentMileage),
                    replacementIntervalMileage = item.replacementIntervalMileage, replacementIntervalDays = item.replacementIntervalDays
                )
            )
        }
    }

    /** @property forStatus запись для светофора: пробег установки сдвинут на уже пройденное */
    data class MountedWheel(val item: WheelItem, val usage: WheelUsage, val forStatus: Consumable)

    /**
     * Покупка шин и дисков — для статистики как расходник без привязки к ТО (см. так же
     * [OilConsumptionCalculator.asCostEntry]). id отрицательный и не пересекается с доливами.
     */
    fun asCostEntry(item: WheelItem): Consumable = Consumable(
        id = Long.MIN_VALUE + item.id,
        carId = item.carId,
        category = if (item.kind == WheelKind.TIRE) ConsumableCategories.TIRES else ConsumableCategories.DISCS,
        manufacturer = item.manufacturer,
        articleNumber = null,
        installationMileage = item.purchaseMileage,
        installationDate = item.purchaseDate,
        replacementMileage = null,
        replacementDate = null,
        cost = item.cost,
        isInstalledAtService = false,
        serviceCost = null,
        volume = null,
        replacementIntervalMileage = null,
        replacementIntervalDays = null,
        isActive = false,
        notes = null,
        quantity = item.quantity,
        createdAt = item.createdAt,
        updatedAt = item.updatedAt
    )
}
