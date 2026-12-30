package com.carlog.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.domain.model.Fine
import com.carlog.presentation.screens.breakdowns.InfoRow
import com.carlog.presentation.screens.fines.FinesScreen
import com.carlog.presentation.screens.fines.FinesViewModel
import com.carlog.presentation.screens.info.AppInfoScreen
import com.carlog.presentation.screens.info.AppInfoViewModel
import com.carlog.util.keepAppLocale
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Locale

/** Экранные части багов повторной проверки: BUG-077, 081, 082, 083 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "w360dp-h640dp")
class AuditBugsUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun text(id: Int) = composeRule.activity.getString(id)

    @Test
    fun `корзинка последнего штрафа не под кнопкой «+»`() {
        val fines = (1L..12L).map { Fine(id = it, carId = 1, date = 0, amount = 500.0, violationType = "Другое") }
        val vm = mockk<FinesViewModel>(relaxed = true) {
            every { this@mockk.fines } returns MutableStateFlow(fines)
            every { totalPaid } returns MutableStateFlow(0.0)
            every { totalUnpaid } returns MutableStateFlow(0.0)
            every { unpaidCount } returns MutableStateFlow(0)
            every { actionErrors } returns com.carlog.presentation.components.ActionErrors()
        }
        val tolls = mockk<com.carlog.presentation.screens.fines.TollPaymentsViewModel>(relaxed = true) {
            every { actionErrors } returns com.carlog.presentation.components.ActionErrors()
        }
        composeRule.setContent { FinesScreen(1, {}, { _, _ -> }, { _, _ -> }, vm, tolls) }
        val list = composeRule.onNode(hasScrollToIndexAction())
        list.performScrollToIndex(fines.lastIndex)
        list.performTouchInput { swipeUp() }
        composeRule.waitForIdle()

        val bin = composeRule.onAllNodesWithContentDescription(text(R.string.delete)).onLast().getUnclippedBoundsInRoot()
        val fab = composeRule.onNode(hasContentDescription(text(R.string.add))).getUnclippedBoundsInRoot()
        assertTrue("корзинка до ${bin.bottom}, кнопка с ${fab.top}", bin.bottom <= fab.top)
    }

    @Test
    fun `первый запуск — системная «Назад» завершает справку, а не приложение`() {
        var left = 0
        val vm = mockk<AppInfoViewModel>(relaxed = true)
        composeRule.setContent { AppInfoScreen(onNavigateBack = { left++ }, isFirstTime = true, viewModel = vm) }
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()

        assertEquals(1, left)
        coVerify(exactly = 1) { vm.completeFirstLaunch() }
        assertEquals(false, composeRule.activity.isFinishing)
    }

    @Test
    fun `длинное название оставляет место цене, а длинное значение — подписи`() {
        // Robolectric считает символ за ~1dp: чтобы строка не помещалась, она должна быть очень длинной
        val long = "Очень длинное название запчасти ".repeat(30).trim()
        composeRule.setContent {
            androidx.compose.foundation.layout.Column(Modifier.width(300.dp)) {
                InfoRow(label = long, value = "12 500 ₽")
                InfoRow(label = "Название", value = "$long!")
            }
        }
        fun width(s: String) = composeRule.onNodeWithText(s).getUnclippedBoundsInRoot().let { it.right - it.left }
        fun right(s: String) = composeRule.onNodeWithText(s).getUnclippedBoundsInRoot().right
        assertTrue("цена видна: ${width("12 500 ₽")}", width("12 500 ₽") >= 8.dp)
        assertTrue(right("12 500 ₽") <= 301.dp)
        assertTrue("подпись видна: ${width("Название")}", width("Название") >= 100.dp)
    }

    @Test
    fun `язык форматов возвращается к языку приложения`() {
        val before = Locale.getDefault()
        try {
            val app = composeRule.activity.application
            app.getSharedPreferences("app_settings", Context.MODE_PRIVATE).edit().putString("language", "ru").commit()
            Locale.setDefault(Locale.US)
            app.keepAppLocale()
            assertEquals("ru", Locale.getDefault().language)

            Locale.setDefault(Locale.US)
            app.onConfigurationChanged(Configuration())
            assertEquals("ru", Locale.getDefault().language)
        } finally {
            Locale.setDefault(before)
        }
    }
}
