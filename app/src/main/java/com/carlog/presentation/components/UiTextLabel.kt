package com.carlog.presentation.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.carlog.util.UiText
import com.carlog.util.text

/** Текст на языке интерфейса */
@Composable
fun UiText.text(): String = LocalContext.current.text(this)
