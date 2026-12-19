@file:Suppress("unused")

package com.possi.tvbox.phone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.possi.tvbox.NetImages
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/* =====================================================================
   Possi 手机版 · 设计令牌与基础组件
   定稿：苹果液态玻璃（浅色 · 黑白灰）—— 首页 final / 搜索 C / 详情 C / 播放 D
   ===================================================================== */

/* ---------------- 明暗主题（跟随系统 / 浅色 / 深色） ---------------- */
var phoneDark by mutableStateOf(false)

val Accent: Color get() = if (phoneDark) Color(0xFFF3F3F5) else Color(0xFF0C0D10)
val OnAccent: Color get() = if (phoneDark) Color(0xFF0C0D10) else Color(0xFFFFFFFF)
val Ink: Color get() = if (phoneDark) Color(0xFFF3F3F5) else Color(0xFF0C0D10)
val InkDim: Color get() = if (phoneDark) Color(0xB8FFFFFF) else Color(0x990C0D10)
val InkFaint: Color get() = if (phoneDark) Color(0x8AFFFFFF) else Color(0x6B0C0D10)
val InkGhost: Color get() = if (phoneDark) Color(0x66FFFFFF) else Color(0x570C0D10)
val PhoneBg: Color get() = if (phoneDark) Color(0xFF0F1014) else Color(0xFFF3F3F5)
val CardFill: Color get() = if (phoneDark) Color(0x1FFFFFFF) else Color(0xB3FFFFFF)
val CardFillSoft: Color get() = if (phoneDark) Color(0x17FFFFFF) else Color(0xA6FFFFFF)
val CardFillStrong: Color get() = if (phoneDark) Color(0x2EFFFFFF) else Color(0xD9FFFFFF)
val CardFillLoud: Color get() = if (phoneDark) Color(0xF0181A21) else Color(0xF0FFFFFF)
val InkFill: Color get() = if (phoneDark) Color(0x14FFFFFF) else Color(0x0F0C0D10)
val InkFill2: Color get() = if (phoneDark) Color(0x1FFFFFFF) else Color(0x140C0D10)
val Hairline: Color get() = if (phoneDark) Color(0x24FFFFFF) else Color(0x1A0C0D10)
val GoodGreen = Color(0xFF34C759)

/** 液态玻璃 · 苹果式单圈高光棱线（深浅两套） */
val PhoneGlassBorder: Brush get() = if (phoneDark) Brush.linearGradient(
    0f to Color(0x66FFFFFF), 0.14f to Color(0x3DFFFFFF), 0.38f to Color(0x14FFFFFF),
    0.58f to Color(0x0AFFFFFF), 0.82f to Color(0x1FFFFFFF), 1f to Color(0x47FFFFFF)
) else Brush.linearGradient(
    0f to Color(0xF5FFFFFF),
    0.14f to Color(0x9EFFFFFF),
    0.38f to Color(0x33FFFFFF),
    0.58f to Color(0x14FFFFFF),
    0.82f to Color(0x4DFFFFFF),
    1f to Color(0xB8FFFFFF)
)

/** 播放器深色液态玻璃（亮场不糊） */
val DarkGlassTint = Color(0xA813161C)
val DarkGlassTint2 = Color(0xB80E1016)
val DarkGlassBorder: Brush = Brush.linearGradient(
    0f to Color(0x52FFFFFF),
    0.2f to Color(0x24FFFFFF),
    0.55f to Color(0x0AFFFFFF),
    0.85f to Color(0x14FFFFFF),
    1f to Color(0x2EFFFFFF)
)

/** 界面特效：true = 液态玻璃真毛玻璃（Haze 模糊），false = 仅半透明底 */
var phoneGlassBlur by mutableStateOf(true)
/** 兼容模式：关掉高负载特效（无 Haze、无环境光斑），自动档按手机性能决定 */
var phoneCompatMode by mutableStateOf(false)
/** 性能优化：true = 流畅优先（海报解码压到 280~300 宽） */
var phonePerfFast by mutableStateOf(false)

