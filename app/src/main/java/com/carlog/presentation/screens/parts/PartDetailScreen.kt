package com.carlog.presentation.screens.parts

import com.carlog.presentation.components.installationTypeLabel
import com.carlog.util.PickerDates
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BuildCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import androidx.compose.ui.text.style.TextOverflow
import com.carlog.presentation.screens.breakdowns.InfoRow
import com.carlog.R
import com.carlog.presentation.components.ConfirmDeleteDialog
import com.carlog.presentation.components.EntryDialogProperties
import com.carlog.presentation.components.rememberTapSource
import com.carlog.util.formatNumber
import com.carlog.util.formatCurrency
import com.carlog.presentation.components.ActionErrorToast
import com.carlog.presentation.components.quantityPriceText
import com.carlog.presentation.components.AttachmentsRow
import com.carlog.domain.model.Part
import java.text.SimpleDateFormat
import java.util.*
import com.carlog.presentation.components.text

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PartDetailScreen(
    carId: Long,
    partId: Long,
    onNavigateBack: () -> Unit,
    onNavigateToEdit: (Long, Long) -> Unit,
    onNavigateToAddPart: (Long) -> Unit,
    viewModel: PartDetailViewModel = hiltViewModel()
) {
    ActionErrorToast(viewModel.actionErrors)
    val uiState by viewModel.uiState.collectAsState()
    val showDeleteDialog by viewModel.showDeleteDialog.collectAsState()
    val showMarkBrokenDialog by viewModel.showMarkBrokenDialog.collectAsState()
    val showReplacePartDialog by viewModel.showReplacePartDialog.collectAsState()
    val currentCarMileage by viewModel.currentCarMileage.collectAsState()

    // Дата и пробег поломки: заполняются в диалоге отметки и применяются после
    // подтверждения во втором диалоге (предлагать ли добавить новую запчасть)
    // Saveable: между двумя диалогами экран могут повернуть, и отметка ушла бы
    // с сегодняшней датой, текущим пробегом и всеми штуками сразу
    var breakdownDateMillis by rememberSaveable { mutableStateOf(System.currentTimeMillis()) }
    var breakdownMileage by rememberSaveable { mutableStateOf("") }
    // Сколько штук позиции сломалось; null — все (как до 1.4.1)
    var brokenCount by rememberSaveable { mutableStateOf<Int?>(null) }
    LaunchedEffect(currentCarMileage) {
        if (breakdownMileage.isBlank() && currentCarMileage > 0) {
            breakdownMileage = currentCarMileage.toString()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    when (val state = uiState) {
                        is PartDetailUiState.Success -> Text(state.part.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        else -> Text(stringResource(R.string.part_screen_title))
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    if (uiState is PartDetailUiState.Success) {
                        IconButton(onClick = { onNavigateToEdit(carId, partId) }) {
                            Icon(Icons.Default.Edit, stringResource(R.string.edit))
                        }
                        IconButton(onClick = { viewModel.showDeleteConfirmation() }) {
                            Icon(Icons.Default.Delete, stringResource(R.string.delete))
                        }
                    }
                }
            )
        }
    ) { paddingValues ->
        when (val state = uiState) {
            is PartDetailUiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            is PartDetailUiState.Success -> {
                PartDetailContent(
                    part = state.part,
                    currentCarMileage = currentCarMileage,
                    onMarkAsBroken = {
                        // Каждый раз заново: оставались пробег, с которым открыли карточку,
                        // и ввод, от которого в прошлый раз отказались
                        breakdownDateMillis = System.currentTimeMillis()
                        breakdownMileage = currentCarMileage.takeIf { it > 0 }?.toString().orEmpty()
                        brokenCount = null
                        viewModel.showMarkBrokenDialog()
                    },
                    onToggleVisibility = { viewModel.toggleVisibility(state.part) },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                )
            }
            is PartDetailUiState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = state.message.text(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
    
    if (showDeleteDialog && uiState is PartDetailUiState.Success) {
        val part = (uiState as PartDetailUiState.Success).part
        ConfirmDeleteDialog(
            title = stringResource(R.string.delete_part_title),
            text = stringResource(R.string.delete_part_message, part.name),
            onConfirm = { viewModel.deletePart(part) { onNavigateBack() } },
            onDismiss = { viewModel.dismissDeleteDialog() }
        )
    }
    
    // Диалог подтверждения поломки: дату и пробег спрашиваем так же, как в списке запчастей
    if (showMarkBrokenDialog && uiState is PartDetailUiState.Success) {
        val part = (uiState as PartDetailUiState.Success).part
        val dateFormat = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
        var showDatePicker by remember { mutableStateOf(false) }
        // Сломаться раньше, чем поставлена, запчасть не может: ресурс вышел бы отрицательным
        val belowInstall = breakdownMileage.toIntOrNull()?.let { it < part.installMileage } == true

        AlertDialog(
            onDismissRequest = { viewModel.dismissMarkBrokenDialog() },
            properties = EntryDialogProperties,
            title = { Text(stringResource(R.string.mark_broken_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(stringResource(R.string.mark_broken_message, part.name))

                    OutlinedTextField(
                        value = dateFormat.format(Date(breakdownDateMillis)),
                        onValueChange = {},
                        label = { Text(stringResource(R.string.breakdown_date_label)) },
                        readOnly = true,
                        interactionSource = rememberTapSource { showDatePicker = true },
                        trailingIcon = {
                            IconButton(onClick = { showDatePicker = true }) {
                                Icon(
                                    Icons.Filled.DateRange,
                                    contentDescription = stringResource(R.string.select_date)
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = breakdownMileage,
                        onValueChange = { input ->
                            breakdownMileage = input.filter { it.isDigit() }
                        },
                        label = { Text(stringResource(R.string.breakdown_mileage_label)) },
                        isError = belowInstall,
                        supportingText = if (belowInstall) {
                            { Text(stringResource(R.string.breakdown_mileage_below_install, part.installMileage)) }
                        } else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )

                    BrokenQuantityField(
                        quantity = part.quantity,
                        brokenCount = brokenCount ?: part.quantity,
                        onBrokenCountChange = { brokenCount = it }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.dismissMarkBrokenDialog()
                        viewModel.showReplacePartDialog()
                    },
                    enabled = breakdownMileage.toIntOrNull()?.let { it > 0 } == true && !belowInstall
                ) {
                    Text(stringResource(R.string.yes))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissMarkBrokenDialog() }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )

        if (showDatePicker) {
            val datePickerState = rememberDatePickerState(initialSelectedDateMillis = PickerDates.toPicker(breakdownDateMillis))
            DatePickerDialog(
                onDismissRequest = { showDatePicker = false },
                confirmButton = {
                    TextButton(onClick = {
                        datePickerState.selectedDateMillis?.let { breakdownDateMillis = PickerDates.fromPicker(it, breakdownDateMillis) }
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

    // Диалог предложения добавить новую запчасть
    if (showReplacePartDialog && uiState is PartDetailUiState.Success) {
        val part = (uiState as PartDetailUiState.Success).part
        // Ответ один: второе касание, успевшее до закрытия окна, делило бы позицию ещё раз
        fun markBroken(onMarked: () -> Unit = {}) {
            if (!viewModel.showReplacePartDialog.value) return
            viewModel.dismissReplacePartDialog()
            viewModel.markPartAsBroken(
                part, breakdownDateMillis, breakdownMileage.toIntOrNull() ?: currentCarMileage,
                brokenCount ?: part.quantity, onMarked
            )
        }
        AlertDialog(
            // Поломку уже подтвердили в прошлом окне, здесь вопрос только о новой запчасти:
            // «Назад» или нажатие мимо окна отметку терять не должны
            onDismissRequest = { markBroken() },
            title = { Text(stringResource(R.string.add_new_part_title)) },
            text = { Text(stringResource(R.string.add_new_part_message, part.name)) },
            confirmButton = {
                TextButton(
                    onClick = { markBroken { onNavigateToAddPart(carId) } }
                ) {
                    Text(stringResource(R.string.yes_add))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { markBroken() }
                ) {
                    Text(stringResource(R.string.no_dont_add))
                }
            }
        )
    }
}

@Composable
private fun PartDetailContent(
    part: Part,
    currentCarMileage: Int,
    onMarkAsBroken: () -> Unit,
    onToggleVisibility: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Кнопка отметки сломанной (только для активных)
        if (!part.isBroken) {
            Button(
                onClick = onMarkAsBroken,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error
                )
            ) {
                Icon(
                    imageVector = Icons.Default.BuildCircle,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.mark_part_broken))
            }
        }
        
        // Видимость в модуле «Запчасти». Раньше переключалась только в окне позиции
        // внутри обслуживания, и скрытую запись негде было найти обратно
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleVisibility() }
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.part_show_in_list),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    if (!part.showInPartsList) {
                        Text(
                            text = stringResource(R.string.part_hidden_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = part.showInPartsList,
                    onCheckedChange = { onToggleVisibility() }
                )
            }
        }

        // Status Card
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.elevatedCardColors(
                containerColor = if (part.isBroken) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                }
            )
        ) {
            Column(
                modifier = Modifier.padding(16.dp)
            ) {
                Text(
                    text = if (part.isBroken) stringResource(R.string.part_broken) else stringResource(R.string.part_active),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (part.isBroken) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }
                )
            }
        }
        
        // Basic Information
        ElevatedCard(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.basic_information),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                
                InfoRow(label = stringResource(R.string.name_label), value = part.name)
                part.manufacturer?.let { InfoRow(label = stringResource(R.string.manufacturer), value = it) }
                part.partNumber?.let { InfoRow(label = stringResource(R.string.article_number), value = it) }
            }
        }
        
        // Installation Information
        ElevatedCard(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.installation_info_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                
                InfoRow(label = stringResource(R.string.installed_on), value = formatDate(part.installDate))
                InfoRow(label = stringResource(R.string.install_mileage_detail), value = stringResource(R.string.value_km, formatNumber(part.installMileage)))
                InfoRow(label = stringResource(R.string.installation_type), value = installationTypeLabel(part.installationType))
                
                // Выделение если запчасть установлена из-за ДТП
                if (part.installationType == "ДТП") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Text(
                                text = stringResource(R.string.part_installed_after_accident),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                
                // Пройденный ресурс: у сломанной он зафиксирован в записи, у активной
                // считается на лету от текущего пробега машины — как в списке запчастей.
                // Раньше карточка показывала только сохранённое значение, поэтому у активной
                // запчасти строки не было никогда, хотя в списке она есть
                val mileageDriven = part.mileageDriven
                    ?: (currentCarMileage - part.installMileage).takeIf { !part.isBroken && it > 0 }
                if (mileageDriven != null) {
                    InfoRow(label = stringResource(R.string.part_mileage_driven_label), value = stringResource(R.string.value_km, formatNumber(mileageDriven)))
                }
            }
        }
        
        // Breakdown Information (if broken)
        if (part.isBroken && part.breakdownDate != null && part.breakdownMileage != null) {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.breakdown_info_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    
                    InfoRow(
                        label = stringResource(R.string.breakdown_date_detail),
                        value = formatDate(part.breakdownDate),
                        labelColor = MaterialTheme.colorScheme.onErrorContainer,
                        valueColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                    InfoRow(
                        label = stringResource(R.string.breakdown_mileage_detail),
                        value = stringResource(R.string.value_km, formatNumber(part.breakdownMileage)),
                        labelColor = MaterialTheme.colorScheme.onErrorContainer,
                        valueColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
        
        // Cost Information
        ElevatedCard(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.cost_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                
                InfoRow(label = stringResource(R.string.part_price_label), value = quantityPriceText(part.price, part.quantity))
                part.servicePrice?.let {
                    InfoRow(label = stringResource(R.string.service_cost_detail), value = formatCurrency(it))
                }
                
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                
                val totalCost = part.price + (part.servicePrice ?: 0.0)
                InfoRow(
                    label = stringResource(R.string.total_cost),
                    value = formatCurrency(totalCost),
                    labelStyle = MaterialTheme.typography.titleSmall,
                    valueStyle = MaterialTheme.typography.titleMedium
                )
            }
        }
        
        // Service Information
        if (!part.serviceName.isNullOrBlank() || !part.serviceAddress.isNullOrBlank()) {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.service_info_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    
                    part.serviceName?.let {
                        InfoRow(
                            label = stringResource(R.string.name_label),
                            value = it,
                            labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            valueColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    part.serviceAddress?.let {
                        InfoRow(
                            label = stringResource(R.string.address_label),
                            value = it,
                            labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            valueColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }
            }
        }
        
        // Photos
        if (!part.photosPaths.isNullOrEmpty()) {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.photos_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    AttachmentsRow(attachments = part.photosPaths)
                }
            }
        }
        
        // Notes
        if (!part.notes.isNullOrBlank()) {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.notes),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = part.notes,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}

private fun formatDate(timestamp: Long): String {
    val sdf = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
    return sdf.format(Date(timestamp))
}
