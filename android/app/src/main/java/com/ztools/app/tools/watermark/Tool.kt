package com.ztools.app.tools.watermark

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TextFields
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「图片水印」工具。宿主给工具页套统一顶栏。 */
val watermarkTool = ZTool(
    id = ToolRegistry.WATERMARK,
    title = "图片水印",
    description = "给图片盖上文字水印",
    icon = Icons.Filled.TextFields,
    content = { WatermarkScreen() },
)
