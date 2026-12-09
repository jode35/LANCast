package com.ztools.app.tools.numberscript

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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.LazyColumn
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
import com.ztools.app.tools.numberscript.logic.ScriptConverter
import com.ztools.app.tools.numberscript.logic.ScriptConverter.ScriptType
import kotlinx.coroutines.launch

/**
 * 数字上下标：输入文字，实时把里面的数字和 + - ( ) 换成上标或下标。
 * 例：上标 "x10" → "x¹⁰"；下标 "H2O" → "H₂O"。其他字符不动。
 */
@Composable
fun NumberScriptScreen(ctx: ToolContext) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf(ScriptType.SUPER) }

    fun toast(message: String) {
        scope.launch { ctx.snackbar.showSnackbar(message) }
    }

    val output = ScriptConverter.convert(input, type)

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
                label = { Text("输入文字") },
                placeholder = { Text("例如：x10、H2O、a(n+1)") },
                trailingIcon = {
                    if (input.isNotEmpty()) {
                        IconButton(onClick = { input = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "清除")
                        }
                    }
                },
                minLines = 3,
                maxLines = 6,
            )
        }
        item(key = "type") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "转换方式",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = type == ScriptType.SUPER,
                        onClick = { type = ScriptType.SUPER },
                        label = { Text("上标") },
                    )
                    FilterChip(
                        selected = type == ScriptType.SUB,
                        onClick = { type = ScriptType.SUB },
                        label = { Text("下标") },
                    )
                }
                Text(
                    if (type == ScriptType.SUPER) "数字会变成 ⁰¹²³…，如 10²" else "数字会变成 ₀₁₂₃…，如 H₂O",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (input.isNotEmpty()) {
            item(key = "result") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            "转换结果",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        SelectionContainer {
                            Text(output, style = MaterialTheme.typography.titleLarge)
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                if (ClipboardUtil.copyText(context, output)) toast("已复制")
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
