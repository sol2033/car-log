package com.carlog.presentation.screens.settings

import com.carlog.presentation.components.ActionErrors
import com.carlog.data.backup.BackupErrorType
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.carlog.BuildConfig
import com.carlog.data.backup.BackupEventLog
import com.carlog.data.backup.BackupInfo
import com.carlog.data.backup.BackupLock
import com.carlog.data.backup.ExportRunner
import com.carlog.data.backup.BackupLogEntry
import com.carlog.data.backup.BackupLogStore
import com.carlog.data.backup.RestoreKind
import com.carlog.data.backup.PendingRestore
import com.carlog.data.backup.RestoreRunner
import com.carlog.data.backup.RestoreSafety
import com.carlog.data.backup.BackupPrefs
import com.carlog.data.backup.BackupScheduler
import com.carlog.data.backup.BatteryOptimizationHintPolicy
import com.carlog.data.backup.CloudBackupManager
import com.carlog.data.backup.YandexAuthManager
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.Currency
import com.carlog.data.preferences.ThemeMode
import com.carlog.util.BatteryOptimizationHelper
import com.carlog.util.DatabaseBackup
import com.carlog.util.openForOverwrite
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

/** Чего ждёт ручная копия, поставленная в очередь */
enum class ManualBackupWaiting {
    /** Интернета */
    NETWORK,

    /** Паузы перед повтором после сбоя */
    RETRY;

    companion object {
        /** @param works состояние задачи и сколько попыток уже было; null — копия идёт или её нет */
        fun of(works: List<Pair<WorkInfo.State, Int>>): ManualBackupWaiting? {
            val active = works.filterNot { (state, _) -> state.isFinished }
            if (active.isEmpty() || active.any { (state, _) -> state == WorkInfo.State.RUNNING }) return null
            return if (active.any { (_, attempts) -> attempts > 0 }) RETRY else NETWORK
        }
    }
}

