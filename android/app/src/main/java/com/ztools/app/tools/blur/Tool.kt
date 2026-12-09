package com.ztools.app.tools.blur

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BlurOn
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「高斯模糊」工具。宿主给工具页套统一顶栏。 */
val blurTool = ZTool(
    id = ToolRegistry.BLUR,
    title = "高斯模糊",
    description = "整张图片变模糊，半径可调",
    icon = Icons.Filled.BlurOn,
    content = { BlurScreen() },
)
