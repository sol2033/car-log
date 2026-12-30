package com.carlog.domain.model

import com.carlog.util.DateUtils

/**
 * Цепочка замен расходника: кто кого заменил.
 *
 * Связи «заменил» в БД нет — есть только категория и совпадение даты и пробега замены
 * предшественника с датой и пробегом установки преемника. Этого достаточно, потому что
 * деактивацию всегда проставляет тот же код, что создаёт новую позицию
 * (`AddBreakdownViewModel`, «Заменить» на экране расходника).
 */
object ConsumableChainRepair {

    /**
     * Кого вернуть в активные, если [removed] удаляют из ТО.
     *
     * Возвращаем предшественника только тогда, когда после удаления в категории вообще
     * не остаётся активной позиции: если после этого ТО расходник уже меняли ещё раз,
     * активен более свежий, и воскрешать старый нельзя — в категории окажется два активных,
     * а это ровно то рассогласование, которое ищет экран «Проверка данных».
     *
     * @param all все расходники автомобиля (включая [removed])
     */
    fun reactivationTarget(all: List<Consumable>, removed: Consumable): Consumable? {
        // Разовые позиции «Другое» цепочки не образуют — им некого возвращать
        if (!ConsumableFormRules.supportsReminders(removed.category)) return null

        val sameCategory = all.filter { it.category == removed.category && it.id != removed.id }
        if (sameCategory.any { it.isActive }) return null

        return sameCategory
            .filter {
                !it.isActive &&
                    it.replacementDate == removed.installationDate &&
                    it.replacementMileage == removed.installationMileage
            }
            .maxWithOrNull(compareBy({ it.installationDate }, { it.id }))
    }

    /** Удаляемый текущий расходник и предыдущая установка его категории, которую можно вернуть */
    data class Restorable(val removed: Consumable, val predecessor: Consumable)

    /**
     * Что можно вернуть в активные, если удалить [removed] (расходник с его экрана или все
     * расходники ТО вместе с ним).
     *
     * Вопрос имеет смысл только для **текущих** расходников: удаление уже заменённой записи из
     * истории категорию не опустошает. Остальное — правила [reactivationTarget]: предшественник
     * связан с удаляемым совпадением даты и пробега замены, а если в категории после удаления
     * остаётся другой активный, возвращать некого. «Другое» цепочки не образует.
     *
     * @param all все расходники автомобиля (включая удаляемые)
     */
    fun restorableOnDelete(all: List<Consumable>, removed: List<Consumable>): List<Restorable> {
        val removedIds = removed.map { it.id }.toSet()
        val remaining = all.filterNot { it.id in removedIds }
        return removed
            .filter { it.isActive }
            .mapNotNull { r -> reactivationTarget(remaining + r, r)?.let { Restorable(r, it) } }
    }

    /**
     * Предшественник снова активен: замены у него больше нет, а значит, нет и ответа,
     * насколько к ней упал уровень масла, — иначе он прибавлялся бы к расходу текущего масла.
     */
    fun reactivated(predecessor: Consumable, updatedAt: Long): Consumable = predecessor.copy(
        isActive = true,
        replacementDate = null,
        replacementMileage = null,
        oilLevelDropMl = null,
        oilLevelDropFraction = null,
        updatedAt = updatedAt
    )

