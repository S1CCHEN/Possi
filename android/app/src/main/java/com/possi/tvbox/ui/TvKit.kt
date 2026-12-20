package com.possi.tvbox.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/* ==========================================================================
   原生电视端 UI 基础层
   --------------------------------------------------------------------------
   网页版的尺寸全部写成 rem：app.js 的 fitRoot() 把根字号设成 `舞台宽/100 × ui`，
   也就是 **1rem = 1% 屏宽**（1920 宽时 = 16px）；ui 是「界面字号」档位
   标准 1 / 大 1.04 / 特大 1.08，缩放的是盒子。
   文字再乘一层 --tsp（标准 1 / 大 1.06 / 特大 1.13），只放大字、不放大盒子。
   （别再按 base.css 里的 .8333vw 算：那行会被 JS 覆盖，真机实测 1rem = 1% 宽）
   ========================================================================== */

class Rem(widthDp: Float, private val rootScale: Float = 1f, private val fontScale: Float = 1f) {
    /** 1rem 对应的 dp：网页版 app.js 的 fitRoot() 是 `w / 100 * ui`，即 1rem = 1% 屏宽 */
    val u: Dp = (widthDp * 0.01f * rootScale).dp

    /** rem 数值 → dp */
    fun r(v: Float): Dp = u * v

    /** rem 数值 → 字号 sp（额外乘 --tsp） */
    fun sp(v: Float): TextUnit = (u.value * v * fontScale).sp
}

val LocalRem = compositionLocalOf { Rem(1280f) }

/* base.css 的 :root 颜色令牌，一一对应，别在这里自创色值 */
object Tok {
    val bg = Color(0xFF07070A)
    val bgSoft = Color(0xFF0D0D11)
    val ink = Color.White
    val ink2 = Color(0xC2FFFFFF)   // .76
    val ink3 = Color(0x85FFFFFF)   // .52
    val ink4 = Color(0x52FFFFFF)   // .32

    val line = Color(0x1AFFFFFF)        // .10
    val lineStrong = Color(0x2EFFFFFF)  // .18

    val hudGlass = Color(0x38121316)    // rgba(18,19,22,.22)
    val hudLine = Color(0x1FFFFFFF)     // .12

    val liteGlass = Color(0x42FFFFFF)   // .26
    val liteLine = Color(0x7AFFFFFF)    // .48

    val invertBg = Color(0xFFFFFFFF)
    val invertInk = Color(0xFF0D0D0F)

    val t1 = Color(0xEBFFFFFF)   // .92
    val t2 = Color(0x9EFFFFFF)   // .62
    val t3 = Color(0x80FFFFFF)   // .50
    val t4 = Color(0x57FFFFFF)   // .34

    val badgeRed = Color(0xFFFF3B30)
    val posterFallbackTop = Color(0xFF242832)
    val posterFallbackMid = Color(0xFF191C23)
    val posterFallbackBottom = Color(0xFF12141A)
}

private val easeOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * 焦点自动滚动闸门
 * ------------------------------------------------------------------
 * 启动时用代码把焦点放到 Hero 的「播放」上，这一下不应该把整页滚到底；
 * 只有用户真的按过方向键之后，获焦才需要 bringIntoView。
 */
object FocusGate {
    @Volatile
    var userMoved: Boolean = false
}

/* ==========================================================================
   遥控焦点
   --------------------------------------------------------------------------
   网页版有 735 行 focus.js 自己管焦点与滚动；原生这边先交给 Compose 的
   焦点系统，配两件事：
     1. 获得焦点时 bringIntoView —— 上下滚整页、左右滚单行都靠它；
     2. 确认键（DPAD_CENTER / ENTER）触发点击。
   ========================================================================== */

