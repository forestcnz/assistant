package com.forest.android.assistant.core.floaty

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 贴边几何单元测试：覆盖「半隐藏/完整贴边/旋转恢复/拖动钳位」这些之前靠手点验证的算法，
 * 防止贴边坐标又被改错（历史上出过旋转后悬浮球跑到屏幕中间、运行条写坏空闲位置的问题）。
 */
class FloatyGeometryTest {

    // 常见取值：35dp 悬浮球在 density=3 的 1080×1920 屏幕上约为 105px
    private val ball = 105
    private val screenW = 1080
    private val screenH = 1920
    private val margin = 18

    @Test
    fun peekedXHidesHalfOfTheBallOnBothSides() {
        val leftX = FloatyGeometry.peekedX(ball, screenW, DockSide.LEFT)
        val rightX = FloatyGeometry.peekedX(ball, screenW, DockSide.RIGHT)
        // 探出屏外约一半，屏内仍留约半圆可点
        assertEquals(52, FloatyGeometry.hiddenPx(ball))
        assertEquals(-52, leftX)
        assertEquals(1027, rightX)
        assertEquals(53, ball + leftX)      // 左侧留在屏内的宽度
        assertEquals(53, screenW - rightX)  // 右侧留在屏内的宽度
    }

    @Test
    fun hiddenPxAlwaysHidesAtLeastOnePixel() {
        assertEquals(1, FloatyGeometry.hiddenPx(1))
        assertEquals(50, FloatyGeometry.hiddenPx(100))
    }

    @Test
    fun visibleXKeepsMarginAndNeverLeavesTheScreen() {
        assertEquals(18, FloatyGeometry.visibleX(ball, screenW, DockSide.LEFT, margin))
        assertEquals(957, FloatyGeometry.visibleX(ball, screenW, DockSide.RIGHT, margin))
        // 控件比屏幕还宽时不能出现负坐标
        assertEquals(0, FloatyGeometry.visibleX(1200, screenW, DockSide.LEFT, margin))
        assertEquals(0, FloatyGeometry.visibleX(1200, screenW, DockSide.RIGHT, margin))
    }

    @Test
    fun sideOfTreatsOutOfScreenXAsDocked() {
        assertEquals(DockSide.LEFT, FloatyGeometry.sideOf(-52, ball, screenW))
        assertEquals(DockSide.RIGHT, FloatyGeometry.sideOf(1027, ball, screenW))
        // 恰好贴住右边界属于「完整显示」，不算半隐藏
        assertEquals(DockSide.NONE, FloatyGeometry.sideOf(screenW - ball, ball, screenW))
        assertEquals(DockSide.NONE, FloatyGeometry.sideOf(500, ball, screenW))
    }

    @Test
    fun sideByCenterUsesScreenMiddle() {
        assertEquals(DockSide.LEFT, FloatyGeometry.sideByCenter(0, ball, screenW))
        assertEquals(DockSide.LEFT, FloatyGeometry.sideByCenter(487, ball, screenW))
        assertEquals(DockSide.RIGHT, FloatyGeometry.sideByCenter(489, ball, screenW))
        assertEquals(DockSide.RIGHT, FloatyGeometry.sideByCenter(975, ball, screenW))
    }

    @Test
    fun restoreXKeepsDockAfterRotation() {
        // 竖屏右贴边的 x=1027；转到 1920 宽的横屏后必须重算成贴边位置，而不是钳到屏幕中间
        val portraitDockedRight = 1027
        assertEquals(
            1920 - ball + 52,
            FloatyGeometry.restoreX(portraitDockedRight, ball, 1920, DockSide.RIGHT, margin, true)
        )
        // 即便持久化方向丢失，也不能把 1027 当成屏内位置留在中间：这里验证「有方向就一定贴边」
        assertEquals(
            -52,
            FloatyGeometry.restoreX(portraitDockedRight, ball, screenW, DockSide.LEFT, margin, true)
        )
    }

