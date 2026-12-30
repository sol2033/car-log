package com.carlog.presentation.components

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.carlog.R
import com.carlog.domain.model.FuelConsumptionCalculator
import com.carlog.domain.model.FuelGroupConsumption
import com.carlog.util.DateUtils
import com.carlog.util.PickerDates
import java.text.DecimalFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Средний расход и пробег на баке одной группы топлива — общий блок экрана заправок
 * и вкладки «Топливо» статистики, чтобы оба экрана показывали одно и то же.
 *
 * Точка отсчёта общая для машины: запрос, отмена и сброс действуют на все типы топлива.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FuelConsumptionBlock(
    summary: FuelGroupConsumption,
    resetPending: Boolean,
    consumptionSince: LocalDate?,
    onRequestReset: () -> Unit,
    onCancelPending: () -> Unit,
    onClearReset: () -> Unit,
    onStartFrom: (LocalDate) -> Unit,
    modifier: Modifier = Modifier
) {
    var showResetDialog by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }

    // С какого момента считать расход: вся история, с даты или со следующей заправки (после пропуска)
    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.fuel_start_title)) },
            text = {
                Column {
                    listOf(
                        R.string.fuel_start_all to { onClearReset() },
                        R.string.fuel_start_date to { showDatePicker = true },
                        R.string.fuel_start_next to { onRequestReset() }
                    ).forEach { (label, action) ->
                        TextButton(
                            onClick = {
                                showResetDialog = false
                                action()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(label), modifier = Modifier.fillMaxWidth())
                        }
                    }
                    Text(
                        text = stringResource(R.string.fuel_start_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    if (showDatePicker) {
        // Календарь работает в UTC — только через PickerDates (правило 2)
        val initial = consumptionSince?.let { DateUtils.startOfDayMillis(it) } ?: System.currentTimeMillis()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = PickerDates.toPicker(initial))
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let {
                        onStartFrom(DateUtils.toLocalDate(PickerDates.fromPicker(it)))
                    }
                    showDatePicker = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    val unit = storedLabel(summary.unit)
    val consumption = summary.consumption
    val approx = consumption?.isApproximate == true
    // Погрешность сравнима с расходом — цифра ничего не значит
    val uncertain = consumption?.isTooUncertain == true
    val error = consumption?.errorPer100Km

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ValueLine(
                label = stringResource(R.string.fuel_average_consumption),
                value = when {
                    consumption == null || uncertain -> "—"
                    error != null -> (if (approx) "≈ " else "") + stringResource(
                        R.string.fuel_consumption_value_error,
                        formatAmount(consumption.per100Km),
                        formatAmount(error),
                        unit
                    )
                    else -> (if (approx) "≈ " else "") + stringResource(
                        R.string.fuel_consumption_value,
                        formatAmount(consumption.per100Km),
                        unit
                    )
                },
                modifier = Modifier.weight(1f)
            )
            // Пропущенная заправка сбивает средний расход навсегда:
            // отсюда пользователь назначает новую точку отсчёта
            IconButton(
                onClick = { showResetDialog = true },
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.RestartAlt,
                    contentDescription = stringResource(R.string.fuel_reset_action),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (consumption == null) {
            Hint(
                if (consumptionSince != null) stringResource(R.string.fuel_reset_need_more)
                else stringResource(R.string.fuel_need_two_refuelings)
            )
        } else {
            if (uncertain) {
                Hint(stringResource(R.string.fuel_consumption_too_uncertain, formatAmount(error ?: 0.0), unit))
            }
            if (approx) Hint(stringResource(R.string.fuel_consumption_approx_gas))
            if (!consumption.basedOnFullTanks) {
                when {
                    consumption.fullTanksTooClose -> Hint(stringResource(R.string.fuel_full_tanks_too_close))
                    // Учёт полного бака включён, но двух полных в окне ещё нет
                    summary.fullTankMode -> Hint(stringResource(R.string.fuel_full_tank_need_two))
                    !uncertain && error != null -> Hint(stringResource(R.string.fuel_consumption_partial_hint))
                }
                if (summary.tankCapacity == null) Hint(stringResource(R.string.fuel_error_unknown))
            }
        }

        ResetState(resetPending, consumptionSince, onCancelPending, onClearReset)

        Spacer(modifier = Modifier.height(8.dp))

        val rangeLabel = stringResource(
            when (summary.group) {
                FuelConsumptionCalculator.ELECTRIC -> R.string.fuel_range_battery
                FuelConsumptionCalculator.GAS -> R.string.fuel_range_gas_tank
                else -> R.string.fuel_range_tank
            }
        )
        val range = summary.rangeKm
        ValueLine(
            label = rangeLabel,
            value = if (range != null) {
                (if (approx) "≈ " else "") +
                    stringResource(R.string.fuel_range_value, DecimalFormat("#,##0").format(range))
            } else "—"
        )
        // Без полного бака об объёме уже сказано подсказкой о точности — не повторяем
        if (summary.tankCapacity == null && consumption?.basedOnFullTanks == true) {
            // Машины, заведённые до 1.4.0: объёма нет, и выдумывать его нельзя
            Hint(
                stringResource(
                    when (summary.group) {
                        FuelConsumptionCalculator.ELECTRIC -> R.string.fuel_range_need_battery
                        FuelConsumptionCalculator.GAS -> R.string.fuel_range_need_gas_tank
                        else -> R.string.fuel_range_need_tank
                    }
                )
            )
        }
    }
}

@Composable
private fun ValueLine(label: String, value: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = LocalContentColor.current.copy(alpha = 0.7f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = LocalContentColor.current.copy(alpha = 0.6f),
        modifier = Modifier.padding(start = 4.dp, top = 2.dp)
    )
}

/** С какого момента идёт расход и как вернуть расчёт по всей истории */
@Composable
private fun ResetState(
    resetPending: Boolean,
    consumptionSince: LocalDate?,
    onCancelPending: () -> Unit,
    onClearReset: () -> Unit
) {
    val (hint, actionLabel, action) = when {
        resetPending -> Triple(
            stringResource(R.string.fuel_reset_pending),
            stringResource(R.string.fuel_reset_pending_cancel),
            onCancelPending
        )
        consumptionSince != null -> Triple(
            stringResource(
                R.string.fuel_reset_active,
                consumptionSince.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
            ),
            stringResource(R.string.fuel_reset_undo),
            onClearReset
        )
        else -> return
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp, top = 2.dp)
        )
        TextButton(
            onClick = action,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
        ) {
            Text(text = actionLabel, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun formatAmount(value: Double): String = DecimalFormat("#,##0.0").format(value)
