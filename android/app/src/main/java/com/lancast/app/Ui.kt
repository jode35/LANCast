package com.lancast.app

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.LinearLayout
import kotlin.math.hypot
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.Gravity
import android.util.TypedValue
import android.widget.TextView
import androidx.core.graphics.PathParser
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** 所有悬浮按钮栏（顶栏、控制栏）里的按钮统一用这个尺寸：12dp 字（不随系统字体放大）、左右 12dp / 上下 6dp 内边距。 */
fun styleBarButton(tv: TextView) {
    val d = tv.resources.displayMetrics.density
    tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
    tv.setTextColor(Color.WHITE)
    tv.gravity = Gravity.CENTER
    tv.includeFontPadding = false
    tv.setPadding((12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
}

/** 「瞬流」界面配色（取自 UI 设计图）。 */
object C {
    val BG: Int = Color.parseColor("#F6FAFC")                // 页面底色
    val CARD: Int = Color.WHITE                              // 卡片
    val CARD_LINE: Int = Color.parseColor("#E6EEF4")         // 卡片描边 / 分隔线
    val PRIMARY: Int = Color.parseColor("#3B6B7F")           // 主按钮 / 图标
    val INK: Int = Color.parseColor("#0E1A24")               // 主文字
    val SUB: Int = Color.parseColor("#66788A")               // 次要文字
    val SOFT: Int = Color.parseColor("#EAF3F8")              // 图标圆底 / 浅色按钮
    val BACK: Int = Color.parseColor("#E1EEF6")              // 返回按钮底
    val INPUT_LINE: Int = Color.parseColor("#D3E3EC")        // 输入框描边
    val GREEN: Int = Color.parseColor("#6DB27A")             // 在线
    val GRAY: Int = Color.parseColor("#B4C0CA")              // 离线
    val OK: Int = Color.parseColor("#1F7A3D")
    val BAD: Int = Color.parseColor("#B3541E")
    val WIN_BLUE: Int = Color.parseColor("#2F7FE0")          // Windows 图标蓝
}

fun Context.px(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

/** 圆角矩形背景；strokeDp > 0 时带描边。 */
fun Context.shape(fill: Int, radiusDp: Float, strokeColor: Int = 0, strokeDp: Float = 0f): Drawable {
    val d = resources.displayMetrics.density
    return GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radiusDp * d
        if (strokeDp > 0f) setStroke(Math.round(strokeDp * d), strokeColor)
    }
}

/** 圆形背景 */
fun circle(fill: Int): Drawable {
    return GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(fill)
    }
}

/**
 * 用代码画的图标（24×24 网格），不依赖任何图片/资源文件。
 * kind: back chev scan monitor user globe cursor folder pencil gear windows phone cast refresh
 *       聊天页新增：handset(听筒) file(文件) more(三个点) smile(表情) clip(回形针) send(发送，配 filled=true) check2(双勾) copy(复制) check(对勾)
 *       （handset / file / clip / copy / check 的外形参考 Feather Icons，MIT 协议）
 * stroke: 描边粗细（网格单位），默认 2.2；聊天页的细线图标会传小一点的值。
 */
class IconView(
    ctx: Context,
    private val kind: String,
    private val tint: Int = C.PRIMARY,
    private val filled: Boolean = false,
    private val stroke: Float = 2.2f
) : View(ctx) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path: Path = build(kind)
    private val extra: Path? = if (kind == "monitor") PathParser.createPathFromPathData("M12 16 V19.5 M7.5 20 H16.5") else null

    init {
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeWidth = stroke
    }

    private fun build(k: String): Path = when (k) {
        "back" -> PathParser.createPathFromPathData("M15 5 L8 12 L15 19")
        "chev" -> PathParser.createPathFromPathData("M9 5 L16 12 L9 19")
        "scan" -> PathParser.createPathFromPathData(
            "M4 8 V6 Q4 4 6 4 H8 M16 4 H18 Q20 4 20 6 V8 M20 16 V18 Q20 20 18 20 H16 M8 20 H6 Q4 20 4 18 V16 M8 12 H16"
        )
        "download" -> PathParser.createPathFromPathData("M12 4 V14.5 M7.5 10.8 L12 15.3 L16.5 10.8 M4.5 19.5 H19.5")
        "image" -> PathParser.createPathFromPathData(
            "M5 3 H19 Q21 3 21 5 V19 Q21 21 19 21 H5 Q3 21 3 19 V5 Q3 3 5 3 Z M3 17 L9 11 L13 15 L16 12 L21 17 M8.2 8.2 H8.21"
        )
        "monitor" -> PathParser.createPathFromPathData("M5 4.5 H19 Q21 4.5 21 6.5 V14 Q21 16 19 16 H5 Q3 16 3 14 V6.5 Q3 4.5 5 4.5 Z")
        "user" -> PathParser.createPathFromPathData("M12 3.5 A4.5 4.5 0 1 1 12 12.5 A4.5 4.5 0 1 1 12 3.5 Z M3.5 21 Q3.5 14.5 12 14.5 Q20.5 14.5 20.5 21")
        "globe" -> PathParser.createPathFromPathData("M12 3 A9 9 0 1 1 12 21 A9 9 0 1 1 12 3 Z M3 12 H21 M12 3 Q16.5 7.5 16.5 12 Q16.5 16.5 12 21 Q7.5 16.5 7.5 12 Q7.5 7.5 12 3 Z")
        "cursor" -> PathParser.createPathFromPathData("M5.75 3 L5.75 18.5 L9.75 14.8 L12.55 21 L15.35 19.8 L12.65 13.8 L18.25 13.4 Z")
        "folder" -> PathParser.createPathFromPathData("M3 7 Q3 5 5 5 H9 L11.2 7.2 H19 Q21 7.2 21 9.2 V17 Q21 19 19 19 H5 Q3 19 3 17 Z")
        "pencil" -> PathParser.createPathFromPathData("M5 17 L5 13.1 L14.6 3.5 L18.5 7.4 L8.9 17 Z M3 20.5 H21")
        "phone" -> PathParser.createPathFromPathData("M8 3 H16 Q17.5 3 17.5 4.5 V19.5 Q17.5 21 16 21 H8 Q6.5 21 6.5 19.5 V4.5 Q6.5 3 8 3 Z M10.5 18 H13.5")
        "cast" -> PathParser.createPathFromPathData("M3 8 V6.5 Q3 5 4.5 5 H19.5 Q21 5 21 6.5 V17.5 Q21 19 19.5 19 H14 M3 12 A9 9 0 0 1 12 21 M3 16.5 A4.5 4.5 0 0 1 7.5 21 M3 21 H3.01")
        "refresh" -> PathParser.createPathFromPathData("M21 12 A9 9 0 1 1 18 5.3 M21 3 V8 H16")
        "gear" -> gear()
        "handset" -> PathParser.createPathFromPathData(
            "M22 16.92v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6 19.79 19.79 0 0 1-3.07-8.67A2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72 12.84 12.84 0 0 0 .7 2.81 2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45 12.84 12.84 0 0 0 2.81.7A2 2 0 0 1 22 16.92z"
        )
        "file" -> PathParser.createPathFromPathData("M14 3 H7.5 Q5.5 3 5.5 5 V19 Q5.5 21 7.5 21 H16.5 Q18.5 21 18.5 19 V7.5 Z M14 3 V6.5 Q14 7.5 15 7.5 H18.5")
        "smile" -> PathParser.createPathFromPathData("M12 3 A9 9 0 1 1 12 21 A9 9 0 1 1 12 3 Z M8 14 Q12 18 16 14 M9 9.6 H9.01 M15 9.6 H15.01")
        "clip" -> PathParser.createPathFromPathData("M20.5 11 L12 19.5 A5 5 0 0 1 4.9 12.4 L13.4 3.9 A3.4 3.4 0 0 1 18.2 8.7 L9.7 17.2 A1.8 1.8 0 0 1 7.2 14.7 L15 6.9")
        "send" -> PathParser.createPathFromPathData("M4 4.5 L20.5 12 L4 19.5 L6.6 12 Z")
        "hangup", "hangup2" -> PathParser.createPathFromPathData(
            "M22 16.92v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6 19.79 19.79 0 0 1-3.07-8.67A2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72 12.84 12.84 0 0 0 .7 2.81 2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45 12.84 12.84 0 0 0 2.81.7A2 2 0 0 1 22 16.92z")
        "mic", "micoff" -> PathParser.createPathFromPathData(
            "M12 3 Q9 3 9 6 V12 Q9 15 12 15 Q15 15 15 12 V6 Q15 3 12 3 Z M5.5 11 Q5.5 17.5 12 17.5 Q18.5 17.5 18.5 11 M12 17.5 V21 M8.5 21 H15.5" + (if (k == "micoff") " M4 4 L20 20" else ""))
        "speaker", "speakeroff" -> PathParser.createPathFromPathData(
            "M4 9.5 H8 L13 5.5 V18.5 L8 14.5 H4 Z" + (if (k == "speaker") " M16 9 Q18 12 16 15 M18.5 6.5 Q22 12 18.5 17.5" else " M16.5 9.5 L21.5 14.5 M21.5 9.5 L16.5 14.5"))
        "cam", "camoff" -> PathParser.createPathFromPathData(
            "M3 7.5 Q3 5.5 5 5.5 H13 Q15 5.5 15 7.5 V16.5 Q15 18.5 13 18.5 H5 Q3 18.5 3 16.5 Z M15 10.5 L21 7 V17 L15 13.5" + (if (k == "camoff") " M4 4 L20 20" else ""))
        "minimize" -> PathParser.createPathFromPathData("M4 6 Q4 4 6 4 H13 Q15 4 15 6 V10 Q15 12 13 12 H6 Q4 12 4 10 Z M11 14 H18 Q20 14 20 16 V18 Q20 20 18 20 H13 Q11 20 11 18 Z")
        "check2" -> PathParser.createPathFromPathData("M2 12.8 L6.4 17.2 L15.6 6.8 M10.2 15.2 L12.4 17.2 L21.8 6.8")
        "copy" -> PathParser.createPathFromPathData("M11 9 H19 Q21 9 21 11 V19 Q21 21 19 21 H11 Q9 21 9 19 V11 Q9 9 11 9 Z M5 15 H4 A2 2 0 0 1 2 13 V4 A2 2 0 0 1 4 2 H13 A2 2 0 0 1 15 4 V5")
        "check" -> PathParser.createPathFromPathData("M20 6 L9 17 L4 12")
        "play" -> PathParser.createPathFromPathData("M8.5 5.8 L18 12 L8.5 18.2 Z")
        "music" -> PathParser.createPathFromPathData("M10 19 V7.5 L19 5.5 V17 M10 19 A2.6 2.6 0 1 1 7.4 16.4 A2.6 2.6 0 1 1 10 19 M19 17 A2.6 2.6 0 1 1 16.4 14.4 A2.6 2.6 0 1 1 19 17")
        "star" -> PathParser.createPathFromPathData("M12 4 L14.3 9.2 L20 9.9 L15.9 13.8 L17 19.4 L12 16.7 L7 19.4 L8.1 13.8 L4 9.9 L9.7 9.2 Z")
        "chat" -> PathParser.createPathFromPathData("M4 6 Q4 4 6 4 H18 Q20 4 20 6 V13.5 Q20 15.5 18 15.5 H9.5 L4.8 19.5 V6 Z M8.3 9.8 H8.31 M12 9.8 H12.01 M15.7 9.8 H15.71")
        "grid" -> PathParser.createPathFromPathData("M5 5 H10 V10 H5 Z M14 5 H19 V10 H14 Z M5 14 H10 V19 H5 Z M14 14 H19 V19 H14 Z")
        "android" -> PathParser.createPathFromPathData("M6.5 11.5 A5.5 5 0 0 1 17.5 11.5 M6.5 11.5 V17 Q6.5 19 8.5 19 H15.5 Q17.5 19 17.5 17 V11.5 M9.2 6.8 L10.6 9.2 M14.8 6.8 L13.4 9.2 M10 14 H10.01 M14 14 H14.01")
        "zip" -> PathParser.createPathFromPathData("M14 3 H7.5 Q5.5 3 5.5 5 V19 Q5.5 21 7.5 21 H16.5 Q18.5 21 18.5 19 V7.5 Z M10.8 3 V5.5 H13.2 V3 M10.8 8 H13.2 V10.5 H10.8 Z")
        "search" -> PathParser.createPathFromPathData("M11 5 A6 6 0 1 1 11 17 A6 6 0 1 1 11 5 M15.3 15.3 L20 20")
        "crop" -> PathParser.createPathFromPathData("M6.5 3.5 V6.5 H3.5 M14.5 3.5 H17.5 V6.5 M17.5 14.5 V17.5 H14.5 M6.5 20.5 V17.5 H3.5 M3.5 10.5 H10.5 V17.5 M13.5 6.5 V13.5 H20.5")
        else -> Path()
    }

    /** 8 齿的齿轮外形 + 中心圆孔 */
    private fun gear(): Path {
        val p = Path()
        val cx = 12f
        val cy = 12f
        val teeth = 8
        val rOut = 9.6
        val rIn = 7.3
        val step = 2.0 * PI / teeth
        for (i in 0 until teeth) {
            val a = i * step
            val pts = doubleArrayOf(a - step * 0.30, rIn, a - step * 0.17, rOut, a + step * 0.17, rOut, a + step * 0.30, rIn)
            for (j in 0 until 4) {
                val ang = pts[j * 2]
                val r = pts[j * 2 + 1].toFloat()
                val x = cx + r * cos(ang).toFloat()
                val y = cy + r * sin(ang).toFloat()
                if (i == 0 && j == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
        }
        p.close()
        p.addCircle(cx, cy, 3.1f, Path.Direction.CW)
        return p
    }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height) / 24f
        val ox = (width - 24f * s) / 2f
        val oy = (height - 24f * s) / 2f
        canvas.save()
        canvas.translate(ox, oy)
        canvas.scale(s, s)
        if (kind == "hangup") canvas.rotate(135f, 12f, 12f)        // 听筒倒过来 = 挂断
        if (kind == "windows") {
            paint.style = Paint.Style.FILL
            paint.color = tint
            val g = 1.1f
            canvas.drawRect(RectF(3f, 3.6f, 12f - g, 11.6f), paint)
            canvas.drawRect(RectF(12f + g, 2.6f, 21f, 11.6f), paint)
            canvas.drawRect(RectF(3f, 12.4f, 12f - g, 20.4f), paint)
            canvas.drawRect(RectF(12f + g, 12.4f, 21f, 21.4f), paint)
        } else if (kind == "more") {
            paint.style = Paint.Style.FILL
            paint.color = tint
            canvas.drawCircle(5f, 12f, 1.7f, paint)
            canvas.drawCircle(12f, 12f, 1.7f, paint)
            canvas.drawCircle(19f, 12f, 1.7f, paint)
        } else {
            paint.color = tint
            paint.style = if (filled) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
            canvas.drawPath(path, paint)
            extra?.let {
                paint.style = Paint.Style.STROKE
                canvas.drawPath(it, paint)
            }
        }
        canvas.restore()
    }
}

