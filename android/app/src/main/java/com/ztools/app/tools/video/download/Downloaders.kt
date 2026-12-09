package com.ztools.app.tools.video.download

import android.net.Uri
import android.os.SystemClock
import com.ztools.app.core.Http
import com.ztools.app.core.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 抖音和快手返回的媒体直链下载器（带进度、可取消）。 */
object DirectDownloader {
    class Out(val file: File, val ext: String)

    private val KNOWN_EXT = setOf(
        "mp4", "mov", "webm", "mkv", "m4v", "mp3", "m4a", "aac", "flac", "wav", "ogg",
        "jpg", "jpeg", "png", "gif", "webp",
    )

    private fun extFor(ct: String, url: String, kind: Kind): String {
        val byType = when {
            ct == "video/mp4" -> "mp4"
            ct == "video/webm" -> "webm"
            ct == "video/quicktime" -> "mov"
            ct.startsWith("video/") -> "mp4"
            ct == "audio/mpeg" -> "mp3"
            ct == "audio/mp4" || ct == "audio/x-m4a" -> "m4a"
            ct.startsWith("audio/") -> "mp3"
            ct == "image/jpeg" -> "jpg"
            ct == "image/png" -> "png"
            ct == "image/webp" -> "webp"
            ct == "image/gif" -> "gif"
            else -> ""
        }
        if (byType.isNotEmpty()) return byType
        val byUrl = Uri.parse(url).path.orEmpty().substringAfterLast('.', "").lowercase()
        if (byUrl in KNOWN_EXT) return byUrl
        return when (kind) {
            Kind.VIDEO -> "mp4"
            Kind.AUDIO -> "mp3"
            Kind.IMAGE -> "jpg"
        }
    }

    suspend fun download(
        url: String,
        headers: Map<String, String>,
        dest: File,
        kind: Kind,
        onProgress: (Long, Long) -> Unit,
    ): Out = withContext(Dispatchers.IO) {
        val rb = Request.Builder().url(url)
        for ((k, v) in headers) rb.header(k, v)
        if (!headers.containsKey("User-Agent")) rb.header("User-Agent", Http.UA_DESKTOP)
        val client = Http.client.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
        client.newCall(rb.build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("下载失败：HTTP ${r.code}")
            val body = r.body ?: throw IOException("服务器没有返回内容")
            val total = body.contentLength()
            val ct = (r.header("Content-Type") ?: "").substringBefore(';').trim().lowercase()
            if (ct.startsWith("text/") || ct.contains("json")) {
                throw IOException("链接已失效（服务器返回的是网页而不是媒体文件）")
            }
            dest.parentFile?.mkdirs()
            body.byteStream().use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var last = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        val now = SystemClock.elapsedRealtime()
                        if (now - last > 300) {
                            onProgress(done, total)
                            last = now
                        }
                    }
                    onProgress(done, total)
                }
            }
            Out(dest, extFor(ct, url, kind))
        }
    }
}
