package com.ztools.app.tools.base64

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「Base64加解密」工具。宿主给工具页套统一顶栏。 */
val base64Tool = ZTool(
    id = ToolRegistry.BASE64,
    title = "Base64加解密",
    description = "文字与 Base64 互转，默认 UTF-8",
    icon = Icons.Filled.Lock,
    content = { ctx -> Base64Screen(ctx) },
)
