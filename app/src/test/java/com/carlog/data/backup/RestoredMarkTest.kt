package com.carlog.data.backup

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.presentation.screens.backup.restoreResultMessage
import com.carlog.util.DatabaseBackup
import com.carlog.util.openForOverwrite
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Что происходит вокруг восстановления: отметка для автокопии, честный итог, запись поверх файла */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RestoredMarkTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)

    /** Подмена базы — заглушка, но подготовку к ней выполняет, как настоящая */
    private fun swappingSafety() = mockk<RestoreSafety>(relaxed = true) {
        every { replaceDatabase(any(), any()) } answers { secondArg<() -> Unit>()() }
    }

    private fun scheduler() = BackupScheduler(context, YandexAuthManager(context))

    /** BUG-017: восстановленные данные — несохранённое изменение, хотя пользователь ничего не правил */
    @Test
    fun `первый запуск после восстановления отмечает изменение данных один раз`() {
        scheduler().triggerCatchUpBackupIfNeeded()
        assertFalse(prefs.contains(BackupPrefs.KEY_LAST_CHANGE))

        scheduler().markRestored()
        scheduler().triggerCatchUpBackupIfNeeded()
        assertTrue(prefs.getLong(BackupPrefs.KEY_LAST_CHANGE, 0) > 0)

        prefs.edit().remove(BackupPrefs.KEY_LAST_CHANGE).commit()
        scheduler().triggerCatchUpBackupIfNeeded()
        assertFalse(prefs.contains(BackupPrefs.KEY_LAST_CHANGE))
    }

    /** BUG-016: оборванный архив подменял базу, и о потере фото узнавали, когда отказаться уже нельзя */
    @Test
    fun `оборванный архив не трогает базу, пока пользователь не согласился`() = runTest {
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use {
                it.putNextEntry(ZipEntry("car_log_database.db")); it.write(ByteArray(50)); it.closeEntry()
                it.putNextEntry(ZipEntry("photos/IMG_1.jpg")); it.write(ByteArray(90_000) { i -> (i * i).toByte() }); it.closeEntry()
            }
        }.toByteArray()
        val safety = swappingSafety()
        val backup = DatabaseBackup(context, safety, PendingRestore(context))

        val whole = backup.importFromJson(zip.inputStream())
        assertEquals(context.getString(R.string.import_success_photos, 1), restoreResultMessage(context, RestoreKind.IMPORT, whole.map { it as Any }))

        verify(exactly = 1) { safety.replaceDatabase(any(), any()) }

        val half = zip.copyOf(zip.size / 2)
        val refused = backup.importFromJson(half.inputStream())
        assertEquals(RestoreRejection.ARCHIVE_DAMAGED, (refused.exceptionOrNull() as RestoreRejectedException).reason)
        verify(exactly = 1) { safety.replaceDatabase(any(), any()) }
        assertEquals(
            context.getString(R.string.restore_reject_archive_damaged),
            restoreResultMessage(context, RestoreKind.IMPORT, refused.map { it as Any })
        )

        val cut = backup.importFromJson(half.inputStream(), allowDamaged = true)
        assertTrue("база восстановлена", cut.isSuccess)
        verify(exactly = 2) { safety.replaceDatabase(any(), any()) }
        assertEquals(context.getString(R.string.restore_archive_damaged), restoreResultMessage(context, RestoreKind.IMPORT, cut.map { it as Any }))
        assertEquals(
            context.getString(R.string.restore_media_missing, 2),
            restoreResultMessage(context, RestoreKind.CLOUD, Result.success(RestoreOutcome(missing = 2)))
        )
    }

    /** Обрыв пришёлся на саму базу: предлагать «то, что уцелело» нечего */
    @Test
    fun `архив с оборванной базой отклоняется даже при согласии на потери`() = runTest {
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use {
                it.putNextEntry(ZipEntry("car_log_database.db")); it.write(ByteArray(90_000) { i -> (i * i / 7).toByte() }); it.closeEntry()
            }
        }.toByteArray()
        val safety = swappingSafety()
        val result = DatabaseBackup(context, safety, PendingRestore(context)).importFromJson(zip.copyOf(zip.size / 2).inputStream(), allowDamaged = true)
        assertEquals(RestoreRejection.CORRUPT, (result.exceptionOrNull() as RestoreRejectedException).reason)
        verify(exactly = 0) { safety.replaceDatabase(any(), any()) }
    }

    /** BUG-024: режим «w» не обязан обрезать прежний файл */
    @Test
    fun `файл открывается с обрезкой, а без её поддержки — по-старому`() {
        val uri = Uri.parse("content://x/1")
        val modes = mutableListOf<String>()
        val resolver = mockk<android.content.ContentResolver> {
            every { openOutputStream(uri, "wt") } answers { modes += "wt"; ByteArrayOutputStream() }
        }
        resolver.openForOverwrite(uri)
        assertEquals(listOf("wt"), modes)

        val old = mockk<android.content.ContentResolver> {
            every { openOutputStream(uri, "wt") } throws FileNotFoundException()
            every { openOutputStream(uri) } returns ByteArrayOutputStream()
        }
        old.openForOverwrite(uri)
        verify { old.openOutputStream(uri) }
    }
}
