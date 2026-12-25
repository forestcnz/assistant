package com.forest.android.assistant.core.image

import com.forest.android.assistant.core.image.TemplateMatcher.Gray
import com.forest.android.assistant.core.image.TemplateMatcher.Match
import com.forest.android.assistant.core.image.TemplateMatcher.PreparedTemplate
import com.forest.android.assistant.core.image.TemplateMatcher.Rect
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

class ImageRecognitionOptimizationTest {

    private fun referenceEdges(gray: Gray): Gray {
        val out = IntArray(gray.px.size)
        for (y in 0 until gray.h) {
            for (x in 0 until gray.w) {
                val index = y * gray.w + x
                val center = gray.px[index]
                val horizontal = max(
                    abs(center - gray.px[y * gray.w + max(0, x - 1)]),
                    abs(center - gray.px[y * gray.w + min(gray.w - 1, x + 1)])
                )
                val vertical = max(
                    abs(center - gray.px[max(0, y - 1) * gray.w + x]),
                    abs(center - gray.px[min(gray.h - 1, y + 1) * gray.w + x])
                )
                out[index] = min(255, horizontal + vertical)
            }
        }
        return Gray(gray.w, gray.h, out)
    }

    private fun extractStripHaloEdges(
        argb: IntArray,
        fullW: Int,
        fullH: Int,
        rLeft: Int,
        rTop: Int,
        rRight: Int,
        rBottom: Int,
        stripSize: Int = 64
    ): IntArray {
        val outW = rRight - rLeft
        val outH = rBottom - rTop
        val out = IntArray(outW * outH)
        val haloLeft = max(0, rLeft - 1)
        val haloRight = min(fullW, rRight + 1)
        val haloW = haloRight - haloLeft
        val offsetX = rLeft - haloLeft
        val stripRows = min(stripSize, outH)
        val haloBuf = IntArray(haloW * (stripRows + 2))

        var y0 = rTop
        while (y0 < rBottom) {
            val y1 = min(rBottom, y0 + stripRows)
            val chunkOutH = y1 - y0
            val stripHaloTop = max(0, y0 - 1)
            val stripHaloBottom = min(fullH, y1 + 1)
            val stripHaloH = stripHaloBottom - stripHaloTop
            val offsetY = y0 - stripHaloTop
            for (hy in 0 until stripHaloH) {
                val srcOff = (stripHaloTop + hy) * fullW + haloLeft
                argb.copyInto(haloBuf, hy * haloW, srcOff, srcOff + haloW)
            }
            ShapePixels.argbToGrayInPlace(haloBuf, haloW * stripHaloH)
            ShapePixels.edgesFromHalo(
                haloGray = haloBuf,
                haloStride = haloW,
                haloW = haloW,
                haloH = stripHaloH,
                offsetX = offsetX,
                offsetY = offsetY,
                out = out,
                outOffset = (y0 - rTop) * outW,
                outW = outW,
                outH = chunkOutH
            )
            y0 = y1
        }
        return out
    }

    @Test
    fun haloStripEdgeExtractionMatchesFullImageEdgesBitForBit() {
        val random = Random(20261225)
        for ((w, h) in listOf(1 to 1, 1 to 19, 23 to 1, 2 to 2, 64 to 64, 65 to 65, 131 to 197)) {
            val argb = IntArray(w * h) { random.nextInt() }
            val grayPx = argb.copyOf().also { ShapePixels.argbToGrayInPlace(it) }
            val fullGray = Gray(w, h, grayPx)
            val expectedFull = referenceEdges(fullGray)
            assertArrayEquals("full edges $w x $h", expectedFull.px, ShapePixels.edges(fullGray).px)

            val regions = mutableListOf(
                intArrayOf(0, 0, w, h),
                intArrayOf(0, 0, max(1, w / 2), max(1, h / 2)),
                intArrayOf(w - max(1, w / 2), h - max(1, h / 2), w, h)
            )
            repeat(12) {
                val l = random.nextInt(w)
                val t = random.nextInt(h)
                val r = random.nextInt(l + 1, w + 1)
                val b = random.nextInt(t + 1, h + 1)
                regions.add(intArrayOf(l, t, r, b))
            }
            for ((l, t, r, b) in regions) {
                val rw = r - l
                val rh = b - t
                val expectedCrop = IntArray(rw * rh)
                for (y in 0 until rh) {
                    expectedFull.px.copyInto(expectedCrop, y * rw, (t + y) * w + l, (t + y) * w + r)
                }
                val actualCrop = extractStripHaloEdges(argb, w, h, l, t, r, b, stripSize = 17)
                assertArrayEquals("region [$l,$t,$r,$b] in ${w}x$h", expectedCrop, actualCrop)
            }
        }
    }

