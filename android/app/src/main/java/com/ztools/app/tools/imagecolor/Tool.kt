package com.ztools.app.tools.imagecolor

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「图片主题色」工具。宿主给工具页套统一顶栏。 */
val imageColorTool = ZTool(
    id = ToolRegistry.IMAGE_COLOR,
    title = "图片主题色",
    description = "从图片里取主色、活力色和柔和色",
    icon = Icons.Filled.Image,
    content = { ctx -> ImageColorScreen(ctx) },
)
