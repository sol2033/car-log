package com.carlog.presentation.screens

import androidx.lifecycle.SavedStateHandle
import com.carlog.R
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.ConsumablePreferences
import com.carlog.data.preferences.ignoringDiskErrors
import com.carlog.data.repository.AccidentRepository
import com.carlog.data.repository.BreakdownRepository
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ConsumableRepository
import com.carlog.data.repository.ImmediateTransaction
import com.carlog.data.repository.NameSuggestionRepository
import com.carlog.data.repository.PartRepository
import com.carlog.domain.model.Breakdown
import com.carlog.domain.model.Car
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.Part
import com.carlog.domain.model.WorkItem
import com.carlog.presentation.components.EventPart
import com.carlog.presentation.screens.accidents.AddAccidentViewModel
import com.carlog.presentation.screens.breakdowns.AddBreakdownViewModel
import com.carlog.presentation.screens.car.AddCarViewModel
import com.carlog.presentation.screens.consumables.AddConsumableViewModel
import com.carlog.presentation.screens.info.AppInfoViewModel
import com.carlog.presentation.screens.language.LanguageSelectionViewModel
import com.carlog.presentation.screens.parts.AddPartViewModel
import com.carlog.presentation.screens.parts.PartDetailViewModel
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.presentation.screens.welcome.WelcomeViewModel
import com.carlog.util.UiText
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

/** Формы и карточки: BUG-177, 178, 180, 196, 198–200, 202, 203, 207, 208 */
@OptIn(ExperimentalCoroutinesApi::class)
class FifthAuditFormsTest {

    private val dispatcher = StandardTestDispatcher()
    private val day = LocalDate.of(2025, 5, 1)
    private val parts = mockk<PartRepository>(relaxed = true)
    private val breakdowns = mockk<BreakdownRepository>(relaxed = true)
    private val accidents = mockk<AccidentRepository>(relaxed = true)
    private val consumables = mockk<ConsumableRepository>(relaxed = true) {
        every { getConsumablesByCarId(1) } returns flowOf(emptyList())
    }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun breakdownForm(event: Breakdown): AddBreakdownViewModel {
        every { breakdowns.getBreakdownById(event.id) } returns flowOf(event)
        return AddBreakdownViewModel(
            breakdowns, mockk(relaxed = true), parts, consumables,
            mockk<ConsumablePreferences>(relaxed = true) { every { selectedCategories(any()) } returns flowOf(emptySet()) },
            mockk(relaxed = true), mockk(relaxed = true),
            mockk<NameSuggestionRepository>(relaxed = true) { every { serviceNameSuggestions(any()) } returns flowOf(emptyList()) },
            ImmediateTransaction, SavedStateHandle(mapOf("carId" to 1L, "breakdownId" to event.id))
        ).also { dispatcher.scheduler.advanceUntilIdle() }
    }

    // region BUG-177

    @Test
    fun `пустой список работ не сохраняется нулём`() = runTest(dispatcher) {
        val vm = breakdownForm(StatsFixtures.breakdown(5, day, 0.0, serviceCost = 4_000.0).copy(description = "x", isServiceMaintenance = true))
        vm.toggleUseGeneralServiceCost(false)
        vm.saveBreakdown()
        advanceUntilIdle()
        assertEquals(UiText(R.string.error_add_work), vm.state.value.serviceCostError)
        assertFalse(vm.state.value.isSaved)

        vm.addWorkItem(WorkItem("Замена рычага", 4_000.0))
        assertNull(vm.state.value.serviceCostError)
        vm.saveBreakdown()
        advanceUntilIdle()
        assertTrue(vm.state.value.isSaved)
        coVerify { breakdowns.updateBreakdown(match { it.serviceCost == 4_000.0 && it.workItems?.size == 1 }) }
    }

    @Test
    fun `на спрятанный список работ форма не жалуется`() = runTest(dispatcher) {
        val warranty = breakdownForm(StatsFixtures.breakdown(5, day, 0.0).copy(description = "x", isServiceMaintenance = true))
        warranty.toggleUseGeneralServiceCost(false)
        warranty.toggleWarrantyRepair(true)
        warranty.saveBreakdown()
        advanceUntilIdle()
        assertTrue(warranty.state.value.isSaved)

        val self = breakdownForm(StatsFixtures.breakdown(6, day, 0.0).copy(description = "x", isServiceMaintenance = true))
        self.toggleUseGeneralServiceCost(false)
        self.toggleServiceMaintenance(false)
        self.saveBreakdown()
        advanceUntilIdle()
        assertTrue(self.state.value.isSaved)
    }

