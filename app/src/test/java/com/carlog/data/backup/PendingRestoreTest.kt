package com.carlog.data.backup

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.data.local.CarLogDatabase
import com.carlog.util.DatabaseBackup
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** BUG-078: процесс убит во время восстановления — новая база оставалась без части фото, молча */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PendingRestoreTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val photo = File(context.filesDir, "photos/IMG_1.jpg")
    private val prefs = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)
    private val stagedDatabase =
        File(context.getDatabasePath(CarLogDatabase.DATABASE_NAME).path + RestoreSafety.STAGED_SUFFIX)

    private fun archive() = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use {
            it.putNextEntry(ZipEntry("car_log_database.db")); it.write(ByteArray(50)); it.closeEntry()
            it.putNextEntry(ZipEntry("photos/IMG_1.jpg")); it.write(ByteArray(500)); it.closeEntry()
        }
    }.toByteArray()

    /** Готовое к подмене восстановление: вложение ждёт, метка записана, процесс «погиб» */
    private fun killedAfterMark(entries: List<String> = listOf("photos/IMG_1.jpg")) {
        val pending = PendingRestore(context)
        File(pending.importStaging, "photos").mkdirs()
        File(pending.importStaging, "photos/IMG_1.jpg").writeText("фото")
        pending.begin(pending.importStaging, entries, RestoreOutcome(photosRestored = 1))
    }

    @Test
    fun `к моменту подмены базы фото уже распакованы`() = runTest {
        val pending = PendingRestore(context)
        var stagedAtSwap = emptyList<String>()
        val safety = mockk<RestoreSafety>(relaxed = true) {
            every { replaceDatabase(any(), any()) } answers {
                secondArg<() -> Unit>()()
                stagedAtSwap = MediaStaging.entriesIn(pending.importStaging)
            }
        }
        val result = DatabaseBackup(context, safety, pending).importFromJson(archive().inputStream())

        assertEquals(listOf("photos/IMG_1.jpg"), stagedAtSwap)
        assertEquals(RestoreOutcome(photosRestored = 1), result.getOrThrow())
        assertEquals(500L, photo.length())
        assertFalse(pending.importStaging.exists())
    }

    @Test
    fun `убит после подмены — следующий запуск доставляет фото и сообщает об этом`() {
        killedAfterMark()
        assertFalse("условие теста", photo.exists())

        val next = PendingRestore(context)
        next.resumeAfterCrash()

        assertEquals("фото", photo.readText())
        assertTrue("данные надо считать восстановленными", prefs.getBoolean(BackupPrefs.KEY_RESTORED, false))
        assertEquals(RestoreOutcome(photosRestored = 1), next.takeResumed())
        assertNull("об итоге говорим один раз", next.takeResumed())

        val third = PendingRestore(context)
        third.resumeAfterCrash()
        assertNull(third.takeResumed())
    }

    @Test
    fun `потерянное вложение попадает в итог`() {
        killedAfterMark(listOf("photos/IMG_1.jpg", "photos/IMG_2.jpg"))
        val next = PendingRestore(context)
        next.resumeAfterCrash()
        assertEquals(1, next.takeResumed()?.missing)
    }

    /** Новая база ещё лежит рядом с рабочей: подмены не было, чужие фото ставить нельзя */
    @Test
    fun `убит до подмены — остаётся прежнее`() {
        killedAfterMark()
        stagedDatabase.parentFile?.mkdirs()
        stagedDatabase.writeText("новая база")

        val next = PendingRestore(context)
        next.resumeAfterCrash()

        assertNull(next.takeResumed())
        assertFalse(photo.exists())
        assertFalse(stagedDatabase.exists())
        assertFalse(next.importStaging.exists())
        assertFalse(prefs.getBoolean(BackupPrefs.KEY_RESTORED, false))
    }

    @Test
    fun `отказ подмены убирает за собой`() = runTest {
        val pending = PendingRestore(context)
        val safety = mockk<RestoreSafety>(relaxed = true) {
            every { replaceDatabase(any(), any()) } answers { secondArg<() -> Unit>()(); error("нет места") }
        }
        assertTrue(DatabaseBackup(context, safety, pending).importFromJson(archive().inputStream()).isFailure)

        val next = PendingRestore(context)
        next.resumeAfterCrash()
        assertNull(next.takeResumed())
        assertFalse(photo.exists())
    }
}
