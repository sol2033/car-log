package com.carlog.presentation.screens.refuelings

import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.RefuelingRepository
import com.carlog.domain.model.Refueling
import com.carlog.presentation.screens.statistics.StatsFixtures
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

/** Правка заправки переживает поворот экрана (BUG-002) */
@OptIn(ExperimentalCoroutinesApi::class)
class AddRefuelingRotationTest {

    private val dispatcher = StandardTestDispatcher()
    private val stored = MutableStateFlow<Refueling?>(StatsFixtures.refueling(3, LocalDate.of(2025, 5, 1), 2_000.0))

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `присадка и AdBlue дизеля сохраняются отдельно от цены топлива`() = runTest(dispatcher) {
        stored.value = stored.value!!.copy(fuelType = "Дизель")
        val repository = mockk<RefuelingRepository>(relaxed = true) { every { getRefuelingById(3) } returns stored }
        val vm = AddRefuelingViewModel(
            repository, mockk<CarRepository>(relaxed = true) { every { getCarById(1) } returns flowOf(StatsFixtures.car().copy(fuelType = "Дизель")) },
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), androidx.lifecycle.SavedStateHandle()
        )
        vm.setCarId(1, 3)
        advanceUntilIdle()
        assertEquals(false, vm.adBlue.value.on)
        vm.onAdditiveChanged(vm.additive.value.copy(on = true, name = "Цетан", cost = "300"))
        vm.onAdBlueChanged(vm.adBlue.value.copy(on = true, cost = "700"))
        vm.saveRefueling()
        advanceUntilIdle()

        io.mockk.coVerify {
            repository.updateRefueling(match {
                it.totalCost == 2_000.0 && it.spentCost == 3_000.0 && it.additiveName == "Цетан" && it.adBlueLiters == null
            })
        }
    }

    @Test
    fun `введённое не стирается поворотом и изменением записи в базе`() = runTest(dispatcher) {
        val vm = AddRefuelingViewModel(
            mockk<RefuelingRepository>(relaxed = true) { every { getRefuelingById(3) } returns stored },
            mockk<CarRepository>(relaxed = true) { every { getCarById(1) } returns flowOf(StatsFixtures.car()) },
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), androidx.lifecycle.SavedStateHandle()
        )
        vm.setCarId(1, 3)
        advanceUntilIdle()
        assertEquals("40", vm.liters.value)

        vm.onLitersChanged("45")
        vm.setCarId(1, 3)
        advanceUntilIdle()
        assertEquals("45", vm.liters.value)

        stored.value = stored.value!!.copy(notes = "другое")
        advanceUntilIdle()
        assertEquals("45", vm.liters.value)
    }

    /** BUG-293: запись с ценой, но без суммы (старая, импортированная) после правки оставалась бесплатной */
    @Test
    fun `по одной цене за литр сумма считается сама`() = runTest(dispatcher) {
        val repository = mockk<RefuelingRepository>(relaxed = true) { every { getRefuelingById(3) } returns stored }
        val vm = AddRefuelingViewModel(
            repository, mockk<CarRepository>(relaxed = true) { every { getCarById(1) } returns flowOf(StatsFixtures.car()) },
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), androidx.lifecycle.SavedStateHandle()
        )
        vm.setCarId(1, 3)
        advanceUntilIdle()
        vm.onLitersChanged("40")
        vm.onPricePerLiterChanged("60,33")
        vm.onTotalCostChanged("")
        vm.saveRefueling()
        advanceUntilIdle()
        io.mockk.coVerify { repository.updateRefueling(match { it.totalCost == 2_413.2 && it.pricePerLiter == 60.33 }) }
    }

    /** BUG-283: всем подряд подставлялся АИ-92 — первый в списке */
    @Test
    fun `новая заправка предлагает топливо последней, а выбранное руками не меняет`() = runTest(dispatcher) {
        val history = listOf(
            StatsFixtures.refueling(1, LocalDate.of(2025, 5, 1), 2_000.0).copy(fuelType = "АИ-92"),
            StatsFixtures.refueling(2, LocalDate.of(2025, 6, 1), 2_000.0).copy(fuelType = "АИ-95", isFullTank = true),
            // Газ снят вместе с оборудованием — предлагать его нельзя
            StatsFixtures.refueling(3, LocalDate.of(2025, 7, 1), 900.0).copy(fuelType = "Пропан")
        )
        fun form() = AddRefuelingViewModel(
            mockk<RefuelingRepository>(relaxed = true) { every { getRefuelingsByCarId(1) } returns flowOf(history) },
            mockk<CarRepository>(relaxed = true) { every { getCarById(1) } returns flowOf(StatsFixtures.car().copy(fuelType = "Бензин")) },
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), androidx.lifecycle.SavedStateHandle()
        )
        val vm = form()
        vm.setCarId(1)
        advanceUntilIdle()
        assertEquals("АИ-95", vm.fuelType.value)
        assertEquals(true, vm.isFullTank.value)

        val touched = form()
        touched.onFuelTypeChanged("АИ-100")
        touched.setCarId(1)
        advanceUntilIdle()
        assertEquals("АИ-100", touched.fuelType.value)
    }
}