@Composable
fun Modifier.tvFocus(
    onClick: (() -> Unit)? = null,
    autoScroll: Boolean = true,
    onFocusChange: ((Boolean) -> Unit)? = null
): Modifier {
    val requester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(focused) {
        if (focused && autoScroll && FocusGate.userMoved) requester.bringIntoView()
    }
    var m = this
        .bringIntoViewRequester(requester)
        .onFocusChanged {
            focused = it.isFocused
            onFocusChange?.invoke(it.isFocused)
        }
        .focusable()
    if (onClick != null) {
        m = m.onKeyEvent { e ->
            if (e.type == KeyEventType.KeyUp &&
                (e.key == Key.DirectionCenter || e.key == Key.Enter)
            ) {
                onClick(); true
            } else false
        }
    }
    return m
}

/** 遥控焦点获焦后用于绘制描边的状态 */
@Composable
fun rememberFocusState(): Pair<Boolean, Modifier> {
    var focused by remember { mutableStateOf(false) }
    return focused to Modifier.onFocusChanged { focused = it.isFocused }
}

/**
 * 进页把焦点按到某个节点上。
 * 页面是异步铺数据的：节点还没挂上时 requestFocus 会抛「FocusRequester is not initialized」，
 * 以前一个 runCatching 吞掉就再也不管了 —— 结果整页一个焦点都没有，遥控按哪都没反应。
 * 这里等两帧再试，最多试 1.5 秒；用户自己按了方向键就停手，不跟人抢。
 */
@Composable
fun RequestFocusWhenReady(requester: FocusRequester, tries: Int = 15) {
    LaunchedEffect(requester) {
        repeat(tries) {
            if (runCatching { requester.requestFocus() }.isSuccess) return@LaunchedEffect
            if (FocusGate.userMoved) return@LaunchedEffect
            kotlinx.coroutines.delay(100)
        }
    }
}

/* ==========================================================================
   玻璃 / 胶囊
   --------------------------------------------------------------------------
   安卓 8 的 WebView 不支持 backdrop-filter，网页版在真机上本来就只有
   半透明底色 + 发丝边（theme.css 的 @supports 降级分支）。原生这里按同一
   降级后的观感画，等后面做预模糊背景位图再补真模糊。
   ========================================================================== */

@Composable
fun HudPill(
    rem: Rem,
    shape: Shape = RoundedCornerShape(percent = 50),
    modifier: Modifier = Modifier,
    focused: Boolean = false,
    content: @Composable BoxScope.() -> Unit
) {
    val bg = if (focused) Tok.invertBg else Tok.hudGlass
    val lineColor = if (focused) Color.Transparent else Tok.hudLine
    Box(
        modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, lineColor, shape),
        contentAlignment = Alignment.Center,
        content = content
    )
}

/* ==========================================================================
   顶栏（base.css .topbar）
   --------------------------------------------------------------------------
   左：源仓库状态胶囊（3.4rem 高 / 左右 1.55rem / 字 1.2rem）
   中：胶囊导航（内边距 .36rem，导航项 3.25rem 高 / 字 1.35rem / 800）＋ 圆形搜索
   右：时间 + 头像胶囊
   ========================================================================== */

data class NavItem(val key: String, val label: String)

