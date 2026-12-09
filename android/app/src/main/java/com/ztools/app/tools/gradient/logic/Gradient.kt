package com.ztools.app.tools.gradient.logic

/**
 * 渐变色调色：多色点线性渐变，纯 Kotlin，可单元测试。
 * 颜色只用自己的 RGB 解析，不依赖 android.graphics.Color，方便 JVM 测试。
 */
object Gradient {

    /** 一个色点：色值 "#RRGGBB"，位置 0-1。 */
    data class Stop(val hex: String, val position: Float) {
        init {
            require(position in 0f..1f) { "色点位置必须在 0-1 之间" }
        }
    }

    /** "#RRGGBB" → (r, g, b)，格式不对返回 null。 */
    fun parseRgb(hex: String): Triple<Int, Int, Int>? {
        val clean = hex.trim().removePrefix("#")
        if (clean.length != 6) return null
        if (!clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return try {
            Triple(
                clean.substring(0, 2).toInt(16),
                clean.substring(2, 4).toInt(16),
                clean.substring(4, 6).toInt(16),
            )
        } catch (e: NumberFormatException) {
            null
        }
    }

    fun toHex(r: Int, g: Int, b: Int): String = "#%02X%02X%02X".format(r, g, b)

    /**
     * 在 [stops]（按位置排好序，至少 2 个）里取 t 位置的颜色，RGB 线性插值。
     * t 小于首个位置时取首色，大于末个位置时取末色。
     */
    fun interpolate(stops: List<Stop>, t: Float): String {
        require(stops.size >= 2) { "渐变至少需要 2 个色点" }
        val sorted = stops.sortedBy { it.position }
        if (t <= sorted.first().position) return sorted.first().hex.uppercase()
        if (t >= sorted.last().position) return sorted.last().hex.uppercase()
        for (i in 0 until sorted.size - 1) {
            val from = sorted[i]
            val to = sorted[i + 1]
            if (t in from.position..to.position) {
                val span = to.position - from.position
                val f = if (span == 0f) 0f else (t - from.position) / span
                val (r1, g1, b1) = parseRgb(from.hex) ?: return from.hex.uppercase()
                val (r2, g2, b2) = parseRgb(to.hex) ?: return to.hex.uppercase()
                return toHex(
                    (r1 + (r2 - r1) * f).toInt(),
                    (g1 + (g2 - g1) * f).toInt(),
                    (b1 + (b2 - b1) * f).toInt(),
                )
            }
        }
        return sorted.last().hex.uppercase()
    }

    /** 生成 CSS：linear-gradient(90deg, #FF0000 0%, #0000FF 100%)。 */
    fun toCss(stops: List<Stop>, angleDeg: Int): String {
        val sorted = stops.sortedBy { it.position }
        val parts = sorted.joinToString(", ") { stop ->
            "${stop.hex.uppercase()} ${(stop.position * 100).toInt()}%"
        }
        return "linear-gradient(${angleDeg}deg, $parts)"
    }
}
