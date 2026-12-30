package com.carlog.util

import android.content.Context
import com.carlog.data.backup.ArchiveMedia
import com.carlog.data.backup.BackupLock
import com.carlog.data.backup.MediaStaging
import com.carlog.data.backup.PART_SUFFIX
import com.carlog.data.backup.PendingRestore
import com.carlog.data.backup.RestoreOutcome
import com.carlog.data.backup.RestoreRejectedException
import com.carlog.data.backup.RestoreRejection
import com.carlog.data.backup.RestoreSafety
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Ручной экспорт и импорт (архив ZIP в выбранный пользователем файл).
 *
 * Импорт с 1.5.0 сначала проверяет базу из файла ([RestoreSafety.verify]) и откладывает
 * текущую как точку отката — и только потом подменяет рабочую. Раньше любой выбранный файл
 * копировался поверх базы без проверки.
 */
class DatabaseBackup(
    private val context: Context,
    private val restoreSafety: RestoreSafety,
    private val pendingRestore: PendingRestore
) {

    companion object {
        private const val DATABASE_NAME = "car_log_database"
        private const val DATABASE_FILE_IN_ZIP = "car_log_database.db"
        private const val PHOTOS_FOLDER = "photos"
        private const val DOCUMENTS_FOLDER = "documents"
    }

    /**
     * Экспорт всех данных в ZIP архив с базой данных и фотографиями.
     *
     * База не закрывается: свежие транзакции переносятся в основной файл checkpoint'ом.
     * Прежний `database.close()` оставлял приложение с «оглохшими» экранами до перезапуска.
     */
    suspend fun exportToJson(outputStream: OutputStream): Result<Unit> = withContext(Dispatchers.IO) {
        // Восстановление кончается перезапуском процесса и обрывало бы архив на полпути
        BackupLock.exporting { writeArchive(outputStream) }
    }

    private fun writeArchive(outputStream: OutputStream): Result<Unit> {
        restoreSafety.checkpoint()

        return try {
            ZipOutputStream(outputStream).use { zos ->
                // 1. Добавляем базу данных
                val dbFile = context.getDatabasePath(DATABASE_NAME)
                if (dbFile.exists()) {
                    addFileToZip(zos, dbFile, DATABASE_FILE_IN_ZIP)
                } else {
                    return Result.failure(Exception("Database file not found"))
                }

                // 2. Добавляем все фотографии
                val photosDir = File(context.filesDir, PHOTOS_FOLDER)
                if (photosDir.exists() && photosDir.isDirectory) {
                    photosDir.listFiles()?.forEach { photoFile ->
                        if (photoFile.isFile && !photoFile.name.endsWith(PART_SUFFIX)) {
                            addFileToZip(zos, photoFile, "$PHOTOS_FOLDER/${photoFile.name}")
                        }
                    }
                }

                // 3. Добавляем PDF-документы ДТП
                val documentsDir = File(context.filesDir, DOCUMENTS_FOLDER)
                if (documentsDir.exists() && documentsDir.isDirectory) {
                    documentsDir.listFiles()?.forEach { documentFile ->
                        if (documentFile.isFile && !documentFile.name.endsWith(PART_SUFFIX)) {
                            addFileToZip(zos, documentFile, "$DOCUMENTS_FOLDER/${documentFile.name}")
                        }
                    }
                }
            }

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Добавить файл в ZIP архив
     */
    private fun addFileToZip(zos: ZipOutputStream, file: File, entryName: String) {
        FileInputStream(file).use { fis ->
            val entry = ZipEntry(entryName)
            zos.putNextEntry(entry)
            fis.copyTo(zos)
            zos.closeEntry()
        }
    }

    /**
     * Импорт данных из ZIP архива или старого .db файла (обратная совместимость).
     *
     * Архив проверяется целиком до подмены базы: повреждённый отклоняется с причиной
     * [RestoreRejection.ARCHIVE_DAMAGED], снимок с Диска без самих фото —
     * [RestoreRejection.MEDIA_NOT_IN_ARCHIVE].
     *
     * @param allowDamaged пользователь согласился восстановить то, что уцелело
     * @return что стало с вложениями; при отказе — [RestoreRejectedException]
     * с причиной, и рабочая база остаётся нетронутой
     */
    suspend fun importFromJson(
        inputStream: InputStream,
        allowDamaged: Boolean = false
    ): Result<RestoreOutcome> = withContext(Dispatchers.IO) {
        val tempFile = File(context.cacheDir, "import_temp_file")
        val candidate = File(context.cacheDir, "import_candidate.db")
        try {
            tempFile.outputStream().use { output -> inputStream.copyTo(output) }

            val isZipFile = try {
                ZipInputStream(FileInputStream(tempFile)).use { zis -> zis.nextEntry != null }
            } catch (e: Exception) {
                false
            }

            // Сначала база — во временный файл и на проверку. Рабочая база пока не тронута
            if (isZipFile) {
                val found = try {
                    extractDatabaseEntry(tempFile, candidate)
                } catch (e: Exception) {
                    // Испорчена сама база — восстанавливать нечего
                    throw if (ArchiveMedia.isDamage(e)) RestoreRejectedException(RestoreRejection.CORRUPT) else e
                }
                if (!found) {
                    throw RestoreRejectedException(RestoreRejection.NOT_A_DATABASE)
                }
            } else {
                // Старый формат: просто файл базы данных
                tempFile.copyTo(candidate, overwrite = true)
            }
            restoreSafety.verify(candidate)
            if (isZipFile && !allowDamaged && !ArchiveMedia.isIntact(tempFile)) {
                throw RestoreRejectedException(RestoreRejection.ARCHIVE_DAMAGED)
            }

            // Снимок, скачанный с сайта Диска: вложения в нём только перечислены. Без описи импорт
            // терял их и сообщал об успехе
            val listed = if (isZipFile) {
                runCatching { ArchiveMedia.readManifest(tempFile) }.getOrNull()?.mediaEntries.orEmpty()
            } else emptyList()
            restoreSafety.returnMediaFor(candidate, listed)
            val absent = ArchiveMedia.absentMedia(tempFile, listed, context.filesDir)
            if (absent.isNotEmpty() && !allowDamaged) {
                throw RestoreRejectedException(RestoreRejection.MEDIA_NOT_IN_ARCHIVE, missingMedia = absent.size)
            }

            BackupLock.forRestore { install(tempFile.takeIf { isZipFile }, candidate, listed) }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            tempFile.delete()
            candidate.delete()
        }
    }

    /**
     * Подмена базы и вложений — под замком копий ([BackupLock]).
     * @param archive архив с вложениями; null — старый формат, одна база
     * @param listed вложения из описи снимка: чего из них не окажется в хранилище, то потеряно
     */
    private fun install(archive: File?, candidate: File, listed: List<String>): Result<RestoreOutcome> =
        try {
            // Вложения распаковываются до подмены базы: раньше процесс, убитый посреди
            // распаковки, оставлял новую базу без части фото и без единого слова об этом.
            // Сбой на медиа — не отказ импорта, а потери в его итоге
            val staging = pendingRestore.importStaging
            staging.deleteRecursively()
            val prepared = if (archive != null) {
                runCatching { ArchiveMedia.extract(archive, staging) }
                    .getOrDefault(RestoreOutcome(archiveDamaged = true))
            } else RestoreOutcome()

            // Копия могла быть сделана в другом профиле Android — там у хранилища другой путь
            restoreSafety.rebaseMediaPaths(candidate)
            restoreSafety.replaceDatabase(candidate) {
                pendingRestore.begin(staging, (MediaStaging.entriesIn(staging) + listed).distinct(), prepared)
            }
            Result.success(pendingRestore.finish())
        } catch (e: Exception) {
            pendingRestore.cancel()
            Result.failure(e)
        }

    /**
     * Запись базы в архиве: точное имя, а для архивов чужой сборки — любой `.db` в корне.
     * Файл с расширением .db среди фото базой не считается.
     */
    private fun isDatabaseEntry(name: String): Boolean =
        name == DATABASE_FILE_IN_ZIP ||
            (name.endsWith(".db") && !name.contains('/'))

    private fun extractDatabaseEntry(zipFile: File, target: File): Boolean {
        ZipInputStream(FileInputStream(zipFile)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && isDatabaseEntry(entry.name)) {
                    FileOutputStream(target).use { fos -> zis.copyTo(fos) }
                    return true
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return false
    }


    /**
     * Генерирует имя файла для бэкапа
     */
    fun generateBackupFileName(): String {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.getDefault())
        val timestamp = dateFormat.format(Date())
        return "CarLog_backup_$timestamp.zip"
    }
}
