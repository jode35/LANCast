package com.ztools.app.tools.rc4

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VpnKey
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「RC4加解密」工具。宿主给工具页套统一顶栏。 */
val rc4Tool = ZTool(
    id = ToolRegistry.RC4,
    title = "RC4加解密",
    description = "RC4 对称加解密，支持十六进制与 Base64 输出",
    icon = Icons.Filled.VpnKey,
    content = { ctx -> Rc4Screen(ctx) },
)
