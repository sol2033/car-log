package com.carlog.presentation.screens

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.R
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.ConsumablePreferences
import com.carlog.data.repository.AccidentRepository
import com.carlog.data.repository.BreakdownRepository
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ConsumableRepository
import com.carlog.data.repository.ImmediateTransaction
import com.carlog.data.repository.NameSuggestionRepository
import com.carlog.data.repository.OilTopUpRepository
import com.carlog.data.repository.PartRepository
import com.carlog.data.repository.RefuelingRepository
import com.carlog.presentation.screens.accidents.AccidentDetailState
import com.carlog.presentation.screens.breakdowns.BreakdownDetailUiState
import com.carlog.presentation.screens.breakdowns.BreakdownDetailViewModel
import com.carlog.presentation.screens.cardetail.CarDetailUiState
import com.carlog.presentation.screens.cardetail.CarDetailViewModel
import com.carlog.presentation.screens.accidents.AccidentDetailViewModel
import com.carlog.presentation.screens.breakdowns.AddBreakdownViewModel
import com.carlog.presentation.screens.consumables.AddConsumableViewModel
import com.carlog.presentation.screens.consumables.ConsumableDetailUiState
import com.carlog.presentation.screens.consumables.ConsumableDetailViewModel
import com.carlog.presentation.screens.consumables.ConsumablesUiState
import com.carlog.presentation.screens.consumables.ConsumablesViewModel
import com.carlog.presentation.screens.parts.AddPartViewModel
import com.carlog.presentation.screens.parts.PartDetailUiState
import com.carlog.presentation.screens.parts.PartDetailViewModel
import com.carlog.presentation.screens.parts.PartsViewModel
import com.carlog.presentation.screens.refuelings.AddRefuelingViewModel
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.UiText
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

/** Уход с экрана, сбой сохранения и смена дня: BUG-147, 149, 150, 152, 153, 154 */
@OptIn(ExperimentalCoroutinesApi::class)
class ExitAndFailureTest {

    private val dispatcher = StandardTestDispatcher()
    private val day = LocalDate.of(2025, 5, 1)
    private val part = StatsFixtures.part(1, day, 1_000.0)

    private val cars = mockk<CarRepository>(relaxed = true) { every { getCarById(1) } returns flowOf(StatsFixtures.car()) }
    private val parts = mockk<PartRepository>(relaxed = true) {
        every { getPartsByCarId(1) } returns flowOf(listOf(part))
        every { getPartById(1) } returns flowOf(part)
    }
    private val consumables = mockk<ConsumableRepository>(relaxed = true)
    private val topUps = mockk<OilTopUpRepository>(relaxed = true) { every { getTopUpsByCarId(1) } returns flowOf(emptyList()) }
    private val notifier = mockk<DataChangeNotifier>(relaxed = true)
    private val names = mockk<NameSuggestionRepository>(relaxed = true) {
        every { serviceNameSuggestions(any()) } returns flowOf(emptyList())
    }
    private val preferences = mockk<ConsumablePreferences>(relaxed = true) {
        every { selectedCategories(any()) } returns flowOf(emptySet())
        every { isFirstLaunch(any()) } returns flowOf(false)
        every { getIntervalMileage(any()) } returns flowOf(null)
        every { getIntervalDays(any()) } returns flowOf(null)
        every { getVolume(any()) } returns flowOf(null)
    }
    private val settings = mockk<AppPreferences>(relaxed = true) { every { oilConsumptionEnabled } returns flowOf(false) }

    private fun handle(vararg args: Pair<String, Any>) = SavedStateHandle(mapOf("carId" to 1L, *args))

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    // region BUG-147

    /** Действие начато, экран закрыт посреди записи — остальные шаги всё равно выполняются */
    private fun leaveDuring(vm: ViewModel, action: () -> Unit) {
        dispatcher.scheduler.advanceUntilIdle()
        action()
        dispatcher.scheduler.runCurrent()
        vm.viewModelScope.cancel()
        dispatcher.scheduler.advanceUntilIdle()
    }

