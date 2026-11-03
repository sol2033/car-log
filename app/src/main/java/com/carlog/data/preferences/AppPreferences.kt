package com.carlog.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.carlog.domain.model.OilVolumeUnit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.appPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "app_preferences"
)

private const val SHARED_PREFS_NAME = "app_settings"
private const val KEY_LANGUAGE = "language"

/**
 * Настройки приложения (тема, валюта)
 */
@Singleton
class AppPreferences @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val dataStore = context.appPreferencesDataStore
    private val sharedPrefs = context.getSharedPreferences(SHARED_PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private val THEME_MODE_KEY = stringPreferencesKey("theme_mode")
        private val CURRENCY_KEY = stringPreferencesKey("currency")
        private val LANGUAGE_KEY = stringPreferencesKey("language")
        private val IS_FIRST_LAUNCH_KEY = booleanPreferencesKey("is_first_launch")
        private val WHATS_NEW_SHOWN_FOR_KEY = stringPreferencesKey("whats_new_shown_for")
        private val OIL_CONSUMPTION_ENABLED_KEY = booleanPreferencesKey("oil_consumption_enabled")
        private val OIL_VOLUME_UNIT_KEY = stringPreferencesKey("oil_volume_unit")
    }

    // === Учёт расхода масла ===

    /**
     * Включён ли учёт расхода масла (доливы, падение уровня, блок в статистике).
     * По умолчанию включён. Выключение только прячет интерфейс: записи не удаляются,
     * а деньги за доливы остаются в статистике — это реальные траты.
     */
    val oilConsumptionEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[OIL_CONSUMPTION_ENABLED_KEY] ?: true
    }

    suspend fun setOilConsumptionEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[OIL_CONSUMPTION_ENABLED_KEY] = enabled
        }
    }

    /**
     * Единица объёмов масла на экранах (1.4.1): литры или миллилитры. Только показ и ввод —
     * в базе доливы всегда в литрах, см. [OilVolumeUnit]. По умолчанию литры, как было.
     */
    val oilVolumeUnit: Flow<OilVolumeUnit> = dataStore.data.map { preferences ->
        OilVolumeUnit.fromStored(preferences[OIL_VOLUME_UNIT_KEY])
    }

    suspend fun setOilVolumeUnit(unit: OilVolumeUnit) {
        dataStore.edit { preferences ->
            preferences[OIL_VOLUME_UNIT_KEY] = unit.name
        }
    }

    // === Окно «Что нового» ===

    /**
     * Версия, для которой окно с изменениями уже показывали. Пустая строка — не показывали
     * ни разу. Сравнение именно с версией, а не булев флаг: так окно появится один раз
     * и на свежей установке, и после каждого обновления.
     */
    val whatsNewShownFor: Flow<String> = dataStore.data.map { preferences ->
        preferences[WHATS_NEW_SHOWN_FOR_KEY] ?: ""
    }

    suspend fun setWhatsNewShownFor(versionName: String) {
        dataStore.edit { preferences ->
            preferences[WHATS_NEW_SHOWN_FOR_KEY] = versionName
        }
    }

    // === Тема ===

    val themeMode: Flow<ThemeMode> = dataStore.data.map { preferences ->
        val themeName = preferences[THEME_MODE_KEY] ?: ThemeMode.SYSTEM.name
        ThemeMode.valueOf(themeName)
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        dataStore.edit { preferences ->
            preferences[THEME_MODE_KEY] = mode.name
        }
    }

    // === Валюта ===

    val currency: Flow<Currency> = dataStore.data.map { preferences ->
        val currencyCode = preferences[CURRENCY_KEY] ?: Currency.RUB.code
        Currency.values().find { it.code == currencyCode } ?: Currency.RUB
    }

    suspend fun setCurrency(currency: Currency) {
        dataStore.edit { preferences ->
            preferences[CURRENCY_KEY] = currency.code
        }
    }

    // === Язык ===

    val language: Flow<String> = dataStore.data.map { preferences ->
        preferences[LANGUAGE_KEY] ?: "ru" // По умолчанию русский
    }

    suspend fun setLanguage(languageCode: String) {
        dataStore.edit { preferences ->
            preferences[LANGUAGE_KEY] = languageCode
        }
        // Также сохраняем в SharedPreferences для синхронного чтения при старте
        // Используем commit() для синхронного сохранения
        sharedPrefs.edit().putString(KEY_LANGUAGE, languageCode).commit()
    }

    // Синхронное чтение языка (для attachBaseContext)
    fun getLanguageSync(): String {
        return sharedPrefs.getString(KEY_LANGUAGE, "ru") ?: "ru"
    }

    // === Первый запуск ===

    val isFirstLaunch: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[IS_FIRST_LAUNCH_KEY] ?: true // По умолчанию true
    }

    suspend fun setFirstLaunchCompleted() {
        dataStore.edit { preferences ->
            preferences[IS_FIRST_LAUNCH_KEY] = false
        }
    }
}

/**
 * Режим темы
 */
enum class ThemeMode {
    LIGHT,      // Светлая
    DARK,       // Темная
    SYSTEM      // Системная
}

/**
 * Валюта
 */
enum class Currency(
    val code: String,
    val symbol: String,
    val displayName: String
) {
    RUB("RUB", "₽", "Российский рубль"),
    USD("USD", "$", "Доллар США"),
    EUR("EUR", "€", "Евро"),
    KZT("KZT", "₸", "Казахстанский тенге"),
    BYN("BYN", "Br", "Белорусский рубль")
}
