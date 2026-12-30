package com.carlog.util

import android.content.Context
import androidx.annotation.StringRes
import com.carlog.data.diagnostics.DiagnosticArea
import com.carlog.data.diagnostics.DiagnosticLog
import kotlinx.coroutines.CancellationException
import java.io.Serializable

/**
 * Текст, который выбирает ViewModel или правило, а на язык интерфейса переводит экран.
 *
 * Раньше тексты ошибок хранились готовыми строками и в английском интерфейсе оставались
 * русскими. [Serializable] — ошибки лежат в состоянии форм рядом с черновиком.
 *
 * @property args подстановки; строки проходят через [storedLabel] (категория из базы), список
 * склеивается через запятую
 */
data class UiText(@StringRes val res: Int, val args: List<Serializable> = emptyList()) : Serializable {
    constructor(@StringRes res: Int, vararg args: Serializable) : this(res, args.toList())
}

fun Context.text(value: UiText): String {
    fun label(arg: Any?): Any? = when (arg) {
        is String -> storedLabel(arg)
        is Collection<*> -> arg.joinToString(", ") { label(it).toString() }
        else -> arg
    }
    return if (value.args.isEmpty()) getString(value.res)
    else getString(value.res, *value.args.map(::label).toTypedArray())
}

/** Отказ, причина которого написана для пользователя, а не для журнала */
class UserMessageException(val text: UiText) : Exception()

/**
 * Что показать пользователю о сбое: текст самого исключения («database is locked») ему
 * ничего не говорит и не переводится — он уходит в журнал диагностики.
 */
fun Throwable.toUiText(@StringRes message: Int): UiText {
    if (this is UserMessageException) return text
    if (this !is CancellationException) {
        val place = stackTrace.firstOrNull { it.className.startsWith("com.carlog.") }
        // Класс, а не файл: имя файла в release-сборке всегда «SourceFile». Имена классов там
        // сохраняет правило -keepnames в proguard-rules.pro
        DiagnosticLog.recordError(
            DiagnosticArea.APP, "screen_error", this,
            place?.let { "${it.className.substringAfterLast('.').substringBefore('$')}:${it.lineNumber}" }
        )
    }
    return UiText(message)
}
