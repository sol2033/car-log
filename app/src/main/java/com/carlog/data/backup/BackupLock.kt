package com.carlog.data.backup

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Пользователь не стал ждать, пока закончится копия на Диск: данные не тронуты */
class RestoreCancelledException : Exception("Restore cancelled while waiting for a backup")

/**
 * Один замок на заливку копии и на всё, что подменяет базу: восстановление с Диска, импорт файла
 * и откат. Копия, снятая посреди подмены, получила бы новую базу с описью прежних фото.
 *
 * Общий на процесс, потому что `DatabaseBackup` и `CloudBackupManager` друг о друге не знают.
 */
internal object BackupLock {
    val mutex = Mutex()

    /** Экспорт в файл: заливке он не мешает, а подмена базы обязана его дождаться */
    private val exportMutex = Mutex()

    private const val RETRY_MS = 200L

    private val _waiting = MutableStateFlow<CompletableDeferred<Unit>?>(null)

    /**
     * Подмена базы ждёт конца заливки или экспорта; завершить значение — отказаться от ожидания. Заливка идёт
     * минутами, и всё это время на экране висело окно «Восстановление», которое нельзя закрыть.
     */
    val waiting: StateFlow<CompletableDeferred<Unit>?> = _waiting

    /**
     * Выполняет подмену под замком. Отказаться можно, только пока замок не взят: начатая подмена
     * обязана дойти до перезапуска.
     */
    suspend fun <T> forRestore(block: suspend () -> T): T {
        if (!tryLockAll()) {
            val giveUp = CompletableDeferred<Unit>()
            _waiting.value = giveUp
            try {
                do {
                    if (withTimeoutOrNull(RETRY_MS) { giveUp.await() } != null) throw RestoreCancelledException()
                } while (!tryLockAll())
            } finally {
                _waiting.value = null
            }
        }
        try {
            return block()
        } finally {
            exportMutex.unlock()
            mutex.unlock()
        }
    }

    suspend fun <T> exporting(block: suspend () -> T): T = exportMutex.withLock { block() }

    private fun tryLockAll(): Boolean {
        if (!mutex.tryLock()) return false
        if (exportMutex.tryLock()) return true
        mutex.unlock()
        return false
    }
}
