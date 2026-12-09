package com.ztools.app.tools.imagestitch

import android.graphics.Bitmap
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ztools.app.tools.imagestitch.logic.ImageStitch

/** 图片拼接：选多张图，横向或竖向拼成一张，保存到相册。 */
@Composable
fun StitchScreen(vm: StitchViewModel = viewModel()) {
    val context = LocalContext.current
    val images by vm.images.collectAsStateWithLifecycle()
    val direction by vm.direction.collectAsStateWithLifecycle()
    val gap by vm.gap.collectAsStateWithLifecycle()
    val result by vm.result.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()

    LaunchedEffect(vm) {
        vm.messages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris -> vm.addUris(uris) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "pick") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("已选 ${images.size} 张图", style = MaterialTheme.typography.titleMedium)
                if (images.isEmpty()) {
                    Text(
                        "先选至少 2 张图，顺序就是拼接顺序。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(images, key = { index, _ -> index }) { index, bitmap ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = "第 ${index + 1} 张",
                                    modifier = Modifier.size(96.dp),
                                )
                                TextButton(onClick = { vm.removeAt(index) }) { Text("删除") }
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Text("选择图片") }
                    if (images.isNotEmpty()) {
                        OutlinedButton(onClick = { vm.clearAll() }) { Text("清空") }
                    }
                }
            }
        }
        item(key = "direction") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("拼接方向", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = direction == ImageStitch.Direction.HORIZONTAL,
                        onClick = { vm.setDirection(ImageStitch.Direction.HORIZONTAL) },
                        label = { Text("横向") },
                    )
                    FilterChip(
                        selected = direction == ImageStitch.Direction.VERTICAL,
                        onClick = { vm.setDirection(ImageStitch.Direction.VERTICAL) },
                        label = { Text("竖向") },
                    )
                }
            }
        }
        item(key = "gap") {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("间距：${gap}px", style = MaterialTheme.typography.labelLarge)
                Slider(
                    value = gap.toFloat(),
                    onValueChange = { vm.setGap(it.toInt()) },
                    valueRange = 0f..20f,
                    steps = 19,
                )
            }
        }
        item(key = "generate") {
            Button(
                onClick = { vm.generate() },
                enabled = !busy && images.size >= 2,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                }
                Text(if (busy) "生成中…" else "生成拼接图")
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
                        contentDescription = "拼接结果",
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
