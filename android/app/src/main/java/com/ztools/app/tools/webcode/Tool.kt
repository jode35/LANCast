package com.ztools.app.tools.webcode

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Public
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「网页源码获取」工具。宿主给工具页套统一顶栏。 */
val webCodeTool = ZTool(
    id = ToolRegistry.WEB_CODE,
    title = "网页源码获取",
    description = "输入网址，拉取网页 HTML 源码",
    icon = Icons.Filled.Public,
    content = { ctx -> WebCodeScreen(ctx) },
)
