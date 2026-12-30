package com.carlog.presentation.screens.expenses

import com.carlog.util.FormEdits
import com.carlog.util.launchToEnd
import com.carlog.util.toMoneyInput
import kotlinx.coroutines.flow.firstOrNull
import com.carlog.util.restoredDraft
import com.carlog.util.keepDraft
import com.carlog.util.DraftFields
import kotlinx.coroutines.CancellationException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.NameSuggestionRepository
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ExpenseRepository
import com.carlog.domain.model.Car
import com.carlog.domain.model.Expense
import com.carlog.domain.model.ExpenseCategories
import com.carlog.util.toMileageOrNull
import com.carlog.util.toDecimalOrNull
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.carlog.R
import com.carlog.util.UiText
import com.carlog.util.toUiText

/**
 * ViewModel для добавления/редактирования прочего расхода
 */
@HiltViewModel
class AddExpenseViewModel @Inject constructor(
    private val expenseRepository: ExpenseRepository,
    private val carRepository: CarRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    private val nameSuggestionRepository: NameSuggestionRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L
    private val expenseId: Long? = savedStateHandle.get<String>("expenseId")?.toLongOrNull()

    val car: StateFlow<Car?> = carRepository.getCarById(carId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _expense = MutableStateFlow<Expense?>(null)
    val expense: StateFlow<Expense?> = _expense.asStateFlow()

    val isEditMode: Boolean get() = expenseId != null

    // === Поля формы ===

    private val _date = MutableStateFlow(System.currentTimeMillis())
    val date: StateFlow<Long> = _date.asStateFlow()

    private val _mileage = MutableStateFlow("")
    val mileage: StateFlow<String> = _mileage.asStateFlow()

    private val _title = MutableStateFlow("")
    val title: StateFlow<String> = _title.asStateFlow()

    private val _category = MutableStateFlow(ExpenseCategories.SELF_WASH)
    val category: StateFlow<String> = _category.asStateFlow()

    private val _cost = MutableStateFlow("")
    val cost: StateFlow<String> = _cost.asStateFlow()

    private val _serviceName = MutableStateFlow("")
    val serviceName: StateFlow<String> = _serviceName.asStateFlow()

    /** Подсказки к полю «Название сервиса» — сервисы из прошлых записей, см. [NameSuggestionRepository] */
    val serviceNameSuggestions: StateFlow<List<String>> = nameSuggestionRepository
        .serviceNameSuggestions(_serviceName)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _serviceAddress = MutableStateFlow("")
    val serviceAddress: StateFlow<String> = _serviceAddress.asStateFlow()

    private val _notes = MutableStateFlow("")
    val notes: StateFlow<String> = _notes.asStateFlow()

    // === Валидация ===

    private val _dateError = MutableStateFlow<UiText?>(null)
    val dateError: StateFlow<UiText?> = _dateError.asStateFlow()

    private val _mileageError = MutableStateFlow<UiText?>(null)
    val mileageError: StateFlow<UiText?> = _mileageError.asStateFlow()

    private val _titleError = MutableStateFlow<UiText?>(null)
    val titleError: StateFlow<UiText?> = _titleError.asStateFlow()

    private val _categoryError = MutableStateFlow<UiText?>(null)
    val categoryError: StateFlow<UiText?> = _categoryError.asStateFlow()

    private val _costError = MutableStateFlow<UiText?>(null)
    val costError: StateFlow<UiText?> = _costError.asStateFlow()

    private val _saveSuccess = MutableStateFlow(false)
    val saveSuccess: StateFlow<Boolean> = _saveSuccess.asStateFlow()

    /** Есть ли что терять при выходе из формы */
    val edits: FormEdits

    init {
        val draft = DraftFields()
            .flows(_expense, _date, _mileage, _title, _category, _cost, _serviceName, _serviceAddress, _notes)
        val restored = draft.restore(savedStateHandle.restoredDraft())
        edits = savedStateHandle.keepDraft {
            draft.snapshot().takeUnless { isSaving.value || (isEditMode && _expense.value == null) }
        }
        if (restored) {
            // Форма уже заполнена черновиком: загрузка записи затёрла бы набранное
        } else if (expenseId != null) {
            loadExpense(expenseId)
        } else {
            // Подставляем текущий пробег автомобиля
            viewModelScope.launch {
                car.collect { currentCar ->
                    if (currentCar != null && _mileage.value.isEmpty()) {
                        _mileage.value = currentCar.currentMileage.toString()
                    }
                }
            }
        }
    }

    private fun loadExpense(id: Long) {
        viewModelScope.launch {
            // Один раз, а не подпиской: сохранение перечитывало бы форму
            expenseRepository.getExpenseById(id).firstOrNull().let { loadedExpense ->
                if (loadedExpense != null) {
                    _expense.value = loadedExpense
                    _date.value = loadedExpense.date
                    _mileage.value = loadedExpense.mileage.toString()
                    _title.value = loadedExpense.title ?: ""
                    _category.value = loadedExpense.category
                    _cost.value = loadedExpense.cost.toMoneyInput()
                    _serviceName.value = loadedExpense.serviceName ?: ""
                    _serviceAddress.value = loadedExpense.serviceAddress ?: ""
                    _notes.value = loadedExpense.notes ?: ""
                }
            }
        }
    }

    // === Обновление полей ===

    fun updateDate(newDate: Long) {
        _date.value = newDate
        _dateError.value = null
    }

    fun updateMileage(newMileage: String) {
        _mileage.value = newMileage
        _mileageError.value = null
    }

    fun updateTitle(newTitle: String) {
        _title.value = newTitle
        _titleError.value = null
    }

    fun updateCategory(newCategory: String) {
        _category.value = newCategory
        _categoryError.value = null
    }

    fun updateCost(newCost: String) {
        _cost.value = newCost
        _costError.value = null
    }

    fun updateServiceName(newName: String) {
        _serviceName.value = newName
    }

    fun updateServiceAddress(newAddress: String) {
        _serviceAddress.value = newAddress
    }

    /**
     * Сервис выбран из подсказок: подставляем и его адрес из прошлой записи — но только
     * в пустое поле, введённый адрес не перетираем. Пока адрес ищется, пользователь мог
     * начать его набирать, поэтому пустота проверяется ещё раз перед записью.
     */
    fun pickServiceNameSuggestion(name: String) {
        updateServiceName(name)
        if (_serviceAddress.value.isNotBlank()) return
        viewModelScope.launch {
            val address = nameSuggestionRepository.lastServiceAddress(name) ?: return@launch
            if (_serviceAddress.value.isBlank() && _serviceName.value == name) {
                _serviceAddress.value = address
            }
        }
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

    fun saveExpense() {
        if (_isSaving.value) return
        _isSaving.value = true
        _saveError.value = null
        viewModelScope.launchToEnd {
            try {
                saveExpenseInternal()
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

    private suspend fun saveExpenseInternal() {
        run {
            // Запись ещё не догрузилась — сохранять нельзя: ниже идёт `_expense.value!!`,
            // и нажатие «Сохранить» до конца загрузки роняло приложение по NPE
            if (isEditMode && _expense.value == null) return

            // Валидация
            var hasError = false

            if (_mileage.value.isBlank()) {
                _mileageError.value = UiText(R.string.error_enter_mileage)
                hasError = true
            }

            val mileageValue = _mileage.value.toMileageOrNull()
            if (mileageValue == null && _mileage.value.isNotBlank()) {
                _mileageError.value = UiText(R.string.error_enter_number)
                hasError = true
            }

            if (_title.value.isBlank()) {
                _titleError.value = UiText(R.string.error_enter_name)
                hasError = true
            }

            if (_category.value.isBlank()) {
                _categoryError.value = UiText(R.string.error_pick_category)
                hasError = true
            }

            if (_cost.value.isBlank()) {
                _costError.value = UiText(R.string.error_enter_cost)
                hasError = true
            }

            val costValue = _cost.value.toDecimalOrNull()
            if (_cost.value.isNotBlank() && (costValue == null || costValue < 0)) {
                _costError.value = UiText(R.string.error_enter_number)
                hasError = true
            }

            if (hasError) return

            // Пробег до правки — сейчас: после записи прочитали бы уже новый, и пробег машины,
            // который держался на этой записи, не пересчитался бы
            val previousMileage = if (isEditMode) _expense.value?.mileage else null

            // Сохранение
            val expenseToSave = if (isEditMode) {
                _expense.value!!.copy(
                    date = _date.value,
                    mileage = mileageValue!!,
                    title = _title.value.ifBlank { null },
                    category = _category.value,
                    cost = costValue!!,
                    serviceName = _serviceName.value.ifBlank { null },
                    serviceAddress = _serviceAddress.value.ifBlank { null },
                    notes = _notes.value.ifBlank { null },
                    updatedAt = System.currentTimeMillis()
                )
            } else {
                Expense(
                    carId = carId,
                    date = _date.value,
                    mileage = mileageValue!!,
                    title = _title.value.ifBlank { null },
                    category = _category.value,
                    cost = costValue!!,
                    serviceName = _serviceName.value.ifBlank { null },
                    serviceAddress = _serviceAddress.value.ifBlank { null },
                    notes = _notes.value.ifBlank { null }
                )
            }

            if (isEditMode) {
                expenseRepository.updateExpense(expenseToSave)
            } else {
                expenseRepository.insertExpense(expenseToSave)
            }

            // Обновляем пробег автомобиля
            // Уменьшили пробег записи — пробег машины пересчитывается, а не только растёт
            carRepository.updateCarMileageAfterEdit(
                carId, previousMileage, mileageValue
            )
            
            // Уведомляем о изменении данных для резервного копирования
            dataChangeNotifier.notifyDataChanged()

            _saveSuccess.value = true
        }
    }
}
