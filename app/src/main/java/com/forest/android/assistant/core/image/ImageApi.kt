package com.forest.android.assistant.core.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import com.forest.android.assistant.core.ocr.OcrApi
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import com.forest.android.assistant.core.image.TemplateMatcher.Gray

/**
 * 图像能力：模板匹配/找色（截屏取帧见 [ScreenCapture]）。
 *
 * 匹配算法：灰度化 + 归一化互相关（NCC），由粗到细多级搜索：
 * 1. 粗搜：模板缩到约 12px，滑动打分，用原始数组堆选择邻近去重后的候选；
 * 2. 精搜：逐级缩小定位范围，最终以原分辨率 NCC 判分，再过滤和聚合命中。
 * 纯 Kotlin 实现，避免引入 OpenCV（AAR 117MB，APK 会涨到 80MB+）；后续需要多尺度/复杂找色时可替换实现。
 * 对应脚本 API 见 docs/README.md 第 5.4 节。
 */
object ImageApi {

    data class Point(val x: Int, val y: Int)

    /** 匹配日志钩子：命中为 D（调试）、未命中为 W（警告）；引擎运行期注入 */
    @Volatile
    var debugLogger: ((Char, String) -> Unit)? = null

    @Volatile
    var cancellationCheck: (() -> Unit)? = null

    // —— JS 侧 Image 句柄：自增 id → Bitmap，避免把 Bitmap 暴露给 JS 引擎 ——
    private val images = ConcurrentHashMap<Int, Bitmap>()
    // 图片来源名称（文件名 / "屏幕截图"）：仅在调试日志中标识模板路径，不参与匹配
    private val imageNames = ConcurrentHashMap<Int, String>()
    private val templates = TemplateCache()
    private val screenGrays = ScreenGrayCache()
    private val nextId = AtomicInteger(1)
    // 截屏句柄对应的帧到达时间（uptimeMillis）：找图未命中时用于判断这张截图是否已过期
    private val imageFrameAt = ConcurrentHashMap<Int, Long>()

    /**
     * 最近一帧截屏的弱引用缓存映射（使用负数 cacheId 与正数图片句柄隔离）：
     * 轮询找图在静态页面上重复拿到同一张投影 Bitmap 时，即使上一轮已调用 releaseImage(shot)，
     * 下一轮仍可直接命中轮廓与金字塔缓存；一旦到达新帧或结束运行立即淘汰，不强持有 Bitmap。
     */
    private class LastScreenCache(
        val bitmapRef: WeakReference<Bitmap>,
        val generationId: Int,
        val cacheId: Int
    )

    private var lastScreenCache: LastScreenCache? = null
    private val nextScreenCacheId = AtomicInteger(-1)

    /** 近中心找图最多保留的命中候选数，避免为了“全部命中”把精搜候选放大到影响性能 */
    private const val NEAR_CENTER_CANDIDATES = 64
    /** 分条读取像素的行数：减少逐行 JNI 调用开销，同时将临时缓冲控制在 L2 缓存内（~330KB） */
    private const val STRIP_ROWS = 64

    /**
     * 存入图片句柄；[name] 用于日志中显示来源（文件名或“屏幕截图”）。
     * [frameAt] 为该截图对应的帧到达时间（uptimeMillis），普通图片传 0。
     */
    fun storeImage(bitmap: Bitmap, name: String = "截图", frameAt: Long = 0L): Int =
        nextId.getAndIncrement().also {
            if (name == "屏幕截图") {
                synchronized(templates) {
                    val prev = lastScreenCache
                    if (prev != null &&
                        (prev.bitmapRef.get() !== bitmap || prev.generationId != bitmap.generationId)
                    ) {
                        screenGrays.removeImage(prev.cacheId)
                        lastScreenCache = null
                    }
                }
            }
            images[it] = bitmap
            imageNames[it] = name
            if (frameAt > 0L) imageFrameAt[it] = frameAt
        }

    fun image(id: Int?): Bitmap? = id?.let { images[it] }

    /** 图片句柄的来源名称（文件名），未登记时返回 null */
    fun imageName(id: Int): String? = imageNames[id]

    fun releaseImage(id: Int) {
        synchronized(templates) {
            images.remove(id)
            imageNames.remove(id)
            templates.remove(id)
            screenGrays.removeImage(id)
            imageFrameAt.remove(id)
        }
    }

    fun clearImages() {
        synchronized(templates) {
            images.clear()
            imageNames.clear()
            templates.clear()
            screenGrays.clear()
            imageFrameAt.clear()
            lastScreenCache = null
        }
    }

    /**
     * 内存紧张时清空可重建的找图缓存（模板金字塔、屏幕灰度与倍率层）。
     * 不释放正在使用的图片句柄，避免脚本持有的截图/模板突然失效。
     */
    fun trimMemory() {
        synchronized(templates) {
            templates.clear()
            screenGrays.clear()
            lastScreenCache = null
        }
    }

    /** 该句柄是否来自 captureScreen（用于找图失败后判断能否重取一帧重试） */
    fun isScreenCapture(id: Int): Boolean = imageNames[id] == "屏幕截图"

