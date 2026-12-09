package com.ztools.app.tools.video.parsers

import com.ztools.app.core.Http
import com.ztools.app.core.Kind
import com.ztools.app.core.Option
import com.ztools.app.core.ParseException
import com.ztools.app.core.ParseResult
import com.ztools.app.core.Txt
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.net.URLDecoder

/**
 * Mori 抖音解析逻辑的原生 Kotlin 移植，适配工具的 ParseResult/Option 和下载 UI。
 * 不包含 Mori 的多平台 scraper bundle、界面、广告或下载管理器。
 *
 * Based on Mori (https://github.com/coflyn/Mori), Copyright (C) 2026 coflyn.
 * This adapted file is distributed under GPL-3.0-or-later. Modified 2026-11-10.
 */
object MoriDouyinParser : SiteParser {
    override val name = "抖音"

    private const val MOBILE_UA =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 16_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.5 Mobile/15E148 Safari/604.1"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    private val mobileHeaders = mapOf(
        "User-Agent" to MOBILE_UA,
        "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8",
        "Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8",
    )
    private val apiHeaders = mapOf(
        "User-Agent" to MOBILE_UA,
        "Accept" to "application/json",
    )
    private val desktopHeaders = mapOf(
        "User-Agent" to DESKTOP_UA,
        "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8",
    )
    private val downloadHeaders = mapOf(
        "User-Agent" to MOBILE_UA,
        "Referer" to "https://www.douyin.com/",
    )

    private val idPatterns = listOf(
        Regex("""(?:video|note|share/(?:video|slides))\b[/?](\d{15,22})""", RegexOption.IGNORE_CASE),
        Regex("""(?:modal_id|group_id|aweme_id)=(\d{15,22})""", RegexOption.IGNORE_CASE),
        Regex("""/(\d{18,20})\b"""),
    )
    private val ssrMarkers = listOf(
        "window._ROUTER_DATA =",
        "window._SSR_DATA =",
        "window._RENDER_DATA =",
        "window.__INIT_PROPS__ =",
        "window.SSR_HYDRATED_DATA =",
    )
    private val imageExtPattern = Regex("\\.(jpg|jpeg|png|webp|gif)(?:$|\\?)", RegexOption.IGNORE_CASE)

    override fun matches(url: String): Boolean = hostIs(url, "douyin.com", "iesdouyin.com", "amemv.com")

    override suspend fun parse(url: String): ParseResult {
        val sourceUrl = Txt.extractUrl(url) ?: url.trim()
        var lastError: Exception? = null
        repeat(2) { attempt ->
            try {
                return parseOnce(sourceUrl)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (attempt == 0) delay(400)
            }
        }
        throw ParseException(lastError?.message ?: "Mori 抖音解析失败")
    }

    private suspend fun parseOnce(sourceUrl: String): ParseResult {
        var targetUrl = cleanUrl(sourceUrl)

        // Mori 的 public/js/scrapers/index.js 先独立解析 v.douyin.com 短链，再把最终 URL 交给核心解析器。
        // 不要把短链请求的响应正文当作作品页：最终目标须按 Mori 的 getCleanUrl 规则清理后重新请求。
        if (targetUrl.contains("v.douyin.com", ignoreCase = true)) {
            val redirectPage = requestPage(targetUrl, mobileHeaders)
            if (redirectPage != null) {
                targetUrl = cleanUrl(resolvedTargetUrl(targetUrl, redirectPage.url))
            }
        }

        var id = workId(targetUrl) ?: workId(sourceUrl)
        if (id != null && isSlides(targetUrl)) targetUrl = shareVideoUrl(id)
        var sawEmptyApi = false

        // Mori 核心解析器先查公开 iteminfo 接口；短链目标已在上一步解析并规范化。
        if (id != null) {
            val item = fetchItemInfo(id)
            if (item != null) return buildResult(item, id, sourceUrl)
            sawEmptyApi = true
        }

        // Mori 核心解析器会对规范化后的目标重新请求移动端页面，而不是复用短链跳转响应。
        val mobilePage = requestPage(targetUrl, mobileHeaders)
        if (mobilePage != null) {
            val finalUrl = cleanUrl(trustedFinalUrl(mobilePage.url) ?: targetUrl)
            if (id == null) id = workId(finalUrl)
            if (id != null) {
                if (isSlides(targetUrl) || isSlides(finalUrl)) {
                    targetUrl = shareVideoUrl(id)
                    val slidesVideo = requestPage(targetUrl, mobileHeaders)
                    slidesVideo?.body?.let(::extractItem)?.let { return buildResult(it, id, sourceUrl) }
                }
                val item = fetchItemInfo(id)
                if (item != null) return buildResult(item, id, sourceUrl)
                sawEmptyApi = true
            }
            extractItem(mobilePage.body)?.let { return buildResult(it, id ?: workId(finalUrl).orEmpty(), sourceUrl) }
        }

        // Mori 的桌面 Chrome 回退：从 SSR 路由数据取作品，或再次尝试 iteminfo。
        val fallbackPage = requestPage(targetUrl, desktopHeaders)
        if (fallbackPage != null) {
            val finalUrl = trustedFinalUrl(fallbackPage.url) ?: targetUrl
            if (id == null) id = workId(finalUrl)
            val fromPage = extractItem(fallbackPage.body)
            if (fromPage != null) return buildResult(fromPage, id ?: workId(finalUrl).orEmpty(), sourceUrl)
            if (id != null) {
                if (isSlides(targetUrl) || isSlides(finalUrl)) {
                    val slidesVideo = requestPage(shareVideoUrl(id), desktopHeaders)
                    slidesVideo?.body?.let(::extractItem)?.let { return buildResult(it, id, sourceUrl) }
                }
                val item = fetchItemInfo(id)
                if (item != null) return buildResult(item, id, sourceUrl)
                sawEmptyApi = true
            }
        }

        val detail = when {
            id == null -> "无法从抖音链接或页面识别作品 ID"
            sawEmptyApi -> "抖音 iteminfo 接口未返回作品数据，页面 SSR 中也没有可用作品"
            else -> "Mori 未能从抖音页面找到作品数据"
        }
        throw ParseException(detail + "。作品可能已删除/私密，或抖音风控/接口结构已变化。")
    }

    internal fun cleanUrl(input: String): String {
        val extracted = Txt.extractUrl(input) ?: input.trim()
        return try {
            val u = URL(extracted)
            val queryParts = u.query?.split('&').orEmpty()
            val trackerParams = setOf("igsh", "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "s", "t", "si", "feature")
            val hasMoriRetainedQuery = queryParts.any { part ->
                val key = part.substringBefore('=').lowercase()
                key == "id" || key == "story_fbid"
            }
            // Mori cleanUrl removes common trackers, then clears query parameters on ordinary sites
            // unless `id` or `story_fbid` is present. This also removes Douyin share-sign parameters.
            val retained = if (hasMoriRetainedQuery) queryParts.filterNot { part ->
                part.substringBefore('=').lowercase() in trackerParams
            } else emptyList()
            val query = if (retained.isNotEmpty()) "?${retained.joinToString("&")}" else ""
            val port = if (u.port > 0) ":${u.port}" else ""
            val path = u.path.orEmpty().let { if (query.isEmpty()) it.removeSuffix("/") else it }
            "${u.protocol.lowercase()}://${u.host.lowercase()}$port$path$query"
        } catch (_: Exception) {
            extracted.substringBefore('?').trimEnd('/')
        }
    }

    internal fun workId(value: String?): String? {
        if (value.isNullOrBlank()) return null
        for (pattern in idPatterns) {
            pattern.find(value)?.groupValues?.getOrNull(1)?.let { return it }
        }
        return null
    }

    private fun isSlides(url: String): Boolean = url.contains("/share/slides/", ignoreCase = true)

    private fun shareVideoUrl(id: String): String = "https://www.iesdouyin.com/share/video/$id/"

    private fun trustedFinalUrl(url: String): String? {
        val host = runCatching { URL(url).host.lowercase() }.getOrNull() ?: return null
        return if (host == "douyin.com" || host.endsWith(".douyin.com") ||
            host == "iesdouyin.com" || host.endsWith(".iesdouyin.com") || host.endsWith(".amemv.com")
        ) url else null
    }
    internal fun resolvedTargetUrl(currentUrl: String, responseUrl: String): String =
        trustedFinalUrl(responseUrl) ?: currentUrl
    private fun moriHeaders(url: String, headers: Map<String, String>): Map<String, String> {
        val defaults = LinkedHashMap<String, String>()
        runCatching { URL(url) }.getOrNull()?.let { defaults["Referer"] = "${it.protocol}://${it.host}/" }
        defaults["Accept-Language"] = "en-US,en;q=0.9,id;q=0.8"
        defaults["Sec-Fetch-Dest"] = "empty"
        defaults["Sec-Fetch-Mode"] = "cors"
        for (key in headers.keys) defaults.remove(key)
        return defaults + headers
    }

    private suspend fun requestPage(url: String, headers: Map<String, String>): Http.Resp? = try {
        val response = Http.get(url, moriHeaders(url, headers))
        if (trustedFinalUrl(response.url) == null) null else response
    } catch (_: Exception) {
        null
    }

    private suspend fun fetchItemInfo(id: String): JSONObject? = try {
        val response = Http.get(
            "https://www.iesdouyin.com/web/api/v2/aweme/iteminfo/?item_ids=$id",
            moriHeaders("https://www.iesdouyin.com/web/api/v2/aweme/iteminfo/", apiHeaders),
        )
        if (response.code !in 200..299 || response.body.isBlank()) null
        else findItem(JSONObject(response.body))
    } catch (_: Exception) {
        null
    }

    /** Mori SSR marker extractor; kept internal for offline fixture tests. */
    internal fun extractItem(html: String): JSONObject? {
        for (marker in ssrMarkers) {
            val at = html.indexOf(marker)
            if (at < 0) continue
            var raw = html.substring(at + marker.length).trimStart()
            if (raw.startsWith("\"")) {
                val end = quotedEnd(raw)
                if (end > 1) {
                    val quoted = raw.substring(0, end)
                    raw = runCatching { JSONObject("{\"v\":$quoted}").optString("v") }.getOrDefault(raw)
                }
            }
            if (raw.startsWith("%7B", ignoreCase = true)) {
                raw = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            }
            val json = balancedObject(raw) ?: continue
            val root = runCatching { JSONObject(Txt.jsonLoose(json)) }.getOrNull() ?: continue
            findItem(root)?.let { return it }
        }
        return null
    }

    private fun quotedEnd(text: String): Int {
        var escaped = false
        for (i in 1 until text.length) {
            val c = text[i]
            if (escaped) escaped = false
            else if (c == '\\') escaped = true
            else if (c == '"') return i + 1
        }
        return -1
    }

    private fun balancedObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var quote = '\u0000'
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == quote) inString = false
            } else when (c) {
                '"', '\'' -> { inString = true; quote = c }
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }

    /** Mori item selection: loaderData.videoInfoRes, aweme.detail, item_list, aweme_detail. */
    internal fun findItem(root: Any?): JSONObject? {
        if (root !is JSONObject) return null
        val loader = root.optJSONObject("loaderData")
        if (loader != null) {
            val keys = loader.keys()
            while (keys.hasNext()) {
                val page = loader.optJSONObject(keys.next()) ?: continue
                val info = page.optJSONObject("videoInfoRes") ?: continue
                firstItem(info.optJSONArray("item_list"))?.let { return it }
            }
        }
        root.optJSONObject("aweme")?.optJSONObject("detail")?.let { if (it.length() > 0) return it }
        firstItem(root.optJSONArray("item_list"))?.let { return it }
        root.optJSONObject("aweme_detail")?.let { if (it.length() > 0) return it }
        return null
    }

    private fun firstItem(items: JSONArray?): JSONObject? = items?.optJSONObject(0)?.takeIf { it.length() > 0 }

    /** Converts Mori's item/download shape into the existing result and download choices. */
    internal fun buildResult(item: JSONObject, id: String, sourceUrl: String): ParseResult {
        val video = item.optJSONObject("video")
        val images = item.optJSONArray("images")
        val imageUrls = ArrayList<String>()
        if (images != null) {
            for (i in 0 until images.length()) {
                val image = images.optJSONObject(i) ?: continue
                val url = firstUrl(image.optJSONArray("url_list"))
                    ?: firstUrl(image.optJSONArray("download_url_list"))
                    ?: continue
                normalizeUrl(url)?.let { imageUrls.add(it) }
            }
        }

        val options = ArrayList<Option>()
        if (imageUrls.isNotEmpty()) {
            imageUrls.forEachIndexed { index, url ->
                options.add(
                    Option(
                        label = "图片 ${index + 1}",
                        kind = Kind.IMAGE,
                        url = url,
                        ext = imageExtension(url),
                        headers = downloadHeaders,
                        index = index + 1,
                    ),
                )
            }
        } else {
            val rawPlay = firstUrl(video?.optJSONObject("play_addr")?.optJSONArray("url_list"))
                ?: firstUrl(video?.optJSONObject("download_addr")?.optJSONArray("url_list"))
                ?: throw ParseException("Mori 返回的抖音作品没有视频地址")
            val play = normalizeUrl(rawPlay)?.replace("playwm", "play")
                ?: throw ParseException("抖音视频地址格式无效")
            val videoId = queryValue(play, "video_id")
            val clean = if (!videoId.isNullOrBlank()) {
                "https://aweme.snssdk.com/aweme/v1/play/?video_id=$videoId"
            } else play
            options.add(Option("无水印 MP4", Kind.VIDEO, clean, ext = "mp4", headers = downloadHeaders))
            val music = item.optJSONObject("music")?.optJSONObject("play_url")
            val musicUrl = firstUrl(music?.optJSONArray("url_list")) ?: music?.optString("uri")?.takeIf { it.startsWith("http") }
            normalizeUrl(musicUrl)?.let {
                options.add(Option("背景音乐 MP3", Kind.AUDIO, it, ext = "mp3", headers = downloadHeaders))
            }
        }

        if (options.isEmpty()) throw ParseException("Mori 没有找到可下载的抖音媒体")
        val title = item.optString("desc").takeIf { it.isNotBlank() }
            ?: item.optJSONObject("share_info")?.optString("share_desc")?.takeIf { it.isNotBlank() }
            ?: "抖音作品${id.takeLast(6)}"
        val author = item.optJSONObject("author")?.optString("nickname")?.takeIf { it.isNotBlank() } ?: "抖音作者"
        val cover = normalizeUrl(firstUrl(video?.optJSONObject("cover")?.optJSONArray("url_list")) ?: imageUrls.firstOrNull())
        val duration = (video?.optLong("duration") ?: 0L).let { if (it > 1000) it / 1000 else it }
        return ParseResult("抖音", title, author, cover, duration, sourceUrl, options, workId = id)
    }

    private fun firstUrl(array: JSONArray?): String? {
        if (array == null) return null
        for (i in 0 until array.length()) {
            array.optString(i).takeIf { it.isNotBlank() && it != "null" }?.let { return it }
        }
        return null
    }

    private fun normalizeUrl(url: String?): String? = url?.trim()?.takeIf { it.isNotEmpty() }
        ?.let { if (it.startsWith("//")) "https:$it" else if (it.startsWith("http://")) "https://${it.removePrefix("http://")}" else it }
        ?.takeIf { it.startsWith("https://") }

    private fun imageExtension(url: String): String = imageExtPattern.find(url)?.groupValues?.getOrNull(1)
        ?.lowercase()?.let { if (it == "jpeg") "jpg" else it } ?: "jpg"

    private fun queryValue(url: String, name: String): String? = runCatching {
        URL(url).query?.split('&')?.firstOrNull { it.substringBefore('=') == name }?.substringAfter('=')
    }.getOrNull()

}
