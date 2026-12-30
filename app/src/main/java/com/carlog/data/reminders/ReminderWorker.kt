package com.carlog.data.reminders

import android.content.SharedPreferences
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.carlog.MainActivity
import com.carlog.R
import com.carlog.data.diagnostics.DiagnosticArea
import com.carlog.data.diagnostics.DiagnosticLog
import com.carlog.data.local.dao.CarDao
import com.carlog.data.local.dao.CarDocumentDao
import com.carlog.data.local.dao.ConsumableDao
import com.carlog.data.local.dao.FineDao
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.repository.WheelRepository
import com.carlog.domain.model.ReminderRules
import com.carlog.domain.model.TireSeasonDates
import com.carlog.util.DateUtils
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.Locale

/**
 * Ежедневная проверка сроков (1.5.0). Что напомнить — решает [ReminderRules], здесь только
 * чтение базы, одно сводное уведомление и учёт отправленного.
 *
 * Одно уведомление на запуск, а не по одному на запись: в первый день после обновления
 * могут всплыть сразу несколько сроков, и пачка уведомлений выглядела бы как спам.
 */
@HiltWorker
class ReminderWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val carDao: CarDao,
    private val documentDao: CarDocumentDao,
    private val consumableDao: ConsumableDao,
    private val fineDao: FineDao,
    private val wheelRepository: WheelRepository,
    private val appPreferences: AppPreferences,
    private val scheduler: ReminderScheduler
) : CoroutineWorker(context, params) {

    companion object {
        const val CHANNEL_ID = ReminderChannel.ID
        const val NOTIFICATION_ID = 2001
        private const val PREFS_NAME = "date_reminders"
        private const val KEY_SENT = "sent_keys"
        private const val KEY_SHOWN = "last_shown_keys"
        private const val MAX_LINES = 6
    }

    /** Язык приложения, а не системы — как у уведомлений бэкапа */
    private val localizedContext: Context by lazy {
        val languageCode = applicationContext
            .getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .getString("language", "ru") ?: "ru"
        val configuration = Configuration(applicationContext.resources.configuration)
        configuration.setLocale(Locale(languageCode))
        applicationContext.createConfigurationContext(configuration)
    }

    override suspend fun doWork(): Result {
        if (!appPreferences.remindersEnabled.first()) return Result.success()
        try {
            check()
        } catch (e: CancellationException) {
            // Задачу остановила система — она запустит её снова сама
            throw e
        } catch (e: Exception) {
            DiagnosticLog.recordError(DiagnosticArea.APP, "reminders_check_failed", e)
        }
        // И после сбоя: иначе одна ошибка останавливала бы напоминания насовсем
        scheduler.scheduleNext()
        return Result.success()
    }

    private suspend fun check() {
        val today = DateUtils.toLocalDate(System.currentTimeMillis())
        val cars = carDao.getAllCarsOnce()
        val seasonDates = if (appPreferences.tireSeasonReminderEnabled.first()) appPreferences.tireSeasonDates.first() else null
        val reminders = cars.flatMap { car ->
            ReminderRules.collect(
                documents = documentDao.getActiveDocuments(car.id).first(),
                consumables = consumableDao.getActiveConsumablesByCarId(car.id).first(),
                fines = fineDao.getFinesByCarId(car.id).first(),
                today = today
            ) + wheelReminders(car.id, seasonDates, today)
        }.sortedBy { it.daysLeft }

        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sent = prefs.getStringSet(KEY_SENT, emptySet()).orEmpty()
        val plan = ReminderRules.plan(reminders, sent, unreadKeys(prefs))

        // Уведомления или их канал запрещены — не отмечаем отправленным: покажем, когда разрешат
        if (!ReminderChannel.isAllowed(applicationContext)) {
            prefs.edit().putStringSet(KEY_SENT, sent.filterTo(mutableSetOf()) { it in plan.keysToKeep }).apply()
            return
        }

        if (plan.toShow.isNotEmpty()) {
            val carNames = cars.associate { it.id to "${it.brand} ${it.model}".trim() }
            show(plan.toShow, carNames.takeIf { it.size > 1 })
            prefs.edit().putStringSet(KEY_SHOWN, plan.toShow.mapTo(mutableSetOf()) { it.key }).apply()
        }
        prefs.edit().putStringSet(KEY_SENT, plan.keysToKeep).apply()
    }

    private suspend fun wheelReminders(carId: Long, dates: TireSeasonDates?, today: LocalDate): List<ReminderRules.Reminder> {
        val wheels = wheelRepository.getWheels(carId).first()
        return wheels.items.mapNotNull { ReminderRules.forTire(it, today) } +
            listOfNotNull(dates?.let { ReminderRules.forTireSeason(carId, wheels, it, today) })
    }

    /** Что написано в уведомлении, которое ещё не открыли и не смахнули */
    private fun unreadKeys(prefs: SharedPreferences): Set<String> {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (manager.activeNotifications.none { it.id == NOTIFICATION_ID }) return emptySet()
        return prefs.getStringSet(KEY_SHOWN, emptySet()).orEmpty()
    }

    private fun show(reminders: List<ReminderRules.Reminder>, carNames: Map<Long, String>?) {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                localizedContext.getString(R.string.reminders_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = localizedContext.getString(R.string.reminders_channel_description) }
        )

        val lines = reminders.map { reminder ->
            val text = ReminderTexts.line(localizedContext, reminder)
            carNames?.get(reminder.carId)?.let { "$it — $text" } ?: text
        }
        val title = if (lines.size == 1) {
            localizedContext.getString(R.string.reminders_title_single)
        } else {
            localizedContext.resources.getQuantityString(R.plurals.reminders_title_many, lines.size, lines.size)
        }
        val style = NotificationCompat.InboxStyle().also { inbox ->
            lines.take(MAX_LINES).forEach(inbox::addLine)
            if (lines.size > MAX_LINES) {
                inbox.setSummaryText(localizedContext.getString(R.string.reminders_more, lines.size - MAX_LINES))
            }
        }
        val intent = PendingIntent.getActivity(
            applicationContext,
            NOTIFICATION_ID,
            Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(localizedContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_reminder_notification)
            .setContentTitle(title)
            .setContentText(lines.first())
            .setStyle(if (lines.size == 1) NotificationCompat.BigTextStyle().bigText(lines.first()) else style)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(intent)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            DiagnosticLog.recordError(DiagnosticArea.APP, "reminder_notify_denied", e)
        }
    }
}
