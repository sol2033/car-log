package com.carlog.data.backup

import androidx.work.WorkInfo
import androidx.work.ExistingWorkPolicy
import java.util.concurrent.TimeUnit

/**
 * Догоняющий бэкап при запуске приложения.
 *
 * Фоновая задача может не доехать: прошивки Huawei, Xiaomi и им подобных морозят фоновые
 * процессы, а WorkManager отдаёт задаче не больше десяти минут. Пока приложение открыто и
 * на экране, помешать этому прошивка не может — поэтому на старте проверяем, не осталось
 * ли изменений, которые так и не уехали в облако.
 */
object BackupCatchUpPolicy {

    /**
     * Насколько «протухшими» должны быть изменения, чтобы догонять.
     * Больше, чем дебаунс автобэкапа (5 минут), иначе догоняющий запуск наступал бы
     * на обычный автоматический и они дублировали бы работу.
     */
    val MIN_AGE_MS: Long = TimeUnit.MINUTES.toMillis(15)

    /**
     * @param lastDataChange когда последний раз меняли данные (0 — не меняли)
     * @param lastBackup когда последняя копия успешно уехала (0 — копий нет)
     */
    fun shouldRun(
        autoBackupEnabled: Boolean,
        isConnected: Boolean,
        lastDataChange: Long,
        lastBackup: Long,
        now: Long,
        minAgeMs: Long = MIN_AGE_MS
    ): Boolean {
        if (!autoBackupEnabled || !isConnected) return false
        // Нечего сохранять: с момента последней копии данные не трогали
        if (lastDataChange == 0L || !hasUnsavedChanges(lastDataChange, lastBackup, now)) return false
        // Свежую правку доверяем обычному автобэкапу — он уже запланирован
        return now - lastDataChange >= minAgeMs
    }

    /**
     * Есть ли что сохранять автокопии, дошедшей до запуска. Ручная копия могла уйти, пока та
     * ждала: такая же вторая вытеснила бы с Диска одну из трёх полезных.
     *
     * Копия «из будущего» — значит, часы телефона спешили, когда она делалась. Её дате верить
     * нельзя: до неё все правки считались бы сохранёнными, и автокопии молча пропускались.
     */
    fun hasUnsavedChanges(lastDataChange: Long, lastBackup: Long, now: Long): Boolean =
        lastBackup == 0L || lastBackup > now || lastDataChange > lastBackup

    /**
     * Дата последней копии в момент правки. Копия «из будущего» старше любой новой правки, и дата
     * опускается под неё: иначе часы, догнав прежнее показание, объявляли бы правку сохранённой.
     */
    fun lastBackupOnChange(lastBackup: Long, now: Long): Long = if (lastBackup >= now) now - 1 else lastBackup

    /**
     * Что записать как «последняя копия» после успешного бэкапа: момент снимка базы,
     * а не конец заливки. Правка, внесённая пока шла заливка, в копию не попала —
     * с отметкой «конец заливки» [shouldRun] счёл бы её сохранённой.
     *
     * @param snapshotTakenAt момент снимка (0 — неизвестен, тогда [completedAt])
     */
    fun savedUpTo(snapshotTakenAt: Long, completedAt: Long): Long =
        snapshotTakenAt.takeIf { it > 0 } ?: completedAt
}

/** Как поставить автокопию, глядя на то, что уже стоит в очереди */
object BackupQueuePolicy {

    /** Копия не удалась и ждёт повтора */
    fun isRetrying(works: List<WorkInfo>): Boolean =
        works.any { it.state == WorkInfo.State.ENQUEUED && it.runAttemptCount > 0 }

    /**
     * @param states состояния задач автокопии
     * @return null — ставить не нужно: за идущей заливкой уже ждёт копия, она начнётся позже
     * этой правки и захватит её. Раньше каждая правка за время долгой заливки пристраивала
     * в хвост ещё одну, и на Диск уезжала пачка одинаковых копий
     */
    fun next(states: List<WorkInfo.State>): ExistingWorkPolicy? = when {
        WorkInfo.State.RUNNING !in states -> ExistingWorkPolicy.REPLACE
        states.any { it == WorkInfo.State.BLOCKED || it == WorkInfo.State.ENQUEUED } -> null
        else -> ExistingWorkPolicy.APPEND_OR_REPLACE
    }
}

/**
 * Подсказка «разрешите работу в фоне без ограничений».
 *
 * Речь только про штатную оптимизацию батареи Android (Doze), которая откладывает фоновые
 * задачи при погашенном экране. Собственные менеджеры фона производителей сознательно не
 * трогаем: публичного API для них нет, их экраны недокументированы и разъезжаются между
 * версиями прошивок.
 *
 * Показываем не всем подряд, а только когда сбои действительно повторяются: иначе мы пугали бы
 * людей проблемой, которой у них нет, и просили бы разрешение без повода.
 */
object BatteryOptimizationHintPolicy {

    /** Сколько окончательных сбоев подряд терпим, прежде чем предлагать снять ограничение */
    const val FAILURE_THRESHOLD = 2

    /**
     * @param alreadyExempt приложение уже исключено из оптимизации — просить нечего
     */
    fun shouldShow(
        consecutiveFailures: Int,
        alreadyExempt: Boolean,
        dismissed: Boolean
    ): Boolean {
        if (dismissed || alreadyExempt) return false
        return consecutiveFailures >= FAILURE_THRESHOLD
    }
}
