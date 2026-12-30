package com.carlog.presentation.screens

import androidx.lifecycle.SavedStateHandle
import com.carlog.R
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.ConsumablePreferences
import com.carlog.data.repository.BreakdownRepository
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ConsumableRepository
import com.carlog.data.repository.ImmediateTransaction
import com.carlog.data.repository.NameSuggestionRepository
import com.carlog.data.repository.PartRepository
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.MaintenanceType
import com.carlog.presentation.components.EventPart
import com.carlog.presentation.screens.accidents.AddAccidentViewModel
import com.carlog.presentation.screens.breakdowns.AddBreakdownViewModel
import com.carlog.presentation.screens.breakdowns.TemporaryConsumable
import com.carlog.presentation.screens.car.AddCarViewModel
import com.carlog.presentation.screens.consumables.AddConsumableViewModel
import com.carlog.presentation.screens.parts.AddPartViewModel
import com.carlog.presentation.screens.statistics.StatsFixtures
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

/** Формы третьей проверки: BUG-120, 123, 124, 132, 133, 136, 143 */
@OptIn(ExperimentalCoroutinesApi::class)
class ThirdAuditFormsTest {

    private val dispatcher = StandardTestDispatcher()
    private val filter = "Фильтр салонный"
    private val day = LocalDate.of(2025, 5, 1)

    private val consumables = mockk<ConsumableRepository>(relaxed = true)
    private val cars = mockk<CarRepository>(relaxed = true)
    private val parts = mockk<PartRepository>(relaxed = true)
    private val breakdowns = mockk<BreakdownRepository>(relaxed = true)
    private val preferences = mockk<ConsumablePreferences>(relaxed = true) {
        every { selectedCategories(any()) } returns flowOf(emptySet())
        every { getIntervalMileage(any()) } returns flowOf(null)
        every { getIntervalDays(any()) } returns flowOf(null)
        every { getVolume(any()) } returns flowOf(null)
    }
    private val settings = mockk<AppPreferences>(relaxed = true) {
        every { oilConsumptionEnabled } returns flowOf(false)
    }

    /** Снят на 80 000, нового не поставили */
    private val removed = StatsFixtures.consumable(1, day, 500.0, mileage = 70_000).copy(
        category = filter, isActive = false, replacementMileage = 80_000, replacementDate = StatsFixtures.at(day.plusDays(200))
    )
    private val today = StatsFixtures.at(day.plusDays(200))

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { cars.getCarById(1) } returns flowOf(StatsFixtures.car())
        chain(removed)
        coEvery { consumables.insertConsumable(any()) } returns 100
        coEvery { breakdowns.insertBreakdown(any()) } returns 5
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun chain(vararg items: Consumable) {
        every { consumables.getConsumablesByCategory(1, filter) } returns flowOf(items.toList())
        every { consumables.getConsumablesByCarId(1) } returns flowOf(items.toList())
    }

    private fun consumableForm(vararg args: Pair<String, Any>) = AddConsumableViewModel(
        consumables, cars, mockk(relaxed = true), preferences, settings, ImmediateTransaction,
        SavedStateHandle(mapOf("carId" to 1L, "category" to filter, *args))
    ).also {
        dispatcher.scheduler.advanceUntilIdle()
        it.updateCost("500")
        if (args.isEmpty()) it.updateInstallationDate(today)
    }

    private fun breakdownForm(breakdownId: Long? = null) = AddBreakdownViewModel(
        breakdowns, cars, parts, consumables, preferences, settings, mockk(relaxed = true),
        mockk<NameSuggestionRepository>(relaxed = true) { every { serviceNameSuggestions(any()) } returns flowOf(emptyList()) },
        ImmediateTransaction,
        SavedStateHandle(buildMap { put("carId", 1L); breakdownId?.let { put("breakdownId", it) } })
    ).also { dispatcher.scheduler.advanceUntilIdle() }

    private val newFilter = TemporaryConsumable(
        category = filter, manufacturer = null, articleNumber = null, cost = 500.0, isInstalledAtService = false,
        serviceCost = null, volume = null, replacementIntervalMileage = null, replacementIntervalDays = null, notes = null
    )

    // region BUG-120

    @Test
    fun `замена «на другой» с исправленным пробегом — новый расходник текущий`() = runTest(dispatcher) {
        listOf("79500", "80500").forEach { mileage ->
            val vm = consumableForm("date" to removed.replacementDate!!, "mileage" to 80_000)
            vm.updateInstallationMileage(mileage)
            vm.saveConsumable()
            advanceUntilIdle()

            assertTrue(mileage, vm.state.value.isSaved)
            coVerify { consumables.insertConsumable(match { it.isActive && it.replacementMileage == null && it.installationMileage == mileage.toInt() }) }
            coVerify { consumables.updateConsumable(match { it.id == 1L && !it.isActive && it.replacementMileage == mileage.toInt() }) }
        }
        // Пробег машины мог держаться на прежнем пробеге снятия
        coVerify(exactly = 1) { cars.updateCarMileageAfterEdit(1, 80_000, 79_500) }
        coVerify(exactly = 1) { cars.updateCarMileageAfterEdit(1, null, 80_500) }
    }

