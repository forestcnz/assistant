package com.forest.android.assistant.core.image

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 不依赖 Android 的灰度匹配内核。 */
internal object TemplateMatcher {
    data class Match(val x: Int, val y: Int, val score: Double)
    data class Rect(val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** 一次匹配的汇总：命中列表、最高分候选（坐标已回到原图）、粗搜层与候选数 */
    data class Summary(val hits: List<Match>, val best: Match?, val scale: Int, val coarse: Int)
    private const val MIN_VARIANCE = 1.0
    private const val PACKED_MAX = 0xFFFF_FFFFL
    private const val PACKED_LOW_MASK = 0xFFFF_FFFFL
    /** 255 * 255 * 33000 < Int.MAX_VALUE，此像素数以内的 8 位图内积可用 32 位整型累加 */
    private const val INT_DOT_MAX_PIXELS = 33_000
    private val coarseBuffers = MatchBufferPool()

    class PreparedTemplate(source: Gray) {
        // 缓存不能捕获某次脚本的取消闭包，否则会持有旧会话。
        val gray = Gray(source.w, source.h, source.px)
        val stats = gray.stats()
        val isBlank: Boolean = gray.isAllZero()
        // 当前算法只缓存粗层及逐次折半的层，像素总数小于原图的两倍。
        val reservedBytes = source.px.size.toLong() * 8
        private val levels = HashMap<Int, Gray>()

        @Synchronized
        fun level(scale: Int, checkCancelled: () -> Unit): Gray {
            if (scale == 1) return gray
            return levels.getOrPut(scale) { gray.downsample(scale, checkCancelled) }
        }
    }

    /** 输入已裁剪的搜索区，输出回到原图坐标；缓存仅属于模板。 */
    fun find(
        grayScreen: Gray,
        prepared: PreparedTemplate,
        threshold: Double,
        max: Int,
        offsetX: Int = 0,
        offsetY: Int = 0,
        /** 日志回调：命中写 D（调试），未命中写 W（警告） */
        logger: ((Char, String) -> Unit)? = null,
        screenLevelProvider: ((Int) -> Gray)? = null,
        /** 粗搜保留的候选数；<= 0 时按 max 自动计算 */
        coarseLimit: Int = 0,
        /** 模板来源名称（文件名），仅用于日志 */
        tplName: String? = null,
        /** 汇总回调：命中列表与最高分候选（含坐标），供调用方统一出日志 */
        onSummary: ((Summary) -> Unit)? = null,
        /** 仅当该倍率层已在缓存中就绪时返回，否则让精搜按局部块降采样以省去全屏建层 */
        screenLevelIfCached: ((Int) -> Gray?)? = null
    ): List<Match> {
        // 日志前缀：模板来源文件名，便于区分多个模板
        val logPrefix = tplName?.let { "$it " } ?: ""
        // 粗搜倍数：让粗图模板边长约 12px，兼顾速度与特征保留
        val scale = max(1, min(prepared.gray.w, prepared.gray.h) / 12)
        if (max <= 0 || prepared.gray.w > grayScreen.w || prepared.gray.h > grayScreen.h) {
            // 模板比搜索区还大属于不可匹配，同样按失败记入 W
            logger?.invoke(
                'W',
                "${logPrefix}找图失败 tpl=${prepared.gray.w}x${prepared.gray.h} " +
                        "region=${grayScreen.w}x${grayScreen.h} 原因=模板大于搜索区"
            )
            // 该分支没有任何候选，汇总里的最高分为 null
            onSummary?.invoke(Summary(emptyList(), null, scale, 0))
            return emptyList()
        }
        val tw = prepared.gray.w
        val th = prepared.gray.h
        val grayTpl = prepared.gray
        val tplStats = prepared.stats
        val localRegion = Rect(0, 0, grayScreen.w, grayScreen.h)
        val cs = screenLevelProvider?.invoke(scale) ?: grayScreen.downsample(scale)
        val ct = prepared.level(scale, grayScreen.checkCancelled)
        val coarseRegion = Rect(0, 0, cs.w, cs.h)
        // 粗筛用平均绝对差而非 NCC：降采样会抹平细笔画特征，NCC 在此阶段会把
        // 大片纯色区域误判为高分（实测真实位置排名可掉到数万名之后），MAD 则稳定居首。
        val coarse = scanCoarseByMad(
            cs, ct, coarseRegion,
            limit = if (coarseLimit > 0) coarseLimit else max(16, max * 8)
        )
        val candidates = refine(
            grayScreen, grayTpl, tplStats, coarse, scale,
            localRegion, prepared, screenLevelProvider, screenLevelIfCached,
            finalLevelKeepMin = max(4, if (coarseLimit > 0) min(coarseLimit, 16) else max * 2),
            finalLevelScoreFloor = max(0.35, threshold - 0.35)
        )
        // 最高分候选：同时用于日志与失败判定
        val best = candidates.maxByOrNull { it.score }
        val bestText = best?.let {
            "(${it.x + offsetX},${it.y + offsetY})=${"%.3f".format(it.score)}"
        } ?: "-"

        val hits = candidates
            .filter { it.score >= threshold }
            .sortedByDescending { it.score }
            .let { aggregate(it, max(4, min(tw, th) / 2)) }
            .let { aggregated ->
                // max=1 语义为“最佳匹配”，按分数取；多结果按从左到右、从上到下排序
                if (max == 1) aggregated.sortedByDescending { it.score }.take(1)
                else aggregated.sortedWith(compareBy({ it.y }, { it.x })).take(max)
            }.map { Match(it.x + offsetX, it.y + offsetY, it.score) }

        // 未达到阈值（含无任何候选）记为警告，命中则保持调试级别
        if (hits.isEmpty()) {
            logger?.invoke(
                'W',
                "${logPrefix}找图失败 tpl=${tw}x$th scale=$scale thr=$threshold " +
                        "coarse=${coarse.size} best=$bestText 原因=未达到阈值"
            )
        } else {
            logger?.invoke(
                'D',
                "${logPrefix}match tpl=${tw}x$th scale=$scale thr=$threshold " +
                        "coarse=${coarse.size} best=$bestText"
            )
        }

        // 汇总回传：best 是阈值过滤前的最高分候选，命中为空时也要用它说明差距；
        // 与 hits 一致，最高分候选的坐标同样加回 offset，便于调用方直接用于日志。
        onSummary?.invoke(
            Summary(
                hits,
                best?.let { Match(it.x + offsetX, it.y + offsetY, it.score) },
                scale,
                coarse.size
            )
        )
        return hits
    }

    /**
     * 粗筛：降采样图上按平均绝对差相似度取候选，并按邻近去重。
     * 不做阈值过滤——粗图分数区分度有限，最终由全分辨率 NCC 判定。
     */
    fun scanCoarseByMad(
        scr: Gray,
        tpl: Gray,
        region: Rect,
        limit: Int
    ): List<Match> {
        if (limit <= 0) return emptyList()
        val maxY = min(region.bottom, scr.h) - tpl.h
        val maxX = min(region.right, scr.w) - tpl.w
        if (maxY < region.top || maxX < region.left) return emptyList()
        // 原始数组最大堆 + 无损分支定界剪枝：同分按扫描顺序排列，
        // 与全量稳定排序 + 贪心邻近去重的结果逐位一致。
        val columns = maxX - region.left + 1
        val count = columns * (maxY - region.top + 1)
        // MAD 的整数差值 + 扫描序号可以无损打包；超过 32 位差值时回退原实现。
        if (tpl.px.size.toLong() * 255L <= PACKED_MAX && tpl.coarsePlan().nonNegativeByteRange) {
            return scanPackedCandidates(scr, tpl, region, limit, columns, maxY, maxX, count)
        }
        return scanLegacyCandidates(scr, tpl, region, limit, columns, maxY, maxX, count)
    }

    /**
     * 无损剪枝粗搜：
     * 1. 维护最多 [limit] 个两两切比雪夫距离 >= `2*minDist - 1` 的候选集 S；
     *    由于任意单个最终命中最多同时压制距离 `< minDist` 的点（直径 `<= 2*minDist - 2`），
     *    它至多只能压制 S 中的一个元素，因此离线贪心算法在弹出 S 中最差元素 W 之前必定已凑满 [limit] 个命中，
     *    一切严格劣于 W 的位置都可精确剪枝，结果与全量扫描 100% 一致。
     * 2. 用 1D 列和滑动窗口以 O(1) 维护每个位置的屏幕窗口像素和 boxSum：
     *    - `|boxSum - tplSum| > maxAllowed` 直接由三角不等式跳过；
     *    - 非负轮廓图的纯空白背景 `boxSum == 0` 直接在 O(1) 得到精确差值 `tplSum`；
     *    - 其余位置按模板特征能量从高到低逐行累加差值，超界立即提前终止。
     */
    private fun scanPackedCandidates(
        scr: Gray,
        tpl: Gray,
        region: Rect,
        limit: Int,
        columns: Int,
        maxY: Int,
        maxX: Int,
        count: Int
    ): List<Match> {
        val tw = tpl.w
        val th = tpl.h
        val sw = scr.w
        val spx = scr.px
        val rows = maxY - region.top + 1
        val minDist = max(2, min(tw, th) / 2)
        val sep = 2 * minDist - 1
        val plan = tpl.coarsePlan()
        val orderedTplPx = plan.orderedPx
        val tplSum = plan.totalSum
        val rowOffsets = IntArray(th) { r -> plan.rowOrder[r] * sw }

        // S：两两距离 >= sep 的精确上界追踪器（用翻转符号位后的有符号序比较：值越大代表候选越优）
        val boundX = IntArray(limit)
        val boundY = IntArray(limit)
        val boundKey = LongArray(limit)
        var boundSize = 0
        var worstSlot = 0
        var worstSignedKey = Long.MIN_VALUE
        var worstDiff = Long.MAX_VALUE
        var worstIndex = Int.MAX_VALUE

        fun recomputeWorst() {
            var wp = 0
            var wk = boundKey[0]
            for (i in 1 until limit) {
                if (boundKey[i] < wk) {
                    wk = boundKey[i]
                    wp = i
                }
            }
            worstSlot = wp
            worstSignedKey = wk
            val raw = wk xor Long.MIN_VALUE
            worstDiff = unpackCandidateDifference(raw)
            worstIndex = unpackCandidateIndex(raw)
        }

        fun offerBound(cx: Int, cy: Int, packed: Long) {
            val sk = packed xor Long.MIN_VALUE
            if (boundSize == limit && sk <= worstSignedKey) return
            var conflict = -1
            for (i in 0 until boundSize) {
                if (abs(boundX[i] - cx) < sep && abs(boundY[i] - cy) < sep) {
                    if (conflict >= 0) return
                    conflict = i
                }
            }
            if (conflict >= 0) {
                if (sk > boundKey[conflict]) {
                    boundX[conflict] = cx
                    boundY[conflict] = cy
                    boundKey[conflict] = sk
                    if (boundSize == limit && conflict == worstSlot) recomputeWorst()
                }
            } else if (boundSize < limit) {
                val slot = boundSize++
                boundX[slot] = cx
                boundY[slot] = cy
                boundKey[slot] = sk
                if (boundSize == limit) recomputeWorst()
            } else {
                boundX[worstSlot] = cx
                boundY[worstSlot] = cy
                boundKey[worstSlot] = sk
                recomputeWorst()
            }
        }

        // 预采样偶数隔离单元种子：相邻单元起点间距 >= 2*sep、单元内偏移 < sep，任意两单元采样点距离恒 > sep；
        // 单元内优先对齐模板最强笔画点 (anchorDx, anchorDy) 到屏幕非零轮廓点，使主扫描第 0 行起即排除空白背景。
        if (count >= max(256, limit * 16) && columns > sep && rows > sep) {
            val anchorDx = plan.anchorX
            val anchorDy = plan.anchorY
            val targetSeeds = min(256, max(64, limit * 4))
            val gridSide = max(2, sqrt(targetSeeds.toDouble()).toInt())
            val pitchX = max(2 * sep, columns / gridSide)
            val pitchY = max(2 * sep, rows / gridSide)
            var cellY = region.top
            while (cellY <= maxY) {
                scr.checkCancelled()
                val cellYEnd = min(maxY, cellY + sep - 1)
                var cellX = region.left
                while (cellX <= maxX) {
                    val cellXEnd = min(maxX, cellX + sep - 1)
                    var sx0 = cellX
                    var sy0 = cellY
                    if (plan.anchorVal > 0) {
                        var foundStroke = false
                        var py = cellY
                        while (py <= cellYEnd && !foundStroke) {
                            val probeRow = (py + anchorDy) * sw + anchorDx
                            var px = cellX
                            while (px <= cellXEnd) {
                                if (spx[probeRow + px] > 0) {
                                    sx0 = px
                                    sy0 = py
                                    foundStroke = true
                                    break
                                }
                                px++
                            }
                            py++
                        }
                    }
                    val idx = (sy0 - region.top) * columns + (sx0 - region.left)
                    val maxAllowed = if (boundSize < limit) {
                        Long.MAX_VALUE
                    } else if (idx <= worstIndex) {
                        worstDiff
                    } else {
                        worstDiff - 1L
                    }
                    if (maxAllowed >= 0L) {
                        val diff = evalBoundedMad(
                            spx, sy0 * sw + sx0, orderedTplPx, rowOffsets,
                            tw, th, maxAllowed, plan.intSafe
                        )
                        if (diff <= maxAllowed) {
                            offerBound(sx0, sy0, packCandidate(diff, idx))
                        }
                    }
                    cellX += pitchX
                }
                cellY += pitchY
            }
        }

        val patchW = columns + tw - 1
        val colSums = LongArray(patchW)
        var outOfByteCount = 0
        for (dy in 0 until th) {
            val rowOff = (region.top + dy) * sw + region.left
            for (c in 0 until patchW) {
                val v = spx[rowOff + c]
                if (v ushr 8 != 0) outOfByteCount++
                colSums[c] += v.toLong()
            }
        }

        val initialCap = min(count, max(1024, limit * 128))
        var buffer = coarseBuffers.acquire(initialCap)
        try {
            var heap = buffer.heap
            var heapSize = 0

            for (y in region.top..maxY) {
                scr.checkCancelled()
                val rowIndexBase = (y - region.top) * columns
                if (boundSize == limit && worstDiff == 0L && rowIndexBase > worstIndex) {
                    // 后续所有 index 均大于 worstIndex，不可能出现小于 0 的非负差值
                    if (outOfByteCount == 0) {
                        if (y < maxY) {
                            val topRow = y * sw + region.left
                            val nextBottomRow = (y + th) * sw + region.left
                            for (c in 0 until patchW) {
                                val vOut = spx[topRow + c]
                                val vIn = spx[nextBottomRow + c]
                                if (vOut ushr 8 != 0) outOfByteCount--
                                if (vIn ushr 8 != 0) outOfByteCount++
                                colSums[c] += (vIn - vOut).toLong()
                            }
                        }
                        continue
                    }
                }

                val rowScreenBase = y * sw
                val byteSafe = outOfByteCount == 0
                val useIntMad = byteSafe && plan.intSafe
                var winBoxSum = 0L
                for (c in 0 until tw) winBoxSum += colSums[c]

                for (col in 0 until columns) {
                    val boxSum = winBoxSum
                    if (col + 1 < columns) {
                        winBoxSum += colSums[col + tw] - colSums[col]
                    }
                    val idx = rowIndexBase + col
                    val maxAllowed = if (boundSize < limit) {
                        Long.MAX_VALUE
                    } else if (idx <= worstIndex) {
                        worstDiff
                    } else {
                        worstDiff - 1L
                    }
                    if (maxAllowed < 0L) continue

                    // 三角不等式下界：|sum(I) - sum(T)| <= sum(|I - T|)
                    val lowerBound = abs(boxSum - tplSum)
                    if (lowerBound > maxAllowed) continue

                    val x = region.left + col
                    val diff: Long = if (byteSafe && boxSum == 0L) {
                        // 窗口全为 0，无需遍历模板像素即可直接得到精确差值 tplSum
                        tplSum
                    } else {
                        evalBoundedMad(
                            spx, rowScreenBase + x, orderedTplPx, rowOffsets,
                            tw, th, maxAllowed, useIntMad
                        )
                    }

                    if (diff <= maxAllowed) {
                        if (!byteSafe && diff > PACKED_MAX) {
                            // 极端合成输入超出 32 位打包上限时回退全量路径
                            return scanLegacyCandidates(scr, tpl, region, limit, columns, maxY, maxX, count)
                        }
                        val packed = packCandidate(diff, idx)
                        if (heapSize == heap.size) {
                            val newCap = min(count, max(heap.size * 2, heapSize + 1))
                            val grown = LongArray(newCap)
                            heap.copyInto(grown, 0, 0, heapSize)
                            coarseBuffers.release(buffer)
                            buffer = MatchBufferPool.Buffer(grown)
                            heap = grown
                        }
                        heap[heapSize++] = packed
                        offerBound(x, y, packed)
                    }
                }

                if (y < maxY) {
                    val topRow = y * sw + region.left
                    val nextBottomRow = (y + th) * sw + region.left
                    for (c in 0 until patchW) {
                        val vOut = spx[topRow + c]
                        val vIn = spx[nextBottomRow + c]
                        if (vOut ushr 8 != 0) outOfByteCount--
                        if (vIn ushr 8 != 0) outOfByteCount++
                        colSums[c] += (vIn - vOut).toLong()
                    }
                }
            }

            fun better(a: Long, b: Long): Boolean =
                (a xor Long.MIN_VALUE) > (b xor Long.MIN_VALUE)

            fun siftDown(start: Int, size: Int) {
                var root = start
                val value = heap[root]
                val half = size ushr 1
                while (root < half) {
                    var child = (root shl 1) + 1
                    if (child + 1 < size && better(heap[child + 1], heap[child])) child++
                    if (!better(heap[child], value)) break
                    heap[root] = heap[child]
                    root = child
                }
                heap[root] = value
            }

            for (i in heapSize / 2 - 1 downTo 0) {
                if ((i and 4095) == 0) scr.checkCancelled()
                siftDown(i, heapSize)
            }
            val kept = ArrayList<Match>(min(limit, heapSize))
            var size = heapSize
            while (size > 0 && kept.size < limit) {
                scr.checkCancelled()
                val best = heap[0]
                heap[0] = heap[--size]
                if (size > 0) siftDown(0, size)
                val candidate = unpackCandidateIndex(best)
                val x = region.left + candidate % columns + tw / 2
                val y = region.top + candidate / columns + th / 2
                if (kept.none { abs(it.x - x) < minDist && abs(it.y - y) < minDist }) {
                    kept.add(Match(x, y, scoreFromDifference(unpackCandidateDifference(best), tpl.px.size)))
                }
            }
            return kept
        } finally {
            coarseBuffers.release(buffer)
        }
    }

    /** 按高能量行优先累加差值；单归纳变量便于 JIT 消除边界检查并自动 SIMD 向量化。 */
    private fun evalBoundedMad(
        spx: IntArray,
        baseOffset: Int,
        orderedTplPx: IntArray,
        rowOffsets: IntArray,
        tw: Int,
        th: Int,
        maxAllowed: Long,
        useInt: Boolean
    ): Long {
        if (useInt) {
            val limitInt = min(maxAllowed, (Int.MAX_VALUE - 1).toLong()).toInt()
            var diff = 0
            for (r in 0 until th) {
                val si = baseOffset + rowOffsets[r]
                val ti = r * tw
                for (tx in 0 until tw) {
                    diff += abs(spx[si + tx] - orderedTplPx[ti + tx])
                }
                if (diff > limitInt) return maxAllowed + 1L
            }
            return diff.toLong()
        }
        var diff = 0L
        for (r in 0 until th) {
            val si = baseOffset + rowOffsets[r]
            val ti = r * tw
            for (tx in 0 until tw) {
                diff += abs(spx[si + tx].toLong() - orderedTplPx[ti + tx].toLong())
            }
            if (diff > maxAllowed) return maxAllowed + 1L
        }
        return diff
    }

    private fun scanLegacyCandidates(
        scr: Gray,
        tpl: Gray,
        region: Rect,
        limit: Int,
        columns: Int,
        maxY: Int,
        maxX: Int,
        count: Int
    ): List<Match> {
        val scores = DoubleArray(count)
        val heap = IntArray(count) { it }
        var index = 0
        for (y in region.top..maxY) {
            scr.checkCancelled()
            for (x in region.left..maxX) scores[index++] = scr.madSim(x, y, tpl)
        }
        fun better(a: Int, b: Int): Boolean =
            scores[a] > scores[b] || (scores[a] == scores[b] && a < b)
        fun siftDown(start: Int, size: Int) {
            var root = start
            val value = heap[root]
            while (root < size / 2) {
                var child = root * 2 + 1
                if (child + 1 < size && better(heap[child + 1], heap[child])) child++
                if (!better(heap[child], value)) break
                heap[root] = heap[child]
                root = child
            }
            heap[root] = value
        }
        for (i in count / 2 - 1 downTo 0) {
            if (i % 4096 == 0) scr.checkCancelled()
            siftDown(i, count)
        }
        val kept = ArrayList<Match>()
        val minDist = max(2, min(tpl.w, tpl.h) / 2)
        var size = count
        while (size > 0 && kept.size < limit) {
            scr.checkCancelled()
            val best = heap[0]
            heap[0] = heap[--size]
            if (size > 0) siftDown(0, size)
            val x = region.left + best % columns + tpl.w / 2
            val y = region.top + best / columns + tpl.h / 2
            if (kept.none { abs(it.x - x) < minDist && abs(it.y - y) < minDist }) {
                kept.add(Match(x, y, scores[best]))
            }
        }
        return kept
    }

    internal fun packCandidate(difference: Long, index: Int): Long =
        ((PACKED_MAX - difference) shl 32) or (PACKED_MAX - index.toLong())

    internal fun unpackCandidateDifference(packed: Long): Long = PACKED_MAX - (packed ushr 32)

    internal fun unpackCandidateIndex(packed: Long): Int =
        (PACKED_MAX - (packed and PACKED_LOW_MASK)).toInt()

    internal fun scoreFromDifference(difference: Long, pixels: Int): Double =
        1.0 - (difference.toDouble() / pixels.toDouble()) / 255.0

    private data class RefineBox(
        val minX: Int,
        val minY: Int,
        val maxX: Int,
        val maxY: Int
    )

    /** 精搜单层内的 `(x, y) -> score` 轻量开放寻址缓存，避免重叠候选重复计算同一窗口的 NCC */
    private class ScoreMemo(expectedEntries: Int) {
        private var keys: LongArray
        private var values: DoubleArray
        private var mask: Int
        private var size = 0
        private var threshold: Int

        init {
            var cap = 16
            val target = max(16, expectedEntries * 2)
            while (cap < target && cap < (1 shl 20)) cap = cap shl 1
            keys = LongArray(cap) { EMPTY }
            values = DoubleArray(cap)
            mask = cap - 1
            threshold = (cap * 3) ushr 2
        }

        inline fun getOrPut(x: Int, y: Int, compute: () -> Double): Double {
            val key = packXY(x, y)
            var slot = mix(key) and mask
            while (true) {
                val k = keys[slot]
                if (k == key) return values[slot]
                if (k == EMPTY) {
                    val v = compute()
                    insertKnownMissing(key, v)
                    return v
                }
                slot = (slot + 1) and mask
            }
        }

        fun insertKnownMissing(key: Long, value: Double) {
            if (size + 1 >= threshold) rehash()
            var slot = mix(key) and mask
            while (keys[slot] != EMPTY) {
                if (keys[slot] == key) {
                    values[slot] = value
                    return
                }
                slot = (slot + 1) and mask
            }
            keys[slot] = key
            values[slot] = value
            size++
        }

        private fun rehash() {
            val oldKeys = keys
            val oldValues = values
            val newCap = oldKeys.size shl 1
            keys = LongArray(newCap) { EMPTY }
            values = DoubleArray(newCap)
            mask = newCap - 1
            threshold = (newCap * 3) ushr 2
            for (i in oldKeys.indices) {
                val k = oldKeys[i]
                if (k != EMPTY) {
                    var slot = mix(k) and mask
                    while (keys[slot] != EMPTY) slot = (slot + 1) and mask
                    keys[slot] = k
                    values[slot] = oldValues[i]
                }
            }
        }

        companion object {
            const val EMPTY = Long.MIN_VALUE
            fun packXY(x: Int, y: Int): Long =
                (y.toLong() shl 32) or (x.toLong() and PACKED_LOW_MASK)

            fun mix(k: Long): Int {
                val h = k xor (k ushr 33)
                return (h xor (h ushr 17)).toInt()
            }
        }
    }

    /** 精搜：在粗搜候选附近以原分辨率重新定位 */
    fun refine(
        scr: Gray,
        tpl: Gray,
        tplStats: Gray.S,
        coarse: List<Match>,
        scale: Int,
        region: Rect,
        prepared: PreparedTemplate? = null,
        screenLevelProvider: ((Int) -> Gray)? = null,
        screenLevelIfCached: ((Int) -> Gray?)? = null,
        finalLevelKeepMin: Int = Int.MAX_VALUE,
        finalLevelScoreFloor: Double = Double.NEGATIVE_INFINITY
    ): List<Match> {
        if (coarse.isEmpty()) return emptyList()
        // 每层从原图降采样，避免逐层舍入累积；最终层仍使用全分辨率 NCC。
        val levels = ArrayList<Int>()
        var level = max(1, scale / 2)
        while (true) {
            levels.add(level)
            if (level == 1) break
            level = max(1, level / 2)
        }
        var positions = coarse.map {
            // 左上角换算，避免奇数模板中心截断产生偏移。
            Match(
                (it.x - max(1, tpl.w / scale) / 2) * scale,
                (it.y - max(1, tpl.h / scale) / 2) * scale,
                it.score
            )
        }
        var previousScale = scale
        for (currentScale in levels) {
            if (positions.isEmpty()) break
            // 进入开销最大的全分辨率层（scale=1）前，上一级（scale=2）已完成 NCC 初判：
            // 保留前 finalLevelKeepMin 名及所有达到宽松下界（如 threshold - 0.35）的候选，淘汰明显无关的背景噪声块。
            if (currentScale == 1 && previousScale >= 2 &&
                positions.size > finalLevelKeepMin && finalLevelScoreFloor > -1.0
            ) {
                val ranked = positions.sortedByDescending { it.score }
                val filtered = ArrayList<Match>(ranked.size)
                for (i in ranked.indices) {
                    val cand = ranked[i]
                    if (i < finalLevelKeepMin || cand.score >= finalLevelScoreFloor) {
                        filtered.add(cand)
                    } else {
                        break
                    }
                }
                positions = filtered
            }
            scr.checkCancelled()
            val templateLevel = prepared?.level(currentScale, scr.checkCancelled) ?: tpl.downsample(currentScale)
            val stats = if (currentScale == 1) tplStats else templateLevel.stats()
            val radius = (2 * previousScale + currentScale - 1) / currentScale
            val fullLevelW = max(1, scr.w / currentScale)
            val fullLevelH = max(1, scr.h / currentScale)
            val twL = templateLevel.w
            val thL = templateLevel.h

            val boxes = ArrayList<RefineBox>(positions.size)
            var totalPatchPixels = 0L
            var totalEvalPoints = 0
            for (candidate in positions) {
                val baseX = candidate.x / currentScale
                val baseY = candidate.y / currentScale
                val minX = max(region.left / currentScale, baseX - radius)
                val minY = max(region.top / currentScale, baseY - radius)
                val maxX = minOf(
                    fullLevelW - twL,
                    (region.right - tpl.w + currentScale - 1) / currentScale,
                    baseX + radius
                )
                val maxY = minOf(
                    fullLevelH - thL,
                    (region.bottom - tpl.h + currentScale - 1) / currentScale,
                    baseY + radius
                )
                if (minX > maxX || minY > maxY) continue
                boxes.add(RefineBox(minX, minY, maxX, maxY))
                totalPatchPixels += (maxX - minX + twL).toLong() * (maxY - minY + thL).toLong()
                totalEvalPoints += (maxX - minX + 1) * (maxY - minY + 1)
            }
            if (boxes.isEmpty()) {
                positions = emptyList()
                break
            }

            // 中间倍率层仅需评估少量局部候选邻域；若该层未缓存且局部总面积远小于整图，
            // 直接按候选块局部降采样，省去整屏多级金字塔的全图遍历与内存分配。
            val fullScreenLevel: Gray? = when {
                currentScale == 1 -> scr
                else -> {
                    val cached = screenLevelIfCached?.invoke(currentScale)
                    if (cached != null) {
                        cached
                    } else if (
                        scr.w >= currentScale && scr.h >= currentScale &&
                        totalPatchPixels < (fullLevelW.toLong() * fullLevelH.toLong()) / 2L
                    ) {
                        null
                    } else {
                        screenLevelProvider?.invoke(currentScale) ?: scr.downsample(currentScale)
                    }
                }
            }

            val memo = if (boxes.size > 1) ScoreMemo(min(totalEvalPoints, 4096)) else null
            val seenNext = if (boxes.size > 1) HashSet<Long>(boxes.size * 2) else null
            val next = ArrayList<Match>(boxes.size)
            for (box in boxes) {
                val targetScreen: Gray
                val localMinX: Int
                val localMinY: Int
                if (fullScreenLevel != null) {
                    targetScreen = fullScreenLevel
                    localMinX = box.minX
                    localMinY = box.minY
                } else {
                    targetScreen = scr.downsamplePatch(
                        scale = currentScale,
                        dstX = box.minX,
                        dstY = box.minY,
                        dstW = box.maxX - box.minX + twL,
                        dstH = box.maxY - box.minY + thL,
                        check = scr.checkCancelled
                    )
                    localMinX = 0
                    localMinY = 0
                }
                val best = searchBestInBox(
                    scr = scr,
                    targetScreen = targetScreen,
                    templateLevel = templateLevel,
                    stats = stats,
                    globalMinX = box.minX,
                    globalMinY = box.minY,
                    localMinX = localMinX,
                    localMinY = localMinY,
                    nx = box.maxX - box.minX + 1,
                    ny = box.maxY - box.minY + 1,
                    memo = memo
                )
                val outX = best.x * currentScale
                val outY = best.y * currentScale
                if (seenNext == null || seenNext.add(ScoreMemo.packXY(outX, outY))) {
                    next.add(Match(outX, outY, best.score))
                }
            }
            positions = next
            previousScale = currentScale
        }
        return positions.map { Match(it.x + tpl.w / 2, it.y + tpl.h / 2, it.score) }
    }

    /**
     * 在单个候选邻域 `[globalMinX .. globalMinX+nx-1] x [globalMinY .. globalMinY+ny-1]` 内找最高 NCC：
     * 用二维滑动窗口在 `O((tw+nx)*(th+ny))` 内一次算出全部窗口的均值与方差，
     * 再配合模板有效区间/稀疏非零点计算整型内积，结果与逐点 [Gray.ncc] 完全一致。
     */
    private fun searchBestInBox(
        scr: Gray,
        targetScreen: Gray,
        templateLevel: Gray,
        stats: Gray.S,
        globalMinX: Int,
        globalMinY: Int,
        localMinX: Int,
        localMinY: Int,
        nx: Int,
        ny: Int,
        memo: ScoreMemo?
    ): Match {
        var bestX = globalMinX
        var bestY = globalMinY
        var bestScore = -2.0

        if (stats.varSum < MIN_VARIANCE) {
            for (wy in 0 until ny) {
                scr.checkCancelled()
                val gy = globalMinY + wy
                val ly = localMinY + wy
                for (wx in 0 until nx) {
                    val gx = globalMinX + wx
                    val lx = localMinX + wx
                    val score = if (memo != null) {
                        memo.getOrPut(gx, gy) { targetScreen.madSim(lx, ly, templateLevel) }
                    } else {
                        targetScreen.madSim(lx, ly, templateLevel)
                    }
                    if (score > bestScore) {
                        bestScore = score
                        bestX = gx
                        bestY = gy
                    }
                }
            }
            return Match(bestX, bestY, bestScore)
        }

        val tw = templateLevel.w
        val th = templateLevel.h
        if (nx * ny <= 1 || tw * th < 16) {
            for (wy in 0 until ny) {
                scr.checkCancelled()
                val gy = globalMinY + wy
                val ly = localMinY + wy
                for (wx in 0 until nx) {
                    val gx = globalMinX + wx
                    val lx = localMinX + wx
                    val score = if (memo != null) {
                        memo.getOrPut(gx, gy) { targetScreen.ncc(lx, ly, templateLevel, stats) }
                    } else {
                        targetScreen.ncc(lx, ly, templateLevel, stats)
                    }
                    if (score > bestScore) {
                        bestScore = score
                        bestX = gx
                        bestY = gy
                    }
                }
            }
            return Match(bestX, bestY, bestScore)
        }

        val spx = targetScreen.px
        val sw = targetScreen.w
        val patchW = nx + tw - 1
        val colSumI = LongArray(patchW)
        val colSumI2 = LongArray(patchW)
        var outOfByteCount = 0
        for (dy in 0 until th) {
            val rowOff = (localMinY + dy) * sw + localMinX
            for (c in 0 until patchW) {
                val v = spx[rowOff + c]
                if (v ushr 8 != 0) outOfByteCount++
                val vl = v.toLong()
                colSumI[c] += vl
                colSumI2[c] += vl * vl
            }
        }

        val n = (tw * th).toDouble()
        for (wy in 0 until ny) {
            scr.checkCancelled()
            val gy = globalMinY + wy
            val ly = localMinY + wy
            val byteSafe = outOfByteCount == 0
            var winSumI = 0L
            var winSumI2 = 0L
            for (c in 0 until tw) {
                winSumI += colSumI[c]
                winSumI2 += colSumI2[c]
            }

            for (wx in 0 until nx) {
                val curSumI = winSumI
                val curSumI2 = winSumI2
                if (wx + 1 < nx) {
                    winSumI += colSumI[wx + tw] - colSumI[wx]
                    winSumI2 += colSumI2[wx + tw] - colSumI2[wx]
                }
                val gx = globalMinX + wx
                val lx = localMinX + wx
                val score = if (memo != null) {
                    memo.getOrPut(gx, gy) {
                        nccFromWindowStats(spx, sw, lx, ly, curSumI, curSumI2, n, templateLevel, stats, byteSafe)
                    }
                } else {
                    nccFromWindowStats(spx, sw, lx, ly, curSumI, curSumI2, n, templateLevel, stats, byteSafe)
                }
                if (score > bestScore) {
                    bestScore = score
                    bestX = gx
                    bestY = gy
                }
            }

            if (wy + 1 < ny) {
                val outRow = (localMinY + wy) * sw + localMinX
                val inRow = (localMinY + wy + th) * sw + localMinX
                for (c in 0 until patchW) {
                    val vOut = spx[outRow + c]
                    val vIn = spx[inRow + c]
                    if (vOut ushr 8 != 0) outOfByteCount--
                    if (vIn ushr 8 != 0) outOfByteCount++
                    val outL = vOut.toLong()
                    val inL = vIn.toLong()
                    colSumI[c] += inL - outL
                    colSumI2[c] += inL * inL - outL * outL
                }
            }
        }
        return Match(bestX, bestY, bestScore)
    }

    private fun nccFromWindowStats(
        spx: IntArray,
        sw: Int,
        lx: Int,
        ly: Int,
        sumI: Long,
        sumI2: Long,
        n: Double,
        tpl: Gray,
        ts: Gray.S,
        screenByteSafe: Boolean
    ): Double {
        val sumID = sumI.toDouble()
        val meanI = sumID / n
        val varI = sumI2.toDouble() - sumID * meanI
        if (varI < MIN_VARIANCE) return 0.0
        val dot = tpl.dotProduct(spx, sw, lx, ly, screenByteSafe)
        val den = sqrt(varI * ts.varSum)
        return ((dot.toDouble() - sumID * ts.mean) / den).coerceIn(-1.0, 1.0)
    }

    /** 相邻命中聚合：距离小于 minDist 的只保留分数最高者 */
    fun aggregate(sorted: List<Match>, minDist: Int): List<Match> {
        val kept = ArrayList<Match>()
        for (m in sorted) {
            if (kept.none { abs(it.x - m.x) < minDist && abs(it.y - m.y) < minDist }) kept.add(m)
        }
        return kept
    }

    /** 灰度图（亮度 = (77R + 150G + 29B) >> 8） */
    class Gray(val w: Int, val h: Int, val px: IntArray, val checkCancelled: () -> Unit = {}) {

        /** 模板统计量：均值 + 去均值平方和 */
        data class S(val mean: Double, val varSum: Double)

        /** 粗搜加速预计算：行能量降序排列 + 最强笔画锚点 + 像素总和，仅计算一次并随模板层级缓存 */
        internal class CoarsePlan(
            val totalSum: Long,
            val nonNegativeByteRange: Boolean,
            val intSafe: Boolean,
            val rowOrder: IntArray,
            val orderedPx: IntArray,
            val anchorX: Int,
            val anchorY: Int,
            val anchorVal: Int
        )

        /**
         * 精搜内积预计算：
         * - 极稀疏轮廓（非零占比 <= 1/6）采用压缩坐标列表跳过零点；
         * - 其余模板记录每行首尾非零区间 `[rowStartX, rowEndX)`，跳过空白边距并保持连续内存 SIMD 向量化。
         */
        internal class DotPlan(
            val nonNegativeByteRange: Boolean,
            val intDotSafe: Boolean,
            val sparsePacked: IntArray?,
            val sparseRowEnd: IntArray?,
            val rowStartX: IntArray,
            val rowEndX: IntArray
        )

        @Volatile
        private var cached: S? = null

        @Volatile
        private var cachedCoarsePlan: CoarsePlan? = null

        @Volatile
        private var cachedDotPlan: DotPlan? = null

        fun isAllZero(): Boolean {
            for (v in px) if (v != 0) return false
            return true
        }

        fun stats(): S = cached ?: run {
            var sum = 0L
            for (v in px) sum += v
            val mean = sum.toDouble() / px.size
            var varSum = 0.0
            for (v in px) {
                val d = v - mean
                varSum += d * d
            }
            S(mean, varSum).also { cached = it }
        }

        internal fun coarsePlan(): CoarsePlan = cachedCoarsePlan ?: run {
            var totalSum = 0L
            var bits = 0
            var anchorIdx = 0
            var anchorVal = Int.MIN_VALUE
            for (i in px.indices) {
                val v = px[i]
                totalSum += v.toLong()
                bits = bits or v
                if (v > anchorVal) {
                    anchorVal = v
                    anchorIdx = i
                }
            }
            val inByteRange = (bits ushr 8) == 0 && px.isNotEmpty()
            val intSafe = inByteRange && px.size.toLong() * 255L < (Int.MAX_VALUE - 1).toLong()
            val anchorX = if (w > 0 && px.isNotEmpty()) anchorIdx % w else 0
            val anchorY = if (w > 0 && px.isNotEmpty()) anchorIdx / w else 0
            val rowOrder = IntArray(h) { it }
            val rowEnergy = LongArray(h)
            if (w > 0 && h > 0) {
                for (ry in 0 until h) {
                    val base = ry * w
                    var rSum = 0L
                    for (rx in 0 until w) rSum += abs(px[base + rx]).toLong()
                    val rMean = (rSum / w).toInt()
                    var rSpread = 0L
                    for (rx in 0 until w) rSpread += abs(px[base + rx] - rMean).toLong()
                    rowEnergy[ry] = rSum + rSpread
                }
                // 按行特征能量降序插入排序（同能量保留原行号），让粗搜先检验笔画最密集的行
                for (i in 1 until h) {
                    val row = rowOrder[i]
                    val energy = rowEnergy[row]
                    var j = i - 1
                    while (j >= 0 && rowEnergy[rowOrder[j]] < energy) {
                        rowOrder[j + 1] = rowOrder[j]
                        j--
                    }
                    rowOrder[j + 1] = row
                }
            }
            val orderedPx = IntArray(px.size)
            for (r in 0 until h) {
                val srcRow = rowOrder[r] * w
                px.copyInto(orderedPx, r * w, srcRow, srcRow + w)
            }
            CoarsePlan(
                totalSum = totalSum,
                nonNegativeByteRange = inByteRange,
                intSafe = intSafe,
                rowOrder = rowOrder,
                orderedPx = orderedPx,
                anchorX = anchorX,
                anchorY = anchorY,
                anchorVal = if (px.isNotEmpty()) anchorVal else 0
            ).also { cachedCoarsePlan = it }
        }

        private fun dotPlan(): DotPlan = cachedDotPlan ?: run {
            var nnz = 0
            var bits = 0
            val rowStartX = IntArray(h)
            val rowEndX = IntArray(h)
            for (ty in 0 until h) {
                val base = ty * w
                var first = w
                var last = 0
                for (tx in 0 until w) {
                    val v = px[base + tx]
                    bits = bits or v
                    if (v != 0) {
                        nnz++
                        if (tx < first) first = tx
                        last = tx + 1
                    }
                }
                rowStartX[ty] = if (first < last) first else 0
                rowEndX[ty] = if (first < last) last else 0
            }
            val inByteRange = (bits ushr 8) == 0
            val intDotSafe = inByteRange && px.size <= INT_DOT_MAX_PIXELS
            // 仅在极稀疏（非零占比 <= 1/6）时使用离散间接寻址；中等密度使用连续行有效区间以启用 SIMD 内积
            if (inByteRange && w in 1..0x7F_FFFF && h > 0 && nnz <= px.size / 6) {
                val packed = IntArray(nnz)
                val rowEnd = IntArray(h)
                var idx = 0
                for (ty in 0 until h) {
                    val base = ty * w
                    val sx = rowStartX[ty]
                    val ex = rowEndX[ty]
                    for (tx in sx until ex) {
                        val v = px[base + tx]
                        if (v != 0) {
                            packed[idx++] = (tx shl 8) or v
                        }
                    }
                    rowEnd[ty] = idx
                }
                DotPlan(true, intDotSafe, packed, rowEnd, rowStartX, rowEndX)
            } else {
                DotPlan(inByteRange, intDotSafe, null, null, rowStartX, rowEndX)
            }.also { cachedDotPlan = it }
        }

        /** 计算屏幕窗口 `(x0, y0)` 与当前模板的精确整型点积 */
        internal fun dotProduct(spx: IntArray, sw: Int, x0: Int, y0: Int, screenByteSafe: Boolean): Long {
            val plan = dotPlan()
            val sparsePacked = plan.sparsePacked
            val sparseRowEnd = plan.sparseRowEnd
            if (sparsePacked != null && sparseRowEnd != null) {
                if (plan.intDotSafe && screenByteSafe) {
                    var dot = 0
                    var idx = 0
                    for (ty in 0 until h) {
                        val end = sparseRowEnd[ty]
                        if (idx < end) {
                            val rowBase = (y0 + ty) * sw + x0
                            while (idx < end) {
                                val p = sparsePacked[idx++]
                                dot += spx[rowBase + (p ushr 8)] * (p and 0xFF)
                            }
                        }
                    }
                    return dot.toLong()
                }
                var dot = 0L
                var idx = 0
                for (ty in 0 until h) {
                    val end = sparseRowEnd[ty]
                    if (idx < end) {
                        val rowBase = (y0 + ty) * sw + x0
                        while (idx < end) {
                            val p = sparsePacked[idx++]
                            dot += spx[rowBase + (p ushr 8)].toLong() * (p and 0xFF).toLong()
                        }
                    }
                }
                return dot
            }

            val tpx = px
            val rowStartX = plan.rowStartX
            val rowEndX = plan.rowEndX
            if (plan.intDotSafe && screenByteSafe) {
                var dot = 0
                for (ty in 0 until h) {
                    val ex = rowEndX[ty]
                    val sx = rowStartX[ty]
                    if (sx < ex) {
                        val si = (y0 + ty) * sw + x0
                        val ti = ty * w
                        for (tx in sx until ex) {
                            dot += spx[si + tx] * tpx[ti + tx]
                        }
                    }
                }
                return dot.toLong()
            }

            var dot = 0L
            for (ty in 0 until h) {
                val ex = rowEndX[ty]
                val sx = rowStartX[ty]
                if (sx < ex) {
                    val si = (y0 + ty) * sw + x0
                    val ti = ty * w
                    for (tx in sx until ex) {
                        dot += spx[si + tx].toLong() * tpx[ti + tx].toLong()
                    }
                }
            }
            return dot
        }

        /**
         * 归一化互相关，值域 [-1, 1]。
         * 模板或窗口近似平坦（方差过小）时 NCC 数值不稳定、分数会失真，
         * 此时退化为平均绝对差相似度，避免大面积为纯色背景的模板漏检。
         */
        fun ncc(x0: Int, y0: Int, tpl: Gray, ts: S): Double {
            // 模板近似平坦：退化为平均绝对差；窗口平坦但模板有结构：判为不相似
            // 低方差模板最终仍使用色差分数，直接计算可避免同一窗口被遍历两次。
            if (ts.varSum < MIN_VARIANCE) return madSim(x0, y0, tpl)
            val n = (tpl.w * tpl.h).toDouble()
            val spx = px
            val tpx = tpl.px
            var sumI = 0L
            var sumI2 = 0L
            var dot = 0L
            for (ty in 0 until tpl.h) {
                if ((ty and 31) == 0) checkCancelled()
                val si = (y0 + ty) * w + x0
                val ti = ty * tpl.w
                for (tx in 0 until tpl.w) {
                    val i = spx[si + tx].toLong()
                    val t = tpx[ti + tx].toLong()
                    sumI += i
                    sumI2 += i * i
                    dot += i * t
                }
            }
            val sumID = sumI.toDouble()
            val meanI = sumID / n
            val varI = sumI2.toDouble() - sumID * meanI
            if (varI < MIN_VARIANCE) return 0.0
            val den = sqrt(varI * ts.varSum)
            return ((dot.toDouble() - sumID * ts.mean) / den).coerceIn(-1.0, 1.0)
        }

        /** 平均绝对差相似度：1 - 平均灰度差/255，值域 [0,1]；不依赖方差，适合粗筛 */
        fun madDifference(x0: Int, y0: Int, tpl: Gray): Long {
            val spx = px
            val tpx = tpl.px
            var diff = 0L
            for (ty in 0 until tpl.h) {
                if ((ty and 31) == 0) checkCancelled()
                val si = (y0 + ty) * w + x0
                val ti = ty * tpl.w
                for (tx in 0 until tpl.w) {
                    diff += abs(spx[si + tx] - tpx[ti + tx]).toLong()
                }
            }
            return diff
        }

        fun madSim(x0: Int, y0: Int, tpl: Gray): Double =
            scoreFromDifference(madDifference(x0, y0, tpl), tpl.px.size).coerceIn(0.0, 1.0)

        /** 整数倍盒式降采样 */
        fun downsample(scale: Int, check: () -> Unit = checkCancelled): Gray {
            if (scale == 1) return this
            val nw = max(1, w / scale)
            val nh = max(1, h / scale)
            if (w >= scale && h >= scale) {
                return downsamplePatch(scale, 0, 0, nw, nh, check)
            }
            val out = IntArray(nw * nh)
            for (y in 0 until nh) {
                check()
                for (x in 0 until nw) {
                    var sum = 0
                    var cnt = 0
                    for (dy in 0 until scale) {
                        val sy = y * scale + dy
                        if (sy >= h) break
                        val rowOff = sy * w
                        for (dx in 0 until scale) {
                            val sx = x * scale + dx
                            if (sx >= w) break
                            sum += px[rowOff + sx]
                            cnt++
                        }
                    }
                    out[y * nw + x] = if (cnt > 0) sum / cnt else 0
                }
            }
            return Gray(nw, nh, out, checkCancelled)
        }

        /**
         * 顺序行流式局部盒式降采样：仅对目标降采样网格 `[dstX .. dstX+dstW) x [dstY .. dstY+dstH)` 求均值。
         * 按源图内存顺序连续读取，无内部边界分支，结果与整图 [downsample] 对应块逐位一致。
         */
        internal fun downsamplePatch(
            scale: Int,
            dstX: Int,
            dstY: Int,
            dstW: Int,
            dstH: Int,
            check: () -> Unit = checkCancelled
        ): Gray {
            val out = IntArray(dstW * dstH)
            val spx = px
            val sw = w
            if (scale == 2) {
                val srcX0 = dstX shl 1
                for (py in 0 until dstH) {
                    check()
                    val sy = (dstY + py) shl 1
                    val r0 = sy * sw + srcX0
                    val r1 = r0 + sw
                    val dstRow = py * dstW
                    for (pxIdx in 0 until dstW) {
                        val off = pxIdx shl 1
                        val sum = spx[r0 + off] + spx[r0 + off + 1] + spx[r1 + off] + spx[r1 + off + 1]
                        out[dstRow + pxIdx] = sum / 4
                    }
                }
                return Gray(dstW, dstH, out, checkCancelled)
            }

            val area = scale * scale
            val rowSums = IntArray(dstW)
            val srcXStart = dstX * scale
            for (py in 0 until dstH) {
                check()
                rowSums.fill(0)
                val syBase = (dstY + py) * scale
                for (dy in 0 until scale) {
                    val rowBase = (syBase + dy) * sw + srcXStart
                    for (pxIdx in 0 until dstW) {
                        val base = rowBase + pxIdx * scale
                        var s = 0
                        for (dx in 0 until scale) {
                            s += spx[base + dx]
                        }
                        rowSums[pxIdx] += s
                    }
                }
                val dstRow = py * dstW
                for (pxIdx in 0 until dstW) {
                    out[dstRow + pxIdx] = rowSums[pxIdx] / area
                }
            }
            return Gray(dstW, dstH, out, checkCancelled)
        }
    }
}
