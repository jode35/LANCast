package com.ztools.app.tools.textimage.logic

/**
 * 图片文字化：把整张图铺满文字，每个字取它所在位置原图的颜色。
 * 纯 Kotlin，可单元测试。
 *
 * 做法照原版 TextMatrixUtils.m28972 的思路（自己重写的 Kotlin 版）：
 * - 图按原尺寸铺字，不缩放
 * - 行高 = 字体的 descent - ascent，字宽 = 第一个字的宽度
 * - 每个格子取中心点那个像素的颜色来画字，超出边界时取边上最后一个像素
 * - 文字按顺序循环铺（第 n 个格子用 text[n % text.length]）
 */
object TextImage {

    data class Cell(val x: Float, val y: Float, val sampleX: Int, val sampleY: Int, val charIndex: Int)

    /**
     * 算出所有格子：x/y 是画字的左上角，sampleX/sampleY 是取色的中心点，
     * charIndex 是该格子用的文字下标（已循环）。
     */
    fun cells(
        width: Int,
        height: Int,
        rowHeight: Float,
        charWidth: Float,
        textLength: Int,
    ): List<Cell> {
        require(width > 0 && height > 0) { "宽高必须大于 0" }
        require(rowHeight > 0 && charWidth > 0) { "行高和字宽必须大于 0" }
        require(textLength > 0) { "文字不能为空" }
        val out = mutableListOf<Cell>()
        var index = 0
        var y = 0f
        while (y < height) {
            var x = 0f
            while (x < width) {
                var sampleX = (x + charWidth / 2f).toInt()
                var sampleY = (rowHeight / 2f + y).toInt()
                if (sampleX >= width) sampleX = width - 1
                if (sampleY >= height) sampleY = height - 1
                out.add(Cell(x, y, sampleX, sampleY, index % textLength))
                index++
                x += charWidth
            }
            y += rowHeight
        }
        return out
    }

    /** 取色点钳到图内。 */
    fun clampSample(value: Int, max: Int): Int = value.coerceIn(0, max - 1)
}
