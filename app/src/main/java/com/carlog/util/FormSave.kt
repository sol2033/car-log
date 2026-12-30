package com.carlog.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch

/**
 * Сохранение формы с вложениями, которое уход с экрана не обрывает.
 *
 * Раньше «Назад» во время сохранения отменяло корутину, а `onCleared` удалял выбранные файлы —
 * запись при этом могла уже лечь в базу и оставалась со ссылками на пустоту. Теперь начатое
 * сохранение доходит до конца, а файлы удаляются, только если запись так и не сохранилась.
 *
 * Все вызовы — из главного потока, как и сама ViewModel.
 *
 * @param deleteUnsaved удалить файлы, выбранные в этот заход; сам проверяет, что запись не сохранена
 */
class FormSave(private val deleteUnsaved: () -> Unit) {
    private var running = 0
    private var cleared = false

    fun launch(scope: CoroutineScope, block: suspend () -> Unit) {
        running++
        scope.launch(NonCancellable) {
            try {
                block()
            } finally {
                running--
                if (cleared && running == 0) deleteUnsaved()
            }
        }
    }

    /** Из `onCleared`: пока идёт сохранение, судьбу файлов решит оно */
    fun onCleared() {
        cleared = true
        if (running == 0) deleteUnsaved()
    }
}
