package com.carlog.presentation.screens

import com.carlog.util.UiText
import com.carlog.R
import androidx.lifecycle.SavedStateHandle
import com.carlog.data.integrity.DataIntegrityChecker
import com.carlog.data.integrity.IntegrityFinding
import com.carlog.data.preferences.IntegrityPreferences
import com.carlog.data.repository.CarDocumentRepository
import com.carlog.data.repository.CarRepository
import com.carlog.domain.model.CarDocument
import com.carlog.domain.model.DocumentTypes
import com.carlog.presentation.screens.documents.AddDocumentViewModel
import com.carlog.presentation.screens.integrity.DataCheckViewModel
import com.carlog.presentation.screens.parts.PartDetailViewModel
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.DateUtils
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

/** BUG-047…050: проверка данных, карточка запчасти, транспортный налог */
@OptIn(ExperimentalCoroutinesApi::class)
class LastBugsViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `ошибка исправления остаётся на экране после пересканирования`() = runTest(dispatcher) {
        val checker = mockk<DataIntegrityChecker>(relaxed = true) {
            coEvery { scan() } returns emptyList()
            coEvery { alignBreakdownPartsCost(any(), any()) } throws IllegalStateException("не вышло")
        }
        val preferences = mockk<IntegrityPreferences>(relaxed = true) { every { ignoredFindings } returns flowOf(emptySet()) }
        val vm = DataCheckViewModel(checker, preferences, mockk(relaxed = true), mockk(relaxed = true))
        advanceUntilIdle()

        vm.alignBreakdownCost(mockk<IntegrityFinding.BreakdownCostMismatch>(relaxed = true))
        advanceUntilIdle()
        assertEquals(UiText(R.string.error_data_fix), vm.uiState.value.error)
        assertEquals(false, vm.uiState.value.isLoading)

        vm.rescan()
        advanceUntilIdle()
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `карточка запчасти знает новый пробег машины`() = runTest(dispatcher) {
        val car = MutableStateFlow(StatsFixtures.car().copy(currentMileage = 50_000))
        val cars = mockk<CarRepository>(relaxed = true) {
            every { getCarById(1) } returns car
            coEvery { getCarByIdOnce(1) } answers { car.value }
        }
        val vm = PartDetailViewModel(
            mockk(relaxed = true), cars, mockk(relaxed = true), SavedStateHandle(mapOf("carId" to 1L, "partId" to 2L))
        )
        advanceUntilIdle()
        car.value = car.value.copy(currentMileage = 60_000)
        advanceUntilIdle()

        assertEquals(60_000, vm.currentCarMileage.value)
    }

    private fun at(year: Int, month: Int, day: Int) = DateUtils.startOfDayMillis(LocalDate.of(year, month, day))

    /** Сохраняет форму документа и возвращает, что ушло в базу */
    private fun saved(stored: CarDocument, edit: AddDocumentViewModel.() -> Unit): Pair<AddDocumentViewModel, CarDocument> {
        val result = slot<CarDocument>()
        val documents = mockk<CarDocumentRepository>(relaxed = true) {
            every { getDocumentById(6) } returns flowOf(stored)
            coEvery { getActiveDocumentByType(any(), any()) } returns null
            coEvery { updateDocument(capture(result)) } returns Unit
        }
        val vm = AddDocumentViewModel(
            documents, mockk(relaxed = true), SavedStateHandle(mapOf("carId" to 1L, "documentId" to "6"))
        )
        dispatcher.scheduler.advanceUntilIdle()
        vm.edit()
        vm.saveDocument()
        dispatcher.scheduler.advanceUntilIdle()
        return vm to result.captured
    }

    @Test
    fun `налог относится к месяцу начисления, а не к скрытой дате начала`() = runTest(dispatcher) {
        val policy = CarDocument(
            id = 6, carId = 1, type = DocumentTypes.OSAGO, startDate = at(2023, 1, 10), expiryDate = at(2024, 1, 10), cost = 5.0
        )
        val (_, tax) = saved(policy) {
            updateType(DocumentTypes.VEHICLE_TAX)
            updateExpiryDate(at(2025, 11, 5))
        }
        assertEquals(at(2025, 11, 5), tax.startDate)
        assertEquals(at(2026, 11, 5), tax.expiryDate)
    }

    @Test
    fun `налог от 29 февраля при правке остаётся 29 февраля`() = runTest(dispatcher) {
        val tax = CarDocument(
            id = 6, carId = 1, type = DocumentTypes.VEHICLE_TAX, startDate = at(2024, 2, 29), expiryDate = at(2025, 2, 28)
        )
        val (vm, _) = saved(tax) {}
        assertEquals(at(2024, 2, 29), vm.expiryDate.value)

        // Старая запись с посторонней датой начала читается по сроку
        val (old, repaired) = saved(tax.copy(startDate = at(2020, 1, 1), expiryDate = at(2026, 3, 5))) {}
        assertEquals(at(2025, 3, 5), old.expiryDate.value)
        assertEquals(at(2025, 3, 5), repaired.startDate)
    }
}
