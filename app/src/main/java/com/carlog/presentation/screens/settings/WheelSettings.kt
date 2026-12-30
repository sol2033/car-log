package com.carlog.presentation.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.carlog.R
import com.carlog.presentation.components.DateField
import com.carlog.util.DateUtils
import java.time.LocalDate
import java.time.MonthDay
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Колёса: замеры протектора и напоминание о сезонной смене — оба выключены, пока не понадобятся */
@Composable
internal fun WheelSettings(viewModel: SettingsViewModel, remindersEnabled: Boolean) {
    val treads by viewModel.treadTrackingEnabled.collectAsState()
    val season by viewModel.tireSeasonReminderEnabled.collectAsState()
    val dates by viewModel.tireSeasonDates.collectAsState()

    ListItem(
        headlineContent = { Text(stringResource(R.string.settings_tread)) },
        supportingContent = { Text(stringResource(R.string.settings_tread_subtitle)) },
        trailingContent = { Switch(checked = treads, onCheckedChange = viewModel::setTreadTrackingEnabled) },
        modifier = Modifier.clickable { viewModel.setTreadTrackingEnabled(!treads) }
    )
    // Без общих напоминаний это не придёт — и переключателя нет
    if (!remindersEnabled) return
    ListItem(
        headlineContent = { Text(stringResource(R.string.settings_tire_season)) },
        supportingContent = {
            Column {
                Text(stringResource(R.string.settings_tire_season_subtitle))
                if (season) {
                    MonthDayField(stringResource(R.string.wheel_season_summer), dates.summer) {
                        viewModel.setTireSeasonDates(dates.copy(summer = it))
                    }
                    MonthDayField(stringResource(R.string.wheel_season_winter), dates.winter) {
                        viewModel.setTireSeasonDates(dates.copy(winter = it))
                    }
                }
            }
        },
        trailingContent = { Switch(checked = season, onCheckedChange = viewModel::setTireSeasonReminderEnabled) },
        modifier = Modifier.clickable { viewModel.setTireSeasonReminderEnabled(!season) }
    )
}

/** Год в календаре не важен: берутся только день и месяц */
@Composable
private fun MonthDayField(label: String, value: MonthDay, onChange: (MonthDay) -> Unit) {
    val millis = value.atYear(LocalDate.now().year).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    DateField(
        label, millis, { onChange(MonthDay.from(DateUtils.toLocalDate(it))) },
        text = value.format(DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault()))
    )
}
