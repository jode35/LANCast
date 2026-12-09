package com.ztools.app.tools.mdcolor

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ztools.app.core.util.ClipboardUtil
import com.ztools.app.tools.ToolContext
import com.ztools.app.tools.mdcolor.logic.MD_FAMILIES
import com.ztools.app.tools.mdcolor.logic.MdFamily
import kotlinx.coroutines.launch

/**
 * MD 配色参考：Material Design 公开色表。
 * 点一个色系，下面展开它的全部档位；点某个色值，复制色值。
 */
@Composable
fun MdColorScreen(ctx: ToolContext) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 只存下标（Int），不要直接存 MdFamily：数据类不可保存，旋转屏幕时会崩。
    var selectedIndex by rememberSaveable { mutableStateOf(0) }
    val selected = MD_FAMILIES[selectedIndex]

    fun toast(message: String) {
        scope.launch { ctx.snackbar.showSnackbar(message) }
    }

    fun copyHex(hex: String) {
        if (ClipboardUtil.copyText(context, hex)) toast("已复制 $hex") else toast("复制失败")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(MD_FAMILIES, key = { it.englishName }) { family ->
            FamilyRow(
                family = family,
                selected = family == selected,
                onClick = { selectedIndex = MD_FAMILIES.indexOf(family) },
            )
        }
        item(key = "shades-title") {
            Text(
                "${selected.name} · ${selected.englishName}",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        items(selected.shades.chunked(2), key = { row -> row.joinToString { it.name } }) { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                row.forEach { shade ->
                    ShadeCard(
                        name = shade.name,
                        hex = shade.hex,
                        onClick = { copyHex(shade.hex) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        item(key = "hint") {
            Text(
                "点色值可以复制，粘贴到设计工具里直接用。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FamilyRow(family: MdFamily, selected: Boolean, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant,
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.surfaceContainerLow
            else MaterialTheme.colorScheme.surface,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(parseHex(family.mainHex)),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(family.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    family.englishName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                family.mainHex,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ShadeCard(name: String, hex: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = parseHex(hex)
    val darkText = isLight(color)
    Box(
        modifier = modifier
            .height(64.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(color)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Column {
            Text(
                name,
                style = MaterialTheme.typography.labelMedium,
                color = if (darkText) Color(0xFF1A1A1A) else Color.White,
            )
            Text(
                hex,
                style = MaterialTheme.typography.bodySmall,
                color = if (darkText) Color(0xFF1A1A1A) else Color.White,
            )
        }
    }
}

/** "#RRGGBB" → Compose Color；解析失败时返回灰色。 */
private fun parseHex(hex: String): Color = try {
    Color(android.graphics.Color.parseColor(hex))
} catch (e: IllegalArgumentException) {
    Color.Gray
}

/** 浅色底用深字，深色底用白字。 */
private fun isLight(color: Color): Boolean {
    val luminance = 0.299f * color.red + 0.587f * color.green + 0.114f * color.blue
    return luminance > 0.6f
}
