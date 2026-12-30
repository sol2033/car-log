package com.carlog.presentation.screens.backup

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.carlog.R
import com.carlog.presentation.screens.settings.CloudBackupSection
import com.carlog.presentation.screens.settings.SettingsSection
import com.carlog.presentation.screens.settings.SettingsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(
    onNavigateBack: () -> Unit,
    onNavigateToRestoreBackup: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val cloudBackupState by viewModel.cloudBackupState.collectAsState()
    val context = LocalContext.current

    // Возврат из системного диалога «работа в фоне»: подсказка должна исчезнуть сразу,
    // а не при следующем открытии экрана
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshCloudBackupState()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    
    val isExporting by viewModel.isExporting.collectAsState()

    // Точка отката появляется после восстановления — и после перезапуска её видно здесь
    var rollbackPointTime by remember { mutableStateOf<Long?>(null) }
    var showRollbackDialog by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { rollbackPointTime = viewModel.rollbackPointTime() }
    
    // Лончер для экспорта
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        // Ход и итог — в ExportRunner: от экрана они не зависят
        uri?.let { viewModel.startExport(it) }
    }
    
    // Лончер для импорта
    var pickedImport by rememberSaveable { mutableStateOf<Uri?>(null) }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        // Не сразу: импорт заменяет все данные, а в списке файлов легко промахнуться
        if (uri != null) pickedImport = uri
    }
    pickedImport?.let { uri ->
        ImportConfirmDialog(
            onConfirm = {
                pickedImport = null
                // Ход, итог и перезапуск — в RestoreRunner и RestoreOverlay, от экрана они не зависят
                viewModel.startImport(uri)
            },
            onDismiss = { pickedImport = null }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.backup_screen_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
        ) {
            // === Облачное резервное копирование (Яндекс.Диск) ===
            CloudBackupSection(
                cloudBackupState = cloudBackupState,
                onConnectYandex = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(viewModel.getYandexAuthUrl()))
                    // Браузера может не быть вовсе — приложение падало
                    try {
                        context.startActivity(intent)
                    } catch (e: ActivityNotFoundException) {
                        Toast.makeText(context, context.getString(R.string.cloud_no_browser), Toast.LENGTH_LONG).show()
                    }
                },
                onAutoBackupToggle = { enabled ->
                    viewModel.setAutoBackupEnabled(enabled)
                },
                onAutoDeleteToggle = { enabled ->
                    viewModel.setAutoDeleteOldBackups(enabled)
                },
                onWifiOnlyToggle = { enabled ->
                    viewModel.setWifiOnly(enabled)
                },
                onManualBackup = {
                    viewModel.createManualBackup()
                },
                onCancelManualBackup = {
                    viewModel.cancelManualBackup()
                },
                onRestoreBackup = {
                    onNavigateToRestoreBackup()
                },
                onDismissBatteryHint = {
                    viewModel.dismissBatteryHint()
                },
                backupLog = { viewModel.backupLogEntries() },
                backupLogText = { viewModel.backupLogForSharing() },
                onDisconnect = {
                    viewModel.disconnectCloudBackup()
                }
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            // === Ручное резервное копирование ===
            SettingsSection(title = stringResource(R.string.settings_backup_title))
            
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_export_data)) },
                supportingContent = { Text(stringResource(R.string.settings_export_description)) },
                leadingContent = {
                    Icon(Icons.Default.FileDownload, contentDescription = null)
                },
                modifier = Modifier.clickable(enabled = !isExporting) {
                    exportLauncher.launch(viewModel.generateBackupFileName())
                }
            )
            
            if (isExporting) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                )
            }
            
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_import_data)) },
                supportingContent = { Text(stringResource(R.string.settings_import_description)) },
                leadingContent = {
                    Icon(Icons.Default.FileUpload, contentDescription = null)
                },
                modifier = Modifier.clickable {
                    importLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                }
            )
            

            rollbackPointTime?.let { time ->
                ListItem(
                    headlineContent = { Text(stringResource(R.string.rollback_title)) },
                    supportingContent = {
                        Text(stringResource(R.string.rollback_subtitle, formatRollbackTime(time)))
                    },
                    leadingContent = { Icon(Icons.Default.Restore, contentDescription = null) },
                    modifier = Modifier.clickable { showRollbackDialog = true }
                )
            }
        }
    }

    val pendingRollback = rollbackPointTime
    if (showRollbackDialog && pendingRollback != null) {
        AlertDialog(
            onDismissRequest = { showRollbackDialog = false },
            title = { Text(stringResource(R.string.rollback_confirm_title)) },
            text = { Text(stringResource(R.string.rollback_confirm_text, formatRollbackTime(pendingRollback))) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRollbackDialog = false
                        viewModel.startRollback()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.rollback_confirm_button)) }
            },
            dismissButton = {
                TextButton(onClick = { showRollbackDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
internal fun ImportConfirmDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.restore_confirm_title)) },
        text = {
            Text(
                stringResource(R.string.import_confirm_text) + "\n\n" + stringResource(R.string.restore_rollback_note) +
                    "\n\n" + stringResource(R.string.restore_restart_note)
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) { Text(stringResource(R.string.import_confirm_button)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

private fun formatRollbackTime(time: Long): String =
    java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date(time))