    /**
     * Кому поправить замену, когда [removed] удаляют из середины цепочки: старое масло числилось
     * заменённым удалённой записью, и связь рвалась — позже его уже не предлагалось вернуть.
     * Теперь его замена — следующая оставшаяся установка категории, а если такой записи нет —
     * замена самого удалённого.
     *
     * Удаление текущего расходника сюда не относится: что делать с предшественником,
     * спрашивает диалог ([restorableOnDelete]).
     *
     * @param all все расходники автомобиля; [removed] среди них может уже не быть
     */
    fun relinkOnDelete(all: List<Consumable>, removed: List<Consumable>, updatedAt: Long): List<Consumable> {
        val removedIds = removed.map { it.id }.toSet()
        val remaining = all.filterNot { it.id in removedIds }
        return removed.mapNotNull { gone ->
            val predecessor = predecessorToShift(remaining, gone) ?: return@mapNotNull null
            val next = remaining
                .filter { it.category == gone.category && installationOrder.compare(it, predecessor) > 0 }
                .minWithOrNull(installationOrder)
            val date = next?.installationDate ?: gone.replacementDate ?: return@mapNotNull null
            val mileage = next?.installationMileage ?: gone.replacementMileage ?: return@mapNotNull null
            if (date == predecessor.replacementDate && mileage == predecessor.replacementMileage) {
                return@mapNotNull null
            }
            // Уровень масла перед этой заменой измеряли на удалённой записи
            val answered = gone.replacementMileage == mileage &&
                (gone.oilLevelDropMl != null || gone.oilLevelDropFraction != null)
            predecessor.copy(
                replacementDate = date,
                replacementMileage = mileage,
                oilLevelDropMl = if (answered) gone.oilLevelDropMl else predecessor.oilLevelDropMl,
                oilLevelDropFraction =
                    if (answered) gone.oilLevelDropFraction else predecessor.oilLevelDropFraction,
                updatedAt = updatedAt
            )
        }
    }

    /**
     * Кому поправить дату и пробег замены, если у [consumable] сдвинулись дата и пробег
     * установки (пользователь исправил дату самого ТО).
     *
     * Без этого предшественник остался бы «заменённым» задним числом относительно своей
     * замены, и связь между ними потерялась бы: [reactivationTarget] ищет её по совпадению.
     *
     * @param all все расходники автомобиля до изменения
     */
    fun predecessorToShift(all: List<Consumable>, consumable: Consumable): Consumable? {
        if (!ConsumableFormRules.supportsReminders(consumable.category)) return null
        return all
            .filter {
                it.id != consumable.id &&
                    it.category == consumable.category &&
                    !it.isActive &&
                    it.replacementDate == consumable.installationDate &&
                    it.replacementMileage == consumable.installationMileage
            }
            .maxWithOrNull(compareBy({ it.installationDate }, { it.id }))
    }

    /**
     * Куда встаёт новая позиция в цепочке замен своей категории.
     *
     * Позицию можно завести задним числом — заполняя давнее ТО или добавляя пропущенную
     * замену. Тогда активной в категории остаётся более свежая установка, а новая сразу
     * получает пробег и дату замены своего преемника.
     */
    data class ChainInsert(
        /** Новая позиция активна: свежее неё в категории ничего нет */
        val isActive: Boolean,
        /** Пробег замены новой позиции — установка преемника (null у активной) */
        val replacementMileage: Int?,
        /** Дата замены новой позиции — установка преемника (null у активной) */
        val replacementDate: Long?,
        /**
         * Кого эта установка закрывает: им проставляется замена её датой и пробегом.
         * У новейшей позиции это активные записи категории, у позиции задним числом —
         * предшественник, который раньше числился заменённым сразу преемником.
         */
        val replaced: List<Consumable>,
        /**
         * Замер уровня масла перед установкой преемника — новой позиции. Раньше он числился за
         * предшественником, но измеряли последнее масло перед той заменой, а это теперь она.
         * У предшественника в [replaced] замер уже снят: к новой позиции его меряют отдельно.
         */
        val oilLevelDropMl: Int? = null,
        val oilLevelDropFraction: Double? = null
    ) {
        /**
         * У кого спрашивать уровень масла. Новая позиция активна, а закрываемая уже снята —
         * уровень измеряли (или пропустили) при снятии, второй раз не спрашиваем.
         */
        val closedNow: List<Consumable> get() = if (isActive) replaced.filter { it.isActive } else replaced
    }