data class CloudBackupState(
    val isConnected: Boolean = false,
    val lastBackupTimestamp: Long = 0L,
    val autoBackupEnabled: Boolean = false,
    val autoDeleteOldBackups: Boolean = true,
    val wifiOnly: Boolean = false,
    val isLoading: Boolean = false,
    /** Ручная копия не идёт, а ждёт: чего именно */
    val manualWaiting: ManualBackupWaiting? = null,
    val hasPendingBackup: Boolean = false,
    /** Сбои повторяются и приложение под ограничением Doze — предлагаем снять его */
    val showBatteryHint: Boolean = false,
    /** Почему не удалась последняя ручная копия */
    val manualError: BackupErrorType? = null
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val appPreferences: AppPreferences,
    private val cloudBackupManager: CloudBackupManager,
    private val backupScheduler: BackupScheduler,
    private val yandexAuthManager: YandexAuthManager,
    private val backupLogStore: BackupLogStore,
    private val restoreSafety: RestoreSafety,
    private val restoreRunner: RestoreRunner,
    private val pendingRestore: PendingRestore,
    private val exportRunner: ExportRunner,
    private val reminderScheduler: com.carlog.data.reminders.ReminderScheduler,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val databaseBackup = DatabaseBackup(context, restoreSafety, pendingRestore)
    private val backupPrefs = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)

    /** Настройка не записалась (кончилось место) — сообщение вместо падения */
    val actionErrors = ActionErrors()

    private val _cloudBackupState = MutableStateFlow(CloudBackupState())
    val cloudBackupState: StateFlow<CloudBackupState> = _cloudBackupState.asStateFlow()

    init {
        loadCloudBackupState()
        observeBackupWorkStatus()
        observeManualBackupWorkStatus()
        observeYandexAuthState()
    }

    private fun observeBackupWorkStatus() {
        viewModelScope.launch {
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWorkFlow(BackupScheduler.BACKUP_WORK_NAME)
                .collect { workInfos ->
                    val hasPending = workInfos.any {
                        it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED
                    }
                    _cloudBackupState.value = _cloudBackupState.value.copy(hasPendingBackup = hasPending)
                    // Автокопия закончилась при открытом экране — дата на нём оставалась прежней
                    if (workInfos.none { it.state == WorkInfo.State.RUNNING }) loadCloudBackupState()
                }
        }
    }

    /**
     * Прогресс ручного бэкапа берём у самой задачи.
     *
     * Раньше `isLoading` включался и тут же выключался вокруг постановки задачи в очередь:
     * кнопка блокировалась на микросекунды, видимой реакции не было — и человек жал ещё раз,
     * плодя параллельные заливки.
     */
    private fun observeManualBackupWorkStatus() {
        viewModelScope.launch {
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWorkFlow(BackupScheduler.MANUAL_BACKUP_WORK_NAME)
                .collect { workInfos ->
                    val isRunning = workInfos.any { !it.state.isFinished }
                    _cloudBackupState.value = _cloudBackupState.value.copy(
                        isLoading = isRunning,
                        manualWaiting = ManualBackupWaiting.of(workInfos.map { it.state to it.runAttemptCount })
                    )
                    // Задача завершилась — подтянуть свежую дату копии и статус подсказки
                    if (!isRunning) loadCloudBackupState()
                }
        }
    }

    private fun observeYandexAuthState() {
        viewModelScope.launch {
            yandexAuthManager.isConnectedFlow.collect {
                loadCloudBackupState()
            }
        }
    }

    private fun loadCloudBackupState() {
        val lastBackupTimestamp = backupPrefs.getLong(BackupPrefs.KEY_LAST_BACKUP, 0L)
        val autoBackupEnabled = backupPrefs.getBoolean(BackupPrefs.KEY_AUTO_BACKUP, false)
        val autoDeleteOldBackups = backupPrefs.getBoolean(BackupPrefs.KEY_AUTO_DELETE, true)
        val wifiOnly = backupPrefs.getBoolean(BackupPrefs.KEY_WIFI_ONLY, false)

        _cloudBackupState.value = _cloudBackupState.value.copy(
            isConnected = yandexAuthManager.isConnected(),
            lastBackupTimestamp = lastBackupTimestamp,
            autoBackupEnabled = autoBackupEnabled,
            autoDeleteOldBackups = autoDeleteOldBackups,
            wifiOnly = wifiOnly,
            showBatteryHint = shouldShowBatteryHint(),
            // Пока идёт новая попытка, о прошлой не напоминаем
            manualError = if (_cloudBackupState.value.isLoading) null else BackupEventLog.manualFailure(
                backupLogStore.entries(), since = backupPrefs.getLong(BackupPrefs.KEY_CONNECTED_AT, 0L)
            )
        )
    }

    /**
     * Подсказку про оптимизацию батареи показываем не всем подряд, а только когда сбои
     * повторяются и ограничение на приложении действительно стоит.
     */
    private fun shouldShowBatteryHint(): Boolean = BatteryOptimizationHintPolicy.shouldShow(
        consecutiveFailures = BackupEventLog.consecutiveFailures(backupLogStore.entries()),
        alreadyExempt = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context),
        dismissed = backupPrefs.getBoolean(BackupPrefs.KEY_BATTERY_HINT_DISMISSED, false)
    )

    /**
     * Перечитать состояние экрана. Нужно при возврате из системного диалога разрешения:
     * подсказка должна исчезнуть сразу, а не при следующем открытии настроек.
     */
    fun refreshCloudBackupState() = loadCloudBackupState()

    // === Тема ===

    val themeMode: StateFlow<ThemeMode> = appPreferences.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeMode.SYSTEM)

    fun setThemeMode(mode: ThemeMode) {
        actionErrors.launch(viewModelScope) { appPreferences.setThemeMode(mode) }
    }

    // === Валюта ===

    val currency: StateFlow<Currency> = appPreferences.currency
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Currency.RUB)

    fun setCurrency(currency: Currency) {
        actionErrors.launch(viewModelScope) { appPreferences.setCurrency(currency) }
    }

    // Учёт расхода масла: выключение прячет интерфейс, данные остаются
    val oilConsumptionEnabled: StateFlow<Boolean> = appPreferences.oilConsumptionEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    // === Напоминания о сроках (1.5.0) ===

    val remindersEnabled: StateFlow<Boolean> = appPreferences.remindersEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun setRemindersEnabled(enabled: Boolean) {
        actionErrors.launch(viewModelScope) {
            appPreferences.setRemindersEnabled(enabled)
            reminderScheduler.apply(enabled)
        }
    }

    // === Колёса ===

    val treadTrackingEnabled: StateFlow<Boolean> = appPreferences.treadTrackingEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setTreadTrackingEnabled(enabled: Boolean) {
        actionErrors.launch(viewModelScope) { appPreferences.setTreadTrackingEnabled(enabled) }
    }

    val tireSeasonReminderEnabled: StateFlow<Boolean> = appPreferences.tireSeasonReminderEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setTireSeasonReminderEnabled(enabled: Boolean) {
        actionErrors.launch(viewModelScope) { appPreferences.setTireSeasonReminderEnabled(enabled) }
    }

    val tireSeasonDates: StateFlow<com.carlog.domain.model.TireSeasonDates> = appPreferences.tireSeasonDates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.carlog.domain.model.TireSeasonDates())

    fun setTireSeasonDates(dates: com.carlog.domain.model.TireSeasonDates) {
        actionErrors.launch(viewModelScope) { appPreferences.setTireSeasonDates(dates) }
    }

    fun setOilConsumptionEnabled(enabled: Boolean) {
        actionErrors.launch(viewModelScope) { appPreferences.setOilConsumptionEnabled(enabled) }
    }

    // В чём показывать и вводить доливы и расход масла — только показ, база в литрах
    val oilVolumeUnit: StateFlow<com.carlog.domain.model.OilVolumeUnit> = appPreferences.oilVolumeUnit
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.carlog.domain.model.OilVolumeUnit.LITERS)

    fun setOilVolumeUnit(unit: com.carlog.domain.model.OilVolumeUnit) {
        actionErrors.launch(viewModelScope) { appPreferences.setOilVolumeUnit(unit) }
    }

    // === Язык ===

    val language: StateFlow<String> = appPreferences.language
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "ru")

    /** @param onSaved язык записан — экран пора пересоздать */
    fun setLanguage(languageCode: String, onSaved: () -> Unit) {
        actionErrors.launch(viewModelScope) {
            appPreferences.setLanguage(languageCode)
            onSaved()
        }
    }

    // === Экспорт/Импорт (ручной бэкап) ===

    val isExporting: StateFlow<Boolean> = exportRunner.isRunning

    /** Экспорт в выбранный файл. Идёт в [ExportRunner]: уход с экрана не прячет его итог */
    fun startExport(uri: Uri) {
        exportRunner.start {
            withContext(Dispatchers.IO) {
                val stream = context.contentResolver.openForOverwrite(uri) ?: throw IOException()
                databaseBackup.exportToJson(stream)
            }
        }
    }

    /**
     * Импорт из выбранного файла. Идёт в [RestoreRunner], а не в экране: поворот или «Назад»
     * обрывали корутину экрана, когда база была уже подменена, и перезапуска не происходило.
     */
    fun startImport(uri: Uri) {
        restoreRunner.start(
            RestoreKind.IMPORT,
            salvage = { importFrom(uri, allowDamaged = true) }
        ) { importFrom(uri, allowDamaged = false) }
    }

    private suspend fun importFrom(uri: Uri, allowDamaged: Boolean) = withContext(Dispatchers.IO) {
        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException()
        stream.use { databaseBackup.importFromJson(it, allowDamaged) }
    }

    fun generateBackupFileName(): String = databaseBackup.generateBackupFileName()

    // === Откат восстановления ===

    /** Когда сделана копия базы перед последним восстановлением; null — откатывать нечего */
    suspend fun rollbackPointTime(): Long? = withContext(Dispatchers.IO) { restoreSafety.rollbackPointTime() }

    /** Вернуть базу, какой она была до последнего восстановления. Дальше — перезапуск */
    fun startRollback() {
        restoreRunner.start(RestoreKind.ROLLBACK) {
            withContext(Dispatchers.IO) { BackupLock.forRestore { runCatching { restoreSafety.rollback() } } }
        }
    }

    // === Яндекс.Диск ===

    /** URL для открытия браузера — начало OAuth-авторизации */
    fun getYandexAuthUrl(): String = yandexAuthManager.getAuthUrl()

    /**
     * Включить/выключить автоматическое резервное копирование
     */
    fun setAutoBackupEnabled(enabled: Boolean) {
        backupPrefs.edit().putBoolean(BackupPrefs.KEY_AUTO_BACKUP, enabled).apply()
        if (!enabled) backupScheduler.cancelScheduledBackup()
        else if (!backupPrefs.contains(BackupPrefs.KEY_LAST_CHANGE)) viewModelScope.launch {
            // Записи приехали на новый телефон копией Google, а отметка об их правке — нет:
            // без неё автокопия ждала бы первой правки
            if (withContext(Dispatchers.IO) { restoreSafety.hasRecords() }) backupScheduler.notifyDataChanged()
        }
        loadCloudBackupState()
    }

    /**
     * Включить/выключить автоудаление старых копий
     */
    fun setAutoDeleteOldBackups(enabled: Boolean) {
        backupPrefs.edit().putBoolean(BackupPrefs.KEY_AUTO_DELETE, enabled).apply()
        loadCloudBackupState()
    }

    /**
     * Ограничить автоматические копии домашним Wi-Fi.
     * На ручную копию не влияет: её человек запускает осознанно.
     */
    fun setWifiOnly(enabled: Boolean) {
        backupPrefs.edit().putBoolean(BackupPrefs.KEY_WIFI_ONLY, enabled).apply()
        backupScheduler.applyNetworkSetting()
        loadCloudBackupState()
    }

    /**
     * Создать резервную копию вручную (по кнопке).
     * Состояние кнопки ведёт [observeManualBackupWorkStatus] по реальному статусу задачи.
     */
    fun createManualBackup() {
        _cloudBackupState.value = _cloudBackupState.value.copy(manualError = null)
        backupScheduler.triggerManualBackup()
    }

    /** Не ждать связи: копия снимается с очереди */
    fun cancelManualBackup() = backupScheduler.cancelManualBackup()

    // === Журнал резервного копирования ===

    /** Последние события бэкапа — от новых к старым */
    fun backupLogEntries(): List<BackupLogEntry> = backupLogStore.entries()

    /** Текст для отправки в поддержку: только техническая сводка, без данных пользователя */
    fun backupLogForSharing(): String = backupLogStore.formatForSharing(
        appVersion = BuildConfig.VERSION_NAME,
        device = "${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE}"
    )

    /** Пользователь закрыл подсказку про оптимизацию батареи — больше не показываем */
    fun dismissBatteryHint() {
        backupPrefs.edit().putBoolean(BackupPrefs.KEY_BATTERY_HINT_DISMISSED, true).apply()
        loadCloudBackupState()
    }

    /**
     * Получить список резервных копий с Яндекс.Диска
     */
    suspend fun getAvailableBackups(): Result<List<BackupInfo>> {
        return cloudBackupManager.getAvailableBackups()
    }

    /**
     * Восстановить данные из резервной копии
     * @param remotePath путь на Яндекс.Диске, например "disk:/CarLog/CarLog_Backup_xxx.zip"
     */
    fun startCloudRestore(remotePath: String) {
        // База закрывается внутри, уже после того как всё скачано: при обрыве связи
        // на середине приложение остаётся с рабочей базой и прежними данными
        restoreRunner.start(
            RestoreKind.CLOUD,
            salvage = { cloudBackupManager.restoreBackup(remotePath, allowDamaged = true) }
        ) { cloudBackupManager.restoreBackup(remotePath) }
    }

    /**
     * Отключить Яндекс.Диск
     */
    fun disconnectCloudBackup() {
        backupPrefs.edit().putBoolean(BackupPrefs.KEY_AUTO_BACKUP, false).apply()
        // И ручную: закончившись, она записала бы дату копии на отключённом Диске
        backupScheduler.cancelScheduledBackup()
        backupScheduler.cancelManualBackup()
        yandexAuthManager.clearToken()
        loadCloudBackupState()
    }
}
