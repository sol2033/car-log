package com.carlog.integration

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import com.carlog.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject
import javax.inject.Singleton

/** Доступ, выданный «Ладоге» к одной машине: id + время создания, как в URI снимка. */
internal data class LadogaGrant(val carId: Long, val createdAt: Long) {
    val key: String get() = "$carId/$createdAt"
}

/** Правила учёта выданных доступов — без Android (правило 9). */
internal object LadogaGrants {
    const val PREFS_NAME = "ladoga_access"
    const val KEY_GRANTS = "grants"

    fun parse(key: String): LadogaGrant? {
        val parts = key.split('/')
        if (parts.size != 2) return null
        val id = parts[0].toLongOrNull()?.takeIf { it > 0 } ?: return null
        val createdAt = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: return null
        return LadogaGrant(id, createdAt)
    }

    fun parseAll(keys: Set<String>): List<LadogaGrant> = keys.mapNotNull(::parse).distinct()

    /**
     * Доступы к машинам, которых больше нет: удалённая или пересозданная под тем же id.
     * Провайдер такие снимки и так не отдаёт (проверка createdAt), но разрешение у «Ладоги»
     * останется, пока его не отозвать.
     */
    fun stale(grants: List<LadogaGrant>, cars: Map<Long, Long>): List<LadogaGrant> =
        grants.filter { cars[it.carId] != it.createdAt }
}

/**
 * Учёт и отзыв доступа «Ладоги». Car Log не может спросить систему, какие из выданных им
 * разрешений ещё живы, поэтому помнит выданные сам; «Ладога» могла уже отключиться — тогда
 * отзыв ничего не делает. Отзыв владельцем провайдера снимает и сохранённое (persistable)
 * разрешение: следующее чтение в «Ладоге» получит отказ, подключать придётся заново.
 */
@Singleton
class LadogaAccess @Inject constructor(@ApplicationContext context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(LadogaGrants.PREFS_NAME, Context.MODE_PRIVATE)

    private val authority = "${BuildConfig.APPLICATION_ID}.ladoga"

    internal fun snapshotUri(grant: LadogaGrant): Uri =
        Uri.parse("content://$authority/snapshot/${grant.carId}/${grant.createdAt}")

    private fun keys(): Set<String> = prefs.getStringSet(LadogaGrants.KEY_GRANTS, null).orEmpty()

    internal fun grants(): List<LadogaGrant> = LadogaGrants.parseAll(keys())

    /** Ключи выданных доступов; обновляется при выдаче и отзыве. */
    internal val grantsFlow: Flow<List<LadogaGrant>> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == LadogaGrants.KEY_GRANTS) trySend(grants())
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(grants())
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun isLadogaInstalled(): Boolean = try {
        appContext.packageManager.getPackageInfo(LadogaCaller.PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    internal fun record(grant: LadogaGrant) {
        // getStringSet нельзя менять на месте — только копию
        prefs.edit().putStringSet(LadogaGrants.KEY_GRANTS, keys() + grant.key).commit()
    }

    internal fun revoke(grant: LadogaGrant) {
        // Путь машины целиком: совпадение по префиксу снимает и доступы с другим createdAt
        revokeUri(Uri.parse("content://$authority/snapshot/${grant.carId}"))
        prefs.edit().putStringSet(LadogaGrants.KEY_GRANTS,
            keys().filterNot { LadogaGrants.parse(it)?.carId == grant.carId }.toSet()).commit()
    }

    /** Все снимки, включая выданные до появления учёта (Car Log ≤ 1.4.1). */
    fun revokeAll() {
        revokeUri(Uri.parse("content://$authority/snapshot"))
        prefs.edit().remove(LadogaGrants.KEY_GRANTS).commit()
    }

    /** Отозвать доступы к удалённым и пересозданным машинам; [cars] — id → createdAt. */
    internal fun revokeStale(cars: Map<Long, Long>) {
        LadogaGrants.stale(grants(), cars).forEach(::revoke)
    }

    private fun revokeUri(uri: Uri) {
        try {
            appContext.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Провайдер наш — сюда не попадаем; отзыв не должен ронять экран настроек
        }
    }
}