    @Test
    fun `удаление и отметка из списка доводятся до конца`() = runTest(dispatcher) {
        coEvery { parts.deletePart(any()) } coAnswers { delay(100) }
        coEvery { parts.markBroken(any(), any(), any(), any()) } coAnswers { delay(100) }

        PartsViewModel(parts, cars, notifier, handle()).let { vm -> leaveDuring(vm) { vm.deletePart(part) } }
        coVerify(exactly = 1) { cars.updateCarMileageAfterDelete(1, 60_000) }
        verify(exactly = 1) { notifier.notifyDataChanged() }

        PartsViewModel(parts, cars, notifier, handle()).let { vm -> leaveDuring(vm) { vm.markPartAsBroken(part, 0, 90_000) } }
        coVerify(exactly = 1) { cars.updateCarMileageIfNeeded(1, 90_000) }
        verify(exactly = 2) { notifier.notifyDataChanged() }
    }

    @Test
    fun `удаление с карточки доводится до конца`() = runTest(dispatcher) {
        coEvery { parts.deletePart(any()) } coAnswers { delay(100) }
        PartDetailViewModel(parts, cars, notifier, handle("partId" to 1L)).let { vm -> leaveDuring(vm) { vm.deletePart(part) {} } }
        verify(exactly = 1) { notifier.notifyDataChanged() }

        val accidents = mockk<AccidentRepository>(relaxed = true) {
            every { getAccidentById(1) } returns flowOf(StatsFixtures.accident(1, day, 1_000.0))
            coEvery { deleteAccident(any(), any()) } coAnswers { delay(100); 70_000 }
        }
        AccidentDetailViewModel(accidents, cars, notifier, handle("accidentId" to 1L)).let { vm ->
            leaveDuring(vm) { vm.deleteAccident {} }
        }
        coVerify(exactly = 1) { cars.updateCarMileageAfterDelete(1, 70_000) }
        verify(exactly = 2) { notifier.notifyDataChanged() }
    }

    // endregion

    // region BUG-149

    @Test
    fun `пробег установки не может быть больше пробега поломки`() = runTest(dispatcher) {
        val broken = part.copy(isBroken = true, breakdownMileage = 70_000, breakdownDate = StatsFixtures.at(day), mileageDriven = 10_000)
        every { parts.getPartById(1) } returns flowOf(broken)
        coEvery { parts.isPartOfEvent(any()) } returns false
        val vm = AddPartViewModel(parts, cars, notifier, names, handle("partId" to 1L))
        advanceUntilIdle()

        vm.updateInstallMileage("70001")
        vm.savePart()
        advanceUntilIdle()
        assertEquals(UiText(R.string.error_install_mileage_above_breakdown, 70_000), vm.state.value.installMileageError)
        assertFalse(vm.state.value.isSaved)

        vm.updateInstallMileage("70000")
        vm.savePart()
        advanceUntilIdle()
        assertTrue(vm.state.value.isSaved)
    }

    // endregion

    // region BUG-150

    @Test
    fun `сбой удаления и отметки не заменяет список и карточку ошибкой`() = runTest(dispatcher) {
        coEvery { parts.deletePart(any()) } throws IllegalStateException("database is locked")
        coEvery { parts.markBroken(any(), any(), any(), any()) } throws IllegalStateException("database is locked")
        val list = PartsViewModel(parts, cars, notifier, handle())
        val card = PartDetailViewModel(parts, cars, notifier, handle("partId" to 1L))
        advanceUntilIdle()

        list.deletePart(part)
        card.deletePart(part) {}
        advanceUntilIdle()
        assertEquals(UiText(R.string.error_deleting), list.actionErrors.message.value)
        assertEquals(UiText(R.string.error_deleting), card.actionErrors.message.value)

        list.markPartAsBroken(part, 0, 90_000)
        card.markPartAsBroken(part, 0, 90_000)
        advanceUntilIdle()
        assertEquals(UiText(R.string.error_updating), list.actionErrors.message.value)
        assertEquals(UiText(R.string.error_updating), card.actionErrors.message.value)

        assertNull(list.uiState.value.error)
        assertEquals(listOf(part), list.uiState.value.parts)
        assertEquals(PartDetailUiState.Success(part), card.uiState.value)

        coEvery { parts.deletePart(any()) } returns Unit
        var left = 0
        card.deletePart(part) { left++ }
        advanceUntilIdle()
        assertEquals("после сбоя удалить можно ещё раз", 1, left)
    }