/**
 * 浅色液态玻璃。
 * - haze == null：静态玻璃（卡片、芯片等不压滚动内容的元素），只用 70% 白底。
 * - haze != null：悬浮在滚动内容上方的玻璃（顶栏胶囊 / 底栏托盘 / 详情浮岛等）。
 *   用 Haze 把身后的内容真实模糊后再叠白色 tint —— 对应定稿 HTML 的 backdrop-filter: blur(22px)，
 *   滚动时底下的海报和文字只会化成雾，不会透出来「叠字」。
 */
fun Modifier.glass(
    shape: Shape = RoundedCornerShape(30.dp),
    tint: Color = CardFill,
    elevation: Dp = 14.dp,
    border: Brush = PhoneGlassBorder,
    borderWidth: Dp = 1.dp,
    haze: HazeState? = null,
    blurRadius: Dp = 22.dp
): Modifier = this
    .shadow(elevation, shape, clip = false, ambientColor = Color(0x40181C24), spotColor = Color(0x40181C24))
    .clip(shape)
    .then(
        if (haze != null && phoneGlassBlur && !phoneCompatMode) Modifier.hazeEffect(state = haze) {
            this.blurRadius = blurRadius
            backgroundColor = PhoneBg
            tints = listOf(HazeTint(tint))
            fallbackTint = HazeTint(CardFillLoud)
            noiseFactor = 0f
        } else Modifier.background(tint)
    )
    .border(borderWidth, border, shape)

/** 浅色玻璃圆钮（52dp 标准）；haze 见 [glass] */
@Composable
fun GlassIconButton(
    icon: String,
    size: Dp = 52.dp,
    iconSize: Dp = 23.dp,
    tint: Color = CardFill,
    iconColor: Color = Ink,
    shape: Shape = CircleShape,
    haze: HazeState? = null,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .glass(shape, tint, haze = haze)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        PhoneIcon(icon, iconSize, iconColor)
    }
}

/**
 * 状态栏雾化带：盖在滚动内容上方。内容滚到状态栏下方时先被真实模糊、再由上到下渐隐到透明
 * （对应 iOS 的 scroll edge effect）。高度 = 状态栏 + extraBottom。
 */
@Composable
fun StatusBarHaze(state: HazeState, modifier: Modifier = Modifier, extraBottom: Dp = 12.dp) {
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    if (top <= 0.dp) return
    Box(
        modifier
            .fillMaxWidth()
            .height(top + extraBottom)
            .hazeEffect(state = state) {
                blurRadius = 28.dp
                backgroundColor = PhoneBg
                tints = listOf(
                    HazeTint(
                        brush = Brush.verticalGradient(
                            0f to PhoneBg,
                            0.60f to PhoneBg.copy(alpha = 0.80f),
                            1f to PhoneBg.copy(alpha = 0f)
                        )
                    )
                )
                fallbackTint = HazeTint(PhoneBg.copy(alpha = 0.94f))
                noiseFactor = 0f
            }
    )
}

/**
 * 小字元信息（10.5sp 灰字）用的自绘圆点分隔符。
 * 系统字体在 font_scale 1.12 / 10.5sp 下会把 U+00B7「·」压成 4px 的小糊点、左下角发虚像缺了一块，
 * 改用真正的矢量圆点：垂直居中、边缘干净，不随字号糊掉。
 */
@Composable
fun MetaSep(color: Color = InkFaint, size: Dp = 2.6.dp, gap: Dp = 5.dp) {
    Box(Modifier.padding(horizontal = gap).size(size).background(color, CircleShape))
}

/* ---------------- 海报 / 网盘图标资源（assets 离线内嵌） ---------------- */

object PhoneAssets {
    private val posters = LruCache<String, Bitmap>(24)
    private val icons = LruCache<String, Bitmap>(16)
    private val liveIcons = LruCache<String, Bitmap>(8)
    private val tvLogos = LruCache<String, Bitmap>(64)
    @Volatile private var tvMapCache: Map<String, String>? = null

