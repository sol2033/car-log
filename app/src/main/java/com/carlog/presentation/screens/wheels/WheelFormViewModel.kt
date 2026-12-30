package com.carlog.presentation.screens.wheels

import com.carlog.util.FormEdits
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.R
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ConsumableRepository
import com.carlog.data.repository.WheelRepository
import com.carlog.domain.model.BreakdownFormRules
import com.carlog.domain.model.ConsumableCategories
import com.carlog.domain.model.QuantityPriceInput
import com.carlog.domain.model.WheelData
import com.carlog.domain.model.WheelItem
import com.carlog.domain.model.WheelItemInput
import com.carlog.domain.model.WheelKind
import com.carlog.domain.model.WheelPosition
import com.carlog.domain.model.WheelRules
import com.carlog.domain.model.WheelSeason
import com.carlog.domain.model.WheelSet
import com.carlog.util.UiText
import com.carlog.util.keepDraft
import com.carlog.util.launchToEnd
import com.carlog.util.restoredDraft
import com.carlog.util.toMileageOrNull
import com.carlog.util.toUiText
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Что открыто: комплект целиком (новый или правка) или новые шины/диски взамен прежних */
enum class WheelFormMode { NEW_SET, EDIT_SET, REPLACE }

data class WheelFormState(
    val mode: WheelFormMode = WheelFormMode.NEW_SET,
    val original: WheelSet? = null,
    val season: WheelSeason = WheelSeason.SUMMER,
    val name: String = "",
    val notes: String = "",
    val tires: List<WheelItemInput> = emptyList(),
    val discs: List<WheelItemInput> = emptyList(),
    // Одинаковые колёса ещё можно собрать обратно в комплект
    val canMergeTires: Boolean = true,
    val canMergeDiscs: Boolean = true,
    // Диски комплекта уже в базе: в форме их не убрать, для этого есть «Удалить»
    val discsSaved: Boolean = false,
    // Новый комплект: стоит ли сейчас. У замены — когда и на каком пробеге
    val mounted: Boolean = false,
    val date: Long = 0,
    val mileage: String = "",
    val otherSetHasDiscs: Boolean = false,
    val moveDiscs: Boolean = true,
    val toReserve: Boolean = false,
    /** Есть что снимать: без старых спрашивать, куда их деть, незачем */
    val hasOld: Boolean = false,
    val position: WheelPosition? = null,
    val showErrors: Boolean = false,
    val isLoading: Boolean = true,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val error: UiText? = null
) : java.io.Serializable {
    val seasonMissing: Boolean get() = mode != WheelFormMode.REPLACE && season == WheelSeason.UNKNOWN
    val isSpare: Boolean get() = season == WheelSeason.SPARE
    val asksDate: Boolean get() = mode == WheelFormMode.REPLACE || (mode == WheelFormMode.NEW_SET && mounted && !isSpare)
    val mileageError: UiText? get() = if (asksDate) BreakdownFormRules.mileageError(mileage) else null
}

