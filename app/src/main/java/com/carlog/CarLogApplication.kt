package com.carlog

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.carlog.data.backup.PendingRestore
import com.carlog.data.diagnostics.CrashReporter
import com.carlog.data.diagnostics.DiagnosticArea
import com.carlog.data.diagnostics.DiagnosticLog
import com.carlog.data.diagnostics.DiagnosticSeverity
import com.carlog.util.keepAppLocale
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class CarLogApplication : Application(), Configuration.Provider {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var pendingRestore: PendingRestore

    override fun onCreate() {
        super.onCreate()
        // Журнал поднимаем первым: он должен успеть записать падение,
        // случившееся на старте, до всего остального
        DiagnosticLog.init(this)
        CrashReporter.install()
        DiagnosticLog.record(
            area = DiagnosticArea.APP,
            severity = DiagnosticSeverity.INFO,
            event = "app_started"
        )
        // Процесс могли убить посреди восстановления — до первого обращения к базе доводим его
        runCatching { pendingRestore.resumeAfterCrash() }
            .onFailure { DiagnosticLog.recordError(DiagnosticArea.EXPORT, "restore_resume_failed", it) }
        keepAppLocale()
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()
}
