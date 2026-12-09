package com.ztools.app.tools

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import com.ztools.app.tools.argb.argbTool
import com.ztools.app.tools.base64.base64Tool
import com.ztools.app.tools.blur.blurTool
import com.ztools.app.tools.drawboard.drawBoardTool
import com.ztools.app.tools.gradient.gradientTool
import com.ztools.app.tools.gridpaint.gridPaintTool
import com.ztools.app.tools.imagecolor.imageColorTool
import com.ztools.app.tools.imagestitch.imageStitchTool
import com.ztools.app.tools.mdcolor.mdColorTool
import com.ztools.app.tools.medialink.mediaLinkTool
import com.ztools.app.tools.mirage.mirageTool
import com.ztools.app.tools.morse.morseTool
import com.ztools.app.tools.numberscript.numberScriptTool
import com.ztools.app.tools.qrcode.qrTool
import com.ztools.app.tools.rc4.rc4Tool
import com.ztools.app.tools.roundpic.roundPicTool
import com.ztools.app.tools.shorturl.shortUrlTool
import com.ztools.app.tools.sketch.sketchTool
import com.ztools.app.tools.solidcolor.solidColorTool
import com.ztools.app.tools.specialtext.specialTextTool
import com.ztools.app.tools.textimage.textImageTool
import com.ztools.app.tools.video.videoTool
import com.ztools.app.tools.video.lossless.videoLosslessTool
import com.ztools.app.tools.watermark.watermarkTool
import com.ztools.app.tools.webcode.webCodeTool

/** 宿主传给每个工具的上下文。 */
class ToolContext(
    /** 底部提示条，工具里想弹提示就用它（只对由宿主套顶栏的工具有效）。 */
    val snackbar: SnackbarHostState,
    /** 从系统「分享」菜单发来的文本（没有则为 null）；工具处理完调用 [consumeSharedText]。 */
    val sharedText: String?,
    val consumeSharedText: () -> Unit,
    /** 返回首页。自带顶栏的工具（[ZTool.fullScreen] = true）用它接自己的返回按钮。 */
    val onBack: () -> Unit,
)

/** 一个小工具 = 一张首页卡片 + 一个页面。 */
data class ZTool(
    val id: String,
    val title: String,
    val description: String,
    val icon: ImageVector,
    val content: @Composable (ToolContext) -> Unit,
    /**
     * true  = 工具页自己画顶栏和返回键，宿主不再多套一层顶栏（视图解析、图片/视频转链接、链接二维码互转是这种）。
     * false = 宿主给工具页套统一的顶栏 + 提示条（短网址是这种）。
     */
    val fullScreen: Boolean = false,
)

/**
 * 工具注册表。
 * 新增工具：写好一个 ZTool，然后把它加进下面的 tools 列表，首页会自动出现卡片。
 */
object ToolRegistry {
    // 工具 id（分享入口按这些 id 跳转到对应工具）
    const val VIDEO = "video"
    const val VIDEO_LOSSLESS = "video-lossless"
    const val MEDIA_LINK = "medialink"
    const val SHORT_URL = "shorturl"
    const val QR_CODE = "qrcode"
    // 第 1 批新工具（只音 23 个功能里证据最完整的 5 个，clean-room 重写）
    const val NUMBER_SCRIPT = "number-script"
    const val BASE64 = "base64"
    const val RC4 = "rc4"
    const val MIRAGE = "hidden-image"
    const val MD_COLOR = "md-color"
    // 第 2 批新工具（只音 23 个功能，clean-room 重写）
    const val MORSE = "morse"
    const val SPECIAL_TEXT = "special-text"
    const val ARGB = "argb"
    const val GRADIENT = "gradient"
    const val IMAGE_COLOR = "image-color"
    const val WEB_CODE = "web-code"
    // 第 4 批新工具（只音 23 个功能，clean-room 重写）
    const val GRID_PAINT = "grid-paint"
    const val DRAW_BOARD = "draw-board"
    // 第 3 批新工具（只音 23 个功能，拆小一个一个重写）
    const val IMAGE_STITCH = "image-stitch"
    const val WATERMARK = "watermark"
    const val BLUR = "blur"
    const val ROUND_PIC = "round-pic"
    const val SKETCH = "sketch"
    const val SOLID_COLOR = "solid-color"
    const val TEXT_IMAGE = "text-image"
    // 来电模拟、资源嗅探已于 2026-11-26 按用户要求彻底删除（代码、测试、注册全删）

    val tools: List<ZTool> = listOf(
        videoLosslessTool,
        videoTool,
        mediaLinkTool,
        shortUrlTool,
        qrTool,
        numberScriptTool,
        base64Tool,
        rc4Tool,
        mirageTool,
        mdColorTool,
        morseTool,
        specialTextTool,
        argbTool,
        gradientTool,
        imageColorTool,
        webCodeTool,
        gridPaintTool,
        drawBoardTool,
        imageStitchTool,
        watermarkTool,
        blurTool,
        roundPicTool,
        sketchTool,
        solidColorTool,
        textImageTool,
    )

    fun find(id: String): ZTool? = tools.firstOrNull { it.id == id }
}
