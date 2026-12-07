package com.forest.android.assistant.core.image

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 截屏前台服务：持有 MediaProjection，通过 VirtualDisplay + ImageReader 持续取帧。
 *
 * Android 14+ 要求先 startForeground(type=mediaProjection) 再获取投影，
 * 且同一次授权令牌只能使用一次（请求新投影需重新弹窗授权）。
 */
class ScreenCaptureService : Service() {

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    // 屏幕方向监听：横竖屏切换时重建虚拟屏，保证截屏方向与屏幕一致
    private var displayManager: DisplayManager? = null
    private var displayListener: DisplayManager.DisplayListener? = null
    private var rotation: Int = android.view.Surface.ROTATION_0

    private val frames = LatestFrameBuffer<Image, Bitmap> { image -> imageToBitmap(image) }

    @Volatile
    private var width = 0
    @Volatile
    private var height = 0

    /** 最近一帧的到达时间（uptimeMillis）；0 表示当前没有帧 */
    @Volatile
    private var lastFrameAt = 0L

    /** 虚拟屏是否已被系统停止；停止后只能结束本次投影会话 */
    @Volatile
    private var displayStopped = false

    /** 上次重建输出的时间，用于限制自愈频率 */
    @Volatile
    private var lastRefreshAt = 0L

    /** release() 重入保护：projection.stop() 可能再次触发 onStop */
    @Volatile
    private var releasing = false

    /** 亮屏/解锁广播接收器：部分设备息屏后虚拟屏不会自动恢复出帧 */
    @Volatile
    private var screenReceiver: BroadcastReceiver? = null

    /** 虚拟屏状态回调：暂停/恢复/停止都会影响是否还有新帧 */
    private val displayCallback = object : VirtualDisplay.Callback() {
        override fun onPaused() {
            // 主动 setSurface(null) 也会触发该回调，这里只记录状态，恢复由亮屏广播/截图侧处理
            Log.i(TAG, "虚拟屏已暂停")
        }

        override fun onResumed() {
            Log.i(TAG, "虚拟屏已恢复")
        }

        override fun onStopped() {
            displayStopped = true
            Log.w(TAG, "虚拟屏已被系统停止")
            // 停止的虚拟屏不能再用 resize/setSurface 恢复，只能结束本次投影会话
            handler?.post { invalidateSession("虚拟屏已被系统停止") }
        }
    }

