package com.carlog.data.backup

import java.util.UUID
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Планировщик резервного копирования.
 * Debouncing: каждое изменение данных перезапускает 5-минутный таймер.
 * AutoBackupWorker требует интернет — загружает данные на Яндекс.Диск.
 */
@Singleton
class BackupScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val yandexAuthManager: YandexAuthManager
) {
    companion object {
        const val BACKUP_WORK_NAME = "auto_backup_work"

        /**
         * У ручного бэкапа теперь тоже уникальное имя. Раньше здесь был обычный `enqueue`:
         * кнопка разблокировалась мгновенно, видимой реакции не было, человек нажимал ещё
         * раз — и параллельные заливки мешали друг другу до таймаута.
         */
        const val MANUAL_BACKUP_WORK_NAME = "manual_backup_work"

        private const val BACKUP_DELAY_MINUTES = 5L
    }

    private val prefs by lazy {
        context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)
    }

    /** Слушатель фьючерса короткий (проверить состояние и поставить задачу) — отдельный поток не нужен */
    private val directExecutor = Executor { it.run() }

    private val _lastChangeTimestamp = MutableStateFlow(0L)
    val lastChangeTimestamp: StateFlow<Long> = _lastChangeTimestamp

    /**
     * Вызывается после каждого изменения данных.
     * Запускает/перезапускает задачу бэкапа через 5 минут.
     */
    fun notifyDataChanged() {
        val autoBackupEnabled = prefs.getBoolean(BackupPrefs.KEY_AUTO_BACKUP, false)

        val now = System.currentTimeMillis()
        // Отметку ставим всегда: по ней догоняющий бэкап поймёт, что есть несохранённые
        // изменения, даже если автосохранение включат позже
        val lastBackup = prefs.getLong(BackupPrefs.KEY_LAST_BACKUP, 0L)
        prefs.edit().apply {
            putLong(BackupPrefs.KEY_LAST_CHANGE, now)
            val corrected = BackupCatchUpPolicy.lastBackupOnChange(lastBackup, now)
            if (corrected != lastBackup) putLong(BackupPrefs.KEY_LAST_BACKUP, corrected)
        }.apply()

        if (!autoBackupEnabled || !yandexAuthManager.isConnected()) return

        _lastChangeTimestamp.value = now

        scheduleAutoBackup(BackupTrigger.AUTO, TimeUnit.MINUTES.toMillis(BACKUP_DELAY_MINUTES))
    }

    /**
     * База подменена, сейчас процесс перезапустится. `commit()`, а не `apply()`: отложенная
     * запись погибла бы вместе с процессом. Саму копию ставит следующий запуск.
     */
    fun markRestored() {
        prefs.edit().putBoolean(BackupPrefs.KEY_RESTORED, true).commit()
    }

    fun cancelScheduledBackup() {
        WorkManager.getInstance(context).cancelUniqueWork(BACKUP_WORK_NAME)
    }

    fun cancelManualBackup() {
        WorkManager.getInstance(context).cancelUniqueWork(MANUAL_BACKUP_WORK_NAME)
    }

    /**
     * «Только по Wi-Fi» переключили: условие меняется и у копии, которая уже ждёт. Время запуска
     * и счётчик попыток при этом сохраняются, идущую заливку это не обрывает.
     */
    fun applyNetworkSetting() {
        val workManager = WorkManager.getInstance(context)
        val future = workManager.getWorkInfosForUniqueWork(BACKUP_WORK_NAME)
        future.addListener({
            runCatching { future.get() }.getOrNull().orEmpty()
                .filterNot { it.state.isFinished }
                .forEach { info ->
                    val delay = info.initialDelayMillis
                    val trigger = if (delay == 0L) BackupTrigger.CATCH_UP else BackupTrigger.AUTO
                    runCatching { workManager.updateWork(buildAutoBackupRequest(trigger, delay, info.id)) }
                }
        }, directExecutor)
    }

    /** Запустить бэкап немедленно (по кнопке пользователя) */
    fun triggerManualBackup() {
        val request = OneTimeWorkRequestBuilder<ManualBackupWorker>()
            .setConstraints(
                // Ручной бэкап не ограничиваем настройкой «только по Wi-Fi»: человек
                // нажал кнопку осознанно, и задача, молча ждущая Wi-Fi, выглядела бы зависшей
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setInputData(triggerData(BackupTrigger.MANUAL))
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                BackupRetryPolicy.BACKOFF_SECONDS,
                TimeUnit.SECONDS
            )
            .build()

        // KEEP, а не REPLACE: повторное нажатие не должно обрывать идущую заливку
        WorkManager.getInstance(context)
            .enqueueUniqueWork(MANUAL_BACKUP_WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    /**
     * Догоняющий бэкап при открытии приложения — и при возврате в него: экран живёт сутками,
     * и копия, провалившаяся ночью, иначе ждала бы следующей правки.
     *
     * Нужен потому, что фоновая задача может не доехать: прошивки Huawei, Xiaomi и им
     * подобных морозят фоновые процессы. Пока приложение открыто, помешать этому нельзя.
     */
    fun triggerCatchUpBackupIfNeeded() {
        if (prefs.getBoolean(BackupPrefs.KEY_RESTORED, false)) {
            // Восстановление — такое же изменение данных, как правка: копия через 5 минут
            prefs.edit().remove(BackupPrefs.KEY_RESTORED).apply()
            notifyDataChanged()
            return
        }
        val shouldRun = BackupCatchUpPolicy.shouldRun(
            autoBackupEnabled = prefs.getBoolean(BackupPrefs.KEY_AUTO_BACKUP, false),
            isConnected = yandexAuthManager.isConnected(),
            lastDataChange = prefs.getLong(BackupPrefs.KEY_LAST_CHANGE, 0L),
            lastBackup = prefs.getLong(BackupPrefs.KEY_LAST_BACKUP, 0L),
            now = System.currentTimeMillis()
        )
        if (!shouldRun) return

        scheduleAutoBackup(BackupTrigger.CATCH_UP, delayMs = 0)
    }

    /**
     * Ставит задачу автобэкапа, не обрывая уже идущую заливку.
     *
     * REPLACE во время активной заливки отменял бы её на полпути: потраченный трафик
     * впустую, а изменение, ради которого всё затевалось, осталось бы несохранённым.
     * Поэтому если задача уже выполняется — становимся в очередь за ней.
     */
    private fun scheduleAutoBackup(trigger: BackupTrigger, delayMs: Long) {
        val workManager = WorkManager.getInstance(context)
        val request = buildAutoBackupRequest(trigger, delayMs)
        val future = workManager.getWorkInfosForUniqueWork(BACKUP_WORK_NAME)

        future.addListener({
            val infos = runCatching { future.get() }.getOrNull().orEmpty()
            val states = infos.map { it.state }
            // Копия уже пробует снова сама: замена обнуляла бы ей счётчик при каждом возврате
            // в приложение, и о настоящем сбое никто бы не узнал
            if (trigger == BackupTrigger.CATCH_UP && BackupQueuePolicy.isRetrying(infos)) return@addListener

            // Нюанс APPEND_OR_REPLACE: пристроенная задача — потомок в цепочке, и если идущая
            // заливка окончательно провалится (после всех повторов), потомок не выполнится.
            // Это приемлемо: пользователь в таком случае уже увидел уведомление об ошибке,
            // а несохранённое изменение подхватит догоняющий бэкап при следующем открытии
            // приложения или ближайшая правка данных.
            val policy = BackupQueuePolicy.next(states)
            if (policy != null) runCatching { workManager.enqueueUniqueWork(BACKUP_WORK_NAME, policy, request) }
        }, directExecutor)
    }

    private fun buildAutoBackupRequest(
        trigger: BackupTrigger,
        delayMs: Long,
        id: UUID = UUID.randomUUID()
    ): OneTimeWorkRequest {
        val wifiOnly = prefs.getBoolean(BackupPrefs.KEY_WIFI_ONLY, false)

        return OneTimeWorkRequestBuilder<AutoBackupWorker>()
            .setId(id)
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(
                        if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
                    )
                    .setRequiresBatteryNotLow(true)
                    .build()
            )
            .setInputData(triggerData(trigger))
            // Разовый сетевой затык больше не хоронит копию: повторим с нарастающей паузой
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                BackupRetryPolicy.BACKOFF_SECONDS,
                TimeUnit.SECONDS
            )
            .build()
    }

    private fun triggerData(trigger: BackupTrigger): Data =
        Data.Builder().putString(BaseBackupWorker.KEY_TRIGGER, trigger.name).build()
}
