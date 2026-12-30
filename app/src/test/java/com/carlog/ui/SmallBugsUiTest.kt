package com.carlog.ui

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Parcel
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.data.preferences.ConsumablePreferences
import com.carlog.data.reminders.ReminderTexts
import com.carlog.domain.model.CarDocument
import com.carlog.domain.model.DocumentTypes
import com.carlog.domain.model.ReminderRules
import com.carlog.presentation.components.ActionErrorToast
import com.carlog.presentation.components.ActionErrors
import com.carlog.presentation.screens.car.AddCarViewModel
import com.carlog.presentation.screens.cardetail.CarDetailViewModel
import com.carlog.presentation.screens.consumables.ConsumableDetailContent
import com.carlog.presentation.screens.consumables.ConsumableDetailViewModel
import com.carlog.presentation.screens.consumables.ConsumableSettingsViewModel
import com.carlog.presentation.screens.documents.DocumentDetailScreen
import com.carlog.presentation.screens.documents.DocumentDetailViewModel
import com.carlog.presentation.screens.parts.PartDetailScreen
import com.carlog.presentation.screens.parts.PartDetailUiState
import com.carlog.presentation.screens.parts.PartDetailViewModel
import com.carlog.presentation.screens.report.ReportExportViewModel
import com.carlog.presentation.screens.report.ReportFormat
import com.carlog.presentation.screens.report.ReportRangeMode
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.util.ConsumableStatus
import com.carlog.util.FileHelper
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowToast
import java.time.LocalDate

