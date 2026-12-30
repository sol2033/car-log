package com.carlog.presentation.screens.consumables

import com.carlog.util.UiText
import com.carlog.R
import androidx.lifecycle.SavedStateHandle
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.ConsumablePreferences
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ConsumableRepository
import com.carlog.data.repository.ImmediateTransaction
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.ConsumableChainRepair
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Правка расходника в его форме: скрытая стоимость сервиса и соседи по цепочке замен (§4.4) */
@OptIn(ExperimentalCoroutinesApi::class)
class EditConsumableTest {

    private val oil = "Масло в двигателе"
    private val filter = "Фильтр салонный"

    private fun consumable(id: Long, category: String, installed: Int, replaced: Int? = null) = Consumable(
        id = id, carId = 1, category = category, manufacturer = null, articleNumber = null,
        installationMileage = installed, installationDate = installed.toLong(), linkedMaintenanceId = null,
        replacementMileage = replaced, replacementDate = replaced?.toLong(), cost = 1_000.0,
        isInstalledAtService = true, serviceCost = 500.0, volume = null, replacementIntervalMileage = null,
        replacementIntervalDays = null, isActive = replaced == null, notes = null, createdAt = 0, updatedAt = 0
    )

    private fun plan(all: List<Consumable>, original: Consumable, updated: Consumable) =
        ConsumableChainRepair.editPlan(all, original, updated, updatedAt = 9)

    private val old = consumable(1, oil, 10_000, replaced = 20_000)
    private val current = consumable(2, oil, 20_000)

    /** BUG-254 */
    @Test
    fun `запись, сохранённую без цены, можно править без цены`() {
        fun error(cost: String, original: Consumable?) = com.carlog.domain.model.ConsumableFormRules.costError(cost, original)
        val required = com.carlog.util.UiText(com.carlog.R.string.error_required_field)
        assertNull(error("", current.copy(cost = null)))
        assertEquals("у новой цена обязательна", required, error("", null))
        assertEquals("стереть указанную нельзя", required, error("", current))
        assertEquals(required, error("абв", current.copy(cost = null)))
        assertNull(error("1500", null))
    }

    // region Цепочка

    @Test
    fun `правка без смены категории и установки сохраняет только запись`() {
        val updated = current.copy(cost = 5.0)
        assertEquals(listOf(updated), plan(listOf(old, current), current, updated))
    }

    @Test
    fun `сдвиг установки двигает замену предшественника`() {
        val updated = current.copy(installationMileage = 21_000, installationDate = 21_000)
        val result = plan(listOf(old, current), current, updated)

        assertEquals(updated, result.first())
        assertEquals(listOf(1L to 21_000), result.drop(1).map { it.id to it.replacementMileage })
        assertEquals(false, result[1].isActive)
    }

    @Test
    fun `установку увели раньше предшественника — активным становится он`() {
        val updated = current.copy(installationMileage = 5_000, installationDate = 5_000)
        val result = plan(listOf(old, current), current, updated).associateBy { it.id }

        assertEquals(true, result.getValue(1).isActive)
        assertNull(result.getValue(1).replacementMileage)
        assertEquals(false, result.getValue(2).isActive)
        assertEquals(10_000, result.getValue(2).replacementMileage)
    }

    /** Состояние категории после правки: id → (активен, пробег замены) */
    private fun after(all: List<Consumable>, original: Consumable, installed: Int): Map<Long, Pair<Boolean, Int?>> {
        val changed = plan(all, original, original.copy(installationMileage = installed, installationDate = installed.toLong()))
        assertEquals("одна запись — одно сохранение", changed.size, changed.map { it.id }.toSet().size)
        assertEquals("сама запись — первой", original.id, changed.first().id)
        val byId = changed.associateBy { it.id }
        return all.map { byId[it.id] ?: it }.associate { it.id to (it.isActive to it.replacementMileage) }
    }

    /** Регрессия BUG-003: исправили 8 000 на 80 000, а активным оставался расходник с 70 000 */
    @Test
    fun `исправили опечатку вверх — запись становится активной`() {
        val a = consumable(1, oil, 70_000)
        val b = consumable(2, oil, 8_000, replaced = 70_000)
        assertEquals(mapOf(1L to (false to 80_000), 2L to (true to null)), after(listOf(a, b), b, 80_000))
    }

