package com.ztools.app.tools.sketch.logic

import com.ztools.app.tools.blur.logic.ImageBlur

/**
 * 图片转素描：灰度 → 反色 → 高斯模糊 → 颜色减淡。纯 Kotlin，可单元测试。
 *
 * 经典铅笔素描做法：
 * 1. 每像素转灰度：gray = 0.299R + 0.587G + 0.114B
 * 2. 反色：inv = 255 - gray，再做高斯模糊（复用 ImageBlur，三遍盒式模糊）
 * 3. 颜色减淡：out = gray * 255 / (255 - blurredInv)，钳到 255；
 *    blurredInv == 255 时 out = 255（分母为 0 的约定）
 *
 * 效果：平坦区域洗成白纸色，只有边缘和纹理处留灰线。
 */
object ImageSketch {

    fun sketch(pixels: IntArray, width: Int, height: Int, blurRadius: Int = 3): IntArray {
        require(pixels.size == width * height) { "像素数组大小与宽高不符" }
        val gray = IntArray(pixels.size) { i ->
            val px = pixels[i]
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            (0.299 * r + 0.587 * g + 0.114 * b).toInt()
        }
        val inverted = IntArray(pixels.size) { i ->
            val v = 255 - gray[i]
            0xFF000000.toInt() or (v shl 16) or (v shl 8) or v
        }
        val blurred = ImageBlur.blur(inverted, width, height, blurRadius)
        val out = IntArray(pixels.size) { i ->
            val alpha = pixels[i] ushr 24
            val blurredInv = (blurred[i] shr 16) and 0xFF
            val denom = 255 - blurredInv
            val value = if (denom <= 0) 255 else minOf(255, gray[i] * 255 / denom)
            (alpha shl 24) or (value shl 16) or (value shl 8) or value
        }
        return out
    }
}