    /**
     * Последний расходник категории, снятый позже новой установки, если после него ничего
     * не поставили. Тогда новая запись — либо забытая установка до снятия, либо та, что стоит
     * сейчас (пробег снятия указали неточно): по данным этого не понять, спрашивает форма.
     */
    fun removedLater(
        sameCategory: List<Consumable>,
        category: String,
        installationMileage: Int,
        installationDate: Long
    ): Consumable? {
        if (!ConsumableFormRules.supportsReminders(category)) return null
        val chain = sameCategory.filter { it.category == category }
        if (chain.any { it.isActive }) return null
        val last = chain.maxWithOrNull(installationOrder) ?: return null
        val isBeforeLast = last.installationMileage > installationMileage ||
            (last.installationMileage == installationMileage && last.installationDate > installationDate)
        return last.takeIf { !isBeforeLast && (it.replacementMileage ?: 0) > installationMileage }
    }

    /**
     * План вставки новой позиции в категорию.
     *
     * Без него добавление считалось самой свежей заменой всегда: исправление ТО на 6 000 км
     * объявляло текущий расходник заменённым и вело отсчёт ресурса от пробега того ТО —
     * на 80 000 км весь экран расходников становился красным.
     *
     * @param sameCategory расходники автомобиля (лишние категории отфильтровываются здесь)
     * @param isCurrent расходник стоит на машине сейчас: запись о более позднем снятии
     * последнего ([removedLater]) неточна, снят он этой установкой
     * @param replacedId кого меняют на новый («Заменить» → «Другой расходник»): он уже закрыт
     * датой и пробегом замены, но установку в форме могли исправить — замена едет за ней
     */
    fun insertPlan(
        sameCategory: List<Consumable>,
        category: String,
        installationMileage: Int,
        installationDate: Long,
        isCurrent: Boolean = false,
        replacedId: Long? = null
    ): ChainInsert {
        // Разовые позиции «Другое» цепочки не образуют: они никого не заменяют
        if (!ConsumableFormRules.supportsReminders(category)) {
            return ChainInsert(
                isActive = true,
                replacementMileage = null,
                replacementDate = null,
                replaced = emptyList()
            )
        }

        val chain = sameCategory.filter { it.category == category }
        // Порядок в цепочке — по пробегу: по нему же выбирает выжившего «Проверка данных».
        // Дата разводит две установки на одном пробеге
        val order = compareBy<Consumable>({ it.installationMileage }, { it.installationDate })
        fun isAfter(other: Consumable) =
            other.installationMileage > installationMileage ||
                (other.installationMileage == installationMileage &&
                    other.installationDate > installationDate)

        val successor = chain.filter { isAfter(it) }.minWithOrNull(order)
        val last = removedLater(chain, category, installationMileage, installationDate)
        // Последний расходник сняли, нового не поставили, и теперь вспомнили установку до снятия:
        // сняли, значит, её — активной она становиться не должна
        if (last != null && !isCurrent && last.id != replacedId) {
            return ChainInsert(
                isActive = false,
                replacementMileage = last.replacementMileage,
                replacementDate = last.replacementDate,
                replaced = listOf(last.copy(oilLevelDropMl = null, oilLevelDropFraction = null)),
                oilLevelDropMl = last.oilLevelDropMl,
                oilLevelDropFraction = last.oilLevelDropFraction
            )
        }
        if (successor == null) return ChainInsert(
                isActive = true,
                replacementMileage = null,
                replacementDate = null,
                replaced = (chain.filter { it.isActive || it.id == replacedId } + listOfNotNull(last)).distinct()
            )

        // Позиция задним числом встаёт перед преемником: активной она не становится,
        // а предшественник теперь заменён ею, а не сразу преемником.
        // Преемника могли поставить не сразу после снятия — тогда предшественник тот, кто
        // по записям ещё стоял на этом пробеге, а снята в тот день новая позиция
        val earlier = chain.filterNot { isAfter(it) }
        val predecessor = earlier
            .filter {
                it.replacementMileage == successor.installationMileage &&
                    it.replacementDate == successor.installationDate
            }
            .maxWithOrNull(order)
            ?: earlier.maxWithOrNull(order)?.takeIf { (it.replacementMileage ?: 0) > installationMileage }

        return ChainInsert(
            isActive = false,
            replacementMileage = predecessor?.replacementMileage ?: successor.installationMileage,
            replacementDate = predecessor?.replacementDate ?: successor.installationDate,
            replaced = listOfNotNull(predecessor?.copy(oilLevelDropMl = null, oilLevelDropFraction = null)),
            oilLevelDropMl = predecessor?.oilLevelDropMl,
            oilLevelDropFraction = predecessor?.oilLevelDropFraction
        )
    }