    private fun tvMap(ctx: Context): Map<String, String> {
        tvMapCache?.let { return it }
        return synchronized(this) {
            tvMapCache ?: runCatching {
                val text = ctx.assets.open("live/tv/mapping.json").bufferedReader().use { it.readText() }
                val jo = org.json.JSONObject(text)
                val m = HashMap<String, String>()
                val itKeys = jo.keys()
                while (itKeys.hasNext()) { val k = itKeys.next(); m[k] = jo.optString(k) }
                m
            }.getOrDefault(emptyMap()).also { tvMapCache = it }
        }
    }

    /** 真实电视台台标（内置 fanmingming/live 台标库）；按频道名精确匹配，4K/春晚已做归一映射 */
    fun tvLogo(ctx: Context, name: String): Bitmap? {
        val key = name.trim().uppercase()
        val map = tvMap(ctx)
        val slug = map[name.trim()] ?: map[key] ?: map.entries.firstOrNull { it.key.uppercase() == key }?.value ?: return null
        tvLogos.get(slug)?.let { return it }
        return synchronized(tvLogos) {
            tvLogos.get(slug) ?: runCatching {
                ctx.assets.open("live/tv/$slug.png").use { BitmapFactory.decodeStream(it) }
            }.getOrNull()?.also { tvLogos.put(slug, it) }
        }
    }

    private fun load(ctx: Context, dir: String, name: String, cache: LruCache<String, Bitmap>): Bitmap? {
        cache.get(name)?.let { return it }
        return synchronized(cache) {
            cache.get(name) ?: runCatching {
                ctx.assets.open("$dir/$name.jpg").use { BitmapFactory.decodeStream(it) }
            }.getOrNull()?.also { cache.put(name, it) }
        }
    }

    private fun loadPng(ctx: Context, dir: String, name: String, cache: LruCache<String, Bitmap>): Bitmap? {
        cache.get(name)?.let { return it }
        return synchronized(cache) {
            cache.get(name) ?: runCatching {
                ctx.assets.open("$dir/$name.png").use { BitmapFactory.decodeStream(it) }
            }.getOrNull()?.also { cache.put(name, it) }
        }
    }

    fun poster(ctx: Context, name: String): Bitmap? = load(ctx, "posters", name, posters)
    fun liveIcon(ctx: Context, name: String): Bitmap? = loadPng(ctx, "live", name, liveIcons)
    fun netdisk(ctx: Context, name: String): Bitmap? {
        icons.get(name)?.let { return it }
        return synchronized(icons) {
            icons.get(name) ?: runCatching {
                ctx.assets.open("netdisk/${name}_round.png").use { BitmapFactory.decodeStream(it) }
            }.getOrNull() ?: runCatching {
                ctx.assets.open("netdisk/$name.jpg").use { BitmapFactory.decodeStream(it) }
            }.getOrNull()?.also { icons.put(name, it) }
        }
    }
}

