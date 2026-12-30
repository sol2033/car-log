package com.carlog.presentation.components

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.carlog.R
import com.carlog.util.FileHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Копирование выбранных файлов, пережидающее поворот экрана.
 *
 * Раньше копирование шло в корутине самого поля вложений: поворот её обрывал, и файл молча
 * удалялся. Теперь готовый файл ждёт здесь, пока поле не появится снова, а удаляется только
 * вместе с экраном, если его так и не забрали.
 */
internal class AttachmentCopies : ViewModel() {

    /** Одно поле вложений; [ready] — скопированные и ещё не отданные файлы, null — не вышло */
    class Slot {
        var running by mutableIntStateOf(0)
        val ready = mutableStateListOf<String?>()

        /** Сколько файлов не скопировалось: сообщаем один раз, когда закончится весь набор */
        var failed = 0

        fun takeReady(): List<String?> = ready.toList().also { ready.clear() }
    }

    private val slots = mutableMapOf<String, Slot>()

    fun slot(key: String): Slot = slots.getOrPut(key) { Slot() }

    /**
     * Файлы копируются по одному: десяток больших снимков разом не поместился бы в память.
     *
     * @param saves каждый копирует свой файл и возвращает путь; null — не вышло
     */
    fun copy(slot: Slot, saves: List<() -> String?>) {
        if (saves.isEmpty()) return
        slot.running++
        // Главный поток назван явно: в тестах Compose корутина продолжалась в фоновом, и Toast падал
        viewModelScope.launch(Dispatchers.Main.immediate) {
            try {
                saves.forEach { save ->
                    ensureActive()
                    copyOne(slot, save)
                }
            } finally {
                slot.running--
            }
        }
    }

    private suspend fun copyOne(slot: Slot, save: () -> String?) {
        var path: String? = null
        var kept = false
        try {
            withContext(NonCancellable + Dispatchers.IO) {
                path = runCatching(save).getOrNull()
            }
            currentCoroutineContext().ensureActive()
            slot.ready += path
            kept = true
        } finally {
            // Экран закрылся, пока файл копировался, — файл уже ничей
            if (!kept) path?.let(FileHelper::deleteFile)
        }
    }

    public override fun onCleared() {
        slots.values.flatMap { it.takeReady() }.forEach { path -> path?.let(FileHelper::deleteFile) }
    }
}

/**
 * Копирование выбранных файлов в хранилище — в фоне: сжатие большого снимка шло в главном
 * потоке, и экран замирал.
 *
 * Пока файл копируется, поверх формы висит окно: иначе «Сохранить», нажатое в этот момент,
 * сохраняло бы запись без фото. О неудаче сообщается всегда. Поворот экрана копирование
 * не обрывает: файл получит то же поле в пересозданной форме (см. [AttachmentCopies]).
 *
 * @param save копирует файл и возвращает путь; null — не вышло
 * @param onSaved вызывается для каждого готового файла, в порядке выбора
 * @return что вызвать с выбранными Uri
 */
@Composable
fun rememberAttachmentSaver(
    save: (Context, Uri) -> String?,
    onSaved: (String) -> Unit
): (List<Uri>) -> Unit {
    val context = LocalContext.current
    val copies = viewModel { AttachmentCopies() }
    // По этому ключу поле находит свои файлы после пересоздания экрана
    val key = rememberSaveable { UUID.randomUUID().toString() }
    val slot = remember(copies, key) { copies.slot(key) }

    if (slot.running > 0) {
        Dialog(onDismissRequest = {}) {
            Surface(shape = MaterialTheme.shapes.large) {
                Row(
                    modifier = Modifier.padding(24.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator()
                    Text(stringResource(R.string.attachment_saving))
                }
            }
        }
    }

    val finished = slot.running == 0
    if (slot.ready.isNotEmpty() || (finished && slot.failed > 0)) {
        SideEffect {
            slot.takeReady().forEach { path -> if (path != null) onSaved(path) else slot.failed++ }
            if (finished && slot.failed > 0) {
                val text = if (slot.failed == 1) context.getString(R.string.attachment_save_failed)
                    else context.getString(R.string.attachments_save_failed, slot.failed)
                slot.failed = 0
                Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            }
        }
    }

    val appContext = context.applicationContext
    return remember(copies, slot, save) {
        { uris -> copies.copy(slot, uris.map { uri -> { save(appContext, uri) } }) }
    }
}
