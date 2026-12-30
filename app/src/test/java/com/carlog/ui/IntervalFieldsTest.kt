package com.carlog.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.data.preferences.ConsumablePreferences
import com.carlog.domain.model.ConsumableSettingsRules
import com.carlog.presentation.components.IntervalFields
import com.carlog.presentation.screens.consumables.ConsumableSettingsViewModel
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Переключатели интервалов: общие для настроек, формы расходника и окна ТО */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class IntervalFieldsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun text(id: Int) = context.getString(id)
    private val cabin = "Фильтр салонный"

    private var category by mutableStateOf(cabin)
    private var mileage by mutableStateOf("12000")
    private var days by mutableStateOf("180")

    private fun open() = composeRule.setContent {
        IntervalFields(category, mileage, days, { mileage = it }, { days = it })
    }

    private fun byMileage() = composeRule.onNodeWithText(text(R.string.by_mileage))
    private fun field() = composeRule.onNodeWithText(text(R.string.mileage_interval_km))

    @Test
    fun `выключенный интервал пуст, включённый обратно помнит число`() {
        open()
        byMileage().assertIsOn().performClick()
        byMileage().assertIsOff()
        field().assertDoesNotExist()
        assertEquals("" to "180", mileage to days)

        byMileage().performClick()
        assertEquals("12000", mileage)
    }

    @Test
    fun `стёртое число не прячет поле, а новая категория без интервала — выключена`() {
        open()
        field().performTextReplacement("")
        field().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.interval_empty_hint)).assertIsDisplayed()

        field().performTextReplacement("9000")
        composeRule.runOnIdle { category = "Аккумулятор"; mileage = "" }
        byMileage().assertIsOff()
        byMileage().performClick()
        assertEquals("числа прежней категории не возвращаются", "", mileage)
        field().assertIsDisplayed()
    }

    @Test
    fun `включение без прежнего числа подставляет умолчание категории`() {
        mileage = ""
        open()
        byMileage().assertIsOff().performClick()
        assertEquals("15000", mileage)
    }

    @Test
    fun `выключенный в настройках интервал сохраняется выключенным`() {
        val preferences = mockk<ConsumablePreferences>(relaxed = true) {
            every { selectedCategories(any()) } returns flowOf(emptySet())
            every { getIntervalMileage(any()) } returns flowOf(null)
            every { getIntervalDays(any()) } returns flowOf(null)
            every { getVolume(any()) } returns flowOf(null)
        }
        val vm = ConsumableSettingsViewModel(preferences, mockk(relaxed = true), mockk(relaxed = true), SavedStateHandle(mapOf("carId" to 1L)))
        composeRule.waitForIdle()
        vm.updateIntervalMileage(cabin, "")
        vm.updateIntervalDays(cabin, "180")
        vm.saveSettings()
        composeRule.waitUntil(5_000) { vm.state.value.isSaved }

        assertTrue(vm.state.value.error == null)
        coVerify { preferences.saveIntervalMileage(cabin, ConsumableSettingsRules.INTERVAL_OFF) }
        coVerify { preferences.saveIntervalDays(cabin, 180) }
    }
}
