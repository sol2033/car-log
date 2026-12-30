package com.carlog.presentation.screens.wheels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.carlog.R
import com.carlog.domain.model.BreakdownFormRules
import com.carlog.domain.model.TreadMeasurement
import com.carlog.domain.model.WheelKind
import com.carlog.domain.model.WheelPosition
import com.carlog.domain.model.WheelRules
import com.carlog.domain.model.WheelSeason
import com.carlog.domain.model.WheelSet
import com.carlog.presentation.components.ConfirmDeleteDialog
import com.carlog.presentation.components.DateField
import com.carlog.presentation.components.EntryDialogProperties
import com.carlog.presentation.components.NumberField
import com.carlog.presentation.components.SwitchRow
import com.carlog.presentation.components.dateText
import com.carlog.presentation.components.text
import com.carlog.util.UiText
import com.carlog.util.formatNumber
import com.carlog.util.toDecimalOrNull
import com.carlog.util.toMileageOrNull

@Composable
internal fun WheelSetDialog(
    kind: WheelDialog,
    set: WheelSet,
    state: WheelsUiState,
    viewModel: WheelsViewModel,
    onReplace: (Long, WheelKind, WheelPosition?) -> Unit,
    onClose: () -> Unit
) {
    when (kind) {
        WheelDialog.MOUNT -> MountDialog(set, state, viewModel, onClose)
        WheelDialog.EDIT_SWAP -> WheelRules.lastSwap(state.data)?.let { (date, mileage) ->
            DateMileageDialog(
                stringResource(R.string.wheel_edit_swap), date, mileage,
                { newDate, newMileage -> WheelRules.editLastSwapError(state.data, newDate, newMileage) },
                viewModel::editLastSwap, onClose
            )
        }
        WheelDialog.RETIRE_SET -> DateMileageDialog(
            stringResource(R.string.wheel_retire), System.currentTimeMillis(), state.currentMileage,
            { date, mileage -> WheelRules.replaceError(state.data, WheelRules.itemsOf(state.data, set.id), date, mileage) },
            { date, mileage -> viewModel.retireSet(set, date, mileage) }, onClose,
            hint = stringResource(R.string.wheel_retire_hint)
        )
        WheelDialog.REPLACE_TIRES -> ReplaceDialog(set, WheelKind.TIRE, state, viewModel, onReplace, onClose)
        WheelDialog.REPLACE_DISCS -> ReplaceDialog(set, WheelKind.DISC, state, viewModel, onReplace, onClose)
        WheelDialog.ROTATE -> RotateDialog(set, state, viewModel, onClose)
        WheelDialog.TREAD -> TreadDialog(set, state, viewModel, onClose)
        WheelDialog.DELETE_SET, WheelDialog.DELETE_ITEM -> Unit
    }
}

