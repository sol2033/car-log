package com.carlog.presentation.screens.refuelings

import com.carlog.presentation.components.rememberExitGuard
import com.carlog.presentation.components.storedLabel
import com.carlog.util.PickerDates
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.carlog.R
import com.carlog.presentation.components.ErrorText
import com.carlog.util.moneyLabel
import com.carlog.domain.model.AdBlueInput
import com.carlog.presentation.components.AdBlueFields
import com.carlog.presentation.components.AdditiveFields
import com.carlog.presentation.components.NameSuggestionChips
import com.carlog.domain.model.FuelConsumptionCalculator
import com.carlog.util.toDecimalOrNull
import java.text.SimpleDateFormat
import java.util.*
import com.carlog.presentation.components.MoneyVisualTransformation
import com.carlog.presentation.components.text

// Функция для локализации типов топлива
@Composable
fun getFuelTypeLocalized(fuelType: String?): String {
    return when (fuelType?.lowercase()) {
        "бензин" -> stringResource(R.string.fuel_type_benzin)
        "дизель" -> stringResource(R.string.fuel_type_dizel)
        "электро" -> stringResource(R.string.fuel_type_electro)
        "газ" -> stringResource(R.string.fuel_type_gaz)
        "пропан", "lpg" -> stringResource(R.string.fuel_type_lpg)
        "метан", "cng" -> stringResource(R.string.fuel_type_cng)
        else -> fuelType?.let { storedLabel(it) } ?: ""
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddRefuelingScreen(
    carId: Long,
    refuelingId: Long? = null,
    onNavigateBack: () -> Unit,
    viewModel: AddRefuelingViewModel = hiltViewModel()
) {
    LaunchedEffect(carId, refuelingId) {
        viewModel.setCarId(carId, refuelingId)
    }
    
    val car by viewModel.car.collectAsState()
    val date by viewModel.date
    val mileage by viewModel.mileage
    val mileageError by viewModel.mileageError
    val liters by viewModel.liters
    val litersError by viewModel.litersError
    val fuelType by viewModel.fuelType
    val pricePerLiter by viewModel.pricePerLiter
    val pricePerLiterError by viewModel.pricePerLiterError
    val totalCost by viewModel.totalCost
    val totalCostError by viewModel.totalCostError
    val fuelDistance by viewModel.fuelDistance
    val fuelDistanceError by viewModel.fuelDistanceError
    val fullTankTracking by viewModel.fullTankTracking.collectAsState()
    val isFullTank by viewModel.isFullTank
    // Объём бака, если литров заметно больше него, — для подсказки под полем; иначе null
    val litersOverTank = FuelConsumptionCalculator
        .tankCapacity(FuelConsumptionCalculator.fuelGroup(fuelType), car)
        ?.takeIf { FuelConsumptionCalculator.exceedsTank(liters.toDecimalOrNull(), it) }
        ?.let { java.text.DecimalFormat("#.##").format(it) }
    val stationName by viewModel.stationName
    val stationNameSuggestions by viewModel.stationNameSuggestions.collectAsState()
    val isSaving by viewModel.isSaving.collectAsState()
    val isSaved by viewModel.isSaved.collectAsState()
    LaunchedEffect(isSaved) {
        if (isSaved) onNavigateBack()
    }
    val notes by viewModel.notes
    val availableFuelTypes by viewModel.availableFuelTypes.collectAsState()
    val saveError by viewModel.saveError

    // Раньше ошибка сохранения уходила только в лог: экран просто не закрывался
    saveError?.let { message ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissSaveError() },
            title = { Text(stringResource(R.string.save_error_title)) },
            text = { Text(message.text()) },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissSaveError() }) {
                    Text(stringResource(R.string.ok))
                }
            }
        )
    }

    val isElectric = car?.fuelType == "Электро"
    // Метан заправляют в м³, электричество — в кВт·ч: подписи следуют выбранному топливу
    val unit = storedLabel(FuelConsumptionCalculator.volumeUnit(fuelType.ifEmpty { car?.fuelType ?: "" }))
    val title = if (refuelingId == null) {
        if (isElectric) stringResource(R.string.add_charging) else stringResource(R.string.add_refueling)
    } else {
        if (isElectric) stringResource(R.string.edit_charging) else stringResource(R.string.edit_refueling)
    }
    
    var showDatePicker by remember { mutableStateOf(false) }
    var showFuelTypeMenu by remember { mutableStateOf(false) }
    
    val exit = rememberExitGuard(viewModel.edits, onNavigateBack)

    Scaffold(
        modifier = exit.modifier,
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = exit.leave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            viewModel.saveRefueling()
                        },
                        enabled = !isSaving
                    ) {
                        Icon(Icons.Default.Check, stringResource(R.string.save))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Дата
            OutlinedCard(
                modifier = Modifier.fillMaxWidth(),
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
                            text = stringResource(R.string.report_col_date),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = SimpleDateFormat("dd MMMM yyyy", Locale.getDefault()).format(Date(date)),
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.CalendarToday,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            
            // Пробег
            OutlinedTextField(
                value = mileage,
                onValueChange = viewModel::onMileageChanged,
                label = { Text(stringResource(R.string.mileage_km)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                isError = mileageError != null,
                supportingText = mileageError?.let { { ErrorText(it) } }
            )
            
            // Количество литров/кВт·ч
            OutlinedTextField(
                value = liters,
                onValueChange = viewModel::onLitersChanged,
                label = { Text(stringResource(R.string.refueling_amount_label, unit)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                isError = litersError != null,
                // Больше бака — подсказка, а не ошибка: реальный бак бывает больше паспортного.
                // null, когда сказать нечего: пустой слот всё равно занимал бы строку под полем
                supportingText = litersError?.let { error -> { ErrorText(error) } }
                    ?: litersOverTank?.let { tank ->
                        {
                            Text(
                                stringResource(R.string.refueling_liters_over_tank, "$tank $unit"),
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
            )
            
            // Тип топлива
            ExposedDropdownMenuBox(
                expanded = showFuelTypeMenu,
                onExpandedChange = { showFuelTypeMenu = it }
            ) {
                OutlinedTextField(
                    value = storedLabel(fuelType),
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.fuel_type_label)) },
                    trailingIcon = {
                        ExposedDropdownMenuDefaults.TrailingIcon(expanded = showFuelTypeMenu)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor(),
                    supportingText = {
                        val currentCar = car
                        if (currentCar?.hasGasEquipment == true && !isElectric) {
                            val localizedFuelType = getFuelTypeLocalized(currentCar.fuelType)
                            val localizedGasType = getFuelTypeLocalized(currentCar.gasType)
                            Text(stringResource(R.string.select_fuel_type, localizedFuelType, localizedGasType))
                        }
                    }
                )
                
                ExposedDropdownMenu(
                    expanded = showFuelTypeMenu,
                    onDismissRequest = { showFuelTypeMenu = false }
                ) {
                    val currentCar = car
                    val hasGas = currentCar?.hasGasEquipment == true && currentCar.gasType != null
                    val gasType = currentCar?.gasType
                    
                    availableFuelTypes.forEachIndexed { _, type ->
                        // Добавляем разделитель перед газом
                        if (hasGas && type == gasType) {
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { 
                                    Column {
                                        Text(
                                            text = stringResource(R.string.gas_label),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                },
                                onClick = {},
                                enabled = false
                            )
                        }
                        
                        DropdownMenuItem(
                            text = { Text(storedLabel(type)) },
                            onClick = {
                                viewModel.onFuelTypeChanged(type)
                                showFuelTypeMenu = false
                            },
                            leadingIcon = if (type == gasType) {
                                { Icon(Icons.Default.Star, null, tint = MaterialTheme.colorScheme.primary) }
                            } else null
                        )
                    }
                }
            }
            
            // «До полного» — только когда учёт полного бака включён в настройках статистики
            if (fullTankTracking) {
                val group = FuelConsumptionCalculator.fuelGroup(fuelType)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { viewModel.onFullTankChanged(!isFullTank) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(
                            when (group) {
                                FuelConsumptionCalculator.GAS -> R.string.refueling_full_tank_gas
                                FuelConsumptionCalculator.ELECTRIC -> R.string.refueling_full_tank_electric
                                else -> R.string.refueling_full_tank
                            }
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(checked = isFullTank, onCheckedChange = viewModel::onFullTankChanged)
                }
                Text(
                    // Про отстрел пистолета — не для зарядки
                    text = stringResource(
                        if (group == FuelConsumptionCalculator.ELECTRIC) R.string.refueling_full_charge_hint
                        else R.string.refueling_full_tank_hint
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Заголовок для стоимости
            Text(
                text = stringResource(R.string.refueling_cost_title),
                style = MaterialTheme.typography.titleSmall,
                color = if (pricePerLiterError != null || totalCostError != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
            
            // Цена за литр/кВт·ч
            OutlinedTextField(
                value = pricePerLiter,
                onValueChange = viewModel::onPricePerLiterChanged,
                label = { Text(moneyLabel(R.string.refueling_price_per_unit_label, unit)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                visualTransformation = MoneyVisualTransformation,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                isError = pricePerLiterError != null,
                supportingText = {
                    pricePerLiterError?.let { 
                        ErrorText(it)
                    } ?: if (pricePerLiter.isNotEmpty()) {
                        Text(stringResource(R.string.auto_calculated_total))
                    } else {
                        Text("")
                    }
                }
            )
            
            // Общая стоимость
            OutlinedTextField(
                value = totalCost,
                onValueChange = viewModel::onTotalCostChanged,
                label = { Text(moneyLabel(R.string.total_cost_rub)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                visualTransformation = MoneyVisualTransformation,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                enabled = pricePerLiter.isEmpty(),
                isError = totalCostError != null,
                supportingText = {
                    totalCostError?.let {
                        ErrorText(it)
                    } ?: if (pricePerLiter.isEmpty()) {
                        Text(stringResource(R.string.fill_if_no_price_per_liter))
                    } else {
                        Text(stringResource(R.string.disabled_using_price_per_liter))
                    }
                }
            )
            
            // Электромобилю присадку лить некуда
            if (!isElectric) {
                AdditiveFields(viewModel.additive.value, viewModel::onAdditiveChanged)
            }
            if (AdBlueInput.supports(fuelType)) {
                AdBlueFields(viewModel.adBlue.value, viewModel::onAdBlueChanged)
            }

            // Км на этом топливе: у машины с ГБО общий пробег делится между газом и бензином,
            // и без этого расход каждого топлива считается только приблизительно
            if (car?.hasGasEquipment == true) {
                OutlinedTextField(
                    value = fuelDistance,
                    onValueChange = viewModel::onFuelDistanceChanged,
                    label = { Text(stringResource(R.string.refueling_fuel_distance_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    isError = fuelDistanceError != null,
                    supportingText = {
                        ErrorText(fuelDistanceError, stringResource(R.string.refueling_fuel_distance_hint))
                    }
                )
            }
            
            // Название заправки
            Column {
                OutlinedTextField(
                    value = stationName,
                    onValueChange = viewModel::onStationNameChanged,
                    label = { Text(if (isElectric) stringResource(R.string.charging_station_name) else stringResource(R.string.fuel_station_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text(stringResource(R.string.optional)) }
                )
                NameSuggestionChips(
                    suggestions = stationNameSuggestions,
                    onPick = viewModel::onStationNameChanged
                )
            }
            
            // Заметки
            OutlinedTextField(
                value = notes,
                onValueChange = viewModel::onNotesChanged,
                label = { Text(stringResource(R.string.notes)) },
                minLines = 3,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
                supportingText = { Text(stringResource(R.string.optional)) }
            )
            
            Spacer(modifier = Modifier.height(24.dp))
            
            // Кнопка Сохранить
            Button(
                onClick = {
                    viewModel.saveRefueling()
                },
                enabled = !isSaving,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(stringResource(R.string.save))
            }
            
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
    
    // Date Picker Dialog
    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = PickerDates.toPicker(date)
        )
        
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let { selectedDate ->
                            viewModel.onDateChanged(PickerDates.fromPicker(selectedDate, date))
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
}
