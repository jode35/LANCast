package com.ztools.app.tools.base64

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ztools.app.core.util.ClipboardUtil
import com.ztools.app.tools.ToolContext
import com.ztools.app.tools.base64.logic.Base64Codec
import kotlinx.coroutines.launch

/**
 * Base64 加解密：切换加密/解密，点转换，结果显示在卡片里，可复制。
 * 默认 UTF-8；编码结果每 76 字符换行（与 android.util.Base64 DEFAULT 一致）。
 */
@Composable
fun Base64Screen(ctx: ToolContext) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf("") }
    var encrypt by rememberSaveable { mutableStateOf(true) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    fun toast(message: String) {
        scope.launch { ctx.snackbar.showSnackbar(message) }
    }

    fun convert() {
        when (val r = if (encrypt) Base64Codec.encode(input) else Base64Codec.decode(input)) {
            is Base64Codec.Result.Success -> {
                result = r.text
                error = null
            }
            Base64Codec.Result.Empty -> {
                result = null
                error = "请先输入内容"
            }
            is Base64Codec.Result.Failed -> {
                result = null
                error = r.message
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().imePadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "input") {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (encrypt) "要加密的文字" else "要解密的 Base64") },
                placeholder = { Text(if (encrypt) "输入要加密的文字" else "粘贴 Base64 字符串") },
                trailingIcon = {
                    if (input.isNotEmpty()) {
                        IconButton(onClick = { input = ""; result = null; error = null }) {
                            Icon(Icons.Default.Close, contentDescription = "清除")
                        }
                    }
                },
                minLines = 3,
                maxLines = 6,
            )
        }
        item(key = "mode") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = encrypt,
                    onClick = { encrypt = true },
                    label = { Text("加密") },
                )
                FilterChip(
                    selected = !encrypt,
                    onClick = { encrypt = false },
                    label = { Text("解密") },
                )
            }
        }
        item(key = "action") {
            Button(
                onClick = ::convert,
                enabled = input.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text(if (encrypt) "加密" else "解密") }
        }
        error?.let { message ->
            item(key = "error") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
        result?.let { text ->
            item(key = "result") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            if (encrypt) "加密结果" else "解密结果",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        SelectionContainer {
                            Text(text, style = MaterialTheme.typography.bodyLarge)
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                if (ClipboardUtil.copyText(context, text)) toast("已复制")
                                else toast("复制失败")
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("复制结果") }
                    }
                }
            }
        }
    }
}
