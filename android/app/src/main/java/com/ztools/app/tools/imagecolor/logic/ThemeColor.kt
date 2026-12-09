package com.ztools.app.tools.imagecolor.logic

/**
 * 图片主题色：从 Palette 色板里挑色、排色、格式化，纯 Kotlin，可单元测试。
 * Palette 本身是 Android 库，跑不了 JVM 测试；这里只放不依赖 Palette 的纯逻辑，
 * 取色在 ViewModel 里做（androidx.palette.Palette.from(bitmap).generate()）。
 */
object ThemeColor {

    /** 一个主题色：名字、色值、这个颜色在图里占了多少像素。 */
    data class ThemeSwatch(val name: String, val hex: String, val population: Int)

    /** ARGB Int → "#RRGGBB"（不要透明度，主题色只看颜色本身）。 */
    fun formatHex(argb: Int): String {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return "#%02X%02X%02X".format(r, g, b)
    }

    /** 浅色底配深字，深色底配白字（和 MD 配色同一条亮度算法）。 */
    fun isLight(hex: String): Boolean {
        val clean = hex.trim().removePrefix("#")
        if (clean.length != 6) return true
        val r = clean.substring(0, 2).toIntOrNull(16) ?: return true
        val g = clean.substring(2, 4).toIntOrNull(16) ?: return true
        val b = clean.substring(4, 6).toIntOrNull(16) ?: return true
        return (0.299f * r + 0.587f * g + 0.114f * b) / 255f > 0.6f
    }

    /** 按像素占比从多到少排；占比相同的按名字排，保证顺序稳定。 */
    fun rankSwatches(swatches: List<ThemeSwatch>): List<ThemeSwatch> =
        swatches.sortedWith(compareByDescending<ThemeSwatch> { it.population }.thenBy { it.name })
}