    /** BUG-292: карточка машины, ДТП, события и расходника при сбое действия сменялась экраном ошибки */
    @Test
    fun `сбой действия оставляет карточки машины, ДТП, события и расходника на месте`() = runTest(dispatcher) {
        val failure = IllegalStateException("database is locked")
        val deleting = UiText(R.string.error_deleting)
        var left = 0

        val car = StatsFixtures.car()
        coEvery { cars.updateMileage(any(), any()) } throws failure
        coEvery { cars.deleteCar(any()) } throws failure
        val carCard = CarDetailViewModel(cars, notifier, mockk(relaxed = true), handle()).also { it.loadCar(1) }
        advanceUntilIdle()
        carCard.updateMileage(1, 99_000)
        advanceUntilIdle()
        assertEquals(UiText(R.string.error_mileage_update), carCard.actionErrors.message.value)
        carCard.deleteCar(car) { left++ }
        advanceUntilIdle()
        assertEquals(deleting, carCard.actionErrors.message.value)
        assertEquals(CarDetailUiState.Success(car), carCard.uiState.value)

        val accident = StatsFixtures.accident(1, day, 1_000.0)
        val accidents = mockk<AccidentRepository>(relaxed = true) {
            every { getAccidentById(1) } returns flowOf(accident)
            coEvery { deleteAccident(any(), any()) } throws failure
        }
        val accidentCard = AccidentDetailViewModel(accidents, cars, notifier, handle("accidentId" to 1L))
        advanceUntilIdle()
        accidentCard.deleteAccident { left++ }
        advanceUntilIdle()
        assertEquals(deleting, accidentCard.actionErrors.message.value)
        assertEquals(AccidentDetailState.Success(accident), accidentCard.state.value)

        val event = StatsFixtures.breakdown(1, day, 1_000.0)
        every { consumables.getConsumablesByCarId(1) } returns flowOf(emptyList())
        val events = mockk<BreakdownRepository>(relaxed = true) {
            every { getBreakdownById(1) } returns flowOf(event)
            coEvery { deleteBreakdown(any(), any(), any()) } throws failure
        }
        val eventCard = BreakdownDetailViewModel(events, consumables, parts, cars, notifier, handle("breakdownId" to 1L))
        advanceUntilIdle()
        eventCard.deleteBreakdown(event) { left++ }
        advanceUntilIdle()
        assertEquals(deleting, eventCard.actionErrors.message.value)
        assertTrue(eventCard.uiState.value is BreakdownDetailUiState.Success)

        every { consumables.getConsumableById(1) } returns flowOf(StatsFixtures.consumable(1, day, 500.0))
        every { consumables.getConsumablesByCategory(any(), any()) } returns flowOf(emptyList())
        coEvery { consumables.deleteConsumable(any(), any()) } throws failure
        coEvery { consumables.updateConsumable(any()) } throws failure
        val item = ConsumableDetailViewModel(consumables, cars, topUps, settings, notifier, ImmediateTransaction, handle("consumableId" to 1L))
        advanceUntilIdle()
        item.deleteConsumable { left++ }
        advanceUntilIdle()
        assertEquals(deleting, item.actionError.value)
        item.replaceWithDifferentConsumable(StatsFixtures.at(day), 90_000) { _, _ -> left++ }
        advanceUntilIdle()
        assertEquals(UiText(R.string.error_replacing), item.actionError.value)
        assertTrue(item.uiState.value is ConsumableDetailUiState.Success)
        assertEquals(0, left)

        // После сбоя удалить можно ещё раз, а двойное нажатие удаляет один раз
        coEvery { accidents.deleteAccident(any(), any()) } returns 70_000
        accidentCard.deleteAccident { left++ }
        accidentCard.deleteAccident { left++ }
        advanceUntilIdle()
        assertEquals(1, left)
    }

    // endregion

    // region BUG-152

