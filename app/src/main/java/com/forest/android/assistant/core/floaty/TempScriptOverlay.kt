package com.forest.android.assistant.core.floaty

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.forest.android.assistant.R
import com.forest.android.assistant.core.engine.ScriptRunner
import com.forest.android.assistant.core.gesture.GestureClient
import com.forest.android.assistant.core.gesture.ScriptAccessibilityService
import com.forest.android.assistant.core.recording.RecordingService
import com.forest.android.assistant.ui.AppPalette
import com.forest.android.assistant.ui.AppToast as Toast
import java.util.Locale
import java.util.concurrent.Executors

/** 临时脚本辅助色：与设计稿的雾蓝暖白一致，只做局部补充。 */
private val TS_SOFT_BG = 0xFFF1F4F8.toInt()
private val TS_MUTED_TEXT = 0xFF7B8797.toInt()
private val TS_TIP_TEXT = 0xFF5D6C7F.toInt()
private val TS_CLOSE_TEXT = 0xFF5A6A80.toInt()
private val TS_STEPPER_BORDER = 0xFFC9D8E8.toInt()
private val TS_CHIP_BG = 0xFFF5F7FA.toInt()
private val TS_CHIP_ON_BORDER = 0xFFB9CFE4.toInt()
private val TS_CHIP_TEXT = 0xFF4C5B70.toInt()
private val TS_SEG_BG = 0xFFEEF1F5.toInt()
private val TS_TIP_BG = 0xFFF5F8FB.toInt()
private val TS_INFO_BG = 0xFFDCE8F5.toInt()

/** 临时脚本控制条尺寸与深色胶囊配色：与 FloatyManager 任务进行条保持一致。 */
private const val TS_BAR_MIN_HEIGHT_DP = 28
private const val TS_BAR_CORNER_RADIUS_DP = 14f
private const val TS_BAR_ELEVATION_DP = 8f
private const val TS_BAR_BTN_HEIGHT_DP = 22
private const val TS_BAR_BTN_RADIUS_DP = 8f
private val TS_BAR_ACTIVE_DOT = 0xFF7DD3B0.toInt()
private val TS_BAR_MANUAL_DOT = 0xFFF2B35A.toInt()
private val TS_BAR_INVERSE_STROKE = 0x26FFFFFF
private val TS_BAR_INVERSE_BTN_BG = 0x28FFFFFF
private val TS_BAR_RIPPLE = 0x33FFFFFF

/** 下一步调度结果：用于在点击真正完成回调后再决定结束还是推进。 */
internal data class NextStep(val finish: Boolean, val nextIndex: Int, val nextRound: Int)

internal fun computeNextStep(
    activeIndex: Int,
    pointCount: Int,
    round: Int,
    loopMode: Boolean
): NextStep = when {
    !loopMode && activeIndex >= pointCount - 1 -> NextStep(finish = true, nextIndex = -1, nextRound = round)
    activeIndex < pointCount - 1 -> NextStep(finish = false, nextIndex = activeIndex + 1, nextRound = round)
    else -> NextStep(finish = false, nextIndex = 0, nextRound = round + 1)
}

/** 回退为应用悬浮窗时，保证窗口不透明度略低于系统允许的穿透阈值，避免 Android 12+ 拦截点击。 */
internal fun untrustedPassThroughAlpha(maxObscuringOpacity: Float): Float =
    (maxObscuringOpacity - 0.02f).coerceIn(0.1f, 0.8f)

internal data class DisplaySnapshot(val width: Int, val height: Int, val rotation: Int)

/** 仅当屏幕真实宽高或旋转角变化时才视为屏幕改变，避免外接键盘/手写笔/主题切换误退临时脚本。 */
internal fun hasDisplayChanged(prev: DisplaySnapshot?, cur: DisplaySnapshot?): Boolean =
    prev != null && cur != null && prev != cur

/** 临时脚本会话状态：手动模式下保留已定坐标并移除全屏触摸层，让用户正常操作下层应用。 */
internal enum class TempScriptState { IDLE, CONFIG, PICK, MANUAL, RUNNING, DONE }

/** 临时脚本悬浮条位置钳位（Gravity.BOTTOM | CENTER_HORIZONTAL）：允许贴到屏幕最底边（y = 0）和最顶边，不越出真实屏幕。 */
internal fun clampTempBarPosition(
    x: Int,
    y: Int,
    viewW: Int,
    viewH: Int,
    screenW: Int,
    screenH: Int
): Pair<Int, Int> {
    val maxX = ((screenW - viewW) / 2).coerceAtLeast(0)
    val maxY = (screenH - viewH).coerceAtLeast(0)
    return x.coerceIn(-maxX, maxX) to y.coerceIn(0, maxY)
}

/** 仅在定点态且无确认框时挂载全屏定点触摸层；手动模式/执行/完成/弹窗均不拦截屏幕触摸。 */
internal fun shouldEnablePickTouch(state: TempScriptState, hasConfirm: Boolean): Boolean =
    state == TempScriptState.PICK && !hasConfirm

/** 定点态、手动模式与完成态在已有坐标时均允许直接触发执行。 */
internal fun canStartRunFrom(state: TempScriptState, pointCount: Int): Boolean =
    pointCount > 0 && (
        state == TempScriptState.PICK ||
            state == TempScriptState.MANUAL ||
            state == TempScriptState.DONE
        )

/** 停止执行后恢复启动前的交互模式：从手动模式启动则回到手动模式，否则回到定点模式。 */
internal fun stateAfterStop(resumeManualAfterStop: Boolean): TempScriptState =
    if (resumeManualAfterStop) TempScriptState.MANUAL else TempScriptState.PICK

/** 临时脚本悬浮条可触发的按钮类型。 */
internal enum class TempBarButton { NONE, MANUAL, PICK, UNDO, CLEAR, EXIT, RUN, STOP, RUN_AGAIN }

/** 定点/手动模式共用 5 键固定宽度布局：仅首键图标切换，手动模式下回退与删除置灰不可用。 */
internal data class TempBarInteractiveState(
    val modeButton: TempBarButton,
    val undoEnabled: Boolean,
    val clearEnabled: Boolean,
    val exitEnabled: Boolean,
    val runEnabled: Boolean
)

internal fun computeInteractiveBarState(
    state: TempScriptState,
    pointCount: Int
): TempBarInteractiveState {
    val isManual = state == TempScriptState.MANUAL
    val hasPoints = pointCount > 0
    val canEdit = state == TempScriptState.PICK && hasPoints
    return TempBarInteractiveState(
        modeButton = if (isManual) TempBarButton.PICK else TempBarButton.MANUAL,
        undoEnabled = canEdit,
        clearEnabled = canEdit,
        exitEnabled = true,
        runEnabled = hasPoints
    )
}

/** 临时脚本悬浮条拖动判定结果。 */
internal data class TempBarMoveResult(val dragging: Boolean, val dx: Int, val dy: Int)

/** 临时脚本悬浮条抬手后的唯一确定动作。 */
internal sealed class TempBarUpAction {
    data class SettleDrag(val dx: Int, val dy: Int, val applyFinalOffset: Boolean) : TempBarUpAction()
    data class Click(val button: TempBarButton) : TempBarUpAction()
    data object Ignore : TempBarUpAction()
}

/**
 * 临时脚本悬浮条触摸状态机（纯函数式逻辑，无 Android 依赖，便于单元测试）：
 * 与 FloatyGeometry.CapsuleTouchTracker 对齐，统一判定拖动与点击，
 * 杜绝从按钮起手拖动、快速甩动未跨过阈值、多指切换、状态变更或自点注入误触发点击。
 */
internal class TempBarTouchTracker {
    var activePointerId: Int = -1
        private set
    var stateTokenOnDown: Int = -1
        private set
    var startX: Int = 0
        private set
    var startY: Int = 0
        private set
    var moved: Boolean = false
        private set

    private var downX: Float = 0f
    private var downY: Float = 0f
    private var multiTouch: Boolean = false
    private var downButton: TempBarButton = TempBarButton.NONE
    private var injectedOnDown: Boolean = false

    fun onDown(
        pointerId: Int,
        rawX: Float,
        rawY: Float,
        startX: Int,
        startY: Int,
        stateToken: Int,
        hitButton: TempBarButton,
        isInjectedTouch: Boolean
    ): TempBarButton {
        activePointerId = pointerId
        stateTokenOnDown = stateToken
        downX = rawX
        downY = rawY
        this.startX = startX
        this.startY = startY
        moved = false
        multiTouch = false
        injectedOnDown = isInjectedTouch
        downButton = if (isInjectedTouch) TempBarButton.NONE else hitButton
        return downButton
    }

    fun onPointerDown() {
        multiTouch = true
        downButton = TempBarButton.NONE
    }

    fun onMove(rawX: Float, rawY: Float, touchSlop: Int): TempBarMoveResult {
        if (activePointerId == -1 || injectedOnDown) return TempBarMoveResult(false, 0, 0)
        val dx = rawX - downX
        val dy = rawY - downY
        val slop = touchSlop.toFloat()
        if (!moved && dx * dx + dy * dy > slop * slop) {
            moved = true
            downButton = TempBarButton.NONE
        }
        return TempBarMoveResult(moved, dx.toInt(), dy.toInt())
    }

    fun onPointerUpSwitch(
        newPointerId: Int,
        newRawX: Float,
        newRawY: Float,
        currentX: Int,
        currentY: Int
    ) {
        multiTouch = true
        downButton = TempBarButton.NONE
        activePointerId = newPointerId
        downX = newRawX
        downY = newRawY
        startX = currentX
        startY = currentY
    }

    fun onUp(
        rawX: Float,
        rawY: Float,
        currentX: Int,
        currentY: Int,
        touchSlop: Int,
        stateTokenNow: Int,
        upHitButton: TempBarButton,
        sameButtonView: Boolean
    ): TempBarUpAction {
        if (activePointerId == -1 || injectedOnDown) {
            reset()
            return TempBarUpAction.Ignore
        }
        val dx = rawX - downX
        val dy = rawY - downY
        val slop = touchSlop.toFloat()
        val exceededSlop = dx * dx + dy * dy > slop * slop
        val positionChanged = currentX != startX || currentY != startY
        val wasDrag = moved || exceededSlop || positionChanged
        val action = when {
            wasDrag -> TempBarUpAction.SettleDrag(dx.toInt(), dy.toInt(), applyFinalOffset = moved)
            multiTouch -> TempBarUpAction.Ignore
            stateTokenOnDown == stateTokenNow && sameButtonView &&
                downButton != TempBarButton.NONE && upHitButton == downButton ->
                TempBarUpAction.Click(downButton)
            else -> TempBarUpAction.Ignore
        }
        reset()
        return action
    }

    fun onCancel(): Boolean {
        val shouldSettle = moved && !injectedOnDown
        reset()
        return shouldSettle
    }

    fun clearButtonCandidate() {
        downButton = TempBarButton.NONE
    }

    fun reset() {
        activePointerId = -1
        stateTokenOnDown = -1
        downX = 0f
        downY = 0f
        startX = 0
        startY = 0
        moved = false
        multiTouch = false
        downButton = TempBarButton.NONE
        injectedOnDown = false
    }
}

private fun rawXOf(event: MotionEvent, pointerIndex: Int = 0): Float =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) event.getRawX(pointerIndex) else event.rawX

