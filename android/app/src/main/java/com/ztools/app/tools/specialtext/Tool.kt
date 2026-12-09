package com.ztools.app.tools.specialtext

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.TextFields
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「特殊文本生成」工具。宿主给工具页套统一顶栏。 */
val specialTextTool = ZTool(
    id = ToolRegistry.SPECIAL_TEXT,
    title = "特殊文本生成",
    description = "11 种符号花样特殊文本 + 花体、粗体普通文本",
    icon = Icons.Filled.TextFields,
    content = { ctx -> SpecialTextScreen(ctx) },
)
