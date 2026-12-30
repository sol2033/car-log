package com.carlog.presentation.screens.statistics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.carlog.R
import com.carlog.domain.model.*

/**
 * «Настроить» (1.5.0): какие блоки статистики показывать для этой машины и как их считать.
 * «Общая» и «Топливо» — основа, их не выключить.
 *
 * Окно — короткий список разделов по вкладкам статистики: у каждого в подписи видно, что
 * выбрано сейчас, а сами настройки раскрываются по нажатию. Раскрыт один раздел за раз, иначе
 * список снова становится простынёй.
 *
 * @param initialTab вкладка, с которой открыли окно, — её раздел раскрыт сразу
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatisticsSettingsSheet(
    settings: StatisticsSettings,
    initialTab: StatisticsTab,
    onBlockVisibleChange: (StatisticsBlock, Boolean) -> Unit,
    onRepairsUnitChange: (RepairsChartUnit) -> Unit,
    onRepairsAccumulationChange: (RepairsAccumulation) -> Unit,
    onRepairsScopeChange: (RepairsScope) -> Unit,
    onUpkeepCategoryChange: (CostCategory, Boolean) -> Unit,
    onFullTankTrackingChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // Сразу на всю высоту содержимого: иначе раскрытый раздел уходил бы под край экрана
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        StatisticsSettingsContent(
            settings = settings,
            initialTab = initialTab,
            onBlockVisibleChange = onBlockVisibleChange,
            onRepairsUnitChange = onRepairsUnitChange,
            onRepairsAccumulationChange = onRepairsAccumulationChange,
            onRepairsScopeChange = onRepairsScopeChange,
            onUpkeepCategoryChange = onUpkeepCategoryChange,
            onFullTankTrackingChange = onFullTankTrackingChange
        )
    }
}

/** Содержимое окна отдельно от самого окна — чтобы проверять его тестом */
@Composable
internal fun StatisticsSettingsContent(
    settings: StatisticsSettings,
    initialTab: StatisticsTab,
    onBlockVisibleChange: (StatisticsBlock, Boolean) -> Unit,
    onRepairsUnitChange: (RepairsChartUnit) -> Unit,
    onRepairsAccumulationChange: (RepairsAccumulation) -> Unit,
    onRepairsScopeChange: (RepairsScope) -> Unit,
    onUpkeepCategoryChange: (CostCategory, Boolean) -> Unit,
    onFullTankTrackingChange: (Boolean) -> Unit
) {
    var openTab by rememberSaveable { mutableStateOf<StatisticsTab?>(initialTab) }
    var openBlock by rememberSaveable { mutableStateOf<StatisticsBlock?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 32.dp)
    ) {
        Text(
            text = stringResource(R.string.stats_customize_title),
            style = MaterialTheme.typography.titleLarge
        )
        Text(
            text = stringResource(R.string.stats_customize_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
        )

        // У «Общего» настроек нет — раздела тоже
        StatisticsTab.entries.filter { it != StatisticsTab.GENERAL }.forEach { tab ->
            val blocks = StatisticsBlock.entries.filter { it.tab == tab }
            HorizontalDivider()

            // Один блок на вкладке — раскрывать нечего, переключатель сразу в строке раздела
            if (blocks.size == 1) {
                val block = blocks.single()
                SwitchRow(
                    title = stringResource(tab.sectionTitleRes),
                    subtitle = stringResource(block.titleRes),
                    titleStyle = MaterialTheme.typography.titleMedium,
                    checked = settings.isVisible(block),
                    onCheckedChange = { onBlockVisibleChange(block, it) }
                )
                return@forEach
            }

            val expanded = openTab == tab
            ExpandableRow(
                title = stringResource(tab.sectionTitleRes),
                subtitle = sectionSummary(tab, blocks, settings),
                expanded = expanded,
                onClick = {
                    openTab = if (expanded) null else tab
                    openBlock = null
                }
            )
            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(start = 12.dp, bottom = 8.dp)) {
                    if (tab == StatisticsTab.FUEL) {
                        SwitchRow(
                            title = stringResource(R.string.stats_full_tank_option),
                            subtitle = stringResource(R.string.stats_full_tank_option_hint),
                            checked = settings.fullTankTracking,
                            onCheckedChange = onFullTankTrackingChange
                        )
                    }
                    blocks.forEach { block ->
                        SwitchRow(
                            title = stringResource(block.titleRes),
                            checked = settings.isVisible(block),
                            onCheckedChange = { onBlockVisibleChange(block, it) }
                        )
                        // Настройки скрытого блока ни на что не влияют — не показываем
                        val summary = blockOptionsSummary(block, settings)
                        if (summary != null && settings.isVisible(block)) {
                            BlockOptions(
                                summary = summary,
                                expanded = openBlock == block,
                                onToggle = { openBlock = if (openBlock == block) null else block }
                            ) {
                                if (block == StatisticsBlock.UPKEEP) {
                                    UpkeepCategoryOptions(settings, onUpkeepCategoryChange)
                                } else {
                                    RepairsChartOptions(
                                        settings = settings,
                                        onUnitChange = onRepairsUnitChange,
                                        onAccumulationChange = onRepairsAccumulationChange,
                                        onScopeChange = onRepairsScopeChange
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        HorizontalDivider()
    }
}

/** Подпись раздела: что выбрано, без раскрытия */
@Composable
private fun sectionSummary(
    tab: StatisticsTab,
    blocks: List<StatisticsBlock>,
    settings: StatisticsSettings
): String {
    if (tab == StatisticsTab.FUEL) {
        return stringResource(
            if (settings.fullTankTracking) R.string.stats_customize_full_tank_on
            else R.string.stats_customize_full_tank_off
        )
    }
    val visible = blocks.count { settings.isVisible(it) }
    return when (visible) {
        0 -> stringResource(R.string.stats_customize_tab_hidden)
        blocks.size -> stringResource(R.string.stats_customize_all_blocks)
        else -> stringResource(R.string.stats_customize_some_blocks, visible, blocks.size)
    }
}

/** Что сейчас выбрано в настройках блока; null — у блока их нет */
@Composable
private fun blockOptionsSummary(block: StatisticsBlock, settings: StatisticsSettings): String? = when (block) {
    StatisticsBlock.UPKEEP -> {
        val labels = StatisticsLabels(java.util.Locale.getDefault())
        val excluded = CostCategory.entries.filterNot { settings.includesInUpkeep(it) }
        if (excluded.isEmpty()) stringResource(R.string.stats_customize_upkeep_all)
        else stringResource(R.string.stats_upkeep_excluded, excluded.joinToString { it.label(labels) })
    }
    StatisticsBlock.REPAIRS_CUMULATIVE -> listOf(
        stringResource(settings.repairsScope.labelRes),
        stringResource(settings.repairsUnit.labelRes),
        stringResource(settings.repairsAccumulation.labelRes)
    ).joinToString(" · ")
    else -> null
}

@Composable
private fun ExpandableRow(title: String, subtitle: String, expanded: Boolean, onClick: () -> Unit) {
    val state = stringResource(if (expanded) R.string.stats_customize_expanded else R.string.stats_customize_collapsed)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { stateDescription = state }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    titleStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(text = title, style = titleStyle)
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        // Нажимается вся строка, отдельной цели у переключателя нет
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Настройки блока: строка с текущим выбором, по нажатию — сами варианты */
@Composable
private fun BlockOptions(
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val state = stringResource(if (expanded) R.string.stats_customize_expanded else R.string.stats_customize_collapsed)
    Column(modifier = Modifier.padding(bottom = 4.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = state }
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Icon(
                imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(18.dp)
            )
        }
        AnimatedVisibility(visible = expanded) { Column(content = content) }
    }
}

/** Что входит в «Содержание машины» */
@Composable
private fun UpkeepCategoryOptions(
    settings: StatisticsSettings,
    onChange: (CostCategory, Boolean) -> Unit
) {
    val labels = StatisticsLabels(java.util.Locale.getDefault())
    ChipGroup(title = stringResource(R.string.stats_upkeep_option_categories)) {
        CostCategory.entries.forEach { category ->
            val included = settings.includesInUpkeep(category)
            OptionChip(category.label(labels), included) { onChange(category, !included) }
        }
    }
}

@Composable
private fun RepairsChartOptions(
    settings: StatisticsSettings,
    onUnitChange: (RepairsChartUnit) -> Unit,
    onAccumulationChange: (RepairsAccumulation) -> Unit,
    onScopeChange: (RepairsScope) -> Unit
) {
    ChipGroup(title = stringResource(R.string.stats_repairs_option_scope)) {
        RepairsScope.entries.forEach {
            OptionChip(stringResource(it.labelRes), it == settings.repairsScope) { onScopeChange(it) }
        }
    }
    ChipGroup(title = stringResource(R.string.stats_repairs_option_unit)) {
        RepairsChartUnit.entries.forEach {
            OptionChip(stringResource(it.labelRes), it == settings.repairsUnit) { onUnitChange(it) }
        }
    }
    ChipGroup(title = stringResource(R.string.stats_repairs_option_accumulation)) {
        RepairsAccumulation.entries.forEach {
            OptionChip(stringResource(it.labelRes), it == settings.repairsAccumulation) { onAccumulationChange(it) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipGroup(title: String, chips: @Composable () -> Unit) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp)
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OptionChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) {
            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
        } else null
    )
}

private val RepairsScope.labelRes: Int
    get() = when (this) {
        RepairsScope.REPAIRS -> R.string.stats_repairs_scope_repairs
        RepairsScope.REPAIRS_AND_MAINTENANCE -> R.string.stats_repairs_scope_with_maintenance
    }

private val RepairsChartUnit.labelRes: Int
    get() = when (this) {
        RepairsChartUnit.MONEY -> R.string.stats_repairs_unit_money
        RepairsChartUnit.PERCENT_OF_PRICE -> R.string.stats_repairs_unit_percent
    }

private val RepairsAccumulation.labelRes: Int
    get() = when (this) {
        RepairsAccumulation.SINCE_PURCHASE -> R.string.stats_repairs_accumulation_since_purchase
        RepairsAccumulation.RESET_EACH_YEAR -> R.string.stats_repairs_accumulation_reset
    }

private val StatisticsTab.sectionTitleRes: Int
    get() = when (this) {
        StatisticsTab.GENERAL -> R.string.tab_general
        StatisticsTab.OWNERSHIP -> R.string.tab_ownership
        StatisticsTab.COMPARISON -> R.string.tab_comparison
        StatisticsTab.FUEL -> R.string.tab_fuel
        StatisticsTab.REPAIRS -> R.string.tab_repairs_stats
        StatisticsTab.EXPENSES -> R.string.tab_other_expenses
        StatisticsTab.CONSUMABLES -> R.string.tab_consumables
    }

internal val StatisticsBlock.titleRes: Int
    get() = when (this) {
        StatisticsBlock.PRICE_SHARE -> R.string.stats_price_share_title
        StatisticsBlock.UPKEEP -> R.string.stats_upkeep_title
        StatisticsBlock.MARKET_VALUE -> R.string.stats_market_title
        StatisticsBlock.VALUE_HISTORY -> R.string.stats_value_history_title
        StatisticsBlock.REPAIRS_CUMULATIVE -> R.string.stats_repairs_cumulative_title
        StatisticsBlock.COST_PER_1000_KM -> R.string.stats_cost_per_1000_title
        StatisticsBlock.PERIOD_COMPARISON -> R.string.stats_period_comparison_title
        StatisticsBlock.SEASONALITY -> R.string.stats_seasonality_title
        StatisticsBlock.REPAIRS_OVERVIEW -> R.string.stats_block_repairs_overview
        StatisticsBlock.TOP_PARTS -> R.string.stats_top_parts_title
        StatisticsBlock.EXPENSES_OVERVIEW -> R.string.stats_block_expenses_overview
        StatisticsBlock.CONSUMABLES_OVERVIEW -> R.string.stats_block_consumables_overview
    }
