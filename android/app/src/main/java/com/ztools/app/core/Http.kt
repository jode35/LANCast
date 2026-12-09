package com.ztools.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

object Http {
    const val UA_IPHONE =
        "Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1"
    const val UA_DESKTOP =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    // Mori's native HTTP bridge keeps cookies in memory between scraper requests.
    // Retain cookies per host so a short-link resolution, iteminfo request, and page retry share one session.
    private val memoryCookieJar = object : CookieJar {
        private val cookieStore = HashMap<String, List<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            synchronized(cookieStore) {
                val merged = cookieStore[url.host].orEmpty().associateBy { it.name }.toMutableMap()
                cookies.forEach { merged[it.name] = it }
                cookieStore[url.host] = merged.values.toList()
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(cookieStore) {
            cookieStore[url.host].orEmpty().toList()
        }
    }

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .cookieJar(memoryCookieJar)
        .build()

    /** 不自动跟随重定向的客户端：重定向链要自己一跳一跳检查。 */
    private val noRedirectClient: OkHttpClient by lazy {
        client.newBuilder().followRedirects(false).followSslRedirects(false).build()
    }

    data class Resp(val code: Int, val url: String, val body: String, val headers: Headers)

    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): Resp =
        withContext(Dispatchers.IO) {
            val rb = Request.Builder().url(url)
            for ((k, v) in headers) rb.header(k, v)
            if (!headers.containsKey("User-Agent")) rb.header("User-Agent", UA_DESKTOP)
            client.newCall(rb.build()).execute().use { r ->
                Resp(r.code, r.request.url.toString(), r.body?.string().orEmpty(), r.headers)
            }
        }

    suspend fun postJson(url: String, json: String, headers: Map<String, String> = emptyMap()): Resp =
        withContext(Dispatchers.IO) {
            val rb = Request.Builder().url(url)
                .post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
            for ((k, v) in headers) rb.header(k, v)
            if (!headers.containsKey("User-Agent")) rb.header("User-Agent", UA_DESKTOP)
            client.newCall(rb.build()).execute().use { r ->
                Resp(r.code, r.request.url.toString(), r.body?.string().orEmpty(), r.headers)
            }
        }

    /** 用 Range 请求探测媒体直链是否可用；可用则返回文件总大小（未知为 0），不可用返回 null */
    suspend fun probeSize(url: String, headers: Map<String, String>): Long? =
        withContext(Dispatchers.IO) {
            try {
                val rb = Request.Builder().url(url).header("Range", "bytes=0-1")
                for ((k, v) in headers) rb.header(k, v)
                client.newCall(rb.build()).execute().use { r ->
                    val ct = (r.header("Content-Type") ?: "").lowercase()
                    val okType = ct.startsWith("video/") || ct.startsWith("audio/") ||
                        ct.startsWith("application/octet") || ct.contains("mpegurl")
                    if ((r.code == 200 || r.code == 206) && okType) {
                        val total = r.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                        total ?: (r.header("Content-Length")?.toLongOrNull() ?: 0L)
                    } else {
                        null
                    }
                }
            } catch (e: Exception) {
                null
            }
        }

    /**
     * 手动跟随重定向，返回访问过的每一个地址（含起点）。每一跳都交给 [accept] 检查，
     * 不通过就停下（链上最后一项就是被拒绝的那一跳，由调用方判断）。
     * [stopWhen] 命中时不再继续请求该地址——比如已经拿到作品 ID，不必再去拉一遍 7 万字节的挑战页。
     */
    suspend fun redirectChain(
        url: String,
        headers: Map<String, String>,
        maxHops: Int = 5,
        accept: (String) -> Boolean = { true },
        stopWhen: (String) -> Boolean = { false },
        resolve: (String, String) -> String? = { _, loc -> loc },
    ): List<String> = withContext(Dispatchers.IO) {
        val chain = ArrayList<String>()
        var cur = url
        chain.add(cur)
        repeat(maxHops) {
            if (stopWhen(cur) || !accept(cur)) return@withContext chain
            val rb = Request.Builder().url(cur)
            for ((k, v) in headers) rb.header(k, v)
            if (!headers.containsKey("User-Agent")) rb.header("User-Agent", UA_DESKTOP)
            val next = noRedirectClient.newCall(rb.build()).execute().use { r ->
                if (r.code in 300..399) r.header("Location") else null
            } ?: return@withContext chain
            val abs = resolve(cur, next) ?: return@withContext chain
            chain.add(abs)
            cur = abs
        }
        chain
    }
}
