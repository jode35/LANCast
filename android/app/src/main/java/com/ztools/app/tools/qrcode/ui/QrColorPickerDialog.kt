package com.ztools.app.tools.qrcode.ui
import com.lancast.app.R

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ztools.app.tools.qrcode.logic.QrColors
import java.util.Locale

private val PickerSurface = Color(0xFFF0F1F5)
private val PickerAction = Color(0xFF547493)

internal fun formatQrColorHex(argb: Int): String =
    String.format(Locale.ROOT, "%06X", argb and 0x00FFFFFF)

/**
 * 丰富的选色弹窗：20 个预设深色 + 4 个浅色 + 自定义颜色（HSV 方块 + 色相条 + HEX）。
 * 各工具共用这一套选色系统。title 不传时显示“二维码颜色”。
 */
@Composable
fun QrColorPickerDialog(
    initialColorArgb: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
    title: String? = null,
) {
    var customPage by remember(initialColorArgb) { mutableStateOf(false) }
    var selectedColor by remember(initialColorArgb) { mutableIntStateOf(initialColorArgb) }
    var draftColor by remember(initialColorArgb) { mutableIntStateOf(initialColorArgb) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 22.dp, vertical = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * 0.94f),
                shape = RoundedCornerShape(32.dp),
                color = PickerSurface,
                shadowElevation = 14.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Text(
                        text = title ?: stringResource(R.string.generate_color_label),
                        style = MaterialTheme.typography.headlineSmall.copy(fontSize = 26.sp),
                        color = Color(0xFF17191D),
                    )

                    if (!customPage) {
                        PresetPalette(
                            selectedColor = selectedColor,
                            onSelect = {
                                selectedColor = it
                                draftColor = it
                            },
                        )
                        PickerActions(
                            leading = stringResource(R.string.action_custom_color),
                            onLeading = { customPage = true },
                            onConfirm = { onConfirm(selectedColor) },
                        )
                    } else {
                        CustomColorEditor(
                            beforeColor = selectedColor,
                            colorArgb = draftColor,
                            onColorChange = { draftColor = it },
                        )
                        PickerActions(
                            leading = stringResource(R.string.action_preset_colors),
                            onLeading = {
                                selectedColor = draftColor
                                customPage = false
                            },
                            onConfirm = { onConfirm(draftColor) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetPalette(
    selectedColor: Int,
    onSelect: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        QrColors.VIVID.chunked(4).forEach { rowColors ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                rowColors.forEach { argb ->
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center,
                    ) {
                        ColorSwatch(
                            argb = argb,
                            selected = selectedColor == argb,
                            onClick = { onSelect(argb) },
                        )
                    }
                }
            }
        }
        HorizontalDivider(color = Color(0xFFD0D2D7), thickness = 1.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QrColors.LIGHT.forEach { argb ->
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    ColorSwatch(
                        argb = argb,
                        selected = selectedColor == argb,
                        onClick = { onSelect(argb) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ColorSwatch(
    argb: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val swatchColor = Color(argb)
    val outlineColor = if (selected) Color(0xFF30343A) else Color(0xFF45484E)
    Box(
        modifier = Modifier
            .size(54.dp)
            .clip(CircleShape)
            .background(swatchColor)
            .border(if (selected) 2.dp else 1.dp, outlineColor, CircleShape)
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Default.Check,
                contentDescription = stringResource(R.string.cd_selected_color),
                tint = if (AndroidColor.luminance(argb) > 0.55f) Color(0xFF17191D) else Color.White,
                modifier = Modifier.size(32.dp),
            )
        }
    }
}

@Composable
private fun CustomColorEditor(
    beforeColor: Int,
    colorArgb: Int,
    onColorChange: (Int) -> Unit,
) {
    val initialHsv = remember(colorArgb) { FloatArray(3).also { AndroidColor.colorToHSV(colorArgb, it) } }
    var hue by remember { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember { mutableFloatStateOf(initialHsv[1]) }
    var value by remember { mutableFloatStateOf(initialHsv[2]) }
    var hexText by remember(colorArgb) { mutableStateOf(formatQrColorHex(colorArgb)) }

    fun updateFromHsv(newHue: Float = hue, newSaturation: Float = saturation, newValue: Float = value) {
        hue = newHue.coerceIn(0f, 360f)
        saturation = newSaturation.coerceIn(0f, 1f)
        value = newValue.coerceIn(0f, 1f)
        onColorChange(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value)))
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val pickerHeight = ((maxWidth - 40.dp) / 0.78f).coerceIn(220.dp, 360.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(pickerHeight),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HsvSquare(
                hue = hue,
                saturation = saturation,
                value = value,
                modifier = Modifier.weight(1f).fillMaxSize(),
                onChange = { newSaturation, newValue ->
                    saturation = newSaturation
                    value = newValue
                    onColorChange(AndroidColor.HSVToColor(floatArrayOf(hue, saturation, value)))
                },
            )
            HueStrip(
                hue = hue,
                modifier = Modifier.width(28.dp).fillMaxSize(),
                onChange = { updateFromHsv(newHue = it) },
            )
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(beforeColor))
                .border(1.dp, Color(0xFF81858C), RoundedCornerShape(3.dp)),
        )
        Text("→", style = MaterialTheme.typography.titleLarge, color = Color(0xFF30343A))
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color(colorArgb))
                .border(1.dp, Color(0xFF81858C), RoundedCornerShape(3.dp)),
        )
        OutlinedTextField(
            value = hexText,
            onValueChange = { input ->
                val normalized = input.uppercase(Locale.ROOT).filter { it in "0123456789ABCDEF" }.take(6)
                hexText = normalized
                if (normalized.length == 6) {
                    val parsed = AndroidColor.parseColor("#$normalized")
                    val hsv = FloatArray(3).also { AndroidColor.colorToHSV(parsed, it) }
                    hue = hsv[0]
                    saturation = hsv[1]
                    value = hsv[2]
                    onColorChange(parsed or (0xFF shl 24))
                }
            },
            modifier = Modifier.weight(1f),
            prefix = { Text("#") },
            label = { Text(stringResource(R.string.qr_color_hex_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                keyboardType = KeyboardType.Ascii,
            ),
        )
    }
}

@Composable
private fun HsvSquare(
    hue: Float,
    saturation: Float,
    value: Float,
    modifier: Modifier = Modifier,
    onChange: (Float, Float) -> Unit,
) {
    val onChangeState = rememberUpdatedState(onChange)
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(2.dp))
            .border(1.dp, Color(0xFF9A9DA4), RoundedCornerShape(2.dp))
            .pointerInput(Unit) {
                detectTapGestures { point ->
                    onChangeState.value(
                        (point.x / size.width).coerceIn(0f, 1f),
                        (1f - point.y / size.height).coerceIn(0f, 1f),
                    )
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    onChangeState.value(
                        (change.position.x / size.width).coerceIn(0f, 1f),
                        (1f - change.position.y / size.height).coerceIn(0f, 1f),
                    )
                }
            },
    ) {
        val pureHue = Color.hsv(hue.coerceIn(0f, 360f), 1f, 1f)
        drawRect(Brush.horizontalGradient(listOf(Color.White, pureHue)))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))

        val marker = Offset(saturation * size.width, (1f - value) * size.height)
        drawCircle(Color(0xCC20242A), radius = 10.dp.toPx(), center = marker)
        drawCircle(Color.White, radius = 7.dp.toPx(), center = marker)
        drawCircle(Color.hsv(hue.coerceIn(0f, 360f), saturation, value), radius = 4.5.dp.toPx(), center = marker)
    }
}

