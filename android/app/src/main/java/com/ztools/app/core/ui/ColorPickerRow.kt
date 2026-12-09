package com.ztools.app.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ztools.app.tools.qrcode.ui.QrColorPickerDialog
import java.util.Locale

/**
 * 各工具共用的选色行：当前颜色圆点 + 色值 + “选择颜色”按钮。
 * 点按钮弹出丰富的选色弹窗（20 个预设色 + 4 个浅色 + 自定义 HSV/HEX），
 * 确认后把 ARGB 颜色交给 [onColorSelected]。
 * dialogTitle 不传时弹窗标题显示“选择颜色”。
 */
@Composable
fun ColorPickerRow(
    label: String,
    colorArgb: Int,
    onColorSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    dialogTitle: String = "选择颜色",
) {
    var showPicker by remember { mutableStateOf(false) }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Color(colorArgb))
                    .border(1.dp, Color.Gray, CircleShape),
            )
            Text(
                text = String.format(Locale.ROOT, "#%06X", colorArgb and 0x00FFFFFF),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = { showPicker = true }) { Text("选择颜色") }
        }
    }

    if (showPicker) {
        QrColorPickerDialog(
            initialColorArgb = colorArgb,
            onDismiss = { showPicker = false },
            onConfirm = { argb ->
                showPicker = false
                onColorSelected(argb)
            },
            title = dialogTitle,
        )
    }
}
