package com.carlog.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Средний расход (с полным баком и без), погрешность, отрезки и пробег на баке
 * (§4.5, §6.4 бизнес-логики).
 */
class FuelConsumptionCalculatorTest {

    private fun refueling(
        id: Long,
        mileage: Int,
        liters: Double,
        fuelType: String = "АИ-95",
        isResetPoint: Boolean = false,
        fuelDistanceKm: Int? = null,
        full: Boolean = false
    ) = Refueling(
        id = id,
        carId = 1,
        date = mileage.toLong(), // порядок дат совпадает с порядком пробега
        mileage = mileage,
        liters = liters,
        fuelType = fuelType,
        isConsumptionResetPoint = isResetPoint,
        fuelDistanceKm = fuelDistanceKm,
        isFullTank = full
    )

    private val car = Car(
        id = 1, brand = "Lada", model = "Vesta", year = null, color = null,
        licensePlate = null, vin = null, engineModel = null, engineVolume = null,
        transmissionType = null, driveType = null, bodyType = null, fuelType = "Бензин",
        currentMileage = 100_000, purchaseMileage = null, purchaseDate = null,
        mainPhotoPath = null, photosPaths = null, notes = null, createdAt = 0, updatedAt = 0
    )

    private fun average(vararg refuelings: Refueling, hasGas: Boolean = false) =
        FuelConsumptionCalculator.averageConsumption(refuelings.toList(), hasGas)

    // --- средний расход ---

    @Test
    fun `одной заправки мало — расход не считается`() {
        assertNull(average(refueling(1, 100_000, 40.0)))
    }

    @Test
    fun `литры первой заправки в расход не идут`() {
        val result = average(
            refueling(1, 100_000, 40.0),
            refueling(2, 100_500, 45.0)
        )!!
        // 45 л на 500 км, а не (40 + 45) / 500
        assertEquals(9.0, result.per100Km, 0.0001)
        assertFalse(result.isApproximate)
    }

    @Test
    fun `частичные доливы просто складываются — полный бак не нужен`() {
        val result = average(
            refueling(1, 100_000, 40.0),
            refueling(2, 100_200, 10.0),
            refueling(3, 100_500, 35.0)
        )!!
        // (10 + 35) л на 500 км
        assertEquals(9.0, result.per100Km, 0.0001)
    }

    @Test
    fun `порядок задаёт пробег, а не порядок в списке`() {
        val result = average(
            refueling(3, 100_500, 35.0),
            refueling(1, 100_000, 40.0),
            refueling(2, 100_200, 10.0)
        )!!
        assertEquals(9.0, result.per100Km, 0.0001)
    }

    @Test
    fun `нулевая дистанция не даёт деления на ноль`() {
        assertNull(average(refueling(1, 100_000, 40.0), refueling(2, 100_000, 20.0)))
    }

    // --- точка отсчёта ---

    @Test
    fun `заправки до точки отсчёта в расход не идут`() {
        val list = listOf(
            refueling(1, 80_000, 50.0),
            refueling(2, 85_000, 50.0),
            refueling(3, 90_000, 50.0, isResetPoint = true),
            refueling(4, 90_500, 45.0)
        )
        val window = FuelConsumptionCalculator.consumptionWindow(list)
        assertEquals(listOf(3L, 4L), window.map { it.id })

        val summary = FuelConsumptionCalculator.summarize(list, car).single()
        assertEquals(9.0, summary.consumption!!.per100Km, 0.0001)
    }

    @Test
    fun `точка отсчёта на первой заправке ничего не отрезает`() {
        val list = listOf(
            refueling(1, 90_000, 50.0, isResetPoint = true),
            refueling(2, 90_500, 45.0)
        )
        assertEquals(2, FuelConsumptionCalculator.consumptionWindow(list).size)
    }

    @Test
    fun `сразу после точки отсчёта расхода ещё нет`() {
        val list = listOf(
            refueling(1, 80_000, 50.0),
            refueling(2, 90_000, 50.0, isResetPoint = true)
        )
        assertNull(FuelConsumptionCalculator.summarize(list, car).single().consumption)
    }

    // --- группы и единицы ---

    @Test
    fun `марки бензина считаются одной группой`() {
        val summary = FuelConsumptionCalculator.summarize(
            listOf(
                refueling(1, 100_000, 40.0, fuelType = "АИ-92"),
                refueling(2, 100_500, 45.0, fuelType = "АИ-95")
            ),
            car
        )
        assertEquals(listOf(FuelConsumptionCalculator.PETROL), summary.map { it.group })
        assertEquals(9.0, summary.single().consumption!!.per100Km, 0.0001)
    }

