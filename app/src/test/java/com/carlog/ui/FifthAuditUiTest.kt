package com.carlog.ui

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.carlog.R
import com.carlog.data.backup.RestoreNotice
import com.carlog.data.local.dao.CarDao
import com.carlog.data.local.dao.CarDocumentDao
import com.carlog.data.local.dao.ConsumableDao
import com.carlog.data.local.dao.FineDao
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.Currency
import com.carlog.data.preferences.ThemeMode
import com.carlog.data.reminders.ReminderChannel
import com.carlog.data.reminders.ReminderWorker
import com.carlog.domain.model.ConsumableCategories
import com.carlog.presentation.components.ActionErrors
import com.carlog.presentation.components.ConfirmDeleteDialog
import com.carlog.presentation.components.EventPart
import com.carlog.presentation.components.EventPartDialog
import com.carlog.presentation.components.WorkItemDialog
import com.carlog.presentation.screens.backup.RestoreNoticeDialog
import com.carlog.presentation.screens.breakdowns.ConsumableDialog
import com.carlog.presentation.screens.breakdowns.TemporaryConsumable
import com.carlog.presentation.screens.consumables.ConsumableSettingsState
import com.carlog.presentation.screens.consumables.ConsumableSettingsViewModel
import com.carlog.presentation.screens.consumables.ConsumablesSettingsScreen
import com.carlog.presentation.screens.consumables.OilTopUpDialog
import com.carlog.presentation.screens.documents.DocumentCard
import com.carlog.presentation.screens.documents.DocumentWithStatus
import com.carlog.presentation.screens.expenses.ExpensesScreen
import com.carlog.presentation.screens.expenses.ExpensesViewModel
import com.carlog.presentation.screens.fines.FinesScreen
import com.carlog.presentation.screens.fines.FinesViewModel
import com.carlog.presentation.screens.fines.TollPaymentsViewModel
import com.carlog.presentation.screens.parts.PartsScreen
import com.carlog.presentation.screens.parts.PartsUiState
import com.carlog.presentation.screens.parts.PartsViewModel
import com.carlog.presentation.screens.refuelings.RefuelingsScreen
import com.carlog.presentation.screens.refuelings.RefuelingsViewModel
import com.carlog.presentation.screens.settings.CurrencySettingItem
import com.carlog.presentation.screens.settings.LanguageSettingItem
import com.carlog.presentation.screens.settings.SettingsViewModel
import com.carlog.presentation.screens.settings.ThemeSettingItem
import com.carlog.presentation.screens.statistics.StatisticsScreen
import com.carlog.presentation.screens.statistics.StatisticsUiState
import com.carlog.presentation.screens.statistics.StatisticsViewModel
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.DocumentStatus
import com.carlog.util.StoredValues
import com.carlog.util.UiText
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.io.IOException
import java.time.LocalDate

