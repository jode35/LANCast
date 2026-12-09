package com.ztools.app.tools.imagecolor

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ztools.app.core.util.ClipboardUtil
import com.ztools.app.tools.ToolContext
import com.ztools.app.tools.imagecolor.logic.ThemeColor
import com.ztools.app.tools.imagecolor.logic.ThemeColor.ThemeSwatch

/**
 * 图片主题色：选一张图，取主色/活力色/柔和色，列表展示色值，点色块复制。
 */
@Composable
fun ImageColorScreen(ctx: ToolContext, vm: ImageColorViewModel = viewModel()) {
    val context = LocalContext.current
    val bitmap by vm.bitmap.collectAsStateWithLifecycle()
    val swatches by vm.swatches.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()

    LaunchedEffect(vm) {
        vm.messages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    val pickImage = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> uri?.let { vm.setImage(it) } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "pick") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                bitmap?.let {
                    Image(
                        bitmap = it.asImageBitmap(),
                        contentDescription = "选中的图片",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                }
                Button(
                    onClick = {
                        pickImage.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text(if (bitmap == null) "选择图片" else "换一张图片") }
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("正在取色…", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        items(swatches, key = { it.name + it.hex }) { swatch ->
            SwatchRow(
                swatch = swatch,
                onCopy = {
                    if (ClipboardUtil.copyText(context, swatch.hex)) {
                        Toast.makeText(context, "已复制 ${swatch.hex}", Toast.LENGTH_SHORT).show()
                    }
                },
            )
        }
        if (bitmap != null && swatches.isEmpty() && !busy) {
            item(key = "empty-swatches") {
                Text(
                    "这张图取不到主题色，换一张色彩丰富的图试试。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (bitmap == null) {
            item(key = "empty") {
                Text(
                    "选一张图，这里会列出它的主色、活力色和柔和色，点色块复制色值。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SwatchRow(swatch: ThemeSwatch, onCopy: () -> Unit) {
    val color = runCatching { Color(android.graphics.Color.parseColor(swatch.hex)) }.getOrNull() ?: Color.Gray
    val darkText = ThemeColor.isLight(swatch.hex)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(color)
            .clickable(onClick = onCopy)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                swatch.name,
                style = MaterialTheme.typography.titleSmall,
                color = if (darkText) Color(0xFF1A1A1A) else Color.White,
            )
            Text(
                swatch.hex,
                style = MaterialTheme.typography.bodyMedium,
                color = if (darkText) Color(0xFF1A1A1A) else Color.White,
            )
        }
        Text(
            "占 ${swatch.population} 像素",
            style = MaterialTheme.typography.bodySmall,
            color = if (darkText) Color(0xFF1A1A1A) else Color.White,
        )
    }
}
