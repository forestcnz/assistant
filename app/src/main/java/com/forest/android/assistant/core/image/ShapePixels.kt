package com.forest.android.assistant.core.image

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 为所有找图接口生成不依赖前景亮度的轮廓图与倍率模板。 */
internal object ShapePixels {
    fun edges(gray: TemplateMatcher.Gray): TemplateMatcher.Gray {
        if (gray.w <= 0 || gray.h <= 0) {
            return TemplateMatcher.Gray(gray.w, gray.h, IntArray(0), gray.checkCancelled)
        }
        val out = IntArray(gray.px.size)
        edgesFromHalo(
            haloGray = gray.px,
            haloStride = gray.w,
            haloW = gray.w,
            haloH = gray.h,
            offsetX = 0,
            offsetY = 0,
            out = out,
            outOffset = 0,
            outW = gray.w,
            outH = gray.h,
            checkCancelled = gray.checkCancelled
        )
        return TemplateMatcher.Gray(gray.w, gray.h, out, gray.checkCancelled)
    }

    /**
     * 从带 1px 边界邻域（已按原图范围裁剪）的灰度缓冲直接生成目标区域的轮廓像素，
     * 与整图先算 [edges] 再裁出子区域逐像素完全一致，避免区域找图时转换整屏像素。
     */
    fun edgesFromHalo(
        haloGray: IntArray,
        haloStride: Int,
        haloW: Int,
        haloH: Int,
        offsetX: Int,
        offsetY: Int,
        out: IntArray,
        outOffset: Int,
        outW: Int,
        outH: Int,
        checkCancelled: () -> Unit = {}
    ) {
        if (outW <= 0 || outH <= 0) return
        for (y in 0 until outH) {
            checkCancelled()
            val hy = offsetY + y
            val upY = if (hy > 0) hy - 1 else 0
            val dnY = if (hy + 1 < haloH) hy + 1 else haloH - 1
            val rowBase = hy * haloStride
            val upBase = upY * haloStride
            val dnBase = dnY * haloStride
            val dstBase = outOffset + y * outW

            if (outW == 1) {
                val hx = offsetX
                val leftX = if (hx > 0) hx - 1 else 0
                val rightX = if (hx + 1 < haloW) hx + 1 else haloW - 1
                val center = haloGray[rowBase + hx]
                // 分别取两侧差值的较大值，保留细笔画，也避免模板边缘与截图邻域不同而漏检。
                val horizontal = max(
                    abs(center - haloGray[rowBase + leftX]),
                    abs(center - haloGray[rowBase + rightX])
                )
                val vertical = max(
                    abs(center - haloGray[upBase + hx]),
                    abs(center - haloGray[dnBase + hx])
                )
                out[dstBase] = min(255, horizontal + vertical)
                continue
            }

            val rBase = rowBase + offsetX
            val uBase = upBase + offsetX
            val dBase = dnBase + offsetX

            val leftX0 = if (offsetX > 0) offsetX - 1 else 0
            val c0 = haloGray[rBase]
            val h0 = max(abs(c0 - haloGray[rowBase + leftX0]), abs(c0 - haloGray[rBase + 1]))
            val v0 = max(abs(c0 - haloGray[uBase]), abs(c0 - haloGray[dBase]))
            out[dstBase] = min(255, h0 + v0)

            val endX = outW - 1
            for (x in 1 until endX) {
                val center = haloGray[rBase + x]
                val hDiff = max(abs(center - haloGray[rBase + x - 1]), abs(center - haloGray[rBase + x + 1]))
                val vDiff = max(abs(center - haloGray[uBase + x]), abs(center - haloGray[dBase + x]))
                out[dstBase + x] = min(255, hDiff + vDiff)
            }

            val hxLast = offsetX + endX
            val rightXLast = if (hxLast + 1 < haloW) hxLast + 1 else haloW - 1
            val cLast = haloGray[rBase + endX]
            val hLast = max(abs(cLast - haloGray[rBase + endX - 1]), abs(cLast - haloGray[rowBase + rightXLast]))
            val vLast = max(abs(cLast - haloGray[uBase + endX]), abs(cLast - haloGray[dBase + endX]))
            out[dstBase + endX] = min(255, hLast + vLast)
        }
    }

    /** 原地将前 [count] 个 ARGB 像素转换为亮度值 (77R + 150G + 29B) >> 8。 */
    fun argbToGrayInPlace(pixels: IntArray, count: Int = pixels.size) {
        for (i in 0 until count) {
            val c = pixels[i]
            pixels[i] = (77 * ((c shr 16) and 0xFF) + 150 * ((c shr 8) and 0xFF) + 29 * (c and 0xFF)) shr 8
        }
    }

    fun scaled(gray: TemplateMatcher.Gray, scale: Double): TemplateMatcher.Gray {
        val w = max(1, (gray.w * scale).roundToInt())
        val h = max(1, (gray.h * scale).roundToInt())
        if (w == gray.w && h == gray.h) return gray
        val out = IntArray(w * h)
        val maxSrcX = (gray.w - 1).toDouble()
        val maxSrcY = (gray.h - 1).toDouble()
        val x0Arr = IntArray(w)
        val x1Arr = IntArray(w)
        val wxArr = DoubleArray(w)
        for (x in 0 until w) {
            val sx = ((x + 0.5) * gray.w / w - 0.5).coerceIn(0.0, maxSrcX)
            val x0 = sx.toInt()
            x0Arr[x] = x0
            x1Arr[x] = min(x0 + 1, gray.w - 1)
            wxArr[x] = sx - x0
        }
        val gpx = gray.px
        val gw = gray.w
        for (y in 0 until h) {
            gray.checkCancelled()
            val sy = ((y + 0.5) * gray.h / h - 0.5).coerceIn(0.0, maxSrcY)
            val y0 = sy.toInt()
            val y1 = min(y0 + 1, gray.h - 1)
            val wy = sy - y0
            val invWy = 1.0 - wy
            val row0 = y0 * gw
            val row1 = y1 * gw
            val dstRow = y * w
            for (x in 0 until w) {
                val x0 = x0Arr[x]
                val x1 = x1Arr[x]
                val wx = wxArr[x]
                val invWx = 1.0 - wx
                val top = gpx[row0 + x0] * invWx + gpx[row0 + x1] * wx
                val bottom = gpx[row1 + x0] * invWx + gpx[row1 + x1] * wx
                out[dstRow + x] = (top * invWy + bottom * wy).roundToInt()
            }
        }
        return TemplateMatcher.Gray(w, h, out, gray.checkCancelled)
    }
}
