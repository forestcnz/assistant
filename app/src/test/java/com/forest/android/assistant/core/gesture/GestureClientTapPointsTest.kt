package com.forest.android.assistant.core.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/**
 * 手势单点微位移与坐标钳位单元测试：
 * 防止零长度 Path 或负浮点坐标再次导致鸿蒙/华为平板点击无响应或抛异常。
 */
class GestureClientTapPointsTest {

    @Test
    fun tapStrokePointsUsesOnePixelNonNegativeDisplacement() {
        val (start, end) = tapStrokePoints(500f, 300f)
        assertEquals(500f, start.first, 0f)
        assertEquals(300f, start.second, 0f)
        assertEquals(499f, end.first, 0f)
        assertEquals(300f, end.second, 0f)
        val dist = hypot((end.first - start.first).toDouble(), (end.second - start.second).toDouble())
        assertEquals(1.0, dist, 1e-6)
        assertTrue(start.first >= 0f && start.second >= 0f && end.first >= 0f && end.second >= 0f)
    }

    @Test
    fun tapStrokePointsClampsEdgesAndNegativeCoordinates() {
        val (zeroStart, zeroEnd) = tapStrokePoints(0f, 0f)
        assertEquals(0f to 0f, zeroStart)
        assertEquals(1f to 0f, zeroEnd)

        val (negStart, negEnd) = tapStrokePoints(-0.4f, -2f)
        assertEquals(0f to 0f, negStart)
        assertEquals(1f to 0f, negEnd)
    }

    @Test
    fun tapStrokePointsHandlesNonFiniteValues() {
        val (nanStart, nanEnd) = tapStrokePoints(Float.NaN, Float.POSITIVE_INFINITY)
        assertEquals(0f to 0f, nanStart)
        assertEquals(1f to 0f, nanEnd)
    }

    @Test
    fun normalizeStrokePointsExpandsSingleAndCoincidentPoints() {
        assertTrue(normalizeStrokePoints(emptyList()).isEmpty())

        val single = normalizeStrokePoints(listOf(240f to 680f))
        assertEquals(2, single.size)
        assertEquals(240f to 680f, single[0])
        assertEquals(239f to 680f, single[1])

        val coincident = normalizeStrokePoints(listOf(0f to 10f, 0f to 10f, 0f to 10f))
        assertEquals(2, coincident.size)
        assertEquals(0f to 10f, coincident[0])
        assertEquals(1f to 10f, coincident[1])
    }

    @Test
    fun normalizeStrokePointsPreservesSwipeAndClampsNegatives() {
        val swipe = listOf(-5f to 100f, 200f to -3f, 450f to 600f)
        val normalized = normalizeStrokePoints(swipe)
        assertEquals(listOf(0f to 100f, 200f to 0f, 450f to 600f), normalized)
    }
}
