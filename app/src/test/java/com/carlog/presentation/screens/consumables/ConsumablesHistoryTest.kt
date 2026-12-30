package com.carlog.presentation.screens.consumables

import androidx.lifecycle.SavedStateHandle
import com.carlog.data.repository.ConsumableRepository
import com.carlog.domain.model.ConsumableCategories
import com.carlog.presentation.screens.statistics.StatsFixtures
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

/** «История» показывает и категории, где активного расходника уже нет (BUG-025) */
@OptIn(ExperimentalCoroutinesApi::class)
class ConsumablesHistoryTest {

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `категория без активного расходника есть в истории`() {
        fun item(id: Long, category: String, active: Boolean) =
            StatsFixtures.consumable(id, LocalDate.of(2025, 5, 1), 1.0).copy(category = category, isActive = active)
        val all = listOf(
            item(1, "Свечи", active = false), item(2, "Масло", active = true), item(3, "Масло", active = false),
            item(4, ConsumableCategories.OTHER, active = true)
        )
        val repository = mockk<ConsumableRepository> {
            every { getConsumablesByCarId(1) } returns flowOf(all)
            every { getActiveConsumablesByCarId(1) } returns flowOf(all.filter { it.isActive })
        }
        val vm = ConsumablesHistoryViewModel(repository, SavedStateHandle(mapOf("carId" to 1L)))
        assertEquals(listOf("Масло", "Свечи"), vm.state.value.categories)
    }
}
