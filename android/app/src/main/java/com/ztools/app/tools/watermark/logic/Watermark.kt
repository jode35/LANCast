package com.ztools.app.tools.watermark.logic

import kotlin.math.hypot

/**
 * 图片水印：把一段文字平铺满整张图（只音的做法，不是只盖一个角）。
 * 纯 Kotlin，可单元测试。画法照原版 WatermarkView.createWatermarkedBitmap 的思路（自己重写的 Kotlin 版）：
 * - 文字绕图中心旋转（默认 -30°），格子按半对角线扩出覆盖范围，旋转后角落也有水印
 * - 奇数行错开半个横间距（砖缝式）
 * - 横间距 = 字宽 + 字号×间距系数，纵间距 = 字高 + 字号×间距系数
 * - size 5-50 是只音预览里的像素字号：只音的 WatermarkView 在 1080p 手机上约 1080px 宽，
 *   生成时按图宽等比换算（REFERENCE_WIDTH = 1080）
 */
object Watermark {

    /** 只音预览宽参考值（像素）。 */
    const val REFERENCE_WIDTH = 1080f

    /** 一个水印的落点：drawText 的坐标（文字居中对齐，y 是基线）。 */
    data class Tile(val x: Float, val y: Float)

    /** size 滑杆值（5-50）换算成图上的字号（像素）。 */
    fun textSizePx(size: Float, imageWidth: Int): Float {
        require(imageWidth > 0) { "图宽必须大于 0" }
        return size * imageWidth / REFERENCE_WIDTH
    }

    /** 横向步长 = 字宽 + 字号×横间距系数。 */
    fun stepX(textWidth: Float, textSize: Float, spacingX: Float): Float =
        textWidth + textSize * spacingX

    /** 纵向步长 = 字高 + 字号×纵间距系数。 */
    fun stepY(textHeight: Float, textSize: Float, spacingY: Float): Float =
        textHeight + textSize * spacingY

    /**
     * 算出所有水印格子。旋转由调用方用 canvas.rotate 实现，格子只要盖满旋转后的范围：
     * 以图中心为圆心、半对角线为半径向外扩一个步长。奇数行横向错开半个步长。
     */
    fun tileGrid(width: Int, height: Int, stepX: Float, stepY: Float): List<Tile> {
        require(width > 0 && height > 0) { "宽高必须大于 0" }
        require(stepX > 0 && stepY > 0) { "步长必须大于 0" }
        val cx = width / 2f
        val cy = height / 2f
        val halfDiag = hypot(width.toFloat(), height.toFloat()) / 2f
        val startX = cx - halfDiag - stepX
        val endX = cx + halfDiag + stepX
        val startY = cy - halfDiag - stepY
        val endY = cy + halfDiag + stepY
        val out = mutableListOf<Tile>()
        var row = 0
        var y = startY
        while (y <= endY) {
            val offsetX = if (row % 2 == 0) 0f else stepX / 2f
            var x = startX + offsetX
            while (x <= endX) {
                out.add(Tile(x, y))
                x += stepX
            }
            row++
            y += stepY
        }
        return out
    }
}
