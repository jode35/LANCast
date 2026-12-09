package com.ztools.app.core

import org.json.JSONObject
import java.util.Locale
import java.util.Random

object Txt {
    private val URL_RE = Regex("""https?://[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+""")
    private val UNDEF_RE = Regex("""\bundefined\b""")
    private val rnd = Random()

    /** 从整段分享文案里抽出第一个链接 */
    fun extractUrl(text: String): String? {
        val m = URL_RE.find(text) ?: return null
        var u = m.value
        while (u.isNotEmpty() && ".,;:!?)]}'\"".indexOf(u.last()) >= 0) u = u.dropLast(1)
        return if (u.length > 8) u else null
    }

    /** 把 JS 对象里的 undefined 换成 null，使其成为合法 JSON */
    fun jsonLoose(s: String): String = UNDEF_RE.replace(s, "null")

    /** 解码正则从 JSON 文本里抠出来的字符串（处理 \uXXXX、\/ 等转义） */
    fun jsonUnescape(s: String): String = try {
        JSONObject("{\"v\":\"" + s + "\"}").getString("v")
    } catch (e: Exception) {
        unescapeUrl(s)
    }

    fun unescapeUrl(s: String): String =
        s.replace("\\u002F", "/").replace("\\u0026", "&").replace("\\/", "/")

    fun fileSafe(name: String, max: Int = 50): String {
        var cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t#]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (cleaned.length > max) cleaned = cleaned.substring(0, max).trim()
        if (cleaned.isNotEmpty() && Character.isHighSurrogate(cleaned.last())) cleaned = cleaned.dropLast(1)
        return cleaned.ifEmpty { "video" }
    }

    fun fmtSize(b: Long): String {
        if (b <= 0) return ""
        val kb = b / 1024.0
        val mb = kb / 1024.0
        val gb = mb / 1024.0
        return when {
            gb >= 1 -> String.format(Locale.US, "%.2fGB", gb)
            mb >= 1 -> String.format(Locale.US, "%.1fMB", mb)
            else -> String.format(Locale.US, "%.0fKB", kb)
        }
    }

    fun fmtDuration(sec: Long): String {
        if (sec <= 0) return ""
        val h = sec / 3600
        val m = sec % 3600 / 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    fun randHex(n: Int): String {
        val chars = "0123456789abcdef"
        val sb = StringBuilder()
        repeat(n) { sb.append(chars[rnd.nextInt(16)]) }
        return sb.toString()
    }
}