    @Test
    fun `метан в кубометрах, электричество в кВт·ч, остальное в литрах`() {
        assertEquals("м³", FuelConsumptionCalculator.volumeUnit("Метан (CNG)"))
        assertEquals("л", FuelConsumptionCalculator.volumeUnit("Пропан-бутан"))
        assertEquals("кВт·ч", FuelConsumptionCalculator.volumeUnit("Электричество"))
        assertEquals("л", FuelConsumptionCalculator.volumeUnit("Дизель"))
    }

    // --- ГБО: км на этом топливе ---

    @Test
    fun `у ГБО с км на топливе расход делится на них, а не на общий пробег`() {
        val result = average(
            refueling(1, 100_000, 40.0, fuelType = "Пропан-бутан"),
            refueling(2, 101_000, 40.0, fuelType = "Пропан-бутан", fuelDistanceKm = 400),
            refueling(3, 102_000, 40.0, fuelType = "Пропан-бутан", fuelDistanceKm = 400),
            hasGas = true
        )!!
        // 80 л на 800 км на газе, а не на 2000 км общего пробега
        assertEquals(10.0, result.per100Km, 0.0001)
        assertFalse(result.isApproximate)
    }

    @Test
    fun `у ГБО км на первой заправке не нужны — её литры и так не считаются`() {
        val result = average(
            refueling(1, 100_000, 40.0, fuelType = "Пропан-бутан"),
            refueling(2, 101_000, 40.0, fuelType = "Пропан-бутан", fuelDistanceKm = 400),
            hasGas = true
        )!!
        assertFalse(result.isApproximate)
    }

    @Test
    fun `у ГБО без км хоть в одной заправке расход по общему пробегу и приблизительный`() {
        val result = average(
            refueling(1, 100_000, 40.0, fuelType = "Пропан-бутан"),
            refueling(2, 101_000, 40.0, fuelType = "Пропан-бутан", fuelDistanceKm = 400),
            refueling(3, 102_000, 40.0, fuelType = "Пропан-бутан"),
            hasGas = true
        )!!
        // 80 л на 2000 км общего пробега
        assertEquals(4.0, result.per100Km, 0.0001)
        assertTrue(result.isApproximate)
    }

    @Test
    fun `без ГБО км на топливе игнорируются`() {
        val result = average(
            refueling(1, 100_000, 40.0),
            refueling(2, 100_500, 45.0, fuelDistanceKm = 100)
        )!!
        assertEquals(9.0, result.per100Km, 0.0001)
        assertFalse(result.isApproximate)
    }

    @Test
    fun `у ГБО газ и бензин считаются отдельно, каждый со своей ёмкостью`() {
        val gasCar = car.copy(
            hasGasEquipment = true, gasType = "Пропан-бутан",
            tankVolume = 50.0, gasTankVolume = 40.0
        )
        val summary = FuelConsumptionCalculator.summarize(
            listOf(
                refueling(1, 100_000, 40.0, fuelType = "Пропан-бутан", full = true),
                refueling(2, 100_100, 10.0, fuelType = "АИ-95", full = true),
                refueling(3, 100_400, 40.0, fuelType = "Пропан-бутан", fuelDistanceKm = 400, full = true),
                refueling(4, 100_600, 20.0, fuelType = "АИ-95", fuelDistanceKm = 200, full = true)
            ),
            gasCar,
            fullTankMode = true
        ).associateBy { it.group }

        val gas = summary.getValue(FuelConsumptionCalculator.GAS)
        assertEquals(10.0, gas.consumption!!.per100Km, 0.0001)
        assertEquals(40.0, gas.tankCapacity!!, 0.0001)
        assertEquals(400.0, gas.rangeKm!!, 0.0001)

        val petrol = summary.getValue(FuelConsumptionCalculator.PETROL)
        assertEquals(10.0, petrol.consumption!!.per100Km, 0.0001)
        assertEquals(50.0, petrol.tankCapacity!!, 0.0001)
        assertEquals(500.0, petrol.rangeKm!!, 0.0001)
    }

    // --- пробег на баке ---

    @Test
    fun `пробег на баке — объём на расход`() {
        assertEquals(500.0, FuelConsumptionCalculator.rangePerTank(9.0, 45.0)!!, 0.0001)
    }

    @Test
    fun `без объёма или расхода пробег на баке не считается`() {
        assertNull(FuelConsumptionCalculator.rangePerTank(9.0, null))
        assertNull(FuelConsumptionCalculator.rangePerTank(null, 45.0))
        assertNull(FuelConsumptionCalculator.rangePerTank(0.0, 45.0))
        assertNull(FuelConsumptionCalculator.rangePerTank(9.0, 0.0))
    }

