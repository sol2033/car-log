package com.carlog.util

import android.os.Bundle
import androidx.compose.runtime.MutableState
import androidx.lifecycle.SavedStateHandle
import com.carlog.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.Serializable

/**
 * Черновик формы: переживает убийство процесса в фоне (свернули приложение, чтобы посмотреть
 * чек, — система выгрузила его, и набранное пропадало).
 *
 * Хранится байтами, а не объектом внутри Bundle: черновик от другой версии приложения
 * не читается и просто отбрасывается, а объект уронил бы восстановление экрана.
 */
object FormDraft {
    internal const val KEY = "form_draft"
    internal const val BYTES = "bytes"
    internal const val EDITED = "edited"

    /** Система держит на всё приложение около мегабайта: слишком большой черновик не сохраняем */
    private const val MAX_BYTES = 200_000

    fun encode(draft: Serializable?, version: Int = BuildConfig.VERSION_CODE): ByteArray? {
        if (draft == null) return null
        return runCatching {
            ByteArrayOutputStream().also { bytes ->
                ObjectOutputStream(bytes).use {
                    it.writeInt(version)
                    it.writeObject(draft)
                }
            }.toByteArray()
        }.getOrNull()?.takeIf { it.size <= MAX_BYTES }
    }

    fun decode(bytes: ByteArray?, version: Int = BuildConfig.VERSION_CODE): Any? {
        if (bytes == null) return null
        return runCatching {
            ObjectInputStream(ByteArrayInputStream(bytes)).use { if (it.readInt() == version) it.readObject() else null }
        }.getOrNull()
    }
}

/**
 * Сохранять черновик, когда система может выгрузить процесс.
 *
 * @param typed то в черновике, что ввёл человек: без показанных ошибок и служебных полей.
 * По нему [FormEdits] решает, спрашивать ли при выходе из формы
 * @param snapshot null — сохранять нечего: запись ещё загружается, уже сохранена или
 * сохраняется прямо сейчас (восстановленная форма создала бы дубликат)
 */
fun <T : Serializable> SavedStateHandle.keepDraft(typed: (T) -> Any? = { it }, snapshot: () -> T?): FormEdits {
    val wasEdited = rawDraft() != null && get<Bundle>(FormDraft.KEY)?.getBoolean(FormDraft.EDITED) == true
    val edits = FormEdits(wasEdited) { snapshot()?.let(typed) }
    setSavedStateProvider(FormDraft.KEY) {
        Bundle().apply {
            FormDraft.encode(snapshot())?.let { putByteArray(FormDraft.BYTES, it) }
            putBoolean(FormDraft.EDITED, edits.isEdited)
        }
    }
    return edits
}

/**
 * Менял ли человек форму. Сравнивается с тем, что было в ней до первого касания: пробег машины
 * и загруженная запись подставляются сами, и изменениями они не считаются.
 *
 * @param wasEdited форма восстановлена из черновика, и в нём уже были изменения
 * @param content null — терять нечего: запись загружается, сохраняется или уже сохранена
 */
class FormEdits(private val wasEdited: Boolean = false, private val content: () -> Any?) {
    private var baseline: Any? = null

    /** Дальше форму меняет человек. Повторные вызовы ничего не делают */
    fun startEditing(): Boolean {
        if (baseline == null) baseline = content()
        return baseline != null
    }

    val isEdited: Boolean
        get() {
            val now = content() ?: return false
            return wasEdited || (baseline != null && now != baseline)
        }
}

/** Черновик, с которым процесс выгрузили; null — форма открыта обычным образом */
inline fun <reified T : Serializable> SavedStateHandle.restoredDraft(): T? = rawDraft() as? T

@PublishedApi
internal fun SavedStateHandle.rawDraft(): Any? =
    FormDraft.decode(get<Bundle>(FormDraft.KEY)?.getByteArray(FormDraft.BYTES))

/**
 * Файлы черновика, которые ещё на месте. Если система закрыла только экран, а не процесс,
 * ViewModel успевает удалить выбранное в этот заход — запись не должна ссылаться на пустоту.
 *
 * @param ofRecord файлы самой записи: их судьбу решает не черновик
 */
fun List<String>.existingFiles(ofRecord: Collection<String>): List<String> =
    filter { it in ofRecord || isFileInPlace(it) }

fun isFileInPlace(path: String): Boolean = path.startsWith("content://") || File(path).exists()

/** Черновик формы, чьи поля живут отдельными потоками, а не одним состоянием */
class DraftFields {
    private class Slot(val read: () -> Any?, val write: (Any?) -> Unit)

    private val slots = mutableListOf<Slot>()

    @Suppress("UNCHECKED_CAST")
    fun <T> add(read: () -> T, write: (T) -> Unit) = apply { slots += Slot(read) { write(it as T) } }

    fun flows(vararg fields: MutableStateFlow<*>) = apply { fields.forEach { flow(it) } }

    fun states(vararg fields: MutableState<*>) = apply { fields.forEach { state(it) } }

    private fun <T> flow(field: MutableStateFlow<T>) = add({ field.value }, { field.value = it })

    private fun <T> state(field: MutableState<T>) = add({ field.value }, { field.value = it })

    fun snapshot(): ArrayList<Any?> = slots.mapTo(ArrayList()) { it.read() }

    /** @return false — черновика нет, форму надо заполнять обычным образом */
    fun restore(draft: ArrayList<*>?): Boolean {
        if (draft == null || draft.size != slots.size) return false
        slots.zip(draft).forEach { (slot, value) -> slot.write(value) }
        return true
    }
}
