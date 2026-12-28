package com.forest.android.assistant.core.engine

import android.os.SystemClock
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.coroutines.coroutineContext

/**
 * 运行期暂停与逻辑时钟控制器。
 *
 * - 支持线程阻塞等待（供 QuickJS 绑定线程使用）与协程挂起等待（供调度/间隔使用）；
 * - 统一扣除暂停时长，供流程 `__flowNow()`、限时循环、控制台计时与运行历史复用；
 * - 暂停态收到 `stop()` 会立即唤醒所有等待者并优先按停止处理，避免死锁。
 */
class PauseController(
    private val nowElapsed: () -> Long = { SystemClock.elapsedRealtime() }
) {
    private val lock = ReentrantLock()
    private val condition = lock.newCondition()

    @Volatile
    private var paused = false

    @Volatile
    private var stopped = false

    private var pausedAtElapsed = 0L
    private var pausedTotalMs = 0L
    private val stateSignal = MutableStateFlow(0L)

    fun isPaused(): Boolean = paused

    fun isStopped(): Boolean = stopped

    fun pause(): Boolean = lock.withLock {
        if (stopped || paused) return false
        paused = true
        pausedAtElapsed = nowElapsed()
        stateSignal.value++
        condition.signalAll()
        true
    }

    fun resume(): Boolean = lock.withLock {
        if (stopped || !paused) return false
        pausedTotalMs += (nowElapsed() - pausedAtElapsed).coerceAtLeast(0L)
        paused = false
        pausedAtElapsed = 0L
        stateSignal.value++
        condition.signalAll()
        true
    }

    fun stop() {
        lock.withLock {
            if (paused) {
                pausedTotalMs += (nowElapsed() - pausedAtElapsed).coerceAtLeast(0L)
                paused = false
                pausedAtElapsed = 0L
            }
            if (stopped) return
            stopped = true
            stateSignal.value++
            condition.signalAll()
        }
    }

    /** 扣除累计暂停时长后的单调逻辑时钟；暂停中保持冻结。 */
    fun logicalNowMs(): Long = lock.withLock {
        if (paused) pausedAtElapsed - pausedTotalMs else nowElapsed() - pausedTotalMs
    }

    fun activeElapsedMs(startedLogicalMs: Long): Long =
        (logicalNowMs() - startedLogicalMs).coerceAtLeast(0L)

    /**
     * 供脚本引擎阻塞线程调用：
     * - 未暂停且未停止时走无锁快路径直接返回；
     * - 暂停时循环 await(200ms)，定期重检外部停止条件；
     * - 收到停止信号或线程被中断时调用 [onStop] 抛出停止异常。
     */
    fun awaitIfPausedOrThrow(
        externalStop: () -> Boolean = { false },
        onStop: () -> Nothing
    ) {
        if (!paused && !stopped && !externalStop()) return
        lock.withLock {
            while (paused && !stopped && !externalStop()) {
                try {
                    condition.await(200L, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
        if (stopped || externalStop() || Thread.currentThread().isInterrupted) {
            onStop()
        }
    }

    /** 挂起直到恢复或停止。 */
    suspend fun awaitResumed() {
        while (true) {
            coroutineContext.ensureActive()
            if (!paused || stopped) return
            stateSignal.first { !paused || stopped }
        }
    }

    /**
     * 按有效运行时间等待 [durationMs]，暂停期间不消耗剩余时间。
     * - [waitOutTrailingPause] 为 true（间隔等待）时，若恰好在超时瞬间进入暂停，继续等恢复后再返回；
     * - 为 false（时长上限计时器）时，运行态到点即返回。
     */
    suspend fun delayActive(durationMs: Long, waitOutTrailingPause: Boolean = true) {
        var remaining = durationMs.coerceAtLeast(0L)
        while (true) {
            coroutineContext.ensureActive()
            val (currentlyStopped, currentlyPaused, version) = lock.withLock {
                Triple(stopped, paused, stateSignal.value)
            }
            if (currentlyStopped) return
            if (currentlyPaused) {
                stateSignal.first { it != version || !paused || stopped }
                continue
            }
            if (remaining <= 0L) return
            val segmentStart = nowElapsed()
            val changed = withTimeoutOrNull(remaining) {
                stateSignal.first { it != version || paused || stopped }
                true
            } ?: false
            if (!changed) {
                if (!waitOutTrailingPause || !isPaused()) return
                remaining = 0L
                continue
            }
            val segmentEnd = lock.withLock {
                if (paused) pausedAtElapsed else nowElapsed()
            }
            remaining = (remaining - (segmentEnd - segmentStart).coerceAtLeast(0L)).coerceAtLeast(0L)
        }
    }
}
