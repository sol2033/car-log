package com.carlog.presentation.screens.parts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carlog.R
import com.carlog.presentation.components.QuantityStepper

/**
 * «Сколько сломалось» в окне поломки — только у позиции из нескольких штук.
 *
 * По умолчанию сломаны все: так окно ведёт себя как до 1.4.1, и позиция делится,
 * лишь когда пользователь сам уменьшит число. Подсказка говорит, что именно произойдёт.
 */
@Composable
fun BrokenQuantityField(quantity: Int, brokenCount: Int, onBrokenCountChange: (Int) -> Unit) {
    if (quantity <= 1) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        QuantityStepper(
            quantity = brokenCount,
            onQuantityChange = { onBrokenCountChange(it.coerceIn(1, quantity)) },
            label = stringResource(R.string.broken_quantity_label),
            max = quantity
        )
        Text(
            text = if (brokenCount < quantity) {
                stringResource(R.string.broken_quantity_split_hint, brokenCount, quantity - brokenCount)
            } else {
                stringResource(R.string.broken_quantity_all_hint, quantity)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
