package com.lancast.app.browser

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.CookieManager
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 下载中心（进程内单例，与 Activity 生命周期无关）：
 * - 直链(mp4/mp3…)：应用自带下载器（[runDirect]）——带 UA/Referer/Cookie、支持断点续传、进度实时更新、失败原因可见。
 *   旧版本用系统 DownloadManager 的任务（kind="dm"）继续兼容显示/删除，但重试会转自带下载器：
 *   系统 DM 在部分 ROM（如 vivo）上会被冻结，任务永远停在 0 B 且不给任何错误，就是那次「下载不了」的根源。
 * - m3u8：用 [HlsDownloader] 在后台线程下载，经 MediaStore 写入「下载」目录。
 * 任务记录持久化在 SharedPreferences，重启应用后仍可在「下载」页查看、播放、删除、重试。
 */
object DownloadCenter {
    const val QUEUED = 0
    const val RUNNING = 1
    const val DONE = 2
    const val FAILED = 3

    class Task(
        val id: String,
        var title: String,
        val url: String,
        var kind: String,            // "app" 自带下载器 | "hls" | "dm" 旧版系统下载（仅兼容）
        val ua: String,
        val referer: String?,
        val createdAt: Long,
        val subDir: String = ""      // 「下载」目录下的子文件夹，空 = 直接放在下载目录
    ) {
        @Volatile var status = QUEUED
        @Volatile var bytes = 0L     // 已下载字节
        @Volatile var done = 0L      // hls：已完成分片数
        @Volatile var total = -1L    // dm：总字节(未知 -1)；hls：分片总数(未知 -1)
        @Volatile var fileUri: String? = null
        @Volatile var mime: String? = null
        @Volatile var error: String? = null
        @Volatile var dmId = -1L
        // 速度统计，仅界面线程使用
        var lastBytes = 0L
        var lastTime = 0L
        var speed = 0L

        /** 0..1；未知返回 -1。 */
        fun fraction(): Float = when {
            status == DONE -> 1f
            kind == "hls" -> if (total > 0) done.toFloat() / total else -1f
            else -> if (total > 0) bytes.toFloat() / total else -1f
        }
    }

