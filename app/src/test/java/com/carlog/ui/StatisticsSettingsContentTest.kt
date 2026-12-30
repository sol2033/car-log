package com.carlog.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.domain.model.CostCategory
import com.carlog.domain.model.RepairsAccumulation
import com.carlog.domain.model.RepairsChartUnit
import com.carlog.domain.model.RepairsScope
import com.carlog.domain.model.StatisticsBlock
import com.carlog.domain.model.StatisticsSettings
import com.carlog.domain.model.StatisticsTab
import com.carlog.presentation.screens.statistics.StatisticsSettingsContent
import com.carlog.presentation.theme.CarLogTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Окно «Настроить» статистики: разделы свёрнуты, но до каждой настройки можно добраться */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class, qualifiers = "ru-w400dp-h850dp-xhdpi")
class StatisticsSettingsContentTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun text(id: Int, vararg args: Any) =
        if (args.isEmpty()) context.getString(id) else context.getString(id, *args)
    private fun node(id: Int, vararg args: Any) = composeRule.onNodeWithText(text(id, *args))
    private fun click(id: Int) {
        node(id).performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    private var settings by mutableStateOf(StatisticsSettings())

    private fun open(tab: StatisticsTab = StatisticsTab.GENERAL) {
        composeRule.setContent {
            CarLogTheme(darkTheme = false) {
                Surface {
                    StatisticsSettingsContent(
                        settings = settings,
                        initialTab = tab,
                        onBlockVisibleChange = { block, visible ->
                            settings = settings.copy(
                                hiddenBlocks = if (visible) settings.hiddenBlocks - block else settings.hiddenBlocks + block
                            )
                        },
                        onRepairsUnitChange = { settings = settings.copy(repairsUnit = it) },
                        onRepairsAccumulationChange = { settings = settings.copy(repairsAccumulation = it) },
                        onRepairsScopeChange = { settings = settings.copy(repairsScope = it) },
                        onUpkeepCategoryChange = { category, included ->
                            settings = settings.copy(
                                upkeepExcludedCategories = if (included) settings.upkeepExcludedCategories - category
                                else settings.upkeepExcludedCategories + category
                            )
                        },
                        onFullTankTrackingChange = { settings = settings.copy(fullTankTracking = it) }
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `с «Общего» все разделы свёрнуты и помещаются без прокрутки`() {
        open()

        listOf(
            R.string.tab_ownership, R.string.tab_comparison, R.string.tab_fuel,
            R.string.tab_repairs_stats, R.string.tab_other_expenses, R.string.tab_consumables
        ).forEach { node(it).assertIsDisplayed() }
        node(R.string.stats_upkeep_title).assertDoesNotExist()
    }

    @Test
    fun `раздел текущей вкладки раскрыт сразу, другой его сворачивает`() {
        open(StatisticsTab.OWNERSHIP)
        node(R.string.stats_upkeep_title).assertIsDisplayed()

        click(R.string.tab_comparison)

        node(R.string.stats_seasonality_title).assertIsDisplayed()
        node(R.string.stats_upkeep_title).assertDoesNotExist()
    }

    /** Ни один блок не потерялся при переделке */
    @Test
    fun `каждый блок выключается, и подпись раздела это показывает`() {
        open()
        click(R.string.stats_block_expenses_overview)
        click(R.string.stats_block_consumables_overview)

        click(R.string.tab_repairs_stats)
        click(R.string.stats_block_repairs_overview)
        node(R.string.stats_customize_some_blocks, 1, 2).assertExists()
        click(R.string.stats_top_parts_title)
        node(R.string.stats_customize_tab_hidden).assertExists()

        click(R.string.tab_comparison)
        listOf(R.string.stats_period_comparison_title, R.string.stats_seasonality_title).forEach { click(it) }

        click(R.string.tab_ownership)
        listOf(
            R.string.stats_price_share_title, R.string.stats_upkeep_title, R.string.stats_market_title,
            R.string.stats_value_history_title, R.string.stats_repairs_cumulative_title, R.string.stats_cost_per_1000_title
        ).forEach { click(it) }

        assertEquals(StatisticsBlock.entries.toSet(), settings.hiddenBlocks)
    }

    @Test
    fun `состав содержания выбирается внутри блока`() {
        open(StatisticsTab.OWNERSHIP)

        composeRule.onNodeWithText("Не учитываются", substring = true).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("ДТП").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(emptySet<CostCategory>(), settings.upkeepExcludedCategories)
        node(R.string.stats_customize_upkeep_all).assertExists()
    }

    @Test
    fun `все параметры графика ремонтов на месте`() {
        open(StatisticsTab.OWNERSHIP)

        composeRule.onNodeWithText("·", substring = true).performScrollTo().performClick()
        composeRule.waitForIdle()
        click(R.string.stats_repairs_scope_with_maintenance)
        click(R.string.stats_repairs_unit_percent)
        click(R.string.stats_repairs_accumulation_reset)

        assertEquals(RepairsScope.REPAIRS_AND_MAINTENANCE, settings.repairsScope)
        assertEquals(RepairsChartUnit.PERCENT_OF_PRICE, settings.repairsUnit)
        assertEquals(RepairsAccumulation.RESET_EACH_YEAR, settings.repairsAccumulation)
    }

    @Test
    fun `учёт полного бака переключается в «Топливе»`() {
        open(StatisticsTab.FUEL)
        node(R.string.stats_full_tank_option).assertIsOn()

        click(R.string.stats_full_tank_option)

        assertFalse(settings.fullTankTracking)
        node(R.string.stats_full_tank_option).assertIsOff()
        node(R.string.stats_customize_full_tank_off).assertExists()
    }
}
