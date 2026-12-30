package com.carlog.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.data.integrity.EventCandidate
import com.carlog.data.integrity.EventType
import com.carlog.data.integrity.IntegrityFinding
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.repository.ConsumableDeletePlan
import com.carlog.presentation.components.ConsumableDeleteDialog
import com.carlog.presentation.navigation.navigateFrom
import com.carlog.presentation.navigation.popFrom
import com.carlog.presentation.screens.integrity.DataCheckScreen
import com.carlog.presentation.screens.integrity.DataCheckUiState
import com.carlog.presentation.screens.integrity.DataCheckViewModel
import com.carlog.presentation.screens.language.LanguageSelectionScreen
import com.carlog.presentation.screens.language.LanguageSelectionViewModel
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.presentation.screens.welcome.WelcomeScreen
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Экранные части первых пятнадцати багов из docs/BUGS.md */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h640dp")
class FirstBugsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun text(id: Int) = context.getString(id)
    private val day = LocalDate.of(2025, 5, 1)

    // region BUG-011: двойной тап

    private lateinit var nav: NavHostController
    private val entries = mutableMapOf<String, NavBackStackEntry>()

    private fun openNav() {
        composeRule.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = "a") {
                listOf("a", "b", "c").forEach { route ->
                    composable(route) { entries[route] = it; Text(route) }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun stack() = nav.currentBackStack.value.mapNotNull { it.destination.route }

    @Test
    fun `двойной тап открывает и закрывает один экран`() {
        openNav()
        composeRule.runOnUiThread { repeat(2) { nav.navigateFrom(entries.getValue("a"), "b") } }
        composeRule.waitForIdle()
        assertEquals(listOf("a", "b"), stack())

        composeRule.runOnUiThread { nav.navigateFrom(entries.getValue("b"), "c") }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { repeat(2) { nav.popFrom(entries.getValue("c")) } }
        composeRule.waitForIdle()
        assertEquals(listOf("a", "b"), stack())
    }

    // endregion

    // region BUG-012: выбор в диалоге удаления

    private fun openDelete(onDelete: (Boolean, Boolean) -> Unit) {
        composeRule.setContent {
            ConsumableDeleteDialog(
                title = "Удалить ДТП?", message = "",
                loadPlan = { ConsumableDeletePlan(0, emptyList(), listOf(StatsFixtures.part(1, day, 50_000.0))) },
                onDelete = onDelete, onDismiss = {}
            )
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `по умолчанию запчасти остаются, с галочкой — удаляются`() {
        val answers = mutableListOf<Boolean>()
        openDelete { _, parts -> answers += parts }

        composeRule.onNodeWithText(text(R.string.delete)).performClick()
        composeRule.onNode(isToggleable()).performClick()
        composeRule.onNodeWithText(text(R.string.delete)).performClick()
        assertEquals(listOf(false, true), answers)
    }

    // endregion

    /** BUG-005: название уходило внутрь шаблона формата — «50% » ронял весь экран */
    @Test
    fun `знак процента в названии запчасти не роняет проверку данных`() {
        val finding = IntegrityFinding.UnlinkedPart(
            id = "f1", carLabel = "Lada",
            part = StatsFixtures.part(1, day, 700.0, name = "Антифриз 50% синий"),
            candidates = listOf(EventCandidate(EventType.entries.first(), 7, "Ремонт", 0, 60_000, 700.0))
        )
        val vm = mockk<DataCheckViewModel>(relaxed = true) {
            every { uiState } returns MutableStateFlow(DataCheckUiState(isLoading = false, findings = listOf(finding)))
        }
        composeRule.setContent { DataCheckScreen(onNavigateBack = {}, onNavigateToBackup = {}, viewModel = vm) }
        composeRule.onNodeWithText("Антифриз 50% синий", substring = true).assertExists()
    }

    /** BUG-009: на маленьком экране с крупным шрифтом кнопки были недостижимы */
    @Test
    fun `первый запуск проходится с крупным шрифтом`() {
        var skipped = false
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                WelcomeScreen(onSkip = { skipped = true }, onReadInfo = {}, viewModel = mockk(relaxed = true))
            }
        }
        composeRule.onNodeWithText(text(R.string.welcome_skip)).performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(skipped)
    }

    @Test
    fun `выбор языка прокручивается до English`() {
        var selected = false
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                LanguageSelectionScreen(onLanguageSelected = { selected = true }, viewModel = mockk(relaxed = true))
            }
        }
        composeRule.onNodeWithText("English").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(selected)
    }

    /** BUG-008: Activity пересоздаётся, только если язык и правда другой */
    @Test
    fun `выбор языка сообщает, нужно ли пересоздать экран`() = runBlocking {
        val vm = LanguageSelectionViewModel(
            mockk<AppPreferences>(relaxed = true) { every { getLanguageSync() } returns "ru" }
        )
        assertEquals(true, vm.selectLanguage("en"))
        assertEquals(false, vm.selectLanguage("ru"))
    }

    /** BUG-022: по одной точке линии нет — рисуется маркер (что он виден, проверяется на телефоне) */
    @Test
    fun `график из одной точки строится`() {
        composeRule.setContent {
            com.carlog.presentation.screens.statistics.charts.VicoLineChart(
                data = listOf(com.carlog.presentation.screens.statistics.charts.LineChartData("2026", 5_000f))
            )
        }
        composeRule.waitForIdle()
    }
}
