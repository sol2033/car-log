package com.carlog.data.backup

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import com.carlog.R
import com.carlog.data.local.CarLogDatabase
import com.carlog.domain.model.Car
import com.carlog.presentation.screens.backup.exportResultMessage
import com.carlog.presentation.screens.settings.ManualBackupWaiting
import com.carlog.util.FileHelper
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.UUID

/** BUG-158 — 166 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FourthAuditBackupTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)
    private val open = mutableListOf<CarLogDatabase>()

    @After
    fun tearDown() = open.forEach { runCatching { it.close() } }

    // region Экспорт, ожидание, политика

    @Test
    fun `экспорт переживает уход с экрана и сообщает итог`() {
        val reported = mutableListOf<Result<Unit>>()
        val gate = CompletableDeferred<Unit>()
        val runner = ExportRunner(TestScope(UnconfinedTestDispatcher())) { reported += it }

        assertTrue(runner.start { gate.await(); Result.success(Unit) })
        assertTrue(runner.isRunning.value)
        assertFalse("второй поверх первого не начинается", runner.start { Result.success(Unit) })
        gate.complete(Unit)
        assertFalse(runner.isRunning.value)
        assertEquals(context.getString(R.string.export_success), exportResultMessage(context, reported.single()))

        runner.start { throw IOException("нет доступа") }
        assertTrue(exportResultMessage(context, reported.last()).startsWith("Ошибка экспорта") || reported.last().isFailure)
        assertFalse(runner.isRunning.value)
    }

    @Test
    fun `копия «из будущего» не отключает автокопии`() {
        assertTrue(BackupCatchUpPolicy.hasUnsavedChanges(lastDataChange = 100, lastBackup = 5_000, now = 1_000))
        assertFalse(BackupCatchUpPolicy.hasUnsavedChanges(lastDataChange = 100, lastBackup = 200, now = 1_000))
        val hour = 3_600_000L
        fun catchUp(lastBackup: Long) = BackupCatchUpPolicy.shouldRun(true, true, hour, lastBackup, now = 3 * hour)
        assertTrue(catchUp(lastBackup = 50 * hour))
        assertFalse(catchUp(lastBackup = 2 * hour))
    }

    @Test
    fun `ручная копия объясняет, чего ждёт`() {
        fun waiting(vararg works: Pair<WorkInfo.State, Int>) = ManualBackupWaiting.of(works.toList())
        assertEquals(ManualBackupWaiting.NETWORK, waiting(WorkInfo.State.SUCCEEDED to 1, WorkInfo.State.ENQUEUED to 0))
        assertEquals(ManualBackupWaiting.RETRY, waiting(WorkInfo.State.ENQUEUED to 2))
        assertNull(waiting(WorkInfo.State.RUNNING to 1))
        assertNull(waiting(WorkInfo.State.CANCELLED to 0))
    }

    @Test
    fun `от ожидания заливки можно отказаться, от начатой подмены — нет`() = runBlocking {
        withTimeout(20_000) {
            var swapped = 0
            BackupLock.mutex.lock()
            val refused = async(Dispatchers.IO) { runCatching { BackupLock.forRestore { swapped++ } } }
            BackupLock.waiting.filterNotNull().first().complete(Unit)
            assertTrue(refused.await().exceptionOrNull() is RestoreCancelledException)
            assertEquals(0, swapped)

            val patient = async(Dispatchers.IO) { BackupLock.forRestore { swapped++ } }
            val waiting = BackupLock.waiting.filterNotNull().first()
            BackupLock.mutex.unlock()
            patient.await()
            waiting.complete(Unit)
            assertEquals(1, swapped)
            assertNull(BackupLock.waiting.value)
            assertFalse(BackupLock.mutex.isLocked)
        }
    }

    @Test
    fun `отказ ждать — не сбой, и приложение не перезапускается`() {
        var restarts = 0
        val scope: CoroutineScope = TestScope(UnconfinedTestDispatcher())
        val runner = RestoreRunner(scope, { false }) { _, _ -> restarts++ }
        runner.start(RestoreKind.IMPORT) { Result.failure<Any>(RestoreCancelledException()) }
        assertEquals(RestoreState.Idle, runner.state.value)
        runner.start(RestoreKind.ROLLBACK) { throw RestoreCancelledException() }
        assertEquals(RestoreState.Idle, runner.state.value)
        assertEquals(0, restarts)
    }

    // endregion
    // region Задача копии

    private fun params(id: UUID, attempts: Int) = mockk<WorkerParameters>(relaxed = true) {
        every { this@mockk.id } returns id
        every { runAttemptCount } returns attempts
        every { foregroundUpdater } returns ForegroundUpdater { _, _, _ -> throw IllegalStateException("из фона нельзя") }
    }

    /** Система прерывала заливку четыре раза — первый настоящий сбой был «последним» */
    @Test
    fun `прерывания системой не расходуют попытки`() {
        val manager = mockk<CloudBackupManager> { coEvery { createBackup(any(), any()) } returns Result.failure(IOException("сеть")) }
        val id = UUID.randomUUID()
        fun run(workId: UUID, attempts: Int) =
            runBlocking { ManualBackupWorker(context, params(workId, attempts), manager, BackupLogStore(context)).doWork() }

        val results = (1..BackupRetryPolicy.MAX_ATTEMPTS).map { run(id, attempts = 3 + it) }
        assertEquals(List(4) { ListenableWorker.Result.retry() } + ListenableWorker.Result.failure(), results)
        assertEquals("у следующей задачи счёт свой", ListenableWorker.Result.retry(), run(UUID.randomUUID(), attempts = 0))
    }

    private fun room(name: String = CarLogDatabase.DATABASE_NAME) =
        Room.databaseBuilder(context, CarLogDatabase::class.java, name).allowMainThreadQueries().build().also { open += it }

    private fun photo(name: String, text: String = name) =
        File(context.filesDir, "photos/$name").apply { parentFile!!.mkdirs(); writeText(text) }

    private val disk = mutableSetOf<String>()
    private var manifest: BackupManifest? = null
    private fun manager(onUpload: (File) -> Unit = {}): CloudBackupManager {
        val api = mockk<YandexDiskApi>(relaxed = true) {
            every { listMediaNames() } answers { disk.toSet() }
            every { listMedia() } returns emptyList()
            every { listBackups() } returns emptyList()
            every { uploadFile(any(), any(), any()) } answers {
                val file = secondArg<File>()
                onUpload(file)
                if (!file.exists()) throw BackupNetworkException(BackupPhase.UPLOAD, "x", IOException("нет файла"))
                disk += firstArg<String>().substringAfterLast('/')
            }
            every { uploadText(any(), any()) } answers { manifest = BackupManifest.parse(secondArg()) }
        }
        prefs.edit().putString(BackupPrefs.KEY_TOKEN, "t").commit()
        val database = room()
        return CloudBackupManager(
            context, YandexAuthManager(context), database, RestoreSafety(context, database), PendingRestore(context)
        ).apply { apiFactory = { api } }
    }

    /** Автокопия дождалась ручной: та уже всё сохранила, вторая вытеснила бы с Диска полезную */
    @Test
    fun `копия, дождавшаяся очереди, проверяет, нужна ли ещё`() = runBlocking {
        val manager = manager()
        prefs.edit().putLong(BackupPrefs.KEY_LAST_CHANGE, System.currentTimeMillis() - 1_000).commit()
        fun needed() = BackupCatchUpPolicy.hasUnsavedChanges(
            prefs.getLong(BackupPrefs.KEY_LAST_CHANGE, 0), prefs.getLong(BackupPrefs.KEY_LAST_BACKUP, 0), System.currentTimeMillis()
        )
        val manual = manager.createBackup()
        assertTrue(manual.toString(), manual.getOrThrow() != null)
        // Отметка записана до того, как замок отпущен
        assertNull(manager.createBackup(stillNeeded = ::needed).getOrThrow())

        prefs.edit().putBoolean(BackupPrefs.KEY_AUTO_BACKUP, true).putLong(BackupPrefs.KEY_LAST_CHANGE, System.currentTimeMillis() + 500).commit()
        val skipping = mockk<CloudBackupManager> { coEvery { createBackup(any(), any()) } returns Result.success(null) }
        val log = BackupLogStore(context)
        val result = AutoBackupWorker(context, params(UUID.randomUUID(), 0), skipping, log).doWork()
        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue("копии не было — и в журнале её нет", log.entries().isEmpty())
    }

    @Test
    fun `удалённое посреди заливки фото не числится в описи`() = runBlocking {
        val kept = photo("IMG_a.jpg")
        val removedBefore = photo("IMG_b.jpg")
        val removedDuring = photo("IMG_c.jpg")
        photo("IMG_z.jpg").also { disk += it.name }
        val manager = manager { file ->
            if (file == kept) removedBefore.delete()
            if (file == removedDuring) removedDuring.delete()
        }
        val info = manager.createBackup().getOrThrow()!!
        assertEquals(listOf("photos/IMG_a.jpg", "photos/IMG_z.jpg"), manifest!!.mediaEntries)
        assertEquals(1, info.uploadedMediaCount)
    }

    // endregion
    // region Фото и откат

    private fun car(photos: List<File>) = Car(
        brand = "Lada", model = "M", year = null, color = null, licensePlate = null, vin = null,
        engineModel = null, engineVolume = null, transmissionType = null, driveType = null, bodyType = null,
        fuelType = "Бензин", currentMileage = 1, purchaseMileage = null, purchaseDate = null,
        mainPhotoPath = null, photosPaths = photos.map { it.path.replace('\\', '/') }, notes = null, createdAt = 0, updatedAt = 0
    )

    private fun storage() = File(context.filesDir, "photos").list().orEmpty().sorted()

    /** Рабочая база ссылается на old и both, восстановленная — на both и fresh */
    private fun restoreOther(): RestoreSafety {
        val old = photo("IMG_old.jpg")
        val both = photo("IMG_both.jpg")
        val live = room()
        runBlocking { live.carDao().insertCar(car(listOf(old, both))) }

        val candidate = context.getDatabasePath("candidate.db")
        room("candidate.db").apply {
            runBlocking { carDao().insertCar(car(listOf(both, File(context.filesDir, "photos/IMG_fresh.jpg")))) }
            query("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            close()
        }
        val safety = RestoreSafety(context, live)
        val pending = PendingRestore(context)
        File(pending.importStaging, "photos").mkdirs()
        File(pending.importStaging, "photos/IMG_fresh.jpg").writeText("fresh")
        safety.saveRollbackPoint()
        safety.replaceDatabase(candidate) {
            pending.begin(pending.importStaging, listOf("photos/IMG_fresh.jpg"), RestoreOutcome())
        }
        assertEquals(RestoreOutcome(), pending.finish())
        return safety
    }

    @Test
    fun `после восстановления фото прежних данных не остаются в хранилище`() {
        restoreOther()
        assertEquals(listOf("IMG_both.jpg", "IMG_fresh.jpg"), storage())
    }

    @Test
    fun `откат возвращает фото, даже удалённые после восстановления`() {
        val safety = restoreOther()
        assertTrue(FileHelper.deleteFile(File(context.filesDir, "photos/IMG_both.jpg").path))
        assertTrue(FileHelper.deleteFile(File(context.filesDir, "photos/IMG_fresh.jpg").path))
        assertEquals(emptyList<String>(), storage())

        assertEquals(RestoreOutcome(missing = 0), safety.rollback())
        assertEquals(listOf("IMG_both.jpg", "IMG_old.jpg"), storage())
        assertEquals("IMG_old.jpg", File(context.filesDir, "photos/IMG_old.jpg").readText())
        assertNull(safety.rollbackPointTime())
        assertFalse(File(context.filesDir, "restore_rollback").exists())
    }

    @Test
    fun `откат считает фото, которых уже не вернуть`() {
        val safety = restoreOther()
        File(context.filesDir, "photos/IMG_both.jpg").delete()
        assertEquals(1, safety.rollback().missing)
    }

    @Test
    fun `отложенные фото находит следующее восстановление`() {
        val safety = restoreOther()
        val again = context.getDatabasePath("again.db")
        room("again.db").apply {
            runBlocking { carDao().insertCar(car(listOf(File(context.filesDir, "photos/IMG_old.jpg")))) }
            query("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            close()
        }
        safety.returnMediaFor(again)
        assertTrue(storage().contains("IMG_old.jpg"))
    }

    @Test
    fun `без точки отката файлы удаляются по-настоящему, а база фото не теряет`() {
        val file = photo("IMG_x.jpg")
        assertTrue(FileHelper.deleteFile(file.path))
        assertFalse(file.exists())
        assertFalse(File(context.filesDir, "restore_rollback").exists())
        assertEquals(
            setOf("photos/IMG_1.jpg", "documents/DOC_2.pdf"),
            MediaReferences.inText("""["/data/user/0/com.carlog/files/photos/IMG_1.jpg","/a/files/documents/DOC_2.pdf"]""").toSet()
        )
    }

    // endregion
}
