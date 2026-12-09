package com.ztools.app.tools.specialtext.logic

/**
 * 普通文本：把普通字母换成 Unicode 数学花体字符，纯 Kotlin，可单元测试。
 *
 * 用的是公开的 Unicode 数学字母数字区（Mathematical Alphanumeric Symbols）。
 * 5 种风格，字母 A-Z/a-z 全覆盖；数字只在粗体和双线体里有对应字符，
 * 其他风格里数字保持原样；字母以外的字符一律原样保留。
 */
object SpecialText {

    enum class Style(val label: String) {
        BOLD("粗体"),
        ITALIC("斜体"),
        BOLD_ITALIC("粗斜体"),
        DOUBLE_STRUCK("双线体"),
        SCRIPT("花体"),
    }

    /** 花体大写里 Unicode 没有按顺序排的例外（这些码位本来就是那个字母）。 */
    private val scriptCapExceptions = mapOf(
        'B' to 0x212C, 'E' to 0x2130, 'F' to 0x2131, 'H' to 0x210B,
        'I' to 0x2110, 'L' to 0x2112, 'M' to 0x2133, 'R' to 0x211B,
    )

    /** 花体小写的例外。 */
    private val scriptSmallExceptions = mapOf(
        'e' to 0x212F, 'g' to 0x210A, 'o' to 0x2134,
    )

    /** 每种风格里 A、a、0 的起始码位（没有对应字符时为 null）。 */
    private data class Bases(val cap: Int?, val small: Int?, val digit: Int?)

    private val bases = mapOf(
        Style.BOLD to Bases(0x1D400, 0x1D41A, 0x1D7CE),
        Style.ITALIC to Bases(0x1D434, 0x1D44E, null),
        Style.BOLD_ITALIC to Bases(0x1D468, 0x1D482, null),
        Style.DOUBLE_STRUCK to Bases(0x1D538, 0x1D552, 0x1D7D8),
        Style.SCRIPT to Bases(0x1D49C, 0x1D4B6, null),
    )

    /** 把 [input] 按 [style] 转换，返回每种风格各一行的全部结果由界面组装。 */
    fun convert(input: String, style: Style): String {
        if (input.isEmpty()) return ""
        val b = bases.getValue(style)
        val out = StringBuilder()
        for (ch in input) {
            val cp = when {
                ch in 'A'..'Z' -> when (style) {
                    Style.SCRIPT -> scriptCapExceptions[ch] ?: (b.cap!! + (ch - 'A'))
                    else -> b.cap?.plus(ch - 'A')
                }
                ch in 'a'..'z' -> when (style) {
                    Style.SCRIPT -> scriptSmallExceptions[ch] ?: (b.small!! + (ch - 'a'))
                    else -> b.small?.plus(ch - 'a')
                }
                ch in '0'..'9' -> b.digit?.plus(ch - '0')
                else -> null
            }
            if (cp == null) out.append(ch) else out.appendCodePoint(cp)
        }
        return out.toString()
    }

    /** 一次算出全部 5 种风格的结果，顺序和 [Style.entries] 一致。 */
    fun convertAll(input: String): List<Pair<Style, String>> =
        Style.entries.map { it to convert(input, it) }
}

/**
 * 特殊文本：只音原版 SpecialTextActivity 的 11 种样式（字符串已解密）。
 *
 * 做法不是换字体，而是在每个字符之间插入组合符号（禁止符/方框符/圆圈符/
 * 菱形符/下划线/删除线/草体花纹/菊花文/藤蔓云朵），或把整段文字包起来
 * （前缀花样/古风翅膀）。insertBetween 的做法和原版 str.replace("", X)
 * 完全一样：在每个字符前后都插一个。
 */
object FancyText {

    enum class Style(val label: String) {
        FORBIDDEN("禁止符：测⃠试"),
        BOXED("方框符：⃢测⃢试"),
        PREFIX("前缀花样：a'ゞ测试"),
        CIRCLED("圆圈符：⃘⃘测⃘⃘试⃘⃘"),
        DIAMOND("菱形符：⃟测⃟试⃟"),
        UNDERLINE("下划线：꯭测꯭试꯭"),
        STRIKETHROUGH("删除线：̶̶̶̶测̶̶̶̶试̶̶̶̶"),
        GRASS("草体花纹：ۣۖิ测ۣۖิ试ۣۖิ"),
        CHRYSANTHEMUM("菊花文：҉҉҉҉测҉҉҉҉试҉҉҉҉"),
        VINE("藤蔓云朵：ζั͡ ั͡测 ั͡试 ั͡✾"),
        ANCIENT("古风翅膀：꧁༺测试༻꧂"),
    }

    /** 在每个字符前后都插一个 insert（和 Java str.replace("", insert) 完全一样）。 */
    fun insertBetween(input: String, insert: String): String {
        if (input.isEmpty()) return input
        val sb = StringBuilder()
        sb.append(insert)
        for (ch in input) {
            sb.append(ch)
            sb.append(insert)
        }
        return sb.toString()
    }

    fun format(input: String, style: Style): String {
        if (input.isEmpty()) return ""
        return when (style) {
            Style.FORBIDDEN -> insertBetween(input, "\u20E0")
            Style.BOXED -> insertBetween(input, "\u20E2")
            Style.PREFIX -> "a'ゞ" + input
            Style.CIRCLED -> insertBetween(input, "\u20D8\u20D8")
            Style.DIAMOND -> insertBetween(input, "\u20DF")
            Style.UNDERLINE -> insertBetween(input, "\uABED")
            Style.STRIKETHROUGH -> insertBetween(input, "\u0336\u0336\u0336\u0336\u0336\u0336\u0336\u0336")
            Style.GRASS -> insertBetween(input, "\u06E3\u06D6\u0E34").replace(" ", "")
            Style.CHRYSANTHEMUM -> insertBetween(input, "\u0489\u0489\u0489\u0489")
            Style.VINE -> insertBetween(input, " \u0E31\u0361\u03B6\u0E31\u0361").replace(" ", "") + "\u277E"
            Style.ANCIENT -> "\uA9C1\u0F3A" + input + "\u0F3B\uA9C2"
        }
    }
}
