package com.carlog.data.backup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

/**
 * Что с вложениями после восстановления. База к этому моменту уже на месте, поэтому потеря
 * фото — не отказ, но и не молчаливый успех: о ней надо сказать.
 *
 * @property photosRestored сколько фото легло в хранилище
 * @property missing сколько фото и PDF восстановить не удалось
 * @property archiveDamaged архив оборван или испорчен: сколько в нём не хватает, неизвестно
 * @property isRollback это итог отмены восстановления, доведённой при запуске
 */
data class RestoreOutcome(
    val photosRestored: Int = 0,
    val missing: Int = 0,
    val archiveDamaged: Boolean = false,
    val isRollback: Boolean = false
)

private const val PHOTOS_FOLDER = "photos"
private const val DOCUMENTS_FOLDER = "documents"

/**
 * Файл хранилища для пути из архива или описи (`photos/IMG_1.jpg`); null — путь не наш или
 * выводит за пределы папок вложений (zip-slip: и архив, и опись приходят извне).
 */
private fun mediaFile(root: File, entry: String): File? =
    listOf(PHOTOS_FOLDER, DOCUMENTS_FOLDER).firstOrNull { entry.startsWith("$it/") }?.let { folder ->
        val dir = File(root, folder)
        File(root, entry).takeIf { it.canonicalPath.startsWith(dir.canonicalPath + File.separator) }
    }

/** Хвост недописанного файла: под своим именем вложение появляется только целиком */
const val PART_SUFFIX = ".part"

private fun partOf(target: File) = File(target.path + PART_SUFFIX)

internal fun moveInto(source: File, target: File) {
    target.parentFile?.mkdirs()
    if (source.renameTo(target)) return
    // renameTo не работает между разделами — копируем
    source.copyTo(target, overwrite = true)
    source.delete()
}

/** Фото и PDF, лежащие в самом архиве: ручной экспорт и облачные копии до 1.2.3 */
object ArchiveMedia {

    /**
     * Читается ли архив целиком — проверяется до подмены базы, пока отказаться ещё можно.
     *
     * Оглавление в конце есть только у необорванного файла, а испорченное содержимое находит
     * лишь чтение каждой записи: контрольную сумму сверяет поток, не [ZipFile].
     */
    fun isIntact(archive: File): Boolean = runCatching {
        val listed = ZipFile(archive).use { it.size() }
        var readable = 0
        ZipInputStream(FileInputStream(archive).buffered()).use { zip ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (zip.nextEntry != null) {
                while (zip.read(buffer) >= 0) Unit
                readable++
            }
        }
        readable == listed
    }.getOrDefault(false)

    /** Опись вложений снимка с Диска; null — архив другого формата, вложения лежат в нём самом */
    fun readManifest(archive: File): BackupManifest? {
        ZipInputStream(FileInputStream(archive)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: return null
                if (entry.name == BackupManifest.FILE_NAME) {
                    return BackupManifest.parse(zip.readBytes().toString(Charsets.UTF_8))
                }
            }
        }
    }

    /** Вложения из описи, которых нет ни в архиве, ни в хранилище: восстановить их неоткуда */
    fun absentMedia(archive: File, entries: List<String>, filesDir: File): List<String> {
        if (entries.isEmpty()) return emptyList()
        val inArchive = runCatching {
            ZipFile(archive).use { zip -> zip.entries().asSequence().map { it.name }.toSet() }
        }.getOrDefault(emptySet())
        return entries.filter { it !in inArchive && MediaStaging.isAbsent(filesDir, it) }
    }

    /** Ошибка чтения самого архива — в отличие от нехватки места при записи из него */
    fun isDamage(error: Throwable): Boolean = error is ZipException || error is EOFException

    fun extract(archive: File, filesDir: File): RestoreOutcome {
        var photos = 0
        var missing = 0
        // Поток читает оборванный архив без ошибки, если обрыв пришёлся между записями;
        // оглавление в конце файла есть только у целого
        var damaged = runCatching { ZipFile(archive).close() }.isFailure

        ZipInputStream(FileInputStream(archive)).use { zip ->
            while (true) {
                val entry = try {
                    zip.nextEntry
                } catch (_: Exception) {
                    damaged = true
                    null
                } ?: break
                val target = if (entry.isDirectory) null else mediaFile(filesDir, entry.name)
                if (target == null) continue

                val part = partOf(target)
                try {
                    if (copyEntry(zip, part)) {
                        moveInto(part, target)
                        if (entry.name.startsWith("$PHOTOS_FOLDER/")) photos++
                    } else {
                        damaged = true
                        missing++
                        break
                    }
                } catch (_: IOException) {
                    // Не записался этот файл (кончилось место) — остальные ещё могут поместиться
                    missing++
                } finally {
                    part.delete()
                }
            }
        }
        return RestoreOutcome(photos, missing, damaged)
    }

    /** @return false — запись в архиве испорчена; ошибка записи на диск — исключением */
    private fun copyEntry(zip: ZipInputStream, target: File): Boolean {
        target.parentFile?.mkdirs()
        target.outputStream().use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = try {
                    zip.read(buffer)
                } catch (_: Exception) {
                    return false
                }
                if (read < 0) return true
                output.write(buffer, 0, read)
            }
        }
    }
}

