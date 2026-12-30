package com.carlog.domain.model

import com.carlog.R
import com.carlog.data.backup.MediaPaths
import com.carlog.data.reminders.ReminderScheduler
import com.carlog.util.DateUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime

/** Чистые правила третьей проверки: BUG-120, 122, 124, 129, 130, 136, 137, 138, 139, 142 */
class ThirdAuditRulesTest {

    private val oil = OilConsumptionCalculator.ENGINE_OIL

    /** Дата растёт вместе с пробегом: 1 000 км — один день */
    private fun at(mileage: Int) = DateUtils.startOfDayMillis(LocalDate.of(2024, 1, 1).plusDays(mileage / 1_000L))

    private fun oil(id: Long, installed: Int, replaced: Int? = null, levelMl: Int? = null) = Consumable(
        id = id, carId = 1, category = oil, manufacturer = null, articleNumber = null,
        installationMileage = installed, installationDate = at(installed), linkedMaintenanceId = null,
        replacementMileage = replaced, replacementDate = replaced?.let(::at), cost = 1_000.0,
        isInstalledAtService = false, serviceCost = null, volume = null, replacementIntervalMileage = null,
        replacementIntervalDays = null, isActive = replaced == null, notes = null, createdAt = 0, updatedAt = 0,
        oilLevelDropMl = levelMl
    )

    private fun insert(chain: List<Consumable>, mileage: Int, isCurrent: Boolean = false, replacedId: Long? = null) =
        ConsumableChainRepair.insertPlan(chain, oil, mileage, at(mileage), isCurrent, replacedId)

    // region BUG-120

    @Test
    fun `текущий расходник активен, хотя прошлый снят позже`() {
        val last = oil(1, 70_000, replaced = 80_000, levelMl = 500)
        val plan = insert(listOf(last), 79_000, isCurrent = true)

        assertTrue(plan.isActive)
        assertNull(plan.replacementMileage)
        assertEquals("замер старого масла остаётся при нём", listOf(last), plan.replaced)
        assertTrue("оно уже снято — уровень второй раз не спрашиваем", plan.closedNow.isEmpty())
    }

    @Test
    fun `замена «на другой» едет за установкой в обе стороны`() {
        val old = oil(1, 70_000, replaced = 80_000)
        listOf(79_000, 81_000).forEach { mileage ->
            val plan = insert(listOf(old), mileage, replacedId = 1)
            assertTrue("$mileage", plan.isActive)
            assertEquals("$mileage", listOf(1L), plan.replaced.map { it.id })
        }
    }

    @Test
    fun `спрашиваем только когда по данным не понять`() {
        fun asks(chain: List<Consumable>, mileage: Int) =
            ConsumableChainRepair.removedLater(chain, oil, mileage, at(mileage)) != null
        val removed = oil(1, 70_000, replaced = 80_000)

        assertTrue(asks(listOf(removed), 79_000))
        assertFalse("после снятия — обычная установка", asks(listOf(removed), 80_000))
        assertFalse("раньше последнего — задним числом", asks(listOf(removed), 60_000))
        assertFalse("есть текущий", asks(listOf(removed, oil(2, 80_000)), 79_000))
        assertFalse(asks(emptyList(), 79_000))
        assertNull(
            "«Другое» цепочки не образует",
            ConsumableChainRepair.removedLater(
                listOf(removed.copy(category = ConsumableCategories.OTHER)), ConsumableCategories.OTHER, 79_000, at(79_000)
            )
        )
    }

    // endregion

    /** BUG-124 */
    @Test
    fun `дата новой установки спорит с пробегом`() {
        val chain = listOf(oil(1, 70_000, replaced = 80_000), oil(2, 80_000))
        fun contradicts(mileage: Int, date: Long) = ConsumableChainRepair.contradictsDates(
            ConsumableChainRepair.insertPlan(chain, oil, mileage, date), date
        )
        assertTrue("забыли сменить дату у пропущенного ТО", contradicts(75_000, at(300_000)))
        assertTrue("дата раньше текущего, пробег позже", contradicts(85_000, at(71_000)))
        assertFalse(contradicts(75_000, at(75_000)))
        assertFalse(contradicts(85_000, at(85_000)))
        assertFalse("в день замены — можно", contradicts(75_000, at(80_000)))
    }

