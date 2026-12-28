package com.forest.android.assistant.core.engine

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class PauseControllerTest {

    @Test
    fun logicalClockExcludesPausedIntervalsAcrossMultipleCycles() {
        val fakeNow = AtomicLong(1_000L)
        val controller = PauseController { fakeNow.get() }
        val start = controller.logicalNowMs()
        assertEquals(1_000L, start)

        fakeNow.addAndGet(500L)
        assertEquals(500L, controller.activeElapsedMs(start))

        assertTrue(controller.pause())
        assertFalse(controller.pause()) // 幂等
        fakeNow.addAndGet(2_000L)
        assertEquals(1_500L, controller.logicalNowMs())
        assertEquals(500L, controller.activeElapsedMs(start))

        assertTrue(controller.resume())
        assertFalse(controller.resume()) // 幂等
        fakeNow.addAndGet(300L)
        assertEquals(800L, controller.activeElapsedMs(start))

        assertTrue(controller.pause())
        fakeNow.addAndGet(1_000L)
        assertEquals(800L, controller.activeElapsedMs(start))

        assertTrue(controller.resume())
        fakeNow.addAndGet(200L)
        assertEquals(1_000L, controller.activeElapsedMs(start))
    }

    @Test
    fun awaitIfPausedBlocksUntilResumed() {
        val fakeNow = AtomicLong(0L)
        val controller = PauseController { fakeNow.get() }
        assertTrue(controller.pause())

        val entered = CountDownLatch(1)
        val resumed = CountDownLatch(1)
        val stopped = AtomicBoolean(false)

        val worker = Thread {
            entered.countDown()
            controller.awaitIfPausedOrThrow {
                stopped.set(true)
                throw IllegalStateException("stopped")
            }
            resumed.countDown()
        }.apply { start() }

        assertTrue(entered.await(2, TimeUnit.SECONDS))
        assertFalse(resumed.await(100, TimeUnit.MILLISECONDS))

        fakeNow.addAndGet(500L)
        assertTrue(controller.resume())
        assertTrue(resumed.await(2, TimeUnit.SECONDS))
        assertFalse(stopped.get())
        worker.join(2_000L)
        assertFalse(worker.isAlive)
    }

    @Test
    fun stopWhilePausedWakesWaiterAndInvokesOnStopImmediately() {
        val fakeNow = AtomicLong(100L)
        val controller = PauseController { fakeNow.get() }
        val start = controller.logicalNowMs()
        fakeNow.addAndGet(250L)
        assertTrue(controller.pause())
        fakeNow.addAndGet(5_000L)

        val entered = CountDownLatch(1)
        val onStopCalled = CountDownLatch(1)
        val worker = Thread {
            entered.countDown()
            try {
                controller.awaitIfPausedOrThrow {
                    onStopCalled.countDown()
                    throw RuntimeException("stop")
                }
            } catch (_: RuntimeException) {
            }
        }.apply { start() }

        assertTrue(entered.await(2, TimeUnit.SECONDS))
        controller.stop()
        assertTrue(onStopCalled.await(1, TimeUnit.SECONDS))
        worker.join(2_000L)
        assertFalse(worker.isAlive)
        assertFalse(controller.pause())
        assertFalse(controller.resume())
        assertEquals(250L, controller.activeElapsedMs(start))
    }

    @Test
    fun delayActiveExcludesPauseDurationAndFinishesAfterResume() = runBlocking {
        val controller = PauseController { System.nanoTime() / 1_000_000L }
        val done = AtomicBoolean(false)
        val startedAt = System.nanoTime() / 1_000_000L

        val waiter = async {
            controller.delayActive(180L)
            done.set(true)
        }

        Thread.sleep(50L)
        assertTrue(controller.pause())
        Thread.sleep(220L)
        assertFalse("暂停期间不应提前结束等待", done.get())

        assertTrue(controller.resume())
        waiter.await()
        val totalMs = System.nanoTime() / 1_000_000L - startedAt
        assertTrue("总耗时应包含暂停时间，实际 ${totalMs}ms", totalMs >= 350L)
    }

    @Test
    fun delayActiveReturnsPromptlyWhenStoppedWhilePaused() = runBlocking {
        val controller = PauseController { System.nanoTime() / 1_000_000L }
        assertTrue(controller.pause())
        val startedAt = System.nanoTime() / 1_000_000L
        val waiter = async { controller.delayActive(10_000L) }
        Thread.sleep(50L)
        controller.stop()
        waiter.await()
        val elapsedMs = System.nanoTime() / 1_000_000L - startedAt
        assertTrue("停止后应立刻返回，实际 ${elapsedMs}ms", elapsedMs < 1_000L)
    }
}