    /**
     * В давнем ТО позицию удалили и ввели заново: новая стоит на месте [removed], поэтому снята
     * тогда же, и замер уровня масла перед той заменой — её. Иначе расход интервала занижался.
     */
    fun insteadOf(plan: ChainInsert, removed: Consumable, installationMileage: Int): ChainInsert {
        val removedAt = removed.replacementMileage
        val next = plan.replacementMileage
        if (plan.isActive || removed.isActive || removedAt == null || next == null) return plan
        if (removedAt < installationMileage || removedAt > next || plan.oilLevelDropMl != null || plan.oilLevelDropFraction != null) return plan
        return plan.copy(
            replacementMileage = removedAt, replacementDate = removed.replacementDate,
            oilLevelDropMl = removed.oilLevelDropMl, oilLevelDropFraction = removed.oilLevelDropFraction
        )
    }

    /**
     * Что записать, когда расходник исправили в его собственной форме: сама запись и те, кого
     * правка задевает в цепочке. Общая для формы расходника и формы события (та категорию
     * не меняет, но двигает дату и пробег).
     *
     * - Сдвинулись дата или пробег, соседи прежние — у предшественника едет замена.
     * - Запись перешла через соседнюю установку (исправили опечатку 8 000 → 80 000) — она
     *   встаёт на новое место ([moveInChain]): активной остаётся самая свежая по пробегу.
     * - Сменилась категория у текущего расходника — он встаёт в новую категорию как обычная
     *   вставка ([insertPlan]), а в старой, если она опустела, снова активен предшественник.
     * - Сменилась категория у записи из истории — она остаётся заменённой: правка не должна
     *   «оживлять» снятый расходник. Но место в новой категории занимает по тем же правилам
     *   (закрывает предшественника), а в старой соседи смыкаются, как при удалении.
     *
     * @param all все расходники автомобиля до правки
     * @param updated исправленная запись (`original.copy(...)`)
     * @return записи на сохранение; исправленная — первой
     */
    fun editPlan(
        all: List<Consumable>,
        original: Consumable,
        updated: Consumable,
        updatedAt: Long
    ): List<Consumable> {
        if (updated.category == original.category) {
            val moved = original.installationDate != updated.installationDate ||
                original.installationMileage != updated.installationMileage
            // Разовые позиции «Другое» цепочки не образуют — сохраняем только саму запись
            if (!moved || !ConsumableFormRules.supportsReminders(updated.category)) return listOf(updated)

            val others = all.filter { it.category == updated.category && it.id != updated.id }
            if (successorsOf(original, others) != successorsOf(updated, others)) {
                return moveInChain(others, original, updated, updatedAt)
            }

            // Установку сдвинули за собственную замену — сняли, значит, не раньше преемника
            val replacedAt = updated.replacementMileage
            val saved = if (replacedAt != null && replacedAt < updated.installationMileage) {
                others.filter { it.id in successorsOf(updated, others) }.minWithOrNull(installationOrder)
                    ?.let {
                        updated.copy(
                            replacementMileage = it.installationMileage,
                            replacementDate = it.installationDate
                        )
                    } ?: updated
            } else updated

            // Предыдущий сняли раньше, чем поставили этот, а теперь установка — до снятия: два
            // расходника сразу стоять не могут, замена съезжает к установке, как при вставке
            val predecessor = predecessorToShift(all, original)
                ?: others.filter { !it.isActive && it.id !in successorsOf(updated, others) }
                    .maxWithOrNull(installationOrder)
                    ?.takeIf { (it.replacementMileage ?: 0) > updated.installationMileage }
            // По дате новая установка раньше предшественника, хотя по пробегу позже: замену
            // так не сдвинуть — он оказался бы снят до того, как поставлен
            return if (predecessor == null || updated.installationDate < predecessor.installationDate) {
                listOf(saved)
            } else {
                listOf(saved, predecessor.replacedBy(updated, updatedAt))
            }
        }

        if (!original.isActive) return moveReplacedToCategory(all, original, updated, updatedAt)

        val plan = insertPlan(
            sameCategory = all.filterNot { it.id == original.id },
            category = updated.category,
            installationMileage = updated.installationMileage,
            installationDate = updated.installationDate,
            // Сюда доходит только текущий расходник: снятым его правка категории не делает
            isCurrent = true
        )
        return buildList {
            add(
                updated.copy(
                    oilLevelDropMl = plan.oilLevelDropMl, oilLevelDropFraction = plan.oilLevelDropFraction
                ).placedBy(plan)
            )
            plan.replaced.forEach { add(it.replacedBy(updated, updatedAt)) }
            reactivationTarget(all, original)?.let { add(reactivated(it, updatedAt)) }
        }
    }

