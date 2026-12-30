package com.carlog.presentation.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.time.LocalDate

/** Экран снова на виду — в том числе после ночи в фоне */
@Composable
fun OnResume(action: () -> Unit) {
    val current by rememberUpdatedState(action)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) current()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/**
 * Сегодняшний день для сроков на экране. Приложение оставили открытым на ночь — утром «осталось
 * N дней» считалось от вчера: ни одни данные не менялись, и экран не перерисовывался.
 */
@Composable
fun rememberToday(now: () -> LocalDate = LocalDate::now): LocalDate {
    var today by remember { mutableStateOf(now()) }
    OnResume { today = now() }
    return today
}
