package com.ztools.app.tools.shorturl

import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ztools.app.tools.ToolContext
import com.ztools.app.tools.ZTool
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 注册到首页的「短网址生成」工具。 */
val shortUrlTool = ZTool(
    id = "shorturl",
    title = "短网址生成",
    description = "长链接一键变短，支持二维码和历史记录",
    icon = Icons.Filled.Link,
    content = { ctx -> ShortUrlScreen(ctx) },
)

@Composable
fun ShortUrlScreen(ctx: ToolContext, vm: ShortUrlViewModel = viewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var showQr by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    fun toast(message: String) {
        scope.launch {
            ctx.snackbar.currentSnackbarData?.dismiss()
            ctx.snackbar.showSnackbar(message, duration = SnackbarDuration.Short)
        }
    }

    // 从系统「分享」菜单进来的链接：自动生成
    LaunchedEffect(ctx.sharedText) {
        val shared = ctx.sharedText
        if (!shared.isNullOrBlank()) {
            vm.onSharedText(shared)
            ctx.consumeSharedText()
        }
    }

    val result = vm.result

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "form") {
            FormSection(
                vm = vm,
                onPaste = {
                    val text = Actions.paste(context)
                    if (text.isNullOrBlank()) {
                        toast("剪贴板里没有内容")
                    } else {
                        vm.input = UrlUtils.extractUrl(text) ?: text.trim()
                    }
                },
                onGenerate = {
                    focus.clearFocus()
                    vm.shorten()
                },
            )
        }

        vm.error?.let { message ->
            item(key = "error") { ErrorCard(message) }
        }

        if (result != null) {
            item(key = "result") {
                ResultCard(
                    r = result,
                    onCopy = {
                        if (Actions.copy(context, result.shortUrl)) toast("已复制短链接") else toast("复制失败")
                    },
                    onShare = { Actions.share(context, result.shortUrl) },
                    onOpen = {
                        if (!Actions.openInBrowser(context, result.shortUrl)) toast("没有可用的浏览器")
                    },
                    onQr = { showQr = true },
                )
            }
        }

        if (vm.history.isNotEmpty()) {
            item(key = "history-header") {
                HistoryHeader(count = vm.history.size, onClear = { confirmClear = true })
            }
            items(vm.history, key = { it.shortUrl + it.time }) { entry ->
                HistoryRow(
                    entry = entry,
                    onUse = { vm.useHistory(entry) },
                    onCopy = {
                        if (Actions.copy(context, entry.shortUrl)) toast("已复制短链接") else toast("复制失败")
                    },
                    onDelete = { vm.deleteHistory(entry) },
                )
            }
        }
    }

    if (showQr && result != null) {
        QrDialog(url = result.shortUrl, onDismiss = { showQr = false })
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空历史记录？") },
            text = { Text("只会删除本机上的记录，已经生成的短链接依然有效。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearHistory()
                    confirmClear = false
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun FormSection(
    vm: ShortUrlViewModel,
    onPaste: () -> Unit,
    onGenerate: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = vm.input,
            onValueChange = { vm.input = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("长链接") },
            placeholder = { Text("粘贴或输入要缩短的网址") },
            leadingIcon = { Icon(Icons.Filled.Link, contentDescription = null) },
            trailingIcon = {
                if (vm.input.isEmpty()) {
                    IconButton(onClick = onPaste) {
                        Icon(Icons.Filled.ContentPaste, contentDescription = "粘贴")
                    }
                } else {
                    IconButton(onClick = { vm.input = ""; vm.clearOutput() }) {
                        Icon(Icons.Filled.Close, contentDescription = "清除")
                    }
                }
            },
            minLines = 2,
            maxLines = 4,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )

        Text(
            "短网址服务",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ServiceId.entries.forEach { s ->
                FilterChip(
                    selected = vm.service == s,
                    onClick = { vm.selectService(s) },
                    label = { Text(s.label) },
                )
            }
        }

        val hint = when (vm.service) {
            ServiceId.VGd -> "官方 API，支持自定义后缀"
            ServiceId.Custom -> "使用你自己的接口，填写方式见下方说明"
        }
        Text(
            hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (vm.service == ServiceId.Custom) {
            OutlinedTextField(
                value = vm.customTemplate,
                onValueChange = vm::updateCustomTemplate,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("自定义接口地址（GET）") },
                placeholder = { Text("https://example.com/api?url={url}") },
                supportingText = {
                    Text("用 {url} 代表长链接，可选 {alias} 代表后缀。必须是 https；返回纯文本短链或 JSON 均可（自动识别 shorturl / short_url / url 等字段）。")
                },
                trailingIcon = {
                    if (vm.customTemplate.isNotEmpty()) {
                        IconButton(onClick = { vm.updateCustomTemplate(""); vm.clearOutput() }) {
                            Icon(Icons.Filled.Close, contentDescription = "清除")
                        }
                    }
                },
                minLines = 2,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
        }

        val aliasOk = vm.aliasSupported
        val aliasTrim = vm.alias.trim()
        OutlinedTextField(
            value = vm.alias,
            onValueChange = { vm.alias = it.filter { c -> !c.isWhitespace() }.take(30) },
            modifier = Modifier.fillMaxWidth(),
            enabled = aliasOk,
            singleLine = true,
            label = { Text("自定义后缀（可选）") },
            placeholder = { Text("例如 my_link2026") },
            isError = aliasOk && aliasTrim.isNotEmpty() && !UrlUtils.isValidAlias(aliasTrim),
            supportingText = {
                Text(if (aliasOk) "5–30 位字母、数字、下划线；留空则随机生成" else "当前服务不支持自定义后缀")
            },
            trailingIcon = {
                if (aliasOk && vm.alias.isNotEmpty()) {
                    IconButton(onClick = { vm.alias = ""; vm.clearOutput() }) {
                        Icon(Icons.Filled.Close, contentDescription = "清除")
                    }
                }
            },
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "生成后自动复制",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = vm.autoCopy, onCheckedChange = vm::updateAutoCopy)
        }

        Button(
            onClick = onGenerate,
            enabled = !vm.loading && vm.input.isNotBlank(),
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            if (vm.loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = LocalContentColor.current,
                )
                Spacer(Modifier.width(10.dp))
                Text(vm.progressText)
            } else {
                Text("生成短链接", style = MaterialTheme.typography.titleMedium)
            }
        }
        if (vm.loading) {
            TextButton(onClick = vm::cancel, modifier = Modifier.fillMaxWidth()) { Text("取消") }
        }
    }
}

