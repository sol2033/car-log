package com.carlog.presentation.screens.accidents

import com.carlog.presentation.components.rememberExitGuard
import com.carlog.presentation.components.severityLabel
import com.carlog.domain.model.AccidentSeverity
import com.carlog.util.PickerDates
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import com.carlog.R
import com.carlog.presentation.components.ErrorText
import com.carlog.presentation.components.rememberTapSource
import com.carlog.presentation.components.FormError
import java.text.SimpleDateFormat
import java.util.*
import com.carlog.util.UiText
import com.carlog.presentation.components.text

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddAccidentScreen(
    accidentId: Long? = null,
    onNavigateBack: () -> Unit,
    viewModel: AddAccidentViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    
    LaunchedEffect(state.isSaved) {
        if (state.isSaved) {
            onNavigateBack()
        }
    }
    
    val exit = rememberExitGuard(viewModel.edits, onNavigateBack)

    Scaffold(
        modifier = exit.modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(if (accidentId != null) stringResource(R.string.edit_accident) else stringResource(R.string.add_accident))
                },
                navigationIcon = {
                    IconButton(onClick = exit.leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.saveAccident() }
                    ) {
                        Icon(Icons.Default.Check, stringResource(R.string.save))
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Дата и пробег
            DateAndMileageSection(
                date = state.date,
                mileage = state.mileage,
                mileageError = state.mileageError,
                onDateChange = viewModel::updateDate,
                onMileageChange = viewModel::updateMileage
            )
            
            // Место ДТП
            OutlinedTextField(
                value = state.location,
                onValueChange = viewModel::updateLocation,
                label = { Text(stringResource(R.string.accident_location)) },
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = {
                    Icon(Icons.Default.Place, contentDescription = null)
                }
            )
            
            // Описание повреждений
            OutlinedTextField(
                value = state.damageDescription,
                onValueChange = viewModel::updateDamageDescription,
                label = { Text(stringResource(R.string.damage_description)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                isError = state.damageDescriptionError != null,
                supportingText = state.damageDescriptionError?.let { { ErrorText(it) } }
            )
            
            // Серьезность
            SeveritySection(
                severity = state.severity,
                onSeverityChange = viewModel::updateSeverity
            )
            
            HorizontalDivider()
            
            // Роль в ДТП (виновник/пострадавший)
            UserRoleSection(
                isUserAtFault = state.isUserAtFault,
                onToggle = viewModel::toggleUserAtFault
            )
            
            HorizontalDivider()
            
            // Выплаты
            PayoutsSection(
                isUserAtFault = state.isUserAtFault,
                hasOsagoPayout = state.hasOsagoPayout,
                osagoPayout = state.osagoPayout,
                hasKaskoPayout = state.hasKaskoPayout,
                kaskoPayout = state.kaskoPayout,
                hasCulpritPayout = state.hasCulpritPayout,
                culpritPayout = state.culpritPayout,
                osagoPayoutError = state.osagoPayoutError,
                kaskoPayoutError = state.kaskoPayoutError,
                culpritPayoutError = state.culpritPayoutError,
                onToggleOsago = viewModel::toggleOsagoPayout,
                onOsagoAmountChange = viewModel::updateOsagoPayout,
                onToggleKasko = viewModel::toggleKaskoPayout,
                onKaskoAmountChange = viewModel::updateKaskoPayout,
                onToggleCulprit = viewModel::toggleCulpritPayout,
                onCulpritAmountChange = viewModel::updateCulpritPayout
            )

            // Компенсация пострадавшему — только у виновника
            if (state.isUserAtFault) {
                HorizontalDivider()

                CompensationSection(
                    hasCompensationPaid = state.hasCompensationPaid,
                    compensationPaid = state.compensationPaid,
                    error = state.compensationPaidError,
                    onToggle = viewModel::toggleCompensationPaid,
                    onAmountChange = viewModel::updateCompensationPaid
                )
            }
            
            HorizontalDivider()
            
            // Ремонт
            RepairSection(
                usePartsForRepair = state.usePartsForRepair,
                addedParts = state.addedParts,
                serviceCost = state.serviceCost,
                totalRepairCost = state.totalRepairCost,
                serviceCostError = state.serviceCostError,
                totalRepairCostError = state.totalRepairCostError,
                onToggleRepairMethod = viewModel::toggleRepairMethod,
                onAddPart = viewModel::addPart,
                onUpdatePart = viewModel::updatePart,
                onRemovePart = viewModel::removePart,
                onPhotoDiscarded = viewModel::onPartPhotoDiscarded,
                onServiceCostChange = viewModel::updateServiceCost,
                onTotalRepairCostChange = viewModel::updateTotalRepairCost
            )
            
            HorizontalDivider()
            
            // Фотографии
            PhotosSection(
                photosPaths = state.photosPaths,
                onAddPhoto = viewModel::addPhoto,
                onRemovePhoto = viewModel::removePhoto
            )
            
            HorizontalDivider()
            
            // Документ PDF
            DocumentSection(
                documentPath = state.documentPath,
                onDocumentSelected = viewModel::updateDocumentPath
            )
            
            // Заметки
            OutlinedTextField(
                value = state.notes,
                onValueChange = viewModel::updateNotes,
                label = { Text(stringResource(R.string.notes)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3
            )
            
            // Подсказка у самой кнопки: поле с ошибкой обычно выше края экрана,
            // и нажатие выглядело как «ничего не происходит»
            if (state.hasFieldErrors) {
                Text(
                    text = stringResource(R.string.form_has_errors),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            // Кнопка сохранения
            Button(
                onClick = viewModel::saveAccident,
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.isSaving
            ) {
                if (state.isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Text(if (accidentId != null) stringResource(R.string.save_changes) else stringResource(R.string.add_accident))
                }
            }
            
            // Ошибка
            FormError(state.error)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateAndMileageSection(
    date: Long,
    mileage: String,
    mileageError: UiText?,
    onDateChange: (Long) -> Unit,
    onMileageChange: (String) -> Unit
) {
    var showDatePicker by remember { mutableStateOf(false) }
    
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Дата
        OutlinedTextField(
            value = formatDate(date),
            onValueChange = {},
            label = { Text(stringResource(R.string.accident_date)) },
            readOnly = true,
            interactionSource = rememberTapSource { showDatePicker = true },
            modifier = Modifier.weight(1f),
            trailingIcon = {
                IconButton(onClick = { showDatePicker = true }) {
                    Icon(Icons.Default.DateRange, stringResource(R.string.select_date))
                }
            }
        )
        
        // Пробег
        OutlinedTextField(
            value = mileage,
            onValueChange = onMileageChange,
            label = { Text(stringResource(R.string.mileage_km)) },
            modifier = Modifier.weight(1f),
            isError = mileageError != null,
            supportingText = mileageError?.let { { ErrorText(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true
        )
    }
    
    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = PickerDates.toPicker(date))
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { onDateChange(PickerDates.fromPicker(it, date)) }
                    showDatePicker = false
                }) {
                    Text(stringResource(R.string.ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeveritySection(
    severity: String,
    onSeverityChange: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.damage_severity),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        
        // С переносом: четыре чипа на узком экране в строку не помещались, и последний,
        // «Тотальная», оказывался за краем
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AccidentSeverity.ALL.forEach { sev ->
                FilterChip(
                    selected = AccidentSeverity.normalize(severity) == sev,
                    onClick = { onSeverityChange(sev) },
                    label = { Text(severityLabel(sev)) }
                )
            }
        }
    }
}

@Composable
private fun UserRoleSection(
    isUserAtFault: Boolean,
    onToggle: (Boolean) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.my_role_in_accident),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )
        
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(
                selected = !isUserAtFault,
                onClick = { onToggle(false) }
            )
            Text(
                stringResource(R.string.i_am_victim),
                modifier = Modifier.clickable { onToggle(false) }.padding(start = 8.dp, top = 12.dp, bottom = 12.dp)
            )
            
            Spacer(modifier = Modifier.width(16.dp))
            
            RadioButton(
                selected = isUserAtFault,
                onClick = { onToggle(true) }
            )
            Text(
                stringResource(R.string.i_am_at_fault),
                modifier = Modifier.clickable { onToggle(true) }.padding(start = 8.dp, top = 12.dp, bottom = 12.dp)
            )
        }
    }
}

private fun formatDate(timestamp: Long): String {
    val sdf = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
    return sdf.format(Date(timestamp))
}
