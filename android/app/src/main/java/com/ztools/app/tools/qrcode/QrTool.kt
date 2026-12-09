package com.ztools.app.tools.qrcode

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool
import com.ztools.app.tools.qrcode.ui.QrToolScreen

/**
 * 首页卡片用的二维码图标：和工具里占位图标 [com.ztools.app.tools.qrcode.ui.QrGlyph] 是同一个图案
 * （三个定位角 + 几个散点），这里用矢量路径画出来，因为 [ZTool.icon] 要的是 ImageVector。
 *
 * 注意：这个属性必须写在 [qrTool] 前面——同一个文件里的顶层属性按书写顺序初始化。
 */
private val QrIcon: ImageVector = ImageVector.Builder(
    name = "QrGlyph",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 8.5f,
    viewportHeight = 8.5f,
).apply {
    path(fill = SolidColor(Color.Black)) {
        moveTo(0.75f, 0.75f)
        horizontalLineToRelative(3f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-3f)
        close()
        moveTo(4.75f, 0.75f)
        horizontalLineToRelative(3f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-3f)
        close()
        moveTo(0.75f, 1.75f)
        horizontalLineToRelative(1f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-1f)
        close()
        moveTo(2.75f, 1.75f)
        horizontalLineToRelative(1f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-1f)
        close()
        moveTo(4.75f, 1.75f)
        horizontalLineToRelative(1f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-1f)
        close()
        moveTo(6.75f, 1.75f)
        horizontalLineToRelative(1f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-1f)
        close()
        moveTo(0.75f, 2.75f)
        horizontalLineToRelative(3f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-3f)
        close()
        moveTo(4.75f, 2.75f)
        horizontalLineToRelative(3f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-3f)
        close()
        moveTo(0.75f, 4.75f)
        horizontalLineToRelative(3f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-3f)
        close()
        moveTo(4.75f, 4.75f)
        horizontalLineToRelative(1f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-1f)
        close()
        moveTo(6.75f, 4.75f)
        horizontalLineToRelative(1f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-1f)
        close()
        moveTo(0.75f, 5.75f)
        horizontalLineToRelative(1f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-1f)
        close()
        moveTo(2.75f, 5.75f)
        horizontalLineToRelative(1f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-1f)
        close()
        moveTo(5.75f, 5.75f)
        horizontalLineToRelative(1f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-1f)
        close()
        moveTo(0.75f, 6.75f)
        horizontalLineToRelative(3f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-3f)
        close()
        moveTo(4.75f, 6.75f)
        horizontalLineToRelative(1f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-1f)
        close()
        moveTo(6.75f, 6.75f)
        horizontalLineToRelative(1f)
        verticalLineToRelative(1f)
        horizontalLineToRelative(-1f)
        close()
    }
}.build()

/**
 * 注册到首页的「链接二维码互转」工具：网址/文字 ⇄ 二维码。
 * 页面自带顶栏和提示条（含生成 / 扫描两个标签），所以 fullScreen = true，返回键接 ctx.onBack。
 */
val qrTool = ZTool(
    id = ToolRegistry.QR_CODE,
    title = "链接二维码互转",
    description = "网址/文字生成二维码 · 扫码或选图识别",
    icon = QrIcon,
    fullScreen = true,
    content = { ctx -> QrToolScreen(onBack = ctx.onBack) },
)
