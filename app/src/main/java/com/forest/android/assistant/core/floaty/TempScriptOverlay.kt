package com.forest.android.assistant.core.floaty

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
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
import com.forest.android.assistant.core.recording.RecordingService
import com.forest.android.assistant.ui.AppPalette
import com.forest.android.assistant.ui.AppToast as Toast
import java.util.Locale
import java.util.concurrent.Executors

/** 临时脚本辅助色：与设计稿的雾蓝暖白一致，只做局部补充。 */
private val TS_SOFT_BG = 0xFFF1F4F8.toInt()
private val TS_GHOST_TEXT = 0xFF3F5570.toInt()
private val TS_CARD_STROKE = 0xFFE7ECF2.toInt()
private val TS_PILL_GRAY_BG = 0xFFF0F3F7.toInt()
private val TS_PILL_GRAY_TEXT = 0xFF526176.toInt()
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
 * 临时脚本：在悬浮窗上完成「创建设置 → 屏幕定点 → 按序循环点击 → 停止/退出」。
 *
 * 交互与约束（对应 docs/temp-script-design.html）：
 * - 入口在悬浮任务面板的「快捷工具」首行；不写入任务列表，不生成脚本文件，退出即清除坐标；
 * - 创建时可设置间隔（默认 500ms，50–60000ms）与执行方式（默认循环执行，可选执行一次）；
 * - 定点时点屏幕任意位置添加坐标并自动编号，长按拖动空心圆环可微调，撤销/清空/退出均有确认保护；
 * - 序号标记为透明底色的空心圆环 + 白色描边数字，不填色、不遮挡 APP 内元素；
 * - 执行时标记层窗口切为 FLAG_NOT_TOUCHABLE，只保留独立底栏窗口接收「停止」触摸，
 *   按编号 1→2→…→n→1… 循环点击（或执行一次），默认一直循环直到手动停止。
 */
object TempScriptOverlay {
    private const val TAG = "ScriptJs"

    private const val DEFAULT_INTERVAL_MS = 500
    private const val MIN_INTERVAL_MS = 50
    private const val MAX_INTERVAL_MS = 60_000
    private const val MAX_POINTS = 99
    private const val CLICK_DURATION_MS = 30L
    private const val TOAST_MS = 1800L
    /** 第一轮第一次点击前的延迟，给用户留出看到开始提示后移开手指的时间。 */
    private const val FIRST_CLICK_DELAY_MS = 1000L
    private const val PULSE_FRAME_MS = 33L
    /** 底栏拖动位置单独记忆，退出临时脚本后仍保留上次摆放位置。 */
    private const val BAR_PREFS = "temp_script_bar"
    private const val KEY_BAR_X = "x"
    private const val KEY_BAR_Y = "y"
    private const val BAR_BOTTOM_MARGIN_DP = 11

