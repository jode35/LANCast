package com.ztools.app.tools.qrcode.ui

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color

private val GlyphPattern = listOf(
    "XXX.XXX",
    "X.X.X.X",
    "XXX.XXX",
    ".......",
    "XXX.X.X",
    "X.X..X.",
    "XXX.X.X",
)

/** 二维码风格的小图标:三个定位角加几个散点。用画布绘制,任何尺寸都清晰,并跟随主题色。 */
@Composable
fun QrGlyph(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.onPrimaryContainer,
) {
    Canvas(modifier = modifier) {
        val cells = GlyphPattern.size
        val cell = this.size.minDimension / cells
        val inset = cell * 0.07f
        val radius = CornerRadius(cell * 0.22f, cell * 0.22f)
        for (row in 0 until cells) {
            for (col in 0 until cells) {
                if (GlyphPattern[row][col] != 'X') continue
                drawRoundRect(
                    color = color,
                    topLeft = Offset(col * cell + inset, row * cell + inset),
                    size = Size(cell - inset * 2, cell - inset * 2),
                    cornerRadius = radius,
                )
            }
        }
    }
}
