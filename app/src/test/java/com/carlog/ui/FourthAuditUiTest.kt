package com.carlog.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.data.backup.BackupLock
import com.carlog.data.backup.RestoreKind
import com.carlog.data.backup.RestoreRunner
import com.carlog.data.backup.RestoreState
import com.carlog.domain.model.CarDocument
import com.carlog.domain.model.CostDistributionItem
import com.carlog.domain.model.DocumentTypes
import com.carlog.domain.model.Fine
import com.carlog.domain.model.RepairsStatistics
import com.carlog.domain.model.StatisticsPeriod
import com.carlog.domain.model.StatisticsSettings
import com.carlog.presentation.components.ActionErrors
import com.carlog.presentation.screens.backup.RestoreOverlay
import com.carlog.presentation.screens.documents.DocumentDetailScreen
import com.carlog.presentation.screens.documents.DocumentDetailViewModel
import com.carlog.presentation.screens.fines.FinesScreen
import com.carlog.presentation.screens.fines.FinesViewModel
import com.carlog.presentation.screens.fines.TollPaymentsViewModel
import com.carlog.presentation.screens.settings.CloudBackupSection
import com.carlog.presentation.screens.settings.CloudBackupState
import com.carlog.presentation.screens.settings.ManualBackupWaiting
import com.carlog.presentation.screens.statistics.ComparisonStatistics
import com.carlog.presentation.screens.statistics.ComparisonStatisticsTab
import com.carlog.presentation.screens.statistics.MonthVsLastYear
import com.carlog.presentation.screens.statistics.PeriodCost
import com.carlog.presentation.screens.statistics.RepairsStatisticsTab
import com.carlog.presentation.screens.statistics.StatsFixtures
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate

