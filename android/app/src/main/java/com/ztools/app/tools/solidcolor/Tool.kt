package com.ztools.app.tools.solidcolor

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FormatColorFill
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「纯色图制作」工具。宿主给工具页套统一顶栏。 */
val solidColorTool = ZTool(
    id = ToolRegistry.SOLID_COLOR,
    title = "纯色图制作",
    description = "选颜色和尺寸，生成纯色图",
    icon = Icons.Filled.FormatColorFill,
    content = { SolidColorScreen() },
)
