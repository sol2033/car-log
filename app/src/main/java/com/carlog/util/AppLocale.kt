package com.carlog.util

import android.app.Application
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import java.util.Locale

/**
 * Контекст с языком, выбранным в приложении. Контекст приложения берёт язык системы,
 * и сообщение вне экрана пришло бы не на том языке, на котором человек видит приложение.
 */
fun Context.withAppLocale(): Context {
    val configuration = Configuration(resources.configuration)
    configuration.setLocale(appLocale())
    return createConfigurationContext(configuration)
}

private fun Context.appLocale(): Locale = Locale(
    getSharedPreferences("app_settings", Context.MODE_PRIVATE).getString("language", "ru") ?: "ru"
)

/**
 * Держит язык форматов (месяцы в датах, разбор «41,325») на языке приложения.
 *
 * При каждой смене конфигурации процесса Android возвращает `Locale.getDefault()` к языку
 * системы. Обычно следом пересоздаётся `MainActivity` и ставит свой, но не всегда: смена
 * могла прийти без неё (фоновая работа, окно подключения Ладоги).
 */
fun Application.keepAppLocale() {
    Locale.setDefault(appLocale())
    registerComponentCallbacks(object : ComponentCallbacks {
        override fun onConfigurationChanged(newConfig: Configuration) = Locale.setDefault(appLocale())
        @Deprecated("Требуется интерфейсом")
        override fun onLowMemory() = Unit
    })
}