    /** 截屏句柄对应的帧到达时间；非截屏句柄或未记录时返回 null */
    fun frameTimestamp(id: Int): Long? = imageFrameAt[id]

    /** 当前会话持有的图片句柄数量（用于泄漏诊断，不参与业务逻辑） */
    fun imageCount(): Int = images.size

    /** 当前会话持有的图片像素总字节数（用于 OOM 预警） */
    fun imageBytes(): Long {
        var total = 0L
        for (bitmap in images.values) {
            if (!bitmap.isRecycled) total += bitmap.allocationByteCount.toLong()
        }
        return total
    }

    // ==================== 文件读写 ====================

    /** 读图（相对路径基于脚本目录解析）；记录文件名，便于日志定位模板 */
    fun read(path: String, scriptDir: File, restrictToTask: Boolean = false): Int? {
        val f = resolve(path, scriptDir, restrictToTask) ?: return null
        if (!f.isFile) return null
        val bmp = BitmapFactory.decodeFile(f.absolutePath) ?: return null
        return storeImage(bmp, f.name)
    }

    /** 保存图片；format 支持 png/jpg（默认按扩展名，quality 默认 100） */
    fun save(
        imageId: Int,
        path: String,
        scriptDir: File,
        format: String? = null,
        quality: Int = 100,
        restrictToTask: Boolean = false
    ): Boolean {
        val bmp = image(imageId) ?: return false
        val f = resolve(path, scriptDir, restrictToTask) ?: return false
        if (restrictToTask && f.extension.lowercase() !in setOf("png", "jpg", "jpeg", "webp")) return false
        f.parentFile?.mkdirs()
        val fmt = format?.lowercase()
            ?: if (f.extension.equals("jpg", true) || f.extension.equals("jpeg", true)) "jpg" else "png"
        return try {
            FileOutputStream(f).use { out ->
                val compress = if (fmt == "jpg") Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
                bmp.compress(compress, quality.coerceIn(1, 100), out)
            }
        } catch (e: Exception) {
            false
        }
    }

    /** 裁剪，返回新的 Image 句柄 */
    fun clip(imageId: Int, x: Int, y: Int, w: Int, h: Int): Int? {
        val bmp = image(imageId) ?: return null
        val cx = x.coerceIn(0, max(0, bmp.width - 1))
        val cy = y.coerceIn(0, max(0, bmp.height - 1))
        val cw = w.coerceIn(1, bmp.width - cx)
        val ch = h.coerceIn(1, bmp.height - cy)
        return try {
            storeImage(Bitmap.createBitmap(bmp, cx, cy, cw, ch))
        } catch (e: Exception) {
            null
        }
    }

    /** 按实际像素缩放图片，返回由调用方持有的新句柄。 */
    fun resize(imageId: Int, width: Int, height: Int, filter: Boolean = true): Int? {
        val source = image(imageId) ?: return null
        if (width <= 0 || height <= 0 || width > 8192 || height > 8192) return null
        return try {
            val scaled = Bitmap.createScaledBitmap(source, width, height, filter)
            val output = if (scaled === source) {
                source.copy(source.config ?: Bitmap.Config.ARGB_8888, true) ?: return null
            } else {
                scaled
            }
            storeImage(output)
        } catch (_: Exception) {
            null
        }
    }

    /** 取像素色值（ARGB int），越界返回 null */
    fun pixel(imageId: Int, x: Int, y: Int): Int? {
        val bmp = image(imageId) ?: return null
        if (x < 0 || y < 0 || x >= bmp.width || y >= bmp.height) return null
        return bmp.getPixel(x, y)
    }

    fun width(imageId: Int): Int = image(imageId)?.width ?: 0

    fun height(imageId: Int): Int = image(imageId)?.height ?: 0

    // ==================== 找色 ====================

    /**
     * 区域内找色：逐像素比较，各通道色差 ≤ threshold 视为命中，返回首个命中点。
     * region 为 [x, y, w, h]（w/h ≤ 0 表示延伸到边界）。
     */
    fun findColor(
        imageId: Int,
        color: Int,
        threshold: Int = 16,
        region: IntArray? = null
    ): Point? {
        val bmp = image(imageId) ?: return null
        val r = clampRegion(region, bmp.width, bmp.height) ?: return null
        // 按 64 行分条读取待搜索区域，大幅减少逐行 JNI getPixels 调用，保持逐行、从左到右命中顺序。
        val rowWidth = r.width()
        val stripHeight = min(STRIP_ROWS, r.height())
        val strip = IntArray(rowWidth * stripHeight)
        var stripTop = r.top
        while (stripTop < r.bottom) {
            val count = min(stripHeight, r.bottom - stripTop)
            bmp.getPixels(strip, 0, rowWidth, r.left, stripTop, rowWidth, count)
            for (dy in 0 until count) {
                ColorMatcher.firstMatch(
                    row = strip,
                    left = r.left,
                    color = color,
                    threshold = threshold,
                    offset = dy * rowWidth,
                    length = rowWidth
                )?.let { return Point(it, stripTop + dy) }
            }
            stripTop += count
        }
        return null
    }