/** Дата и пробег с проверкой; остальное содержимое — в [content] */
@Composable
private fun DateMileageDialog(
    title: String,
    initialDate: Long,
    initialMileage: Int,
    check: (Long, Int) -> UiText?,
    onConfirm: (Long, Int) -> Unit,
    onClose: () -> Unit,
    hint: String? = null,
    canConfirm: Boolean = true,
    content: @Composable () -> Unit = {}
) {
    var date by rememberSaveable { mutableLongStateOf(initialDate) }
    var mileageText by rememberSaveable { mutableStateOf(initialMileage.toString()) }
    val mileage = mileageText.toMileageOrNull()
    val error = BreakdownFormRules.mileageError(mileageText) ?: mileage?.let { check(date, it) }
    AlertDialog(
        onDismissRequest = onClose,
        properties = EntryDialogProperties,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                hint?.let { Text(it) }
                DateField(stringResource(R.string.wheel_date), date, { date = it })
                NumberField(mileageText, { mileageText = it }, stringResource(R.string.wheel_car_mileage), error = error, decimal = false)
                content()
            }
        },
        confirmButton = {
            TextButton(enabled = error == null && mileage != null && canConfirm, onClick = { onConfirm(date, mileage!!); onClose() }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun MountDialog(set: WheelSet, state: WheelsUiState, viewModel: WheelsViewModel, onClose: () -> Unit) {
    val data = state.data
    fun hasDiscs(id: Long) = WheelRules.itemsOf(data, id).any { it.kind == WheelKind.DISC }
    // Диски одни на оба сезона: у надеваемых шин своих нет, а на машине стоят
    val canMove = !hasDiscs(set.id) && WheelRules.mountedSet(data)?.let { hasDiscs(it.id) } == true
    var moveDiscs by rememberSaveable { mutableStateOf(true) }
    DateMileageDialog(
        stringResource(R.string.wheel_mount_title, set.title()), System.currentTimeMillis(), state.currentMileage,
        { date, mileage -> WheelRules.mountError(data, date, mileage) },
        { date, mileage -> viewModel.mount(set, date, mileage, canMove && moveDiscs) }, onClose
    ) {
        if (canMove) SwitchRow(stringResource(R.string.wheel_move_discs), moveDiscs, { moveDiscs = it })
    }
}

/** Менять нечего, пока шин или дисков в комплекте нет, — их ставят */
@Composable
internal fun replaceLabel(kind: WheelKind, hasItems: Boolean): String = stringResource(
    when {
        kind == WheelKind.TIRE -> if (hasItems) R.string.wheel_replace_tires else R.string.wheel_put_tires
        else -> if (hasItems) R.string.wheel_replace_discs else R.string.wheel_put_discs
    }
)

/** Что меняем (всё или одно колесо) и на что: новые или из запаса, в том числе с запаски */
@Composable
private fun ReplaceDialog(
    set: WheelSet, kind: WheelKind, state: WheelsUiState, viewModel: WheelsViewModel,
    onReplace: (Long, WheelKind, WheelPosition?) -> Unit, onClose: () -> Unit
) {
    val data = state.data
    val spare = set.season == WheelSeason.SPARE
    // Менять нечего — можно только поставить весь комплект
    val hasItems = WheelRules.itemsOf(data, set.id).any { it.kind == kind }
    val hasSingles = WheelRules.reserve(data).any { it.kind == kind && it.quantity == 1 }
    var position by rememberSaveable { mutableStateOf<WheelPosition?>(null) }
    var fromReserve by rememberSaveable { mutableStateOf<Long?>(null) }
    var toReserve by rememberSaveable { mutableStateOf(true) }
    val quantity = if (position != null || spare) 1 else WheelRules.WHEELS
    val spareItems = WheelRules.activeSets(data).filter { it.season == WheelSeason.SPARE && it.id != set.id }
        .flatMap { WheelRules.itemsOf(data, it.id) }
    val candidates = (WheelRules.reserve(data) + spareItems).filter { WheelRules.fits(it, kind, quantity) }
    val chosen = candidates.firstOrNull { it.id == fromReserve }
    val choosesPlace = !spare && (hasItems || hasSingles)
    if (!choosesPlace && candidates.isEmpty()) {
        // Выбирать не из чего — окно было бы пустым, сразу открывается форма новых
        LaunchedEffect(Unit) {
            onClose()
            onReplace(set.id, kind, null)
        }
        return
    }

    val choices: @Composable () -> Unit = {
        if (choosesPlace) {
            Text(stringResource(R.string.wheel_what_to_replace), style = MaterialTheme.typography.titleSmall)
            Choice(stringResource(R.string.wheel_all_four), position == null) { position = null; fromReserve = null }
            WheelPosition.entries.forEach { option ->
                Choice(option.label(), position == option) { position = option; fromReserve = null }
            }
        }
        if (candidates.isNotEmpty()) {
            Text(stringResource(R.string.wheel_replace_with), style = MaterialTheme.typography.titleSmall)
            Choice(stringResource(R.string.wheel_bought_new), chosen == null) { fromReserve = null }
            candidates.forEach { item ->
                val place = stringResource(if (item in spareItems) R.string.wheel_from_spare else R.string.wheel_from_reserve)
                Choice("${item.title()} ($place)", chosen?.id == item.id) { fromReserve = item.id }
            }
        }
    }
    val title = replaceLabel(kind, hasItems)
    if (chosen == null) {
        // Новые шины заполняются в форме: там же дата, пробег и куда девать старые
        AlertDialog(
            onDismissRequest = onClose,
            title = { Text(title) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) { choices() } },
            confirmButton = {
                TextButton(onClick = { onClose(); onReplace(set.id, kind, position) }) { Text(stringResource(R.string.wheel_next)) }
            },
            dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } }
        )
    } else {
        DateMileageDialog(
            title, System.currentTimeMillis(), state.currentMileage,
            { date, mileage ->
                val old = WheelRules.itemsOf(data, set.id)
                    .filter { it.kind == kind && (position == null || it.position == null || it.position == position) }
                WheelRules.replaceError(data, old, date, mileage)
            },
            { date, mileage -> viewModel.replaceFromReserve(set, kind, position, chosen, toReserve, date, mileage) },
            onClose
        ) {
            choices()
            if (hasItems) SwitchRow(stringResource(R.string.wheel_old_to_reserve), toReserve, { toReserve = it })
        }
    }
}

