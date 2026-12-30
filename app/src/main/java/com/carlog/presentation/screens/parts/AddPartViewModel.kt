package com.carlog.presentation.screens.parts

import com.carlog.util.FormEdits
import com.carlog.util.toMoneyInput
import com.carlog.util.existingFiles
import com.carlog.util.restoredDraft
import com.carlog.util.keepDraft
import com.carlog.util.moneyInputError
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.NameSuggestionRepository
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.PartRepository
import com.carlog.domain.model.Part
import com.carlog.domain.model.PartBreakSplit
import com.carlog.domain.model.QuantityPriceInput
import com.carlog.presentation.components.orphanPhotosToDelete
import com.carlog.util.FileHelper
import com.carlog.util.FormSave
import com.carlog.domain.model.BreakdownFormRules
import com.carlog.util.toDecimalOrNull
import com.carlog.util.toMileageOrNull
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.carlog.R
import com.carlog.util.UiText
import com.carlog.util.toUiText

data class AddPartState(
    val carId: Long = 0,
    val partId: Long? = null,
    val name: String = "",
    val manufacturer: String = "",
    val partNumber: String = "",
    val installDate: Long = System.currentTimeMillis(),
    val installMileage: String = "",
    val installationType: String = "Самостоятельно",
    // Количество и цена: цена может быть введена за штуку или за все, в БД — сумма
    val priceInput: QuantityPriceInput = QuantityPriceInput(),
    val servicePrice: String = "",
    val serviceName: String = "",
    val serviceAddress: String = "",
    val photosPaths: List<String> = emptyList(),
    val notes: String = "",
    // Исходная запись при редактировании: поля, которых нет в форме, берутся из неё
    val originalPart: Part? = null,
    /** Запчасть из ТО или ДТП: работа сервиса — в стоимости события, своей у неё нет (§5) */
    val isPartOfEvent: Boolean = false,
    /**
     * Все фото, прошедшие через экран: исходные плюс выбранные в этот заход. Файл копируется
     * в хранилище сразу при выборе, поэтому без такого учёта снимок, выбранный и затем
     * отменённый, оставался бы в хранилище навсегда — и попадал бы в каждый бэкап.
     */
    val touchedPhotos: Set<String> = emptySet(),
    
    val nameError: UiText? = null,
    val installMileageError: UiText? = null,
    val priceError: UiText? = null,
    val servicePriceError: UiText? = null,
    
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val error: UiText? = null
) : java.io.Serializable {
    /** Запчасть из ДТП: её метку не меняют, пока событие на месте */
    val isAccidentPart: Boolean get() = isPartOfEvent && originalPart?.installationType == "ДТП"
}

