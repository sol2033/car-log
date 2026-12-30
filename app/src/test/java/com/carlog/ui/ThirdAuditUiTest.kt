package com.carlog.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.data.integrity.EventCandidate
import com.carlog.data.integrity.EventType
import com.carlog.data.integrity.IntegrityFinding
import com.carlog.data.preferences.Currency
import com.carlog.domain.model.CarDocument
import com.carlog.domain.model.OilConsumptionCalculator
import com.carlog.domain.model.WorkItem
import com.carlog.presentation.components.ActionErrors
import com.carlog.presentation.components.EventPart
import com.carlog.presentation.components.EventPartDialog
import com.carlog.presentation.components.WorkItemDialog
import com.carlog.presentation.screens.accidents.AddAccidentScreen
import com.carlog.presentation.screens.accidents.AddAccidentViewModel
import com.carlog.presentation.screens.accidents.SeveritySection
import com.carlog.presentation.screens.consumables.ConsumableDetailScreen
import com.carlog.presentation.screens.consumables.ConsumableDetailUiState
import com.carlog.presentation.screens.consumables.ConsumableDetailViewModel
import com.carlog.presentation.screens.documents.DocumentDetailScreen
import com.carlog.presentation.screens.documents.DocumentDetailViewModel
import com.carlog.presentation.screens.integrity.UnlinkedPartBody
import com.carlog.presentation.screens.parts.PartSortOrder
import com.carlog.presentation.screens.parts.SortChips
import com.carlog.presentation.screens.parts.SortDirection
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.ConsumableStatus
import com.carlog.util.formatCurrency
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Экраны третьей проверки: BUG-121, 126, 127, 131, 132, 134, 140, 141, 144 */
@RunWith(AndroidJUnit4::class)
// Шире 320dp окно Material с полем ввода под Robolectric не успокаивается (бесконечная перекомпоновка, и без кода приложения)
@Config(application = Application::class, qualifiers = "ru-w320dp-h740dp")
class ThirdAuditUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val day = LocalDate.of(2025, 5, 1)
    private fun text(id: Int) = context.getString(id)
    private fun SemanticsNodeInteraction.press() {
        performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    /** Содержимое в колонке шириной узкого экрана */
    private fun narrow(content: @Composable () -> Unit) =
        composeRule.setContent { Box(Modifier.width(280.dp).testTag("root")) { content() } }

    private fun assertInside(node: SemanticsNodeInteraction) {
        val bounds = node.getUnclippedBoundsInRoot()
        val root = composeRule.onNodeWithTag("root").getUnclippedBoundsInRoot()
        assertTrue("$bounds вне $root", bounds.right <= root.right && bounds.right - bounds.left > 20.dp)
    }

    @Test
    fun `все серьёзности ДТП видны на узком экране`() {
        narrow { SeveritySection("Средняя") {} }
        listOf(R.string.severity_minor, R.string.severity_total).forEach { assertInside(composeRule.onNodeWithText(text(it))) }
    }

    @Test
    fun `кнопка направления сортировки видна на узком экране`() {
        narrow { SortChips(PartSortOrder.ByInstallDate, SortDirection.DESCENDING, {}, {}) }
        assertInside(composeRule.onNodeWithContentDescription(text(R.string.sort_descending)))
    }

    /** Прокрутка списка и поворот сбрасывали выбор, и запчасть уходила к первому событию */
    @Test
    fun `выбранное в «Проверке данных» событие не сбрасывается`() {
        fun candidate(id: Long) = EventCandidate(EventType.BREAKDOWN, id, "Событие $id", 0, 0, 100.0)
        val finding = IntegrityFinding.UnlinkedPart("f", "Lada", StatsFixtures.part(1, day, 1.0), listOf(candidate(1), candidate(2)))
        var linked: Long? = null
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { androidx.compose.foundation.layout.Column { UnlinkedPartBody(finding) { it, _ -> linked = it.id } } }

        composeRule.onAllNodes(androidx.compose.ui.test.isSelectable())[1].performClick()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText(text(R.string.data_check_link_part)).press()

        assertEquals(2L, linked)
    }

    @Test
    fun `поворот на вопросе об уровне не отменяет замену масла`() {
        val oil = StatsFixtures.consumable(1, day, 500.0).copy(category = OilConsumptionCalculator.ENGINE_OIL)
        val car = StatsFixtures.car()
        val success = ConsumableDetailUiState.Success(
            oil, ConsumableStatus.StatusInfo(ConsumableStatus.Status.NORMAL, 0.1f, 5_000, null), 80_000, car,
            oil = OilConsumptionCalculator.summarize(listOf(oil), emptyList(), car, 80_000).intervals.single()
        )
        val replaceDialog = MutableStateFlow(true)
        val vm = mockk<ConsumableDetailViewModel>(relaxed = true) {
            every { uiState } returns MutableStateFlow(success)
            every { showDeleteDialog } returns MutableStateFlow(false)
            every { showReplaceDialog } returns replaceDialog
            every { showReplaceSameDialog } returns MutableStateFlow(false)
            every { actionError } returns MutableStateFlow(null)
            every { dismissReplaceDialog() } answers { replaceDialog.value = false }
        }
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { ConsumableDetailScreen(1, 1, {}, { _, _ -> }, { _, _ -> }, viewModel = vm) }
        composeRule.onNodeWithText(text(R.string.different_consumable)).press()
        composeRule.onNodeWithText(text(R.string.replace_button)).press()
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText(text(R.string.replace_button)).press()

        verify(exactly = 1) { vm.replaceWithDifferentConsumable(any(), 80_000, any(), any()) }
    }

    @Test
    fun `архивный документ можно сделать действующим`() {
        val vm = mockk<DocumentDetailViewModel>(relaxed = true) {
            every { document } returns MutableStateFlow<CarDocument?>(StatsFixtures.document(1, day, 1.0).copy(isActive = false))
            every { deleteSuccess } returns MutableStateFlow(false)
            every { actionErrors } returns ActionErrors()
        }
        composeRule.setContent { DocumentDetailScreen(1, {}, { _, _ -> }, { _, _ -> }, vm) }
        composeRule.onNodeWithText(text(R.string.document_make_active)).press()
        composeRule.onNodeWithText(text(R.string.ok)).press()
        verify(exactly = 1) { vm.makeActive() }
    }

    @Test
    fun `ДТП с ошибкой в поле объясняет это у кнопки, а сумма запчастей — в общем формате`() {
        val vm = AddAccidentViewModel(
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            com.carlog.data.repository.ImmediateTransaction, SavedStateHandle(mapOf("carId" to 1L))
        )
        vm.addPart(EventPart(name = "Бампер передний", price = 12_500.0, quantity = 2))
        vm.addPart(EventPart(name = "Фара", price = 1_000.0))
        composeRule.setContent { AddAccidentScreen(accidentId = null, onNavigateBack = {}, viewModel = vm) }
        assertTrue(composeRule.onAllNodes(androidx.compose.ui.test.hasText(formatCurrency(13_500.0, Currency.RUB), substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithText(text(R.string.form_has_errors)).assertDoesNotExist()

        vm.saveAccident()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(R.string.form_has_errors)).assertExists()

        val name = composeRule.onNodeWithText("Бампер передний", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val price = composeRule.onNodeWithText("2 ×", substring = true, useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue("цена под названием, а не рядом", price.top >= name.bottom)
    }

    @Test
    fun `бесплатная запчасть вносится в событие`() {
        var saved: EventPart? = null
        composeRule.setContent { EventPartDialog(initial = null, onDismiss = {}, onConfirm = { saved = it }) }
        composeRule.onNodeWithText(text(R.string.event_part_name)).performTextInput("Подарок")
        composeRule.onNodeWithText(text(R.string.event_part_price)).performTextInput("0")
        composeRule.onNodeWithText(text(R.string.save)).press()
        assertEquals(0.0, saved!!.price, 0.0)
    }

    @Test
    fun `крупная стоимость работы — без экспоненты`() {
        var saved: WorkItem? = null
        composeRule.setContent {
            WorkItemDialog(initial = WorkItem("Капремонт", 12_000_000.0, null), onDismiss = {}, onConfirm = { saved = it })
        }
        composeRule.onNodeWithText("E7", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.save)).press()
        assertEquals(12_000_000.0, saved!!.cost, 0.0)
    }
}
