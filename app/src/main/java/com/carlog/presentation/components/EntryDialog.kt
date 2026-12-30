package com.carlog.presentation.components

import androidx.compose.ui.window.DialogProperties

/**
 * Свойства окон, в которых что-то набирают. Тап мимо такого окна закрывал его и молча
 * выбрасывал введённое — теперь закрывают только «Отмена» и «Назад».
 */
val EntryDialogProperties = DialogProperties(dismissOnClickOutside = false)
