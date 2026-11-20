package com.carlog.integration

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.sqlite.db.SupportSQLiteDatabase
import com.carlog.data.local.CarLogDatabase
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LadogaDatabaseEntryPoint {
    fun database(): CarLogDatabase
}

internal object LadogaData {
    fun database(context: android.content.Context): CarLogDatabase =
        EntryPointAccessors.fromApplication(context.applicationContext,
            LadogaDatabaseEntryPoint::class.java).database()

    // Только поля для диагностики: файлы, финансы, адреса, VIN сюда не входят.
    internal val columns = linkedMapOf(
        "cars" to "id,brand,model,year,currentMileage,hasGasEquipment,createdAt,updatedAt,oilDipstickVolume,oilDipstickVolumeIsGuess",
        "breakdowns" to "id,title,description,breakdownDate,breakdownMileage,maintenanceType,brokenPartId,brokenPartName,installedPartIds,linkedConsumableIds,workItems,notes",
        "parts" to "id,name,installDate,installMileage,maintenanceType,isBroken,breakdownDate,breakdownMileage,notes",
        "consumables" to "id,category,customName,manufacturer,installationDate,installationMileage,linkedMaintenanceId,isActive,oilLevelDropMl,oilLevelDropFraction,replacementMileage,replacementDate,notes",
        "refuelings" to "id,date,mileage,liters,fuelType,isConsumptionResetPoint,fuelDistanceKm",
        "oil_top_ups" to "id,date,mileage,volume"
    )

    internal const val selectionColumns = "id,brand,model,year,currentMileage,licensePlate,createdAt"

    private fun rows(db: SupportSQLiteDatabase, table: String, carId: Long?,
        projection: String = columns.getValue(table)): JSONArray {
        val sql = "SELECT $projection FROM $table" +
            if (carId == null) " ORDER BY id" else if (table == "cars") " WHERE id=?" else " WHERE carId=?"
        return JSONArray().apply {
            db.query(sql, if (carId == null) emptyArray() else arrayOf<Any>(carId)).use { cursor ->
                while (cursor.moveToNext()) {
                    put(JSONObject().apply {
                        for (i in 0 until cursor.columnCount) {
                            val value: Any = when (cursor.getType(i)) {
                                Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                                Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                                else -> cursor.getString(i)
                            }
                            if (cursor.getColumnName(i) == "workItems" && value is String) {
                                val work = JSONArray(value)
                                for (w in 0 until work.length()) work.getJSONObject(w).remove("cost")
                                put(cursor.getColumnName(i), work.toString())
                            } else put(cursor.getColumnName(i), value)
                        }
                    })
                }
            }
        }
    }

    fun cars(context: android.content.Context): JSONArray =
        rows(database(context).openHelper.readableDatabase, "cars", null, selectionColumns)

    fun snapshot(context: android.content.Context, id: Long, createdAt: Long): String {
        val room = database(context)
        var output = ""
        room.runInTransaction {
            val db = room.openHelper.readableDatabase
            val cars = rows(db, "cars", id)
            require(cars.length() == 1 && cars.getJSONObject(0).getLong("createdAt") == createdAt) {
                "Выбранная машина удалена или заменена"
            }
            output = JSONObject().apply {
                put("version", 1)
                put("car", cars.getJSONObject(0))
                put("read_at", Instant.now().toString())
                for (table in columns.keys.filter { it != "cars" }) put(table, rows(db, table, id))
            }.toString()
        }
        return output
    }
}

/** Доступ только по URI, который пользователь выдал из LadogaConnectActivity. */
class LadogaProvider : ContentProvider() {
    companion object {
        private val timeouts = Executors.newSingleThreadScheduledExecutor()
    }
    override fun onCreate() = true
    override fun getType(uri: Uri) = "application/vnd.carlog.ladoga+json"
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read only")
        val parts = uri.pathSegments
        if (parts.size != 3 || parts[0] != "snapshot") throw FileNotFoundException("Unknown URI")
        val id = parts[1].toLongOrNull() ?: throw FileNotFoundException("Invalid car")
        val createdAt = parts[2].toLongOrNull() ?: throw FileNotFoundException("Invalid car")
        val pipes = ParcelFileDescriptor.createReliablePipe()
        // Читатель получает ошибку даже при зависшем чтении Room; ожидание ИИ ограничено.
        val deadline = timeouts.schedule({
            try { pipes[1].closeWithError("Car Log read timed out") } catch (_: Exception) { }
        }, 12, TimeUnit.SECONDS)
        Thread {
            try {
                val bytes = LadogaData.snapshot(requireNotNull(context), id, createdAt).toByteArray(Charsets.UTF_8)
                require(bytes.size <= 20 * 1024 * 1024) { "Too many records" }
                ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).use { it.write(bytes) }
            } catch (_: Exception) {
                try { pipes[1].closeWithError("Car Log unavailable") } catch (_: Exception) { }
            } finally {
                deadline.cancel(false)
            }
        }.start()
        return pipes[0]
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = throw UnsupportedOperationException()
}
