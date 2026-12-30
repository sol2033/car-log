package com.carlog.data.backup

import com.carlog.data.diagnostics.DiagnosticArea
import com.carlog.data.diagnostics.DiagnosticLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Что подменяет базу: импорт файла, копия с Яндекс.Диска или отмена восстановления */
enum class RestoreKind { IMPORT, CLOUD, ROLLBACK }

sealed interface RestoreState {
    data object Idle : RestoreState

    /** Идёт — поверх всех экранов висит окно, которое нельзя закрыть */
    data class Running(val kind: RestoreKind) : RestoreState

    /** Не вышло, рабочая база не тронута — показать причину и вернуться в [Idle] */
    data class Failed(
        val kind: RestoreKind,
        val error: Throwable,
        /** Восстановить из повреждённого архива то, что уцелело; null — предложить нечего */
        val salvage: (suspend () -> Result<Any>)? = null
    ) : RestoreState {
        /** Скольких вложений в архиве нет, хотя сам он цел; null — причина другая */
        val mediaElsewhere: Int?
            get() = (error as? RestoreRejectedException)
                ?.takeIf { it.reason == RestoreRejection.MEDIA_NOT_IN_ARCHIVE }?.missingMedia
    }
}

/**
 * Восстановление данных, не привязанное к экрану.
 *
 * Раньше оно шло в корутине экрана: поворот или «Назад» обрывали её, когда база была уже
 * подменена. Перезапуска не происходило, экран показывал ложную ошибку, а повторный импорт
 * затирал единственную точку отката — исходные данные было не вернуть.
 *
 * @param scope живёт столько же, сколько процесс, и никем не отменяется
 * @param needsRestart база уже закрыта ради подмены (см. [RestoreSafety.needsRestart])
 * @param restart сообщить об итоге и перезапустить процесс
 */
class RestoreRunner(
    private val scope: CoroutineScope,
    private val needsRestart: () -> Boolean,
    private val restart: (RestoreKind, Result<Any>) -> Unit
) {
    private val _state = MutableStateFlow<RestoreState>(RestoreState.Idle)
    val state: StateFlow<RestoreState> = _state.asStateFlow()

    /**
     * @param salvage что запустить, если архив повреждён или неполон, а пользователь согласен на потери
     * @return false — восстановление уже идёт, второе не запускаем: временные файлы общие
     */
    fun start(
        kind: RestoreKind,
        salvage: (suspend () -> Result<Any>)? = null,
        action: suspend () -> Result<Any>
    ): Boolean {
        val current = _state.value
        if (current is RestoreState.Running) return false
        if (!_state.compareAndSet(current, RestoreState.Running(kind))) return false

        scope.launch {
            val result = try {
                action()
            } catch (e: Exception) {
                Result.failure(e)
            }
            val error = result.exceptionOrNull()
            // Передумал ждать конца заливки — это не сбой, данные не тронуты
            if (error is RestoreCancelledException) {
                _state.value = RestoreState.Idle
                return@launch
            }
            if (error != null) DiagnosticLog.recordError(DiagnosticArea.EXPORT, "restore_failed_$kind", error)

            // Перезапуск нужен и после сбоя, если база уже закрыта: экраны на ней не оживут.
            // Состояние остаётся Running — до гибели процесса трогать данные нельзя
            if (error == null || needsRestart()) {
                restart(kind, result)
            } else {
                val salvageable = (error as? RestoreRejectedException)?.reason?.isSalvageable == true
                _state.value = RestoreState.Failed(kind, error, salvage.takeIf { salvageable })
            }
        }
        return true
    }

    /** Пользователь согласился восстановить из повреждённого архива то, что уцелело */
    fun salvage() {
        val failed = _state.value as? RestoreState.Failed ?: return
        failed.salvage?.let { start(failed.kind, action = it) }
    }

    /** Причина показана */
    fun consumeFailure() {
        val current = _state.value
        if (current is RestoreState.Failed) _state.compareAndSet(current, RestoreState.Idle)
    }
}
