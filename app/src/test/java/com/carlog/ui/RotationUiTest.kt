package com.carlog.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.data.repository.RefuelingRepository
import com.carlog.presentation.components.ActionErrors
import com.carlog.presentation.components.rememberToday
import com.carlog.presentation.screens.cardetail.CarDetailScreen
import com.carlog.presentation.screens.cardetail.CarDetailUiState
import com.carlog.presentation.screens.cardetail.CarDetailViewModel
import com.carlog.presentation.screens.consumables.OilLevelDropDialog
import com.carlog.presentation.screens.consumables.OilTopUpDialog
import com.carlog.presentation.screens.parts.PartDetailScreen
import com.carlog.presentation.screens.parts.PartDetailUiState
import com.carlog.presentation.screens.parts.PartDetailViewModel
import com.carlog.presentation.screens.parts.PartSortOrder
import com.carlog.presentation.screens.parts.PartsScreen
import com.carlog.presentation.screens.parts.PartsUiState
import com.carlog.presentation.screens.parts.PartsViewModel
import com.carlog.presentation.screens.refuelings.AddRefuelingScreen
import com.carlog.presentation.screens.refuelings.AddRefuelingViewModel
import com.carlog.presentation.screens.statistics.MonthYearPickerDialog
import com.carlog.presentation.screens.statistics.StatsFixtures
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

