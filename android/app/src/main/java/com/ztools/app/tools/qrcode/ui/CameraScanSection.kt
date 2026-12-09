package com.ztools.app.tools.qrcode.ui
import com.lancast.app.R

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ztools.app.core.ui.IconLabel
import com.ztools.app.core.util.ClipboardUtil
import com.ztools.app.core.util.IntentUtil
import com.ztools.app.core.util.findActivity
import com.ztools.app.tools.qrcode.QrViewModel
import com.ztools.app.tools.qrcode.ScanState
import com.ztools.app.tools.qrcode.logic.ContentKind
import com.ztools.app.tools.qrcode.logic.LinkSafety
import com.ztools.app.ui.theme.ZShape

/** 相机扫码作为二维码生成页内的一个区块，不再创建独立扫描标签页。 */
@Composable
fun CameraScanSection(
    viewModel: QrViewModel,
    showMessage: (Int) -> Unit,
) {
    val state = viewModel.scanState
    BackHandler(enabled = state != ScanState.Idle) { viewModel.clearScan() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when (state) {
            ScanState.Idle -> CameraEntry(onClick = viewModel::openCamera)
            ScanState.Camera -> CameraPanel(
                onClose = viewModel::clearScan,
                onDetected = viewModel::onCameraResult,
                onPhotoSelected = viewModel::scanImage,
                showMessage = showMessage,
            )
            ScanState.PhotoLoading -> PhotoScanLoadingPanel(onCancel = viewModel::clearScan)
            is ScanState.Result -> ScanResultPanel(
                text = state.text,
                onClear = viewModel::clearScan,
                onRescan = viewModel::openCamera,
                showMessage = showMessage,
            )
        }
    }
}

@Composable
private fun CameraEntry(onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = ZShape
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(MaterialTheme.shapes.medium)
                .background(colors.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_photo_camera),
                contentDescription = null,
                tint = colors.onPrimaryContainer,
                modifier = Modifier.size(26.dp),
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.scan_camera_title), style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
            Text(stringResource(R.string.scan_camera_desc), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

private fun isCameraGranted(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

@Composable
private fun ColumnScope.CameraPanel(
    onClose: () -> Unit,
    onDetected: (String) -> Unit,
    onPhotoSelected: (Uri) -> Unit,
    showMessage: (Int) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val hasCameraHardware = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    var hasPermission by remember { mutableStateOf(isCameraGranted(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var answered by rememberSaveable { mutableStateOf(false) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let(onPhotoSelected)
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        answered = true
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) hasPermission = isCameraGranted(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) {
        if (hasCameraHardware && !hasPermission && !asked) {
            asked = true
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    when {
        !hasCameraHardware -> InfoCard(
            title = stringResource(R.string.scan_camera_title),
            body = stringResource(R.string.scan_no_camera),
        )
        hasPermission -> CameraViewport(
            onClose = onClose,
            onDetected = onDetected,
            showMessage = showMessage,
        )
        else -> {
            val activity = context.findActivity()
            val canAskAgain = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA)
            val blocked = answered && !canAskAgain
            InfoCard(
                title = stringResource(R.string.scan_permission_title),
                body = stringResource(
                    if (blocked) R.string.scan_permission_blocked_body else R.string.scan_permission_body,
                ),
            ) {
                if (blocked) {
                    Button(
                        onClick = {
                            if (!IntentUtil.openAppSettings(context)) showMessage(R.string.msg_open_settings_failed)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.action_open_settings)) }
                } else {
                    Button(
                        onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.action_allow_camera)) }
                }
            }
        }
    }

    OutlinedButton(
        onClick = { photoPicker.launch("image/*") },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.action_scan_from_photo))
    }

    if (!hasPermission || !hasCameraHardware) {
        TextButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(stringResource(R.string.action_cancel))
        }
    }
}

@Composable
private fun ColumnScope.PhotoScanLoadingPanel(onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ZShape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, ZShape)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        CircularProgressIndicator()
        Text(stringResource(R.string.scan_photo_loading), color = colors.onSurface)
        TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
    }
}

