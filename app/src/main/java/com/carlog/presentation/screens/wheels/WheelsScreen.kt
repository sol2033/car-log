package com.carlog.presentation.screens.wheels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.carlog.R
import com.carlog.domain.model.WheelItem
import com.carlog.domain.model.WheelKind
import com.carlog.domain.model.WheelPosition
import com.carlog.domain.model.WheelRules
import com.carlog.domain.model.WheelSeason
import com.carlog.domain.model.WheelSet
import com.carlog.presentation.components.ActionErrorToast
import com.carlog.presentation.components.ConfirmDeleteDialog
import com.carlog.presentation.components.dateText
import com.carlog.presentation.components.rememberToday
import com.carlog.util.ConsumableStatus
import com.carlog.util.DateUtils
import com.carlog.util.formatCurrency
import com.carlog.util.formatNumber

/** Какое окно открыто: одно на экран, id — комплекта или шины; переживает поворот */
internal enum class WheelDialog { MOUNT, EDIT_SWAP, REPLACE_TIRES, REPLACE_DISCS, ROTATE, TREAD, RETIRE_SET, DELETE_SET, DELETE_ITEM }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WheelsScreen(
    onNavigateBack: () -> Unit,
    onAddSet: (spare: Boolean) -> Unit,
    onEditSet: (setId: Long) -> Unit,
    onReplace: (setId: Long, WheelKind, WheelPosition?) -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: WheelsViewModel = hiltViewModel()
) {
    ActionErrorToast(viewModel.actionErrors)
    val state by viewModel.state.collectAsState()
    var dialog by rememberSaveable { mutableStateOf<Pair<WheelDialog, Long>?>(null) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    val data = state.data
    val sets = WheelRules.activeSets(data)
    val spare = sets.firstOrNull { it.season == WheelSeason.SPARE }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.wheels_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings))
                    }
                }
            )
        }
    ) { padding ->
        if (state.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            state.seasonMissing?.let { set -> SeasonRequiredCard { onEditSet(set.id) } }
            if (sets.isEmpty()) Text(stringResource(R.string.wheels_empty))
            val mounted = WheelRules.mountedSet(data)
            sets.filter { it.season != WheelSeason.SPARE }
                .sortedByDescending { it.id == mounted?.id }
                .forEach { set -> SetCard(set, state, set.id == mounted?.id, { dialog = it to set.id }, { onEditSet(set.id) }) }
            spare?.let { SetCard(it, state, false, { kind -> dialog = kind to it.id }, { onEditSet(it.id) }) }

            Button(onClick = { onAddSet(false) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.wheel_add_set)) }
            if (spare == null) {
                OutlinedButton(onClick = { onAddSet(true) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.wheel_add_spare))
                }
            }

            val oldTires = state.oldTiresToAdd
            if (oldTires.isNotEmpty() && !state.oldTiresHidden) OldTiresList(oldTires, viewModel, onEditSet)

            val reserve = WheelRules.reserve(data)
            if (reserve.isNotEmpty()) {
                Text(stringResource(R.string.wheel_reserve), style = MaterialTheme.typography.titleMedium)
                reserve.forEach { item ->
                    ItemCard(item, state) {
                        MenuEntry(R.string.wheel_retire) { viewModel.retireItem(item) }
                        MenuEntry(R.string.delete) { dialog = WheelDialog.DELETE_ITEM to item.id }
                    }
                }
            }
            val retired = WheelRules.retired(data)
            if (retired.isNotEmpty()) {
                OutlinedButton(onClick = { showHistory = !showHistory }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (showHistory) R.string.wheel_hide_history else R.string.wheel_show_history, retired.size))
                }
                if (showHistory) retired.forEach { item ->
                    ItemCard(item, state) {
                        MenuEntry(R.string.wheel_return) { viewModel.returnFromHistory(item) }
                        MenuEntry(R.string.delete) { dialog = WheelDialog.DELETE_ITEM to item.id }
                    }
                }
            }
        }
    }

    dialog?.let { (kind, id) ->
        val close = { dialog = null }
        val set = data.sets.firstOrNull { it.id == id }
        val item = data.items.firstOrNull { it.id == id }
        when (kind) {
            WheelDialog.DELETE_ITEM -> item?.let {
                ConfirmDeleteDialog(
                    title = stringResource(R.string.wheel_delete_item, it.title()), text = stringResource(R.string.wheel_delete_text),
                    onConfirm = { viewModel.deleteItem(it) }, onDismiss = close
                )
            }
            WheelDialog.DELETE_SET -> set?.let {
                // Цена перенесённых шин — в старой записи: её удаление комплекта не трогает
                val priceInOld = WheelRules.itemsOf(data, it.id).any { item -> state.oldPrice(item) != null }
                ConfirmDeleteDialog(
                    title = stringResource(R.string.wheel_delete_item, it.title()),
                    text = stringResource(if (priceInOld) R.string.wheel_delete_old_text else R.string.wheel_delete_text),
                    onConfirm = { viewModel.deleteSet(it) }, onDismiss = close
                )
            }
            else -> set?.let { WheelSetDialog(kind, it, state, viewModel, onReplace, close) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetCard(set: WheelSet, state: WheelsUiState, mounted: Boolean, open: (WheelDialog) -> Unit, onEdit: () -> Unit) {
    val data = state.data
    val items = WheelRules.itemsOf(data, set.id)
    val spare = set.season == WheelSeason.SPARE
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(set.title(), style = MaterialTheme.typography.titleMedium)
                    if (!spare) {
                        val since = items.mapNotNull { WheelRules.openUsage(data, it.id) }.minByOrNull { it.fromMileage }
                        Text(
                            text = if (mounted && since != null) {
                                stringResource(R.string.wheel_mounted_since, dateText(since.fromDate), formatNumber(since.fromMileage))
                            } else stringResource(R.string.wheel_dismounted),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (mounted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                OverflowMenu {
                    MenuEntry(R.string.edit, onEdit)
                    if (mounted) MenuEntry(R.string.wheel_edit_swap) { open(WheelDialog.EDIT_SWAP) }
                    if (!spare && items.any { it.position != null }) MenuEntry(R.string.wheel_rotate) { open(WheelDialog.ROTATE) }
                    MenuEntry(R.string.wheel_retire) { open(WheelDialog.RETIRE_SET) }
                    MenuEntry(R.string.delete) { open(WheelDialog.DELETE_SET) }
                }
            }
            WheelKind.entries.forEach { kind ->
                val ofKind = items.filter { it.kind == kind }
                if (ofKind.isEmpty()) Text(
                    stringResource(if (kind == WheelKind.TIRE) R.string.wheel_no_tires else R.string.wheel_no_discs),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                ofKind.forEach { ItemLines(it, state) }
            }
            if (WheelRules.diameterMismatch(items)) {
                Text(stringResource(R.string.wheel_diameter_mismatch), color = MaterialTheme.colorScheme.error)
            }
            set.notes?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!mounted && !spare) Button(onClick = { open(WheelDialog.MOUNT) }) { Text(stringResource(R.string.wheel_mount)) }
                OutlinedButton(onClick = { open(WheelDialog.REPLACE_TIRES) }) { Text(replaceLabel(WheelKind.TIRE, items.any { it.kind == WheelKind.TIRE })) }
                OutlinedButton(onClick = { open(WheelDialog.REPLACE_DISCS) }) { Text(replaceLabel(WheelKind.DISC, items.any { it.kind == WheelKind.DISC })) }
                if (state.treadTracking && items.any { it.kind == WheelKind.TIRE }) {
                    OutlinedButton(onClick = { open(WheelDialog.TREAD) }) { Text(stringResource(R.string.wheel_tread)) }
                }
            }
        }
    }
}

@Composable
private fun ItemCard(item: WheelItem, state: WheelsUiState, menu: @Composable MenuScope.() -> Unit) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { ItemLines(item, state) }
            OverflowMenu(menu)
        }
    }
}