    /** Заменённую запись перенесли в другую категорию — см. [editPlan] */
    private fun moveReplacedToCategory(
        all: List<Consumable>,
        original: Consumable,
        updated: Consumable,
        updatedAt: Long
    ): List<Consumable> {
        val left = relinkOnDelete(all, listOf(original), updatedAt)
        if (!ConsumableFormRules.supportsReminders(updated.category)) return listOf(updated) + left

        val plan = insertPlan(
            all.filterNot { it.id == original.id },
            updated.category, updated.installationMileage, updated.installationDate
        )
        // Сняли её позже, чем поставили следующую в новой категории, — быть этого не могло
        val nextMileage = plan.replacementMileage
        val ownMileage = updated.replacementMileage
        val overlaps = nextMileage != null && (ownMileage == null || ownMileage > nextMileage)
        val placed = updated.copy(
            replacementMileage = if (overlaps) nextMileage else ownMileage,
            replacementDate = if (overlaps) plan.replacementDate else updated.replacementDate,
            // Замер прежней категории остался там, у предшественника
            oilLevelDropMl = plan.oilLevelDropMl,
            oilLevelDropFraction = plan.oilLevelDropFraction
        )
        // По дате поставлена раньше предшественника, хотя по пробегу позже, — его не трогаем
        val closed = plan.replaced.filter { updated.installationDate >= it.installationDate }
            .map { it.replacedBy(updated, updatedAt) }
        return listOf(placed) + closed + left
    }

    /**
     * Запись на новом месте цепочки. Стала текущей — отменённая замена забирает с собой и ответ
     * об уровне масла: иначе он прибавлялся бы к расходу масла, которое ещё не меняли.
     */
    private fun Consumable.placedBy(plan: ChainInsert): Consumable = copy(
        isActive = plan.isActive,
        replacementMileage = plan.replacementMileage,
        replacementDate = plan.replacementDate,
        oilLevelDropMl = if (plan.isActive) null else oilLevelDropMl,
        oilLevelDropFraction = if (plan.isActive) null else oilLevelDropFraction
    )

    /**
     * Установка позже собственной замены: в истории вышел бы отрицательный пробег.
     * Такую правку не сохраняем — ошибка либо в установке, либо в замене.
     */
    fun isReplacedBeforeInstalled(consumable: Consumable): Boolean {
        val mileage = consumable.replacementMileage
        val date = consumable.replacementDate
        return (mileage != null && mileage < consumable.installationMileage) ||
            (date != null && DateUtils.toLocalDate(date) < DateUtils.toLocalDate(consumable.installationDate))
    }

    /**
     * Новая установка, у которой дата спорит с пробегом: внесли пропущенное ТО и забыли сменить
     * дату — запись вышла бы «установлен сегодня, заменён год назад». То же — у закрываемых ею.
     */
    fun contradictsDates(plan: ChainInsert, installationDate: Long): Boolean {
        val replacementDate = plan.replacementDate
        val day = DateUtils.toLocalDate(installationDate)
        return (replacementDate != null && DateUtils.toLocalDate(replacementDate) < day) ||
            plan.replaced.any { day < DateUtils.toLocalDate(it.installationDate) }
    }

