package com.carlog.presentation.screens.accidents

import com.carlog.presentation.components.ActionErrorToast
import com.carlog.presentation.components.severityLabel
import com.carlog.domain.model.AccidentSeverity
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import com.carlog.R
import com.carlog.util.formatNumber
import com.carlog.presentation.components.AttachmentsRow
import com.carlog.presentation.components.ConsumableDeleteDialog
import com.carlog.domain.model.Accident
import com.carlog.util.FileHelper
import com.carlog.util.formatCurrency
import com.carlog.domain.model.netCost
import com.carlog.domain.model.payoutSurplus
import com.carlog.domain.model.receivedPayouts
import java.text.SimpleDateFormat
import java.util.*
import com.carlog.presentation.components.text

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccidentDetailScreen(
    accidentId: Long,
    onNavigateBack: () -> Unit,
    onNavigateToEdit: (Long) -> Unit,
    viewModel: AccidentDetailViewModel = hiltViewModel()
) {
    ActionErrorToast(viewModel.actionErrors)
    val state by viewModel.state.collectAsState()
    val showDeleteDialog by viewModel.showDeleteDialog.collectAsState()
    
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.accident_detail_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    if (state is AccidentDetailState.Success) {
                        IconButton(onClick = { onNavigateToEdit(accidentId) }) {
                            Icon(Icons.Default.Edit, stringResource(R.string.edit))
                        }
                        IconButton(onClick = viewModel::showDeleteDialog) {
                            Icon(Icons.Default.Delete, stringResource(R.string.delete))
                        }
                    }
                }
            )
        }
    ) { paddingValues ->
        when (val currentState = state) {
            is AccidentDetailState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            is AccidentDetailState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = currentState.message.text(),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
            is AccidentDetailState.Success -> {
                AccidentDetailContent(
                    accident = currentState.accident,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                )
            }
        }
    }
    
    val current = state
    if (showDeleteDialog && current is AccidentDetailState.Success) {
        ConsumableDeleteDialog(
            title = stringResource(R.string.delete_accident_detail_title),
            message = stringResource(R.string.delete_accident_detail_message),
            loadPlan = { viewModel.deletePlan(current.accident) },
            onDelete = { _, deleteParts -> viewModel.deleteAccident(deleteParts, onNavigateBack) },
            onDismiss = viewModel::dismissDeleteDialog
        )
    }
}

@Composable
private fun AccidentDetailContent(
    accident: Accident,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Карточка статуса
        StatusCard(accident)
        
        // Основная информация
        InfoSection(
            title = stringResource(R.string.basic_information),
            icon = Icons.Default.Info
        ) {
            InfoRow(stringResource(R.string.report_col_date), formatDate(accident.date))
            InfoRow(stringResource(R.string.report_col_mileage), stringResource(R.string.value_km, formatNumber(accident.mileage)))
            if (!accident.location.isNullOrBlank()) {
                InfoRow(stringResource(R.string.detail_location), accident.location)
            }
            InfoRow(stringResource(R.string.detail_damage), accident.damageDescription)
        }
        
        // Выплаты
        if (accident.osagoPayout != null || accident.kaskoPayout != null || accident.culpritPayout != null) {
            PayoutsInfoSection(accident)
        }
        
        // Ремонт и деньги из своего кармана
        if (accident.repairCost != null || accident.compensationPaid != null) {
            RepairInfoSection(accident)
        }
        
        // Фотографии
        if (!accident.photosPaths.isNullOrEmpty()) {
            PhotosInfoSection(accident.photosPaths)
        }
        
        // Документ
        if (accident.documentPath != null) {
            DocumentInfoSection(accident.documentPath)
        }
        
        // Заметки
        if (!accident.notes.isNullOrBlank()) {
            InfoSection(
                title = stringResource(R.string.notes),
                icon = Icons.Default.Edit
            ) {
                Text(text = accident.notes)
            }
        }
    }
}

