package com.carlog.presentation.screens.integrity

import kotlinx.coroutines.CancellationException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.integrity.DataIntegrityChecker
import com.carlog.data.integrity.EventCandidate
import com.carlog.data.integrity.IntegrityFinding
import com.carlog.data.preferences.IntegrityPreferences
import com.carlog.data.repository.CarRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.carlog.R
import com.carlog.util.launchToEnd
import com.carlog.util.UiText
import com.carlog.util.toUiText

data class DataCheckUiState(
    val isLoading: Boolean = true,
    val findings: List<IntegrityFinding> = emptyList(),
    /** Сколько находок скрыто пользователем (кнопкой «Оставить как есть») */
    val hiddenCount: Int = 0,
    val showHidden: Boolean = false,
    val error: UiText? = null
)

@HiltViewModel
class DataCheckViewModel @Inject constructor(
    private val checker: DataIntegrityChecker,
    private val preferences: IntegrityPreferences,
    private val dataChangeNotifier: DataChangeNotifier,
    private val carRepository: CarRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(DataCheckUiState())
    val uiState: StateFlow<DataCheckUiState> = _uiState.asStateFlow()

    init {
        rescan()
    }

    fun rescan() = scan(failure = null)

    /** @param failure почему не удалось исправление — остаётся на экране вместе со свежим списком */
    private fun scan(failure: UiText?) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = failure)
            try {
                val all = checker.scan()
                val ignored = preferences.ignoredFindings.firstOrNull().orEmpty()
                val visible = if (_uiState.value.showHidden) all else all.filterNot { ignored.contains(it.id) }

                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    findings = visible,
                    hiddenCount = all.count { ignored.contains(it.id) }
                )
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isLoading = false,
                    error = e.toUiText(R.string.error_data_check)
                )
            }
        }
    }

    fun toggleShowHidden() {
        _uiState.value = _uiState.value.copy(showHidden = !_uiState.value.showHidden)
        rescan()
    }

    fun ignoreFinding(finding: IntegrityFinding) {
        viewModelScope.launchToEnd {
            preferences.ignore(finding.id)
            rescan()
        }
    }

    fun restoreHidden() {
        viewModelScope.launchToEnd {
            preferences.clearIgnored()
            rescan()
        }
    }

    fun linkPart(finding: IntegrityFinding.UnlinkedPart, candidate: EventCandidate, remainderName: String) = fix {
        checker.linkPartToEvent(finding.part.id, candidate, remainderName)
    }

    fun applyAccidentRepairCost(finding: IntegrityFinding.AccidentWithoutRepairCost, serviceCost: Double) = fix {
        checker.setAccidentRepairCost(finding.accident.id, finding.linkedPartsSum + serviceCost)
    }

    fun alignBreakdownCost(finding: IntegrityFinding.BreakdownCostMismatch) = fix {
        checker.alignBreakdownPartsCost(finding.breakdown.id, finding.positionsSum)
    }

    fun setPurchaseInfo(finding: IntegrityFinding.CarWithoutPurchaseInfo, date: Long, mileage: Int) = fix {
        checker.setPurchaseInfo(finding.car.id, date, mileage)
    }

    fun keepSingleActiveConsumable(finding: IntegrityFinding.DuplicateActiveConsumables) = fix {
        val carId = finding.consumables.first().carId
        checker.keepSingleActiveConsumable(carId, finding.category)
    }

    fun repairConsumableActivity(finding: IntegrityFinding.StaleActiveConsumable) = fix {
        val carId = finding.active.carId
        // Снятая ошибочная замена (160 000 вместо 16 000) могла держать пробег машины
        checker.repairConsumableActivity(carId, finding.category)
            ?.let { carRepository.updateCarMileageAfterDelete(carId, it) }
    }

    /** Общая обвязка исправления: применить, уведомить бэкап, пересканировать */
    private fun fix(action: suspend () -> Unit) {
        viewModelScope.launchToEnd {
            val failure = try {
                action()
                dataChangeNotifier.notifyDataChanged()
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.toUiText(R.string.error_data_fix)
            }
            scan(failure)
        }
    }
}
