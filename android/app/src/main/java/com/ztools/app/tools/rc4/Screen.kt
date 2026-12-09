package com.ztools.app.tools.rc4

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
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
import com.ztools.app.tools.rc4.logic.Rc4Cipher
import com.ztools.app.tools.rc4.logic.Rc4Cipher.TextCharset
import com.ztools.app.tools.rc4.logic.Rc4Cipher.TextFormat
import kotlinx.coroutines.launch

/**
 * RC4 加解密：明文 + 密钥两个输入框，加密/解密切换，
 * 字符集七档、输入输出格式三档（原文 / 十六进制 / Base64）。
 * 结果显示在卡片里，可复制。
 */
@Composable
fun Rc4Screen(ctx: ToolContext) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf("") }
    var key by rememberSaveable { mutableStateOf("") }
    var encrypt by rememberSaveable { mutableStateOf(true) }
    var charset by rememberSaveable { mutableStateOf(TextCharset.UTF_8) }
    var format by rememberSaveable { mutableStateOf(TextFormat.HEX) }
    var result by rememberSaveable { mutableStateOf<String?>(null) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    fun toast(message: String) {
        scope.launch { ctx.snackbar.showSnackbar(message) }
    }

    fun convert() {
        if (key.isEmpty()) {
            error = "请先输入密钥"
            result = null
            return
        }
        when (val r = if (encrypt) Rc4Cipher.encrypt(input, key, charset, format)
            else Rc4Cipher.decrypt(input, key, charset, format)) {
            is Rc4Cipher.Result.Success -> {
                result = r.text
                error = null
            }
            Rc4Cipher.Result.Empty -> {
                result = null
                error = "请先输入内容和密钥"
            }
            is Rc4Cipher.Result.Failed -> {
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
                label = { Text(if (encrypt) "明文" else "密文") },
                placeholder = { Text(if (encrypt) "输入要加密的文字" else "输入要解密的密文") },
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
        item(key = "key") {
            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("密钥") },
                placeholder = { Text("输入密钥，加密解密要用同一个") },
                trailingIcon = {
                    if (key.isNotEmpty()) {
                        IconButton(onClick = { key = ""; result = null; error = null }) {
                            Icon(Icons.Default.Close, contentDescription = "清除")
                        }
                    }
                },
                singleLine = true,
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
        item(key = "charset") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "字符集",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextCharset.entries.forEach { cs ->
                        FilterChip(
                            selected = charset == cs,
                            onClick = { charset = cs },
                            label = { Text(cs.label) },
                        )
                    }
                }
            }
        }
        item(key = "format") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "密文格式",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextFormat.entries.forEach { f ->
                        FilterChip(
                            selected = format == f,
                            onClick = { format = f },
                            label = { Text(f.label) },
                        )
                    }
                }
                Text(
                    "十六进制最稳妥：原文格式的密文可能含不可见字符，复制后容易丢。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item(key = "action") {
            Button(
                onClick = ::convert,
                enabled = input.isNotBlank() && key.isNotEmpty(),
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