@Composable
private fun StatusCard(accident: Accident) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = when (AccidentSeverity.normalize(accident.severity)) {
                "Незначительная" -> MaterialTheme.colorScheme.primaryContainer
                "Средняя" -> MaterialTheme.colorScheme.tertiaryContainer
                "Серьезная" -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f)
                "Тотальная" -> MaterialTheme.colorScheme.errorContainer
                else -> MaterialTheme.colorScheme.surfaceVariant
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.detail_severity),
                    style = MaterialTheme.typography.titleMedium
                )
                
                AssistChip(
                    onClick = {},
                    label = { Text(severityLabel(accident.severity)) },
                    leadingIcon = {
                        Icon(
                            when (AccidentSeverity.normalize(accident.severity)) {
                                "Незначительная" -> Icons.Default.Check
                                "Средняя" -> Icons.Default.Info
                                "Серьезная" -> Icons.Default.Warning
                                "Тотальная" -> Icons.Default.Close
                                else -> Icons.Default.Info
                            },
                            contentDescription = null
                        )
                    }
                )
            }
            
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    if (accident.isUserAtFault) Icons.Default.Warning else Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = if (accident.isUserAtFault) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (accident.isUserAtFault) stringResource(R.string.i_am_at_fault) else stringResource(R.string.i_am_victim),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun PayoutsInfoSection(accident: Accident) {
    InfoSection(
        title = stringResource(R.string.detail_payouts),
        icon = Icons.Default.AccountBalance
    ) {
        accident.osagoPayout?.let {
            InfoRow(stringResource(R.string.payout_osago), formatCurrency(it), valueColor = MaterialTheme.colorScheme.primary)
        }
        accident.kaskoPayout?.let {
            InfoRow(stringResource(R.string.payout_kasko), formatCurrency(it), valueColor = MaterialTheme.colorScheme.primary)
        }
        accident.culpritPayout?.let {
            InfoRow(stringResource(R.string.payout_culprit), formatCurrency(it), valueColor = MaterialTheme.colorScheme.primary)
        }

        if (accident.receivedPayouts > 0) {
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
            InfoRow(
                stringResource(R.string.payout_total),
                formatCurrency(accident.receivedPayouts),
                labelWeight = FontWeight.Bold,
                valueColor = MaterialTheme.colorScheme.primary,
                valueWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun RepairInfoSection(accident: Accident) {
    InfoSection(
        title = stringResource(R.string.repair_cost_title),
        icon = Icons.Default.Build
    ) {
        accident.repairCost?.let {
            InfoRow(
                stringResource(R.string.total_cost),
                formatCurrency(it),
                valueColor = MaterialTheme.colorScheme.error,
                valueWeight = FontWeight.Bold
            )
        }

        accident.compensationPaid?.let {
            InfoRow(
                stringResource(R.string.accident_compensation_label),
                formatCurrency(it),
                valueColor = MaterialTheme.colorScheme.error,
                valueWeight = FontWeight.Bold
            )
        }

        if (!accident.installedPartIds.isNullOrEmpty()) {
            Text(
                text = stringResource(R.string.installed_parts_count, accident.installedPartIds.size),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        // Итог «из кармана» — ровно та сумма, которой авария попадает в статистику.
        // Показываем, только когда выплаты действительно что-то изменили: иначе строка
        // дублировала бы стоимость ремонта
        if (accident.receivedPayouts > 0) {
            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            // Выплаты перекрыли расходы: ноль с подписью «ремонт минус выплаты» читался бы
            // как ошибка счёта — объясняем словами, куда делся излишек
            val surplus = accident.payoutSurplus

            InfoRow(
                stringResource(R.string.accident_net_cost),
                formatCurrency(accident.netCost),
                labelWeight = FontWeight.Bold,
                valueColor = if (surplus > 0) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.error
                },
                valueWeight = FontWeight.Bold
            )
            Text(
                text = if (surplus > 0) {
                    stringResource(R.string.accident_net_cost_covered, formatCurrency(surplus))
                } else {
                    stringResource(R.string.accident_net_cost_hint)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun PhotosInfoSection(photosPaths: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                Icons.Default.Face,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = stringResource(R.string.attachments_title) + " (${photosPaths.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        
        AttachmentsRow(attachments = photosPaths)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DocumentInfoSection(documentPath: String) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = {
            if (!FileHelper.openPdf(context, documentPath)) {
                Toast.makeText(
                    context,
                    R.string.attachment_open_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Default.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
            Column {
                Text(
                    text = stringResource(R.string.accident_document_attached),
                    style = MaterialTheme.typography.bodyLarge
                )
                Text(
                    text = stringResource(R.string.tap_to_open),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun InfoSection(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
        
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                content()
            }
        }
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    labelWeight: FontWeight = FontWeight.Normal,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    valueWeight: FontWeight = FontWeight.Normal
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = labelWeight
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = valueColor,
            fontWeight = valueWeight
        )
    }
}

private fun formatDate(timestamp: Long): String {
    val sdf = SimpleDateFormat("dd MMMM yyyy", Locale.getDefault())
    return sdf.format(Date(timestamp))
}