/** 控制模式下，在观看方手指位置画一个即时反馈圆点（不等对方画面回传，手感更跟手）。 */
class TouchDot(ctx: Context) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 80, 180, 255) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2f * d; color = Color.argb(210, 255, 255, 255)
    }
    private var cx = 0f
    private var cy = 0f
    private var on = false

    init { isClickable = false; isFocusable = false }

    fun at(x: Float, y: Float) { cx = x; cy = y; on = true; invalidate() }
    fun hide() { if (on) { on = false; invalidate() } }

    override fun onDraw(c: Canvas) {
        if (!on) return
        c.drawCircle(cx, cy, 20f * d, fill)
        c.drawCircle(cx, cy, 20f * d, ring)
    }
}

/**
 * 可拖动的悬浮按钮栏：布局不变，**长按（约 0.4 秒）后手指不抬就能拖到屏幕任意位置**，位置会记住。
 * 短按、点击里面的按钮照常工作；拖动期间不会误触按钮（长按触发时给按钮发 CANCEL）；位置始终夹在屏幕内。
 */
class DragBox(ctx: Context, private val prefs: SharedPreferences, private val key: String, private val pill: Boolean = false) : LinearLayout(ctx) {
    private val h = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var refX = 0f
    private var refY = 0f
    private var baseTx = 0f
    private var baseTy = 0f
    private val longPress = Runnable { startDrag() }