    private val lock = Any()
    private val tasks = ArrayList<Task>()      // 新的在前
    private var inited = false
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r).apply { isDaemon = true } }
    private val cancels = ConcurrentHashMap<String, AtomicBoolean>()

    fun init(ctx: Context) {
        synchronized(lock) {
            if (inited) return
            inited = true
            app = ctx.applicationContext
            load()
        }
    }

    fun snapshot(): List<Task> = synchronized(lock) { ArrayList(tasks) }


    fun activeCount(): Int = synchronized(lock) { tasks.count { it.status == QUEUED || it.status == RUNNING } }

    // ---------- 新建任务 ----------

    fun startDirect(url: String, title: String, ua: String, referer: String?, subDir: String = ""): Task {
        val t = Task(UUID.randomUUID().toString(), uniqueTitle(title), url, "app", ua, referer, System.currentTimeMillis(), subDir)
        add(t)
        runDirect(t)
        save()
        return t
    }

    fun startHls(url: String, title: String, ua: String, referer: String?, subDir: String = ""): Task {
        val t = Task(UUID.randomUUID().toString(), title, url, "hls", ua, referer, System.currentTimeMillis(), subDir)
        add(t)
        runHls(t)
        save()
        return t
    }

    // ---------- 操作 ----------

    fun cancel(t: Task) {
        if (t.status != QUEUED && t.status != RUNNING) return
        if (t.kind == "hls" || t.kind == "app") {
            val c = cancels[t.id]
            if (c != null) {
                c.set(true)   // 工作线程会清理半成品并把状态置为“已取消”
            } else {
                if (t.kind == "app") partFile(t).delete()
                t.status = FAILED
                t.error = "已取消"
                save()
            }
        } else {
            removeDm(t.dmId)
            t.status = FAILED
            t.error = "已取消"
            save()
        }
    }

    fun retry(t: Task) {
        if (t.status != FAILED) return
        val fileExists = t.error?.contains("已存在") == true
        t.error = null
        if (t.kind != "app") { t.bytes = 0; t.done = 0; t.total = -1 }   // app 任务保留 bytes：断点续传从已下部分接着下
        t.fileUri = null
        t.speed = 0
        when (t.kind) {
            "hls" -> runHls(t)
            "app" -> runDirect(t)
            else -> {
                // 旧版系统 DM 任务（在某些 ROM 上会被冻结在 0 B）：转自带下载器重下
                removeDm(t.dmId)
                t.dmId = -1
                t.kind = "app"
                t.bytes = 0; t.total = -1
                if (fileExists) t.title = withSuffix(t.title)
                runDirect(t)
            }
        }
        save()
    }

    /** 移除任务记录；deleteFile 为 true 时同时删除已下载的文件。 */
    fun remove(t: Task, deleteFile: Boolean) {
        if (t.status == QUEUED || t.status == RUNNING) cancel(t)
        if (t.kind == "app") runCatching { partFile(t).delete() }
        if (deleteFile) {
            if (t.kind == "dm") removeDm(t.dmId)
            else t.fileUri?.let { runCatching { app.contentResolver.delete(Uri.parse(it), null, null) } }
        }
        synchronized(lock) { tasks.remove(t) }
        save()
    }

    fun clearFinished() {
        synchronized(lock) { tasks.removeAll { it.status == DONE || it.status == FAILED } }
        save()
    }

    fun exists(uri: Uri): Boolean = try {
        app.contentResolver.openFileDescriptor(uri, "r")?.close()
        true
    } catch (e: Exception) {
        false
    }

    /** 由界面定时调用：刷新系统下载任务的进度与结果。 */
    fun refresh() {
        val running = synchronized(lock) { tasks.filter { it.kind == "dm" && (it.status == RUNNING || it.status == QUEUED) } }
        if (running.isEmpty()) return
        val dm = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        var changed = false
        for (t in running) {
            val c: Cursor? = try { dm.query(DownloadManager.Query().setFilterById(t.dmId)) } catch (e: Exception) { null }
            if (c == null) continue
            try {
                if (!c.moveToFirst()) {
                    t.status = FAILED
                    t.error = "任务已被移除"
                    changed = true
                    continue
                }
                val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val soFar = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val size = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                when (st) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        t.bytes = if (size > 0) size else soFar
                        t.total = t.bytes
                        t.fileUri = dm.getUriForDownloadedFile(t.dmId)?.toString()
                        t.mime = dm.getMimeTypeForDownloadedFile(t.dmId)
                        t.status = DONE
                        changed = true
                        toast("下载完成：${t.title}")
                    }
                    DownloadManager.STATUS_FAILED -> {
                        val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                        t.error = reasonText(reason)
                        t.status = FAILED
                        changed = true
                        toast("下载失败：${t.title}")
                    }
                    else -> {
                        t.bytes = soFar
                        t.total = if (size > 0) size else -1
                        t.status = RUNNING
                        if (soFar == 0L && System.currentTimeMillis() - t.createdAt > 90_000) {
                            // 系统 DM 长时间零进度（部分 ROM 会冻结它且不报任何错）：标失败，引导用内置下载器重试
                            t.status = FAILED
                            t.error = "系统下载长时间无进度（可能被系统限制），点重试继续"
                            changed = true
                        }
                    }
                }
            } finally {
                c.close()
            }
        }
        if (changed) save()
    }

    // ---------- 旧版系统 DownloadManager 任务的收尾维护（新任务已全走自带下载器） ----------

    private fun removeDm(id: Long) {
        if (id < 0) return
        try {
            (app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(id)
        } catch (e: Exception) {
            // 忽略
        }
    }

    private fun reasonText(reason: Int): String = when {
        reason in 400..599 -> "HTTP $reason（链接可能已失效或需要登录）"
        reason == DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "文件已存在（重试会自动改名）"
        reason == DownloadManager.ERROR_INSUFFICIENT_SPACE -> "存储空间不足"
        reason == DownloadManager.ERROR_DEVICE_NOT_FOUND -> "找不到存储设备"
        reason == DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "重定向次数过多"
        reason == DownloadManager.ERROR_HTTP_DATA_ERROR -> "网络数据错误"
        reason == DownloadManager.ERROR_CANNOT_RESUME -> "无法继续下载"
        reason == DownloadManager.ERROR_FILE_ERROR -> "文件写入错误"
        else -> "下载出错（$reason）"
    }

    // ---------- m3u8：自带下载器 ----------

    private class Counting(private val out: OutputStream, private val t: Task) : OutputStream() {
        override fun write(b: Int) { out.write(b); t.bytes += 1 }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); t.bytes += len }
        override fun flush() = out.flush()
        override fun close() = out.close()
    }

    private fun runHls(t: Task) {
        val cancel = AtomicBoolean(false)
        cancels[t.id] = cancel
        t.status = QUEUED
        DownloadService.sync(app)
        pool.execute {
            var created: Uri? = null
            try {
                if (cancel.get()) throw HlsDownloader.Cancelled()
                t.status = RUNNING
                val dl = HlsDownloader { u -> headersFor(u, t.ua, t.referer) }
                val pl = dl.load(t.url)
                if (pl.live) toast("疑似直播流，只会下载当前列表里的片段")
                val resolver = app.contentResolver
                val values = ContentValues().apply {
                    // 任务标题在第一次下载时会被改成 MediaStore 读回的真实文件名（已带 .ts / .mp4），重试时要先去掉，否则变成 xxx.ts.ts
                    put(MediaStore.Downloads.DISPLAY_NAME, "${t.title.replace(Regex("(?i)\\.(m3u8|ts|mp4)$"), "")}.${pl.ext}")
                    put(MediaStore.Downloads.MIME_TYPE, pl.mime)
                    put(MediaStore.Downloads.RELATIVE_PATH,
                        if (t.subDir.isEmpty()) Environment.DIRECTORY_DOWNLOADS else "${Environment.DIRECTORY_DOWNLOADS}/${t.subDir}")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("无法在「下载」目录创建文件")
                created = uri
                t.fileUri = uri.toString()   // 先记下，进程被杀后下次启动可清理半成品
                t.mime = pl.mime
                // MediaStore 遇到重名会自动改名，这里读回真实文件名
                runCatching {
                    resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) t.title = c.getString(0)
                    }
                }
                t.total = pl.segments.size.toLong()
                val raw = resolver.openOutputStream(uri) ?: throw IOException("无法写入文件")
                Counting(BufferedOutputStream(raw, 64 * 1024), t).use { out ->
                    dl.writeTo(pl, out, { done, _ -> t.done = done.toLong() }, { cancel.get() })
                }
                if (cancel.get()) throw HlsDownloader.Cancelled()
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                t.done = t.total
                t.status = DONE
                toast("下载完成：${t.title}")
            } catch (e: Throwable) {
                created?.let { runCatching { app.contentResolver.delete(it, null, null) } }
                t.fileUri = null
                t.status = FAILED
                val cancelled = e is HlsDownloader.Cancelled
                t.error = if (cancelled) "已取消" else (e.message ?: e.javaClass.simpleName)
                if (!cancelled) toast("下载失败：${t.title}")
            } finally {
                cancels.remove(t.id)
                save()
                DownloadService.sync(app)
            }
        }
    }

    // ---------- 直链：自带下载器（断点续传） ----------

    private fun partFile(t: Task): File {
        val dir = File(app.cacheDir, "dlparts").apply { mkdirs() }
        return File(dir, t.id + ".part")
    }

    private fun runDirect(t: Task) {
        val cancel = AtomicBoolean(false)
        cancels[t.id] = cancel
        t.status = QUEUED
        DownloadService.sync(app)
        pool.execute {
            val part = partFile(t)
            var created: Uri? = null
            try {
                if (cancel.get()) throw HlsDownloader.Cancelled()
                t.status = RUNNING
                var resumeFrom = if (part.exists()) part.length() else 0L
                t.bytes = resumeFrom
                val conn = (URL(t.url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    for ((k, v) in headersFor(t.url, t.ua, t.referer)) setRequestProperty(k, v)
                    if (resumeFrom > 0) setRequestProperty("Range", "bytes=$resumeFrom-")
                }
                val code = conn.responseCode
                when {
                    code == HttpURLConnection.HTTP_PARTIAL -> {
                        val cl = conn.contentLengthLong
                        if (cl >= 0) t.total = resumeFrom + cl
                    }
                    code in 200..299 -> {
                        if (resumeFrom > 0) { part.delete(); resumeFrom = 0; t.bytes = 0 }   // 服务器不支持续传：从头下
                        val cl = conn.contentLengthLong
                        if (cl >= 0) t.total = cl
                    }
                    code == 416 && resumeFrom > 0 -> {
                        // 416 的 Content-Range: bytes */总长 是服务器认定的真实总长：
                        // 与本地半成品长度一致才算下满；对不上说明文件已变（链接刷新指向了别的文件等），
                        // 丢弃半成品报错——绝不能把错误/超长文件当成品交付（审计指出）。
                        val srvTotal = conn.getHeaderField("Content-Range")?.substringAfter("*/", "")?.trim()?.toLongOrNull() ?: -1L
                        when {
                            srvTotal >= 0 && srvTotal != resumeFrom -> { part.delete(); throw IOException("文件已变化（与服务器大小对不上），请重新下载") }
                            srvTotal >= 0 -> t.total = srvTotal
                            t.total < 0 -> t.total = resumeFrom
                        }
                    }
                    code in 400..599 -> throw IOException("HTTP $code（链接可能已失效或需要登录）")
                    else -> throw IOException("HTTP $code")
                }
                if (code != 416) {
                    conn.inputStream.use { ins ->
                        FileOutputStream(part, resumeFrom > 0 && code == HttpURLConnection.HTTP_PARTIAL).use { fos ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                if (cancel.get()) throw HlsDownloader.Cancelled()
                                val n = ins.read(buf)
                                if (n < 0) break
                                fos.write(buf, 0, n)
                                t.bytes += n
                            }
                            fos.flush()
                        }
                    }
                }
                if (t.total > 0 && t.bytes < t.total) throw IOException("连接中断（已下 ${t.bytes}/${t.total}），点重试可续传")
                if (cancel.get()) throw HlsDownloader.Cancelled()   // 收尾前再查一次取消：否则收尾阶段点取消照样生成文件+弹完成（审计指出）
                // 收尾：写入系统「下载」目录（MediaStore，与 HLS 同一套）
                val resolver = app.contentResolver
                val mime = t.mime ?: guessMime(t.title)
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, t.title)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH,
                        if (t.subDir.isEmpty()) Environment.DIRECTORY_DOWNLOADS else "${Environment.DIRECTORY_DOWNLOADS}/${t.subDir}")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("无法在「下载」目录创建文件")
                created = uri
                resolver.openOutputStream(uri)?.use { out -> FileInputStream(part).use { it.copyTo(out, 64 * 1024) } }
                    ?: throw IOException("无法写入文件")
                if (cancel.get()) throw HlsDownloader.Cancelled()
                resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                runCatching {
                    resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) t.title = c.getString(0)
                    }
                }
                t.fileUri = uri.toString()
                t.mime = mime
                t.total = t.bytes
                t.status = DONE
                part.delete()
                toast("下载完成：${t.title}")
            } catch (e: Throwable) {
                if (e is HlsDownloader.Cancelled || cancel.get()) {
                    created?.let { runCatching { app.contentResolver.delete(it, null, null) } }
                    part.delete()
                    t.fileUri = null
                    t.status = FAILED
                    t.error = "已取消"
                } else {
                    created?.let { runCatching { app.contentResolver.delete(it, null, null) } }
                    t.status = FAILED
                    t.error = e.message ?: e.javaClass.simpleName
                    toast("下载失败：${t.title}")
                }
            } finally {
                cancels.remove(t.id)
                save()
                DownloadService.sync(app)
            }
        }
    }

    private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "flac" -> "audio/flac"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "zip" -> "application/zip"
        "apk" -> "application/vnd.android.package-archive"
        "pdf" -> "application/pdf"
        else -> "application/octet-stream"
    }

    // ---------- 工具 ----------

    private fun add(t: Task) {
        synchronized(lock) { tasks.add(0, t) }
    }

    private fun cookieFor(url: String): String? =
        runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()

    fun headersFor(u: String, ua: String, referer: String?): Map<String, String> {
        val h = HashMap<String, String>()
        h["User-Agent"] = ua
        if (referer != null) h["Referer"] = referer
        cookieFor(u)?.let { h["Cookie"] = it }
        return h
    }

    private fun uniqueTitle(title: String): String {
        val used = synchronized(lock) { tasks.map { it.title }.toSet() }
        if (title !in used) return title
        val dot = title.lastIndexOf('.')
        val base = if (dot > 0) title.substring(0, dot) else title
        val ext = if (dot > 0) title.substring(dot) else ""
        var n = 2
        while ("$base ($n)$ext" in used) n++
        return "$base ($n)$ext"
    }

    private fun withSuffix(title: String): String {
        val dot = title.lastIndexOf('.')
        val base = if (dot > 0) title.substring(0, dot) else title
        val ext = if (dot > 0) title.substring(dot) else ""
        return "${base}_${System.currentTimeMillis() % 100000}$ext"
    }

    private fun toast(s: String) {
        main.post { Toast.makeText(app, s, Toast.LENGTH_SHORT).show() }
    }

    // ---------- 持久化 ----------

    private fun prefs() = app.getSharedPreferences("downloads", Context.MODE_PRIVATE)

    private fun save() {
        val arr = JSONArray()
        synchronized(lock) {
            for (t in tasks.take(200)) {
                val o = JSONObject()
                o.put("id", t.id)
                o.put("title", t.title)
                o.put("url", t.url)
                o.put("kind", t.kind)
                o.put("ua", t.ua)
                o.put("referer", t.referer ?: "")
                o.put("createdAt", t.createdAt)
                o.put("status", t.status)
                o.put("bytes", t.bytes)
                o.put("done", t.done)
                o.put("total", t.total)
                o.put("fileUri", t.fileUri ?: "")
                o.put("mime", t.mime ?: "")
                o.put("error", t.error ?: "")
                o.put("dmId", t.dmId)
                o.put("subDir", t.subDir)
                arr.put(o)
            }
        }
        prefs().edit().putString("tasks", arr.toString()).apply()
    }

    private fun load() {
        val s = prefs().getString("tasks", null) ?: return
        try {
            val arr = JSONArray(s)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val t = Task(
                    o.getString("id"), o.getString("title"), o.getString("url"), o.getString("kind"),
                    o.optString("ua"), o.optString("referer").ifEmpty { null }, o.optLong("createdAt"),
                    o.optString("subDir")
                )
                t.status = o.optInt("status")
                t.bytes = o.optLong("bytes")
                t.done = o.optLong("done")
                t.total = o.optLong("total", -1L)
                t.fileUri = o.optString("fileUri").ifEmpty { null }
                t.mime = o.optString("mime").ifEmpty { null }
                t.error = o.optString("error").ifEmpty { null }
                t.dmId = o.optLong("dmId", -1L)
                if (t.kind == "hls" && (t.status == QUEUED || t.status == RUNNING)) {
                    // 上次进程在下载途中被结束：清理半成品，标记为失败，可重试
                    t.fileUri?.let { runCatching { app.contentResolver.delete(Uri.parse(it), null, null) } }
                    t.fileUri = null
                    t.status = FAILED
                    t.error = "已中断（应用被关闭），可重试"
                }
                if (t.kind == "app" && (t.status == QUEUED || t.status == RUNNING)) {
                    // 自带下载器中断：半成品文件保留，重试时断点续传
                    t.status = FAILED
                    t.error = "已中断（应用被关闭），点重试可续传"
                }
                if (t.kind == "dm" && (t.status == QUEUED || t.status == RUNNING)) {
                    // 旧版系统下载任务：部分 ROM 会把系统下载冻住、永远停在 0 B（用户实测）。
                    // 不重置的话 activeCount 恒 ≥1，前台下载服务会被僵尸任务拖住永不退出。
                    // 标记失败；点重试会自动转自带下载器重新下。
                    t.status = FAILED
                    t.error = "旧版系统下载已停滞，点重试改用自带下载器"
                }

                tasks.add(t)
            }
        } catch (e: Exception) {
            // 记录损坏则忽略
        }
    }
}