    @Test
    fun `прошлый снят позже новой установки — форма спрашивает`() = runTest(dispatcher) {
        val vm = consumableForm()
        vm.updateInstallationMileage("75000")
        vm.saveConsumable()
        advanceUntilIdle()

        assertEquals(listOf(1L), vm.state.value.removedLaterQuestion?.removed?.map { it.id })
        assertFalse(vm.state.value.isSaving)
        coVerify(exactly = 0) { consumables.insertConsumable(any()) }

        vm.answerRemovedLater(isCurrent = true)
        advanceUntilIdle()
        assertTrue(vm.state.value.isSaved)
        coVerify { consumables.insertConsumable(match { it.isActive }) }
        coVerify { consumables.updateConsumable(match { it.id == 1L && it.replacementMileage == 75_000 }) }
    }

    @Test
    fun `ответ «уже снят» отправляет новый в историю`() = runTest(dispatcher) {
        val vm = consumableForm()
        vm.updateInstallationMileage("75000")
        vm.saveConsumable()
        advanceUntilIdle()
        vm.answerRemovedLater(isCurrent = false)
        advanceUntilIdle()

        assertTrue(vm.state.value.isSaved)
        coVerify { consumables.insertConsumable(match { !it.isActive && it.replacementMileage == 80_000 }) }
    }

    @Test
    fun `вопрос закрыли — ничего не сохранено, другой пробег спрашивает заново`() = runTest(dispatcher) {
        val vm = consumableForm()
        vm.updateInstallationMileage("75000")
        vm.saveConsumable()
        advanceUntilIdle()
        vm.dismissRemovedLaterQuestion()
        assertNull(vm.state.value.removedLaterQuestion)

        vm.updateInstallationMileage("76000")
        vm.saveConsumable()
        advanceUntilIdle()
        assertEquals(76_000, vm.state.value.removedLaterQuestion?.installationMileage)
        coVerify(exactly = 0) { consumables.insertConsumable(any()) }
    }

    private fun AddBreakdownViewModel.fill(mileage: String, date: Long = today) {
        updateTitle("ТО"); updateDescription("Плановое"); updateBreakdownMileage(mileage); updateBreakdownDate(date)
        addTemporaryConsumable(newFilter)
    }

    @Test
    fun `ТО раньше снятия прошлого расходника тоже спрашивает`() = runTest(dispatcher) {
        val vm = breakdownForm()
        vm.fill("75000")
        vm.saveBreakdown()
        advanceUntilIdle()
        assertNotNull(vm.state.value.removedLaterQuestion)
        coVerify(exactly = 0) { breakdowns.insertBreakdown(any()) }

        vm.answerRemovedLater(isCurrent = true)
        advanceUntilIdle()
        assertTrue(vm.state.value.isSaved)
        coVerify { consumables.insertConsumable(match { it.isActive && it.installationMileage == 75_000 }) }
        coVerify { cars.updateCarMileageAfterDelete(1, 80_000) }
    }

    // endregion

    /** BUG-124 */
    @Test
    fun `пропущенное ТО с сегодняшней датой не сохраняется`() = runTest(dispatcher) {
        chain(removed, removed.copy(id = 2, isActive = true, installationMileage = 80_000,
            installationDate = removed.replacementDate!!, replacementMileage = null, replacementDate = null))
        val late = StatsFixtures.at(day.plusDays(600))
        val expected = UiText(R.string.error_consumable_dates_contradict)

        val consumable = consumableForm()
        consumable.updateInstallationMileage("75000")
        consumable.updateInstallationDate(late)
        consumable.saveConsumable()
        val breakdown = breakdownForm()
        breakdown.fill("75000", late)
        breakdown.saveBreakdown()
        advanceUntilIdle()

        assertEquals(expected, consumable.state.value.error)
        assertEquals(expected, breakdown.state.value.error)
        coVerify(exactly = 0) { consumables.insertConsumable(any()) }
        coVerify(exactly = 0) { breakdowns.insertBreakdown(any()) }
    }

    // region BUG-123

    @Test
    fun `у позиции события дата и пробег не меняются`() = runTest(dispatcher) {
        val part = StatsFixtures.part(7, day, 1_000.0)
        every { parts.getPartById(7) } returns flowOf(part)
        coEvery { parts.isPartOfEvent(part) } returns true
        val partForm = AddPartViewModel(
            parts, cars, mockk(relaxed = true), mockk(relaxed = true) { every { serviceNameSuggestions(any()) } returns flowOf(emptyList()) },
            SavedStateHandle(mapOf("carId" to 1L, "partId" to 7L))
        )
        every { consumables.getConsumableById(1) } returns flowOf(removed.copy(linkedMaintenanceId = 5))
        val consumableForm = AddConsumableViewModel(
            consumables, cars, mockk(relaxed = true), preferences, settings, ImmediateTransaction,
            SavedStateHandle(mapOf("carId" to 1L, "consumableId" to 1L))
        )
        advanceUntilIdle()
        partForm.updateInstallMileage("1"); partForm.updateInstallDate(1)
        consumableForm.updateInstallationMileage("1"); consumableForm.updateInstallationDate(1)

        assertEquals("60000" to part.installDate, partForm.state.value.let { it.installMileage to it.installDate })
        assertEquals("70000" to removed.installationDate, consumableForm.state.value.let { it.installationMileage to it.installationDate })
    }

