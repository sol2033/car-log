package com.carlog.presentation.util

import androidx.compose.runtime.compositionLocalOf
import com.carlog.data.preferences.Currency
import com.carlog.domain.model.OilVolumeUnit

/**
 * CompositionLocal для доступа к выбранной валюте в Composable-функциях
 */
val LocalCurrency = compositionLocalOf<Currency> { Currency.RUB }

/**
 * Единица объёмов масла из настроек (л или мл) — раздаётся с корня, как валюта, чтобы
 * плитка, экран масла и статистика не протаскивали её через свои ViewModel
 */
val LocalOilVolumeUnit = compositionLocalOf { OilVolumeUnit.LITERS }
