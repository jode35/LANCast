package com.ztools.app.tools.argb.logic

/**
 * Argb 配色：A/R/G/B 四个通道 0-255，纯 Kotlin，可单元测试。
 * 色值格式和原版一致：#AARRGGBB（大写十六进制）。
 */
data class ArgbColor(val a: Int, val r: Int, val g: Int, val b: Int) {

    init {
        require(a in 0..255 && r in 0..255 && g in 0..255 && b in 0..255) {
            "ARGB 四个通道都必须在 0-255 之间"
        }
    }

    /** "#AARRGGBB"，大写。 */
    fun toHex(): String = "#%02X%02X%02X%02X".format(a, r, g, b)

    /** "rgba(r, g, b, alpha)"，alpha 是 0-1 的小数，保留两位。 */
    fun toCssRgba(): String = "rgba($r, $g, $b, %.2f)".format(a / 255f)

    /** 相对亮度 0-1：>0.6 算浅色，上面配深字；否则配白字。 */
    fun luminance(): Float = (0.299f * r + 0.587f * g + 0.114f * b) / 255f

    fun isLight(): Boolean = luminance() > 0.6f

    companion object {
        /** "#RRGGBB"（透明度补 FF）或 "#AARRGGBB"；格式不对返回 null。 */
        fun parseHex(hex: String): ArgbColor? {
            val clean = hex.trim().removePrefix("#")
            if (clean.length != 6 && clean.length != 8) return null
            if (!clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
            return try {
                if (clean.length == 6) {
                    ArgbColor(
                        255,
                        clean.substring(0, 2).toInt(16),
                        clean.substring(2, 4).toInt(16),
                        clean.substring(4, 6).toInt(16),
                    )
                } else {
                    ArgbColor(
                        clean.substring(0, 2).toInt(16),
                        clean.substring(2, 4).toInt(16),
                        clean.substring(4, 6).toInt(16),
                        clean.substring(6, 8).toInt(16),
                    )
                }
            } catch (e: NumberFormatException) {
                null
            }
        }
    }
}
