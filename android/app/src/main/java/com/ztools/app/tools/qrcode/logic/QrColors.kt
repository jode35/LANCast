package com.ztools.app.tools.qrcode.logic

/** 参考色板：20 个高饱和深色预设，背景始终保持纯白。 */
object QrColors {
    val RED = 0xFFF44336.toInt()
    val PINK = 0xFFE91E63.toInt()
    val ROSE = 0xFFFF238E.toInt()
    val MAGENTA = 0xFF9C27B0.toInt()
    val PURPLE = 0xFF673AB7.toInt()
    val INDIGO = 0xFF3F51B5.toInt()
    val BLUE = 0xFF2196F3.toInt()
    val LIGHT_BLUE = 0xFF03A9F4.toInt()
    val CYAN = 0xFF00BCD4.toInt()
    val TEAL = 0xFF009688.toInt()
    val GREEN = 0xFF4CAF50.toInt()
    val LIGHT_GREEN = 0xFF8BC34A.toInt()
    val LIME = 0xFFCDDC39.toInt()
    val YELLOW = 0xFFFFEB3B.toInt()
    val AMBER = 0xFFFFC107.toInt()
    val ORANGE = 0xFFFF9800.toInt()
    val BROWN = 0xFF795548.toInt()
    val BLUE_GREY = 0xFF607D8B.toInt()
    val GREY = 0xFF9E9E9E.toInt()
    val BLACK = 0xFF000000.toInt()

    val VIVID = listOf(
        RED, PINK, ROSE, MAGENTA,
        PURPLE, INDIGO, BLUE, LIGHT_BLUE,
        CYAN, TEAL, GREEN, LIGHT_GREEN,
        LIME, YELLOW, AMBER, ORANGE,
        BROWN, BLUE_GREY, GREY, BLACK,
    )

    /** 参考图中分隔线下方的4个浅蓝色预设。 */
    val LIGHT = listOf(
        0xFFE8F5FE.toInt(),
        0xFFBBDEFB.toInt(),
        0xFF90CAF9.toInt(),
        0xFF64B5F6.toInt(),
    )

    /** 所有预设颜色均不透明；自定义色由界面直接传给二维码生成器。 */
    val ALL = VIVID + LIGHT
}