@Composable
private fun ErrorCard(message: String) {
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

@Composable
private fun ResultCard(
    r: UiResult,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onOpen: () -> Unit,
    onQr: () -> Unit,
) {
    val onContainer = MaterialTheme.colorScheme.onSurface
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "你的短链接",
                style = MaterialTheme.typography.labelLarge,
                color = onContainer.copy(alpha = 0.7f),
            )
            SelectionContainer {
                Text(
                    text = r.shortUrl,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = onContainer,
                )
            }
            val meta = buildString {
                append(r.serviceLabel)
                append(" · 原链接 ${r.longUrl.length} 字符 → ${r.shortUrl.length} 字符")
                if (r.fromHistory) append(" · 来自历史记录")
                if (r.autoCopied) append(" · 已自动复制")
            }
            Text(
                meta,
                style = MaterialTheme.typography.bodySmall,
                color = onContainer.copy(alpha = 0.7f),
            )
            Row(modifier = Modifier.fillMaxWidth()) {
                ActionItem("复制", onCopy, Modifier.weight(1f)) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "复制")
                }
                ActionItem("分享", onShare, Modifier.weight(1f)) {
                    Icon(Icons.Filled.Share, contentDescription = "分享")
                }
                ActionItem("打开", onOpen, Modifier.weight(1f)) {
                    Icon(Icons.Filled.OpenInBrowser, contentDescription = "在浏览器打开")
                }
                ActionItem("二维码", onQr, Modifier.weight(1f)) {
                    Text(
                        "QR",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionItem(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        FilledTonalIconButton(onClick = onClick) {
            icon()
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun HistoryHeader(count: Int, onClear: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "历史记录（$count）",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onClear) {
            Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("清空")
        }
    }
}

@Composable
private fun HistoryRow(
    entry: HistoryItem,
    onUse: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        onClick = onUse,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.small,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    entry.shortUrl,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    entry.longUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${entry.service} · ${formatTime(entry.time)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onCopy) {
                Icon(Icons.Filled.ContentCopy, contentDescription = "复制")
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = "删除")
            }
        }
    }
}

@Composable
private fun QrDialog(url: String, onDismiss: () -> Unit) {
    val bitmap = remember(url) { runCatching { QrCode.create(url, 640) }.getOrNull() }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        title = { Text("扫码访问") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "短链接二维码",
                        modifier = Modifier
                            .size(240.dp)
                            .clip(RoundedCornerShape(12.dp)),
                    )
                } else {
                    Text("二维码生成失败")
                }
                Spacer(Modifier.height(12.dp))
                Text(url, style = MaterialTheme.typography.bodyMedium)
            }
        },
    )
}

private fun formatTime(millis: Long): String =
    if (millis <= 0L) "" else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
