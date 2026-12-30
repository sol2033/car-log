package com.carlog.data.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.carlog.data.diagnostics.DiagnosticArea
import com.carlog.data.diagnostics.DiagnosticLog
import com.carlog.data.local.CarLogDatabase
import com.carlog.data.preferences.IntegrityPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Подмена рабочей базы при восстановлении — общая для ручного импорта и Яндекс.Диска.
 *
 * Порядок всегда один: файл-кандидат проверяется **до** закрытия рабочей базы
 * ([verify]), затем целиком ложится рядом с рабочей, текущая база откладывается как точка
 * отката, и только потом файл встаёт на место ([replaceDatabase]). После подмены процесс
 * перезапускается (`AppRestart`): Room не умеет продолжать работу после `close()`.
 */
@Singleton
class RestoreSafety @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: CarLogDatabase
) {
    /** Есть ли в базе хоть одна машина */
    suspend fun hasRecords(): Boolean = database.carDao().getAllCarsOnce().isNotEmpty()

    private val dbFile: File get() = context.getDatabasePath(CarLogDatabase.DATABASE_NAME)
    private val rollbackDir: File get() = File(context.filesDir, ROLLBACK_DIR)
    private val rollbackDb: File get() = File(rollbackDir, "$ROLLBACK_NAME.db")
    private val rollbackWal: File get() = File(rollbackDir, "$ROLLBACK_NAME.db-wal")

    /** Новая точка отката собирается здесь и заменяет прежнюю только после подмены базы */
    private val freshRollbackDir: File get() = File(context.filesDir, FRESH_ROLLBACK_DIR)

    /**
     * Рабочая база закрыта ради подмены. Room после этого не оживает, поэтому процесс надо
     * перезапустить, даже если сама подмена сорвалась (прежний файл при этом цел).
     */
    @Volatile
    var needsRestart: Boolean = false
        private set

    /**
     * Перенос `-wal` в основной файл. Вместо прежнего `database.close()` перед экспортом:
     * после `close()` Room 2.6 открывает базу заново, но наблюдение за таблицами не
     * восстанавливает — списки на экранах переставали обновляться до перезапуска.
     */
    fun checkpoint() {
        try {
            database.query("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        } catch (_: Exception) {
            // Не удалось — в копии не будет самых свежих транзакций, как и до 1.5.0
        }
    }

    /** Бросает [RestoreRejectedException], если [candidate] нельзя ставить на место базы */
    fun verify(candidate: File) {
        val head = ByteArray(16)
        val read = try {
            candidate.inputStream().use { it.read(head) }
        } catch (_: Exception) {
            -1
        }
        if (read < head.size || !RestoreCheck.isSqliteHeader(head)) {
            throw RestoreRejectedException(RestoreRejection.NOT_A_DATABASE)
        }

        val currentVersion = database.openHelper.readableDatabase.version
        val currentIdentity = identityHash { sql -> database.query(sql, null) }

        val db = try {
            // Кандидат — временная копия в кэше: открываем на запись, иначе база в режиме WAL
            // не откроется без своего -shm
            SQLiteDatabase.openDatabase(candidate.path, null, SQLiteDatabase.OPEN_READWRITE)
        } catch (_: Exception) {
            throw RestoreRejectedException(RestoreRejection.CORRUPT)
        }
        val rejection = try {
            val userVersion = db.version
            val hasCars = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'cars'", null
            ).use { it.moveToFirst() }
            val integrityOk = db.rawQuery("PRAGMA quick_check", null).use {
                it.moveToFirst() && it.getString(0).equals("ok", ignoreCase = true)
            }
            val identityMatches = if (userVersion == currentVersion && currentIdentity != null) {
                identityHash { sql -> db.rawQuery(sql, null) }?.let { it == currentIdentity }
            } else null
            RestoreCheck.verdict(userVersion, hasCars, integrityOk, currentVersion, identityMatches)
                ?.let { RestoreRejectedException(it, userVersion) }
        } catch (_: Exception) {
            RestoreRejectedException(RestoreRejection.CORRUPT)
        } finally {
            db.close()
            File(candidate.path + "-wal").delete()
            File(candidate.path + "-shm").delete()
        }
        if (rejection != null) throw rejection
    }

    /**
     * Переписывает пути вложений в [candidate] на хранилище этого профиля Android ([MediaPaths]).
     * Вызывать после [verify], до подмены. Сбой — не отказ: записи важнее, а в своём профиле
     * пути верны и так.
     */
    fun rebaseMediaPaths(candidate: File) {
        try {
            SQLiteDatabase.openDatabase(candidate.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.beginTransaction()
                try {
                    mediaColumns(db).forEach { (table, column) -> rebaseColumn(db, table, column) }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                // Подменяется один основной файл: правки не должны остаться в журнале
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
        } catch (e: Exception) {
            DiagnosticLog.recordError(DiagnosticArea.EXPORT, "restore_rebase_failed", e)
        } finally {
            File(candidate.path + "-wal").delete()
            File(candidate.path + "-shm").delete()
        }
    }

    /** Столбцы берутся из самого файла: в копии старой версии части таблиц ещё нет */
    private fun mediaColumns(db: SQLiteDatabase): List<Pair<String, String>> {
        val tables = db.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use {
            buildList { while (it.moveToNext()) add(it.getString(0)) }
        }
        return tables.flatMap { table ->
            db.rawQuery("PRAGMA table_info(`$table`)", null).use {
                val name = it.getColumnIndexOrThrow("name")
                buildList { while (it.moveToNext()) add(table to it.getString(name)) }
            }
        }.filter { (_, column) -> column in MediaPaths.COLUMNS }
    }

    private fun rebaseColumn(db: SQLiteDatabase, table: String, column: String) {
        val changed = db.rawQuery("SELECT rowid, `$column` FROM `$table` WHERE `$column` IS NOT NULL", null).use {
            buildList {
                while (it.moveToNext()) {
                    val value = it.getString(1)
                    val rebased = MediaPaths.rebase(value, context.filesDir.absolutePath)
                    if (rebased != value) add(it.getLong(0) to rebased)
                }
            }
        }
        changed.forEach { (rowId, value) ->
            db.execSQL("UPDATE `$table` SET `$column` = ? WHERE rowid = ?", arrayOf<Any>(value, rowId))
        }
    }

    private fun identityHash(query: (String) -> android.database.Cursor): String? = try {
        query("SELECT identity_hash FROM room_master_table LIMIT 1").use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Текущая база — в сторону, чтобы восстановление можно было отменить.
     * Хранится одна точка: каждое следующее восстановление её перезаписывает.
     */
    internal fun saveRollbackPoint() {
        prepareRollbackPoint()
        promoteRollbackPoint(context.filesDir)
    }

    /**
     * Собирает точку отката в стороне. Прежняя цела, пока база не подменена: восстановление,
     * оборванное до подмены, раньше уносило её с собой, хотя данные так и не менялись.
     */
    private fun prepareRollbackPoint() {
        freshRollbackDir.deleteRecursively()
        if (!dbFile.exists()) return
        checkpoint()
        freshRollbackDir.mkdirs()
        val point = File(freshRollbackDir, "$ROLLBACK_NAME.db")
        copySynced(dbFile, point)
        val wal = File(dbFile.path + "-wal")
        if (wal.exists() && wal.length() > 0) copySynced(wal, File(point.path + "-wal"))
        // Без описи откат всё равно возможен — только без гарантии, что фото уцелеют
        runCatching { RollbackMedia(context.filesDir, freshRollbackDir).start(MediaReferences.read(point)) }
            .onFailure { DiagnosticLog.recordError(DiagnosticArea.EXPORT, "rollback_media_failed", it) }
    }

    /**
     * Фото и PDF, отложенные прошлым восстановлением, но нужные [candidate], — обратно в хранилище:
     * иначе их искали бы в архиве и на Диске и считали потерянными.
     */
    fun returnMediaFor(candidate: File, listed: List<String> = emptyList()) {
        runCatching { RollbackMedia(context.filesDir).bringBack(MediaReferences.read(candidate) + listed) }
            .onFailure { DiagnosticLog.recordError(DiagnosticArea.EXPORT, "rollback_media_failed", it) }
    }

    /** Когда сделана точка отката; null — откатывать нечего */
    fun rollbackPointTime(): Long? = rollbackDb.takeIf { it.exists() }?.lastModified()

    /**
     * Ставит на место базы [candidate] (уже проверенный). Дальше — только перезапуск.
     *
     * Файл сначала целиком пишется рядом с базой и встаёт на место переименованием: раньше
     * копия писалась прямо поверх базы, и нехватка места или гибель процесса посередине
     * оставляли вместо неё обрезанный файл. Не хватило места — база ещё даже не закрыта.
     *
     * Прежнюю точку отката новая заменяет только после подмены: восстановление, которое сорвалось
     * или было убито до неё, раньше успевало прежнюю стереть. Убили сразу после — замену
     * доведёт [PendingRestore.resumeAfterCrash].
     *
     * @param beforeSwap выполняется, когда новая база уже целиком лежит рядом с рабочей;
     * исключение отсюда отменяет подмену
     */
    fun replaceDatabase(candidate: File, beforeSwap: () -> Unit = {}) {
        swapDatabase(candidate, wal = null, onAbort = { freshRollbackDir.deleteRecursively() }) {
            beforeSwap()
            prepareRollbackPoint()
        }
        promoteRollbackPoint(context.filesDir)
    }

    /** @param onAbort подмена сорвалась, на месте прежняя база */
    private fun swapDatabase(source: File, wal: File?, onAbort: () -> Unit, beforeSwap: () -> Unit) {
        val staged = File(dbFile.path + STAGED_SUFFIX)
        val stagedWal = File(dbFile.path + STAGED_SUFFIX + "-wal")
        try {
            copySynced(source, staged)
            if (wal != null) copySynced(wal, stagedWal)
            beforeSwap()

            needsRestart = true
            database.close()
            deleteJournals()
            moveOver(staged, dbFile)
            if (wal != null) moveOver(stagedWal, File(dbFile.path + "-wal"))
            IntegrityPreferences.forgetAll(context)
        } catch (e: Exception) {
            if (staged.exists() || !needsRestart) onAbort()
            throw e
        } finally {
            staged.delete()
            stagedWal.delete()
        }
    }

    /** Копия, которая к моменту возврата точно на диске, а не в кэше системы */
    private fun copySynced(source: File, target: File) {
        source.inputStream().use { input ->
            FileOutputStream(target).use { output ->
                input.copyTo(output)
                output.fd.sync()
            }
        }
    }

    /** Замена файла одним действием: на месте [target] всегда либо прежний файл, либо новый */
    private fun moveOver(source: File, target: File) {
        Files.move(
            source.toPath(), target.toPath(),
            StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE
        )
    }

    /**
     * Возвращает базу и вложения, какими они были до последнего восстановления. Дальше — перезапуск.
     * Убьют после подмены — уборку доведёт [PendingRestore.resumeAfterCrash] по метке: раньше точка
     * оставалась, и повторное «Отменить восстановление» стирало правки, внесённые после первого.
     * @return сколько вложений вернуть не удалось
     */
    fun rollback(): RestoreOutcome {
        val point = rollbackDb
        if (!point.exists()) return RestoreOutcome()
        // До подмены: если процесс убьют посередине, файлы уже на месте, а точка отката цела
        RollbackMedia(context.filesDir).bringBackAll()
        val marker = rollbackMarker(context.filesDir)
        swapDatabase(point, wal = rollbackWal.takeIf { it.exists() }, onAbort = { marker.delete() }) {
            // Возвращаемая база уже целиком лежит рядом: по её исчезновению запуск узнает о подмене
            FileOutputStream(marker).use { it.fd.sync() }
        }
        return finishRollback(context.filesDir, dbFile).also { marker.delete() }
    }

    private fun deleteJournals() {
        // Журналы прежней базы не должны «доиграться» поверх новой
        File(dbFile.path + "-wal").delete()
        File(dbFile.path + "-shm").delete()
        File(dbFile.path + "-journal").delete()
    }

    companion object {
        internal const val ROLLBACK_DIR = "restore_rollback"
        private const val ROLLBACK_NAME = "before_restore"

        /** Новая база рядом с рабочей: файл исчезает в момент подмены ([PendingRestore]) */
        const val STAGED_SUFFIX = ".new"

        internal const val FRESH_ROLLBACK_DIR = "restore_rollback_new"

        /** Есть — откат начал подмену базы и ещё не убрал за собой */
        internal fun rollbackMarker(filesDir: File) = File(filesDir, "rollback_pending")

        /** Собранная точка отката встаёт на место прежней; не собрана — остаётся прежняя */
        internal fun promoteRollbackPoint(filesDir: File) {
            val fresh = File(filesDir, FRESH_ROLLBACK_DIR)
            if (!File(fresh, "$ROLLBACK_NAME.db").exists()) return
            val current = File(filesDir, ROLLBACK_DIR)
            current.deleteRecursively()
            fresh.renameTo(current)
        }

        /** База возвращена: лишние файлы и использованная точка отката убираются */
        internal fun finishRollback(filesDir: File, database: File): RestoreOutcome {
            val media = RollbackMedia(filesDir)
            val referenced = runCatching { MediaReferences.read(database) }.getOrNull()
            val missing = media.missing(referenced.orEmpty())
            if (referenced != null) media.deleteExcept(referenced)
            File(filesDir, ROLLBACK_DIR).deleteRecursively()
            return RestoreOutcome(missing = missing)
        }
    }
}