    companion object {
        private const val TAG = "ScriptJs"
        private const val CHANNEL_ID = "screen_capture"
        private const val FRESH_DELAY_MS = 150L
        private const val NOTIFICATION_ID = 1001

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        @Volatile
        private var instance: ScreenCaptureService? = null

        @Volatile
        private var ready = false

        /** 投影就绪时刻：建立瞬间的首帧可能仍是授权弹窗画面，需按时间过滤 */
        @Volatile
        private var readyAtMillis = 0L

        /** 当前投影帧尺寸；未就绪返回 null，供调用方校验是否全屏共享 */
        fun frameSize(): Pair<Int, Int>? = instance?.let { service ->
            val w = service.width
            val h = service.height
            if (w > 0 && h > 0) w to h else null
        }

        @Volatile
        private var readyLatch: CountDownLatch? = null

        /** 投影是否已就绪（可截屏） */
        fun isReady(): Boolean = ready

        /** 最近一帧截图；未就绪返回 null */
        fun latestFrame(): Bitmap? = instance?.readFrame()

        /** 已刷新过的帧（跳过投影建立瞬间的初始帧）；脚本侧优先使用 */
        fun freshFrame(): Bitmap? = instance?.readFrame(readyAtMillis + FRESH_DELAY_MS)

        /** 录制隐藏悬浮层后仅接受新帧，禁止返回含录制控件的缓存截图。 */
        fun frameAfter(uptimeMs: Long): Bitmap? =
            instance?.readFrame(maxOf(uptimeMs, readyAtMillis + FRESH_DELAY_MS))

        /** 等待时间戳晚于 [uptimeMs] 的新帧到达；超时或投影未就绪返回 false。 */
        fun awaitFrameAfter(uptimeMs: Long, timeoutMs: Long): Boolean =
            instance?.awaitFrame(maxOf(uptimeMs, readyAtMillis + FRESH_DELAY_MS), timeoutMs) ?: false

        /** 最近一帧的到达时间（uptimeMillis）；0 表示当前没有帧 */
        fun lastFrameUptime(): Long = instance?.lastFrameAt ?: 0L

        /** 最近一帧的帧龄（毫秒）；没有帧时返回 Long.MAX_VALUE */
        fun frameAgeMs(): Long {
            val at = lastFrameUptime()
            if (at <= 0L) return Long.MAX_VALUE
            return (android.os.SystemClock.uptimeMillis() - at).coerceAtLeast(0L)
        }

        /**
         * 重新挂载输出 surface：用于截图等待新帧超时或长时间空闲后的自愈。
         * 返回 true 表示已执行重建（不代表一定等到了新帧）。
         */
        fun refreshSurface(): Boolean {
            val service = instance ?: return false
            val h = service.handler ?: return false
            // 主线程不能阻塞等待重建完成，直接放弃自愈，避免 ANR
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return false
            val now = android.os.SystemClock.uptimeMillis()
            // 同一秒内不重复重建，避免脚本轮询时反复重建输出
            if (now - service.lastRefreshAt < 1000L) return false
            val latch = CountDownLatch(1)
            val done = AtomicBoolean(false)
            h.post {
                try {
                    service.rebuildDisplay(force = true)
                    done.set(true)
                } finally {
                    latch.countDown()
                }
            }
            return try {
                latch.await(1, TimeUnit.SECONDS) && done.get()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
        }

        /**
         * 只裁出指定区域的新帧：直接从 ImageReader 原始帧按行取像素，
         * 不再生成整屏 Bitmap。返回 null 表示没有可用新帧或需要调用方回退整屏路径。
         */
        fun captureRegion(rect: Rect, afterUptimeMs: Long, timeoutMs: Long): Bitmap? =
            instance?.cropRegion(rect, maxOf(afterUptimeMs, readyAtMillis + FRESH_DELAY_MS), timeoutMs)

        /** 启动前台服务并用授权结果建立投影，阻塞等待就绪 */
        fun startAndAwait(context: Context, resultCode: Int, data: Intent, timeoutMs: Long): Boolean {
            if (ready) return true
            val latch = CountDownLatch(1)
            readyLatch = latch
            ready = false
            val intent = Intent(context, ScreenCaptureService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            return try {
                ContextCompat.startForegroundService(context, intent)
                latch.await(timeoutMs, TimeUnit.MILLISECONDS) && ready
            } catch (e: Exception) {
                Log.w(TAG, "启动截屏服务失败: ${e.message}")
                false
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, ScreenCaptureService::class.java))
            } catch (_: Exception) {
            }
        }

        private fun signalReady(ok: Boolean) {
            ready = ok
            readyLatch?.countDown()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 必须先进入前台（Android 14+ 获取投影的前置条件）
        startForegroundCompat()

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        @Suppress("DEPRECATION")
        val data: Intent? = intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        if (data == null) {
            Log.w(TAG, "截屏服务缺少授权数据")
            signalReady(false)
            stopSelf()
            return START_NOT_STICKY
        }
        setupProjection(resultCode, data)
        return START_NOT_STICKY
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        // Android 8.0+ 才有通知渠道，低版本走 NotificationCompat 的兼容路径
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "雕雕助手",
                    NotificationManager.IMPORTANCE_LOW
                ).apply { description = "自动化脚本识别界面时使用屏幕截图" }
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("雕雕助手")
            .setContentText("正在为自动化脚本提供屏幕截图")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        // 前台服务类型仅 Android 10+ 有意义，低版本由 ServiceCompat 忽略
        val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (e: Exception) {
            Log.w(TAG, "startForeground 失败: ${e.message}")
        }
    }

