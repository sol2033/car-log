package com.carlog.presentation.screens.breakdowns

import com.carlog.presentation.components.ListWithFabPadding
import com.carlog.presentation.components.maintenanceTypeLabel
import com.carlog.presentation.components.consumablesRemovedNote
import com.carlog.data.repository.ConsumableDeletePlan
import com.carlog.presentation.components.ConsumableDeleteDialog
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import com.carlog.presentation.components.eventTypeBrush
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.text.style.TextOverflow
import com.carlog.R
import com.carlog.util.formatNumber
import com.carlog.util.formatCurrency
import com.carlog.presentation.components.ActionErrorToast
import com.carlog.domain.model.Breakdown
import com.carlog.domain.model.MaintenanceType
import java.text.SimpleDateFormat
import java.util.*
import com.carlog.presentation.components.text

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BreakdownsScreen(
    carId: Long,
    onNavigateBack: () -> Unit,
    onNavigateToAddBreakdown: (Long) -> Unit,
    onNavigateToBreakdownDetail: (Long, Long) -> Unit,
    viewModel: BreakdownsViewModel = hiltViewModel()
) {
    ActionErrorToast(viewModel.actionErrors)
    val uiState by viewModel.uiState.collectAsState()
    
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.breakdowns)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { onNavigateToAddBreakdown(carId) }) {
                Icon(Icons.Default.Add, stringResource(R.string.add_breakdown))
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            // Tabs for filtering
            ScrollableTabRow(
                selectedTabIndex = when (uiState.selectedMaintenanceType) {
                    null -> 0
                    MaintenanceType.REPAIR -> 1
                    MaintenanceType.SCHEDULED_SERVICE -> 2
                    MaintenanceType.MODIFICATION -> 3
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Tab(
                    selected = uiState.selectedMaintenanceType == null,
                    onClick = { viewModel.selectMaintenanceType(null) },
                    text = { Text(stringResource(R.string.tab_all)) }
                )
                Tab(
                    selected = uiState.selectedMaintenanceType == MaintenanceType.REPAIR,
                    onClick = { viewModel.selectMaintenanceType(MaintenanceType.REPAIR) },
                    text = { Text(stringResource(R.string.tab_repairs)) }
                )
                Tab(
                    selected = uiState.selectedMaintenanceType == MaintenanceType.SCHEDULED_SERVICE,
                    onClick = { viewModel.selectMaintenanceType(MaintenanceType.SCHEDULED_SERVICE) },
                    text = { Text(stringResource(R.string.tab_service)) }
                )
                Tab(
                    selected = uiState.selectedMaintenanceType == MaintenanceType.MODIFICATION,
                    onClick = { viewModel.selectMaintenanceType(MaintenanceType.MODIFICATION) },
                    text = { Text(stringResource(R.string.tab_modifications)) }
                )
            }
            
            // Content
            when {
                uiState.isLoading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
                uiState.error != null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = uiState.error?.text() ?: stringResource(R.string.error_loading),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                uiState.filteredBreakdowns.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Build,
                                contentDescription = null,
                                modifier = Modifier.size(64.dp),
                                tint = MaterialTheme.colorScheme.outline
                            )
                            Text(
                                text = if (uiState.selectedMaintenanceType == null) {
                                    stringResource(R.string.events_empty)
                                } else {
                                    stringResource(R.string.events_empty_type)
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (uiState.selectedMaintenanceType == null) {
                                Text(
                                    text = stringResource(R.string.events_empty_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize(),
                        contentPadding = ListWithFabPadding,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(
                            items = uiState.filteredBreakdowns,
                            key = { it.id }
                        ) { breakdown ->
                            BreakdownCard(
                                breakdown = breakdown,
                                types = uiState.typesOf(breakdown),
                                onBreakdownClick = { onNavigateToBreakdownDetail(carId, breakdown.id) },
                                onDelete = { restore, parts ->
                                    viewModel.deleteBreakdown(breakdown, restore, parts)
                                },
                                loadDeletePlan = { viewModel.deletePlan(breakdown) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BreakdownCard(
    breakdown: Breakdown,
    types: List<MaintenanceType>,
    onBreakdownClick: () -> Unit,
    onDelete: (restorePredecessors: Boolean, deleteParts: Boolean) -> Unit,
    loadDeletePlan: suspend () -> ConsumableDeletePlan
) {
    var showDeleteDialog by remember { mutableStateOf(false) }
    
    // Фон делится поровну между типами события: заезд «ТО + ремонт» наполовину окрашен
    // в цвет ТО и наполовину в цвет ремонта. Один тип — карточка выглядит как прежде
    val background = eventTypeBrush(types)

    ElevatedCard(
        onClick = onBreakdownClick,
        modifier = Modifier.fillMaxWidth(),
        // Фон рисуем кистью, а под ней — непрозрачный: сквозь прозрачную карточку видна её тень серой рамкой
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier
                .background(background)
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    // Все типы события, а не один: «ТО · Ремонт» — это один заезд в сервис
                    Text(
                        text = types.map { maintenanceTypeLabel(it) }.joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = breakdown.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (breakdown.isWarrantyRepair) {
                        Text(
                            text = stringResource(R.string.warranty_repair_label),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (breakdown.description.isNotBlank()) {
                        Text(
                            text = breakdown.description,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(12.dp))
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.date_colon),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = formatDate(breakdown.breakdownDate),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(R.string.mileage),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(R.string.value_km, formatNumber(breakdown.breakdownMileage)),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            
            Spacer(modifier = Modifier.height(12.dp))
            
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.parts_label),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = formatCurrency(breakdown.partsCost),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.labor_colon),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            text = if (breakdown.isWarrantyRepair) stringResource(R.string.warranty_repair_value) else formatCurrency(breakdown.serviceCost ?: 0.0),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.total_label),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = formatCurrency(breakdown.totalCost),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
            
            // Информация о сервисе
            if (!breakdown.serviceName.isNullOrBlank() || !breakdown.serviceAddress.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.service),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontWeight = FontWeight.Bold
                        )
                        if (!breakdown.serviceName.isNullOrBlank()) {
                            Text(
                                text = breakdown.serviceName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        if (!breakdown.serviceAddress.isNullOrBlank()) {
                            Text(
                                text = breakdown.serviceAddress,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                }
            }
            
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                IconButton(onClick = { showDeleteDialog = true }) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
    
    if (showDeleteDialog) {
        ConsumableDeleteDialog(
            title = stringResource(R.string.delete_breakdown_dialog_title),
            message = stringResource(R.string.delete_breakdown_dialog_message, breakdown.title),
            removedNote = consumablesRemovedNote(),
            loadPlan = loadDeletePlan,
            onDelete = onDelete,
            onDismiss = { showDeleteDialog = false }
        )
    }
}

private fun formatDate(timestamp: Long): String {
    val sdf = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())
    return sdf.format(Date(timestamp))
}
