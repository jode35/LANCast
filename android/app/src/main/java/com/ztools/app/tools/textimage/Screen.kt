package com.ztools.app.tools.textimage

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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

/** 图片文字化：选一张图，用你输的文字铺满整张图，字取原图的颜色，保存到相册。 */
@Composable
fun TextImageScreen(vm: TextImageViewModel = viewModel()) {
    val context = LocalContext.current
    val source by vm.source.collectAsStateWithLifecycle()
    val text by vm.text.collectAsStateWithLifecycle()
    val fontSize by vm.fontSize.collectAsStateWithLifecycle()
    val backgroundArgb by vm.backgroundArgb.collectAsStateWithLifecycle()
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
                label = { Text("用来铺图的文字") },
                placeholder = { Text("比如：ZTOOLS") },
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
        item(key = "fontSize") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("字号：${fontSize}px", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = fontSize.toFloat(),
                    onValueChange = { vm.setFontSize(it.toInt()) },
                    valueRange = 4f..40f,
                    steps = 35,
                )
                Text(
                    "字越小，图越细；字越大，字越清楚。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item(key = "background") {
            ColorPickerRow("背景颜色", backgroundArgb, { vm.setBackgroundColor(it) }, dialogTitle = "背景颜色")
        }
        item(key = "generate") {
            Button(
                onClick = { vm.generate() },
                enabled = !busy && source != null && text.isNotEmpty(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(if (busy) "生成中…" else "生成文字图")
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
                        contentDescription = "文字化结果",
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
