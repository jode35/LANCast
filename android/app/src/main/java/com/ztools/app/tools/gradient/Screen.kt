package com.ztools.app.tools.gradient

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.ztools.app.core.util.ClipboardUtil
import com.ztools.app.tools.ToolContext
import com.ztools.app.tools.gradient.logic.Gradient
import com.ztools.app.tools.gradient.logic.Gradient.Stop
import com.ztools.app.tools.qrcode.ui.QrColorPickerDialog
import com.ztools.app.tools.qrcode.ui.formatQrColorHex
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

/**
 * 渐变色调色：起止两色起步，最多 5 个色点；每个色点可改色值和位置；
 * 角度滑杆 0-360°，实时预览，生成 CSS linear-gradient，点复制。
 */
@Composable
fun GradientScreen(ctx: ToolContext) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // stops 是 List<Stop>（普通数据类，不可保存）：用 remember，不能用 rememberSaveable，
    // 否则旋转屏幕时保存状态会崩（第 1 批 MD 配色修过同类 bug）。angle 是 Float，可保存。
    // previewSize 只是临时的预览尺寸，同样用 remember。
    var stops by remember { mutableStateOf(listOf(Stop("#F44336", 0f), Stop("#2196F3", 1f))) }
    var angle by rememberSaveable { mutableStateOf(90f) }
    var previewSize by remember { mutableStateOf(IntSize.Zero) }

    fun toast(message: String) {
        scope.launch { ctx.snackbar.showSnackbar(message) }
    }

    // stops 在 state 里始终按位置排好序，列表下标和 state 下标一致
    val sorted = stops
    val css = Gradient.toCss(sorted, angle.toInt())
    val brushColors = sorted.mapNotNull { stop ->
        runCatching { Color(android.graphics.Color.parseColor(stop.hex)) }.getOrNull()
    }
    // CSS 角度：0° 朝上，90° 朝右，180° 朝下；换算成屏幕坐标方向（y 向下）
    val rad = Math.toRadians(angle.toDouble())
    val dirX = sin(rad).toFloat()
    val dirY = (-cos(rad)).toFloat()
    val w = previewSize.width.toFloat()
    val h = previewSize.height.toFloat()
    val brush = if (brushColors.size >= 2 && w > 0 && h > 0) {
        Brush.linearGradient(
            colors = brushColors,
            start = Offset(w / 2 - dirX * w / 2, h / 2 - dirY * h / 2),
            end = Offset(w / 2 + dirX * w / 2, h / 2 + dirY * h / 2),
        )
    } else {
        Brush.horizontalGradient(brushColors.ifEmpty { listOf(Color.Gray, Color.Gray) })
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "preview") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(brush)
                    .onSizeChanged { previewSize = it },
            )
        }
        item(key = "angle") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "角度：${angle.toInt()}°",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(
                    value = angle,
                    onValueChange = { angle = it },
                    valueRange = 0f..360f,
                    steps = 35,
                )
            }
        }
        itemsIndexed(sorted, key = { _, stop -> stop.hex + stop.position }) { index, stop ->
            StopRow(
                stop = stop,
                canDelete = sorted.size > 2,
                onHexChange = { hex ->
                    stops = stops.mapIndexed { i, s -> if (i == index) s.copy(hex = hex) else s }
                },
                onPositionChange = { pos ->
                    stops = stops.mapIndexed { i, s -> if (i == index) s.copy(position = pos) else s }
                        .sortedBy { it.position }
                },
                onDelete = {
                    stops = stops.filterIndexed { i, _ -> i != index }
                },
            )
        }
        item(key = "add") {
            OutlinedButton(
                onClick = {
                    if (stops.size < 5) {
                        val mid = (sorted.first().position + sorted.last().position) / 2
                        stops = (sorted + Stop("#9C27B0", mid)).sortedBy { it.position }
                    } else {
                        toast("最多 5 个色点")
                    }
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("加一个色点（最多 5 个）") }
        }
        item(key = "css") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "CSS",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer {
                        Text(css, style = MaterialTheme.typography.bodyMedium)
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            if (ClipboardUtil.copyText(context, css)) toast("已复制 CSS")
                            else toast("复制失败")
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("复制 CSS") }
                }
            }
        }
    }
}

@Composable
private fun StopRow(
    stop: Stop,
    canDelete: Boolean,
    onHexChange: (String) -> Unit,
    onPositionChange: (Float) -> Unit,
    onDelete: () -> Unit,
) {
    var showPicker by remember { mutableStateOf(false) }
    val stopArgb = runCatching { android.graphics.Color.parseColor(stop.hex) }.getOrDefault(0xFF000000.toInt())

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(stopArgb))
                    .border(1.dp, Color.Gray, CircleShape)
                    .clickable { showPicker = true },
            )
            OutlinedTextField(
                value = stop.hex,
                onValueChange = onHexChange,
                modifier = Modifier.weight(1f),
                label = { Text("色值") },
                singleLine = true,
            )
            if (canDelete) {
                TextButton(onClick = onDelete) { Text("删除") }
            }
        }
        if (showPicker) {
            QrColorPickerDialog(
                initialColorArgb = stopArgb,
                onDismiss = { showPicker = false },
                onConfirm = { argb ->
                    showPicker = false
                    onHexChange("#" + formatQrColorHex(argb))
                },
                title = "色点颜色",
            )
        }
        Slider(
            value = stop.position,
            onValueChange = onPositionChange,
            valueRange = 0f..1f,
        )
        Text(
            "位置：${(stop.position * 100).toInt()}%",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
