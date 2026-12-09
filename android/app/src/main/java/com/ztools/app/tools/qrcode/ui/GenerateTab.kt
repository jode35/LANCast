package com.ztools.app.tools.qrcode.ui
import com.lancast.app.R

import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ztools.app.core.ui.IconLabel
import com.ztools.app.core.util.ClipboardUtil
import com.ztools.app.tools.qrcode.GenerateProblem
import com.ztools.app.tools.qrcode.QrViewModel
import com.ztools.app.tools.qrcode.logic.QrColors
import com.ztools.app.tools.qrcode.logic.QrEncoder
import com.ztools.app.ui.theme.ZShape

/** 内容超过这么多字节时提示"二维码会比较密集"。 */
private const val DENSE_BYTES = 900

@Composable
fun GenerateTab(
    viewModel: QrViewModel,
    showMessage: (Int) -> Unit,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    var showColorPicker by rememberSaveable { mutableStateOf(false) }

    // Android 7~9 用系统"创建文档"窗口保存,不需要任何存储权限
    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png"),
    ) { uri ->
        if (uri != null) viewModel.saveToDocument(uri)
    }

    val input = viewModel.input
    val problem = viewModel.problem
    val generated = viewModel.generated
    val foregroundColorArgb = viewModel.foregroundColorArgb
    val byteLength = remember(input) { QrEncoder.utf8ByteLength(input) }

    val canUseGallery = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val onSave: () -> Unit = {
        if (canUseGallery) {
            viewModel.saveToGallery()
        } else {
            saveLauncher.launch(viewModel.suggestedFileName())
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        OutlinedTextField(
            value = input,
            onValueChange = viewModel::onInputChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.generate_input_label)) },
            placeholder = { Text(stringResource(R.string.generate_input_hint)) },
            minLines = 4,
            maxLines = 8,
            isError = problem != null,
            shape = ZShape,
            trailingIcon = {
                if (input.isNotEmpty()) {
                    IconButton(onClick = viewModel::clearInput) {
                        Icon(Icons.Default.Close, contentDescription = "清除")
                    }
                }
            },
            supportingText = {
                val message = when (problem) {
                    null -> stringResource(R.string.generate_counter, input.length, byteLength)
                    GenerateProblem.Empty -> stringResource(R.string.error_empty)
                    is GenerateProblem.TooLong -> stringResource(R.string.error_too_long, problem.byteLength)
                    GenerateProblem.Failed -> stringResource(R.string.error_generate_failed)
                }
                Text(message)
            },
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = {
                    val clip = ClipboardUtil.readText(context)
                    if (clip == null) {
                        showMessage(R.string.msg_clipboard_empty)
                    } else {
                        viewModel.onInputChange(clip)
                    }
                },
            ) {
                IconLabel(R.drawable.ic_content_paste, stringResource(R.string.action_paste))
            }
        }

        CameraScanSection(viewModel = viewModel, showMessage = showMessage)

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.generate_color_label),
                style = MaterialTheme.typography.labelLarge,
            )
            OutlinedButton(
                onClick = { showColorPicker = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color(foregroundColorArgb))
                        .border(1.dp, colors.outlineVariant, CircleShape),
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    text = stringResource(R.string.qr_color_current, formatQrColorHex(foregroundColorArgb)),
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Start,
                )
                Text(stringResource(R.string.action_choose_color), color = colors.primary)
            }
            Text(
                text = stringResource(R.string.generate_color_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }

        Button(
            onClick = {
                focusManager.clearFocus()
                viewModel.generate()
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            Text(stringResource(R.string.action_generate))
        }

        if (generated != null) {
            QrPreview(
                bitmap = generated.bitmap,
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .align(Alignment.CenterHorizontally),
            )
            Text(
                text = generated.content,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalButton(
                    onClick = onSave,
                    modifier = Modifier.weight(1f),
                ) {
                    IconLabel(R.drawable.ic_download, stringResource(R.string.action_save_image))
                }
                FilledTonalButton(
                    onClick = viewModel::shareImage,
                    modifier = Modifier.weight(1f),
                ) {
                    IconLabel(R.drawable.ic_share, stringResource(R.string.action_share_image))
                }
            }
            Text(
                text = stringResource(
                    if (canUseGallery) R.string.generate_save_hint_gallery else R.string.generate_save_hint_legacy,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            if (generated.byteLength > DENSE_BYTES) {
                Text(
                    text = stringResource(R.string.generate_dense_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        } else {
            QrPlaceholder()
        }
        if (showColorPicker) {
            QrColorPickerDialog(
                initialColorArgb = foregroundColorArgb,
                onDismiss = { showColorPicker = false },
                onConfirm = { color ->
                    viewModel.setForegroundColor(color)
                    showColorPicker = false
                },
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** 二维码本身自带白色底和留白,这里只做圆角裁剪和细边框,让码图保持白底。 */
@Composable
private fun QrPreview(
    bitmap: Bitmap,
    modifier: Modifier = Modifier,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val shape = ZShape
    Image(
        bitmap = image,
        contentDescription = stringResource(R.string.cd_qr_image),
        filterQuality = FilterQuality.None,
        modifier = modifier
            .aspectRatio(1f)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
    )
}

@Composable
private fun QrPlaceholder(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = ZShape
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, shape)
            .padding(horizontal = 20.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        QrGlyph(modifier = Modifier.size(56.dp), color = colors.outlineVariant)
        Text(
            text = stringResource(R.string.generate_placeholder),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}
