package com.carlog.data.repository

import com.carlog.domain.model.ConsumableChainRepair
import com.carlog.domain.model.Part

/**
 * Что показать в диалоге удаления ТО, ДТП или расходника.
 *
 * @property removedCount сколько расходников удалится
 * @property restorable категории, которые без удаляемых останутся пустыми, и их предыдущие
 * установки — пользователь решает, вернуть их или оставить категории пустыми
 * @property parts запчасти события — пользователь решает, удалить их вместе с ним или оставить
 */
data class ConsumableDeletePlan(
    val removedCount: Int,
    val restorable: List<ConsumableChainRepair.Restorable>,
    val parts: List<Part> = emptyList()
)
