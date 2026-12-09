package com.ztools.app.tools.drawboard

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.ztools.app.tools.ToolContext
import com.ztools.app.tools.drawboard.logic.BrushType
import com.ztools.app.tools.drawboard.logic.DrawBoard
import com.ztools.app.tools.drawboard.logic.DrawStroke
import com.ztools.app.tools.drawboard.logic.History
import com.ztools.app.tools.drawboard.logic.Pt
import com.ztools.app.tools.qrcode.data.ImageSaver
import com.ztools.app.tools.qrcode.ui.QrColorPickerDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 画笔类型对应的工具栏图标（只音的画笔类型弹窗选完后，工具栏图标也会跟着变）。 */
private fun brushTypeIcon(type: BrushType): ImageVector = when (type) {
    BrushType.CURVE -> Icons.Filled.Brush
    BrushType.LINE -> Icons.Filled.Remove
    BrushType.RECT -> Icons.Filled.CropSquare
    BrushType.CIRCLE -> Icons.Filled.Circle
    BrushType.ELLIPSE -> Icons.Outlined.Circle
    BrushType.MOSAIC -> Icons.Filled.GridOn
    BrushType.ERASER -> Icons.Filled.DeleteSweep
}

/** 一笔的点列转成 Compose 的 Path（曲线/马赛克/橡皮用）。 */
private fun pathFrom(points: List<Pt>): Path {
    val path = Path()
    points.forEachIndexed { index, pt ->
        if (index == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
    }
    return path
}

/** 在 Compose 画布上画一笔。 */
private fun DrawScope.drawStroke(stroke: DrawStroke, mosaicBrush: ShaderBrush) {
    if (stroke.points.isEmpty()) return
    val start = stroke.points.first()
    val end = stroke.points.last()
    val width = stroke.widthPx
    val style = Stroke(width = width, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    when (stroke.type) {
        BrushType.CURVE, BrushType.MOSAIC, BrushType.ERASER -> {
            // 屏幕上橡皮用白底色覆盖（画板底色是纯白，视觉上就是擦除）；保存时真擦除。
            val brush = when (stroke.type) {
                BrushType.MOSAIC -> mosaicBrush
                else -> null
            }
            if (stroke.points.size == 1) {
                if (brush != null) {
                    drawCircle(brush = brush, radius = width / 2f, center = Offset(start.x, start.y))
                } else {
                    val color = if (stroke.isEraser) Color.White else Color(stroke.colorArgb)
                    drawCircle(color = color, radius = width / 2f, center = Offset(start.x, start.y))
                }
            } else {
                val path = pathFrom(stroke.points)
                if (brush != null) {
                    drawPath(path = path, brush = brush, style = style)
                } else {
                    val color = if (stroke.isEraser) Color.White else Color(stroke.colorArgb)
                    drawPath(path = path, color = color, style = style)
                }
            }
        }
        BrushType.LINE -> {
            drawLine(
                color = Color(stroke.colorArgb),
                start = Offset(start.x, start.y),
                end = Offset(end.x, end.y),
                strokeWidth = width,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
        }
        BrushType.RECT -> {
            val r = DrawBoard.shapeRect(start, end)
            drawRect(
                color = Color(stroke.colorArgb),
                topLeft = Offset(r.left, r.top),
                size = Size(r.width, r.height),
                style = style,
            )
        }
        BrushType.CIRCLE -> {
            drawCircle(
                color = Color(stroke.colorArgb),
                radius = DrawBoard.circleRadius(start, end),
                center = Offset(start.x, start.y),
                style = style,
            )
        }
        BrushType.ELLIPSE -> {
            val r = DrawBoard.shapeRect(start, end)
            drawOval(
                color = Color(stroke.colorArgb),
                topLeft = Offset(r.left, r.top),
                size = Size(r.width, r.height),
                style = style,
            )
        }
    }
}

/** 在 Bitmap 的 Canvas 上画一笔（保存用，按比例缩放）。 */
private fun drawStrokeOnBitmap(
    canvas: android.graphics.Canvas,
    stroke: DrawStroke,
    scale: Float,
    drawPaint: Paint,
    clearPaint: Paint,
    mosaicPaint: Paint,
) {
    if (stroke.points.isEmpty()) return
    val start = stroke.points.first()
    val end = stroke.points.last()
    val w = stroke.widthPx * scale
    when (stroke.type) {
        BrushType.CURVE, BrushType.MOSAIC, BrushType.ERASER -> {
            val paint = when (stroke.type) {
                BrushType.MOSAIC -> mosaicPaint.apply { strokeWidth = w }
                BrushType.ERASER -> clearPaint.apply { strokeWidth = w }
                else -> drawPaint.apply {
                    color = stroke.colorArgb
                    strokeWidth = w
                }
            }
            if (stroke.points.size == 1) {
                canvas.drawCircle(start.x * scale, start.y * scale, w / 2f, paint)
            } else {
                val path = android.graphics.Path()
                stroke.points.forEachIndexed { index, pt ->
                    val x = pt.x * scale
                    val y = pt.y * scale
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                canvas.drawPath(path, paint)
            }
        }
        BrushType.LINE -> {
            drawPaint.apply {
                color = stroke.colorArgb
                strokeWidth = w
            }
            canvas.drawLine(start.x * scale, start.y * scale, end.x * scale, end.y * scale, drawPaint)
        }
        BrushType.RECT -> {
            drawPaint.apply {
                color = stroke.colorArgb
                strokeWidth = w
            }
            val r = DrawBoard.shapeRect(start, end)
            canvas.drawRect(r.left * scale, r.top * scale, (r.left + r.width) * scale, (r.top + r.height) * scale, drawPaint)
        }
        BrushType.CIRCLE -> {
            drawPaint.apply {
                color = stroke.colorArgb
                strokeWidth = w
            }
            canvas.drawCircle(start.x * scale, start.y * scale, DrawBoard.circleRadius(start, end) * scale, drawPaint)
        }
        BrushType.ELLIPSE -> {
            drawPaint.apply {
                color = stroke.colorArgb
                strokeWidth = w
            }
            val r = DrawBoard.shapeRect(start, end)
            val oval = android.graphics.RectF(r.left * scale, r.top * scale, (r.left + r.width) * scale, (r.top + r.height) * scale)
            canvas.drawOval(oval, drawPaint)
        }
    }
}

/** History 的 rememberSaveable 存法：一笔一行 "类型|颜色|粗细|x,y;x,y"，首行是 done 的笔数。 */
private val HistorySaver: Saver<History, List<String>> = Saver(
    save = { history ->
        val out = mutableListOf(history.done.size.toString())
        (history.done + history.undone).forEach { stroke ->
            out.add(buildString {
                append(stroke.type.ordinal)
                append('|')
                append(stroke.colorArgb)
                append('|')
                append(stroke.widthPx)
                append('|')
                stroke.points.forEachIndexed { index, pt ->
                    if (index > 0) append(';')
                    append(pt.x)
                    append(',')
                    append(pt.y)
                }
            })
        }
        out
    },
    restore = { list ->
        val doneCount = list.firstOrNull()?.toIntOrNull() ?: 0
        val strokes = list.drop(1).mapNotNull { line ->
            val parts = line.split('|')
            if (parts.size < 4) return@mapNotNull null
            val type = BrushType.entries.getOrNull(parts[0].toIntOrNull() ?: 0) ?: BrushType.CURVE
            val color = parts[1].toIntOrNull() ?: 0xFF000000.toInt()
            val width = parts[2].toFloatOrNull() ?: DrawBoard.DEFAULT_WIDTH_PX
            val points = parts[3].split(';').mapNotNull { pair ->
                val xy = pair.split(',')
                if (xy.size != 2) null
                else {
                    val x = xy[0].toFloatOrNull() ?: return@mapNotNull null
                    val y = xy[1].toFloatOrNull() ?: return@mapNotNull null
                    Pt(x, y)
                }
            }
            DrawStroke(points, color, width, type)
        }
        History(strokes.take(doneCount), strokes.drop(doneCount))
    },
)

/**
 * 简易画板（只音的做法）：整屏画布 + 底部工具条。
 * 工具条：撤销、重做、画笔类型（曲线/直线/矩形/圆形/椭圆形/马赛克/橡皮擦）、
 * 颜色（丰富的选色弹窗）、画笔大小、清空；底部另有保存到相册。
 * 马赛克是 8×8 白/浅灰棋盘格纹理的笔；笔画数据可保存，旋转屏幕不丢画。
 */
@Composable
fun DrawBoardScreen(ctx: ToolContext) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var history by rememberSaveable(stateSaver = HistorySaver) { mutableStateOf(History()) }
    var currentStroke by remember { mutableStateOf<DrawStroke?>(null) }
    var selectedColorArgb by rememberSaveable { mutableStateOf(0xFF000000.toInt()) }
    var brushType by rememberSaveable { mutableStateOf(BrushType.CURVE) }
    var widthPx by rememberSaveable { mutableFloatStateOf(DrawBoard.DEFAULT_WIDTH_PX) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var saving by remember { mutableStateOf(false) }
    var showTypeDialog by remember { mutableStateOf(false) }
    var showSizeDialog by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }

    val mosaicBitmap = remember {
        Bitmap.createBitmap(
            DrawBoard.MOSAIC_TILE_SIZE,
            DrawBoard.MOSAIC_TILE_SIZE,
            Bitmap.Config.ARGB_8888,
        ).apply {
            setPixels(DrawBoard.mosaicTile(), 0, DrawBoard.MOSAIC_TILE_SIZE, 0, 0, DrawBoard.MOSAIC_TILE_SIZE, DrawBoard.MOSAIC_TILE_SIZE)
        }
    }
    val mosaicBrush = remember(mosaicBitmap) {
        ShaderBrush(BitmapShader(mosaicBitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT))
    }
    val mosaicPaint = remember(mosaicBitmap) {
        Paint().apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            isAntiAlias = true
            shader = BitmapShader(mosaicBitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }

    fun toast(message: String) {
        scope.launch { ctx.snackbar.showSnackbar(message) }
    }

    fun save() {
        if (DrawBoard.isEmpty(history.done)) {
            toast("先在画板上画点什么")
            return
        }
        if (canvasSize.width <= 0 || canvasSize.height <= 0 || saving) return
        saving = true
        val snapshot = history.done.toList()
        val size = canvasSize
        scope.launch(Dispatchers.IO) {
            try {
                // 先画到透明底 Bitmap：橡皮用 CLEAR 真擦除；画布全尺寸导出，不缩放（严格无损）
                val outWidth = size.width
                val outHeight = size.height
                val scale = 1f
                val layer = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
                val layerCanvas = android.graphics.Canvas(layer)
                val clearPaint = Paint().apply {
                    xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                    style = Paint.Style.STROKE
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                    isAntiAlias = true
                }
                val drawPaint = Paint().apply {
                    style = Paint.Style.STROKE
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                    isAntiAlias = true
                }
                for (stroke in snapshot) {
                    drawStrokeOnBitmap(layerCanvas, stroke, scale, drawPaint, clearPaint, mosaicPaint)
                }
                // 再把透明层贴到白底上，得到最终 PNG
                val bitmap = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bitmap)
                canvas.drawColor(android.graphics.Color.WHITE)
                canvas.drawBitmap(layer, 0f, 0f, null)
                ImageSaver.saveToGallery(context, bitmap, "drawboard_${System.currentTimeMillis()}")
                toast("已保存到相册 Pictures/瞬流")
            } catch (e: OutOfMemoryError) {
                toast("图片太大，内存不足")
            } catch (e: Exception) {
                toast("保存失败：${e.message ?: "未知错误"}")
            } finally {
                saving = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Canvas(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.White)
                .onSizeChanged { canvasSize = it }
                .pointerInput(brushType, selectedColorArgb, widthPx) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            currentStroke = DrawStroke(
                                listOf(Pt(offset.x, offset.y)),
                                selectedColorArgb,
                                widthPx,
                                brushType,
                            )
                        },
                        onDragEnd = {
                            currentStroke?.let { history = DrawBoard.addStroke(history, it) }
                            currentStroke = null
                        },
                        onDragCancel = { currentStroke = null },
                        onDrag = { change, _ ->
                            val pt = Pt(change.position.x, change.position.y)
                            val cur = currentStroke ?: return@detectDragGestures
                            currentStroke = when (cur.type) {
                                BrushType.LINE, BrushType.RECT, BrushType.CIRCLE, BrushType.ELLIPSE ->
                                    cur.copy(points = listOf(cur.points.first(), pt))
                                else -> cur.copy(points = cur.points + pt)
                            }
                        },
                    )
                },
        ) {
            for (stroke in history.done) {
                drawStroke(stroke, mosaicBrush)
            }
            currentStroke?.let { drawStroke(it, mosaicBrush) }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 3.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { history = DrawBoard.undo(history) },
                        enabled = history.done.isNotEmpty(),
                    ) { Icon(Icons.Filled.Undo, contentDescription = "撤销") }
                    IconButton(
                        onClick = { history = DrawBoard.redo(history) },
                        enabled = history.undone.isNotEmpty(),
                    ) { Icon(Icons.Filled.Redo, contentDescription = "重做") }
                    IconButton(onClick = { showTypeDialog = true }) {
                        Icon(brushTypeIcon(brushType), contentDescription = "画笔类型：${brushType.label}")
                    }
                    IconButton(onClick = { showPicker = true }) {
                        Icon(Icons.Filled.Palette, contentDescription = "颜色")
                    }
                    IconButton(onClick = { showSizeDialog = true }) {
                        Icon(Icons.Filled.FormatSize, contentDescription = "画笔大小")
                    }
                    IconButton(
                        onClick = { history = DrawBoard.clear(history) },
                        enabled = history.done.isNotEmpty() || history.undone.isNotEmpty(),
                    ) { Icon(Icons.Filled.Delete, contentDescription = "清空") }
                }
            }
        }
        Button(
            onClick = { save() },
            enabled = !saving,
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 16.dp),
        ) { Text(if (saving) "保存中…" else "保存到相册") }
        Spacer(Modifier.height(16.dp))
    }

    if (showTypeDialog) {
        var picked by remember(showTypeDialog) { mutableStateOf(brushType) }
        AlertDialog(
            onDismissRequest = { showTypeDialog = false },
            title = { Text("画笔类型") },
            text = {
                Column {
                    BrushType.entries.forEach { type ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { picked = type }.padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = picked == type, onClick = { picked = type })
                            Spacer(Modifier.width(8.dp))
                            Icon(brushTypeIcon(type), contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(type.label)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    brushType = picked
                    showTypeDialog = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showTypeDialog = false }) { Text("取消") }
            },
        )
    }

    if (showSizeDialog) {
        var size by remember(showSizeDialog) { mutableFloatStateOf(widthPx) }
        AlertDialog(
            onDismissRequest = { showSizeDialog = false },
            title = { Text("画笔大小") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("粗细：${size.toInt()}")
                    Slider(
                        value = size,
                        onValueChange = { size = DrawBoard.clampWidth(it) },
                        valueRange = DrawBoard.MIN_WIDTH_PX..DrawBoard.MAX_WIDTH_PX,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    widthPx = size
                    showSizeDialog = false
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { showSizeDialog = false }) { Text("取消") }
            },
        )
    }

    if (showPicker) {
        QrColorPickerDialog(
            initialColorArgb = selectedColorArgb,
            onDismiss = { showPicker = false },
            onConfirm = { argb ->
                showPicker = false
                selectedColorArgb = argb
            },
            title = "画笔颜色",
        )
    }
}
