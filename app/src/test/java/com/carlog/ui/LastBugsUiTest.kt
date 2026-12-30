package com.carlog.ui

import io.mockk.verify
import androidx.core.app.ActivityOptionsCompat
import androidx.compose.runtime.CompositionLocalProvider
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.compose.LocalActivityResultRegistryOwner
import com.carlog.presentation.navigation.leaveAppInfo
import com.carlog.presentation.navigation.Screen
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.composable
import androidx.navigation.compose.NavHost
import androidx.navigation.NavHostController
import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.core.view.WindowCompat
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.data.backup.BackupInfo
import com.carlog.data.backup.BackupNetworkException
import com.carlog.data.backup.BackupPhase
import com.carlog.data.backup.YandexDiskException
import com.carlog.domain.model.CarStatistics
import com.carlog.domain.model.MileageFilter
import com.carlog.domain.model.StatisticsBlock
import com.carlog.domain.model.StatisticsSettings
import com.carlog.domain.model.StatisticsTab
import com.carlog.presentation.screens.backup.BackupScreen
import com.carlog.presentation.screens.report.ChartPoint
import com.carlog.presentation.screens.report.PdfReportRenderer
import com.carlog.presentation.screens.report.ReportBlock
import com.carlog.presentation.screens.report.ReportDocument
import com.carlog.presentation.screens.report.ReportExportViewModel
import com.carlog.presentation.screens.settings.CloudBackupState
import com.carlog.presentation.screens.settings.RestoreBackupScreen
import com.carlog.presentation.screens.settings.SettingsViewModel
import com.carlog.presentation.screens.statistics.MileageFilterRow
import com.carlog.presentation.screens.statistics.StatisticsScreen
import com.carlog.presentation.screens.statistics.StatisticsUiState
import com.carlog.presentation.screens.statistics.StatisticsViewModel
import com.carlog.presentation.theme.CarLogTheme
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/** BUG-051…055, 057, 067, 069, 071 на экранах */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class LastBugsUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val activity: Activity get() = composeRule.activity
    private fun text(id: Int, vararg args: Any) = activity.getString(id, *args)
    private fun SemanticsNodeInteraction.press() {
        performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    private fun statistics(state: MutableStateFlow<StatisticsUiState>) {
        val viewModel = mockk<StatisticsViewModel>(relaxed = true) {
            every { uiState } returns state
            every { actionErrors } returns com.carlog.presentation.components.ActionErrors()
        }
        composeRule.setContent { StatisticsScreen({}, {}, {}, {}, viewModel) }
        composeRule.waitForIdle()
    }

    private fun tab(id: Int) = composeRule.onNodeWithText(text(id))

    @Test
    fun `скрыли вкладку — открытая осталась открытой`() {
        val state = MutableStateFlow(StatisticsUiState(isLoading = false))
        statistics(state)
        tab(R.string.tab_repairs_stats).press()
        tab(R.string.tab_repairs_stats).assertIsSelected()

        val hidden = StatisticsBlock.entries.filter { it.tab == StatisticsTab.OWNERSHIP }.toSet()
        state.value = state.value.copy(settings = StatisticsSettings(hiddenBlocks = hidden))
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText(text(R.string.tab_ownership)).assertCountEquals(0)
        tab(R.string.tab_repairs_stats).assertIsSelected()
    }

    @Test
    fun `расход масла не делает статистику пустой`() {
        assertFalse(CarStatistics(null, null, null, null, null, oil = mockk()).isEmpty)
        assertTrue(CarStatistics(null, null, null, null, null).isEmpty)
    }

    @Test
    @Config(qualifiers = "en")
    fun `фильтр пробега и кавычки в английском`() {
        val filter = mutableStateOf<MileageFilter>(MileageFilter.Last10k)
        composeRule.setContent { MileageFilterRow(filter.value, {}) }
        composeRule.onNodeWithText("Last 10,000 km").assertExists()
        filter.value = MileageFilter.CustomRange(1000, 2000)
        composeRule.onNodeWithText("1000 – 2000 km").assertExists()

        assertTrue(text(R.string.data_check_cost_mismatch_body, "X", 1.0, 2.0).startsWith("\"X\":"))
        assertTrue(text(R.string.data_check_duplicate_body, "Oil", 2).contains("\"Oil\""))
    }

    @Test
    fun `без браузера вход в Яндекс не роняет приложение`() {
        shadowOf(activity.application).checkActivities(true)
        val viewModel = mockk<SettingsViewModel>(relaxed = true) {
            every { isExporting } returns MutableStateFlow(false)
            every { cloudBackupState } returns MutableStateFlow(CloudBackupState())
            every { getYandexAuthUrl() } returns "https://oauth.yandex.ru"
            coEvery { rollbackPointTime() } returns null
        }
        composeRule.setContent { BackupScreen({}, viewModel = viewModel) }

        tab(R.string.cloud_connect).press()

        assertEquals(text(R.string.cloud_no_browser), ShadowToast.getTextOfLatestToast())
    }

    /** BUG-269: импорт заменял все данные сразу после выбора файла */
    @Test
    fun `импорт из файла начинается только после подтверждения`() {
        val uri = Uri.parse("content://files/backup.zip")
        val picker = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
                ) {
                    dispatchResult(requestCode, uri)
                }
            }
        }
        val viewModel = mockk<SettingsViewModel>(relaxed = true) {
            every { isExporting } returns MutableStateFlow(false)
            every { cloudBackupState } returns MutableStateFlow(CloudBackupState())
            coEvery { rollbackPointTime() } returns null
        }
        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) { BackupScreen({}, viewModel = viewModel) }
        }

        tab(R.string.settings_import_data).press()
        tab(R.string.cancel).press()
        verify(exactly = 0) { viewModel.startImport(any()) }

        tab(R.string.settings_import_data).press()
        tab(R.string.import_confirm_button).press()
        verify(exactly = 1) { viewModel.startImport(uri) }
    }

    @Test
    fun `список копий не загрузился — причина понятна, и можно повторить`() {
        val failure = BackupNetworkException(BackupPhase.LIST, "h", YandexDiskException(503))
        val viewModel = mockk<SettingsViewModel>(relaxed = true) {
            coEvery { getAvailableBackups() } returnsMany
                listOf(Result.failure(failure), Result.success(emptyList<BackupInfo>()))
        }
        composeRule.setContent { RestoreBackupScreen({}, viewModel) }
        composeRule.waitForIdle()
        tab(R.string.backup_error_server).assertExists()

        tab(R.string.restore_retry).press()

        tab(R.string.restore_no_backups).assertExists()
    }

    @Test
    fun `значки строки состояния тёмные в обеих темах`() {
        val dark = mutableStateOf(false)
        composeRule.setContent { CarLogTheme(darkTheme = dark.value) {} }
        fun icons() = composeRule.runOnIdle {
            WindowCompat.getInsetsController(activity.window, activity.window.decorView).isAppearanceLightStatusBars
        }
        assertTrue(icons())
        dark.value = true
        assertTrue(icons())
    }

    @Test
    fun `заголовок графика не остаётся внизу страницы без него`() {
        val renderer = PdfReportRenderer { page, total -> "$page/$total" }
        val points = listOf(ChartPoint("a", 1.0, "1"), ChartPoint("b", 2.0, "2"))
        val charts = listOf(ReportBlock.Pie(points), ReportBlock.Bars(points) { "$it" })
        // Сдвигаем заголовок по странице: на каком-то шаге график под ним не помещается
        for (chart in charts) for (rows in 0..120) {
            val filler = ReportBlock.KeyValues(List(rows) { "k" to "v" })
            val pages = renderer.blockPages(
                ReportDocument("t", "s", "f", listOf(filler, ReportBlock.SectionTitle("S"), ReportBlock.Subtitle("Sub"), chart))
            )
            assertEquals("строк $rows: $pages", 1, pages.drop(1).distinct().size)
        }
    }

    /** BUG-267: «Итого» уезжало одно на новую страницу */
    @Test
    fun `итог таблицы не отрывается от строки`() {
        val renderer = PdfReportRenderer { page, total -> "$page/$total" }
        val table = ReportBlock.Table(
            headers = listOf("A", "B"), weights = listOf(1f, 1f), rows = listOf(listOf("1\n2\n3\n4", "5")),
            footer = listOf("Итого", "5")
        )
        for (rows in 0..120) {
            val filler = ReportBlock.KeyValues(List(rows) { "k" to "v" })
            val pages = renderer.blockPages(ReportDocument("t", "s", "f", listOf(filler, ReportBlock.SectionTitle("S"), table)))
            assertEquals("строк $rows: $pages", 1, pages.drop(1).distinct().size)
        }
    }

    private fun reportViewModel(handle: SavedStateHandle) = ReportExportViewModel(
        activity, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        kotlinx.coroutines.Dispatchers.Unconfined, handle
    )

    private fun saveReport(handle: SavedStateHandle, uri: Uri): Boolean {
        var result: Boolean? = null
        val viewModel = reportViewModel(handle)
        composeRule.runOnUiThread { viewModel.saveTo(uri) { result = it } }
        composeRule.waitUntil(5_000) { shadowOf(activity.mainLooper).idle(); result != null }
        return result!!
    }

    @Test
    fun `отчёт сохраняется и после выгрузки приложения`() {
        val report = File(activity.cacheDir, "report.pdf").apply { writeText("отчёт") }
        val uri = Uri.parse("content://x/report")
        val out = ByteArrayOutputStream()
        shadowOf(activity.contentResolver).registerOutputStream(uri, out)

        assertTrue(saveReport(SavedStateHandle(mapOf("report_path" to report.absolutePath)), uri))
        assertEquals("отчёт", out.toString("UTF-8"))

        report.delete()
        assertFalse("о потере отчёта сказано",
            saveReport(SavedStateHandle(mapOf("report_path" to report.absolutePath)), uri))
    }

    /** BUG-068 */
    @Test
    fun `из справки возвращаемся в тот же гараж`() {
        lateinit var nav: NavHostController
        val info = Screen.AppInfo.route + "?firstTime={firstTime}"
        val garage = Screen.CarList.route
        composeRule.setContent {
            nav = rememberNavController()
            NavHost(nav, startDestination = garage) {
                composable(garage) {}
                composable(info) {}
            }
        }
        fun routes() = composeRule.runOnIdle {
            nav.currentBackStack.value.mapNotNull { it.destination.route }.filter { it == garage || it == info }
        }
        composeRule.runOnIdle { nav.navigate(Screen.AppInfo.route) }
        composeRule.runOnIdle { nav.leaveAppInfo(nav.currentBackStackEntry!!, isFirstTime = false) }
        assertEquals(listOf(garage), routes())

        // Первый запуск: гаража под справкой нет, а она сама в стеке не остаётся
        composeRule.runOnIdle { nav.navigate(info.replace("{firstTime}", "true")) { popUpTo(garage) { inclusive = true } } }
        assertEquals(listOf(info), routes())
        composeRule.runOnIdle { nav.leaveAppInfo(nav.currentBackStackEntry!!, isFirstTime = true) }
        assertEquals(listOf(garage), routes())
    }
}
