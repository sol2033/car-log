package com.carlog.data.repository

import kotlinx.coroutines.flow.firstOrNull
import com.carlog.domain.model.ConsumableChainRepair
import com.carlog.data.local.DbTransaction
import com.carlog.data.local.dao.BreakdownDao
import com.carlog.data.local.dao.ConsumableDao
import com.carlog.data.local.dao.PartDao
import com.carlog.data.local.dao.WheelDao
import com.carlog.domain.model.Breakdown
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.ConsumableCategories
import com.carlog.domain.model.EventRemoval
import com.carlog.domain.model.WheelData
import com.carlog.domain.model.WheelRules
import com.carlog.util.UserMessageException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ConsumableRepository @Inject constructor(
    private val consumableDao: ConsumableDao,
    private val breakdownDao: BreakdownDao,
    private val partDao: PartDao,
    private val wheelDao: WheelDao,
    private val transaction: DbTransaction
) {
    
    fun getConsumablesByCarId(carId: Long): Flow<List<Consumable>> {
        return consumableDao.getConsumablesByCarId(carId)
    }
    
    fun getActiveConsumablesByCarId(carId: Long): Flow<List<Consumable>> {
        return consumableDao.getActiveConsumablesByCarId(carId)
    }
    
    fun getConsumablesByCategory(carId: Long, category: String): Flow<List<Consumable>> {
        return consumableDao.getConsumablesByCategory(carId, category)
    }
    
    fun getConsumableById(consumableId: Long): Flow<Consumable?> {
        return consumableDao.getConsumableById(consumableId)
    }
    
    suspend fun insertConsumable(consumable: Consumable): Long {
        return consumableDao.insertConsumable(consumable)
    }
    
    /** Вместе со старой записью «Шины» исправляется и комплект, который из неё появился */
    suspend fun updateConsumable(consumable: Consumable) = transaction.run {
        if (consumable.category == ConsumableCategories.TIRES) updateWheels(consumable)
        consumableDao.updateConsumable(consumable)
    }

    private suspend fun updateWheels(updated: Consumable) {
        val old = consumableDao.getConsumableById(updated.id).firstOrNull() ?: return
        val data = WheelData(
            wheelDao.getSets(old.carId).first(), wheelDao.getItems(old.carId).first(),
            wheelDao.getUsages(old.carId).first(), wheelDao.getTreads(old.carId).first()
        )
        WheelRules.oldTiresError(data, old, updated)?.let { throw UserMessageException(it) }
        val change = WheelRules.followOldTires(data, old, updated)
        change.updatedItems.forEach { wheelDao.updateItem(it.copy(updatedAt = updated.updatedAt)) }
        change.updatedUsages.forEach { wheelDao.updateUsage(it) }
    }
    
    /** Только запись: событие при этом сохраняет сама форма, она же пересчитывает его стоимость */
    suspend fun deleteConsumable(consumable: Consumable) {
        consumableDao.deleteConsumable(consumable)
    }

    /** Что спросить перед удалением расходника с его экрана: можно ли вернуть предыдущий */
    suspend fun deletePlan(consumable: Consumable): ConsumableDeletePlan {
        val all = consumableDao.getConsumablesByCarId(consumable.carId).firstOrNull().orEmpty()
        return ConsumableDeletePlan(
            removedCount = 1,
            restorable = ConsumableChainRepair.restorableOnDelete(all, listOf(consumable))
        )
    }

    /**
     * Удаление с экрана расходника. [restorePredecessor] — вернуть в активные предыдущую
     * установку категории, если без удаляемого она осталась бы пустой.
     *
     * Расходник из ТО уходит вместе со своими затратами: из стоимости события вычитается его
     * цена. Раньше сумма оставалась и переезжала из «ТО» в «Ремонты», а ссылка повисала.
     */
    suspend fun deleteConsumable(consumable: Consumable, restorePredecessor: Boolean) {
        val toRestore = if (restorePredecessor) deletePlan(consumable).restorable else emptyList()
        val now = System.currentTimeMillis()
        val relinked = ConsumableChainRepair.relinkOnDelete(
            consumableDao.getConsumablesByCarId(consumable.carId).firstOrNull().orEmpty(), listOf(consumable), now
        )
        transaction.run {
            consumableDao.deleteConsumable(consumable)
            relinked.forEach { consumableDao.updateConsumable(it) }
            removeFromEvent(consumable, now)
            toRestore.forEach { consumableDao.updateConsumable(ConsumableChainRepair.reactivated(it.predecessor, now)) }
        }
    }
    
    private suspend fun removeFromEvent(consumable: Consumable, now: Long) {
        eventsOf(consumable).forEach { event ->
            val remaining = positionsCost(event, excludedConsumableId = consumable.id)
            breakdownDao.updateBreakdown(EventRemoval.withoutConsumable(event, consumable, remaining, now))
        }
    }

    /**
     * Цену расходника исправили на его экране — стоимость его ТО сдвигается на разницу.
     * Вызывать в той же транзакции, сразу после записи самого расходника.
     */
    suspend fun applyCostChangeToEvent(original: Consumable, updated: Consumable) {
        if ((original.cost ?: 0.0) == (updated.cost ?: 0.0)) return
        eventsOf(updated).forEach { event ->
            breakdownDao.updateBreakdown(
                EventRemoval.withPositionCost(
                    event, original.cost, updated.cost, positionsCost(event), updated.updatedAt
                )
            )
        }
    }

    private suspend fun eventsOf(consumable: Consumable): List<Breakdown> =
        breakdownDao.getBreakdownsByCarId(consumable.carId).firstOrNull().orEmpty()
            .filter { it.linkedConsumableIds?.contains(consumable.id) == true }

    /** Сумма запчастей и расходников события по их собственным записям */
    private suspend fun positionsCost(event: Breakdown, excludedConsumableId: Long? = null): Double =
        consumableDao.getConsumablesByCarId(event.carId).firstOrNull().orEmpty()
            .filter { it.id != excludedConsumableId && it.id in event.linkedConsumableIds.orEmpty() }
            .sumOf { it.cost ?: 0.0 } +
            partDao.getPartsByCarId(event.carId).firstOrNull().orEmpty()
                .filter { it.id in event.installedPartIds.orEmpty() }.sumOf { it.price }

    suspend fun deleteConsumablesByCarId(carId: Long) {
        consumableDao.deleteConsumablesByCarId(carId)
    }
}
