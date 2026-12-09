package com.lancast.app.browser


import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.webkit.*
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class BrowserActivity : Activity() {

    companion object {
        private const val REQ_FILE = 11
        private const val REQ_LIB = 12
        private const val MAX_TABS = 30   // 标签页上限
        private const val MAX_LIVE = 5    // 同时保留 WebView 的后台标签数，超出的释放掉
        private const val MAX_SNIFF = 60  // 每个标签最多记录多少个嗅探到的资源（有的页面会不停请求带 .mp4 / .m4a 的分片）
        private const val PAUSE_JS = "document.querySelectorAll('video,audio').forEach(function(m){m.pause()})"

        /** 电脑版的布局视口宽度（CSS 像素）。1280 能让 Bootstrap / Tailwind / MUI 的 xl 断点都按桌面布局走。 */
        private const val DESKTOP_WIDTH = 1280

        /**
         * 电脑版网站：把页面的 viewport 强制成桌面宽度。
         * 只改 UA 的话，响应式网页（大多数现代网站）依然按手机宽度排版，看起来和手机版一模一样；
         * 所以这里 ① 把 <meta name=viewport> 改成固定宽度（没有就新建，页面之后再改也会被改回来）
         * ② 让 navigator.platform / userAgentData.mobile 也表现为桌面。脚本可重复注入（幂等）。
         */
        private val DESKTOP_JS = """
            (function(){
              if (window.__shDesk) { window.__shDesk(); return; }
              var C = 'width=__W__,minimum-scale=0.1,maximum-scale=5,user-scalable=yes';
              var changes = 0;
              function fix() {
                try {
                  var h = document.head;
                  if (!h) return;
                  var ms = document.querySelectorAll('meta[name="viewport" i]');
                  if (!ms.length) {
                    var m = document.createElement('meta');
                    m.setAttribute('name', 'viewport');
                    m.setAttribute('content', C);
                    h.insertBefore(m, h.firstChild);
                    changes++;
                    return;
                  }
                  for (var i = 0; i < ms.length; i++) {
                    if (ms[i].getAttribute('content') !== C) {
                      if (changes > 300) return;
                      ms[i].setAttribute('content', C);
                      changes++;
                    }
                  }
                } catch (e) {}
              }
              window.__shDesk = fix;
              try { Object.defineProperty(Navigator.prototype, 'platform', { get: function() { return 'Linux x86_64'; }, configurable: true }); } catch (e) {}
              try { if (window.NavigatorUAData) Object.defineProperty(NavigatorUAData.prototype, 'mobile', { get: function() { return false; }, configurable: true }); } catch (e) {}
              try {
                var watching = false;
                var mo = new MutationObserver(function() { watch(); fix(); });
                var watch = function() {
                  if (watching || !document.head) return;
                  watching = true;
                  mo.observe(document.head, { childList: true, subtree: true, attributes: true, attributeFilter: ['content', 'name'] });
                };
                if (document.documentElement) mo.observe(document.documentElement, { childList: true });
                watch();
                document.addEventListener('DOMContentLoaded', function() { watch(); fix(); });
              } catch (e) {}
              fix();
            })();
        """.trimIndent().replace("__W__", DESKTOP_WIDTH.toString())
    }

    private val engines = linkedMapOf(
        "百度" to "https://www.baidu.com/s?wd=",
        "Google" to "https://www.google.com/search?q=",
        "Bing" to "https://www.bing.com/search?q=",
        "DuckDuckGo" to "https://duckduckgo.com/?q=",
        "搜狗" to "https://www.sogou.com/web?query=",
        "360" to "https://www.so.com/s?q=",
        "Yandex" to "https://yandex.com/search/?text=",
        "Brave" to "https://search.brave.com/search?q=",
        "Yahoo" to "https://search.yahoo.com/search?p="
    )
    // 嗅探规则：按 URL 扩展名识别媒体（思路同猫抓 / MediaGo）
    private val mediaRe = Regex("\\.(m3u8|mpd|mp4|flv|webm|mkv|mov|mp3|m4a|aac|ogg|f4v)$", RegexOption.IGNORE_CASE)
    // 这类文件名没有信息量（index.m3u8 之类），改用网页标题命名
    private val genericNameRe = Regex("(?i)^(index|playlist|master|main|video|media|stream|chunklist|manifest|prog_index|\\d+)$")
    private val urlRe = Regex("^([\\p{L}\\p{N}_-]+\\.)+\\p{L}[\\p{L}\\p{N}-]*(:\\d+)?(/\\S*)?$")
    private val hostRe = Regex("^(localhost|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?(/\\S*)?$")
    private val palette = listOf(
        0xFFE8F0FF.toInt() to 0xFF2F6BFF.toInt(),
        0xFFE3F5EA.toInt() to 0xFF1E9E57.toInt(),
        0xFFFDE8E7.toInt() to 0xFFD93025.toInt(),
        0xFFFFF1E0.toInt() to 0xFFF28B1C.toInt(),
        0xFFF0E8FF.toInt() to 0xFF7B4DFF.toInt(),
        0xFFE0F5F7.toInt() to 0xFF0E8CA0.toInt()
    )

    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            DownloadCenter.refresh()
            updateDownloadBtn()
            handler.postDelayed(this, 800)
        }
    }
    // 长按链接 / 图片时，WebView 通过它把链接地址回传
    private val hrefHandler = Handler(Looper.getMainLooper(), Handler.Callback { m ->
        val d = m.data
        showLinkMenu(d?.getString("url"), d?.getString("src"))
        true
    })

    private lateinit var webHolder: FrameLayout
    private lateinit var content: LinearLayout
    private lateinit var urlBar: EditText
    private lateinit var siteIcon: IconView
    private lateinit var actionBtn: FrameLayout
    private lateinit var progressBar: View
    private lateinit var bottomBar: LinearLayout
    private lateinit var backBtn: FrameLayout
    private lateinit var fwdBtn: FrameLayout
    private lateinit var tabCount: TextView
    private lateinit var dlBadge: TextView
    private lateinit var overlayPane: LinearLayout
    private lateinit var engineRow: LinearLayout
    private lateinit var homeScroll: ScrollView
    private lateinit var homeBody: LinearLayout
    private lateinit var suggestScroll: ScrollView
    private lateinit var suggestBox: LinearLayout
    private lateinit var findBar: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var findCount: TextView
    private lateinit var homeBtn: FrameLayout
    private lateinit var menu: SheetLayer      // 「更多」菜单
    private lateinit var actions: SheetLayer   // 链接操作 / 确认框
    private lateinit var sniff: SheetLayer     // 嗅探到的资源列表
    private lateinit var toastView: TextView
    private lateinit var root: FrameLayout
    private lateinit var ball: FloatingBall
    private lateinit var dlSheet: DownloadSheet
    private lateinit var sheetTitle: TextView
    private lateinit var sniffAdapter: SniffAdapter
    private lateinit var tabSwitcher: TabSwitcher
    private lateinit var errorPane: LinearLayout
    private lateinit var errorTitle: TextView
    private lateinit var errorMsg: TextView
    private lateinit var mobileUa: String
    private lateinit var desktopUa: String
    private val prefs by lazy { getSharedPreferences("browser_ui", Context.MODE_PRIVATE) }

    private var engine = "Bing"
    private var editing = false        // 地址栏正在输入
    private var settingText = false    // 程序在改地址栏文字，TextWatcher 要忽略
    private var fileCb: ValueCallback<Array<Uri>>? = null
    private val hideToast = Runnable {
        toastView.animate().alpha(0f).translationY(dp(8).toFloat()).setDuration(200)
            .withEndAction { toastView.visibility = View.GONE }.start()
    }
    // 网页内置播放器（<video>）的全屏画面
    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(Ui.CHROME))   // 启动时不闪白
        DownloadCenter.init(this)
        Store.init(this)
        Scripts.init(this)
        engine = prefs.getString("engine", null)?.takeIf { it in engines } ?: "Bing"

        mobileUa = WebSettings.getDefaultUserAgent(this).replace("; wv", "")
        // 跟 Chrome 的「桌面版网站」一致：Linux x86_64、没有 Mobile，也去掉 WebView 特有的 Version/4.0（网站靠它识别 WebView / 安卓）
        desktopUa = mobileUa
            .replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)")
            .replace(" Version/4.0", "")
            .replace(" Mobile Safari", " Safari")
        webHolder = FrameLayout(this)
        buildTopBar()
        buildOverlay()
        buildBottomBar()
        buildFindBar()
        buildErrorPane()

        val progressHolder = FrameLayout(this)
        progressBar = View(this).apply {
            // 靛青 → 紫的细渐变条，是整个界面里唯一"会动的色彩"
            // v17：进度条改主色纯色（旧版靛青→紫渐变是典型「AI 味」，删掉）
            background = GradientDrawable().apply { setColor(Ui.PRIMARY); cornerRadius = dp(2).toFloat() }
            pivotX = 0f
            scaleX = 0f
            visibility = View.GONE
        }
        progressHolder.addView(progressBar, FrameLayout.LayoutParams(-1, dp(3)))
        val webArea = FrameLayout(this).apply {
            addView(webHolder, FrameLayout.LayoutParams(-1, -1))
            addView(errorPane, FrameLayout.LayoutParams(-1, -1))
            addView(overlayPane, FrameLayout.LayoutParams(-1, -1))
            addView(progressHolder, FrameLayout.LayoutParams(-1, dp(3), Gravity.TOP))
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.CHROME)
            // 让它在启动时持有焦点，避免地址栏自动弹出键盘
            isFocusable = true
            isFocusableInTouchMode = true
            addView(topBarView())
            addView(webArea, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(findBar)
            addView(bottomBar)
        }

        buildSheets()
        buildSniffOverlay()
        // 外层 FrameLayout：悬浮球、底部面板、网页全屏画面都叠在网页之上
        root = FrameLayout(this).apply {
            addView(content, FrameLayout.LayoutParams(-1, -1))
            addView(tabSwitcher.layer, FrameLayout.LayoutParams(-1, -1))
            // 悬浮球的具体位置由它自己用 x / y 摆放（可拖动），这里只给尺寸并固定在左上角做原点
            addView(ball, FrameLayout.LayoutParams(ball.sizePx, ball.sizePx, Gravity.TOP or Gravity.LEFT))
            addView(sniff.layer, FrameLayout.LayoutParams(-1, -1))
            addView(menu.layer, FrameLayout.LayoutParams(-1, -1))
        }
        // 「下载此文件」面板叠在资源列表之上
        dlSheet = DownloadSheet(
            this, root, { ua }, { pageUrl }, { fileBase(it) }
        ) {
            hideSheet()
            updateDownloadBtn()
        }
        root.addView(dlSheet.layer, FrameLayout.LayoutParams(-1, -1))
        root.addView(actions.layer, FrameLayout.LayoutParams(-1, -1))
        toastView = TextView(this).apply {
            textSize = 13f
            typeface = Ui.MEDIUM
            setTextColor(Ui.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(11), dp(18), dp(11))
            background = roundRect(0xF2181B22.toInt(), dp(22).toFloat())
            elevation = dp(10).toFloat()
            visibility = View.GONE
        }
        root.addView(toastView, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(84)
        })
        setContentView(root)
        lightBars(Ui.CHROME)

        restoreTabs()
        updateDownloadBtn()
        // Android 13+：下载通知需要运行时授权（不授权也能下载，只是看不到通知）
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 100)
        }
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i?.action != Intent.ACTION_VIEW) return
        val u = i.dataString ?: return
        if (!u.startsWith("http", true)) return
        // 当前是空白起始页就直接用，否则在新标签页里打开
        if (cur.onHome && cur.web?.url == null) load(u) else openTab(u)
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
        if (curTab != null && onHome) buildHome()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
        CookieManager.getInstance().flush()
        saveTabs()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        for (t in tabs) destroyWeb(t)
        super.onDestroy()
    }

    // ---------- 标签页 ----------

    /** 一个标签页：自己的 WebView、嗅探到的资源、加载状态。WebView 在第一次切到它时才创建（恢复的标签不占内存）。 */
    private class Tab(val id: Long) {
        var web: WebView? = null
        var url: String? = null            // 最后已知的网址（没有 WebView 时用来恢复）
        var title: String = ""
        var favicon: Bitmap? = null
        var thumb: Bitmap? = null          // 切换器里的网页截图
        var onHome = true                  // 正在显示起始页
        var pending: String? = null        // 刚发起、还没开始加载的网址
        var loading = false
        var progress = 0
        var desktop = false
        var deskSent = false               // 本次加载是否已注入过电脑版视口脚本（进度到一定程度时补注入一次）
        var bypassCache = false            // 刚切换电脑版 / 手机版：这一次加载绕过缓存，加载完恢复
        var error: String? = null          // 主页面加载失败的原因
        var parentId = -1L                 // 从哪个标签打开的（返回时关掉自己、回到它）
        var lastUsed = 0L
        @Volatile var pageUrl: String? = null
        val items = mutableListOf<SniffItem>()
        val infoCache = HashMap<String, SniffItem>()
        val upgraded = HashMap<String, String>()   // 原始地址 -> 找到的更高画质地址
        val finderTried = HashSet<String>()
        var prober: MediaProbe? = null
        var finder: QualityFinder? = null
    }

    private val tabs = ArrayList<Tab>()
    private var curTab: Tab? = null
    private var nextTabId = 1L
    private val closedTabs = ArrayList<Pair<String, String>>()   // 最近关闭的（标题, 网址），新的在前

    private val cur: Tab get() = curTab!!
    private val web: WebView get() = cur.web!!
    // 注意：ListView.setAdapter() 会立刻调用 adapter.getCount()，而那时 curTab 还没初始化（restoreTabs 在后面），
    // 所以这里不能用 cur（curTab!!），否则一启动就 NullPointerException 闪退。
    private val noItems = ArrayList<SniffItem>()
    private val items: MutableList<SniffItem> get() = curTab?.items ?: noItems
    private val pageUrl: String? get() = cur.pageUrl
    private val ua: String get() = uaOf(cur)
    private var onHome: Boolean
        get() = cur.onHome
        set(v) { cur.onHome = v }
    private var pending: String?
        get() = cur.pending
        set(v) { cur.pending = v }
    private var loading: Boolean
        get() = cur.loading
        set(v) { cur.loading = v }
    private var desktop: Boolean
        get() = cur.desktop
        set(v) { cur.desktop = v }

    private fun uaOf(t: Tab): String = if (t.desktop) desktopUa else mobileUa

    /** 把标签的电脑版 / 手机版状态应用到它的 WebView 设置上。 */
    private fun applyUa(w: WebView, t: Tab) {
        w.settings.userAgentString = uaOf(t)
        w.settings.useWideViewPort = true
        w.settings.loadWithOverviewMode = t.desktop   // 电脑版：整页缩小到刚好一屏宽，可双指放大
    }

    /** 电脑版标签：注入桌面视口脚本（手机版什么也不做）。 */
    private fun injectDesktop(w: WebView?, t: Tab) {
        if (w == null || !t.desktop) return
        w.evaluateJavascript(DESKTOP_JS, null)
    }

    /** 用户脚本：按网址匹配后注入（只在主页面；加载失败页不注入）。同一个文档里每个脚本只会跑一次。 */
    private fun injectScripts(w: WebView?, t: Tab, url: String?, phase: Int) {
        if (w == null || url == null || t.error != null) return
        for (js in Scripts.injections(url, phase)) w.evaluateJavascript(js, null)
    }

    private fun hasParent(t: Tab): Boolean = t.parentId >= 0 && tabs.any { it.id == t.parentId }

    /** 标签当前的网址（只认 http/https），没有则返回空串。 */
    private fun tabUrl(t: Tab): String {
        val w = t.web?.url
        if (w != null && w.startsWith("http")) return w
        val u = t.url
        return if (u != null && u.startsWith("http")) u else ""
    }

    private fun ensureWeb(t: Tab): WebView {
        t.web?.let { return it }
        val w = createWebView(t)
        t.web = w
        val u = t.url
        if (!t.onHome && !u.isNullOrEmpty()) {
            t.pending = u
            t.loading = true
            w.loadUrl(u)
        }
        return w
    }

    /** 新建标签页；[url] 为空就是起始页。后台标签只记地址，切过去时才加载。 */
    private fun openTab(url: String? = null, background: Boolean = false, parent: Tab? = null): Tab? {
        if (tabs.size >= MAX_TABS) { toast("标签页太多了，请先关闭一些"); return null }
        val t = Tab(nextTabId++)
        t.parentId = parent?.id ?: -1L
        t.desktop = parent?.desktop ?: false   // 从电脑版页面打开的新标签沿用电脑版
        if (!url.isNullOrEmpty()) {
            t.onHome = false
            t.url = url
            t.pending = url
        }
        val at = if (parent != null && parent in tabs) tabs.indexOf(parent) + 1 else tabs.size
        tabs.add(at, t)
        if (background) { updateTabCount(); saveTabs() } else selectTab(t)
        return t
    }

    private fun selectTab(t: Tab) {
        val old = curTab
        if (old != null && old !== t) {
            captureThumb(old)
            old.web?.let { it.evaluateJavascript(PAUSE_JS, null); it.onPause() }
        }
        closeFind()
        curTab = t
        t.lastUsed = System.currentTimeMillis()
        val w = ensureWeb(t)
        if (w.parent !== webHolder) {
            webHolder.removeAllViews()
            webHolder.addView(w, FrameLayout.LayoutParams(-1, -1))
        }
        w.onResume()
        trimTabs()
        stopEditing()
        if (t.onHome) {
            buildHome()
            homeScroll.scrollTo(0, 0)
        }
        applyOverlay("")
        refreshErrorView()
        if (t.loading) showProgress(t.progress) else hideProgress()
        refreshSniff()
        updateChrome()
        updateTabCount()
        saveTabs()
    }

    private fun closeTab(t: Tab) {
        val idx = tabs.indexOf(t)
        if (idx < 0) return
        val u = tabUrl(t)
        if (!t.onHome && u.isNotEmpty()) {
            closedTabs.add(0, Pair(t.title, u))
            while (closedTabs.size > 10) closedTabs.removeAt(closedTabs.size - 1)
        }
        val wasCur = t === curTab
        tabs.removeAt(idx)
        if (wasCur) {
            webHolder.removeAllViews()
            curTab = null
        }
        destroyWeb(t)
        when {
            tabs.isEmpty() -> selectTab(Tab(nextTabId++).also { tabs.add(it) })   // 关掉最后一个：换成新的起始页
            wasCur -> selectTab(tabs.firstOrNull { it.id == t.parentId } ?: tabs[minOf(idx, tabs.size - 1)])
            else -> { updateTabCount(); saveTabs() }
        }
    }

    private fun confirmCloseAll() {
        actions.showConfirm("关闭所有标签页", "将关闭全部 ${tabs.size} 个标签页。", "全部关闭", true) { closeAllTabs() }
    }

    private fun closeAllTabs() {
        for (t in tabs) destroyWeb(t)
        tabs.clear()
        webHolder.removeAllViews()
        curTab = null
        selectTab(Tab(nextTabId++).also { tabs.add(it) })
        if (tabSwitcher.isShowing) tabSwitcher.render(tabCards())
    }

    private fun reopenClosedTab() {
        if (closedTabs.isEmpty()) return
        val e = closedTabs.removeAt(0)
        openTab(e.second)?.title = e.first
    }

    private fun destroyWeb(t: Tab) {
        val w = t.web ?: return
        t.web = null
        (w.parent as? ViewGroup)?.removeView(w)
        w.stopLoading()
        w.destroy()
    }

    /** 后台 WebView 太多时，把最久没用的释放掉（只留网址，切回去时重新加载）。 */
    private fun trimTabs() {
        val live = tabs.filter { it.web != null && it !== curTab }
        if (live.size < MAX_LIVE) return
        val victim = live.minByOrNull { it.lastUsed } ?: return
        val u = tabUrl(victim)
        victim.url = if (u.isEmpty()) null else u
        victim.items.clear()
        victim.loading = false
        destroyWeb(victim)
    }

    /** 给切换器截一张网页缩略图（只截最上面的一屏，宽 400px）。 */
    private fun captureThumb(t: Tab) {
        val w = t.web
        if (w == null || t.onHome || w.width <= 0 || w.height <= 0) { t.thumb = null; return }
        try {
            val scale = 400f / w.width
            val h = minOf(w.height.toFloat(), w.width * 1.35f) * scale
            val bmp = Bitmap.createBitmap(400, maxOf(1, h.toInt()), Bitmap.Config.RGB_565)
            val c = Canvas(bmp)
            c.drawColor(Ui.WHITE)
            c.scale(scale, scale)
            w.draw(c)
            t.thumb = bmp
        } catch (e: Throwable) {
            t.thumb = null
        }
    }

    private fun tabCards(): List<TabCard> = tabs.map { t ->
        val u = if (t.onHome) "" else tabUrl(t)
        TabCard(t.id, if (t.onHome) "" else t.title, display(u), t.thumb, t.favicon, u.isEmpty(), t === curTab)
    }

    private fun showSwitcher() {
        if (customView != null || tabSwitcher.isShowing) return
        stopEditing()
        closeFind()
        captureThumb(cur)
        tabSwitcher.show(tabCards())
    }

    private fun updateTabCount() {
        if (::tabCount.isInitialized) tabCount.text = tabs.size.toString()
    }

    /** 记住打开着的标签页（网址 + 标题 + 当前是第几个），下次启动时恢复。 */
    private fun saveTabs() {
        val c = curTab ?: return
        try {
            val a = JSONArray()
            for (t in tabs) {
                a.put(JSONObject().put("u", if (t.onHome) "" else tabUrl(t)).put("t", if (t.onHome) "" else t.title).put("d", t.desktop))
            }
            prefs.edit().putString("tabs", a.toString()).putInt("tab_cur", tabs.indexOf(c)).apply()
        } catch (e: Exception) {
        }
    }

    private fun restoreTabs() {
        try {
            val a = JSONArray(prefs.getString("tabs", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val t = Tab(nextTabId++)
                val u = o.optString("u")
                t.desktop = o.optBoolean("d", false)
                if (u.startsWith("http")) {
                    t.onHome = false
                    t.url = u
                    t.title = o.optString("t")
                }
                tabs.add(t)
            }
        } catch (e: Exception) {
            tabs.clear()
        }
        if (tabs.isEmpty()) tabs.add(Tab(nextTabId++))
        selectTab(tabs[prefs.getInt("tab_cur", 0).coerceIn(0, tabs.size - 1)])
    }

    // ---------- 加载失败页 ----------

    private fun buildErrorPane() {
        errorTitle = TextView(this).apply {
            text = "无法访问此网站"
            textSize = 18f
            typeface = Ui.MEDIUM
            setTextColor(Ui.TEXT)
            gravity = Gravity.CENTER
        }
        errorMsg = TextView(this).apply {
            textSize = 13f
            setTextColor(Ui.TEXT_SUB)
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        errorPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Ui.CHROME)
            setPadding(dp(32), 0, dp(32), dp(40))
            isClickable = true   // 不让触摸穿透到下面的网页
            visibility = View.GONE
            addView(IconView(this@BrowserActivity, IconView.Kind.WARN, Ui.ICON_DIM), LinearLayout.LayoutParams(dp(56), dp(56)))
            addView(errorTitle, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(20) })
            addView(errorMsg, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
            addView(pill("重新加载", Ui.WHITE, Ui.PRIMARY) { retryLoad() }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(24) })
        }
    }

    private fun refreshErrorView() {
        if (!::errorPane.isInitialized) return
        val t = curTab
        val msg = t?.error
        if (t == null || msg == null || t.onHome) {
            errorPane.visibility = View.GONE
            return
        }
        val host = display(tabUrl(t))
        errorMsg.text = if (host.isEmpty()) msg else "$host\n$msg"
        errorPane.visibility = View.VISIBLE
    }

    private fun retryLoad() {
        val t = cur
        t.error = null
        refreshErrorView()
        val u = tabUrl(t)
        if (web.url != null) web.reload() else if (u.isNotEmpty()) web.loadUrl(u)
    }

    private fun errorText(code: Int, desc: String?): String = when (code) {
        WebViewClient.ERROR_HOST_LOOKUP -> "找不到服务器，请检查网址是否正确，或确认网络已连接。"
        WebViewClient.ERROR_CONNECT, WebViewClient.ERROR_IO -> "无法连接到服务器，请检查网络后重试。"
        WebViewClient.ERROR_TIMEOUT -> "连接超时，请稍后重试。"
        WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> "无法建立安全连接，网站证书可能有问题。"
        else -> "页面无法打开" + (if (desc.isNullOrEmpty()) "。" else "（$desc）")
    }

    // ---------- WebView ----------

    private fun createWebView(tab: Tab): WebView {
        return WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            settings.useWideViewPort = true
            settings.setSupportZoom(true)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.mediaPlaybackRequiresUserGesture = true
            settings.setSupportMultipleWindows(true)          // target=_blank / window.open → 新标签页
            settings.javaScriptCanOpenWindowsAutomatically = true
            applyUa(this, tab)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    tab.pageUrl = url
                    if (url != null) tab.url = url
                    tab.pending = null
                    tab.loading = true
                    tab.error = null
                    tab.favicon = null
                    tab.deskSent = false
                    injectDesktop(view, tab)
                    injectScripts(view, tab, url, Scripts.START)
                    tab.items.clear()
                    if (tab.infoCache.size > 40) tab.infoCache.clear()
                    if (tab === curTab) {
                        hideCustomView()
                        closeFind()
                        refreshErrorView()
                        refreshSniff()
                        updateChrome()
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    tab.loading = false
                    injectDesktop(view, tab)
                    injectScripts(view, tab, url, Scripts.END)
                    if (tab.bypassCache) {
                        tab.bypassCache = false
                        view?.settings?.let { it.cacheMode = WebSettings.LOAD_DEFAULT }
                    }
                    if (url != null && url != "about:blank") {
                        tab.url = url
                        if (tab.error == null) Store.addHistory(view?.title ?: "", url)
                    }
                    if (tab === curTab) updateChrome()
                    saveTabs()
                }

                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    if (url != null) {
                        tab.pageUrl = url
                        tab.url = url
                    }
                    if (tab === curTab) updateChrome()
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    if (request?.isForMainFrame != true) return
                    val desc = error?.description?.toString()
                    if (desc != null && desc.contains("ERR_ABORTED")) return
                    tab.error = errorText(error?.errorCode ?: 0, desc)
                    if (tab === curTab) refreshErrorView()
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url ?: return false
                    val scheme = u.scheme?.lowercase() ?: return false
                    if (scheme == "http" || scheme == "https" || scheme == "about" || scheme == "data" || scheme == "blob") return false
                    // 电话 / 邮件 / 短信 / 地图交给系统；其它自定义协议（打开 App 的跳转）一律拦下，避免被网页拉起别的应用
                    if (scheme == "tel" || scheme == "mailto" || scheme == "sms" || scheme == "geo") {
                        try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: ActivityNotFoundException) { }
                    }
                    return true
                }

                // WebView 的渲染进程崩溃 / 被系统因内存不足回收：不重写这个回调（或返回 false）会让整个应用一起被杀掉。
                // 这里只丢掉出事的那个 WebView；当前标签立刻按原网址重新加载，后台标签等切回去时再按 url 重建。
                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                    this@BrowserActivity.handler.post {       // 必须带 this@：这里的隐式 handler 会先解析成 WebView.getHandler()
                        val t = tabs.firstOrNull { it.web === view } ?: return@post
                        val u = tabUrl(t)
                        t.url = if (u.isEmpty()) null else u
                        t.loading = false
                        t.error = null
                        t.items.clear()
                        val wasCur = t === curTab
                        destroyWeb(t)
                        if (wasCur) {
                            curTab = null
                            selectTab(t)
                            toast(if (detail?.didCrash() == true) "网页崩溃了，已重新加载" else "内存不足，网页已被系统回收，正在重新加载")
                        }
                    }
                    return true
                }

                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    if (mediaRe.containsMatchIn(uri.path ?: "")) {
                        val u = uri.toString()
                        runOnUiThread { addSniff(tab, u) }
                    }
                    return null // 不拦截，正常加载
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    tab.loading = newProgress < 100
                    tab.progress = newProgress
                    // 页面开始解析后补注入一次，让桌面视口尽早生效，减少先按手机宽度排版再跳变
                    if (tab.desktop && !tab.deskSent && newProgress >= 25) {
                        tab.deskSent = true
                        injectDesktop(view, tab)
                    }
                    if (tab === curTab) {
                        showProgress(newProgress)
                        updateActionIcon()
                    }
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    tab.title = title ?: ""
                }

                override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
                    tab.favicon = icon
                }

                // 网页里 target=_blank / window.open：在新标签页里打开（没有用户操作的弹窗一律拦截）
                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                    val msg = resultMsg ?: return false
                    val transport = msg.obj as? WebView.WebViewTransport ?: return false
                    if (!isUserGesture) return false
                    if (tabs.size >= MAX_TABS) { toast("标签页太多了，请先关闭一些"); return false }
                    val child = Tab(nextTabId++)
                    child.parentId = tab.id
                    child.onHome = false
                    child.desktop = tab.desktop   // 网页弹出的窗口沿用电脑版（先设置再建 WebView，UA 才对）
                    child.web = createWebView(child)
                    val at = tabs.indexOf(tab) + 1
                    tabs.add(if (at > 0) at else tabs.size, child)
                    transport.webView = child.web
                    msg.sendToTarget()
                    selectTab(child)
                    return true
                }

                override fun onCloseWindow(window: WebView?) {
                    val t = tabs.firstOrNull { it.web === window } ?: return
                    if (t.parentId < 0) return   // 只允许关掉由网页打开的窗口
                    this@BrowserActivity.handler.post { closeTab(t) }
                }

                // 没有这个回调时，网页播放器的全屏按钮点了没反应
                override fun onShowCustomView(view: View?, callback: WebChromeClient.CustomViewCallback?) {
                    if (view == null || customView != null) { callback?.onCustomViewHidden(); return }
                    customView = view
                    customCallback = callback
                    view.setBackgroundColor(0xFF000000.toInt())
                    root.addView(view, FrameLayout.LayoutParams(-1, -1))
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    setImmersive(true)
                    updateBall()
                }

                override fun onHideCustomView() = hideCustomView()

                // 网页里的「选择文件」（上传头像 / 附件等）
                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: WebChromeClient.FileChooserParams?
                ): Boolean {
                    fileCb?.onReceiveValue(null)
                    fileCb = filePathCallback
                    val intent = fileChooserParams?.createIntent()
                    if (intent == null) { fileCb = null; return false }
                    return try {
                        startActivityForResult(intent, REQ_FILE)
                        true
                    } catch (e: Exception) {
                        fileCb?.onReceiveValue(null)
                        fileCb = null
                        false
                    }
                }
            }

            setFindListener { active, total, _ ->
                if (tab === curTab) {
                    findCount.text = if (findInput.text.isNullOrEmpty()) "" else if (total == 0) "无结果" else "${active + 1}/$total"
                }
            }

            // 网页触发的下载（附件、安装包、压缩包等）
            setDownloadListener { url, _, contentDisposition, mime, _ ->
                askDownload(url, URLUtil.guessFileName(url, contentDisposition, mime), tab)
            }

            // 长按链接 / 图片
            setOnLongClickListener {
                val r = hitTestResult
                when (r.type) {
                    WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                        requestFocusNodeHref(hrefHandler.obtainMessage())
                        true
                    }
                    WebView.HitTestResult.IMAGE_TYPE -> { showLinkMenu(null, r.extra); true }
                    else -> false
                }
            }
        }
    }

    private fun probeOf(t: Tab): MediaProbe = t.prober ?: MediaProbe(cacheDir, { u -> DownloadCenter.headersFor(u, uaOf(t), t.pageUrl) }) {
        runOnUiThread {
            if (t === curTab) {
                sniffAdapter.notifyDataSetChanged()
                if (::dlSheet.isInitialized) dlSheet.refresh()
            }
        }
    }.also { t.prober = it }

    private fun finderOf(t: Tab): QualityFinder = t.finder
        ?: QualityFinder { u -> DownloadCenter.headersFor(u, uaOf(t), t.pageUrl) }.also { t.finder = it }

    // ---------- 地址栏 ----------

    private lateinit var topBar: LinearLayout
    private lateinit var pillBox: LinearLayout
    private fun topBarView(): View = topBar

    /** 地址栏胶囊的底：白色；输入时描一圈靛青细边，表示"正在输入"。 */
    // v17：胶囊改「白底 + 发丝描边」去投影（和工具栏 Airbnb 卡片同一语言）；聚焦时描边换主色且加粗一点
    private fun pillBg(focused: Boolean): GradientDrawable =
        roundRect(Ui.WHITE, dp(23).toFloat()).also {
            if (focused) it.setStroke(dp(2), Ui.PRIMARY) else it.setStroke(dp(1), Ui.DIVIDER)
        }

    private fun buildTopBar() {
        siteIcon = IconView(this, IconView.Kind.SEARCH, Ui.ICON_DIM)
        urlBar = EditText(this).apply {
            background = null
            hint = "搜索或输入网址"
            textSize = 17f
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.ICON_DIM)
            isSingleLine = true
            setPadding(0, 0, 0, 0)
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSelectAllOnFocus(true)
            setOnFocusChangeListener { _, has -> if (has) enterEdit() else exitEdit() }
            setOnEditorActionListener { _, _, _ -> go(text.toString()); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (editing && !settingText) applyOverlay(s?.toString() ?: "")
                }
            })
        }
        actionBtn = iconButton(IconView.Kind.REFRESH, 40, 20) {
            when {
                editing -> urlBar.setText("")
                loading -> { web.stopLoading(); loading = false; hideProgress(); updateActionIcon() }
                else -> web.reload()
            }
        }
        // 白色胶囊悬浮在浅灰蓝的外框上，靠一点点投影而不是边框来区分层次
        pillBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = pillBg(false)
            elevation = 0f
            setPadding(dp(16), 0, dp(4), 0)
            addView(siteIcon, LinearLayout.LayoutParams(dp(16), dp(16)).apply { rightMargin = dp(10) })
            addView(urlBar, LinearLayout.LayoutParams(0, -2, 1f))
            addView(actionBtn, LinearLayout.LayoutParams(dp(40), dp(40)))
        }
        // v17.3：顶栏左上角加「返回瞬流」按钮（白色圆角方块 + 左箭头），点一下 finish() 回到瞬流主界面，
        // 解决从视界回不去的问题；在网页页和起始页都常驻。
        val backToApp = FrameLayout(this).apply {
            background = roundRect(Ui.WHITE, dp(23).toFloat()).also { it.setStroke(dp(1), Ui.DIVIDER) }
            contentDescription = "返回瞬流"
            addView(
                IconView(this@BrowserActivity, IconView.Kind.BACK, Ui.ICON),
                FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            )
            pressFeedback(BPress.ICON)
            setOnClickListener { finish() }
        }
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.CHROME)
            setPadding(dp(12), dp(8), dp(12), dp(10))
            addView(LinearLayout(this@BrowserActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(backToApp, LinearLayout.LayoutParams(dp(46), dp(46)).apply { rightMargin = dp(10) })
                addView(pillBox, LinearLayout.LayoutParams(0, dp(46), 1f))
            }, LinearLayout.LayoutParams(-1, dp(46)))
        }
    }

    private fun enterEdit() {
        editing = true
        pillBox.background = pillBg(true)
        setBarText(if (onHome) "" else (web.url ?: ""))
        urlBar.post { urlBar.selectAll() }
        bottomBar.visibility = View.GONE
        siteIcon.kind = IconView.Kind.SEARCH
        siteIcon.tint = Ui.PRIMARY
        applyOverlay("")
        updateActionIcon()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(urlBar, 0)
    }

    private fun exitEdit() {
        editing = false
        pillBox.background = pillBg(false)
        hideKeyboard()
        bottomBar.visibility = View.VISIBLE
        applyOverlay("")
        updateChrome()
    }

    private fun stopEditing() {
        content.requestFocus()   // 焦点离开地址栏 → exitEdit()
    }

    private fun hideKeyboard() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(window.decorView.windowToken, 0)
    }

    private fun setBarText(t: String) {
        if (urlBar.text.toString() == t) return
        settingText = true
        urlBar.setText(t)
        settingText = false
    }

    private fun display(url: String?): String {
        if (url.isNullOrEmpty() || url == "about:blank") return ""
        return Uri.parse(url).host?.removePrefix("www.") ?: url
    }

    /** 加载进度：平滑地推进，完成时先走满再淡出，而不是"啪"地消失。 */
    private fun showProgress(p: Int) {
        if (p in 1..99) {
            val target = maxOf(p, 8) / 100f
            if (progressBar.visibility != View.VISIBLE || progressBar.alpha < 1f) {
                progressBar.animate().cancel()
                progressBar.alpha = 1f
                progressBar.scaleX = 0f
                progressBar.visibility = View.VISIBLE
            }
            progressBar.animate().scaleX(target).setDuration(240)
                .setInterpolator(DecelerateInterpolator()).start()
        } else {
            if (progressBar.visibility != View.VISIBLE) return
            progressBar.animate().cancel()
            progressBar.animate().scaleX(1f).setDuration(160).withEndAction {
                progressBar.animate().alpha(0f).setDuration(260).withEndAction {
                    progressBar.visibility = View.GONE
                    progressBar.scaleX = 0f
                    progressBar.alpha = 1f
                }.start()
            }.start()
        }
    }

    private fun hideProgress() {
        progressBar.animate().cancel()
        progressBar.visibility = View.GONE
        progressBar.scaleX = 0f
        progressBar.alpha = 1f
    }

    /** 网页状态变化后，统一刷新地址栏、图标、导航按钮。 */
    private fun updateChrome() {
        if (curTab == null || !::urlBar.isInitialized || !::backBtn.isInitialized || !::homeBtn.isInitialized) return
        val curUrl = pending ?: web.url
        if (!editing) {
            setBarText(if (onHome) "" else display(curUrl))
            val c = curUrl ?: ""
            siteIcon.kind = when {
                onHome || c.isEmpty() -> IconView.Kind.SEARCH
                c.startsWith("https") -> IconView.Kind.LOCK
                else -> IconView.Kind.GLOBE
            }
            siteIcon.tint = if (!onHome && c.startsWith("http:")) Ui.ORANGE else Ui.ICON_DIM
        }
        val canBack = !(onHome && web.url == null) || hasParent(cur)
        backBtn.animate().alpha(if (canBack) 1f else 0.3f).setDuration(150).start()
        fwdBtn.animate().alpha(if (!onHome && web.canGoForward()) 1f else 0.3f).setDuration(150).start()
        homeBtn.iconView.tint = if (onHome) Ui.PRIMARY else Ui.ICON
        updateActionIcon()
    }

    private fun updateActionIcon() {
        if (curTab == null || !::actionBtn.isInitialized) return
        val k = when {
            editing -> IconView.Kind.CLEAR
            loading -> IconView.Kind.STOP
            else -> IconView.Kind.REFRESH
        }
        actionBtn.iconView.kind = k
        actionBtn.visibility = if (onHome && !editing) View.INVISIBLE else View.VISIBLE
    }

    // ---------- 导航 ----------

    private fun looksLikeUrl(v: String) =
        Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(v) || hostRe.matches(v) || urlRe.matches(v)

    private fun resolve(v: String): String = when {
        Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(v) -> v
        hostRe.matches(v) -> "http://$v"
        urlRe.matches(v) -> "https://$v"
        else -> engines.getValue(engine) + Uri.encode(v)
    }

    private fun go(raw: String) {
        val v = raw.trim()
        if (v.isEmpty()) return
        load(resolve(v))
    }

    private fun load(url: String) {
        onHome = false
        pending = url
        stopEditing()
        web.loadUrl(url)
        applyOverlay("")
        updateChrome()
    }

    private fun showHome() {
        web.evaluateJavascript(PAUSE_JS, null)
        onHome = true
        closeFind()
        buildHome()
        homeScroll.scrollTo(0, 0)
        stopEditing()
        applyOverlay("")
        updateChrome()
    }

    private fun showPage() {
        onHome = false
        stopEditing()
        applyOverlay("")
        updateChrome()
    }

    private fun goBack() { navBack() }

    /**
     * 返回：起始页下面压着网页 → 回到网页；网页能后退 → 后退；由链接打开的新标签 → 关掉它、回到来源标签；
     * 否则回起始页。返回 false 表示已经没得退了。
     */
    private fun navBack(): Boolean {
        val t = cur
        when {
            t.onHome && web.url != null -> showPage()
            !t.onHome && web.canGoBack() -> web.goBack()
            hasParent(t) -> closeTab(t)
            !t.onHome -> showHome()
            else -> return false
        }
        return true
    }

    private fun goForward() {
        if (!onHome && web.canGoForward()) web.goForward()
    }

    // ---------- 起始页 / 搜索建议 ----------

    private fun buildOverlay() {
        engineRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(10))
        }
        val engineScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(engineRow, FrameLayout.LayoutParams(-2, -2))
        }
        homeBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(32))
        }
        homeScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(homeBody, FrameLayout.LayoutParams(-1, -2))
        }
        // 搜索建议收在一张白色圆角卡片里，行与行之间只有一条缩进的细线
        suggestBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect(Ui.WHITE, dp(20).toFloat())
            clipToOutline = true
        }
        suggestScroll = ScrollView(this).apply {
            visibility = View.GONE
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(suggestBox, FrameLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(2), dp(12), dp(16)) })
        }
        val switcher = FrameLayout(this).apply {
            addView(homeScroll, FrameLayout.LayoutParams(-1, -1))
            addView(suggestScroll, FrameLayout.LayoutParams(-1, -1))
        }
        overlayPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = homeBackdrop()
            isClickable = true   // 不让触摸穿透到下面的网页
            addView(engineScroll, LinearLayout.LayoutParams(-1, -2))
            addView(switcher, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        buildEngineChips()
    }

    /** 起始页底色：v17 大改 —— 纯平色，删掉旧版两团彩色光晕（AI 味重灾区）。 */
    private fun homeBackdrop(): Drawable = ColorDrawable(Ui.CHROME)

    private fun buildEngineChips() {
        engineRow.removeAllViews()
        for (name in engines.keys) {
            val on = name == engine
            val chip = TextView(this).apply {
                text = name
                textSize = 14f
                typeface = if (on) Ui.MEDIUM else Typeface.DEFAULT
                gravity = Gravity.CENTER
                setTextColor(Ui.TEXT)
                background = rippleOf(roundRect(Ui.WHITE, dp(18).toFloat()).also {
                    if (on) it.setStroke(dp(2), Ui.PRIMARY) else it.setStroke(dp(1), Ui.DIVIDER)
                }, dp(18).toFloat())
                setPadding(dp(16), 0, dp(16), 0)
                pressFeedback(BPress.CHIP)
                setOnClickListener {
                    engine = name
                    prefs.edit().putString("engine", name).apply()
                    buildEngineChips()
                    if (editing) applyOverlay(urlBar.text.toString())
                }
            }
            engineRow.addView(chip, LinearLayout.LayoutParams(-2, dp(36)).apply { rightMargin = dp(8) })
        }
    }

    /** 起始页只在没打开网页、或正在输入时显示；出现 / 消失时淡入淡出。 */
    private fun applyOverlay(q: String) {
        if (curTab == null || !::overlayPane.isInitialized) return
        val showSuggest = editing && q.isNotBlank()
        val show = onHome || editing
        if (show) {
            if (overlayPane.visibility != View.VISIBLE) {
                overlayPane.animate().cancel()
                overlayPane.alpha = 0f
                overlayPane.visibility = View.VISIBLE
                overlayPane.animate().alpha(1f).setDuration(160).start()
            } else if (overlayPane.alpha < 1f) {
                overlayPane.animate().cancel()
                overlayPane.animate().alpha(1f).setDuration(120).start()
            }
        } else if (overlayPane.visibility == View.VISIBLE) {
            overlayPane.animate().cancel()
            overlayPane.animate().alpha(0f).setDuration(140).withEndAction {
                if (!(onHome || editing)) overlayPane.visibility = View.GONE
                overlayPane.alpha = 1f
            }.start()
        }
        homeScroll.visibility = if (showSuggest) View.GONE else View.VISIBLE
        suggestScroll.visibility = if (showSuggest) View.VISIBLE else View.GONE
        if (showSuggest) buildSuggestions(q.trim())
        updateBall()
    }

    private fun buildSuggestions(q: String) {
        suggestBox.removeAllViews()
        val rows = ArrayList<View>()
        if (looksLikeUrl(q)) rows.add(suggestRow(IconView.Kind.GLOBE, "打开 $q", "直接访问", accent = true) { go(q) })
        else rows.add(suggestRow(IconView.Kind.SEARCH, q, "用 $engine 搜索", accent = true) { go(q) })
        for (e in Store.suggest(q)) {
            val host = Uri.parse(e.url).host ?: e.url
            rows.add(suggestRow(IconView.Kind.HISTORY, e.title.ifBlank { host }, host) { load(e.url) })
        }
        addRows(suggestBox, rows)
    }

    /** 把若干行放进容器，行与行之间画一条缩进的细分隔线。 */
    private fun addRows(box: LinearLayout, rows: List<View>) {
        rows.forEachIndexed { i, r ->
            if (i > 0) {
                box.addView(View(this).apply { setBackgroundColor(Ui.DIVIDER) },
                    LinearLayout.LayoutParams(-1, 1).apply { leftMargin = dp(54) })
            }
            box.addView(r)
        }
    }

    private fun suggestRow(kind: IconView.Kind, title: String, sub: String, accent: Boolean = false, onClick: () -> Unit): View {
        val t = TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(Ui.TEXT)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val s = TextView(this).apply {
            text = sub
            textSize = 12f
            setTextColor(Ui.TEXT_SUB)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(t)
            addView(s, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(1) })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(11), dp(16), dp(11))
            background = rippleOf(null)
            addView(IconView(this@BrowserActivity, kind, if (accent) Ui.PRIMARY else Ui.ICON_DIM), LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(16) })
            setOnClickListener { onClick() }
        }
    }

    private fun greeting(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            h < 5 -> "夜深了"
            h < 11 -> "早上好"
            h < 14 -> "中午好"
            h < 18 -> "下午好"
            else -> "晚上好"
        }
    }

    private fun buildHome() {
        homeBody.removeAllViews()
        val marks = Store.bookmarks()
        val hist = Store.history().take(6)

        // v17.15 Apple 规范页眉：品牌小字（灰、字距拉开）→ 问候 34sp/600/负字距 → 日期 17sp；不用分割线，靠留白分段
        homeBody.addView(TextView(this).apply {
            text = "瞬浏视界"
            textSize = 12f
            typeface = Ui.MEDIUM
            letterSpacing = 0.22f
            setTextColor(Ui.ICON_DIM)
            setPadding(dp(2), dp(32), 0, 0)
        })
        homeBody.addView(TextView(this).apply {
            text = greeting()
            textSize = 34f
            typeface = Ui.DISPLAY
            letterSpacing = -0.01f
            setTextColor(Ui.TEXT)
            setPadding(dp(2), dp(12), 0, 0)
        })
        homeBody.addView(TextView(this).apply {
            text = SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date())
            textSize = 17f
            setTextColor(Ui.ICON_DIM)
            setPadding(dp(2), dp(8), 0, dp(40))
        })

        if (marks.isNotEmpty()) {
            homeBody.addView(sectionTitle("收藏", if (marks.size > 12) "全部" else null) { openLibrary(0) })
            val shown = marks.take(12)
            var i = 0
            while (i < shown.size) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (k in 0 until 4) {
                    val e = shown.getOrNull(i + k)
                    row.addView(if (e != null) shortcut(e) else View(this), LinearLayout.LayoutParams(0, -2, 1f))
                }
                homeBody.addView(row)
                i += 4
            }
        }
        if (hist.isNotEmpty()) {
            homeBody.addView(sectionTitle("最近访问", "全部") { openLibrary(1) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(32) })
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundRect(Ui.WHITE, dp(18).toFloat()).also { it.setStroke(dp(1), Ui.DIVIDER) }
                clipToOutline = true
                elevation = 0f
            }
            addRows(card, hist.map { e ->
                val host = Uri.parse(e.url).host ?: e.url
                suggestRow(IconView.Kind.HISTORY, e.title.ifBlank { host }, host) { load(e.url) }
            })
            homeBody.addView(card, LinearLayout.LayoutParams(-1, -2))
        }
        if (marks.isEmpty() && hist.isEmpty()) {
            homeBody.addView(TextView(this).apply {
                text = "输入网址或关键词开始浏览"
                textSize = 17f
                gravity = Gravity.CENTER
                setTextColor(Ui.TEXT_SUB)
                setPadding(0, dp(60), 0, 0)
            })
        }
        // v17.5 丝滑修复：删掉起始页错峰入场（每次回起始页都重播一遍 = 闪烁 + 抢帧），只保留按压兜底
        homeBody.post { homeBody.applyBPressFallback() }
    }

    private fun sectionTitle(title: String, action: String?, onAction: () -> Unit = {}): View {
        val t = TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(Ui.TEXT)
            typeface = Ui.MEDIUM
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(8), 0, dp(12))
            addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        }
        if (action != null) {
            row.addView(TextView(this).apply {
                text = action
                textSize = 14f
                setTextColor(Ui.PRIMARY)
                setPadding(dp(8), dp(4), dp(2), dp(4))
                setOnClickListener { onAction() }
            })
        }
        return row
    }

    /** 常用网站：斜向渐变的圆角方块徽标 + 站名，长按弹出操作面板。 */
    private fun shortcut(e: Store.Entry): View {
        val host = Uri.parse(e.url).host ?: e.url
        val letter = TextView(this).apply {
            text = (e.title.firstOrNull { it.isLetterOrDigit() } ?: host.firstOrNull() ?: '#').uppercaseChar().toString()
            textSize = 22f
            typeface = Ui.MEDIUM
            gravity = Gravity.CENTER
            setTextColor(badgeInk(host.removePrefix("www.")))
            background = badge(host.removePrefix("www."), 18)
            elevation = 0f   // v17：徽标去投影，扁平
        }
        val label = TextView(this).apply {
            text = e.title.ifBlank { host }
            textSize = 13f
            setTextColor(Ui.TEXT)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
            background = rippleOf(null, dp(18).toFloat())
            addView(letter, LinearLayout.LayoutParams(dp(56), dp(56)))
            addView(label, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            pressFeedback(BPress.CARD)
            setOnClickListener { load(e.url) }
            setOnLongClickListener {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                actions.showActions(e.title.ifBlank { host }, e.url, listOf(
                    SheetLayer.Action(IconView.Kind.LINK, "复制链接") { copy(e.url); toast("已复制链接") },
                    SheetLayer.Action(IconView.Kind.TRASH, "从收藏移除", danger = true) {
                        Store.removeBookmark(e.url)
                        buildHome()
                    }
                ))
                true
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun openLibrary(tab: Int) {
        startActivityForResult(Intent(this, LibraryActivity::class.java).putExtra(LibraryActivity.EXTRA_TAB, tab), REQ_LIB)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_FILE -> {
                fileCb?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
                fileCb = null
            }
            REQ_LIB -> if (resultCode == RESULT_OK) data?.getStringExtra(LibraryActivity.EXTRA_URL)?.let { load(it) }
        }
    }

    // ---------- 底部工具栏 / 菜单 ----------

    private class Tile(
        val kind: IconView.Kind,
        val label: String,
        val enabled: Boolean = true,
        val active: Boolean = false,
        val onClick: () -> Unit
    )

    private fun buildBottomBar() {
        backBtn = iconButton(IconView.Kind.BACK, 48) { goBack() }
        fwdBtn = iconButton(IconView.Kind.FORWARD, 48) { goForward() }
        // 已经在起始页时再点主页 = 直接开始输入
        homeBtn = iconButton(IconView.Kind.HOME, 48) { if (onHome && !editing) urlBar.requestFocus() else showHome() }
        val tabsBtn = iconButton(IconView.Kind.TABS, 48) { showSwitcher() }
        tabCount = TextView(this).apply {
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Ui.ICON)
            text = "1"
        }
        tabsBtn.addView(tabCount, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        // 长按标签按钮：新建 / 关闭当前 / 关闭全部（同主流浏览器）
        tabsBtn.setOnLongClickListener {
            tabsBtn.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            actions.showActions(null, null, listOf(
                SheetLayer.Action(IconView.Kind.PLUS, "新标签页") { openTab() },
                SheetLayer.Action(IconView.Kind.CLEAR, "关闭此标签页") { closeTab(cur) },
                SheetLayer.Action(IconView.Kind.TRASH, "关闭所有标签页", danger = true) { confirmCloseAll() }
            ))
            true
        }
        val menuBtn = iconButton(IconView.Kind.MENU, 48) { showMenu() }
        dlBadge = TextView(this).apply {
            textSize = 10f
            setTextColor(Ui.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minWidth = dp(16)
            setPadding(dp(4), 0, dp(4), 0)
            background = roundRect(Ui.RED, dp(8).toFloat())
            visibility = View.GONE
        }
        menuBtn.addView(dlBadge, FrameLayout.LayoutParams(-2, dp(16), Gravity.CENTER))   // 有下载任务时，菜单按钮上显示数量
        dlBadge.translationX = dp(11).toFloat()
        dlBadge.translationY = -dp(10).toFloat()

        // 五个按钮各占一格，按钮本身是 48dp 的圆形点按区域，涟漪是圆的
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            for (b in listOf(backBtn, fwdBtn, homeBtn, tabsBtn, menuBtn)) {
                val cell = FrameLayout(this@BrowserActivity)
                cell.addView(b, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
                addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
            }
        }
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.CHROME)
            addView(View(this@BrowserActivity).apply { setBackgroundColor(Ui.DIVIDER) }, LinearLayout.LayoutParams(-1, 1))
            addView(row, LinearLayout.LayoutParams(-1, dp(52)))
        }
    }

    private fun buildSheets() {
        menu = SheetLayer(this) { updateBall() }
        actions = SheetLayer(this) { updateBall() }
        sniff = SheetLayer(this) { updateBall() }
        tabSwitcher = TabSwitcher(
            this,
            onSelect = { id ->
                tabs.firstOrNull { it.id == id }?.let { selectTab(it) }
                tabSwitcher.hide()
            },
            onClose = { id ->
                tabs.firstOrNull { it.id == id }?.let { closeTab(it) }
                tabSwitcher.render(tabCards())
            },
            onNew = {
                openTab()
                tabSwitcher.hide()
            },
            onCloseAll = { confirmCloseAll() },
            onDone = { tabSwitcher.hide() },
            onChange = { updateBall() }
        )
    }

    private fun showMenu() {
        if (customView != null || editing) return
        val url = web.url
        val hasPage = !onHome && !url.isNullOrEmpty()
        val marked = hasPage && Store.isBookmarked(url)
        val p = menu.panel
        p.removeAllViews()
        p.setPadding(dp(16), 0, dp(16), dp(20))
        p.addView(menu.grabber(), LinearLayout.LayoutParams(-1, dp(24)))
        if (hasPage) p.addView(menuHeader(web.title ?: "", display(url)))
        val tiles = listOf(
            Tile(IconView.Kind.PLUS, "新标签页") { openTab() },
            Tile(IconView.Kind.REFRESH, "刷新", hasPage) { web.reload() },
            Tile(if (marked) IconView.Kind.STAR_FILL else IconView.Kind.STAR, if (marked) "取消收藏" else "收藏", hasPage) {
                val added = Store.toggleBookmark(web.title ?: "", url ?: "")
                toast(if (added) "已收藏" else "已取消收藏")
            },
            Tile(IconView.Kind.BOOKMARK, "收藏夹") { openLibrary(0) },
            Tile(IconView.Kind.HISTORY, "历史") { openLibrary(1) },
            Tile(IconView.Kind.DOWNLOAD, "下载") { startActivity(Intent(this, DownloadsActivity::class.java)) },
            Tile(IconView.Kind.DESKTOP, "电脑版", active = desktop) { toggleDesktop() },
            Tile(IconView.Kind.CODE, "脚本", active = Scripts.countFor(url) > 0) { startActivity(Intent(this, ScriptsActivity::class.java)) },
            Tile(IconView.Kind.SHARE, "分享", hasPage) { share(url ?: "", web.title ?: "") },
            Tile(IconView.Kind.LINK, "复制链接", hasPage) { copy(url ?: ""); toast("已复制链接") },
            Tile(IconView.Kind.SEARCH, "页内查找", hasPage) { openFind() },
            Tile(IconView.Kind.REOPEN, "恢复标签页", closedTabs.isNotEmpty()) { reopenClosedTab() },
            Tile(IconView.Kind.TRASH, "清除数据") { confirmClearData() }
        )
        var i = 0
        while (i < tiles.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (k in 0 until 4) {
                val tile = tiles.getOrNull(i + k)
                row.addView(if (tile != null) menuTile(tile) else View(this), LinearLayout.LayoutParams(0, -2, 1f))
            }
            p.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (i == 0) dp(4) else dp(6) })
            i += 4
        }
        menu.show()
    }

    /** 菜单顶部：当前网页的标题和域名。 */
    private fun menuHeader(title: String, host: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(2), dp(8), dp(12))
        addView(TextView(this@BrowserActivity).apply {
            text = title.ifBlank { host }
            textSize = 16f
            typeface = Ui.MEDIUM
            setTextColor(Ui.TEXT)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        addView(TextView(this@BrowserActivity).apply {
            text = host
            textSize = 12f
            setTextColor(Ui.TEXT_SUB)
            maxLines = 1
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
    }

    private fun menuTile(t: Tile): View {
        // v17.3：菜单格从「浅色大圆」改成白色圆角卡片 + 发丝描边，和起始页收藏格同一套语言
        val circle = FrameLayout(this).apply {
            background = roundRect(if (t.active) Ui.PRIMARY_LIGHT else Ui.WHITE, dp(16).toFloat()).also {
                it.setStroke(dp(1), if (t.active) Ui.PRIMARY else Ui.DIVIDER)
            }
            addView(
                IconView(this@BrowserActivity, t.kind, if (t.active) Ui.PRIMARY else Ui.ICON),
                FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            )
        }
        val label = TextView(this).apply {
            text = t.label
            textSize = 12f
            setTextColor(if (t.active) Ui.PRIMARY else Ui.TEXT)
            gravity = Gravity.CENTER
            maxLines = 1
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(8), 0, dp(8))
            alpha = if (t.enabled) 1f else 0.35f
            background = rippleOf(null, dp(14).toFloat())
            addView(circle, LinearLayout.LayoutParams(dp(52), dp(52)))
            addView(label, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            if (t.enabled) pressFeedback(BPress.CARD)
            setOnClickListener {
                if (t.enabled) {
                    menu.hide()
                    t.onClick()
                }
            }
        }
    }

    private fun toggleDesktop() {
        val t = cur
        val w = web
        t.desktop = !t.desktop
        applyUa(w, t)
        toast(if (t.desktop) "已切换为电脑版网站" else "已切换为手机版网站")
        saveTabs()
        val u = tabUrl(t)
        if (!t.onHome && u.isNotEmpty()) {
            // 用 loadUrl 重新请求而不是 reload()：不会沿用上一个模式下的缩放 / 滚动状态；
            // 并且这一次绕过缓存——www→m 的 301 跳转、按 UA 返回不同内容的页面都会被缓存，否则切了还是旧版本。
            t.bypassCache = true
            w.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            t.deskSent = false
            t.error = null
            refreshErrorView()
            w.loadUrl(u)
        }
        updateChrome()
    }

    private fun confirmClearData() {
        actions.showConfirm("清除浏览数据", "将清除历史记录、缓存、Cookie 和网站数据。收藏和下载记录会保留。", "清除", true) {
            Store.clearHistory()
            web.clearCache(true)
            for (t in tabs) {
                t.web?.clearHistory()
                t.web?.clearFormData()
            }
            CookieManager.getInstance().removeAllCookies(null)
            WebStorage.getInstance().deleteAllData()
            toast("已清除")
            showHome()
        }
    }

    // ---------- 页内查找 ----------

    private fun buildFindBar() {
        findInput = EditText(this).apply {
            background = null
            hint = "在页面中查找"
            textSize = 15f
            setTextColor(Ui.TEXT)
            setHintTextColor(Ui.ICON_DIM)
            isSingleLine = true
            setPadding(0, 0, 0, 0)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ -> web.findNext(true); hideKeyboard(); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString() ?: ""
                    val w = curTab?.web ?: return
                    if (q.isEmpty()) { w.clearMatches(); findCount.text = "" } else w.findAllAsync(q)
                }
            })
        }
        findCount = TextView(this).apply {
            textSize = 12f
            setTextColor(Ui.TEXT_SUB)
            setPadding(dp(4), 0, dp(4), 0)
        }
        // 白色胶囊输入框 + 上一个 / 下一个，右边一个「完成」
        val field = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundRect(Ui.WHITE, dp(20).toFloat())
            setPadding(dp(16), 0, dp(2), 0)
            addView(findInput, LinearLayout.LayoutParams(0, dp(40), 1f))
            addView(findCount)
            addView(iconButton(IconView.Kind.UP, 36, 18) { web.findNext(false) })
            addView(iconButton(IconView.Kind.DOWN, 36, 18) { web.findNext(true) })
        }
        val done = TextView(this).apply {
            text = "完成"
            textSize = 14f
            typeface = Ui.MEDIUM
            setTextColor(Ui.PRIMARY)
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { closeFind() }
        }
        findBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Ui.CHROME)
            visibility = View.GONE
            setPadding(dp(12), dp(6), 0, dp(6))
            addView(field, LinearLayout.LayoutParams(0, dp(40), 1f))
            addView(done, LinearLayout.LayoutParams(-2, dp(40)))
        }
    }

    private fun openFind() {
        findBar.visibility = View.VISIBLE
        findInput.requestFocus()
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(findInput, 0)
    }

    private fun closeFind() {
        if (!::findBar.isInitialized || findBar.visibility != View.VISIBLE) return
        curTab?.web?.clearMatches()
        findInput.setText("")
        findBar.visibility = View.GONE
        hideKeyboard()
        content.requestFocus()
    }

    // ---------- 分享 / 复制 / 下载 ----------

    private fun share(url: String, title: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, url)
            .putExtra(Intent.EXTRA_SUBJECT, title)
        startActivity(Intent.createChooser(i, null))
    }

    private fun copy(text: String) {
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("url", text))
    }

    private fun showLinkMenu(link: String?, img: String?) {
        val acts = ArrayList<SheetLayer.Action>()
        if (!link.isNullOrEmpty()) {
            acts.add(SheetLayer.Action(IconView.Kind.GLOBE, "打开链接") { load(link) })
            acts.add(SheetLayer.Action(IconView.Kind.PLUS, "在新标签页打开") {
                if (openTab(link, background = true, parent = cur) != null) toast("已在新标签页打开")
            })
            acts.add(SheetLayer.Action(IconView.Kind.LINK, "复制链接") { copy(link); toast("已复制链接") })
            acts.add(SheetLayer.Action(IconView.Kind.SHARE, "分享链接") { share(link, "") })
        }
        if (!img.isNullOrEmpty()) {
            acts.add(SheetLayer.Action(IconView.Kind.DOWNLOAD, "下载图片") { downloadNow(img, URLUtil.guessFileName(img, null, null)) })
            acts.add(SheetLayer.Action(IconView.Kind.LINK, "复制图片地址") { copy(img); toast("已复制") })
        }
        if (acts.isEmpty()) return
        web.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val shown = if (!link.isNullOrEmpty()) link else img.orEmpty()
        actions.showActions(display(shown), shown, acts)
    }

    private fun askDownload(url: String, name: String, tab: Tab = cur) {
        if (!url.startsWith("http", true)) { toast("暂不支持这类链接的下载"); return }
        actions.showConfirm("下载文件", name, "下载", false) { downloadNow(url, name, tab) }
    }

    private fun downloadNow(url: String, name: String, tab: Tab = cur) {
        if (!url.startsWith("http", true)) { toast("暂不支持这类链接的下载"); return }
        DownloadCenter.startDirect(url, safeName(name).ifEmpty { "download" }, uaOf(tab), tab.pageUrl)
        toast("已开始下载，可在「下载」中查看")
        updateDownloadBtn()
    }

    // ---------- 嗅探：数据 ----------

    private fun extOf(u: String) = (Uri.parse(u).path ?: "").substringAfterLast('.', "").uppercase()

    private fun addSniff(tab: Tab, raw: String) {
        if (tab !in tabs) return // 标签页已经关掉了
        val u = tab.upgraded[raw] ?: raw // 这个地址之前已经找到过更高画质，直接用高的
        if (tab.items.any { it.url == u }) return
        if (tab.items.size >= MAX_SNIFF) return
        val item = tab.infoCache.getOrPut(u) { SniffItem(u, extOf(u)) }
        tab.items.add(item)
        probeOf(tab).probe(item)
        if (tab === curTab) refreshSniff(bump = true)
        // 嗅探到的多半只是网页当前播放的那一档：后台去找同一视频的更高画质
        if (u == raw && tab.finderTried.add(raw)) {
            finderOf(tab).findAsync(raw, item.ext) { better -> runOnUiThread { applyUpgrade(tab, item, better) } }
        }
    }

    /** 找到更高画质：用新地址替换列表里的旧条目（新地址已在列表里就直接去重）。 */
    private fun applyUpgrade(tab: Tab, old: SniffItem, better: String) {
        tab.upgraded[old.url] = better
        val idx = tab.items.indexOf(old)
        if (idx < 0) return // 已经换了网页，列表被清空了
        if (tab.items.any { it.url == better }) {
            tab.items.removeAt(idx)
        } else {
            val n = tab.infoCache.getOrPut(better) { SniffItem(better, extOf(better)) }
            tab.items[idx] = n
            probeOf(tab).probe(n)
        }
        if (tab === curTab) refreshSniff()
    }

    /** 文件名：优先用 URL 里有意义的文件名，否则用网页标题。 */
    private fun fileBase(item: SniffItem): String {
        val seg = Uri.parse(item.url).lastPathSegment ?: ""
        val base = seg.substringBeforeLast('.', seg)
        val fromTitle = safeName(web.title ?: "")
        val name = if (base.length < 3 || genericNameRe.matches(base)) fromTitle else safeName(Uri.decode(base))
        return name.ifEmpty { fromTitle }.ifEmpty { Uri.parse(item.url).host ?: "video" }
    }

    // ---------- 嗅探：界面（悬浮提示 + 底部面板） ----------

    private fun buildSniffOverlay() {
        ball = FloatingBall(this).apply { onClick = { showSheet() } }

        sheetTitle = TextView(this).apply {
            textSize = 16f
            typeface = Ui.MEDIUM
            setTextColor(Ui.TEXT)
        }
        val closeBtn = TextView(this).apply {
            text = "关闭"
            textSize = 14f
            typeface = Ui.MEDIUM
            setTextColor(Ui.PRIMARY)
            setPadding(dp(12), dp(8), dp(4), dp(8))
            setOnClickListener { hideSheet() }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setGravity(Gravity.CENTER_VERTICAL)
            setPadding(dp(20), 0, dp(16), dp(6))
            addView(sheetTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(closeBtn)
        }

        sniffAdapter = SniffAdapter()
        val list = ListView(this).apply {
            divider = ColorDrawable(Ui.DIVIDER)
            dividerHeight = dp(1)
            overScrollMode = View.OVER_SCROLL_NEVER
            setAdapter(sniffAdapter)
            setOnItemClickListener { _, _, i, _ -> if (i < items.size) dlSheet.show(items[i]) }
        }
        val empty = TextView(this).apply {
            text = "暂未发现资源\n播放网页里的视频后，会自动出现在这里"
            gravity = Gravity.CENTER
            textSize = 13f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(Ui.TEXT_SUB)
        }
        list.emptyView = empty
        val body = FrameLayout(this).apply {
            addView(list, FrameLayout.LayoutParams(-1, -1))
            addView(empty, FrameLayout.LayoutParams(-1, -1))
        }
        sniff.panel.addView(sniff.grabber(), LinearLayout.LayoutParams(-1, dp(24)))
        sniff.panel.addView(header)
        sniff.panel.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun refreshSniff(bump: Boolean = false) {
        if (curTab == null || !::ball.isInitialized) return
        val n = items.size
        ball.count = n
        sheetTitle.text = "发现 $n 个资源"
        updateBall()
        sniffAdapter.notifyDataSetChanged()
        if (bump && ball.visibility == View.VISIBLE) ball.pulse()
    }

    /** 有资源、且没打开任何面板、没在全屏时，才显示悬浮球。 */
    private fun updateBall() {
        if (curTab == null || !::ball.isInitialized || !::menu.isInitialized || !::actions.isInitialized ||
            !::sniff.isInitialized || !::tabSwitcher.isInitialized) return
        val show = items.isNotEmpty() && !onHome && !editing &&
            !menu.isShowing && !actions.isShowing && !sniff.isShowing && !tabSwitcher.isShowing && customView == null
        ball.showBall(show)
    }

    private fun showSheet() {
        if (customView != null) return
        sniff.show(maxOf((root.height * 0.62f).toInt(), dp(260)))
    }

    private fun hideSheet() = sniff.hide()

    private fun updateDownloadBtn() {
        if (!::dlBadge.isInitialized) return
        val n = DownloadCenter.activeCount()
        dlBadge.visibility = if (n > 0) View.VISIBLE else View.GONE
        dlBadge.text = if (n > 99) "99+" else n.toString()
    }

    private inner class SniffAdapter : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView?.tag as? Row) ?: Row().also { it.root.tag = it }
            row.bind(items[position])
            return row.root
        }
    }

    /** 面板里的一张资源卡片：预览图 + 名称 + 类型/分辨率/大小 + 播放/下载/更多。 */
    private inner class Row {
        val ctx: Context = this@BrowserActivity
        var item: SniffItem? = null
        val thumb = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val ph = TextView(ctx).apply {
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(Ui.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }
        val dur = TextView(ctx).apply {
            textSize = 11f
            setTextColor(Ui.WHITE)
            setPadding(dp(4), dp(1), dp(4), dp(1))
            background = roundRect(0xAA000000.toInt(), dp(4).toFloat())
        }
        val title = TextView(ctx).apply {
            textSize = 14f
            setTextColor(Ui.TEXT)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val meta = TextView(ctx).apply {
            textSize = 12f
            setTextColor(Ui.TEXT_SUB)
        }
        val host = TextView(ctx).apply {
            textSize = 11f
            setTextColor(0xFFA0A5B3.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val playBtn = ctx.pill("播放", Ui.PRIMARY, Ui.PRIMARY_LIGHT) { item?.let { play(it.url) } }
        val dlBtn = ctx.pill("下载", Ui.WHITE, Ui.PRIMARY) { item?.let { dlSheet.show(it) } }
        val root = LinearLayout(ctx)

        init {
            val thumbBox = FrameLayout(ctx).apply {
                background = roundRect(0xFF2A2F3A.toInt(), dp(8).toFloat())
                clipToOutline = true
                addView(thumb, FrameLayout.LayoutParams(-1, -1))
                addView(ph, FrameLayout.LayoutParams(-1, -1))
                addView(dur, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                    setMargins(0, 0, dp(4), dp(4))
                })
            }
            val btns = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(playBtn)
                addView(dlBtn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            }
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(meta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                addView(host, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(1) })
                addView(btns, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8) })
            }
            root.orientation = LinearLayout.HORIZONTAL
            root.setPadding(dp(12), dp(12), dp(12), dp(12))
            root.addView(thumbBox, LinearLayout.LayoutParams(dp(112), dp(64)))
            root.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
        }

        fun bind(s: SniffItem) {
            item = s
            title.text = fileBase(s)
            val parts = ArrayList<String>()
            parts.add(s.ext)
            s.resolution?.let { parts.add(it) }
            if (s.live) parts.add("直播")
            if (s.size > 0) parts.add((if (s.sizeEstimated) "约 " else "") + formatSize(s.size))
            else if (s.segments > 0) parts.add("${s.segments} 个分片")
            if (s.encrypted) parts.add("已加密")
            if (s.state != 2) parts.add("读取信息中…")
            meta.text = parts.joinToString(" · ")
            host.text = Uri.parse(s.url).host ?: ""

            val bmp = s.thumb
            thumb.setImageBitmap(bmp)
            ph.visibility = if (bmp == null) View.VISIBLE else View.GONE
            ph.text = s.ext
            if (s.duration > 0 && !s.live) {
                dur.visibility = View.VISIBLE
                dur.text = formatDuration(s.duration)
            } else {
                dur.visibility = View.GONE
            }
        }
    }

    // ---------- 嗅探：操作 ----------

    /** 全屏播放：交给 PlayerActivity，并带上网页的 UA / Referer / Cookie 以通过防盗链。 */
    private fun play(u: String) {
        // 先暂停网页自己的音视频，避免和全屏播放器同时出声
        web.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){m.pause()})", null)
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_URL, u)
            putExtra(PlayerActivity.EXTRA_UA, ua)
            pageUrl?.let { putExtra(PlayerActivity.EXTRA_REFERER, it) }
            CookieManager.getInstance().getCookie(u)?.let { putExtra(PlayerActivity.EXTRA_COOKIE, it) }
        })
    }

    // ---------- 网页内置播放器全屏 ----------

    /** 退出网页内置播放器的全屏，恢复界面与屏幕方向。 */
    private fun hideCustomView() {
        val v = customView ?: return
        root.removeView(v)
        customView = null
        customCallback?.onCustomViewHidden()
        customCallback = null
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        setImmersive(false)
        lightBars(Ui.CHROME)
        updateBall()
    }

    /** 应用内的轻提示：墨色圆角胶囊，从下方淡入，1.8 秒后淡出。 */
    private fun toast(s: String) {
        toastView.text = s
        handler.removeCallbacks(hideToast)
        toastView.animate().cancel()
        toastView.visibility = View.VISIBLE
        toastView.alpha = 0f
        toastView.translationY = dp(8).toFloat()
        toastView.animate().alpha(1f).translationY(0f).setDuration(180).start()
        handler.postDelayed(hideToast, 1800)
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when {
            customView != null -> hideCustomView() // 先退出全屏，再谈网页后退
            actions.isShowing -> actions.hide()
            dlSheet.isShowing -> dlSheet.hide()
            menu.isShowing -> menu.hide()
            sniff.isShowing -> sniff.hide()
            tabSwitcher.isShowing -> tabSwitcher.hide()
            editing -> stopEditing()
            findBar.visibility == View.VISIBLE -> closeFind()
            !navBack() -> super.onBackPressed()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 全屏中系统栏被临时唤出后失去焦点再回来时，重新隐藏
        if (hasFocus && customView != null) setImmersive(true)
    }
}