@HiltViewModel
class AddPartViewModel @Inject constructor(
    private val partRepository: PartRepository,
    private val carRepository: CarRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    private val nameSuggestionRepository: NameSuggestionRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {
    
    private val _state = MutableStateFlow(AddPartState())
    val state: StateFlow<AddPartState> = _state.asStateFlow()

    /** Подсказки к полю «Название сервиса» — сервисы из прошлых записей, см. [NameSuggestionRepository] */
    val serviceNameSuggestions: StateFlow<List<String>> = nameSuggestionRepository
        .serviceNameSuggestions(_state.map { it.serviceName }.distinctUntilChanged())
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    
    /** Есть ли что терять при выходе из формы */
    val edits: FormEdits

    init {
        val carId = savedStateHandle.get<Long>("carId") ?: 0L
        val partId = savedStateHandle.get<Long>("partId")
        
        _state.value = _state.value.copy(carId = carId)
        
        // Пробег машины подставляем только для новой запчасти: иначе асинхронная подстановка
        // может выиграть гонку у загрузки и затереть пробег установки существующей записи
        val editedId = partId?.takeIf { it != -1L }
        val draft = savedStateHandle.restoredDraft<AddPartState>()
        edits = savedStateHandle.keepDraft(::typedIn) {
            _state.value.takeIf { !it.isSaving && !it.isSaved && it.partId == editedId }
                ?.copy(isLoading = false, error = null)
        }
        if (draft != null) {
            _state.value = draft.copy(photosPaths = draft.photosPaths.existingFiles(draft.originalPart?.photosPaths.orEmpty()))
        } else if (partId != null && partId != -1L) {
            loadPart(partId)
        } else {
            viewModelScope.launch {
                val car = carRepository.getCarById(carId).firstOrNull()
                car?.let {
                    _state.value = _state.value.copy(
                        installMileage = it.currentMileage.toString()
                    )
                }
            }
        }
    }
    
    private fun loadPart(partId: Long) {
        viewModelScope.launch {
            try {
                _state.value = _state.value.copy(isLoading = true, error = null)
                
                val part = partRepository.getPartById(partId).firstOrNull()
                if (part != null) {
                    val isPartOfEvent = partRepository.isPartOfEvent(part)
                    _state.value = AddPartState(
                        carId = part.carId,
                        partId = part.id,
                        name = part.name,
                        manufacturer = part.manufacturer ?: "",
                        partNumber = part.partNumber ?: "",
                        installDate = part.installDate,
                        installMileage = part.installMileage.toString(),
                        installationType = part.installationType,
                        priceInput = QuantityPriceInput.fromSaved(part.price, part.quantity),
                        servicePrice = part.servicePrice?.toMoneyInput() ?: "",
                        serviceName = part.serviceName ?: "",
                        serviceAddress = part.serviceAddress ?: "",
                        photosPaths = part.photosPaths ?: emptyList(),
                        touchedPhotos = (part.photosPaths ?: emptyList()).toSet(),
                        notes = part.notes ?: "",
                        originalPart = part,
                        isPartOfEvent = isPartOfEvent,
                        isLoading = false
                    )
                } else {
                    _state.value = _state.value.copy(
                        isLoading = false,
                        error = UiText(R.string.error_part_not_found)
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
    
    fun updateName(name: String) {
        _state.value = _state.value.copy(
            name = name,
            nameError = if (name.isNotBlank()) null else _state.value.nameError
        )
    }
    
    fun updateManufacturer(manufacturer: String) {
        _state.value = _state.value.copy(manufacturer = manufacturer)
    }
    
    fun updatePartNumber(partNumber: String) {
        _state.value = _state.value.copy(partNumber = partNumber)
    }
    
    fun updateInstallDate(date: Long) {
        // Дата и пробег позиции — как у её события: оно вернуло бы их при следующем сохранении
        if (_state.value.isPartOfEvent) return
        _state.value = _state.value.copy(installDate = date)
    }
    
    fun updateInstallMileage(mileage: String) {
        // Дата и пробег позиции — как у её события: оно вернуло бы их при следующем сохранении
        if (_state.value.isPartOfEvent) return
        _state.value = _state.value.copy(
            installMileage = mileage,
            installMileageError = if (mileage.isNotBlank()) null else _state.value.installMileageError
        )
    }
    
    fun updateInstallationType(type: String) {
        // У запчасти из ДТП способ установки — сама метка «ДТП»: по ней её находит список запчастей
        if (_state.value.isAccidentPart) return
        // Стоимость установки видна только при «Сервис». Переключили на «Самостоятельно» —
        // сумма уходит вместе с полем: иначе она сохранялась скрытой и попадала
        // в «Услуги сервисов» статистики, хотя за установку никто не платил. Название и адрес
        // сервиса — так же: поля исчезали, а в записи оставались
        val atService = type == "Сервис"
        _state.value = _state.value.copy(
            installationType = type,
            servicePrice = if (atService) _state.value.servicePrice else "",
            serviceName = if (atService) _state.value.serviceName else "",
            serviceAddress = if (atService) _state.value.serviceAddress else "",
            servicePriceError = null
        )
    }
    
    fun updatePriceInput(input: QuantityPriceInput) {
        _state.value = _state.value.copy(
            priceInput = input,
            priceError = if (input.price.isNotBlank()) null else _state.value.priceError
        )
    }
    
    fun updateServicePrice(price: String) {
        _state.value = _state.value.copy(servicePrice = price, servicePriceError = null)
    }
    
    fun updateServiceName(name: String) {
        _state.value = _state.value.copy(serviceName = name)
    }
    
    fun updateServiceAddress(address: String) {
        _state.value = _state.value.copy(serviceAddress = address)
    }

    /**
     * Сервис выбран из подсказок: подставляем и его адрес из прошлой записи — но только
     * в пустое поле, введённый адрес не перетираем. Пока адрес ищется, пользователь мог
     * начать его набирать, поэтому пустота проверяется ещё раз перед записью.
     */
    fun pickServiceNameSuggestion(name: String) {
        updateServiceName(name)
        if (_state.value.serviceAddress.isNotBlank()) return
        viewModelScope.launch {
            val address = nameSuggestionRepository.lastServiceAddress(name) ?: return@launch
            if (_state.value.serviceAddress.isBlank() && _state.value.serviceName == name) {
                _state.value = _state.value.copy(serviceAddress = address)
            }
        }
    }
    
    fun addPhoto(photoPath: String) {
        val currentPaths = _state.value.photosPaths.toMutableList()
        currentPaths.add(photoPath)
        _state.value = _state.value.copy(
            photosPaths = currentPaths,
            touchedPhotos = _state.value.touchedPhotos + photoPath
        )
    }
    
    fun removePhoto(photoPath: String) {
        val currentPaths = _state.value.photosPaths.toMutableList()
        currentPaths.remove(photoPath)
        _state.value = _state.value.copy(photosPaths = currentPaths)
    }
    
    fun updateNotes(notes: String) {
        _state.value = _state.value.copy(notes = notes)
    }
    
    fun savePart() {
        val currentState = _state.value

        // Запись ещё не догрузилась — сохранять нельзя: обновлять нечего,
        // а вставка создала бы дубликат
        if (currentState.partId != null && currentState.originalPart == null) return
        // Второе нажатие до того, как кнопка погасла (или пока экран закрывается),
        // запускало второе сохранение — у новой записи появлялся дубликат
        if (currentState.isSaving || currentState.isSaved) return

        // Validation
        val nameError = if (currentState.name.isBlank()) UiText(R.string.error_required_field) else null
        // Сломаться раньше, чем поставлена, запчасть не может: в окне поломки это уже проверяется.
        // У позиции события пробег в этой форме не исправить — не держим из-за него остальную правку
        val brokenAt = currentState.originalPart
            ?.takeIf { it.isBroken && !currentState.isPartOfEvent }?.breakdownMileage
        val installMileageError = BreakdownFormRules.mileageError(currentState.installMileage)
            ?: brokenAt?.takeIf { (currentState.installMileage.toMileageOrNull() ?: 0) > it }
                ?.let { UiText(R.string.error_install_mileage_above_breakdown, it) }
        // Цена уходила в toDouble() — на русской раскладке «1250,50» роняло сохранение
        val priceError = when {
            currentState.priceInput.price.isBlank() -> UiText(R.string.error_required_field)
            currentState.priceInput.total == null -> UiText(R.string.error_cost_number)
            // Отрицательная цена уменьшала расходы в статистике
            else -> moneyInputError(currentState.priceInput.price)
        }
        
        // Стоимость установки необязательна, но введённый мусор раньше молча становился «не указано»
        val servicePriceError = if (currentState.installationType == "Сервис" && !currentState.isPartOfEvent) {
            moneyInputError(currentState.servicePrice)
        } else null

        if (nameError != null || installMileageError != null || priceError != null || servicePriceError != null) {
            _state.value = currentState.copy(
                nameError = nameError,
                installMileageError = installMileageError,
                priceError = priceError,
                servicePriceError = servicePriceError
            )
            return
        }
        
        // Флаг ставится до запуска корутины: внутри неё он появлялся бы с задержкой диспетчера
        _state.value = currentState.copy(isSaving = true, error = null)
        formSave.launch(viewModelScope) {
            try {
                val currentTime = System.currentTimeMillis()
                val installMileage = currentState.installMileage.toMileageOrNull() ?: 0
                val price = currentState.priceInput.total ?: 0.0
                val quantity = currentState.priceInput.quantity
                val servicePriceValue = currentState.servicePrice.toDecimalOrNull()
                
                val original = currentState.originalPart
                if (currentState.partId != null && original != null) {
                    // Обновляем существующую запись через copy: поля, которых нет в форме
                    // (статус поломки, пройденный ресурс, тип обслуживания, createdAt),
                    // должны сохраниться — раньше они собирались заново и обнулялись,
                    // из-за чего редактирование «оживляло» сломанную запчасть
                    val part = original.copy(
                        carId = currentState.carId,
                        name = currentState.name,
                        manufacturer = currentState.manufacturer.ifBlank { null },
                        partNumber = currentState.partNumber.ifBlank { null },
                        installDate = currentState.installDate,
                        installMileage = installMileage,
                        installationType = currentState.installationType,
                        price = price,
                        quantity = quantity,
                        // У запчасти события поля нет — введённое раньше остаётся как было
                        servicePrice = if (currentState.isPartOfEvent) original.servicePrice else servicePriceValue,
                        serviceName = currentState.serviceName.ifBlank { null },
                        serviceAddress = currentState.serviceAddress.ifBlank { null },
                        photosPaths = currentState.photosPaths.ifEmpty { null },
                        notes = currentState.notes.ifBlank { null },
                        // Пройденный ресурс зависит от пробега установки — пересчитываем
                        mileageDriven = PartBreakSplit.drivenMileage(installMileage, original.breakdownMileage),
                        updatedAt = currentTime
                    )
                    partRepository.updatePartFromCard(part)
                } else {
                    // Insert new part
                    val part = Part(
                        carId = currentState.carId,
                        name = currentState.name,
                        manufacturer = currentState.manufacturer.ifBlank { null },
                        partNumber = currentState.partNumber.ifBlank { null },
                        installDate = currentState.installDate,
                        installMileage = installMileage,
                        installationType = currentState.installationType,
                        price = price,
                        quantity = quantity,
                        servicePrice = servicePriceValue,
                        serviceName = currentState.serviceName.ifBlank { null },
                        serviceAddress = currentState.serviceAddress.ifBlank { null },
                        photosPaths = currentState.photosPaths.ifEmpty { null },
                        notes = currentState.notes.ifBlank { null },
                        createdAt = currentTime,
                        updatedAt = currentTime
                    )
                    partRepository.insertPart(part)
                }
                
                // Обновляем пробег автомобиля до максимального
                carRepository.updateCarMileageAfterEdit(
                    currentState.carId, currentState.originalPart?.installMileage, installMileage
                )

                // Уведомляем об изменении данных для авто-бэкапа
                dataChangeNotifier.notifyDataChanged()
                
                // Файлы, выбранные на экране, но не попавшие в итоговую запись
                // (добавили и тут же убрали) — иначе они остались бы навсегда
                FileHelper.deleteFiles(
                    orphanPhotosToDelete(
                        currentState.touchedPhotos,
                        currentState.photosPaths.toSet()
                    )
                )

                // Снимок currentState сделан до сохранения: набранное за это время
                // он бы откатил, а поля ввода во время сохранения не блокируются
                _state.value = _state.value.copy(
                    isSaving = false,
                    isSaved = true
                )
            } catch (e: Exception) {
                // Сообщения у исключения может не быть — экран замирал молча
                _state.value = _state.value.copy(
                    isSaving = false,
                    error = e.toUiText(R.string.error_save_failed)
                )
            }
        }
    }

    /** Сохранение доводится до конца и после ухода с экрана — см. [FormSave] */
    private val formSave = FormSave { deleteUnsavedFiles() }

    private fun deleteUnsavedFiles() {
        // Ушли, не сохранив: снимки, выбранные в этот заход, никому не принадлежат.
        // Фото, на которые ссылается запись в БД, не трогаем — при отмене «эталоном»
        // считается исходный набор, а не то, что осталось в форме
        val current = _state.value
        if (!current.isSaved) {
            FileHelper.deleteFiles(
                orphanPhotosToDelete(
                    current.touchedPhotos,
                    (current.originalPart?.photosPaths ?: emptyList()).toSet()
                )
            )
        }
    }

    override fun onCleared() {
        formSave.onCleared()
        super.onCleared()
    }
}

/** Введённое человеком — без ошибок и служебных полей, см. [FormEdits] */
private fun typedIn(state: AddPartState) = state.copy(
    nameError = null,
    installMileageError = null,
    priceError = null,
    servicePriceError = null,
    touchedPhotos = emptySet()
)
