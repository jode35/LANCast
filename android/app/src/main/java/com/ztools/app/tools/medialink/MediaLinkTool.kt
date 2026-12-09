package com.ztools.app.tools.medialink

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool

/** 注册到首页的「图片转链接」工具，直接在应用内打开指定网站。 */
val mediaLinkTool = ZTool(
    id = ToolRegistry.MEDIA_LINK,
    title = "图片转链接",
    description = "打开图片上传网站，获取可分享链接",
    icon = Icons.Filled.CloudUpload,
    fullScreen = true,
    content = { ctx -> MediaLinkScreen(onBack = ctx.onBack) },
)
