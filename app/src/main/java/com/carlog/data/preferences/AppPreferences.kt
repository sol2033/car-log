package com.carlog.data.preferences

import com.carlog.domain.model.TireSeasonDates
import java.time.MonthDay
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.carlog.domain.model.CostCategory
import com.carlog.domain.model.OilVolumeUnit
import com.carlog.domain.model.RepairsAccumulation
import com.carlog.domain.model.RepairsChartUnit
import com.carlog.domain.model.RepairsScope
import com.carlog.domain.model.StatisticsBlock
import com.carlog.domain.model.StatisticsSettings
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
        private val TREAD_TRACKING_KEY = booleanPreferencesKey("tread_tracking_enabled")
        private val TIRE_SEASON_REMINDER_KEY = booleanPreferencesKey("tire_season_reminder")
        private val TIRE_SUMMER_KEY = stringPreferencesKey("tire_summer_date")
        private val TIRE_WINTER_KEY = stringPreferencesKey("tire_winter_date")
        private val OIL_VOLUME_UNIT_KEY = stringPreferencesKey("oil_volume_unit")
        private val REMINDERS_ENABLED_KEY = booleanPreferencesKey("reminders_enabled")
        private val NOTIFICATION_PERMISSION_ASKED_KEY = booleanPreferencesKey("notification_permission_asked")
        private val NOTIFICATION_PERMISSION_ASKED_INSTALL_KEY =
            longPreferencesKey("notification_permission_asked_install")
    }

    // === Напоминания (1.5.0) ===

    /**
     * Push-напоминания о сроках: документы, расходники с интервалом в днях, скидка на штраф.
     * По умолчанию включены — выключаются в настройках. Только по датам, см. [com.carlog.domain.model.ReminderRules].
     */
    val remindersEnabled: Flow<Boolean> = dataStore.data.map { preferences ->
        preferences[REMINDERS_ENABLED_KEY] ?: true
    }

    suspend fun setRemindersEnabled(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[REMINDERS_ENABLED_KEY] = enabled
        }
    }

    /**
     * Спрашивали ли разрешение на уведомления (Android 13+) при запуске. Спрашиваем один раз:
     * отказ уважаем, а включить уведомления снова можно переключателем в настройках.
     *
     * Запоминаем вместе с временем установки: копия Google возвращает настройки после
     * переустановки, а само разрешение — нет, и о нём больше никогда не спросили бы.
     */
    val notificationPermissionAsked: Flow<Boolean> = dataStore.data.map { preferences ->
        val askedForInstall = preferences[NOTIFICATION_PERMISSION_ASKED_INSTALL_KEY]
        when {
            askedForInstall != null -> askedForInstall == packageInfo.firstInstallTime
            // Спросили до того, как стали запоминать установку: верим, если приложение обновили
            packageInfo.lastUpdateTime > packageInfo.firstInstallTime ->
                preferences[NOTIFICATION_PERMISSION_ASKED_KEY] ?: false
            else -> false
        }
    }

    private val packageInfo by lazy { context.packageManager.getPackageInfo(context.packageName, 0) }

    suspend fun setNotificationPermissionAsked() {
        dataStore.edit { preferences ->
            preferences[NOTIFICATION_PERMISSION_ASKED_INSTALL_KEY] = packageInfo.firstInstallTime
        }
    }

    // === Колёса ===

    /** Подсказку «в истории есть ещё шины» скрыли; сами записи остаются в истории расходников */
    fun oldTiresHidden(carId: Long): Flow<Boolean> =
        dataStore.data.map { it[booleanPreferencesKey("old_tires_hidden_$carId")] ?: false }

    suspend fun hideOldTires(carId: Long) {
        dataStore.edit { it[booleanPreferencesKey("old_tires_hidden_$carId")] = true }
    }

    /** Записывать ли остаток протектора. По умолчанию выключено: меряют его немногие */
    val treadTrackingEnabled: Flow<Boolean> = dataStore.data.map { it[TREAD_TRACKING_KEY] ?: false }

    suspend fun setTreadTrackingEnabled(enabled: Boolean) {
        dataStore.edit { it[TREAD_TRACKING_KEY] = enabled }
    }

    /** Напоминать ли о сезонной смене шин; по умолчанию выключено */
    val tireSeasonReminderEnabled: Flow<Boolean> = dataStore.data.map { it[TIRE_SEASON_REMINDER_KEY] ?: false }

    suspend fun setTireSeasonReminderEnabled(enabled: Boolean) {
        dataStore.edit { it[TIRE_SEASON_REMINDER_KEY] = enabled }
    }

    val tireSeasonDates: Flow<TireSeasonDates> = dataStore.data.map { preferences ->
        fun day(key: Preferences.Key<String>, default: MonthDay) =
            preferences[key]?.let { runCatching { MonthDay.parse(it) }.getOrNull() } ?: default
        TireSeasonDates(
            summer = day(TIRE_SUMMER_KEY, TireSeasonDates.DEFAULT_SUMMER),
            winter = day(TIRE_WINTER_KEY, TireSeasonDates.DEFAULT_WINTER)
        )
    }

    suspend fun setTireSeasonDates(dates: TireSeasonDates) {
        dataStore.edit {
            it[TIRE_SUMMER_KEY] = dates.summer.toString()
            it[TIRE_WINTER_KEY] = dates.winter.toString()
        }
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

    // === Статистика: что показывать (1.5.0) ===

    /**
     * Настройки экрана статистики **одной машины**: скрытые блоки и вид графика ремонтов
     * нарастающим итогом. Ключи с `carId`: машины записываются с AUTOINCREMENT, и при обычной
     * работе id удалённой машины никому не достанется. Исключение — восстановление старого
     * бэкапа: он возвращает и счётчик id, и новая машина может получить id машины, которой в
     * копии не было, вместе с её настройками. Это только вид экрана (какие блоки скрыты),
     * данные не затрагиваются, поэтому ключи не чистим.
     */
    fun statisticsSettings(carId: Long): Flow<StatisticsSettings> = dataStore.data.map { preferences ->
        StatisticsSettings(
            hiddenBlocks = StatisticsBlock.fromStored(preferences[statsHiddenKey(carId)] ?: emptySet()),
            repairsUnit = enumOrDefault(preferences[statsRepairsUnitKey(carId)], RepairsChartUnit.MONEY),
            repairsAccumulation = enumOrDefault(
                preferences[statsRepairsAccumulationKey(carId)], RepairsAccumulation.SINCE_PURCHASE
            ),
            repairsScope = enumOrDefault(preferences[statsRepairsScopeKey(carId)], RepairsScope.REPAIRS),
            // Ключа нет — человек состав не менял: умолчание (без ДТП). Пустой набор — выбрал всё.
            // Неизвестное имя (категория из будущей версии) пропускается, как и у блоков
            upkeepExcludedCategories = preferences[statsUpkeepExcludedKey(carId)]
                ?.mapNotNull { name -> CostCategory.entries.firstOrNull { it.name == name } }
                ?.toSet()
                ?: StatisticsSettings.DEFAULT_UPKEEP_EXCLUDED,
            // Ключа нет — по умолчанию учёт полного бака включён
            fullTankTracking = preferences[statsFullTankKey(carId)] ?: true
        )
    }

    /** Учитывать ли отметки «до полного бака» в расходе топлива этой машины */
    suspend fun setFullTankTracking(carId: Long, enabled: Boolean) {
        dataStore.edit { it[statsFullTankKey(carId)] = enabled }
    }

    suspend fun setStatisticsBlockVisible(carId: Long, block: StatisticsBlock, visible: Boolean) {
        dataStore.edit { preferences ->
            val hidden = preferences[statsHiddenKey(carId)] ?: emptySet()
            preferences[statsHiddenKey(carId)] = if (visible) hidden - block.name else hidden + block.name
        }
    }

    suspend fun setRepairsChartUnit(carId: Long, unit: RepairsChartUnit) {
        dataStore.edit { it[statsRepairsUnitKey(carId)] = unit.name }
    }

    suspend fun setRepairsAccumulation(carId: Long, accumulation: RepairsAccumulation) {
        dataStore.edit { it[statsRepairsAccumulationKey(carId)] = accumulation.name }
    }

    suspend fun setRepairsScope(carId: Long, scope: RepairsScope) {
        dataStore.edit { it[statsRepairsScopeKey(carId)] = scope.name }
    }

    /** Входит ли категория в «Содержание машины» на вкладке «Владение» */
    suspend fun setUpkeepCategoryIncluded(carId: Long, category: CostCategory, included: Boolean) {
        dataStore.edit { preferences ->
            val excluded = preferences[statsUpkeepExcludedKey(carId)]
                ?: StatisticsSettings.DEFAULT_UPKEEP_EXCLUDED.map { it.name }.toSet()
            preferences[statsUpkeepExcludedKey(carId)] =
                if (included) excluded - category.name else excluded + category.name
        }
    }

    private fun statsFullTankKey(carId: Long) = booleanPreferencesKey("stats_full_tank_$carId")
    private fun statsHiddenKey(carId: Long) = stringSetPreferencesKey("stats_hidden_blocks_$carId")
    private fun statsRepairsUnitKey(carId: Long) = stringPreferencesKey("stats_repairs_unit_$carId")
    private fun statsRepairsAccumulationKey(carId: Long) = stringPreferencesKey("stats_repairs_accumulation_$carId")
    private fun statsRepairsScopeKey(carId: Long) = stringPreferencesKey("stats_repairs_scope_$carId")
    private fun statsUpkeepExcludedKey(carId: Long) = stringSetPreferencesKey("stats_upkeep_excluded_$carId")

    private inline fun <reified T : Enum<T>> enumOrDefault(stored: String?, default: T): T =
        enumValues<T>().firstOrNull { it.name == stored } ?: default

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