/** Одна запись шин или дисков: что это, размер, пробег, остаток срока и протектора */
@Composable
private fun ItemLines(item: WheelItem, state: WheelsUiState) {
    val data = state.data
    val km = WheelRules.itemKm(data, item, state.currentMileage)
    val today = rememberToday()
    Column {
        Text(
            listOfNotNull(item.position?.label(), item.kind.label(), WheelRules.title(item)).joinToString(" · "),
            style = MaterialTheme.typography.bodyLarge
        )
        Text(
            listOfNotNull(
                item.details().ifBlank { null },
                stringResource(R.string.value_km, formatNumber(km)),
                item.cost?.let { formatCurrency(it) }
                    ?: state.oldPrice(item)?.let { stringResource(R.string.wheel_old_price, formatCurrency(it)) },
                item.retiredDate?.let { stringResource(R.string.wheel_retired_on, dateText(it)) }
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (item.retiredDate != null) return@Column

        val status = ConsumableStatus.calculateStatus(
            WheelRules.asCostEntry(item).copy(
                isActive = true, installationMileage = state.currentMileage - km,
                replacementIntervalMileage = item.replacementIntervalMileage, replacementIntervalDays = item.replacementIntervalDays
            ),
            state.currentMileage, DateUtils.startOfDayMillis(today)
        )
        val left = listOfNotNull(
            status.remainingMileage?.let { stringResource(R.string.value_km, formatNumber(it)) },
            status.remainingDays?.let { stringResource(R.string.value_days, it) }
        )
        if (left.isNotEmpty()) {
            val overdue = (status.remainingMileage ?: 1) <= 0 || (status.remainingDays ?: 1) <= 0
            Text(
                if (overdue) stringResource(R.string.wheel_overdue)
                else stringResource(R.string.remaining_mileage_or_days, left.joinToString(stringResource(R.string.or_separator))),
                style = MaterialTheme.typography.bodySmall,
                color = if (status.status == ConsumableStatus.Status.CRITICAL) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val tread = WheelRules.lastTread(data, item.id)
        if (state.treadTracking && tread != null) {
            val season = data.sets.firstOrNull { it.id == item.setId }?.season
            val worn = WheelRules.treadStatus(tread.depthMm, season)
            Text(
                stringResource(R.string.wheel_tread_value, formatNumber(tread.depthMm), dateText(tread.date)) + when (worn) {
                    WheelRules.TreadStatus.WORN -> " · " + stringResource(R.string.wheel_tread_worn)
                    WheelRules.TreadStatus.LOW -> " · " + stringResource(R.string.wheel_tread_low)
                    WheelRules.TreadStatus.OK -> ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (worn == WheelRules.TreadStatus.OK) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
            )
        }
    }
}

/** Пункты меню закрывают его сами */
internal class MenuScope(val close: () -> Unit)

@Composable
internal fun MenuScope.MenuEntry(label: Int, onClick: () -> Unit) =
    DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { close(); onClick() })

@Composable
private fun OverflowMenu(content: @Composable MenuScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.wheel_actions)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { MenuScope { open = false }.content() }
    }
}
