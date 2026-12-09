package com.ztools.app.tools.webcode.logic

/**
 * 网页源码获取：网址规整 + 标题提取，纯 Kotlin，可单元测试。
 * 拉取本身在 ViewModel 里用项目已有的 Http.get（OkHttp）做，这里不碰网络。
 */
object WebCode {

    sealed interface UrlResult {
        data class Ok(val url: String) : UrlResult
        data class Failed(val message: String) : UrlResult
    }

    /**
     * 规整用户输入的网址：去空白；没写协议就补 https://；只接受 http/https，
     * 其他协议（如 javascript:、ftp:）一律拒绝。
     */
    fun normalizeUrl(input: String): UrlResult {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return UrlResult.Failed("请先输入网址")
        val withScheme = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        val lower = withScheme.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return UrlResult.Failed("只支持 http:// 或 https:// 开头的网址")
        }
        val host = withScheme.substringAfter("://").substringBefore("/").substringBefore("?").substringBefore("#")
        if (host.isBlank() || !host.contains(".")) {
            return UrlResult.Failed("网址不对：缺域名，如 example.com")
        }
        return UrlResult.Ok(withScheme)
    }

    /** 从 HTML 里提一句 <title>，没有就返回 null（源码展示不受影响）。 */
    fun extractTitle(html: String): String? {
        val match = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html) ?: return null
        val title = match.groupValues[1]
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ")
            .trim()
        return title.ifEmpty { null }
    }
}