    /** 读取当前屏幕尺寸（随方向变化：竖屏 1260x2844，横屏 2844x1260） */
    private fun readScreenSize(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = getSystemService(android.view.WindowManager::class.java)
            val bounds = wm.currentWindowMetrics.bounds
            Pair(bounds.width(), bounds.height())
        } else {
            @Suppress("DEPRECATION")
            val dm = resources.displayMetrics
            Pair(dm.widthPixels, dm.heightPixels)
        }

    private fun setupProjection(resultCode: Int, data: Intent) {
        try {
            val size = readScreenSize()
            width = size.first
            height = size.second

            val mpm = getSystemService(MediaProjectionManager::class.java)
            val mp = mpm.getMediaProjection(resultCode, data)
            if (mp == null) {
                Log.w(TAG, "获取 MediaProjection 失败")
                signalReady(false)
                stopSelf()
                return
            }
            projection = mp

            val ht = HandlerThread("screen-capture").apply { start() }
            thread = ht
            val h = Handler(ht.looper)
            handler = h

            // Android 14+ 要求 createVirtualDisplay 之前注册回调
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    Log.i(TAG, "MediaProjection 已停止")
                    invalidateSession("MediaProjection 已停止")
                }
            }, h)

            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
            imageReader = reader
            reader.setOnImageAvailableListener({ r -> consumeLatest(r) }, h)

            virtualDisplay = mp.createVirtualDisplay(
                "script-capture",
                width,
                height,
                resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                displayCallback,
                h
            )
            instance = this
            readyAtMillis = android.os.SystemClock.uptimeMillis()
            lastFrameAt = 0L
            displayStopped = false

            // 记录建屏时的屏幕方向，并监听旋转：横屏游戏等场景下方向变化时重建虚拟屏，
            // 否则截屏 buffer 固定为授权时的方向，画面被旋转 90°，找图匹配不上、点击坐标也不对。
            // 必须先注册监听（其中初始化 displayManager）再读取方向，否则 rotation 恒为 0。
            registerRotationListener(h)
            rotation = displayManager?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation
                ?: android.view.Surface.ROTATION_0
            registerScreenReceiver()

            signalReady(true)
            Log.i(TAG, "截屏服务就绪: ${width}x$height rotation=$rotation")
        } catch (e: Exception) {
            Log.w(TAG, "建立投影失败: ${e.message}")
            signalReady(false)
            stopSelf()
        }
    }

    /** 注册屏幕方向监听（回调跑在截屏线程，与取帧串行，避免竞争） */
    private fun registerRotationListener(h: Handler) {
        val dm = getSystemService(DisplayManager::class.java)
        displayManager = dm
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != android.view.Display.DEFAULT_DISPLAY) return
                val newRotation = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation ?: return
                if (newRotation != rotation) {
                    h.post { rebuildDisplay() }
                    return
                }
                // 分辨率/尺寸变化（分屏、折叠屏、显示大小调整）没有旋转变化，也要重建输出
                val size = readScreenSize()
                if (size.first != width || size.second != height) h.post { rebuildDisplay(force = true) }
            }
        }
        displayListener = listener
        dm.registerDisplayListener(listener, h)
    }

    /** 动态注册亮屏/解锁广播：部分设备息屏后虚拟屏不会自动恢复出帧，需要主动重挂 surface。 */
    private fun registerScreenReceiver() {
        if (screenReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                        Log.i(TAG, "屏幕已点亮，重新挂载截屏输出")
                        handler?.post { rebuildDisplay(force = true) }
                    }
                }
            }
        }
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            screenReceiver = receiver
        } catch (e: Exception) {
            Log.w(TAG, "注册亮屏广播失败: ${e.message}")
        }
    }

    /**
     * 屏幕方向/尺寸变化或 surface 停帧后重建输出：
     * 先 detach 旧 surface 再关闭旧 ImageReader，然后按新尺寸创建 reader，
     * 通过 [VirtualDisplay.resize] + [VirtualDisplay.setSurface] 重新挂载。
     *
     * Android 14+ 同一个 MediaProjection 只允许调用一次 createVirtualDisplay，
     * 因此这里不能再新建虚拟屏；resize + setSurface 既能适配方向，也能救活停帧的管线。
     */
    private fun rebuildDisplay(force: Boolean = false) {
        val display = virtualDisplay ?: return
        if (displayStopped) {
            invalidateSession("虚拟屏已停止")
            return
        }
        val newRotation = displayManager?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.rotation
            ?: rotation
        if (!force && newRotation == rotation) return
        rotation = newRotation
        lastRefreshAt = android.os.SystemClock.uptimeMillis()
        try {
            val size = readScreenSize()
            // 关键顺序：先摘 surface，再关 ImageReader。反过来会让生产者的 BufferQueue 卡死，
            // 之后 onImageAvailable 不再触发（Android 14+ 旋转后尤其明显）。
            display.setSurface(null)
            synchronized(frames) {
                frames.clear()
                imageReader?.setOnImageAvailableListener(null, null)
                imageReader?.close()
                imageReader = null
                lastFrameAt = 0L
                readyAtMillis = android.os.SystemClock.uptimeMillis()
            }
            width = size.first
            height = size.second
            val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
            imageReader = reader
            reader.setOnImageAvailableListener({ r -> consumeLatest(r) }, handler)
            display.resize(width, height, resources.displayMetrics.densityDpi)
            display.setSurface(reader.surface)
            Log.i(TAG, "截屏输出已重建: ${width}x$height rotation=$rotation")
        } catch (e: Exception) {
            Log.w(TAG, "重建截屏输出失败: ${e.message}")
            invalidateSession("重建截屏输出失败")
        }
    }

    /** 持有最新原始帧，不在屏幕刷新时分配 Bitmap。maxImages=3 给 acquireLatestImage 留两个空位。 */
    private fun consumeLatest(reader: ImageReader) = synchronized(frames) {
        if (reader !== imageReader) return@synchronized
        try {
            val image = reader.acquireLatestImage() ?: return@synchronized
            val now = android.os.SystemClock.uptimeMillis()
            lastFrameAt = now
            frames.replace(image, now)
        } catch (e: Exception) {
            Log.w(TAG, "取帧失败: ${e.message}")
        }
    }

    private fun readFrame(afterExclusive: Long = Long.MIN_VALUE): Bitmap? = try {
        frames.read(afterExclusive)
    } catch (e: Exception) {
        Log.w(TAG, "转换截图失败: ${e.message}")
        null
    }

    /** 等到时间戳晚于 [afterExclusive] 的新帧（事件驱动，帧到达立即唤醒） */
    private fun awaitFrame(afterExclusive: Long, timeoutMs: Long): Boolean =
        frames.await(afterExclusive, timeoutMs)

    /** 等待新帧后从原始帧裁出 [rect]；只取需要的区域，避免整屏 Bitmap 分配 */
    private fun cropRegion(rect: Rect, afterExclusive: Long, timeoutMs: Long): Bitmap? {
        if (!awaitFrame(afterExclusive, timeoutMs)) return null
        // 只在持锁期间读像素，Bitmap 分配放到锁外，减少对取帧线程的阻塞
        val cropped = frames.useSource(afterExclusive) { image -> readRegion(image, rect) } ?: return null
        return Bitmap.createBitmap(cropped.pixels, cropped.width, cropped.height, Bitmap.Config.ARGB_8888)
    }

    /** 区域像素缓冲：读取在锁内完成，Bitmap 创建放到锁外 */
    private class Cropped(val width: Int, val height: Int, val pixels: IntArray)

    /**
     * 把原始帧的目标区域读成 ARGB 像素。
     * 行跳距可能大于有效宽度，按 rowStride 定位；像素格式不符时返回 null 交给整屏回退。
     */
    private fun readRegion(image: Image, rect: Rect): Cropped? {
        val plane = image.planes.firstOrNull() ?: return null
        // 本实现只支持 RGBA_8888；其他格式回退到整屏转换
        if (plane.pixelStride != 4) return null
        val left = rect.left.coerceIn(0, image.width - 1)
        val top = rect.top.coerceIn(0, image.height - 1)
        val right = rect.right.coerceIn(left + 1, image.width)
        val bottom = rect.bottom.coerceIn(top + 1, image.height)
        val w = right - left
        val h = bottom - top
        val buffer = plane.buffer
        // 容量不足说明跳距与尺寸不匹配，交给整屏回退
        if (buffer.capacity() < plane.rowStride.toLong() * image.height) return null
        val pixels = IntArray(w * h)
        var index = 0
        for (row in 0 until h) {
            var offset = (top + row) * plane.rowStride + left * plane.pixelStride
            for (col in 0 until w) {
                // 按字节取通道：RGBA_8888 在内存中固定是 R,G,B,A，与 ByteBuffer 字节序无关
                pixels[index++] = rgbaToArgb(
                    buffer.get(offset).toInt() and 0xFF,
                    buffer.get(offset + 1).toInt() and 0xFF,
                    buffer.get(offset + 2).toInt() and 0xFF,
                    buffer.get(offset + 3).toInt() and 0xFF
                )
                offset += plane.pixelStride
            }
        }
        return Cropped(w, h, pixels)
    }

    /** 只在消费者请求时转换，同一原始帧重复读取复用结果；结果由消费者持有。 */
    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val width = image.width
        val height = image.height
        val paddedWidth = plane.rowStride / plane.pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        try {
            padded.copyPixelsFromBuffer(plane.buffer)
            if (paddedWidth == width) return padded
            return Bitmap.createBitmap(padded, 0, 0, width, height).also { padded.recycle() }
        } catch (e: Exception) {
            padded.recycle()
            throw e
        }
    }

    /** 投影/虚拟屏已失效：释放资源并通知等待方，下次截图会重新申请授权。 */
    private fun invalidateSession(reason: String) {
        Log.w(TAG, "截屏会话失效：$reason")
        release()
        signalReady(false)
        stopSelf()
    }

    private fun release() {
        // 防止 projection.stop() 再次触发 onStop 造成递归
        if (releasing) return
        releasing = true
        try {
            // 注销屏幕方向与亮屏监听，避免持有已销毁服务的引用
            try {
                displayListener?.let { displayManager?.unregisterDisplayListener(it) }
            } catch (_: Exception) {
            }
            displayListener = null
            displayManager = null
            try {
                screenReceiver?.let { unregisterReceiver(it) }
            } catch (_: Exception) {
            }
            screenReceiver = null
            try {
                virtualDisplay?.release()
            } catch (_: Exception) {
            }
            try {
                synchronized(frames) {
                    frames.clear()
                    imageReader?.close()
                    imageReader = null
                }
            } catch (_: Exception) {
            }
            try {
                projection?.stop()
            } catch (_: Exception) {
            }
            virtualDisplay = null
            imageReader = null
            projection = null
            instance = null
            ready = false
            readyAtMillis = 0
            lastFrameAt = 0L
            displayStopped = false
            thread?.quitSafely()
            thread = null
            handler = null
        } finally {
            releasing = false
        }
    }

    override fun onDestroy() {
        release()
        signalReady(false)
        super.onDestroy()
    }
}

/**
 * RGBA 四个通道合成 ARGB int（[Bitmap.createBitmap] 的像素格式要求 ARGB）。
 * 只参与录制模板的裁切，不修改截图原始数据。
 */
internal fun rgbaToArgb(r: Int, g: Int, b: Int, a: Int): Int =
    (a shl 24) or (r shl 16) or (g shl 8) or b
