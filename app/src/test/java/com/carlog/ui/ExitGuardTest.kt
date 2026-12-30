package com.carlog.ui

import android.app.Application
import android.os.Bundle
import android.os.Parcel
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.ConsumablePreferences
import com.carlog.data.repository.BreakdownRepository
import com.carlog.data.repository.CarDocumentRepository
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ExpenseRepository
import com.carlog.data.repository.RefuelingRepository
import com.carlog.data.repository.TollPaymentRepository
import com.carlog.domain.model.Car
import com.carlog.data.repository.ImmediateTransaction
import com.carlog.presentation.screens.accidents.AddAccidentViewModel
import com.carlog.presentation.screens.breakdowns.AddBreakdownViewModel
import com.carlog.presentation.screens.car.AddCarViewModel
import com.carlog.presentation.screens.consumables.AddConsumableViewModel
import com.carlog.presentation.screens.documents.AddDocumentViewModel
import com.carlog.presentation.screens.expenses.AddExpenseScreen
import com.carlog.presentation.screens.expenses.AddExpenseViewModel
import com.carlog.presentation.screens.fines.AddFineViewModel
import com.carlog.presentation.screens.fines.AddTollPaymentViewModel
import com.carlog.presentation.screens.parts.AddPartViewModel
import com.carlog.presentation.screens.refuelings.AddRefuelingViewModel
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.FormEdits
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** BUG-297: «Назад» из заполненной формы молча выбрасывало введённое */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "ru-w320dp-h740dp")
class ExitGuardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val day = LocalDate.of(2025, 5, 1)
    private val carFlow = MutableStateFlow<Car?>(StatsFixtures.car())
    private val cars = mockk<CarRepository>(relaxed = true) { every { getCarById(1) } returns carFlow }
    private var exits = 0
    private lateinit var back: OnBackPressedDispatcher

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun handle(vararg args: Pair<String, Any>) = SavedStateHandle(mapOf("carId" to 1L, *args))

    private fun expense(h: SavedStateHandle = handle(), repo: ExpenseRepository = mockk(relaxed = true)) =
        AddExpenseViewModel(repo, cars, mockk(relaxed = true), mockk(relaxed = true) {
            every { serviceNameSuggestions(any()) } returns flowOf(emptyList())
        }, h)

    private fun open(vm: AddExpenseViewModel) {
        composeRule.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            AddExpenseScreen(onNavigateBack = { exits++ }, viewModel = vm)
        }
        composeRule.waitForIdle()
    }

    private fun systemBack() {
        composeRule.runOnUiThread { back.onBackPressed() }
        composeRule.waitForIdle()
    }

    @Test
    fun `нетронутая форма закрывается сразу`() {
        open(expense())
        composeRule.mainClock.advanceTimeBy(1_500)
        composeRule.onNodeWithContentDescription("Назад").performClick()
        composeRule.waitForIdle()
        assertEquals(1, exits)
    }

    @Test
    fun `из заполненной формы уходят только после ответа`() {
        val vm = expense()
        open(vm)
        composeRule.mainClock.advanceTimeBy(1_500)
        composeRule.runOnUiThread { vm.updateCost("777") }

        systemBack()
        composeRule.onNodeWithText("Выйти без сохранения?").assertIsDisplayed()
        composeRule.onNodeWithText("Остаться").performClick()
        composeRule.waitForIdle()
        assertEquals(0, exits)
        assertEquals("777", vm.cost.value)

        composeRule.onNodeWithContentDescription("Назад").performClick()
        composeRule.onNodeWithText("Выйти").performClick()
        composeRule.waitForIdle()
        assertEquals(1, exits)
    }

    @Test
    fun `первое же касание фиксирует исходный вид, не дожидаясь секунды`() {
        composeRule.mainClock.autoAdvance = false
        val vm = expense()
        composeRule.setContent { AddExpenseScreen(onNavigateBack = { exits++ }, viewModel = vm) }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.onNodeWithText("Добавить расход").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        vm.updateCost("777")
        assertTrue(vm.edits.isEdited)
    }

    @Test
    fun `подстановка пробега и показанные ошибки — не изменения`() {
        carFlow.value = null
        val vm = expense()
        carFlow.value = StatsFixtures.car()
        assertTrue(vm.mileage.value.isNotEmpty())
        vm.edits.startEditing()
        assertFalse(vm.edits.isEdited)
        vm.saveExpense()
        assertTrue(vm.costError.value != null)
        assertFalse(vm.edits.isEdited)
    }

    @Test
    fun `вернули как было — спрашивать не о чем`() {
        val stored = StatsFixtures.expense(3, day, 500.0)
        val repo = mockk<ExpenseRepository>(relaxed = true) { every { getExpenseById(3) } returns flowOf(stored) }
        val vm = expense(handle("expenseId" to "3"), repo)
        val before = vm.notes.value
        vm.edits.startEditing()
        vm.updateNotes("дописал")
        assertTrue(vm.edits.isEdited)
        vm.updateNotes(before)
        assertFalse(vm.edits.isEdited)
    }

    @Test
    fun `после сохранения терять нечего`() {
        val vm = expense()
        vm.edits.startEditing()
        vm.updateTitle("Мойка")
        vm.updateCost("777")
        vm.saveExpense()
        assertTrue(vm.saveSuccess.value)
        assertFalse(vm.edits.isEdited)
    }

    /** Приложение выгрузили из памяти: восстановленные изменения всё ещё не сохранены */
    @Test
    @Suppress("RestrictedApi")
    fun `изменения из черновика тоже не теряются`() {
        fun SavedStateHandle.reborn(): SavedStateHandle {
            val parcel = Parcel.obtain()
            parcel.writeBundle(savedStateProvider().saveState())
            parcel.setDataPosition(0)
            val restored: Bundle = parcel.readBundle(SavedStateHandle::class.java.classLoader)!!
            parcel.recycle()
            return SavedStateHandle.createHandle(restored, null)
        }

        val edited = handle()
        expense(edited).apply { edits.startEditing(); updateCost("777") }
        assertTrue(expense(edited.reborn()).edits.isEdited)

        val untouched = handle()
        expense(untouched).edits.startEditing()
        assertFalse(expense(untouched.reborn()).edits.isEdited)
    }

    @Test
    fun `каждая форма замечает введённое, а показанные ошибки — нет`() {
        val consumablePreferences = mockk<ConsumablePreferences>(relaxed = true) {
            every { selectedCategories(any()) } returns flowOf(emptySet())
        }

        fun check(name: String, edits: () -> FormEdits, save: () -> Unit, type: () -> Unit) {
            edits().startEditing()
            assertFalse("$name: ничего не вводили", edits().isEdited)
            save()
            assertFalse("$name: только ошибки", edits().isEdited)
            type()
            assertTrue("$name: ввели", edits().isEdited)
        }

        AddAccidentViewModel(
            mockk(relaxed = true), mockk(relaxed = true), cars, mockk(relaxed = true), ImmediateTransaction, handle()
        ).run { check("ДТП", { edits }, ::saveAccident) { updateLocation("Рига") } }

        AddBreakdownViewModel(
            mockk<BreakdownRepository>(relaxed = true), cars, mockk(relaxed = true), mockk(relaxed = true),
            consumablePreferences, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            ImmediateTransaction, handle()
        ).run { check("событие", { edits }, ::saveBreakdown) { updateNotes("н") } }

        AddPartViewModel(mockk(relaxed = true), cars, mockk(relaxed = true), mockk(relaxed = true), handle())
            .run { check("запчасть", { edits }, ::savePart) { updateNotes("н") } }

        AddCarViewModel(
            cars, mockk(relaxed = true),
            mockk<AppPreferences>(relaxed = true) { every { oilConsumptionEnabled } returns flowOf(true) },
            SavedStateHandle()
        ).run { check("машина", { edits }, { saveCar() }) { updateBrand("Lada") } }

        AddConsumableViewModel(
            mockk(relaxed = true), cars, mockk(relaxed = true), consumablePreferences, mockk(relaxed = true),
            ImmediateTransaction, handle()
        ).run { check("расходник", { edits }, ::saveConsumable) { updateNotes("н") } }

        AddDocumentViewModel(mockk<CarDocumentRepository>(relaxed = true), mockk(relaxed = true), handle())
            .run { check("документ", { edits }, ::saveDocument) { updateNotes("н") } }

        AddFineViewModel(mockk(relaxed = true), mockk(relaxed = true), handle())
            .run { check("штраф", { edits }, ::saveFine) { updateNotes("н") } }

        AddTollPaymentViewModel(
            mockk<TollPaymentRepository>(relaxed = true) { every { getRoadNames() } returns flowOf(emptyList()) },
            mockk(relaxed = true), handle()
        ).run { check("дорога", { edits }, ::save) { updateNotes("н") } }

        AddRefuelingViewModel(
            mockk<RefuelingRepository>(relaxed = true) { every { getRefuelingsByCarId(1) } returns flowOf(emptyList()) },
            cars, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), handle()
        ).run {
            setCarId(1)
            check("заправка", { edits }, ::saveRefueling) { onNotesChanged("н") }
        }
    }
}