/** BUG-155, 157, 163, 164, 168, 169, 171 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "ru-w320dp-h2000dp")
class FourthAuditUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val today = LocalDate.now()
    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)
    private fun SemanticsNodeInteraction.press() {
        performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    // region Штрафы и документы

    private fun finesModel(fine: Fine) = mockk<FinesViewModel>(relaxed = true) {
        every { fines } returns MutableStateFlow(listOf(fine))
        every { totalPaid } returns MutableStateFlow(0.0)
        every { totalUnpaid } returns MutableStateFlow(0.0)
        every { unpaidCount } returns MutableStateFlow(0)
        every { actionErrors } returns ActionErrors()
    }
    private val tolls = mockk<TollPaymentsViewModel>(relaxed = true) { every { actionErrors } returns ActionErrors() }

    @Test
    fun `снятие оплаты сначала спрашивает, и поворот вопрос не закрывает`() {
        val fine = StatsFixtures.fine(1, today, 500.0, paid = true)
        val vm = finesModel(fine)
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent { FinesScreen(1, {}, { _, _ -> }, { _, _ -> }, vm, tolls) }
        composeRule.onNodeWithContentDescription(text(R.string.fine_mark_unpaid)).press()
        verify(exactly = 0) { vm.markAsUnpaid(any()) }
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText(text(R.string.fine_unpaid_confirm_button)).press()
        verify(exactly = 1) { vm.markAsUnpaid(fine) }
    }

    @Test
    fun `отметить оплату можно без вопросов, а в последний день скидки так и написано`() {
        val vm = finesModel(StatsFixtures.fine(1, today, 500.0, paid = false).copy(discountUntil = StatsFixtures.at(today)))
        composeRule.setContent { FinesScreen(1, {}, { _, _ -> }, { _, _ -> }, vm, tolls) }
        composeRule.onNodeWithText(text(R.string.fine_status_discount_last_day)).assertExists()
        composeRule.onNodeWithContentDescription(text(R.string.fine_mark_paid)).press()
        verify(exactly = 1) { vm.markAsPaid(any()) }
    }

    private fun documentText(type: String) {
        val doc = StatsFixtures.document(1, today, 1.0).copy(type = type, expiryDate = StatsFixtures.at(today))
        val vm = mockk<DocumentDetailViewModel>(relaxed = true) {
            every { document } returns MutableStateFlow<CarDocument?>(doc)
            every { deleteSuccess } returns MutableStateFlow(false)
            every { actionErrors } returns ActionErrors()
        }
        composeRule.setContent { DocumentDetailScreen(1, {}, { _, _ -> }, { _, _ -> }, vm) }
    }

    @Test
    fun `последний день полиса`() {
        documentText("ОСАГО")
        composeRule.onNodeWithText(text(R.string.document_last_day)).assertExists()
    }

    @Test
    fun `день начисления налога`() {
        documentText(DocumentTypes.VEHICLE_TAX)
        composeRule.onNodeWithText(text(R.string.document_tax_accrual_today)).assertExists()
    }

    // endregion
    // region Бэкап

    private var cancelled = 0
    private fun section(state: CloudBackupState) = composeRule.setContent {
        androidx.compose.foundation.layout.Column {
            CloudBackupSection(state, {}, {}, {}, {}, {}, { cancelled++ }, {}, {}, { emptyList() }, { "" }, {})
        }
    }

    @Test
    fun `копия без интернета объясняет ожидание, отменяется и не мешает восстановить`() {
        section(CloudBackupState(isConnected = true, isLoading = true, manualWaiting = ManualBackupWaiting.NETWORK))
        composeRule.onNodeWithText(text(R.string.cloud_manual_waiting_network)).assertExists()
        composeRule.onNodeWithText(text(R.string.cloud_restore)).assertIsEnabled()
        composeRule.onNodeWithText(text(R.string.cancel)).press()
        assertEquals(1, cancelled)
    }

    @Test
    fun `пока копия заливается, восстановление закрыто`() {
        section(CloudBackupState(isConnected = true, isLoading = true))
        composeRule.onNodeWithText(text(R.string.cloud_restore)).assertIsNotEnabled()
        composeRule.onNodeWithText(text(R.string.cloud_manual_waiting_network)).assertDoesNotExist()
    }

    @Test
    fun `импорт во время заливки можно отменить`() {
        val runner = RestoreRunner(CoroutineScope(Dispatchers.Unconfined), { false }) { _, _ -> }
        kotlinx.coroutines.runBlocking { BackupLock.mutex.lock() }
        try {
            composeRule.setContent { RestoreOverlay(runner) }
            runner.start(RestoreKind.IMPORT) { Result.success(BackupLock.forRestore { }) }
            composeRule.waitUntil(10_000) { BackupLock.waiting.value != null }
            composeRule.waitForIdle()
            composeRule.onNodeWithText(text(R.string.restore_waiting_title)).assertExists()
            composeRule.onNodeWithText(text(R.string.cancel)).press()
            composeRule.waitUntil(10_000) { runner.state.value == RestoreState.Idle }
        } finally {
            BackupLock.mutex.unlock()
        }
    }

    // endregion
    // region Статистика

    private fun repairs(types: List<CostDistributionItem>) = RepairsStatistics(100.0, 1, 100.0, emptyList(), emptyList(), types)

    @Test
    fun `на вкладке ремонтов есть распределение по типам`() {
        composeRule.setContent {
            RepairsStatisticsTab(repairs(listOf(CostDistributionItem("Тюнинг", 100.0, 100f))), StatisticsPeriod.ALL_TIME, null, {})
        }
        composeRule.onNodeWithText(text(R.string.stats_maintenance_types)).assertExists()
        composeRule.onNode(hasText("Тюнинг", substring = true)).assertExists()
    }

    @Test
    fun `включён только пустой блок — вкладка это объясняет`() {
        composeRule.setContent {
            RepairsStatisticsTab(repairs(emptyList()), StatisticsPeriod.ALL_TIME, null, {}, showOverview = false)
        }
        composeRule.onNodeWithText(text(R.string.stats_blocks_empty)).assertExists()
    }

    @Test
    fun `неполный месяц прошлого года помечен`() {
        fun month(label: String, partial: Boolean) = PeriodCost(label, 100.0, emptyList(), null, partial)
        val comparison = ComparisonStatistics(
            years = listOf(month("2025", false)), months = listOf(month("Март 2024", true)),
            monthVsLastYear = MonthVsLastYear(month("Апрель 2025", true), month("Апрель 2024", true), 0f),
            seasonality = null
        )
        composeRule.setContent { ComparisonStatisticsTab(comparison, StatisticsSettings()) }
        composeRule.onNodeWithText(text(R.string.stats_mode_months)).press()
        composeRule.onNodeWithText("Апрель 2024 " + text(R.string.stats_partial_mark)).assertExists()
    }

    // endregion
}
