package com.carlog.presentation.components

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.carlog.R
import com.carlog.util.UiText
import com.carlog.util.launchToEnd
import com.carlog.util.text
import com.carlog.util.toUiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Действия прямо из списка — удалить, отметить, долить. У них нет формы, где показать ошибку,
 * и сбой базы уходил из корутины необработанным: приложение падало. Теперь список остаётся
 * на месте, а о неудаче говорит [ActionErrorToast]. Начатое действие уход с экрана не обрывает.
 */
class ActionErrors {
    private val _message = MutableStateFlow<UiText?>(null)
    val message: StateFlow<UiText?> = _message.asStateFlow()

    fun launch(
        scope: CoroutineScope,
        @StringRes fallback: Int = R.string.error_save_failed,
        action: suspend () -> Unit
    ): Job = scope.launchToEnd {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _message.value = e.toUiText(fallback)
        }
    }

    fun shown() {
        _message.value = null
    }
}

@Composable
fun ActionErrorToast(errors: ActionErrors) {
    val context = LocalContext.current
    LaunchedEffect(errors) {
        errors.message.collect { message ->
            if (message != null) {
                Toast.makeText(context, context.text(message), Toast.LENGTH_LONG).show()
                errors.shown()
            }
        }
    }
}
