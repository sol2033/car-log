package com.carlog.data.repository

import com.carlog.data.local.DbTransaction
import com.carlog.data.local.dao.CarDocumentDao
import com.carlog.domain.model.CarDocument
import com.carlog.domain.model.DocumentTypes
import com.carlog.util.FileHelper
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Repository для работы с документами автомобиля
 */
@Singleton
class CarDocumentRepository @Inject constructor(
    private val carDocumentDao: CarDocumentDao,
    private val transaction: DbTransaction
) {

    // === CRUD операции ===

    suspend fun insertDocument(document: CarDocument): Long {
        return carDocumentDao.insertDocument(document)
    }

    suspend fun updateDocument(document: CarDocument) {
        carDocumentDao.updateDocument(document)
    }

    suspend fun deleteDocument(document: CarDocument) {
        carDocumentDao.deleteDocument(document)
        // После записи в базу: если удаление сорвалось, у документа фото на месте
        document.photoPath?.let { FileHelper.deleteFile(it) }
    }

    fun getDocumentById(documentId: Long): Flow<CarDocument?> {
        return carDocumentDao.getDocumentById(documentId)
    }

    fun getDocumentsByCarId(carId: Long): Flow<List<CarDocument>> {
        return carDocumentDao.getDocumentsByCarId(carId)
    }

    // === Активные / история ===

    fun getActiveDocuments(carId: Long): Flow<List<CarDocument>> {
        return carDocumentDao.getActiveDocuments(carId)
    }

    fun getArchivedDocuments(carId: Long): Flow<List<CarDocument>> {
        return carDocumentDao.getArchivedDocuments(carId)
    }

    suspend fun getActiveDocumentByType(carId: Long, type: String): CarDocument? {
        return carDocumentDao.getActiveDocumentByType(carId, type)
    }

    /** Отправляет документ в историю (isActive = false) */
    suspend fun deactivateDocument(documentId: Long) {
        carDocumentDao.deactivateDocument(documentId)
    }

    /**
     * Продление документа: старый уходит в историю, новый становится активным.
     */
    suspend fun renewDocument(oldDocument: CarDocument, newDocument: CarDocument): Long {
        // Одной транзакцией: сбой посередине оставлял машину без действующего документа
        return transaction.run {
            carDocumentDao.deactivateDocument(oldDocument.id)
            carDocumentDao.insertDocument(newDocument.copy(id = 0, isActive = true))
        }
    }

    /**
     * Документ из истории снова действует: удалили ошибочное продление, а прежний так и оставался
     * архивным. Действующий документ того же вида уходит в историю; «Другое» — разные документы,
     * там соседа не трогаем.
     */
    suspend fun activate(document: CarDocument) {
        transaction.run {
            if (document.type != DocumentTypes.OTHER) {
                carDocumentDao.getActiveDocumentByType(document.carId, document.type)
                    ?.takeIf { it.id != document.id }
                    ?.let { carDocumentDao.deactivateDocument(it.id) }
            }
            carDocumentDao.updateDocument(document.copy(isActive = true, updatedAt = System.currentTimeMillis()))
        }
    }

    /** Правка документа, который занял место другого действующего: тот уходит в историю */
    suspend fun updateReplacing(document: CarDocument, replacedId: Long) {
        transaction.run {
            carDocumentDao.deactivateDocument(replacedId)
            carDocumentDao.updateDocument(document)
        }
    }
}
