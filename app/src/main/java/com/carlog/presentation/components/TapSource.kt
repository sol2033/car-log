package com.carlog.presentation.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

/**
 * Нажатие на поле, которое нельзя печатать (дата). `Modifier.clickable` на текстовом поле не
 * срабатывает — нажатие съедает само поле, и календарь открывался только маленькой иконкой (BUG-265).
 */
@Composable
fun rememberTapSource(onTap: () -> Unit): MutableInteractionSource {
    val source = remember { MutableInteractionSource() }
    val latest by rememberUpdatedState(onTap)
    LaunchedEffect(source) {
        source.interactions.collect { if (it is PressInteraction.Release) latest() }
    }
    return source
}
