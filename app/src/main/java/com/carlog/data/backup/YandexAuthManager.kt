package com.carlog.data.backup

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Управляет OAuth2-авторизацией через Яндекс.
 *
 * Чтобы интеграция заработала, нужно один раз:
 * 1. Зайти на https://oauth.yandex.ru
 * 2. Создать приложение, указать платформу "Android"
 * 3. В "Redirect URI" добавить: carlog://oauth/yandex
 * 4. Выдать права: "Яндекс Диск: чтение и запись"
 * 5. Скопировать ClientID и вставить в CLIENT_ID ниже
 */
@Singleton
class YandexAuthManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        // ClientID OAuth-приложения, зарегистрированного на oauth.yandex.ru (аккаунт владельца)
        const val CLIENT_ID = "af843fb71d374176ad39447461ff8c2f"

        private const val PREFS_NAME = "backup_prefs"
        private const val KEY_TOKEN = "yandex_token"
        private const val KEY_AUTH_STATE = "yandex_auth_state"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _isConnectedFlow = MutableStateFlow(getToken() != null)
    val isConnectedFlow: StateFlow<Boolean> = _isConnectedFlow.asStateFlow()

    fun isConnected(): Boolean = getToken() != null

    fun getToken(): String? = prefs.getString(KEY_TOKEN, null)

    fun saveToken(token: String) {
        prefs.edit()
            .putString(KEY_TOKEN, token)
            .putLong(BackupPrefs.KEY_CONNECTED_AT, System.currentTimeMillis())
            .apply()
        _isConnectedFlow.value = true
    }

    /**
     * Вместе с токеном забываем и дату последней копии: подключить могут другой аккаунт, а копия
     * осталась в прежнем. Копии без метки телефона тоже больше не считаем своими — на чужом Диске
     * они могут принадлежать другому телефону, а лишняя старая копия не мешает.
     */
    fun clearToken() {
        prefs.edit()
            .remove(KEY_TOKEN)
            .remove(BackupPrefs.KEY_LAST_BACKUP)
            .putString(BackupPrefs.KEY_OWNS_UNTAGGED, "")
            .apply()
        _isConnectedFlow.value = false
    }

    /**
     * URL для открытия в браузере — начало OAuth flow.
     *
     * Каждый вызов заводит новый одноразовый `state`. Он лежит в настройках, а не в памяти:
     * пока человек входит в браузере, система может выгрузить приложение.
     */
    fun getAuthUrl(): String {
        val state = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        prefs.edit().putString(KEY_AUTH_STATE, state).apply()
        return "https://oauth.yandex.ru/authorize?response_type=token&client_id=$CLIENT_ID" +
            "&redirect_uri=carlog://oauth/yandex&state=$state"
    }

    /**
     * Завершает вход по ссылке из браузера. Токен принимается, только если вход начинали мы:
     * ссылку `carlog://oauth` может открыть кто угодно, и чужой токен отправил бы копии
     * на чужой Диск. `state` гасится — та же ссылка второй раз (поворот экрана) не сработает.
     *
     * @return принят ли токен
     */
    fun completeAuth(uri: Uri): Boolean {
        val expected = prefs.getString(KEY_AUTH_STATE, null) ?: return false
        if (fragmentParam(uri, "state") != expected) return false
        val token = parseTokenFromUri(uri) ?: return false
        prefs.edit().remove(KEY_AUTH_STATE).apply()
        saveToken(token)
        return true
    }

    /**
     * Извлекает access_token из URI после редиректа.
     * Яндекс редиректит на: carlog://oauth/yandex#access_token=TOKEN&...
     */
    fun parseTokenFromUri(uri: Uri): String? = fragmentParam(uri, "access_token")

    private fun fragmentParam(uri: Uri, name: String): String? {
        val fragment = uri.fragment ?: return null
        return fragment.split("&")
            .mapNotNull { param ->
                val parts = param.split("=")
                if (parts.size == 2) parts[0] to parts[1] else null
            }
            .firstOrNull { it.first == name }
            ?.second
    }
}