    // endregion
    // region BUG-178

    /** Было две запчасти за 3 000 и 2 000, первую удалили в модуле «Запчасти» */
    private fun withDeletedPart(): AddBreakdownViewModel {
        every { parts.getPartById(2) } returns flowOf(StatsFixtures.part(2, day, 2_000.0))
        return breakdownForm(StatsFixtures.breakdown(5, day, 5_000.0, partIds = listOf(2)).copy(description = "x"))
    }

    @Test
    fun `правка названия не уменьшает стоимость события с удалённой запчастью`() = runTest(dispatcher) {
        val vm = withDeletedPart()
        assertEquals(3_000.0, vm.state.value.unlistedPartsCost, 0.001)
        vm.updateTitle("Другое название")
        vm.saveBreakdown()
        advanceUntilIdle()
        coVerify { breakdowns.updateBreakdown(match { it.partsCost == 5_000.0 && it.totalCost == 5_000.0 }) }
    }

    @Test
    fun `сумму не из списка можно убрать, а у сходящегося события её нет`() = runTest(dispatcher) {
        val vm = withDeletedPart()
        vm.removeUnlistedPartsCost()
        vm.saveBreakdown()
        advanceUntilIdle()
        coVerify { breakdowns.updateBreakdown(match { it.partsCost == 2_000.0 }) }

        val exact = breakdownForm(StatsFixtures.breakdown(6, day, 2_000.0, partIds = listOf(2)))
        assertEquals(0.0, exact.state.value.unlistedPartsCost, 0.0)
        val cheaper = breakdownForm(StatsFixtures.breakdown(7, day, 1_500.0, partIds = listOf(2)))
        assertEquals("цену запчасти подняли на её экране", 0.0, cheaper.state.value.unlistedPartsCost, 0.0)
        val general = breakdownForm(StatsFixtures.breakdown(8, day, 1_500.0))
        assertEquals(1_500.0, general.state.value.calculatedPartsCost, 0.001)
    }

    // endregion
    // region BUG-180

    private fun accidentForm(repairCost: Double, partIds: List<Long>? = null): AddAccidentViewModel {
        every { accidents.getAccidentById(7) } returns flowOf(StatsFixtures.accident(7, day, repairCost, partIds))
        return AddAccidentViewModel(
            accidents, parts, mockk(relaxed = true), mockk(relaxed = true), ImmediateTransaction,
            SavedStateHandle(mapOf("carId" to 1L, "accidentId" to 7L))
        ).also { dispatcher.scheduler.advanceUntilIdle() }
    }

    private fun bumper(price: Double) = EventPart(name = "Бампер", price = price)

    @Test
    fun `переход с общей суммы на список запчастей не удваивает ремонт`() = runTest(dispatcher) {
        val vm = accidentForm(20_000.0)
        vm.toggleRepairMethod(true)
        assertEquals("одни работы — тоже возможный случай", "20000", vm.state.value.serviceCost)
        vm.addPart(bumper(15_000.0))
        assertEquals("5000", vm.state.value.serviceCost)
        vm.updatePart(0, bumper(12_000.0))
        assertEquals("8000", vm.state.value.serviceCost)
        vm.saveAccident()
        advanceUntilIdle()
        coVerify { accidents.updateAccident(match { it.repairCost == 20_000.0 }) }
    }

    @Test
    fun `введённую стоимость работ запчасти не меняют`() = runTest(dispatcher) {
        val vm = accidentForm(20_000.0)
        vm.updateTotalRepairCost("30000")
        vm.toggleRepairMethod(true)
        vm.addPart(bumper(40_000.0))
        assertEquals("запчасти дороже прежней суммы", "", vm.state.value.serviceCost)
        vm.updateServiceCost("7000")
        vm.addPart(bumper(1_000.0))
        vm.removePart(1)
        assertEquals("7000", vm.state.value.serviceCost)

        every { parts.getPartById(2) } returns flowOf(StatsFixtures.part(2, day, 2_000.0))
        val listed = accidentForm(5_000.0, partIds = listOf(2))
        listed.addPart(bumper(1_000.0))
        assertEquals("у ДТП со списком работы свои", "3000", listed.state.value.serviceCost)
    }

    // endregion

    // region BUG-196, 198

