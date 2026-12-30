package com.carlog.domain.model

import com.carlog.util.DateUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.MonthDay

class WheelRulesTest {
    private fun at(date: LocalDate) = DateUtils.startOfDayMillis(date) + 12 * 3_600_000L
    private val april = at(LocalDate.of(2026, 4, 1))
    private val november = at(LocalDate.of(2026, 11, 1))

    private fun set(id: Long, season: WheelSeason) = WheelSet(id = id, carId = 1, season = season, createdAt = 0, updatedAt = 0)
    private fun item(
        id: Long, setId: Long?, kind: WheelKind = WheelKind.TIRE, position: WheelPosition? = null, cost: Double? = null,
        size: String? = null, diameter: String? = null, initialKm: Int = 0
    ) = WheelItem(
        id = id, carId = 1, setId = setId, kind = kind, position = position, quantity = if (position == null) 4 else 1,
        size = size, diameter = diameter, cost = cost, initialKm = initialKm,
        purchaseDate = april, purchaseMileage = 50_000, createdAt = 0, updatedAt = 0
    )
    private fun usage(id: Long, itemId: Long, from: Int, to: Int? = null) = WheelUsage(
        id = id, carId = 1, itemId = itemId, fromDate = april, fromMileage = from,
        toDate = to?.let { november }, toMileage = to
    )

    private val summer = set(1, WheelSeason.SUMMER)
    private val winter = set(2, WheelSeason.WINTER)
    private val data = WheelData(
        sets = listOf(summer, winter),
        items = listOf(item(1, 1, initialKm = 5_000), item(2, 1, WheelKind.DISC), item(3, 2)),
        usages = listOf(usage(1, 1, 50_000), usage(2, 2, 50_000))
    )

    /** То же, что делает репозиторий, — в памяти */
    private fun WheelData.after(change: WheelChange): WheelData {
        var id = 100L
        val added = change.newItems.map { new -> val itemId = id++; Triple(new.item.copy(id = itemId), new, itemId) }
        val gone = change.deletedItems.map { it.id }.toSet()
        return copy(
            items = items.filter { it.id !in gone }.map { old -> change.updatedItems.find { it.id == old.id } ?: old } + added.map { it.first },
            usages = usages.filter { it.itemId !in gone }.map { old -> change.updatedUsages.find { it.id == old.id } ?: old } +
                change.newUsages.map { it.copy(id = id++) } +
                added.flatMap { (_, new, itemId) -> new.usages.map { it.copy(id = id++, itemId = itemId) } },
            treads = treads + added.flatMap { (_, new, itemId) -> new.treads.map { it.copy(id = id++, itemId = itemId) } }
        )
    }
    private fun WheelData.km(id: Long, mileage: Int) = WheelRules.itemKm(this, items.first { it.id == id }, mileage)

    @Test
    fun `пробег растёт только у стоящего комплекта`() {
        assertEquals(1L, WheelRules.mountedSet(data)?.id)
        assertEquals(5_000 + 8_000, data.km(1, 58_000))
        assertEquals(0, data.km(3, 58_000))

        val swapped = data.after(WheelRules.swap(data, winter, november, 58_000, moveDiscs = false))
        assertEquals(2L, WheelRules.mountedSet(swapped)?.id)
        assertEquals("летние больше не едут", 13_000, swapped.km(1, 70_000))
        assertEquals(12_000, swapped.km(3, 70_000))
        assertEquals("диски остались с летними", 8_000, swapped.km(2, 70_000))
    }

    @Test
    fun `диски переезжают на новый комплект и продолжают копить пробег`() {
        val swapped = data.after(WheelRules.swap(data, winter, november, 58_000, moveDiscs = true))
        assertEquals(2L, swapped.items.first { it.id == 2L }.setId)
        assertEquals(20_000, swapped.km(2, 70_000))
    }

    @Test
    fun `смена раньше прошлой установки — ошибка, в тот же день и пробег — нет`() {
        assertNotNull(WheelRules.swapError(data, november, 49_999))
        assertNotNull(WheelRules.swapError(data, at(LocalDate.of(2026, 3, 31)), 50_000))
        assertNull(WheelRules.swapError(data, april, 50_000))
        assertNull(WheelRules.swapError(WheelData(), april, 0))
    }