    /* 隐藏 / 显示：长按进入「可移动」状态时同时出现一个「隐藏」按钮（已隐藏时是「显示」），点它切换；
     * 隐藏后整条栏消失，只在原处留一小块透明区域，再长按这块区域就会出现「显示」。按钮 4 秒内没人点就收回去。 */
    private var hidden = false
    private var editing = false
    private var savedBg: android.graphics.drawable.Drawable? = null
    private val prevVis = HashMap<View, Int>()
    private val toggle = TextView(ctx).apply {
        styleBarButton(this)
        setTextColor(Color.parseColor("#FFC66D"))
        if (pill) background = ctx.shape(Color.parseColor("#99141A21"), 18f)
        isClickable = true
        setOnClickListener { setHidden(!hidden) }
    }
    private val editEnd = Runnable { endEdit() }

    private fun applyHidden() {
        if (hidden) {
            for (i in 0 until childCount) { val c = getChildAt(i); if (c !== toggle) { prevVis[c] = c.visibility; c.visibility = View.GONE } }
            if (savedBg == null) savedBg = background
            background = null
            minimumWidth = (48 * resources.displayMetrics.density).toInt()
            minimumHeight = (40 * resources.displayMetrics.density).toInt()
        } else {
            for (i in 0 until childCount) { val c = getChildAt(i); if (c !== toggle) c.visibility = prevVis[c] ?: View.VISIBLE }
            prevVis.clear()
            if (savedBg != null) { background = savedBg; savedBg = null }
            minimumWidth = 0
            minimumHeight = 0
        }
        requestLayout()
    }