    /** 多点找色：先命中首色，再逐点校验相对偏移颜色（找图的轻量替代） */
    fun findMultiColors(
        imageId: Int,
        firstColor: Int,
        offsets: List<IntArray>,
        threshold: Int = 16,
        region: IntArray? = null
    ): Point? {
        val bmp = image(imageId) ?: return null
        val r = clampRegion(region, bmp.width, bmp.height) ?: return null
        // 与单点找色一致，按分条复制搜索区域；偏移点仍按原逻辑校验整张图片范围。
        val rowWidth = r.width()
        val stripHeight = min(STRIP_ROWS, r.height())
        val strip = IntArray(rowWidth * stripHeight)
        val offsetPlan = ColorOffsetPlan.create(
            offsets, r.left, r.top, r.right, r.bottom, bmp.width, bmp.height
        )
        val offsetPixels = offsetPlan?.let { IntArray(it.width * it.height) }
        fun matchAt(x: Int, y: Int, color: Int): Boolean {
            if (x < 0 || y < 0 || x >= bmp.width || y >= bmp.height) return false
            val c = bmp.getPixel(x, y)
            return ColorMatcher.matches(c, color, threshold)
        }
        var stripTop = r.top
        while (stripTop < r.bottom) {
            val count = min(stripHeight, r.bottom - stripTop)
            bmp.getPixels(strip, 0, rowWidth, r.left, stripTop, rowWidth, count)
            for (dy in 0 until count) {
                val y = stripTop + dy
                // 首色按原顺序扫描；只有首色命中后才校验偏移点。
                ColorMatcher.firstMatch(
                    row = strip,
                    left = r.left,
                    color = firstColor,
                    threshold = threshold,
                    offset = dy * rowWidth,
                    length = rowWidth
                ) { x ->
                    if (offsetPlan == null || offsetPixels == null) {
                        offsets.all { it.size >= 3 && matchAt(x + it[0], y + it[1], it[2]) }
                    } else {
                        // 先按原逻辑检查所有偏移点的整图边界，避免批量读取改变越界语义。
                        val inBounds = offsets.all { offset ->
                            val ox = x + offset[0]
                            val oy = y + offset[1]
                            ox >= 0 && oy >= 0 && ox < bmp.width && oy < bmp.height
                        }
                        if (!inBounds) return@firstMatch false
                        val left = x + offsetPlan.leftOffset
                        val top = y + offsetPlan.topOffset
                        bmp.getPixels(
                            offsetPixels, 0, offsetPlan.width, left, top,
                            offsetPlan.width, offsetPlan.height
                        )
                        offsets.all { offset ->
                            ColorMatcher.matches(
                                offsetPixels[offsetPlan.index(offset[0], offset[1])], offset[2], threshold
                            )
                        }
                    }
                }?.let { return Point(it, y) }
            }
            stripTop += count
        }
        return null
    }

    // ==================== 找图（模板匹配） ====================

    /** 命中结果：x/y 为模板中心坐标，score 为相似度 */
    data class Match(val x: Int, val y: Int, val score: Double, val width: Int = 0, val height: Int = 0)

    /** 找图：返回匹配中心点 */
    fun findImage(
        imageId: Int,
        tplId: Int,
        threshold: Double = 0.9,
        region: IntArray? = null,
        scales: List<Double> = listOf(1.0)
    ): Point? = findMatches(imageId, tplId, threshold, region, 1, scales).firstOrNull()?.let { Point(it.x, it.y) }

    /**
     * 找图：多个命中达到阈值时，不按分数排序，返回离大图中心最近的一个。
     * 距离相同优先分数更高者；无匹配或参数无效时返回 null。
     */
    fun findImageNearCenter(
        imageId: Int,
        tplId: Int,
        threshold: Double = 0.9,
        region: IntArray? = null,
        scales: List<Double> = listOf(1.0)
    ): Point? {
        val screen = image(imageId) ?: return null
        // 先拿到足够多的命中再按距离挑选；不能直接让内核按分数截断。
        val matches = findMatches(
            imageId, tplId, threshold, region,
            max = NEAR_CENTER_CANDIDATES,
            scales = scales,
            coarseLimit = NEAR_CENTER_CANDIDATES
        )
        if (matches.isEmpty()) return null
        val best = closestToCenter(matches, screen.width / 2, screen.height / 2) ?: return null
        // 多命中时额外记录最终选择，便于对照 findImage 的最高分结果
        if (matches.size > 1) {
            debugLogger?.invoke('D',
                "近中心找图 共${matches.size}个命中，选择(${best.x},${best.y})=${"%.3f".format(best.score)}")
        }
        return Point(best.x, best.y)
    }

    /** 从命中列表中选出离指定中心最近的一个；距离相同取分数更高者。 */
    internal fun closestToCenter(matches: List<Match>, centerX: Int, centerY: Int): Match? =
        matches.minWithOrNull(
            compareBy<Match> {
                val dx = it.x - centerX
                val dy = it.y - centerY
                dx * dx + dy * dy
            }.thenByDescending { it.score }.thenBy { it.y }.thenBy { it.x }
        )

