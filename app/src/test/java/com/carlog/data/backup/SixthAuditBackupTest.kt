package com.carlog.data.backup

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import com.carlog.R
import com.carlog.data.local.CarLogDatabase
import com.carlog.presentation.screens.backup.resumedRestoreMessage
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.FileHelper
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** BUG-213, 214, 222…224, 226…228 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SixthAuditBackupTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)
    private val dbFile = context.getDatabasePath(CarLogDatabase.DATABASE_NAME)
    private val rollbackDir = File(context.filesDir, RestoreSafety.ROLLBACK_DIR)
    private val open = mutableListOf<CarLogDatabase>()

    @After
    fun tearDown() = open.forEach { runCatching { it.close() } }

    private fun room(name: String = CarLogDatabase.DATABASE_NAME) =
        Room.databaseBuilder(context, CarLogDatabase::class.java, name).allowMainThreadQueries().build().also { open += it }

    private fun photo(name: String) = File(context.filesDir, "photos/$name").apply {
        parentFile!!.mkdirs()
        writeText(name)
    }

    private fun car(brand: String, photos: List<File> = emptyList()) = StatsFixtures.car()
        .copy(id = 0, brand = brand, photosPaths = photos.map { it.path.replace('\\', '/') })

    private fun candidate(brand: String): File {
        room("$brand.db").apply {
            runBlocking { carDao().insertCar(car(brand)) }
            query("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            close()
        }
        return context.getDatabasePath("$brand.db")
    }

    private fun brand(): String = room().run {
        runBlocking { carDao().getAllCarsOnce() }.single().brand.also { close() }
    }

    private fun live(brand: String) = room().apply { runBlocking { carDao().insertCar(car(brand)) } }

    // region Фото

    /**
     * Настоящего декодера под JVM нет, поэтому воспроизводится его контракт: при чтении одних
     * размеров ответ всегда null. На телефоне то же проверяет PhotoCompressionTest
     */
    @Test
    fun `большой снимок сжимается, а не копируется как есть`() {
        val original = ByteArray(50_000) { 7 }
        val uri = Uri.parse("content://x/big")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { original.inputStream() }
        var sample = 0
        mockkStatic(BitmapFactory::class)
        try {
            every { BitmapFactory.decodeStream(any(), any(), any()) } answers {
                val options = thirdArg<BitmapFactory.Options>()
                if (options.inJustDecodeBounds) {
                    options.outWidth = 8_400
                    options.outHeight = 4_000
                    null
                } else {
                    sample = options.inSampleSize
                    Bitmap.createBitmap(8_400 / sample, 4_000 / sample, Bitmap.Config.ARGB_8888)
                }
            }
            val path = FileHelper.saveImageToInternalStorage(context, uri)!!
            assertEquals("снимок прорежен", 4, sample)
            assertFalse("сохранён оригинал", File(path).readBytes().contentEquals(original))
        } finally {
            unmockkStatic(BitmapFactory::class)
        }
    }

    @Test
    fun `ничейные фото удаляются, нужные и свежие остаются`() {
        val database = room()
        val used = photo("IMG_used.jpg")
        val abandoned = photo("IMG_abandoned.jpg")
        val draft = photo("IMG_draft.jpg")
        val old = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(3)
        listOf(used, abandoned).forEach { it.setLastModified(old) }

        runBlocking { OrphanMedia(context, database).clean() }
        assertTrue("база пуста — не трогаем ничего", abandoned.exists())

        runBlocking {
            database.carDao().insertCar(car("Lada", listOf(used)))
            BackupLock.mutex.lock()
            try { OrphanMedia(context, database).clean() } finally { BackupLock.mutex.unlock() }
        }
        assertTrue("идёт копия — ждём следующего запуска", abandoned.exists())

        runBlocking { OrphanMedia(context, database).clean() }
        assertTrue(used.exists())
        assertTrue("форма могла быть открыта недавно", draft.exists())
        assertFalse(abandoned.exists())
    }

    // endregion
    // region Точка отката

    @Test
    fun `восстановление, убитое до подмены, не трогает прежнюю точку отката`() {
        val safety = RestoreSafety(context, live("Live"))
        safety.saveRollbackPoint()
        val before = File(rollbackDir, "before_restore.db").apply { setLastModified(1_000_000) }.lastModified()
        // Новая точка собрана, новая база лежит рядом, но процесс погиб
        File(context.filesDir, RestoreSafety.FRESH_ROLLBACK_DIR).mkdirs()
        File(context.filesDir, "${RestoreSafety.FRESH_ROLLBACK_DIR}/before_restore.db").writeText("новая точка")
        val pending = PendingRestore(context)
        pending.begin(pending.importStaging, emptyList(), RestoreOutcome())
        File(dbFile.path + RestoreSafety.STAGED_SUFFIX).writeText("новая база")

        PendingRestore(context).resumeAfterCrash()

        assertEquals(before, safety.rollbackPointTime())
        // Файл, а не папка: на Windows антивирус держит только что записанный файл, и пустая папка
        // изредка переживает удаление. Без файла точка отката встать на место не может
        val fresh = File(context.filesDir, "${RestoreSafety.FRESH_ROLLBACK_DIR}/before_restore.db")
        assertFalse("осталось: ${fresh.parentFile?.list()?.toList()}", fresh.exists())
    }

    @Test
    fun `сорвавшаяся подмена не меняет точку отката`() {
        val safety = RestoreSafety(context, live("Live"))
        val file = candidate("Other")
        runCatching { safety.replaceDatabase(file) { throw IOException("нет места") } }
        assertNull(safety.rollbackPointTime())
        assertFalse(safety.needsRestart)

        safety.replaceDatabase(file)
        assertNotNull(safety.rollbackPointTime())
        assertFalse(File(context.filesDir, RestoreSafety.FRESH_ROLLBACK_DIR).exists())
    }

    @Test
    fun `убит сразу после подмены — точка отката встаёт на место при запуске`() {
        live("Live").close()
        val fresh = File(context.filesDir, RestoreSafety.FRESH_ROLLBACK_DIR).apply { mkdirs() }
        dbFile.copyTo(File(fresh, "before_restore.db"))
        val pending = PendingRestore(context)
        pending.begin(pending.importStaging, emptyList(), RestoreOutcome())

        PendingRestore(context).resumeAfterCrash()

        assertTrue(File(rollbackDir, "before_restore.db").exists())
        assertFalse(fresh.exists())
    }

    // endregion
    // region Оборванный откат

    /** Прежние данные Live, восстановлено Restored; откат убит после подмены базы */
    private fun rollbackKilledAfterSwap() {
        val safety = RestoreSafety(context, live("Live"))
        safety.replaceDatabase(candidate("Restored"))
        File(rollbackDir, "before_restore.db").copyTo(dbFile, overwrite = true)
        RestoreSafety.rollbackMarker(context.filesDir).createNewFile()
    }

    @Test
    fun `откат, убитый после подмены, доводится при запуске`() {
        rollbackKilledAfterSwap()
        val ignored = File(context.filesDir, "datastore/integrity_preferences.preferences_pb").apply {
            parentFile!!.mkdirs()
            writeText("x")
        }
        PendingRestore(context).resumeAfterCrash()

        assertFalse("скрытые находки — прежних данных", ignored.exists())
        assertFalse("отменять больше нечего", rollbackDir.exists())
        assertFalse(RestoreSafety.rollbackMarker(context.filesDir).exists())
        assertTrue(prefs.getBoolean(BackupPrefs.KEY_RESTORED, false))
        assertEquals("Live", brand())
        val outcome = PendingRestore(context).takeResumed()!!
        assertEquals(context.getString(R.string.rollback_done), resumedRestoreMessage(context, outcome))
    }

    @Test
    fun `откат, убитый до подмены, можно повторить`() {
        val safety = RestoreSafety(context, live("Live"))
        safety.replaceDatabase(candidate("Restored"))
        RestoreSafety.rollbackMarker(context.filesDir).createNewFile()
        File(dbFile.path + RestoreSafety.STAGED_SUFFIX).writeText("недописано")

        PendingRestore(context).resumeAfterCrash()

        assertTrue(rollbackDir.exists())
        assertFalse(RestoreSafety.rollbackMarker(context.filesDir).exists())
        assertNull(PendingRestore(context).takeResumed())
        assertEquals("Restored", brand())
    }

    @Test
    fun `обычный откат метки не оставляет`() {
        val safety = RestoreSafety(context, live("Live"))
        safety.replaceDatabase(candidate("Restored"))
        assertEquals(RestoreOutcome(), safety.rollback())
        assertFalse(RestoreSafety.rollbackMarker(context.filesDir).exists())
        assertEquals("Live", brand())
    }

    // endregion

    /** Довёл дело фоновый запуск, экран открыли уже в другом процессе */
    @Test
    fun `итог доведённого восстановления доживает до экрана`() {
        val pending = PendingRestore(context)
        pending.begin(pending.importStaging, listOf("photos/IMG_none.jpg"), RestoreOutcome(photosRestored = 2))
        PendingRestore(context).resumeAfterCrash()

        val later = PendingRestore(context)
        later.resumeAfterCrash()
        assertEquals(RestoreOutcome(photosRestored = 2, missing = 1), later.takeResumed())
        assertNull(later.takeResumed())
    }

    @Test
    fun `подмена базы забывает скрытые находки прежних данных`() {
        val ignored = File(context.filesDir, "datastore/integrity_preferences.preferences_pb").apply {
            parentFile!!.mkdirs()
            writeText("x")
        }
        val safety = RestoreSafety(context, live("Live"))
        runCatching { safety.replaceDatabase(File(context.cacheDir, "нет такого.db")) }
        assertTrue("данные прежние", ignored.exists())
        safety.replaceDatabase(candidate("Other"))
        assertFalse(ignored.exists())
    }

    // region Диск

    @Test
    fun `опись не доехала — лишнего снимка на Диске нет`() {
        val calls = mutableListOf<String>()
        var failText = true
        var failFile = false
        val api = mockk<YandexDiskApi>(relaxed = true) {
            every { uploadText(any(), any()) } answers { calls += "опись"; if (failText) throw IOException("обрыв") }
            every { uploadFile(any(), any(), any()) } answers { calls += "снимок"; if (failFile) throw IOException("обрыв") }
            every { deleteFile(any()) } answers { calls += "удалена" }
        }
        prefs.edit().putString(BackupPrefs.KEY_TOKEN, "t").commit()
        val database = live("Live")
        val manager = CloudBackupManager(
            context, YandexAuthManager(context), database, RestoreSafety(context, database), PendingRestore(context)
        ).apply { apiFactory = { api } }

        assertTrue(runBlocking { manager.createBackup() }.isFailure)
        assertEquals(listOf("опись"), calls)

        calls.clear(); failText = false; failFile = true
        assertTrue(runBlocking { manager.createBackup() }.isFailure)
        assertEquals("опись без снимка убрана", listOf("опись", "снимок", "удалена"), calls)
    }

    @Test
    fun `копию, ждущую повтора, догоняющая не заменяет`() {
        fun work(state: WorkInfo.State, attempts: Int) = mockk<WorkInfo> {
            every { this@mockk.state } returns state
            every { runAttemptCount } returns attempts
        }
        assertTrue(BackupQueuePolicy.isRetrying(listOf(work(WorkInfo.State.ENQUEUED, 2))))
        assertFalse("ещё не пробовала", BackupQueuePolicy.isRetrying(listOf(work(WorkInfo.State.ENQUEUED, 0))))
        assertFalse("сдалась", BackupQueuePolicy.isRetrying(listOf(work(WorkInfo.State.FAILED, 5))))
        assertFalse(BackupQueuePolicy.isRetrying(emptyList()))
    }

    // endregion
}
