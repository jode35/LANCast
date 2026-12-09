package com.ztools.app.tools.video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.ztools.app.ShareBus
import com.ztools.app.core.ParseResult
import com.ztools.app.core.Prefs
import com.ztools.app.core.Txt
import com.ztools.app.tools.video.download.DlState
import com.ztools.app.tools.video.download.DlTask
import com.ztools.app.tools.video.download.DownloadCenter
import com.ztools.app.ui.ScreenHeader
import com.ztools.app.ui.theme.ZShape
import com.ztools.app.ui.theme.ZShapeBig

@Composable
fun VideoScreen(onBack: () -> Unit, vm: VideoViewModel = viewModel()) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    val tasks by DownloadCenter.tasks.collectAsStateWithLifecycle()
    val shared by ShareBus.pending.collectAsStateWithLifecycle()
    val windowInfo = LocalWindowInfo.current

    // 从抖音或快手 App “分享 → 瞬流”进来：直接开始解析
    LaunchedEffect(shared) {
        val s = shared
        if (s != null) {
            vm.input = s
            ShareBus.pending.value = null
            vm.parse()
        }
    }

    // 回到 App 时，如果剪贴板里有链接就自动填进输入框
    LaunchedEffect(windowInfo.isWindowFocused) {
        if (windowInfo.isWindowFocused && Prefs.autoPaste && vm.input.isBlank() &&
            vm.result == null && !vm.loading
        ) {
            val clip = readClipboard(ctx)
            if (clip.isNotBlank() && clip != vm.lastClip && Txt.extractUrl(clip) != null) {
                vm.input = clip
                vm.lastClip = clip
            }
        }
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        LazyColumn(
            modifier = Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { ScreenHeader("视图解析", onBack) }
            item {
                InputCard(vm) {
                    focus.clearFocus()
                    vm.parse()
                }
            }
            if (vm.loading) {
                item { LoadingCard { vm.cancel() } }
            }
            val err = vm.error
            if (err != null) {
                item { ErrorCard(err) { vm.parse() } }
            }
            val res = vm.result
            if (res != null) {
                item { ResultCard(res, vm) }
            }
            if (tasks.isNotEmpty()) {
                item {
                    Text(
                        "下载任务",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                items(tasks, key = { it.id }) { t -> TaskRow(t) }
            }
        }
    }
}

@Composable
private fun InputCard(vm: VideoViewModel, onParse: () -> Unit) {
    val ctx = LocalContext.current
    Card(
        shape = ZShapeBig,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = vm.input,
                onValueChange = { vm.input = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("粘贴分享链接，或整段分享文案") },
                trailingIcon = {
                    if (vm.input.isNotEmpty()) {
                        IconButton(onClick = { vm.input = ""; vm.reset() }) {
                            Icon(Icons.Default.Close, contentDescription = "清除")
                        }
                    }
                },
                minLines = 3,
                maxLines = 6,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = {
                    val c = readClipboard(ctx)
                    if (c.isNotBlank()) vm.input = c
                }) { Text("粘贴") }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = onParse,
                    enabled = !vm.loading && vm.input.isNotBlank(),
                    shape = ZShape,
                ) { Text("解析") }
            }
            Text(
                "仅支持抖音和快手。解析后可下载视频、图集。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LoadingCard(onCancel: () -> Unit) {
    Card(
        shape = ZShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.5.dp)
            Text("正在解析…", modifier = Modifier.weight(1f))
            TextButton(onClick = onCancel) { Text("取消") }
        }
    }
}

