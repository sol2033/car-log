package com.carlog.presentation.screens.car

import com.carlog.util.FormEdits
import com.carlog.domain.model.CarOptions
import com.carlog.util.toDecimalInput
import com.carlog.util.existingFiles
import com.carlog.util.restoredDraft
import com.carlog.util.keepDraft
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.repository.CarRepository
import com.carlog.domain.model.Car
import com.carlog.presentation.screens.cardetail.LowerMileageConfirmation
import com.carlog.domain.model.CarFormRules
import com.carlog.domain.model.OilConsumptionCalculator
import com.carlog.presentation.components.orphanPhotosToDelete
import com.carlog.util.Attachments
import com.carlog.util.FileHelper
import com.carlog.util.FormSave
import com.carlog.domain.model.BreakdownFormRules
import com.carlog.util.toDecimalOrNull
import com.carlog.util.toMileageOrNull
import com.carlog.util.toMoneyInput
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.carlog.R
import com.carlog.util.UiText
import com.carlog.util.toUiText

data class AddCarState(
    val carId: Long? = null,
    // Исходная запись при редактировании: сохраняем через copy (правило 1), иначе всё,
    // чего нет в форме (например, запрос нового отсчёта расхода), ушло бы в дефолт
    val original: Car? = null,
    val brand: String = "",
    val model: String = "",
    val year: String = "",
    val color: String = "",
    val licensePlate: String = "",
    val vin: String = "",
    val engineModel: String = "",
    val engineVolume: String = "",
    val transmissionType: String = "",
    val driveType: String = "",
    val bodyType: String = "",
    val fuelType: String = "Бензин",
    val hasGasEquipment: Boolean = false,
    val gasType: String? = null,
    // Бак, л (у электро — батарея, кВт·ч) и газовый баллон: для пробега на баке
    val tankVolume: String = "",
    val gasTankVolume: String = "",
    // Объём между MIN и MAX щупа (для расхода масла) и «не знаю» — подставится 1 л
    val oilDipstickVolume: String = "",
    val oilDipstickVolumeUnknown: Boolean = false,
    val oilConsumptionEnabled: Boolean = true,
    val currentMileage: String = "",
    val purchaseMileage: String = "",
    val purchaseDate: String = "",
    val purchaseDateMillis: Long? = null,
    // Цена покупки, ₽ — необязательная, нужна для «расходы в % от стоимости машины»
    val purchasePrice: String = "",
    val photosPaths: List<String> = emptyList(),
    val mainPhotoPath: String? = null,
    val notes: String = "",
    /**
     * Все фото, прошедшие через экран: исходные плюс выбранные в этот заход. Файл копируется
     * в хранилище сразу при выборе, поэтому без такого учёта снимок, выбранный и затем
     * отменённый, оставался бы в хранилище навсегда — и попадал бы в каждый бэкап.
     */
    val touchedPhotos: Set<String> = emptySet(),
    /** Фото, на которые ссылается сохранённая запись: при отмене они должны уцелеть */
    val originalPhotos: Set<String> = emptySet(),

    val brandError: UiText? = null,
    val modelError: UiText? = null,
    val yearError: UiText? = null,
    val fuelTypeError: UiText? = null,
    val mileageError: UiText? = null,
    val purchaseDateError: UiText? = null,
    val purchaseMileageError: UiText? = null,
    val purchasePriceError: UiText? = null,
    val tankVolumeError: UiText? = null,
    val gasTankVolumeError: UiText? = null,
    val gasTypeError: UiText? = null,
    val oilDipstickVolumeError: UiText? = null,
    val engineVolumeError: UiText? = null,
    
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    /**
     * Пробег в карточке уменьшили — ждём подтверждения, как в ручном обновлении пробега
     * на экране машины (§3.2). Раньше форма сохраняла меньшее значение молча, и при следующем
     * запуске синхронизация возвращала прежний максимум по записям.
     */
    val lowerMileageConfirmation: LowerMileageConfirmation? = null,
    val error: UiText? = null
) : java.io.Serializable {
    /** Показывать ли в форме объём масляного щупа */
    val showsOilDipstick: Boolean
        get() = oilConsumptionEnabled && fuelType != "Электро"
}