    private enum class State { IDLE, CONFIG, PICK, RUNNING, DONE }
    private enum class ConfirmType { CLEAR, EXIT }
    private data class TempPoint(var x: Float, var y: Float)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val clickExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "temp-script-click").apply { isDaemon = true }
    }

    @Volatile
    private var state: State = State.IDLE

    private var appContext: Context? = null
    private var windowManager: WindowManager? = null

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
    fun isActive(): Boolean = state != State.IDLE

    /** 顶部短提示的脉冲重绘：仅执行中需要连续动画。 */
    private val pulseTick = object : Runnable {
        override fun run() {
            if (state != State.RUNNING) return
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
        if (state != State.IDLE) {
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
        intervalMs = DEFAULT_INTERVAL_MS
        loopMode = true
        points.clear()
        activeIndex = -1
        round = 1
        runToken++
        confirmType = null
        draggingIndex = -1
        draggingActive = false
        activeToastMessage = null
        toastUntil = 0L
        topInsetPx = statusTopInset(app, wm)

        // 收起任务面板、悬浮球与日志控制台（只切可见性，结束后统一恢复）
        restoreFloatyOnExit = FloatyManager.prepareForPicker()
        restoreConsoleOnExit = ConsoleOverlay.isShowing() && ConsoleOverlay.hideForScreenshot()

        state = State.CONFIG
        if (!attachConfig(app, wm)) {
            state = State.IDLE
            restoreAfterSessionExit(app, openTools = false)
            Toast.makeText(app, "无法显示临时脚本设置", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * 屏幕方向/尺寸变化：临时坐标使用物理像素，变化后清空并退出，提示用户重新定点。
     * 由 App 的配置变化回调统一调用（主线程）。
     */
    fun onScreenSizeChanged(context: Context) {
        if (state == State.IDLE) return
        val wasConfig = state == State.CONFIG
        val hadPoints = points.isNotEmpty()
        exitSession()
        val msg = when {
            wasConfig -> "屏幕方向或尺寸已变化，已退出临时脚本"
            hadPoints -> "屏幕方向或尺寸已变化，临时坐标已清空"
            else -> "屏幕方向或尺寸已变化，已退出临时脚本"
        }
        Toast.makeText(context.applicationContext, msg, Toast.LENGTH_LONG).show()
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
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
            addView(label("点屏幕空白处添加坐标；透明空心序号不遮挡页面，拖动可微调，退出后不保存。", 9.5f, TS_TIP_TEXT).apply {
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
        if (state != State.CONFIG) return
        removeConfigWindow()
        clearConfigRefs()
        state = State.IDLE
        val ctx = appContext
        restoreAfterSessionExit(ctx, openTools = true)
    }

    /** 设置确认后进入屏幕定点。 */
    private fun beginPicking(context: Context) {
        val wm = windowManager ?: return
        removeConfigWindow()
        clearConfigRefs()
        points.clear()
        activeIndex = -1
        round = 1
        confirmType = null
        draggingIndex = -1
        draggingActive = false
        activeToastMessage = null
        toastUntil = 0L
        state = State.PICK
        if (!attachSessionWindows(context, wm)) {
            state = State.IDLE
            removeSessionWindows()
            restoreAfterSessionExit(context, openTools = false)
            Toast.makeText(context, "无法显示临时脚本悬浮层", Toast.LENGTH_LONG).show()
            return
        }
        updateBar()
        markerLayer?.invalidate()
    }

    // ==================== 悬浮窗口（标记层 + 底栏） ====================

    private fun markerWindowParams(touchable: Boolean): WindowManager.LayoutParams {
        val flags = if (touchable) {
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }
    }

    private fun attachSessionWindows(context: Context, wm: WindowManager): Boolean {
        val layer = MarkerLayer(context)
        val lpMarker = markerWindowParams(touchable = true)
        val bar = TempScriptBar(context)
        val savedBar = loadSavedBarPosition(context)
        val lpBar = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            // 控制面板改为自适应宽度的紧凑悬浮条：默认底部水平居中，可按住任意位置拖动并记住位置
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = savedBar?.first ?: 0
            // 底栏避开导航栏与系统手势区，位置与运行横条的底边预留方式一致
            y = savedBar?.second ?: barBottomInset(context, wm)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }
        return try {
            wm.addView(layer, lpMarker)
            markerLayer = layer
            markerParams = lpMarker
            try {
                wm.addView(bar, lpBar)
                barView = bar
                barParams = lpBar
                if (state == State.PICK) layer.requestFocus()
                true
            } catch (e: Exception) {
                Log.w(TAG, "临时脚本底栏显示失败: ${e.message}")
                try {
                    wm.removeViewImmediate(layer)
                } catch (_: Exception) {
                }
                markerLayer = null
                markerParams = null
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "临时脚本标记层显示失败: ${e.message}")
            false
        }
    }

    private fun removeSessionWindows() {
        val wm = windowManager ?: return
        val bar = barView
        val layer = markerLayer
        barView = null
        barParams = null
        markerLayer = null
        markerParams = null
        if (bar != null) {
            try {
                wm.removeViewImmediate(bar)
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

    /** 执行/完成时标记层不接收触摸，让注入点击落到目标应用；回到定点态后恢复触摸与焦点。 */
    private fun setMarkerTouchable(touchable: Boolean) {
        val wm = windowManager ?: return
        val layer = markerLayer ?: return
        val lp = markerParams ?: return
        val desired = if (touchable) {
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        if (lp.flags != desired) {
            lp.flags = desired
            try {
                wm.updateViewLayout(layer, lp)
            } catch (e: Exception) {
                Log.w(TAG, "临时脚本标记层触摸状态切换失败: ${e.message}")
            }
        }
        if (touchable) layer.requestFocus() else layer.clearFocus()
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
        if (state != State.PICK || points.isEmpty()) return
        points.removeAt(points.lastIndex)
        activeIndex = -1
        draggingIndex = -1
        draggingActive = false
        updateBar()
        markerLayer?.invalidate()
    }

    private fun handleClear() {
        if (state != State.PICK || points.isEmpty()) return
        showConfirm(ConfirmType.CLEAR)
    }

    private fun handleExitClick() {
        if (state == State.PICK || state == State.DONE) {
            if (points.isEmpty()) exitSession() else showConfirm(ConfirmType.EXIT)
        }
    }

    private fun handleMarkerBack() {
        if (state == State.PICK && confirmType == null) handleExitClick()
    }

    // ==================== 按序循环执行 ====================

    private fun cancelRunScheduling() {
        pendingNextTick?.let { mainHandler.removeCallbacks(it) }
        pendingNextTick = null
        mainHandler.removeCallbacks(pulseTick)
    }

    private fun startRun() {
        if (state != State.PICK && state != State.DONE) return
        if (points.isEmpty()) return
        if (!GestureClient.available()) {
            overlayToast("请先开启无障碍服务")
            return
        }
        cancelRunScheduling()
        runToken++
        val token = runToken
        removeDialogWindow()
        confirmType = null
        state = State.RUNNING
        activeIndex = 0
        round = 1
        draggingIndex = -1
        draggingActive = false
        activeToastMessage = null
        toastUntil = 0L
        markerLayer?.cancelTouch()
        // 先让标记层退出触摸，再派发第一个点击，避免首点被悬浮层接走
        setMarkerTouchable(false)
        updateBar()
        markerLayer?.invalidate()
        mainHandler.removeCallbacks(pulseTick)
        mainHandler.postDelayed(pulseTick, PULSE_FRAME_MS)

        // 等窗口触摸状态生效后再派发首点：第一轮首次点击延迟 1000ms，后续由 scheduleNextTick 按间隔触发
        val firstTick = Runnable {
            pendingNextTick = null
            if (token != runToken || state != State.RUNNING) return@Runnable
            fireClickAt(activeIndex, token)
            afterFire(token)
        }
        pendingNextTick = firstTick
        mainHandler.postDelayed(firstTick, FIRST_CLICK_DELAY_MS)
    }

    private fun afterFire(token: Int) {
        val n = points.size
        if (n == 0 || token != runToken || state != State.RUNNING) return
        if (!loopMode && activeIndex == n - 1) {
            finishRun()
            return
        }
        scheduleNextTick(token)
    }

    private fun scheduleNextTick(token: Int) {
        val runnable = Runnable {
            pendingNextTick = null
            if (token != runToken || state != State.RUNNING) return@Runnable
            val n = points.size
            if (n == 0) return@Runnable
            if (activeIndex < n - 1) {
                activeIndex++
            } else {
                // 默认循环执行：点完最后一个点后回到第 1 个点继续下一轮
                round++
                activeIndex = 0
            }
            updateBar()
            markerLayer?.invalidate()
            fireClickAt(activeIndex, token)
            afterFire(token)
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
            if (state != State.RUNNING || token != runToken) return@execute
            val ok = try {
                GestureClient.click(x, y, CLICK_DURATION_MS)
            } catch (e: Exception) {
                Log.w(TAG, "临时脚本点击异常: ${e.message}")
                false
            }
            if (!ok) {
                mainHandler.post {
                    if (state == State.RUNNING && token == runToken) {
                        Log.w(TAG, "临时脚本点击失败，已停止")
                        stopRunInternal("点击失败，已停止")
                    }
                }
            }
        }
    }

    private fun finishRun() {
        cancelRunScheduling()
        runToken++
        state = State.DONE
        activeIndex = -1
        confirmType = null
        setMarkerTouchable(false)
        updateBar()
        markerLayer?.invalidate()
    }

    private fun handleStop() {
        if (state != State.RUNNING) return
        stopRunInternal("已停止，坐标已保留")
    }

    private fun stopRunInternal(message: String) {
        cancelRunScheduling()
        runToken++
        state = State.PICK
        activeIndex = -1
        round = 1
        confirmType = null
        removeDialogWindow()
        setMarkerTouchable(true)
        updateBar()
        if (markerLayer != null) {
            overlayToast(message)
            markerLayer?.invalidate()
        }
    }

    // ==================== 确认对话框 ====================

    private fun showConfirm(type: ConfirmType) {
        if (state == State.RUNNING) return
        val wm = windowManager ?: return
        val ctx = appContext ?: return
        removeDialogWindow()
        confirmType = type
        val view = buildDialogView(ctx, type)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= 30) setFitInsetsTypes(0)
        }
        try {
            wm.addView(view, lp)
            dialogView = view
            view.requestFocus()
        } catch (e: Exception) {
            Log.w(TAG, "临时脚本确认框显示失败: ${e.message}")
            confirmType = null
            dialogView = null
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

        @Suppress("DEPRECATION")
        val screen = Point().also {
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
            state == State.PICK -> "继续定点"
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
            windowManager?.removeViewImmediate(view)
        } catch (_: Exception) {
        }
    }

    private fun dismissConfirm() {
        confirmType = null
        removeDialogWindow()
        if (state == State.PICK) {
            // 确认框关闭后把按键焦点还给定点层，便于继续按系统返回键退出
            setMarkerTouchable(true)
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
            if (state == State.PICK) setMarkerTouchable(true)
            markerLayer?.invalidate()
            overlayToast("已清空坐标")
        } else {
            exitSession()
        }
    }

    // ==================== 退出与清理 ====================

    private fun exitSession() {
        val ctx = appContext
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
        points.clear()
        activeIndex = -1
        round = 1
        confirmType = null
        draggingIndex = -1
        draggingActive = false
        state = State.IDLE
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
    private fun realScreenSizePx(): Point? {
        val wm = windowManager ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            return Point(bounds.width(), bounds.height())
        }
        val point = Point()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealSize(point)
        return point
    }

    /** 临时脚本底栏距离屏幕底边的最小预留：避让导航栏与系统手势区，和运行横条一致。 */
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

    /** 内容切换导致悬浮条尺寸变化后，把位置钳回屏幕与系统栏安全区，避免拖到边缘后换状态被挤出屏幕。 */
    private fun clampBarPosition() {
        val wm = windowManager ?: return
        val view = barView ?: return
        val lp = barParams ?: return
        val ctx = appContext ?: return
        val vw = view.width
        val vh = view.height
        if (vw <= 0 || vh <= 0) return
        val screen = realScreenSizePx() ?: return
        // Gravity.BOTTOM | CENTER_HORIZONTAL：x 以屏幕中线为零点，y 以屏幕底边为零点且向上为正
        val maxX = ((screen.x - vw) / 2).coerceAtLeast(0)
        val minY = barBottomInset(ctx, wm)
        val maxY = (screen.y - vh).coerceAtLeast(minY)
        val nx = lp.x.coerceIn(-maxX, maxX)
        val ny = lp.y.coerceIn(minY, maxY)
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

    // ==================== 全屏标记层（透明空心序号 + 顶部提示） ====================

    private class MarkerLayer(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val scaledDensity = resources.displayMetrics.scaledDensity
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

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
            if (st == TempScriptOverlay.State.PICK && event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                    TempScriptOverlay.handleMarkerBack()
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        fun cancelTouch() {
            draggingPointer = false
            candidateNew = false
            moved = false
            TempScriptOverlay.draggingIndex = -1
            TempScriptOverlay.draggingActive = false
            invalidate()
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
            val st = TempScriptOverlay.state
            if (st != TempScriptOverlay.State.PICK) return false
            if (TempScriptOverlay.confirmType != null) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val hit = findPointNear(event.rawX, event.rawY)
                    if (hit >= 0) {
                        draggingPointer = true
                        candidateNew = false
                        moved = false
                        dragOriginX = event.rawX
                        dragOriginY = event.rawY
                        TempScriptOverlay.draggingIndex = hit
                        TempScriptOverlay.draggingActive = false
                    } else {
                        draggingPointer = false
                        candidateNew = true
                        moved = false
                        downX = event.rawX
                        downY = event.rawY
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
                            val dx = event.rawX - dragOriginX
                            val dy = event.rawY - dragOriginY
                            if (!TempScriptOverlay.draggingActive &&
                                dx * dx + dy * dy > touchSlop * touchSlop
                            ) {
                                TempScriptOverlay.draggingActive = true
                            }
                            if (TempScriptOverlay.draggingActive) {
                                val (x, y) = TempScriptOverlay.clampToScreen(event.rawX, event.rawY)
                                p.x = x
                                p.y = y
                                invalidate()
                            }
                        }
                        return true
                    }
                    if (candidateNew) {
                        val dx = event.rawX - downX
                        val dy = event.rawY - downY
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
                        invalidate()
                        return true
                    }
                    if (candidateNew) {
                        candidateNew = false
                        if (!moved) TempScriptOverlay.addPointAt(event.rawX, event.rawY)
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

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val st = TempScriptOverlay.state
            if (st == TempScriptOverlay.State.IDLE || st == TempScriptOverlay.State.CONFIG) return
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

        private fun drawMarker(canvas: Canvas, cx: Float, cy: Float, index: Int, st: TempScriptOverlay.State, now: Long) {
            val active = TempScriptOverlay.activeIndex
            val isActive = st == TempScriptOverlay.State.RUNNING && index == active
            val isPassed = st == TempScriptOverlay.State.RUNNING && index < active
            val isDim = st == TempScriptOverlay.State.RUNNING && index > active
            val isDragging = st == TempScriptOverlay.State.PICK && index == TempScriptOverlay.draggingIndex &&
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
            strokePaint.color = tsAlphaColor(Color.WHITE, if (isPassed || isDim) 0.62f else 0.95f)
            strokePaint.strokeWidth = strokeDp * density + 2.6f * density
            canvas.drawCircle(cx, cy, r, strokePaint)

            // 彩色空心圆环：圆内保持透明，能看到 APP 内容
            strokePaint.color = tsAlphaColor(ringColor, ringAlpha)
            strokePaint.strokeWidth = strokeDp * density
            strokePaint.pathEffect = if (dashed) DashPathEffect(floatArrayOf(3f * density, 2f * density), 0f) else null
            canvas.drawCircle(cx, cy, r, strokePaint)
            strokePaint.pathEffect = null

            // 精确定位点：小中心点（未点击/已淡出状态不画）
            if (!isPassed && !isDim) {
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
            textStroke.color = tsAlphaColor(Color.WHITE, if (isPassed || isDim) 0.72f else 1f)
            textFill.color = tsAlphaColor(numberColor, numberAlpha)
            canvas.drawText(label, lx, baseline, textStroke)
            canvas.drawText(label, lx, baseline, textFill)
        }

        private fun drawTopPill(canvas: Canvas, st: TempScriptOverlay.State, now: Long) {
            val toast = TempScriptOverlay.activeToastMessage?.takeIf { now < TempScriptOverlay.toastUntil }
            val hint = if (st == TempScriptOverlay.State.PICK && TempScriptOverlay.points.isEmpty() &&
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

    // ==================== 底部控制条 ====================

    private class TempScriptBar(context: Context) : LinearLayout(context) {
        private val d = resources.displayMetrics.density
        private fun dp(v: Int) = (v * d).toInt()
        private val card: LinearLayout
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var dragDownX = 0f
        private var dragDownY = 0f
        private var dragStartX = 0
        private var dragStartY = 0
        private var dragging = false
        /** 按下时命中的可点按钮；松手且未拖动时触发，拖动中会恢复透明度并取消点击。 */
        private var pressTarget: View? = null
        private var pressAlpha = 1f

        init {
            orientation = LinearLayout.VERTICAL
            // 留少量外圈给卡片阴影，窗口宽度改为 WRAP_CONTENT 后整体更紧凑
            setPadding(dp(5), dp(4), dp(5), dp(4))
            background = null
            card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(9), dp(6), dp(9), dp(6))
                background = tsRounded(AppPalette.SURFACE, 17f, d, 1f, TS_CARD_STROKE)
                elevation = 12f * d
                clipToOutline = true
            }
            addView(card, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }

        /** 记录拖动起点：按住面板任意位置（包括按钮）都先按点击处理，移动超过阈值才转为拖动。 */
        private fun beginDragCandidate(event: MotionEvent) {
            dragDownX = event.rawX
            dragDownY = event.rawY
            val lp = TempScriptOverlay.barParams
            dragStartX = lp?.x ?: 0
            dragStartY = lp?.y ?: 0
            dragging = false
            // 整条底栏统一处理触摸：按钮不再单独消费事件，避免从「停止」等按钮上起手拖动时误触发点击
            pressTarget = findClickableIn(this, event.rawX, event.rawY)
            pressTarget?.let { target ->
                pressAlpha = target.alpha
                target.alpha = 0.72f
            }
        }

        /** 在面板内查找触点下最深一层的可用按钮，用于抬手时按区域触发点击。 */
        private fun findClickableIn(group: ViewGroup, rawX: Float, rawY: Float): View? {
            val location = IntArray(2)
            for (index in group.childCount - 1 downTo 0) {
                val child = group.getChildAt(index)
                if (child.visibility != View.VISIBLE) continue
                child.getLocationOnScreen(location)
                val inside = rawX >= location[0] && rawX < location[0] + child.width &&
                    rawY >= location[1] && rawY < location[1] + child.height
                if (!inside) continue
                if (child is ViewGroup) {
                    findClickableIn(child, rawX, rawY)?.let { return it }
                }
                if (child.isClickable && child.isEnabled) return child
            }
            return null
        }

        /** 判断抬手点是否仍在按钮区域内，拖出按钮再松开不应触发点击。 */
        private fun isPointInsideView(view: View, rawX: Float, rawY: Float): Boolean {
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            return rawX >= location[0] && rawX < location[0] + view.width &&
                rawY >= location[1] && rawY < location[1] + view.height
        }

        private fun clearPressedVisual() {
            pressTarget?.let { it.alpha = pressAlpha }
            pressTarget = null
        }

        private fun exceededSlop(event: MotionEvent): Boolean {
            val dx = event.rawX - dragDownX
            val dy = event.rawY - dragDownY
            return dx * dx + dy * dy > touchSlop * touchSlop
        }

        /** 拖动面板：直接修改底栏窗口参数并同步位置，松手即停在当前位置。 */
        private fun applyDrag(event: MotionEvent) {
            val wm = TempScriptOverlay.windowManager ?: return
            val lp = TempScriptOverlay.barParams ?: return
            val screen = TempScriptOverlay.realScreenSizePx() ?: return
            val vw = width.takeIf { it > 0 } ?: measuredWidth
            val vh = height.takeIf { it > 0 } ?: measuredHeight
            if (vw <= 0 || vh <= 0) return
            val dx = (event.rawX - dragDownX).toInt()
            val dy = (event.rawY - dragDownY).toInt()
            // Gravity.BOTTOM | CENTER_HORIZONTAL 下：x 相对屏幕中线，y 相对屏幕底边且向上为正
            val maxX = ((screen.x - vw) / 2).coerceAtLeast(0)
            val minY = TempScriptOverlay.barBottomInset(context, wm)
            val maxY = (screen.y - vh).coerceAtLeast(minY)
            lp.x = (dragStartX + dx).coerceIn(-maxX, maxX)
            lp.y = (dragStartY - dy).coerceIn(minY, maxY)
            try {
                wm.updateViewLayout(this, lp)
            } catch (_: Exception) {
            }
        }

        /** 触摸全部由底栏统一接管，子按钮只保留点击回调与无障碍语义。 */
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = true

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    beginDragCandidate(event)
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    // 多指触摸只保留拖动，不再触发按钮点击
                    clearPressedVisual()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && exceededSlop(event)) {
                        dragging = true
                        clearPressedVisual()
                    }
                    if (dragging) applyDrag(event)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val wasDragging = dragging
                    val target = pressTarget
                    if (wasDragging) applyDrag(event)
                    dragging = false
                    clearPressedVisual()
                    if (!wasDragging && target != null && target.isEnabled &&
                        isPointInsideView(target, event.rawX, event.rawY)
                    ) {
                        target.performClick()
                    }
                    if (wasDragging) TempScriptOverlay.saveBarPosition()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    val wasDragging = dragging
                    if (wasDragging) applyDrag(event)
                    dragging = false
                    clearPressedVisual()
                    if (wasDragging) TempScriptOverlay.saveBarPosition()
                    return true
                }
            }
            return true
        }

        fun render() {
            card.removeAllViews()
            when (TempScriptOverlay.state) {
                TempScriptOverlay.State.PICK -> renderPick()
                TempScriptOverlay.State.RUNNING -> renderRunning()
                TempScriptOverlay.State.DONE -> renderDone()
                else -> Unit
            }
            // 状态切换后宽度可能变化，布局完成后重新钳位，保证面板始终完整可见
            post { TempScriptOverlay.clampBarPosition() }
        }

        private fun label(text: CharSequence, sp: Float, color: Int, bold: Boolean = true): TextView =
            TextView(context).apply {
                this.text = text
                textSize = sp
                setTextColor(color)
                includeFontPadding = false
                gravity = Gravity.CENTER_VERTICAL
                if (bold) typeface = Typeface.DEFAULT_BOLD
            }

        private fun statusText(prefix: String, number: Int?, suffix: String): CharSequence {
            val sb = SpannableStringBuilder(prefix)
            if (number != null) {
                val start = sb.length
                sb.append(number.toString())
                sb.setSpan(
                    ForegroundColorSpan(AppPalette.PRIMARY), start, sb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                sb.setSpan(
                    RelativeSizeSpan(1.14f), start, sb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                sb.setSpan(
                    StyleSpan(Typeface.BOLD), start, sb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
            sb.append(suffix)
            return sb
        }

        private fun addPill(row: LinearLayout, text: String, bg: Int, fg: Int, leftMargin: Int = 0) {
            val pill = label(text, 9.5f, fg, true).apply {
                gravity = Gravity.CENTER
                background = tsRounded(bg, 10f, d)
                setPadding(dp(7), 0, dp(7), 0)
            }
            row.addView(pill, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(21)
            ).apply { this.leftMargin = leftMargin })
        }

        private fun barButton(
            text: String,
            bg: Int,
            fg: Int,
            enabled: Boolean,
            onClick: () -> Unit
        ): TextView {
            val view = label(text, 11.5f, fg, true).apply {
                gravity = Gravity.CENTER
                background = tsRounded(bg, 10f, d)
                setPadding(dp(11), 0, dp(11), 0)
                isClickable = true
                isFocusable = true
                contentDescription = text
                // 按压反馈和点击判定均由底栏统一处理，避免拖动时被按钮单独消费
                setOnClickListener { if (isEnabled) onClick() }
            }
            view.isEnabled = enabled
            view.alpha = if (enabled) 1f else 0.38f
            return view
        }

        /** 底栏图标按钮：透明无文字标签，保留无障碍描述与禁用态。 */
        private fun iconButton(
            iconRes: Int?,
            fallbackText: String?,
            description: String,
            enabled: Boolean,
            onClick: () -> Unit
        ): View {
            val view: View = if (iconRes != null) {
                ImageView(context).apply {
                    setImageResource(iconRes)
                    setColorFilter(TS_GHOST_TEXT)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    setPadding(dp(7), dp(7), dp(7), dp(7))
                    background = tsRounded(TS_SOFT_BG, 9f, d)
                    contentDescription = description
                    isClickable = true
                    isFocusable = true
                    // 按压反馈和点击判定均由底栏统一处理，避免拖动时被按钮单独消费
                    setOnClickListener { if (isEnabled) onClick() }
                }
            } else {
                label(fallbackText ?: "×", 14f, TS_CLOSE_TEXT, true).apply {
                    gravity = Gravity.CENTER
                    background = tsRounded(TS_SOFT_BG, 9f, d)
                    contentDescription = description
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { onClick() }
                }
            }
            view.isEnabled = enabled
            view.alpha = if (enabled) 1f else 0.35f
            return view
        }

        private fun renderPick() {
            val n = TempScriptOverlay.points.size
            // 精简紧凑单行：不再显示任何状态文案，只保留撤销/清空/退出图标与执行
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(
                iconButton(R.drawable.ic_temp_undo, null, "撤销最后一点", n > 0) { TempScriptOverlay.handleUndo() },
                LinearLayout.LayoutParams(dp(28), dp(28))
            )
            row.addView(
                iconButton(R.drawable.ic_temp_trash, null, "清空全部坐标", n > 0) { TempScriptOverlay.handleClear() },
                LinearLayout.LayoutParams(dp(28), dp(28)).apply { leftMargin = dp(5) }
            )
            row.addView(
                iconButton(null, "×", "退出临时脚本", true) { TempScriptOverlay.handleExitClick() },
                LinearLayout.LayoutParams(dp(28), dp(28)).apply { leftMargin = dp(5) }
            )
            row.addView(
                barButton("▶ 执行", AppPalette.PRIMARY, AppPalette.ON_PRIMARY, n > 0) {
                    TempScriptOverlay.handleRun()
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).apply { leftMargin = dp(5) }
            )
            card.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        private fun renderRunning() {
            val n = TempScriptOverlay.points.size
            val active = TempScriptOverlay.activeIndex.coerceAtLeast(0)
            // 与定点底栏保持同一紧凑形态：单行显示轮次、进度与停止
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (TempScriptOverlay.loopMode) {
                val tag = label("第 ${TempScriptOverlay.round} 轮", 9.5f, AppPalette.ON_PRIMARY_CONTAINER, true).apply {
                    gravity = Gravity.CENTER
                    background = tsRounded(AppPalette.PRIMARY_CONTAINER, 10f, d)
                    setPadding(dp(6), 0, dp(6), 0)
                }
                row.addView(tag, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(21)
                ).apply { rightMargin = dp(5) })
            }
            val status = label(statusText("执行中 ", active + 1, " / $n"), 11.5f, AppPalette.ON_SURFACE, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            row.addView(status, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = dp(5) })
            val stop = barButton("■ 停止", AppPalette.ERROR, AppPalette.ON_ERROR, true) {
                TempScriptOverlay.handleStop()
            }
            row.addView(stop, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)))
            card.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        private fun renderDone() {
            val n = TempScriptOverlay.points.size
            val secs = String.format(Locale.US, "%.1f", (maxOf(0, (n - 1) * TempScriptOverlay.intervalMs) / 1000.0))
            // 完成态同样紧凑单行：点数与用时 + 退出图标 + 再执行
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val okIcon = label("✓", 11f, AppPalette.SUCCESS, true).apply {
                gravity = Gravity.CENTER
                background = tsRounded(AppPalette.SECONDARY_CONTAINER, 10f, d)
            }
            row.addView(okIcon, LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(5) })
            val status = label("已完成 $n 个点 · $secs 秒", 11.5f, AppPalette.ON_SURFACE, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            row.addView(status, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            row.addView(
                iconButton(null, "×", "退出临时脚本", true) { TempScriptOverlay.handleExitClick() },
                LinearLayout.LayoutParams(dp(28), dp(28)).apply { leftMargin = dp(5) }
            )
            val again = barButton("▶ 再执行", AppPalette.PRIMARY, AppPalette.ON_PRIMARY, true) {
                TempScriptOverlay.handleRunAgain()
            }.apply { contentDescription = "再执行一次" }
            row.addView(again, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).apply {
                leftMargin = dp(5)
            })
            card.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
    }

    // 控制条按钮回调：统一集中在对象内，方便状态校验
    private fun handleRun() {
        if (state != State.PICK) return
        startRun()
    }

    private fun handleRunAgain() {
        if (state != State.DONE) return
        startRun()
    }
}
