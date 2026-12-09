package com.ztools.app.tools.textimage

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TextFields
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「图片文字化」工具。宿主给工具页套统一顶栏。 */
val textImageTool = ZTool(
    id = ToolRegistry.TEXT_IMAGE,
    title = "图片文字化",
    description = "用文字铺满整张图，字取原图颜色",
    icon = Icons.Filled.TextFields,
    content = { TextImageScreen() },
)