    @Test
    fun scaledMatchesReferenceBilinearFormula() {
        val random = Random(998244353)
        for ((w, h) in listOf(1 to 1, 7 to 13, 24 to 18, 41 to 33)) {
            val gray = Gray(w, h, IntArray(w * h) { random.nextInt(256) })
            for (scale in listOf(0.25, 0.73, 1.0, 1.5, 2.75)) {
                val nw = max(1, (w * scale).roundToInt())
                val nh = max(1, (h * scale).roundToInt())
                val expected = if (nw == w && nh == h) {
                    gray.px
                } else {
                    IntArray(nw * nh).also { out ->
                        for (y in 0 until nh) {
                            val sy = ((y + 0.5) * h / nh - 0.5).coerceIn(0.0, (h - 1).toDouble())
                            val y0 = sy.toInt()
                            val y1 = min(y0 + 1, h - 1)
                            for (x in 0 until nw) {
                                val sx = ((x + 0.5) * w / nw - 0.5).coerceIn(0.0, (w - 1).toDouble())
                                val x0 = sx.toInt()
                                val x1 = min(x0 + 1, w - 1)
                                val top = gray.px[y0 * w + x0] * (1 - (sx - x0)) + gray.px[y0 * w + x1] * (sx - x0)
                                val bottom = gray.px[y1 * w + x0] * (1 - (sx - x0)) + gray.px[y1 * w + x1] * (sx - x0)
                                out[y * nw + x] = (top * (1 - (sy - y0)) + bottom * (sy - y0)).roundToInt()
                            }
                        }
                    }
                }
                assertArrayEquals("scale=$scale on ${w}x$h", expected, ShapePixels.scaled(gray, scale).px)
            }
        }
    }

    private fun referenceDownsample(gray: Gray, scale: Int): Gray {
        if (scale == 1) return gray
        val nw = max(1, gray.w / scale)
        val nh = max(1, gray.h / scale)
        val out = IntArray(nw * nh)
        for (y in 0 until nh) {
            for (x in 0 until nw) {
                var sum = 0
                var cnt = 0
                for (dy in 0 until scale) {
                    val sy = y * scale + dy
                    if (sy >= gray.h) break
                    val rowOff = sy * gray.w
                    for (dx in 0 until scale) {
                        val sx = x * scale + dx
                        if (sx >= gray.w) break
                        sum += gray.px[rowOff + sx]
                        cnt++
                    }
                }
                out[y * nw + x] = if (cnt > 0) sum / cnt else 0
            }
        }
        return Gray(nw, nh, out)
    }

    @Test
    fun downsampleAndLocalPatchMatchReferenceBoxAverage() {
        val random = Random(1234567)
        for ((w, h) in listOf(3 to 5, 17 to 19, 128 to 96, 137 to 113)) {
            val gray = Gray(w, h, IntArray(w * h) { random.nextInt(256) })
            for (scale in listOf(1, 2, 3, 4, 5, 8, 25)) {
                val expected = referenceDownsample(gray, scale)
                val actual = gray.downsample(scale)
                assertEquals(expected.w, actual.w)
                assertEquals(expected.h, actual.h)
                assertArrayEquals("downsample scale=$scale on ${w}x$h", expected.px, actual.px)

                if (w >= scale && h >= scale && scale > 1 && expected.w >= 3 && expected.h >= 3) {
                    val dx = 1
                    val dy = 1
                    val dw = expected.w - 2
                    val dh = expected.h - 2
                    val patch = gray.downsamplePatch(scale, dx, dy, dw, dh)
                    for (py in 0 until dh) {
                        for (px in 0 until dw) {
                            assertEquals(
                                expected.px[(dy + py) * expected.w + (dx + px)],
                                patch.px[py * dw + px]
                            )
                        }
                    }
                }
            }
        }
    }

