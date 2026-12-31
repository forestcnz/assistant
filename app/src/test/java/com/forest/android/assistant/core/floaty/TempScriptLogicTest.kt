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

    @Test
    fun dragStartingAndEndingOnStopOrRunSettlesWithoutClicking() {
        val tracker = TempBarTouchTracker()
        val candidate = tracker.onDown(
            pointerId = 0, rawX = 500f, rawY = 900f, startX = 0, startY = 80,
            stateToken = 13, hitButton = TempBarButton.STOP, isInjectedTouch = false
        )
        assertEquals(TempBarButton.STOP, candidate)
        val move = tracker.onMove(rawX = 540f, rawY = 905f, touchSlop = 24)
        assertEquals(TempBarMoveResult(dragging = true, dx = 40, dy = 5), move)
        assertTrue(tracker.moved)
        val action = tracker.onUp(
            rawX = 540f, rawY = 905f, currentX = 40, currentY = 75, touchSlop = 24,
            stateTokenNow = 13, upHitButton = TempBarButton.STOP, sameButtonView = true
        )
        assertEquals(TempBarUpAction.SettleDrag(dx = 40, dy = 5, applyFinalOffset = true), action)

        tracker.onDown(0, 300f, 900f, 0, 80, 12, TempBarButton.RUN, isInjectedTouch = false)
        tracker.onMove(330f, 900f, touchSlop = 24)
        assertEquals(
            TempBarUpAction.SettleDrag(dx = 30, dy = 0, applyFinalOffset = true),
            tracker.onUp(330f, 900f, 30, 80, 24, 12, TempBarButton.RUN, sameButtonView = true)
        )
    }

    @Test
    fun fastFlickCrossingSlopOnUpSettlesWithoutClicking() {
        val tracker = TempBarTouchTracker()
        tracker.onDown(0, 500f, 900f, 0, 80, 13, TempBarButton.STOP, isInjectedTouch = false)
        val action = tracker.onUp(
            rawX = 530f, rawY = 900f, currentX = 0, currentY = 80, touchSlop = 24,
            stateTokenNow = 13, upHitButton = TempBarButton.STOP, sameButtonView = true
        )
        assertEquals(TempBarUpAction.SettleDrag(dx = 30, dy = 0, applyFinalOffset = false), action)
    }

    @Test
    fun slightDriftFromBodyOrAnotherButtonOntoStopIsIgnored() {
        val tracker = TempBarTouchTracker()
        tracker.onDown(0, 400f, 900f, 0, 80, 13, TempBarButton.NONE, isInjectedTouch = false)
        assertEquals(
            TempBarUpAction.Ignore,
            tracker.onUp(405f, 900f, 0, 80, 24, 13, TempBarButton.STOP, sameButtonView = false)
        )

        tracker.onDown(0, 460f, 900f, 0, 80, 12, TempBarButton.EXIT, isInjectedTouch = false)
        assertEquals(
            TempBarUpAction.Ignore,
            tracker.onUp(468f, 900f, 0, 80, 24, 12, TempBarButton.RUN, sameButtonView = false)
        )
    }

    @Test
    fun multiTouchAndPointerSwitchNeverTriggerClick() {
        val tracker = TempBarTouchTracker()
        tracker.onDown(0, 500f, 900f, 0, 80, 13, TempBarButton.STOP, isInjectedTouch = false)
        tracker.onPointerDown()
        assertEquals(
            TempBarUpAction.Ignore,
            tracker.onUp(500f, 900f, 0, 80, 24, 13, TempBarButton.STOP, sameButtonView = true)
        )

        tracker.onDown(0, 500f, 900f, 0, 80, 13, TempBarButton.STOP, isInjectedTouch = false)
        tracker.onPointerUpSwitch(1, 500f, 900f, 0, 80)
        assertEquals(1, tracker.activePointerId)
        assertEquals(
            TempBarUpAction.Ignore,
            tracker.onUp(500f, 900f, 0, 80, 24, 13, TempBarButton.STOP, sameButtonView = true)
        )
    }

    @Test
    fun stateTransitionMidTapAndRebuiltButtonViewAreIgnored() {
        val tracker = TempBarTouchTracker()
        tracker.onDown(0, 500f, 900f, 0, 80, 13, TempBarButton.STOP, isInjectedTouch = false)
        assertEquals(
            TempBarUpAction.Ignore,
            tracker.onUp(502f, 901f, 0, 80, 24, 24, TempBarButton.STOP, sameButtonView = true)
        )

        tracker.onDown(0, 500f, 900f, 0, 80, 13, TempBarButton.STOP, isInjectedTouch = false)
        assertEquals(
            TempBarUpAction.Ignore,
            tracker.onUp(502f, 901f, 0, 80, 24, 13, TempBarButton.STOP, sameButtonView = false)
        )
    }

    @Test
    fun injectedTouchSuppressesBothClicksAndDragging() {
        val tracker = TempBarTouchTracker()
        assertEquals(
            TempBarButton.NONE,
            tracker.onDown(0, 500f, 900f, 0, 80, 13, TempBarButton.STOP, isInjectedTouch = true)
        )
        assertEquals(TempBarMoveResult(false, 0, 0), tracker.onMove(560f, 900f, 24))
        assertEquals(
            TempBarUpAction.Ignore,
            tracker.onUp(560f, 900f, 0, 80, 24, 13, TempBarButton.STOP, sameButtonView = true)
        )

        tracker.onDown(0, 500f, 900f, 0, 80, 13, TempBarButton.STOP, isInjectedTouch = true)
        tracker.onMove(560f, 900f, 24)
        assertFalse(tracker.onCancel())
    }

    @Test
    fun genuineTapsFireClickAndCancelAfterMoveRequestsSettle() {
        val tracker = TempBarTouchTracker()
        listOf(TempBarButton.STOP, TempBarButton.RUN, TempBarButton.UNDO, TempBarButton.EXIT).forEach { btn ->
            tracker.onDown(0, 500f, 900f, 0, 80, 10, btn, isInjectedTouch = false)
            assertEquals(
                TempBarUpAction.Click(btn),
                tracker.onUp(504f, 902f, 0, 80, 24, 10, btn, sameButtonView = true)
            )
        }

        tracker.onDown(0, 500f, 900f, 0, 80, 10, TempBarButton.RUN, isInjectedTouch = false)
        assertEquals(TempBarMoveResult(true, 35, 0), tracker.onMove(535f, 900f, 24))
        assertTrue(tracker.onCancel())
        assertFalse(tracker.moved)
    }

    @Test
    fun clampTempBarPositionAllowsBottomEdgeAndClampsBounds() {
        // 屏幕 1080x2400，悬浮条 400x80 -> maxX = 340, maxY = 2320
        assertEquals(
            0 to 0,
            clampTempBarPosition(x = 0, y = 0, viewW = 400, viewH = 80, screenW = 1080, screenH = 2400)
        )
        assertEquals(
            0 to 0,
            clampTempBarPosition(x = 0, y = -50, viewW = 400, viewH = 80, screenW = 1080, screenH = 2400)
        )
        assertEquals(
            -340 to 2320,
            clampTempBarPosition(x = -999, y = 3000, viewW = 400, viewH = 80, screenW = 1080, screenH = 2400)
        )
        assertEquals(
            340 to 120,
            clampTempBarPosition(x = 999, y = 120, viewW = 400, viewH = 80, screenW = 1080, screenH = 2400)
        )
        // 异常尺寸（悬浮条大于屏幕）安全钳回 (0, 0)
        assertEquals(
            0 to 0,
            clampTempBarPosition(x = 100, y = 200, viewW = 1200, viewH = 2500, screenW = 1080, screenH = 2400)
        )
    }

    @Test
    fun shouldEnablePickTouchOnlyInPickWithoutConfirm() {
        assertTrue(shouldEnablePickTouch(TempScriptState.PICK, hasConfirm = false))
        assertFalse(shouldEnablePickTouch(TempScriptState.PICK, hasConfirm = true))
        listOf(
            TempScriptState.IDLE,
            TempScriptState.CONFIG,
            TempScriptState.MANUAL,
            TempScriptState.RUNNING,
            TempScriptState.DONE
        ).forEach { st ->
            assertFalse("状态 $st 不应挂载定点触摸层", shouldEnablePickTouch(st, hasConfirm = false))
            assertFalse("状态 $st 有确认框时不应挂载定点触摸层", shouldEnablePickTouch(st, hasConfirm = true))
        }
    }

    @Test
    fun canStartRunFromAndStateAfterStopHandleManualMode() {
        listOf(TempScriptState.PICK, TempScriptState.MANUAL, TempScriptState.DONE).forEach { st ->
            assertTrue("状态 $st 有坐标时应允许执行", canStartRunFrom(st, pointCount = 1))
            assertFalse("状态 $st 无坐标时不应允许执行", canStartRunFrom(st, pointCount = 0))
        }
        listOf(TempScriptState.IDLE, TempScriptState.CONFIG, TempScriptState.RUNNING).forEach { st ->
            assertFalse("状态 $st 不应允许直接启动执行", canStartRunFrom(st, pointCount = 3))
        }
        assertEquals(TempScriptState.MANUAL, stateAfterStop(resumeManualAfterStop = true))
        assertEquals(TempScriptState.PICK, stateAfterStop(resumeManualAfterStop = false))
    }

    @Test
    fun manualAndPickButtonsSupportTapDragAndModeSwitchGuards() {
        val tracker = TempBarTouchTracker()
        listOf(TempBarButton.MANUAL, TempBarButton.PICK).forEach { btn ->
            tracker.onDown(0, 420f, 900f, 0, 0, 12, btn, isInjectedTouch = false)
            assertEquals(
                TempBarUpAction.Click(btn),
                tracker.onUp(423f, 902f, 0, 0, 24, 12, btn, sameButtonView = true)
            )

            // 从按钮起手拖动只结算位置，不触发模式切换
            tracker.onDown(0, 420f, 900f, 0, 0, 12, btn, isInjectedTouch = false)
            assertEquals(TempBarMoveResult(true, 40, 20), tracker.onMove(460f, 920f, 24))
            assertEquals(
                TempBarUpAction.SettleDrag(dx = 40, dy = 20, applyFinalOffset = true),
                tracker.onUp(460f, 920f, 40, -20, 24, 12, btn, sameButtonView = true)
            )

            // 按下期间状态切换（stateToken 变更）时忽略点击
            tracker.onDown(0, 420f, 900f, 0, 0, 12, btn, isInjectedTouch = false)
            assertEquals(
                TempBarUpAction.Ignore,
                tracker.onUp(421f, 900f, 0, 0, 24, 13, btn, sameButtonView = true)
            )
        }
    }

    @Test
    fun interactiveBarKeepsFixedLayoutAndDisablesEditButtonsInManualMode() {
        assertEquals(
            TempBarInteractiveState(
                modeButton = TempBarButton.MANUAL,
                undoEnabled = false,
                clearEnabled = false,
                exitEnabled = true,
                runEnabled = false
            ),
            computeInteractiveBarState(TempScriptState.PICK, pointCount = 0)
        )
        assertEquals(
            TempBarInteractiveState(
                modeButton = TempBarButton.MANUAL,
                undoEnabled = true,
                clearEnabled = true,
                exitEnabled = true,
                runEnabled = true
            ),
            computeInteractiveBarState(TempScriptState.PICK, pointCount = 3)
        )
        assertEquals(
            TempBarInteractiveState(
                modeButton = TempBarButton.PICK,
                undoEnabled = false,
                clearEnabled = false,
                exitEnabled = true,
                runEnabled = false
            ),
            computeInteractiveBarState(TempScriptState.MANUAL, pointCount = 0)
        )
        assertEquals(
            TempBarInteractiveState(
                modeButton = TempBarButton.PICK,
                undoEnabled = false,
                clearEnabled = false,
                exitEnabled = true,
                runEnabled = true
            ),
            computeInteractiveBarState(TempScriptState.MANUAL, pointCount = 3)
        )
    }
}
