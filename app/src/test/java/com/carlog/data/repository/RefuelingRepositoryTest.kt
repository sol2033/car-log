package com.carlog.data.repository

import com.carlog.data.local.dao.RefuelingDao
import com.carlog.domain.model.Refueling
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Расход «с даты»: точкой отсчёта становится первая заправка в этот день или позже */
class RefuelingRepositoryTest {

    private val dao = mockk<RefuelingDao>(relaxed = true)
    private val repository = RefuelingRepository(dao, ImmediateTransaction)

    private fun refueling(id: Long, date: Long, reset: Boolean = false) = Refueling(
        id = id, carId = 1, date = date, mileage = id.toInt() * 100, liters = 30.0,
        fuelType = "АИ-95", isConsumptionResetPoint = reset
    )

    @Test
    fun `точка ставится на первую заправку с даты, прежняя снимается`() = runTest {
        every { dao.getRefuelingsByCarId(1) } returns flowOf(
            listOf(refueling(1, 100, reset = true), refueling(2, 200), refueling(3, 300))
        )

        assertTrue(repository.startConsumptionFrom(1, 150))

        coVerifyOrder {
            dao.clearConsumptionResetPoints(1, any())
            dao.updateRefueling(match { it.id == 2L && it.isConsumptionResetPoint })
        }
    }

    @Test
    fun `заправок с даты нет — точки сняты, ждём следующую`() = runTest {
        every { dao.getRefuelingsByCarId(1) } returns flowOf(listOf(refueling(1, 100, reset = true)))

        assertFalse(repository.startConsumptionFrom(1, 500))

        coVerify { dao.clearConsumptionResetPoints(1, any()) }
        coVerify(exactly = 0) { dao.updateRefueling(any()) }
    }
}