    private fun bruteForceCoarse(scr: Gray, tpl: Gray, r: Rect, limit: Int): List<Match> {
        val all = ArrayList<Match>()
        for (y in r.top..min(r.bottom, scr.h) - tpl.h) {
            for (x in r.left..min(r.right, scr.w) - tpl.w) {
                all.add(Match(x + tpl.w / 2, y + tpl.h / 2, scr.madSim(x, y, tpl)))
            }
        }
        val kept = ArrayList<Match>()
        val distance = max(2, min(tpl.w, tpl.h) / 2)
        for (m in all.sortedByDescending { it.score }) {
            if (kept.size >= limit) break
            if (kept.none { abs(it.x - m.x) < distance && abs(it.y - m.y) < distance }) kept.add(m)
        }
        return kept
    }

    @Test
    fun prunedCoarseScanMatchesFullBruteForceAcrossUiEdgeAndAdversarialScenes() {
        val random = Random(2026)
        // 1. 稀疏 UI 轮廓图场景：大面积 0 背景 + 散落控件轮廓 + 多处相同或近似目标
        repeat(20) { caseIdx ->
            val sw = 96 + (caseIdx % 5) * 19
            val sh = 110 + (caseIdx % 4) * 23
            val tw = 6 + (caseIdx % 9)
            val th = 5 + (caseIdx % 8)
            val screenPx = IntArray(sw * sh)
            // 绘制若干卡片边框与笔画
            repeat(18) {
                val bx = random.nextInt(sw - 8)
                val by = random.nextInt(sh - 8)
                val bw = random.nextInt(4, min(24, sw - bx))
                val bh = random.nextInt(4, min(24, sh - by))
                val valEdge = random.nextInt(40, 255)
                for (x in bx until bx + bw) {
                    screenPx[by * sw + x] = valEdge
                    screenPx[(by + bh - 1) * sw + x] = valEdge
                }
                for (y in by until by + bh) {
                    screenPx[y * sw + bx] = valEdge
                    screenPx[y * sw + bx + bw - 1] = valEdge
                }
            }
            val tplPx = IntArray(tw * th) { idx ->
                val tx = idx % tw
                val ty = idx / tw
                if (tx == 1 || ty == th / 2 || (tx == tw - 2 && ty > 1)) random.nextInt(80, 256) else 0
            }
            // 植入 0~3 个精确或微扰拷贝
            repeat(caseIdx % 4) {
                val px = random.nextInt(sw - tw)
                val py = random.nextInt(sh - th)
                val noise = if (it == 0) 0 else 5
                for (ty in 0 until th) {
                    for (tx in 0 until tw) {
                        screenPx[(py + ty) * sw + px + tx] =
                            (tplPx[ty * tw + tx] + (if (noise == 0) 0 else random.nextInt(-noise, noise + 1)))
                                .coerceIn(0, 255)
                    }
                }
            }
            val scr = Gray(sw, sh, screenPx)
            val tpl = Gray(tw, th, tplPx)
            val region = if (caseIdx % 2 == 0) {
                Rect(0, 0, sw, sh)
            } else {
                Rect(3, 5, sw - 2, sh - 4)
            }
            for (limit in listOf(1, 5, 16, 48)) {
                assertEquals(
                    "case=$caseIdx limit=$limit",
                    bruteForceCoarse(scr, tpl, region, limit),
                    TemplateMatcher.scanCoarseByMad(scr, tpl, region, limit)
                )
            }
        }

        // 2. 超出 0..255 的合成像素值也能保持一致结果
        val negScr = Gray(25, 22, IntArray(25 * 22) { random.nextInt(-40, 320) })
        val negTpl = Gray(5, 4, IntArray(20) { random.nextInt(-40, 320) })
        assertEquals(
            bruteForceCoarse(negScr, negTpl, Rect(0, 0, 25, 22), 8),
            TemplateMatcher.scanCoarseByMad(negScr, negTpl, Rect(0, 0, 25, 22), 8)
        )
    }

