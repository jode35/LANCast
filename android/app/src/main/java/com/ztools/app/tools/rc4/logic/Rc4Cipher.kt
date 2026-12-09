package com.ztools.app.tools.rc4.logic

import java.nio.charset.Charset
import java.util.Base64

/**
 * RC4 加解密，标准 KSA + PRGA（S 盒 256），纯 Kotlin（JVM），可单元测试。
 *
 * 输入/输出有三档格式：
 * - 原文：密文直接按字符集拼成字符串（可能含不可见字符，仅适合短文本演示）
 * - 十六进制：每字节两位小写十六进制，如 "6a2f"（格式串 "%02x"）
 * - Base64：标准 Base64，不换行
 *
 * 字符集七档：US-ASCII、UTF-8、UTF-16、UTF-32、GBK、GB2312、GB18030。
 * 注意 UTF-16 在 JVM 里编码自带 BOM，加密解密走同一条路时往返无损。
 */
object Rc4Cipher {

    enum class TextFormat(val label: String) {
        PLAIN("原文"),
        HEX("十六进制"),
        BASE64("Base64"),
    }

    enum class TextCharset(val label: String, val charsetName: String) {
        US_ASCII("US-ASCII", "US-ASCII"),
        UTF_8("UTF-8", "UTF-8"),
        UTF_16("UTF-16", "UTF-16"),
        UTF_32("UTF-32", "UTF-32"),
        GBK("GBK", "GBK"),
        GB2312("GB2312", "GB2312"),
        GB18030("GB18030", "GB18030"),
    }

    sealed interface Result {
        data class Success(val text: String) : Result
        data object Empty : Result
        data class Failed(val message: String) : Result
    }

    private val base64Encoder: Base64.Encoder = Base64.getEncoder()
    private val base64Decoder: Base64.Decoder = Base64.getDecoder()

    /** RC4 核心：密钥流与数据异或。加密解密是同一个运算。 */
    fun crypt(key: ByteArray, data: ByteArray): ByteArray {
        require(key.isNotEmpty()) { "密钥不能为空" }
        val s = IntArray(256) { it }
        var j = 0
        for (i in 0 until 256) {
            j = (j + s[i] + (key[i % key.size].toInt() and 0xFF)) and 0xFF
            val tmp = s[i]; s[i] = s[j]; s[j] = tmp
        }
        val out = ByteArray(data.size)
        var a = 0
        var b = 0
        for (n in data.indices) {
            a = (a + 1) and 0xFF
            b = (b + s[a]) and 0xFF
            val tmp = s[a]; s[a] = s[b]; s[b] = tmp
            out[n] = (data[n].toInt() xor s[(s[a] + s[b]) and 0xFF]).toByte()
        }
        return out
    }

    fun encrypt(
        plainText: String,
        keyText: String,
        charset: TextCharset = TextCharset.UTF_8,
        format: TextFormat = TextFormat.HEX,
    ): Result {
        if (plainText.isBlank() || keyText.isEmpty()) return Result.Empty
        val cs = charsetOrNull(charset) ?: return Result.Failed("不支持的字符集：${charset.label}")
        val cipherBytes = crypt(keyText.toByteArray(cs), plainText.toByteArray(cs))
        return Result.Success(formatBytes(cipherBytes, cs, format))
    }

    fun decrypt(
        cipherText: String,
        keyText: String,
        charset: TextCharset = TextCharset.UTF_8,
        format: TextFormat = TextFormat.HEX,
    ): Result {
        if (cipherText.isBlank() || keyText.isEmpty()) return Result.Empty
        val cs = charsetOrNull(charset) ?: return Result.Failed("不支持的字符集：${charset.label}")
        val cipherBytes = try {
            parseBytes(cipherText.trim(), cs, format)
        } catch (e: IllegalArgumentException) {
            return Result.Failed(e.message ?: "解密失败")
        }
        return Result.Success(String(crypt(keyText.toByteArray(cs), cipherBytes), cs))
    }

    private fun charsetOrNull(charset: TextCharset): Charset? = try {
        Charset.forName(charset.charsetName)
    } catch (e: Exception) {
        null
    }

    private fun formatBytes(bytes: ByteArray, charset: Charset, format: TextFormat): String =
        when (format) {
            TextFormat.PLAIN -> String(bytes, charset)
            TextFormat.HEX -> bytes.joinToString("") { "%02x".format(it) }
            TextFormat.BASE64 -> base64Encoder.encodeToString(bytes)
        }

    private fun parseBytes(text: String, charset: Charset, format: TextFormat): ByteArray =
        when (format) {
            TextFormat.PLAIN -> text.toByteArray(charset)
            TextFormat.HEX -> parseHex(text)
            TextFormat.BASE64 -> try {
                base64Decoder.decode(text)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("解密失败：不是有效的 Base64")
            }
        }

    /** 每两位十六进制解析成一字节；长度为奇数或含非法字符时抛错。 */
    internal fun parseHex(text: String): ByteArray {
        val clean = text.replace("\\s".toRegex(), "")
        require(clean.length % 2 == 0) { "解密失败：十六进制长度应为偶数" }
        require(clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            "解密失败：十六进制里有非法字符"
        }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
