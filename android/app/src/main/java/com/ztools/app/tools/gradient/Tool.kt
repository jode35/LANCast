package com.ztools.app.tools.gradient

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gradient
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「渐变色调色」工具。宿主给工具页套统一顶栏。 */
val gradientTool = ZTool(
    id = ToolRegistry.GRADIENT,
    title = "渐变色调色",
    description = "多色点线性渐变，调角度，复制 CSS",
    icon = Icons.Filled.Gradient,
    content = { ctx -> GradientScreen(ctx) },
)
