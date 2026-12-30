package com.carlog.data.backup

import android.annotation.SuppressLint
import android.content.Context
import com.carlog.data.diagnostics.DiagnosticArea
import com.carlog.data.diagnostics.DiagnosticLog
import com.carlog.data.local.CarLogDatabase
import com.carlog.data.preferences.IntegrityPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Установка вложений, которая переживает гибель процесса.
 *
 * Подмена базы и переезд фото — два шага. Процесс, убитый между ними, оставлял новую базу
 * без части фото, и никто об этом не узнавал. Поэтому вложения готовятся заранее, а перед самой
 * подменой записывается метка: что и откуда переезжает. Метку снимает [finish] — сразу после
 * подмены или, если процесс не дожил, при следующем запуске ([resumeAfterCrash]).
 */
@Singleton
class PendingRestore @Inject constructor(@ApplicationContext private val context: Context) {

    private val filesDir = context.filesDir
    private val marker = File(filesDir, "restore_pending.txt")
    private val database = context.getDatabasePath(CarLogDatabase.DATABASE_NAME)
    private val stagedDatabase = File(database.path + RestoreSafety.STAGED_SUFFIX)
    private val prefs get() = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)

    /** Вложения из архива ждут подмены базы здесь, а не в кэше: кэш система чистит сама */
    val importStaging = File(filesDir, "restore_import")

    /** То же для фото, скачанных с Диска. После сбоя они остаются: следующая попытка продолжит с них */
    val cloudStaging = File(filesDir, "restore_cloud")

    /** Брошенные скачанные фото: система папку приложения не чистит, это делаем мы */
    fun dropStaleCloudStaging(now: Long = System.currentTimeMillis()) {
        if (cloudStaging.exists() && now - cloudStaging.lastModified() > STALE_STAGING_AGE_MS) {
            cloudStaging.deleteRecursively()
        }
    }

    /**
     * Метка «сейчас подменим базу». Вызывается, когда новая база уже лежит рядом с рабочей
     * ([RestoreSafety.replaceDatabase]): по этому файлу запуск и узнаёт, была ли подмена.
     *
     * @param entries вложения, которые должны оказаться в хранилище
     * @param prepared что уже известно о восстановлении: потери при подготовке, порча архива
     */
    fun begin(stagingDir: File, entries: List<String>, prepared: RestoreOutcome) {
        val tmp = File(marker.path + ".part")
        FileOutputStream(tmp).use { output ->
            val header = listOf(
                stagingDir.path, prepared.photosRestored, prepared.missing, prepared.archiveDamaged
            )
            output.write((header + entries).joinToString("\n").toByteArray(Charsets.UTF_8))
            output.fd.sync()
        }
        marker.delete()
        check(tmp.renameTo(marker)) { "restore marker not written" }
    }

    /** Подмена не состоялась — устанавливать нечего */
    fun cancel() {
        marker.delete()
        importStaging.deleteRecursively()
    }

    /** База на месте: вложения переезжают в хранилище. Сбой здесь — не отказ, а потери в итоге. */
    fun finish(): RestoreOutcome = install().also { marker.delete() }

    /** Метка остаётся: пока итог не записан, убитый процесс должен иметь возможность повторить */
    private fun install(): RestoreOutcome {
        val outcome = runCatching {
            val lines = marker.readLines()
            val stagingDir = File(lines[0])
            val entries = lines.drop(HEADER_LINES)
            MediaStaging(filesDir, stagingDir) { _, _ -> }.install(entries)
            val absent = entries.count { MediaStaging.isAbsent(filesDir, it) }
            stagingDir.deleteRecursively()
            RestoreOutcome(lines[1].toInt(), lines[2].toInt() + absent, lines[3].toBoolean())
        }.getOrDefault(RestoreOutcome(archiveDamaged = true))
        stashFormerMedia()
        return outcome
    }

    /** Фото прежних данных — к точке отката: в хранилище они уезжали бы в каждую копию */
    private fun stashFormerMedia() {
        if (!File(filesDir, RestoreSafety.ROLLBACK_DIR).exists() || !database.exists()) return
        runCatching { RollbackMedia(filesDir).stashExcept(MediaReferences.read(database)) }
            .onFailure { DiagnosticLog.recordError(DiagnosticArea.EXPORT, "rollback_media_failed", it) }
    }

    /** При запуске, до первого обращения к базе: довести или отменить оборванное восстановление */
    fun resumeAfterCrash() {
        resumeRollback()
        when {
            !marker.exists() -> {
                freshRollback.deleteRecursively()
                importStaging.deleteRecursively()
                dropStaleCloudStaging()
            }
            // Новая база так и осталась лежать рядом: до подмены не дошло, работает прежняя
            stagedDatabase.exists() -> {
                stagedDatabase.delete()
                freshRollback.deleteRecursively()
                cancel()
            }
            else -> {
                RestoreSafety.promoteRollbackPoint(filesDir)
                saveResumed(install())
                marker.delete()
            }
        }
    }

    /** Откат, оборванный гибелью процесса: база уже возвращена — убрать за ним; нет — забыть */
    private fun resumeRollback() {
        val rollbackMarker = RestoreSafety.rollbackMarker(filesDir)
        if (!rollbackMarker.exists()) return
        val stagedWal = File(stagedDatabase.path + "-wal")
        if (stagedDatabase.exists()) {
            stagedDatabase.delete()
            stagedWal.delete()
        } else {
            // Журнал возвращённой базы переезжает вслед за ней
            if (stagedWal.exists()) stagedWal.renameTo(File(database.path + "-wal"))
            saveResumed(RestoreSafety.finishRollback(filesDir, database).copy(isRollback = true))
        }
        rollbackMarker.delete()
    }

    /**
     * Итог пишется на диск, а не держится в памяти: довести дело мог фоновый запуск (автокопия,
     * напоминание), и до экрана, который о нём скажет, процесс успевали выгрузить.
     *
     * [BackupPrefs.KEY_RESTORED] — как после обычного восстановления: копию вставших на место
     * данных не затирать, её судьбу решит BackupScheduler.
     */
    @SuppressLint("ApplySharedPref")
    private fun saveResumed(outcome: RestoreOutcome) {
        IntegrityPreferences.forgetAll(context) // убитый сразу после подмены процесс мог не успеть
        val text = with(outcome) { listOf(photosRestored, missing, archiveDamaged, isRollback) }.joinToString("|")
        prefs.edit().putBoolean(BackupPrefs.KEY_RESTORED, true).putString(BackupPrefs.KEY_RESUMED, text).commit()
    }

    /** Итог доведённого при запуске восстановления — один раз; null — его не было */
    fun takeResumed(): RestoreOutcome? {
        val parts = prefs.getString(BackupPrefs.KEY_RESUMED, null)?.split('|') ?: return null
        prefs.edit().remove(BackupPrefs.KEY_RESUMED).apply()
        return runCatching {
            RestoreOutcome(parts[0].toInt(), parts[1].toInt(), parts[2].toBoolean(), parts[3].toBoolean())
        }.getOrNull()
    }

    private val freshRollback = File(filesDir, RestoreSafety.FRESH_ROLLBACK_DIR)

    private companion object {
        const val HEADER_LINES = 4
        const val STALE_STAGING_AGE_MS = 24 * 60 * 60 * 1000L
    }
}
