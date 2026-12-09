package com.ztools.app.tools.blur.logic

import kotlin.math.max

/**
 * 高斯模糊：三遍盒式模糊近似高斯模糊。纯 Kotlin，可单元测试。
 *
 * 像素是 ARGB Int 数组（每像素 0xAARRGGBB），行优先排列。
 * - radius = 0：原样返回，不改动
 * - radius 越大越模糊；三遍盒式模糊的分布接近高斯
 * - 边缘用 clamp（取最近的有效像素），不出现黑边
 * - alpha 通道不参与模糊，原样保留
 */
object ImageBlur {

    fun blur(pixels: IntArray, width: Int, height: Int, radius: Int): IntArray {
        require(pixels.size == width * height) { "像素数组大小与宽高不符" }
        require(width > 0 && height > 0) { "宽高必须大于 0" }
        val r = radius.coerceAtLeast(0)
        if (r == 0) return pixels.copyOf()
        var src = pixels.copyOf()
        var dst = IntArray(pixels.size)
        repeat(3) {
            boxBlurHorizontal(src, dst, width, height, r)
            boxBlurVertical(dst, src, width, height, r)
        }
        return src
    }

    /** 水平一遍盒式模糊（滑动窗口求和，O(n)）。 */
    private fun boxBlurHorizontal(src: IntArray, dst: IntArray, width: Int, height: Int, radius: Int) {
        val diameter = radius * 2 + 1
        for (y in 0 until height) {
            val rowStart = y * width
            var sumR = 0
            var sumG = 0
            var sumB = 0
            for (i in -radius..radius) {
                val px = src[rowStart + clamp(i, 0, width - 1)]
                sumR += (px shr 16) and 0xFF
                sumG += (px shr 8) and 0xFF
                sumB += px and 0xFF
            }
            for (x in 0 until width) {
                val alpha = src[rowStart + x] ushr 24
                dst[rowStart + x] = (alpha shl 24) or
                    ((sumR / diameter) shl 16) or
                    ((sumG / diameter) shl 8) or
                    (sumB / diameter)
                val outX = clamp(x - radius, 0, width - 1)
                val inX = clamp(x + radius + 1, 0, width - 1)
                val outPx = src[rowStart + outX]
                val inPx = src[rowStart + inX]
                sumR += ((inPx shr 16) and 0xFF) - ((outPx shr 16) and 0xFF)
                sumG += ((inPx shr 8) and 0xFF) - ((outPx shr 8) and 0xFF)
                sumB += (inPx and 0xFF) - (outPx and 0xFF)
            }
        }
    }

    /** 垂直一遍盒式模糊（滑动窗口求和，O(n)）。 */
    private fun boxBlurVertical(src: IntArray, dst: IntArray, width: Int, height: Int, radius: Int) {
        val diameter = radius * 2 + 1
        for (x in 0 until width) {
            var sumR = 0
            var sumG = 0
            var sumB = 0
            for (i in -radius..radius) {
                val px = src[clamp(i, 0, height - 1) * width + x]
                sumR += (px shr 16) and 0xFF
                sumG += (px shr 8) and 0xFF
                sumB += px and 0xFF
            }
            for (y in 0 until height) {
                val alpha = src[y * width + x] ushr 24
                dst[y * width + x] = (alpha shl 24) or
                    ((sumR / diameter) shl 16) or
                    ((sumG / diameter) shl 8) or
                    (sumB / diameter)
                val outY = clamp(y - radius, 0, height - 1)
                val inY = clamp(y + radius + 1, 0, height - 1)
                val outPx = src[outY * width + x]
                val inPx = src[inY * width + x]
                sumR += ((inPx shr 16) and 0xFF) - ((outPx shr 16) and 0xFF)
                sumG += ((inPx shr 8) and 0xFF) - ((outPx shr 8) and 0xFF)
                sumB += (inPx and 0xFF) - (outPx and 0xFF)
            }
        }
    }

    private fun clamp(value: Int, min: Int, max: Int): Int = max(min, minOf(max, value))
}
