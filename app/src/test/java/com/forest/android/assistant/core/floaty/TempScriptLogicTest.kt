package com.forest.android.assistant.core.floaty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 临时脚本纯逻辑单元测试：覆盖单次/循环步进、回退窗口穿透透明度与真实显示变更判定。
 */
class TempScriptLogicTest {

    @Test
    fun computeNextStepFinishesOnceModeOnlyAfterLastPointCompletes() {
        // 单点「执行一次」：点击完成后才返回 finish = true
        assertEquals(
            NextStep(finish = true, nextIndex = -1, nextRound = 1),
            computeNextStep(activeIndex = 0, pointCount = 1, round = 1, loopMode = false)
        )

        // 多点「执行一次」：0 -> 1 -> 2 -> finish
        assertEquals(
            NextStep(finish = false, nextIndex = 1, nextRound = 1),
            computeNextStep(activeIndex = 0, pointCount = 3, round = 1, loopMode = false)
        )
        assertEquals(
            NextStep(finish = false, nextIndex = 2, nextRound = 1),
            computeNextStep(activeIndex = 1, pointCount = 3, round = 1, loopMode = false)
        )
        assertEquals(
            NextStep(finish = true, nextIndex = -1, nextRound = 1),
            computeNextStep(activeIndex = 2, pointCount = 3, round = 1, loopMode = false)
        )
    }

    @Test
    fun computeNextStepWrapsAroundInLoopMode() {
        assertEquals(
            NextStep(finish = false, nextIndex = 0, nextRound = 2),
            computeNextStep(activeIndex = 0, pointCount = 1, round = 1, loopMode = true)
        )
        assertEquals(
            NextStep(finish = false, nextIndex = 1, nextRound = 3),
            computeNextStep(activeIndex = 0, pointCount = 2, round = 3, loopMode = true)
        )
        assertEquals(
            NextStep(finish = false, nextIndex = 0, nextRound = 4),
            computeNextStep(activeIndex = 1, pointCount = 2, round = 3, loopMode = true)
        )
    }

    @Test
    fun untrustedPassThroughAlphaStaysBelowThresholdAndClamped() {
        val alpha = untrustedPassThroughAlpha(0.8f)
        assertTrue("应严格小于系统阈值 0.8f，实际=$alpha", alpha < 0.8f)
        assertTrue(alpha in 0.1f..0.8f)
        assertEquals(0.78f, alpha, 1e-6f)

        assertEquals(0.1f, untrustedPassThroughAlpha(0.0f), 1e-6f)
        assertEquals(0.8f, untrustedPassThroughAlpha(1.0f), 1e-6f)
    }

    @Test
    fun hasDisplayChangedIgnoresUnchangedMetricsAndNulls() {
        val landscape = DisplaySnapshot(width = 2560, height = 1600, rotation = 1)
        val sameLandscape = DisplaySnapshot(width = 2560, height = 1600, rotation = 1)
        val portrait = DisplaySnapshot(width = 1600, height = 2560, rotation = 0)
        val rotated180 = DisplaySnapshot(width = 2560, height = 1600, rotation = 3)

        assertFalse(hasDisplayChanged(null, landscape))
        assertFalse(hasDisplayChanged(landscape, null))
        assertFalse(hasDisplayChanged(landscape, sameLandscape))
        assertTrue(hasDisplayChanged(landscape, portrait))
        assertTrue(hasDisplayChanged(landscape, rotated180))
    }
}