    private val filter = StatsFixtures.consumable(1, day, 500.0, mileage = 50_000)
        .copy(isActive = false, replacementMileage = 60_000, replacementDate = StatsFixtures.at(day.plusDays(100)))
    private val newer = StatsFixtures.consumable(2, day.plusDays(100), 500.0, mileage = 60_000)

    private fun consumableForm(edited: Consumable, vararg others: Consumable): AddConsumableViewModel {
        every { consumables.getConsumableById(edited.id) } returns flowOf(edited)
        every { consumables.getConsumablesByCarId(1) } returns flowOf(listOf(edited, *others))
        return AddConsumableViewModel(
            consumables, mockk(relaxed = true), mockk(relaxed = true),
            mockk<ConsumablePreferences>(relaxed = true) {
                every { getIntervalMileage(any()) } returns flowOf(null)
                every { getIntervalDays(any()) } returns flowOf(null)
                every { getVolume(any()) } returns flowOf(null)
            },
            mockk(relaxed = true), ImmediateTransaction,
            SavedStateHandle(mapOf("carId" to 1L, "consumableId" to edited.id))
        ).also { dispatcher.scheduler.advanceUntilIdle() }
    }

    @Test
    fun `дату позже следующей замены форма расходника не сохраняет`() = runTest(dispatcher) {
        val vm = consumableForm(newer, filter)
        vm.updateInstallationDate(StatsFixtures.at(day.minusDays(10)))
        vm.saveConsumable()
        advanceUntilIdle()
        assertFalse(vm.state.value.isSaved)
        assertEquals(UiText(R.string.error_consumable_dates_contradict), vm.state.value.error)
        coVerify(exactly = 0) { consumables.updateConsumable(any()) }
    }

    @Test
    fun `перенос ТО раньше прошлой замены форма события не сохраняет`() = runTest(dispatcher) {
        val linked = newer.copy(linkedMaintenanceId = 5)
        every { consumables.getConsumableById(2) } returns flowOf(linked)
        every { consumables.getConsumablesByCarId(1) } returns flowOf(listOf(filter, linked))
        val vm = breakdownForm(
            StatsFixtures.breakdown(5, day.plusDays(100), 500.0).copy(description = "x", linkedConsumableIds = listOf(2))
        )
        assertEquals(1, vm.state.value.temporaryConsumables.size)
        vm.updateBreakdownDate(StatsFixtures.at(day.minusDays(10)))
        vm.saveBreakdown()
        advanceUntilIdle()
        assertFalse(vm.state.value.isSaved)
        assertEquals(UiText(R.string.error_consumable_dates_contradict), vm.state.value.error)
    }

    @Test
    fun `штуки не остаются у жидкости`() = runTest(dispatcher) {
        val plugs = newer.copy(category = "Свечи зажигания", cost = 4_000.0, quantity = 4)
        val same = consumableForm(plugs)
        same.saveConsumable()
        advanceUntilIdle()
        coVerify { consumables.updateConsumable(match { it.quantity == 4 }) }

        val vm = consumableForm(plugs)
        vm.updateCategory("Масло в двигателе")
        vm.updateVolume("4")
        vm.saveConsumable()
        advanceUntilIdle()
        assertTrue("${vm.state.value}", vm.state.value.isSaved)
        coVerify { consumables.updateConsumable(match { it.quantity == 1 && it.cost == 4_000.0 }) }
    }

    // endregion
    // region BUG-199, 200

    private fun partForm(part: Part, inEvent: Boolean): AddPartViewModel {
        every { parts.getPartById(part.id) } returns flowOf(part)
        coEvery { parts.isPartOfEvent(part) } returns inEvent
        return AddPartViewModel(
            parts, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            SavedStateHandle(mapOf("carId" to 1L, "partId" to part.id))
        ).also { dispatcher.scheduler.advanceUntilIdle() }
    }

    @Test
    fun `метку «ДТП» на экране запчасти не снять, а форма ДТП её возвращает`() = runTest(dispatcher) {
        val crashed = StatsFixtures.part(2, day, 2_000.0).copy(installationType = "ДТП")
        val linked = partForm(crashed, inEvent = true)
        linked.updateInstallationType("Сервис")
        assertEquals("ДТП", linked.state.value.installationType)
        val alone = partForm(crashed, inEvent = false)
        alone.updateInstallationType("Сервис")
        assertEquals("ДТП удалили — выбор свободный", "Сервис", alone.state.value.installationType)

        every { parts.getPartById(2) } returns flowOf(crashed.copy(installationType = "Сервис"))
        val accident = accidentForm(2_000.0, partIds = listOf(2))
        accident.saveAccident()
        advanceUntilIdle()
        coVerify { parts.updatePart(match { it.id == 2L && it.installationType == "ДТП" }) }
    }

