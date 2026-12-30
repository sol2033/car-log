package com.carlog.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.carlog.R
import com.carlog.domain.model.ConsumableCategories
import com.carlog.domain.model.ConsumableFormRules

/**
 * Интервал замены с переключателем «следить или нет» — общий для настроек расходников,
 * формы расходника и окна ТО. Раньше ненужный интервал надо было догадаться стереть.
 *
 * Выключенный интервал — пустой [value]: отдельного признака нет ни в формах, ни в записи.
 *
 * @param category при её смене забывается число, к которому вернул бы переключатель
 * @param default что подставить при включении, если прежнего числа нет
 */
@Composable
private fun IntervalField(
    title: String,
    label: String,
    category: String,
    value: String,
    default: Int?,
    onValueChange: (String) -> Unit
) {
    // Стёрли число, чтобы набрать другое: поле не должно исчезать из-под пальцев
    var editingEmpty by rememberSaveable(category) { mutableStateOf(false) }
    var lastValue by rememberSaveable(category) { mutableStateOf("") }
    val on = value.isNotBlank() || editingEmpty

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .toggleable(value = on, role = Role.Switch) { turnOn ->
                    if (turnOn) {
                        val restored = lastValue.ifBlank { default?.toString() ?: "" }
                        editingEmpty = restored.isBlank()
                        onValueChange(restored)
                    } else {
                        lastValue = value
                        editingEmpty = false
                        onValueChange("")
                    }
                },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(checked = on, onCheckedChange = null)
        }
        if (on) {
            val error = ConsumableFormRules.intervalError(value)
            OutlinedTextField(
                value = value,
                onValueChange = {
                    editingEmpty = it.isBlank()
                    onValueChange(it)
                },
                label = { Text(label) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                isError = error != null,
                supportingText = when {
                    error != null -> { { Text(error.text()) } }
                    value.isBlank() -> { { Text(stringResource(R.string.interval_empty_hint)) } }
                    else -> null
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** Оба интервала расходника категории [category] */
@Composable
fun IntervalFields(
    category: String,
    mileage: String,
    days: String,
    onMileageChange: (String) -> Unit,
    onDaysChange: (String) -> Unit
) {
    val defaults = ConsumableCategories.DEFAULT_INTERVALS[category]
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        IntervalField(
            stringResource(R.string.by_mileage), stringResource(R.string.mileage_interval_km),
            category, mileage, defaults?.first, onMileageChange
        )
        IntervalField(
            stringResource(R.string.by_time), stringResource(R.string.days_interval_label),
            category, days, defaults?.second, onDaysChange
        )
        Text(
            text = stringResource(R.string.to_consumable_interval_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