@Composable
fun TopBar(
    rem: Rem,
    navs: List<NavItem>,
    current: String,
    sourceText: String,
    onNav: (String) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    onSources: () -> Unit
) {
    Box(Modifier.fillMaxSize()) {
        /* 顶栏背后垫一层从上往下的深色渐变：首页往下滚以后海报会从顶栏底下穿过，
           导航文字直接压在图上、按了哪个键都看不清。只在最上面 11rem 有存在感，
           不滚动时压在剧照上几乎看不出差别。 */
        Box(
            Modifier
                .fillMaxWidth()
                .height(rem.r(11f))
                .background(
                    Brush.verticalGradient(
                        0f to Color(0x8C07070A),
                        0.55f to Color(0x3D07070A),
                        1f to Color(0x0007070A)
                    )
                )
        )
        Row(
            Modifier
                .fillMaxSize()
                /* 旧版顶栏实测：padding-top 19.2px = 1.5rem，左右 38.4px = 3rem */
                .padding(top = rem.r(1.5f), start = rem.r(3f), end = rem.r(3f)),
            verticalAlignment = Alignment.Top
        ) {
            // 左：源仓库状态
            /* 左右各占一半、各自贴边：中间导航因此不受两侧宽度差影响，
               永远落在屏幕正中（旧版实测 .capsule 中点 = 舞台中点） */
            Box(
                Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
            var srcFocus by remember { mutableStateOf(false) }
            HudPill(
            rem,
            modifier = Modifier
                .height(rem.r(2.6f))
                .tvFocus(onClick = onSources) { srcFocus = it },
            focused = srcFocus
        ) {
            Row(
                Modifier.padding(horizontal = rem.r(1.05f)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(rem.r(0.5f))
            ) {
                Box(
                    Modifier
                        .size(rem.r(0.58f))
                        .clip(CircleShape)
                        .background(if (srcFocus) Tok.invertInk else Color(0xFF7BE38B))
                )
                Text(
                    sourceText,
                    color = if (srcFocus) Tok.invertInk else Tok.ink,
                    fontSize = rem.sp(1.12f),
                    lineHeight = rem.sp(1.3f),
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.01.em,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            }
        }

        /* 中：导航胶囊本体独占居中，搜索圆贴在胶囊右侧、不参与居中
           ------------------------------------------------------------------
           旧版是 .capsule-wrap：.capsule 相对舞台正中，搜索圆挂在它右边。
           用一个自定义 Layout：胶囊先按「总宽 - 胶囊」折半放，保证胶囊中心 = 组中心；
           搜索圆再接在胶囊右缘 + .7rem。父 Row 把这一组居中，于是导航正中、搜索贴右。 */
        var searchFocus by remember { mutableStateOf(false) }
        Layout(
            modifier = Modifier.height(rem.r(2.6f)),
            content = {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(percent = 50))
                        .background(Tok.hudGlass)
                        .border(1.dp, Tok.hudLine, RoundedCornerShape(percent = 50))
                        .padding(rem.r(0.2f)),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(rem.r(0.25f))
                ) {
                    navs.forEach { n ->
                        NavPill(rem, n, current == n.key) { onNav(n.key) }
                    }
                }

                Box(
                    Modifier
                        .size(rem.r(2.6f))
                        .clip(CircleShape)
                        .background(if (searchFocus) Tok.invertBg else Tok.hudGlass)
                        .border(1.dp, if (searchFocus) Color.Transparent else Tok.hudLine, CircleShape)
                        .tvFocus(onClick = onSearch) { searchFocus = it },
                    contentAlignment = Alignment.Center
                ) {
                    SearchGlyph(rem, if (searchFocus) Tok.invertInk else Tok.ink)
                }
            }
        ) { measurables, constraints ->
            val nav = measurables[0].measure(constraints.copy(minWidth = 0, minHeight = 0))
            val search = measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0))
            val gap = rem.r(0.7f).roundToPx()
            val total = nav.width + gap + search.width
            val h = maxOf(nav.height, search.height)
            layout(total, h) {
                /* 胶囊居中：左右给搜索圆留出的空间对称，胶囊中心正好落在组中点 */
                val navX = (total - nav.width) / 2
                nav.placeRelative(navX, (h - nav.height) / 2)
                search.placeRelative(navX + nav.width + gap, (h - search.height) / 2)
            }
        }

        Box(
            Modifier.weight(1f),
            contentAlignment = Alignment.CenterEnd
        ) {
        // 右：时间 + 头像（整颗胶囊是一个焦点）
        /* 旧版 #stage .topbar .topbar-right .hud-pill：
           高 2.6rem、padding 0 .3rem 0 .92rem、gap .56rem；
           时间 .hud-time 字号 1.46rem / 800 / line-height 1 / letter-spacing .01em */
        var clockFocus by remember { mutableStateOf(false) }
        HudPill(
            rem,
            modifier = Modifier
                .height(rem.r(2.6f))
                .tvFocus(onClick = onSettings) { clockFocus = it },
            focused = clockFocus
        ) {
            Row(
                Modifier.padding(start = rem.r(0.92f), end = rem.r(0.3f)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(rem.r(0.56f))
            ) {
                Text(
                    ClockText(),
                    color = if (clockFocus) Tok.invertInk else Tok.ink,
                    fontSize = rem.sp(1.46f),
                    lineHeight = rem.sp(1f),
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.01.em
                )
                Avatar(rem)
            }
        }
        }
        }
    }
}