    @Test
    fun `у машины до 1-3-1 объёма нет — просим указать, а не выдумываем`() {
        val summary = FuelConsumptionCalculator.summarize(
            listOf(refueling(1, 100_000, 40.0), refueling(2, 100_500, 45.0)),
            car
        ).single()
        assertNull(summary.tankCapacity)
        assertNull(summary.rangeKm)
    }

    @Test
    fun `у электромобиля пробег считается по ёмкости батареи`() {
        val ev = car.copy(fuelType = "Электро", tankVolume = 60.0)
        val summary = FuelConsumptionCalculator.summarize(
            listOf(
                refueling(1, 10_000, 30.0, fuelType = "Электричество", full = true),
                refueling(2, 10_200, 30.0, fuelType = "Электричество", full = true)
            ),
            ev,
            fullTankMode = true
        ).single()
        assertEquals("кВт·ч", summary.unit)
        // 30 кВт·ч на 200 км = 15 кВт·ч/100км, батарея 60 → 400 км
        assertEquals(400.0, summary.rangeKm!!, 0.0001)
    }

    // --- полный бак (вернулся после 1.5.0) ---

    private fun full(vararg refuelings: Refueling, capacity: Double? = 50.0) =
        FuelConsumptionCalculator.averageConsumption(refuelings.toList(), false, fullTankMode = true, capacity = capacity)

    @Test
    fun `от полного до полного частичные заправки внутри не мешают`() {
        // Истинный расход 10: полный 50 л, дважды «на 1000 ₽» по 16 л, затем до полного
        val result = full(
            refueling(1, 0, 50.0, full = true),
            refueling(2, 380, 16.0),
            refueling(3, 540, 16.0),
            refueling(4, 700, 38.0, full = true)
        )!!
        assertEquals(10.0, result.per100Km, 0.0001)
        assertTrue(result.basedOnFullTanks)
        // Разброс отстрела: 2 × 5% от 50 л на 700 км
        assertEquals(5.0 / 700 * 100, result.errorPer100Km!!, 1e-9)
    }

    @Test
    fun `без полного бака частичные заправки занижают расход — и это видно по погрешности`() {
        // Те же заправки, но последняя частичная: уровни на концах разные
        val result = FuelConsumptionCalculator.averageConsumption(
            listOf(refueling(1, 0, 50.0), refueling(2, 380, 16.0)), false, capacity = 50.0
        )!!
        assertEquals(16.0 / 380 * 100, result.per100Km, 1e-9)
        assertFalse(result.basedOnFullTanks)
        // Уровень на концах — в пределах целого бака: 50 л на 380 км
        assertEquals(50.0 / 380 * 100, result.errorPer100Km!!, 1e-9)
        assertTrue(result.isTooUncertain)
    }

    @Test
    fun `заправки после последнего полного в расход не идут`() {
        val result = full(
            refueling(1, 0, 50.0, full = true),
            refueling(2, 500, 50.0, full = true),
            refueling(3, 600, 5.0)
        )!!
        assertEquals(10.0, result.per100Km, 0.0001)
        assertEquals(500, result.distanceKm)
    }

    @Test
    fun `ранний отстрел, отмеченный полным посередине, на средний не влияет`() {
        // Пистолет отстрелил на 3 л из 20 нужных, заправку отметили «полной». Средний считается
        // по концам отрезка — промежуточные отметки в нём не участвуют
        val result = full(
            refueling(1, 0, 50.0, full = true),
            refueling(2, 200, 3.0, full = true),
            refueling(3, 500, 47.0, full = true)
        )!!
        assertEquals(10.0, result.per100Km, 0.0001)
    }

    @Test
    fun `меньше двух полных — расчёт без полного бака с его погрешностью`() {
        val result = full(
            refueling(1, 0, 50.0, full = true),
            refueling(2, 500, 20.0),
            refueling(3, 1_000, 30.0)
        )!!
        assertFalse(result.basedOnFullTanks)
        assertEquals(5.0, result.per100Km, 0.0001)
        assertEquals(5.0, result.errorPer100Km!!, 0.0001) // 50 л на 1000 км
    }

