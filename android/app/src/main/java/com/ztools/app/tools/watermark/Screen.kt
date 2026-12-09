package com.ztools.app.tools.watermark

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ztools.app.core.ui.ColorPickerRow

/** 图片水印：选一张图，文字水印平铺满整张图（只音的做法），保存到相册。 */
@Composable
fun WatermarkScreen(vm: WatermarkViewModel = viewModel()) {
    val context = LocalContext.current
    val source by vm.source.collectAsStateWithLifecycle()
    val text by vm.text.collectAsStateWithLifecycle()
    val alpha by vm.alpha.collectAsStateWithLifecycle()
    val angle by vm.angle.collectAsStateWithLifecycle()
    val size by vm.size.collectAsStateWithLifecycle()
    val spacing by vm.spacing.collectAsStateWithLifecycle()
    val textColorArgb by vm.textColorArgb.collectAsStateWithLifecycle()
    val result by vm.result.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()

    LaunchedEffect(vm) {
        vm.messages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> uri?.let { vm.setImage(it) } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "pick") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val bitmap = source
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "原图",
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(bitmap.width.toFloat() / bitmap.height.toFloat()),
                    )
                } else {
                    Text(
                        "先选一张图。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(if (source == null) "选择图片" else "换一张图") }
            }
        }
        item(key = "text") {
            OutlinedTextField(
                value = text,
                onValueChange = { vm.setText(it) },
                label = { Text("水印文字") },
                placeholder = { Text("比如：瞬流") },
                trailingIcon = {
                    if (text.isNotEmpty()) {
                        IconButton(onClick = { vm.clearText() }) {
                            Icon(Icons.Default.Close, contentDescription = "清除")
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
        item(key = "alpha") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("透明度：$alpha", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = alpha.toFloat(),
                    onValueChange = { vm.setAlpha(it.toInt()) },
                    valueRange = 0f..255f,
                    steps = 50,
                )
            }
        }
        item(key = "angle") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("角度：$angle°", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = angle.toFloat(),
                    onValueChange = { vm.setAngle(it.toInt()) },
                    valueRange = 0f..360f,
                    steps = 35,
                )
            }
        }
        item(key = "size") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("大小：$size", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = size.toFloat(),
                    onValueChange = { vm.setSize(it.toInt()) },
                    valueRange = 5f..50f,
                    steps = 8,
                )
            }
        }
        item(key = "spacing") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("间距：$spacing", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = spacing.toFloat(),
                    onValueChange = { vm.setSpacing(it.toInt()) },
                    valueRange = 0f..10f,
                    steps = 9,
                )
            }
        }
        item(key = "color") {
            ColorPickerRow("水印颜色", textColorArgb, { vm.setTextColor(it) }, dialogTitle = "水印颜色")
        }
        item(key = "generate") {
            Button(
                onClick = { vm.generate() },
                enabled = !busy && source != null && text.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(if (busy) "生成中…" else "生成水印图")
            }
        }
        result?.let { bitmap ->
            item(key = "result") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "生成结果 ${bitmap.width}×${bitmap.height}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "水印结果",
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(bitmap.width.toFloat() / bitmap.height.toFloat()),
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
