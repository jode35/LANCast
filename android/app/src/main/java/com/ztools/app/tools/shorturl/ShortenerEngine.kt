package com.ztools.app.tools.shorturl

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.Reader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 内置的短网址服务。Custom = 用户自己填的接口地址。 */
enum class ServiceId(val label: String, val supportsAlias: Boolean) {
    VGd("v.gd", true),
    /** 是否支持自定义后缀，取决于接口地址里有没有 {alias}。 */
    Custom("自定义", false),
}

class ShortenException(message: String, val kind: Kind) : Exception(message) {
    enum class Kind { InvalidInput, Alias, RateLimit, Network, Server }
}

data class ShortenResult(val shortUrl: String, val service: ServiceId)

object ShortenerEngine {

    private const val UA = "LANCast/1.0 (Android; URL shortener)"

    /** 自定义接口返回 JSON 时，按这些字段名找短链接。 */
    private val SHORT_KEYS = listOf(
        "shorturl", "short_url", "shortUrl", "short", "tiny_url", "tinyurl", "link", "result", "url",
    )

    fun supportsAlias(service: ServiceId, customTemplate: String): Boolean {
        return if (service == ServiceId.Custom) customTemplate.contains("{alias}") else service.supportsAlias
    }

    /**
     * 生成短链接。
     * @param service 用户选定的服务（v.gd 或自定义接口）。
     * @param onTrying 每开始尝试一个服务时回调（在调用者线程），用来显示进度。
     */
    suspend fun shorten(
        longUrl: String,
        alias: String,
        service: ServiceId,
        customTemplate: String,
        onTrying: (ServiceId) -> Unit,
    ): ShortenResult {
        val aliasTrim = alias.trim()

        if (aliasTrim.isNotEmpty() && !supportsAlias(service, customTemplate)) {
            throw ShortenException(
                "当前所选服务不支持自定义后缀，请换用 v.gd，或清空后缀",
                ShortenException.Kind.InvalidInput,
            )
        }

        currentCoroutineContext().ensureActive()
        onTrying(service)
        val shortUrl = withContext(Dispatchers.IO) { call(service, longUrl, aliasTrim, customTemplate) }
        return ShortenResult(shortUrl, service)
    }

    // ---------------------------------------------------------------- 各服务的调用

    private fun call(svc: ServiceId, longUrl: String, alias: String, template: String): String = when (svc) {
        ServiceId.VGd -> callIsGdFamily("https://v.gd/create.php", longUrl, alias)
        ServiceId.Custom -> callCustom(template, longUrl, alias)
    }

    /** v.gd：官方 JSON 接口，出错时返回 errorcode + errormessage。 */
    private fun callIsGdFamily(endpoint: String, longUrl: String, alias: String): String {
        val sb = StringBuilder(endpoint).append("?format=json&url=").append(enc(longUrl))
        if (alias.isNotEmpty()) sb.append("&shorturl=").append(enc(alias))
        val (code, body) = httpGet(sb.toString())
        return parseIsGdResponse(code, body)
    }

    internal fun parseIsGdResponse(code: Int, body: String): String {
        val json = runCatching { JSONObject(body.trim()) }.getOrNull()
        if (json != null) {
            val shortUrl = json.optString("shorturl").trim()
            if (UrlUtils.isHttpUrl(shortUrl)) return shortUrl
            if (json.has("errorcode")) {
                val msg = json.optString("errormessage").ifBlank { "未知错误" }
                throw when (json.optInt("errorcode")) {
                    1 -> ShortenException("链接被服务拒绝：$msg", ShortenException.Kind.InvalidInput)
                    2 -> ShortenException("自定义后缀不可用（可能已被占用）：$msg", ShortenException.Kind.Alias)
                    3 -> ShortenException("请求过于频繁，请等约 1 分钟再试", ShortenException.Kind.RateLimit)
                    else -> ShortenException(msg, ShortenException.Kind.Server)
                }
            }
        }
        throw ShortenException("服务返回异常（HTTP $code）", ShortenException.Kind.Server)
    }

    /** 用户自定义的 GET 接口：地址里的 {url} / {alias} 会被替换；返回纯文本或 JSON 都能识别。 */
    private fun callCustom(template: String, longUrl: String, alias: String): String {
        val tpl = template.trim()
        if (!tpl.contains("{url}")) {
            throw ShortenException("自定义接口地址需要包含 {url} 占位符", ShortenException.Kind.InvalidInput)
        }
        if (!tpl.startsWith("https://", ignoreCase = true)) {
            throw ShortenException("自定义接口地址必须以 https:// 开头", ShortenException.Kind.InvalidInput)
        }
        val full = tpl.replace("{url}", enc(longUrl)).replace("{alias}", enc(alias))
        val (code, body) = httpGet(full)
        extractShort(body.trim(), longUrl)?.let { return it }
        if (code == 429) throw ShortenException("请求过于频繁，请稍后再试", ShortenException.Kind.RateLimit)
        throw ShortenException("无法从返回内容中识别出短链接（HTTP $code）", ShortenException.Kind.Server)
    }

    // ---------------------------------------------------------------- 解析与网络

    /** 先当纯文本短链接，再当 JSON 去找。找到的必须是 http(s) 链接且不等于原链接。 */
    internal fun extractShort(text: String, longUrl: String): String? {
        if (text.isEmpty()) return null
        if (UrlUtils.isHttpUrl(text) && text != longUrl) return text
        val root: Any? = runCatching { JSONObject(text) }.getOrNull()
            ?: runCatching { JSONArray(text) }.getOrNull()
        return findShort(root, longUrl, 0)
    }

    private fun findShort(node: Any?, longUrl: String, depth: Int): String? {
        if (depth > 3) return null
        when (node) {
            is JSONObject -> {
                for (key in SHORT_KEYS) {
                    val v = node.opt(key)
                    if (v is String) {
                        val s = v.trim()
                        if (UrlUtils.isHttpUrl(s) && s != longUrl) return s
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val child = node.opt(keys.next())
                    if (child is JSONObject || child is JSONArray) {
                        findShort(child, longUrl, depth + 1)?.let { return it }
                    }
                }
            }

            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val child = node.opt(i)
                    if (child is JSONObject || child is JSONArray) {
                        findShort(child, longUrl, depth + 1)?.let { return it }
                    }
                }
            }
        }
        return null
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun httpGet(url: String): Pair<Int, String> {
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw ShortenException("接口地址格式有误", ShortenException.Kind.InvalidInput)
        }
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 7000
            conn.readTimeout = 9000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", UA)
            conn.setRequestProperty("Accept", "application/json, text/plain, */*")
            val code = conn.responseCode
            val stream = if (code < 400) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { readLimited(it) }.orEmpty()
            return code to body
        } catch (e: IOException) {
            val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            throw ShortenException("网络连接失败：$reason", ShortenException.Kind.Network)
        } finally {
            conn.disconnect()
        }
    }

    private fun readLimited(reader: Reader, max: Int = 64 * 1024): String {
        val sb = StringBuilder()
        val buf = CharArray(4096)
        while (sb.length < max) {
            val n = reader.read(buf)
            if (n < 0) break
            sb.append(buf, 0, n)
        }
        return sb.toString()
    }
}
