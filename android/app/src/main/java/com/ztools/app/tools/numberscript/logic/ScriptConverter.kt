package com.ztools.app.tools.numberscript.logic

/**
 * 数字上下标转换：把输入里的数字和 + - ( ) 换成对应的上标或下标 Unicode 字符，
 * 其他字符原样保留。纯 Kotlin，不依赖 Android，可单元测试。
 *
 * 上标：0→⁰(U+2070) 1→¹(U+00B9) 2→²(U+00B2) 3→³(U+00B3) 4-9→⁴-⁹(U+2074-U+2079)
 *       +→⁺(U+207A) -→⁻(U+207B) (→⁽(U+207D) )→⁾(U+207E)
 * 下标：0-9→₀-₉(U+2080-U+2089) +→₊(U+208A) -→₋(U+208B) (→₍(U+208D) )→₎(U+208E)
 */
object ScriptConverter {

    enum class ScriptType { SUPER, SUB }

    private val superMap: Map<Char, Char> = mapOf(
        '0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴',
        '5' to '⁵', '6' to '⁶', '7' to '⁷', '8' to '⁸', '9' to '⁹',
        '+' to '⁺', '-' to '⁻', '(' to '⁽', ')' to '⁾',
    )

    private val subMap: Map<Char, Char> = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉',
        '+' to '₊', '-' to '₋', '(' to '₍', ')' to '₎',
    )

    /** 逐字符映射；不在映射表里的字符（字母、汉字、标点等）原样保留。 */
    fun convert(input: CharSequence, type: ScriptType): String {
        val map = if (type == ScriptType.SUPER) superMap else subMap
        val out = StringBuilder(input.length)
        for (ch in input) out.append(map[ch] ?: ch)
        return out.toString()
    }
}