    /** BUG-137: замер делали перед установкой №2, а последним перед ней стало перенесённое масло */
    @Test
    fun `перенос в середину забирает замер уровня у прежнего масла`() {
        val measured = oil(1, 10_000, replaced = 30_000, levelMl = 700)
        val current = oil(2, 30_000)
        val moved = oil(3, 5_000, replaced = 10_000)
        val result = ConsumableChainRepair.editPlan(
            listOf(measured, current, moved), moved,
            moved.copy(installationMileage = 20_000, installationDate = at(20_000)), updatedAt = 9
        ).associateBy { it.id }

        assertEquals(700, result.getValue(3).oilLevelDropMl)
        assertEquals(30_000, result.getValue(3).replacementMileage)
        assertNull(result.getValue(1).oilLevelDropMl)
        assertEquals(20_000, result.getValue(1).replacementMileage)
    }

    /** BUG-138: сняли на 30 000, следующее поставили на 50 000 — интервалы перекрывались */
    @Test
    fun `предшественник закрывается и при разрыве в цепочке`() {
        val removed = oil(1, 10_000, replaced = 30_000, levelMl = 700)
        val chain = listOf(removed, oil(2, 50_000))

        val inside = insert(chain, 20_000)
        assertFalse(inside.isActive)
        assertEquals("сняли в тот день её", 30_000, inside.replacementMileage)
        assertEquals(at(30_000), inside.replacementDate)
        assertEquals(700, inside.oilLevelDropMl)
        assertEquals(listOf(1L), inside.replaced.map { it.id })

        val inGap = insert(chain, 40_000)
        assertEquals("в самом разрыве закрывать некого", emptyList<Consumable>(), inGap.replaced)
        assertEquals(50_000, inGap.replacementMileage)
    }

    /** BUG-122 */
    @Test
    fun `цена запчасти сдвигает стоимость ДТП, а не работ`() {
        val accident = Accident(
            id = 1, carId = 1, date = 0, mileage = 0, location = null, damageDescription = "", severity = "Средняя",
            isUserAtFault = false, osagoPayout = null, kaskoPayout = null, culpritPayout = null,
            installedPartIds = listOf(1), repairCost = 15_000.0, photosPaths = null, documentPath = null, notes = null
        )
        fun shifted(accident: Accident, old: Double, new: Double, parts: Double) =
            EventRemoval.withPartPrice(accident, old, new, parts, 9).repairCost

        assertEquals(25_000.0, shifted(accident, 10_000.0, 20_000.0, 20_000.0)!!, 0.001)
        assertEquals(6_000.0, shifted(accident, 10_000.0, 1_000.0, 1_000.0)!!, 0.001)
        assertEquals("не ниже запчастей", 20_000.0, shifted(accident, 19_000.0, 20_000.0, 20_000.0)!!, 0.001)
        assertNull("не заполнено — не ноль", shifted(accident.copy(repairCost = null), 1.0, 2.0, 2.0))
    }

    /** BUG-142 */
    @Test
    fun `выплаты ровно на расходы — излишка нет`() {
        val accident = Accident(
            id = 1, carId = 1, date = 0, mileage = 0, location = null, damageDescription = "", severity = "Средняя",
            isUserAtFault = false, osagoPayout = 0.1, kaskoPayout = 0.2, culpritPayout = null,
            installedPartIds = null, repairCost = 0.3, photosPaths = null, documentPath = null, notes = null
        )
        assertTrue("условие теста: хвост сложения", accident.receivedPayouts > 0.3)
        assertEquals(0.0, accident.payoutSurplus, 0.0)
        assertEquals(1.0, accident.copy(osagoPayout = 1.1).payoutSurplus, 0.001)
        assertEquals(0.0, accident.copy(osagoPayout = null).payoutSurplus, 0.0)
    }

