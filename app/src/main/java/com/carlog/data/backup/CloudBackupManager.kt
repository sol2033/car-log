package com.carlog.data.backup

import android.content.Context
import android.provider.Settings
import com.carlog.data.local.CarLogDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/** Этап работы — по нему воркер обновляет уведомление, чтобы прогресс не выглядел зависшим. */
sealed class BackupProgress {
    object Preparing : BackupProgress()
    data class UploadingMedia(val done: Int, val total: Int) : BackupProgress()
    object UploadingSnapshot : BackupProgress()
    object Finishing : BackupProgress()
}

/**
 * Менеджер резервного копирования через Яндекс.Диск API.
 *
 * Раскладка на Диске (формат v2, с версии 1.2.3):
 * ```
 * disk:/CarLog/CarLog_Backup_<ts>.zip     снимок: БД + опись медиа
 * disk:/CarLog/CarLog_Manifest_<ts>.txt   та же опись рядом — для чистки осиротевших медиа
 * disk:/CarLog/media/IMG_<uuid>.jpg       фото и PDF, общие для всех снимков
 * ```
 * До 1.2.3 каждая копия была одним архивом со всеми фотографиями внутри и заливалась
 * заново при каждом изменении данных. Восстановление такие архивы по-прежнему понимает.
 */
