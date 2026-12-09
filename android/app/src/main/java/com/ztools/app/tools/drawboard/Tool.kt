package com.ztools.app.tools.drawboard

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Brush
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「简易画板」工具。宿主给工具页套统一顶栏。 */
val drawBoardTool = ZTool(
    id = ToolRegistry.DRAW_BOARD,
    title = "简易画板",
    description = "画画：曲线、直线、图形、马赛克、橡皮，撤销重做",
    icon = Icons.Filled.Brush,
    content = { ctx -> DrawBoardScreen(ctx) },
)
