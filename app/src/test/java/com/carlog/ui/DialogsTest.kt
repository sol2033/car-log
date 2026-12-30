package com.carlog.ui

import com.carlog.util.ConsumableStatus
import com.carlog.presentation.screens.consumables.ConsumableDetailViewModel
import com.carlog.presentation.screens.consumables.ConsumableDetailUiState
import com.carlog.presentation.screens.consumables.ConsumableDetailScreen
import androidx.compose.ui.test.performTextReplacement
import kotlinx.coroutines.flow.MutableStateFlow
import io.mockk.verify
import io.mockk.mockk
import io.mockk.every
import java.time.LocalDate
import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.presentation.components.EventPart
import com.carlog.presentation.components.EventPartDialog
import com.carlog.presentation.screens.consumables.OilLevelDropDialog
import com.carlog.presentation.screens.consumables.OilTopUpDialog
import com.carlog.presentation.screens.statistics.StatsFixtures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Окна поверх форм: вложения (BUG-027, BUG-030) и прокрутка (BUG-029) */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class DialogsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private fun text(id: Int) = app.getString(id)

    private val uri = Uri.parse("content://test/doc.pdf")
    private val discarded = mutableListOf<String>()
    private var confirmed: EventPart? = null

    /** Системный выбор файла: сразу возвращает [uri] */
    private val picker = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?
            ) {
                dispatchResult(requestCode, listOf(uri))
            }
        }
    }

    private fun openPart(initial: EventPart?) = composeRule.setContent {
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
            EventPartDialog(
                initial = initial, onDismiss = {}, onConfirm = { confirmed = it },
                onPhotoDiscarded = { discarded += it }
            )
        }
    }

    private fun pickPdf() {
        composeRule.onNodeWithContentDescription(text(R.string.attachment_add)).press()
        composeRule.onNodeWithText(text(R.string.attachment_source_pdf)).press()
    }

    /** Нажатие без координат: окно на тестовом экране крохотное, и касание мажет */
    private fun SemanticsNodeInteraction.press() = performSemanticsAction(SemanticsActions.OnClick)

    private fun waitForPdf() = composeRule.waitUntil(5_000) {
        composeRule.onAllNodesWithText(text(R.string.attachment_pdf), useUnmergedTree = true)
            .fetchSemanticsNodes().isNotEmpty()
    }

    @Test
    fun `закрыли окно без сохранения — добавленный файл отдан на удаление`() {
        shadowOf(app.contentResolver).registerInputStream(uri, "%PDF".byteInputStream())
        openPart(EventPart(name = "Рычаг", price = 1.0))
        pickPdf()
        waitForPdf()

        composeRule.onNodeWithText(text(R.string.cancel)).press()

        assertEquals(1, discarded.size)
        assertTrue(File(discarded.single()).exists())
    }

    @Test
    fun `сохранили — файл остаётся у позиции`() {
        shadowOf(app.contentResolver).registerInputStream(uri, "%PDF".byteInputStream())
        openPart(EventPart(name = "Рычаг", price = 1.0))
        pickPdf()
        waitForPdf()

        composeRule.onNodeWithText(text(R.string.save)).press()

        assertEquals(1, confirmed!!.photosPaths.size)
        assertEquals(emptyList<String>(), discarded)
    }

    @Test
    fun `убрали фото позиции и передумали — фото не удаляется`() {
        openPart(EventPart(name = "Рычаг", price = 1.0, photosPaths = listOf("/files/old.pdf")))
        composeRule.onNodeWithContentDescription(text(R.string.delete)).press()

        composeRule.onNodeWithText(text(R.string.cancel)).press()

        assertEquals(emptyList<String>(), discarded)
    }

    @Test
    fun `файл не скопировался — об этом сказано`() {
        shadowOf(app.contentResolver).registerInputStream(uri, object : InputStream() {
            override fun read(): Int {
                // Копирование не успевает закончиться сразу — ответ приходит из фонового потока
                Thread.sleep(200)
                throw IOException("нет места")
            }
        })
        openPart(EventPart(name = "Рычаг", price = 1.0))
        pickPdf()

        composeRule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            ShadowToast.getTextOfLatestToast() == text(R.string.attachment_save_failed)
        }
    }

    private fun openLarge(content: @Composable () -> Unit) = composeRule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f), content = content)
    }

    @Test
    fun `до последнего поля долива можно докрутить при крупном шрифте`() {
        openLarge { OilTopUpDialog(existing = null, defaultMileage = 1, onDismiss = {}, onSave = { _, _, _, _ -> }) }
        composeRule.onNodeWithText(text(R.string.oil_top_up_cost_label)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `окно уровня масла прокручивается`() {
        openLarge {
            OilLevelDropDialog(null, null, StatsFixtures.car(), "OK", onDismiss = {}, onConfirm = { _, _ -> })
        }
        composeRule.onNodeWithText(text(R.string.oil_level_drop_dipstick)).performScrollTo().assertIsDisplayed()
    }

    /** BUG-037: неверная сумма молча терялась, минус сохранялся как есть */
    @Test
    fun `замена на такой же с неверной суммой не выполняется`() {
        val consumable = StatsFixtures.consumable(1, LocalDate.of(2025, 5, 1), 700.0)
        val viewModel = mockk<ConsumableDetailViewModel>(relaxed = true) {
            every { uiState } returns MutableStateFlow(
                ConsumableDetailUiState.Success(
                    consumable, ConsumableStatus.StatusInfo(ConsumableStatus.Status.NORMAL, 0f, null, null),
                    100_000, StatsFixtures.car()
                )
            )
            every { showReplaceSameDialog } returns MutableStateFlow(true)
            every { showReplaceDialog } returns MutableStateFlow(false)
            every { showDeleteDialog } returns MutableStateFlow(false)
            every { actionError } returns MutableStateFlow(null)
        }
        composeRule.setContent {
            ConsumableDetailScreen(1, 1, {}, { _, _ -> }, { _, _ -> }, viewModel = viewModel)
        }
        composeRule.onNodeWithText(text(R.string.consumable_cost_label)).performTextReplacement("-5")

        composeRule.onNodeWithText(text(R.string.replace_button)).press()

        verify(exactly = 0) { viewModel.replaceSameConsumable(any(), any(), any(), any(), any(), any(), any()) }
    }
}
