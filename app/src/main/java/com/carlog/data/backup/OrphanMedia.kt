package com.carlog.data.backup

import android.content.Context
import com.carlog.data.diagnostics.DiagnosticArea
import com.carlog.data.diagnostics.DiagnosticLog
import com.carlog.data.local.CarLogDatabase
import com.carlog.util.FileHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Фото и PDF, на которые не ссылается ни одна запись.
 *
 * Файл копируется в хранилище сразу при выборе, а несохранённый удаляет сама форма, закрываясь.
 * Процесс, убитый с открытой формой, удалить его не успевал: файл оставался навсегда и уезжал
 * в каждую копию.
 */
@Singleton
class OrphanMedia @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: CarLogDatabase
) {
    /** Вызывать, только когда нет восстановленных форм: их черновики базе неизвестны */
    suspend fun clean(now: Long = System.currentTimeMillis()) = withContext(Dispatchers.IO) {
        // Копия или восстановление двигают те же файлы — уберём при следующем запуске
        if (!BackupLock.mutex.tryLock()) return@withContext
        try {
            val files = FOLDERS.flatMap { folder ->
                File(context.filesDir, folder).listFiles().orEmpty()
                    .filter { it.isFile && !it.name.endsWith(PART_SUFFIX) }
                    .map { "$folder/${it.name}" to it }
            }.toMap()
            val old = files.filterValues { now - it.lastModified() > MIN_AGE_MS }
            if (old.isEmpty()) return@withContext

            val referenced = MediaReferences.read { sql -> database.query(sql, null) }
            // Ни одной ссылки при полном хранилище — скорее беда с базой, чем брошенные формы
            if (referenced.isEmpty()) return@withContext
            // deleteFile, а не delete: файл может быть нужен точке отката
            (old - referenced).values.forEach { FileHelper.deleteFile(it.path) }
        } catch (e: Exception) {
            DiagnosticLog.recordError(DiagnosticArea.PHOTO, "orphan_media_failed", e)
        } finally {
            BackupLock.mutex.unlock()
        }
    }

    private companion object {
        val FOLDERS = listOf("photos", "documents")

        /** С запасом: форма могла простоять открытой и сутки */
        val MIN_AGE_MS: Long = TimeUnit.HOURS.toMillis(48)
    }
}
