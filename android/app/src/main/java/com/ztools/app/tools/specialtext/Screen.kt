package com.ztools.app.tools.specialtext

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ztools.app.core.util.ClipboardUtil
import com.ztools.app.core.util.IntentUtil
import com.ztools.app.tools.ToolContext
import com.ztools.app.tools.specialtext.logic.FancyText
import com.ztools.app.tools.specialtext.logic.SpecialText
import kotlinx.coroutines.launch

/**
 * 特殊文本生成，分两块（同一个输入框）：
 *
 * 特殊文本（只音原版的 11 种样式）：选样式，点“生成文字”，下面出结果，
 * 可以复制或分享。做法是在每个字符之间插组合符号，或把整段文字包起来。
 *
 * 普通文本（原来那 5 种 Unicode 数学花体，保留）：输入后实时生成 5 种风格，
 * 点一行复制那行。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpecialTextScreen(ctx: ToolContext) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by rememberSaveable { mutableStateOf("") }
    var selectedStyleIndex by rememberSaveable { mutableIntStateOf(0) }
    var fancyExpanded by rememberSaveable { mutableStateOf(false) }
    var fancyResult by rememberSaveable { mutableStateOf<String?>(null) }

    fun toast(message: String) {
        scope.launch { ctx.snackbar.showSnackbar(message) }
    }

    val results = if (input.isBlank()) emptyList() else SpecialText.convertAll(input)
    val selectedStyle = FancyText.Style.entries[selectedStyleIndex]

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
                placeholder = { Text("输入要变花样的文字，如 666") },
                trailingIcon = {
                    if (input.isNotEmpty()) {
                        IconButton(onClick = { input = ""; fancyResult = null }) {
                            Icon(Icons.Default.Close, contentDescription = "清除")
                        }
                    }
                },
                minLines = 2,
                maxLines = 4,
            )
        }
        item(key = "fancy-header") {
            Text(
                "特殊文本",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        item(key = "fancy-edit") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ExposedDropdownMenuBox(
                        expanded = fancyExpanded,
                        onExpandedChange = { fancyExpanded = it },
                    ) {
                        OutlinedTextField(
                            value = selectedStyle.label,
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("请选择样式") },
                            trailingIcon = {
                                ExposedDropdownMenuDefaults.TrailingIcon(expanded = fancyExpanded)
                            },
                            modifier = Modifier.menuAnchor().fillMaxWidth(),
                        )
                        ExposedDropdownMenu(
                            expanded = fancyExpanded,
                            onDismissRequest = { fancyExpanded = false },
                        ) {
                            FancyText.Style.entries.forEachIndexed { index, style ->
                                DropdownMenuItem(
                                    text = { Text(style.label) },
                                    onClick = {
                                        selectedStyleIndex = index
                                        fancyExpanded = false
                                    },
                                )
                            }
                        }
                    }
                    Button(
                        onClick = {
                            fancyResult = FancyText.format(input, selectedStyle)
                        },
                        enabled = input.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("生成文字") }
                }
            }
        }
        if (fancyResult != null) {
            item(key = "fancy-result") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            "结果",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        SelectionContainer {
                            Text(fancyResult!!, style = MaterialTheme.typography.bodyLarge)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(onClick = {
                                if (ClipboardUtil.copyText(context, fancyResult!!)) toast("复制成功")
                                else toast("复制失败")
                            }) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "复制")
                            }
                            IconButton(onClick = {
                                if (!IntentUtil.shareText(context, fancyResult!!, "分享文字")) {
                                    toast("没有可分享的应用")
                                }
                            }) {
                                Icon(Icons.Filled.Share, contentDescription = "分享")
                            }
                        }
                    }
                }
            }
        }
        item(key = "plain-header") {
            Text(
                "普通文本",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        item(key = "hint") {
            Text(
                "普通文本是 Unicode 数学花体，实时生成，点一行复制那行。数字只在粗体和双线体里有对应字符。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(results, key = { it.first.name }) { (style, text) ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        style.label,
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
                            if (ClipboardUtil.copyText(context, text)) toast("已复制${style.label}")
                            else toast("复制失败")
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("复制${style.label}") }
                }
            }
        }
        if (results.isEmpty()) {
            item(key = "empty") {
                Text(
                    "在上面输入文字，这里会实时生成 5 种风格。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
