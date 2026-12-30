package com.carlog.ui

import android.app.Application
import android.os.Bundle
import android.os.Parcel
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.ConsumablePreferences
import com.carlog.data.repository.BreakdownRepository
import com.carlog.data.repository.CarDocumentRepository
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ExpenseRepository
import com.carlog.data.repository.FineRepository
import com.carlog.data.repository.ImmediateTransaction
import com.carlog.data.repository.RefuelingRepository
import com.carlog.data.repository.TollPaymentRepository
import com.carlog.domain.model.MaintenanceType
import com.carlog.domain.model.QuantityPriceInput
import com.carlog.domain.model.WorkItem
import com.carlog.presentation.components.EventPart
import com.carlog.presentation.components.EventPartDialog
import com.carlog.presentation.screens.accidents.AddAccidentViewModel
import com.carlog.presentation.screens.breakdowns.AddBreakdownViewModel
import com.carlog.presentation.screens.breakdowns.TemporaryConsumable
import com.carlog.presentation.screens.car.AddCarViewModel
import com.carlog.presentation.screens.consumables.AddConsumableViewModel
import com.carlog.presentation.screens.documents.AddDocumentViewModel
import com.carlog.presentation.screens.expenses.AddExpenseViewModel
import com.carlog.presentation.screens.fines.AddFineViewModel
import com.carlog.presentation.screens.fines.AddTollPaymentViewModel
import com.carlog.presentation.screens.parts.AddPartViewModel
import com.carlog.presentation.screens.refuelings.AddRefuelingViewModel
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.FormDraft
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/** BUG-032: форма переживает выгрузку приложения из памяти, а окно внутри неё — поворот */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FormDraftTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val day = LocalDate.of(2025, 5, 1)
    private val cars = mockk<CarRepository>(relaxed = true) {
        every { getCarById(1) } returns flowOf(StatsFixtures.car())
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun handle(vararg args: Pair<String, Any>) = SavedStateHandle(mapOf("carId" to 1L, *args))

    /** То, что делает система: состояние уходит из процесса байтами и читается в новом */
    @Suppress("RestrictedApi")
    private fun SavedStateHandle.afterProcessDeath(): SavedStateHandle {
        val parcel = Parcel.obtain()
        parcel.writeBundle(savedStateProvider().saveState())
        parcel.setDataPosition(0)
        val restored: Bundle = parcel.readBundle(SavedStateHandle::class.java.classLoader)!!
        parcel.recycle()
        return SavedStateHandle.createHandle(restored, null)
    }

    private fun breakdownForm(handle: SavedStateHandle, repo: BreakdownRepository = mockk(relaxed = true)) =
        AddBreakdownViewModel(
            repo, cars, mockk(relaxed = true), mockk(relaxed = true),
            mockk<ConsumablePreferences>(relaxed = true) { every { selectedCategories(any()) } returns flowOf(emptySet()) },
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), ImmediateTransaction, handle
        )

    @Test
    fun `событие — поля, запчасти, работы и расходники на месте`() {
        val before = handle()
        val vm = breakdownForm(before)
        vm.updateMaintenanceType(MaintenanceType.REPAIR)
        vm.updateTitle("Замена рычага")
        vm.addPart(EventPart(name = "Рычаг", price = 3_000.0))
        vm.addWorkItem(WorkItem("Замена", 1_500.0))
        vm.updateBreakdownMileage("61000")

        val restored = breakdownForm(before.afterProcessDeath()).state.value

        assertEquals("Замена рычага", restored.title)
        assertEquals(listOf("Рычаг"), restored.addedParts.map { it.name })
        assertEquals(listOf(WorkItem("Замена", 1_500.0)), restored.workItems)
        assertEquals("подстановка пробега машины не затёрла свой", "61000", restored.breakdownMileage)
    }

    @Test
    fun `правка события сохраняется поверх исходной записи`() {
        val stored = StatsFixtures.breakdown(7, day, 1_000.0)
        val repo = mockk<BreakdownRepository>(relaxed = true) { every { getBreakdownById(7) } returns flowOf(stored) }
        val before = handle("breakdownId" to 7L)
        breakdownForm(before, repo).updateNotes("дописал")

        val restored = breakdownForm(before.afterProcessDeath(), repo).state.value

        assertEquals("дописал", restored.notes)
        assertEquals(stored, restored.originalBreakdown)
        assertEquals(7L, restored.breakdownId)
    }

    @Test
    fun `незагруженная запись черновиком не становится`() {
        val repo = mockk<BreakdownRepository>(relaxed = true) { every { getBreakdownById(7) } returns flowOf(null) }
        val before = handle("breakdownId" to 7L)
        breakdownForm(before, repo)
        val stored = StatsFixtures.breakdown(7, day, 1_000.0)
        every { repo.getBreakdownById(7) } returns flowOf(stored)

        assertEquals(stored, breakdownForm(before.afterProcessDeath(), repo).state.value.originalBreakdown)
    }

    @Test
    fun `временный расходник сериализуется`() {
        val item = TemporaryConsumable(
            category = "Масло в двигателе", manufacturer = "", articleNumber = "", cost = 1_000.0,
            isInstalledAtService = false, serviceCost = null, volume = 4.0,
            replacementIntervalMileage = 10_000, replacementIntervalDays = 365, notes = ""
        )
        assertEquals(item, FormDraft.decode(FormDraft.encode(item)))
    }

    @Test
    fun `ДТП, запчасть, машина и расходник`() {
        fun accident(h: SavedStateHandle) = AddAccidentViewModel(
            mockk(relaxed = true), mockk(relaxed = true), cars, mockk(relaxed = true), ImmediateTransaction, h
        )
        fun part(h: SavedStateHandle) =
            AddPartViewModel(mockk(relaxed = true), cars, mockk(relaxed = true), mockk(relaxed = true), h)
        fun car(h: SavedStateHandle) = AddCarViewModel(
            cars, mockk(relaxed = true),
            mockk<AppPreferences>(relaxed = true) { every { oilConsumptionEnabled } returns flowOf(true) }, h
        )
        fun consumable(h: SavedStateHandle) = AddConsumableViewModel(
            mockk(relaxed = true), cars, mockk(relaxed = true),
            mockk<ConsumablePreferences>(relaxed = true) { every { selectedCategories(any()) } returns flowOf(emptySet()) },
            mockk(relaxed = true), ImmediateTransaction, h
        )

        val accidentHandle = handle().also { accident(it).updateLocation("Перекрёсток") }
        val partHandle = handle().also { h ->
            part(h).apply { updateName("Стартер"); updatePriceInput(QuantityPriceInput(price = "5000")) }
        }
        val carHandle = SavedStateHandle(mapOf("carId" to 1L)).also { car(it).updateBrand("Другая") }
        val consumableHandle = handle().also { consumable(it).updateReplacementIntervalMileage("7777") }

        assertEquals("Перекрёсток", accident(accidentHandle.afterProcessDeath()).state.value.location)
        part(partHandle.afterProcessDeath()).state.value.let {
            assertEquals("Стартер", it.name)
            assertEquals("5000", it.priceInput.price)
        }
        car(carHandle.afterProcessDeath()).state.value.let {
            assertEquals("Другая", it.brand)
            assertEquals(StatsFixtures.car(), it.original)
        }
        assertEquals("7777", consumable(consumableHandle.afterProcessDeath()).state.value.replacementIntervalMileage)
    }

    @Test
    fun `расход, документ, штраф, платная дорога и заправка`() {
        val expense = StatsFixtures.expense(3, day, 500.0)
        val fine = StatsFixtures.fine(4, day, 1_000.0, paid = false)
        val toll = StatsFixtures.toll(5, day, 300.0)
        val document = StatsFixtures.document(6, day, 9_000.0)
        val refueling = StatsFixtures.refueling(8, day, 2_000.0)
        val expenses = mockk<ExpenseRepository>(relaxed = true) { every { getExpenseById(3) } returns flowOf(expense) }
        val fines = mockk<FineRepository>(relaxed = true) { every { getFineById(4) } returns flowOf(fine) }
        val tolls = mockk<TollPaymentRepository>(relaxed = true) {
            every { getTollPaymentById(5) } returns flowOf(toll)
            every { getRoadNames() } returns flowOf(emptyList())
        }
        val documents = mockk<CarDocumentRepository>(relaxed = true) {
            every { getDocumentById(6) } returns flowOf(document)
        }
        val refuelings = mockk<RefuelingRepository>(relaxed = true) {
            every { getRefuelingById(8) } returns flowOf(refueling)
        }
        fun expenseForm(h: SavedStateHandle) =
            AddExpenseViewModel(expenses, cars, mockk(relaxed = true), mockk(relaxed = true), h)
        fun fineForm(h: SavedStateHandle) = AddFineViewModel(fines, mockk(relaxed = true), h)
        fun tollForm(h: SavedStateHandle) = AddTollPaymentViewModel(tolls, mockk(relaxed = true), h)
        fun documentForm(h: SavedStateHandle) = AddDocumentViewModel(documents, mockk(relaxed = true), h)
        fun refuelingForm(h: SavedStateHandle) = AddRefuelingViewModel(
            refuelings, cars, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), h
        ).apply { setCarId(1, 8) }

        val expenseHandle = handle("expenseId" to "3").also { expenseForm(it).updateCost("777") }
        val fineHandle = handle("fineId" to "4").also { fineForm(it).updateAmount("777") }
        val tollHandle = handle("tollPaymentId" to "5").also { tollForm(it).updateAmount("777") }
        val documentHandle = handle("documentId" to "6").also { documentForm(it).updateCost("777") }
        val refuelingHandle = handle().also { refuelingForm(it).onLitersChanged("77") }

        assertEquals("777", expenseForm(expenseHandle.afterProcessDeath()).cost.value)
        assertEquals("777", fineForm(fineHandle.afterProcessDeath()).amount.value)
        assertEquals("777", tollForm(tollHandle.afterProcessDeath()).amount.value)
        assertEquals("777", documentForm(documentHandle.afterProcessDeath()).cost.value)
        assertEquals("77", refuelingForm(refuelingHandle.afterProcessDeath()).liters.value)
    }

    @Test
    fun `черновик другой версии и повреждённый не читаются`() {
        val bytes = FormDraft.encode("черновик", version = 1)
        assertEquals("черновик", FormDraft.decode(bytes, version = 1))
        assertNull(FormDraft.decode(bytes, version = 2))
        assertNull(FormDraft.decode(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun `удалённый файл из черновика в запись не попадает`() {
        fun form(h: SavedStateHandle) = AddFineViewModel(mockk(relaxed = true), mockk(relaxed = true), h)
        val kept = File.createTempFile("photo", ".jpg")
        val gone = File.createTempFile("photo", ".jpg")
        val before = handle()
        form(before).apply { addPhoto(kept.path); addPhoto(gone.path) }
        gone.delete()

        assertEquals(listOf(kept.path), form(before.afterProcessDeath()).photosPaths.value)
        kept.delete()
    }

    /** BUG-026: файл, убранный из сохранённого штрафа, оставался в хранилище навсегда */
    @Test
    fun `убранное из штрафа вложение удаляется при сохранении`() {
        val file = File.createTempFile("photo", ".jpg")
        val stored = StatsFixtures.fine(4, day, 1_000.0, paid = false).copy(photosPaths = listOf(file.path))
        val fines = mockk<FineRepository>(relaxed = true) { every { getFineById(4) } returns flowOf(stored) }
        val vm = AddFineViewModel(fines, mockk(relaxed = true), handle("fineId" to "4"))
        vm.removePhoto(file.path)
        assertTrue("до сохранения файл на месте", file.exists())

        vm.saveFine()

        coVerify { fines.updateFine(match { it.photosPaths.isNullOrEmpty() }) }
        assertTrue(!file.exists())
    }

    @Test
    fun `окно запчасти не теряет ввод при повороте`() {
        val tester = StateRestorationTester(composeRule)
        val label = ApplicationProvider.getApplicationContext<Application>().getString(R.string.event_part_name)
        tester.setContent {
            var index by rememberSaveable { mutableStateOf<Int?>(-1) }
            index?.let { EventPartDialog(initial = null, onDismiss = { index = null }, onConfirm = {}) }
        }
        composeRule.onNodeWithText(label).performTextInput("Рычаг")

        tester.emulateSavedInstanceStateRestore()

        composeRule.onNodeWithText("Рычаг").assertIsDisplayed()
    }
}