@Composable
private fun ErrorCard(message: String, onRetry: () -> Unit) {
    val ctx = LocalContext.current
    Card(
        shape = ZShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("解析失败", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onRetry) { Text("重试") }
                // 诊断里只有作品 ID、页面路径、接口路径和 Cookie 个数，没有 Cookie 值；复制后可直接粘贴给排查的人
                TextButton(onClick = { copyText(ctx, message) }) { Text("复制诊断") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun ResultCard(r: ParseResult, vm: VideoViewModel) {
    val ctx = LocalContext.current
    val videos = r.videos
    val audios = r.audios
    val images = r.images
    val sel = vm.selected.coerceIn(0, (videos.size - 1).coerceAtLeast(0))

    Card(
        shape = ZShapeBig,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column {
            val cover = r.cover
            if (cover != null) {
                AsyncImage(
                    model = cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                )
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    r.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontFamily = FontFamily.Serif),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOf(r.platform, r.author, Txt.fmtDuration(r.durationSec))
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (r.notice.isNotBlank()) {
                    Text(
                        r.notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                if (videos.isNotEmpty()) {
                    Text("画质（默认最佳）", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        videos.forEachIndexed { i, o ->
                            FilterChip(
                                selected = sel == i,
                                onClick = { vm.selected = i },
                                label = { Text(if (i == 0) "最佳 · " + o.label else o.label) },
                            )
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (videos.isNotEmpty()) {
                        Button(onClick = { vm.download(ctx, videos[sel]) }, shape = ZShape) { Text("下载视频") }
                    }
                    if (images.isNotEmpty()) {
                        OutlinedButton(onClick = { images.forEach { vm.download(ctx, it) } }) {
                            Text("保存全部图片 (${images.size})")
                        }
                    }
                    if (audios.isNotEmpty()) {
                        OutlinedButton(onClick = { vm.download(ctx, audios[0]) }) { Text(audios[0].label) }
                    }
                    if (cover != null) {
                        OutlinedButton(onClick = { vm.downloadCover(ctx) }) { Text("保存封面") }
                    }
                    val chosen = videos.getOrNull(sel)
                    if (chosen != null) {
                        TextButton(onClick = { copyText(ctx, chosen.url) }) { Text("复制直链") }
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskRow(t: DlTask) {
    val ctx = LocalContext.current
    val running = t.state == DlState.QUEUED || t.state == DlState.RUNNING
    Card(
        shape = ZShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        t.title,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        t.label + " · " + stateText(t),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                when (t.state) {
                    DlState.DONE -> {
                        TextButton(onClick = { openUri(ctx, t.uri, t.mime) }) { Text("打开") }
                        IconButton(onClick = { DownloadCenter.remove(t.id) }) {
                            Icon(Icons.Default.Close, contentDescription = "移除记录")
                        }
                    }
                    DlState.QUEUED, DlState.RUNNING -> {
                        TextButton(onClick = { DownloadCenter.cancel(t.id) }) { Text("取消") }
                    }
                    else -> {
                        if (t.opt != null) {
                            TextButton(onClick = { DownloadCenter.retry(ctx, t) }) { Text("重试") }
                        }
                        IconButton(onClick = { DownloadCenter.remove(t.id) }) {
                            Icon(Icons.Default.Close, contentDescription = "移除记录")
                        }
                    }
                }
            }
            if (running) {
                if (t.progress >= 0f) {
                    LinearProgressIndicator(
                        progress = { t.progress },
                        modifier = Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 4.dp),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 4.dp))
                }
            }
            if (t.state == DlState.FAILED) {
                Text(
                    t.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 4,
                    modifier = Modifier.padding(end = 8.dp, bottom = 4.dp),
                )
            }
        }
    }
}

private fun stateText(t: DlTask): String = when (t.state) {
    DlState.QUEUED -> "排队中"
    DlState.RUNNING -> t.message.ifBlank { "下载中" }
    DlState.DONE -> t.message.ifBlank { "已完成" }
    DlState.FAILED -> "失败"
    DlState.CANCELED -> "已取消"
}

private fun readClipboard(ctx: Context): String {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = cm.primaryClip ?: return ""
    if (clip.itemCount == 0) return ""
    return clip.getItemAt(0).coerceToText(ctx)?.toString().orEmpty()
}

private fun copyText(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("瞬流", text))
    Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show()
}

private fun openUri(ctx: Context, uri: String?, mime: String) {
    if (uri.isNullOrBlank()) return
    try {
        val i = Intent(Intent.ACTION_VIEW)
        i.setDataAndType(Uri.parse(uri), mime.ifBlank { "*/*" })
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    } catch (e: Exception) {
        Toast.makeText(ctx, "没有能打开它的应用，请到相册/文件管理里查看", Toast.LENGTH_LONG).show()
    }
}
