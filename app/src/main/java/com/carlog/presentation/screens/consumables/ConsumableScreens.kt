package com.carlog.presentation.screens.consumables

import com.carlog.presentation.components.rememberExitGuard
import com.carlog.presentation.components.AdditiveFields
import com.carlog.domain.model.OilAdditive
import com.carlog.presentation.components.IntervalFields
import androidx.compose.foundation.clickable
import androidx.compose.runtime.saveable.rememberSaveable
import com.carlog.util.toMoneyInput
import com.carlog.util.formatVolume
import com.carlog.util.formatCurrency
import com.carlog.presentation.components.storedLabel
import com.carlog.util.moneyInputError
import com.carlog.presentation.components.ConsumableDeleteDialog
import com.carlog.util.PickerDates
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.text.style.TextAlign
import com.carlog.R
import com.carlog.presentation.components.EntryDialogProperties
import com.carlog.presentation.components.ErrorText
import com.carlog.util.moneyLabel
import com.carlog.util.formatNumber
import com.carlog.presentation.components.FormError
import com.carlog.presentation.components.OnResume
import com.carlog.presentation.components.quantityPriceText
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.ConsumableCategories
import com.carlog.domain.model.ConsumableFormRules
import com.carlog.domain.model.ReplacementProblem
import com.carlog.util.toMileageOrNull
import com.carlog.util.ConsumableStatus
import com.carlog.util.toDecimalOrNull
import java.text.SimpleDateFormat
import java.util.*
import com.carlog.presentation.components.MoneyVisualTransformation
import com.carlog.presentation.components.text
import com.carlog.util.text

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddConsumableScreen(
    consumableId: Long?,
    onNavigateBack: () -> Unit,
    viewModel: AddConsumableViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val availableCategories by viewModel.availableCategories.collectAsState()
    
    // Новое масло закрывает старое — тот же вопрос об уровне, что и при замене с экрана масла
    state.oilLevelQuestion?.let { question ->
        com.carlog.presentation.screens.consumables.OilLevelDropDialog(
            initialMl = question.oldOil.oilLevelDropMl,
            initialFraction = question.oldOil.oilLevelDropFraction,
            car = question.car,
            confirmLabel = stringResource(R.string.save),
            onDismiss = viewModel::dismissOilLevelQuestion,
            onConfirm = viewModel::answerOilLevel
        )
    }

    // Прошлый расходник снят позже новой установки — стоит ли новый сейчас, знает только человек
    state.removedLaterQuestion?.let { question ->
        RemovedLaterDialog(
            question = question,
            onDismiss = viewModel::dismissRemovedLaterQuestion,
            onAnswer = viewModel::answerRemovedLater
        )
    }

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
                title = { Text(if (consumableId != null) stringResource(R.string.to_consumable_edit_title) else stringResource(R.string.add_consumable)) },
                navigationIcon = {
                    IconButton(onClick = exit.leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.saveConsumable() },
                        enabled = !state.isSaving
                    ) {
                        Icon(Icons.Default.Check, stringResource(R.string.save))
                    }
                }
            )
        }
    ) { paddingValues ->
        if (state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = stringResource(R.string.basic_information),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                
                // Category Dropdown
                var categoryExpanded by remember { mutableStateOf(false) }
                
                ExposedDropdownMenuBox(
                    expanded = categoryExpanded,
                    onExpandedChange = { categoryExpanded = !categoryExpanded }
                ) {
                    OutlinedTextField(
                        value = storedLabel(state.category),
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(stringResource(R.string.category_label)) },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = categoryExpanded) },
                        isError = state.categoryError != null,
                        supportingText = state.categoryError?.let { { ErrorText(it) } },
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor()
                    )
                    
                    ExposedDropdownMenu(
                        expanded = categoryExpanded,
                        onDismissRequest = { categoryExpanded = false }
                    ) {
                        availableCategories.forEach { cat ->
                            DropdownMenuItem(
                                text = { Text(storedLabel(cat)) },
                                onClick = {
                                    viewModel.updateCategory(cat)
                                    categoryExpanded = false
                                }
                            )
                        }
                    }
                }
                
                OutlinedTextField(
                    value = state.manufacturer,
                    onValueChange = viewModel::updateManufacturer,
                    label = { Text(stringResource(R.string.manufacturer)) },
                    modifier = Modifier.fillMaxWidth()
                )
                
                OutlinedTextField(
                    value = state.articleNumber,
                    onValueChange = viewModel::updateArticleNumber,
                    label = { Text(stringResource(R.string.article_number)) },
                    modifier = Modifier.fillMaxWidth()
                )
                
                OutlinedTextField(
                    value = state.installationMileage,
                    onValueChange = viewModel::updateInstallationMileage,
                    enabled = !state.isPartOfEvent,
                    label = { Text(stringResource(R.string.installation_mileage)) },
                    isError = state.installationMileageError != null,
                    supportingText = state.installationMileageError?.let { { ErrorText(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                
                // Дата установки
                var showDatePicker by remember { mutableStateOf(false) }
                
                OutlinedCard(
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !state.isPartOfEvent,
                    onClick = { showDatePicker = true }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = stringResource(R.string.installed_on),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = SimpleDateFormat("dd MMMM yyyy", Locale.getDefault()).format(Date(state.installationDate)),
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.DateRange,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                
                if (showDatePicker) {
                    val datePickerState = rememberDatePickerState(
                        initialSelectedDateMillis = PickerDates.toPicker(state.installationDate)
                    )
                    DatePickerDialog(
                        onDismissRequest = { showDatePicker = false },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    datePickerState.selectedDateMillis?.let { millis ->
                                        viewModel.updateInstallationDate(PickerDates.fromPicker(millis, state.installationDate))
                                    }
                                    showDatePicker = false
                                }
                            ) {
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
                
                if (state.isPartOfEvent) {
                    Text(
                        text = stringResource(R.string.position_when_in_event_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Количество задаётся в окне ТО; здесь его нет, но стоимость — сумма за все
                // штуки, и без подсказки «2 000» у четырёх свечей читалось бы как цена одной
                val quantity = state.originalConsumable?.quantity
                    ?.takeIf { ConsumableFormRules.supportsQuantity(state.category) } ?: 1
                OutlinedTextField(
                    value = state.cost,
                    onValueChange = viewModel::updateCost,
                    label = { Text(moneyLabel(R.string.cost_rub)) },
                    isError = state.costError != null,
                    supportingText = when {
                        state.costError != null -> {
                            { ErrorText(state.costError) }
                        }
                        quantity > 1 -> {
                            { Text(stringResource(R.string.price_total_for_quantity, quantity)) }
                        }
                        else -> null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    visualTransformation = MoneyVisualTransformation,
                    modifier = Modifier.fillMaxWidth()
                )
                
                if (OilAdditive.supports(state.category)) {
                    AdditiveFields(state.additive, viewModel::updateAdditive)
                }
                
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.updateIsInstalledAtService(!state.isInstalledAtService) },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.service_installed))
                    Switch(
                        checked = state.isInstalledAtService,
                        onCheckedChange = viewModel::updateIsInstalledAtService
                    )
                }
                
                if (state.isInstalledAtService && state.isPartOfEvent) {
                    Text(
                        text = stringResource(R.string.consumable_service_in_event_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (state.isInstalledAtService) {
                    OutlinedTextField(
                        value = state.serviceCost,
                        onValueChange = viewModel::updateServiceCost,
                        label = { Text(moneyLabel(R.string.service_cost_consumable)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        visualTransformation = MoneyVisualTransformation,
                        isError = state.serviceCostError != null,
                        supportingText = state.serviceCostError?.let { { ErrorText(it) } },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                
                if (ConsumableCategories.FLUID_CATEGORIES.contains(state.category)) {
                    OutlinedTextField(
                        value = state.volume,
                        onValueChange = viewModel::updateVolume,
                        label = { Text(stringResource(R.string.volume_liters)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = state.volumeError != null,
                        supportingText = state.volumeError?.let { { ErrorText(it) } },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                
                HorizontalDivider()
                
                Text(
                    text = stringResource(R.string.replacement_intervals_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                
                IntervalFields(
                    category = state.category,
                    mileage = state.replacementIntervalMileage,
                    days = state.replacementIntervalDays,
                    onMileageChange = viewModel::updateReplacementIntervalMileage,
                    onDaysChange = viewModel::updateReplacementIntervalDays
                )
                
                OutlinedTextField(
                    value = state.notes,
                    onValueChange = viewModel::updateNotes,
                    label = { Text(stringResource(R.string.notes)) },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                
                Button(
                    onClick = viewModel::saveConsumable,
                    enabled = !state.isSaving,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text(stringResource(R.string.save))
                    }
                }
                
                FormError(state.error)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsumableDetailScreen(
    carId: Long,
    consumableId: Long,
    onNavigateBack: () -> Unit,
    onNavigateToEdit: (Long, Long) -> Unit,
    onNavigateToAddConsumable: (Long, String?) -> Unit,
    // Замена «на другой»: новый расходник открывается с датой и пробегом замены
    onNavigateToReplacement: (carId: Long, category: String, date: Long, mileage: Int) -> Unit =
        { id, category, _, _ -> onNavigateToAddConsumable(id, category) },
    // Старые «Шины»: куда они переехали
    oldTires: @Composable (Consumable) -> Unit = {},
    viewModel: ConsumableDetailViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val showDeleteDialog by viewModel.showDeleteDialog.collectAsState()
    val showReplaceDialog by viewModel.showReplaceDialog.collectAsState()
    OnResume { viewModel.refreshToday() }
    val showReplaceSameDialog by viewModel.showReplaceSameDialog.collectAsState()
    // Расход масла: окно долива (editingTopUp == null — новый), правка падения уровня,
    // объём щупа и вопрос об уровне при замене «на другой расходник»
    var showTopUpDialog by rememberSaveable { mutableStateOf(false) }
    var editingTopUp by rememberSaveable { mutableStateOf<com.carlog.domain.model.OilTopUp?>(null) }
    var showLevelDropEdit by rememberSaveable { mutableStateOf(false) }
    var showDipstickDialog by rememberSaveable { mutableStateOf(false) }
    var showLevelDropBeforeDifferent by rememberSaveable { mutableStateOf(false) }
    // «Заменить на другой»: сначала дата и пробег замены, потом (у масла) уровень
    var showReplaceDifferentDialog by rememberSaveable { mutableStateOf(false) }
    var differentReplacement by rememberSaveable { mutableStateOf<Pair<Long, Int>?>(null) }
    val actionError by viewModel.actionError.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(actionError) {
        actionError?.let {
            android.widget.Toast.makeText(
                context, context.text(it), android.widget.Toast.LENGTH_LONG
            ).show()
            viewModel.consumeActionError()
        }
    }
    
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.consumable_details)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (uiState is ConsumableDetailUiState.Success) {
                        IconButton(onClick = { onNavigateToEdit(carId, consumableId) }) {
                            Icon(Icons.Default.Edit, stringResource(R.string.edit))
                        }
                        IconButton(onClick = { viewModel.showDeleteDialog() }) {
                            Icon(Icons.Default.Delete, stringResource(R.string.delete))
                        }
                    }
                }
            )
        }
    ) { paddingValues ->
        when (val state = uiState) {
            is ConsumableDetailUiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            is ConsumableDetailUiState.Success -> {
                ConsumableDetailContent(
                    consumable = state.consumable,
                    statusInfo = state.statusInfo,
                    currentMileage = state.currentMileage,
                    onReplaceClick = { viewModel.showReplaceDialog() },
                    header = {
                        val shown = state.consumable
                        if (shown.category == ConsumableCategories.TIRES) oldTires(shown)
                        if (shown.category in ConsumableCategories.MOVED) {
                            MovedCategoryCard(shown.category, shown.isActive) {
                                viewModel.replaceWithDifferentConsumable(System.currentTimeMillis(), state.currentMileage) { _, _ -> onNavigateBack() }
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    oilContent = state.oil?.let { interval ->
                        {
                            OilConsumptionCard(
                                interval = interval,
                                unassignedTopUps = state.unassignedTopUps,
                                overallPer1000Km = state.oilOverallPer1000Km,
                                overallIsApproximate = state.oilOverallIsApproximate,
                                car = state.car,
                                onAddTopUp = { editingTopUp = null; showTopUpDialog = true },
                                onEditTopUp = { editingTopUp = it; showTopUpDialog = true },
                                onDeleteTopUp = viewModel::deleteTopUp,
                                onEditLevelDrop = { showLevelDropEdit = true },
                                onEditDipstickVolume = { showDipstickDialog = true }
                            )
                        }
                    }
                )
            }
            is ConsumableDetailUiState.Error -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    Text(text = state.message.text(), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
    
    // Delete Dialog
    if (showDeleteDialog && uiState is ConsumableDetailUiState.Success) {
        val deleted = (uiState as ConsumableDetailUiState.Success).consumable
        val inEvent = deleted.linkedMaintenanceId != null
        val tiresPrice = deleted.cost?.takeIf { it > 0 && deleted.category == ConsumableCategories.TIRES }
        ConsumableDeleteDialog(
            title = stringResource(R.string.delete_consumable_title),
            message = stringResource(R.string.delete_consumable_message) +
                (if (inEvent) "\n\n" + stringResource(R.string.delete_consumable_event_note) else "") +
                (tiresPrice?.let { "\n\n" + stringResource(R.string.old_tires_delete_note, formatCurrency(it)) } ?: ""),
            loadPlan = { viewModel.deletePlan() },
            onDelete = { restore, _ -> viewModel.deleteConsumable(restore) { onNavigateBack() } },
            onDismiss = { viewModel.dismissDeleteDialog() }
        )
    }
    
    // Replace Dialog - выбор варианта
    if (showReplaceDialog) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissReplaceDialog() },
            title = { Text(stringResource(R.string.replace_consumable_title)) },
            text = { Text(stringResource(R.string.replace_consumable_message)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.dismissReplaceDialog()
                    viewModel.showReplaceSameDialog()
                }) {
                    Text(stringResource(R.string.same_consumable))
                }
            },
            dismissButton = {
                Column {
                    TextButton(onClick = {
                        viewModel.dismissReplaceDialog()
                        showReplaceDifferentDialog = true
                    }) {
                        Text(stringResource(R.string.different_consumable))
                    }
                    TextButton(onClick = { viewModel.dismissReplaceDialog() }) {
                        Text(stringResource(R.string.cancel))
                    }
                }
            }
        )
    }

    // Replace same consumable dialog - ввод параметров
    if (showReplaceSameDialog && uiState is ConsumableDetailUiState.Success) {
        val currentState = uiState as ConsumableDetailUiState.Success
        var cost by rememberSaveable { mutableStateOf(currentState.consumable.cost?.toMoneyInput() ?: "") }
        var isService by rememberSaveable { mutableStateOf(currentState.consumable.isInstalledAtService) }
        var serviceCost by rememberSaveable { mutableStateOf(currentState.consumable.serviceCost?.toMoneyInput() ?: "") }
        var replacementDate by rememberSaveable { mutableStateOf(System.currentTimeMillis()) }
        // Пробег замены вводится: ТО часто вносят задним числом, и текущий пробег машины
        // тогда не тот, на котором меняли
        var replacementMileage by rememberSaveable { mutableStateOf(currentState.currentMileage.toString()) }
        var showProblem by remember { mutableStateOf(false) }
        val problem = ConsumableFormRules.replacementProblem(
            currentState.consumable.installationMileage,
            currentState.consumable.installationDate,
            replacementMileage,
            replacementDate
        )
        // Неверная сумма раньше молча терялась, а минус сохранялся как есть
        val costError = moneyInputError(cost)
        val serviceCostError = if (isService) moneyInputError(serviceCost) else null
        // Моторное масло: насколько упал уровень на старом — без доливов угар иначе не виден
        val levelDraft = if (currentState.oil != null) {
            rememberOilLevelDropDraft(
                currentState.consumable.oilLevelDropMl,
                currentState.consumable.oilLevelDropFraction,
                currentState.car
            )
        } else null
        
        AlertDialog(
            onDismissRequest = { viewModel.dismissReplaceSameDialog() },
            properties = EntryDialogProperties,
            title = { Text(stringResource(R.string.replace_same_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ReplacementWhenFields(
                        date = replacementDate,
                        onDateChange = { replacementDate = it },
                        mileage = replacementMileage,
                        onMileageChange = { replacementMileage = it },
                        problem = problem.takeIf { showProblem }
                    )
                    
                    OutlinedTextField(
                        value = cost,
                        onValueChange = { cost = it },
                        label = { Text(stringResource(R.string.consumable_cost_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        visualTransformation = MoneyVisualTransformation,
                        isError = showProblem && costError != null,
                        supportingText = costError?.takeIf { showProblem }?.let { { Text(it.text()) } },
                        modifier = Modifier.fillMaxWidth()
                    )
                    
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { isService = !isService },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.service_installed))
                        Switch(
                            checked = isService,
                            onCheckedChange = { isService = it }
                        )
                    }
                    
                    if (isService) {
                        OutlinedTextField(
                            value = serviceCost,
                            onValueChange = { serviceCost = it },
                            label = { Text(moneyLabel(R.string.service_cost_consumable)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            visualTransformation = MoneyVisualTransformation,
                            isError = showProblem && serviceCostError != null,
                            supportingText = serviceCostError?.takeIf { showProblem }?.let { { Text(it.text()) } },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    levelDraft?.let {
                        HorizontalDivider()
                        OilLevelDropSection(it, currentState.car)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (problem != null || costError != null || serviceCostError != null) {
                        showProblem = true
                        return@TextButton
                    }
                    val levelDrop = levelDraft?.let { draft ->
                        draft.toInput() ?: return@TextButton
                    }
                    levelDraft?.dipstickVolumeToSave()?.let { (volume, guess) ->
                        viewModel.setDipstickVolume(volume, guess)
                    }
                    viewModel.replaceSameConsumable(
                        newCost = cost.toDecimalOrNull(),
                        isInstalledAtService = isService,
                        serviceCost = if (isService) serviceCost.toDecimalOrNull() else null,
                        replacementDate = replacementDate,
                        replacementMileage = replacementMileage.toMileageOrNull() ?: currentState.currentMileage,
                        levelDrop = levelDrop,
                        onReplaced = { onNavigateBack() }
                    )
                    viewModel.dismissReplaceSameDialog()
                }) {
                    Text(stringResource(R.string.replace_button))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissReplaceSameDialog() }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )

    }

    // «Заменить на другой»: когда и на каком пробеге сняли старый
    if (showReplaceDifferentDialog && uiState is ConsumableDetailUiState.Success) {
        val currentState = uiState as ConsumableDetailUiState.Success
        var replacementDate by rememberSaveable { mutableStateOf(System.currentTimeMillis()) }
        var replacementMileage by rememberSaveable { mutableStateOf(currentState.currentMileage.toString()) }
        var showProblem by remember { mutableStateOf(false) }
        val problem = ConsumableFormRules.replacementProblem(
            currentState.consumable.installationMileage,
            currentState.consumable.installationDate,
            replacementMileage,
            replacementDate
        )
        AlertDialog(
            onDismissRequest = { showReplaceDifferentDialog = false },
            properties = EntryDialogProperties,
            title = { Text(stringResource(R.string.replace_different_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ReplacementWhenFields(
                        date = replacementDate,
                        onDateChange = { replacementDate = it },
                        mileage = replacementMileage,
                        onMileageChange = { replacementMileage = it },
                        problem = problem.takeIf { showProblem }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (problem != null) {
                        showProblem = true
                        return@TextButton
                    }
                    val mileage = replacementMileage.toMileageOrNull() ?: return@TextButton
                    showReplaceDifferentDialog = false
                    if (currentState.oil != null) {
                        differentReplacement = replacementDate to mileage
                        showLevelDropBeforeDifferent = true
                    } else {
                        viewModel.replaceWithDifferentConsumable(replacementDate, mileage) { date, km ->
                            onNavigateToReplacement(carId, currentState.consumable.category, date, km)
                        }
                    }
                }) {
                    Text(stringResource(R.string.replace_button))
                }
            },
            dismissButton = {
                TextButton(onClick = { showReplaceDifferentDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    val oilState = uiState as? ConsumableDetailUiState.Success
    if (oilState != null) {
        if (showTopUpDialog) {
            val existing = editingTopUp
            OilTopUpDialog(
                existing = existing,
                defaultMileage = oilState.currentMileage,
                onDismiss = { showTopUpDialog = false },
                onSave = { date, mileage, volume, cost ->
                    viewModel.saveTopUp(existing, date, mileage, volume, cost)
                    showTopUpDialog = false
                }
            )
        }
        if (showLevelDropEdit) {
            OilLevelDropDialog(
                initialMl = oilState.consumable.oilLevelDropMl,
                initialFraction = oilState.consumable.oilLevelDropFraction,
                car = oilState.car,
                confirmLabel = stringResource(R.string.save),
                onDismiss = { showLevelDropEdit = false },
                onConfirm = { input, dipstick ->
                    dipstick?.let { (volume, guess) -> viewModel.setDipstickVolume(volume, guess) }
                    viewModel.setOilLevelDrop(input)
                    showLevelDropEdit = false
                }
            )
        }
        if (showLevelDropBeforeDifferent) {
            OilLevelDropDialog(
                initialMl = oilState.consumable.oilLevelDropMl,
                initialFraction = oilState.consumable.oilLevelDropFraction,
                car = oilState.car,
                confirmLabel = stringResource(R.string.replace_button),
                onDismiss = { showLevelDropBeforeDifferent = false },
                onConfirm = { input, dipstick ->
                    dipstick?.let { (volume, guess) -> viewModel.setDipstickVolume(volume, guess) }
                    showLevelDropBeforeDifferent = false
                    val (date, mileage) = differentReplacement
                        ?: (System.currentTimeMillis() to oilState.currentMileage)
                    viewModel.replaceWithDifferentConsumable(date, mileage, input) { d, km ->
                        onNavigateToReplacement(carId, oilState.consumable.category, d, km)
                    }
                }
            )
        }
        if (showDipstickDialog) {
            DipstickVolumeDialog(
                car = oilState.car,
                onDismiss = { showDipstickDialog = false },
                onSave = { volume, guess ->
                    viewModel.setDipstickVolume(volume, guess)
                    showDipstickDialog = false
                }
            )
        }
    }
}

@Composable
fun ConsumableDetailContent(
    consumable: Consumable,
    statusInfo: ConsumableStatus.StatusInfo,
    currentMileage: Int,
    onReplaceClick: () -> Unit,
    modifier: Modifier = Modifier,
    // Расход масла — только у моторного масла при включённом учёте
    oilContent: (@Composable () -> Unit)? = null,
    header: @Composable () -> Unit = {}
) {
    // Убранную категорию и шины заменяют в другом месте: ни кнопки «Заменить», ни срока
    val isMoved = consumable.category in ConsumableCategories.MOVED || consumable.category == ConsumableCategories.TIRES
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        header()
        if (consumable.isActive && !isMoved) {
            Button(
                onClick = onReplaceClick,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = when (statusInfo.status) {
                        ConsumableStatus.Status.CRITICAL -> MaterialTheme.colorScheme.error
                        ConsumableStatus.Status.WARNING -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.primary
                    }
                )
            ) {
                Text(
                    when (statusInfo.status) {
                        ConsumableStatus.Status.CRITICAL -> stringResource(R.string.replace_urgently)
                        ConsumableStatus.Status.WARNING -> stringResource(R.string.replace_consumable_title)
                        else -> stringResource(R.string.replace_consumable_title)
                    }
                )
            }
        }
        
        // Status Card
        if (!isMoved) ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = if (consumable.isActive) stringResource(R.string.consumable_active) else stringResource(R.string.replaced_value),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (consumable.isActive) MaterialTheme.colorScheme.primary 
                            else MaterialTheme.colorScheme.onSurfaceVariant
                )
                
                if (consumable.isActive && statusInfo.remainingMileage != null) {
                    Text(
                        text = if (statusInfo.remainingMileage < 0) {
                            stringResource(R.string.interval_exceeded_mileage, stringResource(R.string.value_km, formatNumber(-statusInfo.remainingMileage)))
                        } else stringResource(R.string.remaining_km, statusInfo.remainingMileage),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                if (consumable.isActive && statusInfo.remainingDays != null) {
                    Text(
                        text = when {
                            statusInfo.remainingDays < 0 ->
                                stringResource(R.string.date_exceeded, stringResource(R.string.value_days, -statusInfo.remainingDays))
                            statusInfo.remainingDays == 0 -> stringResource(R.string.consumable_due_today)
                            else -> stringResource(R.string.remaining_days, statusInfo.remainingDays)
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
        
        oilContent?.invoke()

        // Main Info
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.basic_information),
                    style = MaterialTheme.typography.titleMedium
                )
                DetailRow(stringResource(R.string.report_col_category), storedLabel(consumable.category))
                consumable.manufacturer?.let { DetailRow(stringResource(R.string.manufacturer), it) }
                consumable.articleNumber?.let { DetailRow(stringResource(R.string.article_number), it) }
                consumable.cost?.let { DetailRow(stringResource(R.string.cost_title), quantityPriceText(it, consumable.quantity)) }
                if (consumable.additiveName != null || consumable.additiveCost != null) {
                    DetailRow(
                        stringResource(R.string.additive_included),
                        listOfNotNull(consumable.additiveName, consumable.additiveCost?.let { formatCurrency(it) }).joinToString(", ")
                    )
                }
                DetailRow(stringResource(R.string.installed_at_service), if (consumable.isInstalledAtService) stringResource(R.string.yes) else stringResource(R.string.no))
                consumable.volume?.let { DetailRow(stringResource(R.string.volume_label), stringResource(R.string.value_liters, formatVolume(it))) }
            }
        }
        
        // Mileage Info
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.report_col_mileage),
                    style = MaterialTheme.typography.titleMedium
                )
                DetailRow(stringResource(R.string.report_col_installed), stringResource(R.string.value_km, formatNumber(consumable.installationMileage)))
                consumable.replacementMileage?.let { DetailRow(stringResource(R.string.replaced_value), stringResource(R.string.value_km, formatNumber(it))) }
                if (consumable.isActive) {
                    val used = currentMileage - consumable.installationMileage
                    DetailRow(stringResource(R.string.used_label), stringResource(R.string.value_km, formatNumber(used)))
                }
            }
        }
        
        // Intervals
        if (consumable.replacementIntervalMileage != null || consumable.replacementIntervalDays != null) {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.replacement_intervals_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    consumable.replacementIntervalMileage?.let { 
                        DetailRow(stringResource(R.string.by_mileage), stringResource(R.string.value_km, formatNumber(it))) 
                    }
                    consumable.replacementIntervalDays?.let { 
                        DetailRow(stringResource(R.string.by_time), stringResource(R.string.value_days, it)) 
                    }
                }
            }
        }
        
        // Notes
        consumable.notes?.let { notes ->
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.notes),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(text = notes)
                }
            }
        }
    }
}

@Composable
fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(text = label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text = value, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsumablesHistoryScreen(
    carId: Long,
    onNavigateBack: () -> Unit,
    onNavigateToCategoryHistory: (Long, String) -> Unit,
    viewModel: ConsumablesHistoryViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.consumable_history_title)) },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                }
            )
        }
    ) { paddingValues ->
        if (state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else if (state.categories.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.consumables_history_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Text(
                        text = stringResource(R.string.consumables_history_pick),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                
                items(state.categories, key = { it }) { category ->
                    OutlinedCard(
                        onClick = { onNavigateToCategoryHistory(carId, category) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = storedLabel(category),
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConsumablesSettingsScreen(
    onNavigateBack: () -> Unit,
    viewModel: ConsumableSettingsViewModel = hiltViewModel()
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
                title = { Text(stringResource(R.string.consumable_settings_label)) },
                navigationIcon = {
                    IconButton(onClick = exit.leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                }
            )
        }
    ) { paddingValues ->
        if (state.isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    text = stringResource(R.string.additional_categories),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                
                Text(
                    text = stringResource(R.string.additional_categories_hint),
                    style = MaterialTheme.typography.bodyMedium
                )
                
                AdditionalCategories(state, viewModel::toggleCategory)
                
                HorizontalDivider()
                
                Text(
                    text = stringResource(R.string.intervals_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                
                Text(
                    text = stringResource(R.string.intervals_hint),
                    style = MaterialTheme.typography.bodyMedium
                )
                
                state.visibleCategories.forEach { category ->
                    // Раскрытие держится за категорией, а не за местом в списке: сняли галочку
                    // с дополнительной — раскрывалась соседняя
                    key(category) {
                    var expanded by remember { mutableStateOf(false) }
                    
                    ElevatedCard(
                        modifier = Modifier.fillMaxWidth(),
                        onClick = { expanded = !expanded }
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = storedLabel(category),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Icon(
                                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null
                                )
                            }
                            
                            if (expanded) {
                                Spacer(modifier = Modifier.height(12.dp))
                                
                                val (mileage, days) = viewModel.getInterval(category)
                                
                                IntervalFields(
                                    category = category,
                                    mileage = mileage,
                                    days = days,
                                    onMileageChange = { viewModel.updateIntervalMileage(category, it) },
                                    onDaysChange = { viewModel.updateIntervalDays(category, it) }
                                )
                                
                                if (ConsumableCategories.FLUID_CATEGORIES.contains(category)) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    
                                    OutlinedTextField(
                                        value = viewModel.getVolume(category),
                                        onValueChange = { viewModel.updateVolume(category, it) },
                                        label = { Text(stringResource(R.string.default_volume_label)) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                    }
                }
                
                Button(
                    onClick = { viewModel.saveSettings() },
                    enabled = !state.isSaving,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text(stringResource(R.string.save_settings))
                    }
                }
                
                FormError(state.error)
            }
        }
    }
}

/**
 * Дата и пробег замены — общие для «на такой же» и «на другой». Ошибка показывается после
 * первой попытки подтвердить, чтобы не краснеть поле, пока пользователь ещё вводит.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReplacementWhenFields(
    date: Long,
    onDateChange: (Long) -> Unit,
    mileage: String,
    onMileageChange: (String) -> Unit,
    problem: ReplacementProblem?
) {
    var showDatePicker by remember { mutableStateOf(false) }
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = { showDatePicker = true }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = stringResource(R.string.replacement_date_label),
                    style = MaterialTheme.typography.labelSmall
                )
                Text(
                    text = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date(date)),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            Icon(
                imageVector = Icons.Default.DateRange,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
        }
    }
    if (problem == ReplacementProblem.DATE_BEFORE_INSTALL) {
        Text(
            text = stringResource(R.string.replacement_date_before_install),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall
        )
    }
    OutlinedTextField(
        value = mileage,
        onValueChange = onMileageChange,
        label = { Text(stringResource(R.string.replacement_mileage_label)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        isError = problem == ReplacementProblem.MILEAGE_INVALID || problem == ReplacementProblem.MILEAGE_BEFORE_INSTALL,
        supportingText = when (problem) {
            ReplacementProblem.MILEAGE_INVALID -> { { Text(stringResource(R.string.replacement_mileage_invalid)) } }
            ReplacementProblem.MILEAGE_BEFORE_INSTALL -> { { Text(stringResource(R.string.replacement_mileage_before_install)) } }
            else -> null
        },
        modifier = Modifier.fillMaxWidth()
    )

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = PickerDates.toPicker(date)
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { millis ->
                            onDateChange(PickerDates.fromPicker(millis, date))
                        }
                        showDatePicker = false
                    }
                ) {
                    Text(stringResource(android.R.string.ok))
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
