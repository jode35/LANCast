package com.ztools.app.tools.imagestitch

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「图片拼接」工具。宿主给工具页套统一顶栏。 */
val imageStitchTool = ZTool(
    id = ToolRegistry.IMAGE_STITCH,
    title = "图片拼接",
    description = "多张图横向或竖向拼成一张",
    icon = Icons.Filled.Image,
    content = { StitchScreen() },
)