    @Test
    fun restoreXWithoutDockPopsOutWhenAutoSnapDisabled() {
        // 关闭自动贴边后不保持半隐藏，按同侧完整显示
        assertEquals(
            1920 - ball - margin,
            FloatyGeometry.restoreX(1027, ball, 1920, DockSide.RIGHT, margin, false)
        )
        // 屏内历史位置原样钳位
        assertEquals(500, FloatyGeometry.restoreX(500, ball, screenW, DockSide.NONE, margin, true))
        assertEquals(975, FloatyGeometry.restoreX(2000, ball, screenW, DockSide.NONE, margin, true))
        assertEquals(0, FloatyGeometry.restoreX(-500, ball, screenW, DockSide.NONE, margin, true))
    }

    @Test
    fun clampDragXAllowsPeekButNeverLosesTheBall() {
        assertEquals(-52, FloatyGeometry.clampDragX(-5000, ball, screenW))
        assertEquals(1027, FloatyGeometry.clampDragX(5000, ball, screenW))
        assertEquals(300, FloatyGeometry.clampDragX(300, ball, screenW))
    }

    @Test
    fun clampXAndYKeepTheViewFullyVisible() {
        assertEquals(0, FloatyGeometry.clampX(-5, ball, screenW))
        assertEquals(975, FloatyGeometry.clampX(2000, ball, screenW))
        assertEquals(0, FloatyGeometry.clampY(-5, ball, screenH))
        assertEquals(1815, FloatyGeometry.clampY(5000, ball, screenH))
        // 控件比屏幕还高时退化为 0，不能出现负值
        assertEquals(0, FloatyGeometry.clampY(10, 2000, screenH))
    }

    @Test
    fun dragStartingAndEndingOnStopSettlesWithoutStopping() {
        val tracker = CapsuleTouchTracker()
        val candidate = tracker.onDown(
            pointerId = 0, rawX = 500f, rawY = 900f, startX = 100, startY = 880,
            isRunning = true, hitButton = RunningBarButton.STOP, isInjectedTouch = false
        )
        assertEquals(RunningBarButton.STOP, candidate)
        val move = tracker.onMove(rawX = 540f, rawY = 905f, touchSlop = 24)
        assertEquals(CapsuleMoveResult(dragging = true, dx = 40, dy = 5), move)
        val action = tracker.onUp(
            rawX = 540f, rawY = 905f, currentX = 140, currentY = 885, touchSlop = 24,
            isRunningNow = true, upHitButton = RunningBarButton.STOP, sameButtonView = true
        )
        assertEquals(CapsuleUpAction.SettleDrag(dx = 40, dy = 5, applyFinalOffset = true), action)
    }

    @Test
    fun fastFlickCrossingSlopOnUpSettlesWithoutStopping() {
        val tracker = CapsuleTouchTracker()
        tracker.onDown(
            pointerId = 0, rawX = 500f, rawY = 900f, startX = 100, startY = 880,
            isRunning = true, hitButton = RunningBarButton.STOP, isInjectedTouch = false
        )
        val action = tracker.onUp(
            rawX = 530f, rawY = 900f, currentX = 100, currentY = 880, touchSlop = 24,
            isRunningNow = true, upHitButton = RunningBarButton.STOP, sameButtonView = true
        )
        assertEquals(CapsuleUpAction.SettleDrag(dx = 30, dy = 0, applyFinalOffset = false), action)
    }

    @Test
    fun slightDriftFromTitleOrPauseOntoStopIsIgnored() {
        val fromTitle = CapsuleTouchTracker()
        fromTitle.onDown(0, 400f, 900f, 100, 880, true, RunningBarButton.NONE, false)
        assertEquals(
            CapsuleUpAction.Ignore,
            fromTitle.onUp(405f, 900f, 100, 880, 24, true, RunningBarButton.STOP, sameButtonView = false)
        )

        val fromPause = CapsuleTouchTracker()
        fromPause.onDown(0, 460f, 900f, 100, 880, true, RunningBarButton.PAUSE, false)
        assertEquals(
            CapsuleUpAction.Ignore,
            fromPause.onUp(470f, 900f, 100, 880, 24, true, RunningBarButton.STOP, sameButtonView = false)
        )
    }

