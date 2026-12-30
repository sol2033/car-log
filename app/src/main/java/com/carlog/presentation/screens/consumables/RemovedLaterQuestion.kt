package com.carlog.presentation.screens.consumables

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.carlog.R
import com.carlog.domain.model.Consumable
import com.carlog.presentation.components.storedLabel
import com.carlog.util.formatNumber

/**
 * Последний расходник категории снят позже новой установки, а нового после него нет
 * (`ConsumableChainRepair.removedLater`). Стоит ли новый сейчас, по данным не понять: раньше
 * он молча записывался снятым, и категория оставалась без отсчёта ресурса и напоминаний.
 *
 * Общий для формы расходника и формы ТО; в ТО категорий может быть несколько.
 */
data class RemovedLaterQuestion(val removed: List<Consumable>, val installationMileage: Int) {
    /** К чему относится ответ: другие расходники или другой пробег — вопрос задаётся заново */
    val key: Pair<Set<Long>, Int> get() = removed.map { it.id }.toSet() to installationMileage
}

@Composable
fun RemovedLaterDialog(question: RemovedLaterQuestion, onDismiss: () -> Unit, onAnswer: (isCurrent: Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.removed_later_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                question.removed.forEach {
                    Text(
                        stringResource(
                            R.string.removed_later_line,
                            storedLabel(it.category),
                            formatNumber(it.replacementMileage ?: 0),
                            formatNumber(question.installationMileage)
                        )
                    )
                }
                Text(stringResource(R.string.removed_later_question))
            }
        },
        confirmButton = {
            TextButton(onClick = { onAnswer(true) }) { Text(stringResource(R.string.removed_later_current)) }
        },
        dismissButton = {
            TextButton(onClick = { onAnswer(false) }) { Text(stringResource(R.string.removed_later_removed)) }
        }
    )
}
