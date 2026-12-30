package com.carlog.data.repository

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.data.local.CarLogDatabase
import com.carlog.data.local.MIGRATION_32_33
import com.carlog.data.local.MIGRATION_33_34
import com.carlog.data.local.RoomDbTransaction
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.ConsumableChainRepair
import com.carlog.domain.model.TreadMeasurement
import com.carlog.domain.model.WheelData
import com.carlog.domain.model.WheelItem
import com.carlog.domain.model.WheelItemInput
import com.carlog.domain.model.WheelKind
import com.carlog.domain.model.WheelPosition
import com.carlog.domain.model.WheelRules
import com.carlog.domain.model.WheelSeason
import com.carlog.domain.model.WheelSet
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.UserMessageException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/** Колёса на настоящей базе: всё, что меняет несколько таблиц сразу, и переход 32 → 33 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class WheelRepositoryTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, CarLogDatabase::class.java).allowMainThreadQueries().build()
    private val repository = WheelRepository(db.wheelDao(), RoomDbTransaction(db))
    private val spring = StatsFixtures.at(LocalDate.of(2026, 4, 1))
    private val autumn = StatsFixtures.at(LocalDate.of(2026, 11, 1))

    @Before
    fun setUp() = runBlocking { db.carDao().insertCar(StatsFixtures.car()); Unit }

    @After
    fun tearDown() = db.close()

    private fun data(): WheelData = runBlocking { repository.getWheels(1).first() }
    private fun km(item: WheelItem, mileage: Int) = WheelRules.itemKm(data(), item, mileage)
    private fun tires(cost: Double? = 40_000.0) = StatsFixtures.wheel(0, LocalDate.of(2026, 4, 1), cost, setId = null)
    private fun discs() = StatsFixtures.wheel(0, LocalDate.of(2026, 4, 1), 20_000.0, WheelKind.DISC, setId = null)
    private fun newSet(season: WheelSeason) = WheelSet(carId = 1, season = season, createdAt = 0, updatedAt = 0)

    private suspend fun create(season: WheelSeason, items: List<WheelItem>, mount: Pair<Long, Int>? = null, moveDiscs: Boolean = false): WheelSet {
        val id = repository.createSet(newSet(season), items.map { WheelRepository.Draft(it) }, mount, moveDiscs)
        return data().sets.first { it.id == id }
    }

    @Test
    fun `новый зимний комплект сразу встаёт на диски летнего`() = runBlocking {
        val summer = create(WheelSeason.SUMMER, listOf(tires(), discs()), spring to 60_000)
        val winter = create(WheelSeason.WINTER, listOf(tires()), autumn to 70_000, moveDiscs = true)

        assertEquals(winter.id, WheelRules.mountedSet(data())?.id)
        val disc = data().items.single { it.kind == WheelKind.DISC }
        assertEquals(winter.id, disc.setId)
        assertEquals(15_000, km(disc, 75_000))
        assertEquals(10_000, km(WheelRules.itemsOf(data(), summer.id).single(), 75_000))
    }

    @Test
    fun `замена одного колеса делит комплект, у остальных пробег прежний`() = runBlocking {
        val summer = create(WheelSeason.SUMMER, listOf(tires(40_000.0)), spring to 60_000)
        repository.replace(
            summer, WheelKind.TIRE, WheelPosition.REAR_LEFT, listOf(tires(11_000.0).copy(quantity = 1)), false, autumn, 65_000
        )

        val wheels = WheelRules.itemsOf(data(), summer.id)
        assertEquals(WheelPosition.entries, wheels.map { it.position })
        assertEquals(listOf(10_000, 10_000, 5_000, 10_000), wheels.map { km(it, 70_000) })
        val retired = WheelRules.retired(data()).single()
        assertEquals(5_000, km(retired, 70_000))
        assertEquals("деньги за старые остались, новое добавилось", 51_000.0, data().items.sumOf { it.cost ?: 0.0 }, 0.001)
    }

    @Test
    fun `ошибка пробега не оставляет половины изменений`() = runBlocking {
        val summer = create(WheelSeason.SUMMER, listOf(tires()), spring to 60_000)
        val before = data()
        assertThrows(UserMessageException::class.java) {
            runBlocking {
                repository.replace(summer, WheelKind.TIRE, WheelPosition.FRONT_LEFT, listOf(tires().copy(quantity = 1)), false, autumn, 59_000)
            }
        }
        assertEquals("комплект не остался разделённым", before, data())
    }

    @Test
    fun `форма делит комплект на колёса и собирает обратно`() = runBlocking {
        val summer = create(WheelSeason.SUMMER, listOf(tires(100.01)), spring to 60_000)
        val saved = data().items.single()
        repository.addTreads(listOf(TreadMeasurement(carId = 1, itemId = saved.id, date = autumn, mileage = 65_000, depthMm = 7.0)))

        val split = WheelItemInput.split(WheelItemInput.fromSaved(saved)).mapIndexed { i, it -> if (i == 2) it.copy(model = "Другая") else it }
        repository.updateSet(summer, split.map { WheelRepository.Draft(it.toItem(saved, 1, 5), it.splitFrom) })
        val wheels = WheelRules.itemsOf(data(), summer.id)
        assertEquals(listOf(null, null, "Другая", null), wheels.map { it.model })
        assertEquals(100.01, wheels.sumOf { it.cost!! }, 0.0001)
        assertTrue(wheels.all { km(it, 70_000) == 10_000 && WheelRules.lastTread(data(), it.id)?.depthMm == 7.0 })

        repository.updateItems(wheels.map { it.copy(model = null) })
        val same = WheelRules.itemsOf(data(), summer.id)
        val merged = WheelItemInput.merge(same.map(WheelItemInput::fromSaved))
        repository.updateSet(summer, listOf(WheelRepository.Draft(merged.toItem(same.first(), 1, 6))))
        val whole = data().items.single()
        assertNull(whole.position)
        assertEquals(4, whole.quantity)
        assertEquals(100.01, whole.cost!!, 0.0001)
        assertEquals(10_000, km(whole, 70_000))
    }

    @Test
    fun `убранный в историю комплект больше не на машине, удалённый исчезает целиком`() = runBlocking {
        val summer = create(WheelSeason.SUMMER, listOf(tires(), discs()), spring to 60_000)
        repository.retireSet(summer, autumn, 70_000)
        assertNull(WheelRules.mountedSet(data()))
        assertTrue(WheelRules.activeSets(data()).isEmpty())
        assertEquals(listOf(10_000, 10_000), data().items.map { km(it, 90_000) })

        val winter = create(WheelSeason.WINTER, listOf(tires()), autumn to 70_000)
        repository.deleteSet(winter)
        assertEquals(2, data().items.size)
        assertEquals(2, data().usages.size)
    }

    // region BUG-240…245

    @Test
    fun `удаление комплекта не трогает шины, заменённые раньше`() = runBlocking {
        val summer = create(WheelSeason.SUMMER, listOf(tires(20_000.0)), spring to 60_000)
        repository.replace(summer, WheelKind.TIRE, null, listOf(tires(30_000.0)), false, autumn, 70_000)
        repository.deleteSet(summer)
        val left = data().items.single()
        assertEquals(20_000.0, left.cost!!, 0.0)
        assertEquals(10_000, km(left, 90_000))
        assertEquals(listOf(left), WheelRules.retired(data()))
    }

    @Test
    fun `диски, добавленные к стоящему комплекту, не считают пробег до его установки`() = runBlocking {
        val summer = create(WheelSeason.SUMMER, listOf(tires()), spring to 60_000)
        create(WheelSeason.WINTER, listOf(tires()), autumn to 70_000)
        repository.mount(summer, autumn, 80_000, false)
        val saved = WheelRules.itemsOf(data(), summer.id).single()
        repository.updateSet(summer, listOf(WheelRepository.Draft(saved), WheelRepository.Draft(discs())))
        assertEquals(5_000, km(WheelRules.itemsOf(data(), summer.id).single { it.kind == WheelKind.DISC }, 85_000))
    }

    @Test
    fun `исправленная смена исправляет и покупку, сделанную тогда же`() = runBlocking {
        val summer = create(WheelSeason.SUMMER, listOf(tires()), spring to 60_000)
        val new = tires().copy(purchaseDate = autumn, purchaseMileage = 700_000)
        repository.replace(summer, WheelKind.TIRE, null, listOf(new), false, autumn, 700_000)
        repository.editLastSwap(1, autumn, 70_000)
        assertEquals(70_000, WheelRules.itemsOf(data(), summer.id).single().purchaseMileage)
        assertEquals("пробег машины больше ничем не завышен", 70_000, db.wheelDao().getMaxMileage(1))
    }

    @Test
    fun `цена из старой записи делится между колёсами`() {
        val saved = tires(null).copy(id = 5, sourceConsumableId = 7)
        val whole = WheelItemInput.fromSaved(saved, 20_000.0)
        val split = WheelItemInput.split(whole)
        assertEquals(List(4) { 5_000.0 }, split.map { it.recordedCost })
        assertEquals(20_000.0, WheelItemInput.merge(split).recordedCost!!, 0.001)
        assertEquals(5_000.0, WheelItemInput.fromSaved(saved.copy(position = WheelPosition.REAR_LEFT), 20_000.0).recordedCost!!, 0.001)
    }

    @Test
    fun `убранный по ошибке комплект возвращается целиком и его можно поставить`() = runBlocking {
        val summer = create(WheelSeason.SUMMER, listOf(tires(), discs()), spring to 60_000)
        repository.retireSet(summer, autumn, 70_000)
        repository.returnFromHistory(WheelRules.retired(data()).first())
        assertEquals(listOf(summer.id), WheelRules.activeSets(data()).map { it.id })
        assertEquals(2, WheelRules.itemsOf(data(), summer.id).size)
        repository.mount(data().sets.single(), autumn, 75_000, false)
        assertEquals(listOf(15_000, 15_000), data().items.map { km(it, 80_000) })
    }

    @Test
    fun `заменённые шины возвращаются в запас, а не в занятый комплект`() = runBlocking {
        val summer = create(WheelSeason.SUMMER, listOf(tires()), spring to 60_000)
        repository.replace(summer, WheelKind.TIRE, null, listOf(tires()), false, autumn, 70_000)
        repository.returnFromHistory(WheelRules.retired(data()).single())
        assertEquals(1, WheelRules.reserve(data()).size)
        assertEquals(1, WheelRules.itemsOf(data(), summer.id).size)
    }

    // endregion

    // region Старая запись «Шины» и её комплект

    private val consumables = ConsumableRepository(
        db.consumableDao(), db.breakdownDao(), db.partDao(), db.wheelDao(), RoomDbTransaction(db)
    )
    private val summerDay = LocalDate.of(2026, 4, 1)

    /** Как после обновления: запись снята без замены, комплект из неё стоит на машине */
    private suspend fun migrated(cost: Double? = 9_000.0): Pair<Consumable, WheelSet> {
        val old = StatsFixtures.consumable(7, summerDay, cost).copy(
            category = "Шины", installationMileage = 50_000, isActive = false, replacementMileage = null, replacementDate = null
        )
        db.consumableDao().insertConsumable(old)
        repository.addFromOldTires(old, WheelSeason.SUMMER)
        return old to data().sets.single()
    }

    @Test
    fun `правка старой записи двигает установку комплекта`() = runBlocking {
        val (old, set) = migrated()
        assertEquals(set.id, WheelRules.mountedSet(data())?.id)
        consumables.updateConsumable(old.copy(installationMileage = 55_000, installationDate = old.installationDate + 5))

        val item = data().items.single()
        assertEquals(55_000 to old.installationDate + 5, item.purchaseMileage to item.purchaseDate)
        assertEquals(15_000, km(item, 70_000))
        assertEquals("шины остались на машине", set.id, WheelRules.mountedSet(data())?.id)
    }

    @Test
    fun `дату смены, исправленную в «Колёсах», правка старой записи не трогает`() = runBlocking {
        val (old, _) = migrated()
        repository.editLastSwap(1, old.installationDate, 52_000)
        consumables.updateConsumable(old.copy(installationMileage = 55_000))
        assertEquals(18_000, km(data().items.single(), 70_000))
    }

    @Test
    fun `установка позже снятия не сохраняется`() = runBlocking {
        val (old, _) = migrated()
        create(WheelSeason.WINTER, listOf(tires()), autumn to 60_000)
        val before = data()
        assertThrows(UserMessageException::class.java) {
            runBlocking { consumables.updateConsumable(old.copy(installationMileage = 61_000)) }
        }
        assertEquals(before, data())
        assertEquals(50_000, db.consumableDao().getConsumableById(7).first()?.installationMileage)
    }

    @Test
    fun `цену, указанную в «Колёсах», второй раз не записать`() = runBlocking {
        val (old, _) = migrated(cost = null)
        repository.updateItems(data().items.map { it.copy(cost = 20_000.0) })
        assertThrows(UserMessageException::class.java) {
            runBlocking { consumables.updateConsumable(old.copy(cost = 20_000.0)) }
        }
        // Остальное править можно
        consumables.updateConsumable(old.copy(notes = "шипы"))
        assertEquals("шипы", db.consumableDao().getConsumableById(7).first()?.notes)
    }

    @Test
    fun `удалённый комплект возвращается из истории со своим пробегом`() = runBlocking {
        val (old, set) = migrated()
        repository.deleteSet(set)
        val again = repository.addFromOldTires(old, WheelSeason.SUMMER)
        assertEquals(again, WheelRules.mountedSet(data())?.id)
        assertEquals(20_000, km(data().items.single(), 70_000))

        // На машине уже другие — эти стояли до них
        repository.deleteSet(data().sets.single())
        val winter = create(WheelSeason.WINTER, listOf(tires()), autumn to 60_000)
        repository.addFromOldTires(old, WheelSeason.SUMMER)
        assertEquals(winter.id, WheelRules.mountedSet(data())?.id)
        assertEquals(10_000, km(data().items.single { it.sourceConsumableId == 7L }, 70_000))
    }

    // endregion

    /** Room при открытии сверяет схему после миграции с сущностями — расхождение уронило бы тест */
    @Test
    fun `база версии 32 переходит на 34, действующие «Шины» становятся комплектом`() = runBlocking {
        val name = "migration-33.db"
        context.deleteDatabase(name)
        val schema = JSONObject(File("schemas/com.carlog.data.local.CarLogDatabase/32.json").readText()).getJSONObject("database")
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { raw ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                raw.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) raw.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) raw.execSQL(setup.getString(i))
            raw.execSQL(
                "INSERT INTO cars (id, brand, model, fuelType, hasGasEquipment, currentMileage, createdAt, updatedAt, fuelResetPending, oilDipstickVolumeIsGuess) " +
                    "VALUES (1, 'Lada', 'Niva', 'Бензин', 0, 100000, 0, 0, 0, 0)"
            )
            fun oil(id: Int, category: String, mileage: Int) = raw.execSQL(
                "INSERT INTO consumables (id, carId, category, installationMileage, installationDate, cost, isInstalledAtService, isActive, quantity, createdAt, updatedAt) " +
                    "VALUES ($id, 1, '$category', $mileage, $mileage, 1000.0, 0, 1, 1, 0, 0)"
            )
            oil(1, "Трансмиссионное масло", 40_000)
            oil(2, "Масло/жидкость КПП", 90_000)
            oil(3, "Шины", 50_000)
            oil(4, "Шины", 20_000)
            raw.execSQL("UPDATE consumables SET manufacturer = 'Nokian', replacementIntervalMileage = 40000, notes = 'шипы' WHERE id = 3")
            raw.version = 32
        }

        val migrated = Room.databaseBuilder(context, CarLogDatabase::class.java, name)
            .addMigrations(MIGRATION_32_33, MIGRATION_33_34).allowMainThreadQueries().build()
        try {
            val byId = migrated.consumableDao().getConsumablesByCarId(1).first().associateBy { it.id }
            assertEquals("Масло/жидкость КПП", byId.getValue(1).category)
            assertEquals(false to 90_000, byId.getValue(1).let { it.isActive to it.replacementMileage })
            assertTrue(byId.getValue(2).isActive)
            // Шины: расходник в истории с прежней ценой, на машине — комплект без сезона и без своей цены
            val tires = byId.getValue(3)
            assertEquals(Triple("Шины", 1_000.0, false), Triple(tires.category, tires.cost, tires.isActive))
            assertEquals("вторые действующие закрыты установкой новых", 50_000, byId.getValue(4).replacementMileage)
            val wheels = WheelRepository(migrated.wheelDao(), RoomDbTransaction(migrated))
            val data = wheels.getWheels(1).first()
            assertEquals(WheelSeason.UNKNOWN to "шипы", data.sets.single().let { it.season to it.notes })
            val item = data.items.single()
            assertEquals(listOf<Any?>("Nokian", 3L, null, 40_000, 4), listOf(item.manufacturer, item.sourceConsumableId, item.cost, item.replacementIntervalMileage, item.quantity))
            assertEquals(50_000, WheelRules.itemKm(data, item, 100_000))
            // Правка старой записи (например, цены) не возвращает её в действующие
            val fixed = tires.copy(cost = 2_000.0)
            assertEquals(listOf(fixed), ConsumableChainRepair.editPlan(byId.values.toList(), tires, fixed, 5).map { it.copy(updatedAt = fixed.updatedAt) })

            // До выбора сезона другой комплект не поставить
            val winter = WheelSet(carId = 1, season = WheelSeason.WINTER, createdAt = 0, updatedAt = 0)
            assertThrows(UserMessageException::class.java) {
                runBlocking { wheels.createSet(winter, listOf(WheelRepository.Draft(tires())), autumn to 100_000, false) }
            }
            // Из истории: снятый комплект со своим пробегом, повторное нажатие второго не создаёт
            val added = wheels.addFromOldTires(byId.getValue(4), WheelSeason.SUMMER)
            assertEquals(added, wheels.addFromOldTires(byId.getValue(4), WheelSeason.SUMMER))
            val after = wheels.getWheels(1).first()
            assertEquals(2, after.sets.size)
            assertEquals(30_000, WheelRules.itemKm(after, WheelRules.itemsOf(after, added).single(), 100_000))
            assertEquals(data.sets.single().id, WheelRules.mountedSet(after)?.id)
            assertTrue(WheelRules.oldTiresToAdd(after, byId.values.toList()).isEmpty())
            assertTrue("цены остались в расходниках", WheelRules.costEntries(after.items).isEmpty())
        } finally {
            migrated.close()
        }
    }
}
