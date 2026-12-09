package com.ztools.app.tools.gridpaint

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ztools.app.tools.gridpaint.logic.Brush
import com.ztools.app.tools.gridpaint.logic.BrushPt
import com.ztools.app.tools.gridpaint.logic.GridPaint
import com.ztools.app.tools.gridpaint.logic.StripKind
import com.ztools.app.tools.gridpaint.logic.layoutStrip
import com.ztools.app.tools.gridpaint.logic.trimBounds
import com.ztools.app.tools.qrcode.data.ImageSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.hypot

/** 字条里的一项：写好的一个字（位图）/ 空格 / 换行。 */
sealed interface StripItem {
    data class Char(val bitmap: Bitmap) : StripItem
    object Space : StripItem
    object Newline : StripItem
}

/**
 * 写字板的 ViewModel（做法照只音 GridPaintActivity）：
 * 在米字格里用毛笔写一个字 → 点 ✓ 收到上面那条字条里 → 可以接着写下一个字，
 * 攒成一句话；保存导出的是整条字条（白底、按内容裁剪、留 20px 边）。
 * 字条和笔画存在 ViewModel 里，旋转屏幕不丢。
 */
class GridPaintViewModel(application: Application) : AndroidViewModel(application) {

    /** 一个字的位图边长（像素）。 */
    private val charBitmapSize = 512

    /** 字条里一个字的边长（只音原版 50dp，换算成像素）。 */
    private val density: Float = application.resources.displayMetrics.density

    /** 字条里一个空格的宽度（只音原版 50px）。 */
    private val spacePx = 50f

    /** 保存时内容裁剪往外留的边（只音原版 20px）。 */
    private val trimPadding = 20

    /** 画布边长（像素，界面量好后传进来）。 */
    var canvasSizePx: Float = 0f

    /** 笔宽基准（像素，15dp 换算后传进来）。 */
    var baseWidthPx: Float = Brush.BASE_WIDTH_DP * density

    private val _strokes = MutableStateFlow<List<List<BrushPt>>>(emptyList())
    val strokes: StateFlow<List<List<BrushPt>>> = _strokes.asStateFlow()

    private val _strip = MutableStateFlow<List<StripItem>>(emptyList())
    val strip: StateFlow<List<StripItem>> = _strip.asStateFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    /** 毛笔速度公式里的上一次 d（每笔起笔时清零）。 */
    private var prevD: Float = 0f

    /** 起笔：第一点的笔宽是基准的 0.7 倍。 */
    fun startStroke(x: Float, y: Float) {
        if (canvasSizePx <= 0f) return
        prevD = 0f
        val pt = BrushPt(x, y, baseWidthPx * Brush.FIRST_WIDTH_FACTOR)
        _strokes.update { it + listOf(listOf(pt)) }
    }

    /** 续笔：按移动速度算笔宽，写得越快越细。 */
    fun addPoint(x: Float, y: Float) {
        val current = _strokes.value
        val lastStroke = current.lastOrNull() ?: return
        val lastPt = lastStroke.lastOrNull() ?: return
        val dist = hypot(x - lastPt.x, y - lastPt.y)
        val width = Brush.velocityWidth(baseWidthPx, dist, prevD)
        prevD = Brush.distFactor(dist)
        val pt = BrushPt(x, y, width)
        _strokes.update {
            it.dropLast(1) + listOf(lastStroke + pt)
        }
    }

    /** 当前格子里有没有写东西。 */
    fun isGridEmpty(): Boolean = GridPaint.isEmpty(_strokes.value)

