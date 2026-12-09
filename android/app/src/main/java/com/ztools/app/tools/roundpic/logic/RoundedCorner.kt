package com.ztools.app.tools.roundpic.logic

import kotlin.math.sqrt

/**
 * 圆角图片：把四角切成圆角，角外变透明。纯 Kotlin，可单元测试。
 *
 * - radius 是圆角半径（像素），超过宽高一半时按一半算
 * - radius = 0：原图不动
 * - 判断用像素中心点到最近圆角圆心的距离
 * - 输出是 PNG 透明角（保存走 ImageSaver，本来就是 PNG）
 */
object RoundedCorner {

    /** 像素中心是否在圆角矩形内。 */
    fun isInside(x: Int, y: Int, width: Int, height: Int, radius: Int): Boolean {
        val r = radius.coerceIn(0, minOf(width, height) / 2)
        if (r == 0) return true
        val cx = x + 0.5
        val cy = y + 0.5
        // 左右两条竖带、上下两条横带都在矩形内
        if (cx in r.toDouble()..(width - r).toDouble()) return true
        if (cy in r.toDouble()..(height - r).toDouble()) return true
        // 四个角：到圆心的距离 <= 半径
        val cornerX = if (cx < r) r.toDouble() else (width - r).toDouble()
        val cornerY = if (cy < r) r.toDouble() else (height - r).toDouble()
        val dx = cx - cornerX
        val dy = cy - cornerY
        return sqrt(dx * dx + dy * dy) <= r
    }

    /** 角外像素的 alpha 置 0，角内原样。返回新数组，原数组不动。 */
    fun apply(pixels: IntArray, width: Int, height: Int, radius: Int): IntArray {
        require(pixels.size == width * height) { "像素数组大小与宽高不符" }
        val out = pixels.copyOf()
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (!isInside(x, y, width, height, radius)) {
                    out[y * width + x] = out[y * width + x] and 0x00FFFFFF
                }
            }
        }
        return out
    }
}