    /**
     * То же для новой записи, но с оглядкой и на соседей, которых план не меняет: прежний
     * расходник уже снят — закрывать некого, и опечатка в годе проходила молча.
     *
     * Сверяются только ближайшие соседи: давняя ошибка в середине истории не должна мешать
     * каждой следующей замене.
     *
     * @param sameCategory расходники той же категории до вставки
     */
    fun insertContradictsDates(
        sameCategory: List<Consumable>,
        plan: ChainInsert,
        category: String,
        installationMileage: Int,
        installationDate: Long
    ): Boolean {
        if (!ConsumableFormRules.supportsReminders(category)) return false
        if (contradictsDates(plan, installationDate)) return true

        val day = DateUtils.toLocalDate(installationDate)
        val chain = sameCategory.filter { it.category == category }
        val order = compareBy<Consumable>({ it.installationMileage }, { it.installationDate })
        val after = chain.filter { it.installationMileage > installationMileage }.minWithOrNull(order)
        if (after != null && DateUtils.toLocalDate(after.installationDate) < day) return true

        val before = chain.filter { it.installationMileage < installationMileage }.maxWithOrNull(order) ?: return false
        if (DateUtils.toLocalDate(before.installationDate) > day) return true
        // Снят на меньшем пробеге, но позже этой даты. Того, кого закрывает сама вставка,
        // план перепишет — его прежняя дата снятия уже ничего не значит
        val removedMileage = before.replacementMileage
        val removedDate = before.replacementDate
        return plan.replaced.none { it.id == before.id } &&
            removedMileage != null && removedDate != null &&
            removedMileage < installationMileage && DateUtils.toLocalDate(removedDate) > day
    }

    /**
     * Правка, после которой дата записи спорит с пробегом соседей: по пробегу стоит раньше, а по
     * дате позже, или наоборот. Споры, которые были и до правки, исправлять не мешаем; в новой
     * категории запись спорить ещё не могла — там любой спор внесён этой правкой.
     *
     * @param all все расходники автомобиля до правки
     */
    fun editContradictsDates(all: List<Consumable>, original: Consumable, updated: Consumable): Boolean {
        if (!ConsumableFormRules.supportsReminders(updated.category)) return false
        val others = all.filter { it.category == updated.category && it.id != updated.id }
        fun conflicts(item: Consumable): Set<Long> {
            val day = DateUtils.toLocalDate(item.installationDate)
            return others.filter {
                val otherDay = DateUtils.toLocalDate(it.installationDate)
                (it.installationMileage > item.installationMileage && otherDay < day) ||
                    (it.installationMileage < item.installationMileage && otherDay > day)
            }.map { it.id }.toSet()
        }
        val before = if (original.category == updated.category) conflicts(original) else emptySet()
        return (conflicts(updated) - before).isNotEmpty()
    }

    /** Кто в категории стоит после [consumable]: порядок тот же, что в [insertPlan] */
    private fun successorsOf(consumable: Consumable, others: List<Consumable>): Set<Long> =
        others.filter {
            it.installationMileage > consumable.installationMileage ||
                (it.installationMileage == consumable.installationMileage &&
                    it.installationDate > consumable.installationDate)
        }.map { it.id }.toSet()

