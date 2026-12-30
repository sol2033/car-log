package com.carlog.domain.model

import com.carlog.util.DateUtils
import com.carlog.util.FineStatus
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Push-напоминания (1.5.0) — только по датам. Пробег приложение узнаёт, лишь когда человек
 * сам вносит запись, поэтому «пора менять по пробегу» вовремя не сказать: такие напоминания
 * сознательно не делаем.
 *
 * Чистые функции (правило 9): что напомнить и на каком этапе. Показ, расписание и учёт
 * уже отправленного — в `data/reminders`.
 *
 * Этапы, а не «каждый день»: напоминание о каждом этапе уходит один раз. Документ —
 * за 30 и за 7 дней и в день окончания; расходник — за 14 дней (порог красного статуса,
 * см. [com.carlog.util.ConsumableStatus]) и в день замены; скидка на штраф — за 7 дней
 * (порог жёлтого [FineStatus.WARNING_DAYS]) и в последний день.
 */
object ReminderRules {

    const val DOCUMENT_FIRST_NOTICE_DAYS = 30
    const val DOCUMENT_SECOND_NOTICE_DAYS = 7
    const val CONSUMABLE_NOTICE_DAYS = 14

    /** Сезонная смена: за неделю и в саму дату; дальше двух недель уже не напоминаем */
    const val TIRE_SEASON_NOTICE_DAYS = 7
    const val TIRE_SEASON_LATE_DAYS = 14

    enum class Kind { DOCUMENT, CONSUMABLE, FINE_DISCOUNT, TIRE_SEASON }

    /** Этап напоминания: чем дальше, тем срочнее. DUE — срок наступил или прошёл */
    enum class Stage { EARLY, SOON, DUE }

    /**
     * @property key ключ «уже отправлено»: запись + её срок + этап. Новый срок (продлили
     * полис, заменили масло) даёт новый ключ, и напоминания начинаются заново
     * @property daysLeft дней до срока: 0 — сегодня, отрицательное — просрочено
     */
    data class Reminder(
        val key: String,
        val carId: Long,
        val kind: Kind,
        val title: String,
        val stage: Stage,
        val daysLeft: Int,
        val dueDate: LocalDate
    ) {
        /** Префикс записи и её срока: по нему чистятся ключи разрешившихся напоминаний */
        val itemPrefix: String get() = key.substringBeforeLast(':')
    }

    fun forDocument(document: CarDocument, today: LocalDate): Reminder? {
        if (!document.isActive) return null
        val due = DateUtils.toLocalDate(document.expiryDate)
        val daysLeft = ChronoUnit.DAYS.between(today, due).toInt()
        val stage = when {
            daysLeft <= 0 -> Stage.DUE
            daysLeft <= DOCUMENT_SECOND_NOTICE_DAYS -> Stage.SOON
            daysLeft <= DOCUMENT_FIRST_NOTICE_DAYS -> Stage.EARLY
            else -> return null
        }
        return Reminder(
            key = "doc:${document.id}:$due:$stage",
            carId = document.carId,
            kind = Kind.DOCUMENT,
            title = document.displayName,
            stage = stage,
            daysLeft = daysLeft,
            dueDate = due
        )
    }

    /** Только интервал в днях: интервал по пробегу без свежего одометра не напомнить */
    fun forConsumable(consumable: Consumable, today: LocalDate): Reminder? {
        // Убранную категорию больше не меняют: напоминать о ней нечего
        if (!consumable.isActive || consumable.category in ConsumableCategories.MOVED) return null
        val intervalDays = consumable.replacementIntervalDays?.takeIf { it > 0 } ?: return null
        val due = DateUtils.toLocalDate(consumable.installationDate).plusDays(intervalDays.toLong())
        val daysLeft = ChronoUnit.DAYS.between(today, due).toInt()
        val stage = when {
            daysLeft <= 0 -> Stage.DUE
            daysLeft <= CONSUMABLE_NOTICE_DAYS -> Stage.SOON
            else -> return null
        }
        return Reminder(
            key = "cons:${consumable.id}:$due:$stage",
            carId = consumable.carId,
            kind = Kind.CONSUMABLE,
            title = consumable.customName?.takeIf { it.isNotBlank() } ?: consumable.category,
            stage = stage,
            daysLeft = daysLeft,
            dueDate = due
        )
    }

