package com.lancast.app.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.os.Build
import android.view.WindowInsetsController
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import java.util.Locale

/** 界面用到的颜色与小工具（全部用代码绘制，不依赖资源文件）。 */
object Ui {
    // v17.15 瞬浏视界按 Apple DESIGN.md 重做：唯一强调色 Action Blue #0066CC（只给可点元素），其余全是墨色/羊皮纸/发丝线
    val PRIMARY: Int = 0xFF0066CC.toInt()   // Apple Action Blue：唯一的品牌互动色
    val PRIMARY_LIGHT: Int = 0xFFF5F5F7.toInt()   // 羊皮纸（选中态等的中性浅底，不引入第二个色调）
    val GREEN: Int = 0xFF1E9E57.toInt()
    val GREEN_LIGHT: Int = 0xFFE3F5EA.toInt()
    val RED: Int = 0xFFD93025.toInt()
    val RED_LIGHT: Int = 0xFFFDE8E7.toInt()
    val ORANGE: Int = 0xFFF28B1C.toInt()
    val TEXT: Int = 0xFF1D1D1F.toInt()   // Apple Ink 近黑
    val TEXT_SUB: Int = 0xFF333333.toInt()   // Ink Muted 80
    val DIVIDER: Int = 0xFFE0E0E0.toInt()   // Hairline 发丝线
    val WHITE: Int = 0xFFFFFFFF.toInt()
    val SURFACE: Int = 0xFFF5F5F7.toInt()   // Parchment 羊皮纸
    /** 浏览器外框（地址栏 / 工具栏 / 起始页）的底色。 */
    val CHROME: Int = 0xFFF5F5F7.toInt()   // Parchment 羊皮纸（页面画布）
    val ICON: Int = 0xFF1D1D1F.toInt()
    val ICON_DIM: Int = 0xFF7A7A7A.toInt()   // Ink Muted 48（次要图标/提示字）
    /** 按压涟漪：墨色 12%。 */
    val RIPPLE: Int = 0x14000000   // 纯黑 8%，不带色调

    /** Apple 字重阶梯只有 300/400/600/700（刻意没有 500）：小标题/按钮用 600。 */
    val MEDIUM: Typeface = Typeface.create(Typeface.DEFAULT, 600, false)
    /** 起始页问候语：v17 起不用衬线体（那是旧版「AI 味」的来源之一），用无衬线粗体。保留字段名免得改调用点。 */
    val DISPLAY: Typeface = Typeface.create(Typeface.DEFAULT, 600, false)   // Apple 展示字重 600 + 负字距

    /** 站点徽标色对（浅底 → 深字），按域名取，同一个站点颜色永远一样。 */
    // v17.3：彻底去渐变——浅色平底 + 同色系深色字，现代极简（类 Safari 收藏格）
    // Apple 规范：不给界面元素分配彩虹色。收藏徽标一律白底 + 墨字 + 发丝描边，像画廊标签一样安静
    val BADGES: List<Pair<Int, Int>> = listOf(
        0xFFFFFFFF.toInt() to 0xFF1D1D1F.toInt()
    )
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun roundRect(color: Int, radius: Float, topOnly: Boolean = false): GradientDrawable {
    val d = GradientDrawable()
    d.setColor(color)
    if (topOnly) d.setCornerRadii(floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f))
    else d.setCornerRadius(radius)
    return d
}

/** 带按压涟漪的背景。[content] 为底色（可空），[radius] 为涟漪边界的圆角。 */
fun rippleOf(content: Drawable?, radius: Float = 0f): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(Ui.RIPPLE), content, roundRect(0xFF000000.toInt(), radius))

/** 站点徽标底：按 [key]（域名）挑一组色，平底圆角方块 + 一圈极浅的同色描边。 */
fun Context.badge(key: String, radiusDp: Int): GradientDrawable {
    val p = Ui.BADGES[(key.hashCode() and 0x7fffffff) % Ui.BADGES.size]
    val d = GradientDrawable()
    d.setColor(p.first)
    d.setCornerRadius(dp(radiusDp).toFloat())
    d.setStroke(dp(1), (p.second and 0x00FFFFFF) or 0x26000000)
    return d
}

/** 站点徽标的字色（与 badge() 同一组色的深色端）。 */
fun badgeInk(key: String): Int {
    val p = Ui.BADGES[(key.hashCode() and 0x7fffffff) % Ui.BADGES.size]
    return p.second
}

private val pressIn = DecelerateInterpolator()
private val pressOut = OvershootInterpolator(2.4f)

/** 按下时轻轻缩一点，松手时带一点回弹。不拦截触摸，点击 / 长按照常工作。 */
@SuppressLint("ClickableViewAccessibility")
fun View.pressFeedback(scale: Float = 0.95f) {
    bPressHandled.add(this)
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(scale).scaleY(scale).setDuration(90).setInterpolator(pressIn).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(240).setInterpolator(pressOut).start()
        }
        false
    }
}

