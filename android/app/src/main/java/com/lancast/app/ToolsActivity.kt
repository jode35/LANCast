package com.lancast.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ztools.app.ShareBus
import com.ztools.app.core.Prefs
import com.ztools.app.tools.ToolContext
import com.ztools.app.tools.ToolRegistry
import com.ztools.app.tools.ZTool
import com.ztools.app.ui.theme.LancastTheme

/**
 * 工具栏：从瞬流首页顶栏「工具」入口进来。
 * 先是工具栏页（按大分类分块，每块内是 3 列白底细边卡片），点一个工具就进它的界面，
 * 返回回到工具栏。工具界面直接复用工具的 Screen，只套一个最小宿主。
 */
class ToolsActivity : ComponentActivity() {
    companion object {
        /** 直接打开指定工具（ToolRegistry 的 id，如 ToolRegistry.VIDEO）。 */
        const val EXTRA_OPEN_TOOL = "open_tool"
        /** 随工具一起带入的分享文本（经 ShareBus 送给视图解析）。 */
        const val EXTRA_SHARED_TEXT = "shared_text"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this) // 视频解析工具用的 SharedPreferences（原来在应用启动时初始化）
        // 从别的 App 分享纯文字进来：经 ShareBus 送给视图解析，打开即自动填入并解析。
        intent.getStringExtra(EXTRA_SHARED_TEXT)?.takeIf { it.isNotBlank() }?.let {
            ShareBus.pending.value = it
        }
        val initialTool = intent.getStringExtra(EXTRA_OPEN_TOOL)?.let { ToolRegistry.find(it) }
        setContent { ToolsApp(onClose = { finish() }, initialTool = initialTool) }
    }
}

/** ZTool 没有分类字段，分类按 tool id 在这里硬编码。 */
private val SECTIONS: List<Pair<String, List<String>>> = listOf(
    "图片处理" to listOf(
        ToolRegistry.IMAGE_STITCH, ToolRegistry.WATERMARK, ToolRegistry.MIRAGE,
        ToolRegistry.BLUR, ToolRegistry.ROUND_PIC, ToolRegistry.SKETCH,
        ToolRegistry.SOLID_COLOR, ToolRegistry.TEXT_IMAGE,
    ),
    "设计配色" to listOf(
        ToolRegistry.ARGB, ToolRegistry.GRADIENT, ToolRegistry.IMAGE_COLOR,
        ToolRegistry.MD_COLOR, ToolRegistry.WEB_CODE,
    ),
    "文本处理" to listOf(
        ToolRegistry.NUMBER_SCRIPT, ToolRegistry.MORSE, ToolRegistry.RC4,
        ToolRegistry.BASE64, ToolRegistry.SPECIAL_TEXT,
    ),
    "休闲娱乐" to listOf(
        ToolRegistry.GRID_PAINT, ToolRegistry.DRAW_BOARD,
    ),
    "常用工具" to listOf(
        ToolRegistry.QR_CODE, ToolRegistry.MEDIA_LINK, ToolRegistry.SHORT_URL,
        ToolRegistry.VIDEO, ToolRegistry.VIDEO_LOSSLESS,
    ),
)

/** 顶栏沿用瞬流配色（Ui.kt 的 C.*），不动。 */
private val LancastCard = Color.White
private val LancastInk = Color(0xFF0E1A24)

/**
 * 工具栏独立配色：Airbnb 模板（design-md/airbnb/DESIGN.md），与瞬流主界面脱开，
 * 只用于工具栏页。白底 canvas、ink 文字；主色 Rausch 珊瑚红只用在工具数 pill 上。
 */