    /** 全部匹配位置（相邻命中已聚合），按从左到右、从上到下排序 */
    fun findAllImages(
        imageId: Int,
        tplId: Int,
        threshold: Double = 0.9,
        region: IntArray? = null,
        max: Int = 5,
        scales: List<Double> = listOf(1.0)
    ): List<Point> = findMatches(imageId, tplId, threshold, region, max, scales).map { Point(it.x, it.y) }

    /** 找图完整结果，含分数和模板边界，便于脚本按分数排序或输出调试信息。 */
    fun findImageDetails(
        imageId: Int,
        tplId: Int,
        threshold: Double = 0.9,
        region: IntArray? = null,
        max: Int = 5,
        scales: List<Double> = listOf(1.0)
    ): List<Match> = findMatches(imageId, tplId, threshold, region, max, scales)

    /** 模板是否出现在图中 */
    fun existsImage(
        imageId: Int,
        tplId: Int,
        threshold: Double = 0.9,
        region: IntArray? = null,
        scales: List<Double> = listOf(1.0)
    ): Boolean = findMatches(imageId, tplId, threshold, region, 1, scales).isNotEmpty()

    /** 图文联合匹配结果：匹配中心 + 匹配矩形 + 图内识别文字与逐条文本 */
    data class MatchWithText(
        val x: Int,
        val y: Int,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val text: String,
        val items: List<OcrApi.Item>
    )

    /**
     * 找图并对匹配到的区域做 OCR：适合「卡片样式固定 + 图内文字变化」的场景，
     * 例如匹配商品卡片后读取其中的价格文字。
     * @param padding OCR 区域向四周扩展的像素（默认 0），避免边缘文字被裁
     */
    fun findImageWithText(
        imageId: Int,
        tplId: Int,
        threshold: Double = 0.9,
        region: IntArray? = null,
        padding: Int = 0,
        scales: List<Double> = listOf(1.0)
    ): MatchWithText? {
        val screen = image(imageId) ?: return null
        val tpl = image(tplId) ?: return null
        val best = findMatches(imageId, tplId, threshold, region, 1, scales).firstOrNull() ?: return null

        // 匹配矩形 = 中心 ± 模板一半，再按 padding 外扩并裁剪到图片范围
        val pad = padding.coerceIn(0, 200)
        val matchWidth = best.width.takeIf { it > 0 } ?: tpl.width
        val matchHeight = best.height.takeIf { it > 0 } ?: tpl.height
        val left = (best.x - matchWidth / 2 - pad).coerceAtLeast(0)
        val top = (best.y - matchHeight / 2 - pad).coerceAtLeast(0)
        val right = (best.x - matchWidth / 2 + matchWidth + pad).coerceAtMost(screen.width)
        val bottom = (best.y - matchHeight / 2 + matchHeight + pad).coerceAtMost(screen.height)
        if (right - left <= 0 || bottom - top <= 0) return null

        val items = OcrApi.recognize(screen, intArrayOf(left, top, right - left, bottom - top))
        return MatchWithText(
            x = best.x,
            y = best.y,
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            text = items.joinToString("\n") { it.text },
            items = items
        )
    }

    // ==================== 双模板同行校验 ====================

    /** 单个模板的匹配框；[x]/[y] 为中心，四边为模板在画面中的实际范围 */
    data class MatchRect(
        val x: Int,
        val y: Int,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )

    /**
     * 双模板匹配结果：
     * - [sameRow] 为按容差判定的同行结论；
     * - [midX]/[midY] 为两个匹配中心的中点，即“两个模板之间的坐标”；
     * - [ax]/[ay]/[bx]/[by] 等为扁平化字段，便于跨桥接传递。
     */
    data class PairMatch(
        val sameRow: Boolean,
        val rowDelta: Int,
        val tolerance: Int,
        val midX: Int,
        val midY: Int,
        val dx: Int,
        val dy: Int,
        val a: MatchRect,
        val b: MatchRect
    )

