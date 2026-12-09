package com.ztools.app.tools.solidcolor.logic

/**
 * 纯色图制作：生成一张纯色的图。纯 Kotlin，可单元测试。
 *
 * - 颜色用 ARGB Int（0xAARRGGBB）
 * - parseHex 接受 #RRGGBB、RRGGBB、#AARRGGBB、AARRGGBB、#RGB、RGB；不合法返回 null
 * - makePixels 生成全是同一个颜色的像素数组
 * - 宽高限制 1..2048，超了按边界钳住
 */
object SolidColor {

    const val MAX_SIDE = 2048

    /** "#RRGGBB" / "RRGGBB" / "#RGB" 等 → ARGB Int；不合法返回 null。 */
    fun parseHex(input: String): Int? {
        val hex = input.trim().removePrefix("#")
        return try {
            when (hex.length) {
                3 -> {
                    val r = hex[0].toString().repeat(2).toInt(16)
                    val g = hex[1].toString().repeat(2).toInt(16)
                    val b = hex[2].toString().repeat(2).toInt(16)
                    0xFF000000.toInt() or (r shl 16) or (g shl 8) or b
                }
                6 -> 0xFF000000.toInt() or hex.toInt(16)
                8 -> hex.toLong(16).toInt()
                else -> null
            }
        } catch (e: NumberFormatException) {
            null
        }
    }

    /** ARGB Int → "#RRGGBB"（不透明时）或 "#AARRGGBB"（带透明时）。 */
    fun toHex(color: Int): String {
        val alpha = color ushr 24
        return if (alpha == 0xFF) {
            "#%06X".format(color and 0xFFFFFF)
        } else {
            "#%08X".format(color)
        }
    }

    fun clampSide(value: Int): Int = value.coerceIn(1, MAX_SIDE)

    fun makePixels(width: Int, height: Int, color: Int): IntArray {
        val w = clampSide(width)
        val h = clampSide(height)
        return IntArray(w * h) { color }
    }
}
