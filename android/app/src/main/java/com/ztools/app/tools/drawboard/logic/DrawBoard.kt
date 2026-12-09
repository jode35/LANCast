package com.ztools.app.tools.drawboard.logic

import kotlin.math.hypot

/** 画板上的一个点（像素坐标，相对于画布左上角）。 */
data class Pt(val x: Float, val y: Float)

/** 画笔类型（只音 画笔类型 弹窗里的 7 项）。 */
enum class BrushType(val label: String) {
    CURVE("曲线"),
    LINE("直线"),
    RECT("矩形"),
    CIRCLE("圆形"),
    ELLIPSE("椭圆形"),
    MOSAIC("马赛克"),
    ERASER("橡皮擦"),
}

/**
 * 一笔：点列 + 颜色 + 粗细 + 类型。
 * - 曲线 / 马赛克 / 橡皮：points 是整条路径的点列
 * - 直线 / 矩形 / 圆形 / 椭圆形：points 只有两个点 [起点， 终点]
 * [colorArgb] 是 ARGB Int（如 0xFF000000）；[widthPx] 是笔画粗细（像素）。
 */
data class DrawStroke(
    val points: List<Pt>,
    val colorArgb: Int,
    val widthPx: Float,
    val type: BrushType = BrushType.CURVE,
) {
    val isEraser: Boolean get() = type == BrushType.ERASER
}

/** 撤销/重做状态：done 是画板上的笔画，undone 是被撤销的（重做时拿回来）。 */
data class History(
    val done: List<DrawStroke> = emptyList(),
    val undone: List<DrawStroke> = emptyList(),
)

/** 图形框：左上角 + 宽高（起点终点归一化后的）。 */
data class ShapeRect(val left: Float, val top: Float, val width: Float, val height: Float)

/**
 * 简易画板纯逻辑：笔画数据、笔粗钳制、撤销/重做、图形几何、马赛克色块。
 * 不依赖 Android，可单元测试。
 */
object DrawBoard {

    /** 笔粗有效范围（像素）：只音 画笔大小 弹窗的滑杆 1-80。 */
    const val MIN_WIDTH_PX = 1f
    const val MAX_WIDTH_PX = 80f

    /** 默认笔粗（像素）：只音 画笔大小 弹窗的默认值 6。 */
    const val DEFAULT_WIDTH_PX = 6f

    /** 马赛克色块：8×8，4×4 的白/浅灰棋盘格（只音 drawboard_mosaic.png 的像素）。 */
    const val MOSAIC_TILE_SIZE = 8
    const val MOSAIC_WHITE = 0xE6FFFFFF.toInt()
    const val MOSAIC_GRAY = 0xE6EEEEEE.toInt()

    /** 笔粗钳到有效范围。 */
    fun clampWidth(widthPx: Float): Float = widthPx.coerceIn(MIN_WIDTH_PX, MAX_WIDTH_PX)

    /** 一笔的点数。 */
    fun pointCount(stroke: DrawStroke): Int = stroke.points.size

    /** 全部笔画的总点数。 */
    fun totalPoints(strokes: List<DrawStroke>): Int = strokes.sumOf { it.points.size }

    /** 橡皮笔画的数量。 */
    fun eraserCount(strokes: List<DrawStroke>): Int = strokes.count { it.isEraser }

    /** 是否一笔都没画（没有笔画，或笔画全是空的）。 */
    fun isEmpty(strokes: List<DrawStroke>): Boolean = strokes.all { it.points.isEmpty() }

    /** 加一笔：进 done，同时清空 undone（新笔画后不能再重做）。 */
    fun addStroke(history: History, stroke: DrawStroke): History =
        history.copy(done = history.done + stroke, undone = emptyList())

    /** 撤销：最后一笔从 done 移到 undone。 */
    fun undo(history: History): History {
        if (history.done.isEmpty()) return history
        return History(
            done = history.done.dropLast(1),
            undone = listOf(history.done.last()) + history.undone,
        )
    }

    /** 重做：把最近撤销的一笔从 undone 移回 done。 */
    fun redo(history: History): History {
        if (history.undone.isEmpty()) return history
        return History(
            done = history.done + history.undone.first(),
            undone = history.undone.drop(1),
        )
    }

    /** 清空画板：两边都清。 */
    fun clear(history: History): History = History()

    /** 起点终点归一化成图形框（矩形/椭圆用）。 */
    fun shapeRect(start: Pt, end: Pt): ShapeRect {
        val left = minOf(start.x, end.x)
        val top = minOf(start.y, end.y)
        return ShapeRect(left, top, kotlin.math.abs(end.x - start.x), kotlin.math.abs(end.y - start.y))
    }

    /** 圆形半径：起点是圆心，终点在圆上。 */
    fun circleRadius(center: Pt, onCircle: Pt): Float = hypot(onCircle.x - center.x, onCircle.y - center.y)

    /** 马赛克色块里 (x, y) 位置的像素：4×4 白/浅灰棋盘格。 */
    fun mosaicPixel(x: Int, y: Int): Int {
        val blockX = (x / 4) % 2
        val blockY = (y / 4) % 2
        return if (blockX == blockY) MOSAIC_WHITE else MOSAIC_GRAY
    }

    /** 整块 8×8 马赛克色块（按行排的 ARGB Int，64 个）。 */
    fun mosaicTile(): IntArray =
        IntArray(MOSAIC_TILE_SIZE * MOSAIC_TILE_SIZE) { i ->
            mosaicPixel(i % MOSAIC_TILE_SIZE, i / MOSAIC_TILE_SIZE)
        }
}
