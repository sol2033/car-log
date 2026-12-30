package com.carlog.presentation.screens.backup

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.carlog.R
import com.carlog.data.backup.BackupLock
import com.carlog.data.backup.RestoreNotice
import com.carlog.data.backup.RestoreRunner
import com.carlog.data.backup.RestoreState

/** Итог восстановления после перезапуска приложения — пока его не закроют ([RestoreNotice]) */
@Composable
fun RestoreNoticeDialog() {
    val context = LocalContext.current
    var text by remember { mutableStateOf(RestoreNotice.read(context)) }
    text?.let { message ->
        val close = {
            RestoreNotice.clear(context)
            text = null
        }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.restore_notice_title)) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.ok)) } }
        )
    }
}

/**
 * Ход восстановления — поверх любого экрана. Пока база подменяется, пользоваться приложением
 * нельзя: правка со старого экрана легла бы поверх восстановленных данных.
 */
@Composable
fun RestoreOverlay(runner: RestoreRunner) {
    val state by runner.state.collectAsState()
    // Идёт заливка копии: база ещё не тронута, и отказаться можно
    val waiting by BackupLock.waiting.collectAsState()
    val context = LocalContext.current

    when (val current = state) {
        RestoreState.Idle -> Unit
        is RestoreState.Running -> if (waiting != null) AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(stringResource(R.string.restore_waiting_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.restore_waiting_text))
                }
            },
            confirmButton = {
                TextButton(onClick = { waiting?.complete(Unit) }) { Text(stringResource(R.string.cancel)) }
            }
        ) else AlertDialog(
            onDismissRequest = {},
            properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
            title = { Text(stringResource(R.string.restore_progress_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.restore_progress_text))
                }
            },
            confirmButton = {}
        )
        is RestoreState.Failed -> if (current.salvage != null) AlertDialog(
            onDismissRequest = runner::consumeFailure,
            title = {
                Text(
                    stringResource(
                        if (current.mediaElsewhere != null) R.string.restore_media_elsewhere_title
                        else R.string.restore_salvage_title
                    )
                )
            },
            text = {
                Text(
                    current.mediaElsewhere?.let { stringResource(R.string.restore_media_elsewhere_text, it) }
                        ?: stringResource(R.string.restore_salvage_text)
                )
            },
            confirmButton = {
                TextButton(onClick = runner::salvage) { Text(stringResource(R.string.restore_salvage_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = runner::consumeFailure) { Text(stringResource(R.string.cancel)) }
            }
        ) else LaunchedEffect(current) {
            Toast.makeText(
                context,
                restoreResultMessage(context, current.kind, Result.failure(current.error)),
                Toast.LENGTH_LONG
            ).show()
            runner.consumeFailure()
        }
    }
}
