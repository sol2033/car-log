package com.carlog.presentation.screens.fines

import com.carlog.util.FormEdits
import com.carlog.util.toMoneyInput
import com.carlog.util.existingFiles
import com.carlog.util.restoredDraft
import com.carlog.util.keepDraft
import com.carlog.util.DraftFields
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.FineRepository
import com.carlog.domain.model.Fine
import com.carlog.domain.model.FineViolationTypes
import com.carlog.presentation.components.orphanPhotosToDelete
import com.carlog.util.FileHelper
import com.carlog.util.FormSave
import com.carlog.util.DateUtils
import com.carlog.util.FineStatus
import com.carlog.util.toDecimalOrNull
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.carlog.R
import com.carlog.util.UiText
import com.carlog.util.toUiText

/**
 * Форма добавления/редактирования штрафа.
 *
 * Режим определяется наличием `fineId` в аргументах навигации, как у заправок и расходов.
 */
@HiltViewModel
class AddFineViewModel @Inject constructor(
    private val fineRepository: FineRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L
    private val fineId: Long? = savedStateHandle.get<String>("fineId")?.toLongOrNull()

    val isEditMode: Boolean get() = fineId != null

    /** Исходная запись: правка идёт через `original.copy(...)` (правило 1 из CLAUDE.md) */
    private val _original = MutableStateFlow<Fine?>(null)

    // === Поля формы ===

    private val _date = MutableStateFlow(System.currentTimeMillis())
    val date: StateFlow<Long> = _date.asStateFlow()

    private val _amount = MutableStateFlow("")
    val amount: StateFlow<String> = _amount.asStateFlow()

    private val _violationType = MutableStateFlow(FineViolationTypes.SPEEDING)
    val violationType: StateFlow<String> = _violationType.asStateFlow()

    private val _customViolation = MutableStateFlow("")
    val customViolation: StateFlow<String> = _customViolation.asStateFlow()

    private val _location = MutableStateFlow("")
    val location: StateFlow<String> = _location.asStateFlow()

    private val _decisionNumber = MutableStateFlow("")
    val decisionNumber: StateFlow<String> = _decisionNumber.asStateFlow()

    private val _issuer = MutableStateFlow("")
    val issuer: StateFlow<String> = _issuer.asStateFlow()

    private val _discountUntil = MutableStateFlow<Long?>(
        FineStatus.defaultDiscountUntil(System.currentTimeMillis())
    )
    val discountUntil: StateFlow<Long?> = _discountUntil.asStateFlow()

    private val _isPaid = MutableStateFlow(false)
    val isPaid: StateFlow<Boolean> = _isPaid.asStateFlow()

    private val _paidDate = MutableStateFlow<Long?>(null)
    val paidDate: StateFlow<Long?> = _paidDate.asStateFlow()

    private val _paidAmount = MutableStateFlow("")
    val paidAmount: StateFlow<String> = _paidAmount.asStateFlow()

    private val _photosPaths = MutableStateFlow<List<String>>(emptyList())
    val photosPaths: StateFlow<List<String>> = _photosPaths.asStateFlow()

    private val _notes = MutableStateFlow("")
    val notes: StateFlow<String> = _notes.asStateFlow()

    /**
     * Все вложения, прошедшие через экран, — и самой записи, и выбранные в этот заход: файл копируется в хранилище сразу при выборе,
     * поэтому уход без сохранения обязан их подчистить (см. [orphanPhotosToDelete]).
     */
    private val touchedPhotos = mutableSetOf<String>()

    // === Валидация ===

    private val _amountError = MutableStateFlow<UiText?>(null)
    val amountError: StateFlow<UiText?> = _amountError.asStateFlow()

    private val _customViolationError = MutableStateFlow<UiText?>(null)
    val customViolationError: StateFlow<UiText?> = _customViolationError.asStateFlow()

    private val _paidAmountError = MutableStateFlow<UiText?>(null)
    val paidAmountError: StateFlow<UiText?> = _paidAmountError.asStateFlow()

    private val _saveError = MutableStateFlow<UiText?>(null)
    val saveError: StateFlow<UiText?> = _saveError.asStateFlow()

    private val _saveSuccess = MutableStateFlow(false)
    val saveSuccess: StateFlow<Boolean> = _saveSuccess.asStateFlow()

    /**
     * Идёт сохранение. Ставится синхронно, до запуска корутины: два быстрых тапа (галочка
     * в шапке и кнопка внизу) иначе оба проходили проверки и вставляли две записи.
     * После успеха не сбрасывается — экран вот-вот закроется.
     */
    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    private val draft = DraftFields()
        .flows(
            _original, _date, _amount, _violationType, _customViolation, _location, _decisionNumber, _issuer,
            _discountUntil, _isPaid, _paidDate, _paidAmount, _photosPaths, _notes
        )
        .add({ HashSet(touchedPhotos) }, { touchedPhotos.addAll(it) })

    /** Есть ли что терять при выходе из формы */
    val edits: FormEdits

    init {
        val restored = draft.restore(savedStateHandle.restoredDraft())
        edits = savedStateHandle.keepDraft {
            draft.snapshot().takeUnless { _isSaving.value || (isEditMode && _original.value == null) }
        }
        if (restored) _photosPaths.value = _photosPaths.value
            .existingFiles(_original.value?.photosPaths.orEmpty())
        if (fineId != null && !restored) loadFine(fineId)
    }

    private fun loadFine(id: Long) {
        viewModelScope.launch {
            fineRepository.getFineById(id).firstOrNull()?.let { loaded ->
                _original.value = loaded
                _date.value = loaded.date
                _amount.value = loaded.amount.toMoneyInput()
                _violationType.value = loaded.violationType
                _customViolation.value = loaded.customViolation ?: ""
                _location.value = loaded.location ?: ""
                _decisionNumber.value = loaded.decisionNumber ?: ""
                _issuer.value = loaded.issuer ?: ""
                _discountUntil.value = loaded.discountUntil
                _isPaid.value = loaded.isPaid
                _paidDate.value = loaded.paidDate
                _paidAmount.value = loaded.paidAmount?.toMoneyInput() ?: ""
                _photosPaths.value = loaded.photosPaths ?: emptyList()
                // Вложения самой записи тоже прошли через экран: убранное из неё удаляется
                touchedPhotos.addAll(loaded.photosPaths.orEmpty())
                _notes.value = loaded.notes ?: ""
            }
        }
    }

    // === Обновление полей ===

    /**
     * Дата постановления тянет за собой льготный срок: пока пользователь его не трогал руками,
     * держим стандартные 30 дней от постановления, иначе введённую дату не перетираем.
     */
    fun updateDate(newDate: Long) {
        // По дню, а не по моменту: у прежних записей срок хранится концом суток
        val wasDefault = _discountUntil.value?.let(DateUtils::toLocalDate) == FineStatus.discountDeadline(_date.value)
        _date.value = newDate
        if (wasDefault) _discountUntil.value = FineStatus.defaultDiscountUntil(newDate)
    }

    fun updateAmount(value: String) {
        _amount.value = value
        _amountError.value = null
    }

    fun updateViolationType(type: String) {
        _violationType.value = type
        if (type != FineViolationTypes.OTHER) {
            _customViolation.value = ""
            _customViolationError.value = null
        }
    }

    fun updateCustomViolation(value: String) {
        _customViolation.value = value
        _customViolationError.value = null
    }

    fun updateLocation(value: String) {
        _location.value = value
    }

    fun updateDecisionNumber(value: String) {
        _decisionNumber.value = value
    }

    fun updateIssuer(value: String) {
        _issuer.value = value
    }

    fun updateDiscountUntil(value: Long?) {
        _discountUntil.value = value
    }

    /**
     * Отметка об оплате: дату проставляем сегодняшней, чтобы не заставлять её выбирать. Снятая
     * поля не стирает — их не видно, и сохранение их не берёт: случайный тап ничего не теряет.
     */
    fun updateIsPaid(paid: Boolean) {
        _isPaid.value = paid
        if (paid) {
            if (_paidDate.value == null) _paidDate.value = System.currentTimeMillis()
        } else {
            _paidAmountError.value = null
        }
    }

    fun updatePaidDate(value: Long) {
        _paidDate.value = value
    }

    fun updatePaidAmount(value: String) {
        _paidAmount.value = value
        _paidAmountError.value = null
    }

    fun addPhoto(path: String) {
        touchedPhotos.add(path)
        _photosPaths.value = _photosPaths.value + path
    }

    fun removePhoto(path: String) {
        _photosPaths.value = _photosPaths.value - path
    }

    fun updateNotes(value: String) {
        _notes.value = value
    }

    fun dismissSaveError() {
        _saveError.value = null
    }

    // === Сохранение ===

    fun saveFine() {
        if (_isSaving.value) return
        _isSaving.value = true
        formSave.launch(viewModelScope) {
            try {
                _saveError.value = null

                // Запись ещё не догрузилась — вставка создала бы дубликат (правило 1)
                val original = _original.value
                if (isEditMode && original == null) return@launch

                var hasError = false

                val amountValue = _amount.value.toDecimalOrNull()
                if (_amount.value.isBlank()) {
                    _amountError.value = UiText(R.string.error_required_field)
                    hasError = true
                } else if (amountValue == null || amountValue < 0) {
                    _amountError.value = UiText(R.string.error_valid_amount)
                    hasError = true
                }

                if (_violationType.value == FineViolationTypes.OTHER && _customViolation.value.isBlank()) {
                    _customViolationError.value = UiText(R.string.error_enter_violation)
                    hasError = true
                }

                val paidAmountValue = _paidAmount.value.toDecimalOrNull()
                // Только когда поле видно: у неоплаченного штрафа оно скрыто и не сохраняется
                if (_isPaid.value && _paidAmount.value.isNotBlank() &&
                    (paidAmountValue == null || paidAmountValue < 0)
                ) {
                    _paidAmountError.value = UiText(R.string.error_valid_amount)
                    hasError = true
                }

                if (hasError) return@launch

                val now = System.currentTimeMillis()
                val photos = _photosPaths.value.ifEmpty { null }

                if (original == null) {
                    fineRepository.insertFine(
                        Fine(
                            carId = carId,
                            date = _date.value,
                            amount = amountValue!!,
                            violationType = _violationType.value,
                            customViolation = _customViolation.value.ifBlank { null },
                            location = _location.value.ifBlank { null },
                            decisionNumber = _decisionNumber.value.ifBlank { null },
                            issuer = _issuer.value.ifBlank { null },
                            discountUntil = _discountUntil.value?.let(FineStatus::storedDeadline),
                            isPaid = _isPaid.value,
                            paidDate = if (_isPaid.value) _paidDate.value else null,
                            paidAmount = if (_isPaid.value) paidAmountValue else null,
                            photosPaths = photos,
                            notes = _notes.value.ifBlank { null },
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                } else {
                    // copy, а не сборка заново: createdAt и всё, чего нет в форме, остаётся на месте
                    fineRepository.updateFine(
                        original.copy(
                            date = _date.value,
                            amount = amountValue!!,
                            violationType = _violationType.value,
                            customViolation = _customViolation.value.ifBlank { null },
                            location = _location.value.ifBlank { null },
                            decisionNumber = _decisionNumber.value.ifBlank { null },
                            issuer = _issuer.value.ifBlank { null },
                            discountUntil = _discountUntil.value?.let(FineStatus::storedDeadline),
                            isPaid = _isPaid.value,
                            paidDate = if (_isPaid.value) _paidDate.value else null,
                            paidAmount = if (_isPaid.value) paidAmountValue else null,
                            photosPaths = photos,
                            notes = _notes.value.ifBlank { null },
                            updatedAt = now
                        )
                    )
                }

                // Вложения, выбранные и тут же убранные, в записи не останутся — удаляем файлы
                FileHelper.deleteFiles(
                    orphanPhotosToDelete(touchedPhotos, _photosPaths.value.toSet())
                )

                dataChangeNotifier.notifyDataChanged()
                _saveSuccess.value = true
            } catch (e: Exception) {
                _saveError.value = e.toUiText(R.string.error_save_failed)
            } finally {
                if (!_saveSuccess.value) _isSaving.value = false
            }
        }
    }

    /** Сохранение доводится до конца и после ухода с экрана — см. [FormSave] */
    private val formSave = FormSave { deleteUnsavedFiles() }

    private fun deleteUnsavedFiles() {
        // Ушли без сохранения — всё выбранное в этот заход осиротело
        if (!_saveSuccess.value) {
            FileHelper.deleteFiles(
                orphanPhotosToDelete(touchedPhotos, _original.value?.photosPaths.orEmpty().toSet())
            )
        }
    }

    override fun onCleared() {
        formSave.onCleared()
        super.onCleared()
    }
}
