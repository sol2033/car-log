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
import com.google.gson.JsonArray
import com.google.gson.JsonObject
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
    /**
     * Потоки для чтения БД по запросу «Ладоги»: пул переиспользует их между запросами,
     * а не создаёт новый Thread на каждое обновление истории. Потоки-демоны —
     * процесс не держат.
     */
    val io: java.util.concurrent.ExecutorService = Executors.newCachedThreadPool { task ->
        Thread(task, "ladoga-io").apply { isDaemon = true }
    }

    fun database(context: android.content.Context): CarLogDatabase =
        EntryPointAccessors.fromApplication(context.applicationContext,
            LadogaDatabaseEntryPoint::class.java).database()

    private fun rows(db: SupportSQLiteDatabase, table: String, carId: Long?,
        projection: String = LadogaSnapshot.columns.getValue(table)): JsonArray {
        val sql = "SELECT $projection FROM $table" +
            if (carId == null) " ORDER BY id" else if (table == "cars") " WHERE id=?" else " WHERE carId=?"
        return JsonArray().apply {
            db.query(sql, if (carId == null) emptyArray() else arrayOf<Any>(carId)).use { cursor ->
                while (cursor.moveToNext()) {
                    add(JsonObject().apply {
                        for (i in 0 until cursor.columnCount) {
                            val value: Any? = when (cursor.getType(i)) {
                                Cursor.FIELD_TYPE_NULL -> null
                                Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                                Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                                else -> cursor.getString(i)
                            }
                            val column = cursor.getColumnName(i)
                            add(column, LadogaSnapshot.cell(column, value))
                        }
                    })
                }
            }
        }
    }

    fun cars(context: android.content.Context): JsonArray =
        rows(database(context).openHelper.readableDatabase, "cars", null, LadogaSnapshot.selectionColumns)

    fun snapshot(context: android.content.Context, id: Long, createdAt: Long): String {
        val room = database(context)
        // Транзакция — чтобы все таблицы были из одного состояния БД. Она берёт блокировку
        // записи (BEGIN IMMEDIATE): read-only транзакция есть только с API 35 / androidx.sqlite 2.5.
        // Внутри — только выборки одной машины, это миллисекунды; итоговый JSON собирается после.
        var cars = JsonArray()
        val tables = linkedMapOf<String, JsonArray>()
        room.runInTransaction {
            val db = room.openHelper.readableDatabase
            cars = rows(db, "cars", id)
            for (table in LadogaSnapshot.columns.keys) if (table != "cars") tables[table] = rows(db, table, id)
        }
        return LadogaSnapshot.build(cars, createdAt, Instant.now().toString(), tables)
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
        LadogaData.io.execute {
            try {
                val bytes = LadogaData.snapshot(requireNotNull(context), id, createdAt).toByteArray(Charsets.UTF_8)
                require(bytes.size <= 20 * 1024 * 1024) { "Too many records" }
                ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).use { it.write(bytes) }
            } catch (_: Exception) {
                try { pipes[1].closeWithError("Car Log unavailable") } catch (_: Exception) { }
            } finally {
                deadline.cancel(false)
            }
        }
        return pipes[0]
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = throw UnsupportedOperationException()
}