    /**
     * Запись вынимается из цепочки и вставляется на новое место.
     *
     * Вынули — предшественнику достаётся её «хвост»: была активной — активен он, была
     * заменена — он заменён тем же, и замер уровня перед той заменой теперь его, как при
     * удалении ([relinkOnDelete]). Дальше обычная вставка ([insertPlan]).
     *
     * @param others остальные расходники той же категории
     */
    private fun moveInChain(
        others: List<Consumable>,
        original: Consumable,
        updated: Consumable,
        updatedAt: Long
    ): List<Consumable> {
        val predecessor = predecessorToShift(others, original)
        val changed = linkedMapOf<Long, Consumable>()
        val handsOverLevel = predecessor != null && !original.isActive && original.hasLevelDrop
        // Замер ушёл к предшественнику — второй раз считать его у самой записи нельзя
        val moved = if (handsOverLevel) updated.withLevelOf(null) else updated
        if (predecessor != null) {
            changed[predecessor.id] = when {
                !original.isActive -> (if (handsOverLevel) predecessor.withLevelOf(original) else predecessor).copy(
                    replacementDate = original.replacementDate,
                    replacementMileage = original.replacementMileage,
                    updatedAt = updatedAt
                )
                // Второго активного не заводим, даже если данные уже были испорчены
                others.none { it.isActive } -> reactivated(predecessor, updatedAt)
                else -> predecessor
            }
        }
        val chain = others.map { changed[it.id] ?: it }

        val plan = insertPlan(
            chain, updated.category, updated.installationMileage, updated.installationDate,
            isCurrent = original.isActive
        )
        val last = chain.maxWithOrNull(installationOrder)
        val lastReplacedAt = last?.replacementMileage
        // Категория была пустой (последний расходник сняли, нового не поставили), и правка
        // поставила запись в конец: сняли, значит, её — заменённый расходник не «оживает».
        // Без пробега снятия — «Шины», переехавшие в «Колёса» (MIGRATION_33_34): действующих там нет
        val inheritsRemoval = plan.isActive && !original.isActive && chain.none { it.isActive } &&
            last != null && (lastReplacedAt == null || lastReplacedAt >= updated.installationMileage)

        val placed = if (inheritsRemoval) {
            // Мерили последнее масло перед снятием, а это теперь она
            changed[last!!.id] = last.replacedBy(updated, updatedAt).let {
                when {
                    last.id == predecessor?.id -> it.withLevelOf(predecessor)
                    last.hasLevelDrop -> it.withLevelOf(null)
                    else -> it
                }
            }
            (if (last.hasLevelDrop) moved.withLevelOf(last) else moved).copy(
                isActive = false,
                replacementMileage = lastReplacedAt,
                replacementDate = last.replacementDate
            )
        } else {
            plan.replaced.forEach { replaced ->
                val closed = replaced.replacedBy(updated, updatedAt)
                // Прежний предшественник мог снова оказаться заменённым этой же записью — тогда
                // его ответ об уровне масла остаётся при нём: берём его из исходной записи.
                // У остальных решает план: замер перед преемником принадлежит вставленной записи
                changed[replaced.id] =
                    if (replaced.id == predecessor?.id) closed.withLevelOf(predecessor) else closed
            }
            val hasMeasured = plan.oilLevelDropMl != null || plan.oilLevelDropFraction != null
            (if (hasMeasured) {
                moved.copy(oilLevelDropMl = plan.oilLevelDropMl, oilLevelDropFraction = plan.oilLevelDropFraction)
            } else moved).placedBy(plan)
        }
        return listOf(placed) + changed.values.filter { it !in others }
    }

    private val Consumable.hasLevelDrop: Boolean
        get() = oilLevelDropMl != null || oilLevelDropFraction != null

    /** Замер уровня масла — из [source]; null — замера нет */
    private fun Consumable.withLevelOf(source: Consumable?): Consumable = copy(
        oilLevelDropMl = source?.oilLevelDropMl, oilLevelDropFraction = source?.oilLevelDropFraction
    )

    private fun Consumable.replacedBy(successor: Consumable, updatedAt: Long): Consumable = copy(
        isActive = false,
        replacementDate = successor.installationDate,
        replacementMileage = successor.installationMileage,
        updatedAt = updatedAt
    )

    // region Активность в категории

    /**
     * «Оставить последний»: активной остаётся самая свежая из активных установок, остальные
     * закрывает следующая за каждой, а не самая свежая: у трёх активных подряд первая
     * получала пробег и второй.
     *
     * @return только изменившиеся записи
     */
    fun keepSingleActive(sameCategory: List<Consumable>, updatedAt: Long): List<Consumable> {
        val ordered = sameCategory.sortedWith(installationOrder)
        val newest = ordered.lastOrNull { it.isActive } ?: return emptyList()
        return ordered.takeWhile { it.id != newest.id }.mapIndexedNotNull { index, outdated ->
            if (outdated.isActive) outdated.replacedBy(ordered[index + 1], updatedAt) else null
        }
    }