    @Test
    fun `исправление последней смены двигает и снятые, и поставленные`() {
        val swapped = data.after(WheelRules.swap(data, winter, november, 58_000, moveDiscs = false))
        val fixed = swapped.after(WheelRules.editLastSwap(swapped, november, 57_000))
        assertEquals(12_000, fixed.km(1, 70_000))
        assertEquals(13_000, fixed.km(3, 70_000))
        assertNotNull(WheelRules.editLastSwapError(swapped, november, 49_000))
        assertNull(WheelRules.editLastSwapError(swapped, november, 50_000))
    }

    @Test
    fun `замена шин — старые в историю или в запас, пробег сохраняется`() {
        val bought = item(0, null)
        val old = listOf(data.items[0])
        val retired = data.after(WheelRules.replace(data, summer, old, listOf(bought), false, november, 60_000))
        assertEquals(15_000, retired.km(1, 90_000))
        assertEquals(60_000, retired.items.first { it.id == 1L }.retiredMileage)
        assertEquals(30_000, retired.km(100, 90_000))
        assertEquals("диски не тронуты", 40_000, retired.km(2, 90_000))

        val reserve = data.after(WheelRules.replace(data, summer, old, listOf(bought), true, november, 60_000))
        assertEquals(listOf(1L), WheelRules.reserve(reserve).map { it.id })
        // Вернули из запаса на снятый комплект: он не на машине, пробег не идёт
        val back = reserve.after(WheelRules.replace(reserve, winter, listOf(reserve.items.first { it.id == 3L }), WheelRules.reserve(reserve), false, november, 60_000))
        assertEquals(2L, back.items.first { it.id == 1L }.setId)
        assertEquals(15_000, back.km(1, 90_000))
    }

    @Test
    fun `деление на колёса не меняет денег и пробега, сборка возвращает как было`() {
        val whole = data.copy(items = listOf(item(1, 1, cost = 100.01, initialKm = 5_000)), usages = listOf(usage(1, 1, 50_000)))
        val split = whole.after(WheelRules.split(whole, whole.items[0]))
        assertEquals(4, split.items.size)
        assertEquals(WheelPosition.entries.toSet(), split.items.map { it.position }.toSet())
        assertEquals(100.01, split.items.sumOf { it.cost!! }, 0.0001)
        assertTrue(split.items.all { split.km(it.id, 60_000) == 15_000 })
        assertTrue(WheelRules.canMerge(split, split.items))

        val merged = split.after(WheelRules.merge(split.items))
        assertEquals(1, merged.items.size)
        assertEquals(4, merged.items[0].quantity)
        assertEquals(100.01, merged.items[0].cost!!, 0.0001)
        assertFalse("у колёс разный пробег", WheelRules.canMerge(split, split.items.map { if (it.id == 1L) it.copy(initialKm = 1) else it }))
        assertNull(WheelRules.splitCost(null))
    }

    @Test
    fun `перестановка меняет места, а не колёса`() {
        val wheels = WheelPosition.entries.map { item(it.ordinal + 1L, 1, position = it) }
        fun places(rotation: WheelRules.Rotation) = WheelRules.rotate(wheels, rotation).associate { it.id to it.position }
        assertEquals(WheelPosition.REAR_LEFT, places(WheelRules.Rotation.FRONT_REAR)[1])
        assertEquals(WheelPosition.FRONT_RIGHT, places(WheelRules.Rotation.LEFT_RIGHT)[1])
        assertEquals(WheelPosition.REAR_RIGHT, places(WheelRules.Rotation.CROSS)[1])
        WheelRules.Rotation.entries.forEach { assertEquals(4, places(it).values.toSet().size) }
        assertTrue(WheelRules.rotate(listOf(item(9, 1)), WheelRules.Rotation.CROSS).isEmpty())
    }

    @Test
    fun `диаметры шины и диска сравниваются, только когда оба известны`() {
        val tire = item(1, 1, size = "225x75 R16")
        fun disc(d: String?) = item(2, 1, WheelKind.DISC, diameter = d)
        assertTrue(WheelRules.diameterMismatch(listOf(tire, disc("17"))))
        listOf("16", null, "R16").forEach { assertFalse(WheelRules.diameterMismatch(listOf(tire, disc(it)))) }
    }

