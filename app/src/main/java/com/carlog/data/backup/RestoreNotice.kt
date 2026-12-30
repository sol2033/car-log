package com.carlog.data.backup

import android.annotation.SuppressLint
import android.content.Context

/**
 * Итог восстановления для следующего запуска. После подмены базы процесс сразу завершается, и
 * всплывающее сообщение исчезало вместе с ним — о потерянных фото человек не узнавал.
 * Хранится до тех пор, пока его не прочитали.
 */
object RestoreNotice {

    private const val KEY = "restore_notice"

    private fun prefs(context: Context) = context.getSharedPreferences(BackupPrefs.NAME, Context.MODE_PRIVATE)

    /** Пишет сразу на диск: следом процесс завершится. false — не записалось */
    @SuppressLint("ApplySharedPref")
    fun save(context: Context, text: String): Boolean = prefs(context).edit().putString(KEY, text).commit()

    fun read(context: Context): String? = prefs(context).getString(KEY, null)

    fun clear(context: Context) = prefs(context).edit().remove(KEY).apply()
}
