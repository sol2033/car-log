package com.carlog.presentation.screens.documents

import com.carlog.presentation.components.ActionErrors
import com.carlog.R
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.carlog.data.backup.DataChangeNotifier
import com.carlog.data.repository.CarDocumentRepository
import com.carlog.domain.model.CarDocument
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DocumentDetailViewModel @Inject constructor(
    private val documentRepository: CarDocumentRepository,
    private val dataChangeNotifier: DataChangeNotifier,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    /** Сбои действий, у которых нет своей формы */
    val actionErrors = ActionErrors()

    private val documentId: Long = savedStateHandle.get<Long>("documentId") ?: 0L

    val document: StateFlow<CarDocument?> = documentRepository.getDocumentById(documentId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _deleteSuccess = MutableStateFlow(false)
    val deleteSuccess: StateFlow<Boolean> = _deleteSuccess.asStateFlow()

    fun makeActive() {
        actionErrors.launch(viewModelScope, R.string.error_document_activate) {
            document.value?.takeIf { !it.isActive }?.let {
                documentRepository.activate(it)
                dataChangeNotifier.notifyDataChanged()
            }
        }
    }

    fun deleteDocument() {
        actionErrors.launch(viewModelScope, R.string.error_deleting) {
            document.value?.let {
                documentRepository.deleteDocument(it)
                dataChangeNotifier.notifyDataChanged()
                _deleteSuccess.value = true
            }
        }
    }
}
