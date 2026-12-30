package com.carlog.data.backup

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ForegroundUpdater
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import com.carlog.R
import com.carlog.presentation.screens.backup.errorReason
import com.carlog.util.FileHelper
import com.google.common.util.concurrent.ListenableFuture
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** BUG-056, 057, 062, 065, 066 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class BackupLastBugsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun api(code: Int) = YandexDiskApi("t", OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body("{}".toResponseBody()).build()
    }.build())

    @Test
    fun `папки на Диске ещё нет — копий нет, а не ошибка`() {
        assertTrue(api(404).listBackups().isEmpty())
        assertTrue(api(404).listMediaNames().isEmpty())
        assertEquals(503, runCatching { api(503).listBackups() }.exceptionOrNull()?.yandexHttpCode)
    }

    @Test
    fun `причина сбоя восстановления — без технического текста`() {
        fun reason(e: Throwable) = errorReason(context, e)
        val server = BackupNetworkException(BackupPhase.LIST, "cloud-api.yandex.net", YandexDiskException(503, "{}"))
        assertEquals(context.getString(R.string.backup_error_server), reason(server))
        assertEquals(context.getString(R.string.backup_error_device_full), reason(IOException("ENOSPC")))
        assertEquals("файл не прочитался, интернет ни при чём",
            context.getString(R.string.restore_unknown_error), reason(IOException("open failed")))
        assertEquals("текст про создание копии здесь не к месту",
            context.getString(R.string.restore_unknown_error), reason(IllegalStateException("x")))
    }

    @Test
    fun `переключение Wi-Fi меняет условие у ждущей копии`() {
        val id = UUID.randomUUID()
        val waiting = mockk<WorkInfo> {
            every { this@mockk.id } returns id
            every { state } returns WorkInfo.State.ENQUEUED
            every { initialDelayMillis } returns 300_000
        }
        val done = mockk<WorkInfo> { every { state } returns WorkInfo.State.SUCCEEDED }
        val infos = mockk<ListenableFuture<List<WorkInfo>>> {
            every { addListener(any(), any()) } answers { firstArg<Runnable>().run() }
            every { get() } returns listOf(done, waiting)
        }
        val updated = mutableListOf<WorkRequest>()
        val manager = mockk<WorkManager>(relaxed = true) {
            every { getWorkInfosForUniqueWork(BackupScheduler.BACKUP_WORK_NAME) } returns infos
            every { updateWork(capture(updated)) } returns mockk(relaxed = true)
        }
        mockkStatic(WorkManager::class)
        try {
            every { WorkManager.getInstance(any()) } returns manager
            context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)
                .edit().putBoolean(BackupPrefs.KEY_WIFI_ONLY, true).commit()

            BackupScheduler(context, YandexAuthManager(context)).applyNetworkSetting()
        } finally {
            unmockkStatic(WorkManager::class)
        }
        assertEquals(listOf(id), updated.map { it.id })
        assertEquals(NetworkType.UNMETERED, updated.single().workSpec.constraints.requiredNetworkType)
        assertEquals(300_000, updated.single().workSpec.initialDelay)
    }

    @Test
    fun `остановленная копия не оставляет уведомления о ходе`() {
        val notifications = context.getSystemService(NotificationManager::class.java)
        var shownWhileRunning = 0
        val manager = mockk<CloudBackupManager> {
            coEvery { createBackup(any(), any()) } coAnswers {
                secondArg<(BackupProgress) -> Unit>()(BackupProgress.UploadingSnapshot)
                shownWhileRunning = notifications.activeNotifications.size
                throw CancellationException("система остановила задачу")
            }
        }
        val params = mockk<WorkerParameters>(relaxed = true) {
            every { foregroundUpdater } returns ForegroundUpdater { _, _, _ -> throw IllegalStateException("из фона нельзя") }
        }
        runCatching { runBlocking { ManualBackupWorker(context, params, manager, BackupLogStore(context)).doWork() } }

        assertEquals("условие теста: уведомление было", 1, shownWhileRunning)
        assertEquals(0, notifications.activeNotifications.size)
    }

    @Test
    fun `недописанные фото и PDF не остаются в хранилище`() {
        val broken = object : InputStream() {
            private var left = 5_000
            override fun read(): Int = if (left-- > 0) 1 else throw IOException("обрыв")
        }
        val uri = Uri.parse("content://x/1")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { broken }

        assertNull(FileHelper.saveDocumentToInternalStorage(context, uri))

        // Сжать не вышло (первое открытие), копия оригинала оборвалась (второе)
        var opened = 0
        val photo = Uri.parse("content://x/2")
        shadowOf(context.contentResolver).registerInputStreamSupplier(photo) {
            if (opened++ == 0) error("не открылся") else object : InputStream() {
                private var left = 5_000
                override fun read(): Int = if (left-- > 0) 1 else throw IOException("обрыв")
            }
        }
        assertNull(FileHelper.saveImageToInternalStorage(context, photo))
        assertEquals("условие теста: дошли до копирования", 2, opened)

        listOf("documents", "photos").forEach {
            assertEquals(it, 0, File(context.filesDir, it).listFiles().orEmpty().size)
        }
    }

    /** BUG-085: файл сразу писался под настоящим именем, и копия на Диск могла забрать обрезок */
    @Test
    fun `пока PDF дописывается, под настоящим именем его нет`() {
        val dir = File(context.filesDir, "documents")
        val namesWhileWriting = mutableListOf<String>()
        val slow = object : InputStream() {
            private var left = 20_000
            override fun read(): Int {
                if (left == 5_000) namesWhileWriting += dir.list().orEmpty()
                return if (left-- > 0) 1 else -1
            }
        }
        val uri = Uri.parse("content://x/3")
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { slow }

        val path = FileHelper.saveDocumentToInternalStorage(context, uri)!!

        assertEquals(1, namesWhileWriting.size)
        assertTrue(namesWhileWriting.single(), namesWhileWriting.single().endsWith(PART_SUFFIX))
        assertEquals(listOf(File(path).name), dir.list().orEmpty().toList())
        assertEquals(20_000L, File(path).length())
        assertTrue(path.endsWith(".pdf"))

        val copy = FileHelper.copyFile(path)!!
        assertEquals(20_000L, File(copy).length())
        assertEquals(setOf(File(path).name, File(copy).name), dir.list().orEmpty().toSet())
    }

    @Test
    fun `время заливки фото читается из листинга Диска`() {
        val body = """{"_embedded":{"total":2,"items":[
            {"name":"a.jpg","modified":"2026-12-23T10:00:00+00:00"},{"name":"b.jpg"}]}}"""
        val api = YandexDiskApi("t", OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("")
                .body(body.toResponseBody()).build()
        }.build())
        assertEquals(
            listOf(RemoteMedia("a.jpg", java.time.Instant.parse("2026-12-23T10:00:00Z").toEpochMilli()), RemoteMedia("b.jpg", 0)),
            api.listMedia()
        )
    }

    @Test
    fun `автокопия не повторяет только что сделанную ручную`() {
        val prefs = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(BackupPrefs.KEY_AUTO_BACKUP, true)
            .putLong(BackupPrefs.KEY_LAST_CHANGE, 100).putLong(BackupPrefs.KEY_LAST_BACKUP, 200).commit()
        val manager = mockk<CloudBackupManager> { coEvery { createBackup(any(), any()) } returns Result.failure(IOException("x")) }
        val params = mockk<WorkerParameters>(relaxed = true) {
            every { foregroundUpdater } returns ForegroundUpdater { _, _, _ -> throw IllegalStateException("из фона нельзя") }
        }
        fun run() = runBlocking { AutoBackupWorker(context, params, manager, BackupLogStore(context)).doWork() }

        assertEquals(androidx.work.ListenableWorker.Result.success(), run())
        io.mockk.coVerify(exactly = 0) { manager.createBackup(any(), any()) }

        prefs.edit().putLong(BackupPrefs.KEY_LAST_CHANGE, 300).commit()
        run()
        io.mockk.coVerify(exactly = 1) { manager.createBackup(any(), any()) }
    }

    @Test
    fun `кончилось место на Диске — файл не заливается трижды`() {
        var puts = 0
        val api = YandexDiskApi("t", OkHttpClient.Builder().addInterceptor { chain ->
            val put = chain.request().method == "PUT"
            if (put) puts++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (put) 507 else 200).message("")
                .body("{\"href\":\"https://uploader1.disk.yandex.net/x\"}".toResponseBody()).build()
        }.build())
        assertEquals(507, runCatching { api.uploadText("/a.txt", "a") }.exceptionOrNull()?.yandexHttpCode)
        assertEquals(1, puts)
    }

    @Test
    fun `импорт ждёт, пока идёт копия`() = runBlocking {
        val safety = mockk<RestoreSafety>(relaxed = true)
        val import = com.carlog.util.DatabaseBackup(context, safety, PendingRestore(context))
        BackupLock.mutex.lock()
        val job = launch(kotlinx.coroutines.Dispatchers.IO) { import.importFromJson("не архив".byteInputStream()) }
        io.mockk.verify(timeout = 5_000) { safety.verify(any()) }
        kotlinx.coroutines.delay(200)
        io.mockk.verify(exactly = 0) { safety.replaceDatabase(any(), any()) }
        BackupLock.mutex.unlock()
        job.join()
        io.mockk.verify(exactly = 1) { safety.replaceDatabase(any(), any()) }
    }
}
