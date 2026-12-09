package com.ztools.app.tools.mdcolor

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Palette
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「MD配色参考」工具。宿主给工具页套统一顶栏。 */
val mdColorTool = ZTool(
    id = ToolRegistry.MD_COLOR,
    title = "MD配色参考",
    description = "Material Design 色表，点色值复制",
    icon = Icons.Filled.Palette,
    content = { ctx -> MdColorScreen(ctx) },
)