    /**
     * Активна не самая свежая установка категории.
     *
     * Светофор расходника считается по активной записи, поэтому такая перестановка врёт
     * ресурсом на весь разрыв пробегов: правка ТО на 6 000 км при текущих 80 000 делала
     * активной установку с 6 000, и категория горела красным.
     */
    data class StaleActive(
        /** Запись, которая числится активной сейчас */
        val active: Consumable,
        /** Запись, которая должна быть активной: самая свежая установка категории */
        val newest: Consumable
    )

    /**
     * Порядок установок в категории: пробег, затем дата, затем id.
     *
     * Пробег первичен — по нему же выбирает выжившего `DataIntegrityChecker`; дата разводит
     * две установки на одном пробеге, id — две установки одного дня.
     */
    private val installationOrder =
        compareBy<Consumable>({ it.installationMileage }, { it.installationDate }, { it.id })

    /**
     * Находка «активна не самая свежая» для одной категории.
     *
     * Случай «активных несколько» сюда не относится: его ищет отдельное правило
     * `duplicateActiveConsumables`, и две находки на одну категорию были бы шумом.
     * У «Другого» активности нет смысла: это разовые позиции ТО, а не цепочка замен.
     *
     * @param sameCategory все расходники одной категории (другие отфильтровываются здесь)
     */
    fun staleActive(sameCategory: List<Consumable>): StaleActive? {
        val category = sameCategory.firstOrNull()?.category ?: return null
        if (!ConsumableFormRules.supportsReminders(category)) return null

        val chain = sameCategory.filter { it.category == category }
        val active = chain.singleOrNull { it.isActive } ?: return null
        val newest = chain.maxWithOrNull(installationOrder) ?: return null

        return if (newest.id == active.id) null else StaleActive(active = active, newest = newest)
    }

    /**
     * Приводит активность в категории к инварианту «активна самая свежая установка».
     *
     * Возвращает **только изменившиеся** записи — их и нужно сохранить.
     *
     * Даты и пробеги замены правятся сознательно осторожно: только там, где сохранённое
     * значение невозможно (его нет, оно раньше собственной установки или позже установки
     * преемника). Значение, которое просто не совпало с установкой следующей записи,
     * остаётся как есть — пользователь мог ввести реальную дату снятия, и затирать её
     * ради красоты цепочки нельзя.
     *
     * @param sameCategory все расходники одной категории
     */
    fun repairActivity(sameCategory: List<Consumable>, updatedAt: Long): List<Consumable> {
        val category = sameCategory.firstOrNull()?.category ?: return emptyList()
        if (!ConsumableFormRules.supportsReminders(category)) return emptyList()

        val ordered = sameCategory.filter { it.category == category }.sortedWith(installationOrder)
        if (ordered.isEmpty()) return emptyList()

        val changed = mutableListOf<Consumable>()

        // Самая свежая установка — активна, и «заменена» она быть не может
        val newest = ordered.last()
        if (!newest.isActive || newest.replacementMileage != null || newest.replacementDate != null) {
            changed += newest.copy(
                isActive = true,
                replacementMileage = null,
                replacementDate = null,
                oilLevelDropMl = null,
                oilLevelDropFraction = null,
                updatedAt = updatedAt
            )
        }

        ordered.dropLast(1).forEachIndexed { index, current ->
            val successor = ordered[index + 1]
            val storedMileage = current.replacementMileage
            val impossible = storedMileage == null ||
                current.replacementDate == null ||
                storedMileage < current.installationMileage ||
                storedMileage > successor.installationMileage

            if (current.isActive || impossible) {
                changed += current.copy(
                    isActive = false,
                    replacementMileage =
                        if (impossible) successor.installationMileage else current.replacementMileage,
                    replacementDate =
                        if (impossible) successor.installationDate else current.replacementDate,
                    updatedAt = updatedAt
                )
            }
        }

        return changed
    }

    // endregion
}

