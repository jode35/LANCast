package com.ztools.app.tools.morse

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「摩斯电码」工具。宿主给工具页套统一顶栏。 */
val morseTool = ZTool(
    id = ToolRegistry.MORSE,
    title = "摩斯电码",
    description = "文字与摩斯码互转，标准 ITU 码表",
    icon = Icons.Filled.Code,
    content = { ctx -> MorseScreen(ctx) },
)
