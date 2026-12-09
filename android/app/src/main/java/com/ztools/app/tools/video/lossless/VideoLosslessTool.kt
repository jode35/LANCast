package com.ztools.app.tools.video.lossless

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import com.ztools.app.tools.ZTool

val videoLosslessTool = ZTool(
    id = "video-lossless",
    title = "无损视频",
    description = "合并 · 截取 · 提取音频",
    icon = Icons.Filled.PlayArrow,
    fullScreen = true,
    content = { context -> VideoLosslessScreen(onBack = context.onBack) },
)