/**
 * Вложения облачной копии: сначала всё скачивается в [stagingDir], и только после подмены
 * базы переезжает в хранилище.
 *
 * Имена вложений уникальны и не переиспользуются, поэтому то, что уже есть в хранилище или
 * скачано прошлой оборванной попыткой, заново не качается.
 *
 * @param download скачать файл с Диска по имени
 */
class MediaStaging(
    private val filesDir: File,
    private val stagingDir: File,
    private val download: suspend (baseName: String, target: File) -> Unit
) {
    /** @return сколько вложений из описи на Диске не нашлось */
    suspend fun fetch(entries: List<String>): Int {
        var missing = 0
        entries.forEach { entry ->
            coroutineContext.ensureActive()
            val stored = mediaFile(filesDir, entry) ?: return@forEach
            val staged = mediaFile(stagingDir, entry) ?: return@forEach
            if (stored.length() > 0 || staged.length() > 0) return@forEach

            staged.parentFile?.mkdirs()
            val part = partOf(staged)
            try {
                download(entry.substringAfterLast('/'), part)
                moveInto(part, staged)
            } catch (e: Exception) {
                part.delete()
                // Файла на Диске нет — восстанавливаем остальное, запись останется без фото
                if (e.yandexHttpCode != 404) throw e
                missing++
            }
        }
        return missing
    }

    companion object {
        /** Вложения из описи нет в хранилище (чужие пути не считаются — их и не ставили) */
        fun isAbsent(filesDir: File, entry: String): Boolean = mediaFile(filesDir, entry)?.exists() == false

        /** Опись подготовленной папки: пути вида `photos/IMG_1.jpg` */
        fun entriesIn(stagingDir: File): List<String> =
            stagingDir.walk().filter { it.isFile }
                .map { it.relativeTo(stagingDir).invariantSeparatorsPath }.sorted().toList()
    }

    /** @return сколько скачанных вложений не удалось положить в хранилище */
    fun install(entries: List<String>): Int = entries.count { entry ->
        val staged = mediaFile(stagingDir, entry)?.takeIf { it.exists() } ?: return@count false
        val target = mediaFile(filesDir, entry) ?: return@count false
        runCatching {
            // Между разделами файл копируется — под своим именем он появляется уже целым
            val part = partOf(target)
            try {
                moveInto(staged, part)
                if (!part.renameTo(target)) throw IOException("rename failed")
            } finally {
                part.delete()
            }
        }.isFailure
    }
}

/**
 * Повторяет [block] при временных сбоях сети: одно оборвавшееся фото не должно отменять
 * восстановление целиком. Постоянные ошибки (404, протухший токен) поднимаются сразу.
 */
suspend fun <T> retryTransient(
    pausesMs: List<Long> = listOf(2_000, 5_000, 10_000),
    block: suspend () -> T
): T {
    pausesMs.forEach { pause ->
        try {
            return block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!BackupErrorClassifier.classify(e).isTransient) throw e
        }
        delay(pause)
    }
    return block()
}