    /** Масло снова текущее — ответ об уровне к отменённой замене завышал бы его расход */
    @Test
    fun `масло, ставшее текущим после правки, теряет ответ об уровне`() {
        val replacedOil = consumable(2, oil, 8_000, replaced = 70_000).copy(oilLevelDropMl = 900)
        val all = listOf(consumable(1, oil, 70_000), replacedOil)
        fun moved(installed: Int) =
            plan(all, replacedOil, replacedOil.copy(installationMileage = installed, installationDate = installed.toLong())).first()

        assertEquals(true, moved(80_000).isActive)
        assertNull(moved(80_000).oilLevelDropMl)
        assertEquals("осталось заменённым — ответ на месте", 900, moved(9_000).oilLevelDropMl)

        val byDipstick = replacedOil.copy(oilLevelDropMl = null, oilLevelDropFraction = 0.5)
        assertNull(plan(all, byDipstick, byDipstick.copy(installationMileage = 80_000)).first().oilLevelDropFraction)
    }

    @Test
    fun `исправили опечатку вниз — активным снова становится предшественник`() {
        val a = consumable(1, oil, 20_000, replaced = 160_000)
        val b = consumable(2, oil, 160_000)
        assertEquals(mapOf(1L to (true to null), 2L to (false to 20_000)), after(listOf(a, b), b, 16_000))
    }

    @Test
    fun `запись из середины уходит в конец — цепочка смыкается без неё`() {
        val a = consumable(1, oil, 10_000, replaced = 20_000)
        val b = consumable(2, oil, 20_000, replaced = 30_000)
        val c = consumable(3, oil, 30_000)
        assertEquals(
            mapOf(1L to (false to 30_000), 2L to (true to null), 3L to (false to 40_000)),
            after(listOf(a, b, c), b, 40_000)
        )
    }

    /** Любой сдвиг любой записи: активна ровно одна — самая свежая, замены идут встык */
    @Test
    fun `после любого сдвига цепочка цела`() {
        val chain = listOf(
            consumable(1, oil, 10_000, replaced = 20_000),
            consumable(2, oil, 20_000, replaced = 30_000),
            consumable(3, oil, 30_000)
        )
        for (moved in chain) for (to in listOf(1_000, 9_000, 15_000, 25_000, 35_000, 300_000)) {
            val installed = chain.associate { it.id to if (it.id == moved.id) to else it.installationMileage }
            val order = installed.entries.sortedBy { it.value }
            val expected = order.mapIndexed { i, (id, _) ->
                id to (order.getOrNull(i + 1)?.let { false to it.value as Int? } ?: (true to null))
            }.toMap()
            assertEquals("№${moved.id} → $to", expected, after(chain, moved, to))
        }
    }

    /** Последний расходник сняли и нового не поставили: правка пробега его не «оживляет» */
    @Test
    fun `снятый последним расходник после правки не становится активным`() {
        val a = consumable(1, oil, 10_000, replaced = 20_000)
        val b = consumable(2, oil, 5_000, replaced = 10_000)
        assertEquals(mapOf(1L to (false to 15_000), 2L to (false to 20_000)), after(listOf(a, b), b, 15_000))
    }

    /** «Шины», переехавшие в «Колёса», сняты без замены: правка соседней записи не делает её действующей */
    @Test
    fun `перенесённые в «Колёса» шины не оживают после правки старых`() {
        val tires = com.carlog.domain.model.ConsumableCategories.TIRES
        val a = consumable(1, tires, 10_000, replaced = 30_000)
        val b = consumable(2, tires, 30_000).copy(isActive = false)
        // Старые стали последними: перенесённые закрыты их установкой, сами они — без замены
        assertEquals(mapOf(1L to (false to null), 2L to (false to 40_000)), after(listOf(a, b), a, 40_000))
        // Перенесённые ушли раньше старых — действующих по-прежнему нет
        assertTrue(after(listOf(a, b), b, 5_000).values.none { it.first })
    }

    @Test
    fun `разовые позиции «Другое» цепочки не образуют`() {
        val other = com.carlog.domain.model.ConsumableCategories.OTHER
        val a = consumable(1, other, 10_000)
        val b = consumable(2, other, 20_000)
        val updated = b.copy(installationMileage = 5_000)
        assertEquals(listOf(updated), plan(listOf(a, b), b, updated))
    }

