package com.carlog.presentation.screens

import androidx.lifecycle.SavedStateHandle
import com.carlog.R
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.ConsumablePreferences
import com.carlog.data.repository.AccidentRepository
import com.carlog.data.repository.CarDocumentRepository
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ConsumableRepository
import com.carlog.data.repository.ExpenseRepository
import com.carlog.data.repository.FineRepository
import com.carlog.data.repository.ImmediateTransaction
import com.carlog.data.repository.OilTopUpRepository
import com.carlog.data.repository.PartRepository
import com.carlog.data.repository.RefuelingRepository
import com.carlog.domain.model.Expense
import com.carlog.presentation.components.EventPart
import com.carlog.presentation.screens.accidents.AddAccidentViewModel
import com.carlog.presentation.screens.breakdowns.AddBreakdownViewModel
import com.carlog.presentation.screens.consumables.ConsumablesUiState
import com.carlog.presentation.screens.consumables.ConsumablesViewModel
import com.carlog.presentation.screens.documents.DocumentsUiState
import com.carlog.presentation.screens.documents.DocumentsViewModel
import com.carlog.presentation.screens.expenses.AddExpenseViewModel
import com.carlog.presentation.screens.fines.FinesViewModel
import com.carlog.presentation.screens.refuelings.AddRefuelingViewModel
import com.carlog.presentation.screens.refuelings.RefuelingsViewModel
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.FormSave
import com.carlog.util.UiText
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