/** BUG-185–187, 193, 195, 198, 206, 207, 210–212 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "ru-w320dp-h740dp")
class FifthAuditUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val today = LocalDate.now()
    private fun text(id: Int) = context.getString(id)
    private fun SemanticsNodeInteraction.press() {
        performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    /** Второе касание приходит раньше, чем окно успело перерисоваться */
    private fun SemanticsNodeInteraction.pressTwice() {
        val click = fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        composeRule.runOnIdle { click(); click() }
        composeRule.waitForIdle()
    }

    // region BUG-185

    private fun runReminders() = runBlocking {
        ReminderWorker(
            context, mockk<WorkerParameters>(relaxed = true),
            mockk<CarDao> { coEvery { getAllCarsOnce() } returns listOf(StatsFixtures.car()) },
            mockk<CarDocumentDao> {
                every { getActiveDocuments(1) } returns flowOf(
                    listOf(StatsFixtures.document(1, today, 1.0).copy(expiryDate = StatsFixtures.at(today.plusDays(3))))
                )
            },
            mockk<ConsumableDao> { every { getActiveConsumablesByCarId(1) } returns flowOf(emptyList()) },
            mockk<FineDao> { every { getFinesByCarId(1) } returns flowOf(emptyList()) },
            mockk<com.carlog.data.repository.WheelRepository> { every { getWheels(1) } returns flowOf(com.carlog.domain.model.WheelData()) },
            mockk<AppPreferences> {
                every { remindersEnabled } returns flowOf(true)
                every { tireSeasonReminderEnabled } returns flowOf(false)
            },
            mockk(relaxed = true)
        ).doWork()
    }

    private fun sentReminders() =
        context.getSharedPreferences("date_reminders", Context.MODE_PRIVATE).getStringSet("sent_keys", emptySet<String>())

    @Test
    fun `выключенный канал напоминаний не съедает напоминание`() {
        val manager = context.getSystemService(NotificationManager::class.java)
        fun channel(importance: Int) =
            manager.createNotificationChannel(NotificationChannel(ReminderChannel.ID, "x", importance))
        assertTrue("канала ещё нет — запрещать нечего", ReminderChannel.isAllowed(context))
        channel(NotificationManager.IMPORTANCE_NONE)
        assertFalse(ReminderChannel.isAllowed(context))

        runReminders()
        assertEquals("показать нечем — отправленным не считается", emptySet<String>(), sentReminders())
    }

    @Test
    fun `с включённым каналом напоминание приходит и запоминается`() {
        runReminders()
        assertEquals(1, context.getSystemService(NotificationManager::class.java).activeNotifications.size)
        assertEquals(1, sentReminders()!!.size)
    }

    // endregion
    // region BUG-186, 187

    @Test
    fun `бесплатная доливка масла сохраняется, а мусор в цене — нет`() {
        val saved = mutableListOf<Double?>()
        composeRule.setContent { OilTopUpDialog(null, 60_000, {}, { _, _, _, cost -> saved += cost }) }
        fun field(id: Int) = composeRule.onNode(hasText(text(id), substring = true) and hasSetTextAction())
        composeRule.onNode(hasText(text(R.string.oil_top_up_volume_label).substringBefore("%").trim(' ', ',', '('), substring = true) and hasSetTextAction())
            .performTextReplacement("1")
        field(R.string.oil_top_up_cost_label).performTextReplacement("абв")
        composeRule.onNodeWithText(text(R.string.save)).press()
        composeRule.onNodeWithText(text(R.string.error_amount_number)).assertExists()
        assertTrue(saved.isEmpty())
        field(R.string.oil_top_up_cost_label).performTextReplacement("0")
        composeRule.onNodeWithText(text(R.string.save)).press()
        assertEquals(listOf<Double?>(0.0), saved)
    }

    @Test
    fun `раскрытая категория не передаёт раскрытие соседней`() {
        val (first, second) = ConsumableCategories.ADDITIONAL_CATEGORIES
        val state = MutableStateFlow(ConsumableSettingsState(selectedCategories = linkedSetOf(first, second)))
        val vm = mockk<ConsumableSettingsViewModel>(relaxed = true) {
            every { this@mockk.state } returns state
            every { getInterval(any()) } returns ("10000" to "365")
            every { getVolume(any()) } returns ""
        }
        composeRule.setContent { ConsumablesSettingsScreen({}, vm) }
        val label = StoredValues.labelRes(first)?.let(::text) ?: first
        composeRule.onNode(hasText(label) and hasClickAction() and !androidx.compose.ui.test.isToggleable()).press()
        composeRule.onAllNodesWithText(text(R.string.mileage_interval_km)).assertCountEquals(1)

        state.value = state.value.copy(selectedCategories = setOf(second))
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(text(R.string.mileage_interval_km)).assertCountEquals(0)
    }

    // endregion
    // region BUG-193

    @Test
    fun `двойное касание добавляет одну запчасть и одну работу`() {
        var parts = 0
        var works = 0
        var showWork by mutableStateOf(false)
        composeRule.setContent {
            if (showWork) {
                WorkItemDialog(null, {}, { works++ })
            } else {
                EventPartDialog(
                    initial = EventPart(name = "Рычаг", price = 1.0), onDismiss = {}, onConfirm = { parts++ }, onPhotoDiscarded = {}
                )
            }
        }
        composeRule.onNodeWithText(text(R.string.save)).pressTwice()
        assertEquals(1, parts)

        showWork = true
        composeRule.waitForIdle()
        composeRule.onNode(hasText(text(R.string.work_item_name)) and hasSetTextAction()).performTextReplacement("Замена")
        composeRule.onNode(hasText(text(R.string.work_item_cost)) and hasSetTextAction()).performTextReplacement("100")
        composeRule.onNodeWithText(text(R.string.save)).pressTwice()
        assertEquals(1, works)
    }

    @Test
    fun `двойное касание удаляет одну позицию, и следующее удаление работает`() {
        val removed = mutableListOf<Int>()
        var asked by mutableStateOf<Int?>(0)
        composeRule.setContent {
            asked?.let { index -> ConfirmDeleteDialog("?", onConfirm = { removed += index }, onDismiss = { asked = null }) }
        }
        composeRule.onNodeWithText(text(R.string.delete)).pressTwice()
        assertEquals(listOf(0), removed)
        asked = 1
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(R.string.delete)).press()
        assertEquals(listOf(0, 1), removed)
    }

    @Test
    fun `двойное касание отмечает поломку один раз`() {
        val vm = mockk<PartsViewModel>(relaxed = true) {
            every { uiState } returns MutableStateFlow(
                PartsUiState(parts = listOf(StatsFixtures.part(1, today, 100.0).copy(quantity = 2)), isLoading = false)
            )
            every { actionErrors } returns ActionErrors()
        }
        composeRule.setContent { PartsScreen(1, {}, {}, { _, _ -> }, vm) }
        composeRule.onNodeWithContentDescription(text(R.string.mark_broken_dialog_title)).press()
        composeRule.onNode(hasText(text(R.string.breakdown_mileage_label)) and hasSetTextAction()).performTextReplacement("70000")
        composeRule.onNodeWithText(text(R.string.mark)).pressTwice()
        verify(exactly = 1) { vm.markPartAsBroken(any(), any(), 70_000, any()) }
    }

    // endregion
    // region BUG-195: альбомная ориентация

    @Test
    @Config(qualifiers = "ru-w640dp-h360dp-land")
    fun `сводка штрафов листается вместе со списком`() {
        val vm = mockk<FinesViewModel>(relaxed = true) {
            every { fines } returns MutableStateFlow((1L..10L).map { StatsFixtures.fine(it, today, 500.0, paid = true) })
            every { totalPaid } returns MutableStateFlow(5_000.0)
            every { totalUnpaid } returns MutableStateFlow(0.0)
            every { unpaidCount } returns MutableStateFlow(0)
            every { actionErrors } returns ActionErrors()
        }
        val tolls = mockk<TollPaymentsViewModel>(relaxed = true) { every { actionErrors } returns ActionErrors() }
        composeRule.setContent { FinesScreen(1, {}, { _, _ -> }, { _, _ -> }, vm, tolls) }
        summaryScrollsAway(R.string.fines_paid_total)
    }

    @Test
    @Config(qualifiers = "ru-w640dp-h360dp-land")
    fun `сводка расходов листается вместе со списком`() {
        val sort = ExpensesViewModel.SortType.DATE_DESC
        val vm = mockk<ExpensesViewModel>(relaxed = true) {
            every { expenses } returns MutableStateFlow(
                ExpensesViewModel.SortedExpenses(sort, (1L..10L).map { StatsFixtures.expense(it, today, 500.0) })
            )
            every { sortType } returns MutableStateFlow(sort)
            every { expensesCount } returns MutableStateFlow(10)
            every { totalCost } returns MutableStateFlow(5_000.0)
            every { averageCost } returns MutableStateFlow(500.0)
            every { actionErrors } returns ActionErrors()
        }
        composeRule.setContent { ExpensesScreen(1, {}, { _, _ -> }, {}, vm) }
        summaryScrollsAway(R.string.expenses_count)
    }

    private fun summaryScrollsAway(label: Int) {
        composeRule.onNodeWithText(text(label)).assertIsDisplayed()
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(5)
        composeRule.onNodeWithText(text(label)).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "ru-w640dp-h360dp-land")
    fun `фильтры статистики уезжают при прокрутке, вкладки остаются`() {
        val vm = mockk<StatisticsViewModel>(relaxed = true) {
            every { uiState } returns MutableStateFlow(StatisticsUiState(isLoading = false))
            every { actionErrors } returns ActionErrors()
        }
        composeRule.setContent { StatisticsScreen({}, {}, {}, {}, vm) }
        composeRule.onNodeWithText(text(R.string.statistics_exclude_accidents)).assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.statistics_exclude_accidents)).performTouchInput { swipeUp(startY = 0f, endY = -400f) }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(R.string.statistics_exclude_accidents)).assertIsNotDisplayed()
        composeRule.onNodeWithText(text(R.string.tab_repairs_stats)).assertIsDisplayed()
    }

    // endregion

    // region BUG-198, 206

    @Test
    fun `сумма жидкости, записанной штуками, в окне ТО не делится`() {
        val saved = mutableListOf<TemporaryConsumable>()
        val oil = TemporaryConsumable(
            category = "Масло в двигателе", manufacturer = null, articleNumber = null, cost = 4_000.0,
            isInstalledAtService = false, serviceCost = null, volume = 4.0, replacementIntervalMileage = 10_000,
            replacementIntervalDays = 365, notes = null, quantity = 4, consumableId = 3
        )
        composeRule.setContent { ConsumableDialog(oil, listOf(oil.category), null, {}, {}, { saved += it }, null) }
        composeRule.onNodeWithText(text(R.string.save)).press()
        assertEquals(4_000.0, saved.single().cost!!, 0.001)
        assertEquals(1, saved.single().quantity)
    }

    @Test
    fun `итог восстановления показан после перезапуска, пока его не закроют`() {
        RestoreNotice.save(context, "Не хватает фото: 3")
        var shown by mutableStateOf(true)
        composeRule.setContent { if (shown) RestoreNoticeDialog() }
        composeRule.onNodeWithText("Не хватает фото: 3").assertExists()
        shown = false
        composeRule.waitForIdle()
        shown = true
        composeRule.waitForIdle()
        composeRule.onNodeWithText(text(R.string.ok)).press()
        composeRule.onNodeWithText("Не хватает фото: 3").assertDoesNotExist()
        assertEquals(null, RestoreNotice.read(context))
    }

    // endregion
    // region BUG-207

    @Test
    fun `настройка не записалась — сообщение вместо падения`() {
        mockkStatic(WorkManager::class)
        try {
            every { WorkManager.getInstance(any()) } returns mockk(relaxed = true) {
                every { getWorkInfosForUniqueWorkFlow(any()) } returns emptyFlow()
            }
            val prefs = mockk<AppPreferences>(relaxed = true) {
                coEvery { setThemeMode(any()) } throws IOException("ENOSPC")
                coEvery { setLanguage(any()) } throws IOException("ENOSPC")
                every { oilVolumeUnit } returns flowOf()
            }
            val vm = SettingsViewModel(
                prefs, mockk(relaxed = true), mockk(relaxed = true),
                mockk(relaxed = true) { every { isConnectedFlow } returns MutableStateFlow(false) },
                mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), context
            )
            var restarted = false
            listOf({ vm.setThemeMode(ThemeMode.DARK) }, { vm.setLanguage("en") { restarted = true } }).forEach { change ->
                change()
                shadowOf(Looper.getMainLooper()).idle()
                assertEquals(UiText(R.string.error_save_failed), vm.actionErrors.message.value)
                vm.actionErrors.shown()
            }
            assertFalse("язык прежний — пересоздавать нечего", restarted)

            // BUG-252: записи приехали копией Google, отметки о правке нет — копия ставится сразу
            val scheduler = mockk<com.carlog.data.backup.BackupScheduler>(relaxed = true)
            fun enable(hasRecords: Boolean) {
                SettingsViewModel(
                    prefs, mockk(relaxed = true), scheduler,
                    mockk(relaxed = true) { every { isConnectedFlow } returns MutableStateFlow(false) },
                    mockk(relaxed = true), mockk(relaxed = true) { coEvery { hasRecords() } returns hasRecords },
                    mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), context
                ).setAutoBackupEnabled(true)
                repeat(20) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle() }
            }
            enable(hasRecords = false)
            io.mockk.verify(exactly = 0) { scheduler.notifyDataChanged() }
            enable(hasRecords = true)
            io.mockk.verify(exactly = 1) { scheduler.notifyDataChanged() }
        } finally {
            unmockkStatic(WorkManager::class)
        }
    }

    // endregion
    // region BUG-210–212

    @Test
    fun `меню темы, языка и валюты открывается у своей строки`() {
        var shown by mutableStateOf(0)
        composeRule.setContent {
            Column(Modifier.fillMaxSize()) {
                Text("верх")
                when (shown) {
                    0 -> ThemeSettingItem(ThemeMode.DARK) {}
                    1 -> LanguageSettingItem("ru") {}
                    else -> CurrencySettingItem(Currency.RUB) {}
                }
                Spacer(Modifier.height(400.dp))
            }
        }
        listOf(R.string.settings_theme, R.string.settings_language_title, R.string.settings_currency).forEachIndexed { i, title ->
            shown = i
            composeRule.waitForIdle()
            composeRule.onNodeWithText(text(title)).press()
            val windows = Shadow.extract<ShadowWindowManagerImpl>(context.getSystemService(WindowManager::class.java)).views
            val menu = windows.map { it.layoutParams as WindowManager.LayoutParams }.last { it.type != WindowManager.LayoutParams.TYPE_BASE_APPLICATION }
            assertTrue("${text(title)}: y=${menu.y}", menu.y < 200)
        }
    }

    @Test
    fun `крупный шрифт — строка срока документа видна целиком`() {
        val expiry = today.plusDays(5)
        val document = StatsFixtures.document(1, today.minusYears(1), 1.0)
            .copy(expiryDate = StatsFixtures.at(expiry), organization = "Росгосстрах")
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                Box(Modifier.width(150.dp)) {
                    DocumentCard(DocumentWithStatus("ОСАГО", document, DocumentStatus.calculateStatus(document.expiryDate))) {}
                }
            }
        }
        val card = composeRule.onNode(hasClickAction()).getUnclippedBoundsInRoot()
        val term = composeRule.onNodeWithText(context.getString(R.string.document_expires_in_days, 5), useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue("$term в $card", term.bottom <= card.bottom && term.bottom - term.top > 20.dp)
    }

    @Test
    fun `отметка «До полного» на узком экране не сжимается`() {
        val fill = StatsFixtures.refueling(1, today, 1_000.0).copy(fuelType = "Пропан-бутан", isFullTank = true)
        val vm = mockk<RefuelingsViewModel>(relaxed = true) {
            every { car } returns MutableStateFlow(StatsFixtures.car())
            every { refuelings } returns MutableStateFlow(listOf(fill))
            every { totalCost } returns MutableStateFlow(1_000.0)
            every { totalLiters } returns MutableStateFlow(40.0)
            every { consumption } returns MutableStateFlow(emptyList())
            every { consumptionSince } returns MutableStateFlow(null)
            every { segments } returns MutableStateFlow(emptyMap())
            every { actionErrors } returns ActionErrors()
        }
        // Буква у Robolectric шириной в пиксель: чтобы строке стало тесно, сжимаем отступы
        var width by mutableStateOf(400)
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(0.25f)) {
                Box(Modifier.width(width.dp)) { RefuelingsScreen(1, {}, { _, _ -> }, vm) }
            }
        }
        fun badgeWidth(dp: Int): Int {
            width = dp
            composeRule.waitForIdle()
            return composeRule.onNodeWithText(text(R.string.refueling_full_badge), useUnmergedTree = true)
                .fetchSemanticsNode().size.width
        }
        val natural = badgeWidth(400)
        for (dp in 392 downTo 240 step 8) assertEquals("ширина $dp", natural, badgeWidth(dp))
    }

    // endregion
}
