package com.carlog.util

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.carlog.data.preferences.Currency
import com.carlog.domain.model.CarOptions
import com.carlog.domain.model.ConsumableCategories
import com.carlog.domain.model.DocumentTypes
import com.carlog.domain.model.ExpenseCategories
import com.carlog.domain.model.FineViolationTypes
import com.carlog.domain.model.FuelConsumptionCalculator
import com.carlog.domain.model.OilConsumptionCalculator
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Подписи значений, которые лежат в базе по-русски (BUG-031) */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class StoredValuesTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `у каждого значения из списков есть подпись`() {
        val fuel = CarOptions.FUEL_TYPES + CarOptions.GAS_TYPES + CarOptions.PETROL_GRADES + CarOptions.ELECTRICITY
        val offered = fuel + fuel.map(FuelConsumptionCalculator::fuelGroup) + fuel.map(FuelConsumptionCalculator::volumeUnit) +
            CarOptions.TRANSMISSIONS + CarOptions.DRIVES + CarOptions.BODIES +
            ExpenseCategories.ALL + DocumentTypes.ALL + FineViolationTypes.ALL +
            ConsumableCategories.STANDARD_CATEGORIES + ConsumableCategories.ADDITIONAL_CATEGORIES +
            ConsumableCategories.OTHER + OilConsumptionCalculator.TOP_UP_COST_CATEGORY +
            Currency.entries.map { it.displayName }

        assertEquals(emptyList<String>(), offered.filter { StoredValues.labelRes(it) == null }.distinct())
    }

    @Test
    @Config(qualifiers = "ru")
    fun `по-русски подпись совпадает со значением`() {
        StoredValues.labels.keys.forEach { assertEquals(it, context.storedLabel(it)) }
    }

    @Test
    @Config(qualifiers = "en")
    fun `по-английски русских подписей нет`() {
        val russian = StoredValues.labels.keys.map(context::storedLabel).filter { it.contains(Regex("[а-яА-ЯёЁ]")) }
        assertEquals(emptyList<String>(), russian)
        assertEquals("Engine oil", context.storedLabel("Масло в двигателе"))
        assertEquals("введённое человеком не трогаем", "Мой фильтр", context.storedLabel("Мой фильтр"))
    }
}
