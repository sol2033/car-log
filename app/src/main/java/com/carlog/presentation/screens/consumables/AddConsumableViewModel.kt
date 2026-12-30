package com.carlog.presentation.screens.consumables

import com.carlog.util.FormEdits
import com.carlog.util.launchToEnd
import com.carlog.util.toMoneyInput
import com.carlog.util.toDecimalInput
import com.carlog.util.restoredDraft
import com.carlog.util.keepDraft
import com.carlog.domain.model.CarFormRules
import com.carlog.util.moneyInputError
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.local.DbTransaction
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.preferences.ConsumablePreferences
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ConsumableRepository
import com.carlog.domain.model.BreakdownFormRules
import com.carlog.domain.model.AdditiveInput
import com.carlog.domain.model.OilAdditive
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.ConsumableCategories
import com.carlog.domain.model.ConsumableChainRepair
import com.carlog.domain.model.ConsumableFormRules
import com.carlog.domain.model.ConsumableSettingsRules
import com.carlog.domain.model.OilConsumptionCalculator
import com.carlog.domain.model.OilLevelDropInput
import com.carlog.util.toDecimalOrNull
import com.carlog.util.toMileageOrNull
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.carlog.R
import com.carlog.util.UiText
import com.carlog.util.UserMessageException
import com.carlog.util.toUiText

data class AddConsumableState(
    val consumableId: Long? = null,
    val category: String = "",
    val manufacturer: String = "",
    val articleNumber: String = "",
    val installationMileage: String = "",
    val installationDate: Long = System.currentTimeMillis(),
    // У масла с присадкой — цена самого масла, без неё
    val cost: String = "",
    val additive: AdditiveInput = AdditiveInput(),
    val isInstalledAtService: Boolean = false,
    val serviceCost: String = "",
    val volume: String = "",
    val replacementIntervalMileage: String = "",
    val replacementIntervalDays: String = "",
    val notes: String = "",
    // Интервалы и объём набраны руками: смена категории их не трогает
    val intervalsTouched: Boolean = false,
    val volumeTouched: Boolean = false,
    // Исходная запись при редактировании: поля, которых нет в форме
    // (привязка к ТО, активность, пробег/дата замены, createdAt), берутся из неё
    val originalConsumable: Consumable? = null,

    // Новое моторное масло закрывает старое: ждём ответа об уровне старого
    val oilLevelQuestion: OilLevelQuestion? = null,
    // Прошлый расходник снят позже новой установки: ждём ответа, стоит ли новый сейчас
    val removedLaterQuestion: RemovedLaterQuestion? = null,

    val categoryError: UiText? = null,
    val installationMileageError: UiText? = null,
    val costError: UiText? = null,
    // Необязательные поля: раньше неразобранный ввод молча сохранялся как «не указано»
    val serviceCostError: UiText? = null,
    val volumeError: UiText? = null,
    val intervalMileageError: UiText? = null,
    val intervalDaysError: UiText? = null,
    
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val error: UiText? = null,
    val currentCarMileage: Int = 0
) : java.io.Serializable {
    /** Расходник из ТО: его работа — в стоимости работ события, своей суммы у него нет (§5) */
    val isPartOfEvent: Boolean get() = originalConsumable?.linkedMaintenanceId != null
}