/**
 * v17 浏览器按压分型（与主界面 PressKind 对齐思路，但浏览器自成一套数值）：
 * ICON 图标钮缩得最深回弹最强 / CHIP 胶囊压扁 squash / ROW 整行只沉不缩 /
 * CARD 卡片轻缩 + 下沉 2dp / PRIMARY 主钮深缩强回弹 / FAB 悬浮主钮深缩。
 */
enum class BPress { ICON, CHIP, ROW, CARD, PRIMARY, FAB }

/* 已接过按压反馈的控件登记表（弱引用）。pressFeedback() 接过的会登记，兜底不再叠加。 */
private val bPressHandled: MutableSet<View> =
    java.util.Collections.newSetFromMap(java.util.WeakHashMap())

@SuppressLint("ClickableViewAccessibility")
fun View.pressFeedback(kind: BPress) {
    bPressHandled.add(this)
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val a = v.animate().setDuration(90).setInterpolator(pressIn)
                when (kind) {
                    BPress.ICON -> a.scaleX(0.78f).scaleY(0.78f)
                    BPress.CHIP -> a.scaleX(0.92f).scaleY(0.80f)
                    BPress.ROW -> a.scaleX(0.97f).scaleY(0.97f).alpha(0.6f)
                    BPress.CARD -> a.scaleX(0.95f).scaleY(0.95f).translationY(3f)
                    BPress.PRIMARY -> a.scaleX(0.90f).scaleY(0.90f)
                    BPress.FAB -> a.scaleX(0.82f).scaleY(0.82f)
                }
                a.start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val a = v.animate().setDuration(300)
                    .setInterpolator(if (kind == BPress.ROW) DecelerateInterpolator(2f) else pressOut)
                a.scaleX(1f).scaleY(1f).alpha(1f).translationY(0f).start()
            }
        }
        false
    }
}

/** v17.1 兜底：给视界里有点击监听但还没有按压反馈的控件补上；大的按卡片、小的按芯片。需在布局完成后调用（post 里）。 */
fun View.applyBPressFallback() {
    if (isClickable && hasOnClickListeners() && !bPressHandled.contains(this) &&
        this !is android.widget.EditText && this !is android.webkit.WebView
    ) {
        val d = resources.displayMetrics.density
        pressFeedback(if (height > 56 * d || width > 160 * d) BPress.CARD else BPress.CHIP)
    }
    if (this is android.view.ViewGroup) {
        for (i in 0 until childCount) getChildAt(i).applyBPressFallback()
    }
}

/** 圆角小按钮（文字 + 底色）。 */
fun Context.pill(text: String, fg: Int, bg: Int, onClick: () -> Unit): TextView {
    val t = TextView(this)
    t.text = text
    t.setTextColor(fg)
    t.textSize = 13f
    t.typeface = Ui.MEDIUM
    t.gravity = Gravity.CENTER
    t.setPadding(dp(16), dp(7), dp(16), dp(7))
    t.background = rippleOf(roundRect(bg, dp(16).toFloat()), dp(16).toFloat())
    t.pressFeedback(BPress.CHIP)
    t.setOnClickListener { onClick() }
    return t
}

/** 去掉文件名里的非法字符并限制长度。 */
fun safeName(s: String, max: Int = 60): String =
    s.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(max).trim('.', ' ')

fun formatSize(b: Long): String {
    if (b < 0) return "未知大小"
    val k = 1024.0
    return when {
        b < 1024 -> "$b B"
        b < 1024L * 1024 -> String.format(Locale.US, "%.1f KB", b / k)
        b < 1024L * 1024 * 1024 -> String.format(Locale.US, "%.1f MB", b / k / k)
        else -> String.format(Locale.US, "%.2f GB", b / k / k / k)
    }
}

fun formatDuration(sec: Double): String {
    val s = sec.toLong()
    val h = s / 3600
    val m = s % 3600 / 60
    val ss = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, ss)
    else String.format(Locale.US, "%02d:%02d", m, ss)
}

/** 细进度条。fraction < 0 表示进度未知（画一条半透明满条）。 */
class ProgressLine(ctx: Context) : View(ctx) {
    var fraction: Float = 0f
    var color: Int = Ui.PRIMARY
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2f
        paint.color = 0xFFE6E8EE.toInt()
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, paint)
        paint.color = color
        if (fraction < 0f) {
            paint.alpha = 90
            canvas.drawRoundRect(rect, r, r, paint)
            paint.alpha = 255
        } else if (fraction > 0f) {
            rect.set(0f, 0f, maxOf(h, w * minOf(fraction, 1f)), h)
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }
}

/** 状态栏 / 导航栏改成浅底深色图标（需在 setContentView 之后调用）。[color] 默认白色。 */
@Suppress("DEPRECATION")
fun Activity.lightBars(color: Int = Ui.WHITE) {
    window.statusBarColor = color
    window.navigationBarColor = color
    if (Build.VERSION.SDK_INT >= 30) {
        val m = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(m, m)
    } else {
        val d = window.decorView
        d.systemUiVisibility = d.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }
}
