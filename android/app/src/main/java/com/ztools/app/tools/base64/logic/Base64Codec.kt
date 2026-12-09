package com.ztools.app.tools.base64.logic

import java.nio.charset.Charset
import java.util.Base64

/**
 * Base64 加解密，纯 Kotlin（JVM），不依赖 android.util.Base64，可单元测试。
 *
 * 编码行为对齐 android.util.Base64 的 DEFAULT（flag 0）：
 * 每 76 个字符插入一个换行，末尾不补换行。解码时忽略所有空白字符。
 */
object Base64Codec {

    sealed interface Result {
        data class Success(val text: String) : Result
        data object Empty : Result
        data class Failed(val message: String) : Result
    }

    private val strictDecoder: Base64.Decoder = Base64.getDecoder()
    private val encoder: Base64.Encoder = Base64.getEncoder()

    /** 文本 → Base64。默认 UTF-8；[charsetName] 不合法时返回 [Result.Failed]。 */
    fun encode(input: String, charsetName: String = "UTF-8"): Result {
        if (input.isBlank()) return Result.Empty
        val bytes = try {
            input.toByteArray(Charset.forName(charsetName))
        } catch (e: Exception) {
            return Result.Failed("不支持的字符集：$charsetName")
        }
        return Result.Success(wrap76(encoder.encodeToString(bytes)))
    }

    /** Base64 → 文本。输入里的换行/空格会被忽略；非法 Base64 返回 [Result.Failed]。 */
    fun decode(input: String, charsetName: String = "UTF-8"): Result {
        if (input.isBlank()) return Result.Empty
        val charset = try {
            Charset.forName(charsetName)
        } catch (e: Exception) {
            return Result.Failed("不支持的字符集：$charsetName")
        }
        return try {
            // 先去掉空白（编码时插入的换行），再用严格解码器：非法字符会抛错。
            Result.Success(String(strictDecoder.decode(input.replace("\\s".toRegex(), "")), charset))
        } catch (e: IllegalArgumentException) {
            Result.Failed("解密失败：不是有效的 Base64")
        }
    }

    /** 每 76 字符换一行（行之间用 \n），末尾不补换行。 */
    internal fun wrap76(encoded: String): String {
        if (encoded.length <= 76) return encoded
        val out = StringBuilder(encoded.length + encoded.length / 76)
        var i = 0
        while (i < encoded.length) {
            if (i > 0) out.append('\n')
            out.append(encoded, i, minOf(i + 76, encoded.length))
            i += 76
        }
        return out.toString()
    }
}
