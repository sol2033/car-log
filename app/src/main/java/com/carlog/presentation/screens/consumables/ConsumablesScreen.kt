package com.carlog.presentation.screens.consumables

import androidx.compose.ui.text.style.TextOverflow
import com.carlog.util.formatCurrency
import com.carlog.presentation.components.ActionErrorToast
import com.carlog.presentation.components.ListWithFabPadding
import com.carlog.presentation.components.storedLabel
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.carlog.R
import com.carlog.util.formatNumber
import com.carlog.presentation.components.OnResume
import com.carlog.domain.model.ConsumableCategories
import com.carlog.util.ConsumableStatus
import com.carlog.presentation.components.text

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsumablesScreen(
    carId: Long,
    onNavigateBack: () -> Unit,
    onNavigateToConsumableDetail: (Long) -> Unit,
    onNavigateToAddConsumable: (Long, String?) -> Unit,
    onNavigateToHistory: (Long) -> Unit,
    onNavigateToSettings: (Long) -> Unit,
    wheelsTile: @Composable () -> Unit = {},
    viewModel: ConsumablesViewModel = hiltViewModel()
) {
    ActionErrorToast(viewModel.actionErrors)
    OnResume { viewModel.refreshToday() }
    val uiState by viewModel.uiState.collectAsState()
    val showFirstLaunchDialog by viewModel.showFirstLaunchDialog.collectAsState()
    var selectedTab by remember { mutableStateOf(0) }
    var showTopUpDialog by rememberSaveable { mutableStateOf(false) }
    
    // Показать диалог настроек при первом запуске
    if (showFirstLaunchDialog) {
        FirstLaunchDialog(
            onComplete = { /* ViewModel автоматически обновит флаг */ }
        )
    }
    
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.consumables_section_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(onClick = { onNavigateToSettings(carId) }) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings))
                    }
                }
            )
        },
        floatingActionButton = {
            if (selectedTab == 0) {
                FloatingActionButton(onClick = { onNavigateToAddConsumable(carId, null) }) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.add_consumable))
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text(stringResource(R.string.active_tab)) }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { 
                        selectedTab = 1
                        onNavigateToHistory(carId)
                    },
                    text = { Text(stringResource(R.string.history_tab)) }
                )
            }
            
            // Колёса — отдельным разделом: у них комплекты и сезоны, а не «заменил — забыл». В списке
            // плитка прокручивается с ним: с просьбой о сезоне она занимала половину экрана
            val inGrid = (uiState as? ConsumablesUiState.Success)?.activeConsumables?.isNotEmpty() == true
            if (selectedTab == 0 && !inGrid) Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) { wheelsTile() }
            
            when (val state = uiState) {
                is ConsumablesUiState.Loading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }
                is ConsumablesUiState.Success -> {
                    if (state.activeConsumables.isEmpty()) {
                        EmptyConsumablesContent(
                            onAddClick = { onNavigateToAddConsumable(carId, null) }
                        )
                    } else {
                        ActiveConsumablesGrid(
                            carId = carId,
                            consumables = state.activeConsumables,
                            onConsumableClick = onNavigateToConsumableDetail,
                            onAddConsumable = onNavigateToAddConsumable,
                            onAddTopUp = { showTopUpDialog = true },
                            header = { if (selectedTab == 0) wheelsTile() }
                        )
                        if (showTopUpDialog) {
                            OilTopUpDialog(
                                existing = null,
                                defaultMileage = state.currentMileage,
                                onDismiss = { showTopUpDialog = false },
                                onSave = { date, mileage, volume, cost ->
                                    viewModel.addTopUp(date, mileage, volume, cost)
                                    showTopUpDialog = false
                                }
                            )
                        }
                    }
                }
                is ConsumablesUiState.Error -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = state.message.text(),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ActiveConsumablesGrid(
    carId: Long,
    consumables: List<ConsumableWithStatus>,
    onConsumableClick: (Long) -> Unit,
    onAddConsumable: (Long, String?) -> Unit,
    onAddTopUp: () -> Unit,
    header: @Composable () -> Unit = {}
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = ListWithFabPadding,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { header() }
        items(consumables, key = { it.category }) { consumableWithStatus ->
            ConsumableCard(
                consumableWithStatus = consumableWithStatus,
                onClick = {
                    if (consumableWithStatus.consumable != null) {
                        onConsumableClick(consumableWithStatus.consumable.id)
                    } else {
                        // Открыть форму добавления с предзаполненной категорией
                        onAddConsumable(carId, consumableWithStatus.category)
                    }
                },
                onAddTopUp = onAddTopUp
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsumableCard(
    consumableWithStatus: ConsumableWithStatus,
    onClick: () -> Unit,
    onAddTopUp: () -> Unit = {}
) {
    val consumable = consumableWithStatus.consumable
    val statusInfo = consumableWithStatus.statusInfo
    val isDarkTheme = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    
    // Если расходник не добавлен - синяя карточка
    val isMoved = consumableWithStatus.category in ConsumableCategories.MOVED
    val cardColor = if (isMoved) movedCategoryColor() else if (consumable == null) {
        if (isDarkTheme) Color(0xFF1E3A5F) else Color(0xFFBBDEFB) // Темно-синий / Светло-синий
    } else {
        when (statusInfo?.status) {
            ConsumableStatus.Status.NORMAL -> if (isDarkTheme) Color(0xFF2E5C3A) else Color(0xFFC8E6C9) // Темно-зеленый / Светло-зеленый
            ConsumableStatus.Status.WARNING -> if (isDarkTheme) Color(0xFF5C5230) else Color(0xFFFFF9C4) // Темно-желтый / Светло-желтый
            ConsumableStatus.Status.CRITICAL -> if (isDarkTheme) Color(0xFF5C2E2E) else Color(0xFFFFCDD2) // Темно-красный / Светло-красный
            else -> MaterialTheme.colorScheme.surface
        }
    }
    
    ElevatedCard(
        onClick = onClick,
        colors = CardDefaults.elevatedCardColors(containerColor = cardColor),
        modifier = Modifier
            .fillMaxWidth()
    ) {
        Column(
            // Не меньше, а не ровно: с крупным шрифтом строка остатка обрезалась
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 140.dp)
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Долив — прямо с плитки текущего масла: раньше кнопка жила только на экране масла,
            // и найти её было трудно. oil != null только у моторного масла при включённом
            // учёте расхода; у текущего (незаменённого) масла интервал не завершён
            val canTopUp = consumableWithStatus.oil?.isCompleted == false
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = storedLabel(consumableWithStatus.category),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.weight(1f)
                )
                if (canTopUp) {
                    TopUpChip(onClick = onAddTopUp)
                }
            }
            
            if (consumable == null) {
                // Для не добавленных расходников
                Text(
                    text = stringResource(R.string.consumable_not_added),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isDarkTheme) Color(0xFF90CAF9) else Color(0xFF1976D2), // Светло-синий для темной темы / Синий текст
                    fontWeight = FontWeight.Medium
                )
            } else {
                // Для добавленных расходников
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    consumable.manufacturer?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    
                    // У моторного масла с доливами вместо цены — сколько долито и расход:
                    // плитка фиксированной высоты, лишняя строка в неё не влезает
                    val oil = consumableWithStatus.oil
                    if (oil != null && oil.topUps.isNotEmpty()) {
                        Text(
                            text = stringResource(
                                R.string.oil_tile_summary,
                                oilVolumeText(oil.topUpLiters)
                            ) + (oil.per1000Km?.let { " · " + formatPer1000(it, oil.isApproximate) } ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            // В одну строку расход обрезался: «Долито 0,5 л ·»
                            maxLines = 2
                        )
                    } else consumable.cost?.let {
                        Text(
                            text = formatCurrency(it),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    
                    Text(
                        text = stringResource(R.string.value_km, formatNumber(consumable.installationMileage)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    
                    MovedCategoryText(consumableWithStatus.category)
                    
                    // Показываем сколько осталось или превышение
                    statusInfo?.takeIf { !isMoved }?.let { info ->
                        val mileageRemaining = info.remainingMileage
                        val daysRemaining = info.remainingDays
                        
                        // Проверяем, есть ли превышения
                        val mileageExceeded = mileageRemaining != null && mileageRemaining < 0
                        val daysExceeded = daysRemaining != null && daysRemaining < 0
                        
                        val message = when {
                            // Оба превышены
                            mileageExceeded && daysExceeded -> {
                                stringResource(
                                    R.string.interval_and_date_exceeded,
                                    stringResource(R.string.value_km, formatNumber(-mileageRemaining!!)),
                                    stringResource(R.string.value_days, -daysRemaining!!)
                                )
                            }
                            // Только пробег превышен
                            mileageExceeded -> {
                                stringResource(R.string.interval_exceeded_mileage, stringResource(R.string.value_km, formatNumber(-mileageRemaining!!)))
                            }
                            // Только дата превышена
                            daysExceeded -> {
                                stringResource(R.string.date_exceeded, stringResource(R.string.value_days, -daysRemaining!!))
                            }
                            // Срок подошёл: сколько осталось по пробегу, уже не важно
                            daysRemaining == 0 -> stringResource(R.string.consumable_due_today)
                            // Ничего не превышено - показываем остаток
                            else -> {
                                val parts = mutableListOf<String>()
                                mileageRemaining?.let { if (it >= 0) parts.add(stringResource(R.string.value_km, formatNumber(it))) }
                                daysRemaining?.let { if (it >= 0) parts.add(stringResource(R.string.value_days, it)) }
                                if (parts.isNotEmpty()) {
                                    stringResource(R.string.remaining_mileage_or_days, parts.joinToString(stringResource(R.string.or_separator)))
                                } else null
                            }
                        }
                        
                        message?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                color = when {
                                    mileageExceeded || daysExceeded -> MaterialTheme.colorScheme.error
                                    info.status == ConsumableStatus.Status.WARNING -> if (isDarkTheme) Color(0xFFFFB74D) else Color(0xFFF57C00)
                                    else -> if (isDarkTheme) Color(0xFF81C784) else Color(0xFF388E3C)
                                },
                                fontWeight = if (mileageExceeded || daysExceeded) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 2
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun EmptyConsumablesContent(onAddClick: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(R.string.no_active_consumables),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onAddClick) {
                Text(stringResource(R.string.add_consumable))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FirstLaunchDialog(
    onComplete: () -> Unit,
    viewModel: ConsumableSettingsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    
    LaunchedEffect(state.isSaved) {
        if (state.isSaved) {
            onComplete()
        }
    }
    
    AlertDialog(
        onDismissRequest = { /* Не позволяем закрыть */ },
        title = {
            Text(
                text = stringResource(R.string.consumable_settings_title),
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = stringResource(R.string.consumable_welcome_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                
                Text(
                    text = stringResource(R.string.additional_categories),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                
                // До загрузки машины список полный: лишние строки мелькали, а отметка в этот миг терялась
                if (!state.isLoading) AdditionalCategories(state, viewModel::toggleCategory)
            }
        },
        confirmButton = {
            Button(
                onClick = { viewModel.saveSettings() },
                enabled = !state.isSaving && !state.isLoading
            ) {
                if (state.isSaving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Text(stringResource(R.string.start))
                }
            }
        }
    )
}

/** Компактная кнопка «+ Долить»: плитка фиксированной высоты, полноразмерная кнопка в неё не влезет */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopUpChip(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(2.dp))
            Text(
                text = stringResource(R.string.oil_top_up_short),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1
            )
        }
    }
}