    @Test
    fun `остаток протектора — зимним нужно больше`() {
        assertEquals(WheelRules.TreadStatus.WORN, WheelRules.treadStatus(1.5, WheelSeason.SUMMER))
        assertEquals(WheelRules.TreadStatus.LOW, WheelRules.treadStatus(1.6, WheelSeason.SUMMER))
        assertEquals(WheelRules.TreadStatus.OK, WheelRules.treadStatus(3.9, WheelSeason.SUMMER))
        assertEquals(WheelRules.TreadStatus.WORN, WheelRules.treadStatus(3.9, WheelSeason.WINTER))
    }

    @Test
    fun `размер — только цифры в маску обоих форматов`() {
        val metric = TireSizeFormat.METRIC
        assertEquals("225x7", TireSize.masked(metric, "2257"))
        assertEquals("2257516", TireSize.digits(metric, "225/75r16 и 9"))
        assertEquals("225x75 R16", TireSize.stored(metric, "2257516"))
        assertNull(TireSize.stored(metric, "225751"))
        assertTrue(TireSize.isIncomplete(metric, "225"))
        assertFalse(TireSize.isIncomplete(metric, ""))
        assertEquals("31x10.5 R15", TireSize.stored(TireSizeFormat.OFF_ROAD, "3110515"))
        listOf("225x75 R16", "31x10.5 R15").forEach { size ->
            val (format, digits) = TireSize.parse(size)
            assertEquals(size, TireSize.stored(format, digits))
        }
        assertEquals(16, TireSize.rim("225x75 R16"))
    }

    // Сезонное напоминание

    private val dates = TireSeasonDates()
    private fun season(day: LocalDate, wheels: WheelData = data, on: TireSeasonDates = dates) = ReminderRules.forTireSeason(1, wheels, on, day)

    @Test
    fun `о зимних — за неделю и в сам день, две недели спустя уже нет`() {
        assertNull(season(LocalDate.of(2026, 10, 24)))
        assertEquals(ReminderRules.Stage.SOON, season(LocalDate.of(2026, 10, 25))?.stage)
        assertEquals(ReminderRules.Stage.DUE, season(LocalDate.of(2026, 11, 1))?.stage)
        assertEquals(ReminderRules.Stage.DUE, season(LocalDate.of(2026, 11, 15))?.stage)
        assertNull(season(LocalDate.of(2026, 11, 16)))
        assertNull("летние уже стоят", season(LocalDate.of(2026, 4, 1)))
    }

    @Test
    fun `напоминать не о чем — нет второго комплекта, стоят всесезонные или ничего`() {
        val day = LocalDate.of(2026, 11, 1)
        assertNull(season(day, data.copy(sets = listOf(summer))))
        assertNull(season(day, data.copy(sets = listOf(summer.copy(season = WheelSeason.ALL_SEASON), winter))))
        assertNull(season(day, data.copy(usages = emptyList())))
    }

    @Test
    fun `дата смены на стыке годов`() {
        val january = TireSeasonDates(winter = MonthDay.of(1, 3))
        assertEquals(5, season(LocalDate.of(2026, 12, 29), on = january)?.daysLeft)
        val february = TireSeasonDates(winter = MonthDay.of(2, 29))
        assertEquals(LocalDate.of(2027, 2, 28), season(LocalDate.of(2027, 2, 25), on = february)?.dueDate)
    }

    @Test
    fun `срок шин идёт от покупки и у снятых, у дисков и убранных его нет`() {
        val tire = item(3, 2).copy(replacementIntervalDays = 30)
        val today = LocalDate.of(2026, 5, 1)
        assertTrue(ReminderRules.forTire(tire, today)!!.key.startsWith("tire:3:"))
        assertNull(ReminderRules.forTire(tire.copy(kind = WheelKind.DISC), today))
        assertNull(ReminderRules.forTire(tire.copy(retiredDate = april), today))
        assertNull(ReminderRules.forTire(tire.copy(replacementIntervalDays = null), today))
    }
}
