package com.carlog.di

import android.content.Context
import android.widget.Toast
import com.carlog.data.backup.BackupScheduler
import com.carlog.data.backup.ExportRunner
import com.carlog.data.backup.RestoreNotice
import com.carlog.data.backup.RestoreRunner
import com.carlog.data.backup.RestoreSafety
import com.carlog.presentation.screens.backup.exportResultMessage
import com.carlog.presentation.screens.backup.restoreResultMessage
import com.carlog.util.AppRestart
import com.carlog.util.withAppLocale
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object RestoreModule {

    @Provides
    @Singleton
    fun provideRestoreRunner(
        @ApplicationContext context: Context,
        restoreSafety: RestoreSafety,
        backupScheduler: BackupScheduler
    ): RestoreRunner = RestoreRunner(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        needsRestart = { restoreSafety.needsRestart },
        restart = { kind, result ->
            if (result.isSuccess) backupScheduler.markRestored()
            // Окно с итогом покажет новый процесс; всплывающее сообщение — только если не записалось
            val message = restoreResultMessage(context.withAppLocale(), kind, result)
            if (!RestoreNotice.save(context, message)) Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            // Полный перезапуск процесса: recreate() сохранил бы ViewModel'и и закрытую базу
            AppRestart.restart(context)
        }
    )

    @Provides
    @Singleton
    fun provideExportRunner(@ApplicationContext context: Context): ExportRunner = ExportRunner(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        report = { result ->
            Toast.makeText(context, exportResultMessage(context.withAppLocale(), result), Toast.LENGTH_LONG).show()
        }
    )
}
