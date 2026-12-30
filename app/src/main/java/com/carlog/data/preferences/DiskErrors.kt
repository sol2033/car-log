package com.carlog.data.preferences

import com.carlog.data.diagnostics.DiagnosticArea
import com.carlog.data.diagnostics.DiagnosticLog
import java.io.IOException

/**
 * Запись служебной отметки, которую можно и потерять: на телефоне кончилось место — DataStore
 * бросает [IOException], и без перехвата приложение падало, в том числе при каждом запуске.
 *
 * @return записалось ли
 */
suspend fun ignoringDiskErrors(action: suspend () -> Unit): Boolean = try {
    action()
    true
} catch (e: IOException) {
    DiagnosticLog.recordError(DiagnosticArea.APP, "preference_not_saved", e)
    false
}
