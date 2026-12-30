package com.carlog.presentation.screens.backup

import com.carlog.data.backup.messageRes
import com.carlog.data.backup.YandexNotConnectedException
import com.carlog.data.backup.BackupNetworkException
import com.carlog.data.backup.BackupErrorType
import com.carlog.data.backup.BackupErrorClassifier
import android.content.Context
import androidx.annotation.StringRes
import com.carlog.R
import com.carlog.data.backup.RestoreKind
import com.carlog.data.backup.RestoreOutcome
import com.carlog.data.backup.RestoreRejectedException
import com.carlog.data.backup.RestoreRejection

/** Чем закончилось восстановление: успех значит, что сейчас будет перезапуск */
fun restoreResultMessage(context: Context, kind: RestoreKind, result: Result<Any>): String {
    val error = result.exceptionOrNull()
    if (error != null) {
        return restoreErrorMessage(
            context, error,
            when (kind) {
                RestoreKind.IMPORT -> R.string.import_failed
                RestoreKind.CLOUD -> R.string.restore_failed
                RestoreKind.ROLLBACK -> R.string.rollback_failed
            }
        )
    }
    val outcome = result.getOrNull() as? RestoreOutcome ?: RestoreOutcome()
    if (outcome.archiveDamaged) return context.getString(R.string.restore_archive_damaged)
    if (outcome.missing > 0) return context.getString(R.string.restore_media_missing, outcome.missing)
    return when (kind) {
        RestoreKind.IMPORT -> {
            val photos = outcome.photosRestored
            if (photos > 0) context.getString(R.string.import_success_photos, photos)
            else context.getString(R.string.import_success)
        }
        RestoreKind.CLOUD -> context.getString(R.string.restore_done_restarting)
        RestoreKind.ROLLBACK -> context.getString(R.string.rollback_done)
    }
}

/** Чем закончился экспорт в файл */
fun exportResultMessage(context: Context, result: Result<Unit>): String =
    if (result.isSuccess) context.getString(R.string.export_success)
    else restoreErrorMessage(context, result.exceptionOrNull(), R.string.export_failed)

/** Восстановление оборвалось вместе с процессом и доведено при следующем запуске */
fun resumedRestoreMessage(context: Context, outcome: RestoreOutcome): String = when {
    outcome.isRollback -> restoreResultMessage(context, RestoreKind.ROLLBACK, Result.success(outcome))
    outcome.archiveDamaged -> context.getString(R.string.restore_resumed_damaged)
    outcome.missing > 0 -> context.getString(R.string.restore_resumed_missing, outcome.missing)
    else -> context.getString(R.string.restore_resumed)
}

/**
 * Текст ошибки импорта или восстановления. Отказ проверки ([RestoreRejectedException])
 * объясняется своими словами — с главным: текущие данные не тронуты. Прочие ошибки —
 * через [wrapper] с сообщением исключения.
 */
fun restoreErrorMessage(context: Context, error: Throwable?, @StringRes wrapper: Int): String {
    if (error is RestoreRejectedException) {
        val version = error.backupVersion ?: 0
        return when (error.reason) {
            RestoreRejection.NOT_A_DATABASE -> context.getString(R.string.restore_reject_not_db)
            RestoreRejection.NOT_CAR_LOG -> context.getString(R.string.restore_reject_not_carlog)
            RestoreRejection.CORRUPT -> context.getString(R.string.restore_reject_corrupt)
            RestoreRejection.ARCHIVE_DAMAGED -> context.getString(R.string.restore_reject_archive_damaged)
            RestoreRejection.MEDIA_NOT_IN_ARCHIVE ->
                context.getString(R.string.restore_media_elsewhere_text, error.missingMedia)
            RestoreRejection.TOO_OLD -> context.getString(R.string.restore_reject_too_old, version)
            RestoreRejection.TOO_NEW -> context.getString(R.string.restore_reject_too_new, version)
        }
    }
    return context.getString(wrapper, errorReason(context, error))
}

/**
 * Причина сбоя человеческими словами. Текст исключения («LIST @cloud-api…: HTTP 503») не показываем:
 * он остаётся в журнале диагностики.
 */
fun errorReason(context: Context, error: Throwable?): String {
    val type = BackupErrorClassifier.classify(error)
    val fromDisk = error is BackupNetworkException || error is YandexNotConnectedException
    // Сбой чтения локального файла — тоже IOException, но интернет в нём не виноват
    val known = type == BackupErrorType.DEVICE_FULL || (fromDisk && type != BackupErrorType.UNKNOWN)
    return context.getString(if (known) type.messageRes() else R.string.restore_unknown_error)
}