    /** Пробег позиции подняли на её экране до правки — событие вернуло свой, а машина осталась на чужом */
    @Test
    fun `событие опускает пробег позиции — пробег машины пересчитан`() = runTest(dispatcher) {
        val part = StatsFixtures.part(7, day, 1_000.0, mileage = 95_000)
        every { parts.getPartById(7) } returns flowOf(part)
        every { breakdowns.getBreakdownById(5) } returns
            flowOf(StatsFixtures.breakdown(5, day, 1_000.0, partIds = listOf(7)).copy(description = "Стук"))
        val vm = breakdownForm(5)
        vm.saveBreakdown()
        advanceUntilIdle()

        assertTrue(vm.state.value.isSaved)
        coVerify { cars.updateCarMileageAfterDelete(1, 95_000) }
    }

    // endregion

    // region BUG-132, 133, 143

    @Test
    fun `форма ДТП знает о подсвеченных полях, скрытые не считаются`() = runTest(dispatcher) {
        val vm = AddAccidentViewModel(
            mockk(relaxed = true), parts, cars, mockk(relaxed = true), ImmediateTransaction, SavedStateHandle(mapOf("carId" to 1L))
        )
        advanceUntilIdle()
        assertFalse(vm.state.value.hasFieldErrors)
        vm.toggleOsagoPayout(true); vm.updateOsagoPayout("мусор")
        vm.saveAccident()
        assertTrue(vm.state.value.hasFieldErrors)

        vm.updateDamageDescription("Бампер")
        assertTrue("ошибка выплаты осталась", vm.state.value.hasFieldErrors)
        vm.toggleOsagoPayout(false)
        assertFalse(vm.state.value.hasFieldErrors)
    }

    @Test
    fun `ремонтная запчасть делает событие ремонтом, что бы ни было выбрано руками`() = runTest(dispatcher) {
        val vm = breakdownForm()
        vm.updateMaintenanceType(MaintenanceType.MODIFICATION)
        assertFalse(MaintenanceType.REPAIR in vm.state.value.eventTypes)
        vm.toggleUseGeneralPartsCost(false)
        vm.addPart(EventPart(name = "Рычаг", price = 100.0, maintenanceType = MaintenanceType.REPAIR))
        assertTrue(MaintenanceType.REPAIR in vm.state.value.eventTypes)
    }

    @Test
    fun `ошибка поля гаснет вместе с исправлением`() = runTest(dispatcher) {
        fun broken() = breakdownForm().apply {
            updateTitle("Ремонт"); updateDescription("Стук"); updateServiceCost("абв")
        }
        listOf<Pair<String, AddBreakdownViewModel.() -> Unit>>(
            "работы списком" to { toggleUseGeneralServiceCost(false) },
            "гарантия" to { toggleWarrantyRepair(true) }
        ).forEach { (name, fix) ->
            val vm = broken()
            vm.saveBreakdown()
            assertNotNull(name, vm.state.value.serviceCostError)
            vm.fix()
            assertFalse(name, vm.state.value.hasFieldErrors)
        }
        listOf<Pair<String, AddBreakdownViewModel.() -> Unit>>(
            "добавили запчасть" to { addPart(EventPart(name = "Рычаг", price = 100.0)) },
            "вернулись к сумме" to { toggleUseGeneralPartsCost(true) }
        ).forEach { (name, fix) ->
            val vm = breakdownForm()
            vm.updateTitle("Ремонт"); vm.updateDescription("Стук"); vm.toggleUseGeneralPartsCost(false)
            vm.saveBreakdown()
            assertNotNull(name, vm.state.value.partsCostError)
            vm.fix()
            assertFalse(name, vm.state.value.hasFieldErrors)
        }

        val consumable = consumableForm()
        consumable.updateCost("")
        consumable.saveConsumable()
        assertNotNull(consumable.state.value.costError)
        consumable.updateCost("5")
        assertNull(consumable.state.value.costError)
    }

    /** BUG-136 и BUG-143 */
    @Test
    fun `форма машины не стирает год и гасит ошибку пробега покупки`() = runTest(dispatcher) {
        val vm = AddCarViewModel(cars, mockk(relaxed = true), settings, SavedStateHandle())
        advanceUntilIdle()
        vm.updateBrand("Lada"); vm.updateModel("Vesta"); vm.updateYear("2015.")
        vm.updateCurrentMileage("100"); vm.updatePurchaseMileage("200")
        vm.saveCar()
        advanceUntilIdle()

        assertNotNull(vm.state.value.yearError)
        assertNotNull(vm.state.value.purchaseMileageError)
        coVerify(exactly = 0) { cars.insertCar(any()) }
        vm.updateYear("2015"); vm.updatePurchaseMileage("50")
        assertNull(vm.state.value.yearError)
        assertNull(vm.state.value.purchaseMileageError)
    }

    // endregion
}