/** Поворот экрана, список запчастей и смена дня: BUG-145, 146, 151, 153, 154 */
@RunWith(AndroidJUnit4::class)
// Ширина — см. ThirdAuditUiTest: шире 320dp окно с полем ввода под Robolectric не успокаивается
@Config(application = Application::class, qualifiers = "ru-w320dp-h740dp")
class RotationUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val day = LocalDate.of(2025, 5, 1)
    private val part = StatsFixtures.part(1, day, 1_000.0).copy(quantity = 1)
    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)
    private fun button(id: Int) = composeRule.onNodeWithText(text(id))
    private fun field(label: String) = composeRule.onNode(hasSetTextAction() and hasText(label))
    private fun SemanticsNodeInteraction.press() {
        performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    // region BUG-145

    @Test
    fun `поворот не стирает долив масла`() {
        val stored = StatsFixtures.topUp(1, day, 300.0)
        var saved: List<Any?>? = null
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { OilTopUpDialog(stored, 80_000, {}) { _, mileage, volume, cost -> saved = listOf(mileage, volume, cost) } }
        field(text(R.string.mileage_km)).performTextReplacement("61500")
        field(text(R.string.oil_top_up_cost_label)).performTextReplacement("450")
        restoration.emulateSavedInstanceStateRestore()
        button(R.string.save).press()
        assertEquals(listOf<Any?>(61_500, 0.5, 450.0), saved)
    }

    @Test
    fun `поворот не стирает ответ об уровне масла`() {
        var ml: Int? = null
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            OilLevelDropDialog(null, null, StatsFixtures.car(), "Готово", {}) { input, _ -> ml = input.ml }
        }
        composeRule.onNodeWithText(text(R.string.oil_level_drop_ml)).press()
        field(text(R.string.oil_level_drop_ml_label)).performTextReplacement("350")
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("Готово").press()
        assertEquals(350, ml)
    }

    @Test
    fun `поворот не сбрасывает год в выборе месяца`() {
        var picked: YearMonth? = null
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { MonthYearPickerDialog(YearMonth.of(2025, 5), {}) { picked = it } }
        composeRule.onNodeWithContentDescription(text(R.string.stats_prev_year)).press()
        restoration.emulateSavedInstanceStateRestore()
        button(R.string.select).press()
        assertEquals(YearMonth.of(2024, 5), picked)
    }

    @Test
    fun `поворот не стирает новый пробег машины`() {
        val car = StatsFixtures.car()
        val vm = mockk<CarDetailViewModel>(relaxed = true) {
            every { actionErrors } returns ActionErrors()
            every { uiState } returns MutableStateFlow(CarDetailUiState.Success(car))
            every { showDeleteDialog } returns MutableStateFlow(false)
            every { showUpdateMileageDialog } returns MutableStateFlow(false)
            every { showMileageInputDialog } returns MutableStateFlow(true)
            every { lowerMileageConfirmation } returns MutableStateFlow(null)
            every { valuations } returns MutableStateFlow(emptyList())
            every { valuationForm } returns MutableStateFlow(null)
        }
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { CarDetailScreen(1, {}, {}, viewModel = vm) }
        field(text(R.string.new_mileage_label)).performTextReplacement("81234")
        restoration.emulateSavedInstanceStateRestore()
        button(R.string.save).press()
        verify(exactly = 1) { vm.submitMileage(car, 81_234) }
    }

    private fun partsViewModel(state: MutableStateFlow<PartsUiState>) = mockk<PartsViewModel>(relaxed = true) {
        every { actionErrors } returns ActionErrors()
        every { uiState } returns state
    }

    @Test
    fun `поворот не закрывает окно поломки в списке`() {
        val vm = partsViewModel(MutableStateFlow(PartsUiState(parts = listOf(part), isLoading = false)))
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { PartsScreen(1, {}, {}, { _, _ -> }, vm) }
        composeRule.onNodeWithContentDescription(text(R.string.mark_broken_dialog_title)).press()
        field(text(R.string.breakdown_mileage_label)).performTextReplacement("71000")
        restoration.emulateSavedInstanceStateRestore()
        button(R.string.mark).press()
        verify(exactly = 1) { vm.markPartAsBroken(part, any(), 71_000, 1) }
    }

    // endregion

    @Test
    fun `окно поломки каждый раз открывается со свежим пробегом`() {
        val opened = MutableStateFlow(false)
        val mileage = MutableStateFlow(70_000)
        val vm = mockk<PartDetailViewModel>(relaxed = true) {
            every { actionErrors } returns ActionErrors()
            every { uiState } returns MutableStateFlow(PartDetailUiState.Success(part))
            every { showDeleteDialog } returns MutableStateFlow(false)
            every { showMarkBrokenDialog } returns opened
            every { showReplacePartDialog } returns MutableStateFlow(false)
            every { currentCarMileage } returns mileage
            every { showMarkBrokenDialog() } answers { opened.value = true }
            every { dismissMarkBrokenDialog() } answers { opened.value = false }
        }
        composeRule.setContent { PartDetailScreen(1, 1, {}, { _, _ -> }, {}, vm) }
        composeRule.waitForIdle()
        mileage.value = 75_000
        composeRule.waitForIdle()

        fun open() = composeRule.onNodeWithText(text(R.string.mark_part_broken)).press()
        open()
        composeRule.onNode(hasSetTextAction() and hasText("75000")).performTextReplacement("71000")
        button(R.string.cancel).press()
        open()
        composeRule.onNode(hasSetTextAction() and hasText("75000")).assertExists()
    }

    @Test
    fun `новая сортировка показывает список с начала`() {
        val items = (1L..40L).map { StatsFixtures.part(it, day, it.toDouble()) }
        val state = MutableStateFlow(PartsUiState(parts = items, isLoading = false))
        composeRule.setContent { PartsScreen(1, {}, {}, { _, _ -> }, partsViewModel(state)) }
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        composeRule.onNodeWithText("Деталь 40").assertDoesNotExist()

        state.value = state.value.copy(parts = items.reversed(), sortOrder = PartSortOrder.ByPrice)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Деталь 40").assertExists()
    }

    @Test
    fun `поворот во время сохранения заправки не оставляет форму открытой`() {
        val inserted = CompletableDeferred<Long>()
        val refuelings = mockk<RefuelingRepository>(relaxed = true) {
            every { getRefuelingsByCarId(1) } returns flowOf(emptyList())
            coEvery { insertRefueling(any()) } coAnswers { inserted.await() }
        }
        val vm = AddRefuelingViewModel(
            refuelings, mockk(relaxed = true) { every { getCarById(1) } returns flowOf(StatsFixtures.car()) },
            mockk(relaxed = true), mockk(relaxed = true) { every { stationNameSuggestions(any()) } returns flowOf(emptyList()) },
            mockk(relaxed = true) { every { statisticsSettings(any()) } returns flowOf(com.carlog.domain.model.StatisticsSettings()) },
            SavedStateHandle()
        )
        val closed = mutableListOf<Int>()
        var activity = 0
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            val current = androidx.compose.runtime.remember { ++activity }
            AddRefuelingScreen(1, null, { closed += current }, vm)
        }
        composeRule.waitForIdle()
        vm.onMileageChanged("81000"); vm.onLitersChanged("40"); vm.onTotalCostChanged("2000")
        composeRule.onAllNodesWithContentDescription(text(R.string.save))[0].press()
        restoration.emulateSavedInstanceStateRestore()
        assertEquals(emptyList<Int>(), closed)
        inserted.complete(1)
        composeRule.waitForIdle()
        assertEquals("закрывает новый экран, а не прежний", listOf(2), closed)
    }

    @Test
    fun `сегодняшний день обновляется с возвратом на экран`() {
        var now = day
        lateinit var registry: LifecycleRegistry
        val owner = object : LifecycleOwner {
            override val lifecycle: Lifecycle get() = registry
        }
        registry = LifecycleRegistry(owner)
        composeRule.runOnUiThread { registry.currentState = Lifecycle.State.RESUMED }
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) { Text(rememberToday { now }.toString()) }
        }
        composeRule.onNodeWithText("2025-05-01").assertExists()

        now = day.plusDays(1)
        composeRule.runOnUiThread {
            registry.currentState = Lifecycle.State.CREATED
            registry.currentState = Lifecycle.State.RESUMED
        }
        composeRule.onNodeWithText("2025-05-02").assertExists()
    }
}