@Composable
private fun RotateDialog(set: WheelSet, state: WheelsUiState, viewModel: WheelsViewModel, onClose: () -> Unit) {
    var rotation by rememberSaveable { mutableStateOf(WheelRules.Rotation.FRONT_REAR) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.wheel_rotate)) },
        text = {
            Column {
                Text(stringResource(R.string.wheel_rotate_hint))
                WheelRules.Rotation.entries.forEach { option ->
                    Choice(
                        stringResource(
                            when (option) {
                                WheelRules.Rotation.FRONT_REAR -> R.string.wheel_rotate_front_rear
                                WheelRules.Rotation.LEFT_RIGHT -> R.string.wheel_rotate_left_right
                                WheelRules.Rotation.CROSS -> R.string.wheel_rotate_cross
                            }
                        ), rotation == option
                    ) { rotation = option }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { viewModel.rotate(WheelRules.itemsOf(state.data, set.id), rotation); onClose() }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun TreadDialog(set: WheelSet, state: WheelsUiState, viewModel: WheelsViewModel, onClose: () -> Unit) {
    val tires = WheelRules.itemsOf(state.data, set.id).filter { it.kind == WheelKind.TIRE }
    var texts by rememberSaveable { mutableStateOf(List(tires.size) { "" }) }
    fun depth(index: Int) = texts.getOrNull(index)?.toDecimalOrNull()?.takeIf { it > 0 && it <= WheelRules.MAX_TREAD_MM }
    var pendingDelete by remember { mutableStateOf<TreadMeasurement?>(null) }
    pendingDelete?.let { tread ->
        ConfirmDeleteDialog(
            title = stringResource(R.string.wheel_tread_delete),
            text = stringResource(R.string.wheel_tread_past, dateText(tread.date), formatNumber(tread.mileage), formatNumber(tread.depthMm)),
            onConfirm = { viewModel.deleteTread(tread) },
            onDismiss = { pendingDelete = null }
        )
    }
    val entered = tires.indices.filter { texts.getOrNull(it)?.isNotBlank() == true }
    DateMileageDialog(
        stringResource(R.string.wheel_tread), System.currentTimeMillis(), state.currentMileage, { _, _ -> null },
        { date, mileage -> viewModel.addTreads(entered.associate { tires[it] to depth(it)!! }, date, mileage) }, onClose,
        hint = stringResource(if (set.season == WheelSeason.WINTER) R.string.wheel_tread_hint_winter else R.string.wheel_tread_hint),
        canConfirm = entered.isNotEmpty() && entered.all { depth(it) != null }
    ) {
        tires.forEachIndexed { index, tire ->
            NumberField(
                texts.getOrElse(index) { "" },
                { value -> texts = List(tires.size) { if (it == index) value else texts.getOrElse(it) { "" } } },
                listOfNotNull(tire.position?.label(), stringResource(R.string.wheel_tread_mm)).joinToString(", ").replaceFirstChar { it.uppercase() },
                error = UiText(R.string.wheel_error_tread).takeIf { index in entered && depth(index) == null }
            )
            // Прошлые замеры — тут же: видно, как стирается, и можно убрать ошибочный
            state.data.treads.filter { it.itemId == tire.id }.sortedByDescending { it.date }.forEach { tread ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.wheel_tread_past, dateText(tread.date), formatNumber(tread.mileage), formatNumber(tread.depthMm)),
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { pendingDelete = tread }) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.delete))
                    }
                }
            }
        }
    }
}

@Composable
private fun Choice(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp))
        Text(text)
    }
}
