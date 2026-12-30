package com.carlog.presentation.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.unit.dp

/**
 * Отступы списка под плавающей кнопкой «+» (56 dp и поля вокруг неё). Без нижнего запаса
 * кнопка накрывала корзинку последней записи, и докрутить до неё было нельзя.
 */
val ListWithFabPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 88.dp)