private fun rawYOf(event: MotionEvent, pointerIndex: Int = 0): Float =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) event.getRawY(pointerIndex) else event.rawY

private fun tsRounded(
    fill: Int,
    radiusDp: Float,
    density: Float,
    strokeDp: Float = 0f,
    strokeColor: Int = 0
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    setColor(fill)
    cornerRadius = radiusDp * density
    if (strokeDp > 0f) setStroke((strokeDp * density).toInt().coerceAtLeast(1), strokeColor)
}

private fun tsAlphaColor(color: Int, alpha: Float): Int {
    val a = (Color.alpha(color) * alpha.coerceIn(0f, 1f)).toInt().coerceIn(0, 255)
    return (color and 0x00FFFFFF) or (a shl 24)
}

/**
 * 临时脚本：在悬浮窗上完成「创建设置 → 屏幕定点 / 手动操作 → 按序循环点击 → 停止/退出」。
 *
 * 交互与约束（对应 docs/temp-script-design.html）：
 * - 入口在悬浮任务面板的「快捷工具」首行；不写入任务列表，不生成脚本文件，退出即清除坐标；
 * - 创建时可设置间隔（默认 500ms，50–60000ms）与执行方式（默认循环执行，可选执行一次）；
 * - 定点时点屏幕任意位置添加坐标并自动编号，长按拖动空心圆环可微调，撤销/清空/退出均有确认保护；
 * - 手动模式下保留已定坐标（虚线半透明显示且不画中心点）并移除全屏触摸层，让用户正常操作下层应用；
 *   可随时切回定点或直接执行，停止执行后会回到启动前的模式；
 * - 序号标记为透明底色的空心圆环 + 白色描边数字，不填色、不遮挡 APP 内元素；
 * - 会话期优先使用无障碍可信窗口 TYPE_ACCESSIBILITY_OVERLAY，并把标记绘制层与定点触摸层拆开：
 *   手动/执行/完成/弹窗时同步移除触摸层，只保留永久不可触摸的标记层与独立底栏窗口，
 *   按编号 1→2→…→n→1… 循环点击（或执行一次），默认一直循环直到手动停止。
 */
object TempScriptOverlay {
    private const val TAG = "ScriptJs"

    private const val DEFAULT_INTERVAL_MS = 500
    private const val MIN_INTERVAL_MS = 50
    private const val MAX_INTERVAL_MS = 60_000
    private const val MAX_POINTS = 99
    // 与流程编辑器坐标点击模块的 50ms 对齐，确保 60Hz 平板能稳定采集到多帧触控
    private const val CLICK_DURATION_MS = 50L
    private const val TOAST_MS = 1800L
    /** 第一轮第一次点击前的延迟，给用户留出看到开始提示后移开手指的时间。 */
    private const val FIRST_CLICK_DELAY_MS = 1000L
    private const val PULSE_FRAME_MS = 33L
    /** 底栏拖动位置单独记忆，退出临时脚本后仍保留上次摆放位置。 */
    private const val BAR_PREFS = "temp_script_bar"
    private const val KEY_BAR_X = "x"
    private const val KEY_BAR_Y = "y"
    private const val BAR_BOTTOM_MARGIN_DP = 6