@HiltViewModel
class AddCarViewModel @Inject constructor(
    private val carRepository: CarRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    private val appPreferences: AppPreferences,
    savedStateHandle: SavedStateHandle
) : ViewModel() {
    
    private val _state = MutableStateFlow(AddCarState())
    val state: StateFlow<AddCarState> = _state.asStateFlow()
    
    /** Есть ли что терять при выходе из формы */
    val edits: FormEdits

    init {
        val carId = savedStateHandle.get<Long>("carId")
        val editedId = carId?.takeIf { it != -1L }
        val draft = savedStateHandle.restoredDraft<AddCarState>()
        edits = savedStateHandle.keepDraft(::typedIn) {
            _state.value.takeIf { !it.isSaving && !it.isSaved && it.carId == editedId }
                ?.copy(isLoading = false, lowerMileageConfirmation = null, error = null)
        }
        if (draft != null) {
            val photos = draft.photosPaths.existingFiles(draft.originalPhotos)
            _state.value = draft.copy(
                photosPaths = photos,
                mainPhotoPath = draft.mainPhotoPath?.let { Attachments.nextMainPhoto(photos, it) }
            )
        } else if (carId != null && carId != -1L) {
            loadCar(carId)
        }
        viewModelScope.launch {
            appPreferences.oilConsumptionEnabled.collect { enabled ->
                _state.value = _state.value.copy(oilConsumptionEnabled = enabled)
            }
        }
    }
    
    private fun loadCar(carId: Long) {
        viewModelScope.launch {
            try {
                _state.value = _state.value.copy(isLoading = true, error = null)
                
                // Один раз, а не подпиской: любое обновление машины (в том числе наше же
                // сохранение) пересобирало форму и сбрасывало введённое и признак «сохранено»
                val car = carRepository.getCarById(carId).firstOrNull()
                if (car != null) {
                    _state.value = AddCarState(
                        carId = car.id,
                        original = car,
                        brand = car.brand,
                        model = car.model,
                        year = car.year?.toString() ?: "",
                        color = car.color ?: "",
                        licensePlate = car.licensePlate ?: "",
                        vin = car.vin ?: "",
                        engineModel = car.engineModel ?: "",
                        engineVolume = car.engineVolume?.toDecimalInput() ?: "",
                        transmissionType = car.transmissionType ?: "",
                        driveType = car.driveType ?: "",
                        bodyType = car.bodyType ?: "",
                        fuelType = car.fuelType,
                        hasGasEquipment = car.hasGasEquipment && car.fuelType != CarOptions.ELECTRIC,
                        gasType = car.gasType.takeIf { car.fuelType != CarOptions.ELECTRIC },
                        tankVolume = car.tankVolume?.let(::formatVolume) ?: "",
                        gasTankVolume = car.gasTankVolume?.let(::formatVolume) ?: "",
                        oilDipstickVolume = car.oilDipstickVolume
                            ?.takeIf { !car.oilDipstickVolumeIsGuess }?.let(::formatVolume) ?: "",
                        oilDipstickVolumeUnknown = car.oilDipstickVolumeIsGuess,
                        oilConsumptionEnabled = _state.value.oilConsumptionEnabled,
                        currentMileage = car.currentMileage.toString(),
                        purchaseMileage = car.purchaseMileage?.toString() ?: "",
                        purchaseDate = car.purchaseDate?.let {
                            val calendar = java.util.Calendar.getInstance()
                            calendar.timeInMillis = it
                            String.format("%02d.%02d.%04d",
                                calendar.get(java.util.Calendar.DAY_OF_MONTH),
                                calendar.get(java.util.Calendar.MONTH) + 1,
                                calendar.get(java.util.Calendar.YEAR)
                            )
                        } ?: "",
                        purchaseDateMillis = car.purchaseDate,
                        purchasePrice = car.purchasePrice?.toMoneyInput() ?: "",
                        photosPaths = car.photosPaths ?: emptyList(),
                        mainPhotoPath = car.mainPhotoPath,
                        touchedPhotos = (car.photosPaths ?: emptyList()).toSet(),
                        originalPhotos = (car.photosPaths ?: emptyList()).toSet(),
                        notes = car.notes ?: "",
                        isLoading = false
                    )
                } else {
                    _state.value = _state.value.copy(
                        isLoading = false,
                        error = UiText(R.string.error_car_not_found)
                    )
                }
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isLoading = false,
                    error = e.toUiText(R.string.error_loading)
                )
            }
        }
    }
    
    fun updateBrand(brand: String) {
        _state.value = _state.value.copy(
            brand = brand,
            brandError = if (brand.isNotBlank()) null else _state.value.brandError
        )
    }
    
    fun updateModel(model: String) {
        _state.value = _state.value.copy(
            model = model,
            modelError = if (model.isNotBlank()) null else _state.value.modelError
        )
    }
    
    fun updateYear(year: String) {
        _state.value = _state.value.copy(year = year, yearError = null)
    }
    
    fun updateColor(color: String) {
        _state.value = _state.value.copy(color = color)
    }
    
    fun updateLicensePlate(licensePlate: String) {
        _state.value = _state.value.copy(licensePlate = licensePlate)
    }
    
    fun updateVin(vin: String) {
        _state.value = _state.value.copy(vin = vin)
    }
    
    fun updateEngineModel(engineModel: String) {
        _state.value = _state.value.copy(engineModel = engineModel)
    }
    
    fun updateEngineVolume(engineVolume: String) {
        _state.value = _state.value.copy(engineVolume = engineVolume, engineVolumeError = null)
    }
    
    fun updateTransmissionType(transmissionType: String) {
        _state.value = _state.value.copy(transmissionType = transmissionType)
    }
    
    fun updateDriveType(driveType: String) {
        _state.value = _state.value.copy(driveType = driveType)
    }
    
    fun updateBodyType(bodyType: String) {
        _state.value = _state.value.copy(bodyType = bodyType)
    }
    
    fun updateFuelType(fuelType: String) {
        _state.value = _state.value.copy(
            fuelType = fuelType,
            fuelTypeError = if (fuelType.isNotBlank()) null else _state.value.fuelTypeError
        )
        // Газа у электромобиля нет, а переключатель у него скрыт
        if (fuelType == CarOptions.ELECTRIC) updateHasGasEquipment(false)
    }
    
    fun updateHasGasEquipment(hasGas: Boolean) {
        _state.value = _state.value.copy(
            hasGasEquipment = hasGas,
            gasType = if (!hasGas) null else _state.value.gasType // Сбрасываем тип газа если убрали ГБО
        )
    }
    
    fun updateGasType(gasType: String) {
        _state.value = _state.value.copy(gasType = gasType, gasTypeError = null)
    }
    
    fun updateTankVolume(volume: String) {
        _state.value = _state.value.copy(tankVolume = volume, tankVolumeError = null)
    }

    fun updateGasTankVolume(volume: String) {
        _state.value = _state.value.copy(gasTankVolume = volume, gasTankVolumeError = null)
    }

    fun updateOilDipstickVolume(volume: String) {
        _state.value = _state.value.copy(oilDipstickVolume = volume, oilDipstickVolumeError = null)
    }

    fun updateOilDipstickVolumeUnknown(unknown: Boolean) {
        _state.value = _state.value.copy(oilDipstickVolumeUnknown = unknown, oilDipstickVolumeError = null)
    }

    fun updateCurrentMileage(mileage: String) {
        _state.value = _state.value.copy(
            currentMileage = mileage,
            mileageError = if (mileage.isNotBlank()) null else _state.value.mileageError
        )
    }
    
    fun updatePurchaseMileage(mileage: String) {
        _state.value = _state.value.copy(purchaseMileage = mileage, purchaseMileageError = null)
    }
    
    fun updatePurchasePrice(price: String) {
        _state.value = _state.value.copy(purchasePrice = price, purchasePriceError = null)
    }

    fun updatePurchaseDate(dateMillis: Long?) {
        val dateString = dateMillis?.let {
            val calendar = java.util.Calendar.getInstance()
            calendar.timeInMillis = it
            String.format("%02d.%02d.%04d",
                calendar.get(java.util.Calendar.DAY_OF_MONTH),
                calendar.get(java.util.Calendar.MONTH) + 1,
                calendar.get(java.util.Calendar.YEAR)
            )
        } ?: ""
        _state.value = _state.value.copy(
            purchaseDate = dateString,
            purchaseDateMillis = dateMillis,
            purchaseDateError = null
        )
    }
    
    fun addPhoto(photoPath: String) {
        val currentPaths = _state.value.photosPaths + photoPath
        _state.value = _state.value.copy(
            photosPaths = currentPaths,
            // Основным становится первая картинка: PDF нечем показать ни в списке машин,
            // ни в шапке карточки
            mainPhotoPath = Attachments.nextMainPhoto(currentPaths, _state.value.mainPhotoPath),
            touchedPhotos = _state.value.touchedPhotos + photoPath
        )
    }
    
    fun removePhoto(photoPath: String) {
        // Файл не удаляем здесь: при отмене редактирования запись в БД осталась бы
        // со ссылкой на уже удалённый снимок. Ненужные файлы чистятся одним местом —
        // при сохранении и в onCleared, по разнице «затронутые минус нужные»
        val currentPaths = _state.value.photosPaths - photoPath

        _state.value = _state.value.copy(
            photosPaths = currentPaths,
            // Удалили основное — берём следующую картинку, документ обложкой стать не может
            mainPhotoPath = Attachments.nextMainPhoto(currentPaths, _state.value.mainPhotoPath)
        )
    }
    
    /** Обложка автомобиля. PDF сюда не попадает: нажатие на документ его открывает, а не выбирает */
    fun setMainPhoto(photoPath: String) {
        if (Attachments.isPdf(photoPath)) return
        _state.value = _state.value.copy(mainPhotoPath = photoPath)
    }
    
    fun updateNotes(notes: String) {
        _state.value = _state.value.copy(notes = notes)
    }
    
    /** Уменьшение пробега подтверждено: записи с большим пробегом прижимаются к новому */
    fun confirmLowerMileage() {
        if (_state.value.lowerMileageConfirmation == null) return
        saveCar(lowerMileageConfirmed = true)
    }

    fun dismissLowerMileageConfirmation() {
        _state.value = _state.value.copy(lowerMileageConfirmation = null)
    }

    fun saveCar(lowerMileageConfirmed: Boolean = false) {
        val currentState = _state.value

        // Второе нажатие до того, как кнопка погасла (или пока экран закрывается), запускало
        // второе сохранение — у новой машины появлялся дубликат (1.5.0)
        if (currentState.isSaving || currentState.isSaved) return
        
        // Validation
        val brandError = if (currentState.brand.isBlank()) UiText(R.string.error_required_field) else null
        val modelError = if (currentState.model.isBlank()) UiText(R.string.error_required_field) else null
        val yearError = CarFormRules.yearError(currentState.year)
        val fuelTypeError = if (currentState.fuelType.isBlank()) UiText(R.string.error_required_field) else null
        val mileageError = BreakdownFormRules.mileageError(currentState.currentMileage)
        val purchaseDateError = if (currentState.purchaseDateMillis == null) UiText(R.string.error_required_field) else null
        // Пробег покупки уходил в toIntOrNull и при нечисловом значении молча становился
        // null — а без него статистика не может считать средний пробег в день
        val purchaseMileageError = BreakdownFormRules.mileageError(currentState.purchaseMileage)
            ?: CarFormRules.purchaseMileageError(currentState.purchaseMileage, currentState.currentMileage)
        // Объём обязателен только для новой машины: у заведённых до 1.4.0 его нет,
        // и статистика сама попросит его указать
        val isNewCar = currentState.carId == null
        val tankVolumeError = CarFormRules.volumeError(currentState.tankVolume, required = isNewCar)
        // Без типа газа в форме заправки газа не будет вовсе
        val gasTypeError = if (currentState.hasGasEquipment && currentState.gasType.isNullOrBlank()) {
            UiText(R.string.error_required_field)
        } else null
        val gasTankVolumeError = if (currentState.hasGasEquipment) {
            CarFormRules.volumeError(currentState.gasTankVolume, required = isNewCar)
        } else null
        // Поля щупа у электромобиля и при выключенном учёте масла нет — ошибку было бы не увидеть
        val oilDipstickVolumeError = if (
            currentState.oilDipstickVolumeUnknown || !currentState.showsOilDipstick
        ) null
            else CarFormRules.volumeError(currentState.oilDipstickVolume, required = false)
        // Объём двигателя разбирался через toDoubleOrNull: «1,6» с русской раскладки молча
        // сохранялся как «не указан», а при правке машины стирал уже записанный объём
        val engineVolumeError = CarFormRules.volumeError(currentState.engineVolume, required = false)
        val purchasePriceError = CarFormRules.purchasePriceError(currentState.purchasePrice)

        if (brandError != null || modelError != null || yearError != null || fuelTypeError != null || mileageError != null || purchaseDateError != null || purchaseMileageError != null ||
            tankVolumeError != null || gasTankVolumeError != null || gasTypeError != null || oilDipstickVolumeError != null ||
            engineVolumeError != null || purchasePriceError != null) {
            _state.value = currentState.copy(
                brandError = brandError,
                modelError = modelError,
                yearError = yearError,
                fuelTypeError = fuelTypeError,
                mileageError = mileageError,
                purchaseDateError = purchaseDateError,
                purchaseMileageError = purchaseMileageError,
                tankVolumeError = tankVolumeError,
                gasTankVolumeError = gasTankVolumeError,
                gasTypeError = gasTypeError,
                oilDipstickVolumeError = oilDipstickVolumeError,
                engineVolumeError = engineVolumeError,
                purchasePriceError = purchasePriceError
            )
            return
        }
        
        // Запись ещё не догрузилась — сохранять нельзя (правило 1)
        if (currentState.carId != null && currentState.original == null) return

        val newMileage = currentState.currentMileage.toMileageOrNull() ?: 0
        val originalCar = currentState.original
        val lowersMileage = originalCar != null && newMileage < originalCar.currentMileage
        if (lowersMileage && !lowerMileageConfirmed) {
            _state.value = currentState.copy(isSaving = true, error = null)
            viewModelScope.launch {
                try {
                    _state.value = _state.value.copy(
                        isSaving = false,
                        lowerMileageConfirmation = LowerMileageConfirmation(
                            carId = originalCar!!.id,
                            newMileage = newMileage,
                            currentMileage = originalCar.currentMileage,
                            maxRecordedMileage = carRepository.getMaxRecordedMileage(originalCar.id),
                            affectedRecordsCount = carRepository.getRecordsCountAboveMileage(originalCar.id, newMileage)
                        )
                    )
                } catch (e: Exception) {
                    _state.value = _state.value.copy(isSaving = false, error = e.toUiText(R.string.error_save_failed))
                }
            }
            return
        }

        // Флаг ставится до запуска корутины: внутри неё он появлялся бы с задержкой диспетчера
        _state.value = currentState.copy(isSaving = true, error = null, lowerMileageConfirmation = null)
        formSave.launch(viewModelScope) {
            try {
                
                val currentTime = System.currentTimeMillis()
                val currentMileage = currentState.currentMileage.toMileageOrNull() ?: 0
                val purchaseMileage = currentState.purchaseMileage.toMileageOrNull()
                val tankVolume = currentState.tankVolume.toDecimalOrNull()
                // Без ГБО баллона нет — не храним забытое значение
                val gasTankVolume = if (currentState.hasGasEquipment) {
                    currentState.gasTankVolume.toDecimalOrNull()
                } else null
                // «Не знаю» — 1 л с пометкой: расход по щупу тогда считается с погрешностью
                val oilDipstickVolume = if (currentState.oilDipstickVolumeUnknown) {
                    OilConsumptionCalculator.DEFAULT_DIPSTICK_VOLUME
                } else currentState.oilDipstickVolume.toDecimalOrNull()
                val oilDipstickVolumeIsGuess = currentState.oilDipstickVolumeUnknown
                
                val original = currentState.original
                if (original != null) {
                    // copy, а не новая сущность: поля вне формы (fuelResetPending,
                    // createdAt — по нему считается возраст авто) должны уцелеть
                    val car = original.copy(
                        brand = currentState.brand,
                        model = currentState.model,
                        year = currentState.year.trim().toIntOrNull(),
                        color = currentState.color.ifBlank { null },
                        licensePlate = currentState.licensePlate.ifBlank { null },
                        vin = currentState.vin.ifBlank { null },
                        engineModel = currentState.engineModel.ifBlank { null },
                        engineVolume = currentState.engineVolume.toDecimalOrNull(),
                        transmissionType = currentState.transmissionType.ifBlank { null },
                        driveType = currentState.driveType.ifBlank { null },
                        bodyType = currentState.bodyType.ifBlank { null },
                        fuelType = currentState.fuelType,
                        hasGasEquipment = currentState.hasGasEquipment,
                        gasType = currentState.gasType,
                        tankVolume = tankVolume,
                        gasTankVolume = gasTankVolume,
                        oilDipstickVolume = oilDipstickVolume,
                        oilDipstickVolumeIsGuess = oilDipstickVolumeIsGuess,
                        currentMileage = currentMileage,
                        purchaseMileage = purchaseMileage,
                        purchaseDate = currentState.purchaseDateMillis,
                        purchasePrice = currentState.purchasePrice.toDecimalOrNull(),
                        mainPhotoPath = currentState.mainPhotoPath,
                        photosPaths = currentState.photosPaths.ifEmpty { null },
                        notes = currentState.notes.ifBlank { null },
                        updatedAt = currentTime
                    )
                    if (lowersMileage) {
                        // Пробег — максимум по записям: без «прижатия» записей синхронизация
                        // при следующем запуске вернула бы прежнее значение
                        carRepository.updateCarLoweringMileage(car)
                    } else {
                        carRepository.updateCar(car)
                    }
                } else {
                    // Insert new car
                    val car = Car(
                        brand = currentState.brand,
                        model = currentState.model,
                        year = currentState.year.trim().toIntOrNull(),
                        color = currentState.color.ifBlank { null },
                        licensePlate = currentState.licensePlate.ifBlank { null },
                        vin = currentState.vin.ifBlank { null },
                        engineModel = currentState.engineModel.ifBlank { null },
                        engineVolume = currentState.engineVolume.toDecimalOrNull(),
                        transmissionType = currentState.transmissionType.ifBlank { null },
                        driveType = currentState.driveType.ifBlank { null },
                        bodyType = currentState.bodyType.ifBlank { null },
                        fuelType = currentState.fuelType,
                        hasGasEquipment = currentState.hasGasEquipment,
                        gasType = currentState.gasType,
                        tankVolume = tankVolume,
                        gasTankVolume = gasTankVolume,
                        oilDipstickVolume = oilDipstickVolume,
                        oilDipstickVolumeIsGuess = oilDipstickVolumeIsGuess,
                        currentMileage = currentMileage,
                        purchaseMileage = purchaseMileage,
                        purchaseDate = currentState.purchaseDateMillis,
                        purchasePrice = currentState.purchasePrice.toDecimalOrNull(),
                        mainPhotoPath = currentState.mainPhotoPath,
                        photosPaths = currentState.photosPaths.ifEmpty { null },
                        notes = currentState.notes.ifBlank { null },
                        createdAt = currentTime,
                        updatedAt = currentTime
                    )
                    carRepository.insertCar(car)
                }

                // Уведомляем об изменении данных для авто-бэкапа
                dataChangeNotifier.notifyDataChanged()

                // Снимки, не попавшие в итоговую запись (добавили и убрали, либо убрали
                // существующий) — иначе они остались бы в хранилище навсегда
                FileHelper.deleteFiles(
                    orphanPhotosToDelete(
                        currentState.touchedPhotos,
                        currentState.photosPaths.toSet()
                    )
                )

                // Текущее состояние, а не снимок: в снимке мог остаться диалог подтверждения
                _state.value = _state.value.copy(
                    isSaving = false,
                    isSaved = true,
                    lowerMileageConfirmation = null
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isSaving = false,
                    lowerMileageConfirmation = null,
                    error = e.toUiText(R.string.error_save_failed)
                )
            }
        }
    }

    /** Сохранение доводится до конца и после ухода с экрана — см. [FormSave] */
    private val formSave = FormSave { deleteUnsavedFiles() }

    private fun deleteUnsavedFiles() {
        // Ушли, не сохранив: снимки, выбранные в этот заход, никому не принадлежат.
        // Эталон при отмене — исходный набор записи, а не то, что осталось в форме,
        // поэтому убранное, но сохранённое в БД фото уцелеет
        val current = _state.value
        if (!current.isSaved) {
            FileHelper.deleteFiles(
                orphanPhotosToDelete(current.touchedPhotos, current.originalPhotos)
            )
        }
    }

    override fun onCleared() {
        formSave.onCleared()
        super.onCleared()
    }
}

/** 50.0 → «50», 42.5 → «42.5»: без хвостового «.0» в поле формы */
private fun formatVolume(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

/** Введённое человеком — без ошибок и служебных полей, см. [FormEdits] */
private fun typedIn(state: AddCarState) = state.copy(
    brandError = null,
    modelError = null,
    yearError = null,
    fuelTypeError = null,
    mileageError = null,
    purchaseDateError = null,
    purchaseMileageError = null,
    purchasePriceError = null,
    tankVolumeError = null,
    gasTankVolumeError = null,
    gasTypeError = null,
    oilDipstickVolumeError = null,
    engineVolumeError = null,
    touchedPhotos = emptySet()
)
