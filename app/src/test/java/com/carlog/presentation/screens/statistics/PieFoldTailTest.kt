package com.carlog.presentation.screens.statistics

import com.carlog.domain.model.CostDistributionItem
import com.carlog.presentation.screens.statistics.charts.foldTail
import org.junit.Assert.assertEquals
import org.junit.Test

/** Круг расходников: доли считаются от всей суммы, а не от показанных семи категорий (BUG-021) */
class PieFoldTailTest {

    private fun items(count: Int) = (1..count).map { CostDistributionItem("К$it", 1_000.0, 100f / count) }

    @Test
    fun `хвост сворачивается, сумма не меняется`() {
        val folded = items(10).foldTail(7, "Прочее")
        assertEquals(7, folded.size)
        assertEquals("Прочее", folded.last().category)
        assertEquals(4_000.0, folded.last().amount, 0.01)
        assertEquals(10_000.0, folded.sumOf { it.amount }, 0.01)
        assertEquals("доля категории — честные 10%", 0.1, folded.first().amount / folded.sumOf { it.amount }, 0.0001)
    }

    @Test
    fun `семь категорий остаются как есть`() = assertEquals(items(7), items(7).foldTail(7, "Прочее"))
}
