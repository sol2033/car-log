package com.carlog.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.ConsumablePreferences
import com.carlog.data.repository.BreakdownRepository
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ConsumableRepository
import com.carlog.data.repository.ImmediateTransaction
import com.carlog.data.repository.NameSuggestionRepository
import com.carlog.data.repository.PartRepository
import com.carlog.domain.model.Car
import com.carlog.domain.model.MaintenanceType
import com.carlog.presentation.screens.breakdowns.AddBreakdownScreen
import com.carlog.presentation.screens.breakdowns.AddBreakdownViewModel
import com.carlog.presentation.screens.breakdowns.TemporaryConsumable
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Форма ТО / ремонта / тюнинга — самая большая в приложении. Проверяем путь пользователя:
 * пустая форма, заполнение и сохранение одним нажатием.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class AddBreakdownFormTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun text(id: Int) = context.getString(id)

    private val breakdownRepository = mockk<BreakdownRepository>(relaxed = true)
    private val carRepository = mockk<CarRepository>(relaxed = true)
    private val consumableRepository = mockk<ConsumableRepository>(relaxed = true)

    private val car = Car(
        id = 1, brand = "Lada", model = "Vesta", year = null, color = null, licensePlate = null,
        vin = null, engineModel = null, engineVolume = null, transmissionType = null, driveType = null,
        bodyType = null, fuelType = "Бензин", currentMileage = 60_000, purchaseMileage = null,
        purchaseDate = null, mainPhotoPath = null, photosPaths = null, notes = null, createdAt = 0, updatedAt = 0
    )

    private var closed = false

    private fun open(): AddBreakdownViewModel {
        every { carRepository.getCarById(1) } returns flowOf(car)
        coEvery { carRepository.getCarByIdOnce(1) } returns car
        every { consumableRepository.getConsumablesByCarId(1) } returns flowOf(emptyList())
        coEvery { breakdownRepository.insertBreakdown(any()) } returns 42
        val viewModel = AddBreakdownViewModel(
            breakdownRepository, carRepository, mockk<PartRepository>(relaxed = true), consumableRepository,
            mockk<ConsumablePreferences>(relaxed = true) { every { selectedCategories(any()) } returns flowOf(emptySet()) },
            mockk<AppPreferences>(relaxed = true) { every { oilConsumptionEnabled } returns flowOf(true) },
            mockk<DataChangeNotifier>(relaxed = true),
            mockk<NameSuggestionRepository>(relaxed = true) {
                every { serviceNameSuggestions(any()) } returns flowOf(emptyList())
            },
            ImmediateTransaction,
            SavedStateHandle(mapOf("carId" to 1L))
        )
        composeRule.setContent { AddBreakdownScreen(onNavigateBack = { closed = true }, viewModel = viewModel) }
        composeRule.waitForIdle()
        return viewModel
    }

    private fun save() {
        composeRule.onNodeWithContentDescription(text(R.string.save)).performClick()
    }

    @Test
    fun `пустая форма — подсказка об ошибках и ничего не записано`() {
        open()

        save()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(text(R.string.form_has_errors)).performScrollTo().assertIsDisplayed()
        coVerify(exactly = 0) { breakdownRepository.insertBreakdown(any()) }
        assertTrue(!closed)
    }

    /** BUG-263: поле с ошибкой оставалось за экраном, форма уезжала к общей строке внизу */
    @Test
    fun `пустая форма прокручивается к первому полю с ошибкой`() {
        open()
        composeRule.onNodeWithText(text(R.string.parts_cost)).performScrollTo()

        save()
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText(text(R.string.error_required_field), useUnmergedTree = true)[0].assertIsDisplayed()
    }

    /** BUG-274: нажимался только сам квадратик, надпись рядом — нет */
    @Test
    fun `галочка и переключатель нажимаются по надписи`() {
        val viewModel = open()
        composeRule.onNodeWithText(text(R.string.specific_parts_list)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.service_maintenance)).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(false, viewModel.state.value.useGeneralPartsCost)
            assertEquals(true, viewModel.state.value.isServiceMaintenance)
        }
    }

    @Test
    fun `под общей суммой запчастей рядом с расходником есть «Тип работы»`() {
        val viewModel = open()
        composeRule.runOnIdle {
            viewModel.addTemporaryConsumable(
                TemporaryConsumable(
                    category = "Масло в двигателе", manufacturer = null, articleNumber = null, cost = 3_000.0,
                    isInstalledAtService = false, serviceCost = null, volume = null,
                    replacementIntervalMileage = null, replacementIntervalDays = null, notes = null
                )
            )
        }
        composeRule.onNodeWithText(text(R.string.event_part_type)).assertDoesNotExist()

        composeRule.onNodeWithText(text(R.string.parts_cost)).performScrollTo().performTextInput("20000")
        composeRule.onNodeWithText(text(R.string.event_part_type)).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(text(R.string.maintenance_type_modification)).performScrollTo().performClick()
        composeRule.runOnIdle {
            assertEquals(MaintenanceType.MODIFICATION, viewModel.state.value.generalPartsType)
        }
    }

    @Test
    fun `заполненный ремонт сохраняется один раз даже при двойном нажатии`() {
        open()

        composeRule.onNodeWithText(text(R.string.maintenance_type_repair)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.event_form_title)).performScrollTo().performTextInput("Замена рычага")
        composeRule.onNodeWithText(text(R.string.breakdown_description)).performScrollTo().performTextInput("Стук спереди")
        save()
        save()
        composeRule.waitForIdle()

        coVerify(exactly = 1) {
            breakdownRepository.insertBreakdown(match { it.title == "Замена рычага" && it.breakdownMileage == 60_000 })
        }
        coVerify { carRepository.updateCarMileageAfterEdit(1, null, 60_000) }
        assertTrue("экран закрылся после сохранения", closed)
    }
}
