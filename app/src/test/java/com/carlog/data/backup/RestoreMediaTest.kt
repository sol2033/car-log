package com.carlog.data.backup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Вложения при восстановлении: потери не скрываются, оборванное продолжается (BUG-016, BUG-019) */
class RestoreMediaTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val files by lazy { tmp.newFolder("files") }
    private val staging by lazy { tmp.newFolder("staging") }
    private fun bytes(seed: Int) = ByteArray(40_000) { (it * 31 + seed * it / 7).toByte() }

    private fun archive(vararg entries: Pair<String, ByteArray>): File = tmp.newFile("a.zip").also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, data) -> zip.putNextEntry(ZipEntry(name)); zip.write(data); zip.closeEntry() }
        }
    }

    // Приложение `.tmp` не создаёт (его временные — `.part`), а на Windows рядом изредка появляется чужой
    private fun stored(root: File) = root.walk().filter { it.isFile && !it.name.endsWith(".tmp") }.map { it.name }.toSet()

    // region Архив

    @Test
    fun `целый архив восстанавливается без потерь`() {
        val zip = archive(
            "car_log_database.db" to bytes(0), "photos/IMG_1.jpg" to bytes(1), "documents/DOC_1.pdf" to bytes(2)
        )
        assertEquals(RestoreOutcome(photosRestored = 1), ArchiveMedia.extract(zip, files))
        assertArrayEquals(bytes(1), File(files, "photos/IMG_1.jpg").readBytes())
        assertEquals(setOf("IMG_1.jpg", "DOC_1.pdf"), stored(files))
    }

    @Test
    fun `на любом обрыве архив признаётся повреждённым, обрезков не остаётся`() {
        val whole = archive("photos/IMG_1.jpg" to bytes(1), "photos/IMG_2.jpg" to bytes(2)).readBytes()
        for (percent in listOf(20, 45, 60, 90, 99)) {
            files.deleteRecursively()
            val cut = tmp.newFile("cut$percent.zip").apply { writeBytes(whole.copyOf(whole.size * percent / 100)) }
            assertFalse("$percent%", ArchiveMedia.isIntact(cut))
            val outcome = ArchiveMedia.extract(cut, files)

            assertTrue("$percent%", outcome.archiveDamaged)
            assertEquals("$percent%: на диске только целые", outcome.photosRestored, stored(files).size)
            files.walk().filter { it.isFile }.forEach { assertEquals(40_000L, it.length()) }
        }
    }

    /** Оглавление на месте, испорчен байт внутри фото — видно только при чтении */
    @Test
    fun `проверка находит порчу внутри целого по длине архива`() {
        val zip = archive("car_log_database.db" to bytes(0), "photos/IMG_1.jpg" to bytes(1))
        assertTrue(ArchiveMedia.isIntact(zip))
        val broken = zip.readBytes().also { it[it.size * 3 / 4] = (it[it.size * 3 / 4] + 1).toByte() }
        assertFalse(ArchiveMedia.isIntact(tmp.newFile("broken.zip").apply { writeBytes(broken) }))
    }

    @Test
    fun `путь из архива не выводит за пределы папки вложений`() {
        val outcome = ArchiveMedia.extract(archive("photos/../../evil.jpg" to bytes(1), "other/x.jpg" to bytes(2)), files)
        assertEquals(RestoreOutcome(), outcome)
        assertFalse(File(tmp.root, "evil.jpg").exists())
    }

    /** Одно фото записать не вышло (здесь — на его месте папка): остальные восстанавливаются, потеря названа */
    @Test
    fun `сбой записи одного фото не отменяет остальные`() {
        File(files, "photos/IMG_1.jpg/занято").mkdirs()
        val outcome = ArchiveMedia.extract(archive("photos/IMG_1.jpg" to bytes(1), "photos/IMG_2.jpg" to bytes(2)), files)
        assertEquals(RestoreOutcome(photosRestored = 1, missing = 1), outcome)
    }

    // endregion

    // region Облачная копия

    private val entries = listOf("photos/IMG_1.jpg", "photos/IMG_2.jpg", "documents/DOC_1.pdf")

    @Test
    fun `имеющиеся и уже скачанные файлы заново не качаются`() = runTest {
        File(files, "photos").mkdirs()
        File(files, "photos/IMG_1.jpg").writeText("своё")
        val asked = mutableListOf<String>()
        var online = false
        val media = MediaStaging(files, staging) { name, target ->
            asked += name
            if (name == "DOC_1.pdf" && !online) { target.writeText("обрыв"); throw IOException("сеть") }
            target.writeText(name)
        }

        assertTrue(runCatching { media.fetch(entries) }.exceptionOrNull() is IOException)
        assertEquals("недокачанное не выдаётся за целое", setOf("IMG_2.jpg"), stored(staging))

        online = true
        assertEquals(0, media.fetch(entries))
        assertEquals(listOf("IMG_2.jpg", "DOC_1.pdf", "DOC_1.pdf"), asked)

        assertEquals(0, media.install(entries))
        assertEquals("своё", File(files, "photos/IMG_1.jpg").readText())
        assertEquals("DOC_1.pdf", File(files, "documents/DOC_1.pdf").readText())
        assertEquals(setOf("IMG_1.jpg", "IMG_2.jpg", "DOC_1.pdf"), stored(files))
    }

    @Test
    fun `не найденные на Диске файлы считаются, остальные восстанавливаются`() = runTest {
        val media = MediaStaging(files, staging) { name, target ->
            if (name == "IMG_1.jpg") throw BackupNetworkException(BackupPhase.DOWNLOAD_URL, null, YandexDiskException(404))
            target.writeText(name)
        }
        assertEquals(1, media.fetch(entries))
        assertEquals(0, media.install(entries))
        assertEquals(setOf("IMG_2.jpg", "DOC_1.pdf"), stored(files))
    }

    /** Остатки прошлой попытки с другой копией в хранилище не попадают */
    @Test
    fun `в хранилище переезжает только то, что есть в описи`() = runTest {
        File(staging, "photos").mkdirs()
        File(staging, "photos/IMG_чужое.jpg").writeText("x")
        val media = MediaStaging(files, staging) { name, target -> target.writeText(name) }
        media.fetch(entries)
        media.install(entries)
        assertFalse("IMG_чужое.jpg" in stored(files))
    }

    // endregion

    // region Повторы

    @Test
    fun `временный сбой повторяется, постоянный — нет`() = runTest {
        var calls = 0
        assertEquals("ok", retryTransient { if (++calls < 3) throw IOException("обрыв") else "ok" })
        assertEquals(3, calls)

        calls = 0
        assertTrue(runCatching { retryTransient { calls++; throw YandexDiskException(404) } }.isFailure)
        assertEquals(1, calls)

        calls = 0
        assertTrue(runCatching { retryTransient { calls++; throw IOException("нет сети") } }.isFailure)
        assertEquals("попытки конечны", 4, calls)

        calls = 0
        assertTrue(runCatching { retryTransient { calls++; throw CancellationException() } }.isFailure)
        assertEquals("отмену не повторяем", 1, calls)
    }

    // endregion
}
