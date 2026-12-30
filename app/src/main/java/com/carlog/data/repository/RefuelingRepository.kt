package com.carlog.data.repository

import com.carlog.data.local.DbTransaction
import com.carlog.data.local.dao.RefuelingDao
import com.carlog.domain.model.FuelConsumptionCalculator
import com.carlog.domain.model.Refueling
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RefuelingRepository @Inject constructor(
    private val refuelingDao: RefuelingDao,
    private val transaction: DbTransaction
) {
    
    fun getRefuelingsByCarId(carId: Long): Flow<List<Refueling>> {
        return refuelingDao.getRefuelingsByCarId(carId)
    }
    
    fun getRefuelingById(refuelingId: Long): Flow<Refueling?> {
        return refuelingDao.getRefuelingById(refuelingId)
    }
    
    fun getRefuelingsByPeriod(
        carId: Long,
        startDate: Long,
        endDate: Long
    ): Flow<List<Refueling>> {
        return refuelingDao.getRefuelingsByPeriod(carId, startDate, endDate)
    }
    
    fun getRefuelingsCountByCarId(carId: Long): Flow<Int> {
        return refuelingDao.getRefuelingsCountByCarId(carId)
    }
    
    fun getTotalCostByCarId(carId: Long): Flow<Double?> {
        return refuelingDao.getTotalCostByCarId(carId)
    }
    
    fun getTotalLitersByCarId(carId: Long): Flow<Double?> {
        return refuelingDao.getTotalLitersByCarId(carId)
    }
    
    /**
     * Точка отсчёта расхода у машины одна: новая снимает прежние. Раньше оставались обе, и после
     * удаления новой расход считался от старой, а не по всей истории.
     */
    suspend fun insertRefueling(refueling: Refueling): Long {
        if (!refueling.isConsumptionResetPoint) return refuelingDao.insertRefueling(refueling)
        return transaction.run {
            refuelingDao.clearConsumptionResetPoints(refueling.carId, System.currentTimeMillis())
            refuelingDao.insertRefueling(refueling)
        }
    }
    
    suspend fun updateRefueling(refueling: Refueling) {
        refuelingDao.updateRefueling(refueling)
    }
    
    suspend fun deleteRefueling(refueling: Refueling) {
        refuelingDao.deleteRefueling(refueling)
    }
    
    suspend fun deleteRefuelingsByCarId(carId: Long) {
        refuelingDao.deleteRefuelingsByCarId(carId)
    }

    /** Убирает точку отсчёта расхода: средний расход снова считается по всей истории */
    suspend fun clearConsumptionResetPoints(carId: Long) {
        refuelingDao.clearConsumptionResetPoints(carId, System.currentTimeMillis())
    }

    /**
     * Расход «с даты» (после 1.5.0): точкой отсчёта становится первая заправка в этот день
     * или позже, прежние точки снимаются. Одной транзакцией — иначе сбой посередине оставлял
     * бы машину без точки или с двумя.
     *
     * @return false — заправок с этой даты ещё нет: точкой станет следующая добавленная
     */
    suspend fun startConsumptionFrom(carId: Long, fromMillis: Long): Boolean {
        val now = System.currentTimeMillis()
        // Читаем до транзакции: Flow-запрос Room внутри withTransaction может её ждать вечно
        val start = FuelConsumptionCalculator.firstOnOrAfter(
            refuelingDao.getRefuelingsByCarId(carId).first(), fromMillis
        )
        transaction.run {
            refuelingDao.clearConsumptionResetPoints(carId, now)
            if (start != null) {
                refuelingDao.updateRefueling(start.copy(isConsumptionResetPoint = true, updatedAt = now))
            }
        }
        return start != null
    }
}
