package com.carlog.presentation.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.carlog.util.UiText

/**
 * Почему форма не сохранилась. Сохраняют и галочкой сверху, а текст стоит внизу длинной формы:
 * форма сама прокручивается к нему, иначе нажатие выглядело как «ничего не происходит» (BUG-253).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FormError(error: UiText?) {
    if (error == null) return
    val requester = remember { BringIntoViewRequester() }
    // Есть ошибка у поля — показываем поле, а не общую строку под формой
    LaunchedEffect(error) {
        FirstErrorOnly.show {
            withFrameNanos { }
            requester.bringIntoView()
        }
    }
    Text(
        text = error.text(),
        modifier = Modifier.bringIntoViewRequester(requester),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall
    )
}

/**
 * Ошибка под полем. Появилась — форма прокручивается к полю: кнопка «Сохранить» стоит и внизу,
 * а незаполненное поле осталось далеко наверху, и нажатие выглядело как «ничего не происходит».
 * Ошибок несколько — показывается верхняя (BUG-263).
 */
@Composable
fun ErrorText(error: UiText?, hint: String? = null) = ErrorText(error?.text(), hint)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ErrorText(error: String?, hint: String? = null) {
    if (error == null) {
        hint?.let { Text(it) }
        return
    }
    val requester = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    // Вместе с самим полем: одна строка ошибки у верхнего края не говорит, чья она
    val fieldHeight = with(LocalDensity.current) { 96.dp.toPx() }
    LaunchedEffect(error) {
        FirstErrorOnly.show {
            withFrameNanos { }
            requester.bringIntoView(Rect(0f, -fieldHeight, size.width.toFloat(), size.height.toFloat()))
        }
    }
    Text(
        text = error,
        modifier = Modifier.bringIntoViewRequester(requester).onSizeChanged { size = it },
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall
    )
}

/** Поля сообщают об ошибках сверху вниз; пока едем к первому, остальные прокрутку не перебивают */
private object FirstErrorOnly {
    private var busy = false

    suspend fun show(scroll: suspend () -> Unit) {
        if (busy) return
        busy = true
        try {
            scroll()
        } finally {
            busy = false
        }
    }
}
