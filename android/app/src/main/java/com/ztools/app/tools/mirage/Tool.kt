package com.ztools.app.tools.mirage

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「隐藏图制作」工具。宿主给工具页套统一顶栏。 */
val mirageTool = ZTool(
    id = ToolRegistry.MIRAGE,
    title = "隐藏图制作",
    description = "两张图合成一张幻影坦克图",
    icon = Icons.Filled.VisibilityOff,
    content = { MirageScreen() },
)