    /** Шины с интервалом в днях: резина стареет и в гараже, поэтому срок — от покупки */
    fun forTire(item: WheelItem, today: LocalDate): Reminder? {
        if (item.kind != WheelKind.TIRE || item.retiredDate != null) return null
        val entry = WheelRules.asCostEntry(item).copy(isActive = true, replacementIntervalDays = item.replacementIntervalDays)
        return forConsumable(entry, today)?.let {
            it.copy(key = "tire:${item.id}:${it.dueDate}:${it.stage}", title = WheelRules.title(item) ?: it.title)
        }
    }

    /** Пора переобуться: нужный комплект есть, а на машине стоит другой сезон */
    fun forTireSeason(carId: Long, wheels: WheelData, dates: TireSeasonDates, today: LocalDate): Reminder? {
        val mounted = WheelRules.mountedSet(wheels)?.season ?: return null
        if (mounted == WheelSeason.ALL_SEASON || mounted == WheelSeason.UNKNOWN) return null
        val target = if (mounted == WheelSeason.SUMMER) WheelSeason.WINTER else WheelSeason.SUMMER
        if (WheelRules.activeSets(wheels).none { it.season == target }) return null
        val day = if (target == WheelSeason.SUMMER) dates.summer else dates.winter
        val (due, daysLeft) = (today.year - 1..today.year + 1).map { day.atYear(it) }
            .map { it to ChronoUnit.DAYS.between(today, it).toInt() }
            .firstOrNull { it.second in -TIRE_SEASON_LATE_DAYS..TIRE_SEASON_NOTICE_DAYS } ?: return null
        val stage = if (daysLeft <= 0) Stage.DUE else Stage.SOON
        return Reminder("season:$carId:$due:$stage", carId, Kind.TIRE_SEASON, target.name, stage, daysLeft, due)
    }

    /**
     * Скидка на штраф: после последнего дня напоминать не о чем — она сгорела, а долг
     * виден на экране штрафов. Оплаченный и без льготного срока — тоже без напоминаний.
     */
    fun forFine(fine: Fine, today: LocalDate): Reminder? {
        if (fine.isPaid) return null
        val discountUntil = fine.discountUntil ?: return null
        val due = DateUtils.toLocalDate(discountUntil)
        val daysLeft = ChronoUnit.DAYS.between(today, due).toInt()
        val stage = when {
            daysLeft < 0 -> return null
            daysLeft == 0 -> Stage.DUE
            daysLeft <= FineStatus.WARNING_DAYS -> Stage.SOON
            else -> return null
        }
        return Reminder(
            key = "fine:${fine.id}:$due:$stage",
            carId = fine.carId,
            kind = Kind.FINE_DISCOUNT,
            title = fine.displayViolation,
            stage = stage,
            daysLeft = daysLeft,
            dueDate = due
        )
    }

    fun collect(
        documents: List<CarDocument>,
        consumables: List<Consumable>,
        fines: List<Fine>,
        today: LocalDate
    ): List<Reminder> =
        (documents.mapNotNull { forDocument(it, today) } +
            consumables.mapNotNull { forConsumable(it, today) } +
            fines.mapNotNull { forFine(it, today) })
            .sortedBy { it.daysLeft }

    /**
     * Что показать сейчас и какие ключи помнить дальше.
     *
     * Показываем этапы, о которых ещё не напоминали. Помним ключи только живых напоминаний:
     * продлённый документ или оплаченный штраф выпадают из списка, и хранилище не растёт.
     */
    data class Plan(val toShow: List<Reminder>, val keysToKeep: Set<String>)

    /**
     * @param unread ключи из уведомления, которое ещё висит непрочитанным. Новое его заменяет,
     * поэтому эти сроки повторяем вместе с новыми — иначе они пропадали бы непрочитанными
     */
    fun plan(current: List<Reminder>, alreadySent: Set<String>, unread: Set<String> = emptySet()): Plan {
        val hasNew = current.any { it.key !in alreadySent }
        val toShow = if (hasNew) current.filter { it.key !in alreadySent || it.key in unread } else emptyList()
        val livePrefixes = current.map { it.itemPrefix }.toSet()
        val keep = alreadySent.filterTo(mutableSetOf()) { it.substringBeforeLast(':') in livePrefixes }
        keep += current.map { it.key }
        return Plan(toShow, keep)
    }
}
