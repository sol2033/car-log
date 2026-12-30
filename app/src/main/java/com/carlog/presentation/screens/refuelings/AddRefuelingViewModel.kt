package com.carlog.presentation.screens.refuelings

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import com.carlog.util.FormEdits
import com.carlog.util.toDecimalInput
import com.carlog.domain.model.CarOptions
import com.carlog.util.restoredDraft
import com.carlog.util.keepDraft
import com.carlog.util.DraftFields
import androidx.lifecycle.SavedStateHandle
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.NameSuggestionRepository
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.RefuelingRepository
import com.carlog.domain.model.Car
import com.carlog.domain.model.FuelConsumptionCalculator
import com.carlog.domain.model.AdBlueInput
import com.carlog.domain.model.AdditiveInput
import com.carlog.domain.model.Refueling
import com.carlog.util.toDecimalOrNull
import com.carlog.util.toMoneyInput
import com.carlog.util.toMileageOrNull
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.carlog.R
import com.carlog.util.UiText
import com.carlog.util.launchToEnd
import com.carlog.util.toUiText

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class AddRefuelingViewModel @Inject constructor(
    private val refuelingRepository: RefuelingRepository,
    private val carRepository: CarRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    private val nameSuggestionRepository: NameSuggestionRepository,
    private val appPreferences: com.carlog.data.preferences.AppPreferences,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {
    
    private val _carId = MutableStateFlow<Long?>(null)
    
    private val _car = _carId.filterNotNull().flatMapLatest { id ->
        carRepository.getCarById(id)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )
    val car: StateFlow<Car?> = _car

    /** Учитывается ли полный бак у этой машины — настройка статистики; выключен — переключателя нет */
    val fullTankTracking: StateFlow<Boolean> = _carId.filterNotNull().flatMapLatest { id ->
        appPreferences.statisticsSettings(id).map { it.fullTankTracking }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false) // Eagerly: значение нужно и при сохранении

    private val _isFullTank = mutableStateOf(false)
    val isFullTank: State<Boolean> = _isFullTank

    // Пользователь сам трогал переключатель — смена топлива его больше не переставляет
    private var fullTankTouched = false
    /** Топливо выбрали руками — подсказку из прошлой заправки больше не подставляем */
    private var fuelTypeTouched = false
    // Заправки машины для значения по умолчанию (последний выбор той же группы топлива)
    private var carRefuelings: List<Refueling> = emptyList()
    
    private val _refuelingId = MutableStateFlow<Long?>(null)
    
    private val _refueling = _refuelingId.filterNotNull().flatMapLatest { id ->
        refuelingRepository.getRefuelingById(id)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )
    val refueling: StateFlow<Refueling?> = _refueling
    
    private val _date = mutableStateOf(System.currentTimeMillis())
    val date: State<Long> = _date
    
    private val _mileage = mutableStateOf("")
    val mileage: State<String> = _mileage
    
    private val _mileageError = mutableStateOf<UiText?>(null)
    val mileageError: State<UiText?> = _mileageError
    
    private val _liters = mutableStateOf("")
    val liters: State<String> = _liters
    
    private val _litersError = mutableStateOf<UiText?>(null)
    val litersError: State<UiText?> = _litersError
    
    private val _fuelType = mutableStateOf("")
    val fuelType: State<String> = _fuelType
    
    private val _pricePerLiter = mutableStateOf("")
    val pricePerLiter: State<String> = _pricePerLiter
    
    private val _pricePerLiterError = mutableStateOf<UiText?>(null)
    val pricePerLiterError: State<UiText?> = _pricePerLiterError
    
    private val _totalCost = mutableStateOf("")
    val totalCost: State<String> = _totalCost
    
    private val _totalCostError = mutableStateOf<UiText?>(null)
    val totalCostError: State<UiText?> = _totalCostError
    
    // Км на этом топливе с прошлой заправки им же — только для машин с ГБО
    private val _fuelDistance = mutableStateOf("")
    val fuelDistance: State<String> = _fuelDistance

    private val _fuelDistanceError = mutableStateOf<UiText?>(null)
    val fuelDistanceError: State<UiText?> = _fuelDistanceError
    
    private val _stationName = mutableStateOf("")
    val stationName: State<String> = _stationName

    /**
     * Ввод названия ещё и потоком — для подсказок. Compose-`State` из ViewModel наблюдать
     * как Flow ненадёжно (snapshotFlow без кадров не получает изменений), поэтому значение
     * дублируется здесь в каждом месте, где меняется `_stationName`.
     */
    private val stationNameInput = MutableStateFlow("")

    /** Подсказки к полю названия заправки — из прошлых заправок, см. [NameSuggestionRepository] */
    val stationNameSuggestions: StateFlow<List<String>> = nameSuggestionRepository
        .stationNameSuggestions(stationNameInput)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    
    private val _additive = mutableStateOf(AdditiveInput())
    val additive: State<AdditiveInput> = _additive

    private val _adBlue = mutableStateOf(AdBlueInput())
    val adBlue: State<AdBlueInput> = _adBlue

    fun onAdditiveChanged(value: AdditiveInput) {
        _additive.value = value
    }

    fun onAdBlueChanged(value: AdBlueInput) {
        _adBlue.value = value
    }

    private val _notes = mutableStateOf("")
    val notes: State<String> = _notes
    
    private val _availableFuelTypes = MutableStateFlow<List<String>>(emptyList())
    val availableFuelTypes: StateFlow<List<String>> = _availableFuelTypes.asStateFlow()

    /** Ошибка сохранения: раньше исключение уходило в лог, а экран молча не закрывался */
    private val _saveError = mutableStateOf<UiText?>(null)
    val saveError: State<UiText?> = _saveError
    
    /** Есть ли что терять при выходе из формы; до [setCarId] терять нечего */
    var edits by mutableStateOf(FormEdits { null })
        private set

    /** Экран зовёт это и после поворота — повторный вызов с теми же id ничего не делает */
    fun setCarId(carId: Long, refuelingId: Long? = null) {
        if (_carId.value == carId && _refuelingId.value == refuelingId) return
        _carId.value = carId
        _refuelingId.value = refuelingId

        val draft = DraftFields()
            .states(
                _date, _mileage, _liters, _fuelType, _pricePerLiter, _totalCost, _fuelDistance,
                _stationName, _notes, _isFullTank, _additive, _adBlue
            )
            .add({ fullTankTouched }, { fullTankTouched = it })
            .add({ fuelTypeTouched }, { fuelTypeTouched = it })
        val restored = draft.restore(savedStateHandle.restoredDraft())
        if (restored) stationNameInput.value = _stationName.value
        var filled = restored
        edits = savedStateHandle.keepDraft {
            draft.snapshot().takeUnless { _isSaving.value || (refuelingId != null && !filled) }
        }

        viewModelScope.launch {
            _car.collect { car ->
                if (car != null) {
                    updateAvailableFuelTypes(car)
                }
            }
        }
        
        if (refuelingId == null) {
            viewModelScope.launch {
                carRefuelings = refuelingRepository.getRefuelingsByCarId(carId).first()
                applyDefaultFuelType()
            }
        }

        // Если редактируем существующую заправку
        if (refuelingId != null) {
            viewModelScope.launch {
                // Форма заполняется один раз: любое изменение записи в базе и повторная
                // подписка после поворота стирали уже введённое
                _refueling.collect { refueling ->
                    if (refueling != null && !filled) {
                        filled = true
                        _date.value = refueling.date
                        _mileage.value = refueling.mileage.toString()
                        _liters.value = refueling.liters.toDecimalInput()
                        _fuelType.value = refueling.fuelType
                        _pricePerLiter.value = refueling.pricePerLiter?.toDecimalInput() ?: ""
                        _totalCost.value = refueling.totalCost?.toMoneyInput() ?: ""
                        _fuelDistance.value = refueling.fuelDistanceKm?.toString() ?: ""
                        _isFullTank.value = refueling.isFullTank
                        _additive.value = AdditiveInput.fromSaved(refueling.additiveName, refueling.additiveCost)
                        _adBlue.value = AdBlueInput.fromSaved(refueling.adBlueLiters, refueling.adBlueCost)
                        fullTankTouched = true
                        _stationName.value = refueling.stationName ?: ""
                        stationNameInput.value = _stationName.value
                        _notes.value = refueling.notes ?: ""
                    }
                }
            }
        }
    }
    
    private fun updateAvailableFuelTypes(car: Car) {
        val types = mutableListOf<String>()
        
        when (car.fuelType) {
            "Бензин" -> {
                types.addAll(CarOptions.PETROL_GRADES)
            }
            "Дизель" -> {
                types.add("Дизель")
            }
            "Электро" -> {
                types.add(CarOptions.ELECTRICITY)
            }
        }
        
        // Добавляем газ, если установлено оборудование
        if (car.hasGasEquipment && car.gasType != null) {
            types.add(car.gasType)
        }
        
        _availableFuelTypes.value = types
        
        // Устанавливаем первый тип по умолчанию, если ничего не выбрано
        if (_fuelType.value.isEmpty() && types.isNotEmpty()) {
            _fuelType.value = types.first()
        }
        applyDefaultFuelType()
    }

    /** Топливо новой заправки — как в последней: первое в списке (АИ-92) подставлялось всем подряд */
    private fun applyDefaultFuelType() {
        if (!fuelTypeTouched && _refuelingId.value == null) {
            FuelConsumptionCalculator.lastFuelType(carRefuelings, _availableFuelTypes.value)
                ?.let { _fuelType.value = it }
        }
        applyDefaultFullTank()
    }
    
    fun onDateChanged(date: Long) {
        _date.value = date
    }
    
    fun onMileageChanged(mileage: String) {
        _mileage.value = mileage
        _mileageError.value = null
    }
    
    fun onLitersChanged(liters: String) {
        _liters.value = liters
        _litersError.value = null
        
        // Автоматически рассчитываем стоимость, если есть цена за литр
        val price = _pricePerLiter.value.toDecimalOrNull()
        val ltr = liters.toDecimalOrNull()
        if (price != null && ltr != null) {
            _totalCost.value = (price * ltr).toMoneyInput()
        }
    }
    
    fun onFuelTypeChanged(fuelType: String) {
        _fuelType.value = fuelType
        fuelTypeTouched = true
        applyDefaultFullTank()
    }

    fun onFullTankChanged(full: Boolean) {
        _isFullTank.value = full
        fullTankTouched = true
    }

    private fun applyDefaultFullTank() {
        if (fullTankTouched || _refuelingId.value != null || _fuelType.value.isEmpty()) return
        _isFullTank.value = FuelConsumptionCalculator.lastFullTankChoice(carRefuelings, _fuelType.value)
    }
    
    fun onPricePerLiterChanged(price: String) {
        _pricePerLiter.value = price
        _pricePerLiterError.value = null
        _totalCostError.value = null
        
        // Автоматически рассчитываем стоимость
        val pricePerLtr = price.toDecimalOrNull()
        val ltr = _liters.value.toDecimalOrNull()
        if (pricePerLtr != null && ltr != null) {
            _totalCost.value = (pricePerLtr * ltr).toMoneyInput()
        }
    }
    
    fun onTotalCostChanged(cost: String) {
        _totalCost.value = cost
        _totalCostError.value = null
        _pricePerLiterError.value = null
    }
    
    fun onFuelDistanceChanged(distance: String) {
        _fuelDistance.value = distance
        _fuelDistanceError.value = null
    }
    
    fun onStationNameChanged(name: String) {
        _stationName.value = name
        stationNameInput.value = name
    }
    
    fun onNotesChanged(notes: String) {
        _notes.value = notes
    }
    
    fun dismissSaveError() {
        _saveError.value = null
    }

    /**
     * Идёт сохранение. Ставится синхронно, до запуска корутины: два быстрых тапа (галочка
     * в шапке и кнопка внизу) иначе оба проходили проверки и вставляли две записи.
     * После успеха не сбрасывается — экран вот-вот закроется.
     */
    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    /**
     * Запись сохранена — экран закрывается. Состоянием, а не вызовом из корутины: после поворота
     * тот звал прежний экран, и форма оставалась открытой с погашенной кнопкой.
     */
    private val _isSaved = MutableStateFlow(false)
    val isSaved: StateFlow<Boolean> = _isSaved.asStateFlow()

    fun saveRefueling() {
        if (_isSaving.value) return
        _isSaving.value = true
        viewModelScope.launchToEnd {
            try {
                saveRefuelingInternal()
            } finally {
                if (!_isSaved.value) _isSaving.value = false
            }
        }
    }

    private suspend fun saveRefuelingInternal() {
        run {
            try {
                val carId = _carId.value ?: return
                _saveError.value = null

                // Запись ещё не догрузилась — сохранять нельзя: вставка создала бы дубликат
                val existing = _refueling.value
                if (_refuelingId.value != null && existing == null) return

                // Валидация
                // Разбор общий с остальными формами: «80 000» и «41,5» — ровно то,
                // что даёт русская раскладка, и отказывать в них незачем
                val mileageValue = _mileage.value.toMileageOrNull()
                val litersValue = _liters.value.toDecimalOrNull()
                
                var hasError = false
                
                if (_mileage.value.isBlank()) {
                    _mileageError.value = UiText(R.string.error_required_field)
                    hasError = true
                } else if (mileageValue == null) {
                    _mileageError.value = UiText(R.string.error_enter_number)
                    hasError = true
                }
                
                if (_liters.value.isBlank()) {
                    _litersError.value = UiText(R.string.error_required_field)
                    hasError = true
                } else if (litersValue == null || litersValue <= 0) {
                    _litersError.value = UiText(R.string.error_enter_number)
                    hasError = true
                }
                
                // Проверяем, что указана хотя бы одна стоимость
                val hasPricePerLiter = _pricePerLiter.value.toDecimalOrNull()?.let { it >= 0 } == true
                val hasTotalCost = _totalCost.value.toDecimalOrNull()?.let { it >= 0 } == true
                
                if (!hasPricePerLiter && !hasTotalCost) {
                    _pricePerLiterError.value = UiText(R.string.error_price_per_liter)
                    _totalCostError.value = UiText(R.string.error_or_total_cost)
                    hasError = true
                }
                // Достаточно одной стоимости, но введённый во вторую мусор молча не теряем
                if (_pricePerLiter.value.isNotBlank() && !hasPricePerLiter) {
                    _pricePerLiterError.value = UiText(R.string.error_enter_number)
                    hasError = true
                }
                if (_totalCost.value.isNotBlank() && !hasTotalCost) {
                    _totalCostError.value = UiText(R.string.error_enter_number)
                    hasError = true
                }
                
                // Км на топливе необязательны: без них расход ГБО-машины считается
                // приблизительно, по общему пробегу. Но мусор в поле молча не теряем
                val hasGas = _car.value?.hasGasEquipment == true
                val fuelDistanceValue = if (hasGas) _fuelDistance.value.toMileageOrNull() else null
                if (hasGas && _fuelDistance.value.isNotBlank() &&
                    (fuelDistanceValue == null || fuelDistanceValue <= 0)
                ) {
                    _fuelDistanceError.value = UiText(R.string.error_whole_km)
                    hasError = true
                }

                // AdBlue льют только дизелю: выбрали другое топливо — поля не видно, и сумма не нужна
                val additive = _additive.value
                val adBlue = if (AdBlueInput.supports(_fuelType.value)) _adBlue.value else AdBlueInput()
                // Сами ошибки поля показывают по мере ввода
                if (additive.error != null || adBlue.litersError != null || adBlue.costError != null) hasError = true

                if (hasError) return
                
                val currentTime = System.currentTimeMillis()
                val pricePerLiter = _pricePerLiter.value.toDecimalOrNull()
                // У старых и импортированных записей цена бывает без суммы, а её поле при заданной цене заблокировано
                val totalCost = _totalCost.value.toDecimalOrNull()
                    ?: pricePerLiter?.let { (it * litersValue!!).toMoneyInput().toDecimalOrNull() }

                if (existing == null) {
                    // Если пользователь запросил новый отсчёт расхода — точкой отсчёта
                    // становится эта заправка. Запрос снимаем после записи: сбой вставки его терял
                    val isResetPoint = carRepository.isFuelResetPending(carId)
                    refuelingRepository.insertRefueling(
                        Refueling(
                            carId = carId,
                            date = _date.value,
                            mileage = mileageValue!!,
                            liters = litersValue!!,
                            fuelType = _fuelType.value,
                            pricePerLiter = pricePerLiter,
                            totalCost = totalCost,
                            stationName = _stationName.value.ifEmpty { null },
                            isConsumptionResetPoint = isResetPoint,
                            // Учёт полного бака выключен — отметки нет: включат позже, и эта
                            // заправка честно будет «не до полного»
                            isFullTank = fullTankTracking.value && _isFullTank.value,
                            fuelDistanceKm = fuelDistanceValue,
                            additiveName = additive.savedName,
                            additiveCost = additive.savedCost,
                            adBlueLiters = adBlue.savedLiters,
                            adBlueCost = adBlue.savedCost,
                            notes = _notes.value.ifEmpty { null },
                            createdAt = currentTime,
                            updatedAt = currentTime
                        )
                    )
                    if (isResetPoint) carRepository.setFuelResetPending(carId, false)
                } else {
                    // copy сохраняет исходный createdAt: @Update перезаписывает строку целиком
                    refuelingRepository.updateRefueling(
                        existing.copy(
                            date = _date.value,
                            mileage = mileageValue!!,
                            liters = litersValue!!,
                            fuelType = _fuelType.value,
                            pricePerLiter = pricePerLiter,
                            totalCost = totalCost,
                            stationName = _stationName.value.ifEmpty { null },
                            // Поля нет в форме без ГБО — тогда сохранённое значение не трогаем
                            fuelDistanceKm = if (hasGas) fuelDistanceValue else existing.fuelDistanceKm,
                            additiveName = additive.savedName,
                            additiveCost = additive.savedCost,
                            adBlueLiters = adBlue.savedLiters,
                            adBlueCost = adBlue.savedCost,
                            // Переключателя нет в форме, когда учёт выключен, — тогда не трогаем
                            isFullTank = if (fullTankTracking.value) _isFullTank.value else existing.isFullTank,
                            notes = _notes.value.ifEmpty { null },
                            updatedAt = currentTime
                        )
                    )
                }

                // Обновляем пробег автомобиля до максимального. Берём разобранное значение:
                // toInt() по сырому вводу падал на «80 000», уже прошедшем проверку
                // Уменьшили пробег заправки — пробег машины пересчитывается, а не только растёт
                carRepository.updateCarMileageAfterEdit(carId, existing?.mileage, mileageValue!!)
                
                // Уведомляем о изменении данных
                dataChangeNotifier.notifyDataChanged()
                
                _isSaved.value = true
            } catch (e: Exception) {
                _saveError.value = e.toUiText(R.string.error_save_failed)
            }
        }
    }
}