@Composable
private fun CameraViewport(
    onClose: () -> Unit,
    onDetected: (String) -> Unit,
    showMessage: (Int) -> Unit,
) {
    var torchOn by remember { mutableStateOf(false) }
    var torchAvailable by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
            .clip(MaterialTheme.shapes.large)
            .background(Color.Black),
    ) {
        CameraScanner(
            modifier = Modifier.fillMaxSize(),
            torchEnabled = torchOn,
            onTorchAvailable = { torchAvailable = it },
            onQrDetected = onDetected,
            onCameraError = {
                showMessage(R.string.msg_camera_failed)
                onClose()
            },
        )
        ViewfinderOverlay(Modifier.fillMaxSize())
        OverlayIconButton(
            iconRes = R.drawable.ic_close,
            description = stringResource(R.string.action_close_camera),
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
        )
        if (torchAvailable) {
            OverlayIconButton(
                iconRes = if (torchOn) R.drawable.ic_flash_off else R.drawable.ic_flash_on,
                description = stringResource(if (torchOn) R.string.action_torch_off else R.string.action_torch_on),
                onClick = { torchOn = !torchOn },
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            )
        }
        Text(
            text = stringResource(R.string.scan_camera_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.5f))
                .padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun OverlayIconButton(
    @DrawableRes iconRes: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = Color.Black.copy(alpha = 0.5f),
            contentColor = Color.White,
        ),
    ) {
        Icon(painter = painterResource(iconRes), contentDescription = description)
    }
}

/** 取景框:四个角的白色折线。识别区域是整个预览画面。 */
@Composable
private fun ViewfinderOverlay(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val side = minOf(size.width, size.height) * 0.62f
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f
        val arm = side * 0.18f
        val stroke = 4.dp.toPx()
        fun corner(x: Float, y: Float, dx: Float, dy: Float) {
            drawLine(Color.White, Offset(x, y), Offset(x + dx * arm, y), stroke, cap = StrokeCap.Round)
            drawLine(Color.White, Offset(x, y), Offset(x, y + dy * arm), stroke, cap = StrokeCap.Round)
        }
        corner(left, top, 1f, 1f)
        corner(left + side, top, -1f, 1f)
        corner(left, top + side, 1f, -1f)
        corner(left + side, top + side, -1f, -1f)
    }
}

@Composable
private fun ColumnScope.ScanResultPanel(
    text: String,
    onClear: () -> Unit,
    onRescan: () -> Unit,
    showMessage: (Int) -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val kind = remember(text) { LinkSafety.classify(text) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ZShape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, ZShape)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        KindLabel(kind)
        SelectionContainer {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurface,
                modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
            )
        }
        KindNote(kind)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = {
                if (ClipboardUtil.copyText(context, text)) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) showMessage(R.string.msg_copied)
                } else showMessage(R.string.msg_copy_failed)
            },
            modifier = Modifier.weight(1f),
        ) { IconLabel(R.drawable.ic_content_copy, stringResource(R.string.action_copy)) }
        OutlinedButton(
            onClick = {
                val started = IntentUtil.shareText(context, text, context.getString(R.string.share_text_title))
                if (!started) showMessage(R.string.msg_share_failed)
            },
            modifier = Modifier.weight(1f),
        ) { IconLabel(R.drawable.ic_share, stringResource(R.string.action_share_text)) }
    }
    if (kind is ContentKind.WebLink) {
        Button(
            onClick = {
                if (!IntentUtil.openWebLink(context, kind.url)) showMessage(R.string.msg_no_browser)
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { IconLabel(R.drawable.ic_open_in_new, stringResource(R.string.action_open_link)) }
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TextButton(onClick = onClear, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.action_done))
        }
        Button(onClick = onRescan, modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.action_rescan))
        }
    }
}

@Composable
private fun KindLabel(kind: ContentKind) {
    val colors = MaterialTheme.colorScheme
    val label: String
    val container: Color
    val content: Color
    when (kind) {
        is ContentKind.WebLink -> {
            label = stringResource(R.string.kind_web)
            container = colors.primaryContainer
            content = colors.onPrimaryContainer
        }
        is ContentKind.OtherScheme -> {
            label = stringResource(R.string.kind_other, kind.scheme)
            container = colors.secondaryContainer
            content = colors.onSecondaryContainer
        }
        ContentKind.PlainText -> {
            label = stringResource(R.string.kind_text)
            container = colors.surfaceVariant
            content = colors.onSurfaceVariant
        }
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = content,
        modifier = Modifier.clip(CircleShape).background(container).padding(horizontal = 12.dp, vertical = 5.dp),
    )
}

@Composable
private fun KindNote(kind: ContentKind) {
    val colors = MaterialTheme.colorScheme
    when (kind) {
        is ContentKind.WebLink -> {
            Text(
                text = stringResource(R.string.result_host, kind.host),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            if (kind.hasUserInfo) {
                Text(
                    text = stringResource(R.string.result_userinfo_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }
            Text(stringResource(R.string.result_web_note), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        is ContentKind.OtherScheme -> Text(
            stringResource(R.string.result_other_note),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        ContentKind.PlainText -> Unit
    }
}

@Composable
private fun InfoCard(
    title: String,
    body: String,
    actions: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ZShape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, ZShape)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = colors.onSurface)
        Text(body, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        actions()
    }
}
