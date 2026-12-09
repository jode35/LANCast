package com.lancast.app

import android.app.Activity
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 文件浏览页：界面严格照用户指定的文件管理器首页（浅灰底、白色大圆角卡、彩色分类格、快捷访问一排）。
 * 打开某个已配对设备 → 分类首页（图片/视频/音频/文档/安装包/压缩包/收藏 + 快捷访问：截屏/应用集）
 * → 条目列表（图片类是缩略图墙，其余是行）→ 图片可预览，任意文件可下载到本机「下载/瞬流」。
 */
class BrowsePage(private val act: Activity, private val onExit: () -> Unit) {
    data class BItem(val id: String, val name: String, val size: Long, val ts: Long, val mime: String, var fav: Boolean)

    companion object {
        val BG = Color.parseColor("#F2F3F6")
        val INK = Color.parseColor("#1D2129")
        val SUB = Color.parseColor("#9AA0A6")
        val MAIN = listOf(
            arrayOf("img", "图片", "#4E9AF1", "image"),
            arrayOf("vid", "视频", "#E85D68", "play"),
            arrayOf("aud", "音频", "#3A3F4A", "music"),
            arrayOf("doc", "文档", "#F2C230", "file"),
            arrayOf("apk", "安装包", "#57B25E", "android"),
            arrayOf("zip", "压缩包", "#F0B429", "zip"),
            arrayOf("fav", "收藏", "#4E9AF1", "star"), arrayOf("all", "全部文件", "#2FA8A0", "folder")
        )
        val QUICK = listOf(
            arrayOf("shot", "截屏", "#4E7FE0", "crop"),
            arrayOf("app", "应用集", "#4E7FE0", "grid")
        )
        fun catLabel(id: String): String = (MAIN + QUICK).firstOrNull { it[0] == id }?.get(1) ?: id
        fun iconForItem(it: BItem): String = when {
            it.mime.startsWith("image/") -> "image"
            it.mime.startsWith("video/") -> "play"
            it.mime.startsWith("audio/") -> "music"
            it.id.startsWith("app:") -> "android"
            else -> "file"
        }
        fun colorForItem(it: BItem): Int = when {
            it.mime.startsWith("image/") -> Color.parseColor("#4E9AF1")
            it.mime.startsWith("video/") -> Color.parseColor("#E85D68")
            it.mime.startsWith("audio/") -> Color.parseColor("#3A3F4A")
            it.id.startsWith("app:") -> Color.parseColor("#57B25E")
            it.name.lowercase().endsWith(".zip") || it.name.lowercase().endsWith(".rar") || it.name.lowercase().endsWith(".7z") -> Color.parseColor("#F0B429")
            else -> Color.parseColor("#F2C230")
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private fun px(dp: Int): Int = (dp * act.resources.displayMetrics.density).toInt()
    private fun shape(color: Int, radiusDp: Float): GradientDrawable = GradientDrawable().apply { setColor(color); cornerRadius = px(radiusDp.toInt()).toFloat() }
    private fun ll(w: Int, h: Int, top: Int = 0): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h).apply { topMargin = px(top) }
    private fun txt(s: String, sp: Float, color: Int, bold: Boolean = false): TextView = TextView(act).apply {
        text = s; textSize = sp; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD; includeFontPadding = false
    }
    private fun icon(kind: String, color: Int, sw: Float = 1.9f): IconView = IconView(act, kind, color, false, sw)

    val view: FrameLayout
    private val content: LinearLayout
    private val statusTv: TextView
    private val searchEt: EditText
    private val previewBox: FrameLayout
    private val previewImg: ImageView
    private val previewVid: VideoView
    private var pvItem: BItem? = null

    private var client: Browse.Client? = null
    private var peer: Paired? = null
    private var cat: String? = null
    private var dirPath = ""
    private val items = ArrayList<BItem>()
    private var total = 0
    private var counts = HashMap<String, Int>()
    private val thumbCache = HashMap<String, Bitmap>()
    @Volatile private var gen = 0

    init {
        view = FrameLayout(act).apply { setBackgroundColor(BG); visibility = View.GONE }
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        // 顶栏：白色圆形返回键 + 灰色胶囊搜索框（照图）
        val top = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(px(16), px(14), px(16), px(4)) }
        val back = FrameLayout(act).apply { background = shape(Color.WHITE, 20f); isClickable = true }
        back.addView(icon("back", INK, 2.1f), FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
        back.setOnClickListener { handleBack() }
        top.addView(back, LinearLayout.LayoutParams(px(40), px(40)))
        val pill = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = shape(Color.parseColor("#E9EBEE"), 22f); setPadding(px(14), 0, px(10), 0)
        }
        pill.addView(icon("search", SUB, 2f), LinearLayout.LayoutParams(px(19), px(19)))
        searchEt = EditText(act).apply {
            hint = "搜索"; textSize = 16f; setTextColor(INK); setHintTextColor(SUB)
            background = null; isSingleLine = true; imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(px(8), 0, 0, 0)
        }
        pill.addView(searchEt, LinearLayout.LayoutParams(0, px(44), 1f))
        top.addView(pill, LinearLayout.LayoutParams(0, px(44), 1f).apply { leftMargin = px(10) })
        col.addView(top)
        statusTv = txt("", 12.5f, SUB).apply { setPadding(px(20), px(6), px(20), 0) }
        col.addView(statusTv)
        val sv = ScrollView(act).apply { isFillViewport = true }
        content = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(10), px(16), px(24)) }
        sv.addView(content)
        col.addView(sv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        view.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // 图片预览层
        previewBox = FrameLayout(act).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE }
        previewImg = ImageView(act).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        previewBox.addView(previewImg, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        previewVid = VideoView(act).apply { visibility = View.GONE }
        previewBox.addView(previewVid, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val pvBar = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#66000000")); setPadding(px(12), px(10), px(12), px(10))
        }
        val pvDl = txt("下载", 15f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; isClickable = true
            background = shape(Color.parseColor("#2FA8A0"), 20f)
            setPadding(px(24), px(9), px(24), px(9))
            setOnClickListener { _ -> val t = pvItem; hidePreview(); if (t != null) download(t) }
        }
        val pvClose = txt("关闭", 15f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER; isClickable = true
            background = shape(Color.parseColor("#44FFFFFF"), 20f)
            setPadding(px(24), px(9), px(24), px(9))
            setOnClickListener { _ -> hidePreview() }
        }
        pvBar.addView(pvDl)
        pvBar.addView(pvClose, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = px(12) })
        previewBox.addView(pvBar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        view.addView(previewBox, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        searchEt.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) { doSearch(searchEt.text.toString().trim()); true } else false
        }
        searchEt.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                if (cat != null && cat != "search" && cat != "dir") filterCurrent(s?.toString()?.trim() ?: "")
            }
        })
    }

    fun open(p: Paired) {
        peer = p; cat = null; items.clear(); counts.clear(); thumbCache.clear(); gen++
        view.visibility = View.VISIBLE
        statusTv.text = "正在连接「" + p.name + "」…"
        content.removeAllViews()
        thread {
            try {
                val live = Link.peers[p.id]
                val se = Session.connect(live?.ip ?: p.ip, live?.port ?: p.port, p.pin, "browse", Link.name)
                val cl = Browse.Client(se)
                client = cl
                val cats = cl.cats()
                ui.post {
                    statusTv.text = "正在浏览「" + p.name + "」的文件"
                    if (cats != null) {
                        for (i in 0 until cats.length()) { val o = cats.optJSONObject(i) ?: continue; counts[o.optString("id")] = o.optInt("n", 0) }
                    }
                    renderHome()
                }
            } catch (e: Exception) {
                ui.post { statusTv.text = "连接失败：" + (e.message ?: "") }
            }
        }
    }

    private fun hidePreview() {
        if (previewVid.visibility == View.VISIBLE) { try { previewVid.stopPlayback() } catch (ignored: Exception) { }; previewVid.visibility = View.GONE }
        previewBox.visibility = View.GONE
    }

    fun close() {
        gen++
        client?.close(); client = null
        view.visibility = View.GONE
        hidePreview()
    }

    fun handleBack() {
        if (previewBox.visibility == View.VISIBLE) { hidePreview(); return }
        if (cat == "dir") {
            if (dirPath.isEmpty()) { cat = null; items.clear(); renderHome() } else openDir(dirPath.substringBeforeLast('/', ""))
            return
        }
        if (cat != null) { cat = null; items.clear(); renderHome(); return }
        close(); onExit()
    }

    /* ─────────────── 分类首页（照图） ─────────────── */
    private fun renderHome() {
        content.removeAllViews()
        if (client?.noPerm == true) {
            content.addView(txt("对方手机还没给瞬流授权「照片和视频」，图片、视频、音频、文档这些分类都是空的。请在对方手机上打开：瞬流 → 设置 → 文件浏览 → 点「授权照片 / 视频 / 音频」，允许后重新打开这里。", 14f, Color.parseColor("#4A4F57")).apply { setLineSpacing(0f, 1.35f); setPadding(px(6), px(2), px(6), px(12)) })
        }
        val card1 = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL; background = shape(Color.WHITE, 26f)
            setPadding(px(10), px(20), px(10), px(16))
        }
        card1.addView(tileGrid(MAIN, true))
        content.addView(card1, ll(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val card2 = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL; background = shape(Color.WHITE, 26f)
            setPadding(px(10), px(18), px(10), px(16))
        }
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(px(10), 0, px(6), px(6)) }
        head.addView(txt("快捷访问", 17f, Color.parseColor("#4A4F57"), true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card2.addView(head)
        card2.addView(tileGrid(QUICK, false))
        content.addView(card2, ll(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 14))
    }

    private fun tileGrid(defs: List<Array<String>>, boxed: Boolean): View {
        val grid = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        var row: LinearLayout? = null
        for ((idx, d) in defs.withIndex()) {
            if (idx % 4 == 0) { row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }; grid.addView(row, ll(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, if (idx == 0) 0 else 14)) }
            val cell = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isClickable = true }
            if (boxed) {
                val box = FrameLayout(act).apply { background = shape(Color.parseColor(d[2]), 17f) }
                box.addView(icon(d[3], Color.WHITE, 2f), FrameLayout.LayoutParams(px(32), px(32), Gravity.CENTER))
                cell.addView(box, LinearLayout.LayoutParams(px(60), px(60)))
            } else {
                val box = FrameLayout(act)
                box.addView(icon(d[3], Color.parseColor(d[2]), 1.8f), FrameLayout.LayoutParams(px(38), px(38), Gravity.CENTER))
                cell.addView(box, LinearLayout.LayoutParams(px(60), px(52)))
            }
            cell.addView(txt(d[1], 16.5f, INK).apply { setPadding(0, px(8), 0, 0) })
            val n = counts[d[0]]
            cell.addView(txt(when { n == null -> ""; n == -2 -> "所有文件"; n < 0 -> "未授权"; else -> DecimalFormat("#,###").format(n) + " 项" }, 13.5f, SUB).apply { setPadding(0, px(3), 0, 0) })
            cell.setOnClickListener { if (d[0] == "all") openDir("") else openCat(d[0]) }
            row!!.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        val rem = defs.size % 4
        if (rem in 1..3) for (i in 0 until 4 - rem) row!!.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
        return grid
    }

    /* ─────────────── 文件管理（删除 / 改名 / 新建） ─────────────── */
    private fun msgOf(r: JSONObject?, fallback: String): String {
        val m = r?.optString("msg") ?: ""
        return if (m.isNotEmpty()) m else fallback
    }
    private fun refreshAfterWrite() {
        if (cat == "dir") openDir(dirPath)
        else if (cat != null && cat != "search") openCat(cat!!)
    }
    private fun doDelete(id: String, path: String, name: String) {
        val cl = client ?: return
        android.app.AlertDialog.Builder(act)
            .setTitle("删除").setMessage("确定删除「" + name + "」？\n删掉就找不回来了。")
            .setPositiveButton("删除") { _, _ ->
                thread {
                    val r = cl.del(id, path)
                    ui.post {
                        if (r != null && r.optString("op") == "ok") { Toast.makeText(act, "已删除：" + name, Toast.LENGTH_SHORT).show(); refreshAfterWrite() }
                        else Toast.makeText(act, msgOf(r, "删除失败"), Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("取消", null).show()
    }
    private fun doRename(id: String, path: String, name: String) {
        val cl = client ?: return
        val et = android.widget.EditText(act).apply { setText(name); setSelection(name.length) }
        val box = FrameLayout(act).apply { setPadding(px(20), px(8), px(20), 0) }
        box.addView(et, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        android.app.AlertDialog.Builder(act).setTitle("改名").setView(box)
            .setPositiveButton("改名") { _, _ ->
                val nn = et.text.toString().trim()
                if (nn.isEmpty() || nn == name) return@setPositiveButton
                thread {
                    val r = cl.rename(id, path, nn)
                    ui.post {
                        if (r != null && r.optString("op") == "ok") { Toast.makeText(act, "已改名", Toast.LENGTH_SHORT).show(); refreshAfterWrite() }
                        else Toast.makeText(act, msgOf(r, "改名失败"), Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("取消", null).show()
    }
    private fun smallAct(label: String, color: Int, onClick: () -> Unit): TextView =
        txt(label, 13f, color).apply { setPadding(px(10), px(6), px(10), px(6)); isClickable = true; setOnClickListener { onClick() } }

    /* ─────────────── 全部文件（目录模式） ─────────────── */
    private fun openDir(path: String) {
        val cl = client ?: return
        cat = "dir"; dirPath = path
        items.clear(); total = 0
        content.removeAllViews()
        content.addView(txt("全部文件" + if (path.isEmpty()) "" else " / $path", 19f, INK, true).apply { setPadding(px(4), px(2), 0, px(10)) })
        content.addView(txt("＋ 新建文件夹", 14.5f, Color.parseColor("#2F7CD6"), true).apply {
            setPadding(px(4), 0, 0, px(10)); isClickable = true
            setOnClickListener {
                val et = android.widget.EditText(act).apply { hint = "文件夹名字" }
                val box2 = FrameLayout(act).apply { setPadding(px(20), px(8), px(20), 0) }
                box2.addView(et, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
                android.app.AlertDialog.Builder(act).setTitle("新建文件夹").setView(box2)
                    .setPositiveButton("新建") { _, _ ->
                        val nn = et.text.toString().trim()
                        val cl2 = client
                        if (nn.isEmpty() || cl2 == null) return@setPositiveButton
                        val cur = dirPath
                        thread {
                            val r = cl2.mkdir(cur, nn)
                            ui.post {
                                if (r != null && r.optString("op") == "ok") { Toast.makeText(act, "已新建：" + nn, Toast.LENGTH_SHORT).show(); if (cat == "dir" && dirPath == cur) openDir(cur) }
                                else Toast.makeText(act, msgOf(r, "新建失败"), Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    .setNegativeButton("取消", null).show()
            }
        })
        statusTv.text = "正在读取目录…"
        thread {
            val r = cl.dir(path)
            ui.post {
                if (cat != "dir" || dirPath != path) return@post
                when {
                    r == null -> statusTv.text = "目录读取失败"
                    r.optString("op") == "grantfs" -> {
                        statusTv.text = ""
                        content.addView(txt("对方还没给瞬流开「所有文件访问」，暂时看不了全部文件。请在对方手机上打开：瞬流 → 设置 → 文件浏览 → 「开启所有文件访问」，在系统页面里允许。", 14.5f, Color.parseColor("#4A4F57")).apply { setLineSpacing(0f, 1.35f); setPadding(px(6), px(8), px(6), 0) })
                    }
                    r.optString("op") != "dir" -> statusTv.text = "目录读取失败"
                    else -> {
                        statusTv.text = if (path.isEmpty()) "全部文件 · 根目录" else "全部文件 / $path"
                        val arr = r.optJSONArray("entries") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            if (o.optBoolean("dir")) {
                                content.addView(dirRow(o.optString("name"), o.optString("path")), ll(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 8))
                            } else {
                                items.add(BItem(o.optString("id"), o.optString("name"), o.optLong("size"), o.optLong("ts"), o.optString("mime"), o.optBoolean("fav")))
                            }
                        }
                        if (items.isNotEmpty()) renderRows(items.toList())
                        if (arr.length() == 0) content.addView(txt("这个文件夹是空的", 14.5f, SUB).apply { setPadding(px(6), px(16), 0, 0) })
                    }
                }
            }
        }
    }

    private fun dirRow(name: String, path: String): View {
        val rowCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = shape(Color.WHITE, 16f); setPadding(px(12), px(10), px(8), px(10)); isClickable = true
        }
        val box = FrameLayout(act).apply { background = shape(Color.parseColor("#2FA8A0"), 11f) }
        box.addView(icon("folder", Color.WHITE, 2f), FrameLayout.LayoutParams(px(24), px(24), Gravity.CENTER))
        rowCard.addView(box, LinearLayout.LayoutParams(px(48), px(48)))
        rowCard.addView(txt(name, 15f, INK).apply { setPadding(px(12), 0, px(6), 0) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rowCard.addView(smallAct("改名", Color.parseColor("#2F7CD6")) { doRename("", path, name) })
        rowCard.addView(smallAct("删除", Color.parseColor("#C93A3A")) { doDelete("", path, name) })
        rowCard.addView(txt("›", 18f, SUB))
        rowCard.setOnClickListener { openDir(path) }
        return rowCard
    }

    /* ─────────────── 分类列表 ─────────────── */
    private fun openCat(c: String) {
        val cl = client ?: return
        cat = c; items.clear(); total = 0
        statusTv.text = "正在读取「" + (peer?.name ?: "") + "」的" + catLabel(c) + "…"
        content.removeAllViews()
        content.addView(txt(catLabel(c), 19f, INK, true).apply { setPadding(px(4), px(2), 0, px(10)) })
        thread {
            val res = cl.list(c, 0, 60)
            ui.post {
                if (cat != c) return@post
                if (res == null) { statusTv.text = "读取失败"; return@post }
                total = res.optInt("total", 0)
                appendItems(res)
                statusTv.text = "「" + (peer?.name ?: "") + "」的" + catLabel(c) + " · 共 " + total + " 项"
                renderItems()
            }
        }
    }

    private fun appendItems(res: JSONObject) {
        val arr = res.optJSONArray("items") ?: return
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            items.add(BItem(o.optString("id"), o.optString("name"), o.optLong("size"), o.optLong("ts"), o.optString("mime"), o.optBoolean("fav")))
        }
    }

    private fun doSearch(q: String) {
        val cl = client ?: return
        if (q.isEmpty()) { if (cat == "search") { cat = null; renderHome() }; return }
        cat = "search"; items.clear()
        content.removeAllViews()
        content.addView(txt("搜索「" + q + "」", 19f, INK, true).apply { setPadding(px(4), px(2), 0, px(10)) })
        statusTv.text = "正在搜索…"
        thread {
            val res = cl.search(q)
            ui.post {
                if (cat != "search") return@post
                if (res == null) { statusTv.text = "搜索失败"; return@post }
                total = res.optInt("total", 0)
                appendItems(res)
                statusTv.text = "找到 " + total + " 项"
                renderItems()
            }
        }
    }

    private fun filterCurrent(q: String) {
        // 分类内按名字过滤（只过滤已加载的条目）
        renderItems(q)
    }

    private fun renderItems(filter: String = "") {
        // 保留标题行，重建列表区
        while (content.childCount > 1) content.removeViewAt(1)
        val show = if (filter.isEmpty()) items else items.filter { it.name.lowercase().contains(filter.lowercase()) }
        if (show.isEmpty()) {
            content.addView(txt("这里还没有内容", 14.5f, SUB).apply { setPadding(px(6), px(16), 0, 0) })
            return
        }
        val gridMode = cat == "img" || cat == "shot" || cat == "app"
        if (gridMode) renderGrid(show) else renderRows(show)
        if (filter.isEmpty() && items.size < total && cat != "search") {
            val more = txt("加载更多（已显示 " + items.size + " / " + total + "）", 15f, Color.parseColor("#2F7CD6"), true).apply {
                gravity = Gravity.CENTER; setPadding(0, px(18), 0, px(10)); isClickable = true
            }
            more.setOnClickListener {
                val cl = client ?: return@setOnClickListener
                val c = cat ?: return@setOnClickListener
                val off = items.size
                thread {
                    val res = cl.list(c, off, 60)
                    ui.post { if (res != null && cat == c) { appendItems(res); renderItems() } }
                }
            }
            content.addView(more)
        }
    }

    private fun renderGrid(show: List<BItem>) {
        val cols = 3
        val cellW = (act.resources.displayMetrics.widthPixels - px(32) - px(16)) / cols
        var row: LinearLayout? = null
        for ((idx, it) in show.withIndex()) {
            if (idx % cols == 0) { row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }; content.addView(row, ll(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, if (idx == 0) 0 else 8)) }
            val cell = FrameLayout(act).apply { background = shape(Color.parseColor("#E4E8EE"), 12f); isClickable = true }
            val iv = ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            cell.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            val ph = icon(iconForItem(it), Color.WHITE, 2f)
            cell.addView(ph, FrameLayout.LayoutParams(px(30), px(30), Gravity.CENTER))
            val star = starView(it)
            cell.addView(star, FrameLayout.LayoutParams(px(30), px(30), Gravity.TOP or Gravity.END))
            val dlB = txt("↓", 16f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER; isClickable = true
                background = shape(Color.parseColor("#CC2FA8A0"), 15f)
                setOnClickListener { _ -> download(it) }
            }
            cell.addView(dlB, FrameLayout.LayoutParams(px(30), px(30), Gravity.BOTTOM or Gravity.END))
            loadThumb(it, iv, ph)
            cell.setOnClickListener { _ -> onItemClick(it) }
            cell.setOnLongClickListener { _ -> itemMenu(it); true }
            row!!.addView(cell, LinearLayout.LayoutParams(cellW, cellW).apply { if (idx % cols != 0) leftMargin = px(8) })
        }
    }

    private fun renderRows(show: List<BItem>) {
        for (it in show) {
            val rowCard = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = shape(Color.WHITE, 16f); setPadding(px(12), px(10), px(8), px(10)); isClickable = true
            }
            val box = FrameLayout(act).apply { background = shape(colorForItem(it), 11f) }
            val iv = ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            box.addView(iv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            val ph = icon(iconForItem(it), Color.WHITE, 2f)
            box.addView(ph, FrameLayout.LayoutParams(px(24), px(24), Gravity.CENTER))
            rowCard.addView(box, LinearLayout.LayoutParams(px(48), px(48)))
            loadThumb(it, iv, ph)
            val mid = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(px(12), 0, px(6), 0) }
            mid.addView(txt(it.name, 15f, INK).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
            mid.addView(txt(fmtSize(it.size) + " · " + fmtDate(it.ts), 12.5f, SUB).apply { setPadding(0, px(4), 0, 0) })
            rowCard.addView(mid, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            rowCard.addView(smallAct("下载", Color.parseColor("#2FA8A0")) { download(it) })
            rowCard.addView(smallAct("改名", Color.parseColor("#2F7CD6")) { doRename(it.id, "", it.name) })
            rowCard.addView(smallAct("删除", Color.parseColor("#C93A3A")) { doDelete(it.id, "", it.name) })
            rowCard.addView(starView(it), LinearLayout.LayoutParams(px(38), px(38)))
            rowCard.setOnClickListener { _ -> onItemClick(it) }
            content.addView(rowCard, ll(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 8))
        }
    }

    private fun starView(it: BItem): TextView {
        val s = txt(if (it.fav) "★" else "☆", 19f, if (it.fav) Color.parseColor("#F5A623") else Color.parseColor("#C4C9D1")).apply {
            gravity = Gravity.CENTER; isClickable = true
        }
        s.setOnClickListener { _ ->
            val cl = client ?: return@setOnClickListener
            it.fav = !it.fav
            s.text = if (it.fav) "★" else "☆"
            s.setTextColor(if (it.fav) Color.parseColor("#F5A623") else Color.parseColor("#C4C9D1"))
            thread { cl.fav(it.id, it.fav) }
            if (cat == "fav" && !it.fav) renderItems()
        }
        return s
    }

    private fun loadThumb(it: BItem, iv: ImageView, ph: View) {
        val cached = thumbCache[it.id]
        if (cached != null) { iv.setImageBitmap(cached); ph.visibility = View.GONE; return }
        val cl = client ?: return
        val g = gen
        thread {
            val bytes = cl.thumb(it.id) ?: return@thread
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@thread
            thumbCache[it.id] = bmp
            ui.post { if (g == gen) { iv.setImageBitmap(bmp); ph.visibility = View.GONE } }
        }
    }

    private fun onItemClick(it: BItem) {
        // 图片 / 视频：单击在线看原文件（无损）；其他文件不再一点就下载——弹菜单，下载走菜单或行内「下载」按钮
        if (it.mime.startsWith("image/") || it.mime.startsWith("video/") || it.id.startsWith("app:")) preview(it) else itemMenu(it)
    }

    private fun itemMenu(it: BItem) {
        android.app.AlertDialog.Builder(act).setTitle(it.name)
            .setItems(arrayOf("下载", "改名", "删除")) { _, w ->
                when (w) { 0 -> download(it); 1 -> doRename(it.id, "", it.name); 2 -> doDelete(it.id, "", it.name) }
            }.show()
    }

    private fun preview(it: BItem) {
        val cl = client ?: return
        statusTv.text = "正在加载预览…"
        thread {
            val tmp = File(act.cacheDir, "browse_preview_" + System.currentTimeMillis())
            val ok = cl.get(it.id, tmp) { _, _ -> }
            ui.post {
                statusTv.text = ""
                if (!ok || !tmp.exists()) { Toast.makeText(act, "预览加载失败", Toast.LENGTH_SHORT).show(); return@post }
                pvItem = it
                if (it.mime.startsWith("video/")) {
                    previewImg.visibility = View.GONE
                    previewVid.visibility = View.VISIBLE
                    previewBox.setOnClickListener(null)
                    val mc = MediaController(act)
                    mc.setAnchorView(previewVid)
                    previewVid.setMediaController(mc)
                    previewVid.setOnErrorListener { _, _, _ ->
                        Toast.makeText(act, "此视频格式无法在线播放，可用下载按钮下载后观看", Toast.LENGTH_LONG).show()
                        hidePreview(); true
                    }
                    previewVid.setVideoPath(tmp.absolutePath)
                    previewBox.visibility = View.VISIBLE
                    previewVid.start()
                    return@post
                }
                val bmp = decodeSampled(tmp, 1600)
                if (bmp == null) { Toast.makeText(act, "预览加载失败", Toast.LENGTH_SHORT).show(); return@post }
                previewVid.visibility = View.GONE
                previewImg.visibility = View.VISIBLE
                previewImg.setImageBitmap(bmp)
                previewBox.visibility = View.VISIBLE
                previewBox.setOnClickListener { hidePreview() }
                Toast.makeText(act, "点「下载」保存原图 · 点图片关闭预览", Toast.LENGTH_SHORT).show()
                previewImg.setOnLongClickListener { _ -> hidePreview(); download(it); true }
            }
        }
    }

    private fun download(it: BItem) {
        val cl = client ?: return
        Toast.makeText(act, "开始下载：" + it.name, Toast.LENGTH_SHORT).show()
        thread {
            val tmp = File(act.cacheDir, "browse_dl_" + System.currentTimeMillis())
            val ok = cl.get(it.id, tmp) { _, _ -> }
            var saved = false
            if (ok && tmp.exists()) {
                saved = saveToDownloads(tmp, if (it.id.startsWith("app:")) it.name + ".apk" else it.name, it.mime)
                try { tmp.delete() } catch (ignored: Exception) { }
            }
            ui.post { Toast.makeText(act, if (saved) "已保存到「下载/瞬流」：" + it.name else "下载失败：" + it.name, Toast.LENGTH_LONG).show() }
        }
    }

    private fun saveToDownloads(src: File, name: String, mime: String): Boolean {
        return try {
            val cv = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, if (mime.isEmpty()) "application/octet-stream" else mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/瞬流")
            }
            val uri = act.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return false
            act.contentResolver.openOutputStream(uri)?.use { out -> src.inputStream().use { it.copyTo(out) } } != null
        } catch (e: Exception) { false }
    }

    private fun decodeSampled(f: File, maxPx: Int): Bitmap? {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, opts)
            var sample = 1
            while (opts.outWidth / sample > maxPx || opts.outHeight / sample > maxPx) sample *= 2
            BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (e: Exception) { null }
    }

    private fun fmtSize(n: Long): String = when {
        n <= 0 -> "—"
        n < 1024 -> n.toString() + " B"
        n < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", n / 1024.0)
        n < 1024 * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", n / 1048576.0)
        else -> String.format(Locale.US, "%.2f GB", n / 1073741824.0)
    }
    private fun fmtDate(ts: Long): String = if (ts <= 0) "" else SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(ts))
}