    /** Регрессия: в новой категории становилось два активных, в старой — ни одного */
    @Test
    fun `смена категории закрывает активный в новой и возвращает предшественника в старой`() {
        val oldFilter = consumable(3, filter, 15_000)
        val result = plan(listOf(old, current, oldFilter), current, current.copy(category = filter))
            .associateBy { it.id }

        assertEquals(setOf(1L, 2L, 3L), result.keys)
        assertEquals(true, result.getValue(2).isActive)
        assertEquals(false, result.getValue(3).isActive)
        assertEquals(20_000, result.getValue(3).replacementMileage)
        assertEquals(true, result.getValue(1).isActive)
        assertNull(result.getValue(1).replacementMileage)
    }

    @Test
    fun `в новой категории уже есть свежее — запись уходит в историю`() {
        val newerFilter = consumable(3, filter, 30_000)
        val result = plan(listOf(current, newerFilter), current, current.copy(category = filter))

        assertEquals(1, result.size)
        assertEquals(false, result[0].isActive)
        assertEquals(30_000, result[0].replacementMileage)
    }

    @Test
    fun `смена категории заменённого расходника его не оживляет`() {
        val updated = old.copy(category = filter)
        assertEquals(listOf(updated), plan(listOf(old, current), old, updated))
    }

    // endregion