    @Test
    fun multiTouchAndPointerSwitchNeverTriggerStop() {
        val tracker = CapsuleTouchTracker()
        tracker.onDown(0, 500f, 900f, 100, 880, true, RunningBarButton.STOP, false)
        tracker.onPointerDown()
        assertEquals(
            CapsuleUpAction.Ignore,
            tracker.onUp(500f, 900f, 100, 880, 24, true, RunningBarButton.STOP, sameButtonView = true)
        )

        tracker.onDown(0, 500f, 900f, 100, 880, true, RunningBarButton.STOP, false)
        tracker.onPointerUpSwitch(1, 500f, 900f, 100, 880)
        assertEquals(1, tracker.activePointerId)
        assertEquals(
            CapsuleUpAction.Ignore,
            tracker.onUp(500f, 900f, 100, 880, 24, true, RunningBarButton.STOP, sameButtonView = true)
        )
    }

    @Test
    fun rebuiltButtonViewAndInjectedTouchAreIgnored() {
        val rebuilt = CapsuleTouchTracker()
        rebuilt.onDown(0, 500f, 900f, 100, 880, true, RunningBarButton.STOP, false)
        rebuilt.clearButtonCandidate()
        assertEquals(
            CapsuleUpAction.Ignore,
            rebuilt.onUp(500f, 900f, 100, 880, 24, true, RunningBarButton.STOP, sameButtonView = false)
        )

        val injected = CapsuleTouchTracker()
        assertEquals(
            RunningBarButton.NONE,
            injected.onDown(0, 500f, 900f, 100, 880, true, RunningBarButton.STOP, isInjectedTouch = true)
        )
        assertEquals(CapsuleMoveResult(false, 0, 0), injected.onMove(550f, 900f, 24))
        assertEquals(
            CapsuleUpAction.Ignore,
            injected.onUp(500f, 900f, 100, 880, 24, true, RunningBarButton.STOP, sameButtonView = true)
        )
    }

    @Test
    fun genuineTapAndIdleBallAndStrayUpBehaveProperly() {
        val tracker = CapsuleTouchTracker()
        tracker.onDown(0, 500f, 900f, 100, 880, true, RunningBarButton.STOP, false)
        assertEquals(
            CapsuleUpAction.ClickStop,
            tracker.onUp(504f, 903f, 100, 880, 24, true, RunningBarButton.STOP, sameButtonView = true)
        )

        tracker.onDown(0, 450f, 900f, 100, 880, true, RunningBarButton.PAUSE, false)
        assertEquals(
            CapsuleUpAction.ClickPause,
            tracker.onUp(452f, 901f, 100, 880, 24, true, RunningBarButton.PAUSE, sameButtonView = true)
        )

        tracker.onDown(0, 50f, 500f, 10, 480, false, RunningBarButton.NONE, false)
        assertEquals(
            CapsuleUpAction.ClickIdleBall,
            tracker.onUp(52f, 501f, 10, 480, 24, false, RunningBarButton.NONE, sameButtonView = false)
        )

        tracker.onDown(0, 50f, 500f, 10, 480, false, RunningBarButton.NONE, false)
        assertEquals(CapsuleMoveResult(true, 40, 0), tracker.onMove(90f, 500f, 24))
        assertEquals(
            CapsuleUpAction.SettleDrag(40, 0, applyFinalOffset = true),
            tracker.onUp(90f, 500f, 50, 480, 24, false, RunningBarButton.NONE, sameButtonView = false)
        )

        // Stray ACTION_UP without ACTION_DOWN
        assertEquals(
            CapsuleUpAction.Ignore,
            tracker.onUp(500f, 900f, 100, 880, 24, true, RunningBarButton.STOP, sameButtonView = true)
        )
    }
}
