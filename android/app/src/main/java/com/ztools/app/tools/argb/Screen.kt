package com.ztools.app.tools.argb

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ztools.app.core.ui.ColorPickerRow
import com.ztools.app.core.util.ClipboardUtil
import com.ztools.app.tools.ToolContext
import com.ztools.app.tools.argb.logic.ArgbColor
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Argb 配色：A/R/G/B 四个滑杆 0-255，实时预览色块 + 显示 #AARRGGBB，点复制。
 * 也可以直接输色值（如 #FF0000 或 #80FF0000）反向调滑杆。
 */
@Composable
fun ArgbScreen(ctx: ToolContext) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var a by rememberSaveable { mutableFloatStateOf(255f) }
    var r by rememberSaveable { mutableFloatStateOf(244f) }
    var g by rememberSaveable { mutableFloatStateOf(67f) }
    var b by rememberSaveable { mutableFloatStateOf(54f) }
    var hexInput by rememberSaveable { mutableStateOf("") }
    var hexError by rememberSaveable { mutableStateOf<String?>(null) }

    fun toast(message: String) {
        scope.launch { ctx.snackbar.showSnackbar(message) }
    }

    val color = ArgbColor(a.roundToInt(), r.roundToInt(), g.roundToInt(), b.roundToInt())
    val preview = Color(color.r, color.g, color.b, color.a)
    val darkText = color.isLight()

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
                    .background(preview)
                    .padding(16.dp),
            ) {
                Column {
                    Text(
                        color.toHex(),
                        style = MaterialTheme.typography.titleLarge,
                        color = if (darkText) Color(0xFF1A1A1A) else Color.White,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        color.toCssRgba(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (darkText) Color(0xFF1A1A1A) else Color.White,
                    )
                }
            }
        }
        item(key = "picker") {
            // 选色弹窗只改 R/G/B，透明度 A 保持不动。
            ColorPickerRow(
                label = "颜色",
                colorArgb = (0xFF shl 24) or (r.roundToInt() shl 16) or (g.roundToInt() shl 8) or b.roundToInt(),
                onColorSelected = { argb ->
                    r = ((argb shr 16) and 0xFF).toFloat()
                    g = ((argb shr 8) and 0xFF).toFloat()
                    b = (argb and 0xFF).toFloat()
                    hexInput = ArgbColor(a.roundToInt(), r.roundToInt(), g.roundToInt(), b.roundToInt()).toHex()
                    hexError = null
                },
            )
        }
        item(key = "sliders") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ChannelSlider("透明度 A", a, { a = it })
                ChannelSlider("红色 R", r, { r = it })
                ChannelSlider("绿色 G", g, { g = it })
                ChannelSlider("蓝色 B", b, { b = it })
            }
        }
        item(key = "hex-input") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = hexInput,
                    onValueChange = { hexInput = it; hexError = null },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("输入色值") },
                    placeholder = { Text("#FF0000 或 #80FF0000") },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (hexInput.isNotEmpty()) {
                                IconButton(onClick = { hexInput = ""; hexError = null }) {
                                    Icon(Icons.Default.Close, contentDescription = "清除")
                                }
                            }
                            TextButton(onClick = {
                                val parsed = ArgbColor.parseHex(hexInput)
                                if (parsed == null) {
                                    hexError = "色值格式不对：用 #RRGGBB 或 #AARRGGBB"
                                } else {
                                    a = parsed.a.toFloat()
                                    r = parsed.r.toFloat()
                                    g = parsed.g.toFloat()
                                    b = parsed.b.toFloat()
                                    hexError = null
                                }
                            }) { Text("应用") }
                        }
                    },
                    singleLine = true,
                )
                hexError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        }
        item(key = "copy") {
            Button(
                onClick = {
                    if (ClipboardUtil.copyText(context, color.toHex())) toast("已复制 ${color.toHex()}")
                    else toast("复制失败")
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("复制色值 ${color.toHex()}") }
        }
    }
}

@Composable
private fun ChannelSlider(label: String, value: Float, onValueChange: (Float) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "$label：${value.roundToInt()}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 0f..255f,
            steps = 254,
        )
    }
}
