package com.ztools.app.tools.morse.logic

/**
 * 摩斯电码：标准 ITU 摩斯码表（字母 A-Z、数字 0-9、常用标点），纯 Kotlin，可单元测试。
 *
 * 注意：原版（只音 MorseCodeActivity）的码表在混淆库 C8341 里，没挖出来；
 * 这里用的是公开标准表。分隔规则是本工具自己的约定：编码时字母间一个空格，
 * 单词间用 " / "；解码时按同样规则拆。原版是否用 "/" 还是空格分隔，报告里没写，
 * 所以界面上写明了分隔规则。
 */
object MorseCode {

    /** 字符 → 摩斯码。 */
    val CODE_MAP: Map<Char, String> = mapOf(
        'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".",
        'F' to "..-.", 'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---",
        'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.", 'O' to "---",
        'P' to ".--.", 'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-",
        'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-", 'Y' to "-.--",
        'Z' to "--..",
        '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--",
        '4' to "....-", '5' to ".....", '6' to "-....", '7' to "--...",
        '8' to "---..", '9' to "----.",
        '.' to ".-.-.-", ',' to "--..--", '?' to "..--..", '\'' to ".----.",
        '!' to "-.-.--", '/' to "-..-.", '(' to "-.--.", ')' to "-.--.-",
        '&' to ".-...", ':' to "---...", ';' to "-.-.-.", '=' to "-...-",
        '+' to ".-.-.", '-' to "-....-", '_' to "..--.-", '"' to ".-..-.",
        '$' to "...-..-", '@' to ".--.-.",
    )

    /** 摩斯码 → 字符（由 CODE_MAP 反向生成）。 */
    private val DECODE_MAP: Map<String, Char> = CODE_MAP.entries.associate { (c, code) -> code to c }

    sealed interface Result {
        data class Success(val text: String) : Result
        data object Empty : Result
    }

    /**
     * 文本 → 摩斯码。转大写；字母间一个空格，单词间 " / "。
     * 码表里没有的字符（如中文）直接跳过，不报错。
     */
    fun encode(input: String): Result {
        if (input.isBlank()) return Result.Empty
        val words = input.trim().uppercase().split(Regex("\\s+"))
        val encodedWords = words.map { word ->
            word.mapNotNull { CODE_MAP[it] }.joinToString(" ")
        }.filter { it.isNotEmpty() }
        if (encodedWords.isEmpty()) return Result.Empty
        return Result.Success(encodedWords.joinToString(" / "))
    }

    /**
     * 摩斯码 → 文本。单词间 " / "，字母间空格；多个空格当一个处理。
     * 查不到的码段用 '?' 占位，不丢整段。
     */
    fun decode(input: String): Result {
        if (input.isBlank()) return Result.Empty
        val words = input.trim().split(Regex("\\s*/\\s*"))
        val decodedWords = words.map { word ->
            word.trim().split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
                .map { DECODE_MAP[it] ?: '?' }
                .joinToString("")
        }.filter { it.isNotEmpty() }
        if (decodedWords.isEmpty()) return Result.Empty
        return Result.Success(decodedWords.joinToString(" "))
    }
}
