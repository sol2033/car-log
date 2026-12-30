package com.carlog.presentation.screens.accidents

import com.carlog.util.FormEdits
import com.carlog.util.isFileInPlace
import com.carlog.util.existingFiles
import com.carlog.util.restoredDraft
import com.carlog.util.keepDraft
import com.carlog.data.local.DbTransaction
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.AccidentRepository
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.PartRepository
import com.carlog.domain.model.Accident
import com.carlog.domain.model.BreakdownFormRules
import com.carlog.domain.model.Part
import com.carlog.domain.model.PartBreakSplit
import com.carlog.presentation.components.EventPart
import com.carlog.presentation.components.orphanPhotosToDelete
import com.carlog.presentation.components.referencedEventPhotos
import com.carlog.util.FileHelper
import com.carlog.util.FormSave
import com.carlog.util.toMileageOrNull
import com.carlog.util.toDecimalOrNull
import com.carlog.util.toMoneyInput
import com.carlog.util.moneyInputError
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

data class AddAccidentState(
    val carId: Long = 0,
    val accidentId: Long? = null,
    
    val date: Long = System.currentTimeMillis(),
    val mileage: String = "",
    val location: String = "",
    val damageDescription: String = "",
    val severity: String = "Средняя",
    val isUserAtFault: Boolean = false,
    
    // Выплаты
    val hasOsagoPayout: Boolean = false,
    val osagoPayout: String = "",
    val hasKaskoPayout: Boolean = false,
    val kaskoPayout: String = "",
    val hasCulpritPayout: Boolean = false,
    val culpritPayout: String = "",

    // Компенсация пострадавшему — спрашивается, только когда виновник сам пользователь
    val hasCompensationPaid: Boolean = false,
    val compensationPaid: String = "",
    
    // Ремонт
    val usePartsForRepair: Boolean = true, // true = добавлять запчасти, false = общая стоимость
    val addedParts: List<EventPart> = emptyList(),
    val serviceCost: String = "",
    val totalRepairCost: String = "",
    /**
     * Стоимость ремонта, сохранённая без списка запчастей: «общая сумма» и «одни работы» в базе не
     * различаются. Пока пользователь не ввёл работы сам, они равны ей за вычетом добавленных
     * запчастей — раньше прежняя сумма целиком становилась работами, и ремонт удваивался.
     */
    val repairToSplit: Double? = null,
    
    // Медиа
    val photosPaths: List<String> = emptyList(),
    val documentPath: String? = null,
    // PDF, на который ссылается запись в БД (для чистки заменённых/несохранённых файлов)
    val originalDocumentPath: String? = null,

    val notes: String = "",

    // Сохраняется при редактировании, чтобы не затирать исходное время создания записи
    val createdAt: Long = 0L,
    // Пробег записи на момент загрузки: уменьшили — пробег машины пересчитывается
    val originalMileage: Int? = null,
    // Запчасти, привязанные к записи на момент загрузки: удалённые из списка нужно
    // удалить и из модуля «Запчасти»
    val originalPartIds: List<Long> = emptyList(),
    // Фото ДТП и его запчастей: исходные и все прошедшие через экран (для чистки файлов-сирот)
    val originalPhotos: Set<String> = emptySet(),
    val touchedPhotos: Set<String> = emptySet(),
    // Загружено ли редактируемое ДТП (до загрузки сохранять нельзя — будет дубликат)
    val isLoaded: Boolean = false,

    // Validation errors
    val mileageError: UiText? = null,
    val damageDescriptionError: UiText? = null,
    // Денежные поля: раньше неразобранный ввод («15к», «15 000») молча сохранялся как «не указано»
    val osagoPayoutError: UiText? = null,
    val kaskoPayoutError: UiText? = null,
    val culpritPayoutError: UiText? = null,
    val compensationPaidError: UiText? = null,
    val serviceCostError: UiText? = null,
    val totalRepairCostError: UiText? = null,
    
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val error: UiText? = null
) : java.io.Serializable {
    /** Есть ли подсвеченные поля: они обычно выше края экрана, и подсказка нужна у кнопки */
    val hasFieldErrors: Boolean
        get() = listOf(
            mileageError, damageDescriptionError, osagoPayoutError, kaskoPayoutError, culpritPayoutError,
            compensationPaidError, serviceCostError, totalRepairCostError
        ).any { it != null }

    /** Работы — остаток [repairToSplit] после запчастей из списка */
    internal fun withRepairSplit(): AddAccidentState {
        val total = repairToSplit ?: return this
        val labor = total - addedParts.sumOf { it.price }
        return copy(serviceCost = if (labor >= 0.005) labor.toMoneyInput() else "", serviceCostError = null)
    }
}