@Singleton
class CloudBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val yandexAuthManager: YandexAuthManager,
    private val database: CarLogDatabase,
    private val restoreSafety: RestoreSafety,
    private val pendingRestore: PendingRestore
) {
    companion object {
        private const val DATABASE_NAME = "car_log_database"
        private const val DATABASE_FILE_IN_ZIP = "car_log_database.db"
        private const val PHOTOS_FOLDER = "photos"
        private const val DOCUMENTS_FOLDER = "documents"
        private const val MAX_BACKUPS = 3

        /** Через сколько временный архив в кэше считается брошенным и подлежит уборке */
        private const val STALE_TEMP_AGE_MS = 60 * 60 * 1000L

        /** Фото, скачанные оборванным восстановлением: сутки ждём повторной попытки */
        private const val STAGING_DIR = "restore_staging"

        /**
         * Фото моложе этого уборка на Диске не трогает: их может заливать другой телефон,
         * чья копия с описью появится только в конце заливки
         */
        private const val MIN_ORPHAN_AGE_MS = 48 * 60 * 60 * 1000L
    }

    private val dateFormat = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.getDefault())

    /**
     * Ручной и автоматический бэкап могут прийтись на один момент. Параллельно они
     * заливали бы по своей копии одного и того же в один канал и мешали бы друг другу
     * до таймаута — поэтому пропускаем их по очереди.
     */
    private val backupMutex = BackupLock.mutex

    /** Подменяется в тестах: настоящий клиент ходит в сеть */
    internal var apiFactory: (token: String) -> YandexDiskApi = { YandexDiskApi(it) }

    private fun getApi(): YandexDiskApi =
        apiFactory(yandexAuthManager.getToken() ?: throw YandexNotConnectedException())

    /**
     * Создаёт резервную копию и загружает её на Яндекс.Диск.
     *
     * Порядок важен: сначала медиа и опись, снимок — последним. Тогда любой снимок, доехавший
     * до Диска, гарантированно опирается на уже лежащие там файлы.
     *
     * @param stillNeeded нужна ли копия — спрашивается, когда подошла её очередь: пока она ждала
     * замок, всё могла сохранить другая
     * @return null внутри успеха — копия не понадобилась
     */
    suspend fun createBackup(
        stillNeeded: () -> Boolean = { true },
        onProgress: (BackupProgress) -> Unit = {}
    ): Result<BackupInfo?> = withContext(Dispatchers.IO) {
        backupMutex.withLock {
            if (!stillNeeded()) return@withLock Result.success(null)
            var tempZipFile: File? = null
            try {
                onProgress(BackupProgress.Preparing)
                val api = getApi()
                val timestamp = dateFormat.format(Date())
                val stamp = BackupRotation.stamp(timestamp, installTag())
                val backupFileName = "${YandexDiskApi.BACKUP_PREFIX}$stamp.zip"
                val manifestFileName = "${YandexDiskApi.MANIFEST_PREFIX}$stamp.txt"
                val ownsUntagged = ownsUntaggedBackups()

                // Подбираем архивы, брошенные прошлыми неудачными попытками
                cleanStaleTempFiles()

                api.ensureFolderExists()

                // 1. Медиа: заливаем только то, чего на Диске ещё нет
                val localMedia = collectLocalMedia()
                val media = uploadMissingMedia(api, localMedia, onProgress)
                var uploadedCount = media.uploaded

                // 2. Снимок: БД и опись — это сотни килобайт вместо десятков мегабайт
                onProgress(BackupProgress.UploadingSnapshot)
                tempZipFile = File(context.cacheDir, backupFileName)
                // Сбрасываем WAL в основной файл БД прямо перед снятием копии: Room работает
                // в режиме WAL, и без checkpoint последние транзакции лежат в -wal и в архив
                // не попадают. Раньше checkpoint стоял до заливки медиа, которая идёт минутами,
                // и всё, что внесли за это время, в копию не попадало, хотя копия считалась
                // свежее этих правок. Время снимка берём до checkpoint: правка, пришедшая
                // между ними, считается несохранённой — догоняющий бэкап её не пропустит
                val snapshotTakenAt = System.currentTimeMillis()
                checkpointDatabase()
                var referencesKnown = true
                val manifest = createSnapshotArchive(tempZipFile) { snapshot ->
                    // База уже скопирована. Файл записи появляется раньше самой записи, поэтому
                    // повторный обход находит всё, на что снимок ссылается: фото, добавленное
                    // за минуты заливки, раньше в копию не попадало, хотя запись с ним была
                    val added = BackupMediaDiff.addedSince(localMedia, collectLocalMedia())
                    val late = uploadMissingMedia(api, added, onProgress)
                    uploadedCount += late.uploaded
                    // Только то, что действительно лежит на Диске: запись, удалённая посреди
                    // заливки, оставляла в описи файл, которого нигде нет, и восстановление
                    // такой копии сообщало о потерянных фото
                    val onDisk = media.onDisk + late.onDisk
                    // Запись есть, а её файла на телефоне нет (восстановились без части фото).
                    // Если он лежит на Диске, опись обязана его назвать: иначе уборка удалит
                    // последний экземпляр
                    val references = runCatching { MediaReferences.read(snapshot) }.getOrNull()
                    if (references == null) referencesKnown = false
                    val lost = references.orEmpty() - collectLocalMedia().keys - onDisk
                    val onlyOnDisk = if (lost.isEmpty()) emptySet() else {
                        val remoteNames = api.listMediaNames()
                        lost.filter { it.substringAfterLast('/') in remoteNames }.toSet()
                    }
                    BackupManifest((onDisk + onlyOnDisk).sorted())
                }
                val backupSize = tempZipFile.length()

                // 3. Опись рядом со снимком — чтобы чистить медиа, не скачивая архивы. Раньше
                // снимка: когда не доезжала она, повтор заливал второй такой же снимок, и пара
                // сбоев вытесняла с Диска прежние копии
                val manifestPath = "${YandexDiskApi.BACKUP_FOLDER_PATH}/$manifestFileName"
                api.uploadText(manifestPath, manifest.serialize())
                try {
                    api.uploadFile(
                        "${YandexDiskApi.BACKUP_FOLDER_PATH}/$backupFileName",
                        tempZipFile,
                        "application/zip"
                    )
                } catch (e: Exception) {
                    // Опись без снимка никому не нужна
                    if (e !is CancellationException) runCatching { api.deleteFile(manifestPath) }
                    throw e
                }

                onProgress(BackupProgress.Finishing)
                val prefs = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)
                if (referencesKnown && prefs.getBoolean(BackupPrefs.KEY_AUTO_DELETE, true)) {
                    cleanOldBackups(api, backupFileName, manifest, ownsUntagged)
                }

                // Момент снимка, а не конца заливки: правка, внесённая пока шла заливка,
                // в копию не попала, и догоняющий бэкап должен считать её несохранённой.
                // Пишется под замком: следующая в очереди копия сразу увидит, что сохранять нечего.
                // Диск могли отключить посреди заливки — тогда дата была бы уже не о нём
                coroutineContext.ensureActive()
                prefs.edit().putLong(
                    BackupPrefs.KEY_LAST_BACKUP,
                    BackupCatchUpPolicy.savedUpTo(snapshotTakenAt, System.currentTimeMillis())
                ).apply()

                Result.success(
                    BackupInfo(
                        fileName = backupFileName,
                        remotePath = "${YandexDiskApi.BACKUP_FOLDER_PATH}/$backupFileName",
                        timestamp = System.currentTimeMillis(),
                        size = backupSize,
                        uploadedMediaCount = uploadedCount,
                        snapshotTakenAt = snapshotTakenAt
                    )
                )
            } catch (e: CancellationException) {
                // Воркер сняли — отмену нельзя превращать в обычную ошибку,
                // иначе корутинная машинерия останется в некорректном состоянии
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                // Раньше временный архив удалялся только после успешной загрузки: каждая
                // неудача оставляла в кэше полноразмерную копию базы со всеми фото
                tempZipFile?.delete()
            }
        }
    }

    /**
     * Восстанавливает данные из резервной копии на Яндекс.Диске.
     *
     * Сначала полностью выкачиваем всё нужное во временную папку и только потом закрываем
     * базу и подменяем файлы. Если сеть отвалится на середине, приложение останется
     * с рабочей базой и прежними данными.
     *
     * Идёт под тем же замком, что и заливка: фоновая копия иначе могла посреди скачивания
     * удалить на Диске как раз эту копию и её фото.
     *
     * @param remotePath путь на Яндекс.Диске, например "disk:/CarLog/CarLog_Backup_xxx.zip"
     * @param allowDamaged пользователь согласился восстановить то, что уцелело в повреждённом архиве
     */
    suspend fun restoreBackup(
        remotePath: String,
        allowDamaged: Boolean = false
    ): Result<RestoreOutcome> = withContext(Dispatchers.IO) {
        BackupLock.forRestore { restoreLocked(remotePath, allowDamaged) }
    }

    private suspend fun restoreLocked(remotePath: String, allowDamaged: Boolean): Result<RestoreOutcome> {
        val tempZipFile = File(context.cacheDir, "restore_temp.zip")
        // Не в кэше: его система чистит сама, и фото пропали бы между скачиванием и подменой базы
        val stagingDir = pendingRestore.cloudStaging
        val candidate = File(context.cacheDir, "restore_candidate.db")
        return try {
            val api = getApi()
            retryTransient { api.downloadFile(remotePath, tempZipFile) }

            // База из копии проверяется до всего остального: копия из более новой версии
            // приложения раньше вставала на место и роняла каждый следующий запуск
            val found = try {
                extractDatabaseEntry(tempZipFile, candidate)
            } catch (e: Exception) {
                throw if (ArchiveMedia.isDamage(e)) RestoreRejectedException(RestoreRejection.CORRUPT) else e
            }
            if (!found) {
                throw RestoreRejectedException(RestoreRejection.NOT_A_DATABASE)
            }
            restoreSafety.verify(candidate)
            val intact = ArchiveMedia.isIntact(tempZipFile)
            if (!intact && !allowDamaged) throw RestoreRejectedException(RestoreRejection.ARCHIVE_DAMAGED)

            // Опись есть только у формата v2; её отсутствие означает старый цельный архив
            val manifest = if (intact) ArchiveMedia.readManifest(tempZipFile)
            else runCatching { ArchiveMedia.readManifest(tempZipFile) }.getOrNull() ?: manifestBeside(api, remotePath)

            restoreSafety.returnMediaFor(candidate, manifest?.mediaEntries.orEmpty())
            val staging = MediaStaging(context.filesDir, stagingDir) { baseName, target ->
                retryTransient { api.downloadFile("${YandexDiskApi.MEDIA_FOLDER_PATH}/$baseName", target) }
            }
            // Не найденное на Диске в хранилище так и не появится — его сосчитает finish()
            manifest?.let { staging.fetch(it.mediaEntries) }
            // Старый цельный архив: фото лежат в нём самом
            val archiveStaging = pendingRestore.importStaging
            archiveStaging.deleteRecursively()
            val prepared = if (manifest != null) RestoreOutcome() else {
                runCatching { ArchiveMedia.extract(tempZipFile, archiveStaging) }
                    .getOrDefault(RestoreOutcome(archiveDamaged = true))
            }

            // Копия могла быть сделана в другом профиле Android — там у хранилища другой путь
            restoreSafety.rebaseMediaPaths(candidate)

            // Сетевая часть позади — дальше только локальные файлы. Установку вложений
            // после подмены базы доведёт до конца следующий запуск, если процесс убьют
            restoreSafety.replaceDatabase(candidate) {
                if (manifest != null) pendingRestore.begin(stagingDir, manifest.mediaEntries, prepared)
                else pendingRestore.begin(archiveStaging, MediaStaging.entriesIn(archiveStaging), prepared)
            }
            Result.success(pendingRestore.finish())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            pendingRestore.cancel()
            Result.failure(e)
        } finally {
            // Скачанные фото после сбоя остаются: следующая попытка продолжит с них.
            // Брошенные уберёт cleanStaleTempFiles
            tempZipFile.delete()
            candidate.delete()
        }
    }

    /**
     * Возвращает список доступных резервных копий на Яндекс.Диске.
     */
    suspend fun getAvailableBackups(): Result<List<BackupInfo>> = withContext(Dispatchers.IO) {
        try {
            val api = getApi()
            val backups = api.listBackups().map { file ->
                BackupInfo(
                    fileName = file.name,
                    remotePath = file.path,
                    timestamp = file.timestamp,
                    size = file.size
                )
            }
            Result.success(backups)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // === Медиа ===

    /**
     * Локальные фото и PDF: относительный путь внутри архива -> файл.
     * Имена уникальны (`IMG_<uuid>`, `DOC_<uuid>`) и не переиспользуются, поэтому
     * на Диске все они лежат одной плоской папкой.
     */
    private fun collectLocalMedia(): Map<String, File> {
        val media = linkedMapOf<String, File>()
        listOf(PHOTOS_FOLDER, DOCUMENTS_FOLDER).forEach { folder ->
            val dir = File(context.filesDir, folder)
            if (dir.exists() && dir.isDirectory) {
                dir.listFiles()?.filter { it.isFile && !it.name.endsWith(PART_SUFFIX) }?.forEach { file ->
                    media["$folder/${file.name}"] = file
                }
            }
        }
        return media
    }

    /** @property onDisk какие из локальных файлов лежат на Диске: и залитые сейчас, и прежние */
    private class MediaUpload(val onDisk: Set<String>, val uploaded: Int)

    private suspend fun uploadMissingMedia(
        api: YandexDiskApi,
        localMedia: Map<String, File>,
        onProgress: (BackupProgress) -> Unit
    ): MediaUpload {
        if (localMedia.isEmpty()) return MediaUpload(emptySet(), 0)

        val remoteNames = api.listMediaNames()
        val byBaseName = localMedia.mapKeys { (path, _) -> path.substringAfterLast('/') }
        val toUpload = BackupMediaDiff.toUpload(byBaseName.keys, remoteNames)
        if (toUpload.isEmpty()) return MediaUpload(localMedia.keys, 0)

        api.ensureFolderExists(YandexDiskApi.MEDIA_FOLDER_PATH)

        val gone = mutableSetOf<String>()
        toUpload.forEachIndexed { index, baseName ->
            coroutineContext.ensureActive()
            onProgress(BackupProgress.UploadingMedia(index, toUpload.size))
            val file = byBaseName[baseName] ?: return@forEachIndexed
            // Файл мог быть удалён из приложения, пока шла заливка
            if (!file.exists()) {
                gone += baseName
                return@forEachIndexed
            }
            try {
                api.uploadFile(
                    "${YandexDiskApi.MEDIA_FOLDER_PATH}/$baseName",
                    file,
                    contentTypeFor(baseName)
                )
            } catch (e: BackupNetworkException) {
                // Удалили между проверкой и чтением — это не сбой связи
                if (file.exists()) throw e
                gone += baseName
            }
        }
        return MediaUpload(
            onDisk = localMedia.keys.filterNot { it.substringAfterLast('/') in gone }.toSet(),
            uploaded = toUpload.size - gone.size
        )
    }

    private fun contentTypeFor(name: String): String = when {
        name.endsWith(".pdf", ignoreCase = true) -> "application/pdf"
        else -> "image/jpeg"
    }

    // === Уборка ===

    /**
     * Метка в именах копий — своя у каждой установки. Копии прошлой установки ротация не трогает:
     * новая база могла быть заведена с нуля, и вытеснять ими прежние данные нельзя.
     */
    private fun installTag(): String {
        val prefs = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)
        val stored = prefs.getString(BackupPrefs.KEY_INSTALL_TAG, null)
        val record = BackupRotation.installRecord(
            stored = stored,
            phoneTag = phoneTag(),
            madeCopiesBefore = prefs.getLong(BackupPrefs.KEY_LAST_BACKUP, 0L) > 0 ||
                prefs.contains(BackupPrefs.KEY_OWNS_UNTAGGED),
            random = { UUID.randomUUID().toString().take(8) }
        )
        if (record != stored) prefs.edit().putString(BackupPrefs.KEY_INSTALL_TAG, record).commit()
        return BackupRotation.tagFrom(record)
    }

    /** Метка телефона; на Диск уходил только хеш */
    private fun phoneTag(): String {
        val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
        return MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
            .take(4).joinToString("") { "%02x".format(it) }
    }

    /**
     * Чьи копии без метки (до 1.5.1). Решается один раз, до первой копии новой версии: если
     * приложение уже делало копии на этом телефоне — они его.
     */
    private fun ownsUntaggedBackups(): Boolean {
        val prefs = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)
        if (!prefs.contains(BackupPrefs.KEY_OWNS_UNTAGGED)) {
            prefs.edit()
                .putString(
                    BackupPrefs.KEY_OWNS_UNTAGGED,
                    if (prefs.getLong(BackupPrefs.KEY_LAST_BACKUP, 0L) > 0) phoneTag() else ""
                )
                .apply()
        }
        return prefs.getString(BackupPrefs.KEY_OWNS_UNTAGGED, "") == phoneTag()
    }

    /**
     * Оставляет [MAX_BACKUPS] последних снимков **этой установки** ([BackupRotation]) и удаляет
     * медиа, на которые уже не ссылается ни одна копия, включая копии других устройств.
     *
     * Чистка медиа устроена «безопасно по умолчанию»: если хоть одну опись не удалось
     * прочитать (или среди оставленных копий есть старая, без описи), не удаляем ничего.
     * Лишний файл на Диске стоит копейки, недостающий — это фотография, потерянная
     * при восстановлении.
     */
    private fun cleanOldBackups(
        api: YandexDiskApi,
        currentBackupName: String,
        currentManifest: BackupManifest,
        ownsUntagged: Boolean
    ) {
        try {
            val backups = api.listBackups()
            val outdated = BackupRotation
                .toDelete(backups.map { it.name }, installTag(), ownsUntagged, MAX_BACKUPS).toSet()
            val (old, kept) = backups.partition { it.name in outdated }

            old.forEach { backup ->
                api.deleteFile(backup.path)
                runCatching { api.deleteFile(manifestPathFor(backup.name)) }
            }

            // Опись только что уехавшего снимка уже есть на руках — не тянем её обратно
            val otherManifests = kept.filter { it.name != currentBackupName }.map { backup ->
                val text = runCatching { api.downloadText(manifestPathFor(backup.name)) }.getOrNull() ?: return
                BackupManifest.parse(text) ?: return
            }

            val media = api.listMedia()
            val orphans = BackupMediaDiff.orphans(
                remote = media,
                referencedByKeptBackups = BackupMediaDiff.referenced(currentManifest, otherManifests),
                // Часы Диска, а не телефона: по спешащим часам свежие фото выглядели бы старыми
                now = (backups.map { it.timestamp } + media.map { it.modifiedAt }).maxOrNull() ?: return,
                minAgeMs = MIN_ORPHAN_AGE_MS
            )
            orphans.forEach { name ->
                runCatching { api.deleteFile("${YandexDiskApi.MEDIA_FOLDER_PATH}/$name") }
            }
        } catch (e: Exception) {
            // Уборка — не повод считать удавшийся бэкап неудавшимся
        }
    }

    /**
     * Опись, лежащая на Диске рядом со снимком: в повреждённом архиве своя не прочиталась, а сами
     * фото целы — они хранятся отдельно. null — её нет (старый цельный архив) или не скачалась
     */
    private suspend fun manifestBeside(api: YandexDiskApi, remotePath: String): BackupManifest? = try {
        BackupManifest.parse(retryTransient { api.downloadText(manifestPathFor(remotePath.substringAfterLast('/'))) })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** `CarLog_Backup_<ts>.zip` -> `disk:/CarLog/CarLog_Manifest_<ts>.txt` */
    private fun manifestPathFor(backupFileName: String): String {
        val stamp = backupFileName
            .removePrefix(YandexDiskApi.BACKUP_PREFIX)
            .removeSuffix(".zip")
        return "${YandexDiskApi.BACKUP_FOLDER_PATH}/${YandexDiskApi.MANIFEST_PREFIX}$stamp.txt"
    }

    /** Архивы, брошенные упавшими попытками: раньше они копились в кэше без ограничений. */
    private fun cleanStaleTempFiles() {
        val now = System.currentTimeMillis()
        context.cacheDir.listFiles()?.forEach { file ->
            val isBackupTemp = file.isFile && file.name.startsWith(YandexDiskApi.BACKUP_PREFIX)
            if (isBackupTemp && now - file.lastModified() > STALE_TEMP_AGE_MS) {
                file.delete()
            }
        }
        // Фото и PDF, недописанные из-за гибели процесса: записи на них не ссылаются
        listOf(PHOTOS_FOLDER, DOCUMENTS_FOLDER).forEach { folder ->
            File(context.filesDir, folder).listFiles()
                ?.filter { it.name.endsWith(PART_SUFFIX) && now - it.lastModified() > STALE_TEMP_AGE_MS }
                ?.forEach { it.delete() }
        }
        // Прежние сборки складывали скачанные фото в кэш
        File(context.cacheDir, STAGING_DIR).deleteRecursively()
        pendingRestore.dropStaleCloudStaging(now)
    }

    /**
     * PRAGMA wal_checkpoint(TRUNCATE) переносит содержимое -wal в основной файл БД.
     * Без этого архив, снятый с «живой» базы, не содержал бы последних изменений.
     * Ошибка checkpoint не должна срывать бэкап — в худшем случае копия будет без
     * самых свежих данных, как и раньше.
     */
    private fun checkpointDatabase() {
        try {
            database.query("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        } catch (_: Exception) {
        }
    }

    // === Архив ===

    /**
     * Снимок формата v2: база и опись медиа. Сами медиафайлы лежат на Диске отдельно.
     * @param buildManifest вызывается, когда копия базы уже лежит в архиве; получает такую же
     * копию файлом — читать ссылки на вложения из неё, а не из рабочей базы
     */
    private suspend fun createSnapshotArchive(
        zipFile: File,
        buildManifest: suspend (snapshot: File) -> BackupManifest
    ): BackupManifest {
        // Имя начинается как у архива: брошенный файл подберёт cleanStaleTempFiles
        val snapshot = File(zipFile.path + ".db")
        try {
            return ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                val dbFile = context.getDatabasePath(DATABASE_NAME)
                if (dbFile.exists()) {
                    dbFile.copyTo(snapshot, overwrite = true)
                    addFileToZip(zos, snapshot, DATABASE_FILE_IN_ZIP)
                }
                val manifest = buildManifest(snapshot)
                zos.putNextEntry(ZipEntry(BackupManifest.FILE_NAME))
                zos.write(manifest.serialize().toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                manifest
            }
        } finally {
            listOf("", "-wal", "-shm", "-journal").forEach { File(snapshot.path + it).delete() }
        }
    }

    private fun addFileToZip(zos: ZipOutputStream, file: File, entryName: String) {
        FileInputStream(file).use { fis ->
            zos.putNextEntry(ZipEntry(entryName))
            fis.copyTo(zos)
            zos.closeEntry()
        }
    }

    /** `null` — архив старого формата: медиа лежат внутри него самого. */
    private fun extractDatabaseEntry(zipFile: File, target: File): Boolean {
        ZipInputStream(FileInputStream(zipFile)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == DATABASE_FILE_IN_ZIP) {
                    FileOutputStream(target).use { fos -> zis.copyTo(fos) }
                    return true
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return false
    }

}

data class BackupInfo(
    val fileName: String,
    val remotePath: String,   // Путь на Яндекс.Диске: disk:/CarLog/CarLog_Backup_xxx.zip
    val timestamp: Long,
    val size: Long,
    /** Сколько медиафайлов реально уехало в этот раз — для журнала бэкапов */
    val uploadedMediaCount: Int = 0,
    /**
     * Состояние базы на какой момент попало в копию (0 — неизвестно). Правки позже этого
     * момента в копии нет, даже если заливка закончилась после них
     */
    val snapshotTakenAt: Long = 0L
)