    /** ✓：把当前格子里的字收到字条里，格子清空写下一个。 */
    fun commitChar(onMessage: (String) -> Unit) {
        if (isGridEmpty()) {
            onMessage("先在格子里写一个字")
            return
        }
        if (canvasSizePx <= 0f) return
        val snapshot = _strokes.value.toList()
        val size = canvasSizePx
        val base = baseWidthPx
        viewModelScope.launch(Dispatchers.Default) {
            val bitmap = Bitmap.createBitmap(charBitmapSize, charBitmapSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint().apply {
                color = 0xFF000000.toInt()
                style = Paint.Style.FILL
                isAntiAlias = true
            }
            val scale = charBitmapSize / size
            val oval = RectF()
            for (stroke in snapshot) {
                for (dab in Brush.strokeDabs(stroke, base)) {
                    oval.set(
                        (dab.x - dab.rx) * scale,
                        (dab.y - dab.ry) * scale,
                        (dab.x + dab.rx) * scale,
                        (dab.y + dab.ry) * scale,
                    )
                    canvas.drawOval(oval, paint)
                }
            }
            _strip.update { it + StripItem.Char(bitmap) }
            _strokes.value = emptyList()
        }
    }

    /** 空格：字条里加一个空位。 */
    fun addSpace() {
        _strip.update { it + StripItem.Space }
    }

    /** 换行：字条另起一行。 */
    fun addNewline() {
        _strip.update { it + StripItem.Newline }
    }

    /** 退格：删掉字条里最后一项（字/空格/换行）。 */
    fun deleteLast(onMessage: (String) -> Unit) {
        if (_strip.value.isEmpty()) {
            onMessage("字条里还没有字")
            return
        }
        val removed = _strip.value.last()
        _strip.update { it.dropLast(1) }
        if (removed is StripItem.Char) {
            removed.bitmap.recycle()
        }
    }

    /** 清空：字条里的字全部删掉。 */
    fun clearAll() {
        val old = _strip.value
        _strip.value = emptyList()
        for (item in old) {
            if (item is StripItem.Char) {
                item.bitmap.recycle()
            }
        }
    }

    /** 保存到相册：导出整条字条（白底、按内容裁剪、留 20px 边）。 */
    fun saveStrip(stripWidthPx: Float, onMessage: (String) -> Unit) {
        val items = _strip.value
        if (items.isEmpty()) {
            onMessage("先写几个字再保存")
            return
        }
        if (_saving.value) return
        _saving.value = true
        val width = stripWidthPx.toInt().coerceAtLeast(1)
        val charPx = 50f * density
        val snapshot = items.toList()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val kinds = snapshot.map { item ->
                    when (item) {
                        is StripItem.Char -> StripKind.CHAR
                        StripItem.Space -> StripKind.SPACE
                        StripItem.Newline -> StripKind.NEWLINE
                    }
                }
                val layout = layoutStrip(kinds, charPx, spacePx, width.toFloat())
                val outHeight = layout.height.toInt().coerceAtLeast(1)
                val bitmap = Bitmap.createBitmap(width, outHeight, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                canvas.drawColor(0xFFFFFFFF.toInt())
                val paint = Paint().apply { isAntiAlias = true }
                for (placed in layout.placements) {
                    val charBitmap = (snapshot[placed.index] as? StripItem.Char)?.bitmap ?: continue
                    val dst = android.graphics.RectF(
                        placed.x, placed.y,
                        placed.x + placed.size, placed.y + placed.size,
                    )
                    canvas.drawBitmap(charBitmap, null, dst, paint)
                }
                val pixels = IntArray(width * outHeight)
                bitmap.getPixels(pixels, 0, width, 0, 0, width, outHeight)
                val trimmed = trimBounds(pixels, width, outHeight, 0xFFFFFFFF.toInt(), trimPadding)
                val finalBitmap = if (trimmed != null) {
                    Bitmap.createBitmap(
                        bitmap,
                        trimmed.left, trimmed.top,
                        trimmed.right - trimmed.left, trimmed.bottom - trimmed.top,
                    )
                } else {
                    bitmap
                }
                ImageSaver.saveToGallery(
                    getApplication(),
                    finalBitmap,
                    "gridpaint_${System.currentTimeMillis()}",
                )
                onMessage("已保存到相册 Pictures/瞬流")
            } catch (e: Exception) {
                onMessage("保存失败：${e.message ?: "未知错误"}")
            } finally {
                _saving.value = false
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        for (item in _strip.value) {
            if (item is StripItem.Char) {
                item.bitmap.recycle()
            }
        }
    }
}
