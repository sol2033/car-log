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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.carlog.R
import com.carlog.util.moneyLabel
import com.carlog.domain.model.AdBlueInput
import com.carlog.domain.model.AdditiveInput
import com.carlog.util.UiText

/** Строка с переключателем: нажимается целиком */
@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Необязательное поле с числом или деньгами */
@Composable
fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: UiText? = null,
    hint: String? = null,
    decimal: Boolean = true,
    money: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (decimal) KeyboardType.Decimal else KeyboardType.Number),
        visualTransformation = if (money) MoneyVisualTransformation else VisualTransformation.None,
        isError = error != null,
        supportingText = (error?.text() ?: hint)?.let { { Text(it) } },
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
fun AdditiveFields(value: AdditiveInput, onChange: (AdditiveInput) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SwitchRow(stringResource(R.string.additive_switch), value.on, { onChange(value.copy(on = it)) })
        if (value.on) {
            OutlinedTextField(
                value = value.name,
                onValueChange = { onChange(value.copy(name = it)) },
                label = { Text(stringResource(R.string.additive_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            NumberField(
                value.cost, { onChange(value.copy(cost = it)) }, moneyLabel(R.string.additive_cost),
                error = value.error, money = true
            )
        }
    }
}

@Composable
fun AdBlueFields(value: AdBlueInput, onChange: (AdBlueInput) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SwitchRow(stringResource(R.string.adblue_switch), value.on, { onChange(value.copy(on = it)) })
        if (value.on) {
            NumberField(
                value.liters, { onChange(value.copy(liters = it)) }, stringResource(R.string.adblue_liters),
                error = value.litersError, hint = stringResource(R.string.optional)
            )
            NumberField(
                value.cost, { onChange(value.copy(cost = it)) }, moneyLabel(R.string.adblue_cost),
                error = value.costError, money = true
            )
        }
    }
}
