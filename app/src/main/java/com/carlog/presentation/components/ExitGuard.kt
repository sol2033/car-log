package com.carlog.presentation.components

import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import com.carlog.R
import com.carlog.util.FormEdits
import kotlinx.coroutines.delay

/**
 * Уход из формы по стрелке и системной «Назад».
 *
 * @property modifier вешается на корень формы: до первого касания в ней ещё нет ничего своего
 * @property leave уйти; если в форме есть несохранённое — сначала спросить
 */
class ExitGuard(val modifier: Modifier, val leave: () -> Unit)

/** «Назад» из заполненной формы молча выбрасывало всё введённое — теперь приложение спрашивает */
@Composable
fun rememberExitGuard(edits: FormEdits, onExit: () -> Unit): ExitGuard {
    var asking by rememberSaveable { mutableStateOf(false) }
    val leave = { if (edits.isEdited) asking = true else onExit() }

    BackHandler(onBack = leave)

    // С TalkBack и клавиатурой касаний нет: форма считается заполненной сама собой, когда
    // подстановки заведомо закончились
    LaunchedEffect(edits) {
        do delay(AUTOFILL_MILLIS) while (!edits.startEditing())
    }

    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.exit_unsaved_title)) },
            text = { Text(stringResource(R.string.exit_unsaved_text)) },
            confirmButton = {
                TextButton(onClick = { asking = false }) { Text(stringResource(R.string.exit_unsaved_stay)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    asking = false
                    onExit()
                }) { Text(stringResource(R.string.exit_unsaved_leave)) }
            }
        )
    }

    val modifier = remember(edits) {
        Modifier.pointerInput(edits) {
            awaitPointerEventScope {
                while (true) {
                    // Initial — раньше самих полей: нажатие на переключатель уже меняет форму
                    if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) edits.startEditing()
                }
            }
        }
    }
    return ExitGuard(modifier, leave)
}

private const val AUTOFILL_MILLIS = 1_000L