    @Test
    fun `сбой сохранения не откатывает набранное за это время`() = runTest(dispatcher) {
        coEvery { consumables.getConsumablesByCategory(any(), any()) } returns flowOf(emptyList())
        every { consumables.getConsumablesByCarId(any()) } returns flowOf(emptyList())
        coEvery { consumables.insertConsumable(any()) } coAnswers { delay(100); error("database is locked") }
        val consumable = AddConsumableViewModel(
            consumables, cars, notifier, preferences, settings, ImmediateTransaction, handle("category" to "Фильтр салонный")
        )
        advanceUntilIdle()
        consumable.updateCost("500")
        consumable.saveConsumable()
        runCurrent()
        consumable.updateNotes("набрано во время сохранения")
        advanceUntilIdle()
        assertEquals("набрано во время сохранения", consumable.state.value.notes)
        assertFalse(consumable.state.value.isSaving)
        assertTrue(consumable.state.value.error != null)

        val breakdowns = mockk<BreakdownRepository>(relaxed = true) {
            coEvery { insertBreakdown(any()) } coAnswers { delay(100); error("database is locked") }
        }
        val breakdown = AddBreakdownViewModel(
            breakdowns, cars, parts, consumables, preferences, settings, notifier, names, ImmediateTransaction, handle()
        )
        advanceUntilIdle()
        breakdown.updateTitle("ТО"); breakdown.updateDescription("Плановое"); breakdown.updateBreakdownMileage("61000")
        breakdown.saveBreakdown()
        runCurrent()
        breakdown.updateNotes("набрано во время сохранения")
        advanceUntilIdle()
        assertEquals("набрано во время сохранения", breakdown.state.value.notes)
        assertFalse(breakdown.state.value.isSaving)
        assertTrue(breakdown.state.value.error != null)
    }

    // endregion

    // region BUG-153

    private fun refuelingForm(repository: RefuelingRepository) =
        AddRefuelingViewModel(repository, cars, notifier, mockk(relaxed = true), mockk(relaxed = true), SavedStateHandle())

    @Test
    fun `о сохранённой заправке говорит состояние, и уход его не обрывает`() = runTest(dispatcher) {
        val repository = mockk<RefuelingRepository>(relaxed = true) {
            every { getRefuelingsByCarId(1) } returns flowOf(emptyList())
            coEvery { insertRefueling(any()) } coAnswers { delay(100); 1 }
        }
        val vm = refuelingForm(repository)
        vm.setCarId(1, null)
        advanceUntilIdle()
        vm.saveRefueling()
        advanceUntilIdle()
        assertFalse("поля не заполнены", vm.isSaved.value)
        assertFalse(vm.isSaving.value)

        vm.onMileageChanged("81000"); vm.onLitersChanged("40"); vm.onTotalCostChanged("2000")
        leaveDuring(vm) { vm.saveRefueling() }
        assertTrue(vm.isSaved.value)
        verify(exactly = 1) { notifier.notifyDataChanged() }
    }

    // endregion

    // region BUG-154

    @Test
    fun `срок расходника пересчитывается с новым днём`() = runTest(dispatcher) {
        val today = LocalDate.now()
        val item = StatsFixtures.consumable(1, today, 500.0).copy(isActive = true, replacementIntervalDays = 100, replacementIntervalMileage = null)
        every { consumables.getActiveConsumablesByCarId(1) } returns flowOf(listOf(item))
        every { consumables.getConsumablesByCategory(any(), any()) } returns flowOf(emptyList())
        every { consumables.getConsumableById(1) } returns flowOf(item)

        val list = ConsumablesViewModel(consumables, cars, preferences, topUps, settings, notifier, handle())
        val card = ConsumableDetailViewModel(consumables, cars, topUps, settings, notifier, ImmediateTransaction, handle("consumableId" to 1L))
        fun listDays() = (list.uiState.value as ConsumablesUiState.Success).activeConsumables
            .first { it.consumable?.id == 1L }.statusInfo?.remainingDays
        fun cardDays() = (card.uiState.value as ConsumableDetailUiState.Success).statusInfo.remainingDays
        advanceUntilIdle()
        assertEquals(100 to 100, listDays() to cardDays())

        list.refreshToday(today.plusDays(1))
        card.refreshToday(today.plusDays(1))
        advanceUntilIdle()
        assertEquals(99 to 99, listDays() to cardDays())
    }

    // endregion
}