/** 顶栏时钟：自己每 5 秒刷新一次，只重组这一个 Text，别把整页卷进来 */
@Composable
private fun ClockText(): String {
    var clock by remember { mutableStateOf(nowClock()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(5000)
            clock = nowClock()
        }
    }
    return clock
}

private fun nowClock(): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date())

/* 旧版 .nav-item 实测：高 28px = 2.2rem、padding 0 1.05rem、字号 1.12rem、800 */
@Composable
private fun NavPill(rem: Rem, item: NavItem, isCurrent: Boolean, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(percent = 50)
    Box(
        Modifier
            .height(rem.r(2.2f))
            .clip(shape)
            .background(
                when {
                    focused -> Tok.invertBg
                    isCurrent -> Color(0x0AFFFFFF)
                    else -> Color.Transparent
                }
            )
            .border(
                1.dp,
                if (isCurrent && !focused) Color(0x6BFFFFFF) else Color.Transparent,
                shape
            )
            .tvFocus(onClick = onClick) { focused = it }
            .padding(horizontal = rem.r(1.05f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            item.label,
            color = if (focused) Tok.invertInk else Tok.ink,
            fontSize = rem.sp(1.12f),
            lineHeight = rem.sp(1.3f),
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = 0.01.em,
            maxLines = 1
        )
    }
}

@Composable
private fun Avatar(rem: Rem) {
    Box(
        Modifier
            /* 旧版实测 27px = 2.08rem */
            .size(rem.r(2.08f))
            .clip(CircleShape)
            .background(Color(0xFF0D120D)),
        contentAlignment = Alignment.Center
    ) {
        // logo-mark.svg 的替代：一个极简三角标记，等后面接图片资源再换
        Box(
            Modifier
                .size(rem.r(0.6f))
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(Color(0xFFFFFFFF), Color(0xFF9AA4B0))))
        )
    }
}

