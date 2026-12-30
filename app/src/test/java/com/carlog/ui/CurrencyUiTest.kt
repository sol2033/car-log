package com.carlog.ui

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.carlog.R
import com.carlog.data.preferences.Currency
import com.carlog.presentation.util.LocalCurrency
import com.carlog.util.formatCurrency
import com.carlog.util.moneyLabel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** BUG-256, 257: валюта из настроек и разряды в суммах и пробеге — везде одинаково */
@RunWith(RobolectricTestRunner::class)
class CurrencyUiTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `подписи и суммы показывают выбранную валюту`() {
        composeRule.setContent {
            CompositionLocalProvider(LocalCurrency provides Currency.EUR) {
                Text(moneyLabel(R.string.cost_rub))
                Text(formatCurrency(36_000.0))
            }
        }
        composeRule.onNodeWithText(formatCurrency(36_000.0, Currency.EUR)).assertIsDisplayed()
        composeRule.onNodeWithText("(€)", substring = true).assertIsDisplayed()
        composeRule.onAllNodesWithText("₽", substring = true).fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }

    @Test
    fun `пробег в подписях — с разрядами`() {
        val text = ApplicationProvider.getApplicationContext<Context>().getString(R.string.used_km, 85_100)
        assertEquals(text, false, text.contains("85100"))
    }
}
