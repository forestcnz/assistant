package com.forest.android.assistant.core.gesture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

/** 单点点击微位移像素数：避开零长度 Path 在部分定制 ROM/鸿蒙无障碍桥接层中的采样失效，且远小于 touchSlop。 */
internal const val TAP_MICRO_OFFSET_PX = 1f

private fun clampGestureCoord(value: Float): Float =
    if (value.isFinite()) value.coerceAtLeast(0f) else 0f

/** 生成单点点击的起止坐标（1px 水平微位移，避免负坐标与零长度路径）。 */
internal fun tapStrokePoints(x: Float, y: Float): Pair<Pair<Float, Float>, Pair<Float, Float>> {
    val sx = clampGestureCoord(x)
    val sy = clampGestureCoord(y)
    val ex = if (sx >= TAP_MICRO_OFFSET_PX) sx - TAP_MICRO_OFFSET_PX else sx + TAP_MICRO_OFFSET_PX
    return (sx to sy) to (ex to sy)
}

/** 归一化轨迹点：钳位非负坐标，并将单点或完全重合的点序列展开为 1px 微位移线段。 */
internal fun normalizeStrokePoints(points: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
    if (points.isEmpty()) return emptyList()
    val clamped = points.map { (px, py) -> clampGestureCoord(px) to clampGestureCoord(py) }
    val first = clamped.first()
    val allSame = clamped.all { it.first == first.first && it.second == first.second }
    return if (allSame) {
        val (start, end) = tapStrokePoints(first.first, first.second)
        listOf(start, end)
    } else {
        clamped
    }
}

/**
 * 手势派发客户端：把脚本层的坐标操作（click/swipe 等）转为无障碍手势。
 * 所有方法阻塞直到手势完成，与脚本顺序执行的心智模型一致。
 * 对应脚本 API：click / longClick / press / swipe / gesture（见 docs/README.md 第 5.3 节）。
 */
object GestureClient {

    private const val TAG = "ScriptJs"

    private const val TIMEOUT_SECONDS = 10L
    private const val OVERLAY_TOUCH_WAIT_MAX_MS = 5_000L
    private const val OVERLAY_TOUCH_SETTLE_MS = 60L
    private const val INJECTED_TOUCH_GRACE_MS = 35L
    private const val INJECTED_TOUCH_MARGIN_PX = 36f

    private val touchLock = ReentrantLock()
    private val touchCondition = touchLock.newCondition()
    private var overlayTouchCount = 0
    private var overlayTouchReleasedNs = 0L
    private val cancelGeneration = AtomicLong(0L)

    private class InjectedRegion(
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
        @Volatile var expiresAtNs: Long = Long.MAX_VALUE
    ) {
        fun contains(x: Float, y: Float, margin: Float): Boolean =
            x >= minX - margin && x <= maxX + margin && y >= minY - margin && y <= maxY + margin
    }

    private val injectedRegions = CopyOnWriteArrayList<InjectedRegion>()

    /** 记录用户是否正在按住/拖动悬浮条，避免无障碍注入手势与真机手指冲突。 */
    internal fun setOverlayTouchActive(active: Boolean) {
        touchLock.lock()
        try {
            if (active) {
                overlayTouchCount++
            } else if (overlayTouchCount > 0) {
                overlayTouchCount--
                if (overlayTouchCount == 0) {
                    overlayTouchReleasedNs = System.nanoTime()
                    touchCondition.signalAll()
                }
            }
        } finally {
            touchLock.unlock()
        }
    }

    /** 停止或取消脚本时立即唤醒正在等待用户松手的手势线程。 */
    internal fun cancelPendingWait() {
        touchLock.lock()
        try {
            cancelGeneration.incrementAndGet()
            touchCondition.signalAll()
        } finally {
            touchLock.unlock()
        }
    }