@Composable
fun Poster(
    name: String,
    modifier: Modifier = Modifier,
    radius: Dp = 18.dp,
    contentScale: ContentScale = ContentScale.Crop
) {
    val ctx = LocalContext.current
    val bmp by produceState<ImageBitmap?>(initialValue = null, name) {
        value = withContext(Dispatchers.IO) { PhoneAssets.poster(ctx, name)?.asImageBitmap() }
    }
    Box(modifier.clip(RoundedCornerShape(radius)).background(if (phoneDark) Color(0xFF23252C) else Color(0xFFE2E2E6))) {
        bmp?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                contentScale = contentScale,
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

/** 网络海报（真实片源）：NetImages 带 Referer 拉取 + 内存 LRU，按显示宽度降采样 */
@Composable
fun WebPoster(
    url: String,
    referer: String = "",
    modifier: Modifier = Modifier,
    radius: Dp = 18.dp,
    maxWidth: Int = 480,
    contentScale: ContentScale = ContentScale.Crop,
    hiRes: Boolean = false
) {
    /* 豆瓣图片默认给的是 270 宽的 s_ratio_poster：普通卡片升到 m（540），
       详情页全幅背景（hiRes）升到 l（1080）；非豆瓣地址原样不变。
       豆瓣图床要求带电影页 Referer，否则 418。 */
    val src = remember(url, hiRes) {
        com.possi.tvbox.doubanUpgrade(url, if (hiRes) "l" else "m")
    }
    val ref = remember(src, referer) {
        if (src.contains("doubanio.com")) "https://movie.douban.com/" else referer
    }
    val capW = if (hiRes) 0 else if (phonePerfFast) minOf(maxWidth, 300) else maxWidth
    val bmp by produceState<ImageBitmap?>(initialValue = null, src, ref, capW) {
        value = withContext(Dispatchers.IO) {
            if (src.isEmpty()) null else NetImages.load(src, ref, capW)?.asImageBitmap()
        }
    }
    Box(modifier.clip(RoundedCornerShape(radius)).background(if (phoneDark) Color(0xFF23252C) else Color(0xFFE2E2E6))) {
        val it = bmp
        if (it != null) {
            Image(
                bitmap = it,
                contentDescription = null,
                contentScale = contentScale,
                /* 详情大图用双三次采样：豆瓣有些原图只有 859 宽，放大到 1080 屏宽时比默认双线性更锐 */
                filterQuality = if (hiRes) FilterQuality.High else FilterQuality.Low,
                modifier = Modifier.matchParentSize()
            )
        } else if (url.isEmpty()) {
            // 没有海报地址：灰阶占位 + 影片图标
            Box(Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
                PhoneIcon("film", 30.dp, InkGhost)
            }
        }
    }
}

@Composable
fun NetdiskBadge(name: String, size: Dp = 30.dp, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val bmp by produceState<ImageBitmap?>(initialValue = null, name) {
        value = withContext(Dispatchers.IO) { PhoneAssets.netdisk(ctx, name)?.asImageBitmap() }
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape),
        contentAlignment = Alignment.Center
    ) {
        bmp?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

/* ---------------- 自绘图标库（24 栅格 · 圆头描边） ---------------- */

@Composable
fun PhoneIcon(
    kind: String,
    size: Dp = 24.dp,
    color: Color = Ink,
    stroke: Float = 1.8f
) {
    Canvas(Modifier.size(size)) {
        drawPhoneGlyph(kind, color, stroke)
    }
}

private fun DrawScope.drawPhoneGlyph(kind: String, color: Color, stroke: Float) {
    val u = size.minDimension / 24f
    fun o(x: Float, y: Float) = Offset(x * u, y * u)
    val sw = stroke * u
    val st = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun ln(x1: Float, y1: Float, x2: Float, y2: Float) =
        drawLine(color, o(x1, y1), o(x2, y2), sw, StrokeCap.Round)

    fun ci(cx: Float, cy: Float, r: Float, fill: Boolean = false) {
        if (fill) drawCircle(color, r * u, o(cx, cy)) else drawCircle(color, r * u, o(cx, cy), style = st)
    }

    fun rr(x: Float, y: Float, w: Float, h: Float, r: Float, fill: Boolean = false) =
        drawRoundRect(
            color, o(x, y), Size(w * u, h * u), CornerRadius(r * u, r * u),
            if (fill) Fill else st
        )

    fun pl(pts: List<Pair<Float, Float>>, close: Boolean = false, fill: Boolean = false) {
        val path = Path()
        pts.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x * u, y * u) else path.lineTo(x * u, y * u) }
        if (close) path.close()
        if (fill) drawPath(path, color) else drawPath(path, color, style = st)
    }

    fun arc(cx: Float, cy: Float, r: Float, start: Float, sweep: Float) =
        drawArc(color, start, sweep, false, o(cx - r, cy - r), Size(2 * r * u, 2 * r * u), style = st)

    /* 圆弧箭头端点：tip 为弧端点，dir 为沿弧的切线方向；只画 V 形两翼，不与圆弧重叠 */
    fun arrowHead(tipX: Float, tipY: Float, dirX: Float, dirY: Float, len: Float = 3.2f, spread: Float = 30f) {
        val a = Math.toRadians(spread.toDouble()).toFloat()
        val bx = -dirX; val by = -dirY
        val c = Math.cos(a.toDouble()).toFloat(); val s = Math.sin(a.toDouble()).toFloat()
        val w1x = bx * c - by * s; val w1y = bx * s + by * c
        val w2x = bx * c + by * s; val w2y = -bx * s + by * c
        pl(listOf((tipX + w1x * len) to (tipY + w1y * len), tipX to tipY,
            (tipX + w2x * len) to (tipY + w2y * len)))
    }

    fun oval(cx: Float, cy: Float, rx: Float, ry: Float) =
        drawOval(color, o(cx - rx, cy - ry), Size(2 * rx * u, 2 * ry * u), style = st)

    fun label(text: String, cx: Float, cy: Float, fs: Float) {
        val paint = android.graphics.Paint().apply {
            this.color = color.toArgb()
            textSize = fs * u
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
            typeface = Typeface.DEFAULT_BOLD
        }
        val baseline = o(cx, cy).y - (paint.ascent() + paint.descent()) / 2f
        drawContext.canvas.nativeCanvas.drawText(text, o(cx, cy).x, baseline, paint)
    }

    fun star(fill: Boolean) {
        val path = Path()
        for (i in 0 until 10) {
            val ang = Math.toRadians((-90 + i * 36).toDouble())
            val r = if (i % 2 == 0) 9.0f else 4.1f
            val x = (12f + r * Math.cos(ang)).toFloat() * u
            val y = (12.4f + r * Math.sin(ang)).toFloat() * u
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        if (fill) drawPath(path, color) else drawPath(path, color, style = st)
    }

    fun heart(fill: Boolean) {
        val p = Path()
        p.moveTo(12f * u, 20.2f * u)
        p.cubicTo(12f * u, 20.2f * u, 4.6f * u, 15.7f * u, 4.6f * u, 10.3f * u)
        p.cubicTo(4.6f * u, 7.6f * u, 6.8f * u, 5.9f * u, 9.0f * u, 5.9f * u)
        p.cubicTo(10.4f * u, 5.9f * u, 11.5f * u, 6.6f * u, 12f * u, 7.6f * u)
        p.cubicTo(12.5f * u, 6.6f * u, 13.6f * u, 5.9f * u, 15.0f * u, 5.9f * u)
        p.cubicTo(17.2f * u, 5.9f * u, 19.4f * u, 7.6f * u, 19.4f * u, 10.3f * u)
        p.cubicTo(19.4f * u, 15.7f * u, 12f * u, 20.2f * u, 12f * u, 20.2f * u)
        p.close()
        if (fill) drawPath(p, color) else drawPath(p, color, style = st)
    }

    when (kind) {
        "search" -> { ci(11f, 11f, 7f); ln(16.3f, 16.3f, 20.2f, 20.2f) }
        "grid" -> {
            rr(4f, 4f, 6.6f, 6.6f, 1.8f, true); rr(13.4f, 4f, 6.6f, 6.6f, 1.8f, true)
            rr(4f, 13.4f, 6.6f, 6.6f, 1.8f, true); rr(13.4f, 13.4f, 6.6f, 6.6f, 1.8f, true)
        }
        "home" -> pl(
            listOf(3.5f to 10.6f, 12f to 3.5f, 20.5f to 10.6f, 20.5f to 20f, 14.4f to 20f,
                14.4f to 13.9f, 9.6f to 13.9f, 9.6f to 20f, 3.5f to 20f), close = true
        )
        "live", "tv" -> {
            rr(2.6f, 6.6f, 18.8f, 13.2f, 3.4f)
            pl(listOf(10.2f to 10.3f, 14.7f to 13.2f, 10.2f to 16.1f), close = true, fill = true)
            pl(listOf(7.8f to 3f, 12f to 6.6f, 16.2f to 3f))
        }
        "cloud" -> {
            val p = Path()
            p.moveTo(7.2f * u, 19.5f * u)
            p.cubicTo(4.0f * u, 19.5f * u, 2.0f * u, 17.0f * u, 2.0f * u, 14.6f * u)
            p.cubicTo(2.0f * u, 12.4f * u, 3.6f * u, 10.6f * u, 5.8f * u, 10.4f * u)
            p.cubicTo(6.6f * u, 8.0f * u, 8.8f * u, 6.4f * u, 11.3f * u, 6.4f * u)
            p.cubicTo(14.4f * u, 6.4f * u, 17.0f * u, 8.6f * u, 17.4f * u, 11.5f * u)
            p.cubicTo(19.6f * u, 11.7f * u, 21.2f * u, 13.5f * u, 21.2f * u, 15.6f * u)
            p.cubicTo(21.2f * u, 17.8f * u, 19.4f * u, 19.5f * u, 17.2f * u, 19.5f * u)
            p.close()
            drawPath(p, color, style = st)
        }
        "back" -> pl(listOf(15f to 5f, 8f to 12f, 15f to 19f))
        "chev" -> pl(listOf(9f to 5f, 16f to 12f, 9f to 19f))
        "chevDown" -> pl(listOf(6f to 9f, 12f to 15f, 18f to 9f))
        "more" -> { ci(5f, 12f, 1.5f, true); ci(12f, 12f, 1.5f, true); ci(19f, 12f, 1.5f, true) }
        "sliders" -> {
            ln(4f, 7f, 20f, 7f); ln(4f, 12f, 20f, 12f); ln(4f, 17f, 20f, 17f)
            ci(9f, 7f, 2.1f, true); ci(15f, 12f, 2.1f, true); ci(8.5f, 17f, 2.1f, true)
        }
        "star", "starFill" -> star(kind == "starFill")
        "heart" -> heart(false)
        "heartFill" -> heart(true)
        "bell" -> {
            val p = Path()
            p.moveTo(4.5f * u, 19f * u); p.lineTo(6.2f * u, 16.5f * u); p.lineTo(6.2f * u, 11f * u)
            p.cubicTo(6.2f * u, 7.6f * u, 8.8f * u, 5f * u, 12f * u, 5f * u)
            p.cubicTo(15.2f * u, 5f * u, 17.8f * u, 7.6f * u, 17.8f * u, 11f * u)
            p.lineTo(17.8f * u, 16.5f * u); p.lineTo(19.5f * u, 19f * u); p.close()
            drawPath(p, color, style = st)
            ln(10f, 21f, 14f, 21f)
        }
        "bookmark", "bookmarkFill" -> pl(
            listOf(6.5f to 4.5f, 17.5f to 4.5f, 18.5f to 5.6f, 18.5f to 20.5f, 12f to 16.3f,
                5.5f to 20.5f, 5.5f to 5.6f), close = true, fill = kind == "bookmarkFill"
        )
        "download" -> { ln(12f, 4f, 12f, 15f); pl(listOf(8f to 11.5f, 12f to 15.5f, 16f to 11.5f)); ln(5f, 19.5f, 19f, 19.5f) }
        "share" -> { ln(12f, 15f, 12f, 4f); pl(listOf(8f to 7.5f, 12f to 3.5f, 16f to 7.5f)); pl(listOf(5f to 12f, 5f to 19f, 19f to 19f, 19f to 12f)) }
        "plus" -> { ln(12f, 5f, 12f, 19f); ln(5f, 12f, 19f, 12f) }
        "check" -> pl(listOf(5f to 12.6f, 9.4f to 17f, 19f to 7.4f))
        "close" -> { ln(6f, 6f, 18f, 18f); ln(18f, 6f, 6f, 18f) }
        "play" -> pl(listOf(7.5f to 5f, 19f to 12f, 7.5f to 19f), close = true, fill = true)
        "pause" -> { rr(6.5f, 5.5f, 4f, 13f, 1.4f, true); rr(13.5f, 5.5f, 4f, 13f, 1.4f, true) }
        "list" -> { for (y in listOf(7f, 12f, 17f)) { ci(5f, y, 1.2f, true); ln(9f, y, 20f, y) } }
        "subtitle" -> { rr(3f, 5f, 18f, 14f, 3.5f); ln(7f, 10f, 13f, 10f); ln(7f, 14f, 16f, 14f) }
        "danmaku" -> { rr(3f, 5f, 18f, 14f, 3.5f); ln(6.5f, 10f, 11.5f, 10f); ln(13.5f, 10f, 17.5f, 10f); ln(6.5f, 14f, 10.5f, 14f) }
        "pip" -> { rr(3f, 5.5f, 18f, 13f, 3f); rr(11.5f, 11.2f, 7f, 4.4f, 1.2f, true) }
        "cast", "screen" -> { rr(3f, 5f, 18f, 12f, 2.6f); ln(9f, 20f, 15f, 20f); ln(12f, 17f, 12f, 20f) }
        "expand" -> {
            pl(listOf(4f to 9f, 4f to 4f, 9f to 4f)); pl(listOf(15f to 4f, 20f to 4f, 20f to 9f))
            pl(listOf(20f to 15f, 20f to 20f, 15f to 20f)); pl(listOf(9f to 20f, 4f to 20f, 4f to 15f))
        }
        "layers" -> {
            pl(listOf(12f to 4f, 3.5f to 8.5f, 12f to 13f, 20.5f to 8.5f), close = true)
            pl(listOf(4f to 12.5f, 12f to 16.7f, 20f to 12.5f))
            pl(listOf(4f to 16.5f, 12f to 20.7f, 20f to 16.5f))
        }
        "refresh" -> {
            val r = 7.8f
            arc(12f, 12f, r, -50f, 300f)
            val rad = Math.toRadians(250.0)
            val c = Math.cos(rad).toFloat(); val s = Math.sin(rad).toFloat()
            /* 顺时针圆弧在终点的切线 = (-sin, cos)；箭头顺切线方向，两翼在后方 */
            arrowHead(12f + r * c, 12f + r * s, -s, c)
        }
        "clock" -> { ci(12f, 12f, 8.5f); pl(listOf(12f to 7.5f, 12f to 12f, 15f to 14f)) }
        "trend" -> { pl(listOf(3f to 17f, 9f to 11f, 13f to 14f, 21f to 6f)); pl(listOf(15.5f to 6f, 21f to 6f, 21f to 11.5f)) }
        "person" -> { ci(12f, 8f, 3.6f); arc(12f, 20.5f, 6.6f, 180f, 180f) }
        "info" -> { ci(12f, 12f, 8.5f); ln(12f, 11f, 12f, 16.5f); ci(12f, 7.8f, 0.9f, true) }
        "cpu" -> { rr(7f, 7f, 10f, 10f, 2f); rr(4.5f, 4.5f, 15f, 15f, 3.5f) }
        "globe" -> { ci(12f, 12f, 8.5f); oval(12f, 12f, 4.2f, 8.5f); ln(3.5f, 12f, 20.5f, 12f) }
        "image" -> { rr(3f, 5f, 18f, 14f, 3f); ci(8.5f, 10f, 1.6f, true); pl(listOf(4.5f to 17.5f, 10f to 12.5f, 13.5f to 15.5f, 16f to 13.5f, 19.5f to 17f)) }
        "bolt" -> pl(listOf(13f to 2.5f, 5f to 13.5f, 11f to 13.5f, 10f to 21f, 19f to 10f, 13f to 10f), close = true, fill = true)
        "sort" -> { ln(8f, 4f, 8f, 20f); pl(listOf(4.5f to 7.5f, 8f to 4f, 11.5f to 7.5f)); ln(16f, 20f, 16f, 4f); pl(listOf(12.5f to 16.5f, 16f to 20f, 19.5f to 16.5f)) }
        "arrowUp" -> { ln(12f, 20f, 12f, 5f); pl(listOf(5.5f to 11.5f, 12f to 5f, 18.5f to 11.5f)) }
        "lock" -> { rr(5f, 10.5f, 14f, 10.5f, 3f); arc(12f, 10.5f, 4.5f, 180f, 180f); ci(12f, 15.5f, 1.4f, true) }
        "lockOpen" -> { rr(5f, 10.5f, 14f, 10.5f, 3f); drawArc(color, 200f, 160f, false, o(13.0f, 6.0f), Size(9f * u, 9f * u), style = st); ci(12f, 15.5f, 1.4f, true) }
        "volume" -> {
            pl(listOf(4f to 9.5f, 8f to 9.5f, 13f to 5.5f, 13f to 18.5f, 8f to 14.5f, 4f to 14.5f), close = true)
            arc(12.6f, 12f, 5.2f, -55f, 110f)
        }
        "brightness" -> {
            ci(12f, 12f, 4.2f, true)
            for (i in 0 until 8) {
                val a = Math.toRadians((i * 45).toDouble())
                val c = Math.cos(a).toFloat(); val s = Math.sin(a).toFloat()
                ln(12f + c * 7.4f, 12f + s * 7.4f, 12f + c * 9.8f, 12f + s * 9.8f)
            }
        }
        "rew10" -> {
            val r = 7.4f
            arc(12f, 12f, r, 180f, -300f)
            val rad = Math.toRadians(240.0)
            val c = Math.cos(rad).toFloat(); val s = Math.sin(rad).toFloat()
            /* 逆时针圆弧在终点的切线 = (sin, -cos) */
            arrowHead(12f + r * c, 12f + r * s, s, -c)
            label("10", 12f, 12f, 7.2f)
        }
        "fwd10" -> {
            val r = 7.4f
            arc(12f, 12f, r, 0f, 300f)
            val rad = Math.toRadians(300.0)
            val c = Math.cos(rad).toFloat(); val s = Math.sin(rad).toFloat()
            arrowHead(12f + r * c, 12f + r * s, -s, c)
            label("10", 12f, 12f, 7.2f)
        }
        "edit" -> { pl(listOf(4f to 20f, 5f to 16f, 15.5f to 5.5f, 18.5f to 8.5f, 8f to 19f, 4f to 20f), close = true); ln(13.5f, 7.5f, 16.5f, 10.5f) }
        "trash" -> {
            ln(4.5f, 7f, 19.5f, 7f)
            ln(9.5f, 4.5f, 14.5f, 4.5f)
            ln(9.5f, 4.5f, 9.5f, 7f); ln(14.5f, 4.5f, 14.5f, 7f)
            pl(listOf(6.8f to 7f, 7.7f to 20f, 16.3f to 20f, 17.2f to 7f))
            ln(10.2f, 10.8f, 10.2f, 16.4f); ln(13.8f, 10.8f, 13.8f, 16.4f)
        }
        "film" -> { rr(3f, 4f, 18f, 16f, 3f); ln(3f, 9f, 21f, 9f); ln(3f, 15f, 21f, 15f); ln(8f, 4f, 8f, 20f); ln(16f, 4f, 16f, 20f) }
        "folder" -> pl(listOf(3f to 6.5f, 9.5f to 6.5f, 11.5f to 8.8f, 21f to 8.8f, 21f to 19f, 3f to 19f), close = true)
        "spark" -> pl(listOf(12f to 3.5f, 13.7f to 8.4f, 18.5f to 10f, 13.7f to 11.7f, 12f to 16.5f, 10.3f to 11.7f, 5.5f to 10f, 10.3f to 8.4f), close = true, fill = true)
        "shield" -> { pl(listOf(12f to 3.5f, 19f to 6f, 19f to 11.5f, 15f to 17f, 12f to 20f, 9f to 17f, 5f to 11.5f, 5f to 6f), close = true); pl(listOf(9f to 12f, 11.2f to 14.2f, 15.2f to 10f)) }
        "settings" -> { ci(12f, 12f, 3f); ci(12f, 12f, 7.5f); ci(12f, 12f, 1.2f, true) }
        else -> ci(12f, 12f, 2f, true)
    }
}