@HiltViewModel
class AddAccidentViewModel @Inject constructor(
    private val accidentRepository: AccidentRepository,
    private val partRepository: PartRepository,
    private val carRepository: CarRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    private val transaction: DbTransaction,
    savedStateHandle: SavedStateHandle
) : ViewModel() {
    
    private val _state = MutableStateFlow(AddAccidentState())
    val state: StateFlow<AddAccidentState> = _state.asStateFlow()
    
    /** Есть ли что терять при выходе из формы */
    val edits: FormEdits

    init {
        val carId = savedStateHandle.get<Long>("carId") ?: 0L
        val accidentId = savedStateHandle.get<Long>("accidentId")
        
        _state.value = _state.value.copy(carId = carId)
        
        // Пробег машины подставляем только для новой записи: иначе асинхронная подстановка
        // может выиграть гонку у загрузки и затереть пробег существующего ДТП
        val editedId = accidentId?.takeIf { it != -1L }
        val draft = savedStateHandle.restoredDraft<AddAccidentState>()
        edits = savedStateHandle.keepDraft(::typedIn) {
            _state.value.takeIf { !it.isSaving && !it.isSaved && it.accidentId == editedId }
                ?.copy(isLoading = false, error = null)
        }
        if (draft != null) {
            _state.value = draft.copy(
                photosPaths = draft.photosPaths.existingFiles(draft.originalPhotos),
                documentPath = draft.documentPath?.takeIf(::isFileInPlace),
                addedParts = draft.addedParts.map { it.copy(photosPaths = it.photosPaths.existingFiles(draft.originalPhotos)) }
            )
        } else if (accidentId != null && accidentId != -1L) {
            loadAccident(accidentId)
        } else {
            viewModelScope.launch {
                val car = carRepository.getCarById(carId).firstOrNull()
                car?.let {
                    _state.value = _state.value.copy(mileage = it.currentMileage.toString())
                }
            }
        }
    }
    
    private fun loadAccident(accidentId: Long) {
        viewModelScope.launch {
            try {
                _state.value = _state.value.copy(isLoading = true, error = null)
                
                val accident = accidentRepository.getAccidentById(accidentId).firstOrNull()
                if (accident != null) {
                    // Восстанавливаем список запчастей: раньше он не загружался, и сохранение
                    // отредактированного ДТП обнуляло стоимость ремонта и отвязывало запчасти
                    val linkedParts = accident.installedPartIds.orEmpty().mapNotNull { partId ->
                        partRepository.getPartById(partId).firstOrNull()
                    }
                    val addedParts = linkedParts.map { part ->
                        EventPart(
                            name = part.name,
                            manufacturer = part.manufacturer ?: "",
                            partNumber = part.partNumber ?: "",
                            price = part.price,
                            quantity = part.quantity,
                            notes = part.notes ?: "",
                            photosPaths = part.photosPaths ?: emptyList(),
                            showInPartsList = part.showInPartsList,
                            partId = part.id
                        )
                    }
                    val linkedPhotos = (accident.photosPaths.orEmpty() +
                        linkedParts.flatMap { it.photosPaths.orEmpty() }).toSet()
                    // Стоимость работ отдельно не хранится — она входит в repairCost
                    // вместе с запчастями, поэтому выделяем её обратно вычитанием.
                    // Остаток меньше копейки — хвост двоичной арифметики, а не работы
                    val partsSum = addedParts.sumOf { it.price }
                    val serviceCost = accident.repairCost?.minus(partsSum)?.takeIf { it >= 0.005 }

                    // Суммы — через toMoneyInput: Double.toString() давал в полях «1.2E7»
                    // у крупных выплат и «2800.2000000000003» у работ, выделенных вычитанием
                    _state.value = AddAccidentState(
                        carId = accident.carId,
                        accidentId = accident.id,
                        date = accident.date,
                        mileage = accident.mileage.toString(),
                        location = accident.location ?: "",
                        damageDescription = accident.damageDescription,
                        severity = accident.severity,
                        isUserAtFault = accident.isUserAtFault,
                        hasOsagoPayout = accident.osagoPayout != null,
                        osagoPayout = accident.osagoPayout?.toMoneyInput() ?: "",
                        hasKaskoPayout = accident.kaskoPayout != null,
                        kaskoPayout = accident.kaskoPayout?.toMoneyInput() ?: "",
                        hasCulpritPayout = accident.culpritPayout != null,
                        culpritPayout = accident.culpritPayout?.toMoneyInput() ?: "",
                        // У записей, заведённых до появления поля, здесь null — форма
                        // открывается с пустой галочкой, и дозаполнить можно в любой момент
                        hasCompensationPaid = accident.compensationPaid != null,
                        compensationPaid = accident.compensationPaid?.toMoneyInput() ?: "",
                        // Режим решают загруженные позиции, а не ссылки на них: повисшая
                        // ссылка (запчасть удалили в её модуле) открывала форму со списком,
                        // в котором пусто. Деньги при этом не теряются — сохранённая
                        // стоимость ремонта уже разобрана в totalRepairCost ниже
                        usePartsForRepair = addedParts.isNotEmpty(),
                        addedParts = addedParts,
                        serviceCost = serviceCost?.toMoneyInput() ?: "",
                        repairToSplit = accident.repairCost?.takeIf { addedParts.isEmpty() },
                        originalPartIds = linkedParts.map { it.id },
                        originalPhotos = linkedPhotos,
                        touchedPhotos = linkedPhotos,
                        totalRepairCost = accident.repairCost?.toMoneyInput() ?: "",
                        photosPaths = accident.photosPaths ?: emptyList(),
                        documentPath = accident.documentPath,
                        originalDocumentPath = accident.documentPath,
                        notes = accident.notes ?: "",
                        createdAt = accident.createdAt,
                        originalMileage = accident.mileage,
                        isLoaded = true,
                        isLoading = false
                    )
                } else {
                    _state.value = _state.value.copy(
                        isLoading = false,
                        error = UiText(R.string.error_accident_not_found)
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
    
    fun updateDate(date: Long) {
        _state.value = _state.value.copy(date = date)
    }
    
    fun updateMileage(mileage: String) {
        _state.value = _state.value.copy(
            mileage = mileage,
            mileageError = if (mileage.isNotBlank()) null else _state.value.mileageError
        )
    }
    
    fun updateLocation(location: String) {
        _state.value = _state.value.copy(location = location)
    }
    
    fun updateDamageDescription(description: String) {
        _state.value = _state.value.copy(
            damageDescription = description,
            damageDescriptionError = if (description.isNotBlank()) null else _state.value.damageDescriptionError
        )
    }
    
    fun updateSeverity(severity: String) {
        _state.value = _state.value.copy(severity = severity)
    }
    
    fun toggleUserAtFault(isAtFault: Boolean) {
        val currentState = _state.value
        _state.value = currentState.copy(
            isUserAtFault = isAtFault,
            // Если пользователь виновник, убираем ОСАГО и выплату от виновника
            hasOsagoPayout = if (isAtFault) false else currentState.hasOsagoPayout,
            osagoPayout = if (isAtFault) "" else currentState.osagoPayout,
            hasCulpritPayout = if (isAtFault) false else currentState.hasCulpritPayout,
            culpritPayout = if (isAtFault) "" else currentState.culpritPayout,
            // Компенсацию платит виновник: сменил роль на «пострадавший» — поле уходит
            // вместе с суммой, иначе она молча сохранилась бы у чужой по смыслу записи
            hasCompensationPaid = if (isAtFault) currentState.hasCompensationPaid else false,
            compensationPaid = if (isAtFault) currentState.compensationPaid else "",
            // Ошибка скрытого поля держала бы подсказку у кнопки
            osagoPayoutError = null, culpritPayoutError = null, compensationPaidError = null
        )
    }
    
    fun toggleOsagoPayout(has: Boolean) {
        _state.value = _state.value.copy(
            hasOsagoPayout = has,
            osagoPayout = if (!has) "" else _state.value.osagoPayout,
            osagoPayoutError = null
        )
    }
    
    fun updateOsagoPayout(amount: String) {
        _state.value = _state.value.copy(osagoPayout = amount, osagoPayoutError = null)
    }
    
    fun toggleKaskoPayout(has: Boolean) {
        _state.value = _state.value.copy(
            hasKaskoPayout = has,
            kaskoPayout = if (!has) "" else _state.value.kaskoPayout,
            kaskoPayoutError = null
        )
    }
    
    fun updateKaskoPayout(amount: String) {
        _state.value = _state.value.copy(kaskoPayout = amount, kaskoPayoutError = null)
    }
    
    fun toggleCulpritPayout(has: Boolean) {
        _state.value = _state.value.copy(
            hasCulpritPayout = has,
            culpritPayout = if (!has) "" else _state.value.culpritPayout,
            culpritPayoutError = null
        )
    }
    
    fun toggleCompensationPaid(has: Boolean) {
        _state.value = _state.value.copy(
            hasCompensationPaid = has,
            compensationPaid = if (!has) "" else _state.value.compensationPaid,
            compensationPaidError = null
        )
    }

    fun updateCompensationPaid(amount: String) {
        _state.value = _state.value.copy(compensationPaid = amount, compensationPaidError = null)
    }

    fun updateCulpritPayout(amount: String) {
        _state.value = _state.value.copy(culpritPayout = amount, culpritPayoutError = null)
    }
    
    fun toggleRepairMethod(usePartsForRepair: Boolean) {
        _state.value = _state.value.copy(
            usePartsForRepair = usePartsForRepair,
            serviceCostError = null,
            totalRepairCostError = null
        )
    }
    
    fun addPart(part: EventPart) {
        val currentState = _state.value
        _state.value = currentState.copy(
            addedParts = currentState.addedParts + part,
            touchedPhotos = currentState.touchedPhotos + part.photosPaths
        ).withRepairSplit()
    }

    fun updatePart(index: Int, part: EventPart) {
        val parts = _state.value.addedParts
        if (index !in parts.indices) return
        _state.value = _state.value.copy(
            addedParts = parts.toMutableList().apply { set(index, part) },
            touchedPhotos = _state.value.touchedPhotos + part.photosPaths
        ).withRepairSplit()
    }

    fun removePart(index: Int) {
        val parts = _state.value.addedParts
        if (index !in parts.indices) return
        // Файлы удалённой позиции подчистятся при сохранении или уходе с экрана
        _state.value = _state.value.copy(
            addedParts = parts.toMutableList().apply { removeAt(index) }
        ).withRepairSplit()
    }

    /** Фото убрали в диалоге — запоминаем, чтобы удалить файл вместе с остальными сиротами */
    fun onPartPhotoDiscarded(path: String) {
        _state.value = _state.value.copy(
            touchedPhotos = _state.value.touchedPhotos + path
        )
    }
    
    fun updateServiceCost(cost: String) {
        _state.value = _state.value.copy(serviceCost = cost, serviceCostError = null, repairToSplit = null)
    }
    
    fun updateTotalRepairCost(cost: String) {
        val current = _state.value
        _state.value = current.copy(
            totalRepairCost = cost,
            totalRepairCostError = null,
            repairToSplit = current.repairToSplit?.let { cost.toDecimalOrNull() ?: 0.0 }
        ).withRepairSplit()
    }
    
    fun addPhoto(photoPath: String) {
        val currentState = _state.value
        _state.value = currentState.copy(
            photosPaths = currentState.photosPaths + photoPath,
            touchedPhotos = currentState.touchedPhotos + photoPath
        )
    }
    
    /** Файл удалит чистка сирот после сохранения: при отказе от правки фото ещё нужно */
    fun removePhoto(photoPath: String) {
        val currentState = _state.value
        _state.value = currentState.copy(
            photosPaths = currentState.photosPaths - photoPath
        )
    }
    
    fun updateDocumentPath(path: String?) {
        // Пользователь выбрал PDF повторно — предыдущий выбранный файл больше никому не нужен
        // (файл, на который ссылается запись в БД, не трогаем до сохранения)
        val previous = _state.value.documentPath
        if (previous != null && previous != path &&
            previous != _state.value.originalDocumentPath && isLocalFile(previous)
        ) {
            FileHelper.deleteFile(previous)
        }
        _state.value = _state.value.copy(documentPath = path)
    }

    /** Старые записи хранят сырой content:// URI — такие файлы нам не принадлежат */
    private fun isLocalFile(path: String) = !path.startsWith("content://")

    /** Сохранение доводится до конца и после ухода с экрана — см. [FormSave] */
    private val formSave = FormSave { deleteUnsavedFiles() }

    private fun deleteUnsavedFiles() {
        // Пользователь выбрал PDF (файл уже скопирован в хранилище), но ушёл без сохранения —
        // чистим файл-сироту. Файл, на который ссылается запись в БД, не трогаем.
        val currentState = _state.value
        if (!currentState.isSaved) {
            val current = currentState.documentPath
            if (current != null && current != currentState.originalDocumentPath && isLocalFile(current)) {
                FileHelper.deleteFile(current)
            }
            // Фото ДТП и запчастей, выбранные в этот заход, тоже никому не принадлежат
            FileHelper.deleteFiles(
                orphanPhotosToDelete(
                    touchedPhotos = currentState.touchedPhotos,
                    referencedPhotos = currentState.originalPhotos
                )
            )
        }
    }

    override fun onCleared() {
        formSave.onCleared()
        super.onCleared()
    }
    
    fun updateNotes(notes: String) {
        _state.value = _state.value.copy(notes = notes)
    }
    
    fun saveAccident() {
        val currentState = _state.value

        // Запись ещё не догрузилась — сохранять нельзя: вставка создала бы дубликат
        if (currentState.accidentId != null && !currentState.isLoaded) return
        // Второе нажатие до того, как кнопка погасла (или пока экран закрывается),
        // запускало второе сохранение — у новой записи появлялся дубликат
        if (currentState.isSaving || currentState.isSaved) return

        // Validation
        val mileageError = BreakdownFormRules.mileageError(currentState.mileage)
        val damageDescriptionError = if (currentState.damageDescription.isBlank()) UiText(R.string.error_required_field) else null
        // Проверяем только видимые поля: скрытые (галочка снята, другой способ ремонта)
        // при сохранении всё равно не пишутся
        val osagoPayoutError = if (currentState.hasOsagoPayout) moneyInputError(currentState.osagoPayout) else null
        val kaskoPayoutError = if (currentState.hasKaskoPayout) moneyInputError(currentState.kaskoPayout) else null
        val culpritPayoutError = if (currentState.hasCulpritPayout) moneyInputError(currentState.culpritPayout) else null
        val compensationPaidError = if (currentState.isUserAtFault && currentState.hasCompensationPaid) {
            moneyInputError(currentState.compensationPaid)
        } else null
        val serviceCostError = if (currentState.usePartsForRepair) moneyInputError(currentState.serviceCost) else null
        val totalRepairCostError = if (!currentState.usePartsForRepair) moneyInputError(currentState.totalRepairCost) else null

        if (mileageError != null || damageDescriptionError != null ||
            osagoPayoutError != null || kaskoPayoutError != null || culpritPayoutError != null ||
            compensationPaidError != null || serviceCostError != null || totalRepairCostError != null
        ) {
            _state.value = currentState.copy(
                mileageError = mileageError,
                damageDescriptionError = damageDescriptionError,
                osagoPayoutError = osagoPayoutError,
                kaskoPayoutError = kaskoPayoutError,
                culpritPayoutError = culpritPayoutError,
                compensationPaidError = compensationPaidError,
                serviceCostError = serviceCostError,
                totalRepairCostError = totalRepairCostError
            )
            return
        }
        
        // Флаг ставится до запуска корутины: внутри неё он появлялся бы с задержкой диспетчера
        _state.value = currentState.copy(isSaving = true, error = null)
        formSave.launch(viewModelScope) {
            try {
                val currentTime = System.currentTimeMillis()
                // Пробег разбираем один раз: раньше toInt() по сырой строке стоял
                // в четырёх местах и ронял сохранение в catch
                val mileage = currentState.mileage.toMileageOrNull() ?: 0
                
                // Рассчитываем стоимость ремонта
                val repairCost = if (currentState.usePartsForRepair) {
                    val partsCost = currentState.addedParts.sumOf { it.price }
                    val serviceCostValue = currentState.serviceCost.toDecimalOrNull() ?: 0.0
                    partsCost + serviceCostValue
                } else {
                    currentState.totalRepairCost.toDecimalOrNull()
                }
                
                // Запчасти и сама запись — одной транзакцией: сбой посередине оставлял
                // запчасти без ДТП (и они считались отдельными покупками)
                transaction.run {
                    // Пробеги удалённых и опустившихся запчастей: на них мог держаться пробег машины
                    val removedMileages = mutableListOf<Int>()
                    // Создаем или обновляем запчасти.
                    // Уже сохранённые (с partId) обновляются, а не вставляются заново —
                    // иначе каждое редактирование плодило бы дубликаты в модуле «Запчасти»
                    val installedPartIds = if (currentState.usePartsForRepair && currentState.addedParts.isNotEmpty()) {
                        currentState.addedParts.map { addedPart ->
                            val existing = addedPart.partId?.let { partRepository.getPartById(it).firstOrNull() }
                            if (existing != null) {
                                if (existing.installMileage > mileage) removedMileages += existing.installMileage
                                partRepository.updatePart(
                                    existing.copy(
                                        name = addedPart.name,
                                        manufacturer = addedPart.manufacturer.ifBlank { null },
                                        partNumber = addedPart.partNumber.ifBlank { null },
                                        installDate = currentState.date,
                                        installMileage = mileage,
                                        // Ресурс сломанной запчасти отсчитывается от установки
                                        mileageDriven = PartBreakSplit.drivenMileage(mileage, existing.breakdownMileage)
                                            ?: existing.mileageDriven,
                                        // Метку могли сменить на экране запчасти — в ДТП она возвращается
                                        installationType = "ДТП",
                                        price = addedPart.price,
                                        quantity = addedPart.quantity,
                                        photosPaths = addedPart.photosPaths.ifEmpty { null },
                                        notes = partNotes(addedPart.notes, currentState.date),
                                        showInPartsList = addedPart.showInPartsList,
                                        updatedAt = currentTime
                                    )
                                )
                                existing.id
                            } else {
                                partRepository.insertPart(
                                    Part(
                                        carId = currentState.carId,
                                        name = addedPart.name,
                                        manufacturer = addedPart.manufacturer.ifBlank { null },
                                        partNumber = addedPart.partNumber.ifBlank { null },
                                        installDate = currentState.date,
                                        installMileage = mileage,
                                        installationType = "ДТП",
                                        price = addedPart.price,
                                        quantity = addedPart.quantity,
                                        servicePrice = null,
                                        photosPaths = addedPart.photosPaths.ifEmpty { null },
                                        notes = partNotes(addedPart.notes, currentState.date),
                                        // Мелочь вроде клипс и герметика можно не тащить в модуль
                                        // «Запчасти»: стоимость и привязка к аварии сохраняются
                                        showInPartsList = addedPart.showInPartsList,
                                        createdAt = currentTime,
                                        updatedAt = currentTime
                                    )
                                )
                            }
                        }
                    } else null

                    // Запчасти, убранные из списка (или весь список — при переходе на общую сумму),
                    // больше не относятся к ДТП и удаляются из модуля «Запчасти»
                    val keptPartIds = installedPartIds?.toSet() ?: emptySet()
                    currentState.originalPartIds.filterNot { keptPartIds.contains(it) }.forEach { partId ->
                        // Фото — не здесь: при откате транзакции они ещё нужны. Их удалит чистка
                        // сирот после фиксации (они в «затронутых» и больше никем не заняты)
                        partRepository.getPartById(partId).firstOrNull()?.let {
                            partRepository.deletePart(it, deleteFiles = false)
                            removedMileages += listOfNotNull(it.installMileage, it.breakdownMileage)
                        }
                    }

                    val accident = Accident(
                        id = currentState.accidentId ?: 0,
                        carId = currentState.carId,
                        date = currentState.date,
                        mileage = mileage,
                        location = currentState.location.ifBlank { null },
                        damageDescription = currentState.damageDescription,
                        severity = currentState.severity,
                        isUserAtFault = currentState.isUserAtFault,
                        osagoPayout = if (currentState.hasOsagoPayout) currentState.osagoPayout.toDecimalOrNull() else null,
                        kaskoPayout = if (currentState.hasKaskoPayout) currentState.kaskoPayout.toDecimalOrNull() else null,
                        culpritPayout = if (currentState.hasCulpritPayout) currentState.culpritPayout.toDecimalOrNull() else null,
                        // Не отмечено — null, а не ноль: «не указано» и «не платил» это разное,
                        // и у старых записей поле обязано остаться пустым, пока его не заполнят
                        compensationPaid = if (currentState.isUserAtFault && currentState.hasCompensationPaid) {
                            currentState.compensationPaid.toDecimalOrNull()
                        } else {
                            null
                        },
                        installedPartIds = installedPartIds,
                        repairCost = repairCost,
                        photosPaths = currentState.photosPaths.ifEmpty { null },
                        documentPath = currentState.documentPath,
                        notes = currentState.notes.ifBlank { null },
                        createdAt = if (currentState.accidentId != null) currentState.createdAt else currentTime,
                        updatedAt = currentTime
                    )
                
                    if (currentState.accidentId != null) {
                        accidentRepository.updateAccident(accident)
                    } else {
                        accidentRepository.insertAccident(accident)
                    }
                
                    carRepository.updateCarMileageAfterEdit(currentState.carId, currentState.originalMileage, mileage)
                    removedMileages.maxOrNull()?.let {
                        carRepository.updateCarMileageAfterDelete(currentState.carId, it)
                    }
                }

                // Фото, на которые после сохранения никто не ссылается (после фиксации записи)
                FileHelper.deleteFiles(
                    orphanPhotosToDelete(
                        touchedPhotos = currentState.touchedPhotos,
                        referencedPhotos = referencedEventPhotos(
                            eventPhotos = currentState.photosPaths,
                            parts = currentState.addedParts,
                            // Стоимость ремонта общей суммой — запчасти не сохраняются,
                            // а прежние удалены выше
                            keepsParts = currentState.usePartsForRepair
                        )
                    )
                )

                // PDF заменили — файл, на который ссылалась старая версия записи, больше не нужен
                val originalDocument = currentState.originalDocumentPath
                if (originalDocument != null && originalDocument != currentState.documentPath &&
                    isLocalFile(originalDocument)
                ) {
                    FileHelper.deleteFile(originalDocument)
                }

                // Уведомляем об изменении данных для авто-бэкапа
                dataChangeNotifier.notifyDataChanged()
                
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
    
    /**
     * Заметка запчасти. Подставленная приложением следует за датой аварии: раньше после правки
     * даты в ней оставалась прежняя. Написанное пользователем не меняется.
     */
    private fun partNotes(notes: String, accidentDate: Long): String =
        if (notes.isBlank() || AUTO_PART_NOTE.matches(notes)) autoPartNoteStart() + formatDate(accidentDate)
        else notes

    private fun formatDate(timestamp: Long): String {
        val sdf = java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.getDefault())
        return sdf.format(java.util.Date(timestamp))
    }

    private companion object {
        const val AUTO_NOTE_RU = "Установлена после ДТП "
        const val AUTO_NOTE_EN = "Installed after the accident on "

        /** На любом из языков: язык могли сменить после первого сохранения */
        val AUTO_PART_NOTE = Regex("""($AUTO_NOTE_RU|$AUTO_NOTE_EN)\d{2}\.\d{2}\.\d{4}""")

        // Заметка уходит в базу готовым текстом, а Context во ViewModel нет: язык приложения —
        // локаль по умолчанию, как у подписей статистики
        fun autoPartNoteStart() =
            if (java.util.Locale.getDefault().language == "en") AUTO_NOTE_EN else AUTO_NOTE_RU
    }
}

/** Введённое человеком — без ошибок и служебных полей, см. [FormEdits] */
private fun typedIn(state: AddAccidentState) = state.copy(
    mileageError = null,
    damageDescriptionError = null,
    osagoPayoutError = null,
    kaskoPayoutError = null,
    culpritPayoutError = null,
    compensationPaidError = null,
    serviceCostError = null,
    totalRepairCostError = null,
    touchedPhotos = emptySet()
)
