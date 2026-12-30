package com.carlog.data.local

import android.app.Application
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.data.backup.RestoreSafety
import com.carlog.di.DatabaseModule
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * Обновление приложения не теряет данных: база каждой выпущенной версии открывается настоящим
 * `DatabaseModule` (те же миграции, что у пользователя), и все значения сверяются с исходными.
 * Room сам проверяет, что получившаяся схема совпала с текущей.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class UpgradeTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dbFile get() = context.getDatabasePath(CarLogDatabase.DATABASE_NAME)
    private val schemas = File("schemas/com.carlog.data.local.CarLogDatabase")

    private class Column(val name: String, val affinity: String, val notNull: Boolean)
    private class Table(val name: String, val sql: List<String>, val columns: List<Column>)

    private fun tables(version: Int): List<Table> {
        val database = JSONObject(File(schemas, "$version.json").readText()).getJSONObject("database")
        val entities = database.getJSONArray("entities")
        return (0 until entities.length()).map { i ->
            val entity = entities.getJSONObject(i)
            val name = entity.getString("tableName")
            val fields = entity.getJSONArray("fields")
            val indices = entity.optJSONArray("indices")
            Table(
                name,
                listOf(entity.getString("createSql")) +
                    (0 until (indices?.length() ?: 0)).map { indices!!.getJSONObject(it).getString("createSql") },
                (0 until fields.length()).map {
                    val field = fields.getJSONObject(it)
                    Column(field.getString("columnName"), field.getString("affinity"), field.optBoolean("notNull"))
                }
            ).let { table -> Table(table.name, table.sql.map { it.replace("\${TABLE_NAME}", name) }, table.columns) }
        }
    }

    /** Значение каждого столбца своё, чтобы перепутанные столбцы было видно */
    private fun value(table: Table, column: Column, row: Int, index: Int): Any = when {
        column.name == "id" -> row.toLong()
        column.name == "carId" -> 1L
        // Отрезок и замер — у колеса с тем же номером: чужой номер был бы битой связью ещё до обновления
        column.name == "itemId" -> row.toLong()
        // Списки ссылок и путей в базе лежат в JSON
        column.name == "photosPaths" -> """["/data/user/0/com.carlog/files/photos/${table.name}_$row.jpg"]"""
        column.name == "serviceItems" || column.name == "works" -> "[]"
        column.name.endsWith("Ids") -> "[]"
        column.affinity == "INTEGER" && Regex("(is|has)[A-Z].*").matches(column.name) -> (row % 2).toLong()
        column.affinity == "INTEGER" -> 1_700_000_000_000L + index * 1_000 + row
        column.affinity == "REAL" -> index * 100 + row + 0.25
        else -> "${table.name}.${column.name}.$row"
    }

    private fun createOld(version: Int): List<Table> {
        val tables = tables(version)
        dbFile.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            tables.forEach { table -> table.sql.forEach(db::execSQL) }
            tables.sortedBy { it.name != "cars" }.forEach { table ->
                (1..if (table.name == "cars") 1 else 3).forEach { row ->
                    val names = table.columns.joinToString { "`${it.name}`" }
                    db.execSQL(
                        "INSERT INTO `${table.name}` ($names) VALUES (${table.columns.joinToString { "?" }})",
                        table.columns.mapIndexed { index, column -> value(table, column, row, index) }.toTypedArray()
                    )
                }
            }
            db.version = version
        }
        return tables
    }

    private fun Cursor.any(index: Int): Any? = when (getType(index)) {
        Cursor.FIELD_TYPE_NULL -> null
        Cursor.FIELD_TYPE_INTEGER -> getLong(index)
        Cursor.FIELD_TYPE_FLOAT -> getDouble(index)
        else -> getString(index)
    }

    /** Копия прежней версии восстанавливается поверх пустой базы новой */
    private fun restoreAsBackup() {
        val candidate = File(context.cacheDir, "old.db")
        dbFile.copyTo(candidate, overwrite = true)
        context.deleteDatabase(CarLogDatabase.DATABASE_NAME)
        val current = DatabaseModule.provideCarLogDatabase(context)
        try {
            val safety = RestoreSafety(context, current)
            safety.verify(candidate)
            safety.rebaseMediaPaths(candidate)
            safety.saveRollbackPoint()
            safety.replaceDatabase(candidate) { }
        } finally {
            current.close()
        }
    }

    private fun upgrade(version: Int, asBackup: Boolean = false): Pair<List<String>, List<String>> {
        context.deleteDatabase(CarLogDatabase.DATABASE_NAME)
        val old = createOld(version)
        if (asBackup) restoreAsBackup()
        val lost = mutableListOf<String>()
        val counts = mutableListOf<String>()
        val room = DatabaseModule.provideCarLogDatabase(context)
        try {
            val db = room.openHelper.writableDatabase
            assertEquals(tables(db.version).map { it.name }.toSet(), old.map { it.name }.toSet() + tables(db.version).map { it.name })
            old.forEach { table ->
                db.query("SELECT * FROM `${table.name}` ORDER BY id").use { cursor ->
                    counts += "${table.name}=${cursor.count}"
                    while (cursor.moveToNext()) table.columns.forEachIndexed { index, column ->
                        val expected = value(table, column, cursor.position + 1, index)
                        val at = cursor.getColumnIndex(column.name)
                        if (at < 0) lost += "${table.name}.${column.name}: столбца нет"
                        else if (cursor.any(at) != expected) lost += "${table.name}.${column.name}: $expected → ${cursor.any(at)}"
                    }
                }
            }
            db.query("PRAGMA foreign_key_check").use { assertEquals("битые связи", 0, it.count) }
        } finally {
            room.close()
        }
        return lost to counts
    }

    /** Магазинная 1.4.1 — база версии 29 */
    @Test
    fun `обновление с 1_4_1 сохраняет каждое значение`() {
        val (lost, counts) = upgrade(29)
        // Отметки «полный бак» сбрасываются намеренно: прежняя форма ставила их всем заправкам
        assertEquals(emptyList<String>(), lost.filterNot { it.startsWith("refuelings.isFullTank") })
        assertTrue(counts.toString(), counts.all { it == "cars=1" || it.endsWith("=3") })
        println("UPGRADE-29 $counts $lost")
    }

    @Test
    fun `копия из 1_4_1 восстанавливается без потерь`() {
        val (lost, counts) = upgrade(29, asBackup = true)
        // Пути к фото намеренно переписаны на хранилище этого телефона
        assertEquals(
            emptyList<String>(),
            lost.filterNot { it.startsWith("refuelings.isFullTank") || it.contains("/photos/") }
        )
        assertTrue(counts.toString(), counts.all { it == "cars=1" || it.endsWith("=3") })
    }

    @Test
    fun `все строки переживают обновление с любой версии от 1_1_x`() {
        val current = schemas.list()!!.map { it.removeSuffix(".json").toInt() }.sorted()
        current.dropLast(1).forEach { version ->
            val (lost, counts) = upgrade(version)
            println("UPGRADE-$version $lost")
            assertTrue("$version: $counts", counts.all { it == "cars=1" || it.endsWith("=3") })
        }
    }

    // region 1.5.0 с настоящими категориями: в магазинной сборке база версии 32, в коммите v1.5.0 — 31

    private fun insert(db: SQLiteDatabase, table: Table, row: Int, own: Map<String, Any?>) = db.execSQL(
        "INSERT INTO `${table.name}` (${table.columns.joinToString { "`${it.name}`" }}) VALUES (${table.columns.joinToString { "?" }})",
        table.columns.mapIndexed { i, column -> if (column.name in own) own[column.name] else value(table, column, row, i) }.toTypedArray()
    )

    /** «таблица.id.столбец» → значение */
    private fun dump(old: List<Table>, query: (String) -> Cursor): Map<String, Any?> = buildMap {
        old.forEach { table ->
            query("SELECT * FROM `${table.name}`").use { cursor ->
                val id = cursor.getColumnIndexOrThrow("id")
                while (cursor.moveToNext()) table.columns.forEach { column ->
                    put("${table.name}.${cursor.getLong(id)}.${column.name}", cursor.any(cursor.getColumnIndexOrThrow(column.name)))
                }
            }
        }
    }

    /** Список изменений исчерпывающий: любое другое изменённое значение — потеря данных пользователя */
    @Test
    fun `обновление с 1_5_0 меняет только шины и масло КПП, отметки полного бака на месте`() = upgradeRealistic(32, emptyMap())

    @Test
    fun `база версии 31 — ещё и сброс отметок, которые форма ставила сама`() =
        upgradeRealistic(31, mapOf("refuelings.1.isFullTank" to 0L, "refuelings.3.isFullTank" to 0L))

    private fun upgradeRealistic(version: Int, fullTankReset: Map<String, Any?>) {
        context.deleteDatabase(CarLogDatabase.DATABASE_NAME)
        val old = createOld(version)
        val before = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            insert(db, old.first { it.name == "cars" }, 2, emptyMap())
            val consumables = old.first { it.name == "consumables" }
            fun add(id: Int, category: String, installed: Long, replaced: Long? = null, vararg own: Pair<String, Any?>) = insert(
                db, consumables, id,
                mapOf(
                    "category" to category, "installationMileage" to installed, "installationDate" to installed,
                    "replacementMileage" to replaced, "replacementDate" to replaced, "isActive" to if (replaced == null) 1L else 0L
                ) + own
            )
            add(10, "Шины", 50_000, null, "cost" to null, "quantity" to 2L, "linkedMaintenanceId" to 1L)
            add(11, "Шины", 20_000)
            add(12, "Шины", 10_000, 20_000)
            add(13, "Трансмиссионное масло", 40_000)
            add(14, "Масло/жидкость КПП", 90_000)
            add(15, "Трансмиссионное масло", 5_000, 40_000)
            com.carlog.domain.model.ConsumableCategories.MOVED.keys.filter { it != "Шины" }
                .forEachIndexed { i, category -> add(20 + i, category, 30_000) }
            // Вторая машина: одна запись каждой категории, закрывать нечего
            add(40, "Шины", 7_000, null, "carId" to 2L)
            add(41, "Трансмиссионное масло", 8_000, null, "carId" to 2L)
            db.execSQL("UPDATE breakdowns SET linkedConsumableIds = '[10]' WHERE id = 1")
            dump(old) { db.rawQuery(it, null) }
        }

        val room = DatabaseModule.provideCarLogDatabase(context)
        try {
            val db = room.openHelper.writableDatabase
            val after = dump(old) { db.query(it) }
            assertEquals("строки не пропали и не добавились", before.keys, after.keys)
            val kpp = "Масло/жидкость КПП"
            assertEquals(
                mapOf(
                    "consumables.10.isActive" to 0L,
                    "consumables.11.isActive" to 0L,
                    "consumables.11.replacementMileage" to 50_000L,
                    "consumables.11.replacementDate" to 50_000L,
                    "consumables.13.category" to kpp,
                    "consumables.13.isActive" to 0L,
                    "consumables.13.replacementMileage" to 90_000L,
                    "consumables.13.replacementDate" to 90_000L,
                    "consumables.15.category" to kpp,
                    "consumables.40.isActive" to 0L,
                    "consumables.41.category" to kpp
                ) + fullTankReset,
                after.filter { (key, value) -> before[key] != value }
            )
            db.query("SELECT i.carId, i.sourceConsumableId, i.cost, u.fromMileage, u.toMileage FROM wheel_items i JOIN wheel_usages u ON u.itemId = i.id ORDER BY i.carId").use {
                val wheels = buildList { while (it.moveToNext()) add((0..4).map { at -> it.any(at) }) }
                assertEquals(listOf(listOf<Any?>(1L, 10L, null, 50_000L, null), listOf<Any?>(2L, 40L, null, 7_000L, null)), wheels)
            }
            db.query("PRAGMA foreign_key_check").use { assertEquals("битые связи", 0, it.count) }
        } finally {
            room.close()
        }
    }

    // endregion

    // region BUG-175: миграция 12→13

    private fun migrate12To13(fill: (androidx.sqlite.db.SupportSQLiteDatabase) -> Unit): Map<Long, String?> {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(null).callback(
                object : SupportSQLiteOpenHelper.Callback(12) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE breakdowns (id INTEGER PRIMARY KEY, carId INTEGER, breakdownDate INTEGER, breakdownMileage INTEGER, partsCost REAL, installedPartIds TEXT)")
                        db.execSQL("CREATE TABLE parts (id INTEGER PRIMARY KEY, carId INTEGER, installDate INTEGER, installMileage INTEGER, installationType TEXT, price REAL)")
                    }
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }
            ).build()
        )
        return helper.use {
            val db = it.writableDatabase
            fill(db)
            MIGRATION_12_13.migrate(db)
            db.query("SELECT id, installedPartIds FROM breakdowns").use { c ->
                buildMap { while (c.moveToNext()) put(c.getLong(0), c.getString(1)) }
            }
        }
    }

    @Test
    fun `старая миграция привязывает только запчасти самого события`() {
        val linked = migrate12To13 { db ->
            db.execSQL("INSERT INTO breakdowns VALUES (1, 1, 100, 5000, 300.0, NULL), (2, 2, 100, 5000, 50.0, '[]'), (3, 1, 200, 6000, 70.0, '[9]')")
            db.execSQL("INSERT INTO parts VALUES (1, 1, 100, 5000, 'Сервис', 100.0), (2, 1, 100, 5000, 'Сервис', 200.0)")
            // Другая машина, та же дата и пробег
            db.execSQL("INSERT INTO parts VALUES (3, 2, 100, 5000, 'Сервис', 50.0)")
            // Куплена отдельно
            db.execSQL("INSERT INTO parts VALUES (4, 1, 100, 5000, 'Самостоятельно', 999.0)")
        }
        assertEquals(mapOf(1L to "[1,2]", 2L to "[3]", 3L to "[9]"), linked)
    }

    @Test
    fun `сумма не сошлась — старая миграция ничего не привязывает`() {
        val linked = migrate12To13 { db ->
            db.execSQL("INSERT INTO breakdowns VALUES (1, 1, 100, 5000, 300.0, NULL)")
            db.execSQL("INSERT INTO parts VALUES (1, 1, 100, 5000, 'Сервис', 100.0)")
        }
        assertEquals(mapOf<Long, String?>(1L to null), linked)
    }

    // endregion
}
