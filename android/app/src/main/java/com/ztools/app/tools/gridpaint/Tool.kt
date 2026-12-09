package com.ztools.app.tools.gridpaint

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridOn
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「写字板」工具。宿主给工具页套统一顶栏。 */
val gridPaintTool = ZTool(
    id = ToolRegistry.GRID_PAINT,
    title = "写字板",
    description = "毛笔练字，一个字一个字写，攒成一句话保存",
    icon = Icons.Filled.GridOn,
    content = { ctx -> GridPaintScreen(ctx) },
)