    // region Форма

    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<ConsumableRepository>(relaxed = true)
    private val carRepository = mockk<CarRepository>(relaxed = true)
    private val preferences = mockk<ConsumablePreferences>(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { carRepository.getCarById(1) } returns flowOf(null)
        every { preferences.selectedCategories(any()) } returns flowOf(emptySet())
        every { repository.getConsumableById(2) } returns flowOf(current)
        every { repository.getConsumablesByCarId(1) } returns flowOf(listOf(old, current))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = AddConsumableViewModel(
        repository, carRepository, mockk<DataChangeNotifier>(relaxed = true), preferences,
        mockk<AppPreferences>(relaxed = true), ImmediateTransaction,
        SavedStateHandle(mapOf("carId" to 1L, "consumableId" to 2L))
    )

    @Test
    fun `присадка входит в стоимость масла один раз и убирается целиком`() = runTest(dispatcher) {
        val stored = current.copy(cost = 3_500.0, additiveName = "MoS2", additiveCost = 500.0)
        every { repository.getConsumableById(2) } returns flowOf(stored)
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals("3000", vm.state.value.cost)
        vm.saveConsumable()
        advanceUntilIdle()
        coVerify { repository.updateConsumable(match { it.cost == 3_500.0 && it.additiveCost == 500.0 }) }

        val off = viewModel()
        advanceUntilIdle()
        off.updateAdditive(off.state.value.additive.copy(on = false))
        off.saveConsumable()
        advanceUntilIdle()
        coVerify { repository.updateConsumable(match { it.cost == 3_000.0 && it.additiveCost == null && it.additiveName == null }) }
    }

    /** Регрессия: невидимая сумма оставалась в записи и считалась в статистике */
    @Test
    fun `выключили «в сервисе» — стоимость сервиса не сохраняется`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.updateIsInstalledAtService(false)
        vm.saveConsumable()
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.updateConsumable(any()) }
        coVerify { repository.updateConsumable(match { it.id == 2L && it.serviceCost == null && it.isActive }) }
    }

    @Test
    fun `установка в сервисе сохраняет его стоимость`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.saveConsumable()
        advanceUntilIdle()

        coVerify { repository.updateConsumable(match { it.serviceCost == 500.0 }) }
        assertEquals(true, vm.state.value.isSaved)
    }

    @Test
    fun `отрицательная стоимость расходника не сохраняется`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.updateCost("-100")
        vm.saveConsumable()
        advanceUntilIdle()

        assertEquals(UiText(R.string.error_amount_number), vm.state.value.costError)
        coVerify(exactly = 0) { repository.updateConsumable(any()) }
    }

    // endregion

    // region BUG-033: интервалы принадлежат категории

    private fun newForm(): AddConsumableViewModel {
        every { preferences.getIntervalMileage(any()) } returns flowOf(null)
        every { preferences.getIntervalDays(any()) } returns flowOf(null)
        every { preferences.getVolume(any()) } returns flowOf(null)
        every { repository.getConsumablesByCategory(any(), any()) } returns flowOf(emptyList())
        return AddConsumableViewModel(
            repository, carRepository, mockk<DataChangeNotifier>(relaxed = true), preferences,
            mockk<AppPreferences>(relaxed = true), ImmediateTransaction, SavedStateHandle(mapOf("carId" to 1L))
        )
    }

    private fun defaultInterval(category: String) =
        com.carlog.domain.model.ConsumableCategories.DEFAULT_INTERVALS.getValue(category).first?.toString() ?: ""

    @Test
    fun `смена категории меняет подставленный интервал`() = runTest(dispatcher) {
        val vm = newForm()
        val other = com.carlog.domain.model.ConsumableCategories.DEFAULT_INTERVALS.keys
            .first { defaultInterval(it) != defaultInterval(oil) }
        vm.updateCategory(oil)
        advanceUntilIdle()
        assertEquals(defaultInterval(oil), vm.state.value.replacementIntervalMileage)

        vm.updateCategory(other)
        advanceUntilIdle()
        assertEquals(defaultInterval(other), vm.state.value.replacementIntervalMileage)
    }

    @Test
    fun `выключенный в настройках интервал новому расходнику не подставляется`() = runTest(dispatcher) {
        val vm = newForm()
        every { preferences.getIntervalMileage(filter) } returns flowOf(0)
        vm.updateCategory(filter)
        advanceUntilIdle()
        assertEquals("", vm.state.value.replacementIntervalMileage)
        assertEquals("365", vm.state.value.replacementIntervalDays)
    }

    @Test
    fun `набранный руками интервал смена категории не трогает`() = runTest(dispatcher) {
        val vm = newForm()
        vm.updateCategory(oil)
        advanceUntilIdle()
        vm.updateReplacementIntervalMileage("7777")

        vm.updateCategory(filter)
        advanceUntilIdle()
        assertEquals("7777", vm.state.value.replacementIntervalMileage)
    }

    @Test
    fun `категория записи вернулась — вернулись её значения`() = runTest(dispatcher) {
        newForm()
        every { repository.getConsumableById(2) } returns flowOf(current.copy(replacementIntervalMileage = 8_500))
        val vm = viewModel()
        advanceUntilIdle()

        vm.updateCategory(filter)
        advanceUntilIdle()
        vm.updateCategory(oil)
        advanceUntilIdle()
        assertEquals("8500", vm.state.value.replacementIntervalMileage)
    }

    // endregion

    /** BUG-039: у расходника из ТО поля работы нет, и мусор в нём ничего не решает */
    @Test
    fun `работа расходника из ТО не спрашивается и не стирается`() = runTest(dispatcher) {
        every { repository.getConsumableById(2) } returns flowOf(current.copy(linkedMaintenanceId = 7))
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(true, vm.state.value.isPartOfEvent)
        vm.updateServiceCost("мусор")

        vm.saveConsumable()
        advanceUntilIdle()

        coVerify { repository.updateConsumable(match { it.id == 2L && it.serviceCost == 500.0 }) }
    }

    @Test
    fun `отдельный расходник работу спрашивает`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(false, vm.state.value.isPartOfEvent)
    }

    /** BUG-073 */
    @Test
    fun `новая цена передаётся событию расходника`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.updateCost("400")
        vm.saveConsumable()
        advanceUntilIdle()

        coVerify { repository.applyCostChangeToEvent(match { it.cost == 1_000.0 }, match { it.cost == 400.0 }) }
    }

    /** BUG-076: ответ «не проверял» относится к старому маслу и чужой замер не стирает */
    @Test
    fun `забытая замена масла сохраняется вместе с замером`() = runTest(dispatcher) {
        newForm()
        every { repository.getConsumablesByCategory(1, oil) } returns
            flowOf(listOf(old.copy(oilLevelDropMl = 700), current))
        val settings = mockk<AppPreferences>(relaxed = true) {
            every { oilConsumptionEnabled } returns flowOf(true)
        }
        val vm = AddConsumableViewModel(
            repository, carRepository, mockk<DataChangeNotifier>(relaxed = true), preferences,
            settings, ImmediateTransaction, SavedStateHandle(mapOf("carId" to 1L))
        )
        vm.updateCategory(oil)
        vm.updateInstallationMileage("15000")
        vm.updateInstallationDate(15_000)
        vm.updateCost("1000")
        advanceUntilIdle()
        vm.updateInstallationMileage("15000")
        vm.saveConsumable()
        advanceUntilIdle()
        vm.answerOilLevel(com.carlog.domain.model.OilLevelDropInput(null, null), null)
        advanceUntilIdle()

        assertEquals(true, vm.state.value.isSaved)
        coVerify { repository.insertConsumable(match { !it.isActive && it.oilLevelDropMl == 700 }) }
        coVerify {
            repository.updateConsumable(match { it.id == 1L && it.oilLevelDropMl == null && it.replacementMileage == 15_000 })
        }
    }
}
