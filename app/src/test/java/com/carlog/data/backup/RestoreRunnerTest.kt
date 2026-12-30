package com.carlog.data.backup

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Восстановление не привязано к экрану и заканчивается перезапуском (BUG-001) */
@OptIn(ExperimentalCoroutinesApi::class)
class RestoreRunnerTest {

    private val scope = TestScope(UnconfinedTestDispatcher())
    private var databaseClosed = false
    private val restarts = mutableListOf<Pair<RestoreKind, Boolean>>()
    private val runner = RestoreRunner(scope, { databaseClosed }) { kind, result -> restarts += kind to result.isSuccess }

    @Test
    fun `успех перезапускает приложение`() {
        assertTrue(runner.start(RestoreKind.IMPORT) { Result.success(Unit) })
        assertEquals(listOf(RestoreKind.IMPORT to true), restarts)
        assertEquals(RestoreState.Running(RestoreKind.IMPORT), runner.state.value)
    }

    @Test
    fun `сбой до подмены показывает причину без перезапуска`() {
        val error = IllegalStateException("не тот файл")
        runner.start(RestoreKind.CLOUD) { Result.failure<Unit>(error) }
        assertEquals(RestoreState.Failed(RestoreKind.CLOUD, error), runner.state.value)
        assertTrue(restarts.isEmpty())

        runner.consumeFailure()
        assertEquals(RestoreState.Idle, runner.state.value)
        assertTrue("можно попробовать ещё раз", runner.start(RestoreKind.CLOUD) { Result.success(Unit) })
    }

    @Test
    fun `повреждённый архив восстанавливается только с согласия`() {
        var salvaged = 0
        val damaged = RestoreRejectedException(RestoreRejection.ARCHIVE_DAMAGED)
        fun startDamaged() = runner.start(RestoreKind.IMPORT, salvage = { salvaged++; Result.success(Unit) }) {
            Result.failure(damaged)
        }

        startDamaged()
        runner.consumeFailure()
        runner.salvage()
        assertEquals("отказ — ничего не восстановлено", 0, salvaged)
        assertEquals(RestoreState.Idle, runner.state.value)

        startDamaged()
        runner.salvage()
        assertEquals(1, salvaged)
        assertEquals(listOf(RestoreKind.IMPORT to true), restarts)
    }

    @Test
    fun `при других отказах восстановить уцелевшее не предлагается`() {
        runner.start(RestoreKind.IMPORT, salvage = { Result.success(Unit) }) {
            Result.failure(RestoreRejectedException(RestoreRejection.TOO_NEW))
        }
        assertEquals(null, (runner.state.value as RestoreState.Failed).salvage)
    }

    @Test
    fun `сбой после закрытия базы тоже перезапускает`() {
        runner.start(RestoreKind.ROLLBACK) { databaseClosed = true; error("диск полон") }
        assertEquals(listOf(RestoreKind.ROLLBACK to false), restarts)
    }

    /** Экран закрыли посреди импорта — подмена доводится до конца, второй импорт не начинается */
    @Test
    fun `закрытие экрана не обрывает восстановление`() {
        val gate = CompletableDeferred<Unit>()
        val screen = CoroutineScope(UnconfinedTestDispatcher())
        screen.launch { runner.start(RestoreKind.IMPORT) { gate.await(); Result.success(Unit) } }
        screen.cancel()

        assertFalse(runner.start(RestoreKind.ROLLBACK) { Result.success(Unit) })
        assertTrue(restarts.isEmpty())
        gate.complete(Unit)
        assertEquals(listOf(RestoreKind.IMPORT to true), restarts)
    }
}
