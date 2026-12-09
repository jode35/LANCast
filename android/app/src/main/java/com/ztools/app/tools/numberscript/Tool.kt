package com.ztools.app.tools.numberscript

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TextFields
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「数字上下标」工具：数字转上标/下标。宿主给工具页套统一顶栏。 */
val numberScriptTool = ZTool(
    id = ToolRegistry.NUMBER_SCRIPT,
    title = "数字上下标",
    description = "数字转上标或下标，如 10²、H₂O",
    icon = Icons.Filled.TextFields,
    content = { ctx -> NumberScriptScreen(ctx) },
)
