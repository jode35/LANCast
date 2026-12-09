package com.ztools.app.tools.argb

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Palette
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「Argb配色」工具。宿主给工具页套统一顶栏。 */
val argbTool = ZTool(
    id = ToolRegistry.ARGB,
    title = "Argb配色",
    description = "四个滑杆调透明度和红绿蓝，实时预览",
    icon = Icons.Filled.Palette,
    content = { ctx -> ArgbScreen(ctx) },
)
