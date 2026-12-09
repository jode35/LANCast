package com.ztools.app.tools.morse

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
import com.ztools.app.tools.morse.logic.MorseCode
import kotlinx.coroutines.launch

/**
 * 摩斯电码：和 Base64 同一套交互模板（原版也是共用这套布局）。
 * 编码/解码切换，点转换，结果显示在卡片里，可复制。
 * 用的是公开标准 ITU 码表；字母间一个空格，单词间用 " / "。
 */
@Composable
fun MorseScreen(ctx: ToolContext) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf("") }
    var encode by rememberSaveable { mutableStateOf(true) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    fun toast(message: String) {
        scope.launch { ctx.snackbar.showSnackbar(message) }
    }

    fun convert() {
        when (val r = if (encode) MorseCode.encode(input) else MorseCode.decode(input)) {
            is MorseCode.Result.Success -> {
                result = r.text
                error = null
            }
            MorseCode.Result.Empty -> {
                result = null
                error = "请先输入内容"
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
                label = { Text(if (encode) "要编码的文字" else "要解码的摩斯码") },
                placeholder = { Text(if (encode) "输入文字，如 SOS" else "粘贴摩斯码，如 ... --- ...") },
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
                    selected = encode,
                    onClick = { encode = true },
                    label = { Text("编码") },
                )
                FilterChip(
                    selected = !encode,
                    onClick = { encode = false },
                    label = { Text("解码") },
                )
            }
        }
        item(key = "hint") {
            Text(
                "标准 ITU 码表：字母间一个空格，单词间用 / 分隔；码表里没有的字符（如中文）编码时会跳过，解码时查不到的码段显示为 ?。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item(key = "action") {
            Button(
                onClick = ::convert,
                enabled = input.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text(if (encode) "编码" else "解码") }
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
                            if (encode) "编码结果" else "解码结果",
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