    /** Регрессия: вторая полная заправка меняла ±1 л на ±5 — отрезок между полными был в 50 раз короче истории */
    @Test
    fun `вторая полная заправка не ухудшает погрешность`() {
        val history = listOf(refueling(1, 0, 50.0), refueling(2, 2_500, 250.0), refueling(3, 5_000, 250.0, full = true))
        fun after(vararg next: Refueling) = full(*(history + next).toTypedArray())!!
        val first = after()
        assertEquals(1.0, first.errorPer100Km!!, 1e-9)

        val second = after(refueling(4, 5_100, 10.0, full = true))
        assertTrue("стало ${second.errorPer100Km}", second.errorPer100Km!! <= first.errorPer100Km!!)
        assertFalse(second.basedOnFullTanks)
        assertTrue(second.fullTanksTooClose)

        // Проехали достаточно — считается от полного до полного, и погрешность снова не растёт
        val later = after(refueling(4, 5_100, 10.0, full = true), refueling(5, 5_700, 60.0, full = true))
        assertTrue(later.basedOnFullTanks)
        assertFalse(later.fullTanksTooClose)
        assertTrue(later.errorPer100Km!! < second.errorPer100Km!!)
    }

    @Test
    fun `в выключенном режиме отметки полного бака игнорируются`() {
        val list = listOf(
            refueling(1, 0, 50.0, full = true),
            refueling(2, 500, 50.0, full = true),
            refueling(3, 600, 5.0)
        )
        val off = FuelConsumptionCalculator.averageConsumption(list, false, fullTankMode = false)!!
        assertEquals(55.0 / 600 * 100, off.per100Km, 1e-9)
        assertFalse(off.basedOnFullTanks)
    }

    @Test
    fun `без объёма бака погрешность неизвестна, и цифра не прячется`() {
        val result = full(refueling(1, 0, 50.0), refueling(2, 380, 16.0), capacity = null)!!
        assertNull(result.errorPer100Km)
        assertFalse(result.isTooUncertain)
    }

    @Test
    fun `слишком неточный расход не даёт пробега на баке`() {
        val withTank = car.copy(tankVolume = 50.0)
        val summary = FuelConsumptionCalculator.summarize(
            listOf(refueling(1, 0, 50.0), refueling(2, 380, 16.0)), withTank, fullTankMode = true
        ).single()
        assertTrue(summary.consumption!!.isTooUncertain)
        assertNull(summary.rangeKm)
    }

    @Test
    fun `точка отсчёта и полный бак — считается от первого полного после неё`() {
        val list = listOf(
            refueling(1, 0, 50.0, full = true),
            refueling(2, 500, 50.0, full = true),
            refueling(3, 2_000, 30.0, isResetPoint = true),
            refueling(4, 2_100, 40.0, full = true),
            refueling(5, 2_600, 50.0, full = true)
        )
        val summary = FuelConsumptionCalculator.summarize(list, car, fullTankMode = true).single()
        assertEquals(10.0, summary.consumption!!.per100Km, 0.0001)
        assertEquals(500, summary.consumption!!.distanceKm)
    }

    @Test
    fun `ГБО с полным баком делит на км на топливе внутри отрезка`() {
        val result = FuelConsumptionCalculator.averageConsumption(
            listOf(
                refueling(1, 0, 50.0, full = true),
                refueling(2, 600, 30.0, fuelDistanceKm = 300, full = true),
                refueling(3, 1_200, 30.0, fuelDistanceKm = 300, full = true)
            ),
            hasGasEquipment = true, fullTankMode = true, capacity = 50.0
        )!!
        assertEquals(10.0, result.per100Km, 0.0001)
        assertFalse(result.isApproximate)
    }

    // --- отрезки «полный → полный» ---

    @Test
    fun `расход по отрезкам — на закрывающей заправке`() {
        val list = listOf(
            refueling(1, 0, 50.0, full = true),
            refueling(2, 300, 10.0),
            refueling(3, 500, 40.0, full = true),
            refueling(4, 1_000, 50.0, full = true)
        )
        val segments = FuelConsumptionCalculator.segmentsByRefueling(list, car, fullTankMode = true)
        assertEquals(setOf(3L, 4L), segments.keys)
        assertEquals(10.0, segments.getValue(3).per100Km, 0.0001)
        assertEquals(500, segments.getValue(3).distanceKm)
        assertFalse(segments.getValue(3).isOutlier)
    }

    @Test
    fun `отрезок с пропущенной заправкой выделяется`() {
        val list = listOf(
            refueling(1, 0, 50.0, full = true),
            refueling(2, 500, 50.0, full = true),
            refueling(3, 1_000, 50.0, full = true),
            // Между 1000 и 1500 залили 30 л и не записали
            refueling(4, 1_500, 20.0, full = true),
            refueling(5, 2_000, 50.0, full = true)
        )
        val segments = FuelConsumptionCalculator.segmentsByRefueling(list, car, fullTankMode = true)
        assertTrue(segments.getValue(4).isOutlier)
        assertFalse(segments.getValue(5).isOutlier)
    }

