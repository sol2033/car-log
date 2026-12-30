package com.carlog.data.reminders

import com.carlog.domain.model.DocumentTypes
import com.carlog.util.storedLabel
import android.content.Context
import com.carlog.R
import com.carlog.domain.model.ReminderRules
import com.carlog.domain.model.WheelSeason
import com.carlog.domain.model.ReminderRules.Kind
import com.carlog.domain.model.ReminderRules.Stage

/** Строка напоминания для уведомления — обе локали в ресурсах */
internal object ReminderTexts {

    fun line(context: Context, reminder: ReminderRules.Reminder): String {
        val days = context.resources.getQuantityString(R.plurals.reminder_days, reminder.daysLeft, reminder.daysLeft)
        val title = context.storedLabel(reminder.title)
        return when (reminder.kind) {
            // Налог не «истекает»: это дата очередного начисления
            Kind.DOCUMENT -> if (reminder.title == DocumentTypes.VEHICLE_TAX) when {
                reminder.daysLeft < 0 -> context.getString(R.string.reminder_tax_accrued, title)
                reminder.daysLeft == 0 -> context.getString(R.string.reminder_tax_today, title)
                else -> context.getString(R.string.reminder_tax_soon, title, days)
            } else when {
                reminder.daysLeft < 0 -> context.getString(R.string.reminder_document_expired, title)
                reminder.daysLeft == 0 -> context.getString(R.string.reminder_document_today, title)
                else -> context.getString(R.string.reminder_document_soon, title, days)
            }
            Kind.CONSUMABLE -> if (reminder.stage == Stage.DUE) {
                context.getString(R.string.reminder_consumable_due, title)
            } else {
                context.getString(R.string.reminder_consumable_soon, title, days)
            }
            Kind.TIRE_SEASON -> {
                val winter = reminder.title == WheelSeason.WINTER.name
                if (reminder.stage == Stage.DUE) {
                    context.getString(if (winter) R.string.reminder_tires_winter_due else R.string.reminder_tires_summer_due)
                } else {
                    context.getString(if (winter) R.string.reminder_tires_winter_soon else R.string.reminder_tires_summer_soon, days)
                }
            }
            Kind.FINE_DISCOUNT -> if (reminder.stage == Stage.DUE) {
                context.getString(R.string.reminder_fine_last_day, title)
            } else {
                context.getString(R.string.reminder_fine_soon, title, days)
            }
        }
    }
}