    private enum class ConfirmType { CLEAR, EXIT }
    private data class TempPoint(var x: Float, var y: Float)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val clickExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "temp-script-click").apply { isDaemon = true }
    }

    @Volatile
    private var state: TempScriptState = TempScriptState.IDLE
    private var resumeManualAfterStop = false

    private var appContext: Context? = null
    private var windowManager: WindowManager? = null

    // 会话期（定点/执行/完成）窗口上下文：优先无障碍服务，确保 TYPE_ACCESSIBILITY_OVERLAY 可信穿透
    private var sessionContext: Context? = null
    private var sessionWindowManager: WindowManager? = null
    private var sessionWindowType: Int = 0
    private var usingAccessibilityOverlay = false
    private var recordedDisplay: DisplaySnapshot? = null

    private var intervalMs = DEFAULT_INTERVAL_MS
    private var loopMode = true
    private val points = mutableListOf<TempPoint>()

    private var activeIndex = -1
    private var round = 1
    @Volatile
    private var runToken = 0
    private var pendingNextTick: Runnable? = null

    private var topInsetPx = 0

    private var restoreFloatyOnExit = false
    private var restoreConsoleOnExit = false

    // 视图引用
    private var configView: View? = null
    private var configBackdrop: View? = null
    private var markerLayer: MarkerLayer? = null
    private var markerParams: WindowManager.LayoutParams? = null
    private var pickTouchLayer: PickTouchLayer? = null
    private var pickTouchParams: WindowManager.LayoutParams? = null
    private var barView: TempScriptBar? = null
    private var barParams: WindowManager.LayoutParams? = null
    private var dialogView: View? = null

    // 创建卡片里的表单控件
    private var intervalInput: EditText? = null
    private var chipViews: List<Pair<Int, TextView>> = emptyList()
    private var modeButtons: List<Pair<Boolean, TextView>> = emptyList()
    private var modeHelpView: TextView? = null

    // 当前交互状态
    private var confirmType: ConfirmType? = null
    private var draggingIndex = -1
    private var draggingActive = false

    // 顶部提示 / 短暂提示胶囊
    private var activeToastMessage: String? = null
    private var toastUntil = 0L
    private var pendingToastHide: Runnable? = null

    /** 临时脚本悬浮层是否正在使用中（用于阻止任务、录制并发启动）。 */
    fun isActive(): Boolean = state != TempScriptState.IDLE

    private fun activeSessionContext(): Context? = sessionContext ?: appContext

    private fun activeSessionWm(): WindowManager? = sessionWindowManager ?: windowManager

    private fun activeSessionWindowType(): Int =
        if (sessionWindowType != 0) sessionWindowType else overlayWindowType()

    /** API 30+ 使用 ALWAYS 覆盖长边摄像头区域，避免平板横屏时窗口相对物理屏发生偏移。 */
    private fun applyFullscreenCutout(lp: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            lp.setFitInsetsTypes(0)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    /** 顶部短提示的脉冲重绘：仅执行中需要连续动画。 */
    private val pulseTick = object : Runnable {
        override fun run() {
            if (state != TempScriptState.RUNNING) return
            markerLayer?.invalidate()
            mainHandler.postDelayed(this, PULSE_FRAME_MS)
        }
    }

    // ==================== 对外入口 ====================

    /**
     * 从悬浮面板「快捷工具」进入创建设置。
     * 校验失败时保持面板不变并给出原因；成功时收起面板与悬浮球，显示居中设置卡片。
     */
    fun showCreate(context: Context) {
        if (state != TempScriptState.IDLE) {
            Log.i(TAG, "临时脚本已在使用中，忽略重复入口")
            return
        }
        val app = context.applicationContext
        if (!FloatyManager.hasOverlayPermission(app)) {
            Toast.makeText(app, "请先允许显示悬浮窗", Toast.LENGTH_LONG).show()
            return
        }
        if (ScriptRunner.state.value.running) {
            Toast.makeText(app, "请先停止正在运行的任务", Toast.LENGTH_LONG).show()
            return
        }
        if (RecordingService.active) {
            Toast.makeText(app, "正在录制操作，请先完成录制", Toast.LENGTH_LONG).show()
            return
        }
        if (!GestureClient.available()) {
            Toast.makeText(app, "请先开启无障碍服务，再使用临时脚本", Toast.LENGTH_LONG).show()
            return
        }
        val wm = app.getSystemService(WindowManager::class.java) ?: return
        appContext = app
        windowManager = wm
        sessionContext = null
        sessionWindowManager = null
        sessionWindowType = 0
        usingAccessibilityOverlay = false
        intervalMs = DEFAULT_INTERVAL_MS
        loopMode = true
        points.clear()
        resumeManualAfterStop = false
        activeIndex = -1
        round = 1
        runToken++
        confirmType = null
        draggingIndex = -1
        draggingActive = false
        activeToastMessage = null
        toastUntil = 0L
        topInsetPx = statusTopInset(app, wm)
        recordedDisplay = currentDisplaySnapshot(wm)

        // 收起任务面板、悬浮球与日志控制台（只切可见性，结束后统一恢复）
        restoreFloatyOnExit = FloatyManager.prepareForPicker()
        restoreConsoleOnExit = ConsoleOverlay.isShowing() && ConsoleOverlay.hideForScreenshot()

        state = TempScriptState.CONFIG
        if (!attachConfig(app, wm)) {
            state = TempScriptState.IDLE
            restoreAfterSessionExit(app, openTools = false)
            Toast.makeText(app, "无法显示临时脚本设置", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * 屏幕方向/尺寸变化：临时坐标使用物理像素，变化后清空并退出，提示用户重新定点。
     * 由 App 的配置变化回调统一调用（主线程）。
     */
    fun onScreenSizeChanged(context: Context) {
        if (state == TempScriptState.IDLE) return
        val wm = activeSessionWm() ?: context.getSystemService(WindowManager::class.java)
        val current = currentDisplaySnapshot(wm)
        if (!hasDisplayChanged(recordedDisplay, current)) return
        val wasConfig = state == TempScriptState.CONFIG
        val hadPoints = points.isNotEmpty()
        exitSession()
        val msg = when {
            wasConfig -> "屏幕方向或尺寸已变化，已退出临时脚本"
            hadPoints -> "屏幕方向或尺寸已变化，临时坐标已清空"
            else -> "屏幕方向或尺寸已变化，已退出临时脚本"
        }
        Toast.makeText(context.applicationContext, msg, Toast.LENGTH_LONG).show()
    }

    /** 无障碍服务解绑/销毁时收尾会话，避免无障碍悬浮窗失效或执行期空转。 */
    fun onAccessibilityServiceUnbound() {
        mainHandler.post {
            if (state != TempScriptState.IDLE && (usingAccessibilityOverlay || state == TempScriptState.RUNNING)) {
                val ctx = (appContext ?: sessionContext)?.applicationContext
                exitSession()
                if (ctx != null) {
                    Toast.makeText(ctx, "无障碍服务已断开，已退出临时脚本", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ==================== 创建设置卡片 ====================

    private fun attachConfig(context: Context, wm: WindowManager): Boolean {
        val d = context.resources.displayMetrics.density
        val view = buildConfigView(context)
        @Suppress("DEPRECATION")
        val screen = Point().also { wm.defaultDisplay.getSize(it) }
        val width = minOf((332 * d).toInt(), (screen.x - (36 * d).toInt()).coerceAtLeast(1))
        // 全屏遮罩单独一层：既呈现设计稿的暗色背景，也吃掉卡片外点击，避免误触下层应用
        val backdrop = View(context).apply {
            setBackgroundColor(0x75101A2A.toInt())
            isClickable = true
            setOnClickListener { }
        }
        val backdropLp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            applyFullscreenCutout(this)
        }
        val lp = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            0,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }
        return try {
            wm.addView(backdrop, backdropLp)
            configBackdrop = backdrop
            try {
                wm.addView(view, lp)
                configView = view
                true
            } catch (e: Exception) {
                Log.w(TAG, "临时脚本设置窗口显示失败: ${e.message}")
                configView = null
                configBackdrop = null
                try {
                    wm.removeViewImmediate(backdrop)
                } catch (_: Exception) {
                }
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "临时脚本设置遮罩显示失败: ${e.message}")
            false
        }
    }

    private fun buildConfigView(context: Context): View {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val ink = AppPalette.ON_SURFACE
        val muted = AppPalette.ON_SURFACE_VARIANT
        val primary = AppPalette.PRIMARY
        val blueDeep = AppPalette.ON_PRIMARY_CONTAINER
        val blueSoft = AppPalette.PRIMARY_CONTAINER

        fun label(text: String, sp: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
            this.text = text
            textSize = sp
            setTextColor(color)
            includeFontPadding = false
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

        fun pill(text: String, bg: Int, fg: Int): TextView = label(text, 9.5f, fg, true).apply {
            gravity = Gravity.CENTER
            background = tsRounded(bg, 10f, d)
            setPadding(dp(6), 0, dp(6), 0)
        }

        fun formButton(text: String, bg: Int, fg: Int, onClick: () -> Unit) = label(text, 12.5f, fg, true).apply {
            gravity = Gravity.CENTER
            background = tsRounded(bg, 12f, d)
            isClickable = true
            isFocusable = true
            contentDescription = text
            setOnClickListener { onClick() }
        }

        val card = object : LinearLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    cancelConfig()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            background = tsRounded(AppPalette.SURFACE, 20f, d, 1f, AppPalette.OUTLINE_VARIANT)
            elevation = 16f * d
            clipToOutline = true
        }

        // —— 头部：标题 + 说明 + 关闭 ——
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(dp(14), dp(13), dp(14), dp(6))
        }
        val titleCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(label("临时脚本", 15f, ink, true))
        titleCol.addView(label("屏幕上点选坐标，按编号顺序点击", 10f, muted).apply {
            setPadding(0, dp(2), 0, 0)
        })
        header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val close = label("×", 16f, TS_CLOSE_TEXT, true).apply {
            gravity = Gravity.CENTER
            background = tsRounded(TS_SOFT_BG, 13f, d)
            contentDescription = "关闭临时脚本设置"
            isClickable = true
            isFocusable = true
            setOnClickListener { cancelConfig() }
        }
        header.addView(close, LinearLayout.LayoutParams(dp(26), dp(26)).apply { topMargin = dp(2) })
        card.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(2), dp(14), dp(2))
        }

        // —— 执行间隔 ——
        val intervalHead = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(label("执行间隔", 11.5f, ink, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(pill("默认 500 ms", blueSoft, blueDeep), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(21)))
        }
        body.addView(intervalHead, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val minus = TextView(context).apply {
            text = "−"
            textSize = 18f
            setTextColor(blueDeep)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = tsRounded(TS_SOFT_BG, 10f, d)
            isClickable = true
            contentDescription = "减少 50 毫秒"
            setOnClickListener { adjustInterval(-50) }
        }
        val plus = TextView(context).apply {
            text = "+"
            textSize = 18f
            setTextColor(blueDeep)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = tsRounded(TS_SOFT_BG, 10f, d)
            isClickable = true
            contentDescription = "增加 50 毫秒"
            setOnClickListener { adjustInterval(50) }
        }
        val input = EditText(context).apply {
            setText(intervalMs.toString())
            textSize = 15f
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_NUMBER
            imeOptions = EditorInfo.IME_ACTION_DONE
            background = null
            setPadding(0, 0, 0, 0)
            includeFontPadding = false
            isSingleLine = true
            filters = arrayOf<InputFilter>(InputFilter.LengthFilter(5))
            setSelectAllOnFocus(true)
            contentDescription = "执行间隔（毫秒）"
        }
        intervalInput = input
        val unit = label("ms", 10.5f, muted, true)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = tsRounded(AppPalette.SURFACE, 10f, d, 1.5f, TS_STEPPER_BORDER)
            addView(input, LinearLayout.LayoutParams(dp(58), LinearLayout.LayoutParams.MATCH_PARENT))
            addView(unit, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val stepper = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(minus, LinearLayout.LayoutParams(dp(36), dp(38)))
            addView(box, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                leftMargin = dp(6)
                rightMargin = dp(6)
            })
            addView(plus, LinearLayout.LayoutParams(dp(36), dp(38)))
        }
        body.addView(stepper, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })

        val chipsRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val chipValues = listOf(200, 500, 1000, 2000)
        chipViews = chipValues.mapIndexed { index, value ->
            val chip = label("$value ms", 10f, TS_CHIP_TEXT, true).apply {
                gravity = Gravity.CENTER
                background = tsRounded(TS_CHIP_BG, 8f, d)
                isClickable = true
                contentDescription = "间隔 $value 毫秒"
                setOnClickListener {
                    val edit = intervalInput
                    edit?.setText(value.toString())
                    edit?.setSelection(edit.text?.length ?: 0)
                    renderConfigSelections()
                }
            }
            chipsRow.addView(chip, LinearLayout.LayoutParams(0, dp(27), 1f).apply {
                if (index < chipValues.lastIndex) rightMargin = dp(5)
            })
            value to chip
        }
        body.addView(chipsRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(7)
        })
        body.addView(label("两次点击之间等待的时间，可设 50–60000 ms。", 9.5f, TS_MUTED_TEXT).apply {
            setPadding(0, dp(5), 0, 0)
        })

        // —— 执行方式（默认循环执行） ——
        val modeHead = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(label("执行方式", 11.5f, ink, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(pill("默认循环", blueSoft, blueDeep), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(21)))
        }
        body.addView(modeHead, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(11)
        })

        fun modeButton(text: String, isLoop: Boolean): TextView = label(text, 11f, muted, true).apply {
            gravity = Gravity.CENTER
            isClickable = true
            contentDescription = text
            setOnClickListener {
                loopMode = isLoop
                renderConfigSelections()
            }
        }
        val loopBtn = modeButton("循环执行", true)
        val onceBtn = modeButton("执行一次", false)
        modeButtons = listOf(true to loopBtn, false to onceBtn)
        val seg = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = tsRounded(TS_SEG_BG, 10f, d)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            addView(loopBtn, LinearLayout.LayoutParams(0, dp(30), 1f).apply { rightMargin = dp(2) })
            addView(onceBtn, LinearLayout.LayoutParams(0, dp(30), 1f).apply { leftMargin = dp(2) })
        }
        body.addView(seg, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })
        modeHelpView = label("", 9.5f, TS_MUTED_TEXT).apply { setPadding(0, dp(5), 0, 0) }
        body.addView(modeHelpView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // —— 定点提示 ——
        val tip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = tsRounded(TS_TIP_BG, 10f, d)
            setPadding(dp(8), dp(8), dp(9), dp(8))
            val info = label("i", 9f, primary, true).apply {
                gravity = Gravity.CENTER
                background = tsRounded(TS_INFO_BG, 7f, d)
            }
            addView(info, LinearLayout.LayoutParams(dp(14), dp(14)).apply {
                topMargin = dp(1)
                rightMargin = dp(6)
            })
            addView(label("点屏幕添加坐标，拖动圆环微调；切「手动」可保留坐标并正常操作，退出后不保存。", 9.5f, TS_TIP_TEXT).apply {
                setLineSpacing(0f, 1.2f)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        body.addView(tip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(11)
        })
        card.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // —— 底部操作 ——
        val cancel = formButton("取消", blueSoft, blueDeep) { cancelConfig() }
        val start = formButton("开始定点", primary, AppPalette.ON_PRIMARY) {
            val raw = intervalInput?.text?.toString()?.trim().orEmpty()
            val parsed = raw.toIntOrNull()
            if (parsed == null || parsed !in MIN_INTERVAL_MS..MAX_INTERVAL_MS) {
                Toast.makeText(context, "执行间隔需为 50–60000 的整数毫秒", Toast.LENGTH_LONG).show()
                return@formButton
            }
            if (!GestureClient.available()) {
                Toast.makeText(context, "请先开启无障碍服务", Toast.LENGTH_LONG).show()
                return@formButton
            }
            intervalMs = parsed
            beginPicking(context)
        }
        val foot = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(10), dp(14), dp(14))
            addView(cancel, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(4) })
            addView(start, LinearLayout.LayoutParams(0, dp(40), 1f).apply { leftMargin = dp(4) })
        }
        card.addView(foot, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                renderConfigSelections()
            }
        })
        renderConfigSelections()
        return card
    }

    private fun renderConfigSelections() {
        val ctx = appContext ?: return
        val d = ctx.resources.displayMetrics.density
        val current = intervalInput?.text?.toString()?.trim()?.toIntOrNull()
        chipViews.forEach { (value, view) ->
            val on = value == current
            view.background = if (on) {
                tsRounded(AppPalette.PRIMARY_CONTAINER, 8f, d, 1f, TS_CHIP_ON_BORDER)
            } else {
                tsRounded(TS_CHIP_BG, 8f, d)
            }
            view.setTextColor(if (on) AppPalette.ON_PRIMARY_CONTAINER else TS_CHIP_TEXT)
        }
        modeButtons.forEach { (isLoop, view) ->
            val on = isLoop == loopMode
            view.background = if (on) tsRounded(AppPalette.SURFACE, 8f, d) else null
            view.setTextColor(if (on) AppPalette.ON_PRIMARY_CONTAINER else AppPalette.ON_SURFACE_VARIANT)
            view.alpha = if (on) 1f else 0.85f
        }
        modeHelpView?.text = if (loopMode) {
            "点完最后一个点后回到第 1 个点，一直循环直到手动停止。"
        } else {
            "点完最后一个点后自动结束，不循环。"
        }
    }

    private fun adjustInterval(delta: Int) {
        val current = intervalInput?.text?.toString()?.trim()?.toIntOrNull() ?: intervalMs
        val next = (current + delta).coerceIn(MIN_INTERVAL_MS, MAX_INTERVAL_MS)
        val edit = intervalInput ?: return
        edit.setText(next.toString())
        edit.setSelection(edit.text?.length ?: 0)
        renderConfigSelections()
    }

    private fun removeConfigWindow() {
        val view = configView
        val backdrop = configBackdrop
        configView = null
        configBackdrop = null
        if (view != null) {
            try {
                val token = view.windowToken
                if (token != null) {
                    val imm = appContext?.getSystemService(InputMethodManager::class.java)
                    imm?.hideSoftInputFromWindow(token, 0)
                }
            } catch (_: Exception) {
            }
            try {
                windowManager?.removeViewImmediate(view)
            } catch (_: Exception) {
            }
        }
        if (backdrop != null) {
            try {
                windowManager?.removeViewImmediate(backdrop)
            } catch (_: Exception) {
            }
        }
    }

    private fun clearConfigRefs() {
        intervalInput = null
        chipViews = emptyList()
        modeButtons = emptyList()
        modeHelpView = null
    }

    /** 取消创建：回到悬浮面板的快捷工具页，坐标与设置都不保留。 */
    private fun cancelConfig() {
        if (state != TempScriptState.CONFIG) return
        removeConfigWindow()
        clearConfigRefs()
        state = TempScriptState.IDLE
        val ctx = appContext
        restoreAfterSessionExit(ctx, openTools = true)
    }

    /** 设置确认后进入屏幕定点。 */
    private fun beginPicking(context: Context) {
        val app = appContext ?: context.applicationContext
        val wm = windowManager ?: app.getSystemService(WindowManager::class.java) ?: return
        removeConfigWindow()
        clearConfigRefs()
        points.clear()
        resumeManualAfterStop = false
        activeIndex = -1
        round = 1
        confirmType = null
        draggingIndex = -1
        draggingActive = false
        activeToastMessage = null
        toastUntil = 0L
        state = TempScriptState.PICK
        if (!attachSessionWindows(app, wm)) {
            state = TempScriptState.IDLE
            removeSessionWindows()
            restoreAfterSessionExit(app, openTools = false)
            Toast.makeText(app, "无法显示临时脚本悬浮层", Toast.LENGTH_LONG).show()
            return
        }
        updateBar()
        markerLayer?.invalidate()
    }

    // ==================== 悬浮窗口（标记层 + 定点触摸层 + 底栏） ====================

    private fun markerWindowParams(
        windowType: Int,
        isA11yOverlay: Boolean,
        context: Context
    ): WindowManager.LayoutParams {
        // 标记绘制层永久不可触摸、不可聚焦，避免执行/完成期吃掉点击或抢占窗口焦点
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            applyFullscreenCutout(this)
            if (!isA11yOverlay && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val maxOpacity = context.getSystemService(InputManager::class.java)
                    ?.maximumObscuringOpacityForTouch ?: 0.8f
                alpha = untrustedPassThroughAlpha(maxOpacity)
            }
        }
    }

    private fun pickTouchWindowParams(windowType: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            applyFullscreenCutout(this)
        }

    private var pickTouchAttached = false

    private fun attachSessionWindows(fallbackContext: Context, fallbackWm: WindowManager): Boolean {
        val a11y = ScriptAccessibilityService.instance
        val a11yWm = a11y?.getSystemService(WindowManager::class.java)
        if (a11y != null && a11yWm != null) {
            if (attachSessionWindowsWith(
                    a11y,
                    a11yWm,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    isA11yOverlay = true
                )
            ) {
                return true
            }
            Log.w(TAG, "无障碍可信悬浮层挂载失败，回退为应用悬浮窗")
        }
        return attachSessionWindowsWith(
            fallbackContext,
            fallbackWm,
            overlayWindowType(),
            isA11yOverlay = false
        )
    }

    private fun attachSessionWindowsWith(
        context: Context,
        wm: WindowManager,
        windowType: Int,
        isA11yOverlay: Boolean
    ): Boolean {
        sessionContext = context
        sessionWindowManager = wm
        sessionWindowType = windowType
        usingAccessibilityOverlay = isA11yOverlay
        topInsetPx = statusTopInset(context, wm)
        recordedDisplay = currentDisplaySnapshot(wm)

        val layer = MarkerLayer(context)
        val lpMarker = markerWindowParams(windowType, isA11yOverlay, context)
        val touch = PickTouchLayer(context)
        val lpTouch = pickTouchWindowParams(windowType)
        val bar = TempScriptBar(context)
        val savedBar = loadSavedBarPosition(appContext ?: context)
        val lpBar = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            // 控制面板改为自适应宽度的紧凑悬浮条：默认底部水平居中，可按住任意位置拖动并记住位置
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = savedBar?.first ?: 0
            // 首次打开避开导航栏与系统手势区；用户拖动时允许贴到屏幕最底边（y = 0）
            y = savedBar?.second ?: barBottomInset(context, wm)
            applyFullscreenCutout(this)
        }
        return try {
            wm.addView(layer, lpMarker)
            markerLayer = layer
            markerParams = lpMarker
            wm.addView(touch, lpTouch)
            pickTouchLayer = touch
            pickTouchParams = lpTouch
            pickTouchAttached = true
            wm.addView(bar, lpBar)
            barView = bar
            barParams = lpBar
            if (state == TempScriptState.PICK) touch.requestFocus()
            true
        } catch (e: Exception) {
            Log.w(TAG, "临时脚本会话悬浮层显示失败(type=$windowType): ${e.message}")
            removeSessionWindows()
            false
        }
    }

    private fun removeSessionWindows() {
        val wm = activeSessionWm()
        val bar = barView
        val touch = pickTouchLayer
        val layer = markerLayer
        val wasTouchAttached = pickTouchAttached
        barView = null
        barParams = null
        pickTouchLayer = null
        pickTouchParams = null
        pickTouchAttached = false
        markerLayer = null
        markerParams = null
        if (wm != null) {
            if (bar != null) {
                try {
                    wm.removeViewImmediate(bar)
                } catch (_: Exception) {
                }
            }
            if (touch != null && (wasTouchAttached || touch.isAttachedToWindow || touch.parent != null)) {
                try {
                    wm.removeViewImmediate(touch)
                } catch (_: Exception) {
                }
            }
            if (layer != null) {
                try {
                    wm.removeViewImmediate(layer)
                } catch (_: Exception) {
                }
            }
        }
        sessionContext = null
        sessionWindowManager = null
        sessionWindowType = 0
        usingAccessibilityOverlay = false
    }

    /** 仅在定点态（且无确认框）挂载全屏触摸层；手动/执行/完成/弹窗时同步移除，让点击与焦点回到目标应用。 */
    private fun setPickTouchEnabled(enabled: Boolean): Boolean {
        val wm = activeSessionWm() ?: return !enabled
        val touch = pickTouchLayer ?: return !enabled
        val lp = pickTouchParams ?: return !enabled
        if (enabled) {
            if (!pickTouchAttached && !touch.isAttachedToWindow && touch.parent == null) {
                try {
                    wm.addView(touch, lp)
                    pickTouchAttached = true
                } catch (e: Exception) {
                    Log.w(TAG, "临时脚本定点触摸层挂载失败: ${e.message}")
                    return false
                }
            }
            touch.requestFocus()
            return true
        } else {
            touch.cancelTouch()
            touch.clearFocus()
            if (pickTouchAttached || touch.isAttachedToWindow || touch.parent != null) {
                pickTouchAttached = false
                try {
                    wm.removeViewImmediate(touch)
                } catch (e: Exception) {
                    Log.w(TAG, "临时脚本定点触摸层移除失败: ${e.message}")
                }
            }
            return true
        }
    }

    // ==================== 定点操作 ====================

    private fun updateBar() {
        barView?.render()
    }

    private fun overlayToast(message: String) {
        activeToastMessage = message
        toastUntil = SystemClock.uptimeMillis() + TOAST_MS
        pendingToastHide?.let { mainHandler.removeCallbacks(it) }
        val hide = Runnable {
            pendingToastHide = null
            if (SystemClock.uptimeMillis() >= toastUntil) {
                activeToastMessage = null
                markerLayer?.invalidate()
            }
        }
        pendingToastHide = hide
        mainHandler.postDelayed(hide, TOAST_MS + 30)
        markerLayer?.invalidate()
    }

    private fun addPointAt(rawX: Float, rawY: Float) {
        if (points.size >= MAX_POINTS) {
            overlayToast("最多添加 $MAX_POINTS 个坐标")
            return
        }
        val (x, y) = clampToScreen(rawX, rawY)
        points.add(TempPoint(x, y))
        updateBar()
        markerLayer?.invalidate()
    }

    private fun clampToScreen(rawX: Float, rawY: Float): Pair<Float, Float> {
        val view = markerLayer ?: return rawX to rawY
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val minX = loc[0].toFloat() + 1f
        val maxX = if (view.width > 0) loc[0] + view.width - 1f else rawX
        val minY = loc[1].toFloat() + 1f
        val maxY = if (view.height > 0) loc[1] + view.height - 1f else rawY
        return rawX.coerceIn(minX, maxOf(minX, maxX)) to rawY.coerceIn(minY, maxOf(minY, maxY))
    }

    private fun handleUndo() {
        if (state != TempScriptState.PICK || confirmType != null || points.isEmpty()) return
        points.removeAt(points.lastIndex)
        activeIndex = -1
        draggingIndex = -1
        draggingActive = false
        updateBar()
        markerLayer?.invalidate()
    }

    private fun handleClear() {
        if (state != TempScriptState.PICK || confirmType != null || points.isEmpty()) return
        showConfirm(ConfirmType.CLEAR)
    }

    private fun handleExitClick() {
        if (confirmType != null) return
        if (state == TempScriptState.PICK || state == TempScriptState.MANUAL || state == TempScriptState.DONE) {
            if (points.isEmpty()) exitSession() else showConfirm(ConfirmType.EXIT)
        }
    }

    private fun handleMarkerBack() {
        if (state == TempScriptState.PICK && confirmType == null) handleExitClick()
    }

    private fun handleEnterManual() {
        if (state != TempScriptState.PICK || confirmType != null) return
        draggingIndex = -1
        draggingActive = false
        state = TempScriptState.MANUAL
        // 移除全屏定点触摸层，让触摸、焦点、返回键和输入法直接回到下层应用，坐标保持不变
        setPickTouchEnabled(false)
        updateBar()
        markerLayer?.invalidate()
        val msg = if (points.isNotEmpty()) {
            "手动模式：已保留 ${points.size} 个坐标，可正常操作"
        } else {
            "手动模式：可正常操作屏幕"
        }
        overlayToast(msg)
    }

    private fun handleEnterPick() {
        if (state != TempScriptState.MANUAL || confirmType != null) return
        draggingIndex = -1
        draggingActive = false
        state = TempScriptState.PICK
        if (!setPickTouchEnabled(true)) {
            state = TempScriptState.MANUAL
            updateBar()
            markerLayer?.invalidate()
            overlayToast("无法切回定点模式")
            return
        }
        updateBar()
        markerLayer?.invalidate()
        if (points.isNotEmpty()) {
            overlayToast("定点模式：点击添加坐标，拖动圆环可微调")
        }
    }

    // ==================== 按序循环执行 ====================

    private fun cancelRunScheduling() {
        pendingNextTick?.let { mainHandler.removeCallbacks(it) }
        pendingNextTick = null
        mainHandler.removeCallbacks(pulseTick)
    }

    private fun startRun() {
        if (!canStartRunFrom(state, points.size) || confirmType != null) return
        if (!GestureClient.available()) {
            overlayToast("请先开启无障碍服务")
            return
        }
        cancelRunScheduling()
        runToken++
        val token = runToken
        removeDialogWindow()
        confirmType = null
        resumeManualAfterStop = (state == TempScriptState.MANUAL)
        state = TempScriptState.RUNNING
        activeIndex = 0
        round = 1
        draggingIndex = -1
        draggingActive = false
        activeToastMessage = null
        toastUntil = 0L
        // 同步移除全屏定点触摸层，确保注入点击与窗口焦点直接落到目标应用
        setPickTouchEnabled(false)
        updateBar()
        markerLayer?.invalidate()
        mainHandler.removeCallbacks(pulseTick)
        mainHandler.postDelayed(pulseTick, PULSE_FRAME_MS)

        // 等窗口移除生效后再派发首点：第一轮首次点击延迟 1000ms，后续在点击真正完成后按间隔推进
        val firstTick = Runnable {
            pendingNextTick = null
            if (token != runToken || state != TempScriptState.RUNNING) return@Runnable
            fireClickAt(activeIndex, token)
        }
        pendingNextTick = firstTick
        mainHandler.postDelayed(firstTick, FIRST_CLICK_DELAY_MS)
    }

    private fun afterFire(token: Int) {
        val n = points.size
        if (n == 0 || token != runToken || state != TempScriptState.RUNNING) return
        val step = computeNextStep(activeIndex, n, round, loopMode)
        if (step.finish) {
            finishRun()
            return
        }
        scheduleNextTick(token)
    }

    private fun scheduleNextTick(token: Int) {
        val runnable = Runnable {
            pendingNextTick = null
            if (token != runToken || state != TempScriptState.RUNNING) return@Runnable
            val n = points.size
            if (n == 0) return@Runnable
            val step = computeNextStep(activeIndex, n, round, loopMode)
            if (step.finish) {
                finishRun()
                return@Runnable
            }
            round = step.nextRound
            activeIndex = step.nextIndex
            updateBar()
            markerLayer?.invalidate()
            fireClickAt(activeIndex, token)
        }
        pendingNextTick = runnable
        mainHandler.postDelayed(runnable, intervalMs.toLong())
    }

    private fun fireClickAt(index: Int, token: Int) {
        val p = points.getOrNull(index) ?: return
        val x = p.x
        val y = p.y
        // 手势派发会阻塞等待完成，放到后台单线程按序执行，避免卡住主线程与停止按钮
        clickExecutor.execute {
            // 停止/重新开始后，队列里尚未执行的旧点击直接丢弃
            if (state != TempScriptState.RUNNING || token != runToken) return@execute
            val ok = try {
                GestureClient.click(x, y, CLICK_DURATION_MS)
            } catch (e: Exception) {
                Log.w(TAG, "临时脚本点击异常: ${e.message}")
                false
            }
            mainHandler.post {
                if (state != TempScriptState.RUNNING || token != runToken) return@post
                if (!ok) {
                    Log.w(TAG, "临时脚本点击失败，已停止")
                    stopRunInternal("点击失败，已停止")
                } else {
                    // 等本次点击真正结束后再推进状态/结束会话，避免单点「执行一次」提前 finishRun 丢点击
                    afterFire(token)
                }
            }
        }
    }

    private fun finishRun() {
        cancelRunScheduling()
        runToken++
        state = TempScriptState.DONE
        activeIndex = -1
        confirmType = null
        setPickTouchEnabled(false)
        updateBar()
        markerLayer?.invalidate()
    }

    private fun handleStop() {
        if (state != TempScriptState.RUNNING) return
        val msg = if (resumeManualAfterStop) "已停止，已回到手动模式（坐标已保留）" else "已停止，坐标已保留"
        stopRunInternal(msg)
    }

    private fun stopRunInternal(message: String) {
        GestureClient.cancelPendingWait()
        cancelRunScheduling()
        runToken++
        val targetState = stateAfterStop(resumeManualAfterStop)
        state = targetState
        activeIndex = -1
        round = 1
        confirmType = null
        removeDialogWindow()
        setPickTouchEnabled(shouldEnablePickTouch(targetState, hasConfirm = false))
        updateBar()
        if (markerLayer != null) {
            overlayToast(message)
            markerLayer?.invalidate()
        }
    }

    // ==================== 确认对话框 ====================

    private fun showConfirm(type: ConfirmType) {
        if (state == TempScriptState.RUNNING) return
        val wm = activeSessionWm() ?: return
        val ctx = activeSessionContext() ?: return
        removeDialogWindow()
        confirmType = type
        setPickTouchEnabled(false)
        val view = buildDialogView(ctx, type)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            activeSessionWindowType(),
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            applyFullscreenCutout(this)
        }
        try {
            wm.addView(view, lp)
            dialogView = view
            view.requestFocus()
        } catch (e: Exception) {
            Log.w(TAG, "临时脚本确认框显示失败: ${e.message}")
            confirmType = null
            dialogView = null
            if (shouldEnablePickTouch(state, hasConfirm = false)) setPickTouchEnabled(true)
        }
    }

    private fun buildDialogView(context: Context, type: ConfirmType): View {
        val d = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val root = object : FrameLayout(context) {
            private val backCallback: OnBackInvokedCallback? =
                if (Build.VERSION.SDK_INT >= 33) OnBackInvokedCallback { dismissConfirm() } else null

            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                if (Build.VERSION.SDK_INT >= 33) {
                    runCatching {
                        backCallback?.let {
                            findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(
                                OnBackInvokedDispatcher.PRIORITY_DEFAULT, it
                            )
                        }
                    }
                }
            }

            override fun onDetachedFromWindow() {
                if (Build.VERSION.SDK_INT >= 33) {
                    runCatching {
                        backCallback?.let { findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(it) }
                    }
                }
                super.onDetachedFromWindow()
            }

            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismissConfirm()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(0x80101A2A.toInt())
            isClickable = true
            isFocusableInTouchMode = true
            setOnClickListener { }
        }

        val screen = realScreenSizePx(activeSessionWm()) ?: Point().also {
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getSize(it)
        }
        val cardWidth = minOf((284 * d).toInt(), (screen.x - dp(48)).coerceAtLeast(1))

        fun label(text: CharSequence, sp: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
            this.text = text
            textSize = sp
            setTextColor(color)
            includeFontPadding = false
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(15), dp(16), dp(15), dp(13))
            background = tsRounded(AppPalette.SURFACE, 18f, d)
            elevation = 18f * d
            clipToOutline = true
            isClickable = true
        }

        val iconBox = FrameLayout(context).apply {
            background = tsRounded(AppPalette.ERROR_CONTAINER, 12f, d)
        }
        val icon = ImageView(context).apply {
            setImageResource(if (type == ConfirmType.CLEAR) R.drawable.ic_temp_trash else R.drawable.ic_temp_alert)
            setColorFilter(AppPalette.ERROR)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(9), dp(9), dp(9), dp(9))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        iconBox.addView(icon, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        card.addView(iconBox, LinearLayout.LayoutParams(dp(38), dp(38)))

        val count = points.size
        val titleText = if (type == ConfirmType.CLEAR) "清空全部坐标？" else "退出临时脚本？"
        val msgText = if (type == ConfirmType.CLEAR) {
            "已取的 $count 个坐标将被清空，之后可重新定点。"
        } else {
            "已取的 $count 个坐标不会保存。"
        }
        card.addView(label(titleText, 14f, AppPalette.ON_SURFACE, true).apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        card.addView(label(msgText, 10.5f, AppPalette.ON_SURFACE_VARIANT).apply {
            gravity = Gravity.CENTER
            setLineSpacing(0f, 1.15f)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(6)
            bottomMargin = dp(12)
        })

        val cancelLabel = when {
            type == ConfirmType.CLEAR -> "取消"
            state == TempScriptState.PICK -> "继续定点"
            else -> "取消"
        }
        val confirmLabel = if (type == ConfirmType.CLEAR) "清空" else "退出"
        val cancelBtn = label(cancelLabel, 11.5f, AppPalette.ON_PRIMARY_CONTAINER, true).apply {
            gravity = Gravity.CENTER
            background = tsRounded(AppPalette.PRIMARY_CONTAINER, 10f, d)
            isClickable = true
            contentDescription = cancelLabel
            setOnClickListener { dismissConfirm() }
        }
        val confirmBtn = label(confirmLabel, 11.5f, AppPalette.ON_ERROR, true).apply {
            gravity = Gravity.CENTER
            background = tsRounded(AppPalette.ERROR, 10f, d)
            isClickable = true
            contentDescription = confirmLabel
            setOnClickListener { confirmDialog() }
        }
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(cancelBtn, LinearLayout.LayoutParams(0, dp(36), 1f).apply { rightMargin = dp(4) })
            addView(confirmBtn, LinearLayout.LayoutParams(0, dp(36), 1f).apply { leftMargin = dp(4) })
        }
        card.addView(actions, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(card, FrameLayout.LayoutParams(
            cardWidth, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ))
        return root
    }

    private fun removeDialogWindow() {
        val view = dialogView ?: return
        dialogView = null
        try {
            activeSessionWm()?.removeViewImmediate(view)
        } catch (_: Exception) {
        }
    }

    private fun dismissConfirm() {
        confirmType = null
        removeDialogWindow()
        if (shouldEnablePickTouch(state, hasConfirm = false)) {
            // 确认框关闭后恢复定点触摸层并把按键焦点还给它，便于继续按系统返回键退出
            setPickTouchEnabled(true)
        }
    }

    private fun confirmDialog() {
        val type = confirmType ?: return
        confirmType = null
        removeDialogWindow()
        if (type == ConfirmType.CLEAR) {
            points.clear()
            activeIndex = -1
            draggingIndex = -1
            draggingActive = false
            updateBar()
            if (shouldEnablePickTouch(state, hasConfirm = false)) setPickTouchEnabled(true)
            markerLayer?.invalidate()
            overlayToast("已清空坐标")
        } else {
            exitSession()
        }
    }

    // ==================== 退出与清理 ====================

    private fun exitSession() {
        val ctx = appContext ?: sessionContext
        cancelRunScheduling()
        runToken++
        pendingToastHide?.let { mainHandler.removeCallbacks(it) }
        pendingToastHide = null
        activeToastMessage = null
        toastUntil = 0L
        removeDialogWindow()
        removeConfigWindow()
        clearConfigRefs()
        removeSessionWindows()
        recordedDisplay = null
        points.clear()
        resumeManualAfterStop = false
        activeIndex = -1
        round = 1
        confirmType = null
        draggingIndex = -1
        draggingActive = false
        state = TempScriptState.IDLE
        restoreAfterSessionExit(ctx, openTools = false)
    }

    private fun restoreAfterSessionExit(ctx: Context?, openTools: Boolean) {
        val restoreFloaty = restoreFloatyOnExit
        val restoreConsole = restoreConsoleOnExit
        restoreFloatyOnExit = false
        restoreConsoleOnExit = false
        appContext = null
        windowManager = null
        if (ctx == null) return
        if (restoreConsole) {
            try {
                if (!ConsoleOverlay.restoreAfterScreenshot()) ConsoleOverlay.show(ctx)
            } catch (_: Exception) {
            }
        }
        if (openTools) {
            val opened = try {
                FloatyManager.showToolsPanel(ctx)
            } catch (_: Exception) {
                false
            }
            if (!opened && restoreFloaty) FloatyManager.restoreAfterPicker(ctx)
        } else if (restoreFloaty) {
            FloatyManager.restoreAfterPicker(ctx)
        }
    }

    // ==================== 系统栏避让 ====================

    private fun statusTopInset(context: Context, wm: WindowManager): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val types = WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
            return wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(types).top
        }
        val res = context.resources
        val id = res.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else 0
    }

    private fun navBottomInset(context: Context, wm: WindowManager): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val types = WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout() or
                WindowInsets.Type.systemGestures()
            return wm.maximumWindowMetrics.windowInsets.getInsetsIgnoringVisibility(types).bottom
        }
        val res = context.resources
        val id = res.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else 0
    }

    /** 真实屏幕尺寸：避免部分 ROM 上 displayMetrics 虚报导致悬浮条居中/拖动边界不准。 */
    private fun realScreenSizePx(wm: WindowManager? = activeSessionWm()): Point? {
        val manager = wm ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = manager.maximumWindowMetrics.bounds
            return Point(bounds.width(), bounds.height())
        }
        val point = Point()
        @Suppress("DEPRECATION")
        manager.defaultDisplay.getRealSize(point)
        return point
    }

    private fun currentDisplaySnapshot(wm: WindowManager? = activeSessionWm()): DisplaySnapshot? {
        val manager = wm ?: return null
        val size = realScreenSizePx(manager) ?: return null
        val rotation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { activeSessionContext()?.display?.rotation }.getOrNull() ?: run {
                @Suppress("DEPRECATION")
                manager.defaultDisplay.rotation
            }
        } else {
            @Suppress("DEPRECATION")
            manager.defaultDisplay.rotation
        }
        return DisplaySnapshot(size.x, size.y, rotation)
    }

    /** 临时脚本底栏首次打开时的默认底边预留：避让导航栏与系统手势区，不限制用户手动拖到屏幕最底边。 */
    private fun barBottomInset(context: Context, wm: WindowManager): Int {
        val d = context.resources.displayMetrics.density
        return navBottomInset(context, wm) + (BAR_BOTTOM_MARGIN_DP * d).toInt()
    }

    /** 读取上次拖动后的底栏位置；没有历史位置时保持默认底部居中。 */
    private fun loadSavedBarPosition(context: Context): Pair<Int, Int>? {
        val p = context.getSharedPreferences(BAR_PREFS, Context.MODE_PRIVATE)
        if (!p.contains(KEY_BAR_X) || !p.contains(KEY_BAR_Y)) return null
        return p.getInt(KEY_BAR_X, 0) to p.getInt(KEY_BAR_Y, 0)
    }

    /** 底栏拖动结束后写入独立偏好，不与其他悬浮窗位置混用。 */
    private fun saveBarPosition() {
        val ctx = appContext ?: return
        val lp = barParams ?: return
        ctx.getSharedPreferences(BAR_PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_BAR_X, lp.x)
            .putInt(KEY_BAR_Y, lp.y)
            .apply()
    }

    private fun barStateToken(): Int = runToken * 10 + state.ordinal

    /** 内容切换导致悬浮条尺寸变化后，把位置钳回真实屏幕内（允许贴底 y = 0），避免拖到边缘后换状态被挤出屏幕。 */
    private fun clampBarPosition() {
        if (barView?.isDragging() == true) return
        val wm = activeSessionWm() ?: return
        val view = barView ?: return
        val lp = barParams ?: return
        val vw = view.width
        val vh = view.height
        if (vw <= 0 || vh <= 0) return
        val screen = realScreenSizePx(wm) ?: return
        // Gravity.BOTTOM | CENTER_HORIZONTAL：x 以屏幕中线为零点，y 以屏幕底边为零点且向上为正
        val (nx, ny) = clampTempBarPosition(lp.x, lp.y, vw, vh, screen.x, screen.y)
        if (nx != lp.x || ny != lp.y) {
            lp.x = nx
            lp.y = ny
            try {
                wm.updateViewLayout(view, lp)
            } catch (_: Exception) {
            }
            saveBarPosition()
        }
    }

    // ==================== 全屏标记层（纯绘制，永久不可触摸） ====================

    private class MarkerLayer(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val scaledDensity = resources.displayMetrics.scaledDensity

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val textFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
        private val textStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val hintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
        }
        // 顶部定点提示的白色描边，去掉黑色底后保证文字在任意页面上都清晰可见
        private val hintStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val rect = RectF()
        private val location = IntArray(2)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val st = TempScriptOverlay.state
            if (st == TempScriptState.IDLE || st == TempScriptState.CONFIG) return
            getLocationOnScreen(location)
            val ox = location[0].toFloat()
            val oy = location[1].toFloat()
            val now = SystemClock.uptimeMillis()
            val list = TempScriptOverlay.points
            for (i in list.indices) {
                val p = list[i]
                drawMarker(canvas, p.x - ox, p.y - oy, i, st, now)
            }
            drawTopPill(canvas, st, now)
        }

        private fun drawMarker(canvas: Canvas, cx: Float, cy: Float, index: Int, st: TempScriptState, now: Long) {
            val active = TempScriptOverlay.activeIndex
            val isActive = st == TempScriptState.RUNNING && index == active
            val isPassed = st == TempScriptState.RUNNING && index < active
            val isDim = st == TempScriptState.RUNNING && index > active
            val isManual = st == TempScriptState.MANUAL
            val isDragging = st == TempScriptState.PICK && index == TempScriptOverlay.draggingIndex &&
                TempScriptOverlay.draggingActive

            val radiusDp: Float
            val strokeDp: Float
            val ringColor: Int
            val ringAlpha: Float
            val dashed: Boolean
            val numberColor: Int
            val numberAlpha: Float
            val numberSizeSp: Float
            val numberDx: Float
            val numberBaseline: Float

            when {
                isActive -> {
                    radiusDp = 14f
                    strokeDp = 2.5f
                    ringColor = 0xFF1F4F88.toInt()
                    ringAlpha = 1f
                    dashed = false
                    numberColor = 0xFF1D4C86.toInt()
                    numberAlpha = 1f
                    numberSizeSp = 13f
                    numberDx = 12f
                    numberBaseline = 12f
                }
                isPassed -> {
                    radiusDp = 11f
                    strokeDp = 2f
                    ringColor = 0xFF616E80.toInt()
                    ringAlpha = 0.58f
                    dashed = false
                    numberColor = 0xFF566A82.toInt()
                    numberAlpha = 0.5f
                    numberSizeSp = 11.5f
                    numberDx = 9f
                    numberBaseline = 9f
                }
                isDim -> {
                    radiusDp = 11f
                    strokeDp = 2f
                    ringColor = AppPalette.PRIMARY
                    ringAlpha = 0.46f
                    dashed = true
                    numberColor = 0xFF4C6E98.toInt()
                    numberAlpha = 0.55f
                    numberSizeSp = 11.5f
                    numberDx = 9f
                    numberBaseline = 9f
                }
                isManual -> {
                    radiusDp = 11f
                    strokeDp = 1.8f
                    ringColor = AppPalette.PRIMARY
                    ringAlpha = 0.55f
                    dashed = true
                    numberColor = 0xFF4C6E98.toInt()
                    numberAlpha = 0.65f
                    numberSizeSp = 11.5f
                    numberDx = 9f
                    numberBaseline = 9f
                }
                else -> {
                    radiusDp = if (isDragging) 13f else 11f
                    strokeDp = 2f
                    ringColor = if (isDragging) 0xFF1F4F88.toInt() else AppPalette.PRIMARY
                    ringAlpha = 1f
                    dashed = false
                    numberColor = if (isDragging) 0xFF1F4F88.toInt() else 0xFF22538F.toInt()
                    numberAlpha = 1f
                    numberSizeSp = if (isDragging) 13f else 11.5f
                    numberDx = if (isDragging) 12f else 9f
                    numberBaseline = if (isDragging) 12f else 9f
                }
            }

            // 当前点透明脉冲圆环（不填色）
            if (isActive) {
                val phase = ((now % 1100L) / 1100f)
                val pulseRadius = (14f + 13f * phase) * density
                strokePaint.pathEffect = null
                strokePaint.strokeWidth = 2f * density
                strokePaint.color = tsAlphaColor(AppPalette.PRIMARY, 0.62f * (1f - phase))
                canvas.drawCircle(cx, cy, pulseRadius, strokePaint)
            }

            val r = radiusDp * density
            // 白色外描边：保证在任意应用背景上都能看清圆环
            strokePaint.pathEffect = null
            strokePaint.color = tsAlphaColor(Color.WHITE, if (isPassed || isDim || isManual) 0.62f else 0.95f)
            strokePaint.strokeWidth = strokeDp * density + 2.6f * density
            canvas.drawCircle(cx, cy, r, strokePaint)

            // 彩色空心圆环：圆内保持透明，能看到 APP 内容
            strokePaint.color = tsAlphaColor(ringColor, ringAlpha)
            strokePaint.strokeWidth = strokeDp * density
            strokePaint.pathEffect = if (dashed) DashPathEffect(floatArrayOf(3f * density, 2f * density), 0f) else null
            canvas.drawCircle(cx, cy, r, strokePaint)
            strokePaint.pathEffect = null

            // 精确定位点：小中心点（未点击/已淡出/手动模式不画，减少对下层操作区域的遮挡）
            if (!isPassed && !isDim && !isManual) {
                fillPaint.color = tsAlphaColor(Color.WHITE, 0.95f)
                canvas.drawCircle(cx, cy, 2.4f * density, fillPaint)
                fillPaint.color = tsAlphaColor(ringColor, ringAlpha)
                canvas.drawCircle(cx, cy, 1.45f * density, fillPaint)
            }

            // 编号：透明底 + 白色描边文字，偏移在圆环右上方
            val sizePx = numberSizeSp * scaledDensity
            textFill.textSize = sizePx
            textStroke.textSize = sizePx
            textStroke.strokeWidth = 3.2f * density
            val label = (index + 1).toString()
            val lx = cx + numberDx * density
            val baseline = cy - numberBaseline * density
            textStroke.color = tsAlphaColor(Color.WHITE, if (isPassed || isDim || isManual) 0.72f else 1f)
            textFill.color = tsAlphaColor(numberColor, numberAlpha)
            canvas.drawText(label, lx, baseline, textStroke)
            canvas.drawText(label, lx, baseline, textFill)
        }

        private fun drawTopPill(canvas: Canvas, st: TempScriptState, now: Long) {
            val toast = TempScriptOverlay.activeToastMessage?.takeIf { now < TempScriptOverlay.toastUntil }
            val hint = if (st == TempScriptState.PICK && TempScriptOverlay.points.isEmpty() &&
                TempScriptOverlay.confirmType == null
            ) {
                "点击屏幕任意位置添加第 1 个坐标"
            } else {
                null
            }
            val message = toast ?: hint ?: return
            hintText.textSize = 10f * scaledDensity
            val fm = hintText.fontMetrics
            val textWidth = hintText.measureText(message)
            // 按标记层实际宽度居中，修复此前按文字宽度计算导致整体贴左的问题
            val viewWidth = width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val centerX = viewWidth / 2f
            val left = centerX - textWidth / 2f
            val top = TempScriptOverlay.topInsetPx + 10f * density
            if (toast != null) {
                // 临时提示保留深色胶囊，但同样居中显示
                val padH = 11f * density
                val padV = 6f * density
                val height = (fm.bottom - fm.top) + padV * 2f
                val pillWidth = textWidth + padH * 2f
                val pillLeft = centerX - pillWidth / 2f
                rect.set(pillLeft, top, pillLeft + pillWidth, top + height)
                fillPaint.color = 0xEE223047.toInt()
                canvas.drawRoundRect(rect, height / 2f, height / 2f, fillPaint)
                hintText.color = Color.WHITE
                val baseline = top + padV - fm.top
                canvas.drawText(message, left, baseline, hintText)
            } else {
                // 空态定点提示：居中显示纯文字，不要黑色底色
                val baseline = top - fm.top
                hintStroke.textSize = 10f * scaledDensity
                hintStroke.strokeWidth = 2.6f * density
                hintStroke.color = tsAlphaColor(Color.WHITE, 0.95f)
                hintText.color = AppPalette.ON_SURFACE
                canvas.drawText(message, left, baseline, hintStroke)
                canvas.drawText(message, left, baseline, hintText)
            }
        }
    }

    // ==================== 定点触摸层（仅定点态挂载，执行/完成/弹窗时同步移除） ====================

    private class PickTouchLayer(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

        private var forwardingToBar = false
        private var draggingPointer = false
        private var candidateNew = false
        private var moved = false
        private var downX = 0f
        private var downY = 0f
        private var dragOriginX = 0f
        private var dragOriginY = 0f

        private val backCallback: OnBackInvokedCallback? =
            if (Build.VERSION.SDK_INT >= 33) OnBackInvokedCallback { handleMarkerBack() } else null

        init {
            isFocusable = true
            isFocusableInTouchMode = true
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (Build.VERSION.SDK_INT >= 33) {
                runCatching {
                    backCallback?.let {
                        findOnBackInvokedDispatcher()?.registerOnBackInvokedCallback(
                            OnBackInvokedDispatcher.PRIORITY_DEFAULT, it
                        )
                    }
                }
            }
        }

        override fun onDetachedFromWindow() {
            if (Build.VERSION.SDK_INT >= 33) {
                runCatching {
                    backCallback?.let { findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(it) }
                }
            }
            super.onDetachedFromWindow()
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            val st = TempScriptOverlay.state
            if (st == TempScriptState.PICK && event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                    TempScriptOverlay.handleMarkerBack()
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        fun cancelTouch() {
            val wasForwarding = forwardingToBar
            forwardingToBar = false
            if (wasForwarding) TempScriptOverlay.barView?.cancelActiveTouch()
            draggingPointer = false
            candidateNew = false
            moved = false
            TempScriptOverlay.draggingIndex = -1
            TempScriptOverlay.draggingActive = false
            TempScriptOverlay.markerLayer?.invalidate()
        }

        private fun findPointNear(x: Float, y: Float): Int {
            val list = TempScriptOverlay.points
            val threshold = 22f * density
            val limit = threshold * threshold
            var best = -1
            var bestDist = limit
            for (i in list.indices) {
                val dx = list[i].x - x
                val dy = list[i].y - y
                val dist = dx * dx + dy * dy
                if (dist <= bestDist) {
                    bestDist = dist
                    best = i
                }
            }
            return best
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            // 从执行态停止并重新挂载触摸层后，触摸层 Z 序高于底栏，命中底栏的完整事件序列需转发给底栏
            if (forwardingToBar) {
                val bar = TempScriptOverlay.barView
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    // 先复位标记，避免底栏回调（如点击「▶ 执行」）同步移除本层时留下脏状态
                    forwardingToBar = false
                }
                return bar?.handleForwardedTouch(event) ?: true
            }
            val st = TempScriptOverlay.state
            if (st != TempScriptState.PICK) return false
            if (TempScriptOverlay.confirmType != null) return false
            val rx = rawXOf(event)
            val ry = rawYOf(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val bar = TempScriptOverlay.barView
                    if (bar != null && bar.isPointOnBar(rx, ry)) {
                        forwardingToBar = true
                        return bar.handleForwardedTouch(event)
                    }
                    val hit = findPointNear(rx, ry)
                    if (hit >= 0) {
                        draggingPointer = true
                        candidateNew = false
                        moved = false
                        dragOriginX = rx
                        dragOriginY = ry
                        TempScriptOverlay.draggingIndex = hit
                        TempScriptOverlay.draggingActive = false
                    } else {
                        draggingPointer = false
                        candidateNew = true
                        moved = false
                        downX = rx
                        downY = ry
                        TempScriptOverlay.draggingIndex = -1
                        TempScriptOverlay.draggingActive = false
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (draggingPointer) {
                        val idx = TempScriptOverlay.draggingIndex
                        val p = TempScriptOverlay.points.getOrNull(idx)
                        if (p != null) {
                            val dx = rx - dragOriginX
                            val dy = ry - dragOriginY
                            if (!TempScriptOverlay.draggingActive &&
                                dx * dx + dy * dy > touchSlop * touchSlop
                            ) {
                                TempScriptOverlay.draggingActive = true
                                TempScriptOverlay.markerLayer?.invalidate()
                            }
                            if (TempScriptOverlay.draggingActive) {
                                val (x, y) = TempScriptOverlay.clampToScreen(rx, ry)
                                p.x = x
                                p.y = y
                                TempScriptOverlay.markerLayer?.invalidate()
                            }
                        }
                        return true
                    }
                    if (candidateNew) {
                        val dx = rx - downX
                        val dy = ry - downY
                        if (dx * dx + dy * dy > touchSlop * touchSlop) moved = true
                        return true
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (draggingPointer) {
                        draggingPointer = false
                        TempScriptOverlay.draggingIndex = -1
                        TempScriptOverlay.draggingActive = false
                        TempScriptOverlay.markerLayer?.invalidate()
                        return true
                    }
                    if (candidateNew) {
                        candidateNew = false
                        if (!moved) TempScriptOverlay.addPointAt(rx, ry)
                        return true
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                    cancelTouch()
                    return true
                }
            }
            return true
        }
    }

    // ==================== 底部控制条 ====================

    private class TempScriptBar(context: Context) : LinearLayout(context) {
        private val d = resources.displayMetrics.density
        private fun dp(v: Int) = (v * d).toInt()
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private val touchTracker = TempBarTouchTracker()
        private var downButtonView: View? = null
        private var overlayTouchMarked = false

        private var renderedState: TempScriptState? = null
        private var renderedLoopMode: Boolean? = null
        private var buttonViews: Map<TempBarButton, View> = emptyMap()

        private var interactiveDotView: View? = null
        private var interactiveModeView: ImageView? = null
        private var interactiveUndoView: ImageView? = null
        private var interactiveClearView: ImageView? = null
        private var interactiveExitView: ImageView? = null
        private var interactiveRunView: ImageView? = null
        private var runningRoundView: TextView? = null
        private var runningStatusView: TextView? = null

        private fun isInteractiveState(st: TempScriptState?): Boolean =
            st == TempScriptState.PICK || st == TempScriptState.MANUAL

        private fun setOverlayTouch(active: Boolean) {
            if (overlayTouchMarked == active) return
            overlayTouchMarked = active
            GestureClient.setOverlayTouchActive(active)
        }

        fun isDragging(): Boolean = touchTracker.moved

        fun cancelActiveTouch() {
            setOverlayTouch(false)
            clearPressedStates()
            downButtonView = null
            touchTracker.reset()
        }

        private fun clearPressedStates() {
            downButtonView?.isPressed = false
            buttonViews.values.forEach { it.isPressed = false }
        }

        override fun onDetachedFromWindow() {
            cancelActiveTouch()
            super.onDetachedFromWindow()
        }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(TS_BAR_MIN_HEIGHT_DP)
            alpha = 1f
            elevation = TS_BAR_ELEVATION_DP * d
            background = tsRounded(
                AppPalette.INVERSE_SURFACE,
                TS_BAR_CORNER_RADIUS_DP,
                d,
                1f,
                TS_BAR_INVERSE_STROKE
            )
            setPadding(dp(8), dp(3), dp(5), dp(3))
        }

        fun isPointOnBar(rawX: Float, rawY: Float): Boolean {
            if (!isAttachedToWindow || width <= 0 || height <= 0) return false
            val location = IntArray(2)
            getLocationOnScreen(location)
            return rawX >= location[0] && rawX < location[0] + width &&
                rawY >= location[1] && rawY < location[1] + height
        }

        fun handleForwardedTouch(event: MotionEvent): Boolean = onTouchEvent(event)

        /** 水平按按钮自身边界，垂直放宽至整条胶囊高度以改善紧凑高度下的点按体验。 */
        private fun hitBarButton(rawX: Float, rawY: Float): TempBarButton {
            val barLoc = IntArray(2)
            getLocationOnScreen(barLoc)
            if (rawY < barLoc[1] || rawY >= barLoc[1] + height) return TempBarButton.NONE
            val btnLoc = IntArray(2)
            for ((button, view) in buttonViews) {
                if (view.visibility != View.VISIBLE || !view.isEnabled) continue
                view.getLocationOnScreen(btnLoc)
                if (rawX >= btnLoc[0] && rawX < btnLoc[0] + view.width) return button
            }
            return TempBarButton.NONE
        }

        private fun applyDragOffset(startX: Int, startY: Int, dx: Int, dy: Int) {
            val wm = TempScriptOverlay.activeSessionWm() ?: return
            val lp = TempScriptOverlay.barParams ?: return
            val screen = TempScriptOverlay.realScreenSizePx(wm) ?: return
            val vw = width.takeIf { it > 0 } ?: measuredWidth
            val vh = height.takeIf { it > 0 } ?: measuredHeight
            if (vw <= 0 || vh <= 0) return
            // Gravity.BOTTOM | CENTER_HORIZONTAL 下：x 相对屏幕中线，y 相对屏幕底边且向上为正（允许贴底 y = 0）
            val (nx, ny) = clampTempBarPosition(startX + dx, startY - dy, vw, vh, screen.x, screen.y)
            lp.x = nx
            lp.y = ny
            try {
                wm.updateViewLayout(this, lp)
            } catch (_: Exception) {
            }
        }

        /** 触摸全部由胶囊统一接管，子按钮不单独消费事件，防止从按钮起手拖动误触发点击。 */
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val idx = event.actionIndex
                    val rx = rawXOf(event, idx)
                    val ry = rawYOf(event, idx)
                    val isRunning = TempScriptOverlay.state == TempScriptState.RUNNING
                    val injected = isRunning && GestureClient.isInjectedTouchNear(rx, ry)
                    val lp = TempScriptOverlay.barParams
                    val hit = hitBarButton(rx, ry)
                    val candidate = touchTracker.onDown(
                        pointerId = event.getPointerId(idx),
                        rawX = rx,
                        rawY = ry,
                        startX = lp?.x ?: 0,
                        startY = lp?.y ?: 0,
                        stateToken = TempScriptOverlay.barStateToken(),
                        hitButton = hit,
                        isInjectedTouch = injected
                    )
                    downButtonView = buttonViews[candidate]
                    buttonViews.forEach { (button, view) ->
                        view.isPressed = button == candidate
                    }
                    if (isRunning && !injected) setOverlayTouch(true)
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    touchTracker.onPointerDown()
                    clearPressedStates()
                    downButtonView = null
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val idx = event.findPointerIndex(touchTracker.activePointerId)
                    if (idx < 0) return true
                    val outcome = touchTracker.onMove(rawXOf(event, idx), rawYOf(event, idx), touchSlop)
                    if (outcome.dragging) {
                        clearPressedStates()
                        downButtonView = null
                        applyDragOffset(touchTracker.startX, touchTracker.startY, outcome.dx, outcome.dy)
                    }
                    return true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val liftedIdx = event.actionIndex
                    val liftedId = event.getPointerId(liftedIdx)
                    if (liftedId == touchTracker.activePointerId) {
                        val fallbackIdx = (0 until event.pointerCount).firstOrNull { it != liftedIdx }
                        if (fallbackIdx != null) {
                            val lp = TempScriptOverlay.barParams
                            touchTracker.onPointerUpSwitch(
                                newPointerId = event.getPointerId(fallbackIdx),
                                newRawX = rawXOf(event, fallbackIdx),
                                newRawY = rawYOf(event, fallbackIdx),
                                currentX = lp?.x ?: 0,
                                currentY = lp?.y ?: 0
                            )
                        } else {
                            touchTracker.onPointerDown()
                        }
                    } else {
                        touchTracker.onPointerDown()
                    }
                    clearPressedStates()
                    downButtonView = null
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    setOverlayTouch(false)
                    val idx = event.findPointerIndex(touchTracker.activePointerId)
                        .takeIf { it >= 0 } ?: event.actionIndex
                    val rx = rawXOf(event, idx)
                    val ry = rawYOf(event, idx)
                    val savedStartX = touchTracker.startX
                    val savedStartY = touchTracker.startY
                    val lp = TempScriptOverlay.barParams
                    val upHit = hitBarButton(rx, ry)
                    val sameButtonView = upHit != TempBarButton.NONE && downButtonView === buttonViews[upHit]
                    val action = touchTracker.onUp(
                        rawX = rx,
                        rawY = ry,
                        currentX = lp?.x ?: 0,
                        currentY = lp?.y ?: 0,
                        touchSlop = touchSlop,
                        stateTokenNow = TempScriptOverlay.barStateToken(),
                        upHitButton = upHit,
                        sameButtonView = sameButtonView
                    )
                    clearPressedStates()
                    downButtonView = null
                    when (action) {
                        is TempBarUpAction.SettleDrag -> {
                            if (action.applyFinalOffset) {
                                applyDragOffset(savedStartX, savedStartY, action.dx, action.dy)
                            }
                            TempScriptOverlay.saveBarPosition()
                        }
                        is TempBarUpAction.Click -> {
                            playSoundEffect(SoundEffectConstants.CLICK)
                            when (action.button) {
                                TempBarButton.MANUAL -> TempScriptOverlay.handleEnterManual()
                                TempBarButton.PICK -> TempScriptOverlay.handleEnterPick()
                                TempBarButton.UNDO -> TempScriptOverlay.handleUndo()
                                TempBarButton.CLEAR -> TempScriptOverlay.handleClear()
                                TempBarButton.EXIT -> TempScriptOverlay.handleExitClick()
                                TempBarButton.RUN -> TempScriptOverlay.handleRun()
                                TempBarButton.STOP -> TempScriptOverlay.handleStop()
                                TempBarButton.RUN_AGAIN -> TempScriptOverlay.handleRunAgain()
                                TempBarButton.NONE -> Unit
                            }
                        }
                        TempBarUpAction.Ignore -> Unit
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    setOverlayTouch(false)
                    clearPressedStates()
                    downButtonView = null
                    if (touchTracker.onCancel()) TempScriptOverlay.saveBarPosition()
                    return true
                }
            }
            return true
        }

        @SuppressLint("SetTextI18n")
        fun render() {
            val st = TempScriptOverlay.state
            val loop = TempScriptOverlay.loopMode
            if (st == TempScriptState.RUNNING && renderedState == TempScriptState.RUNNING && renderedLoopMode == loop) {
                val n = TempScriptOverlay.points.size
                val active = TempScriptOverlay.activeIndex.coerceAtLeast(0)
                runningRoundView?.text = "#${TempScriptOverlay.round}"
                runningStatusView?.text = "${active + 1}/$n"
                post { TempScriptOverlay.clampBarPosition() }
                return
            }
            if (isInteractiveState(st) && isInteractiveState(renderedState)) {
                if (st != renderedState) {
                    clearPressedStates()
                    downButtonView = null
                    touchTracker.clearButtonCandidate()
                }
                applyInteractiveState(st)
                renderedState = st
                renderedLoopMode = loop
                return
            }
            clearPressedStates()
            downButtonView = null
            touchTracker.clearButtonCandidate()
            removeAllViews()
            buttonViews = emptyMap()
            interactiveDotView = null
            interactiveModeView = null
            interactiveUndoView = null
            interactiveClearView = null
            interactiveExitView = null
            interactiveRunView = null
            runningRoundView = null
            runningStatusView = null
            when (st) {
                TempScriptState.PICK, TempScriptState.MANUAL -> renderInteractive(st)
                TempScriptState.RUNNING -> renderRunning()
                TempScriptState.DONE -> renderDone()
                else -> Unit
            }
            renderedState = st
            renderedLoopMode = loop
            // 状态切换后宽度可能变化，布局完成后重新钳位，保证悬浮条始终完整可见
            post { TempScriptOverlay.clampBarPosition() }
        }

        private fun barTouchBackground(background: Drawable): Drawable =
            RippleDrawable(ColorStateList.valueOf(TS_BAR_RIPPLE), background, null)

        private fun label(text: CharSequence, sp: Float, color: Int, bold: Boolean = true): TextView =
            TextView(context).apply {
                this.text = text
                textSize = sp
                setTextColor(color)
                includeFontPadding = false
                isSingleLine = true
                gravity = Gravity.CENTER_VERTICAL
                if (bold) typeface = Typeface.DEFAULT_BOLD
            }

        private fun addStatusDot(color: Int): View =
            View(context).apply {
                background = tsRounded(color, 3f, d)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }.also { dot ->
                addView(dot, LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(5) })
            }

        /** 底栏图标按钮：统一纯图标外观，保留无障碍描述与禁用态。 */
        private fun iconButton(
            iconRes: Int,
            description: String,
            enabled: Boolean,
            bg: Int = TS_BAR_INVERSE_BTN_BG,
            tint: Int = AppPalette.ON_PRIMARY,
            padHDp: Int = 4,
            padVDp: Int = 3
        ): ImageView = ImageView(context).apply {
            setImageResource(iconRes)
            setColorFilter(tint)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(padHDp), dp(padVDp), dp(padHDp), dp(padVDp))
            background = barTouchBackground(tsRounded(bg, TS_BAR_BTN_RADIUS_DP, d))
            contentDescription = description
            // 点击统一由外层胶囊状态机判定：子视图不可点击/聚焦，防止从按钮起手拖动误触发。
            isClickable = false
            isFocusable = false
            isEnabled = enabled
            alpha = if (enabled) 1f else 0.35f
        }

        /** 定点/手动模式共用固定 5 键宽度，切换时只原地更新首键图标与回退/删除可用态。 */
        private fun renderInteractive(st: TempScriptState) {
            interactiveDotView = addStatusDot(AppPalette.INVERSE_ACCENT)
            interactiveModeView = iconButton(R.drawable.ic_temp_manual, "进入手动模式", true).also {
                addView(it, LayoutParams(dp(24), dp(TS_BAR_BTN_HEIGHT_DP)))
            }
            interactiveUndoView = iconButton(R.drawable.ic_temp_undo, "撤销最后一点", false).also {
                addView(it, LayoutParams(dp(24), dp(TS_BAR_BTN_HEIGHT_DP)).apply { marginStart = dp(4) })
            }
            interactiveClearView = iconButton(R.drawable.ic_temp_trash, "清空全部坐标", false).also {
                addView(it, LayoutParams(dp(24), dp(TS_BAR_BTN_HEIGHT_DP)).apply { marginStart = dp(4) })
            }
            interactiveExitView = iconButton(R.drawable.ic_temp_close, "退出临时脚本", true).also {
                addView(it, LayoutParams(dp(24), dp(TS_BAR_BTN_HEIGHT_DP)).apply { marginStart = dp(4) })
            }
            interactiveRunView = iconButton(
                R.drawable.ic_play,
                "执行临时脚本",
                false,
                bg = AppPalette.PRIMARY,
                tint = AppPalette.ON_PRIMARY,
                padHDp = 6,
                padVDp = 3
            ).also {
                addView(it, LayoutParams(dp(28), dp(TS_BAR_BTN_HEIGHT_DP)).apply { marginStart = dp(5) })
            }
            applyInteractiveState(st)
        }

        private fun applyInteractiveState(st: TempScriptState) {
            val ui = computeInteractiveBarState(st, TempScriptOverlay.points.size)
            val isManual = st == TempScriptState.MANUAL
            interactiveDotView?.background = tsRounded(
                if (isManual) TS_BAR_MANUAL_DOT else AppPalette.INVERSE_ACCENT,
                3f,
                d
            )
            interactiveModeView?.apply {
                setImageResource(if (isManual) R.drawable.ic_tool_point else R.drawable.ic_temp_manual)
                contentDescription = if (isManual) "返回定点模式" else "进入手动模式"
            }
            interactiveUndoView?.apply {
                isEnabled = ui.undoEnabled
                alpha = if (ui.undoEnabled) 1f else 0.35f
            }
            interactiveClearView?.apply {
                isEnabled = ui.clearEnabled
                alpha = if (ui.clearEnabled) 1f else 0.35f
            }
            interactiveExitView?.apply {
                isEnabled = ui.exitEnabled
                alpha = if (ui.exitEnabled) 1f else 0.35f
            }
            interactiveRunView?.apply {
                isEnabled = ui.runEnabled
                alpha = if (ui.runEnabled) 1f else 0.35f
            }
            buttonViews = linkedMapOf<TempBarButton, View>().apply {
                interactiveModeView?.let { put(ui.modeButton, it) }
                if (!isManual) {
                    interactiveUndoView?.let { put(TempBarButton.UNDO, it) }
                    interactiveClearView?.let { put(TempBarButton.CLEAR, it) }
                }
                interactiveExitView?.let { put(TempBarButton.EXIT, it) }
                interactiveRunView?.let { put(TempBarButton.RUN, it) }
            }
        }

        @SuppressLint("SetTextI18n")
        private fun renderRunning() {
            val n = TempScriptOverlay.points.size
            val active = TempScriptOverlay.activeIndex.coerceAtLeast(0)
            addStatusDot(TS_BAR_ACTIVE_DOT)
            if (TempScriptOverlay.loopMode) {
                val roundView = label("#${TempScriptOverlay.round}", 9.5f, AppPalette.INVERSE_SUBTLE, false)
                addView(roundView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(4)
                })
                runningRoundView = roundView
            }
            val status = label("${active + 1}/$n", 11f, AppPalette.ON_PRIMARY, true).apply {
                ellipsize = TextUtils.TruncateAt.END
            }
            addView(status, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            runningStatusView = status
            val stop = iconButton(
                R.drawable.ic_temp_stop,
                "停止临时脚本",
                true,
                bg = AppPalette.ERROR,
                tint = AppPalette.ON_ERROR,
                padHDp = 6,
                padVDp = 3
            )
            addView(stop, LayoutParams(dp(28), dp(TS_BAR_BTN_HEIGHT_DP)).apply { marginStart = dp(5) })
            buttonViews = linkedMapOf(TempBarButton.STOP to stop)
        }

        @SuppressLint("SetTextI18n")
        private fun renderDone() {
            val n = TempScriptOverlay.points.size
            val secs = String.format(Locale.US, "%.1f", (maxOf(0, (n - 1) * TempScriptOverlay.intervalMs) / 1000.0))
            addStatusDot(TS_BAR_ACTIVE_DOT)
            val status = label("✓ $n·${secs}s", 10.5f, AppPalette.ON_PRIMARY, true).apply {
                ellipsize = TextUtils.TruncateAt.END
            }
            addView(status, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            val exit = iconButton(R.drawable.ic_temp_close, "退出临时脚本", true)
            addView(exit, LayoutParams(dp(24), dp(TS_BAR_BTN_HEIGHT_DP)).apply { marginStart = dp(5) })
            val again = iconButton(
                R.drawable.ic_temp_replay,
                "再执行一次",
                true,
                bg = AppPalette.PRIMARY,
                tint = AppPalette.ON_PRIMARY,
                padHDp = 6,
                padVDp = 3
            )
            addView(again, LayoutParams(dp(28), dp(TS_BAR_BTN_HEIGHT_DP)).apply { marginStart = dp(4) })
            buttonViews = linkedMapOf(
                TempBarButton.EXIT to exit,
                TempBarButton.RUN_AGAIN to again
            )
        }
    }

    // 控制条按钮回调：统一集中在对象内，方便状态校验
    private fun handleRun() {
        if (state != TempScriptState.PICK && state != TempScriptState.MANUAL) return
        startRun()
    }

    private fun handleRunAgain() {
        if (state != TempScriptState.DONE) return
        startRun()
    }
}
