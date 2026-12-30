package com.carlog.data.repository

import com.carlog.data.local.DbTransaction
import com.carlog.domain.model.ConsumableChainRepair
import com.carlog.data.local.dao.AccidentDao
import com.carlog.data.local.dao.BreakdownDao
import com.carlog.data.local.dao.ConsumableDao
import com.carlog.data.local.dao.PartDao
import com.carlog.domain.model.Breakdown
import com.carlog.domain.model.EventRemoval
import com.carlog.domain.model.Part
import com.carlog.util.FileHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BreakdownRepository @Inject constructor(
    private val breakdownDao: BreakdownDao,
    private val consumableDao: ConsumableDao,
    private val partDao: PartDao,
    private val accidentDao: AccidentDao,
    private val transaction: DbTransaction
) {
    fun getBreakdownsByCarId(carId: Long): Flow<List<Breakdown>> =
        breakdownDao.getBreakdownsByCarId(carId)
    
    fun getBreakdownById(breakdownId: Long): Flow<Breakdown?> =
        breakdownDao.getBreakdownById(breakdownId)
    
    suspend fun insertBreakdown(breakdown: Breakdown): Long =
        breakdownDao.insertBreakdown(breakdown)
    
    suspend fun updateBreakdown(breakdown: Breakdown) =
        breakdownDao.updateBreakdown(breakdown)
    
    /**
     * Что спросить перед удалением ТО: сколько расходников уйдёт вместе с ним, чьих
     * предшественников можно вернуть в активные (см. [ConsumableChainRepair.restorableOnDelete])
     * и какие запчасти можно удалить вместе с событием.
     */
    suspend fun deletePlan(breakdown: Breakdown): ConsumableDeletePlan {
        val linkedIds = breakdown.linkedConsumableIds.orEmpty().toSet()
        val all = consumableDao.getConsumablesByCarId(breakdown.carId).firstOrNull().orEmpty()
        val removed = all.filter { it.id in linkedIds }
        return ConsumableDeletePlan(
            removedCount = removed.size,
            restorable = ConsumableChainRepair.restorableOnDelete(all, removed),
            parts = ownParts(breakdown)
        )
    }

    private suspend fun ownParts(breakdown: Breakdown): List<Part> {
        if (breakdown.installedPartIds.isNullOrEmpty()) return emptyList()
        val elsewhere = breakdownDao.getBreakdownsByCarId(breakdown.carId).firstOrNull().orEmpty()
            .filter { it.id != breakdown.id }.flatMap { it.installedPartIds.orEmpty() } +
            accidentDao.getAccidentsByCarId(breakdown.carId).firstOrNull().orEmpty()
                .flatMap { it.installedPartIds.orEmpty() }
        val carParts = partDao.getPartsByCarId(breakdown.carId).firstOrNull().orEmpty()
        return EventRemoval.ownParts(breakdown.installedPartIds, carParts, elsewhere.toSet())
    }

    /**
     * @param restorePredecessors вернуть в активные предыдущие установки категорий, которые
     * иначе остались бы без текущего расходника (пользователь выбирает в диалоге удаления)
     * @param deleteParts удалить и запчасти события (тоже выбор в диалоге). Иначе они
     * остаются в «Запчастях» и считаются отдельными покупками
     * @return наибольший пробег среди удалённого — по нему пересчитывается пробег машины
     */
    suspend fun deleteBreakdown(
        breakdown: Breakdown,
        restorePredecessors: Boolean = false,
        deleteParts: Boolean = false
    ): Int {
        // План считаем до удаления: после него связи «кто кого заменил» уже не найти
        val toRestore = if (restorePredecessors) deletePlan(breakdown).restorable else emptyList()
        val parts = if (deleteParts) ownParts(breakdown) else emptyList()
        val linkedIds = breakdown.linkedConsumableIds.orEmpty().toSet()
        val carConsumables = if (linkedIds.isEmpty()) emptyList() else {
            consumableDao.getConsumablesByCarId(breakdown.carId).firstOrNull().orEmpty()
        }
        val consumables = carConsumables.filter { it.id in linkedIds }

        // Одной транзакцией: оборванное удаление оставляло событие без расходников или
        // расходники без события, и деньги в статистике пропадали или считались дважды
        transaction.run {
            // CASCADE delete: удаляем все связанные расходники (одним запросом)
            breakdown.linkedConsumableIds?.takeIf { it.isNotEmpty() }?.let {
                consumableDao.deleteConsumablesByIds(it)
            }
            val now = System.currentTimeMillis()
            ConsumableChainRepair.relinkOnDelete(carConsumables, consumables, now)
                .forEach { consumableDao.updateConsumable(it) }
            toRestore.forEach { consumableDao.updateConsumable(ConsumableChainRepair.reactivated(it.predecessor, now)) }
            parts.forEach { partDao.deletePart(it) }
            breakdownDao.deleteBreakdown(breakdown)
        }
        // Фото принадлежат только этой записи — иначе файлы остаются в хранилище навсегда.
        // После фиксации: при откате записи её файлы должны остаться
        FileHelper.deleteFiles(breakdown.photosPaths)
        parts.forEach { FileHelper.deleteFiles(it.photosPaths) }

        // Пробег машины могла держать и замена расходника, и поломка запчасти — не только событие
        return (listOf(breakdown.breakdownMileage) +
            consumables.flatMap { listOfNotNull(it.installationMileage, it.replacementMileage) } +
            parts.flatMap { listOfNotNull(it.installMileage, it.breakdownMileage) }).max()
    }

    suspend fun deleteBreakdownsByCarId(carId: Long) {
        // Получаем все breakdowns для удаления связанных расходников и фото
        val breakdowns = breakdownDao.getBreakdownsByCarId(carId).firstOrNull() ?: emptyList()
        val consumableIds = breakdowns.flatMap { it.linkedConsumableIds ?: emptyList() }
        if (consumableIds.isNotEmpty()) {
            consumableDao.deleteConsumablesByIds(consumableIds)
        }
        breakdowns.forEach { FileHelper.deleteFiles(it.photosPaths) }
        breakdownDao.deleteBreakdownsByCarId(carId)
    }
    
    suspend fun getBreakdownsCountByCarId(carId: Long): Int =
        breakdownDao.getBreakdownsCountByCarId(carId)
    
    suspend fun getTotalBreakdownsCostByCarId(carId: Long): Double =
        breakdownDao.getTotalBreakdownsCostByCarId(carId) ?: 0.0
    
    suspend fun getBreakdownsCostByPeriod(
        carId: Long,
        startDate: Long,
        endDate: Long
    ): Double =
        breakdownDao.getBreakdownsCostByPeriod(carId, startDate, endDate) ?: 0.0
}
