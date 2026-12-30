package com.carlog.presentation.screens.wheels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.carlog.R
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.WheelSeason
import com.carlog.presentation.components.ActionErrorToast
import com.carlog.presentation.components.dateText
import com.carlog.util.formatNumber

/** Вход в «Колёса» над плитками расходников; у перенесённых шин — с требованием выбрать сезон */
@Composable
fun WheelsTile(viewModel: WheelsViewModel, onOpen: () -> Unit, onEditSet: (Long) -> Unit) {
    val state by viewModel.state.collectAsState()
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        state.seasonMissing?.let { set -> SeasonRequiredCard { onEditSet(set.id) } }
        OutlinedButton(onClick = onOpen, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.wheels_tile)) }
    }
}

@Composable
fun SeasonRequiredCard(onChoose: () -> Unit) {
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.wheel_season_card_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.wheel_season_card_text))
            Button(onClick = onChoose) { Text(stringResource(R.string.wheel_season_choose)) }
        }
    }
}

/** На экране старого расходника «Шины»: уже перенесён или можно добавить комплектом */
@Composable
fun OldTiresCard(old: Consumable, viewModel: WheelsViewModel, onOpenWheels: () -> Unit, onEditSet: (Long) -> Unit) {
    ActionErrorToast(viewModel.actionErrors)
    val state by viewModel.state.collectAsState()
    if (state.isLoading) return
    val canAdd = state.oldTiresToAdd.any { it.id == old.id }
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(if (canAdd) R.string.old_tires_moved_section else R.string.old_tires_already))
            if (canAdd) AddOldTiresButton(old, viewModel, onEditSet)
            else OutlinedButton(onClick = onOpenWheels) { Text(stringResource(R.string.wheels_title)) }
        }
    }
}

/** В «Колёсах»: что ещё лежит в истории расходников */
@Composable
internal fun OldTiresList(tires: List<Consumable>, viewModel: WheelsViewModel, onEditSet: (Long) -> Unit) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.old_tires_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.old_tires_hint), style = MaterialTheme.typography.bodySmall)
            tires.forEach { old ->
                Text(
                    listOfNotNull(
                        old.manufacturer,
                        stringResource(R.string.old_tires_from, dateText(old.installationDate), formatNumber(old.installationMileage)),
                        old.replacementMileage?.let { stringResource(R.string.old_tires_to, formatNumber(it)) }
                    ).joinToString(" · ")
                )
                AddOldTiresButton(old, viewModel, onEditSet)
            }
            TextButton(onClick = viewModel::hideOldTires) { Text(stringResource(R.string.old_tires_hide)) }
        }
    }
}

@Composable
private fun AddOldTiresButton(old: Consumable, viewModel: WheelsViewModel, onAdded: (Long) -> Unit) {
    var choosing by rememberSaveable(old.id) { mutableStateOf(false) }
    Button(onClick = { choosing = true }) { Text(stringResource(R.string.old_tires_add)) }
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text(stringResource(R.string.wheel_season_choose)) },
        text = {
            Column {
                WheelSeason.CHOICES.forEach { season ->
                    TextButton(
                        onClick = { choosing = false; viewModel.addOldTires(old, season, onAdded) }, modifier = Modifier.fillMaxWidth()
                    ) { Text(season.label()) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.cancel)) } }
    )
}
