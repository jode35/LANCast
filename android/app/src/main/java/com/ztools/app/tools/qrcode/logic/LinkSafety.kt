package com.ztools.app.tools.qrcode.logic

import java.util.Locale

/** 二维码里读出的内容属于哪一类。界面据此决定显示什么提示、有没有"打开链接"按钮。 */
sealed interface ContentKind {
    /**
     * 合法的 http / https 网页链接。
     * [url] 是可以交给浏览器的地址(协议名已转成小写),[host] 是真正会被访问的域名,
     * [hasUserInfo] 表示链接里有 `账号@` 这一段(常被用来把域名伪装成别的网站)。
     */
    data class WebLink(val url: String, val host: String, val hasUserInfo: Boolean) : ContentKind

    /** 其他协议开头的内容(tel:、mailto:、javascript:、WIFI: ……)。只展示,绝不打开。 */
    data class OtherScheme(val scheme: String) : ContentKind

    /** 普通文字,或者格式不合法的"链接"。 */
    data object PlainText : ContentKind
}

/**
 * 扫码结果的安全判定。
 *
 * 规则非常保守:只有格式完整的 http / https 链接才算 [ContentKind.WebLink],
 * 其余一律不提供"打开"入口。判定不依赖 Android API,可以直接在 JVM 上单测。
 */
object LinkSafety {
    private const val MAX_SCHEME_LENGTH = 32
    private const val MAX_HOST_LENGTH = 253
    private const val MAX_PORT = 65535

    fun classify(raw: String): ContentKind {
        val text = raw.trim()
        if (text.isEmpty()) return ContentKind.PlainText

        val scheme = schemeOf(text) ?: return ContentKind.PlainText
        val lowerScheme = scheme.lowercase(Locale.ROOT)
        if (lowerScheme != "http" && lowerScheme != "https") {
            return ContentKind.OtherScheme(lowerScheme)
        }
        return parseWebLink(text, scheme.length, lowerScheme) ?: ContentKind.PlainText
    }

    fun isOpenableWebLink(raw: String): Boolean = classify(raw) is ContentKind.WebLink

    /**
     * 取出 `scheme:` 前缀。要求:2~32 个字符,字母开头,只含字母/数字/+/./-,
     * 冒号后面紧跟非空白字符。这样 "Note: xxx"、"12:30"、"C:\x" 都不会被误当成协议。
     */
    private fun schemeOf(text: String): String? {
        val colon = text.indexOf(':')
        if (colon < 2 || colon > MAX_SCHEME_LENGTH) return null
        if (colon + 1 >= text.length) return null
        if (text[colon + 1].isWhitespace()) return null
        if (!isAsciiLetter(text[0])) return null
        for (i in 1 until colon) {
            val c = text[i]
            if (!(isAsciiLetter(c) || c in '0'..'9' || c == '+' || c == '.' || c == '-')) return null
        }
        return text.substring(0, colon)
    }

    private fun parseWebLink(text: String, schemeLength: Int, lowerScheme: String): ContentKind.WebLink? {
        // 不允许空白、控制字符,以及不可见的格式字符(例如用来颠倒显示顺序、伪装域名的 RLO 标记)
        for (ch in text) {
            if (ch.isWhitespace() || ch.isISOControl() || ch.category == CharCategory.FORMAT) return null
        }

        val afterScheme = text.substring(schemeLength + 1)
        if (!afterScheme.startsWith("//")) return null
        val rest = afterScheme.substring(2)

        var authorityEnd = rest.length
        for (i in rest.indices) {
            val c = rest[i]
            if (c == '/' || c == '?' || c == '#') {
                authorityEnd = i
                break
            }
        }
        val authority = rest.substring(0, authorityEnd)
        if (authority.isEmpty()) return null

        val atIndex = authority.lastIndexOf('@')
        val hasUserInfo = atIndex >= 0
        val hostAndPort = if (hasUserInfo) authority.substring(atIndex + 1) else authority

        val host: String
        val portPart: String
        if (hostAndPort.startsWith("[")) {
            val close = hostAndPort.indexOf(']')
            if (close < 0) return null
            host = hostAndPort.substring(0, close + 1)
            portPart = hostAndPort.substring(close + 1)
            if (!isValidIpv6Literal(host)) return null
        } else {
            val colon = hostAndPort.indexOf(':')
            host = if (colon >= 0) hostAndPort.substring(0, colon) else hostAndPort
            portPart = if (colon >= 0) hostAndPort.substring(colon) else ""
            if (!isValidHostName(host)) return null
        }
        if (!isValidPortPart(portPart)) return null

        val url = lowerScheme + text.substring(schemeLength)
        return ContentKind.WebLink(url = url, host = host.lowercase(Locale.ROOT), hasUserInfo = hasUserInfo)
    }

    private fun isAsciiLetter(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'

    /** 允许字母、数字(含中文等国际化域名)、-、_、.;不允许开头是点或出现连续的点。 */
    private fun isValidHostName(host: String): Boolean {
        if (host.isEmpty() || host.length > MAX_HOST_LENGTH) return false
        if (host.startsWith(".") || host.contains("..")) return false
        for (c in host) {
            if (!(c.isLetterOrDigit() || c == '-' || c == '.' || c == '_')) return false
        }
        return true
    }

    private fun isValidIpv6Literal(host: String): Boolean {
        if (host.length < 4 || !host.startsWith("[") || !host.endsWith("]")) return false
        val inner = host.substring(1, host.length - 1)
        if (!inner.contains(':')) return false
        for (c in inner) {
            val ok = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' || c == ':' || c == '.'
            if (!ok) return false
        }
        return true
    }

    /** 端口部分要么为空,要么是 ":" 加上 0~65535 的数字(允许 ":" 后面为空,浏览器同样接受)。 */
    private fun isValidPortPart(portPart: String): Boolean {
        if (portPart.isEmpty()) return true
        if (!portPart.startsWith(":")) return false
        val digits = portPart.substring(1)
        if (digits.isEmpty()) return true
        if (digits.length > 5) return false
        for (c in digits) {
            if (c !in '0'..'9') return false
        }
        return digits.toInt() <= MAX_PORT
    }
}
