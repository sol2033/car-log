package com.carlog.presentation.screens.accidents

import androidx.lifecycle.SavedStateHandle
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.AccidentRepository
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ImmediateTransaction
import com.carlog.data.repository.PartRepository
import com.carlog.domain.model.Accident
import com.carlog.domain.model.Part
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
import org.junit.Before
import org.junit.Test

/**
 * Суммы сохранённого ДТП в полях формы. Раньше они печатались через `Double.toString()`:
 * крупная выплата превращалась в «1.2E7», а стоимость работ, выделенная вычитанием
 * из стоимости ремонта, — в «2800.2000000000003».
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AddAccidentLoadTest {

    private val dispatcher = StandardTestDispatcher()
    private val accidentRepository = mockk<AccidentRepository>(relaxed = true)
    private val partRepository = mockk<PartRepository>(relaxed = true)

    private val bumper = Part(
        id = 50, carId = 1, name = "Бампер", installDate = 1_000, installMileage = 60_000,
        installationType = "ДТП", price = 1_000.1
    )

    private fun accident(
        installedPartIds: List<Long>? = null,
        repairCost: Double? = null,
        kaskoPayout: Double? = null,
        compensationPaid: Double? = null
    ) = Accident(
        id = 7, carId = 1, date = 1_000, mileage = 60_000, location = null,
        damageDescription = "Бампер", severity = "Средняя", isUserAtFault = true,
        osagoPayout = null, kaskoPayout = kaskoPayout, culpritPayout = null,
        compensationPaid = compensationPaid, installedPartIds = installedPartIds,
        repairCost = repairCost, photosPaths = null, documentPath = null, notes = null
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { partRepository.getPartById(50) } returns flowOf(bumper)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun load(accident: Accident): AddAccidentState {
        every { accidentRepository.getAccidentById(7) } returns flowOf(accident)
        val viewModel = AddAccidentViewModel(
            accidentRepository, partRepository, mockk<CarRepository>(relaxed = true),
            mockk<DataChangeNotifier>(relaxed = true), ImmediateTransaction,
            SavedStateHandle(mapOf("carId" to 1L, "accidentId" to 7L))
        )
        dispatcher.scheduler.advanceUntilIdle()
        return viewModel.state.value
    }

    @Test
    fun `крупные суммы без экспоненты`() = runTest(dispatcher) {
        val state = load(accident(repairCost = 12_000_000.0, kaskoPayout = 15_000_000.0, compensationPaid = 250_000.5))

        assertEquals("12000000", state.totalRepairCost)
        assertEquals("15000000", state.kaskoPayout)
        assertEquals("250000.5", state.compensationPaid)
    }

    @Test
    fun `стоимость работ, выделенная вычитанием, без хвоста арифметики`() = runTest(dispatcher) {
        // 3800.3 − 1000.1 в Double — 2800.2000000000003
        val state = load(accident(installedPartIds = listOf(50), repairCost = 3_800.3))

        assertEquals("2800.2", state.serviceCost)
    }

    @Test
    fun `ремонт ровно из запчастей — поле работ пустое`() = runTest(dispatcher) {
        // Остаток меньше копейки — не работы, а погрешность сложения
        val state = load(accident(installedPartIds = listOf(50), repairCost = 1_000.1 + 1e-9))

        assertEquals("", state.serviceCost)
    }

    private fun photo() = java.io.File.createTempFile("accident", ".jpg").apply { deleteOnExit() }

    private fun viewModel(accident: Accident): AddAccidentViewModel {
        every { accidentRepository.getAccidentById(7) } returns flowOf(accident)
        return AddAccidentViewModel(
            accidentRepository, partRepository, mockk<CarRepository>(relaxed = true),
            mockk<DataChangeNotifier>(relaxed = true), ImmediateTransaction,
            SavedStateHandle(mapOf("carId" to 1L, "accidentId" to 7L))
        ).also { dispatcher.scheduler.advanceUntilIdle() }
    }

    /** Регрессия: убранное фото аварии оставалось в хранилище и в каждом бэкапе (правило 6) */
    @Test
    fun `убранное фото ДТП удаляется после сохранения, оставшиеся — нет`() = runTest(dispatcher) {
        val kept = photo(); val removed = photo(); val added = photo()
        val vm = viewModel(accident().copy(photosPaths = listOf(kept.path, removed.path)))

        vm.addPhoto(added.path)
        vm.removePhoto(removed.path)
        assertEquals("до сохранения файл нужен записи", true, removed.exists())
        vm.saveAccident()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(true, vm.state.value.isSaved)
        assertEquals(listOf(true, false, true), listOf(kept, removed, added).map { it.exists() })
    }

    @Test
    fun `выход без сохранения удаляет только новые фото ДТП`() = runTest(dispatcher) {
        val saved = photo(); val added = photo()
        val vm = viewModel(accident().copy(photosPaths = listOf(saved.path)))
        vm.addPhoto(added.path)
        vm.removePhoto(saved.path)

        val store = androidx.lifecycle.ViewModelStore()
        store.put("vm", vm)
        store.clear()

        assertEquals("фото записи уцелело", true, saved.exists())
        assertEquals("новое никому не принадлежит", false, added.exists())
    }

    @Test
    fun `правка пробега ДТП пересчитывает ресурс сломанной запчасти`() = runTest(dispatcher) {
        every { partRepository.getPartById(50) } returns
            flowOf(bumper.copy(isBroken = true, breakdownMileage = 70_000, mileageDriven = 10_000))
        val vm = viewModel(accident(installedPartIds = listOf(50), repairCost = 1_000.1))

        vm.updateMileage("65000")
        vm.saveAccident()
        dispatcher.scheduler.advanceUntilIdle()

        io.mockk.coVerify { partRepository.updatePart(match { it.mileageDriven == 5_000 && it.isBroken }) }
    }

    /** BUG-043: подставленная заметка держала прежнюю дату аварии */
    @Test
    fun `заметка запчасти следует за датой аварии, своя — нет`() = runTest(dispatcher) {
        val saved = mutableListOf<com.carlog.domain.model.Part>()
        fun stored(id: Long, notes: String) = com.carlog.presentation.screens.statistics.StatsFixtures
            .part(id, java.time.LocalDate.of(2025, 5, 1), 100.0).copy(notes = notes)
        every { partRepository.getPartById(50) } returns flowOf(stored(50, "Установлена после ДТП 01.05.2025"))
        every { partRepository.getPartById(51) } returns flowOf(stored(51, "Установлена после ДТП, бита"))
        io.mockk.coEvery { partRepository.updatePart(capture(saved)) } returns Unit
        val vm = viewModel(accident(installedPartIds = listOf(50, 51), repairCost = 200.0))

        vm.updateDate(com.carlog.util.DateUtils.startOfDayMillis(java.time.LocalDate.of(2025, 6, 2)))
        vm.saveAccident()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("Установлена после ДТП 02.06.2025", "Установлена после ДТП, бита"), saved.map { it.notes })
    }

    /** BUG-075: на поломке убранной запчасти мог держаться пробег машины */
    @Test
    fun `убранная из ДТП запчасть пересчитывает пробег машины`() = runTest(dispatcher) {
        every { partRepository.getPartById(50) } returns
            flowOf(bumper.copy(isBroken = true, breakdownMileage = 90_000))
        every { accidentRepository.getAccidentById(7) } returns
            flowOf(accident(installedPartIds = listOf(50), repairCost = 1_000.1))
        val cars = mockk<CarRepository>(relaxed = true)
        val vm = AddAccidentViewModel(
            accidentRepository, partRepository, cars, mockk<DataChangeNotifier>(relaxed = true), ImmediateTransaction,
            SavedStateHandle(mapOf("carId" to 1L, "accidentId" to 7L))
        )
        dispatcher.scheduler.advanceUntilIdle()
        vm.toggleRepairMethod(false)
        vm.saveAccident()
        dispatcher.scheduler.advanceUntilIdle()

        assertEquals(true, vm.state.value.isSaved)
        io.mockk.coVerify { cars.updateCarMileageAfterDelete(1, 90_000) }
    }
}
