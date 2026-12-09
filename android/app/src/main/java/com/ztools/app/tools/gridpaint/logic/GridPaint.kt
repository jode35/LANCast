package com.ztools.app.tools.gridpaint.logic

import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln

/** 米字格里的一条线（单位坐标 0..1）。 */
enum class GridLineKind {
    /** 外框：灰、粗、实线。 */
    BORDER,

    /** 中间十字线：灰、中、实线。 */
    CROSS,

    /** 对角线：灰、中、虚线。 */
    DIAGONAL,
}

data class GridLine(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val kind: GridLineKind)

/** 毛笔一笔上的一个采样点（画布像素坐标 + 该点的笔宽）。 */
data class BrushPt(val x: Float, val y: Float, val width: Float)

/** 笔尖落点：竖椭圆，宽 = 笔宽/2，高 = 笔宽。只音的毛笔就是一串这样的椭圆拼出来的。 */
data class Dab(val x: Float, val y: Float, val rx: Float, val ry: Float)

/** 字条里的一项：一个写好的字 / 一个空格 / 一个换行。 */
enum class StripKind {
    CHAR,
    SPACE,
    NEWLINE,
}

/** 字条里一个字摆好的位置（像素坐标，size 是字的边长）。 */
data class Placed(val index: Int, val x: Float, val y: Float, val size: Float)

/** 字条排版结果：每个字的位置 + 整条的宽高（像素）。 */
data class StripLayout(val placements: List<Placed>, val width: Float, val height: Float)

/** 裁剪用的矩形（像素坐标，right/bottom 不含）。 */
data class TrimRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

/**
 * 写字板纯逻辑：米字格线条、毛笔（速度变粗细）、字条排版、内容裁剪。
 * 做法照只音 GridPaintView + 它用的毛笔库（hzhj libs）：
 * 笔宽基准 15dp，起笔 0.7 倍，写得越快笔越细；一笔是一串竖椭圆。
 * 不依赖 Android，可单元测试。
 */
object GridPaint {

    /** 米字格的灰色（只音原版 #C4C4C4）。 */
    const val GRID_COLOR_ARGB: Int = 0xFFC4C4C4.toInt()

    /**
     * 1 个 1:1 方格的米字格线条，共 8 条：
     * 外框 4 条（粗）+ 对角线 2 条（虚线）+ 十字线 2 条（实线）。
     */
    fun gridLines(): List<GridLine> = listOf(
        // 外框
        GridLine(0f, 0f, 1f, 0f, GridLineKind.BORDER),
        GridLine(1f, 0f, 1f, 1f, GridLineKind.BORDER),
        GridLine(1f, 1f, 0f, 1f, GridLineKind.BORDER),
        GridLine(0f, 1f, 0f, 0f, GridLineKind.BORDER),
        // 对角线（虚线）
        GridLine(0f, 0f, 1f, 1f, GridLineKind.DIAGONAL),
        GridLine(1f, 0f, 0f, 1f, GridLineKind.DIAGONAL),
        // 十字线
        GridLine(0.5f, 0f, 0.5f, 1f, GridLineKind.CROSS),
        GridLine(0f, 0.5f, 1f, 0.5f, GridLineKind.CROSS),
    )

    /** 是否一笔都没写（没有笔画，或笔画全是空的）。 */
    fun isEmpty(strokes: List<List<BrushPt>>): Boolean = strokes.all { it.isEmpty() }
}

/**
 * 毛笔：照只音用的毛笔库（AbstractC8428 + C8435）。
 *
 * 笔宽公式（m15174）：w = base × exp(ln(3.4) × (−(0.6×d + 0.4×prevD)))，
 * 其中 d = 0.008 × 本次移动距离。写得越快 d 越大，笔越细；写得慢就粗。
 * 起笔那一点的笔宽是基准的 0.7 倍。
 *
 * 一笔的画法（m15209）：相邻两点之间按距离插值，每步落一个竖椭圆
 * （宽 = 笔宽/2，高 = 笔宽），笔宽在两点之间线性过渡。
 */
object Brush {

    /** 起笔笔宽是基准的 0.7 倍。 */
    const val FIRST_WIDTH_FACTOR: Float = 0.7f

