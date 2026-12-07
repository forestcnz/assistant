package com.forest.android.assistant.core.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 近中心找图的选择逻辑：只按到中心的距离挑选，分数只用于距离相同时的兜底。 */
class ImageCenterMatchTest {

    @Test
    fun picksClosestMatchInsteadOfHighestScore() {
        val matches = listOf(
            ImageApi.Match(10, 10, 0.99),
            ImageApi.Match(100, 100, 0.80),
            ImageApi.Match(90, 110, 0.90)
        )
        assertEquals(ImageApi.Match(100, 100, 0.80), ImageApi.closestToCenter(matches, 100, 100))
    }

    @Test
    fun breaksDistanceTieByHigherScore() {
        val matches = listOf(
            ImageApi.Match(80, 100, 0.85),
            ImageApi.Match(120, 100, 0.95)
        )
        assertEquals(ImageApi.Match(120, 100, 0.95), ImageApi.closestToCenter(matches, 100, 100))
    }

    @Test
    fun usesStablePositionOrderWhenDistanceAndScoreTie() {
        val matches = listOf(
            ImageApi.Match(120, 100, 0.9),
            ImageApi.Match(80, 100, 0.9)
        )
        assertEquals(ImageApi.Match(80, 100, 0.9), ImageApi.closestToCenter(matches, 100, 100))
    }

    @Test
    fun emptyMatchesReturnNull() {
        assertNull(ImageApi.closestToCenter(emptyList(), 100, 100))
    }
}
