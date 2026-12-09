package com.ztools.app.tools.sketch

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「图片转素描」工具。宿主给工具页套统一顶栏。 */
val sketchTool = ZTool(
    id = ToolRegistry.SKETCH,
    title = "图片转素描",
    description = "照片转成铅笔素描效果",
    icon = Icons.Filled.Brush,
    content = { SketchScreen() },
)
