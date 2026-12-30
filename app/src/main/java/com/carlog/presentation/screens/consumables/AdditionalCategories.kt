package com.carlog.presentation.screens.consumables

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.carlog.R
import com.carlog.domain.model.ConsumableCategories
import com.carlog.presentation.components.storedLabel

/** Галочки дополнительных категорий — в настройках и при первом входе в раздел */
@Composable
fun AdditionalCategories(state: ConsumableSettingsState, onToggle: (String) -> Unit) {
    Column {
        state.additionalCategories.forEach { category ->
            // Общий ремень и отдельные — два варианта одного и того же: какой стоит, решает машина
            when (category) {
                ConsumableCategories.ACCESSORY_BELT -> BeltHeader(stringResource(R.string.belts_common))
                ConsumableCategories.SEPARATE_BELTS.first() -> BeltHeader(stringResource(R.string.belts_separate))
            }
            val checked = category in state.selectedCategories
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = checked, role = Role.Checkbox) { onToggle(category) }
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Text(
                    text = storedLabel(category),
                    modifier = Modifier.padding(start = 12.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }
}

@Composable
private fun BeltHeader(text: String) = Text(
    text = text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = 8.dp)
)