@Composable
private fun HueStrip(
    hue: Float,
    modifier: Modifier = Modifier,
    onChange: (Float) -> Unit,
) {
    val onChangeState = rememberUpdatedState(onChange)
    val hueColors = listOf(
        Color(0xFFFF0000),
        Color(0xFFFF00FF),
        Color(0xFF0000FF),
        Color(0xFF00FFFF),
        Color(0xFF00FF00),
        Color(0xFFFFFF00),
        Color(0xFFFF0000),
    )
    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(2.dp))
            .pointerInput(Unit) {
                detectTapGestures { point ->
                    onChangeState.value((point.y / size.height * 360f).coerceIn(0f, 360f))
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    change.consume()
                    onChangeState.value((change.position.y / size.height * 360f).coerceIn(0f, 360f))
                }
            },
    ) {
        drawRect(Brush.verticalGradient(hueColors))
        val markerY = hue / 360f * size.height
        drawRoundRect(
            color = Color(0xE6333942),
            topLeft = Offset(0f, markerY - 5.dp.toPx()),
            size = Size(size.width, 10.dp.toPx()),
            cornerRadius = CornerRadius(2.dp.toPx()),
            style = Stroke(width = 3.dp.toPx()),
        )
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(0f, markerY - 5.dp.toPx()),
            size = Size(size.width, 10.dp.toPx()),
            cornerRadius = CornerRadius(2.dp.toPx()),
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

@Composable
private fun PickerActions(
    leading: String,
    onLeading: () -> Unit,
    onConfirm: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onLeading) {
            Text(leading, color = PickerAction, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onConfirm) {
            Text(stringResource(R.string.action_confirm), color = PickerAction, style = MaterialTheme.typography.titleMedium)
        }
    }
}
