package com.carlog.data.local.dao

import androidx.room.*
import com.carlog.domain.model.TreadMeasurement
import com.carlog.domain.model.WheelItem
import com.carlog.domain.model.WheelSet
import com.carlog.domain.model.WheelUsage
import kotlinx.coroutines.flow.Flow

/** Колёса: комплекты, шины и диски, отрезки на машине, замеры протектора */
@Dao
interface WheelDao {

    @Query("SELECT * FROM wheel_sets WHERE carId = :carId ORDER BY createdAt, id")
    fun getSets(carId: Long): Flow<List<WheelSet>>

    @Query("SELECT * FROM wheel_items WHERE carId = :carId ORDER BY id")
    fun getItems(carId: Long): Flow<List<WheelItem>>

    @Query("SELECT * FROM wheel_usages WHERE carId = :carId ORDER BY fromMileage, id")
    fun getUsages(carId: Long): Flow<List<WheelUsage>>

    @Query("SELECT * FROM tread_measurements WHERE carId = :carId ORDER BY date, id")
    fun getTreads(carId: Long): Flow<List<TreadMeasurement>>

    @Insert
    suspend fun insertSet(set: WheelSet): Long

    @Update
    suspend fun updateSet(set: WheelSet)

    @Delete
    suspend fun deleteSet(set: WheelSet)

    @Insert
    suspend fun insertItem(item: WheelItem): Long

    @Update
    suspend fun updateItem(item: WheelItem)

    // Отрезки и замеры удалит каскад
    @Delete
    suspend fun deleteItem(item: WheelItem)

    @Insert
    suspend fun insertUsage(usage: WheelUsage): Long

    @Update
    suspend fun updateUsage(usage: WheelUsage)

    @Insert
    suspend fun insertTread(tread: TreadMeasurement): Long

    @Delete
    suspend fun deleteTread(tread: TreadMeasurement)

    // Пробег автомобиля — максимум по всем записям, колёса в нём участвуют (§3.2)
    @Query(
        "SELECT MAX(m) FROM (" +
            "SELECT MAX(purchaseMileage) AS m FROM wheel_items WHERE carId = :carId " +
            "UNION ALL SELECT MAX(retiredMileage) AS m FROM wheel_items WHERE carId = :carId " +
            "UNION ALL SELECT MAX(fromMileage) AS m FROM wheel_usages WHERE carId = :carId " +
            "UNION ALL SELECT MAX(toMileage) AS m FROM wheel_usages WHERE carId = :carId " +
            "UNION ALL SELECT MAX(mileage) AS m FROM tread_measurements WHERE carId = :carId)"
    )
    suspend fun getMaxMileage(carId: Long): Int?

    @Query(
        "SELECT (SELECT COUNT(*) FROM wheel_items WHERE carId = :carId AND (purchaseMileage > :mileage OR retiredMileage > :mileage)) + " +
            "(SELECT COUNT(*) FROM wheel_usages WHERE carId = :carId AND (fromMileage > :mileage OR toMileage > :mileage)) + " +
            "(SELECT COUNT(*) FROM tread_measurements WHERE carId = :carId AND mileage > :mileage)"
    )
    suspend fun getCountAboveMileage(carId: Long, mileage: Int): Int

    // MIN от двух аргументов в SQLite с NULL даёт NULL — незакрытые отрезки не трогаются
    @Query(
        "UPDATE wheel_items SET purchaseMileage = MIN(purchaseMileage, :mileage), " +
            "retiredMileage = MIN(retiredMileage, :mileage), updatedAt = :updatedAt " +
            "WHERE carId = :carId AND (purchaseMileage > :mileage OR retiredMileage > :mileage)"
    )
    suspend fun clampItemsTo(carId: Long, mileage: Int, updatedAt: Long)

    @Query(
        "UPDATE wheel_usages SET fromMileage = MIN(fromMileage, :mileage), toMileage = MIN(toMileage, :mileage) " +
            "WHERE carId = :carId AND (fromMileage > :mileage OR toMileage > :mileage)"
    )
    suspend fun clampUsagesTo(carId: Long, mileage: Int)

    @Query("UPDATE tread_measurements SET mileage = :mileage WHERE carId = :carId AND mileage > :mileage")
    suspend fun clampTreadsTo(carId: Long, mileage: Int)
}