/** Экраны и Android-части повторной проверки: BUG-089, 101, 109, 110, 111, 114, 115, 116, 118 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h2000dp")
class SmallBugsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val day = LocalDate.of(2025, 5, 1)

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Suppress("RestrictedApi")
    private fun SavedStateHandle.afterProcessDeath(): SavedStateHandle {
        val parcel = Parcel.obtain()
        parcel.writeBundle(savedStateProvider().saveState())
        parcel.setDataPosition(0)
        val restored: Bundle = parcel.readBundle(SavedStateHandle::class.java.classLoader)!!
        parcel.recycle()
        return SavedStateHandle.createHandle(restored, null)
    }

    @Test
    fun `вопрос о новой запчасти закрыли — поломка всё равно отмечена`() {
        val part = StatsFixtures.part(1, day, 3_000.0)
        val vm = mockk<PartDetailViewModel>(relaxed = true) {
            every { uiState } returns MutableStateFlow(PartDetailUiState.Success(part))
            every { showDeleteDialog } returns MutableStateFlow(false)
            every { showMarkBrokenDialog } returns MutableStateFlow(false)
            every { showReplacePartDialog } returns MutableStateFlow(true)
            every { actionErrors } returns ActionErrors()
            every { currentCarMileage } returns MutableStateFlow(70_000)
        }
        composeRule.setContent { PartDetailScreen(1, 1, {}, { _, _ -> }, {}, vm) }
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            (ShadowDialog.getLatestDialog() as androidx.activity.ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()

        verify(exactly = 1) { vm.markPartAsBroken(part, any(), any(), any(), any()) }
    }

    @Test
    fun `сбой действия показан сообщением один раз`() {
        val errors = ActionErrors()
        composeRule.setContent { ActionErrorToast(errors) }
        errors.launch(CoroutineScope(Dispatchers.Main), R.string.error_deleting) { error("database is locked") }
        composeRule.waitForIdle()

        assertEquals(context.getString(R.string.error_deleting), ShadowToast.getTextOfLatestToast())
        assertEquals(null, errors.message.value)
    }

    @Test
    fun `цена документа — в общем формате`() {
        val document = StatsFixtures.document(1, LocalDate.now(), 12_500.0)
        val vm = mockk<DocumentDetailViewModel>(relaxed = true) {
            every { this@mockk.document } returns MutableStateFlow<CarDocument?>(document)
            every { deleteSuccess } returns MutableStateFlow(false)
            every { actionErrors } returns ActionErrors()
        }
        composeRule.setContent { DocumentDetailScreen(onNavigateBack = {}, onNavigateToEdit = { _, _ -> }, onNavigateToRenew = { _, _ -> }, carId = 1, viewModel = vm) }
        composeRule.onNodeWithText(com.carlog.util.formatCurrency(12_500.0, com.carlog.data.preferences.Currency.RUB))
            .assertExists()
    }

    /** BUG-287: в списке событие «по гарантии», а на его экране — «0,00 ₽» */
    /** BUG-294: до загрузки машины в окне мелькали лишние категории, а отметка в этот миг терялась */
    @Test
    fun `первая настройка расходников ждёт загрузки машины`() {
        val settings = MutableStateFlow(
            com.carlog.presentation.screens.consumables.ConsumableSettingsState(additionalCategories = listOf("Свечи зажигания"), isLoading = true)
        )
        val vm = mockk<com.carlog.presentation.screens.consumables.ConsumableSettingsViewModel>(relaxed = true) { every { state } returns settings }
        composeRule.setContent { com.carlog.presentation.screens.consumables.FirstLaunchDialog({}, vm) }
        composeRule.onNodeWithText(context.getString(R.string.stored_spark_plugs)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.start)).assertIsNotEnabled()

        settings.value = settings.value.copy(isLoading = false)
        composeRule.onNodeWithText(context.getString(R.string.stored_spark_plugs)).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.start)).assertIsEnabled()
    }

    @Test
    fun `гарантийная работа на экране события — без нулевой суммы`() {
        val event = StatsFixtures.breakdown(1, day, 0.0, serviceCost = 0.0).copy(isWarrantyRepair = true)
        val vm = mockk<com.carlog.presentation.screens.breakdowns.BreakdownDetailViewModel>(relaxed = true) {
            every { uiState } returns MutableStateFlow(com.carlog.presentation.screens.breakdowns.BreakdownDetailUiState.Success(event))
            every { actionErrors } returns com.carlog.presentation.components.ActionErrors()
            every { showDeleteDialog } returns MutableStateFlow(false)
        }
        composeRule.setContent {
            com.carlog.presentation.screens.breakdowns.BreakdownDetailScreen(1, 1, {}, { _, _ -> }, vm)
        }
        composeRule.onNodeWithText(context.getString(R.string.warranty_repair_value)).assertExists()
    }

    @Test
    fun `просроченный расходник — превышение, а не минус`() {
        val consumable = StatsFixtures.consumable(1, day, 500.0).copy(isActive = true)
        val status = ConsumableStatus.StatusInfo(
            status = ConsumableStatus.Status.CRITICAL, progressPercent = 1f, remainingMileage = -500, remainingDays = -3
        )
        composeRule.setContent { ConsumableDetailContent(consumable, status, 80_000, {}) }
        composeRule.onNodeWithText(
            context.getString(R.string.interval_exceeded_mileage, context.getString(R.string.value_km, 500))
        ).assertIsDisplayed()
        composeRule.onNodeWithText(
            context.getString(R.string.date_exceeded, context.getString(R.string.value_days, 3))
        ).assertIsDisplayed()
    }

    @Test
    fun `оценка стоимости переживает выгрузку процесса`() {
        val handle = SavedStateHandle()
        val stored = StatsFixtures.valuation(4, day, 800_000.0)
        val vm = CarDetailViewModel(mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), handle)
        vm.editValuation(stored)
        vm.updateValuationForm { it.copy(ownEstimate = "790000") }

        val restored = CarDetailViewModel(mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            handle.afterProcessDeath()).valuationForm.value
        assertEquals("790000", restored?.ownEstimate)
        assertEquals("правка остаётся правкой", stored, restored?.original)
    }

    @Test
    fun `окно «Заменить на такой же» остаётся открытым`() {
        val handle = SavedStateHandle(mapOf("carId" to 1L, "consumableId" to 2L))
        fun vm(h: SavedStateHandle) = ConsumableDetailViewModel(
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), h
        )
        vm(handle).showReplaceSameDialog()
        assertTrue(vm(handle.afterProcessDeath()).showReplaceSameDialog.value)
    }

    @Test
    fun `настройки расходников и параметры отчёта переживают выгрузку`() {
        val preferences = mockk<ConsumablePreferences>(relaxed = true) {
            every { selectedCategories(any()) } returns flowOf(emptySet())
            every { getIntervalMileage(any()) } returns flowOf(null)
            every { getIntervalDays(any()) } returns flowOf(null)
            every { getVolume(any()) } returns flowOf(null)
        }
        val settingsHandle = SavedStateHandle(mapOf("carId" to 1L))
        ConsumableSettingsViewModel(preferences, mockk(relaxed = true), mockk(relaxed = true), settingsHandle).updateIntervalMileage("Масло в двигателе", "7777")
        assertEquals("7777", ConsumableSettingsViewModel(preferences, mockk(relaxed = true), mockk(relaxed = true), settingsHandle.afterProcessDeath())
            .getInterval("Масло в двигателе").first)

        val reportHandle = SavedStateHandle(mapOf("carId" to 1L))
        fun report(h: SavedStateHandle) = ReportExportViewModel(
            context, mockk(relaxed = true) { every { getCarById(1) } returns flowOf(StatsFixtures.car()) },
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), Dispatchers.Main, h
        )
        report(reportHandle).apply {
            setRangeMode(ReportRangeMode.MILEAGE); setMileageFrom("51000"); setFormat(ReportFormat.DOCX)
        }
        val restored = report(reportHandle.afterProcessDeath()).state.value
        assertEquals(ReportRangeMode.MILEAGE, restored.rangeMode)
        assertEquals("51000", restored.mileageFrom)
        assertEquals(ReportFormat.DOCX, restored.format)
        assertEquals("машина прочитана заново", 1L, restored.car?.id)
    }

    @Test
    fun `обложкой после черновика становится фото, а не PDF`() {
        val pdf = java.io.File(context.filesDir, "documents/DOC_1.pdf").apply { parentFile?.mkdirs(); writeText("pdf") }
        val photo = java.io.File(context.filesDir, "photos/IMG_1.jpg").apply { parentFile?.mkdirs(); writeText("jpg") }
        val lost = java.io.File(context.filesDir, "photos/IMG_0.jpg").apply { writeText("jpg") }
        val handle = SavedStateHandle()
        fun vm(h: SavedStateHandle) = AddCarViewModel(mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true) { every { oilConsumptionEnabled } returns flowOf(false) }, h)
        vm(handle).apply { listOf(lost, pdf, photo).forEach { addPhoto(it.path) }; setMainPhoto(lost.path) }
        lost.delete()

        assertEquals(photo.path, vm(handle.afterProcessDeath()).state.value.mainPhotoPath)
    }

    @Test
    fun `прозрачный PNG ложится на белый фон`() {
        // Пикселей без нативной графики нет (на Windows её не бывает) — смотрим, что и в каком порядке нарисовано
        val transparent = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        val drawn = shadowOf(FileHelper.onWhite(transparent)).description
        val background = drawn.indexOf("draw color ${Color.WHITE}")
        assertTrue(drawn, background >= 0 && drawn.indexOf("Bitmap (", background) > background)

        val opaque = Bitmap.createBitmap(40, 40, Bitmap.Config.RGB_565).apply { setHasAlpha(false) }
        assertTrue("непрозрачный не копируется", FileHelper.onWhite(opaque) === opaque)
    }

    @Test
    fun `налог начислен, а страховка истекла`() {
        fun line(title: String, days: Int) = ReminderTexts.line(context, ReminderRules.Reminder(
            "k", 1, ReminderRules.Kind.DOCUMENT, title, ReminderRules.Stage.DUE, days, day
        ))
        fun label(id: Int) = context.getString(id)
        assertEquals(context.getString(R.string.reminder_tax_accrued, label(R.string.stored_vehicle_tax)), line(DocumentTypes.VEHICLE_TAX, -1))
        assertEquals(context.getString(R.string.reminder_tax_today, label(R.string.stored_vehicle_tax)), line(DocumentTypes.VEHICLE_TAX, 0))
        assertTrue(line(DocumentTypes.OSAGO, -1).endsWith(context.getString(R.string.reminder_document_expired, "")))
    }
}