private val ToolbarSurface = Color(0xFFFFFFFF)
private val ToolbarOnSurface = Color(0xFF222222)
private val ToolbarOnSurfaceVariant = Color(0xFF6A6A6A)
private val ToolbarHairline = Color(0xFFDDDDDD)
private val ToolbarHairlineSoft = Color(0xFFEBEBEB)
private val ToolbarChip = Color(0xFFF2F2F2)
private val ToolbarRausch = Color(0xFFFF385C)
private val ToolbarOnRausch = Color(0xFFFFFFFF)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolsApp(onClose: () -> Unit, initialTool: ZTool? = null) {
    var currentTool by remember { mutableStateOf<ZTool?>(initialTool) }
    // 系统返回键：在工具页里先回工具栏，在工具栏里退出本页。
    BackHandler(enabled = currentTool != null) { currentTool = null }
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = ToolbarRausch,
            onPrimary = ToolbarOnRausch,
            primaryContainer = ToolbarChip,
            onPrimaryContainer = ToolbarOnSurface,
            secondaryContainer = ToolbarChip,
            background = ToolbarSurface,
            surface = ToolbarSurface,
            surfaceContainer = ToolbarSurface,
            onSurface = ToolbarOnSurface,
            onSurfaceVariant = ToolbarOnSurfaceVariant,
            outlineVariant = ToolbarHairlineSoft,
        ),
    ) {
        // v16 动效：工具栏 <-> 工具页切换 = 淡入 + 轻微横滑（Motion 的页面切换思路，280ms 收尾）
        AnimatedContent(
            targetState = currentTool,
            transitionSpec = {
                // v17.6 Q 弹：工具切换改弹簧滑动（落点带回弹），淡入保持短而稳
                (fadeIn(tween(200)) + slideInHorizontally(
                    animationSpec = androidx.compose.animation.core.spring(
                        dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                        stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                    )
                ) { it / 8 })
                    .togetherWith(fadeOut(tween(160)))
            },
            label = "toolSwitch",
        ) { tool ->
            if (tool == null) {
                Scaffold(
                    containerColor = ToolbarSurface,
                    topBar = {
                        TopAppBar(
                            title = { Text("工具栏", fontWeight = FontWeight.Bold) },
                            navigationIcon = {
                                IconButton(onClick = onClose) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = LancastCard,
                                titleContentColor = LancastInk,
                                navigationIconContentColor = LancastInk,
                            ),
                        )
                    },
                ) { padding ->
                    ToolbarGrid(
                        modifier = Modifier.padding(padding),
                        onOpenTool = { currentTool = it },
                    )
                }
            } else {
                ToolHost(tool = tool, onBack = { currentTool = null })
            }
        }
    }
}

/** 工具栏页：工具数 pill + 分类标题 + 3 列白底细边卡片网格。 */
@Composable
private fun ToolbarGrid(modifier: Modifier = Modifier, onOpenTool: (ZTool) -> Unit) {
    val byId = remember { ToolRegistry.tools.associateBy { it.id } }
    // v17.5：整个网格只在打开时整体淡入上浮一次（单个动画），滑动过程零动画，保证丝滑
    var gridIn by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { gridIn = true }
    val gridAlpha by animateFloatAsState(if (gridIn) 1f else 0f, tween(260), label = "gridAlpha")
    val gridDy by animateFloatAsState(if (gridIn) 0f else 20f, tween(260), label = "gridDy")
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = modifier.fillMaxSize().background(ToolbarSurface)
            .graphicsLayer { alpha = gridAlpha; translationY = gridDy },
        // Airbnb 网格：3 列，页面左右边距 16dp，横竖槽距 16dp；
        // 顶部留 16dp（工具数 pill 上方），底部留 32dp，滑到底不贴边。
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 32.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
    ) {
        // Airbnb 工具数 pill（button-pill-rausch token）：Rausch 底 + 白字，14sp / Medium，
        // 内边距横 20dp 竖 10dp，全圆；Rausch 只用在这里。
        item(span = { GridItemSpan(3) }) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
                Box(
                    modifier = Modifier.background(ToolbarRausch, CircleShape)
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "25 个工具",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = ToolbarOnRausch,
                    )
                }
            }
        }
        for ((sectionTitle, ids) in SECTIONS) {
            val tools = ids.mapNotNull { byId[it] }
            if (tools.isEmpty()) continue
            item(span = { GridItemSpan(3) }) {
                // Airbnb 分区标题 = display-lg（22sp / Medium 500，ink）+ hairline-soft 分隔线：
                // 上 24dp，标题下 12dp 是分隔线、线下 16dp 到网格。
                // 字阶与工具名（14sp）拉开 8sp。
                Column {
                    Text(
                        text = sectionTitle,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Medium,
                        color = ToolbarOnSurface,
                        modifier = Modifier.padding(top = 24.dp),
                    )
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp)
                            .height(1.dp).background(ToolbarHairlineSoft),
                    )
                }
            }
            items(tools, key = { it.id }, contentType = { "tool" }) { tool ->
                ToolButton(tool = tool, onClick = { onOpenTool(tool) })
            }
        }
    }
}

