package com.ztools.app.tools.gridpaint

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backspace
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardReturn
import androidx.compose.material.icons.filled.SpaceBar
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ztools.app.tools.ToolContext
import com.ztools.app.tools.gridpaint.logic.Brush
import com.ztools.app.tools.gridpaint.logic.GridLineKind
import com.ztools.app.tools.gridpaint.logic.GridPaint
import com.ztools.app.tools.gridpaint.logic.StripKind
import com.ztools.app.tools.gridpaint.logic.StripLayout
import com.ztools.app.tools.gridpaint.logic.layoutStrip
import kotlinx.coroutines.launch

/**
 * 写字板（做法照只音 GridPaintActivity）：
 * 上面是字条（写好的字一个一个收上去，50dp 大），中间是四个按钮
 * （清空字条、空格、换行、退格），下面是米字格，右下角 ✓ 把当前字收上去。
 * 笔是毛笔：起笔细、写得慢就粗、写得快就细。保存导出的是整条字条。
 */
@Composable
fun GridPaintScreen(ctx: ToolContext, vm: GridPaintViewModel = viewModel()) {
    val scope = rememberCoroutineScope()
    val strokes by vm.strokes.collectAsState()
    val strip by vm.strip.collectAsState()
    val saving by vm.saving.collectAsState()
    val density = LocalDensity.current
    val baseWidthPx = with(density) { Brush.BASE_WIDTH_DP.dp.toPx() }
    val charPx = with(density) { 50.dp.toPx() }
    var stripWidthPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(baseWidthPx) { vm.baseWidthPx = baseWidthPx }

    fun toast(message: String) {
        scope.launch { ctx.snackbar.showSnackbar(message) }
    }

    val kinds = strip.map { item ->
        when (item) {
            is StripItem.Char -> StripKind.CHAR
            StripItem.Space -> StripKind.SPACE
            StripItem.Newline -> StripKind.NEWLINE
        }
    }
    val layout = remember(kinds, charPx, stripWidthPx) {
        if (stripWidthPx > 0f) layoutStrip(kinds, charPx, 50f, stripWidthPx)
        else StripLayout(emptyList(), 0f, 0f)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // 字条：写好的字排在这里，可上下滚动
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.White)
                .onSizeChanged { stripWidthPx = it.width.toFloat() },
        ) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (strip.isEmpty()) {
                    Text(
                        "在格子里写一个字，点 ✓ 收到上面，攒成一句话再保存",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                } else {
                    Canvas(
                        modifier = Modifier.fillMaxWidth().height(with(density) { layout.height.toDp() }),
                    ) {
                        for (placed in layout.placements) {
                            val bitmap = (strip.getOrNull(placed.index) as? StripItem.Char)?.bitmap ?: continue
                            val image = bitmap.asImageBitmap()
                            drawImage(
                                image = image,
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(image.width, image.height),
                                dstOffset = IntOffset(placed.x.toInt(), placed.y.toInt()),
                                dstSize = IntSize(placed.size.toInt(), placed.size.toInt()),
                            )
                        }
                    }
                }
            }
        }
        // 四个按钮：清空字条、空格、换行、退格
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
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
                    IconButton(onClick = { vm.clearAll() }) {
                        Icon(Icons.Filled.Delete, contentDescription = "清空字条")
                    }
                    IconButton(onClick = { vm.addSpace() }) {
                        Icon(Icons.Filled.SpaceBar, contentDescription = "空格")
                    }
                    IconButton(onClick = { vm.addNewline() }) {
                        Icon(Icons.Filled.KeyboardReturn, contentDescription = "换行")
                    }
                    IconButton(onClick = { vm.deleteLast { toast(it) } }) {
                        Icon(Icons.Filled.Backspace, contentDescription = "退格")
                    }
                }
            }
        }
        // 米字格：灰色外框 + 实线十字 + 虚线对角，右下角 ✓ 收字
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 40.dp)
                .aspectRatio(1f),
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.White)
                    .onSizeChanged { vm.canvasSizePx = it.width.toFloat() }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val down = awaitFirstDown()
                                vm.startStroke(down.position.x, down.position.y)
                                drag(down.id) { change ->
                                    vm.addPoint(change.position.x, change.position.y)
                                }
                            }
                        }
                    },
            ) {
                val size = size.minDimension
                val gridColor = Color(GridPaint.GRID_COLOR_ARGB)
                for (line in GridPaint.gridLines()) {
                    val width = when (line.kind) {
                        GridLineKind.BORDER -> size * 0.01f
                        else -> size * 0.005f
                    }
                    val effect = if (line.kind == GridLineKind.DIAGONAL) {
                        PathEffect.dashPathEffect(floatArrayOf(size * 0.05f, size * 0.04f), 0f)
                    } else {
                        null
                    }
                    drawLine(
                        color = gridColor,
                        start = Offset(line.x1 * size, line.y1 * size),
                        end = Offset(line.x2 * size, line.y2 * size),
                        strokeWidth = width,
                        pathEffect = effect,
                    )
                }
                for (stroke in strokes) {
                    for (dab in Brush.strokeDabs(stroke, vm.baseWidthPx)) {
                        drawOval(
                            color = Color.Black,
                            topLeft = Offset(dab.x - dab.rx, dab.y - dab.ry),
                            size = Size(dab.rx * 2f, dab.ry * 2f),
                        )
                    }
                }
            }
            Surface(
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).size(48.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.onBackground),
            ) {
                IconButton(onClick = { vm.commitChar { toast(it) } }) {
                    Icon(Icons.Filled.Check, contentDescription = "收字")
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { vm.saveStrip(stripWidthPx) { toast(it) } },
            enabled = !saving,
            modifier = Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 16.dp),
        ) { Text(if (saving) "保存中…" else "保存到相册") }
        Spacer(Modifier.height(16.dp))
    }
}