    /** 笔宽基准（只音原版 15dp，界面换算成像素后传进来）。 */
    const val BASE_WIDTH_DP: Float = 15f

    /** 本次移动距离换算成公式里的 d。 */
    fun distFactor(dist: Float): Float = 0.008f * dist

    /** 按速度算这一点的笔宽（base 是笔宽基准，prevD 是上一次的 d）。 */
    fun velocityWidth(baseWidth: Float, dist: Float, prevD: Float): Float {
        val d = distFactor(dist)
        val exponent = ln(3.4) * (-(0.6 * d + 0.4 * prevD))
        return (baseWidth * exp(exponent)).toFloat()
    }

    /** 两点之间插值落下的椭圆（步数照原版：笔宽 <6 按距离/2，>60 按距离/4，其余按距离/3，再 +1）。 */
    fun dabs(from: BrushPt, to: BrushPt, baseWidth: Float): List<Dab> {
        val dist = hypot(to.x - from.x, to.y - from.y)
        val divisor = when {
            baseWidth < 6f -> 2f
            baseWidth > 60f -> 4f
            else -> 3f
        }
        val steps = (dist / divisor).toInt() + 1
        val out = ArrayList<Dab>(steps + 1)
        for (k in 0..steps) {
            val t = k.toFloat() / steps
            val w = from.width + (to.width - from.width) * t
            out.add(
                Dab(
                    x = from.x + (to.x - from.x) * t,
                    y = from.y + (to.y - from.y) * t,
                    rx = w / 4f,
                    ry = w / 2f,
                ),
            )
        }
        return out
    }

    /** 一整笔落下的全部椭圆；只有一个点时就是一个椭圆点。 */
    fun strokeDabs(points: List<BrushPt>, baseWidth: Float): List<Dab> {
        if (points.isEmpty()) return emptyList()
        if (points.size == 1) {
            val p = points[0]
            return listOf(Dab(p.x, p.y, p.width / 4f, p.width / 2f))
        }
        val out = ArrayList<Dab>()
        for (i in 1 until points.size) {
            out.addAll(dabs(points[i - 1], points[i], baseWidth))
        }
        return out
    }
}

/** 字条排版：字从左往右排，排满换行；换行项直接另起一行；空格占位不画字。 */
fun layoutStrip(kinds: List<StripKind>, charPx: Float, spacePx: Float, maxWidthPx: Float): StripLayout {
    val placements = ArrayList<Placed>()
    var x = 0f
    var y = 0f
    fun newRow() {
        x = 0f
        y += charPx
    }
    for ((index, kind) in kinds.withIndex()) {
        when (kind) {
            StripKind.NEWLINE -> newRow()
            StripKind.SPACE -> {
                if (x > 0f && x + spacePx > maxWidthPx) newRow()
                x += spacePx
            }
            StripKind.CHAR -> {
                if (x > 0f && x + charPx > maxWidthPx) newRow()
                placements.add(Placed(index, x, y, charPx))
                x += charPx
            }
        }
    }
    val height = if (kinds.isEmpty()) 0f else y + charPx
    return StripLayout(placements, maxWidthPx, height)
}

/**
 * 内容裁剪：找像素里不是底色的最小包围盒，再往外扩 padding（照只音保存时的做法）。
 * 全是底色返回 null。
 */
fun trimBounds(pixels: IntArray, width: Int, height: Int, bg: Int, padding: Int): TrimRect? {
    var minX = width
    var minY = height
    var maxX = -1
    var maxY = -1
    for (row in 0 until height) {
        for (col in 0 until width) {
            if (pixels[row * width + col] != bg) {
                if (col < minX) minX = col
                if (col > maxX) maxX = col
                if (row < minY) minY = row
                if (row > maxY) maxY = row
            }
        }
    }
    if (maxX < 0) return null
    val left = (minX - padding).coerceIn(0, width)
    val top = (minY - padding).coerceIn(0, height)
    val right = (maxX + 1 + padding).coerceIn(0, width)
    val bottom = (maxY + 1 + padding).coerceIn(0, height)
    return TrimRect(left, top, right, bottom)
}
