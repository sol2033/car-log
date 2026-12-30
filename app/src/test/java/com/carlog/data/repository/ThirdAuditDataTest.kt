package com.carlog.data.repository

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.data.backup.MediaStaging
import com.carlog.data.backup.PendingRestore
import com.carlog.data.backup.RestoreKind
import com.carlog.data.backup.RestoreOutcome
import com.carlog.data.backup.RestoreRejectedException
import com.carlog.data.backup.RestoreRejection
import com.carlog.data.backup.RestoreRunner
import com.carlog.data.backup.RestoreSafety
import com.carlog.data.backup.RestoreState
import com.carlog.data.integrity.DataIntegrityChecker
import com.carlog.data.integrity.IntegrityFinding
import com.carlog.data.local.CarLogDatabase
import com.carlog.domain.model.DocumentTypes
import com.carlog.domain.model.MaintenanceType
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.DatabaseBackup
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Записи и файлы третьей проверки на настоящей базе: BUG-122, 125, 128, 129, 131 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ThirdAuditDataTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, CarLogDatabase::class.java).allowMainThreadQueries().build()
    private val day = LocalDate.of(2025, 5, 1)

    private val parts = PartRepository(db.partDao(), db.breakdownDao(), db.accidentDao(), db.consumableDao(), ImmediateTransaction)
    private val documents = CarDocumentRepository(db.carDocumentDao(), ImmediateTransaction)
    private val checker = DataIntegrityChecker(
        db.carDao(), db.partDao(), db.breakdownDao(), db.accidentDao(), db.consumableDao(), ImmediateTransaction
    )

    @Before
    fun setUp() = runBlocking {
        db.carDao().insertCar(StatsFixtures.car())
        Unit
    }

    @After
    fun tearDown() = db.close()

    // region BUG-148

    @Test
    fun `сбой прижатия записей откатывает и пробег в карточке машины`() = runBlocking {
        val expenses = mockk<com.carlog.data.local.dao.ExpenseDao>(relaxed = true) {
            io.mockk.coEvery { clampMileageTo(any(), any(), any()) } throws IllegalStateException("disk full")
        }
        fun cars(expenseDao: com.carlog.data.local.dao.ExpenseDao) = CarRepository(
            db.carDao(), db.breakdownDao(), db.refuelingDao(), db.consumableDao(), db.partDao(), db.accidentDao(),
            expenseDao, db.carDocumentDao(), db.oilTopUpDao(), db.fineDao(), db.wheelDao(), com.carlog.data.local.RoomDbTransaction(db)
        )
        db.partDao().insertPart(StatsFixtures.part(1, day, 1.0, mileage = 75_000))
        val lowered = StatsFixtures.car().copy(currentMileage = 70_000, brand = "ВАЗ")

        assertTrue(runCatching { cars(expenses).updateCarLoweringMileage(lowered) }.isFailure)
        assertEquals(80_000, db.carDao().getCarByIdOnce(1)!!.currentMileage)
        assertEquals("Lada", db.carDao().getCarByIdOnce(1)!!.brand)
        assertEquals(75_000, db.partDao().getPartById(1).first()!!.installMileage)

        cars(db.expenseDao()).updateCarLoweringMileage(lowered)
        assertEquals(70_000, db.carDao().getCarByIdOnce(1)!!.currentMileage)
        assertEquals("ВАЗ", db.carDao().getCarByIdOnce(1)!!.brand)
        assertEquals(70_000, db.partDao().getPartById(1).first()!!.installMileage)
    }

    // endregion

    // region BUG-122

    @Test
    fun `цена запчасти на её экране сдвигает стоимость ДТП`() = runBlocking {
        val part = StatsFixtures.part(1, day, 10_000.0)
        db.partDao().insertPart(part)
        db.accidentDao().insertAccident(StatsFixtures.accident(5, day, 15_000.0, partIds = listOf(1)))
        db.accidentDao().insertAccident(StatsFixtures.accident(6, day, 7_000.0))

        parts.updatePartFromCard(part.copy(price = 20_000.0))

        assertEquals(20_000.0, db.partDao().getPartById(1).first()!!.price, 0.001)
        assertEquals("работы за 5 000 на месте", 25_000.0, db.accidentDao().getAccidentById(5).first()!!.repairCost!!, 0.001)
        assertEquals("чужое ДТП не тронуто", 7_000.0, db.accidentDao().getAccidentById(6).first()!!.repairCost!!, 0.001)
    }

    /** Ремонт: запчасть 5 000 + расходник 500 + работа 2 000 */
    private suspend fun repairWithPart() {
        db.partDao().insertPart(StatsFixtures.part(1, day, 5_000.0))
        db.consumableDao().insertConsumable(StatsFixtures.consumable(2, day, 500.0, linkedMaintenanceId = 7))
        db.breakdownDao().insertBreakdown(
            StatsFixtures.breakdown(7, day, 5_500.0, partIds = listOf(1))
                .copy(linkedConsumableIds = listOf(2), serviceCost = 2_000.0, totalCost = 7_500.0)
        )
        db.breakdownDao().insertBreakdown(StatsFixtures.breakdown(8, day, 900.0))
    }

    private suspend fun changePrice(price: Double) =
        parts.updatePartFromCard(db.partDao().getPartById(1).first()!!.copy(price = price))

    private suspend fun repairCosts() =
        db.breakdownDao().getBreakdownById(7).first()!!.let { Triple(it.partsCost, it.serviceCost, it.totalCost) }

    @Test
    fun `цена запчасти меняет стоимость её ремонта в обе стороны, работы те же`() = runBlocking {
        repairWithPart()
        changePrice(3_000.0)
        assertEquals(Triple(3_500.0, 2_000.0, 5_500.0), repairCosts())
        assertEquals("чужое событие не тронуто", 900.0, db.breakdownDao().getBreakdownById(8).first()!!.partsCost, 0.001)

        changePrice(8_000.0)
        assertEquals(Triple(8_500.0, 2_000.0, 10_500.0), repairCosts())
    }

    @Test
    fun `правка карточки без смены цены стоимость ремонта не трогает`() = runBlocking {
        repairWithPart()
        parts.updatePartFromCard(db.partDao().getPartById(1).first()!!.copy(name = "Другое имя", updatedAt = 99))
        assertEquals(Triple(5_500.0, 2_000.0, 7_500.0), repairCosts())
    }

    @Test
    fun `ремонт, отставший от цен раньше, не становится дешевле своих позиций`() = runBlocking {
        repairWithPart()
        db.partDao().updatePart(db.partDao().getPartById(1).first()!!.copy(price = 9_000.0)) // так было до правки
        changePrice(6_000.0)
        assertEquals(Triple(6_500.0, 2_000.0, 8_500.0), repairCosts())
    }

    // endregion

    // region BUG-125

    private suspend fun link(type: MaintenanceType = MaintenanceType.MODIFICATION, partsCost: Double = 5_000.0) {
        db.partDao().insertPart(StatsFixtures.part(1, day, 1_000.0))
        db.consumableDao().insertConsumable(StatsFixtures.consumable(2, day, 500.0, linkedMaintenanceId = 7))
        db.breakdownDao().insertBreakdown(
            StatsFixtures.breakdown(7, day, partsCost, type = type).copy(linkedConsumableIds = listOf(2))
        )
        val finding = checker.scan().filterIsInstance<IntegrityFinding.UnlinkedPart>().single()
        checker.linkPartToEvent(1, finding.candidates.single(), "Прочие запчасти")
    }

    @Test
    fun `остаток общей суммы становится позицией события`() = runBlocking {
        link()
        val event = db.breakdownDao().getBreakdownById(7).first()!!
        val rest = db.partDao().getPartsByCarId(1).first().single { it.id != 1L }

        assertEquals(listOf(1L, rest.id), event.installedPartIds)
        assertEquals(5_000.0, event.partsCost, 0.001)
        assertEquals("без расходника и привязанной", 3_500.0, rest.price, 0.001)
        assertEquals("Прочие запчасти", rest.name)
        assertEquals("категория статистики прежняя", MaintenanceType.MODIFICATION.name, rest.maintenanceType)
        assertEquals(false, rest.showInPartsList)
        assertTrue("расхождения нет", checker.scan().isEmpty())
    }

    /** BUG-189: «Прочие запчасти» уже включают вторую привязанную запчасть */
    @Test
    fun `вторая привязанная запчасть вычитается из остатка`() = runBlocking {
        link()
        suspend fun linkNext(id: Long, price: Double) {
            db.partDao().insertPart(StatsFixtures.part(id, day, price))
            val finding = checker.scan().filterIsInstance<IntegrityFinding.UnlinkedPart>().single()
            // Язык приложения успели сменить
            checker.linkPartToEvent(id, finding.candidates.single(), "Other parts")
        }
        suspend fun positions() = db.breakdownDao().getBreakdownById(7).first()!!.installedPartIds.orEmpty()
            .map { db.partDao().getPartById(it).first()!!.price }

        linkNext(20, 1_200.0)
        assertEquals(setOf(1_000.0, 2_300.0, 1_200.0), positions().toSet())
        assertTrue("расхождения нет", checker.scan().isEmpty())

        linkNext(21, 2_300.0)
        assertEquals("остаток исчерпан и удалён", listOf(1_000.0, 1_200.0, 2_300.0), positions())
        assertEquals(3, db.partDao().getPartsByCarId(1).first().size)
        assertTrue(checker.scan().isEmpty())
    }

    @Test
    fun `остатка нет — лишней позиции нет`() = runBlocking {
        link(partsCost = 1_500.0)
        assertEquals(listOf(1L), db.breakdownDao().getBreakdownById(7).first()!!.installedPartIds)
        assertEquals(1, db.partDao().getPartsByCarId(1).first().size)
    }

    // endregion

    // region BUG-131

    @Test
    fun `архивный документ снова действует, а его место уступает нынешний`() = runBlocking {
        val archived = StatsFixtures.document(1, day, 100.0).copy(isActive = false)
        db.carDocumentDao().insertDocument(archived)
        db.carDocumentDao().insertDocument(StatsFixtures.document(2, day, 100.0))
        db.carDocumentDao().insertDocument(StatsFixtures.document(3, day, 100.0).copy(type = DocumentTypes.KASKO))

        documents.activate(archived)

        assertEquals(setOf(1L, 3L), documents.getActiveDocuments(1).first().map { it.id }.toSet())
    }

    @Test
    fun `«Другое» — разные документы, соседа не вытесняют`() = runBlocking {
        val archived = StatsFixtures.document(1, day, 100.0).copy(isActive = false, type = DocumentTypes.OTHER)
        db.carDocumentDao().insertDocument(archived)
        db.carDocumentDao().insertDocument(StatsFixtures.document(2, day, 100.0).copy(type = DocumentTypes.OTHER))
        documents.activate(archived)
        assertEquals(2, documents.getActiveDocuments(1).first().size)
    }

    // endregion

    // region BUG-128

    /** Снимок, как он лежит на Диске: база и опись, без самих вложений */
    private fun snapshot() = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use {
            it.putNextEntry(ZipEntry("car_log_database.db")); it.write(ByteArray(50)); it.closeEntry()
            it.putNextEntry(ZipEntry("manifest.txt"))
            it.write("carlog-backup-v2\nphotos/IMG_1.jpg\ndocuments/DOC_1.pdf\n".toByteArray()); it.closeEntry()
        }
    }.toByteArray()

    private val safety = mockk<RestoreSafety>(relaxed = true) {
        every { replaceDatabase(any(), any()) } answers { secondArg<() -> Unit>()() }
    }

    private fun import(allowDamaged: Boolean = false) = runBlocking {
        DatabaseBackup(context, safety, PendingRestore(context)).importFromJson(snapshot().inputStream(), allowDamaged)
    }

    @Test
    fun `снимок с Диска без фото — предупреждение до подмены базы`() {
        val error = import().exceptionOrNull() as RestoreRejectedException
        assertEquals(RestoreRejection.MEDIA_NOT_IN_ARCHIVE, error.reason)
        assertEquals(2, error.missingMedia)
        verify(exactly = 0) { safety.replaceDatabase(any(), any()) }

        assertEquals("согласился — потери названы", RestoreOutcome(missing = 2), import(allowDamaged = true).getOrThrow())
    }

    @Test
    fun `фото снимка уже на устройстве — спрашивать не о чем`() {
        val files = listOf("photos/IMG_1.jpg", "documents/DOC_1.pdf").map { File(context.filesDir, it) }
        files.forEach { it.parentFile?.mkdirs(); it.writeText("файл") }
        assertEquals(RestoreOutcome(), import().getOrThrow())
        assertTrue(files.all { it.exists() })
        assertTrue(files.none { MediaStaging.isAbsent(context.filesDir, "photos/${it.name}") && it.extension == "jpg" })
    }

    @Test
    fun `о снимке без фото спрашивают, как о повреждённом архиве`() {
        val runner = RestoreRunner(CoroutineScope(Dispatchers.Unconfined), { false }) { _, _ -> }
        fun failed(reason: RestoreRejection): RestoreState.Failed {
            runner.consumeFailure()
            runner.start(RestoreKind.IMPORT, salvage = { Result.success(Unit) }) {
                Result.failure(RestoreRejectedException(reason, missingMedia = 2))
            }
            return runner.state.value as RestoreState.Failed
        }
        failed(RestoreRejection.MEDIA_NOT_IN_ARCHIVE).let { assertNotNull(it.salvage); assertEquals(2, it.mediaElsewhere) }
        failed(RestoreRejection.ARCHIVE_DAMAGED).let { assertNotNull(it.salvage); assertNull(it.mediaElsewhere) }
        assertNull(failed(RestoreRejection.CORRUPT).salvage)
    }

    // endregion

    /** BUG-129: вместе с настоящей схемой — все столбцы с вложениями и файл в режиме WAL */
    @Test
    fun `копия из другого профиля ссылается на хранилище этого`() {
        val elsewhere = "/data/user/10/com.carlog/files"
        val here = context.filesDir.absolutePath
        val name = "other_profile.db"
        val other = Room.databaseBuilder(context, CarLogDatabase::class.java, name).allowMainThreadQueries()
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).build()
        runBlocking {
            other.carDao().insertCar(
                StatsFixtures.car().copy(mainPhotoPath = "$elsewhere/photos/A.jpg", photosPaths = listOf("$elsewhere/photos/A.jpg", "content://x/1"))
            )
            other.partDao().insertPart(StatsFixtures.part(1, day, 1.0).copy(photosPaths = listOf("$elsewhere/documents/B.pdf")))
            other.breakdownDao().insertBreakdown(StatsFixtures.breakdown(1, day, 1.0).copy(photosPaths = listOf("$elsewhere/photos/C.jpg")))
            other.accidentDao().insertAccident(
                StatsFixtures.accident(1, day, 1.0).copy(photosPaths = listOf("$elsewhere/photos/D.jpg"), documentPath = "$elsewhere/documents/E.pdf")
            )
            other.carDocumentDao().insertDocument(StatsFixtures.document(1, day, 1.0).copy(photoPath = "$elsewhere/photos/F.jpg"))
            other.fineDao().insertFine(StatsFixtures.fine(1, day, 1.0, true).copy(photosPaths = listOf("$elsewhere/photos/G.jpg")))
        }
        other.query("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
        other.close()
        val candidate = context.getDatabasePath(name)

        RestoreSafety(context, db).rebaseMediaPaths(candidate)

        assertEquals("журнала рядом нет: подменяется один файл", listOf(name),
            candidate.parentFile!!.list()!!.filter { it.startsWith(name) })
        val stored = SQLiteDatabase.openDatabase(candidate.path, null, SQLiteDatabase.OPEN_READONLY).use { raw ->
            listOf(
                "SELECT mainPhotoPath || photosPaths FROM cars", "SELECT photosPaths FROM parts",
                "SELECT photosPaths FROM breakdowns", "SELECT documentPath || photosPaths FROM accidents",
                "SELECT photoPath FROM documents", "SELECT photosPaths FROM fines"
            ).map { sql -> raw.rawQuery(sql, null).use { it.moveToFirst(); it.getString(0) } }
        }
        assertTrue(stored.toString(), stored.none { elsewhere in it } && stored.all { here in it })
        assertTrue("чужая ссылка цела", "content://x/1" in stored[0])
    }
}