    /**
     * 查找两个模板并校验是否在同一行，返回两者中心的中点。
     *
     * 性能：A 先全屏（或指定区域）搜索；B 优先在 A 所在的行带内搜索，
     * 带高为 `hB + 2*tolerance`，找不到时回退一次全屏搜索，
     * 以保证“找到了但不同行”仍能返回 sameRow=false。
     *
     * @param region [x, y, w, h]，两个模板共用
     * @param rowTolerance 同行容差像素；<= 0 时按模板高度自动计算
     */
    fun findImagePair(
        imageId: Int,
        tplAId: Int,
        tplBId: Int,
        thresholdA: Double = 0.9,
        thresholdB: Double = 0.9,
        region: IntArray? = null,
        rowTolerance: Int = 0,
        scales: List<Double> = listOf(1.0)
    ): PairMatch? {
        val tplA = image(tplAId) ?: return null
        val tplB = image(tplBId) ?: return null

        // 同一模板：取画面中按 X 排序的前两个“互不重叠”的位置（两个外观相同的控件）
        // 注意：调用方即使传同一路径，也可能解析成两个不同句柄，
        // 因此除 id 相等外还要比较图像内容是否同一份来源。
        if (tplAId == tplBId || isSameSource(tplAId, tplBId)) {
            // max 取 4 是为了在聚合后仍有足够候选可筛选；模板较大时相邻命中会被聚合掉
            val hits = findMatches(imageId, tplAId, thresholdA, region, 4, scales)
            val distinct = distinctScaledPositions(hits)
            if (distinct.size < 2) return null
            val sorted = distinct.sortedBy { it.x }
            return buildPair(sorted[0], sorted[1], tplA, tplB, rowTolerance)
        }

        val a = findMatches(imageId, tplAId, thresholdA, region, 1, scales).firstOrNull() ?: return null

        // 自动容差：小控件用更严格的尺子
        // 行带须覆盖 B 的所有倍率；最终同行容差由实际命中的 A、B 尺寸计算。
        val largestBHeight = max(1, kotlin.math.round(tplB.height * (scales.maxOrNull() ?: 1.0)).toInt())
        val bandTolerance = resolveTolerance(rowTolerance, a.height, largestBHeight)
        // B 优先在 A 的行带内搜索；带宽覆盖容差与自身高度
        val band = rowBandOf(region, a, largestBHeight,
            bandTolerance, imageWidth(imageId), imageHeight(imageId))
        val b = (band?.let {
            findMatches(imageId, tplBId, thresholdB, it, 1, scales).firstOrNull()
        }) ?: findMatches(imageId, tplBId, thresholdB, region, 1, scales).firstOrNull() ?: return null

        return buildPair(a, b, tplA, tplB, rowTolerance)
    }

    /** 同行容差：显式值优先，否则取较小模板高度的 30%，最少 4px */
    internal fun resolveTolerance(requested: Int, heightA: Int, heightB: Int): Int =
        if (requested > 0) requested else max(4, roundToInt(min(heightA, heightB) * 0.3))

    /** 同行判定：中心 Y 差值不超过容差即为同一行（边界值算同行） */
    internal fun isSameRow(rowDelta: Int, tolerance: Int): Boolean = rowDelta <= tolerance

    /**
     * 两个模板句柄是否来自同一份素材。
     * 同一路径被解析两次会得到不同 id，但 [imageName] 相同；
     * 截图之类没有来源名的句柄不在此判定，避免误判。
     */
    internal fun isSameSource(idA: Int, idB: Int): Boolean {
        if (idA == idB) return true
        val nameA = imageName(idA) ?: return false
        val nameB = imageName(idB) ?: return false
        return nameA == nameB && nameA != "屏幕截图"
    }

    /** 不同倍率的命中框按各自尺寸去重，避免同一处轮廓被当作两个位置。 */
    private fun distinctScaledPositions(hits: List<Match>): List<Match> {
        val kept = ArrayList<Match>()
        for (hit in hits) {
            if (kept.none { existing ->
                    kotlin.math.abs(existing.x - hit.x) < max(1, min(existing.width, hit.width) / 2) &&
                        kotlin.math.abs(existing.y - hit.y) < max(1, min(existing.height, hit.height) / 2)
                }) kept.add(hit)
        }
        return kept
    }

    /** 两个匹配中心的中点 */
    internal fun midPoint(ax: Int, ay: Int, bx: Int, by: Int): Pair<Int, Int> =
        Pair((ax + bx) / 2, (ay + by) / 2)

    /** 有符号差值 b - a */
    internal fun delta(a: Int, b: Int): Int = b - a

    private fun roundToInt(value: Double): Int = kotlin.math.round(value).toInt()

    /** A 所在的行带；行带覆盖 A 的中心 ± 容差 ± B 的半高，并裁剪到画面内 */
    private fun rowBandOf(
        region: IntArray?,
        a: Match,
        heightB: Int,
        tolerance: Int,
        screenW: Int,
        screenH: Int
    ): IntArray? {
        val full = clampRegion(region, screenW, screenH) ?: return null
        val half = heightB / 2
        val top = (a.y - tolerance - half).coerceAtLeast(full.top)
        val bottom = (a.y + tolerance + half).coerceAtMost(full.bottom)
        val height = bottom - top
        // 行带过矮时放弃优化，交给调用方回退全屏搜索
        if (height < heightB) return null
        return intArrayOf(full.left, top, full.width(), height)
    }

    private fun imageWidth(imageId: Int): Int = image(imageId)?.width ?: 0
    private fun imageHeight(imageId: Int): Int = image(imageId)?.height ?: 0

    private fun buildPair(
        a: Match,
        b: Match,
        tplA: android.graphics.Bitmap,
        tplB: android.graphics.Bitmap,
        tolerance: Int
    ): PairMatch {
        val toleranceValue = if (tolerance > 0) tolerance else resolveTolerance(0, a.height, b.height)
        val rectA = toRect(a, tplA)
        val rectB = toRect(b, tplB)
        val rowDelta = kotlin.math.abs(a.y - b.y)
        val mid = midPoint(a.x, a.y, b.x, b.y)
        return PairMatch(
            sameRow = isSameRow(rowDelta, toleranceValue),
            rowDelta = rowDelta,
            tolerance = toleranceValue,
            midX = mid.first,
            midY = mid.second,
            dx = delta(a.x, b.x),
            dy = delta(a.y, b.y),
            a = rectA,
            b = rectB
        )
    }