    private fun referenceNcc(scr: Gray, x0: Int, y0: Int, tpl: Gray, ts: Gray.S): Double {
        if (ts.varSum < 1.0) return scr.madSim(x0, y0, tpl)
        val n = (tpl.w * tpl.h).toDouble()
        var sumI = 0.0
        var sumI2 = 0.0
        var dot = 0.0
        for (ty in 0 until tpl.h) {
            var si = (y0 + ty) * scr.w + x0
            var ti = ty * tpl.w
            for (tx in 0 until tpl.w) {
                val i = scr.px[si++].toDouble()
                val t = tpl.px[ti++].toDouble()
                sumI += i
                sumI2 += i * i
                dot += i * t
            }
        }
        val meanI = sumI / n
        val varI = sumI2 - sumI * meanI
        if (varI < 1.0) return 0.0
        val den = sqrt(varI * ts.varSum)
        return ((dot - sumI * ts.mean) / den).coerceIn(-1.0, 1.0)
    }

    @Test
    fun slidingAndSparseRefinementMatchesReferenceNcc() {
        val random = Random(777)
        for (sparse in listOf(true, false)) {
            val tw = 68
            val th = 52
            val sw = 340
            val sh = 280
            val tplRaw = IntArray(tw * th) { idx ->
                val tx = idx % tw
                val ty = idx / tw
                if (sparse) {
                    if (tx in 4..6 || ty in 8..10 || (tx == ty && tx in 10..40)) random.nextInt(90, 255) else 0
                } else {
                    random.nextInt(256)
                }
            }
            val tpl = Gray(tw, th, tplRaw)
            val scrRaw = IntArray(sw * sh) { if (sparse && random.nextInt(5) != 0) 0 else random.nextInt(256) }
            val targetX = 173
            val targetY = 129
            for (ty in 0 until th) {
                tplRaw.copyInto(scrRaw, (targetY + ty) * sw + targetX, ty * tw, (ty + 1) * tw)
            }
            val scr = Gray(sw, sh, scrRaw)
            val prepared = PreparedTemplate(tpl)
            assertFalse(prepared.isBlank)

            // 验证单点 ncc 与参考浮点实现 0 误差
            val stats = tpl.stats()
            for (oy in -2..2) {
                for (ox in -2..2) {
                    assertEquals(
                        referenceNcc(scr, targetX + ox, targetY + oy, tpl, stats),
                        scr.ncc(targetX + ox, targetY + oy, tpl, stats),
                        1e-13
                    )
                }
            }

            // 验证完整 find（包含局部块降采样 + 重叠候选 ScoreMemo + 稀疏/稠密内积）
            val hit = TemplateMatcher.find(scr, prepared, 0.95, 1).single()
            assertEquals(targetX + tw / 2, hit.x)
            assertEquals(targetY + th / 2, hit.y)
            assertEquals(1.0, hit.score, 1e-12)
        }
    }

