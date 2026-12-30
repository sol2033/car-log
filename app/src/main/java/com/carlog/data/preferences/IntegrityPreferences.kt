package com.carlog.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private const val FILE_NAME = "integrity_preferences"

private val Context.integrityDataStore: DataStore<Preferences> by preferencesDataStore(
    name = FILE_NAME
)

/**
 * Находки проверки данных, которые пользователь пометил как «оставить как есть».
 * Без этого списка законно устроенная запись (например, действительно отдельная запчасть)
 * всплывала бы находкой при каждом входе на экран.
 */
@Singleton
class IntegrityPreferences @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val dataStore = context.integrityDataStore

    companion object {
        private val IGNORED_FINDINGS = stringSetPreferencesKey("ignored_findings")

        /**
         * База подменена: отметки держатся на id записей, а под тем же id теперь может быть другая
         * запись — её настоящая находка сразу оказалась бы скрытой. Удаляем файл, а не правим
         * хранилище: следом процесс перезапустится, и прочитать прежнее из памяти будет некому.
         */
        fun forgetAll(context: Context) {
            context.preferencesDataStoreFile(FILE_NAME).delete()
        }
    }

    val ignoredFindings: Flow<Set<String>> = dataStore.data.map { preferences ->
        preferences[IGNORED_FINDINGS] ?: emptySet()
    }

    suspend fun ignore(findingId: String) {
        dataStore.edit { preferences ->
            preferences[IGNORED_FINDINGS] = (preferences[IGNORED_FINDINGS] ?: emptySet()) + findingId
        }
    }

    /** Возврат скрытых находок в список — на случай ошибочного нажатия */
    suspend fun clearIgnored() {
        dataStore.edit { preferences ->
            preferences.remove(IGNORED_FINDINGS)
        }
    }
}