/** 搜索放大镜：手画两笔，避免引入图标库依赖 */
@Composable
private fun SearchGlyph(rem: Rem, color: Color) {
    androidx.compose.foundation.Canvas(Modifier.size(rem.r(1.55f))) {
        val r = size.minDimension * 0.34f
        val c = androidx.compose.ui.geometry.Offset(size.width * 0.42f, size.height * 0.42f)
        drawCircle(
            color = color,
            radius = r,
            center = c,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = size.width * 0.1f)
        )
        drawLine(
            color = color,
            start = androidx.compose.ui.geometry.Offset(c.x + r * 0.72f, c.y + r * 0.72f),
            end = androidx.compose.ui.geometry.Offset(size.width * 0.9f, size.height * 0.9f),
            strokeWidth = size.width * 0.1f,
            cap = androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}

/* ==========================================================================
   海报卡（screens.css .poster-card / .rail）
   --------------------------------------------------------------------------
   首页行内：卡宽 17rem、比例 150%（--poster-pad）、圆角 .55rem、
   标题 1.32rem/900 三行截断、底部 62% 暗渐变、左上角角标。
   聚焦：整张放大 1.07 + 细白描边，阴影不放大（网页版实测的取舍）。
   ========================================================================== */

data class Poster(
    val title: String,
    val meta: String = "",
    val badge: String? = null,
    val badgeNew: Boolean = false,
    val artTop: Color = Tok.posterFallbackTop,
    val artBottom: Color = Tok.posterFallbackBottom
)

@Composable
fun PosterCard(
    rem: Rem,
    item: Poster,
    width: Dp,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.07f else 1f,
        animationSpec = tween(180, easing = easeOut),
        label = "posterScale"
    )
    val cardShape = RoundedCornerShape(rem.r(0.55f))
    val height = width * 1.5f

    Box(
        Modifier
            .width(width)
            .height(height)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                shadowElevation = if (focused) rem.r(0.5f).toPx() else rem.r(0.3f).toPx()
                this.shape = cardShape
                clip = true
            }
            .background(Brush.linearGradient(listOf(item.artTop, item.artBottom)))
            .tvFocus(onClick = onClick) { focused = it }
    ) {
        // 底部 62% 暗渐变（.poster-shade）
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.38f to Color(0x57000000),
                        1f to Color(0xE0000000)
                    )
                )
        )
        // 片名
        Text(
            item.title,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = rem.r(0.9f), end = rem.r(0.9f), bottom = rem.r(0.8f)),
            color = Color.White,
            fontSize = if (item.title.length > 6) rem.sp(1.06f) else rem.sp(1.32f),
            fontWeight = FontWeight.Black,
            letterSpacing = 0.045.em,
            lineHeight = rem.sp(1.4f),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        // 角标
        item.badge?.let { b ->
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(rem.r(0.8f))
                    .clip(RoundedCornerShape(rem.r(0.35f)))
                    .background(if (item.badgeNew) Color(0x2EFFFFFF) else Tok.badgeRed)
                    .padding(horizontal = rem.r(0.5f), vertical = rem.r(0.18f))
            ) {
                Text(
                    b,
                    color = Color.White,
                    fontSize = rem.sp(0.82f),
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.04.em
                )
            }
        }
        // 聚焦描边：0 0 0 .12rem rgba(255,255,255,.22)
        if (focused) {
            Box(
                Modifier
                    .fillMaxSize()
                    .border(rem.r(0.12f), Color(0x38FFFFFF), cardShape)
            )
        }
    }
}

/* ==========================================================================
   横向海报行
   --------------------------------------------------------------------------
   .rail { padding-bottom: 1.6rem }
   .rail-title { margin .4rem safe-x .2rem; 1.16rem/500 }
   .rail-track { padding 2.6rem safe-x 1.4rem; gap 1.42rem }
   ========================================================================== */

data class Rail(val title: String, val items: List<Poster>)

@Composable
fun PosterRail(rem: Rem, rail: Rail, onPick: (Poster) -> Unit) {
    Text(
        rail.title,
        modifier = Modifier.padding(
            start = rem.r(3f),
            end = rem.r(3f),
            top = rem.r(0.4f),
            bottom = rem.r(0.2f)
        ),
        color = Tok.t1,
        fontSize = rem.sp(1.16f),
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.02.em
    )
    LazyRow(
        modifier = Modifier.padding(bottom = rem.r(1.6f)),        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = rem.r(3f),
            end = rem.r(3f),
            top = rem.r(2.6f),
            bottom = rem.r(1.4f)
        ),
        horizontalArrangement = Arrangement.spacedBy(rem.r(1.42f))
    ) {
        items(rail.items.size) { i ->
            PosterCard(rem, rail.items[i], rem.r(17f)) { onPick(rail.items[i]) }
        }
    }
}

/* ==========================================================================
   通用文字
   ========================================================================== */

@Composable
fun TvText(
    rem: Rem,
    text: String,
    size: Float,
    color: Color = Tok.ink,
    weight: FontWeight = FontWeight.Normal,
    letterSpacingEm: Float = 0f,
    maxLines: Int = 1,
    lineHeight: Float = 0f,
    modifier: Modifier = Modifier
) {
    Text(
        text,
        modifier = modifier,
        color = color,
        fontSize = rem.sp(size),
        fontWeight = weight,
        letterSpacing = letterSpacingEm.em,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        lineHeight = if (lineHeight > 0f) rem.sp(lineHeight) else TextUnit.Unspecified,
        style = TextStyle()
    )
}
