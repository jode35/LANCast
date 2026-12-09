package com.ztools.app.tools.video

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「视图解析」工具。页面自带顶栏，所以 fullScreen = true。 */
val videoTool = ZTool(
    id = ToolRegistry.VIDEO,
    title = "视图解析",
    description = "解析后可下载视频、图集",
    icon = Icons.Filled.PlayArrow,
    fullScreen = true,
    content = { ctx -> VideoScreen(onBack = ctx.onBack) },
)
