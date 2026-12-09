package com.ztools.app.tools.mirage.logic

import kotlin.math.roundToInt

/**
 * 隐藏图制作（幻影坦克）：把两张图按灰度融合成一张图。
 * 在白色背景下看到表图，在黑色背景下看到里图。纯 Kotlin，可单元测试。
 *
 * 算法逐行对齐原版 MirageTankHelper.m28923（整数运算，原版就是这么算的）：
 * 1. 两张图各转灰度：gray = (int)(0.299*R + 0.587*G + 0.114*B)（截断，不是四舍五入）
 * 2. iRed = (int)(gray表 * f)，钳到 0-255；iRed2 = gray里 / 2（整数除法）
 * 3. alpha = clamp(255 - (iRed/2 + 128) + iRed2)
 * 4. grayOut = alpha > 0 时 (iRed2 * 255) / alpha，钳到 255；alpha == 0 时 grayOut = 0
 * 5. 输出像素 = (alpha, grayOut, grayOut, grayOut)
 *
 * 注意第 4 步：分子是 gray里/2，不是 gray里。之前版本写成了 gray里*255/alpha，
 * 输出亮了整整一倍，里图在黑底下发白、表图在白底下被冲淡，这就是用户测出的问题。
 * f 有效范围是原版的 0.0-1.0，默认 1.0。
 */
object MirageTank {

    /**
     * 融合两张同样尺寸的图片。
     * @param surfacePixels 表图像素（白底下看到的图），ARGB Int 数组，行优先
     * @param hiddenPixels 里图像素（黑底下看到的图），同尺寸
     * @param factor 强度系数，默认 1.0，有效范围 0.0-1.0
     */
    fun blend(
        surfacePixels: IntArray,
        hiddenPixels: IntArray,
        factor: Float = 1.0f,
    ): IntArray {
        require(surfacePixels.size == hiddenPixels.size) { "两张图尺寸必须一致" }
        val out = IntArray(surfacePixels.size)
        for (i in surfacePixels.indices) {
            val g1 = grayTrunc(surfacePixels[i])
            val g2 = grayTrunc(hiddenPixels[i])
            // 原版：iRed = (int)(gray1 * f)，再钳 0-255
            val iRed = (g1 * factor).toInt().coerceIn(0, 255)
            // 原版：iRed2 = gray2 / 2（整数除法）
            val iRed2 = g2 / 2
            val alpha = (255 - (iRed / 2 + 128) + iRed2).coerceIn(0, 255)
            val grayOut = if (alpha == 0) {
                0
            } else {
                (iRed2 * 255 / alpha).coerceIn(0, 255)
            }
            out[i] = (alpha shl 24) or (grayOut shl 16) or (grayOut shl 8) or grayOut
        }
        return out
    }

    /** 原版灰度算法：(int) 截断，和 Color.red/green/blue 的 (int) 强制转换一致。 */
    fun grayTrunc(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (0.299 * r + 0.587 * g + 0.114 * b).toInt().coerceIn(0, 255)
    }

    /** ARGB 像素转灰度（0-255），四舍五入（保留给外部调用，blend 内部用截断版）。 */
    fun grayOf(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (0.299f * r + 0.587f * g + 0.114f * b).roundToInt().coerceIn(0, 255)
    }
}
