package com.ztools.app.tools.sketch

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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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

/** 图片转素描：选一张图，转成铅笔素描效果，保存到相册。 */
@Composable
fun SketchScreen(vm: SketchViewModel = viewModel()) {
    val context = LocalContext.current
    val source by vm.source.collectAsStateWithLifecycle()
    val radius by vm.radius.collectAsStateWithLifecycle()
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
                        "先选一张图，线条多的照片效果最好。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Text(if (source == null) "选择图片" else "换一张图") }
            }
        }
        item(key = "radius") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("线条粗细：$radius", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = radius.toFloat(),
                    onValueChange = { vm.setRadius(it.toInt()) },
                    valueRange = 1f..10f,
                    steps = 8,
                )
                Text(
                    "越大线条越粗、越柔和。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item(key = "generate") {
            Button(
                onClick = { vm.generate() },
                enabled = !busy && source != null,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(if (busy) "生成中…" else "生成素描图")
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
                        contentDescription = "素描结果",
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
