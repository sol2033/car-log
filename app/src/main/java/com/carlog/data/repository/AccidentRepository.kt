package com.carlog.data.repository

import com.carlog.data.local.DbTransaction
import com.carlog.data.local.dao.AccidentDao
import com.carlog.data.local.dao.BreakdownDao
import com.carlog.data.local.dao.PartDao
import com.carlog.domain.model.Accident
import com.carlog.domain.model.EventRemoval
import com.carlog.domain.model.Part
import com.carlog.util.FileHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AccidentRepository @Inject constructor(
    private val accidentDao: AccidentDao,
    private val breakdownDao: BreakdownDao,
    private val partDao: PartDao,
    private val transaction: DbTransaction
) {
    
    fun getAccidentsByCarId(carId: Long): Flow<List<Accident>> =
        accidentDao.getAccidentsByCarId(carId)
    
    fun getAccidentById(accidentId: Long): Flow<Accident?> =
        accidentDao.getAccidentById(accidentId)
    
    fun getAccidentsCountByCarId(carId: Long): Flow<Int> =
        accidentDao.getAccidentsCountByCarId(carId)
    
    fun getTotalRepairCostByCarId(carId: Long): Flow<Double?> =
        accidentDao.getTotalRepairCostByCarId(carId)
    
    fun getTotalPayoutsByCarId(carId: Long): Flow<Double?> =
        accidentDao.getTotalPayoutsByCarId(carId)
    
    fun getAccidentsByPeriod(
        carId: Long,
        startDate: Long,
        endDate: Long
    ): Flow<List<Accident>> =
        accidentDao.getAccidentsByPeriod(carId, startDate, endDate)
    
    suspend fun insertAccident(accident: Accident): Long =
        accidentDao.insertAccident(accident)
    
    suspend fun updateAccident(accident: Accident) =
        accidentDao.updateAccident(accident)
    
    /** Что спросить перед удалением ДТП: какие запчасти можно удалить вместе с ним */
    suspend fun deletePlan(accident: Accident) = ConsumableDeletePlan(
        removedCount = 0,
        restorable = emptyList(),
        parts = ownParts(accident)
    )

    private suspend fun ownParts(accident: Accident): List<Part> {
        if (accident.installedPartIds.isNullOrEmpty()) return emptyList()
        val elsewhere = accidentDao.getAccidentsByCarId(accident.carId).firstOrNull().orEmpty()
            .filter { it.id != accident.id }.flatMap { it.installedPartIds.orEmpty() } +
            breakdownDao.getBreakdownsByCarId(accident.carId).firstOrNull().orEmpty()
                .flatMap { it.installedPartIds.orEmpty() }
        val carParts = partDao.getPartsByCarId(accident.carId).firstOrNull().orEmpty()
        return EventRemoval.ownParts(accident.installedPartIds, carParts, elsewhere.toSet())
    }

    /**
     * @param deleteParts удалить и запчасти ДТП (выбор в диалоге удаления). Иначе они остаются
     * в «Запчастях» и считаются отдельными покупками
     * @return наибольший пробег среди удалённого — по нему пересчитывается пробег машины
     */
    suspend fun deleteAccident(accident: Accident, deleteParts: Boolean = false): Int {
        val parts = if (deleteParts) ownParts(accident) else emptyList()
        // Локальный PDF и фото принадлежат только этой записи — чистим вместе с ней
        // (старые записи хранят content:// URI, такие файлы нам не принадлежат)
        // После записи в базу: если удаление сорвалось, у ДТП вложения на месте
        transaction.run {
            parts.forEach { partDao.deletePart(it) }
            accidentDao.deleteAccident(accident)
        }
        FileHelper.deleteFiles(accident.photosPaths)
        FileHelper.deleteFiles(accident.documentPath?.let { listOf(it) })
        parts.forEach { FileHelper.deleteFiles(it.photosPaths) }

        return (listOf(accident.mileage) +
            parts.flatMap { listOfNotNull(it.installMileage, it.breakdownMileage) }).max()
    }

    suspend fun deleteAccidentsByCarId(carId: Long) {
        accidentDao.getAccidentsByCarId(carId).firstOrNull()?.forEach { accident ->
            FileHelper.deleteFiles(accident.photosPaths)
            FileHelper.deleteFiles(accident.documentPath?.let { listOf(it) })
        }
        accidentDao.deleteAccidentsByCarId(carId)
    }
}
