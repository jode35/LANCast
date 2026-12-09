package com.ztools.app.tools.roundpic

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.RoundedCorner
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「圆角图片制作」工具。宿主给工具页套统一顶栏。 */
val roundPicTool = ZTool(
    id = ToolRegistry.ROUND_PIC,
    title = "圆角图片制作",
    description = "图片四角变圆角，透明底",
    icon = Icons.Filled.RoundedCorner,
    content = { RoundPicScreen() },
)
