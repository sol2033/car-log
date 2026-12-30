package com.carlog.presentation.screens.refuelings

import com.carlog.util.formatCurrency
import com.carlog.util.formatVolume
import com.carlog.presentation.components.ActionErrorToast
import com.carlog.presentation.components.ListWithFabPadding
import com.carlog.presentation.components.storedLabel
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.carlog.R
import com.carlog.presentation.components.ConfirmDeleteDialog
import com.carlog.domain.model.ConsumptionSegment
import com.carlog.domain.model.FuelConsumptionCalculator
import com.carlog.domain.model.Refueling
import com.carlog.presentation.components.FuelConsumptionBlock
import java.text.SimpleDateFormat
import java.util.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RefuelingsScreen(
    carId: Long,
    onNavigateBack: () -> Unit,
    onNavigateToAddRefueling: (Long, Long?) -> Unit,
    viewModel: RefuelingsViewModel = hiltViewModel()
) {
    ActionErrorToast(viewModel.actionErrors)
    LaunchedEffect(carId) {
        viewModel.setCarId(carId)
    }
    
    val car by viewModel.car.collectAsState()
    val loadedRefuelings by viewModel.refuelings.collectAsState()
    val refuelings = loadedRefuelings.orEmpty()
    val totalCost by viewModel.totalCost.collectAsState()
    val totalLiters by viewModel.totalLiters.collectAsState()
    val consumption by viewModel.consumption.collectAsState()
    val consumptionSince by viewModel.consumptionSince.collectAsState()
    val segments by viewModel.segments.collectAsState()
    
    val isElectric = car?.fuelType == "Электро"
    val title = if (isElectric) stringResource(R.string.charging_title) else stringResource(R.string.refuelings)
    
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { onNavigateToAddRefueling(carId, null) },
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringResource(R.string.add)
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Список заправок
            if (loadedRefuelings == null) {
                // Ещё грузится: «Нет записей» здесь было бы неправдой
            } else if (refuelings.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Default.Description,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.outline
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = if (isElectric) stringResource(R.string.chargings_empty) else stringResource(R.string.refuelings_empty),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.outline
                        )
                        Text(
                            text = stringResource(R.string.tap_plus_to_add),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = ListWithFabPadding,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Сводка — первым элементом списка: с расходом по нескольким топливам
                    // она высокая, и над списком отняла бы у него почти весь экран
                    item(key = "summary") {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.nav_statistics),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                        
                                Spacer(modifier = Modifier.height(8.dp))
                        
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    StatItem(
                                        label = if (isElectric) stringResource(R.string.chargings_count) else stringResource(R.string.refuelings_count),
                                        value = "${refuelings.size}"
                                    )
                            
                                    // Литры бензина и кубометры метана не складываются
                                    val units = consumption.map { it.unit }.distinct()
                                    if (units.size == 1) {
                                        StatItem(
                                            label = stringResource(R.string.total_units, storedLabel(units.single())),
                                            value = String.format("%.1f", totalLiters ?: 0.0)
                                        )
                                    }
                                }
                        
                                Spacer(modifier = Modifier.height(8.dp))
                        
                                StatItem(
                                    label = stringResource(R.string.total_cost),
                                    value = formatCurrency(totalCost ?: 0.0)
                                )

                                // Расход и пробег на баке по каждой группе топлива: у машины с ГБО
                                // газ и бензин считаются отдельно, 92-й и 95-й — вместе
                                CompositionLocalProvider(
                                    LocalContentColor provides MaterialTheme.colorScheme.onPrimaryContainer
                                ) {
                                    consumption.forEach { group ->
                                        Spacer(modifier = Modifier.height(12.dp))
                                        if (consumption.size > 1) {
                                            Text(
                                                text = storedLabel(group.group),
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        FuelConsumptionBlock(
                                            summary = group,
                                            resetPending = car?.fuelResetPending == true,
                                            consumptionSince = consumptionSince,
                                            onRequestReset = viewModel::requestConsumptionReset,
                                            onCancelPending = viewModel::cancelConsumptionReset,
                                            onClearReset = viewModel::clearConsumptionReset,
                                            onStartFrom = viewModel::startConsumptionFrom
                                        )
                                    }
                                }
                            }
                        }
                    }

                    items(refuelings, key = { it.id }) { refueling ->
                        RefuelingCard(
                            refueling = refueling,
                            isElectric = isElectric,
                            segment = segments[refueling.id],
                            onClick = { onNavigateToAddRefueling(carId, refueling.id) },
                            onDelete = { viewModel.deleteRefueling(refueling) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatItem(
    label: String,
    value: String
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RefuelingCard(
    refueling: Refueling,
    isElectric: Boolean,
    // Расход отрезка, который эта заправка «до полного» закрывает; null — не закрывает
    segment: ConsumptionSegment?,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    var showDeleteDialog by remember { mutableStateOf(false) }
    
    // Определяем цвет иконки на основе типа топлива
    val iconColor = when {
        refueling.fuelType.contains("Электр", ignoreCase = true) -> Color(0xFF2196F3) // Синий для электро
        refueling.fuelType.contains("Метан", ignoreCase = true) || 
        refueling.fuelType.contains("Пропан", ignoreCase = true) ||
        refueling.fuelType.contains("CNG", ignoreCase = true) -> Color(0xFF2196F3) // Синий для газа
        refueling.fuelType.contains("АИ", ignoreCase = true) ||
        refueling.fuelType == "Бензин" -> Color(0xFF4CAF50) // Зелёный для бензина
        refueling.fuelType.contains("Дизель", ignoreCase = true) -> Color(0xFFFF9800) // Оранжевый для дизеля
        else -> Color(0xFF2196F3) // По умолчанию синий
    }
    
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Иконка
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(iconColor),
                contentAlignment = Alignment.Center
            ) {
                // Выбираем иконку в зависимости от типа топлива
                val icon = when {
                    refueling.fuelType.contains("Метан", ignoreCase = true) || 
                    refueling.fuelType.contains("Пропан", ignoreCase = true) ||
                    refueling.fuelType.contains("CNG", ignoreCase = true) -> Icons.Default.Cloud // Облако для газа
                    else -> Icons.Default.LocalGasStation // Колонка для остальных
                }
                
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White
                )
            }
            
            Spacer(modifier = Modifier.width(16.dp))
            
            // Информация
            Column(
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(refueling.date)),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    
                    if (refueling.totalCost != null) {
                        Text(
                            text = formatCurrency(refueling.totalCost),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                
                // Присадка и AdBlue — отдельной строкой: сумма сверху — только за топливо
                val extras = listOfNotNull(
                    if (refueling.additiveName != null || refueling.additiveCost != null) {
                        listOfNotNull(
                            refueling.additiveName ?: stringResource(R.string.additive_default_name),
                            refueling.additiveCost?.let { formatCurrency(it) }
                        ).joinToString(" ")
                    } else null,
                    if (refueling.adBlueLiters != null || refueling.adBlueCost != null) {
                        listOfNotNull(
                            "AdBlue",
                            refueling.adBlueLiters?.let { stringResource(R.string.value_liters, formatVolume(it)) },
                            refueling.adBlueCost?.let { formatCurrency(it) }
                        ).joinToString(" ")
                    } else null
                )
                if (extras.isNotEmpty()) {
                    Text(
                        text = "+ " + extras.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                
                Spacer(modifier = Modifier.height(4.dp))
                
                // С переносом: на узком экране отметка «До полного» сжималась до пары букв в строке
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "${formatVolume(refueling.liters)} ${storedLabel(FuelConsumptionCalculator.volumeUnit(refueling.fuelType))}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    
                    Text(
                        text = storedLabel(refueling.fuelType),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )

                    if (refueling.isFullTank) {
                        Text(
                            text = stringResource(R.string.refueling_full_badge),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }

                if (segment != null) {
                    val unit = storedLabel(FuelConsumptionCalculator.volumeUnit(refueling.fuelType))
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = (if (segment.isApproximate) "≈ " else "") + stringResource(
                            R.string.refueling_segment_consumption,
                            java.text.DecimalFormat("#,##0.0").format(segment.per100Km),
                            unit,
                            java.text.DecimalFormat("#,##0").format(segment.distanceKm)
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (segment.isOutlier) {
                        Text(
                            text = stringResource(R.string.refueling_segment_outlier),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                
                if (refueling.stationName != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = refueling.stationName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            }
            
            // Кнопка удаления
            IconButton(onClick = { showDeleteDialog = true }) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = stringResource(R.string.delete),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
    
    if (showDeleteDialog) {
        ConfirmDeleteDialog(
            title = stringResource(R.string.delete_refueling_title),
            text = stringResource(R.string.delete_expense_message),
            onConfirm = onDelete,
            onDismiss = { showDeleteDialog = false }
        )
    }
}