/**
 * 一张 Airbnb 卡片：图标 chip + 工具名（最多两行，名字保证完整显示）。
 * Airbnb 卡片（property-card 写法）：白底 + 1px hairline 细边 + 14dp 圆角，无阴影；
 * 图标装进 48dp 圆形 chip（surface-strong #F2F2F2 底 + ink 图标，rounded full），图标 24dp；
 * 工具名 14sp / Medium 500、ink；卡片不固定高度（随内容自然长，字号放大也不裁字），
 * 内边距横 12dp 竖 16dp，图标与文字间距 12dp。
 * 字阶：分区标题 22sp — 工具名 14sp，层级差 8sp。
 */
@Composable
private fun ToolButton(tool: ZTool, onClick: () -> Unit) {
    // v17.5 丝滑修复：删掉逐卡入场动画——滑动时每个新露出的卡片都跑 420ms 动画，
    // 快速滑动时几十个动画同时抢帧 = 肉眼卡顿。入场改由网格整体播一次（见 ToolbarGrid），
    // 卡片本身只保留按压弹簧（只在按的那张卡上跑，开销可忽略）。
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        if (pressed) 0.92f else 1f,
        animationSpec = androidx.compose.animation.core.spring(
            dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
            stiffness = androidx.compose.animation.core.Spring.StiffnessMedium
        ),
        label = "toolPress"
    )
    Surface(
        modifier = Modifier.fillMaxWidth()
            .graphicsLayer {
                scaleX = pressScale
                scaleY = pressScale
            }
            .clickable(interactionSource = interaction, indication = LocalIndication.current, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = ToolbarSurface,
        border = BorderStroke(1.dp, ToolbarHairline),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        ) {
            Box(
                modifier = Modifier.size(48.dp).background(ToolbarChip, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = tool.icon,
                    contentDescription = null,
                    tint = ToolbarOnSurface,
                    modifier = Modifier.size(24.dp),
                )
            }
            Text(
                text = tool.title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = ToolbarOnSurface,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

/**
 * 工具宿主：最小包装。
 * 自带顶栏的工具（fullScreen = true：视图解析、图片/视频转链接、链接二维码互转）
 * 直接渲染，返回键由它自己接；其余工具套统一顶栏 + 提示条。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolHost(tool: ZTool, onBack: () -> Unit) {
    val snackbar = remember { SnackbarHostState() }
    val ctx = remember(tool, onBack) {
        ToolContext(snackbar, sharedText = null, consumeSharedText = {}, onBack = onBack)
    }
    // 工具界面保持自己的主题（暖色），工具栏页用独立的 Airbnb 配色（见文件顶部 Toolbar*）。
    LancastTheme {
        if (tool.fullScreen) {
            tool.content(ctx)
        } else {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(tool.title) },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                            }
                        },
                    )
                },
                snackbarHost = { SnackbarHost(snackbar) },
            ) { padding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                ) {
                    tool.content(ctx)
                }
            }
        }
    }
}
