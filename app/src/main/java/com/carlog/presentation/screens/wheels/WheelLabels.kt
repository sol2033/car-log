package com.carlog.presentation.screens.wheels

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.carlog.R
import com.carlog.domain.model.DiscType
import com.carlog.domain.model.WheelItem
import com.carlog.domain.model.WheelKind
import com.carlog.domain.model.WheelPosition
import com.carlog.domain.model.WheelRules
import com.carlog.domain.model.WheelSeason
import com.carlog.domain.model.WheelSet

@Composable
fun WheelSeason.label(): String = stringResource(
    when (this) {
        WheelSeason.SUMMER -> R.string.wheel_season_summer
        WheelSeason.WINTER -> R.string.wheel_season_winter
        WheelSeason.ALL_SEASON -> R.string.wheel_season_all
        WheelSeason.SPARE -> R.string.wheel_spare
        WheelSeason.UNKNOWN -> R.string.wheel_season_unknown
    }
)

@Composable
fun WheelKind.label(): String = stringResource(if (this == WheelKind.TIRE) R.string.wheel_tires else R.string.wheel_discs)

@Composable
fun WheelPosition.label(): String = stringResource(
    when (this) {
        WheelPosition.FRONT_LEFT -> R.string.wheel_front_left
        WheelPosition.FRONT_RIGHT -> R.string.wheel_front_right
        WheelPosition.REAR_LEFT -> R.string.wheel_rear_left
        WheelPosition.REAR_RIGHT -> R.string.wheel_rear_right
    }
)

@Composable
fun DiscType.label(): String = stringResource(
    when (this) {
        DiscType.ALLOY -> R.string.disc_alloy
        DiscType.STEEL -> R.string.disc_steel
        DiscType.FORGED -> R.string.disc_forged
        DiscType.SPLIT -> R.string.disc_split
        DiscType.OTHER -> R.string.disc_other
    }
)

@Composable
fun WheelSet.title(): String = name?.let { "${season.label()} · $it" } ?: season.label()

/** «Michelin Pilot Sport 4», а без названия — «Шины» */
@Composable
fun WheelItem.title(): String = WheelRules.title(this) ?: kind.label()

/** Размер и индексы шины или параметры диска: «225x75 R16 · 102T · XL» */
@Composable
fun WheelItem.details(): String {
    val parts = if (kind == WheelKind.TIRE) listOf(
        size, (loadIndex.orEmpty() + speedIndex.orEmpty()).ifBlank { null }, marking?.name
    ) else listOf(
        discType?.label(),
        listOfNotNull(width?.let { "${it}J" }, diameter?.let { "R$it" }).joinToString("x").ifBlank { null },
        offset?.let { "ET$it" }, boltPattern?.let { "PCD $it" }, centerBore?.let { "DIA $it" }
    )
    return parts.filterNotNull().joinToString(" · ")
}
