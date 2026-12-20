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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.possi.tvbox.NetImages
import com.possi.tvbox.ui.TvItem
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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

/** 液态玻璃 · 苹果式单圈高光棱线（深浅两套；Brush 提前建好常量，不再每次调用新建渐变对象） */
private val GlassBorderLight: Brush = Brush.linearGradient(
    0f to Color(0xF5FFFFFF),
    0.14f to Color(0x9EFFFFFF),
    0.38f to Color(0x33FFFFFF),
    0.58f to Color(0x14FFFFFF),
    0.82f to Color(0x4DFFFFFF),
    1f to Color(0xB8FFFFFF)
)
private val GlassBorderDark: Brush = Brush.linearGradient(
    0f to Color(0x66FFFFFF), 0.14f to Color(0x3DFFFFFF), 0.38f to Color(0x14FFFFFF),
    0.58f to Color(0x0AFFFFFF), 0.82f to Color(0x1FFFFFFF), 1f to Color(0x47FFFFFF)
)
val PhoneGlassBorder: Brush get() = if (phoneDark) GlassBorderDark else GlassBorderLight

/**
 * Haze 采样源开关。只在真的开着真毛玻璃、并且这个页面有 hazeEffect 消费者时才挂；
 * 兼容模式 / 关模糊时就是普通 Modifier，滚动内容直接画到屏幕上。
 * 注：滚动期不摘毛玻璃（2026-12-20）——曾经做过「滚动暂停、停手恢复」，虽然帧率更好，
 * 但底栏/顶栏的玻璃在滚动时突然变成纯半透明白底、停下来又变回来，明暗跳变很突兀；
 * 现在改成常驻真毛玻璃，用 0.4× 输入分辨率采样 + 其他渲染减负扛住滚动开销。
 */
