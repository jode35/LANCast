package com.ztools.app.tools.qrcode.ui
import com.lancast.app.R

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ztools.app.core.ui.ToolTopBar
import com.ztools.app.core.util.IntentUtil
import com.ztools.app.tools.qrcode.QrEvent
import com.ztools.app.tools.qrcode.QrViewModel
import kotlinx.coroutines.launch

/**
 * 二维码单页：输入生成与相机扫码共享一个页面。
 * safeDrawing 同时避让状态栏、导航栏、刘海和软键盘,所以任何按钮都不会被系统栏或键盘遮住。
 */
@Composable
fun QrToolScreen(
    onBack: () -> Unit,
    viewModel: QrViewModel = viewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val showMessage = remember<(Int) -> Unit> {
        { resId ->
            scope.launch { snackbarHostState.showSnackbar(context.getString(resId)) }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is QrEvent.Message -> showMessage(event.resId)
                is QrEvent.ShareImage -> {
                    val started = IntentUtil.shareImage(
                        context,
                        event.uri,
                        context.getString(R.string.share_image_title),
                    )
                    if (!started) showMessage(R.string.msg_share_failed)
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            ToolTopBar(
                title = stringResource(R.string.tool_qr_title),
                onBack = onBack,
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                GenerateTab(viewModel = viewModel, showMessage = showMessage)
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp),
        )
    }
}