    @Test
    fun multiScaleTemplateCacheCoexistsAndEvictsCleanly() {
        val cache = TemplateCache()
        val base = cache.getOrPut(7, 1, 0, 0) { PreparedTemplate(Gray(20, 24, IntArray(480) { 1 })) }
        val small = cache.getOrPut(7, 1, 15, 18) { PreparedTemplate(Gray(15, 18, IntArray(270) { 2 })) }
        val large = cache.getOrPut(7, 1, 30, 36) { PreparedTemplate(Gray(30, 36, IntArray(1080) { 3 })) }

        assertSame(base, cache.getOrPut(7, 1) { error("base scale must hit cache") })
        assertSame(small, cache.getOrPut(7, 1, 15, 18) { error("small scale must hit cache") })
        assertSame(large, cache.getOrPut(7, 1, 30, 36) { error("large scale must hit cache") })

        // generation 更新时应使同一句柄的所有倍率同时失效
        val updatedBase = cache.getOrPut(7, 2, 0, 0) { PreparedTemplate(Gray(20, 24, IntArray(480) { 4 })) }
        val updatedSmall = cache.getOrPut(7, 2, 15, 18) { PreparedTemplate(Gray(15, 18, IntArray(270) { 5 })) }
        assertNotSame(base, updatedBase)
        assertNotSame(small, updatedSmall)

        cache.remove(7)
        assertNotSame(updatedBase, cache.getOrPut(7, 2, 0, 0) { PreparedTemplate(Gray(20, 24, IntArray(480))) })
    }

    @Test
    fun colorMatcherStripOffsetAndZeroThresholdMatchReference() {
        val strip = intArrayOf(
            0xFF112233.toInt(), 0xFF445566.toInt(), 0xFF778899.toInt(),
            0x00AABBCC, 0xFFAABBDD.toInt(), 0x80AABBCC.toInt()
        )
        // 第二行（offset=3, length=3）做 threshold=0 精确找色（忽略 alpha）
        val exactX = ColorMatcher.firstMatch(
            row = strip,
            left = 50,
            color = 0xFFAABBCC.toInt(),
            threshold = 0,
            offset = 3,
            length = 3
        )
        assertEquals(50, exactX)

        // 带 predicate 跳过第 0 个候选，命中第 2 个候选
        val secondExactX = ColorMatcher.firstMatch(
            row = strip,
            left = 50,
            color = 0xFFAABBCC.toInt(),
            threshold = 0,
            offset = 3,
            length = 3
        ) { x -> x > 50 }
        assertEquals(52, secondExactX)
    }