    @Test
    fun `способ установки меняется только вместе с галочкой «в сервисе»`() = runTest(dispatcher) {
        every { parts.getPartById(2) } returns flowOf(StatsFixtures.part(2, day, 2_000.0))
        // Записи 1.0.x: работа сервисная, а галочки ещё не было
        val old = StatsFixtures.breakdown(5, day, 2_000.0, partIds = listOf(2)).copy(description = "x")
        breakdownForm(old).saveBreakdown()
        advanceUntilIdle()
        coVerify(exactly = 1) { parts.updatePart(match { it.installationType == "Сервис" }) }
        coVerify(exactly = 0) { parts.updatePart(match { it.installationType == "Самостоятельно" }) }

        val vm = breakdownForm(old.copy(isServiceMaintenance = true, serviceCost = 1_000.0))
        vm.toggleServiceMaintenance(false)
        vm.saveBreakdown()
        advanceUntilIdle()
        coVerify(exactly = 1) { parts.updatePart(match { it.installationType == "Самостоятельно" }) }
    }

    // endregion
    // region BUG-202, 203

    @Test
    fun `вопрос о новой запчасти переживает выгрузку, а форма открывается после записи пробега`() = runTest(dispatcher) {
        val order = mutableListOf<String>()
        val part = StatsFixtures.part(2, day, 2_000.0)
        every { parts.getPartById(2) } returns flowOf(part)
        val cars = mockk<CarRepository>(relaxed = true) {
            every { getCarById(1) } returns flowOf(StatsFixtures.car())
            coEvery { updateCarMileageIfNeeded(1, 90_000) } coAnswers { delay(100); order += "пробег" }
        }
        val handle = SavedStateHandle(mapOf("carId" to 1L, "partId" to 2L))
        fun card() = PartDetailViewModel(parts, cars, mockk(relaxed = true), handle)
        card().showReplacePartDialog()

        val vm = card()
        assertTrue("окно на месте", vm.showReplacePartDialog.value)
        vm.dismissReplacePartDialog()
        assertFalse(vm.showReplacePartDialog.value)
        vm.markPartAsBroken(part, StatsFixtures.at(day), 90_000) { order += "форма" }
        advanceUntilIdle()
        assertEquals(listOf("пробег", "форма"), order)
    }

    // endregion
    // region BUG-207

    @Test
    fun `без места на диске приложение не падает`() = runTest(dispatcher) {
        val prefs = mockk<AppPreferences>(relaxed = true) {
            coEvery { setFirstLaunchCompleted() } throws IOException("ENOSPC")
            coEvery { setLanguage(any()) } throws IOException("ENOSPC")
            every { getLanguageSync() } returns "ru"
        }
        WelcomeViewModel(prefs).completeFirstLaunch()
        AppInfoViewModel(prefs).completeFirstLaunch()
        assertFalse(LanguageSelectionViewModel(prefs).selectLanguage("en"))
        assertTrue(ignoringDiskErrors { })
    }

    // endregion
    // region BUG-208

    @Test
    fun `у электромобиля нет ГБО`() = runTest(dispatcher) {
        val gasCar = StatsFixtures.car().copy(hasGasEquipment = true, gasType = "Метан (CNG)")
        fun form(car: Car): AddCarViewModel = AddCarViewModel(
            mockk(relaxed = true) { every { getCarById(1) } returns flowOf(car) }, mockk(relaxed = true),
            mockk(relaxed = true) { every { oilConsumptionEnabled } returns flowOf(true) },
            SavedStateHandle(mapOf("carId" to 1L))
        ).also { dispatcher.scheduler.advanceUntilIdle() }

        val vm = form(gasCar)
        vm.updateFuelType("Дизель")
        assertTrue(vm.state.value.hasGasEquipment)
        vm.updateFuelType("Электро")
        assertFalse(vm.state.value.hasGasEquipment)
        assertNull(vm.state.value.gasType)
        assertFalse("сохранённая раньше", form(gasCar.copy(fuelType = "Электро")).state.value.hasGasEquipment)
    }

    // endregion
}