    private fun toRect(match: Match, tpl: android.graphics.Bitmap): MatchRect {
        val width = match.width.takeIf { it > 0 } ?: tpl.width
        val height = match.height.takeIf { it > 0 } ?: tpl.height
        val left = match.x - width / 2
        val top = match.y - height / 2
        return MatchRect(match.x, match.y, left, top, left + width, top + height)
    }

    /**
     * 由粗到细模板匹配，返回按位置排序的命中（坐标为模板中心）。
     * region 为 [x, y, w, h]；w/h ≤ 0 表示延伸到图像边界。
     */
    fun findMatches(imageId: Int,
        tplId: Int,
        threshold: Double,
        region: IntArray?,
        max: Int,
        scales: List<Double> = listOf(1.0),
        /** 粗搜保留的候选数；<= 0 时按 max 自动计算（近中心找图需要保留更多命中） */
        coarseLimit: Int = 0
    ): List<Match> {
        // 模板来源名（文件名），用于日志定位；未知句柄退回 id
        val tplName = imageName(tplId) ?: "image#$tplId"
        // 无法进入匹配流程时同样按失败记 W，避免只看到“找不到”却不知道原因
        fun fail(reason: String): List<Match> {
            // 提前失败同样输出模板名与设定阈值，便于对照脚本传参
            debugLogger?.invoke('W', "$tplName 找图失败 阈值=$threshold $reason")
            return emptyList()
        }
        if (max <= 0) return emptyList()
        val screen = image(imageId) ?: return fail("原因=截屏句柄无效")
        val tpl = image(tplId) ?: return fail("原因=模板句柄无效")
        val r = clampRegion(region, screen.width, screen.height) ?: return fail("原因=搜索区域无效")
        val tw = tpl.width
        val th = tpl.height
        if (tw <= 0 || th <= 0) return fail("原因=模板尺寸无效")
        if (scales.isEmpty() || scales.size > 8 || scales.any { !it.isFinite() || it < 0.25 || it > 4.0 }) {
            return fail("原因=倍率无效")
        }
        val usable = scales.filter { scale ->
            max(1, kotlin.math.round(tw * scale).toInt()) <= r.width() &&
                max(1, kotlin.math.round(th * scale).toInt()) <= r.height()
        }.distinctBy { scale ->
            max(1, kotlin.math.round(tw * scale).toInt()) to max(1, kotlin.math.round(th * scale).toInt())
        }
        if (usable.isEmpty()) {
            return fail("tpl=${tw}x$th region=${r.width()}x${r.height()} 原因=模板大于搜索区")
        }

        val currentCheck = cancellationCheck ?: {}
        val bitmapGeneration = screen.generationId
        val cacheOwnerId = resolveScreenCacheOwner(imageId, screen, bitmapGeneration)
        val retainScreenCache: () -> Boolean = if (cacheOwnerId < 0) {
            {
                synchronized(templates) {
                    images[imageId] === screen &&
                        lastScreenCache?.cacheId == cacheOwnerId &&
                        lastScreenCache?.bitmapRef?.get() === screen
                }
            }
        } else {
            { images[imageId] === screen }
        }

        val isFullRegion = r.left == 0 && r.top == 0 && r.right == screen.width && r.bottom == screen.height
        val regionKey = ScreenGrayCache.Key(
            cacheOwnerId, r.left, r.top, r.right, r.bottom, 1, bitmapGeneration, true
        )
        val basePixels = if (isFullRegion) {
            // 全屏搜索直接复用缓存中的不可变轮廓数组，省去每次找图额外复制整屏像素数组。
            screenGrays.getOrPut(regionKey, retainScreenCache) {
                extractEdgesFromBitmap(screen, r, currentCheck)
            }
        } else {
            val fullKey = ScreenGrayCache.Key(
                cacheOwnerId, 0, 0, screen.width, screen.height, 1, bitmapGeneration, true
            )
            screenGrays.getOrPut(regionKey, retainScreenCache) {
                // 若同帧已做过全屏找图则直接裁切内存数组；否则仅提取子区域（含 1px 邻域），避免整屏转换。
                val cachedFull = screenGrays.get(fullKey)
                if (cachedFull != null) {
                    sliceRegion(cachedFull, screen.width, r, currentCheck)
                } else {
                    extractEdgesFromBitmap(screen, r, currentCheck)
                }
            }
        }
        val grayScreen = Gray(r.width(), r.height(), basePixels, currentCheck)
        fun screenLevelKey(scale: Int) = ScreenGrayCache.Key(
            cacheOwnerId, r.left, r.top, r.right, r.bottom, scale, bitmapGeneration, true
        )
        fun screenLevel(scale: Int): Gray {
            if (scale == 1) return grayScreen
            val pixels = screenGrays.getOrPut(screenLevelKey(scale), retainScreenCache) {
                grayScreen.downsample(scale, currentCheck).px
            }
            val width = max(1, r.width() / scale)
            val height = max(1, r.height() / scale)
            return Gray(width, height, pixels, currentCheck)
        }
        fun screenLevelIfCached(scale: Int): Gray? {
            if (scale == 1) return grayScreen
            val pixels = screenGrays.get(screenLevelKey(scale)) ?: return null
            val width = max(1, r.width() / scale)
            val height = max(1, r.height() / scale)
            return Gray(width, height, pixels, currentCheck)
        }

        val templateGray by lazy { tpl.toGray() }
        val tplGeneration = tpl.generationId
        val candidates = ArrayList<Match>()
        // 各倍率中分数最高的候选（可能未达阈值），用于失败时说明差距
        var bestHit: Match? = null
        var bestScale = usable.first()
        for (scale in usable) {
            currentCheck()
            val scaledW = max(1, kotlin.math.round(tw * scale).toInt())
            val scaledH = max(1, kotlin.math.round(th * scale).toInt())
            val isUnscaled = scaledW == tw && scaledH == th
            val cacheW = if (isUnscaled) 0 else scaledW
            val cacheH = if (isUnscaled) 0 else scaledH
            val prepared = synchronized(templates) {
                if (images[tplId] !== tpl) null
                else templates.getOrPut(tplId, tplGeneration, cacheW, cacheH) {
                    val edgeGray = if (isUnscaled) {
                        Gray(tw, th, extractEdgesFromBitmap(tpl, Rect(0, 0, tw, th), currentCheck))
                    } else {
                        ShapePixels.edges(ShapePixels.scaled(templateGray, scale))
                    }
                    TemplateMatcher.PreparedTemplate(edgeGray)
                }
            } ?: return fail("原因=模板已释放")
            // 空白模板没有可供比较的轮廓，避免把纯色区域当作任意图片命中。
            if (prepared.isBlank) continue
            // 匹配内核回传本次倍率的最高分候选，用于统一日志
            var scaleBest: Match? = null
            TemplateMatcher.find(
                grayScreen, prepared, threshold, max, r.left, r.top,
                screenLevelProvider = ::screenLevel,
                coarseLimit = coarseLimit,
                onSummary = { summary ->
                    scaleBest = summary.best?.let {
                        Match(it.x, it.y, it.score, prepared.gray.w, prepared.gray.h)
                    }
                },
                screenLevelIfCached = ::screenLevelIfCached
            ).forEach { hit ->
                candidates.add(Match(hit.x, hit.y, hit.score, prepared.gray.w, prepared.gray.h))
            }
            // 多倍率时只保留全局最高分（含未达阈值的候选）
            val localBest = scaleBest
            val currentBest = bestHit
            if (localBest != null && (currentBest == null || localBest.score > currentBest.score)) {
                bestHit = localBest
                bestScale = scale
            }
        }
        val result = ArrayList<Match>()
        for (hit in candidates.sortedByDescending { it.score }) {
            if (result.none { existing ->
                    kotlin.math.abs(hit.x - existing.x) < max(1, min(hit.width, existing.width) / 2) &&
                        kotlin.math.abs(hit.y - existing.y) < max(1, min(hit.height, existing.height) / 2)
                }) result.add(hit)
        }
        val ordered = if (max == 1) result.take(1) else result.sortedWith(compareBy({ it.y }, { it.x })).take(max)
        // 统一日志：成功给出实际匹配分，失败给出本次最高分；两者都带模板名、设定阈值与坐标
        debugLogger?.invoke(
            if (ordered.isEmpty()) 'W' else 'D',
            matchLogText(
                tplName = tplName,
                threshold = threshold,
                hit = ordered.maxByOrNull { it.score },
                best = bestHit,
                scale = bestScale,
                success = ordered.isNotEmpty()
            )
        )
        return ordered
    }