@HiltViewModel
class AddConsumableViewModel @Inject constructor(
    private val consumableRepository: ConsumableRepository,
    private val carRepository: CarRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    private val preferences: ConsumablePreferences,
    private val appPreferences: AppPreferences,
    private val transaction: DbTransaction,
    savedStateHandle: SavedStateHandle
) : ViewModel() {
    
    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L
    private val consumableId: Long? = savedStateHandle.get<Long>("consumableId")
    private val preSelectedCategory: String? = savedStateHandle.get<String>("category")
    // Замена «на другой»: дата и пробег снятия старого расходника (-1 — не заданы)
    private val presetDate: Long? = savedStateHandle.get<Long>("date")?.takeIf { it >= 0 }
    private val presetMileage: Int? = savedStateHandle.get<Int>("mileage")?.takeIf { it >= 0 }
    
    private val _state = MutableStateFlow(AddConsumableState())

    // Ответ об уровне закрываемого масла: id этого масла и сам ответ
    private var oilLevelAnswer: Pair<Long, OilLevelDropInput>? = null

    // Ответ «стоит сейчас / уже снят»: к какому вопросу относится и сам ответ
    private var removedLaterAnswer: Pair<Pair<Set<Long>, Int>, Boolean>? = null
    val state: StateFlow<AddConsumableState> = _state.asStateFlow()
    
    private val _availableCategories = MutableStateFlow<List<String>>(emptyList())
    val availableCategories: StateFlow<List<String>> = _availableCategories.asStateFlow()
    
    /** Есть ли что терять при выходе из формы */
    val edits: FormEdits

    init {
        loadAvailableCategories()
        val draft = savedStateHandle.restoredDraft<AddConsumableState>()
        edits = savedStateHandle.keepDraft(::typedIn) {
            _state.value.takeIf { !it.isSaving && !it.isSaved && it.consumableId == consumableId }
                ?.copy(isLoading = false, oilLevelQuestion = null, removedLaterQuestion = null, error = null)
        }
        if (draft != null) {
            _state.value = draft
        } else {
            presetDate?.let { _state.value = _state.value.copy(installationDate = it) }
            loadCarMileage()
            preSelectedCategory?.let { category ->
                _state.value = _state.value.copy(category = category)
                setDefaultIntervalsFromPreferences(category)
            }
            consumableId?.let { loadConsumable(it) }
        }
    }
    
    private fun loadAvailableCategories() {
        viewModelScope.launch {
            combine(carRepository.getCarById(carId), preferences.selectedCategories(carId)) { car, selected ->
                ConsumableCategories.availableFor(car, selected)
            }.collect { _availableCategories.value = it }
        }
    }
    
    private fun loadCarMileage() {
        viewModelScope.launch {
            carRepository.getCarById(carId).firstOrNull()?.let { car ->
                // Текущий пробег нужен всегда (для статуса), а вот подставлять его в поле
                // пробега установки можно только у новой записи: иначе эта асинхронная
                // подстановка может выиграть гонку у загрузки и затереть пробег существующей
                _state.value = if (consumableId == null) {
                    _state.value.copy(
                        currentCarMileage = car.currentMileage,
                        installationMileage = (presetMileage ?: car.currentMileage).toString()
                    )
                } else {
                    _state.value.copy(currentCarMileage = car.currentMileage)
                }
            }
        }
    }
    
    private fun loadConsumable(id: Long) {
        viewModelScope.launch {
            try {
                _state.value = _state.value.copy(isLoading = true)
                consumableRepository.getConsumableById(id).firstOrNull()?.let { consumable ->
                    _state.value = AddConsumableState(
                        consumableId = consumable.id,
                        category = consumable.category,
                        manufacturer = consumable.manufacturer ?: "",
                        articleNumber = consumable.articleNumber ?: "",
                        installationMileage = consumable.installationMileage.toString(),
                        installationDate = consumable.installationDate,
                        cost = OilAdditive.oilCost(consumable.cost, consumable.additiveCost)?.toMoneyInput() ?: "",
                        additive = AdditiveInput.fromSaved(consumable.additiveName, consumable.additiveCost),
                        isInstalledAtService = consumable.isInstalledAtService,
                        serviceCost = consumable.serviceCost?.toMoneyInput() ?: "",
                        volume = consumable.volume?.toDecimalInput() ?: "",
                        replacementIntervalMileage = consumable.replacementIntervalMileage?.toString() ?: "",
                        replacementIntervalDays = consumable.replacementIntervalDays?.toString() ?: "",
                        notes = consumable.notes ?: "",
                        originalConsumable = consumable,
                        isLoading = false,
                        currentCarMileage = _state.value.currentCarMileage
                    )
                }
            } catch (e: Exception) {
                _state.value = _state.value.copy(isLoading = false, error = e.toUiText(R.string.error_loading))
            }
        }
    }
    
    private fun setDefaultIntervalsFromPreferences(category: String) {
        viewModelScope.launch {
            val defaults = ConsumableCategories.DEFAULT_INTERVALS[category]
            val intervalMileage = ConsumableSettingsRules.effectiveInterval(
                preferences.getIntervalMileage(category).firstOrNull(), defaults?.first
            )
            val intervalDays = ConsumableSettingsRules.effectiveInterval(
                preferences.getIntervalDays(category).firstOrNull(), defaults?.second
            )
            // Объём — из прошлой карточки той же категории этой машины, затем из настроек.
            // Уже введённое не трогаем: подстановка асинхронная и не должна затирать ввод
            val volume = ConsumableFormRules.defaultVolume(
                category = category,
                sameCategoryHistory = consumableRepository
                    .getConsumablesByCategory(carId, category).firstOrNull().orEmpty(),
                settingsVolume = preferences.getVolume(category).firstOrNull()
            )
            
            val current = _state.value
            // Пока значения читались, могли выбрать другую категорию — для неё идёт своя подстановка
            if (current.category != category) return@launch
            _state.value = current.copy(
                replacementIntervalMileage = if (current.intervalsTouched) current.replacementIntervalMileage
                    else intervalMileage?.toString() ?: "",
                replacementIntervalDays = if (current.intervalsTouched) current.replacementIntervalDays
                    else intervalDays?.toString() ?: "",
                volume = when {
                    !ConsumableFormRules.requiresVolume(category) -> ""
                    current.volumeTouched -> current.volume
                    else -> volume?.let(::formatLiters) ?: ""
                }
            )
        }
    }
    
    /**
     * Интервалы и объём принадлежат категории: масло меняли на тормозную жидкость, а оставались
     * 10 000 км вместо 40 000. Поэтому подстановка идёт заново, кроме набранного руками.
     * У записи, вернувшейся к своей категории, — её собственные значения.
     */
    fun updateCategory(category: String) {
        if (category == _state.value.category) return
        _state.value = _state.value.copy(
            category = category,
            categoryError = if (category.isNotBlank()) null else _state.value.categoryError
        )
        val current = _state.value
        val original = current.originalConsumable
        if (original != null && original.category == category) {
            _state.value = current.copy(
                replacementIntervalMileage = if (current.intervalsTouched) current.replacementIntervalMileage
                    else original.replacementIntervalMileage?.toString() ?: "",
                replacementIntervalDays = if (current.intervalsTouched) current.replacementIntervalDays
                    else original.replacementIntervalDays?.toString() ?: "",
                volume = if (current.volumeTouched) current.volume else original.volume?.toDecimalInput() ?: ""
            )
        } else {
            setDefaultIntervalsFromPreferences(category)
        }
    }
    
    fun updateManufacturer(value: String) {
        _state.value = _state.value.copy(manufacturer = value)
    }
    
    fun updateArticleNumber(value: String) {
        _state.value = _state.value.copy(articleNumber = value)
    }
    
    fun updateInstallationMileage(value: String) {
        // Дата и пробег позиции — как у её события: оно вернуло бы их при следующем сохранении
        if (_state.value.isPartOfEvent) return
        _state.value = _state.value.copy(
            installationMileage = value,
            installationMileageError = if (value.isNotBlank()) null else _state.value.installationMileageError
        )
    }
    
    fun updateInstallationDate(date: Long) {
        // Дата и пробег позиции — как у её события: оно вернуло бы их при следующем сохранении
        if (_state.value.isPartOfEvent) return
        _state.value = _state.value.copy(installationDate = date)
    }
    
    fun updateCost(value: String) {
        _state.value = _state.value.copy(cost = value, costError = null)
    }
    
    fun updateAdditive(value: AdditiveInput) {
        _state.value = _state.value.copy(additive = value)
    }
    
    fun updateIsInstalledAtService(value: Boolean) {
        _state.value = _state.value.copy(isInstalledAtService = value)
    }
    
    fun updateServiceCost(value: String) {
        _state.value = _state.value.copy(serviceCost = value, serviceCostError = null)
    }
    
    fun updateVolume(value: String) {
        _state.value = _state.value.copy(volume = value, volumeError = null, volumeTouched = value.isNotBlank())
    }
    
    fun updateReplacementIntervalMileage(value: String) {
        _state.value = _state.value.copy(
            replacementIntervalMileage = value, intervalMileageError = null, intervalsTouched = true
        )
    }
    
    fun updateReplacementIntervalDays(value: String) {
        _state.value = _state.value.copy(
            replacementIntervalDays = value, intervalDaysError = null, intervalsTouched = true
        )
    }
    
    fun updateNotes(value: String) {
        _state.value = _state.value.copy(notes = value)
    }
    
    fun saveConsumable() {
        val currentState = _state.value

        // Запись ещё не догрузилась — сохранять нельзя: обновлять нечего,
        // а вставка создала бы дубликат
        if (currentState.consumableId != null && currentState.originalConsumable == null) return
        // Второе нажатие до того, как кнопка погасла (или пока экран закрывается),
        // запускало второе сохранение — у новой записи появлялся дубликат
        if (currentState.isSaving || currentState.isSaved) return

        val categoryError = if (currentState.category.isBlank()) UiText(R.string.error_required_field) else null
        val mileageError = BreakdownFormRules.mileageError(currentState.installationMileage)
        val costError = ConsumableFormRules.costError(currentState.cost, currentState.originalConsumable)
        
        val serviceCostError = if (currentState.isInstalledAtService && !currentState.isPartOfEvent) moneyInputError(currentState.serviceCost) else null
        val additive = if (OilAdditive.supports(currentState.category)) currentState.additive else AdditiveInput()
        val volumeError = if (ConsumableCategories.FLUID_CATEGORIES.contains(currentState.category)) {
            CarFormRules.volumeError(currentState.volume, required = false)
        } else null
        val intervalMileageError = ConsumableFormRules.intervalError(currentState.replacementIntervalMileage)
        val intervalDaysError = ConsumableFormRules.intervalError(currentState.replacementIntervalDays)

        if (categoryError != null || mileageError != null || costError != null ||
            serviceCostError != null || volumeError != null || additive.error != null ||
            intervalMileageError != null || intervalDaysError != null
        ) {
            _state.value = currentState.copy(
                categoryError = categoryError,
                installationMileageError = mileageError,
                costError = costError,
                serviceCostError = serviceCostError,
                volumeError = volumeError,
                intervalMileageError = intervalMileageError,
                intervalDaysError = intervalDaysError
            )
            return
        }
        
        // Флаг ставится до запуска корутины: внутри неё он появлялся бы с задержкой диспетчера
        _state.value = currentState.copy(isSaving = true, error = null)
        viewModelScope.launchToEnd {
            try {
                val currentTime = System.currentTimeMillis()
                val installationMileage = currentState.installationMileage.toMileageOrNull() ?: 0
                // Поле видно только при включённом «Установлено в сервисе»: выключили — суммы нет,
                // иначе невидимая стоимость оставалась бы в статистике
                val serviceCost = when {
                    !currentState.isInstalledAtService -> null
                    // У расходника из ТО поля нет — введённое раньше остаётся как было
                    currentState.isPartOfEvent -> currentState.originalConsumable?.serviceCost
                    else -> currentState.serviceCost.toDecimalOrNull()
                }

                // Пробег снятия, который держал пробег машины и уменьшился вместе с новой установкой
                var loweredMileage: Int? = null
                val original = currentState.originalConsumable
                if (original != null) {
                    // Обновляем через copy: привязка к ТО, признак активности, пробег/дата
                    // замены и createdAt в форме не редактируются и должны сохраниться —
                    // раньше запись собиралась заново, из-за чего редактирование заменённого
                    // расходника делало его снова активным, а расходник из ТО — «отдельным»
                    val consumable = original.copy(
                        category = currentState.category,
                        manufacturer = currentState.manufacturer.ifBlank { null },
                        articleNumber = currentState.articleNumber.ifBlank { null },
                        installationMileage = installationMileage,
                        installationDate = currentState.installationDate,
                        cost = OilAdditive.total(currentState.cost.toDecimalOrNull(), additive.savedCost),
                        additiveName = additive.savedName,
                        additiveCost = additive.savedCost,
                        isInstalledAtService = currentState.isInstalledAtService,
                        serviceCost = serviceCost,
                        // Стоимость — за всё, а у жидкости штук нет: оставшееся «4 шт.» делило
                        // бы её на четыре при правке в окне ТО
                        quantity = if (ConsumableFormRules.supportsQuantity(currentState.category)) original.quantity else 1,
                        volume = currentState.volume.toDecimalOrNull(),
                        replacementIntervalMileage = ConsumableFormRules.parseInterval(currentState.replacementIntervalMileage),
                        replacementIntervalDays = ConsumableFormRules.parseInterval(currentState.replacementIntervalDays),
                        notes = currentState.notes.ifBlank { null },
                        updatedAt = currentTime
                    )
                    // Вместе с записью — соседи по цепочке замен: иначе смена категории давала
                    // два активных расходника в одной и ни одного в другой
                    val carConsumables = consumableRepository.getConsumablesByCarId(original.carId)
                        .firstOrNull().orEmpty()
                    val changed = ConsumableChainRepair.editPlan(carConsumables, original, consumable, currentTime)
                    val moved = original.installationMileage != consumable.installationMileage ||
                        original.installationDate != consumable.installationDate
                    if (moved && ConsumableChainRepair.isReplacedBeforeInstalled(changed.first())) {
                        throw UserMessageException(UiText(R.string.error_consumable_installed_after_replaced))
                    }
                    val recategorized = original.category != consumable.category
                    if ((moved || recategorized) && ConsumableChainRepair.editContradictsDates(carConsumables, original, consumable)) {
                        throw UserMessageException(UiText(R.string.error_consumable_dates_contradict))
                    }
                    transaction.run {
                        changed.forEach { consumableRepository.updateConsumable(it) }
                        consumableRepository.applyCostChangeToEvent(original, consumable)
                    }
                } else {
                    // В категории активен ровно один расходник — самый свежий по пробегу.
                    // Установку задним числом (вспомнили про пропущенную замену) активной
                    // делать нельзя: иначе ресурс считался бы от неё, и всё становилось
                    // красным. План вставки решает это одинаково для всех потоков
                    val sameCategory = consumableRepository
                        .getConsumablesByCategory(carId, currentState.category)
                        .firstOrNull() ?: emptyList()
                    // Замена «на другой»: старый уже закрыт датой и пробегом из окна замены,
                    // но установку здесь могли исправить — новый всё равно текущий
                    val replacedId = sameCategory.lastOrNull {
                        presetDate != null && presetMileage != null && !it.isActive &&
                            it.category == currentState.category &&
                            it.replacementDate == presetDate && it.replacementMileage == presetMileage
                    }?.id
                    val removedLater = ConsumableChainRepair.removedLater(
                        sameCategory, currentState.category, installationMileage, currentState.installationDate
                    )?.takeIf { it.id != replacedId }
                    val question = removedLater?.let { RemovedLaterQuestion(listOf(it), installationMileage) }
                    val isCurrent = removedLaterAnswer?.takeIf { it.first == question?.key }?.second
                    if (question != null && isCurrent == null) {
                        _state.value = _state.value.copy(isSaving = false, removedLaterQuestion = question)
                        return@launchToEnd
                    }

                    val plan = ConsumableChainRepair.insertPlan(
                        sameCategory = sameCategory,
                        category = currentState.category,
                        installationMileage = installationMileage,
                        installationDate = currentState.installationDate,
                        isCurrent = isCurrent == true,
                        replacedId = replacedId
                    )
                    if (ConsumableChainRepair.insertContradictsDates(
                            sameCategory, plan, currentState.category, installationMileage, currentState.installationDate
                        )
                    ) {
                        throw UserMessageException(UiText(R.string.error_consumable_dates_contradict))
                    }
                    loweredMileage = plan.replaced.mapNotNull { it.replacementMileage }.maxOrNull()
                        ?.takeIf { plan.isActive && it > installationMileage }

                    // Закрывается моторное масло — уровень старого спрашиваем так же,
                    // как при замене с его экрана. Ответ приходит в answerOilLevel()
                    val closedOil = OilConsumptionCalculator.oilClosedBy(plan.closedNow)
                    val answer = oilLevelAnswer?.takeIf { it.first == closedOil?.id }?.second
                    if (closedOil != null && answer == null &&
                        appPreferences.oilConsumptionEnabled.first()
                    ) {
                        val car = carRepository.getCarByIdOnce(carId)
                        if (car != null) {
                            _state.value = _state.value.copy(
                                isSaving = false,
                                oilLevelQuestion = OilLevelQuestion(closedOil, car)
                            )
                            return@launchToEnd
                        }
                    }

                    val consumable = Consumable(
                        id = 0,
                        carId = carId,
                        category = currentState.category,
                        manufacturer = currentState.manufacturer.ifBlank { null },
                        articleNumber = currentState.articleNumber.ifBlank { null },
                        installationMileage = installationMileage,
                        installationDate = currentState.installationDate,
                        replacementMileage = plan.replacementMileage,
                        replacementDate = plan.replacementDate,
                        cost = OilAdditive.total(currentState.cost.toDecimalOrNull(), additive.savedCost),
                        additiveName = additive.savedName,
                        additiveCost = additive.savedCost,
                        isInstalledAtService = currentState.isInstalledAtService,
                        serviceCost = serviceCost,
                        volume = currentState.volume.toDecimalOrNull(),
                        replacementIntervalMileage = ConsumableFormRules.parseInterval(currentState.replacementIntervalMileage),
                        replacementIntervalDays = ConsumableFormRules.parseInterval(currentState.replacementIntervalDays),
                        isActive = plan.isActive,
                        oilLevelDropMl = plan.oilLevelDropMl,
                        oilLevelDropFraction = plan.oilLevelDropFraction,
                        notes = currentState.notes.ifBlank { null },
                        createdAt = currentTime,
                        updatedAt = currentTime
                    )
                    // Закрытие старого и вставка нового — вместе: сбой между ними оставлял
                    // категорию без текущего расходника
                    transaction.run {
                        plan.replaced.forEach { replaced ->
                            val base = if (answer != null && replaced.id == closedOil?.id) {
                                OilConsumptionCalculator.withLevelDrop(replaced, answer)
                            } else replaced
                            consumableRepository.updateConsumable(
                                base.copy(
                                    isActive = false,
                                    replacementDate = currentState.installationDate,
                                    replacementMileage = installationMileage,
                                    updatedAt = currentTime
                                )
                            )
                        }
                        consumableRepository.insertConsumable(consumable)
                    }
                }
                
                // Обновляем пробег автомобиля до максимального
                carRepository.updateCarMileageAfterEdit(
                    carId, currentState.originalConsumable?.installationMileage ?: loweredMileage, installationMileage
                )
                
                // Уведомляем о изменении данных
                dataChangeNotifier.notifyDataChanged()
                
                // Снимок currentState сделан до сохранения: набранное за это время
                // он бы откатил, а поля ввода во время сохранения не блокируются
                oilLevelAnswer = null
                removedLaterAnswer = null
                _state.value = _state.value.copy(isSaving = false, isSaved = true)
            } catch (e: Exception) {
                // Сообщения у исключения может не быть — без подстановки экран замирал молча
                // Не снимок currentState: он откатил бы набранное за время сохранения
                _state.value = _state.value.copy(
                    isSaving = false,
                    error = e.toUiText(R.string.error_save_failed)
                )
            }
        }
    }

    /** Ответ, стоит ли новый расходник сейчас: запоминаем и сохраняем форму заново */
    fun answerRemovedLater(isCurrent: Boolean) {
        val question = _state.value.removedLaterQuestion ?: return
        removedLaterAnswer = question.key to isCurrent
        _state.value = _state.value.copy(removedLaterQuestion = null)
        saveConsumable()
    }

    /** Отмена — форма остаётся открытой, ничего не сохранено */
    fun dismissRemovedLaterQuestion() {
        _state.value = _state.value.copy(removedLaterQuestion = null)
    }

    /** Ответ об уровне старого масла: запоминаем и сохраняем форму заново */
    fun answerOilLevel(input: OilLevelDropInput, dipstickVolume: Pair<Double, Boolean>?) {
        val question = _state.value.oilLevelQuestion ?: return
        viewModelScope.launch {
            dipstickVolume?.let { (volume, guess) ->
                carRepository.setOilDipstickVolume(question.car.id, volume, guess)
            }
            oilLevelAnswer = question.oldOil.id to input
            _state.value = _state.value.copy(oilLevelQuestion = null)
            saveConsumable()
        }
    }

    /** Отмена — форма остаётся открытой, ничего не сохранено */
    fun dismissOilLevelQuestion() {
        _state.value = _state.value.copy(oilLevelQuestion = null)
    }
}

/** 4.0 → «4», 4.2 → «4.2»: без хвостового «.0» в поле формы */
private fun formatLiters(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()

/** Введённое человеком — без ошибок и служебных полей, см. [FormEdits] */
private fun typedIn(state: AddConsumableState) = state.copy(
    categoryError = null,
    installationMileageError = null,
    costError = null,
    serviceCostError = null,
    volumeError = null,
    intervalMileageError = null,
    intervalDaysError = null,
    currentCarMileage = 0
)
