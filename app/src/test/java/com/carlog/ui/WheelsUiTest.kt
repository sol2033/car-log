package com.carlog.ui

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.R
import com.carlog.data.local.CarLogDatabase
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ImmediateTransaction
import com.carlog.data.repository.WheelRepository
import com.carlog.domain.model.WheelKind
import com.carlog.domain.model.WheelPosition
import com.carlog.domain.model.WheelRules
import com.carlog.domain.model.WheelSeason
import com.carlog.presentation.screens.statistics.StatsFixtures
import com.carlog.presentation.screens.wheels.WheelFormScreen
import com.carlog.presentation.screens.wheels.WheelFormViewModel
import com.carlog.presentation.screens.wheels.WheelsScreen
import com.carlog.presentation.screens.wheels.WheelsViewModel
import com.carlog.util.FormDraft
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Раздел «Колёса»: добавить комплект, поставить другой, заменить шины */
@RunWith(AndroidJUnit4::class)
// Ширина — см. ThirdAuditUiTest: шире 320dp окно с полем ввода под Robolectric не успокаивается
@Config(application = Application::class, qualifiers = "ru-w320dp-h740dp")
class WheelsUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, CarLogDatabase::class.java).allowMainThreadQueries()
        .setQueryExecutor(Runnable::run).setTransactionExecutor(Runnable::run).build()
    private val repository = WheelRepository(db.wheelDao(), ImmediateTransaction)
    private val car = StatsFixtures.car()
    private val cars = mockk<CarRepository>(relaxed = true) {
        every { getCarById(1) } returns flowOf(car)
        coEvery { getCarByIdOnce(1) } returns car
    }
    private val preferences = mockk<AppPreferences>(relaxed = true) {
        every { treadTrackingEnabled } returns flowOf(true)
        every { oldTiresHidden(1) } returns flowOf(false)
    }
    private val consumables = mockk<com.carlog.data.repository.ConsumableRepository>(relaxed = true) {
        every { getConsumablesByCategory(1, "Шины") } answers { db.consumableDao().getConsumablesByCategory(1, "Шины") }
    }
    private fun text(id: Int) = context.getString(id)
    /** Room и корутины ViewModel отвечают через главный поток — его надо прокручивать самим */
    private fun waitFor(condition: () -> Boolean) = composeRule.waitUntil(10_000) {
        shadowOf(Looper.getMainLooper()).idle()
        condition()
    }

    private fun data() = runBlocking { repository.getWheels(1).first() }
    private fun tap(id: Int) = composeRule.onNodeWithText(text(id)).performScrollTo().performClick()

    @Before
    fun setUp() = runBlocking { db.carDao().insertCar(car); Unit }

    @After
    fun tearDown() = db.close()

    private fun form(vararg args: Pair<String, Any?>) =
        WheelFormViewModel(repository, cars, consumables, mockk(relaxed = true), SavedStateHandle(mapOf("carId" to 1L, *args)))

    private fun openForm(vm: WheelFormViewModel): WheelFormViewModel {
        composeRule.setContent { WheelFormScreen(onNavigateBack = {}, viewModel = vm) }
        waitFor { !vm.state.value.isLoading }
        return vm
    }

    private fun WheelFormViewModel.saveNow() {
        composeRule.runOnIdle { save() }
        waitFor { state.value.isSaved || state.value.error != null }
    }

    @Test
    fun `новый комплект — размер одними цифрами, цена за штуку, сразу на машине`() {
        val vm = openForm(form())
        composeRule.onNodeWithText(text(R.string.manufacturer)).performScrollTo().performTextInput("Michelin")
        composeRule.onNodeWithText(text(R.string.wheel_model)).performScrollTo().performTextInput("Pilot Sport 4")
        composeRule.onNodeWithText(text(R.string.tire_size)).performScrollTo().performTextInput("225/75r16")
        composeRule.onNodeWithText("225x75 R16").assertExists()
        composeRule.onNodeWithText(text(R.string.save)).performScrollTo().performClick()
        waitFor { vm.state.value.isSaved }

        val tire = data().items.single()
        assertEquals(listOf("Michelin", "Pilot Sport 4", "225x75 R16"), listOf(tire.manufacturer, tire.model, tire.size))
        assertEquals(4, tire.quantity)
        assertEquals(WheelSeason.SUMMER, WheelRules.mountedSet(data())?.season)
    }

    /** BUG-271: у цены стояла «*», хотя подсказка под ней разрешает оставить поле пустым */
    @Test
    fun `цена комплекта необязательна — без звёздочки`() {
        openForm(form())
        val label = text(R.string.price_per_unit_label)
        composeRule.onNodeWithText(label).assertDoesNotExist()
        composeRule.onNodeWithText(label.removeSuffix(" *")).assertExists()
    }

    @Test
    fun `неполный размер не сохраняется и показывает, что не так`() {
        val vm = openForm(form())
        composeRule.onNodeWithText(text(R.string.tire_size)).performScrollTo().performTextInput("225")
        vm.saveNow()
        composeRule.onNodeWithText(text(R.string.wheel_error_size)).performScrollTo().assertIsDisplayed()
        assertTrue(data().items.isEmpty())
    }

    @Test
    fun `у запаски нет ни сезона, ни разных колёс, ни пробега`() {
        val vm = openForm(form("spare" to true))
        composeRule.onNodeWithText(text(R.string.wheel_different)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.wheel_season_winter)).assertDoesNotExist()
        vm.saveNow()
        assertEquals(1, data().items.single().quantity)
        assertTrue("пробег запаски не идёт", data().usages.isEmpty())
    }

    @Test
    fun `колёса разные — у каждого свои данные`() {
        val vm = openForm(form())
        tap(R.string.wheel_different)
        assertEquals(4, vm.state.value.tires.size)
        composeRule.onNodeWithText(text(R.string.wheel_rear_right)).performScrollTo().assertIsDisplayed()
        composeRule.runOnIdle { vm.updateItem(WheelKind.TIRE, 3, vm.state.value.tires[3].copy(model = "Другая")) }
        vm.saveNow()
        assertEquals(listOf(null, null, null, "Другая"), WheelRules.itemsOf(data(), data().sets.single().id).map { it.model })
    }

    @Test
    fun `черновик формы переживает выгрузку`() {
        val vm = form()
        waitFor { !vm.state.value.isLoading }
        vm.update { it.copy(name = "На дачу") }
        val bytes = FormDraft.encode(vm.state.value)
        assertNotNull(bytes)
        assertEquals(vm.state.value, FormDraft.decode(bytes))
    }

    @Test
    fun `перенесённые шины требуют сезон, показывают старую цену, а из истории добавляется второй комплект`() {
        val day = java.time.LocalDate.of(2025, 5, 1)
        val winterOld = StatsFixtures.consumable(7, day, 40_000.0).copy(category = "Шины", isActive = false, installationMileage = 50_000)
        val summerOld = winterOld.copy(id = 8, manufacturer = "Летние", cost = 30_000.0, installationMileage = 40_000, replacementMileage = 50_000)
        runBlocking {
            db.consumableDao().insertConsumable(winterOld)
            db.consumableDao().insertConsumable(summerOld)
            repository.addFromOldTires(winterOld, WheelSeason.UNKNOWN)
        }
        var opened: Long? = null
        val vm = WheelsViewModel(repository, cars, consumables, mockk(relaxed = true), preferences, SavedStateHandle(mapOf("carId" to 1L)))
        composeRule.setContent { WheelsScreen({}, {}, { opened = it }, { _, _, _ -> }, {}, vm) }
        waitFor { !vm.state.value.isLoading }

        composeRule.onNodeWithText("в старой записи", substring = true).assertExists()
        composeRule.onAllNodesWithText(text(R.string.wheel_season_choose)).onFirst().performScrollTo().performClick()
        val unknown = data().sets.single().id
        composeRule.runOnIdle { assertEquals(unknown, opened) }

        // Без сезона форма не сохраняется, с сезоном — цена по-прежнему только в старой записи
        val form = form("setId" to unknown)
        waitFor { !form.state.value.isLoading }
        assertEquals(40_000.0, form.state.value.tires.single().recordedCost)
        form.saveNow()
        assertEquals(R.string.wheel_season_required, form.state.value.error?.res)
        form.update { it.copy(season = WheelSeason.WINTER) }
        form.saveNow()
        assertEquals(WheelSeason.WINTER to null, data().let { it.sets.single().season to it.items.single().cost })

        tap(R.string.old_tires_add)
        composeRule.onNodeWithText(text(R.string.wheel_season_summer)).performClick()
        waitFor { data().sets.size == 2 }
        assertEquals(WheelSeason.SUMMER, data().sets.last().season)
    }

    /** BUG-284: у каждого из четырёх колёс писалось, что в старой карточке записана четверть цены */
    @Test
    fun `у отдельного колеса старая цена названа долей, форма сохраняется галочкой сверху`() {
        val old = StatsFixtures.consumable(7, java.time.LocalDate.of(2025, 5, 1), 40_000.0).copy(category = "Шины", installationMileage = 50_000)
        runBlocking {
            db.consumableDao().insertConsumable(old)
            repository.addFromOldTires(old, WheelSeason.SUMMER)
        }
        val vm = form("setId" to data().sets.single().id)
        waitFor { !vm.state.value.isLoading }
        composeRule.setContent { WheelFormScreen({}, vm) }
        val whole = text(R.string.wheel_price_in_old).substringAfter("%1\$s")
        composeRule.onNodeWithText(whole, substring = true).assertExists()

        composeRule.runOnIdle { vm.setDifferent(WheelKind.TIRE, true) }
        composeRule.onNodeWithText(whole, substring = true).assertDoesNotExist()
        composeRule.onAllNodesWithText("на это колесо приходится", substring = true).onFirst().assertExists()

        composeRule.onNodeWithContentDescription(text(R.string.save)).performClick()
        waitFor { vm.state.value.isSaved }
    }

    @Test
    fun `карточка убранной категории говорит, где это теперь, и не считает срок`() {
        val old = StatsFixtures.consumable(1, java.time.LocalDate.of(2020, 1, 1), 500.0)
            .copy(category = "AdBlue/DEF", isActive = true, replacementIntervalDays = 30)
        composeRule.setContent {
            com.carlog.presentation.screens.consumables.ConsumableCard(
                com.carlog.presentation.screens.consumables.ConsumableWithStatus(
                    old.category, old, com.carlog.util.ConsumableStatus.calculateStatus(old, 100_000)
                ), {}
            )
        }
        composeRule.onNodeWithText(text(R.string.moved_title)).assertExists()
        composeRule.onNodeWithText(text(R.string.moved_adblue)).assertExists()
        composeRule.onNodeWithText("просроч", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun `поставить зимние — летние снимаются`() {
        form().apply { waitFor { !state.value.isLoading }; saveNow() }
        form().apply { waitFor { !state.value.isLoading }; assertEquals(WheelSeason.WINTER, state.value.season); saveNow() }
        var replaced: Triple<Long, WheelKind, WheelPosition?>? = null
        val vm = WheelsViewModel(repository, cars, consumables, mockk(relaxed = true), preferences, SavedStateHandle(mapOf("carId" to 1L)))
        composeRule.setContent {
            WheelsScreen({}, {}, {}, { set, kind, position -> replaced = Triple(set, kind, position) }, {}, vm)
        }
        waitFor { !vm.state.value.isLoading }

        tap(R.string.wheel_mount)
        composeRule.onNodeWithText(text(R.string.save)).performClick()
        waitFor { WheelRules.mountedSet(data())?.season == WheelSeason.WINTER }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithText(text(R.string.wheel_replace_tires)).onFirst().performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.wheel_front_right)).performScrollTo().performClick()
        composeRule.onNodeWithText(text(R.string.wheel_next)).performClick()
        composeRule.runOnIdle { assertEquals(WheelKind.TIRE to WheelPosition.FRONT_RIGHT, replaced!!.second to replaced!!.third) }
    }

    /** BUG-285: «Заменить диски» у комплекта без дисков открывало пустое окно */
    @Test
    fun `диски, которых ещё нет, ставятся сразу через форму`() {
        form().apply { waitFor { !state.value.isLoading }; saveNow() }
        var replaced: Triple<Long, WheelKind, WheelPosition?>? = null
        val vm = WheelsViewModel(repository, cars, consumables, mockk(relaxed = true), preferences, SavedStateHandle(mapOf("carId" to 1L)))
        composeRule.setContent {
            WheelsScreen({}, {}, {}, { set, kind, position -> replaced = Triple(set, kind, position) }, {}, vm)
        }
        waitFor { !vm.state.value.isLoading }
        val set = data().sets.single().id
        assertEquals(false, data().items.any { it.kind == WheelKind.DISC })

        composeRule.onNodeWithText(text(R.string.wheel_replace_discs)).assertDoesNotExist()
        composeRule.onNodeWithText(text(R.string.wheel_put_discs)).performScrollTo().performClick()
        waitFor { replaced != null }
        assertEquals(Triple(set, WheelKind.DISC, null), replaced)

        val discs = form("setId" to set, "kind" to "DISC")
        waitFor { !discs.state.value.isLoading }
        assertEquals("старых дисков нет — девать нечего", false, discs.state.value.hasOld)
        val tires = form("setId" to set, "kind" to "TIRE")
        waitFor { !tires.state.value.isLoading }
        assertEquals(true, tires.state.value.hasOld)
    }
}