    fun setHidden(v: Boolean) {
        if (v != hidden) { hidden = v; applyHidden() }
        endEdit()
    }

    /** 每次开始 / 结束查看时调用：回到显示状态（隐藏状态不跨会话保存，免得找不到按钮栏）。 */
    fun resetHidden() { setHidden(false) }

    private fun startEdit() {
        editing = true
        toggle.text = if (hidden) "显示" else "隐藏"
        if (toggle.parent == null) {
            val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
            if (pill) lp.leftMargin = (8 * resources.displayMetrics.density).toInt()
            addView(toggle, lp)
        }
        h.removeCallbacks(editEnd)
        h.postDelayed(editEnd, 4000L)
    }

    private fun endEdit() {
        editing = false
        h.removeCallbacks(editEnd)
        if (toggle.parent === this) removeView(toggle)
    }

    init { isClickable = true }                       // 按钮之间的空隙也由本栏接收，不会穿透到下面的画面

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = false
                if (editing) { h.removeCallbacks(editEnd); h.postDelayed(editEnd, 4000L) }
                downX = ev.rawX; downY = ev.rawY; lastX = downX; lastY = downY
                h.postDelayed(longPress, 400L)
            }
            MotionEvent.ACTION_MOVE -> {
                lastX = ev.rawX; lastY = ev.rawY
                if (!dragging && hypot(lastX - downX, lastY - downY) > slop) h.removeCallbacks(longPress)
            }
        }
        if (dragging) { drag(ev); return true }
        val r = super.dispatchTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) h.removeCallbacks(longPress)
        return r
    }

    private fun cancelChildren() {
        val t = SystemClock.uptimeMillis()
        val c = MotionEvent.obtain(t, t, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        super.dispatchTouchEvent(c)
        c.recycle()
    }

    private fun startDrag() {
        dragging = true
        cancelChildren()
        startEdit()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        parent?.requestDisallowInterceptTouchEvent(true)
        refX = lastX; refY = lastY; baseTx = translationX; baseTy = translationY
        alpha = 0.85f; scaleX = 1.06f; scaleY = 1.06f
    }

    private fun drag(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> moveTo(baseTx + ev.rawX - refX, baseTy + ev.rawY - refY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                alpha = 1f; scaleX = 1f; scaleY = 1f
                val p = parent as? View ?: return
                if (p.width > 0 && p.height > 0) {
                    prefs.edit().putFloat("pos_${key}_x", translationX / p.width).putFloat("pos_${key}_y", translationY / p.height).apply()
                }
            }
        }
    }

    private fun moveTo(tx: Float, ty: Float) {
        val p = parent as? View ?: return
        val minX = -left.toFloat()
        val maxX = (p.width - left - width).toFloat()
        val minY = -top.toFloat()
        val maxY = (p.height - top - height).toFloat()
        translationX = tx.coerceIn(minOf(minX, maxX), maxOf(minX, maxX))
        translationY = ty.coerceIn(minOf(minY, maxY), maxOf(minY, maxY))
    }

    /** 按记住的位置摆放（屏幕尺寸 / 方向变化后重新夹进屏幕内）。 */
    fun restore() {
        if (dragging) return
        val p = parent as? View ?: return
        if (p.width <= 0 || width <= 0 || !prefs.contains("pos_${key}_x")) return
        moveTo(prefs.getFloat("pos_${key}_x", 0f) * p.width, prefs.getFloat("pos_${key}_y", 0f) * p.height)
    }

    override fun onSizeChanged(w: Int, h2: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h2, ow, oh)
        post { restore() }
    }
}
