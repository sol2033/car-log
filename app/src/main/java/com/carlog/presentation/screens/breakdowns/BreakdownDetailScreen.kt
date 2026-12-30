package com.carlog.presentation.screens.breakdowns

import com.carlog.presentation.components.ActionErrorToast
import com.carlog.presentation.components.storedLabel
import com.carlog.presentation.components.consumablesRemovedNote
import com.carlog.presentation.components.ConsumableDeleteDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import androidx.compose.ui.text.style.TextOverflow
import com.carlog.R
import com.carlog.util.formatNumber
import com.carlog.util.formatCurrency
import com.carlog.domain.model.EventCostSplit
import com.carlog.presentation.components.AttachmentsRow
import com.carlog.domain.model.Breakdown
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.Part
import com.carlog.presentation.components.quantityPriceText
import com.carlog.domain.model.totalCost
import java.text.SimpleDateFormat
import java.util.*
import com.carlog.presentation.components.text

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BreakdownDetailScreen(
    carId: Long,
    breakdownId: Long,
    onNavigateBack: () -> Unit,
    onNavigateToEdit: (Long, Long) -> Unit,
    viewModel: BreakdownDetailViewModel = hiltViewModel()
) {
    ActionErrorToast(viewModel.actionErrors)
    val uiState by viewModel.uiState.collectAsState()
    val showDeleteDialog by viewModel.showDeleteDialog.collectAsState()
    
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    when (val state = uiState) {
                        is BreakdownDetailUiState.Success -> Text(state.breakdown.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        else -> Text(stringResource(R.string.breakdown_screen_title))
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    if (uiState is BreakdownDetailUiState.Success) {
                        IconButton(onClick = { onNavigateToEdit(carId, breakdownId) }) {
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
            is BreakdownDetailUiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            is BreakdownDetailUiState.Success -> {
                BreakdownDetailContent(
                    breakdown = state.breakdown,
                    consumables = state.consumables,
                    parts = remember(state.parts, state.breakdown.installedPartIds) {
                        val ids = state.breakdown.installedPartIds.orEmpty().toSet()
                        state.parts.filter { it.id in ids }
                    },
                    costSplit = state.costSplit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                )
            }
            is BreakdownDetailUiState.Error -> {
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
    
    if (showDeleteDialog && uiState is BreakdownDetailUiState.Success) {
        val breakdown = (uiState as BreakdownDetailUiState.Success).breakdown
        ConsumableDeleteDialog(
            title = stringResource(R.string.delete_breakdown_dialog_title),
            message = stringResource(R.string.delete_breakdown_dialog_message, breakdown.title),
            removedNote = consumablesRemovedNote(),
            loadPlan = { viewModel.deletePlan(breakdown) },
            onDelete = { restore, parts ->
                viewModel.deleteBreakdown(breakdown, restore, parts) { onNavigateBack() }
            },
            onDismiss = { viewModel.dismissDeleteDialog() }
        )
    }
}

@Composable
private fun BreakdownDetailContent(
    breakdown: Breakdown,
    consumables: List<Consumable>,
    parts: List<Part>,
    costSplit: EventCostSplit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Warranty Status Card (if applicable)
        if (breakdown.isWarrantyRepair) {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp)
                ) {
                    Text(
                        text = stringResource(R.string.warranty_repair_label),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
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
                
                InfoRow(label = stringResource(R.string.name_label), value = breakdown.title)
                
                if (!breakdown.description.isNullOrBlank()) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text(
                        text = stringResource(R.string.report_col_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                    Text(
                        text = breakdown.description,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
        
        // Breakdown Details
        ElevatedCard(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.breakdown_details),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                
                InfoRow(label = stringResource(R.string.event_detail_date), value = formatDate(breakdown.breakdownDate))
                InfoRow(label = stringResource(R.string.event_detail_mileage), value = stringResource(R.string.value_km, formatNumber(breakdown.breakdownMileage)))
            }
        }
        
        // Parts Information (if parts were used)
        if (!breakdown.installedPartIds.isNullOrEmpty()) {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.replaced_parts),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    
                    // Раньше здесь было только «Количество: N» — что именно поставили и почём,
                    // приходилось искать в модуле «Запчасти». Теперь позиции видны с количеством
                    if (parts.isEmpty()) {
                        Text(
                            text = stringResource(R.string.quantity_value, breakdown.installedPartIds.size),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    parts.forEach { part ->
                        InfoRow(
                            label = part.name,
                            value = quantityPriceText(part.price, part.quantity)
                        )
                    }
                }
            }
        }
        
        // Расходники ТО: то, что было добавлено в форме обслуживания
        if (consumables.isNotEmpty()) {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.breakdown_consumables_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    consumables.forEach { consumable ->
                        InfoRow(
                            label = consumable.customName ?: storedLabel(consumable.category),
                            value = quantityPriceText(consumable.cost ?: 0.0, consumable.quantity)
                        )
                    }
                }
            }
        }

        // Работы: расписаны отдельными позициями с ценами
        val workItems = breakdown.workItems
        if (!workItems.isNullOrEmpty()) {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.breakdown_works_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )

                    workItems.forEach { work ->
                        InfoRow(
                            label = work.name,
                            value = formatCurrency(work.cost)
                        )
                        if (!work.notes.isNullOrBlank()) {
                            Text(
                                text = work.notes,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    InfoRow(
                        label = stringResource(R.string.work_items_total),
                        value = formatCurrency(workItems.totalCost()),
                        labelStyle = MaterialTheme.typography.titleSmall,
                        valueStyle = MaterialTheme.typography.titleSmall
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
                
                // Разбивка по категориям: одно событие может быть сразу ТО, ремонтом
                // и тюнингом, и видно должно быть, сколько ушло на что.
                // Нулевые строки не показываем — они только зашумляют карточку
                if (costSplit.scheduledService != 0.0) {
                    InfoRow(
                        label = stringResource(R.string.event_cost_consumables),
                        value = formatCurrency(costSplit.scheduledService)
                    )
                }
                if (costSplit.repair != 0.0) {
                    InfoRow(
                        label = stringResource(R.string.event_cost_repair_parts),
                        value = formatCurrency(costSplit.repair)
                    )
                }
                if (costSplit.modification != 0.0) {
                    InfoRow(
                        label = stringResource(R.string.event_cost_modification_parts),
                        value = formatCurrency(costSplit.modification)
                    )
                }
                InfoRow(
                    label = stringResource(R.string.event_cost_works),
                    value = if (breakdown.isWarrantyRepair) stringResource(R.string.warranty_repair_value)
                    else formatCurrency(breakdown.serviceCost ?: 0.0)
                )
                
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                
                InfoRow(
                    label = stringResource(R.string.total_cost),
                    value = formatCurrency(breakdown.totalCost),
                    labelStyle = MaterialTheme.typography.titleSmall,
                    valueStyle = MaterialTheme.typography.titleMedium
                )
            }
        }
        
        // Service Information
        if (!breakdown.serviceName.isNullOrBlank() || !breakdown.serviceAddress.isNullOrBlank()) {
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
                    
                    breakdown.serviceName?.let {
                        InfoRow(
                            label = stringResource(R.string.name_label),
                            value = it,
                            labelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            valueColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    breakdown.serviceAddress?.let {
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
        if (!breakdown.photosPaths.isNullOrEmpty()) {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.attachments_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    AttachmentsRow(attachments = breakdown.photosPaths)
                }
            }
        }
        
        // Notes
        if (!breakdown.notes.isNullOrBlank()) {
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
                        text = breakdown.notes,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}

@Composable
internal fun InfoRow(
    label: String,
    value: String,
    labelColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    labelStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium,
    valueStyle: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        // Длинной бывает и подпись (название запчасти), и значение (название события).
        // Без ограничений первая занимала всю строку, и цене не оставалось места
        val valueMaxWidth = maxWidth * 0.6f
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = label,
                style = labelStyle,
                color = labelColor,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = value,
                style = valueStyle,
                color = valueColor,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End,
                modifier = Modifier.widthIn(max = valueMaxWidth)
            )
        }
    }
}

private fun formatDate(timestamp: Long): String {
    val sdf = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
    return sdf.format(Date(timestamp))
}
