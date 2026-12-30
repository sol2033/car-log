package com.carlog.data.backup

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.data.local.CarLogDatabase
import com.carlog.domain.model.Car
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.DatabaseBackup
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.OutputStream
import java.util.concurrent.CountDownLatch

/** BUG-176, 179, 181, 182, 188, 204–206 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FifthAuditBackupTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)
    private val open = mutableListOf<CarLogDatabase>()

    @After
    fun tearDown() = open.forEach { runCatching { it.close() } }

    private fun room(name: String = CarLogDatabase.DATABASE_NAME) =
        Room.databaseBuilder(context, CarLogDatabase::class.java, name).allowMainThreadQueries().build().also { open += it }

    private fun car(brand: String, photos: List<String>? = null): Car =
        StatsFixtures.car().copy(id = 0, brand = brand, photosPaths = photos)

    private fun candidate(brand: String, photos: List<String>? = null): File {
        val name = "candidate_$brand.db"
        room(name).apply {
            runBlocking { carDao().insertCar(car(brand, photos)) }
            query("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            close()
        }
        return context.getDatabasePath(name)
    }

    private fun brandIn(file: File): String =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            db.rawQuery("SELECT brand FROM cars", null).use { it.moveToFirst(); it.getString(0) }
        }

    // region BUG-176, 188 — Диск

    private val backups = mutableListOf<String>()
    private val deleted = mutableListOf<String>()
    private var media = listOf<RemoteMedia>()
    private var manifest: BackupManifest? = null

    private fun manager(database: CarLogDatabase): CloudBackupManager {
        val api = mockk<YandexDiskApi>(relaxed = true) {
            every { listMediaNames() } answers { media.map { it.name }.toSet() }
            every { listMedia() } answers { media }
            every { listBackups() } answers {
                backups.reversed().mapIndexed { i, name -> YandexBackupFile(name, "disk:/CarLog/$name", 100 * DAY - i, 1) }
            }
            every { downloadText(any()) } returns BackupManifest(emptyList()).serialize()
            every { uploadFile(any(), any(), any()) } answers {
                firstArg<String>().substringAfterLast('/').takeIf { it.endsWith(".zip") }?.let { backups += it }
            }
            every { uploadText(any(), any()) } answers { manifest = BackupManifest.parse(secondArg()) }
            every { deleteFile(any()) } answers {
                val name = firstArg<String>().substringAfterLast('/')
                deleted += name
                backups -= name
            }
        }
        prefs.edit().putString(BackupPrefs.KEY_TOKEN, "t").commit()
        return CloudBackupManager(
            context, YandexAuthManager(context), database, RestoreSafety(context, database), PendingRestore(context)
        ).apply { apiFactory = { api } }
    }

    private fun tagOf(name: String) = BackupRotation.deviceOf(name)!!
    private fun name(day: Int, tag: String) = "CarLog_Backup_${BackupRotation.stamp("2026-11-%02d_10-00-00".format(day), tag)}.zip"

    @Test
    fun `копии новой установки не вытесняют копии прежней`() = runBlocking {
        val database = room()
        // Копии уже делались до появления меток установки — они свои, метка прежняя
        prefs.edit().putLong(BackupPrefs.KEY_LAST_BACKUP, 1).commit()
        manager(database).createBackup().getOrThrow()
        val before = tagOf(backups.single())
        backups.clear()
        backups += (1..3).map { name(it, before) }
        manager(database).createBackup().getOrThrow()
        assertEquals("обычная ротация работает", listOf(name(1, before)), deleted.filter { it.endsWith(".zip") })

        // Данные приложения стёрты, ANDROID_ID прежний
        prefs.edit().clear().commit()
        deleted.clear()
        val good = backups.toList()
        manager(database).createBackup().getOrThrow()
        val after = tagOf(backups.last())
        assertNotEquals(before, after)
        backups += (4..6).map { name(it, after) }
        manager(database).createBackup().getOrThrow()

        assertTrue("$backups", backups.containsAll(good))
        assertTrue("свои лишние удалены", deleted.any { it.endsWith(".zip") })
        assertTrue(deleted.filter { it.endsWith(".zip") }.all { tagOf(it) == after })
    }

    @Test
    fun `метка установки не меняется, а чужие настройки её не передают`() {
        fun record(stored: String?, phone: String, before: Boolean) =
            BackupRotation.installRecord(stored, phone, before) { "11111111" }
        assertEquals("aaaaaaaa:aaaaaaaa", record(null, "aaaaaaaa", before = true))
        assertEquals("aaaaaaaa:11111111", record(null, "aaaaaaaa", before = false))
        assertEquals("aaaaaaaa:22222222", record("aaaaaaaa:22222222", "aaaaaaaa", before = true))
        assertEquals("другой телефон", "bbbbbbbb:11111111", record("aaaaaaaa:22222222", "bbbbbbbb", before = true))
    }

    @Test
    fun `фото, которого нет на телефоне, но есть на Диске, остаётся в описи и не удаляется`() = runBlocking {
        val database = room()
        database.carDao().insertCar(
            car("Lada", listOf("/data/user/0/com.carlog/files/photos/IMG_lost.jpg", "/x/files/photos/IMG_nowhere.jpg"))
        )
        media = listOf(RemoteMedia("IMG_lost.jpg", 1), RemoteMedia("IMG_orphan.jpg", 1))

        manager(database).createBackup().getOrThrow()

        assertEquals(listOf("photos/IMG_lost.jpg"), manifest!!.mediaEntries)
        assertEquals("ничейное убрано, нужное — нет", listOf("IMG_orphan.jpg"), deleted)
        assertTrue(context.cacheDir.listFiles().orEmpty().none { it.name.startsWith(YandexDiskApi.BACKUP_PREFIX) })
    }

    // endregion
    // region BUG-179 — экспорт

    @Test
    fun `восстановление ждёт конца экспорта`() = runBlocking {
        withTimeout(20_000) {
            val started = CompletableDeferred<Unit>()
            val gate = CountDownLatch(1)
            val slow = object : OutputStream() {
                override fun write(b: Int) {
                    started.complete(Unit)
                    gate.await()
                }
            }
            val database = room()
            database.carDao().insertCar(car("Lada"))
            val backup = DatabaseBackup(context, RestoreSafety(context, database), PendingRestore(context))
            var swapped = false
            val export = async(Dispatchers.IO) { backup.exportToJson(slow) }
            started.await()
            val restore = async(Dispatchers.IO) { BackupLock.forRestore { swapped = true } }
            try {
                withTimeoutOrNull(3_000) { BackupLock.waiting.filterNotNull().first() }
                assertFalse("подмена базы посреди экспорта", swapped)
            } finally {
                gate.countDown()
            }
            assertTrue(export.await().isSuccess)
            restore.await()
            assertTrue(swapped)
        }
    }

    // endregion
    // region BUG-181 — точка отката

    @Test
    fun `сорвавшееся восстановление не трогает прежнюю точку отката`() = runBlocking {
        val live = room()
        live.carDao().insertCar(car("Original"))
        val safety = RestoreSafety(context, live)
        safety.replaceDatabase(candidate("First"))
        val dbFile = context.getDatabasePath(CarLogDatabase.DATABASE_NAME)
        assertEquals("First", brandIn(dbFile))

        // Приложение перезапустилось, и следующей копии рядом с базой не хватает места
        val reopened = room()
        val backup = DatabaseBackup(context, RestoreSafety(context, reopened), PendingRestore(context))
        val blocked = File(dbFile.path + RestoreSafety.STAGED_SUFFIX).apply { mkdirs() }
        File(blocked, "x").writeText("занято")
        assertTrue(backup.importFromJson(candidate("Second").inputStream()).isFailure)
        blocked.deleteRecursively()

        assertEquals("First", brandIn(dbFile))
        RestoreSafety(context, reopened).rollback()
        assertEquals("Original", brandIn(dbFile))
    }

    // endregion
    // region BUG-182 — часы

    @Test
    fun `правка после копии «из будущего» остаётся несохранённой, когда часы догнали`() {
        val hour = 3_600_000L
        val future = System.currentTimeMillis() + hour
        prefs.edit().putLong(BackupPrefs.KEY_LAST_BACKUP, future).commit()
        BackupScheduler(context, YandexAuthManager(context)).notifyDataChanged()

        assertTrue(
            BackupCatchUpPolicy.hasUnsavedChanges(
                prefs.getLong(BackupPrefs.KEY_LAST_CHANGE, 0), prefs.getLong(BackupPrefs.KEY_LAST_BACKUP, 0), now = future + hour
            )
        )
        assertEquals("обычная дата не меняется", 500, BackupCatchUpPolicy.lastBackupOnChange(500, now = 1_000))
        assertEquals(0, BackupCatchUpPolicy.lastBackupOnChange(0, now = 1_000))
    }

    // endregion

    // region BUG-204, 205

    /** Настоящий снимок, у которого испорчены данные описи внутри архива */
    private fun damagedSnapshot(manifestText: String): File {
        val archive = File(context.cacheDir, "damaged.zip")
        java.util.zip.ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry(DB_IN_ZIP))
            candidate("Cloud", listOf("/data/user/0/com.carlog/files/photos/IMG_cloud.jpg")).inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
            val bytes = manifestText.toByteArray()
            zip.setMethod(java.util.zip.ZipOutputStream.STORED)
            zip.putNextEntry(java.util.zip.ZipEntry(BackupManifest.FILE_NAME).apply {
                size = bytes.size.toLong()
                crc = java.util.zip.CRC32().apply { update(bytes) }.value
            })
            zip.write(bytes)
            zip.closeEntry()
        }
        val raw = archive.readBytes()
        val at = String(raw, Charsets.ISO_8859_1).indexOf("IMG_cloud")
        raw[at] = 'X'.code.toByte()
        archive.writeBytes(raw)
        return archive
    }

    @Test
    fun `опись повреждённого снимка берётся рядом с ним, а фото ждут не в кэше`() = runBlocking {
        val database = room()
        database.carDao().insertCar(car("Phone"))
        val text = BackupManifest(listOf("photos/IMG_cloud.jpg")).serialize()
        val snapshot = damagedSnapshot(text)
        val targets = mutableListOf<File>()
        val asked = mutableListOf<String>()
        val api = mockk<YandexDiskApi>(relaxed = true) {
            every { downloadFile(any(), any()) } answers {
                val target = secondArg<File>()
                if (firstArg<String>().endsWith(".zip")) snapshot.copyTo(target, overwrite = true)
                else { targets += target; target.parentFile!!.mkdirs(); target.writeText("фото") }
            }
            every { downloadText(any()) } answers { asked += firstArg<String>(); text }
        }
        prefs.edit().putString(BackupPrefs.KEY_TOKEN, "t").commit()
        val manager = CloudBackupManager(
            context, YandexAuthManager(context), database, RestoreSafety(context, database), PendingRestore(context)
        ).apply { apiFactory = { api } }

        val outcome = manager.restoreBackup("disk:/CarLog/CarLog_Backup_2026-11-01_10-00-00.zip", allowDamaged = true).getOrThrow()

        assertEquals(listOf("disk:/CarLog/CarLog_Manifest_2026-11-01_10-00-00.txt"), asked)
        assertEquals("фото", File(context.filesDir, "photos/IMG_cloud.jpg").readText())
        assertEquals(0, outcome.missing)
        assertTrue("$targets", targets.isNotEmpty() && targets.none { it.path.startsWith(context.cacheDir.path) })
        assertFalse(PendingRestore(context).cloudStaging.exists())
    }

    @Test
    fun `брошенные скачанные фото убираются через сутки`() {
        val pending = PendingRestore(context)
        File(pending.cloudStaging.apply { mkdirs() }, "a.jpg").writeText("x")
        pending.resumeAfterCrash()
        assertTrue("следующая попытка продолжит с них", pending.cloudStaging.exists())
        pending.dropStaleCloudStaging(System.currentTimeMillis() + 2 * DAY)
        assertFalse(pending.cloudStaging.exists())
    }

    // endregion
    // region BUG-206

    @Test
    fun `итог восстановления записан до завершения процесса`() {
        io.mockk.mockkObject(com.carlog.util.AppRestart)
        try {
            var noticeAtExit: String? = null
            every { com.carlog.util.AppRestart.restart(any()) } answers { noticeAtExit = RestoreNotice.read(context) }
            val runner = com.carlog.di.RestoreModule.provideRestoreRunner(context, mockk(relaxed = true), mockk(relaxed = true))
            runner.start(RestoreKind.CLOUD) { Result.success(RestoreOutcome(missing = 3)) }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue("$noticeAtExit", noticeAtExit!!.contains("3"))
            RestoreNotice.clear(context)
            assertEquals(null, RestoreNotice.read(context))
        } finally {
            io.mockk.unmockkObject(com.carlog.util.AppRestart)
        }
    }

    // endregion

    private companion object {
        const val DB_IN_ZIP = "car_log_database.db"
        const val DAY = 24 * 3_600_000L
    }
}
