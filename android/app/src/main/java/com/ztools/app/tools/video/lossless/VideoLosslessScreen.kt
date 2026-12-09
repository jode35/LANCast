package com.ztools.app.tools.video.lossless

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class PickedVideo(val uri: Uri, val name: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoLosslessScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var tab by remember { mutableStateOf(0) }
    var mergeVideos by remember { mutableStateOf<List<PickedVideo>>(emptyList()) }
    var singleVideo by remember { mutableStateOf<PickedVideo?>(null) }
    var startTime by remember { mutableStateOf("00:00") }
    var endTime by remember { mutableStateOf("00:00") }
    var busy by remember { mutableStateOf(false) }

    val multiPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val additions = uris.filterNot { uri -> mergeVideos.any { it.uri == uri } }
                .map { PickedVideo(it, displayName(context, it)) }
            mergeVideos = mergeVideos + additions
        }
    }
    val singlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) singleVideo = PickedVideo(uri, displayName(context, uri))
    }

    fun perform(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            try {
                block()
            } catch (e: Exception) {
                snackbar.showSnackbar(e.message ?: "操作失败，请确认文件格式后重试")
            } finally {
                busy = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("无损视频") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = tab) {
                listOf("无损合并", "无损截取", "提取音频").forEachIndexed { index, title ->
                    Tab(selected = tab == index, onClick = { if (!busy) tab = index }, text = { Text(title) })
                }
            }

            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (tab) {
                    0 -> {
                        Button(onClick = { multiPicker.launch(arrayOf("video/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text("添加视频")
                        }
                        Text("已选择 ${mergeVideos.size} 个视频", color = MaterialTheme.colorScheme.primary)
                        mergeVideos.forEachIndexed { index, video ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                Text("${index + 1}. ${video.name}", modifier = Modifier.weight(1f), maxLines = 2)
                                IconButton(onClick = {
                                    if (index > 0) mergeVideos = mergeVideos.toMutableList().also {
                                        val item = it.removeAt(index); it.add(index - 1, item)
                                    }
                                }, enabled = index > 0 && !busy) {
                                    Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "上移")
                                }
                                IconButton(onClick = {
                                    if (index < mergeVideos.lastIndex) mergeVideos = mergeVideos.toMutableList().also {
                                        val item = it.removeAt(index); it.add(index + 1, item)
                                    }
                                }, enabled = index < mergeVideos.lastIndex && !busy) {
                                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "下移")
                                }
                                IconButton(onClick = { mergeVideos = mergeVideos.filterIndexed { i, _ -> i != index } }, enabled = !busy) {
                                    Icon(Icons.Filled.Delete, contentDescription = "移除")
                                }
                            }
                        }
                        Note("将按列表顺序拼接。视频和音频编码参数必须一致；仅复制原始音视频数据，不重新编码。")
                        Button(
                            onClick = {
                                perform {
                                    VideoLosslessProcessor.merge(context, mergeVideos.map { it.uri })
                                    snackbar.showSnackbar("合并完成，已保存到 Movies/瞬流")
                                }
                            },
                            enabled = !busy && mergeVideos.size >= 2,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (busy) "处理中…" else "无损合并") }
                    }
                    1 -> {
                        OutlinedButton(onClick = { singlePicker.launch(arrayOf("video/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(singleVideo?.name ?: "选择视频")
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = startTime,
                                onValueChange = { startTime = it },
                                label = { Text("开始时间") },
                                placeholder = { Text("MM:SS") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                            )
                            OutlinedTextField(
                                value = endTime,
                                onValueChange = { endTime = it },
                                label = { Text("结束时间") },
                                placeholder = { Text("MM:SS") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                            )
                        }
                        Note("不重新编码，截取点按关键帧对齐；实际起点可能略早于所填时间。支持 MM:SS 或 HH:MM:SS。")
                        Button(
                            onClick = {
                                val startUs = VideoLosslessProcessor.parseTimeUs(startTime)
                                val endUs = VideoLosslessProcessor.parseTimeUs(endTime)
                                if (singleVideo == null) {
                                    scope.launch { snackbar.showSnackbar("请先选择视频") }
                                } else if (startUs == null || endUs == null || endUs <= startUs) {
                                    scope.launch { snackbar.showSnackbar("请填写有效时间，结束时间须晚于开始时间") }
                                } else {
                                    perform {
                                        VideoLosslessProcessor.trim(context, singleVideo!!.uri, startUs, endUs)
                                        snackbar.showSnackbar("截取完成，已保存到 Movies/瞬流")
                                    }
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (busy) "处理中…" else "无损截取") }
                    }
                    else -> {
                        OutlinedButton(onClick = { singlePicker.launch(arrayOf("video/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text(singleVideo?.name ?: "选择视频")
                        }
                        Note("只提取原视频中的音频轨道，不重新编码；保存为 M4A 到 Music/瞬流。")
                        Button(
                            onClick = {
                                val video = singleVideo
                                if (video == null) scope.launch { snackbar.showSnackbar("请先选择视频") }
                                else perform {
                                    VideoLosslessProcessor.extractAudio(context, video.uri)
                                    snackbar.showSnackbar("音频提取完成，已保存到 Music/瞬流")
                                }
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (busy) "处理中…" else "提取音频") }
                    }
                }
            }
            if (busy) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.height(24.dp).width(24.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("正在处理…")
                }
            }
        }
    }
}

private fun displayName(context: Context, uri: Uri): String {
    val result = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
    return result?.takeIf { it.isNotBlank() } ?: "视频"
}

@Composable
private fun Note(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
