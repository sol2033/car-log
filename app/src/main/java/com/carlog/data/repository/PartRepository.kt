package com.carlog.data.repository

import com.carlog.data.local.DbTransaction
import com.carlog.data.local.dao.AccidentDao
import com.carlog.data.local.dao.BreakdownDao
import com.carlog.data.local.dao.ConsumableDao
import com.carlog.data.local.dao.PartDao
import com.carlog.domain.model.EventRemoval
import com.carlog.domain.model.Part
import com.carlog.domain.model.PartBreakSplit
import com.carlog.util.FileHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PartRepository @Inject constructor(
    private val partDao: PartDao,
    private val breakdownDao: BreakdownDao,
    private val accidentDao: AccidentDao,
    private val consumableDao: ConsumableDao,
    private val transaction: DbTransaction
) {
    fun getPartsByCarId(carId: Long): Flow<List<Part>> =
        partDao.getPartsByCarId(carId)
    
    fun getActivePartsByCarId(carId: Long): Flow<List<Part>> =
        partDao.getActivePartsByCarId(carId)
    
    fun getBrokenPartsByCarId(carId: Long): Flow<List<Part>> =
        partDao.getBrokenPartsByCarId(carId)
    
    fun getPartById(partId: Long): Flow<Part?> =
        partDao.getPartById(partId)
    
    suspend fun insertPart(part: Part): Long =
        partDao.insertPart(part)
    
    suspend fun updatePart(part: Part) =
        partDao.updatePart(part)

    /**
     * Правка запчасти на её собственном экране: вместе с ценой сдвигается стоимость обслуживания
     * ([EventRemoval.withPositionCost]) или ДТП ([EventRemoval.withPartPrice]), в которое она
     * входит. Формы самих событий сюда не ходят — они пишут свою стоимость целиком.
     */
    suspend fun updatePartFromCard(part: Part) = transaction.run {
        val oldPrice = partDao.getPartById(part.id).firstOrNull()?.price ?: part.price
        partDao.updatePart(part)
        if (oldPrice != part.price) {
            val carParts = partDao.getPartsByCarId(part.carId).firstOrNull().orEmpty()
            val carConsumables = consumableDao.getConsumablesByCarId(part.carId).firstOrNull().orEmpty()
            breakdownDao.getBreakdownsByCarId(part.carId).firstOrNull().orEmpty()
                .filter { it.installedPartIds?.contains(part.id) == true }
                .forEach { event ->
                    val positionsCost =
                        carParts.filter { it.id in event.installedPartIds.orEmpty() }.sumOf { it.price } +
                            carConsumables.filter { it.id in event.linkedConsumableIds.orEmpty() }.sumOf { it.cost ?: 0.0 }
                    breakdownDao.updateBreakdown(
                        EventRemoval.withPositionCost(event, oldPrice, part.price, positionsCost, part.updatedAt)
                    )
                }
            accidentDao.getAccidentsByCarId(part.carId).firstOrNull().orEmpty()
                .filter { it.installedPartIds?.contains(part.id) == true }
                .forEach { accident ->
                    val partsCost = carParts.filter { it.id in accident.installedPartIds.orEmpty() }.sumOf { it.price }
                    accidentDao.updateAccident(
                        EventRemoval.withPartPrice(accident, oldPrice, part.price, partsCost, part.updatedAt)
                    )
                }
        }
    }
    
    /** Входит ли запчасть в ТО, ремонт или ДТП: тогда её деньги считаются в стоимости события */
    suspend fun isPartOfEvent(part: Part): Boolean =
        breakdownDao.getBreakdownsByCarId(part.carId).firstOrNull().orEmpty()
            .any { it.installedPartIds?.contains(part.id) == true } ||
            accidentDao.getAccidentsByCarId(part.carId).firstOrNull().orEmpty()
                .any { it.installedPartIds?.contains(part.id) == true }

    /**
     * Отметить поломку [brokenCount] штук позиции (§4.2.2 бизнес-логики).
     *
     * Сломались все — запись просто помечается, как до 1.4.1. Сломалась часть — позиция
     * делится ([PartBreakSplit]): исходная запись становится сломанной частью, рабочий
     * остаток — новой записью с копиями фото. Остаток встаёт в привязки тех же событий
     * рядом с исходной: иначе статистика сочла бы его отдельной покупкой и посчитала
     * его цену второй раз (стоимость события уже включает всю позицию).
     *
     * Запись в базу — одной транзакцией: оборванное деление разнесло бы деньги.
     */
    suspend fun markBroken(part: Part, brokenCount: Int, breakdownDate: Long, breakdownMileage: Int) {
        val now = System.currentTimeMillis()
        val split = PartBreakSplit.split(part, brokenCount, breakdownDate, breakdownMileage, now)
        val remaining = split.remaining
        if (remaining == null) {
            partDao.updatePart(split.broken)
            return
        }

        val copies = withContext(Dispatchers.IO) {
            part.photosPaths.orEmpty().mapNotNull(FileHelper::copyFile)
        }
        try {
            transaction.run {
                partDao.updatePart(split.broken)
                val remainingId = partDao.insertPart(remaining.copy(photosPaths = copies.ifEmpty { null }))
                attachNextTo(part, remainingId, now)
            }
        } catch (e: Exception) {
            // Запись не состоялась — копии никому не принадлежат
            FileHelper.deleteFiles(copies.filterNot { it.startsWith("content://") })
            throw e
        }
    }

    /** Добавляет [newId] в привязки событий, где есть [part], сразу за ним */
    private suspend fun attachNextTo(part: Part, newId: Long, now: Long) {
        fun List<Long>.withNew(): List<Long> = toMutableList().apply { add(indexOf(part.id) + 1, newId) }

        breakdownDao.getBreakdownsByCarId(part.carId).firstOrNull().orEmpty()
            .filter { it.installedPartIds?.contains(part.id) == true }
            .forEach { breakdown ->
                breakdownDao.updateBreakdown(
                    breakdown.copy(installedPartIds = breakdown.installedPartIds.orEmpty().withNew(), updatedAt = now)
                )
            }

        accidentDao.getAccidentsByCarId(part.carId).firstOrNull().orEmpty()
            .filter { it.installedPartIds?.contains(part.id) == true }
            .forEach { accident ->
                accidentDao.updateAccident(
                    accident.copy(installedPartIds = accident.installedPartIds.orEmpty().withNew(), updatedAt = now)
                )
            }
    }

    /**
     * @param deleteFiles удалить ли фото сразу. `false` — для удаления внутри транзакции
     * (форма события или ДТП): файл, удалённый до фиксации, при откате записи не вернётся,
     * поэтому такие формы чистят файлы-сироты сами, уже после фиксации
     */
    suspend fun deletePart(part: Part, deleteFiles: Boolean = true) {
        // Ссылку на удалённую запчасть надо убрать из событий: FK тут нет, и повисшая
        // ссылка ломала форму обслуживания — список запчастей включался по ней и выходил
        // пустым, после чего валидация не давала сохранить запись вообще
        // Обе записи — одной транзакцией: иначе при сбое запчасть оставалась без события
        transaction.run {
            detachFromEvents(part)
            partDao.deletePart(part)
        }
        // Фото принадлежат только этой записи — удаляем вместе с ней, иначе файлы
        // остаются в хранилище навсегда и раздувают бэкапы. После записи в базу:
        // если удаление сорвалось, у оставшейся запчасти фото на месте
        if (deleteFiles) FileHelper.deleteFiles(part.photosPaths)
    }

    /**
     * Убирает id запчасти из `installedPartIds` обслуживаний и ДТП её машины.
     *
     * Стоимость события при этом **не трогаем**: сходится она или нет, решает пользователь
     * на экране «Проверка данных» (правило `breakdownCostMismatch`). Событие, у которого
     * позиций не осталось, становится событием с запчастями «общей суммой» — деньги
     * остаются на месте.
     */
    private suspend fun detachFromEvents(part: Part) {
        val now = System.currentTimeMillis()

        breakdownDao.getBreakdownsByCarId(part.carId).firstOrNull().orEmpty()
            .filter { it.installedPartIds?.contains(part.id) == true }
            .forEach { breakdown ->
                val kept = breakdown.installedPartIds.orEmpty().filterNot { it == part.id }
                breakdownDao.updateBreakdown(
                    breakdown.copy(installedPartIds = kept.ifEmpty { null }, updatedAt = now)
                )
            }

        accidentDao.getAccidentsByCarId(part.carId).firstOrNull().orEmpty()
            .filter { it.installedPartIds?.contains(part.id) == true }
            .forEach { accident ->
                val kept = accident.installedPartIds.orEmpty().filterNot { it == part.id }
                accidentDao.updateAccident(
                    accident.copy(installedPartIds = kept.ifEmpty { null }, updatedAt = now)
                )
            }
    }

    suspend fun deletePartsByCarId(carId: Long) {
        partDao.getPartsByCarId(carId).firstOrNull()?.forEach {
            FileHelper.deleteFiles(it.photosPaths)
        }
        partDao.deletePartsByCarId(carId)
    }
    
    suspend fun getPartsCountByCarId(carId: Long): Int =
        partDao.getPartsCountByCarId(carId)
    
    suspend fun getTotalPartsCostByCarId(carId: Long): Double =
        partDao.getTotalPartsCostByCarId(carId) ?: 0.0
}