fun Modifier.glassSource(state: HazeState?): Modifier =
    if (state != null && phoneGlassBlur && !phoneCompatMode) this.hazeSource(state) else this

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
    /* 小药丸（≤5dp）的投影在浅底上肉眼几乎不可见，却每颗每帧都要多画一次阴影网格；只给悬浮大件留投影 */
    .then(if (elevation > 5.dp) Modifier.shadow(elevation, shape, clip = false, ambientColor = Color(0x40181C24), spotColor = Color(0x40181C24)) else Modifier)
    .clip(shape)
    .then(
        if (haze == null) Modifier.background(tint)
        else if (phoneGlassBlur && !phoneCompatMode) Modifier.hazeEffect(state = haze) {
            this.blurRadius = blurRadius
            backgroundColor = PhoneBg
            tints = listOf(HazeTint(tint))
            fallbackTint = HazeTint(CardFillLoud)
            noiseFactor = 0f
            /* 模糊输入按 0.4 倍分辨率采样：22dp 高斯模糊下肉眼与全分辨率几乎无差，模糊管线像素量只有原来的 16% */
            inputScale = HazeInputScale.Fixed(0.4f)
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

/* ---------------- 片源备注（remarks）展示清洗 ----------------
 * 源站备注五花八门：「更新至HD」「HD中字」「HD粤语」「TC抢先版」「BD」…「HD」既可能是 720P 也可能是 1080P，
 * 「更新至HD」更是说不通。这里统一翻译成明确标签：
 *   HD / 高清 / 超清 / BD / 蓝光 → 1080P；4K/2K/1080P/720P 原样识别；TC/TS/CAM/抢先 → 抢先版；
 *   中字 / 粤语 / 国语 / 双语 保留为语言字幕标签；「更新至HD」→「1080P · 更新中」；
 *   「更新至12集 / 全36集 / 第4集」这类带集数的状态原样保留。
 * 带「|」的长文案（如「玩偶哥哥 | 4K弹幕」）是源名而不是清晰度标签，原样不动。 */
private val REMARK_EP_RE = Regex("(更新至|更至|更新到|全)\\s*(\\d+)\\s*集?")
private val REMARK_JI_RE = Regex("第\\s*(\\d+)\\s*集")
private val REMARK_TC_RE = Regex("(^|[^a-z])(tc|ts|cam)([^a-z]|$)")
private val REMARK_SEASON_RE = Regex("第\\s*[0-9一二三四五六七八九十]+\\s*季")

/** 封面角标：只返回纯清晰度 4K / 2K / 1080P / 720P / 480P；源站没写清晰度就返回空（不显示角标）。 */
fun qualityLabel(raw: String): String {
    val low = raw.lowercase()
    return when {
        low.contains("4k") || low.contains("2160") -> "4K"
        low.contains("2k") || low.contains("1440") -> "2K"
        low.contains("1080") || low.contains("fhd") || low.contains("全高清") -> "1080P"
        low.contains("720") -> "720P"
        low.contains("bd") || low.contains("蓝光") -> "1080P"
        low.contains("hd") || low.contains("高清") || low.contains("超清") -> "1080P"
        low.contains("sd") || low.contains("标清") -> "480P"
        else -> ""
    }
}

/** 集数文案：「第 12 集」（更新中）/「共 36 集」（全 X 集或完结）/「已完结」；没有集数信息返回空，不编造。 */
fun episodeLabel(raw: String): String {
    val s = raw.trim().replace('\u3000', ' ')
    if (s.isEmpty()) return ""
    val finished = s.contains("完结")
    val ep = REMARK_EP_RE.find(s)
    val ji = REMARK_JI_RE.find(s)
    val numRaw = ji?.groupValues?.get(1) ?: ep?.groupValues?.get(2)
    if (numRaw != null) {
        val n = numRaw.toIntOrNull()?.toString() ?: numRaw
        val isAll = ep != null && ep.groupValues[1] == "全"
        return if (isAll || finished) "共 $n 集" else "第 $n 集"
    }
    if (finished) return "已完结"
    return ""
}

private fun normCat(raw: String): String? {
    val t = raw.trim()
    if (t.isEmpty() || t == "全部" || t == "臻彩") return null
    return when {
        t.contains("纪录") -> "纪录片"
        t.contains("短") && (t.contains("剧") || t.contains("漫")) -> "短剧"
        t.contains("动漫") || t.contains("动画") || t.contains("番剧") -> "动漫"
        t.contains("综艺") || t.contains("真人秀") -> "综艺"
        t.contains("剧") -> "剧集"
        t.contains("电影") || t.contains("片") -> "电影"
        else -> null
    }
}

/**
 * 卡片灰字里的分类：优先用当前分类名（选了「剧集/动漫/综艺」时最准），其次源站 type，
 * 源站 type 只写「影片」时没法区分，就按片名 / 备注推断：带「第 X 季 / 集数进度」算剧集，其余默认电影。
 */
fun categoryLabel(item: TvItem, catName: String = ""): String {
    normCat(catName)?.let { return it }
    val ty = item.type.trim()
    if (ty.isNotEmpty() && ty != "影片" && ty != "视频" && ty != "其他") normCat(ty)?.let { return it }
    val g = item.genre
    if (g.contains("动漫") || g.contains("动画")) return "动漫"
    if (g.contains("综艺")) return "综艺"
    if (g.contains("纪录")) return "纪录片"
    if (g.contains("短剧")) return "短剧"
    val t = item.title
    val raw = item.remarks
    if (t.contains("短剧")) return "短剧"
    if (t.contains("动漫") || t.contains("动画") || t.contains("番剧")) return "动漫"
    if (t.contains("综艺")) return "综艺"
    // 注意：只有带集数（第 N 集 / 全 N 集 / 完结）的才算剧集；「更新至HD」是电影出了高清版，不能算剧集
    if (REMARK_SEASON_RE.containsMatchIn(t) || episodeLabel(raw).isNotEmpty() || raw.contains("集")) return "剧集"
    return "电影"
}

fun prettyRemark(raw: String, compact: Boolean = false): String {
    val s = raw.trim().replace('\u3000', ' ')
    if (s.isEmpty()) return ""
    if (s.length > 12 || s.contains('|') || s.contains('｜')) return s
    val low = s.lowercase()
    val out = ArrayList<String>(4)
    qualityLabel(low).takeIf { it.isNotEmpty() }?.let { out += it }
    if (low.contains("抢先") || low.contains("枪版") || REMARK_TC_RE.containsMatchIn(low)) out += "抢先版"
    if (low.contains("中字") || low.contains("中英") || low.contains("中文字幕")) out += "中字"
    if (low.contains("粤语")) out += "粤语"
    if (low.contains("国语") || low.contains("普通话")) out += "国语"
    if (low.contains("双语")) out += "双语"
    episodeLabel(s).takeIf { it.isNotEmpty() }?.let { out += it }
    /* 既没有清晰度 / 语言 / 集数（比如「热播」「独播」）原样保留；纯「更新至HD」只剩清晰度，不再拼「更新中」 */
    if (out.isEmpty()) return if (low.contains("更新") || low.contains("完结")) "" else s
    return out.distinct().joinToString(if (compact) "·" else " · ")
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
    hiRes: Boolean = false,
    alts: List<Pair<String, String>> = emptyList(),
    onImageSize: ((Int, Int) -> Unit)? = null,
    bg: Color? = null
) {
    /* 候选封面：主地址 + 同条目其它片源的封面。
       豆瓣图片默认给的是 270 宽的 s_ratio_poster：普通卡片升到 m（540），
       详情页全幅背景（hiRes）升到 l（1080）；非豆瓣地址原样不变。
       豆瓣图床要求带电影页 Referer，否则 418。
       有的片源封面挂在第三方转存（百度图床等）会空回，这时按顺序往下试备选图。 */
    val sources = remember(url, referer, alts, hiRes) {
        val raw = ArrayList<Pair<String, String>>()
        if (url.isNotEmpty()) raw.add(url to referer)
        alts.forEach { a -> if (a.first.isNotEmpty() && raw.none { it.first == a.first }) raw.add(a) }
        raw.map { (u, r) ->
            val s = com.possi.tvbox.doubanUpgrade(u, if (hiRes) "l" else "m")
            val rf = if (s.contains("doubanio.com")) "https://movie.douban.com/" else r
            s to rf
        }
    }
    val capW = if (hiRes) 0 else if (phonePerfFast) minOf(maxWidth, 300) else maxWidth
    /* 百度图床转存（gimg*.baidu.com/gimg）和 127.0.0.1:-1 代理这类地址经常只回空壳/占位图，排到最后再试 */
    val ordered = remember(sources) {
        val bad = Regex("gimg\\d*\\.baidu\\.com/gimg|127\\.0\\.0\\.1:-1")
        sources.sortedBy { if (bad.containsMatchIn(it.first)) 1 else 0 }
    }
    /* 同步取内存里已有的图当首帧初值：列表回收后再滚回来、或详情页用已缓存的小图顶大图，
       第一帧就能直接出图，不再先闪一帧灰占位、等 IO 线程回来才换图 */
    val initial = remember(ordered, capW) {
        var hit: ImageBitmap? = null
        for (pair in ordered.take(4)) {
            val src = pair.first
            if (src.isEmpty()) continue
            val b = NetImages.peek(src, capW) ?: NetImages.peekAny(src)
            if (b != null) { hit = b.asImageBitmap(); break }
        }
        hit
    }
    /* 候选封面竞速：主图能出就用主图；主图是占位假图/坏链时，并行的备选里谁先回来用谁 */
    val bmp by produceState<ImageBitmap?>(initialValue = initial, ordered, capW) {
        val loaded = withContext(Dispatchers.IO) {
            NetImages.loadFirst(ordered.take(4), capW)?.asImageBitmap()
        }
        if (loaded != null) value = loaded
    }
    LaunchedEffect(bmp) {
        val b = bmp
        if (b != null && b.width > 0 && b.height > 0) onImageSize?.invoke(b.width, b.height)
    }
    Box(modifier.clip(RoundedCornerShape(radius)).background(bg ?: if (phoneDark) Color(0xFF23252C) else Color(0xFFE2E2E6))) {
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
        } else if (sources.isEmpty()) {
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
    stroke: Float = 1.8f,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.size(size)) {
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

    /* 官方轮廓填充图标（SVG path 数据）：tx/ty/sc 把原始坐标归一到 24 栅格 */
    fun fillPath(d: String, tx: Float = 0f, ty: Float = 0f, sc: Float = 1f, evenOdd: Boolean = false) {
        val p = PathParser().parsePathString(d).toPath()
        if (evenOdd) p.fillType = PathFillType.EvenOdd
        withTransform({
            translate(tx * u, ty * u)
            scale(sc * u, sc * u, pivot = Offset.Zero)
        }) { drawPath(p, color, style = Fill) }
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
            /* Bootstrap Icons · arrow-clockwise（B1，官方原版轮廓，16 栅格 → 24） */
            fillPath(BI_REFRESH_RING, sc = 1.5f, evenOdd = true)
            fillPath(BI_REFRESH_HEAD, sc = 1.5f)
        }
        "clock" -> { ci(12f, 12f, 8.5f); pl(listOf(12f to 7.5f, 12f to 12f, 15f to 14f)) }
        /* 历史播放：官方 Material Icons「history」（逆时针圆环箭头 + 时针，24 栅格轮廓） */
        "history" -> fillPath(MI_HISTORY_D)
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
        "rew10" -> fillPath(SF_REW10_D, SF_REW10_TX, SF_REW10_TY, SF_REW10_SC)
        "fwd10" -> fillPath(SF_FWD10_D, SF_FWD10_TX, SF_FWD10_TY, SF_FWD10_SC)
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

// ---- 官方轮廓（自动生成：Bootstrap arrow-clockwise，Apple SF gobackward.10 / goforward.10，Material history） ----
private const val MI_HISTORY_D = "M13 3a9 9 0 0 0-9 9H1l3.89 3.89.07.14L9 12H6c0-3.87 3.13-7 7-7s7 3.13 7 7-3.13 7-7 7c-1.93 0-3.68-.79-4.94-2.06l-1.42 1.42A8.954 8.954 0 0 0 13 21a9 9 0 0 0 0-18zm-1 5v5l4.28 2.54.72-1.21-3.5-2.08V8H12z"
private const val BI_REFRESH_RING = "M8 3a5 5 0 1 0 4.546 2.914a.5.5 0 0 1 .908-.417A6 6 0 1 1 8 2z"
private const val BI_REFRESH_HEAD = "M8 4.466V.534a.25.25 0 0 1 .41-.192l2.36 1.966c.12.1.12.284 0 .384L8.41 4.658A.25.25 0 0 1 8 4.466"
private const val SF_REW10_D = "M10.27 26.3Q6.05 26.3 3.02 23.3Q0 20.3 0 16.08Q0 13.59 1.15 11.41Q2.3 9.23 4.27 7.78Q4.59 7.55 4.97 7.59Q5.34 7.64 5.53 7.97Q5.95 8.62 5.25 9.19Q1.69 11.77 1.69 16.08Q1.69 19.64 4.2 22.12Q6.7 24.61 10.27 24.61Q13.83 24.61 16.29 22.12Q18.75 19.64 18.75 16.08Q18.75 13.03 16.9 10.71Q15.05 8.39 12.19 7.73V9.19Q12.19 9.7 11.86 9.87Q11.53 10.03 11.11 9.7L7.92 7.45Q7.12 6.89 7.92 6.33L11.16 4.08Q11.58 3.8 11.88 3.94Q12.19 4.08 12.19 4.59V6Q15.75 6.7 18.12 9.56Q20.48 12.42 20.48 16.08Q20.48 20.3 17.46 23.3Q14.44 26.3 10.27 26.3ZM9.89 16.31Q9.89 14.48 10.64 13.38Q11.39 12.28 12.66 12.28Q13.92 12.28 14.67 13.38Q15.42 14.48 15.42 16.31Q15.42 18.09 14.67 19.2Q13.92 20.3 12.66 20.3Q11.39 20.3 10.64 19.2Q9.89 18.09 9.89 16.31ZM7.45 20.16Q6.8 20.16 6.8 19.5V13.97L5.86 14.62Q5.62 14.81 5.39 14.81Q4.83 14.81 4.83 14.2Q4.83 13.83 5.16 13.64L6.52 12.7Q7.03 12.38 7.36 12.38Q8.06 12.38 8.06 13.17V19.5Q8.06 20.16 7.45 20.16ZM14.11 16.31Q14.11 13.5 12.66 13.5Q11.2 13.5 11.2 16.31Q11.2 19.08 12.66 19.08Q14.11 19.08 14.11 16.31Z"
private const val SF_REW10_TX = 2.8577f; private const val SF_REW10_TY = -1.4728f; private const val SF_REW10_SC = 0.89261f
private const val SF_FWD10_D = "M10.27 26.3Q6.05 26.3 3.02 23.3Q0 20.3 0 16.08Q0 12.42 2.37 9.56Q4.73 6.7 8.3 6V4.59Q8.3 4.08 8.62 3.91Q8.95 3.75 9.38 4.08L12.56 6.33Q13.36 6.89 12.56 7.45L9.33 9.7Q8.91 9.98 8.6 9.84Q8.3 9.7 8.3 9.19V7.73Q5.44 8.39 3.59 10.71Q1.73 13.03 1.73 16.08Q1.73 19.64 4.22 22.12Q6.7 24.61 10.27 24.61Q13.83 24.61 16.31 22.12Q18.8 19.64 18.8 16.08Q18.8 11.77 15.23 9.19Q14.58 8.67 14.95 7.97Q15.14 7.64 15.52 7.59Q15.89 7.55 16.22 7.78Q18.19 9.23 19.34 11.41Q20.48 13.59 20.48 16.08Q20.48 20.3 17.46 23.3Q14.44 26.3 10.27 26.3ZM15.42 16.31Q15.42 18.09 14.67 19.2Q13.92 20.3 12.66 20.3Q11.39 20.3 10.66 19.22Q9.94 18.14 9.94 16.31Q9.94 14.48 10.66 13.38Q11.39 12.28 12.66 12.28Q13.92 12.28 14.67 13.38Q15.42 14.48 15.42 16.31ZM7.45 20.16Q6.84 20.16 6.84 19.5V13.97L5.91 14.62Q5.67 14.81 5.39 14.81Q4.83 14.81 4.83 14.2Q4.83 13.83 5.16 13.64L6.52 12.7Q7.03 12.38 7.36 12.38Q8.11 12.38 8.11 13.17V19.5Q8.11 20.16 7.45 20.16ZM14.11 16.31Q14.11 13.5 12.66 13.5Q11.2 13.5 11.2 16.31Q11.2 19.08 12.66 19.08Q14.11 19.08 14.11 16.31Z"
private const val SF_FWD10_TX = 2.8705f; private const val SF_FWD10_TY = -1.4401f; private const val SF_FWD10_SC = 0.89136f
