package com.carlog.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.presentation.components.ActionErrors
import com.carlog.presentation.screens.parts.PartDetailScreen
import com.carlog.presentation.screens.parts.PartDetailUiState
import com.carlog.presentation.screens.parts.PartDetailViewModel
import com.carlog.presentation.screens.report.PdfReportRenderer
import com.carlog.presentation.screens.report.ReportBlock
import com.carlog.presentation.screens.report.ReportDocument
import com.carlog.presentation.screens.statistics.StatsFixtures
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

/** BUG-215, 231, 233, 234 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SixthAuditUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `двойное касание в карточке отмечает поломку один раз`() {
        val part = StatsFixtures.part(1, LocalDate.of(2025, 5, 1), 3_000.0).copy(quantity = 2)
        val asked = MutableStateFlow(true)
        val vm = mockk<PartDetailViewModel>(relaxed = true) {
            every { uiState } returns MutableStateFlow(PartDetailUiState.Success(part))
            every { showDeleteDialog } returns MutableStateFlow(false)
            every { showMarkBrokenDialog } returns MutableStateFlow(false)
            every { showReplacePartDialog } returns asked
            every { dismissReplacePartDialog() } answers { asked.value = false }
            every { actionErrors } returns ActionErrors()
            every { currentCarMileage } returns MutableStateFlow(70_000)
        }
        composeRule.setContent { PartDetailScreen(1, 1, {}, { _, _ -> }, {}, vm) }
        val click = composeRule.onNodeWithText(context.getString(R.string.no_dont_add))
            .fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        composeRule.runOnIdle { click(); click() }
        composeRule.waitForIdle()

        verify(exactly = 1) { vm.markPartAsBroken(part, any(), any(), any(), any()) }
    }

    @Test
    fun `заголовок таблицы не остаётся внизу страницы без неё`() {
        val renderer = PdfReportRenderer { page, total -> "$page/$total" }
        val table = ReportBlock.Table(headers = listOf("a", "b"), weights = listOf(1f, 1f), rows = listOf(listOf("1", "2")))
        // Абзацы разной высоты сдвигают заголовок мелкими шагами: окно ошибки — высота шапки
        var turned = false
        for (rows in 0..60) for (notes in 0..12) {
            val filler = listOf(ReportBlock.KeyValues(List(rows) { "k" to "v" })) + List(notes) { ReportBlock.Note("n") }
            val pages = renderer.blockPages(
                ReportDocument("t", "s", "f", filler + listOf(ReportBlock.SectionTitle("S"), ReportBlock.Subtitle("Sub"), table))
            )
            assertEquals("строк $rows, абзацев $notes: $pages", 1, pages.drop(filler.size).distinct().size)
            turned = turned || pages.last() > pages[(filler.size - 1).coerceAtLeast(0)]
        }
        assertTrue("условие теста: конец страницы достигнут", turned)
    }

    @Test
    @Config(qualifiers = "ru")
    fun `справка по-русски`() = checkHelp("Расход масла:", "Со следующей заправки")

    @Test
    @Config(qualifiers = "en")
    fun `справка по-английски`() = checkHelp("Oil consumption:", "The next refueling")

    /** Абзац отделён, а пункт, к которому отсылает справка, в интерфейсе есть */
    private fun checkHelp(paragraph: String, option: String) {
        assertTrue("\n\n$paragraph" in context.getString(R.string.info_consumables_content))
        assertTrue(option in context.getString(R.string.info_refueling_content))
        assertTrue(context.getString(R.string.fuel_start_next).startsWith(option))
    }
}
