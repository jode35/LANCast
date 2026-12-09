package com.lancast.app

import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

/**
 * 瞬流 v16 全局动效（安卓 View 体系共用）。
 *
 * 灵感来源（GitHub 高星项目，只借鉴曲线与编排，不引入外部依赖）：
 *  - Anime.js（约 75k 星）：stagger 逐个错峰入场
 *  - Motion / Framer Motion（约 33k 星）：弹簧按压回弹、页面 fade+slide 切换
 *  - Material Motion：FastOutSlowIn 标准曲线、容器/页面 300–450ms 短时过渡
 *
 * 原则：精致、简洁。只动 alpha / translation / scale（不触发布局重排）；
 * 时长 90–450ms；入场只在首次显示/切页时播，不在滚动复用、不在数据刷新时重播，
 * 免得列表一刷新满屏乱动。系统动画时长缩放为 0（开发者选项关动画）时，
 * ViewPropertyAnimator 会自动按缩放走，无需另判。
 */

/* 用框架自带的 DecelerateInterpolator 当 easeOut（不新增任何依赖，效果等价于 FastOutSlowIn 的收尾感） */
private val MOTION_EASE = DecelerateInterpolator(1.8f)
private val MOTION_SPRING = OvershootInterpolator(2.1f)

private fun View.dpF(v: Float): Float = v * resources.displayMetrics.density

/** 单个元素入场：淡入 + 轻微上浮 + 从 0.98 放大到 1。index 是错峰序号。 */
fun View.motionEnter(index: Int = 0, dyDp: Float = 16f) {
    animate().cancel()
    alpha = 0f
    translationY = dpF(dyDp)
    scaleX = 0.98f
    scaleY = 0.98f
    animate()
        .alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
        .setStartDelay((index.coerceIn(0, 14) * 45L))
        .setDuration(420)
        .setInterpolator(MOTION_EASE)
        .start()
}

/** 容器内子元素逐个错峰入场（最多前 16 个，超出的直接显示，避免长列表等太久）。 */
fun ViewGroup.motionStagger(max: Int = 16) {
    for (i in 0 until childCount) {
        val c = getChildAt(i)
        if (i < max) c.motionEnter(i) else c.animate().cancel()
    }
}

/** 切页入场：整页淡入 + 轻滑 + 微缩放，落点带一点弹簧（Q 弹但只动 transform/opacity，不卡）。 */
fun View.motionPageIn() {
    animate().cancel()
    alpha = 0f
    translationX = dpF(18f)
    scaleX = 0.985f
    scaleY = 0.985f
    animate()
        .alpha(1f).translationX(0f).scaleX(1f).scaleY(1f)
        .setDuration(340)
        .setInterpolator(OvershootInterpolator(1.1f))
        .withEndAction { alpha = 1f; translationX = 0f; scaleX = 1f; scaleY = 1f }
        .start()
}

/** 弹窗 / 徽标弹出：从 0.9 带轻回弹放大。 */
fun View.motionPop() {
    animate().cancel()
    scaleX = 0.9f
    scaleY = 0.9f
    alpha = 0f
    animate()
        .scaleX(1f).scaleY(1f).alpha(1f)
        .setDuration(260)
        .setInterpolator(MOTION_SPRING)
        .start()
}

/**
 * v17 按压类型：全软件按钮按「角色」分型，严禁一种动画打天下。
 * STD 普通按钮 / PRIMARY 主按钮（缩得深、回弹强）/ ICON 图标钮（缩得最深、无位移）/
 * CHIP 胶囊小钮（压扁感 squash）/ ROW 整行（几乎不缩，只沉一点 + 变淡）/ DANGER 危险钮（不回弹、干脆利落）。
 */
enum class PressKind { STD, PRIMARY, ICON, CHIP, ROW, DANGER }

/** 按类型执行按下/松手动效。down=true 是按下，false 是松手/取消。 */
fun View.motionPress(kind: PressKind, down: Boolean) {
    animate().cancel()
    if (down) {
        val (sx, sy, a, dur) = when (kind) {
            PressKind.PRIMARY -> floatArrayOf(0.90f, 0.90f, 0.90f, 110f)
            PressKind.ICON -> floatArrayOf(0.78f, 0.78f, 0.80f, 90f)
            PressKind.CHIP -> floatArrayOf(0.92f, 0.80f, 0.92f, 100f)
            PressKind.ROW -> floatArrayOf(0.97f, 0.97f, 0.60f, 120f)
            PressKind.DANGER -> floatArrayOf(0.94f, 0.94f, 0.75f, 90f)
            PressKind.STD -> floatArrayOf(0.93f, 0.93f, 0.80f, 100f)
        }
        animate().scaleX(sx).scaleY(sy).alpha(a).setDuration(dur.toLong()).setInterpolator(MOTION_EASE).start()
    } else {
        val interp = when (kind) {
            PressKind.PRIMARY -> OvershootInterpolator(2.6f)
            PressKind.ICON -> OvershootInterpolator(3.2f)
            PressKind.CHIP -> OvershootInterpolator(2.0f)
            PressKind.DANGER, PressKind.ROW -> DecelerateInterpolator(2f)
            PressKind.STD -> MOTION_SPRING
        }
        animate().scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(if (kind == PressKind.DANGER) 150 else 300)
            .setInterpolator(interp).start()
    }
}

/* 已接过按压反馈的控件登记表（弱引用，不防碍回收）。click() 接过的控件会登记，
   兜底就不会再给它叠一层反馈。 */
private val pressHandled: MutableSet<View> =
    java.util.Collections.newSetFromMap(java.util.WeakHashMap())

fun View.markPressHandled() {
    pressHandled.add(this)
}

fun View.hasPressFeedback(): Boolean = pressHandled.contains(this)

/**
 * v17.1 兜底：给整棵视图树里「有点击监听但还没有按压反馈」的控件补上默认按压动效。
 * 只认 hasOnClickListeners()：手势类控件（看图器、拖动手柄等）一般不设点击监听，
 * 不会被误伤；click() 登记过的跳过；输入框、WebView 跳过。页面重建后再调一次即可覆盖新控件。
 */
fun View.applyPressFallback(kind: PressKind = PressKind.STD) {
    if (isClickable && hasOnClickListeners() && !hasPressFeedback() &&
        this !is android.widget.EditText && this !is android.webkit.WebView
    ) {
        markPressHandled()
        setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> v.motionPress(kind, true)
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> v.motionPress(kind, false)
            }
            false
        }
    }
    if (this is ViewGroup) {
        for (i in 0 until childCount) getChildAt(i).applyPressFallback(kind)
    }
}

/** 按下：轻缩 + 变淡（配合 click() 使用，不拦截触摸）。 */
fun View.motionPressDown() {
    animate().cancel()
    animate().scaleX(0.96f).scaleY(0.96f).alpha(0.82f)
        .setDuration(90).setInterpolator(MOTION_EASE).start()
}

/** 松手 / 取消：带一点回弹恢复。恢复 alpha 时注意：调用方若另用 alpha 表示状态（如二维码无网时 0.25），
 * 不要走这个函数 —— 目前只有 click() 的普通按钮用，按钮本身不拿 alpha 表状态。 */
fun View.motionPressUp() {
    animate().cancel()
    animate().scaleX(1f).scaleY(1f).alpha(1f)
        .setDuration(230).setInterpolator(MOTION_SPRING).start()
}
