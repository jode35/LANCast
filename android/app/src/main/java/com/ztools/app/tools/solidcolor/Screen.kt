package com.ztools.app.tools.solidcolor

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ztools.app.core.ui.ColorPickerRow
import com.ztools.app.tools.solidcolor.logic.SolidColor

/** 纯色图制作：选颜色和尺寸，生成一张纯色图，保存到相册。 */
@Composable
fun SolidColorScreen(vm: SolidColorViewModel = viewModel()) {
    val context = LocalContext.current
    val color by vm.color.collectAsStateWithLifecycle()
    val hexInput by vm.hexInput.collectAsStateWithLifecycle()
    val width by vm.width.collectAsStateWithLifecycle()
    val height by vm.height.collectAsStateWithLifecycle()
    val result by vm.result.collectAsStateWithLifecycle()
    val resultColor by vm.resultColor.collectAsStateWithLifecycle()

    LaunchedEffect(vm) {
        vm.messages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val composeColor = Color(color)
    val r = (color shr 16) and 0xFF
    val g = (color shr 8) and 0xFF
    val b = color and 0xFF

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "preview") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(composeColor),
            )
        }
        item(key = "picker") {
            ColorPickerRow("颜色", color, { vm.setColor(it) })
        }
        item(key = "hex") {
            OutlinedTextField(
                value = hexInput,
                onValueChange = { vm.setHexInput(it) },
                label = { Text("色值，如 #2196F3") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
        item(key = "sliders") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("红：$r", style = MaterialTheme.typography.labelLarge)
                Slider(value = r.toFloat(), onValueChange = { vm.setChannel(0, it.toInt()) }, valueRange = 0f..255f)
                Text("绿：$g", style = MaterialTheme.typography.labelLarge)
                Slider(value = g.toFloat(), onValueChange = { vm.setChannel(1, it.toInt()) }, valueRange = 0f..255f)
                Text("蓝：$b", style = MaterialTheme.typography.labelLarge)
                Slider(value = b.toFloat(), onValueChange = { vm.setChannel(2, it.toInt()) }, valueRange = 0f..255f)
            }
        }
        item(key = "size") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("尺寸", style = MaterialTheme.typography.labelLarge)
                vm.presets.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { preset ->
                            FilterChip(
                                selected = width == preset.width && height == preset.height,
                                onClick = { vm.applyPreset(preset) },
                                label = { Text(preset.label) },
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = width.toString(),
                        onValueChange = { vm.setWidth(it) },
                        label = { Text("宽") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = height.toString(),
                        onValueChange = { vm.setHeight(it) },
                        label = { Text("高") },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                    )
                }
                Text(
                    "宽高 1-2048，当前 ${width}×${height}。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item(key = "generate") {
            Button(
                onClick = { vm.generate() },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("生成纯色图") }
        }
        result?.let { bitmap ->
            item(key = "result") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "生成结果 ${bitmap.width}×${bitmap.height} · ${SolidColor.toHex(resultColor ?: color)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(
                        modifier = Modifier
                            .size(96.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(resultColor ?: color)),
                    )
                    OutlinedButton(
                        onClick = { vm.saveResult() },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) { Text("保存到相册") }
                }
            }
        }
    }
}
