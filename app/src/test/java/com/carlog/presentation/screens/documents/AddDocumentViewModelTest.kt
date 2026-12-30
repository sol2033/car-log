package com.carlog.presentation.screens.documents

import androidx.lifecycle.SavedStateHandle
import com.carlog.R
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.CarDocumentRepository
import com.carlog.util.DateUtils
import com.carlog.domain.model.DocumentTypes
import com.carlog.util.UiText
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

/** BUG-264: документ сохранялся со сроком, который кончается раньше, чем начинается */
@OptIn(ExperimentalCoroutinesApi::class)
class AddDocumentViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<CarDocumentRepository>(relaxed = true) {
        coEvery { getActiveDocumentByType(any(), any()) } returns null
    }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun day(date: LocalDate) = DateUtils.startOfDayMillis(date)

    private fun form(type: String = DocumentTypes.OSAGO) = AddDocumentViewModel(
        repository, mockk<DataChangeNotifier>(relaxed = true), SavedStateHandle(mapOf("carId" to 1L, "type" to type))
    )

    @Test
    fun `срок раньше начала не сохраняется, исправленный — сохраняется`() = runTest(dispatcher) {
        val vm = form()
        vm.updateStartDate(day(LocalDate.of(2026, 5, 10)))
        vm.updateExpiryDate(day(LocalDate.of(2026, 5, 9)))
        vm.saveDocument()
        advanceUntilIdle()
        assertEquals(UiText(R.string.error_expiry_before_start), vm.expiryDateError.value)
        coVerify(exactly = 0) { repository.insertDocument(any()) }

        vm.updateStartDate(day(LocalDate.of(2026, 5, 9)))
        assertNull(vm.expiryDateError.value)
        vm.saveDocument()
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.insertDocument(any()) }
    }

    @Test
    fun `скрытое у налога начало сохранению не мешает`() = runTest(dispatcher) {
        val vm = form(DocumentTypes.VEHICLE_TAX)
        vm.updateStartDate(day(LocalDate.of(2027, 1, 1)))
        vm.updateExpiryDate(day(LocalDate.of(2026, 5, 9)))
        vm.saveDocument()
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.insertDocument(any()) }
    }
}
