package com.carlog.util

import android.content.ContentResolver
import android.net.Uri
import java.io.OutputStream

/**
 * Поток для записи файла с начала. Режим по умолчанию («w») с Android 10 не обязан обрезать
 * файл: новый архив или отчёт короче прежнего сохранял его хвост и не открывался.
 */
fun ContentResolver.openForOverwrite(uri: Uri): OutputStream? = try {
    openOutputStream(uri, "wt")
} catch (_: Exception) {
    // Провайдер не знает режима «wt» — пишем, как раньше
    openOutputStream(uri)
}
