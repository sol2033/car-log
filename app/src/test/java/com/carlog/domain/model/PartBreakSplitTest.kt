package com.carlog.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Поломка части позиции (1.4.1): из двух шаровых сломалась одна. Главное — деньги:
 * две записи вместе стоят ровно столько же, сколько одна до деления.
 */
class PartBreakSplitTest {

    private val part = Part(
        id = 7, carId = 1, name = "Шаровая опора", installDate = 1_000, installMileage = 40_000,
        installationType = "Сервис", price = 3_000.0, servicePrice = 1_000.0,
        photosPaths = listOf("/photos/IMG_a.jpg"), quantity = 2, maintenanceType = "REPAIR",
        createdAt = 10, updatedAt = 10
    )

    private fun split(part: Part, count: Int) =
        PartBreakSplit.split(part, count, breakdownDate = 5_000, breakdownMileage = 55_000, now = 99)

    @Test
    fun `сломались все штуки — запись просто помечается, как до 1_4_1`() {
        val result = split(part, 2)
        assertNull(result.remaining)
        assertEquals(part.copy(
            isBroken = true, breakdownDate = 5_000, breakdownMileage = 55_000,
            mileageDriven = 15_000, updatedAt = 99
        ), result.broken)
    }

    @Test
    fun `одна из двух — сломанная часть остаётся исходной записью, остаток новый`() {
        val result = split(part, 1)
        val broken = result.broken
        val remaining = result.remaining!!

        assertEquals("id сохраняется у сломанной части", 7L, broken.id)
        assertTrue(broken.isBroken)
        assertEquals(1, broken.quantity)
        assertEquals(15_000, broken.mileageDriven)
        assertEquals("фото исходной записи остаются у неё", part.photosPaths, broken.photosPaths)

        assertEquals("новая запись", 0L, remaining.id)
        assertFalse(remaining.isBroken)
        assertNull(remaining.breakdownDate)
        assertNull(remaining.mileageDriven)
        assertEquals(1, remaining.quantity)
        // Всё, что описывает установку, у остатка то же
        assertEquals(part.installMileage, remaining.installMileage)
        assertEquals(part.maintenanceType, remaining.maintenanceType)
        assertEquals(part.name, remaining.name)

        assertEquals(1_500.0, broken.price, 0.0)
        assertEquals(1_500.0, remaining.price, 0.0)
        assertEquals(500.0, broken.servicePrice!!, 0.0)
        assertEquals(500.0, remaining.servicePrice!!, 0.0)
    }

    /** 1 000 ₽ на три штуки не делится: остаток округления — рабочей части, сумма точная */
    @Test
    fun `деление не теряет и не добавляет копеек`() {
        val odd = part.copy(price = 1_000.0, servicePrice = 100.0, quantity = 3)
        val result = split(odd, 1)
        assertEquals(333.33, result.broken.price, 0.0)
        assertEquals(666.67, result.remaining!!.price, 0.0)
        assertEquals(1_000.0, result.broken.price + result.remaining!!.price, 1e-9)
        assertEquals(100.0, result.broken.servicePrice!! + result.remaining!!.servicePrice!!, 1e-9)

        val two = split(odd, 2)
        assertEquals(666.67, two.broken.price, 0.0)
        assertEquals(333.33, two.remaining!!.price, 0.0)
    }

    @Test
    fun `стоимость установки не указана — у обеих частей её нет`() {
        val result = split(part.copy(servicePrice = null), 1)
        assertNull(result.broken.servicePrice)
        assertNull(result.remaining!!.servicePrice)
    }

    @Test
    fun `число вне диапазона прижимается к границам`() {
        assertNull("больше штук, чем есть, — сломаны все", split(part, 5).remaining)
        assertEquals("ноль — хотя бы одна", 1, split(part, 0).broken.quantity)
        assertNull("у одной штуки делить нечего", split(part.copy(quantity = 1), 1).remaining)
    }

    @Test
    fun `ресурс до поломки не бывает отрицательным`() {
        assertEquals(5_000, PartBreakSplit.drivenMileage(10_000, 15_000))
        assertEquals(0, PartBreakSplit.drivenMileage(10_000, 10_000))
        assertEquals(0, PartBreakSplit.drivenMileage(10_000, 9_000))
        assertEquals(null, PartBreakSplit.drivenMileage(10_000, null))
    }
}
