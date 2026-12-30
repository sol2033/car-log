package com.carlog.presentation.screens.documents

import java.time.LocalDate
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.repository.CarDocumentRepository
import com.carlog.domain.model.CarDocument
import com.carlog.domain.model.DocumentTypes
import com.carlog.util.DocumentStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject
import com.carlog.R
import com.carlog.util.UiText
import com.carlog.util.toUiText

data class DocumentWithStatus(
    val type: String,
    val document: CarDocument?,
    val statusInfo: DocumentStatus.StatusInfo?
)

sealed class DocumentsUiState {
    object Loading : DocumentsUiState()
    data class Success(
        val activeDocuments: List<DocumentWithStatus>,
        val archivedDocuments: List<CarDocument>
    ) : DocumentsUiState()
    data class Error(val message: UiText) : DocumentsUiState()
}

@HiltViewModel
class DocumentsViewModel @Inject constructor(
    private val documentRepository: CarDocumentRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val carId: Long = savedStateHandle.get<Long>("carId") ?: 0L

    private val _uiState = MutableStateFlow<DocumentsUiState>(DocumentsUiState.Loading)
    val uiState: StateFlow<DocumentsUiState> = _uiState.asStateFlow()

    /** День, на который посчитаны сроки */
    private val today = MutableStateFlow(LocalDate.now())

    init {
        loadDocuments()
    }

    /** Экран снова на виду: если наступил новый день, сроки пересчитываются */
    fun refreshToday(now: LocalDate = LocalDate.now()) {
        today.value = now
    }

    private fun loadDocuments() {
        viewModelScope.launch {
            combine<List<CarDocument>, List<CarDocument>, LocalDate, DocumentsUiState>(
                documentRepository.getActiveDocuments(carId),
                documentRepository.getArchivedDocuments(carId),
                today
            ) { active, archived, _ ->
                val activeByType = active.groupBy { it.type }

                // Плитки стандартных типов — всегда (пустые = «не добавлен»)
                val standardTiles = DocumentTypes.STANDARD.map { type ->
                    val document = activeByType[type]?.firstOrNull()
                    DocumentWithStatus(
                        type = type,
                        document = document,
                        statusInfo = document?.let { DocumentStatus.calculateStatus(it.expiryDate) }
                    )
                }

                // Произвольные документы — только существующие. Фильтр «не стандартный»
                // (а не «== Другое») ловит и записи упразднённых типов,
                // чтобы они не пропали с экрана
                val customTiles = active
                    .filter { it.type !in DocumentTypes.STANDARD }
                    .map { document ->
                        DocumentWithStatus(
                            type = document.displayName,
                            document = document,
                            statusInfo = DocumentStatus.calculateStatus(document.expiryDate)
                        )
                    }

                DocumentsUiState.Success(
                    activeDocuments = standardTiles + customTiles,
                    archivedDocuments = archived
                )
            }.catch { e ->
                emit(DocumentsUiState.Error(e.toUiText(R.string.error_loading)))
            }.collect { state ->
                _uiState.value = state
            }
        }
    }
}