    /** 等待用户释放悬浮条并留出短暂稳定期；返回 false 表示等待期间被取消。 */
    internal fun awaitOverlayTouchIdle(
        maxWaitMs: Long = OVERLAY_TOUCH_WAIT_MAX_MS,
        settleMs: Long = OVERLAY_TOUCH_SETTLE_MS
    ): Boolean {
        val startGen = cancelGeneration.get()
        val deadlineNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(maxWaitMs.coerceAtLeast(0L))
        val settleNs = TimeUnit.MILLISECONDS.toNanos(settleMs.coerceAtLeast(0L))
        touchLock.lock()
        try {
            while (true) {
                if (cancelGeneration.get() != startGen || Thread.currentThread().isInterrupted) {
                    return false
                }
                val now = System.nanoTime()
                val remainingNs = deadlineNs - now
                val waitNs = when {
                    overlayTouchCount > 0 -> remainingNs
                    overlayTouchReleasedNs != 0L -> {
                        val sinceRelease = now - overlayTouchReleasedNs
                        if (sinceRelease in 0L until settleNs) {
                            minOf(settleNs - sinceRelease, remainingNs)
                        } else {
                            return true
                        }
                    }
                    else -> return true
                }
                if (waitNs <= 0L) return true
                try {
                    touchCondition.awaitNanos(waitNs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
        } finally {
            touchLock.unlock()
        }
    }

    /** 在注入手势执行期间（及结束后短暂宽限期内）登记受影响区域，供悬浮条过滤自点误触。 */
    internal fun <T> withInjectedRegion(
        points: List<Pair<Float, Float>>,
        graceMs: Long = INJECTED_TOUCH_GRACE_MS,
        block: () -> T
    ): T {
        if (points.isEmpty()) return block()
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for ((px, py) in points) {
            if (px < minX) minX = px
            if (py < minY) minY = py
            if (px > maxX) maxX = px
            if (py > maxY) maxY = py
        }
        val region = InjectedRegion(minX, minY, maxX, maxY)
        injectedRegions.add(region)
        return try {
            block()
        } finally {
            region.expiresAtNs = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(graceMs.coerceAtLeast(0L))
            pruneExpiredRegions()
        }
    }

    /** 判断触点是否落在正在执行或刚结束的脚本注入手势附近。 */
    internal fun isInjectedTouchNear(
        rawX: Float,
        rawY: Float,
        marginPx: Float = INJECTED_TOUCH_MARGIN_PX
    ): Boolean {
        val now = System.nanoTime()
        pruneExpiredRegions(now)
        return injectedRegions.any {
            (it.expiresAtNs == Long.MAX_VALUE || now <= it.expiresAtNs) &&
                it.contains(rawX, rawY, marginPx)
        }
    }

    internal fun resetTouchGuardForTest() {
        touchLock.lock()
        try {
            overlayTouchCount = 0
            overlayTouchReleasedNs = 0L
        } finally {
            touchLock.unlock()
        }
        injectedRegions.clear()
    }

    private fun pruneExpiredRegions(now: Long = System.nanoTime()) {
        injectedRegions.removeIf { it.expiresAtNs != Long.MAX_VALUE && now > it.expiresAtNs }
    }

    /** 降级到 input 兜底时的回调（宿主写运行日志；null 表示不记录） */
    @Volatile
    var onFallback: ((String) -> Unit)? = null

    /** 坐标点击：短暂按下后抬起 */
    fun click(x: Float, y: Float, durationMs: Long = 30): Boolean {
        if (!awaitOverlayTouchIdle()) return false
        val (start, end) = tapStrokePoints(x, y)
        val points = listOf(start, end)
        val safeDuration = durationMs.coerceIn(1L, 60_000L)
        val svc = service()
        if (svc != null) {
            val path = Path().apply {
                moveTo(start.first, start.second)
                lineTo(end.first, end.second)
            }
            if (dispatch(svc, path, safeDuration, points = points)) {
                return true
            }
            notifyFallback("手势派发失败（服务异常或超时）")
        } else {
            notifyFallback("无障碍服务不可用")
        }
        // 增强通道兜底：有 Root 时改用 input
        return withInjectedRegion(points) {
            InputFallback.tap(start.first, start.second, safeDuration)
        }.also { ok ->
            if (ok) {
                notifyFallback("已改用 Root input tap 完成点击")
            }
        }
    }

    /** 长按：默认 600ms，与脚本 API 默认值一致 */
    fun longClick(x: Float, y: Float, durationMs: Long = 600): Boolean =
        click(x, y, durationMs)

    /** 滑动 */
    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 500): Boolean {
        if (!awaitOverlayTouchIdle()) return false
        val sx1 = clampGestureCoord(x1)
        val sy1 = clampGestureCoord(y1)
        val sx2 = clampGestureCoord(x2)
        val sy2 = clampGestureCoord(y2)
        val points = listOf(sx1 to sy1, sx2 to sy2)
        val svc = service()
        if (svc != null) {
            val path = Path().apply {
                moveTo(sx1, sy1)
                lineTo(sx2, sy2)
            }
            if (dispatch(svc, path, durationMs, points = points)) return true
            notifyFallback("手势派发失败（服务异常或超时）")
        } else {
            notifyFallback("无障碍服务不可用")
        }
        return withInjectedRegion(points) {
            InputFallback.swipe(sx1, sy1, sx2, sy2, durationMs)
        }.also { ok ->
            if (ok) notifyFallback("已改用 Root input swipe 完成滑动")
        }
    }

    /** 任意折线轨迹手势（gesture API 的底层实现），支持延迟起手 */
    fun gesture(
        durationMs: Long,
        points: List<Pair<Float, Float>>,
        startDelayMs: Long = 0
    ): Boolean {
        if (points.size < 2) return false
        if (!awaitOverlayTouchIdle()) return false
        val clamped = points.map { (px, py) -> clampGestureCoord(px) to clampGestureCoord(py) }
        val svc = service()
        if (svc != null) {
            val path = Path().apply {
                moveTo(clamped[0].first, clamped[0].second)
                clamped.drop(1).forEach { lineTo(it.first, it.second) }
            }
            if (dispatch(svc, path, durationMs, startDelayMs, clamped)) return true
            notifyFallback("手势派发失败（服务异常或超时）")
        } else {
            notifyFallback("无障碍服务不可用")
        }
        return withInjectedRegion(clamped) {
            InputFallback.gestureAsSwipe(clamped, durationMs)
        }.also { ok ->
            if (ok) notifyFallback("已改用 Root input swipe 完成（折线退化为直线）")
        }
    }

    /** 手势能力是否可用（服务已连接） */
    fun available(): Boolean = service() != null

    /**
     * 录制专用：只派发一次，等待系统完成回调，不显示特效、不自动补点。
     * 已受理后取消/超时可能已有部分触摸生效，不能再用 Root 重试造成重复操作。
     */
    fun dispatchRecorded(points: List<Pair<Float, Float>>, durationMs: Long): Boolean {
        val svc = service() ?: return false
        val normalized = normalizeStrokePoints(points)
        if (normalized.isEmpty() || durationMs !in 1..60_000) return false
        val latch = CountDownLatch(1)
        val completed = java.util.concurrent.atomic.AtomicBoolean(false)
        val expired = java.util.concurrent.atomic.AtomicBoolean(false)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        handler.post {
            if (expired.get()) { latch.countDown(); return@post }
            try {
                val path = Path().apply {
                    moveTo(normalized.first().first, normalized.first().second)
                    normalized.drop(1).forEach { lineTo(it.first, it.second) }
                }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build()
                val accepted = svc.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        completed.set(true)
                        latch.countDown()
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) { latch.countDown() }
                }, handler)
                if (!accepted) latch.countDown()
            } catch (e: Exception) {
                Log.w(TAG, "录制手势派发失败: ${e.message}")
                latch.countDown()
            }
        }
        return try {
            latch.await(durationMs + 3000, TimeUnit.MILLISECONDS) && completed.get()
        } finally {
            expired.set(true)
        }
    }

    /** 单笔手势描述（多指 gestures API 用） */
    data class Stroke(
        val durationMs: Long,
        val startDelayMs: Long,
        val points: List<Pair<Float, Float>>
    )

    /**
     * 多指并动手势：每根手指一条轨迹，同时起手。
     * 注意 Android 要求多笔的 startTime 相同，调用方需保证 startDelayMs 一致
     * （引擎侧对不一致的延迟已做统一处理）。单笔时退化为普通 gesture。
     */
    fun gestures(strokes: List<Stroke>): Boolean {
        val valid = strokes.filter { it.points.size >= 2 && it.durationMs > 0 }
        if (valid.isEmpty()) return false
        if (valid.size == 1) {
            return gesture(valid[0].durationMs, valid[0].points, valid[0].startDelayMs)
        }
        if (!awaitOverlayTouchIdle()) return false
        val svc = service() ?: return false
        val allPoints = mutableListOf<Pair<Float, Float>>()
        val builder = GestureDescription.Builder()
        for (s in valid) {
            val clamped = s.points.map { (px, py) -> clampGestureCoord(px) to clampGestureCoord(py) }
            allPoints.addAll(clamped)
            val path = Path().apply {
                moveTo(clamped[0].first, clamped[0].second)
                clamped.drop(1).forEach { lineTo(it.first, it.second) }
            }
            builder.addStroke(
                GestureDescription.StrokeDescription(path, s.startDelayMs, s.durationMs)
            )
        }
        val gesture = try {
            builder.build()
        } catch (e: Exception) {
            // 多笔 startTime 不一致等非法组合
            Log.w(TAG, "多指手势构建失败: ${e.message}")
            return false
        }
        return dispatch(svc, gesture, allPoints)
    }

    /** 取已连接的服务实例；未开启时返回 null */
    private fun service(): ScriptAccessibilityService? =
        ScriptAccessibilityService.instance

    /** 派发单笔手势并阻塞等待完成 */
    private fun dispatch(
        svc: ScriptAccessibilityService,
        path: Path,
        durationMs: Long,
        startDelayMs: Long = 0,
        points: List<Pair<Float, Float>>
    ): Boolean {
        val stroke = GestureDescription.StrokeDescription(path, startDelayMs, durationMs)
        val gesture = GestureDescription.Builder()
            .addStroke(stroke)
            .build()
        return dispatch(svc, gesture, points)
    }

    /** 记录降级原因（有回调时写运行日志，否则写 logcat） */
    private fun notifyFallback(reason: String) {
        val msg = "[增强通道] $reason"
        Log.i(TAG, msg)
        onFallback?.invoke(msg)
    }

    /** 派发已构建的手势并阻塞等待完成 */
    private fun dispatch(
        svc: ScriptAccessibilityService,
        gesture: GestureDescription,
        points: List<Pair<Float, Float>>
    ): Boolean = withInjectedRegion(points) {
        val latch = CountDownLatch(1)
        var completed = false
        val accepted = svc.dispatchGesture(
            gesture,
            object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(g: GestureDescription?) {
                    completed = true
                    latch.countDown()
                }

                override fun onCancelled(g: GestureDescription?) {
                    completed = false
                    latch.countDown()
                }
            },
            null
        )
        // dispatchGesture 返回 false 表示未受理（服务状态异常）
        if (!accepted) return@withInjectedRegion false
        val durationMs = (0 until gesture.strokeCount).maxOfOrNull {
            val stroke = gesture.getStroke(it)
            stroke.startTime + stroke.duration
        } ?: 0L
        latch.await(durationMs + TIMEOUT_SECONDS * 1000, TimeUnit.MILLISECONDS)
        completed
    }
}
