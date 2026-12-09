package com.ztools.app.tools.webcode

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ztools.app.core.util.ClipboardUtil
import com.ztools.app.tools.ToolContext
import kotlinx.coroutines.launch

/**
 * 网页源码获取：输入网址，点获取，展示 HTML 源码，可复制。
 * 非法网址、非 2xx、网络失败都弹提示，不闪退。
 */
@Composable
fun WebCodeScreen(ctx: ToolContext, vm: WebCodeViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by rememberSaveable { mutableStateOf("") }
    val source by vm.source.collectAsStateWithLifecycle()
    val info by vm.info.collectAsStateWithLifecycle()
    val truncated by vm.truncated.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()

    LaunchedEffect(vm) {
        vm.messages.collect { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    fun toast(message: String) {
        scope.launch { ctx.snackbar.showSnackbar(message) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "input") {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("网址") },
                placeholder = { Text("example.com，不写协议默认 https") },
                trailingIcon = {
                    if (url.isNotEmpty()) {
                        IconButton(onClick = { url = ""; vm.clear() }) {
                            Icon(Icons.Default.Close, contentDescription = "清除")
                        }
                    }
                },
                singleLine = true,
            )
        }
        item(key = "action") {
            Button(
                onClick = { vm.fetch(url) },
                enabled = !busy && url.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp).padding(end = 8.dp),
                        strokeWidth = 2.dp,
                    )
                }
                Text(if (busy) "拉取中…" else "获取源码")
            }
        }
        info?.let { text ->
            item(key = "info") {
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (truncated) {
            item(key = "truncated") {
                Text(
                    "源码太长，只展示了前 20 万字。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        source?.let { text ->
            item(key = "source") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        SelectionContainer {
                            Text(
                                text,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                if (ClipboardUtil.copyText(context, text)) toast("已复制源码")
                                else toast("复制失败")
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("复制源码") }
                    }
                }
            }
        }
        if (source == null && !busy) {
            item(key = "empty") {
                Text(
                    "输入网址点获取，这里会显示网页的 HTML 源码。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