    @Test
    fun `отрезок через точку отсчёта не считается`() {
        val list = listOf(
            refueling(1, 0, 50.0, full = true),
            refueling(2, 300, 10.0, isResetPoint = true),
            refueling(3, 500, 40.0, full = true),
            refueling(4, 1_000, 50.0, full = true)
        )
        val segments = FuelConsumptionCalculator.segmentsByRefueling(list, car, fullTankMode = true)
        assertEquals(setOf(4L), segments.keys)
    }

    @Test
    fun `без режима полного бака отрезков нет`() {
        val list = listOf(refueling(1, 0, 50.0, full = true), refueling(2, 500, 50.0, full = true))
        assertTrue(FuelConsumptionCalculator.segmentsByRefueling(list, car, fullTankMode = false).isEmpty())
    }

    // --- расход «с даты» ---

    @Test
    fun `с даты — первая заправка в этот день или позже`() {
        val list = listOf(refueling(1, 100, 10.0), refueling(2, 300, 10.0), refueling(3, 200, 10.0))
        // date = mileage в помощнике
        assertEquals(3L, FuelConsumptionCalculator.firstOnOrAfter(list, 150)!!.id)
        assertEquals(1L, FuelConsumptionCalculator.firstOnOrAfter(list, 100)!!.id)
        assertNull(FuelConsumptionCalculator.firstOnOrAfter(list, 301))
    }

    // --- форма заправки ---

    @Test
    fun `отметка полного по умолчанию — как в последней заправке той же группы`() {
        val list = listOf(
            refueling(1, 100, 40.0, full = true),
            refueling(2, 200, 30.0, fuelType = "Пропан-бутан"),
            refueling(3, 300, 40.0, fuelType = "АИ-92", full = true)
        )
        assertTrue(FuelConsumptionCalculator.lastFullTankChoice(list, "АИ-95"))
        assertFalse(FuelConsumptionCalculator.lastFullTankChoice(list, "Пропан-бутан"))
        // Первая заправка группы — без отметки
        assertFalse(FuelConsumptionCalculator.lastFullTankChoice(list, "Дизель"))
    }

    @Test
    fun `больше бака — с запасом на горловину`() {
        assertFalse(FuelConsumptionCalculator.exceedsTank(55.0, 50.0))
        assertFalse(FuelConsumptionCalculator.exceedsTank(57.0, 50.0))
        assertTrue(FuelConsumptionCalculator.exceedsTank(58.0, 50.0))
        assertFalse(FuelConsumptionCalculator.exceedsTank(80.0, null))
        assertFalse(FuelConsumptionCalculator.exceedsTank(null, 50.0))
    }

    /** Регрессия: обе полные на одном пробеге давали нулевой отрезок, и расход пропадал совсем */
    @Test
    fun `полные на одном пробеге — расход без полного бака, а не пусто`() {
        val result = FuelConsumptionCalculator.averageConsumption(
            listOf(
                refueling(1, 100_000, 30.0),
                refueling(2, 100_500, 3.0, full = true),
                refueling(3, 100_500, 47.0, full = true)
            ),
            hasGasEquipment = false, fullTankMode = true, capacity = 60.0
        )!!
        assertEquals(50.0 / 500 * 100, result.per100Km, 1e-9)
        assertFalse(result.basedOnFullTanks)
        assertEquals(60.0 / 500 * 100, result.errorPer100Km!!, 1e-9)
    }

    /**
     * BUG-036: полных баков мало, среднее недостоверно и на экране скрыто — а отрезки
     * сравнивались с ним и помечались подозрительными.
     */
    @Test
    fun `с недостоверным средним отрезки не сравниваются`() {
        val list = listOf(
            refueling(1, 0, 50.0, full = true),
            refueling(2, 100, 5.0, full = true),
            refueling(3, 200, 10.0, full = true)
        )
        val huge = car.copy(tankVolume = 500.0)
        val average = FuelConsumptionCalculator.summarize(list, huge, fullTankMode = true).single().consumption!!
        assertTrue("условие теста: среднее недостоверно", average.isTooUncertain)

        val segments = FuelConsumptionCalculator.segmentsByRefueling(list, huge, fullTankMode = true)
        assertEquals(setOf(2L, 3L), segments.keys)
        assertTrue(segments.values.none { it.isOutlier })
    }
}
