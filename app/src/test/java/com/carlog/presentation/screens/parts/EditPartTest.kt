package com.carlog.presentation.screens.parts

import androidx.lifecycle.SavedStateHandle
import com.carlog.R
import com.carlog.data.repository.PartRepository
import com.carlog.domain.model.Part
import com.carlog.domain.model.QuantityPriceInput
import com.carlog.util.UiText
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** Форма запчасти: деньги, которые она принимает (BUG-072, BUG-074) */
@OptIn(ExperimentalCoroutinesApi::class)
class EditPartTest {

    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<PartRepository>(relaxed = true)
    private val part = Part(
        id = 7, carId = 1, name = "Рычаг", installDate = 1_000, installMileage = 40_000,
        installationType = "Сервис", price = 5_000.0, servicePrice = 1_500.0
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { repository.getPartById(7) } returns flowOf(part)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = AddPartViewModel(
        repository, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        SavedStateHandle(mapOf("carId" to 1L, "partId" to 7L))
    )

    @Test
    fun `работа запчасти из события не спрашивается и не теряется`() = runTest(dispatcher) {
        coEvery { repository.isPartOfEvent(part) } returns true
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(true, vm.state.value.isPartOfEvent)
        vm.updateServicePrice("мусор")
        vm.savePart()
        advanceUntilIdle()

        assertNull(vm.state.value.servicePriceError)
        coVerify { repository.updatePartFromCard(match { it.servicePrice == 1_500.0 }) }
    }

    @Test
    fun `отдельная запчасть работу сохраняет`() = runTest(dispatcher) {
        coEvery { repository.isPartOfEvent(part) } returns false
        val vm = viewModel()
        advanceUntilIdle()
        vm.updateServicePrice("2000")
        vm.savePart()
        advanceUntilIdle()

        coVerify { repository.updatePartFromCard(match { it.servicePrice == 2_000.0 }) }
    }

    @Test
    fun `отрицательная цена запчасти не сохраняется`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.updatePriceInput(QuantityPriceInput(price = "-100"))
        vm.savePart()
        advanceUntilIdle()

        assertEquals(UiText(R.string.error_amount_number), vm.state.value.priceError)
        coVerify(exactly = 0) { repository.updatePartFromCard(any()) }
    }
}
