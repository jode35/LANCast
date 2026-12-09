package com.ztools.app.tools.shorturl

import java.net.URL

object UrlUtils {
    private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    private val URL_IN_TEXT = Regex("""https?://[^\s<>"'，。；：！？、）】》」』]+""", RegexOption.IGNORE_CASE)
    private val ALIAS = Regex("^[A-Za-z0-9_]{5,30}$")

    /** 从一段分享文本里取出第一个 http(s) 链接（淘宝/微信/微博等分享口令常带一堆文字）。 */
    fun extractUrl(text: String): String? =
        URL_IN_TEXT.find(text)?.value?.let { trimTrailing(it) }

    /** 去掉链接末尾的标点；括号只有在不成对时才去掉。 */
    private fun trimTrailing(url: String): String {
        var u = url
        while (u.isNotEmpty()) {
            val drop = when (u.last()) {
                '.', ',', ';', ':', '!', '?' -> true
                ')' -> u.count { it == '(' } < u.count { it == ')' }
                ']' -> u.count { it == '[' } < u.count { it == ']' }
                else -> false
            }
            if (drop) u = u.dropLast(1) else break
        }
        return u
    }

    /**
     * 整理用户输入：去空格、没写协议就补 https://。
     * 不是合法网页链接（没有域名、含空白、协议不是 http/https）返回 null。
     */
    fun normalize(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        if (!SCHEME.containsMatchIn(s)) s = "https://$s"
        val url = runCatching { URL(s) }.getOrNull() ?: return null
        if (url.protocol != "http" && url.protocol != "https") return null
        val host = url.host
        if (host.isNullOrEmpty()) return null
        val plausible = host.contains('.') || host.equals("localhost", ignoreCase = true) || host.startsWith("[")
        return if (plausible) s else null
    }

    fun isValidAlias(alias: String): Boolean = ALIAS.matches(alias)

    fun isHttpUrl(text: String): Boolean =
        (text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) &&
            text.none { it.isWhitespace() }
}