@HiltViewModel
class WheelFormViewModel @Inject constructor(
    private val wheelRepository: WheelRepository,
    private val carRepository: CarRepository,
    private val consumableRepository: ConsumableRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L
    private val setId: Long? = savedStateHandle.get<Long>("setId")?.takeIf { it > 0 }
    private val spare: Boolean = savedStateHandle.get<Boolean>("spare") ?: false
    private val kind: WheelKind? = savedStateHandle.get<String>("kind")?.let { name -> WheelKind.entries.find { it.name == name } }
    private val position: WheelPosition? =
        savedStateHandle.get<String>("position")?.let { name -> WheelPosition.entries.find { it.name == name } }

    private val _state = MutableStateFlow(WheelFormState())
    val state: StateFlow<WheelFormState> = _state.asStateFlow()

    private var originalItems: List<WheelItem> = emptyList()

    /** Есть ли что терять при выходе из формы */
    val edits: FormEdits

    init {
        val draft = savedStateHandle.restoredDraft<WheelFormState>()
        edits = savedStateHandle.keepDraft(::typedIn) { _state.value.takeIf { !it.isLoading && !it.isSaving && !it.isSaved }?.copy(error = null) }
        viewModelScope.launch {
            try {
                load(draft)
            } catch (e: Exception) {
                _state.value = _state.value.copy(isLoading = false, error = e.toUiText(R.string.error_loading))
            }
        }
    }

    private suspend fun load(draft: WheelFormState?) {
        val data = wheelRepository.getWheels(carId).first()
        val set = data.sets.firstOrNull { it.id == setId }
        originalItems = set?.let { WheelRules.itemsOf(data, it.id) }.orEmpty()
        if (draft != null) {
            _state.value = draft
            return
        }
        val now = System.currentTimeMillis()
        val mileage = carRepository.getCarByIdOnce(carId)?.currentMileage?.toString().orEmpty()
        val base = WheelFormState(date = now, mileage = mileage, isLoading = false)
        _state.value = when {
            set != null && kind != null -> replacing(base, data, set, kind)
            set != null -> editing(base, data, set, oldPrices())
            else -> base.copy(
                season = if (spare) WheelSeason.SPARE else suggestedSeason(data),
                tires = listOf(blank(WheelKind.TIRE, if (spare) 1 else WheelRules.WHEELS, now, mileage)),
                mounted = !spare && WheelRules.mountedSet(data) == null,
                otherSetHasDiscs = WheelRules.mountedSet(data)?.let { current ->
                    WheelRules.itemsOf(data, current.id).any { it.kind == WheelKind.DISC }
                } == true
            )
        }
    }

    /** Летние уже заведены — следующий комплект, скорее всего, зимний */
    private fun suggestedSeason(data: WheelData): WheelSeason {
        val seasons = WheelRules.activeSets(data).map { it.season }
        return if (WheelSeason.SUMMER in seasons && WheelSeason.WINTER !in seasons) WheelSeason.WINTER else WheelSeason.SUMMER
    }

    private suspend fun oldPrices(): Map<Long, Double?> =
        if (originalItems.none { it.sourceConsumableId != null }) emptyMap()
        else consumableRepository.getConsumablesByCategory(carId, ConsumableCategories.TIRES).first().associate { it.id to it.cost }

    private fun editing(base: WheelFormState, data: WheelData, set: WheelSet, oldPrices: Map<Long, Double?>): WheelFormState {
        val (tires, discs) = originalItems.partition { it.kind == WheelKind.TIRE }
        return base.copy(
            mode = WheelFormMode.EDIT_SET, original = set, season = set.season,
            name = set.name.orEmpty(), notes = set.notes.orEmpty(),
            tires = tires.map { WheelItemInput.fromSaved(it, oldPrices[it.sourceConsumableId]) }, discs = discs.map { WheelItemInput.fromSaved(it) },
            canMergeTires = tires.size <= 1 || WheelRules.canMerge(data, tires),
            canMergeDiscs = discs.size <= 1 || WheelRules.canMerge(data, discs),
            discsSaved = discs.isNotEmpty()
        )
    }

    private fun replacing(base: WheelFormState, data: WheelData, set: WheelSet, kind: WheelKind): WheelFormState {
        val quantity = if (position != null || set.season == WheelSeason.SPARE) 1 else WheelRules.WHEELS
        val input = blank(kind, quantity, base.date, base.mileage)
        return base.copy(
            mode = WheelFormMode.REPLACE, original = set, season = set.season, position = position,
            hasOld = WheelRules.itemsOf(data, set.id)
                .any { it.kind == kind && (position == null || it.position == null || it.position == position) },
            tires = if (kind == WheelKind.TIRE) listOf(input) else emptyList(),
            discs = if (kind == WheelKind.DISC) listOf(input) else emptyList()
        )
    }

    private fun blank(kind: WheelKind, quantity: Int, date: Long, mileage: String) = WheelItemInput(
        kind = kind, price = QuantityPriceInput(quantity = quantity), purchaseDate = date, purchaseMileage = mileage
    )

    fun update(change: (WheelFormState) -> WheelFormState) {
        if (_state.value.isSaving) return
        _state.value = change(_state.value).copy(error = null)
    }

    fun updateItem(kind: WheelKind, index: Int, input: WheelItemInput) = update { state ->
        fun List<WheelItemInput>.set() = mapIndexed { i, item -> if (i == index) input else item }
        if (kind == WheelKind.TIRE) state.copy(tires = state.tires.set()) else state.copy(discs = state.discs.set())
    }

    /** «Разные на каждом колесе» */
    fun setDifferent(kind: WheelKind, different: Boolean) = update { state ->
        val current = if (kind == WheelKind.TIRE) state.tires else state.discs
        val changed = when {
            current.isEmpty() || different == (current.size > 1) -> current
            different -> WheelItemInput.split(current.first())
            else -> listOf(WheelItemInput.merge(current))
        }
        if (kind == WheelKind.TIRE) state.copy(tires = changed) else state.copy(discs = changed)
    }

    /** Добавить шины или диски в комплект, где их нет, или убрать ещё не сохранённые */
    fun setPresent(kind: WheelKind, present: Boolean) = update { state ->
        val items = if (!present) emptyList() else listOf(
            blank(kind, if (state.isSpare) 1 else WheelRules.WHEELS, state.date, state.mileage)
        )
        if (kind == WheelKind.TIRE) state.copy(tires = items) else state.copy(discs = items)
    }

    fun save() {
        val state = _state.value
        if (state.isLoading || state.isSaving || state.isSaved) return
        val inputs = (state.tires + state.discs).map {
            // У замены дата и пробег одни: купили и поставили
            if (state.mode == WheelFormMode.REPLACE) it.copy(purchaseDate = state.date, purchaseMileage = state.mileage) else it
        }
        val error = when {
            state.seasonMissing -> UiText(R.string.wheel_season_required)
            inputs.isEmpty() -> UiText(R.string.wheel_error_empty)
            state.mileageError != null || inputs.any { it.hasError } -> UiText(R.string.wheel_error_fields)
            else -> null
        }
        if (error != null) {
            _state.value = state.copy(error = error, showErrors = true)
            return
        }
        _state.value = state.copy(isSaving = true, error = null)
        viewModelScope.launchToEnd {
            try {
                write(state, inputs)
                dataChangeNotifier.notifyDataChanged()
                _state.value = _state.value.copy(isSaving = false, isSaved = true)
            } catch (e: Exception) {
                _state.value = _state.value.copy(isSaving = false, error = e.toUiText(R.string.error_save_failed))
            }
        }
    }

    private suspend fun write(state: WheelFormState, inputs: List<WheelItemInput>) {
        val now = System.currentTimeMillis()
        val drafts = inputs.map { input ->
            val original = originalItems.firstOrNull { it.id == (input.splitFrom ?: input.id) }
            WheelRepository.Draft(input.toItem(original, carId, now), input.splitFrom)
        }
        val name = state.name.trim().ifBlank { null }
        val notes = state.notes.trim().ifBlank { null }
        val mileage = state.mileage.toMileageOrNull() ?: 0
        val set = state.original
        when (state.mode) {
            WheelFormMode.NEW_SET -> wheelRepository.createSet(
                WheelSet(carId = carId, season = state.season, name = name, notes = notes, createdAt = now, updatedAt = now),
                drafts, (state.date to mileage).takeIf { state.asksDate },
                moveDiscs = state.discs.isEmpty() && state.otherSetHasDiscs && state.moveDiscs
            )
            WheelFormMode.EDIT_SET -> wheelRepository.updateSet(
                set!!.copy(season = state.season, name = name, notes = notes, updatedAt = now), drafts
            )
            WheelFormMode.REPLACE -> wheelRepository.replace(
                set!!, inputs.first().kind, state.position, drafts.map { it.item }, state.toReserve, state.date, mileage
            )
        }
        val saved = drafts.maxOf { it.item.purchaseMileage }.let { if (state.asksDate) maxOf(it, mileage) else it }
        carRepository.updateCarMileageAfterEdit(carId, originalItems.maxOfOrNull { it.purchaseMileage }.takeIf { state.mode == WheelFormMode.EDIT_SET }, saved)
    }
}

/** Введённое человеком — без ошибок и служебных полей, см. [FormEdits] */
private fun typedIn(state: WheelFormState) = state.copy(
    showErrors = false
)
