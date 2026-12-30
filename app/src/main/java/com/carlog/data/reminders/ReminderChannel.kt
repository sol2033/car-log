package com.carlog.data.reminders

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationManagerCompat

/** Дойдёт ли напоминание: в Android выключают и уведомления целиком, и один их канал */
object ReminderChannel {
    const val ID = "reminders_channel"

    fun isAllowed(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled() && !isMuted(context)

    /** Выключен сам канал. Пока напоминаний не было, канала нет — запрещать нечего */
    fun isMuted(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(ID)?.importance == NotificationManager.IMPORTANCE_NONE
}