    @Test
    fun realisticPhoneScreenMatchingBenchmark() {
        // 构造 1080x1920 典型手机界面灰度图（白色/浅灰底 + 若干卡片边框与按钮笔画）
        val sw = 1080
        val sh = 1920
        val random = Random(4096)
        val rawScreen = IntArray(sw * sh) { 245 }
        repeat(35) { idx ->
            val bx = 40 + (idx * 137) % (sw - 260)
            val by = 80 + (idx * 251) % (sh - 180)
            val bw = 160 + (idx % 4) * 20
            val bh = 64 + (idx % 3) * 16
            for (x in bx until bx + bw) {
                rawScreen[by * sw + x] = 60
                rawScreen[(by + bh - 1) * sw + x] = 60
            }
            for (y in by until by + bh) {
                rawScreen[y * sw + bx] = 60
                rawScreen[y * sw + bx + bw - 1] = 60
            }
            // 卡片内文字模拟笔画
            for (s in 0 until 8) {
                val gx = bx + 16 + s * 16
                val gy = by + 18
                for (dy in 0 until 22) {
                    if (dy % 5 < 2) {
                        for (dx in 0 until 10) rawScreen[(gy + dy) * sw + gx + dx] = 25
                    }
                }
            }
        }

        val screenGray = Gray(sw, sh, rawScreen)
        val screenEdges = ShapePixels.edges(screenGray)

        for ((tw, th, pos) in listOf(
            Triple(28, 28, 720 to 1340),
            Triple(84, 48, 410 to 860),
            Triple(180, 96, 220 to 1520)
        )) {
            val (tx0, ty0) = pos
            val tplPx = IntArray(tw * th) { 245 }
            for (y in 3 until th - 3) {
                tplPx[y * tw + 3] = 15
                tplPx[y * tw + tw - 4] = 15
            }
            for (x in 3 until tw - 3) {
                tplPx[3 * tw + x] = 15
                tplPx[(th - 4) * tw + x] = 15
            }
            for (y in 7 until th - 7 step 4) {
                for (x in 7 until tw - 7) {
                    if ((x + y) % 3 == 0) tplPx[y * tw + x] = 20 + random.nextInt(30)
                }
            }
            for (y in 0 until th) {
                tplPx.copyInto(rawScreen, (ty0 + y) * sw + tx0, y * tw, (y + 1) * tw)
            }
            val updatedEdges = ShapePixels.edges(Gray(sw, sh, rawScreen))
            val prepared = PreparedTemplate(ShapePixels.edges(Gray(tw, th, tplPx)))

            // 预热一次
            val warm = TemplateMatcher.find(updatedEdges, prepared, 0.9, 1).single()
            assertEquals(tx0 + tw / 2, warm.x)
            assertEquals(ty0 + th / 2, warm.y)
            assertTrue(warm.score > 0.95)

            // 还原优化前的完整链路（全量打包堆粗搜 + 每层整图降采样 + 逐像素浮点 NCC 精搜）做同机基准对照
            fun legacyFullFind(scr: Gray, tpl: Gray): Match {
                val scale = max(1, min(tpl.w, tpl.h) / 12)
                val cs = referenceDownsample(scr, scale)
                val ct = referenceDownsample(tpl, scale)
                val maxY = cs.h - ct.h
                val maxX = cs.w - ct.w
                val columns = maxX + 1
                val count = columns * (maxY + 1)
                val heap = LongArray(count)
                var index = 0
                for (y in 0..maxY) {
                    for (x in 0..maxX) {
                        var diff = 0L
                        for (ty in 0 until ct.h) {
                            var si = (y + ty) * cs.w + x
                            var ti = ty * ct.w
                            for (tx in 0 until ct.w) diff += abs(cs.px[si++] - ct.px[ti++]).toLong()
                        }
                        heap[index] = TemplateMatcher.packCandidate(diff, index)
                        index++
                    }
                }
                fun better(a: Long, b: Long): Boolean {
                    val aScore = a ushr 32
                    val bScore = b ushr 32
                    if (aScore != bScore) return aScore > bScore
                    return (a and 0xFFFF_FFFFL) > (b and 0xFFFF_FFFFL)
                }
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
                for (i in count / 2 - 1 downTo 0) siftDown(i, count)
                val coarse = ArrayList<Match>(16)
                val minDist = max(2, min(ct.w, ct.h) / 2)
                var size = count
                while (size > 0 && coarse.size < 16) {
                    val best = heap[0]
                    heap[0] = heap[--size]
                    if (size > 0) siftDown(0, size)
                    val cand = TemplateMatcher.unpackCandidateIndex(best)
                    val cx = cand % columns + ct.w / 2
                    val cy = cand / columns + ct.h / 2
                    if (coarse.none { abs(it.x - cx) < minDist && abs(it.y - cy) < minDist }) {
                        coarse.add(Match(cx, cy, TemplateMatcher.scoreFromDifference(TemplateMatcher.unpackCandidateDifference(best), ct.px.size)))
                    }
                }
                val levels = ArrayList<Int>()
                var lv = max(1, scale / 2)
                while (true) {
                    levels.add(lv)
                    if (lv == 1) break
                    lv = max(1, lv / 2)
                }
                var positions = coarse.map {
                    Match((it.x - max(1, tpl.w / scale) / 2) * scale, (it.y - max(1, tpl.h / scale) / 2) * scale, it.score)
                }
                var prevScale = scale
                for (curScale in levels) {
                    val sLv = referenceDownsample(scr, curScale)
                    val tLv = referenceDownsample(tpl, curScale)
                    val st = tLv.stats()
                    val rad = (2 * prevScale + curScale - 1) / curScale
                    val next = ArrayList<Match>(positions.size)
                    for (cand in positions) {
                        val bx = cand.x / curScale
                        val by = cand.y / curScale
                        val minX = max(0, bx - rad)
                        val minY = max(0, by - rad)
                        val maxX2 = min(sLv.w - tLv.w, bx + rad)
                        val maxY2 = min(sLv.h - tLv.h, by + rad)
                        var bestX = minX
                        var bestY = minY
                        var bestScore = -2.0
                        for (yy in minY..maxY2) {
                            for (xx in minX..maxX2) {
                                val score = referenceNcc(sLv, xx, yy, tLv, st)
                                if (score > bestScore) {
                                    bestScore = score
                                    bestX = xx
                                    bestY = yy
                                }
                            }
                        }
                        next.add(Match(bestX * curScale, bestY * curScale, bestScore))
                    }
                    positions = next
                    prevScale = curScale
                }
                return positions.map { Match(it.x + tpl.w / 2, it.y + tpl.h / 2, it.score) }.maxByOrNull { it.score }!!
            }

            // JIT 预热
            repeat(2) {
                legacyFullFind(updatedEdges, prepared.gray)
                TemplateMatcher.find(updatedEdges, prepared, 0.9, 1)
            }

            val runs = 3
            val t0 = System.nanoTime()
            var legacyHit = Match(0, 0, 0.0)
            repeat(runs) { legacyHit = legacyFullFind(updatedEdges, prepared.gray) }
            val legacyElapsedMs = (System.nanoTime() - t0) / 1_000_000.0 / runs

            val levelCache = HashMap<Int, Gray>()
            val provider: (Int) -> Gray = { sc -> levelCache.getOrPut(sc) { updatedEdges.downsample(sc) } }
            val ifCached: (Int) -> Gray? = { sc -> levelCache[sc] }

            val t1 = System.nanoTime()
            var fastHit = Match(0, 0, 0.0)
            repeat(runs) {
                levelCache.clear()
                fastHit = TemplateMatcher.find(
                    updatedEdges, prepared, 0.9, 1,
                    screenLevelProvider = provider,
                    screenLevelIfCached = ifCached
                ).single()
            }
            val fastElapsedMs = (System.nanoTime() - t1) / 1_000_000.0 / runs

            assertEquals(legacyHit.x, fastHit.x)
            assertEquals(legacyHit.y, fastHit.y)
            assertEquals(legacyHit.score, fastHit.score, 1e-12)
            println(
                "BENCHMARK 1080x1920 tpl=${tw}x$th: " +
                        "legacy=${"%.2f".format(legacyElapsedMs)}ms -> " +
                        "optimized=${"%.2f".format(fastElapsedMs)}ms " +
                        "(${String.format("%.1fx", legacyElapsedMs / max(0.01, fastElapsedMs))} speedup)"
            )
        }

        // 同时对比全屏边缘提取 vs 300x200 子区域条带边缘提取耗时
        val dummyArgb = IntArray(sw * sh) { idx -> 0xFF000000.toInt() or (rawScreen[idx] * 0x010101) }
        repeat(2) {
            referenceEdges(Gray(sw, sh, rawScreen))
            ShapePixels.edges(Gray(sw, sh, rawScreen))
            extractStripHaloEdges(dummyArgb, sw, sh, 300, 700, 600, 900)
        }
        val te0 = System.nanoTime()
        repeat(3) { referenceEdges(Gray(sw, sh, rawScreen)) }
        val legacyEdgeMs = (System.nanoTime() - te0) / 1_000_000.0 / 3
        val te1 = System.nanoTime()
        repeat(3) { ShapePixels.edges(Gray(sw, sh, rawScreen)) }
        val fastEdgeMs = (System.nanoTime() - te1) / 1_000_000.0 / 3
        val te2 = System.nanoTime()
        repeat(3) { extractStripHaloEdges(dummyArgb, sw, sh, 300, 700, 600, 900) }
        val regionEdgeMs = (System.nanoTime() - te2) / 1_000_000.0 / 3
        println(
            "BENCHMARK edges 1080x1920: legacyFull=${"%.2f".format(legacyEdgeMs)}ms -> " +
                    "optimizedFull=${"%.2f".format(fastEdgeMs)}ms, " +
                    "region300x200=${"%.2f".format(regionEdgeMs)}ms"
        )
        assertEquals(sw, screenEdges.w)
    }
}
