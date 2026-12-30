package com.carlog.presentation.screens.documents

import com.carlog.util.FormEdits
import com.carlog.util.toMoneyInput
import com.carlog.util.isFileInPlace
import com.carlog.util.restoredDraft
import com.carlog.util.keepDraft
import com.carlog.util.DraftFields
import kotlinx.coroutines.CancellationException
import com.carlog.util.toDecimalOrNull
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.CarDocumentRepository
import com.carlog.domain.model.CarDocument
import com.carlog.domain.model.DocumentTypes
import com.carlog.util.DateUtils
import com.carlog.util.FileHelper
import com.carlog.util.FormSave
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.carlog.R
import com.carlog.util.UiText
import com.carlog.util.toUiText

/**
 * ViewModel для добавления/редактирования/продления документа.
 *
 * Режимы (по аргументам навигации):
 * - documentId == null, renewFromId == null — создание нового;
 * - documentId != null — редактирование существующего;
 * - renewFromId != null — продление: форма предзаполняется старым документом,
 *   при сохранении старый деактивируется, создаётся новый активный.
 */
@HiltViewModel
class AddDocumentViewModel @Inject constructor(
    private val documentRepository: CarDocumentRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L
    private val documentId: Long? = savedStateHandle.get<String>("documentId")?.toLongOrNull()
    private val renewFromId: Long? = savedStateHandle.get<String>("renewFromId")?.toLongOrNull()
    private val prefilledType: String? = savedStateHandle.get<String>("type")

    val isEditMode: Boolean get() = documentId != null
    val isRenewMode: Boolean get() = renewFromId != null

    private val _document = MutableStateFlow<CarDocument?>(null)

    /** Документ, который продлеваем (для деактивации при сохранении) */
    private var renewSource: CarDocument? = null

    // === Поля формы ===

    private val _type = MutableStateFlow(prefilledType ?: DocumentTypes.OSAGO)
    val type: StateFlow<String> = _type.asStateFlow()

    private val _customName = MutableStateFlow("")
    val customName: StateFlow<String> = _customName.asStateFlow()

    private val _number = MutableStateFlow("")
    val number: StateFlow<String> = _number.asStateFlow()

    private val _organization = MutableStateFlow("")
    val organization: StateFlow<String> = _organization.asStateFlow()

    private val _startDate = MutableStateFlow<Long?>(null)
    val startDate: StateFlow<Long?> = _startDate.asStateFlow()

    private val _expiryDate = MutableStateFlow<Long?>(null)
    val expiryDate: StateFlow<Long?> = _expiryDate.asStateFlow()

    private val _cost = MutableStateFlow("")
    val cost: StateFlow<String> = _cost.asStateFlow()

    private val _photoPath = MutableStateFlow<String?>(null)
    val photoPath: StateFlow<String?> = _photoPath.asStateFlow()

    private val _notes = MutableStateFlow("")
    val notes: StateFlow<String> = _notes.asStateFlow()

    // === Валидация ===

    private val _customNameError = MutableStateFlow<UiText?>(null)
    val customNameError: StateFlow<UiText?> = _customNameError.asStateFlow()

    private val _expiryDateError = MutableStateFlow<UiText?>(null)
    val expiryDateError: StateFlow<UiText?> = _expiryDateError.asStateFlow()

    private val _costError = MutableStateFlow<UiText?>(null)
    val costError: StateFlow<UiText?> = _costError.asStateFlow()

    private val _saveSuccess = MutableStateFlow(false)
    val saveSuccess: StateFlow<Boolean> = _saveSuccess.asStateFlow()

    /** Есть ли что терять при выходе из формы */
    val edits: FormEdits

    init {
        val draft = DraftFields()
            .flows(
                _document, _type, _customName, _number, _organization, _startDate, _expiryDate,
                _cost, _photoPath, _notes
            )
            .add({ renewSource }, { renewSource = it })
        val restored = draft.restore(savedStateHandle.restoredDraft())
        edits = savedStateHandle.keepDraft {
            val loaded = (!isEditMode || _document.value != null) && (!isRenewMode || renewSource != null)
            draft.snapshot().takeIf { loaded && !isSaving.value }
        }
        when {
            restored -> _photoPath.value = _photoPath.value
                ?.takeIf { it == _document.value?.photoPath || isFileInPlace(it) }
            documentId != null -> loadDocument(documentId, forEdit = true)
            renewFromId != null -> loadDocument(renewFromId, forEdit = false)
        }
    }

    private fun loadDocument(id: Long, forEdit: Boolean) {
        viewModelScope.launch {
            documentRepository.getDocumentById(id).firstOrNull()?.let { loaded ->
                if (forEdit) {
                    _document.value = loaded
                } else {
                    renewSource = loaded
                }
                _type.value = loaded.type
                _customName.value = loaded.customName ?: ""
                _number.value = loaded.number ?: ""
                _organization.value = loaded.organization ?: ""
                val isTax = loaded.type == DocumentTypes.VEHICLE_TAX
                if (forEdit) {
                    _startDate.value = loaded.startDate
                    // Для налога в БД лежит дата СЛЕДУЮЩЕГО начисления,
                    // а форма оперирует датой последнего — конвертируем обратно
                    _expiryDate.value =
                        if (isTax) lastAccrual(loaded) else loaded.expiryDate
                    _cost.value = loaded.cost?.toMoneyInput() ?: ""
                    _photoPath.value = loaded.photoPath
                    _notes.value = loaded.notes ?: ""
                } else {
                    // Продление: новый срок начинается там, где закончился старый
                    _startDate.value = loaded.expiryDate
                    if (isTax) {
                        // Хранимая дата следующего начисления и есть «последнее начисление» нового периода
                        _expiryDate.value = loaded.expiryDate
                    }
                }
            }
        }
    }

    // === Обновление полей ===

    fun updateType(newType: String) {
        _type.value = newType
        if (newType != DocumentTypes.OTHER) {
            _customName.value = ""
            _customNameError.value = null
        }
        // У налога нет номера и организации — чистим, чтобы скрытые поля не сохранились
        if (newType == DocumentTypes.VEHICLE_TAX) {
            _number.value = ""
            _organization.value = ""
        }
    }

    fun updateCustomName(name: String) {
        _customName.value = name
        _customNameError.value = null
    }

    fun updateNumber(newNumber: String) {
        _number.value = newNumber
    }

    fun updateOrganization(newOrganization: String) {
        _organization.value = newOrganization
    }

    fun updateStartDate(date: Long?) {
        _startDate.value = date
        _expiryDateError.value = null
    }

    fun updateExpiryDate(date: Long) {
        _expiryDate.value = date
        _expiryDateError.value = null
    }

    fun updateCost(newCost: String) {
        _cost.value = newCost
        _costError.value = null
    }

    fun updatePhoto(path: String?) {
        // Пользователь выбрал фото повторно — предыдущий выбранный файл больше никому не нужен
        // (исходное фото документа не трогаем: на него ещё ссылается запись в БД)
        val previous = _photoPath.value
        if (previous != null && previous != path && previous != _document.value?.photoPath) {
            FileHelper.deleteFile(previous)
        }
        _photoPath.value = path
    }

    fun updateNotes(newNotes: String) {
        _notes.value = newNotes
    }

    // === Сохранение ===

    /**
     * Идёт сохранение. Ставится синхронно, до запуска корутины: два быстрых тапа (галочка
     * в шапке и кнопка внизу) иначе оба проходили проверки и вставляли две записи.
     * После успеха не сбрасывается — экран вот-вот закроется.
     */
    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    /**
     * Ошибка сохранения (сбой базы). Раньше исключение уходило из корутины необработанным,
     * и приложение падало вместе с набранной формой. Теперь форма остаётся на месте,
     * а пользователь видит, что запись не сохранена, и может попробовать ещё раз.
     */
    private val _saveError = MutableStateFlow<UiText?>(null)
    val saveError: StateFlow<UiText?> = _saveError.asStateFlow()

    fun dismissSaveError() {
        _saveError.value = null
    }

    fun saveDocument() {
        if (_isSaving.value) return
        _isSaving.value = true
        _saveError.value = null
        formSave.launch(viewModelScope) {
            try {
                saveDocumentInternal()
            } catch (e: CancellationException) {
                // Уход с экрана во время сохранения — не ошибка, отмену не глотаем
                throw e
            } catch (e: Exception) {
                _saveError.value = e.toUiText(R.string.error_save_failed)
            } finally {
                if (!_saveSuccess.value) _isSaving.value = false
            }
        }
    }

    private suspend fun saveDocumentInternal() {
        run {
            // Запись ещё не догрузилась — сохранять нельзя. Раньше в этот момент id уходил
            // в 0, updateDocument не находил строку, и правка молча пропадала: экран
            // закрывался с признаком успеха, а в базе ничего не менялось
            if (isEditMode && _document.value == null) return

            var hasError = false

            if (_type.value == DocumentTypes.OTHER && _customName.value.isBlank()) {
                _customNameError.value = UiText(R.string.error_enter_name)
                hasError = true
            }

            if (_expiryDate.value == null) {
                _expiryDateError.value = UiText(R.string.error_enter_expiry)
                hasError = true
            } else if (_type.value != DocumentTypes.VEHICLE_TAX && _startDate.value?.let {
                    DateUtils.toLocalDate(it) > DateUtils.toLocalDate(_expiryDate.value!!)
                } == true
            ) {
                _expiryDateError.value = UiText(R.string.error_expiry_before_start)
                hasError = true
            }

            val costValue = _cost.value.toDecimalOrNull()
            if (_cost.value.isNotBlank() && (costValue == null || costValue < 0)) {
                _costError.value = UiText(R.string.error_enter_number)
                hasError = true
            }

            if (hasError) return

            // Для налога пользователь вводит дату ПОСЛЕДНЕГО начисления,
            // а храним дату следующего (+1 год) — светофор отсчитывает дни до него
            val isTax = _type.value == DocumentTypes.VEHICLE_TAX
            val expiryToStore =
                if (isTax) shiftYears(_expiryDate.value!!, 1) else _expiryDate.value!!
            // Поля «начало» у налога нет: начало — само начисление. Раньше сохранялась дата,
            // оставшаяся от другого типа или прошлого срока, и трата уходила в её месяц
            val startToStore = if (isTax) _expiryDate.value else _startDate.value

            // Правило 1: при редактировании идём от исходной записи через copy, а не собираем
            // сущность заново. Сейчас в конструкторе перечислены все поля CarDocument, так что
            // потери нет, но следующее добавленное поле молча обнулялось бы при каждой правке.
            val original = _document.value
            val documentToSave = if (original != null) {
                original.copy(
                    type = _type.value,
                    customName = _customName.value.ifBlank { null },
                    number = _number.value.ifBlank { null },
                    organization = _organization.value.ifBlank { null },
                    startDate = startToStore,
                    expiryDate = expiryToStore,
                    cost = costValue,
                    photoPath = _photoPath.value,
                    notes = _notes.value.ifBlank { null },
                    updatedAt = System.currentTimeMillis()
                    // id, carId, isActive и createdAt сохраняются исходными — как и раньше
                )
            } else {
                // Создание и продление: своей записи ещё нет
                CarDocument(
                    carId = carId,
                    type = _type.value,
                    customName = _customName.value.ifBlank { null },
                    number = _number.value.ifBlank { null },
                    organization = _organization.value.ifBlank { null },
                    startDate = startToStore,
                    expiryDate = expiryToStore,
                    cost = costValue,
                    photoPath = _photoPath.value,
                    notes = _notes.value.ifBlank { null }
                )
            }

            when {
                isEditMode -> {
                    // Смена типа при редактировании не должна давать два активных документа
                    // одного стандартного типа — существующий уходит в историю (как при продлении)
                    val other = if (documentToSave.isActive && documentToSave.type != DocumentTypes.OTHER) {
                        documentRepository.getActiveDocumentByType(carId, documentToSave.type)
                            ?.takeIf { it.id != documentToSave.id }
                    } else null
                    if (other != null) {
                        documentRepository.updateReplacing(documentToSave, replacedId = other.id)
                    } else {
                        documentRepository.updateDocument(documentToSave)
                    }
                    // Фото заменили или убрали — старый файл больше не нужен
                    val oldPhoto = _document.value?.photoPath
                    if (oldPhoto != null && oldPhoto != documentToSave.photoPath) {
                        FileHelper.deleteFile(oldPhoto)
                    }
                }
                isRenewMode && renewSource != null ->
                    documentRepository.renewDocument(renewSource!!, documentToSave)
                else -> {
                    // Не даём завести второй активный документ того же стандартного типа:
                    // существующий уходит в историю, как при продлении
                    val existing = if (_type.value != DocumentTypes.OTHER) {
                        documentRepository.getActiveDocumentByType(carId, _type.value)
                    } else null
                    if (existing != null) {
                        documentRepository.renewDocument(existing, documentToSave)
                    } else {
                        documentRepository.insertDocument(documentToSave)
                    }
                }
            }

            // Уведомляем об изменении данных для резервного копирования
            dataChangeNotifier.notifyDataChanged()

            _saveSuccess.value = true
        }
    }

    /**
     * Дата последнего начисления налога. Обратный сдвиг от хранимой даты терял 29 февраля
     * (29.02.2024 → 28.02.2025 → 28.02.2024), поэтому сначала смотрим на саму дату начисления.
     */
    private fun lastAccrual(tax: CarDocument): Long =
        tax.startDate?.takeIf { shiftYears(it, 1) == tax.expiryDate } ?: shiftYears(tax.expiryDate, -1)

    /** Сдвигает дату на N лет (учитывая длину года по календарю) */
    private fun shiftYears(timestamp: Long, years: Int): Long {
        return java.util.Calendar.getInstance().apply {
            timeInMillis = timestamp
            add(java.util.Calendar.YEAR, years)
        }.timeInMillis
    }

    /** Удаляет только что выбранное фото из хранилища, если пользователь передумал */
    fun removePhoto() {
        _photoPath.value?.let { path ->
            // При редактировании не удаляем файл сразу — документ ещё ссылается на него
            if (_document.value?.photoPath != path) {
                FileHelper.deleteFile(path)
            }
        }
        _photoPath.value = null
    }

    /** Сохранение доводится до конца и после ухода с экрана — см. [FormSave] */
    private val formSave = FormSave { deleteUnsavedFiles() }

    private fun deleteUnsavedFiles() {
        // Пользователь выбрал фото (файл уже скопирован в хранилище), но ушёл без сохранения —
        // чистим файл-сироту. Исходное фото документа не трогаем.
        if (!_saveSuccess.value) {
            val current = _photoPath.value
            if (current != null && current != _document.value?.photoPath) {
                FileHelper.deleteFile(current)
            }
        }
    }

    override fun onCleared() {
        formSave.onCleared()
        super.onCleared()
    }
}