/** Поведение ViewModel из повторной проверки: BUG-090, 093, 101, 102, 108, 110, 113, 119 */
@OptIn(ExperimentalCoroutinesApi::class)
class SmallBugsViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val day = LocalDate.of(2025, 5, 1)
    private val locked = IllegalStateException("database is locked")
    private val cars = mockk<CarRepository>(relaxed = true) {
        every { getCarById(1) } returns flowOf(StatsFixtures.car())
    }

    @Test
    fun `снятая галочка «В сервисе» убирает стоимость работ и ошибку в ней`() = runTest(dispatcher) {
        val vm = AddBreakdownViewModel(
            mockk(relaxed = true), cars, mockk(relaxed = true), mockk(relaxed = true),
            mockk<ConsumablePreferences>(relaxed = true) { every { selectedCategories(any()) } returns flowOf(emptySet()) },
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), ImmediateTransaction,
            SavedStateHandle(mapOf("carId" to 1L))
        )
        advanceUntilIdle()
        vm.toggleServiceMaintenance(true)
        vm.updateServiceCost("1500")
        vm.updateServiceName("СТО Мотор")
        vm.updateServiceAddress("Ленина, 1")
        vm.toggleServiceMaintenance(false)

        // BUG-220: прятались, но сохранялись, и отчёт приписывал работу сервису
        assertEquals("", vm.state.value.serviceName + vm.state.value.serviceAddress)

        assertEquals("", vm.state.value.serviceCost)
        assertNull(vm.state.value.serviceCostError)
    }

    @Test
    fun `уход с формы ждёт конца сохранения и только потом решает о файлах`() = runTest(dispatcher) {
        val written = CompletableDeferred<Unit>()
        var saved = false
        var deleted = 0
        val scope = kotlinx.coroutines.CoroutineScope(dispatcher + kotlinx.coroutines.SupervisorJob())
        val save = FormSave { if (!saved) deleted++ }
        save.launch(scope) { written.await(); saved = true }
        advanceUntilIdle()
        scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
        save.onCleared()
        assertEquals("судьбу файлов решит сохранение", 0, deleted)

        written.complete(Unit)
        advanceUntilIdle()
        assertTrue("сохранение не оборвалось", saved)
        assertEquals(0, deleted)

        FormSave { deleted++ }.onCleared()
        assertEquals("без сохранения файлы удаляются сразу", 1, deleted)
    }

    @Test
    fun `сбой базы в списке показывается, а не роняет приложение`() = runTest(dispatcher) {
        val fine = StatsFixtures.fine(1, day, 500.0, paid = false)
        val fines = FinesViewModel(mockk<FineRepository>(relaxed = true) { coEvery { deleteFine(any()) } throws locked }, mockk(relaxed = true))
        fines.deleteFine(fine)
        val refuelings = RefuelingsViewModel(
            mockk<RefuelingRepository>(relaxed = true) { coEvery { deleteRefueling(any()) } throws locked },
            cars, mockk(relaxed = true), mockk(relaxed = true), dispatcher
        )
        refuelings.deleteRefueling(StatsFixtures.refueling(3, day, 2_000.0))
        advanceUntilIdle()

        assertEquals(UiText(R.string.error_deleting), fines.actionErrors.message.value)
        assertEquals(UiText(R.string.error_deleting), refuelings.actionErrors.message.value)
        fines.actionErrors.shown()
        assertNull(fines.actionErrors.message.value)
    }

    /** BUG-279: на журнале в тысячи заправок экран замирал — расход считался в главном потоке */
    @Test
    fun `расход топлива считается не в главном потоке`() = runTest(dispatcher) {
        var dispatched = 0
        val background = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                dispatched++
                dispatcher.dispatch(context, block)
            }
        }
        val list = (1L..3L).map { StatsFixtures.refueling(it, day, 2_000.0) }
        val viewModel = RefuelingsViewModel(
            mockk(relaxed = true) { every { getRefuelingsByCarId(1) } returns flowOf(list) },
            mockk(relaxed = true) { every { getCarById(1) } returns flowOf(StatsFixtures.car()) },
            mockk(relaxed = true),
            mockk(relaxed = true) { every { statisticsSettings(1) } returns flowOf(com.carlog.domain.model.StatisticsSettings()) },
            background
        )
        viewModel.setCarId(1)
        // BUG-280: до ответа базы список неизвестен, а не пуст
        assertNull(viewModel.refuelings.value)
        val job = backgroundScope.launch { viewModel.consumption.collect {} }
        advanceUntilIdle()
        assertTrue("расчёт прошёл мимо фонового диспетчера", dispatched > 0)
        assertEquals(1, viewModel.consumption.value.size)
        job.cancel()
    }

    @Test
    fun `установленный расходник виден, даже если его категория не выбрана`() = runTest(dispatcher) {
        val belt = StatsFixtures.consumable(1, day, 900.0).copy(category = "Ремень ГРМ", isActive = true)
        val once = belt.copy(id = 2, category = "Другое")
        val vm = ConsumablesViewModel(
            mockk<ConsumableRepository>(relaxed = true) {
                every { getActiveConsumablesByCarId(1) } returns flowOf(listOf(belt, once))
                every { getConsumablesByCategory(1, any()) } returns flowOf(emptyList())
            },
            cars,
            mockk<ConsumablePreferences>(relaxed = true) { every { selectedCategories(any()) } returns flowOf(emptySet()) },
            mockk<OilTopUpRepository>(relaxed = true) { every { getTopUpsByCarId(1) } returns flowOf(emptyList()) },
            mockk<AppPreferences>(relaxed = true) { every { oilConsumptionEnabled } returns flowOf(true) },
            mockk(relaxed = true), SavedStateHandle(mapOf("carId" to 1L))
        )
        advanceUntilIdle()
        val tiles = (vm.uiState.value as ConsumablesUiState.Success).activeConsumables
        assertEquals(1L, tiles.single { it.category == "Ремень ГРМ" }.consumable?.id)
        assertTrue("разовые позиции плитки не имеют", tiles.none { it.category == "Другое" })
    }

    @Test
    fun `пробег до правки расхода берётся до записи`() = runTest(dispatcher) {
        val stored = MutableStateFlow<Expense?>(StatsFixtures.expense(5, day, 700.0, mileage = 90_000))
        val expenses = mockk<ExpenseRepository>(relaxed = true) {
            every { getExpenseById(5) } returns stored
            // Запись успевает вернуться в подписку раньше, чем дочитают старый пробег
            coEvery { updateExpense(any()) } coAnswers { stored.value = firstArg(); kotlinx.coroutines.yield() }
        }
        val vm = AddExpenseViewModel(expenses, cars, mockk(relaxed = true), mockk(relaxed = true),
            SavedStateHandle(mapOf("carId" to 1L, "expenseId" to "5")))
        advanceUntilIdle()
        assertEquals("700", vm.cost.value)
        vm.updateTitle("Мойка")
        vm.updateMileage("60000")
        vm.saveExpense()
        advanceUntilIdle()

        coVerify { cars.updateCarMileageAfterEdit(1, 90_000, 60_000) }
    }

    @Test
    fun `автозаметка о ДТП — на языке приложения и узнаётся на обоих`() = runTest(dispatcher) {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val parts = mockk<PartRepository>(relaxed = true)
            val vm = AddAccidentViewModel(mockk<AccidentRepository>(relaxed = true), parts, cars, mockk(relaxed = true),
                ImmediateTransaction, SavedStateHandle(mapOf("carId" to 1L)))
            advanceUntilIdle()
            vm.updateMileage("60000")
            vm.updateDamageDescription("Bumper")
            vm.addPart(EventPart(name = "Bumper", price = 10.0))
            // Заметка, поставленная раньше по-русски, — тоже автоматическая
            vm.addPart(EventPart(name = "Clip", price = 1.0, notes = "Установлена после ДТП 01.02.2024"))
            vm.addPart(EventPart(name = "Lamp", price = 5.0, notes = "Своя заметка"))
            vm.saveAccident()
            advanceUntilIdle()

            coVerify { parts.insertPart(match { it.name == "Bumper" && it.notes!!.startsWith("Installed after the accident on ") }) }
            coVerify { parts.insertPart(match { it.name == "Clip" && it.notes!!.startsWith("Installed after the accident on ") }) }
            coVerify { parts.insertPart(match { it.name == "Lamp" && it.notes == "Своя заметка" }) }
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `наступил новый день — срок документа пересчитан`() = runTest(dispatcher) {
        val document = StatsFixtures.document(1, LocalDate.now(), 5_000.0)
        val vm = DocumentsViewModel(
            mockk<CarDocumentRepository>(relaxed = true) {
                every { getActiveDocuments(1) } returns flowOf(listOf(document))
                every { getArchivedDocuments(1) } returns flowOf(emptyList())
            },
            SavedStateHandle(mapOf("carId" to 1L))
        )
        advanceUntilIdle()
        val before = vm.uiState.value
        vm.refreshToday(LocalDate.now())
        advanceUntilIdle()
        assertSame("тот же день — пересчитывать нечего", before, vm.uiState.value)

        io.mockk.mockkObject(com.carlog.util.DocumentStatus)
        try {
            vm.refreshToday(LocalDate.now().plusDays(1))
            advanceUntilIdle()
            io.mockk.verify(atLeast = 1) { com.carlog.util.DocumentStatus.calculateStatus(document.expiryDate, any()) }
            assertTrue(vm.uiState.value is DocumentsUiState.Success)
        } finally {
            io.mockk.unmockkObject(com.carlog.util.DocumentStatus)
        }
    }

    @Test
    fun `запрос нового отсчёта переживает сбой вставки заправки`() = runTest(dispatcher) {
        coEvery { cars.isFuelResetPending(1) } returns true
        val repository = mockk<RefuelingRepository>(relaxed = true) {
            every { getRefuelingsByCarId(1) } returns flowOf(emptyList())
            coEvery { insertRefueling(any()) } throws locked
        }
        val vm = AddRefuelingViewModel(repository, cars, mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), SavedStateHandle())
        vm.setCarId(1, null)
        advanceUntilIdle()
        vm.onMileageChanged("61000")
        vm.onLitersChanged("40")
        vm.onTotalCostChanged("2000")
        vm.saveRefueling()
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.insertRefueling(match { it.isConsumptionResetPoint }) }
        coVerify(exactly = 0) { cars.setFuelResetPending(1, false) }

        coEvery { repository.insertRefueling(any()) } returns 1
        vm.saveRefueling()
        advanceUntilIdle()
        coVerify(exactly = 1) { cars.setFuelResetPending(1, false) }
    }
}
