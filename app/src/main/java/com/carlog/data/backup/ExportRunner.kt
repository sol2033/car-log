package com.carlog.data.backup

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Экспорт в файл, не привязанный к экрану — как [RestoreRunner]. Раньше он шёл в корутине экрана:
 * после поворота или «Назад» архив дописывался, но удался ли он, пользователь не узнавал.
 *
 * @param report сообщить итог
 */
class ExportRunner(private val scope: CoroutineScope, private val report: (Result<Unit>) -> Unit) {

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning

    /** @return false — прошлый экспорт ещё идёт */
    fun start(action: suspend () -> Result<Unit>): Boolean {
        if (!_isRunning.compareAndSet(expect = false, update = true)) return false
        scope.launch {
            val result = try {
                action()
            } catch (e: Exception) {
                Result.failure(e)
            }
            _isRunning.value = false
            report(result)
        }
        return true
    }
}
