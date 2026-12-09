package com.lancast.app

import android.content.ContentUris
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Point
import android.net.Uri
import android.provider.DocumentsContract
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.util.Size
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import kotlin.concurrent.thread

/**
 * 设备文件浏览（mode = "browse"）：配对过的设备互相浏览对方的媒体库分类
 * （图片/视频/音频/文档/安装包/压缩包/收藏 + 快捷访问：截屏/应用集），可看缩略图、下载原文件。
 * 协议：请求/响应都是 JSON 包（T_BROWSE_REQ/RES），缩略图与文件内容走 T_BROWSE_BIN。
 * 请求是严格一问一答（客户端不并发），所以服务端顺序处理即可。
 * 收藏存在被浏览的设备自己身上（browse_favs = 条目 ID 集合），任何已配对设备都能增减。
 */
object Browse {
    data class Item(val id: String, val name: String, val size: Long, val ts: Long, val mime: String, var fav: Boolean = false)

    val MAIN_CATS = listOf("img", "vid", "aud", "doc", "apk", "zip", "fav", "all")
    val QUICK_CATS = listOf("shot", "app")

    /* ─────────────── 收藏 ─────────────── */
    fun favs(): MutableSet<String> = HashSet(Link.prefs.getStringSet("browse_favs", emptySet()) ?: emptySet())
    fun setFav(id: String, on: Boolean) {
        val s = favs(); if (on) s.add(id) else s.remove(id)
        Link.prefs.edit().putStringSet("browse_favs", s).apply()
    }

