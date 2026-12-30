package com.carlog.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch

/**
 * Запись в базу, которую уход с экрана не обрывает.
 *
 * Удаление и сохранение — несколько шагов: строка, файлы, пробег машины, сигнал авто-бэкапу.
 * «Назад» сразу после нажатия отменял корутину между ними: файлы оставались навсегда, пробег
 * не пересчитывался, копия не ставилась в очередь. Только для действий, которые сами
 * заканчиваются: подписка, запущенная так, пережила бы экран. Формы с вложениями — [FormSave].
 */
fun CoroutineScope.launchToEnd(block: suspend CoroutineScope.() -> Unit): Job =
    launch(NonCancellable, block = block)
