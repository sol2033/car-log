package com.carlog.presentation.screens.wheels

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.preferences.AppPreferences
import com.carlog.data.repository.CarRepository
import com.carlog.data.repository.ConsumableRepository
import com.carlog.data.repository.WheelRepository
import com.carlog.domain.model.Consumable
import com.carlog.domain.model.ConsumableCategories
import com.carlog.domain.model.TreadMeasurement
import com.carlog.domain.model.WheelData
import com.carlog.domain.model.WheelItem
import com.carlog.domain.model.WheelKind
import com.carlog.domain.model.WheelPosition
import com.carlog.domain.model.WheelRules
import com.carlog.domain.model.WheelSeason
import com.carlog.domain.model.WheelSet
import com.carlog.presentation.components.ActionErrors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class WheelsUiState(
    val data: WheelData = WheelData(),
    val currentMileage: Int = 0,
    val treadTracking: Boolean = false,
    /** Записи старой категории «Шины» — и перенесённые, и нет */
    val oldTires: List<Consumable> = emptyList(),
    val oldTiresHidden: Boolean = false,
    val isLoading: Boolean = true
) {
    val oldTiresToAdd: List<Consumable> get() = WheelRules.oldTiresToAdd(data, oldTires)
    fun oldPrice(item: WheelItem): Double? =
        item.sourceConsumableId?.takeIf { item.cost == null }?.let { id ->
            WheelRules.costShare(oldTires.firstOrNull { it.id == id }?.cost, item.position)
        }
    val seasonMissing: WheelSet? get() = WheelRules.activeSets(data).firstOrNull { it.season == WheelSeason.UNKNOWN }
}

@HiltViewModel
class WheelsViewModel @Inject constructor(
    private val wheelRepository: WheelRepository,
    private val carRepository: CarRepository,
    private val consumableRepository: ConsumableRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    private val appPreferences: AppPreferences,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L
    val actionErrors = ActionErrors()

    val state: StateFlow<WheelsUiState> = combine(
        wheelRepository.getWheels(carId), carRepository.getCarById(carId), appPreferences.treadTrackingEnabled,
        consumableRepository.getConsumablesByCategory(carId, ConsumableCategories.TIRES), appPreferences.oldTiresHidden(carId)
    ) { data, car, treads, oldTires, hidden ->
        WheelsUiState(data, car?.currentMileage ?: 0, treads, oldTires, hidden, isLoading = false)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), WheelsUiState())

    /** @param raisedTo пробег записи: машина могла проехать больше, чем было известно */
    private fun change(raisedTo: Int? = null, action: suspend () -> Unit) {
        actionErrors.launch(viewModelScope) {
            action()
            raisedTo?.let { carRepository.updateCarMileageIfNeeded(carId, it) }
            dataChangeNotifier.notifyDataChanged()
        }
    }

    fun mount(set: WheelSet, date: Long, mileage: Int, moveDiscs: Boolean) =
        change(mileage) { wheelRepository.mount(set, date, mileage, moveDiscs) }

    /** Шины из истории расходников — отдельным снятым комплектом */
    fun addOldTires(old: Consumable, season: WheelSeason, onAdded: (setId: Long) -> Unit) = change {
        onAdded(wheelRepository.addFromOldTires(old, season))
    }

    fun hideOldTires() {
        actionErrors.launch(viewModelScope) { appPreferences.hideOldTires(carId) }
    }

    fun editLastSwap(date: Long, mileage: Int) {
        val old = WheelRules.lastSwap(state.value.data)?.second
        change {
            wheelRepository.editLastSwap(carId, date, mileage)
            carRepository.updateCarMileageAfterEdit(carId, old, mileage)
        }
    }

    fun replaceFromReserve(
        set: WheelSet, kind: WheelKind, position: WheelPosition?, item: WheelItem, toReserve: Boolean, date: Long, mileage: Int
    ) = change(mileage) { wheelRepository.replace(set, kind, position, listOf(item), toReserve, date, mileage) }

    fun rotate(items: List<WheelItem>, rotation: WheelRules.Rotation) =
        change { wheelRepository.updateItems(WheelRules.rotate(items, rotation)) }

    fun retireSet(set: WheelSet, date: Long, mileage: Int) = change(mileage) { wheelRepository.retireSet(set, date, mileage) }

    fun retireItem(item: WheelItem) = change {
        wheelRepository.updateItems(
            listOf(item.copy(retiredDate = System.currentTimeMillis(), retiredMileage = state.value.currentMileage))
        )
    }

    /** Убрали в историю по ошибке — возвращаем, пробег сохраняется */
    fun returnFromHistory(item: WheelItem) = change { wheelRepository.returnFromHistory(item) }

    fun deleteSet(set: WheelSet) = delete({ it.setId == set.id && it.retiredDate == null }) { wheelRepository.deleteSet(set) }

    fun deleteItem(item: WheelItem) = delete({ it.id == item.id }) { wheelRepository.deleteItem(item) }

    private fun delete(which: (WheelItem) -> Boolean, action: suspend () -> Unit) {
        val data = state.value.data
        val items = data.items.filter(which)
        val ids = items.map { it.id }.toSet()
        val maxMileage = (items.flatMap { listOfNotNull(it.purchaseMileage, it.retiredMileage) } +
            data.usages.filter { it.itemId in ids }.flatMap { listOfNotNull(it.fromMileage, it.toMileage) } +
            data.treads.filter { it.itemId in ids }.map { it.mileage }).maxOrNull()
        change {
            action()
            maxMileage?.let { carRepository.updateCarMileageAfterDelete(carId, it) }
        }
    }

    fun addTreads(depths: Map<WheelItem, Double>, date: Long, mileage: Int) = change(mileage) {
        wheelRepository.addTreads(depths.map { (item, mm) ->
            TreadMeasurement(carId = carId, itemId = item.id, date = date, mileage = mileage, depthMm = mm)
        })
    }

    fun deleteTread(tread: TreadMeasurement) = change {
        wheelRepository.deleteTread(tread)
        carRepository.updateCarMileageAfterDelete(carId, tread.mileage)
    }
}
