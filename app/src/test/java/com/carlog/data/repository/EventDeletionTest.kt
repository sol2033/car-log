package com.carlog.data.repository

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.data.local.CarLogDatabase
import com.carlog.presentation.screens.statistics.StatsFixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/** Удаление событий и их расходников на настоящей базе (BUG-012, BUG-013) */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class EventDeletionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, CarLogDatabase::class.java).allowMainThreadQueries().build()
    private val day = LocalDate.of(2025, 5, 1)

    private val breakdowns = BreakdownRepository(
        db.breakdownDao(), db.consumableDao(), db.partDao(), db.accidentDao(), ImmediateTransaction
    )
    private val accidents = AccidentRepository(db.accidentDao(), db.breakdownDao(), db.partDao(), ImmediateTransaction)
    private val consumables = ConsumableRepository(
        db.consumableDao(), db.breakdownDao(), db.partDao(), db.wheelDao(), ImmediateTransaction
    )

    private fun part(id: Long, price: Double = 1_000.0) = StatsFixtures.part(id, day, price)
    private fun partIds() = runBlocking { db.partDao().getPartsByCarId(1).first() }.map { it.id }.toSet()
    private fun event(id: Long) = runBlocking { db.breakdownDao().getBreakdownById(id).first() }

    @Before
    fun setUp() = runBlocking {
        db.carDao().insertCar(StatsFixtures.car())
        Unit
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `запчасти ДТП остаются, если их не просили удалить`() = runBlocking {
        db.partDao().insertPart(part(1))
        val accident = StatsFixtures.accident(5, day, 1_000.0, partIds = listOf(1))
        db.accidentDao().insertAccident(accident)

        assertEquals(listOf(1L), accidents.deletePlan(accident).parts.map { it.id })
        accidents.deleteAccident(accident)

        assertEquals(setOf(1L), partIds())
        assertNull(db.accidentDao().getAccidentById(5).first())
    }

    /** Запчасть другого события — часть его стоимости, удалять её нельзя */
    @Test
    fun `вместе с событием удаляются только его запчасти и их фото`() = runBlocking {
        val photo = File.createTempFile("part", ".jpg").apply { deleteOnExit() }
        db.partDao().insertPart(part(1).copy(photosPaths = listOf(photo.absolutePath), breakdownMileage = 70_000))
        db.partDao().insertPart(part(2))
        db.partDao().insertPart(part(3))
        val removed = StatsFixtures.breakdown(7, day, 2_000.0, partIds = listOf(1, 2))
        db.breakdownDao().insertBreakdown(removed)
        db.accidentDao().insertAccident(StatsFixtures.accident(5, day, 1_000.0, partIds = listOf(2)))

        assertEquals(listOf(1L), breakdowns.deletePlan(removed).parts.map { it.id })
        val mileage = breakdowns.deleteBreakdown(removed, deleteParts = true)

        assertEquals(setOf(2L, 3L), partIds())
        assertFalse("фото запчасти удалено", photo.exists())
        assertEquals("пробег машины пересчитывается и по поломке запчасти", 70_000, mileage)
    }

    @Test
    fun `удаление расходника вычитает его из ТО и убирает ссылку`() = runBlocking {
        val oil = StatsFixtures.consumable(1, day, 5_000.0, linkedMaintenanceId = 7)
        val filter = StatsFixtures.consumable(2, day, 700.0, linkedMaintenanceId = 7)
        db.consumableDao().insertConsumable(oil)
        db.consumableDao().insertConsumable(filter)
        db.breakdownDao().insertBreakdown(
            StatsFixtures.breakdown(7, day, 5_700.0, serviceCost = 2_000.0).copy(linkedConsumableIds = listOf(1, 2))
        )

        consumables.deleteConsumable(oil, restorePredecessor = false)
        event(7)!!.let {
            assertEquals(listOf(2L), it.linkedConsumableIds)
            assertEquals(700.0, it.partsCost, 0.001)
            assertEquals("работа осталась", 2_700.0, it.totalCost, 0.001)
        }

        consumables.deleteConsumable(filter, restorePredecessor = false)
        event(7)!!.let {
            assertTrue(it.linkedConsumableIds.isNullOrEmpty())
            assertEquals(0.0, it.partsCost, 0.001)
            assertEquals(2_000.0, it.totalCost, 0.001)
        }
    }

    /** Цену подняли на экране расходника, ТО не пересохраняли: чужие деньги не вычитаются */
    @Test
    fun `подорожавший расходник не съедает стоимость остальных позиций`() = runBlocking {
        val oil = StatsFixtures.consumable(1, day, 9_000.0, linkedMaintenanceId = 7)
        db.partDao().insertPart(part(1, price = 700.0))
        db.consumableDao().insertConsumable(oil)
        db.breakdownDao().insertBreakdown(
            StatsFixtures.breakdown(7, day, 5_700.0, serviceCost = 300.0, partIds = listOf(1))
                .copy(linkedConsumableIds = listOf(1))
        )

        consumables.deleteConsumable(oil, restorePredecessor = false)

        assertEquals(700.0, event(7)!!.partsCost, 0.001)
        assertEquals(1_000.0, event(7)!!.totalCost, 0.001)
    }

    private fun link(id: Long, at: Int, until: Int?) = StatsFixtures.consumable(id, day, 100.0).copy(
        installationMileage = at, installationDate = at.toLong(),
        replacementMileage = until, replacementDate = until?.toLong(), isActive = until == null
    )

    private fun replacedAt(id: Long) =
        runBlocking { db.consumableDao().getConsumableById(id).first() }?.replacementMileage

    /** BUG-040, BUG-044 */
    @Test
    fun `ТО из середины цепочки — замена перевешена, пробег замены учтён`() = runBlocking {
        val middle = link(2, 20_000, 30_000).copy(linkedMaintenanceId = 7)
        listOf(link(1, 10_000, 20_000), middle, link(3, 30_000, null)).forEach { db.consumableDao().insertConsumable(it) }
        val event = StatsFixtures.breakdown(7, day, 100.0, mileage = 20_000).copy(linkedConsumableIds = listOf(2))
        db.breakdownDao().insertBreakdown(event)

        val mileage = breakdowns.deleteBreakdown(event)

        assertEquals(30_000, replacedAt(1))
        assertEquals("замена удалённого расходника могла держать пробег машины", 30_000, mileage)
    }

    @Test
    fun `расходник из середины цепочки удалён со своего экрана`() = runBlocking {
        val middle = link(2, 20_000, 30_000)
        listOf(link(1, 10_000, 20_000), middle, link(3, 30_000, null)).forEach { db.consumableDao().insertConsumable(it) }

        consumables.deleteConsumable(middle, restorePredecessor = false)

        assertEquals(30_000, replacedAt(1))
    }

    /** BUG-045: пробег установки оказался больше пробега поломки */
    @Test
    fun `ресурс сломанной запчасти не бывает отрицательным`() = runBlocking {
        val dao = db.partDao()
        dao.insertPart(part(1).copy(installMileage = 60_000, breakdownMileage = 50_000, mileageDriven = 5))
        dao.insertPart(part(2).copy(installMileage = 40_000, breakdownMileage = 50_000, mileageDriven = 5))

        dao.refreshMileageDriven(1, 99)

        val driven = dao.getPartsByCarId(1).first().associate { it.id to it.mileageDriven }
        assertEquals(mapOf(1L to 0, 2L to 10_000), driven)
    }

    /** BUG-073: масло подешевело на своём экране, а ТО стоило по-прежнему */
    @Test
    fun `новая цена расходника сдвигает стоимость его ТО`() = runBlocking {
        val oil = StatsFixtures.consumable(1, day, 5_000.0, linkedMaintenanceId = 7)
        db.consumableDao().insertConsumable(oil)
        db.breakdownDao().insertBreakdown(
            StatsFixtures.breakdown(7, day, 5_700.0, serviceCost = 2_000.0).copy(linkedConsumableIds = listOf(1))
        )
        suspend fun reprice(from: Double, to: Double) {
            val updated = oil.copy(cost = to)
            consumables.updateConsumable(updated)
            consumables.applyCostChangeToEvent(oil.copy(cost = from), updated)
        }

        reprice(5_000.0, 3_000.0)
        assertEquals("700 общей суммой остались", 3_700.0, event(7)!!.partsCost, 0.001)
        assertEquals(5_700.0, event(7)!!.totalCost, 0.001)

        reprice(3_000.0, 4_000.0)
        assertEquals(4_700.0, event(7)!!.partsCost, 0.001)
        assertEquals(6_700.0, event(7)!!.totalCost, 0.001)
    }

    /** Цену подняли ещё старой версией, и ТО от неё отстало: ниже позиций не опускаем */
    @Test
    fun `отставшее ТО после правки цены догоняет свои позиции`() = runBlocking {
        val oil = StatsFixtures.consumable(1, day, 9_000.0, linkedMaintenanceId = 7)
        db.consumableDao().insertConsumable(oil)
        db.breakdownDao().insertBreakdown(
            StatsFixtures.breakdown(7, day, 5_000.0).copy(linkedConsumableIds = listOf(1))
        )
        val updated = oil.copy(cost = 8_000.0)
        consumables.updateConsumable(updated)
        consumables.applyCostChangeToEvent(oil, updated)

        assertEquals(8_000.0, event(7)!!.partsCost, 0.001)
        assertEquals(8_000.0, event(7)!!.totalCost, 0.001)
    }

    /** BUG-072 */
    @Test
    fun `запчасть события отличается от отдельной`() = runBlocking {
        val parts = PartRepository(db.partDao(), db.breakdownDao(), db.accidentDao(), db.consumableDao(), ImmediateTransaction)
        (1L..3L).forEach { db.partDao().insertPart(part(it)) }
        db.breakdownDao().insertBreakdown(StatsFixtures.breakdown(7, day, 1_000.0, partIds = listOf(1)))
        db.accidentDao().insertAccident(StatsFixtures.accident(5, day, 1_000.0, partIds = listOf(2)))

        assertEquals(listOf(true, true, false), (1L..3L).map { parts.isPartOfEvent(part(it)) })
    }
}
