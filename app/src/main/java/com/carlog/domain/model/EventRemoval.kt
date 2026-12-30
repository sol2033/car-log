package com.carlog.domain.model

/**
 * Что происходит с деньгами и позициями события, когда удаляют его или его расходник
 * либо меняют цену расходника или запчасти на их собственном экране.
 * Чистые функции без IO (правило 9).
 */
object EventRemoval {

    /**
     * Запчасти события, которые можно удалить вместе с ним. Запчасть, привязанная ещё и
     * к другому событию, остаётся: там она часть его стоимости.
     */
    fun ownParts(
        installedPartIds: List<Long>?,
        carParts: List<Part>,
        otherEventsPartIds: Set<Long>
    ): List<Part> {
        val ids = installedPartIds.orEmpty().toSet() - otherEventsPartIds
        return carParts.filter { it.id in ids }
    }

    /**
     * Событие после удаления его расходника: ссылка убрана, стоимость расходника вычтена.
     *
     * Ниже суммы оставшихся позиций стоимость не опускается: цену расходника могли поднять
     * на его экране, не пересохраняя событие, и тогда вычлось бы больше, чем он в нём стоил.
     *
     * @param remainingPositionsCost сумма запчастей и расходников, которые в событии остались
     */
    fun withoutConsumable(
        event: Breakdown,
        consumable: Consumable,
        remainingPositionsCost: Double,
        updatedAt: Long
    ): Breakdown {
        val floor = minOf(event.partsCost, maxOf(0.0, remainingPositionsCost))
        val partsCost = (event.partsCost - (consumable.cost ?: 0.0)).coerceIn(floor, maxOf(floor, event.partsCost))
        return event.copy(
            linkedConsumableIds = event.linkedConsumableIds.orEmpty()
                .filterNot { it == consumable.id }.ifEmpty { null },
            partsCost = partsCost,
            totalCost = (event.totalCost - (event.partsCost - partsCost)).coerceAtLeast(0.0),
            updatedAt = updatedAt
        )
    }

    /**
     * Событие после того, как цену его расходника или запчасти исправили на экране самой позиции:
     * стоимость сдвигается на ту же разницу. Без этого масло дешевело, а ТО стоило по-прежнему,
     * и лишнее при следующем сохранении события оседало в «Запчастях не из списка».
     *
     * Ниже суммы позиций стоимость не опускается: событие могло отстать от цен ещё раньше.
     *
     * @param positionsCost сумма запчастей и расходников события уже с новой ценой
     */
    fun withPositionCost(
        event: Breakdown,
        oldCost: Double?,
        newCost: Double?,
        positionsCost: Double,
        updatedAt: Long
    ): Breakdown {
        val partsCost = maxOf(event.partsCost + (newCost ?: 0.0) - (oldCost ?: 0.0), positionsCost, 0.0)
        return event.copy(
            partsCost = partsCost,
            totalCost = (event.totalCost + partsCost - event.partsCost).coerceAtLeast(0.0),
            updatedAt = updatedAt
        )
    }

    /**
     * ДТП после того, как цену его запчасти исправили на экране запчасти. Стоимость работ отдельно
     * не хранится — это остаток `repairCost` над запчастями, и без сдвига на разницу он искажался:
     * запчасть подорожала с 10 000 до 20 000 — работы за 5 000 пропадали при сохранении ДТП.
     *
     * Ниже суммы запчастей стоимость не опускается; незаполненная остаётся незаполненной.
     *
     * @param partsCost сумма запчастей ДТП уже с новой ценой
     */
    fun withPartPrice(
        accident: Accident,
        oldPrice: Double,
        newPrice: Double,
        partsCost: Double,
        updatedAt: Long
    ): Accident {
        val repairCost = accident.repairCost ?: return accident
        return accident.copy(
            repairCost = maxOf(repairCost + newPrice - oldPrice, partsCost, 0.0),
            updatedAt = updatedAt
        )
    }
}
