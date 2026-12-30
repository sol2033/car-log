package com.carlog.data.backup

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Вход в Яндекс принимает токен, только если начинали его мы сами (BUG-007) */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class YandexAuthStateTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val auth = YandexAuthManager(context)

    private fun redirect(token: String, state: String?) =
        Uri.parse("carlog://oauth/yandex#access_token=$token&expires_in=1" + (state?.let { "&state=$it" } ?: ""))

    private fun stateOf(url: String) = Uri.parse(url).getQueryParameter("state")!!

    @Test
    fun `чужая ссылка не подменяет токен`() {
        assertFalse("вход не начинали", auth.completeAuth(redirect("чужой", "x")))
        auth.getAuthUrl()
        assertFalse(auth.completeAuth(redirect("чужой", "x")))
        assertFalse(auth.completeAuth(redirect("чужой", null)))
        assertNull(auth.getToken())
    }

    @Test
    fun `свой вход принимается один раз, даже если приложение выгрузили`() {
        val link = redirect("мой", stateOf(auth.getAuthUrl()))
        assertTrue(YandexAuthManager(context).completeAuth(link))
        assertEquals("мой", auth.getToken())

        // Диск отключили, экран повернули — старая ссылка токен не возвращает
        auth.clearToken()
        assertFalse(auth.completeAuth(link))
        assertNull(auth.getToken())
    }

    @Test
    fun `каждый вход получает свой state`() {
        assertNotEquals(stateOf(auth.getAuthUrl()), stateOf(auth.getAuthUrl()))
    }

    /** BUG-059: под новым аккаунтом оставалась дата копии прежнего */
    @Test
    fun `отключение забывает дату копии и права на копии без метки`() {
        val prefs = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)
        auth.saveToken("t")
        assertTrue(prefs.getLong(BackupPrefs.KEY_CONNECTED_AT, 0) > 0)
        prefs.edit().putLong(BackupPrefs.KEY_LAST_BACKUP, 5).putString(BackupPrefs.KEY_OWNS_UNTAGGED, "tag").commit()

        auth.clearToken()

        assertFalse(prefs.contains(BackupPrefs.KEY_LAST_BACKUP))
        assertEquals("", prefs.getString(BackupPrefs.KEY_OWNS_UNTAGGED, null))
    }
}
