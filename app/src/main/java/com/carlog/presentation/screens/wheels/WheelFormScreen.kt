package com.carlog.presentation.screens.wheels

import com.carlog.presentation.components.rememberExitGuard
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.carlog.util.moneyLabel
import com.carlog.presentation.components.FormError
import com.carlog.domain.model.ConsumableCategories
import com.carlog.domain.model.DiscType
import com.carlog.domain.model.TireMarking
import com.carlog.domain.model.WheelItemInput
import com.carlog.domain.model.WheelKind
import com.carlog.domain.model.WheelRules
import com.carlog.domain.model.WheelSeason
import com.carlog.presentation.components.DateField
import com.carlog.presentation.components.IntervalFields
import com.carlog.presentation.components.NumberField
import com.carlog.presentation.components.QuantityPriceFields
import com.carlog.presentation.components.SwitchRow
import com.carlog.presentation.components.text
import com.carlog.util.formatCurrency

/** Новый комплект, запаска, правка комплекта и новые шины или диски взамен прежних */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WheelFormScreen(onNavigateBack: () -> Unit, viewModel: WheelFormViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(state.isSaved) { if (state.isSaved) onNavigateBack() }

    val exit = rememberExitGuard(viewModel.edits, onNavigateBack)

    Scaffold(
        modifier = exit.modifier,
        topBar = {
            TopAppBar(
                title = { Text(formTitle(state)) },
                navigationIcon = {
                    IconButton(onClick = exit.leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::save, enabled = !state.isSaving && !state.isLoading) {
                        Icon(Icons.Default.Check, contentDescription = stringResource(R.string.save))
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
            if (state.mode != WheelFormMode.REPLACE) {
                if (state.seasonMissing) {
                    Text(stringResource(R.string.wheel_season_required), color = MaterialTheme.colorScheme.error)
                }
                if (!state.isSpare) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WheelSeason.CHOICES.forEach { season ->
                            FilterChip(
                                selected = state.season == season,
                                onClick = { viewModel.update { it.copy(season = season) } },
                                label = { Text(season.label()) }
                            )
                        }
                    }
                }
                PlainField(state.name, stringResource(R.string.wheel_set_name)) { value -> viewModel.update { it.copy(name = value) } }
            }
            if (state.mode == WheelFormMode.NEW_SET && !state.isSpare) {
                SwitchRow(stringResource(R.string.wheel_mounted_now), state.mounted, { on -> viewModel.update { it.copy(mounted = on) } })
            }
            if (state.asksDate) {
                DateField(stringResource(R.string.wheel_mount_date), state.date, { date -> viewModel.update { it.copy(date = date) } })
                NumberField(
                    state.mileage, { value -> viewModel.update { it.copy(mileage = value) } },
                    stringResource(R.string.wheel_mount_mileage), error = state.mileageError.takeIf { state.showErrors || state.mileage.isNotBlank() },
                    decimal = false
                )
            }
            if (state.mode == WheelFormMode.REPLACE && state.hasOld) {
                SwitchRow(stringResource(R.string.wheel_old_to_reserve), state.toReserve, { on -> viewModel.update { it.copy(toReserve = on) } })
            }

            if (state.mode != WheelFormMode.REPLACE || state.tires.isNotEmpty()) {
                HorizontalDivider()
                KindBlock(WheelKind.TIRE, state, viewModel)
            }
            if (state.mode != WheelFormMode.REPLACE || state.discs.isNotEmpty()) {
                HorizontalDivider()
                KindBlock(WheelKind.DISC, state, viewModel)
            }

            if (state.mode != WheelFormMode.REPLACE) {
                OutlinedTextField(
                    value = state.notes,
                    onValueChange = { value -> viewModel.update { it.copy(notes = value) } },
                    label = { Text(stringResource(R.string.notes)) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            FormError(state.error)
            Button(onClick = viewModel::save, enabled = !state.isSaving, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.save))
            }
        }
    }
}

@Composable
private fun formTitle(state: WheelFormState): String = when (state.mode) {
    WheelFormMode.NEW_SET -> stringResource(if (state.isSpare) R.string.wheel_add_spare else R.string.wheel_add_set)
    WheelFormMode.EDIT_SET -> stringResource(R.string.edit)
    WheelFormMode.REPLACE -> stringResource(if (state.tires.isNotEmpty()) R.string.wheel_new_tires else R.string.wheel_new_discs) +
        (state.position?.let { ": " + it.label() } ?: "")
}

@Composable
private fun KindBlock(kind: WheelKind, state: WheelFormState, viewModel: WheelFormViewModel) {
    val items = if (kind == WheelKind.TIRE) state.tires else state.discs
    val canMerge = if (kind == WheelKind.TIRE) state.canMergeTires else state.canMergeDiscs
    Text(kind.label(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

    if (kind == WheelKind.DISC && state.mode != WheelFormMode.REPLACE && !state.discsSaved) {
        SwitchRow(stringResource(R.string.wheel_own_discs), items.isNotEmpty(), { viewModel.setPresent(kind, it) })
        if (items.isEmpty() && state.otherSetHasDiscs && state.asksDate) {
            SwitchRow(stringResource(R.string.wheel_move_discs), state.moveDiscs, { on -> viewModel.update { it.copy(moveDiscs = on) } })
        }
    }
    if (items.isEmpty()) {
        if (kind == WheelKind.TIRE) TextButton(onClick = { viewModel.setPresent(kind, true) }) { Text(stringResource(R.string.wheel_add_tires)) }
        return
    }

    val different = items.size > 1
    // Одно колесо на своём месте делить не на что
    val single = !different && items.first().position != null
    if (!state.isSpare && state.position == null && !single && (!different || canMerge)) {
        SwitchRow(stringResource(R.string.wheel_different), different, { viewModel.setDifferent(kind, it) })
    }
    if (!different) {
        WheelItemFields(items.first(), state, { viewModel.updateItem(kind, 0, it) })
    } else {
        items.forEachIndexed { index, input ->
            var expanded by rememberSaveable(kind, input.position) { mutableStateOf(index == 0) }
            // Свёрнутое колесо с ошибкой не дало бы понять, что не так
            val open = expanded || (state.showErrors && input.hasError)
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(onClick = { expanded = !open }, modifier = Modifier.fillMaxWidth()) {
                        Text(input.position?.label().orEmpty(), modifier = Modifier.weight(1f))
                        Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
                    }
                    if (open) WheelItemFields(input, state, { viewModel.updateItem(kind, index, it) })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WheelItemFields(input: WheelItemInput, state: WheelFormState, onChange: (WheelItemInput) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PlainField(input.manufacturer, stringResource(R.string.manufacturer)) { onChange(input.copy(manufacturer = it)) }
        PlainField(input.model, stringResource(R.string.wheel_model)) { onChange(input.copy(model = it)) }

        if (input.kind == WheelKind.TIRE) {
            TireSizeField(
                input.sizeFormat, input.sizeDigits,
                { format, digits -> onChange(input.copy(sizeFormat = format, sizeDigits = digits)) },
                input.sizeError.takeIf { state.showErrors }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlainField(input.loadIndex, stringResource(R.string.tire_load_index), Modifier.weight(1f)) {
                    onChange(input.copy(loadIndex = it.filter { char -> char.isDigit() || char == '/' }.take(7)))
                }
                OptionField(
                    stringResource(R.string.tire_speed_index), WheelRules.SPEED_INDEXES, input.speedIndex, { it },
                    Modifier.weight(1f)
                ) { onChange(input.copy(speedIndex = it)) }
            }
            OptionField(
                stringResource(R.string.tire_marking), TireMarking.entries, input.marking,
                {
                    stringResource(
                        when (it) {
                            TireMarking.XL -> R.string.tire_marking_xl
                            TireMarking.C -> R.string.tire_marking_c
                            TireMarking.LT -> R.string.tire_marking_lt
                        }
                    )
                }
            ) { onChange(input.copy(marking = it)) }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DiscType.entries.forEach { type ->
                    FilterChip(
                        selected = input.discType == type,
                        onClick = { onChange(input.copy(discType = type.takeIf { it != input.discType })) },
                        label = { Text(type.label()) }
                    )
                }
            }
            Text(
                stringResource(R.string.disc_params_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlainField(input.diameter, stringResource(R.string.disc_diameter), Modifier.weight(1f)) { onChange(input.copy(diameter = it)) }
                PlainField(input.width, stringResource(R.string.disc_width), Modifier.weight(1f)) { onChange(input.copy(width = it)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PlainField(input.offset, stringResource(R.string.disc_offset), Modifier.weight(1f)) { onChange(input.copy(offset = it)) }
                PlainField(input.boltPattern, stringResource(R.string.disc_pcd), Modifier.weight(1f)) { onChange(input.copy(boltPattern = it)) }
                PlainField(input.centerBore, stringResource(R.string.disc_dia), Modifier.weight(1f)) { onChange(input.copy(centerBore = it)) }
            }
        }

        if (input.recordedCost != null) {
            Text(
                // В старой карточке цена всего комплекта: на отдельное колесо приходится только доля
                stringResource(
                    if (input.position == null) R.string.wheel_price_in_old else R.string.wheel_price_in_old_share,
                    formatCurrency(input.recordedCost)
                ),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            QuantityPriceFields(
                value = input.price, onValueChange = { onChange(input.copy(price = it)) },
                priceLabel = moneyLabel(R.string.cost_rub), priceError = input.priceError?.text(), fixedQuantity = true,
                optional = true
            )
            Text(
                stringResource(R.string.wheel_price_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        NumberField(
            input.initialKm, { onChange(input.copy(initialKm = it)) }, stringResource(R.string.wheel_initial_km),
            error = input.initialKmError, hint = stringResource(R.string.wheel_initial_km_hint), decimal = false
        )
        if (state.mode != WheelFormMode.REPLACE) {
            DateField(stringResource(R.string.wheel_purchase_date), input.purchaseDate, { onChange(input.copy(purchaseDate = it)) })
            NumberField(
                input.purchaseMileage, { onChange(input.copy(purchaseMileage = it)) }, stringResource(R.string.wheel_purchase_mileage),
                error = input.purchaseMileageError, decimal = false
            )
        }
        if (input.kind == WheelKind.TIRE) {
            IntervalFields(
                category = ConsumableCategories.TIRES, mileage = input.intervalMileage, days = input.intervalDays,
                onMileageChange = { onChange(input.copy(intervalMileage = it)) },
                onDaysChange = { onChange(input.copy(intervalDays = it)) }
            )
        }
    }
}

@Composable
private fun PlainField(value: String, label: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, modifier = modifier.fillMaxWidth()
    )
}

/** Выбор из списка; «—» убирает значение */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> OptionField(
    label: String, options: List<T>, selected: T?, text: @Composable (T) -> String,
    modifier: Modifier = Modifier, onSelect: (T?) -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }, modifier = modifier) {
        OutlinedTextField(
            value = selected?.let { text(it) } ?: "—", onValueChange = {}, readOnly = true, singleLine = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor()
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("—") }, onClick = { onSelect(null); expanded = false })
            options.forEach { option ->
                DropdownMenuItem(text = { Text(text(option)) }, onClick = { onSelect(option); expanded = false })
            }
        }
    }
}