    /* ─────────────── 媒体库查询 ─────────────── */
    private val BASE_COLS = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE)

    private fun queryMedia(ctx: Context, uri: Uri, sel: String?, args: Array<String>?, prefix: String): List<Item> {
        val out = ArrayList<Item>()
        try {
            ctx.contentResolver.query(uri, BASE_COLS, sel, args, MediaStore.MediaColumns.DATE_MODIFIED + " DESC")?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val iTs = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val iMime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                while (c.moveToNext()) {
                    out.add(Item(prefix + ":" + c.getLong(iId), c.getString(iName) ?: "", if (c.isNull(iSize)) 0 else c.getLong(iSize),
                        (if (c.isNull(iTs)) 0 else c.getLong(iTs)) * 1000, c.getString(iMime) ?: ""))
                }
            }
        } catch (ignored: Exception) { }
        return out
    }

    private fun mimeSel(mimes: List<String>): Pair<String, Array<String>> =
        Pair(MediaStore.MediaColumns.MIME_TYPE + " IN (" + mimes.joinToString(",") { "?" } + ")", mimes.toTypedArray())

    private val DOC_MIMES = listOf("application/pdf", "text/plain", "text/csv", "application/rtf", "application/msword",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.ms-excel",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation")
    private val ZIP_MIMES = listOf("application/zip", "application/x-rar-compressed", "application/x-7z-compressed", "application/x-tar", "application/gzip", "application/x-bzip2", "application/x-xz")

    private fun mediaList(ctx: Context, cat: String): List<Item> = when (cat) {
        "img" -> queryMedia(ctx, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null, null, "img")
        "shot" -> queryMedia(ctx, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?", arrayOf("%Screenshots%"), "shot")
        "vid" -> queryMedia(ctx, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null, null, "vid")
        "aud" -> queryMedia(ctx, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, null, null, "aud")
        "doc" -> { val (s, a) = mimeSel(DOC_MIMES); queryMedia(ctx, MediaStore.Files.getContentUri("external"), s, a, "fil") }
        "apk" -> queryMedia(ctx, MediaStore.Files.getContentUri("external"), MediaStore.MediaColumns.MIME_TYPE + "=?", arrayOf("application/vnd.android.package-archive"), "fil")
        "zip" -> { val (s, a) = mimeSel(ZIP_MIMES); queryMedia(ctx, MediaStore.Files.getContentUri("external"), s, a, "fil") }
        else -> emptyList()
    }

    /* ─────────────── 分页查询（v17.20：cats/list 只查当前页，不再全表扫描——
       旧实现每次都把几千条全查出来组装，Files 表慢时直接把客户端等超时，就是「读取失败」的根源） ─────────────── */
    private class MQ(val uri: Uri, val sel: String?, val args: Array<String>?, val prefix: String)

    private fun mediaSpec(cat: String): MQ? = when (cat) {
        "img" -> MQ(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null, null, "img")
        "shot" -> MQ(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?", arrayOf("%Screenshots%"), "shot")
        "vid" -> MQ(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null, null, "vid")
        "aud" -> MQ(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, null, null, "aud")
        "doc" -> { val (s, a) = mimeSel(DOC_MIMES); MQ(MediaStore.Files.getContentUri("external"), s, a, "fil") }
        "apk" -> MQ(MediaStore.Files.getContentUri("external"), MediaStore.MediaColumns.MIME_TYPE + "=?", arrayOf("application/vnd.android.package-archive"), "fil")
        "zip" -> { val (s, a) = mimeSel(ZIP_MIMES); MQ(MediaStore.Files.getContentUri("external"), s, a, "fil") }
        else -> null
    }

    private fun mediaCount(ctx: Context, mq: MQ): Int = try {
        ctx.contentResolver.query(mq.uri, arrayOf(MediaStore.MediaColumns._ID), mq.sel, mq.args, null)?.use { it.count } ?: 0
    } catch (e: Exception) { 0 }

    private fun mediaPage(ctx: Context, mq: MQ, off: Int, lim: Int): List<Item> {
        val out = ArrayList<Item>()
        try {
            ctx.contentResolver.query(mq.uri, BASE_COLS, mq.sel, mq.args,
                MediaStore.MediaColumns.DATE_MODIFIED + " DESC LIMIT " + lim + " OFFSET " + off)?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val iTs = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_MODIFIED)
                val iMime = c.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                while (c.moveToNext()) {
                    out.add(Item(mq.prefix + ":" + c.getLong(iId), c.getString(iName) ?: "", if (c.isNull(iSize)) 0 else c.getLong(iSize),
                        (if (c.isNull(iTs)) 0 else c.getLong(iTs)) * 1000, c.getString(iMime) ?: ""))
                }
            }
        } catch (ignored: Exception) { }
        return out
    }

    @Volatile private var appCache: Pair<Long, List<Item>>? = null
    private fun appListCached(ctx: Context): List<Item> {
        val c = appCache
        if (c != null && System.currentTimeMillis() - c.first < 60_000) return c.second
        val l = appList(ctx); appCache = Pair(System.currentTimeMillis(), l); return l
    }
    /* ─────────────── 全部文件（共享存储目录树） ─────────────── */
    fun sdRoot(): File = Environment.getExternalStorageDirectory()
    /** 浏览分类（图片/视频/音频/文档…）全靠 MediaStore：没媒体权限时查询不报错、只返回空——
     *  对方界面就是所有分类「0 项」，和真没文件长得一模一样（v17.21 实测踩中）。 */
    fun mediaPerms(): Array<String> = if (android.os.Build.VERSION.SDK_INT >= 33)
        arrayOf(android.Manifest.permission.READ_MEDIA_IMAGES, android.Manifest.permission.READ_MEDIA_VIDEO, android.Manifest.permission.READ_MEDIA_AUDIO)
    else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)
    fun mediaMissing(ctx: Context): List<String> =
        mediaPerms().filter { ctx.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
    fun mediaGranted(ctx: Context): Boolean = mediaMissing(ctx).isEmpty()

    fun fsAllowed(): Boolean = try {
        if (android.os.Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else sdRoot().canRead()
    } catch (e: Exception) { false }

    fun fsFile(id: String): File? {
        // id = "path:<相对路径>"，必须落在共享存储根目录内（防 ../ 穿越）
        val rel = id.substringAfter(':')
        if (rel.isEmpty() || rel.contains("..")) return null
        return try {
            val root = sdRoot().canonicalFile
            val f = File(root, rel).canonicalFile
            if (f.path.startsWith(root.path)) f else null
        } catch (e: Exception) { null }
    }

    fun fsItem(f: File): Item {
        val rel = f.canonicalFile.path.removePrefix(sdRoot().canonicalFile.path).trimStart('/')
        val ext = f.name.substringAfterLast('.', "").lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        return Item("path:" + rel, f.name, if (f.isFile) f.length() else 0, f.lastModified(), mime)
    }

    fun dirList(rel: String): Pair<List<JSONObject>, String>? {
        // 返回 (条目 JSON 列表, 规范化后的相对路径)；rel 非法返回 null
        val root = sdRoot().canonicalFile
        val dir = try { if (rel.isEmpty()) root else File(root, rel).canonicalFile } catch (e: Exception) { return null }
        if (!dir.path.startsWith(root.path) || !dir.isDirectory) return null
        val files = dir.listFiles() ?: return Pair(emptyList(), rel)
        val entries = ArrayList<JSONObject>()
        val sorted = files.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        for (f in sorted) {
            if (entries.size >= 1000) break
            if (f.name.startsWith(".")) continue
            val frel = f.canonicalFile.path.removePrefix(root.path).trimStart('/')
            val o = JSONObject().put("name", f.name).put("dir", f.isDirectory)
            if (f.isDirectory) o.put("path", frel)
            else {
                val it = fsItem(f)
                o.put("id", it.id).put("size", it.size).put("ts", it.ts).put("mime", it.mime).put("fav", favs().contains(it.id))
            }
            entries.add(o)
        }
        return Pair(entries, rel)
    }

    /* ─────────────── 文件管理（删除 / 改名 / 新建；被浏览端 browse_write 开关控制） ─────────────── */
    private fun okName(n: String): String? {
        val t = n.trim()
        return if (t.isEmpty() || t.contains('/') || t.contains('\\') || t == "." || t == "..") null else t
    }
    private fun errJ(msg: String) = JSONObject().put("op", "err").put("msg", msg)
    private fun okJ() = JSONObject().put("op", "ok")

    fun writeOp(ctx: Context, req: JSONObject): JSONObject {
        val op = req.optString("op")
        val id = req.optString("id")
        val rel = req.optString("path")
        try {
            when (op) {
                "mkdir" -> {
                    val name = okName(req.optString("name")) ?: return errJ("名字不合法")
                    val root = sdRoot().canonicalFile
                    val dir = try { if (rel.isEmpty()) root else File(root, rel).canonicalFile } catch (e: Exception) { return errJ("目录打不开") }
                    if (!dir.path.startsWith(root.path) || !dir.isDirectory) return errJ("目录打不开")
                    val dest = File(dir, name)
                    if (dest.exists()) return errJ("同名文件或文件夹已存在")
                    return if (dest.mkdir()) okJ() else errJ("新建失败（没有权限？）")
                }
                "del" -> {
                    if (id.startsWith("path:")) {
                        val f = fsFile(id) ?: return errJ("找不到这个文件")
                        return if (f.delete()) okJ() else errJ("删除失败")
                    }
                    if (rel.isNotEmpty()) {
                        val root = sdRoot().canonicalFile
                        val f = try { File(root, rel).canonicalFile } catch (e: Exception) { return errJ("找不到这个文件") }
                        if (!f.path.startsWith(root.path) || !f.exists()) return errJ("找不到这个文件")
                        if (f.isDirectory && (f.list()?.isNotEmpty() == true)) return errJ("文件夹非空，先清空里面的文件")
                        return if (f.delete()) okJ() else errJ("删除失败")
                    }
                    return when (id.substringBefore(':')) {
                        "app" -> errJ("应用不能在这里删除")
                        "img", "vid", "aud", "shot", "fil" -> {
                            val uri = mediaUri(id) ?: return errJ("找不到这个文件")
                            try { if (ctx.contentResolver.delete(uri, null, null) > 0) okJ() else errJ("系统不允许直接删除这个文件") } catch (e: Exception) { errJ("删除失败：" + (e.message ?: "")) }
                        }
                        else -> errJ("找不到这个文件")
                    }
                }
                "rename" -> {
                    val name = okName(req.optString("name")) ?: return errJ("名字不合法")
                    if (id.startsWith("path:")) {
                        val f = fsFile(id) ?: return errJ("找不到这个文件")
                        val dest = File(f.parentFile, name)
                        if (dest.exists()) return errJ("同名文件已存在")
                        return if (f.renameTo(dest)) okJ() else errJ("改名失败")
                    }
                    if (rel.isNotEmpty()) {
                        val root = sdRoot().canonicalFile
                        val f = try { File(root, rel).canonicalFile } catch (e: Exception) { return errJ("找不到这个文件") }
                        if (!f.path.startsWith(root.path) || !f.exists()) return errJ("找不到这个文件")
                        val dest = File(f.parentFile, name)
                        if (dest.exists()) return errJ("同名文件已存在")
                        return if (f.renameTo(dest)) okJ() else errJ("改名失败")
                    }
                    return when (id.substringBefore(':')) {
                        "app" -> errJ("应用不能改名")
                        "img", "vid", "aud", "shot", "fil" -> {
                            val uri = mediaUri(id) ?: return errJ("找不到这个文件")
                            try {
                                val cv = android.content.ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
                                if (ctx.contentResolver.update(uri, cv, null, null) > 0) okJ() else errJ("系统不允许改名")
                            } catch (e: Exception) { errJ("改名失败：" + (e.message ?: "")) }
                        }
                        else -> errJ("找不到这个文件")
                    }
                }
            }
        } catch (e: Exception) { return errJ("操作失败：" + (e.message ?: e.javaClass.simpleName)) }
        return errJ("未知请求")
    }

    /* ─────────────── 应用集 ─────────────── */
    private fun appList(ctx: Context): List<Item> {
        val pm = ctx.packageManager
        val out = ArrayList<Item>()
        try {
            for (ai in pm.getInstalledApplications(0)) {
                if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0) continue
                val f = File(ai.sourceDir)
                out.add(Item("app:" + ai.packageName, pm.getApplicationLabel(ai).toString(), if (f.exists()) f.length() else 0,
                    if (f.exists()) f.lastModified() else 0, "application/vnd.android.package-archive"))
            }
        } catch (ignored: Exception) { }
        out.sortBy { it.name.lowercase() }
        return out
    }

    /* ─────────────── 分类与列表 ─────────────── */
    fun list(ctx: Context, cat: String): List<Item> {
        val raw = when (cat) {
            "fav" -> { val f = favs(); val all = ArrayList<Item>(); for (id in f) resolveItem(ctx, id)?.let { all.add(it) }; all.sortByDescending { it.ts }; all }
            "app" -> appListCached(ctx)
            else -> mediaList(ctx, cat)
        }
        val f = favs()
        for (it in raw) it.fav = f.contains(it.id)
        return raw
    }

    private fun resolveItem(ctx: Context, id: String): Item? {
        val cat = id.substringBefore(':')
        return when (cat) {
            "img", "vid", "aud", "shot", "fil" -> {
                val all = mediaList(ctx, if (cat == "fil") "doc" else cat)   // fil 的分类不唯一：逐类找太贵，走下面的直查
                directMediaItem(ctx, id) ?: all.firstOrNull { it.id == id }
            }
            "app" -> appListCached(ctx).firstOrNull { it.id == id }
            "path" -> fsFile(id)?.let { if (it.isFile) fsItem(it) else null }
            else -> null
        }
    }

    /** 按 ID 直查一条媒体记录（收藏列表用，避免全表扫描） */
    private fun directMediaItem(ctx: Context, id: String): Item? {
        val cat = id.substringBefore(':')
        val mid = id.substringAfter(':').toLongOrNull() ?: return null
        val uri = when (cat) {
            "img", "shot" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            "vid" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            "aud" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            "fil" -> MediaStore.Files.getContentUri("external")
            else -> return null
        }
        return try {
            ctx.contentResolver.query(ContentUris.withAppendedId(uri, mid), BASE_COLS, null, null, null)?.use { c ->
                if (!c.moveToFirst()) null
                else Item(id, c.getString(1) ?: "", if (c.isNull(2)) 0 else c.getLong(2), (if (c.isNull(3)) 0 else c.getLong(3)) * 1000, c.getString(4) ?: "")
            }
        } catch (e: Exception) { null }
    }

    fun count(ctx: Context, cat: String): Int = when (cat) {
        "fav" -> favs().size
        "app" -> appListCached(ctx).size
        "all" -> -2                                                                    // -2 = 目录模式（全部文件），无固定计数
        else -> mediaSpec(cat)?.let { mediaCount(ctx, it) } ?: 0
    }

    /** 分页取一页条目（已带收藏标记）+ 总数：媒体分类走 LIMIT/OFFSET，不再全表组装 */
    fun listPage(ctx: Context, cat: String, off: Int, lim: Int): Pair<List<Item>, Int> {
        val spec = mediaSpec(cat)
        if (spec != null) {
            val total = mediaCount(ctx, spec)
            var page = if (off < total) mediaPage(ctx, spec, off, lim) else emptyList()
            if (page.isEmpty() && total > 0 && off < total) {
                // 个别 OEM 的 MediaStore 拒绝带 LIMIT/OFFSET 的 sortOrder，分页会静默变空而计数正常
                // （对方界面就会显示「共 N 项」却一条都列不出来）——回退全量查询再切片。
                val all = mediaList(ctx, cat)
                page = all.subList(off.coerceIn(0, all.size), minOf(all.size, off + lim))
            }
            val f = favs()
            for (it in page) it.fav = f.contains(it.id)
            return Pair(page, total)
        }
        val all = list(ctx, cat)
        val o = off.coerceIn(0, all.size)
        return Pair(all.subList(o, minOf(all.size, o + lim)), all.size)
    }

    /* ─────────────── 内容读取 ─────────────── */
    private fun mediaUri(id: String): Uri? {
        val cat = id.substringBefore(':')
        val mid = id.substringAfter(':').toLongOrNull() ?: return null
        val base = when (cat) {
            "img", "shot" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            "vid" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            "aud" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            "fil" -> MediaStore.Files.getContentUri("external")
            else -> return null
        }
        return ContentUris.withAppendedId(base, mid)
    }

    fun openStream(ctx: Context, id: String): InputStream? {
        val cat = id.substringBefore(':')
        return try {
            when (cat) {
                "app" -> {
                    val ai = ctx.packageManager.getApplicationInfo(id.substringAfter(':'), 0)
                    FileInputStream(File(ai.sourceDir))
                }
                "path" -> fsFile(id)?.let { FileInputStream(it) }
                else -> mediaUri(id)?.let { ctx.contentResolver.openInputStream(it) }
            }
        } catch (e: Exception) { null }
    }

    fun thumb(ctx: Context, id: String): ByteArray? {
        val cat = id.substringBefore(':')
        val bmp: Bitmap? = try {
            when (cat) {
                "app" -> {
                    val d = ctx.packageManager.getApplicationIcon(id.substringAfter(':'))
                    val b = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888)
                    val cv = Canvas(b); d.setBounds(0, 0, 144, 144); d.draw(cv); b
                }
                "path" -> {
                    val f = fsFile(id)
                    if (f == null || !f.isFile) null
                    else {
                        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.name.substringAfterLast('.', "").lowercase()) ?: ""
                        if (!mime.startsWith("image/")) null
                        else {
                            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            android.graphics.BitmapFactory.decodeFile(f.path, opts)
                            var sample = 1
                            while (opts.outWidth / sample > 360 || opts.outHeight / sample > 360) sample *= 2
                            android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
                        }
                    }
                }
                else -> mediaUri(id)?.let { ctx.contentResolver.loadThumbnail(it, Size(360, 360), null) }
            }
        } catch (e: Exception) { null }
        if (bmp == null) return null
        return try {
            var q = 82
            var bytes: ByteArray
            do {
                val bos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, q, bos)
                bytes = bos.toByteArray(); q -= 18
            } while (bytes.size > 190_000 && q > 30)
            bytes
        } catch (e: Exception) { null }
    }

    /* ─────────────── 服务端 ─────────────── */
    private fun writePkt(out: OutputStream, type: Int, pts: Long, payload: ByteArray) {
        val b = P.newPkt(type, 0, pts, payload.size)
        System.arraycopy(payload, 0, b, P.HDR, payload.size)
        synchronized(out) { out.write(b); out.flush() }
    }
    private fun writeJson(out: OutputStream, obj: JSONObject) = writePkt(out, P.T_BROWSE_RES, 0, obj.toString().toByteArray(Charsets.UTF_8))

    @Volatile private var lastNoticeAt = 0L

    fun serve(se: Session) {
        thread(name = "browse-srv", isDaemon = true) {
            val ctx = Link.app
            try {
                if (System.currentTimeMillis() - lastNoticeAt > 600_000) {
                    lastNoticeAt = System.currentTimeMillis()
                    Notice.incoming("文件浏览", "「" + se.peerName + "」正在浏览本机文件（可在设置里关闭）")
                }
                val din = se.rawIn; val out = se.rawOut
                while (true) {
                    val pkt = readPkt(din)
                    if (pkt.type == P.T_PING) { writePkt(out, P.T_PONG, pkt.pts, ByteArray(0)); continue }
                    if (pkt.type != P.T_BROWSE_REQ) continue
                    val req = try { pkt.json() } catch (e: Exception) { continue }
                    if (!Link.prefs.getBoolean("browse_allow", true)) { writeJson(out, JSONObject().put("op", "err").put("msg", "对方已关闭文件浏览")); continue }
                    when (req.optString("op")) {
                        "cats" -> {
                            val arr = JSONArray()
                            for (c in MAIN_CATS + QUICK_CATS) arr.put(JSONObject().put("id", c).put("n", count(ctx, c)))
                            val resp = JSONObject().put("op", "cats").put("cats", arr)
                            if (!mediaGranted(ctx)) resp.put("noperm", true)   // 让对方界面直接说清「没授权所以是空的」
                            writeJson(out, resp)
                        }
                        "list" -> {
                            val cat = req.optString("cat")
                            val off = req.optInt("off", 0).coerceAtLeast(0)
                            val lim = req.optInt("lim", 60).coerceIn(1, 200)
                            val (page, total) = listPage(ctx, cat, off, lim)
                            val arr = JSONArray()
                            for (it in page) arr.put(JSONObject().put("id", it.id).put("name", it.name).put("size", it.size).put("ts", it.ts).put("mime", it.mime).put("fav", it.fav))
                            writeJson(out, JSONObject().put("op", "list").put("cat", cat).put("total", total).put("items", arr))
                        }
                        "dir" -> {
                            if (!fsAllowed()) { writeJson(out, JSONObject().put("op", "grantfs")); continue }
                            val rel = req.optString("path")
                            val r = dirList(rel)
                            if (r == null) { writeJson(out, JSONObject().put("op", "err").put("msg", "目录打不开")); continue }
                            val arr = JSONArray()
                            for (e in r.first) arr.put(e)
                            writeJson(out, JSONObject().put("op", "dir").put("path", r.second).put("entries", arr))
                        }
                        "thumb" -> {
                            val tid = req.optString("id")
                            val b = if (tid.startsWith("path:") && !fsAllowed()) null else thumb(ctx, tid)
                            if (b == null) writeJson(out, JSONObject().put("op", "nothumb")) else writePkt(out, P.T_BROWSE_BIN, 0, b)
                        }
                        "fav" -> {
                            setFav(req.optString("id"), req.optBoolean("on", false))
                            writeJson(out, JSONObject().put("op", "ok"))
                        }
                        "search" -> {
                            val q = req.optString("q").trim().lowercase()
                            val hits = ArrayList<Item>()
                            if (q.isNotEmpty()) {
                                for (c in listOf("img", "vid", "aud", "doc", "apk", "zip")) {
                                    for (it in mediaList(ctx, c)) if (it.name.lowercase().contains(q)) { hits.add(it); if (hits.size >= 200) break }
                                    if (hits.size >= 200) break
                                }
                                val f = favs(); for (it in hits) it.fav = f.contains(it.id)
                            }
                            val arr = JSONArray()
                            for (it in hits) arr.put(JSONObject().put("id", it.id).put("name", it.name).put("size", it.size).put("ts", it.ts).put("mime", it.mime).put("fav", it.fav))
                            writeJson(out, JSONObject().put("op", "list").put("cat", "search").put("total", hits.size).put("items", arr))
                        }
                        "get" -> {
                            val id = req.optString("id")
                            if (id.startsWith("path:") && !fsAllowed()) { writeJson(out, JSONObject().put("op", "err").put("msg", "对方未开启所有文件访问")); continue }
                            val item = resolveItem(ctx, id)
                            val ins = openStream(ctx, id)
                            if (item == null || ins == null) { writeJson(out, JSONObject().put("op", "err").put("msg", "文件读不到（可能已被删除）")); continue }
                            writeJson(out, JSONObject().put("op", "file").put("name", item.name).put("size", item.size).put("mime", item.mime))
                            ins.use { s ->
                                val buf = ByteArray(256 * 1024)
                                while (true) {
                                    val n = s.read(buf)
                                    if (n < 0) break
                                    if (n > 0) writePkt(out, P.T_BROWSE_BIN, 0, if (n == buf.size) buf.copyOf() else buf.copyOf(n))
                                }
                            }
                            writeJson(out, JSONObject().put("op", "done"))
                        }
                        "del", "rename", "mkdir" -> {
                            if (!Link.prefs.getBoolean("browse_write", true)) { writeJson(out, errJ("对方关闭了文件管理（删除 / 改名 / 新建）")); continue }
                            writeJson(out, writeOp(ctx, req))
                        }
                        else -> writeJson(out, JSONObject().put("op", "err").put("msg", "未知请求"))
                    }
                }
            } catch (ignored: Exception) {
            } finally {
                try { se.close("浏览结束") } catch (ignored: Exception) { }
            }
        }
    }

    /* ─────────────── 客户端（本机浏览对方） ─────────────── */
    class Client(private val se: Session) {
        private val din = se.rawIn
        private val out = se.rawOut
        private val lock = Object()
        private val queue = java.util.concurrent.LinkedBlockingQueue<Pkt>()

        init {
            thread(name = "browse-cli", isDaemon = true) {
                try {
                    while (true) {
                        val pkt = readPkt(din)
                        if (pkt.type == P.T_PING) { writePkt(out, P.T_PONG, pkt.pts, ByteArray(0)); continue }
                        queue.offer(pkt)
                    }
                } catch (ignored: Exception) { }
            }
        }

        /** 发一个请求，等一个响应包（缩略图的响应是 BIN，其余是 RES JSON） */
        fun request(req: JSONObject, timeoutMs: Long = 20000): Pkt? {
            synchronized(lock) {
                writePkt(out, P.T_BROWSE_REQ, 0, req.toString().toByteArray(Charsets.UTF_8))
                val r = try { queue.poll(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: InterruptedException) { null }
                if (r == null) { while (queue.poll() != null) { } }   // 超时后把迟到响应排掉，别让它串进下一个请求（弱网偶发「连上了却刷不出」）
                return r
            }
        }

        @Volatile var noPerm = false
        fun cats(): JSONArray? = request(JSONObject().put("op", "cats"))?.let { try { val j = it.json(); noPerm = j.optBoolean("noperm", false); j.optJSONArray("cats") } catch (e: Exception) { null } }
        fun list(cat: String, off: Int, lim: Int): JSONObject? = request(JSONObject().put("op", "list").put("cat", cat).put("off", off).put("lim", lim))?.let { try { it.json() } catch (e: Exception) { null } }
        fun thumb(id: String): ByteArray? {
            val p = request(JSONObject().put("op", "thumb").put("id", id), 15000) ?: return null
            return if (p.type == P.T_BROWSE_BIN) p.payload else null
        }
        fun fav(id: String, on: Boolean) { request(JSONObject().put("op", "fav").put("id", id).put("on", on), 8000) }
        fun search(q: String): JSONObject? = request(JSONObject().put("op", "search").put("q", q), 30000)?.let { try { it.json() } catch (e: Exception) { null } }
        fun dir(path: String): JSONObject? = request(JSONObject().put("op", "dir").put("path", path), 20000)?.let { try { it.json() } catch (e: Exception) { null } }
        fun del(id: String, path: String): JSONObject? = request(JSONObject().put("op", "del").put("id", id).put("path", path), 15000)?.let { try { it.json() } catch (e: Exception) { null } }
        fun rename(id: String, path: String, name: String): JSONObject? = request(JSONObject().put("op", "rename").put("id", id).put("path", path).put("name", name), 15000)?.let { try { it.json() } catch (e: Exception) { null } }
        fun mkdir(path: String, name: String): JSONObject? = request(JSONObject().put("op", "mkdir").put("path", path).put("name", name), 15000)?.let { try { it.json() } catch (e: Exception) { null } }

        /** 下载一个文件到 dest；onProgress(已收字节, 总字节)。返回是否成功 */
        fun get(id: String, dest: java.io.File, onProgress: (Long, Long) -> Unit): Boolean {
            synchronized(lock) {
                writePkt(out, P.T_BROWSE_REQ, 0, JSONObject().put("op", "get").put("id", id).toString().toByteArray(Charsets.UTF_8))
                val head = try { queue.poll(20, java.util.concurrent.TimeUnit.SECONDS) } catch (e: InterruptedException) { null } ?: return false
                val hj = try { head.json() } catch (e: Exception) { return false }
                if (hj.optString("op") != "file") return false
                val total = hj.optLong("size", 0)
                var gotBytes = 0L
                var ok = false
                try {
                    dest.outputStream().use { fos ->
                        while (true) {
                            val p = queue.poll(60, java.util.concurrent.TimeUnit.SECONDS) ?: break
                            if (p.type == P.T_BROWSE_BIN) { fos.write(p.payload); gotBytes += p.payload.size; onProgress(gotBytes, total) }
                            else if (p.type == P.T_BROWSE_RES) {
                                val j = try { p.json() } catch (e: Exception) { null }
                                if (j != null && j.optString("op") == "done") { ok = true; break }
                                if (j != null && j.optString("op") == "err") break
                            }
                        }
                    }
                } catch (ignored: Exception) { }
                if (!ok) try { dest.delete() } catch (ignored: Exception) { }
                return ok
            }
        }

        fun close() { try { se.close("浏览关闭") } catch (ignored: Exception) { } }
    }
}