    /** BUG-129 */
    @Test
    fun `пути вложений переписываются на хранилище этого профиля`() {
        val here = "/data/user/10/com.carlog/files"
        fun rebase(value: String) = MediaPaths.rebase(value, here)

        assertEquals("$here/photos/IMG_1.jpg", rebase("/data/user/0/com.carlog/files/photos/IMG_1.jpg"))
        assertEquals("$here/documents/DOC_1.pdf", rebase("/data/data/com.carlog/files/documents/DOC_1.pdf"))
        assertEquals(
            """["$here/photos/IMG_1.jpg","content://media/7","$here/documents/DOC_2.pdf"]""",
            rebase("""["/data/user/0/com.carlog/files/photos/IMG_1.jpg","content://media/7","/data/user/0/com.carlog/files/documents/DOC_2.pdf"]""")
        )
        listOf("content://media/external/files/photos/1", "[]", "", "/storage/emulated/0/DCIM/1.jpg", "$here/photos/a.jpg")
            .forEach { assertEquals(it, rebase(it)) }
    }

    /** BUG-130: периодическая задача после такого запуска оставалась у полуночи навсегда */
    @Test
    fun `после ночного запуска следующая проверка — снова в 10 утра`() {
        fun delay(now: LocalDateTime) = Duration.ofMillis(ReminderScheduler.request(now).workSpec.initialDelay)
        assertEquals(Duration.ofMinutes(610), delay(LocalDateTime.of(2026, 12, 14, 23, 50)))
        assertEquals(Duration.ofHours(24), delay(LocalDateTime.of(2026, 12, 15, 10, 0)))
        assertFalse(ReminderScheduler.request(LocalDateTime.of(2026, 12, 14, 23, 50)).workSpec.isPeriodic)
    }

    /** BUG-136 */
    @Test
    fun `год выпуска не числом — ошибка, а не пустое поле`() {
        listOf("", " ", "2015", " 2015 ", "1886", "2027").forEach { assertNull(it, CarFormRules.yearError(it, 2026)) }
        listOf("2015.", "15", "15 г.", "2028", "-2015", "1885").forEach {
            assertEquals(it, R.string.error_car_year, CarFormRules.yearError(it, 2026)?.res)
        }
    }

    // region BUG-139

    private fun full(id: Long, mileage: Int, liters: Double, reset: Boolean = false) = Refueling(
        id = id, carId = 1, date = id, mileage = mileage, liters = liters, fuelType = "АИ-95",
        isFullTank = true, isConsumptionResetPoint = reset
    )

    private fun segments(vararg refuelings: Refueling) =
        FuelConsumptionCalculator.segments(refuelings.toList(), FuelConsumptionCalculator.fuelGroup("АИ-95"), false, null)

    @Test
    fun `две полные на одном пробеге закрывают отрезок вместе`() {
        val result = segments(full(1, 0, 40.0), full(2, 500, 40.0), full(3, 500, 10.0), full(4, 1_000, 45.0))

        assertEquals(setOf(3L, 4L), result.keys)
        assertEquals("40 + 10 л на 500 км", 10.0, result.getValue(3).per100Km, 0.0001)
        assertEquals("долитое раньше — не сюда", 9.0, result.getValue(4).per100Km, 0.0001)
    }

    @Test
    fun `точка отсчёта на первой из двух полных рвёт только прошлый отрезок`() {
        val result = segments(full(1, 0, 40.0), full(2, 500, 40.0, reset = true), full(3, 500, 10.0), full(4, 1_000, 45.0))
        assertEquals(setOf(4L), result.keys)
    }

    // endregion
}
