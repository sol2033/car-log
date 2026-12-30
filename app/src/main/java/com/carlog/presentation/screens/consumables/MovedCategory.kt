package com.carlog.presentation.screens.consumables

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.carlog.R
import com.carlog.domain.model.ConsumableCategories
import com.carlog.presentation.components.ConfirmDeleteDialog

/** Лиловый: ни с одним цветом «светофора» и с синим «не добавлен» не спутать */
@Composable
internal fun movedCategoryColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF4A3560) else Color(0xFFE1BEE7)

/** «Убрано в этой версии» и где это теперь указывать */
@Composable
internal fun MovedCategoryText(category: String) {
    val hint = ConsumableCategories.MOVED[category] ?: return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.moved_title), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
        Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
    }
}

/** На экране записи: заменять её нечем, можно только убрать с глаз — деньги и история останутся */
@Composable
internal fun MovedCategoryCard(category: String, isActive: Boolean, onMoveToHistory: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(containerColor = movedCategoryColor()),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MovedCategoryText(category)
            if (isActive) Button(onClick = { confirming = true }) { Text(stringResource(R.string.moved_to_history)) }
        }
    }
    if (confirming) ConfirmDeleteDialog(
        title = stringResource(R.string.moved_to_history_question), text = stringResource(R.string.moved_to_history_text),
        confirmLabel = stringResource(R.string.moved_to_history), onConfirm = onMoveToHistory, onDismiss = { confirming = false }
    )
}
