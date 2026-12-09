package com.ztools.app.tools.imagestitch.logic

/**
 * 图片拼接：多张图横向或竖向拼成一张图。纯 Kotlin，可单元测试。
 *
 * 规则（通用做法，不依赖原版代码）：
 * - 横向：输出宽 = 各图宽之和 + 间距*(n-1)，输出高 = 各图最高的；每张图在交叉方向上居中放
 * - 竖向：输出高 = 各图高之和 + 间距*(n-1)，输出宽 = 各图最宽的；每张图在交叉方向上居中放
 * - 间距 gap >= 0，空出来那部分留白（保存时填白色）
 * - 至少 2 张图才能拼，少于 2 张返回 null
 */
object ImageStitch {

    enum class Direction { HORIZONTAL, VERTICAL }

    data class Size(val width: Int, val height: Int) {
        init {
            require(width > 0 && height > 0) { "图片尺寸必须大于 0" }
        }
    }

    data class Placement(val x: Int, val y: Int, val width: Int, val height: Int)

    data class Layout(val output: Size, val placements: List<Placement>)

    fun layout(sizes: List<Size>, direction: Direction, gap: Int = 0): Layout? {
        if (sizes.size < 2) return null
        val g = gap.coerceAtLeast(0)
        return when (direction) {
            Direction.HORIZONTAL -> {
                val width = sizes.sumOf { it.width } + g * (sizes.size - 1)
                val height = sizes.maxOf { it.height }
                var x = 0
                val placements = sizes.map { size ->
                    val p = Placement(x, (height - size.height) / 2, size.width, size.height)
                    x += size.width + g
                    p
                }
                Layout(Size(width, height), placements)
            }
            Direction.VERTICAL -> {
                val width = sizes.maxOf { it.width }
                val height = sizes.sumOf { it.height } + g * (sizes.size - 1)
                var y = 0
                val placements = sizes.map { size ->
                    val p = Placement((width - size.width) / 2, y, size.width, size.height)
                    y += size.height + g
                    p
                }
                Layout(Size(width, height), placements)
            }
        }
    }
}