    /**
     * 匹配日志文本：模板名 + 设定阈值 + 匹配分 + 坐标。
     * - 命中：匹配分取实际命中位置（[hit]）的分数；
     * - 未命中：匹配分取本次最高分（[best]），无任何候选时显示 `-`；
     * - 多倍率时追加命中所在倍率，便于判断尺寸偏差。
     */
    internal fun matchLogText(
        tplName: String,
        threshold: Double,
        hit: Match?,
        best: Match?,
        scale: Double,
        success: Boolean
    ): String {
        val target = if (success) hit else best
        val label = if (success) "匹配分" else "最高分"
        val scoreText = target?.let { "$label=${"%.3f".format(it.score)}" } ?: "$label=-"
        val coordText = target?.let { "坐标=(${it.x},${it.y})" } ?: "坐标=-"
        // 单倍率是默认调用，不输出倍率，避免日志冗长
        val scaleText = if (target != null && scale != 1.0) " 倍率=$scale" else ""
        val resultText = if (success) "找图成功" else "找图失败"
        return "$tplName $resultText 阈值=$threshold $scoreText $coordText$scaleText"
    }

    // ==================== 内部工具 ====================

    /** 为截屏句柄分配或复用单帧缓存 ownerId；普通图片直接沿用句柄 id。 */
    private fun resolveScreenCacheOwner(imageId: Int, screen: Bitmap, generationId: Int): Int {
        if (!isScreenCapture(imageId)) return imageId
        synchronized(templates) {
            val prev = lastScreenCache
            if (prev != null && prev.bitmapRef.get() === screen && prev.generationId == generationId) {
                return prev.cacheId
            }
            if (prev != null) {
                screenGrays.removeImage(prev.cacheId)
            }
            val cacheId = nextScreenCacheId.getAndDecrement()
            lastScreenCache = LastScreenCache(WeakReference(screen), generationId, cacheId)
            return cacheId
        }
    }

