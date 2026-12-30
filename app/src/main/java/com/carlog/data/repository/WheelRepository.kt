package com.carlog.data.repository

import com.carlog.data.local.DbTransaction
import com.carlog.data.local.dao.WheelDao
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.TreadMeasurement
import com.carlog.domain.model.WheelChange
import com.carlog.domain.model.WheelData
import com.carlog.domain.model.WheelItem
import com.carlog.domain.model.WheelKind
import com.carlog.domain.model.WheelPosition
import com.carlog.domain.model.WheelRules
import com.carlog.domain.model.WheelSeason
import com.carlog.domain.model.WheelSet
import com.carlog.domain.model.WheelUsage
import com.carlog.util.UserMessageException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/** Колёса. Что именно менять, решает [WheelRules]; здесь — чтение и запись одной транзакцией */
@Singleton
class WheelRepository @Inject constructor(
    private val dao: WheelDao,
    private val transaction: DbTransaction
) {
    /**
     * Шина или диск из формы.
     *
     * @property splitFrom колесо появилось, когда комплект разделили на разные: его пробег и
     * замеры надо взять у исходной записи
     */
    data class Draft(val item: WheelItem, val splitFrom: Long? = null)

    fun getWheels(carId: Long): Flow<WheelData> =
        combine(dao.getSets(carId), dao.getItems(carId), dao.getUsages(carId), dao.getTreads(carId), ::WheelData)

    private suspend fun snapshot(carId: Long) = getWheels(carId).first()

    /** Новый комплект; [mount] — он стоит на машине с этой даты и пробега */
    suspend fun createSet(set: WheelSet, drafts: List<Draft>, mount: Pair<Long, Int>?, moveDiscs: Boolean): Long =
        transaction.run {
            val saved = set.copy(id = dao.insertSet(set))
            drafts.forEach { dao.insertItem(it.item.copy(setId = saved.id)) }
            if (mount != null) mountSet(saved, mount.first, mount.second, moveDiscs)
            saved.id
        }

    /** Шины из истории расходников — комплектом со своим пробегом. Повторное нажатие второго не создаёт */
    suspend fun addFromOldTires(old: Consumable, season: WheelSeason): Long = transaction.run {
        val data = snapshot(old.carId)
        data.items.firstOrNull { it.sourceConsumableId == old.id }?.setId?.let { return@run it }
        val now = System.currentTimeMillis()
        val setId = dao.insertSet(WheelSet(carId = old.carId, season = season, notes = old.notes, createdAt = now, updatedAt = now))
        val new = WheelRules.fromOldTires(data, old, now)
        apply(WheelChange(newItems = listOf(new.copy(item = new.item.copy(setId = setId)))))
        setId
    }

    /** Правка комплекта: разделить или собрать колёса, если выбрали это в форме, и обновить поля */
    suspend fun updateSet(set: WheelSet, drafts: List<Draft>) = transaction.run {
        dao.updateSet(set)
        val before = snapshot(set.carId)
        val wasMounted = WheelRules.mountedSet(before)?.id == set.id
        // Когда комплект встал на машину: добавленные к нему диски раньше этого стоять не могли
        val mountedAt = WheelRules.itemsOf(before, set.id).mapNotNull { WheelRules.openUsage(before, it.id) }
            .minWithOrNull(compareBy({ it.fromMileage }, { it.fromDate }))

        drafts.mapNotNull { it.splitFrom }.distinct().forEach { id ->
            before.items.firstOrNull { it.id == id }?.let { apply(WheelRules.split(before, it)) }
        }
        WheelKind.entries.forEach { kind ->
            val saved = WheelRules.itemsOf(before, set.id).filter { it.kind == kind }
            val whole = drafts.count { it.item.kind == kind } == 1 && drafts.first { it.item.kind == kind }.item.position == null
            if (saved.size > 1 && whole) {
                check(WheelRules.canMerge(before, saved)) { "wheels differ" }
                apply(WheelRules.merge(saved))
            }
        }

        val current = WheelRules.itemsOf(snapshot(set.carId), set.id)
        drafts.forEach { draft ->
            val item = draft.item.copy(setId = set.id)
            val id = if (draft.splitFrom == null) item.id
                else current.first { it.kind == item.kind && it.position == item.position }.id
            if (id != 0L) dao.updateItem(item.copy(id = id))
            else {
                val added = dao.insertItem(item)
                if (wasMounted) dao.insertUsage(
                    WheelUsage(
                        carId = set.carId, itemId = added,
                        fromDate = maxOf(item.purchaseDate, mountedAt?.fromDate ?: item.purchaseDate),
                        fromMileage = maxOf(item.purchaseMileage, mountedAt?.fromMileage ?: 0)
                    )
                )
            }
        }
    }

    suspend fun mount(set: WheelSet, date: Long, mileage: Int, moveDiscs: Boolean) =
        transaction.run { mountSet(set, date, mileage, moveDiscs) }

    private suspend fun mountSet(set: WheelSet, date: Long, mileage: Int, moveDiscs: Boolean) {
        val data = snapshot(set.carId)
        WheelRules.mountError(data, date, mileage)?.let { throw UserMessageException(it) }
        apply(WheelRules.swap(data, set, date, mileage, moveDiscs))
    }

    suspend fun editLastSwap(carId: Long, date: Long, mileage: Int) = transaction.run {
        val data = snapshot(carId)
        WheelRules.editLastSwapError(data, date, mileage)?.let { throw UserMessageException(it) }
        apply(WheelRules.editLastSwap(data, date, mileage))
    }

    /**
     * Поставить новые шины или диски вместо прежних; [position] — одно колесо, null — все.
     * Комплект, в котором меняют одно колесо, сначала делится на четыре.
     */
    suspend fun replace(
        set: WheelSet, kind: WheelKind, position: WheelPosition?, new: List<WheelItem>,
        toReserve: Boolean, date: Long, mileage: Int
    ) = transaction.run {
        fun installed(data: WheelData) = WheelRules.itemsOf(data, set.id).filter { it.kind == kind }
        var data = snapshot(set.carId)
        if (position != null) {
            installed(data).singleOrNull { it.position == null }?.let {
                apply(WheelRules.split(data, it))
                data = snapshot(set.carId)
            }
        }
        val old = installed(data).filter { position == null || it.position == position }
        WheelRules.replaceError(data, old, date, mileage)?.let { throw UserMessageException(it) }
        val placed = if (position == null) new else new.map { it.copy(position = position) }
        apply(WheelRules.replace(data, set, old, placed, toReserve, date, mileage))
    }

    suspend fun retireSet(set: WheelSet, date: Long, mileage: Int) = transaction.run {
        val data = snapshot(set.carId)
        WheelRules.replaceError(data, WheelRules.itemsOf(data, set.id), date, mileage)?.let { throw UserMessageException(it) }
        apply(WheelRules.retireSet(data, set, date, mileage))
        dao.updateSet(set.copy(archivedDate = date, updatedAt = System.currentTimeMillis()))
    }

    /** Комплект завели по ошибке: вместе с ним уходят его шины с дисками, но не заменённые раньше — они в истории */
    suspend fun deleteSet(set: WheelSet) = transaction.run {
        val (current, retired) = snapshot(set.carId).items.filter { it.setId == set.id }.partition { it.retiredDate == null }
        current.forEach { dao.deleteItem(it) }
        retired.forEach { dao.updateItem(it.copy(setId = null)) }
        dao.deleteSet(set)
    }

    suspend fun updateItems(items: List<WheelItem>) = transaction.run { apply(WheelChange(updatedItems = items)) }

    /**
     * Вернуть убранное в историю по ошибке. Снятый комплект без таких колёс (в том числе убранный
     * целиком) получает их обратно, иначе — в запас: собрать комплект из запаса заново нельзя.
     */
    suspend fun returnFromHistory(item: WheelItem) = transaction.run {
        val data = snapshot(item.carId)
        val set = data.sets.firstOrNull { it.id == item.setId }?.takeIf { set ->
            // Заменённое до того, как комплект убрали, — не его последний состав
            (set.archivedDate == null || set.archivedDate == item.retiredDate) &&
                WheelRules.mountedSet(data)?.id != set.id && WheelRules.itemsOf(data, set.id).none { it.kind == item.kind }
        }
        // Комплект убрали целиком — вместе возвращается всё, что ушло тогда же
        val back = if (set?.archivedDate == null) listOf(item) else data.items.filter {
            it.setId == set.id && it.retiredDate == item.retiredDate && it.retiredMileage == item.retiredMileage
        }
        if (set?.archivedDate != null) dao.updateSet(set.copy(archivedDate = null, updatedAt = System.currentTimeMillis()))
        apply(WheelChange(updatedItems = back.map {
            it.copy(
                setId = set?.id, position = if (set == null) null else it.position, retiredDate = null, retiredMileage = null
            )
        }))
    }

    suspend fun deleteItem(item: WheelItem) = dao.deleteItem(item)

    suspend fun addTreads(treads: List<TreadMeasurement>) = transaction.run { treads.forEach { dao.insertTread(it) } }

    suspend fun deleteTread(tread: TreadMeasurement) = dao.deleteTread(tread)

    private suspend fun apply(change: WheelChange) {
        val now = System.currentTimeMillis()
        change.deletedItems.forEach { dao.deleteItem(it) }
        change.updatedItems.forEach { dao.updateItem(it.copy(updatedAt = now)) }
        change.updatedUsages.forEach { dao.updateUsage(it) }
        change.newUsages.forEach { dao.insertUsage(it) }
        change.newItems.forEach { new ->
            val id = dao.insertItem(new.item)
            new.usages.forEach { dao.insertUsage(it.copy(itemId = id)) }
            new.treads.forEach { dao.insertTread(it.copy(itemId = id)) }
        }
    }
}