    private fun sliceRegion(fullEdges: IntArray, fullWidth: Int, r: Rect, check: () -> Unit): IntArray {
        val rw = r.width()
        val rh = r.height()
        val out = IntArray(rw * rh)
        for (y in 0 until rh) {
            check()
            val srcStart = (r.top + y) * fullWidth + r.left
            fullEdges.copyInto(out, y * rw, srcStart, srcStart + rw)
        }
        return out
    }

    /**
     * 按 64 行条带直接从 [Bitmap] 提取目标区域 [r] 的轮廓图（自动包含 1px 边界邻域）：
     * 1. 子区域搜索无需再读取和转换整张屏幕截图；
     * 2. 全屏搜索省去整屏临时灰度数组（峰值临时缓冲仅 ~330KB，常驻 CPU L2 缓存）。
     */
    private fun extractEdgesFromBitmap(bitmap: Bitmap, r: Rect, check: () -> Unit): IntArray {
        val fullW = bitmap.width
        val fullH = bitmap.height
        val outW = r.width()
        val outH = r.height()
        val out = IntArray(outW * outH)
        val haloLeft = max(0, r.left - 1)
        val haloRight = min(fullW, r.right + 1)
        val haloW = haloRight - haloLeft
        val offsetX = r.left - haloLeft
        val stripRows = min(STRIP_ROWS, outH)
        val haloBuf = IntArray(haloW * (stripRows + 2))

        var y0 = r.top
        while (y0 < r.bottom) {
            check()
            val y1 = min(r.bottom, y0 + stripRows)
            val chunkOutH = y1 - y0
            val stripHaloTop = max(0, y0 - 1)
            val stripHaloBottom = min(fullH, y1 + 1)
            val stripHaloH = stripHaloBottom - stripHaloTop
            val offsetY = y0 - stripHaloTop
            bitmap.getPixels(haloBuf, 0, haloW, haloLeft, stripHaloTop, haloW, stripHaloH)
            ShapePixels.argbToGrayInPlace(haloBuf, haloW * stripHaloH)
            ShapePixels.edgesFromHalo(
                haloGray = haloBuf,
                haloStride = haloW,
                haloW = haloW,
                haloH = stripHaloH,
                offsetX = offsetX,
                offsetY = offsetY,
                out = out,
                outOffset = (y0 - r.top) * outW,
                outW = outW,
                outH = chunkOutH,
                checkCancelled = check
            )
            y0 = y1
        }
        return out
    }

    internal fun resolve(path: String, scriptDir: File, restrictToTask: Boolean): File? {
        if (path.isBlank()) return null
        val f = File(path)
        if (!restrictToTask) return if (f.isAbsolute) f else File(scriptDir, path)
        if (f.isAbsolute) return null
        return runCatching {
            // 规范路径解析符号链接后仍须位于脚本目录内（Android 7 无 java.nio.file）
            val root = scriptDir.canonicalFile
            File(scriptDir, path).canonicalFile.takeIf {
                it.path != root.path && it.path.startsWith(root.path + File.separator)
            }
        }.getOrNull()
    }

    /** region 为 [x, y, w, h]；非法/越界自动裁剪 */
    private fun clampRegion(region: IntArray?, w: Int, h: Int): Rect? {
        if (region == null || region.size < 2) return Rect(0, 0, w, h)
        val x = region[0].coerceIn(0, w - 1)
        val y = region[1].coerceIn(0, h - 1)
        val rw = if (region.size >= 3 && region[2] > 0) region[2] else w - x
        val rh = if (region.size >= 4 && region[3] > 0) region[3] else h - y
        val right = (x + rw).coerceAtMost(w)
        val bottom = (y + rh).coerceAtMost(h)
        if (right - x <= 0 || bottom - y <= 0) return null
        return Rect(x, y, right, bottom)
    }

    private fun Bitmap.toGray(region: Rect = Rect(0, 0, width, height)): Gray {
        val w = region.width()
        val h = region.height()
        val buf = IntArray(w * h)
        getPixels(buf, 0, w, region.left, region.top, w, h)
        val check = cancellationCheck
        for (i in buf.indices) {
            if ((i and 16383) == 0) check?.invoke()
            val c = buf[i]
            buf[i] = (77 * ((c shr 16) and 0xFF) + 150 * ((c shr 8) and 0xFF) + 29 * (c and 0xFF)) shr 8
        }
        return Gray(w, h, buf, check ?: {})
    }
}
