@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.possi.tvbox.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.possi.tvbox.DataEngine
import com.possi.tvbox.NativeInput
import com.possi.tvbox.PlayerActivity
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/* ==========================================================================
   原生页面（搜索 / 详情 / 直播 / 云盘 / 放映厅）
   --------------------------------------------------------------------------
   数据全部来自隐藏 WebView 里的数据引擎（DataEngine），页面只负责画与焦点。
   尺寸沿用 Rem：1rem = 屏幕宽度 0.8333%，和网页版同一套换算。
   ========================================================================== */

/* ---------------- 通用组件 ---------------- */

/** 海报底部压暗：提到常量，别每帧重组都新建一个 Brush */
private val PosterShade = Brush.verticalGradient(
    0.46f to Color.Transparent,
    0.68f to Color(0x4D000000),
    1f to Color(0xE0000000)
)

/** 网络海报卡：拿到图就铺图，拿不到退回灰阶几何底（和网页版 posterArt 同观感） */
@Composable
fun TvPosterCard(
    rem: Rem,
    item: TvItem,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.05f else 1f,
        animationSpec = tween(150),
        label = "posterScale"
    )
    val shape = RoundedCornerShape(rem.r(0.55f))
    /* 6 列海报墙实际显示宽约 232px，解到 240 就够，再大只是白烧纹理带宽 */
    val art = remoteArt(item.pic, item.picRef, maxWidth = 240)
    val fallback = remember(item.id) { gradientOf(item) }
    /* graphicsLayer 必须始终挂着：之前为了省合成开销改成「聚焦时才加 / 失焦就摘」，
       修饰符链一变化，focusable 的节点会被重建，焦点当场丢掉 ——
       表现就是「按方向键页面在动、卡片却永远不高亮、确认键偶尔生效」。
       scale 恒为 1 时 Compose 不会真的建层，静止卡本来就没什么额外开销。 */
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .tvFocus(onClick = onClick) { focused = it }
    ) {
        Box(Modifier.fillMaxSize().background(fallback))
        if (art != null) {
            Image(
                art,
                contentDescription = item.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(PosterShade)
        )
        // 右上角角标（新片 / 4K 之类）
        if (item.remarks.isNotEmpty()) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(rem.r(0.55f))
                    .clip(RoundedCornerShape(percent = 50))
                    .background(Color(0x8C000000))
                    .padding(horizontal = rem.r(0.5f), vertical = rem.r(0.12f))
            ) {
                Text(
                    item.remarks.take(6),
                    color = Color(0xE6FFFFFF),
                    fontSize = rem.sp(0.72f),
                    fontWeight = FontWeight.Medium
                )
            }
        }
        if (showTitle) {
            Text(
                item.title,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = rem.r(0.9f), end = rem.r(0.9f), bottom = rem.r(0.8f)),
                color = Color.White,
                fontSize = if (item.title.length > 6) rem.sp(1.06f) else rem.sp(1.32f),
                fontWeight = FontWeight.Black,
                letterSpacing = 0.045.em,
                lineHeight = rem.sp(1.45f),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (item.rating.isNotEmpty() && item.rating != "0" && item.rating != "0.0") {
            Text(
                "★ " + item.rating,
                modifier = Modifier.align(Alignment.TopStart).padding(rem.r(0.55f)),
                color = Color(0xFFFFD479),
                fontSize = rem.sp(0.78f),
                fontWeight = FontWeight.Bold
            )
        }
        if (focused) {
            Box(Modifier.fillMaxSize().border(rem.r(0.12f), Color(0x66FFFFFF), shape))
        }
    }
}

/**
 * 首页海报卡：一比一复刻网页版 #screen-home .rail（screens.css「首页海报行 1:1 复刻」）
 *  - 卡片 13.45rem 宽、海报比例 150%（--poster-pad）、圆角 .55rem、聚焦 1.07 向上长
 *  - 海报上不放任何文字（首页把 title / badge / shade 都隐藏了）
 *  - 海报下方一行：左侧槽位里的大号半透明序号 + 片名 + 「年份 · 类型」
 */
@Composable
fun HomePosterCard(
    rem: Rem,
    item: TvItem,
    index: Int = 0,
    modifier: Modifier = Modifier,
    /* 放映厅复用这套：不画序号槽、片名 1.02rem、副行 .8rem（screens.css .hall .poster-*）
       hall = true 时按 .hall 规则：海报左上角红色角标、副行走「年份 · 评分 · 来源」 */
    showIndex: Boolean = true,
    hall: Boolean = false,
    nameSize: Float = 1.05f,
    lineSize: Float = 0.78f,
    metaTop: Float = 0.3f,
    onFocus: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.07f else 1f,
        animationSpec = tween(150),
        label = "homePosterScale"
    )
    val shape = RoundedCornerShape(rem.r(0.55f))
    val art = remoteArt(item.pic, item.picRef, maxWidth = 240)
    val fallback = remember(item.id) { gradientOf(item) }
    /* 网页版 posterMetaHTML：年份 · 评分（没评分用角标文字）· 来源 */
    val meta = if (hall) {
        val bits = mutableListOf<String>()
        if (item.year.isNotEmpty()) bits.add(item.year)
        if (item.rating.isNotEmpty() && item.rating != "0" && item.rating != "0.0") {
            bits.add("${item.rating} 分")
        } else if (item.remarks.isNotEmpty()) {
            bits.add(item.remarks.take(6))
        }
        val src = item.siteName.ifEmpty { if (item.source == "douban") "豆瓣" else "" }
        if (src.isNotEmpty()) bits.add(src)
        bits.joinToString(" · ")
    } else {
        listOf(item.year, item.type.ifEmpty { item.genre })
            .filter { it.isNotEmpty() }
            .joinToString(" · ")
    }

    /* 焦点挂在整张卡（海报 + 片名 + 年份）上，不挂海报本身：
       挂海报时 bringIntoView 只把海报滚进来，卡下面的序号/片名会被切在屏幕外 */
    Column(
        modifier.tvFocus(onClick = onClick) { focused = it; onFocus?.invoke(it) }
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f / 1.5f)
                /* transform-origin: center bottom —— 聚焦是整块往上长，不会顶到上一行标题 */
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0.5f, 1f)
                }
                .clip(shape)
        ) {
            Box(Modifier.fillMaxSize().background(fallback))
            if (art != null) {
                Image(
                    art,
                    contentDescription = item.title,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }
            /* 左上角角标（screens.css .poster-badge：top/left .8rem、padding .18 .5、
               圆角 .35rem、红底 #ff3b30、字号 .82rem / 700） */
            if (hall && item.remarks.isNotEmpty()) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .padding(rem.r(0.8f))
                        .clip(RoundedCornerShape(rem.r(0.35f)))
                        .background(Color(0xFFFF3B30))
                        .padding(horizontal = rem.r(0.5f), vertical = rem.r(0.18f))
                ) {
                    Text(
                        item.remarks.take(8),
                        color = Color.White,
                        fontSize = rem.sp(0.82f),
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.04.em,
                        maxLines = 1
                    )
                }
            }
            if (focused) {
                Box(Modifier.fillMaxSize().border(rem.r(0.12f), Color(0x66FFFFFF), shape))
            }
        }
        Box(Modifier.fillMaxWidth().padding(top = rem.r(metaTop))) {
            Column(Modifier.fillMaxWidth()) {
                Text(
                    item.title,
                    color = if (hall) Color(0xF7FFFFFF) else Tok.t2,
                    fontSize = rem.sp(nameSize),
                    lineHeight = rem.sp(nameSize * 1.4f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (meta.isNotEmpty()) {
                    Text(
                        meta,
                        modifier = if (hall) Modifier.padding(top = rem.r(0.16f)) else Modifier,
                        /* 首页副行 .9 白、放映厅 .62 白（实测 .poster-info span / .hall .poster-line） */
                        color = if (hall) Color(0x9EFFFFFF) else Color(0xE6FFFFFF),
                        fontSize = rem.sp(lineSize),
                        lineHeight = rem.sp(lineSize * 1.4f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            /* 序号：右边缘贴在卡片左边外侧 .58rem，落在轨道的左侧槽位里
               （网页版是 position:absolute; right: calc(100% + .58rem); bottom: -.26rem）。
               -.26rem 在网页端是补偿字体下沿空隙；Compose 的 Text 行盒下沿空隙更大，
               按像素实测再抬 .4rem，数字墨迹底边才和副标题底边平齐 */
            if (showIndex) {
                Text(
                    (index + 1).toString(),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset(x = rem.r(-3.78f), y = -rem.r(0.4f))
                        .width(rem.r(3.2f)),
                    color = Color(0x8CFFFFFF),
                    fontSize = rem.sp(2.85f),
                    lineHeight = rem.sp(2.85f),
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.End,
                    maxLines = 1
                )
            }
        }
    }
}

private fun gradientOf(item: TvItem): Brush {
    val c1 = parseHex(item.colors.getOrNull(0)) ?: Color(0xFF3A4A5E)
    val c2 = parseHex(item.colors.getOrNull(1)) ?: Color(0xFF10141C)
    return Brush.linearGradient(listOf(c1, c2))
}

private fun parseHex(hex: String?): Color? {
    if (hex.isNullOrEmpty()) return null
    return try {
        val v = hex.removePrefix("#")
        val n = v.toLong(16)
        if (v.length == 6) Color(0xFF000000 or n) else Color(n)
    } catch (e: Exception) {
        null
    }
}

/** 页面头部：返回圆钮 + 标题 + 右侧说明 */
@Composable
fun PageHeader(
    rem: Rem,
    title: String,
    subtitle: String = "",
    onBack: () -> Unit,
    trailing: @Composable () -> Unit = {}
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = rem.r(3f), end = rem.r(3f), top = rem.r(2.6f)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        var focus by remember { mutableStateOf(false) }
        Box(
            Modifier
                .size(rem.r(3.1f))
                .clip(CircleShape)
                .background(if (focus) Tok.invertBg else Tok.hudGlass)
                .border(1.dp, if (focus) Color.Transparent else Tok.hudLine, CircleShape)
                .tvFocus(onClick = onBack) { focus = it },
            contentAlignment = Alignment.Center
        ) {
            BackGlyph(rem.r(1.3f), if (focus) Tok.invertInk else Tok.ink)
        }
        Text(
            title,
            modifier = Modifier.padding(start = rem.r(1.4f)),
            color = Tok.ink,
            fontSize = rem.sp(1.9f),
            fontWeight = FontWeight.Bold
        )
        if (subtitle.isNotEmpty()) {
            Text(
                subtitle,
                modifier = Modifier.padding(start = rem.r(1.2f)),
                color = Tok.t4,
                fontSize = rem.sp(1.0f)
            )
        }
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

@Composable
fun BackGlyph(size: androidx.compose.ui.unit.Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.14f
        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.62f, h * 0.12f),
            androidx.compose.ui.geometry.Offset(w * 0.28f, h * 0.5f), sw,
            androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.28f, h * 0.5f),
            androidx.compose.ui.geometry.Offset(w * 0.62f, h * 0.88f), sw,
            androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

/** 空态 / 错误态下的可聚焦操作胶囊。
    这类页面原来一个焦点节点都没有，遥控按哪都没反应（焦点根本没地方落）。 */
@Composable
fun ActionPill(
    rem: Rem,
    text: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focus by remember { mutableStateOf(false) }
    Box(
        modifier
            .height(rem.r(3f))
            .clip(RoundedCornerShape(percent = 50))
            .background(if (focus) Tok.invertBg else Tok.hudGlass)
            .border(
                1.dp,
                if (focus) Color.Transparent else Tok.hudLine,
                RoundedCornerShape(percent = 50)
            )
            .tvFocus(onClick = onClick) { focus = it }
            .padding(horizontal = rem.r(1.8f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = if (focus) Tok.invertInk else Tok.ink,
            fontSize = rem.sp(1f),
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
fun LoadingBox(rem: Rem, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(
            Modifier.size(rem.r(1.2f)),
            color = Color(0x80FFFFFF),
            strokeWidth = 2.dp
        )
        Text(
            text,
            modifier = Modifier.padding(start = rem.r(0.8f)),
            color = Tok.t3,
            fontSize = rem.sp(1.05f)
        )
    }
}

/* ---------------- 搜索 ---------------- */

data class SearchGroup(val siteName: String, val items: List<TvItem>)

/** 最近搜索（本地 SharedPreferences，顺序保留；网页版存在 localStorage，两边各一份） */
private const val PREFS_SEARCH_HIST = "possi_tv_search"

private fun readSearchHist(ctx: android.content.Context): List<String> = runCatching {
    val raw = ctx.getSharedPreferences(PREFS_SEARCH_HIST, android.content.Context.MODE_PRIVATE)
        .getString("recent", "[]") ?: "[]"
    val a = JSONArray(raw)
    (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotEmpty() } }
}.getOrDefault(emptyList())

private fun writeSearchHist(ctx: android.content.Context, list: List<String>) {
    runCatching {
        val a = JSONArray()
        list.forEach { a.put(it) }
        ctx.getSharedPreferences(PREFS_SEARCH_HIST, android.content.Context.MODE_PRIVATE)
            .edit().putString("recent", a.toString()).apply()
    }
}

/** 续播记录：播放器退出时写进 possi_resume（首页「继续观看」同一份） */
private data class ResumeRow(
    val title: String,
    val url: String,
    val poster: String,
    val header: String,
    val pos: Long,
    val dur: Long,
    val epName: String,
    val from: String,
    val at: Long
)

private fun readResumeRows(ctx: android.content.Context): List<ResumeRow> = runCatching {
    val raw = ctx.getSharedPreferences("possi_resume", android.content.Context.MODE_PRIVATE)
        .getString("list", "[]") ?: "[]"
    val a = JSONArray(raw)
    val out = mutableListOf<ResumeRow>()
    for (i in 0 until a.length()) {
        val o = a.optJSONObject(i) ?: continue
        val title = o.optString("title")
        val url = o.optString("url")
        val dur = o.optLong("dur")
        val pos = o.optLong("pos")
        if (title.isEmpty() || url.isEmpty() || dur <= 0 || pos <= 0) continue
        out.add(
            ResumeRow(
                title, url, o.optString("poster"), o.optString("header"),
                pos, dur, o.optString("epName"), o.optString("from"), o.optLong("at")
            )
        )
    }
    out.sortedByDescending { it.at }
}.getOrDefault(emptyList())

@Composable
fun SearchScreen(
    rem: Rem,
    engine: DataEngine,
    library: Library,
    initialKw: String = "",
    onBack: () -> Unit,
    onPick: (TvItem) -> Unit
) {
    val ctx = LocalContext.current
    val act = ctx as? Activity
    /* input = 输入框里的字；submitted = 真正拿去搜的关键词。
       旧版是「按了搜索才发请求」，这里照做，避免每按一个字母就打一轮全网。 */
    var input by remember { mutableStateOf(initialKw) }
    var submitted by remember { mutableStateOf(initialKw.trim()) }
    var keyboard by remember { mutableStateOf(initialKw.trim().isEmpty()) }
    var groups by remember { mutableStateOf<List<SearchGroup>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0 to 0) }
    var error by remember { mutableStateOf("") }
    var activeSource by remember { mutableStateOf("全部") }
    /* 结果墙当前聚焦格：左右只在本行走，走在首/尾列就停住，
       避免 Compose 把焦点甩到右上角的搜索框/键盘上 */
    var resultIdx by remember { mutableIntStateOf(0) }
    var history by remember { mutableStateOf(readSearchHist(ctx)) }
    var hotTitles by remember { mutableStateOf<List<String>>(emptyList()) }
    var hotLoading by remember { mutableStateOf(true) }
    var resume by remember { mutableStateOf(readResumeRows(ctx)) }
    val barFocus = remember { FocusRequester() }
    val kbdFocus = remember { FocusRequester() }
    val resultFocus = remember { FocusRequester() }

    fun commit(q: String) {
        val k = q.trim()
        if (k.isEmpty()) return
        input = k
        submitted = k
        keyboard = false
        activeSource = "全部"
        history = (listOf(k) + history.filter { it != k }).take(10)
        writeSearchHist(ctx, history)
    }

    /* 实时热门（旧版空态左列「热播」）：引擎返回豆瓣当前热搜片名 */
    LaunchedEffect(Unit) {
        engine.request("hotSearch") { obj ->
            val a = obj.optJSONArray("titles")
            val list = mutableListOf<String>()
            if (a != null) for (i in 0 until a.length()) {
                val t = a.optString(i).trim()
                if (t.isNotEmpty()) list.add(t)
            }
            if (list.isNotEmpty()) hotTitles = list
            if (obj.optBoolean("final", true)) hotLoading = false
        }
        if (initialKw.trim().isNotEmpty()) {
            history = (listOf(initialKw.trim()) + history.filter { it != initialKw.trim() }).take(10)
            writeSearchHist(ctx, history)
        }
    }

    LaunchedEffect(submitted) {
        if (submitted.isEmpty()) {
            groups = emptyList()
            error = ""
            searching = false
            return@LaunchedEffect
        }
        groups = emptyList()
        error = ""
        activeSource = "全部"
        searching = true
        progress = 0 to 0
        engine.request("search", JSONObject().put("kw", submitted)) { obj ->
            if (!obj.optBoolean("ok", true) && obj.optJSONArray("groups") == null) {
                error = obj.optString("error", "搜索失败")
                searching = false
                return@request
            }
            val arr = obj.optJSONArray("groups")
            val list = mutableListOf<SearchGroup>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val g = arr.optJSONObject(i) ?: continue
                    val items = parseItems(g.optJSONArray("items"))
                    if (items.isNotEmpty()) list.add(SearchGroup(g.optString("siteName"), items))
                }
            }
            groups = list
            if (obj.has("done") || obj.has("total")) {
                progress = obj.optInt("done") to obj.optInt("total")
            }
            if (obj.optBoolean("final")) searching = false
        }
    }

    val liveItems = remember(groups, activeSource) {
        if (activeSource == "全部") groups.flatMap { it.items }
        else groups.firstOrNull { it.siteName == activeSource }?.items ?: emptyList()
    }
    /* 结果墙只往尾部追加：二十多个源是流式回一批画一批的，
       如果每次都按 groups 重排，用户正按左右键时整面墙会往前/往上顶，看起来就是画面抖。
       这里保持已上屏的顺序不动，新条目接在后面（换关键词 / 换源时才重置）。 */
    var shownItems by remember(submitted, activeSource) { mutableStateOf<List<TvItem>>(emptyList()) }
    LaunchedEffect(liveItems) {
        if (liveItems.isEmpty()) return@LaunchedEffect
        if (shownItems.isEmpty()) {
            shownItems = liveItems
            return@LaunchedEffect
        }
        val seen = shownItems.mapTo(HashSet()) { it.id + "|" + it.title }
        val add = liveItems.filter { (it.id + "|" + it.title) !in seen }
        if (add.isNotEmpty()) shownItems = shownItems + add
    }

    /* 焦点：键盘开着落在 Q 键（旧版 focus.js 的第一落点），结果一上屏就落在第一张卡。
       注意不能等 searching=false —— 二十多个源聚合要十几秒，旧版是「有结果就先给焦点」；
       也不能每次流式多回一批就抢一次焦点，所以每轮只自动聚焦一次 */
    var autoFocused by remember(keyboard, submitted) { mutableStateOf(false) }
    LaunchedEffect(keyboard, submitted, shownItems.size) {
        if (autoFocused) return@LaunchedEffect
        if (keyboard) {
            repeat(20) {
                kotlinx.coroutines.delay(60)
                if (runCatching { kbdFocus.requestFocus() }.isSuccess) {
                    autoFocused = true
                    return@LaunchedEffect
                }
            }
            return@LaunchedEffect
        }
        if (shownItems.isNotEmpty()) {
            repeat(20) {
                kotlinx.coroutines.delay(60)
                if (runCatching { resultFocus.requestFocus() }.isSuccess) {
                    autoFocused = true
                    return@LaunchedEffect
                }
            }
        } else if (!searching) {
            if (runCatching { barFocus.requestFocus() }.isSuccess) autoFocused = true
        }
    }

    fun playResume(r: ResumeRow) {
        val extra = JSONObject()
            .put("resume", r.pos)
            .put("poster", r.poster)
            .put("epName", r.epName)
            .put("from", r.from)
        val i = Intent(ctx, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_URL, r.url)
            .putExtra(PlayerActivity.EXTRA_TITLE, r.title)
            .putExtra(PlayerActivity.EXTRA_HEADERS, r.header)
            .putExtra(PlayerActivity.EXTRA_EXTRA, extra.toString())
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    BackHandler {
        if (!keyboard && submitted.isNotEmpty()) keyboard = true else onBack()
    }

    Box(Modifier.fillMaxSize()) {
        /* 旧版搜索是压在首页上的浮层：底下一层虚化剧照 + 40% 黑幕，
           上面才是 93vw × 90vh 的圆角面板（实测 1190×648 @1280） */
        val wallArt = rememberHeroWall(library)
        if (wallArt != null) {
            Image(
                wallArt,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = 0.42f
                        scaleX = 1.12f
                        scaleY = 1.12f
                    },
                contentScale = ContentScale.Crop
            )
        }
        Box(Modifier.fillMaxSize().background(Color(0x66040406)))

        /* 点过「搜索」之后是整屏结果（.search-sheet.is-full：100vw×100vh、无圆角、
           #0d0d10 不透明底）；只有还在输入/键盘态才是 93vw×90vh 的浮层 */
        val full = !keyboard && submitted.isNotEmpty()
        Column(
            Modifier
                .then(
                    if (full) {
                        Modifier
                            .fillMaxSize()
                            .background(Color(0xFF0D0D10))
                    } else {
                        Modifier
                            .align(Alignment.Center)
                            .fillMaxWidth(0.93f)
                            .fillMaxHeight(0.90f)
                            .clip(RoundedCornerShape(rem.r(1.8f)))
                            .background(Color(0xF5151517))
                            .border(1.dp, Color(0x17FFFFFF), RoundedCornerShape(rem.r(1.8f)))
                    }
                )
                /* 旧版 .search-sheet：padding 1.4rem 2.1rem、gap（条与条之间）≈1.5rem */
                .padding(horizontal = rem.r(2.1f), vertical = rem.r(1.4f))
        ) {
            /* ── 搜索框（.search-bar 4rem 高 / 圆角 1.15rem / 深色玻璃 / 字 1.22rem） ── */
            var barFocused by remember { mutableStateOf(false) }
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(rem.r(4f))
                    .clip(RoundedCornerShape(rem.r(1.15f)))
                    .background(Color(0x17FFFFFF))
                    .border(
                        1.dp,
                        if (barFocused) Color(0x59FFFFFF) else Color(0x1AFFFFFF),
                        RoundedCornerShape(rem.r(1.15f))
                    )
                    .focusRequester(barFocus)
                    .tvFocus(onClick = {
                        act?.let {
                            NativeInput.show(it, "搜索", "输入片名 / 演员", input, "例如：三体") { text ->
                                if (text != null) input = text.trim()
                            }
                        }
                    }) { barFocused = it }
                    .padding(horizontal = rem.r(1.4f)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SearchGlyph(rem.r(1.4f), Color(0x85FFFFFF), rem)
                Text(
                    if (input.isEmpty()) "片名 / 歌名，支持拼音全拼或首字母…" else input,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = rem.r(1f)),
                    color = if (input.isEmpty()) Color(0xFF9A9AA0) else Color(0xEBFFFFFF),
                    fontSize = rem.sp(1.22f),
                    lineHeight = rem.sp(1.5f),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                /* 旧版清空钮一直在（空输入时只是没意义），不随输入显隐 */
                var clearFocus by remember { mutableStateOf(false) }
                Box(
                    Modifier
                        .padding(start = rem.r(0.8f))
                        .size(rem.r(2.5f))
                        .clip(CircleShape)
                        .background(if (clearFocus) Color.White else Color(0xFF101013))
                        .tvFocus(onClick = { input = "" }) { clearFocus = it },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "×",
                        color = if (clearFocus) Tok.invertInk else Color.White,
                        fontSize = rem.sp(1.05f),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            /* 旧版搜索框下面固定留着一条 2.6rem 的候选条（空态也占位），
               所以正文到搜索框下沿的间距是「2.6rem + 行距」≈4rem */
            Spacer(Modifier.height(rem.r(4f)))

            Row(Modifier.fillMaxWidth().weight(1f)) {
                /* ── 数据源列（有结果且不止一个站点时才出现，15.6rem） ── */
                if (submitted.isNotEmpty() && groups.size > 1) {
                    SearchSourceColumn(
                        rem, groups, activeSource,
                        Modifier.width(rem.r(15.6f)).fillMaxHeight()
                    ) { activeSource = it }
                    Spacer(Modifier.width(rem.r(1.5f)))
                }

                /* ── 结果 / 空态（.result-list：黑 30% + 发丝边 + 1.05rem 圆角） ── */
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(rem.r(1.05f)))
                        .background(Color(0x4D000000))
                        .border(1.dp, Color(0x14FFFFFF), RoundedCornerShape(rem.r(1.05f)))
                        .padding(
                            start = rem.r(0.95f), end = rem.r(0.95f),
                            top = rem.r(0.6f), bottom = rem.r(1.1f)
                        )
                ) {
                    when {
                        submitted.isEmpty() && input.trim().isEmpty() -> SearchDiscover(
                            rem, input, history, hotTitles, hotLoading, resume,
                            onSearch = { commit(it) },
                            onHistory = { q -> commit(q) },
                            onResume = { playResume(it) }
                        )
                        submitted.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                SearchGlyph(rem.r(2.4f), Color(0x52FFFFFF), rem)
                                Spacer(Modifier.height(rem.r(0.9f)))
                                Text(
                                    "按「搜索」开始查找：${input.trim()}",
                                    color = Tok.t2,
                                    fontSize = rem.sp(1.05f)
                                )
                                Spacer(Modifier.height(rem.r(0.4f)))
                                Text(
                                    "也可以用右侧软键盘继续输入",
                                    color = Tok.t4,
                                    fontSize = rem.sp(0.8f)
                                )
                            }
                        }
                        error.isNotEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(error, color = Tok.t3, fontSize = rem.sp(1.2f))
                        }
                        groups.isEmpty() && searching -> Box(
                            Modifier.fillMaxSize(), contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                SearchGlyph(rem.r(2.4f), Color(0x52FFFFFF), rem)
                                Spacer(Modifier.height(rem.r(0.9f)))
                                Text(
                                    "正在各个数据源并发搜索… " + if (progress.second > 0)
                                        "${progress.first}/${progress.second}" else "",
                                    color = Tok.t3,
                                    fontSize = rem.sp(1.02f)
                                )
                            }
                        }
                        groups.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                SearchGlyph(rem.r(2.4f), Color(0x52FFFFFF), rem)
                                Spacer(Modifier.height(rem.r(0.9f)))
                                Text("没有找到相关影片", color = Tok.t3, fontSize = rem.sp(1.12f))
                                Spacer(Modifier.height(rem.r(0.4f)))
                                Text(
                                    "换个关键词，或换一个数据源试试",
                                    color = Tok.t4, fontSize = rem.sp(0.8f)
                                )
                            }
                        }
                        else -> {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(if (keyboard) 3 else 5),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onKeyEvent { e ->
                                        if (!keyboard && e.type == KeyEventType.KeyDown) {
                                            val col = resultIdx % 5
                                            if ((e.key == Key.DirectionRight && col == 4) ||
                                                (e.key == Key.DirectionLeft && col == 0)
                                            ) return@onKeyEvent true
                                        }
                                        false
                                    },
                                /* 旧版全屏结果：padding .85rem 4rem 1rem、gap 2.8rem 2.8rem；
                                   键盘态 .45rem .3rem .6rem、gap 1.2rem 1.1rem */
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                    start = rem.r(if (keyboard) 0.3f else 4f),
                                    end = rem.r(if (keyboard) 0.3f else 4f),
                                    top = rem.r(if (keyboard) 0.45f else 0.85f),
                                    bottom = rem.r(if (keyboard) 0.6f else 1f)
                                ),
                                horizontalArrangement = Arrangement.spacedBy(
                                    if (keyboard) rem.r(1.1f) else rem.r(2.8f)
                                ),
                                verticalArrangement = Arrangement.spacedBy(
                                    if (keyboard) rem.r(1.2f) else rem.r(2.8f)
                                )
                            ) {
                                items(shownItems.size) { i ->
                                    val it = shownItems[i]
                                    SearchResultCard(
                                        rem, it,
                                        Modifier.then(
                                            if (i == 0) Modifier.focusRequester(resultFocus) else Modifier
                                        ),
                                        onFocus = { on -> if (on) resultIdx = i }
                                    ) { onPick(it) }
                                }
                            }
                        }
                    }
                }

                /* ── 右侧软键盘（.kb-panel，46rem；收起后结果铺满） ── */
                if (keyboard) {
                    Spacer(Modifier.width(rem.r(1.5f)))
                    SearchKeyboard(
                        rem,
                        focusRequester = kbdFocus,
                        onKey = { ch -> input += ch },
                        onClear = { input = "" },
                        onSpace = { input += " " },
                        onDelete = { if (input.isNotEmpty()) input = input.dropLast(1) },
                        onSubmit = { commit(input) }
                    )
                }
            }
        }
    }
}

/** 搜索空态：最近搜索 chips + 「热播 / 历史播放」两列竖排（旧版 .hot-cols） */
@Composable
private fun SearchDiscover(
    rem: Rem,
    input: String,
    history: List<String>,
    hotTitles: List<String>,
    hotLoading: Boolean,
    resume: List<ResumeRow>,
    onSearch: (String) -> Unit,
    onHistory: (String) -> Unit,
    onResume: (ResumeRow) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        if (history.isNotEmpty()) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    "最近搜索",
                    color = Color.White,
                    fontSize = rem.sp(1.05f),
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "点一下再搜一次",
                    modifier = Modifier.padding(start = rem.r(0.55f), bottom = rem.r(0.1f)),
                    color = Color(0x6BFFFFFF),
                    fontSize = rem.sp(0.74f)
                )
            }
            Spacer(Modifier.height(rem.r(0.45f)))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(rem.r(0.45f)),
                verticalArrangement = Arrangement.spacedBy(rem.r(0.45f))
            ) {
                history.forEach { q ->
                    var focus by remember(q) { mutableStateOf(false) }
                    Box(
                        Modifier
                            .height(rem.r(2.5f))
                            .clip(RoundedCornerShape(percent = 50))
                            .background(if (focus) Color.White else Tok.hudGlass)
                            .border(
                                1.dp,
                                if (focus) Color.Transparent else Tok.hudLine,
                                RoundedCornerShape(percent = 50)
                            )
                            .tvFocus(onClick = { onHistory(q) }) { focus = it }
                            .padding(horizontal = rem.r(1.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            q,
                            color = if (focus) Tok.invertInk else Color(0xE6FFFFFF),
                            fontSize = rem.sp(0.96f),
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                }
            }
            Spacer(Modifier.height(rem.r(0.55f)))
        }
        Row(Modifier.fillMaxSize()) {
            HotColumn(
                rem, "热播", "豆瓣 · 这周大家都在看",
                Modifier.weight(1f).fillMaxHeight()
            ) {
                if (hotTitles.isEmpty()) {
                    Text(
                        if (hotLoading) "正在拉取豆瓣热播…" else "暂无热播",
                        modifier = Modifier.padding(start = rem.r(0.4f), top = rem.r(1.1f)),
                        color = Color(0x66FFFFFF),
                        fontSize = rem.sp(0.82f)
                    )
                } else {
                    hotTitles.take(7).forEachIndexed { i, t ->
                        HotRow(rem, i + 1, t, "", "", "豆瓣 · 热播", "HOT") {
                            onSearch(t)
                        }
                    }
                }
            }
            Spacer(Modifier.width(rem.r(1.1f)))
            HotColumn(
                rem, "历史播放", "接着上次看到的地方",
                Modifier.weight(1f).fillMaxHeight()
            ) {
                if (resume.isEmpty()) {
                    Text(
                        "还没有观看记录 · 看过的片子会出现在这里",
                        modifier = Modifier.padding(start = rem.r(0.4f), top = rem.r(1.1f)),
                        color = Color(0x66FFFFFF),
                        fontSize = rem.sp(0.82f),
                        lineHeight = rem.sp(1.3f)
                    )
                } else {
                    resume.take(7).forEachIndexed { i, r ->
                        val pct = if (r.dur > 0) (r.pos * 100 / r.dur).toInt().coerceIn(1, 100) else 0
                        val leftMin = if (r.dur > r.pos) ((r.dur - r.pos) / 60000).coerceAtLeast(1) else 0
                        val meta = listOf(
                            r.epName,
                            "看到 $pct%",
                            if (leftMin > 0) "剩余 $leftMin 分钟" else "已看到结尾"
                        ).filter { it.isNotEmpty() }.joinToString(" · ")
                        HotRow(
                            rem, i + 1, r.title,
                            poster = r.poster, posterRef = "",
                            meta = meta, badge = ""
                        ) { onResume(r) }
                    }
                }
            }
        }
    }
}

@Composable
private fun HotColumn(
    rem: Rem,
    title: String,
    sub: String,
    modifier: Modifier,
    content: @Composable () -> Unit
) {
    Column(modifier) {
        Row(
            Modifier.padding(start = rem.r(0.3f), end = rem.r(0.3f), top = rem.r(0.2f), bottom = rem.r(0.7f)),
            verticalAlignment = Alignment.Bottom
        ) {
            Text(title, color = Color.White, fontSize = rem.sp(1.05f), fontWeight = FontWeight.Bold)
            Text(
                sub,
                modifier = Modifier.padding(start = rem.r(0.55f), bottom = rem.r(0.08f)),
                color = Color(0x6BFFFFFF),
                fontSize = rem.sp(0.74f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(rem.r(0.5f)),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = rem.r(0.6f))
        ) {
            item { Column { content() } }
        }
    }
}

/** 空态一行：序号 + 小封面 + 片名(+HOT) + 一行信息 + 右箭头（.hot-row） */
@Composable
private fun HotRow(
    rem: Rem,
    index: Int,
    title: String,
    poster: String,
    posterRef: String,
    meta: String,
    badge: String,
    onClick: () -> Unit
) {
    var focus by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focus) 1.02f else 1f,
        animationSpec = tween(150),
        label = "hotRow"
    )
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(rem.r(0.9f)))
            .background(if (focus) Color.White else Color(0x0BFFFFFF))
            .border(1.dp, if (focus) Color.Transparent else Color(0x0FFFFFFF), RoundedCornerShape(rem.r(0.9f)))
            .tvFocus(onClick = onClick) { focus = it }
            .padding(start = rem.r(0.45f), end = rem.r(0.7f), top = rem.r(0.45f), bottom = rem.r(0.45f)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            index.toString(),
            modifier = Modifier.width(rem.r(1.4f)).padding(end = rem.r(0.6f)),
            color = if (focus) Color(0x660D0D0F) else Color(0x57FFFFFF),
            fontSize = rem.sp(0.9f),
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
        Box(
            Modifier
                .width(rem.r(3.8f))
                .height(rem.r(5.2f))
                .padding(end = rem.r(0.6f))
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(rem.r(0.5f)))
                    .background(if (focus) Color(0xFFECEEF2) else Color(0xFF171A20)),
                contentAlignment = Alignment.Center
            ) {
                val art = remoteArt(poster, posterRef, maxWidth = 160)
                if (art != null) {
                    Image(art, title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    Text(
                        title.take(1),
                        color = if (focus) Color(0x730D0D0F) else Color(0x6BFFFFFF),
                        fontSize = rem.sp(0.95f),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        Column(Modifier.weight(1f).padding(end = rem.r(0.6f))) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    color = if (focus) Color(0xFF101013) else Color.White,
                    fontSize = rem.sp(0.95f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (badge.isNotEmpty()) {
                    Box(
                        Modifier
                            .padding(start = rem.r(0.45f))
                            .height(rem.r(1.35f))
                            .clip(RoundedCornerShape(rem.r(0.32f)))
                            .background(Color(0xFFE5484D))
                            .padding(horizontal = rem.r(0.38f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            badge,
                            color = Color.White,
                            fontSize = rem.sp(0.68f),
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.04.em
                        )
                    }
                }
            }
            Text(
                meta,
                modifier = Modifier.padding(top = rem.r(0.28f)),
                color = if (focus) Color(0x8C0D0D0F) else Color(0x80FFFFFF),
                fontSize = rem.sp(0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            "›",
            modifier = Modifier.width(rem.r(1.4f)),
            color = if (focus) Color(0x730D0D0F) else Color(0x47FFFFFF),
            fontSize = rem.sp(1.3f),
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center
        )
    }
}

/** 左栏数据源筛选（.search-sources / .s-source：15.6rem、44px 行、圆角 .9rem） */
@Composable
private fun SearchSourceColumn(
    rem: Rem,
    groups: List<SearchGroup>,
    active: String,
    modifier: Modifier,
    onPick: (String) -> Unit
) {
    Column(modifier.padding(end = rem.r(0.35f))) {
        Text(
            "数据源",
            modifier = Modifier.padding(start = rem.r(0.45f), top = rem.r(0.2f), bottom = rem.r(0.6f)),
            color = Color(0x9EFFFFFF),
            fontSize = rem.sp(1f),
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.1.em
        )
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(rem.r(0.45f))
        ) {
            val rows = listOf("全部" to groups.sumOf { it.items.size }) +
                groups.map { it.siteName to it.items.size }
            items(rows.size) { i ->
                val (name, count) = rows[i]
                val on = name == active
                var focus by remember(name) { mutableStateOf(false) }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(rem.r(3.4f))
                        .clip(RoundedCornerShape(rem.r(0.9f)))
                        .background(
                            when {
                                focus -> Color.White
                                on -> Color(0x1FFFFFFF)
                                else -> Color.Transparent
                            }
                        )
                        .tvFocus(onClick = { onPick(name) }) { focus = it }
                        .padding(horizontal = rem.r(1f)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        name,
                        modifier = Modifier.weight(1f),
                        color = when {
                            focus -> Tok.invertInk
                            on -> Color.White
                            else -> Color(0xC7FFFFFF)
                        },
                        fontSize = rem.sp(1.08f),
                        maxLines = 2,
                        lineHeight = rem.sp(1.28f),
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        count.toString(),
                        modifier = Modifier.padding(start = rem.r(0.5f)),
                        color = if (focus) Color(0x8C0D0D0F) else Color(0x85FFFFFF),
                        fontSize = rem.sp(0.9f)
                    )
                }
            }
        }
    }
}

/** 搜索结果卡（.s-card：整卡圆角 .8rem、封面 150%、片名 1.12rem/700、副行 .9rem） */
@Composable
private fun SearchResultCard(
    rem: Rem,
    item: TvItem,
    modifier: Modifier,
    onFocus: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit
) {
    var focus by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focus) 1.07f else 1f,
        animationSpec = tween(160),
        label = "sCard"
    )
    val art = remoteArt(item.pic, item.picRef, maxWidth = 320)
    val fallback = remember(item.id) { gradientOf(item) }
    val meta = if (item.source == "douban") {
        listOf(
            if (item.rating.isNotEmpty() && item.rating != "0") "${item.rating} 分" else "",
            item.type, "豆瓣"
        )
    } else {
        listOf(item.year, item.remarks, item.siteName.ifEmpty { item.type })
    }.filter { it.isNotEmpty() }.joinToString(" · ")

    Column(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(rem.r(0.8f)))
            .background(Color(0xFF0D0D11))
            .tvFocus(onClick = onClick) { focus = it; onFocus?.invoke(it) }
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f / 1.5f)
                .background(fallback)
        ) {
            if (art != null) {
                Image(
                    art, item.title,
                    Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            }
        }
        Text(
            item.title,
            modifier = Modifier.padding(
                start = rem.r(0.65f), end = rem.r(0.65f),
                top = rem.r(0.55f), bottom = rem.r(0.14f)
            ),
            color = Tok.ink,
            fontSize = rem.sp(1.12f),
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            meta,
            modifier = Modifier.padding(
                start = rem.r(0.65f), end = rem.r(0.65f), bottom = rem.r(0.6f)
            ),
            color = Color(0x85FFFFFF),
            fontSize = rem.sp(0.9f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 右侧软键盘（旧版实际渲染的是全字符键盘：数字 / QWERTY / 符号 / 动作行） */
@Composable
private fun SearchKeyboard(
    rem: Rem,
    focusRequester: FocusRequester,
    onKey: (String) -> Unit,
    onClear: () -> Unit,
    onSpace: () -> Unit,
    onDelete: () -> Unit,
    onSubmit: () -> Unit
) {
    val letterRows = listOf(
        "1234567890".map { it.toString() },
        "qwertyuiop".map { it.toString() },
        "asdfghjkl".map { it.toString() },
        "zxcvbnm".map { it.toString() },
        listOf(":", "/", ".", "-", "_", "?", "=", "&")
    )

    Column(
        Modifier
            .width(rem.r(46f))
            .fillMaxHeight()
            .clip(RoundedCornerShape(rem.r(1.2f)))
            .background(
                Brush.verticalGradient(
                    listOf(Color(0x13FFFFFF), Color(0x09FFFFFF))
                )
            )
            .border(1.dp, Color(0x17FFFFFF), RoundedCornerShape(rem.r(1.2f)))
            .padding(horizontal = rem.r(1.25f), vertical = rem.r(1.15f))
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("软键盘", color = Color(0x70FFFFFF), fontSize = rem.sp(0.92f))
            Spacer(Modifier.weight(1f))
            Text(
                "方向键移动 · 确认键输入",
                color = Color(0x70FFFFFF),
                fontSize = rem.sp(0.92f)
            )
        }
        Column(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.Center
        ) {
            letterRows.forEach { row ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(rem.r(0.46f))
                ) {
                    row.forEach { ch ->
                        SearchKey(
                            rem,
                            if (ch.length == 1 && ch[0].isLetter()) ch.uppercase() else ch,
                            mark = if (ch == "q") focusRequester else null
                        ) { onKey(if (ch.length == 1 && ch[0].isLetter()) ch.lowercase() else ch) }
                    }
                }
                Spacer(Modifier.height(rem.r(0.55f)))
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(rem.r(0.46f))
            ) {
                SearchKey(rem, "清空", weight = 2f, maxWidth = false) { onClear() }
                SearchKey(rem, "空格", weight = 3f, maxWidth = false) { onSpace() }
                SearchKey(rem, "删除", weight = 2f, maxWidth = false) { onDelete() }
                SearchKey(rem, "搜索", weight = 3f, maxWidth = false, accent = true) { onSubmit() }
            }
        }
    }
}

@Composable
private fun RowScope.SearchKey(
    rem: Rem,
    label: String,
    weight: Float = 1f,
    maxWidth: Boolean = true,
    accent: Boolean = false,
    mark: FocusRequester? = null,
    onClick: () -> Unit
) {
    var focus by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focus) 1.05f else 1f,
        animationSpec = tween(150),
        label = "kbKey"
    )
    Box(
        Modifier
            .weight(weight)
            .then(if (maxWidth) Modifier.widthIn(max = rem.r(6.4f)) else Modifier)
            .height(rem.r(4.2f))
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(rem.r(0.8f)))
            .background(
                when {
                    accent -> Color(0xFFF5F5F7)
                    focus -> Color.White
                    else -> Color(0x16FFFFFF)
                }
            )
            .then(if (mark != null) Modifier.focusRequester(mark) else Modifier)
            .tvFocus(onClick = onClick) { focus = it },
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (accent || focus) Color(0xFF101013) else Color(0xE6FFFFFF),
            fontSize = rem.sp(0.95f),
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
fun SearchGlyph(size: androidx.compose.ui.unit.Dp, color: Color, rem: Rem) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        drawCircle(
            color,
            radius = w * 0.30f,
            center = androidx.compose.ui.geometry.Offset(w * 0.44f, w * 0.44f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.13f)
        )
        drawLine(
            color,
            androidx.compose.ui.geometry.Offset(w * 0.65f, w * 0.65f),
            androidx.compose.ui.geometry.Offset(w * 0.88f, w * 0.88f),
            w * 0.13f,
            androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}

/* ---------------- 详情 ---------------- */

@Composable
fun DetailScreen(
    rem: Rem,
    engine: DataEngine,
    itemId: String,
    onSearch: (String) -> Unit = {},
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    var detail by remember(itemId) { mutableStateOf<TvDetail?>(null) }
    var error by remember(itemId) { mutableStateOf("") }
    var lineIdx by remember(itemId) { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var tip by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val playFocus = remember { FocusRequester() }

    fun play(ep: TvEp, idx: Int) {
        val d = detail ?: return
        tip = "正在获取播放地址…"
        if (busy) return
        busy = true
        scope.launch {
            val args = JSONObject()
                .put("id", itemId)
                .put("from", ep.from)
                .put("playId", ep.url)
                .put("name", ep.name)
                .put("header", ep.header)
            val res = engine.await("play", args)
            busy = false
            if (res == null || !res.optBoolean("ok")) {
                tip = res?.optString("error") ?: "获取播放地址失败"
                return@launch
            }
            tip = ""
            val url = res.optString("url")
            if (url.isEmpty()) {
                tip = "这条线路没有播放地址"
                return@launch
            }
            // 播放器换集时回调过来（PlayerActivity.epHandler → NativeRoot 的 playEp）
            NativeHost.detail = d
            NativeHost.epNames = d.line(lineIdx)?.eps?.map { it.name } ?: emptyList()
            NativeHost.lineIdx = lineIdx
            startPlayer(ctx, d, res.optString("header"), url, ep.name, idx)
        }
    }

    LaunchedEffect(itemId) {
        detail = null
        error = ""
        val res = engine.await("detail", JSONObject().put("id", itemId))
        if (res != null && res.optBoolean("ok")) {
            /* 豆瓣 / 精选条目没有片源：网页版点开是「按片名搜一次」，这里直接转搜索页 */
            val kw = res.optString("searchTitle")
            if (kw.isNotEmpty()) {
                onSearch(kw)
                return@LaunchedEffect
            }
            val o = res.optJSONObject("item")
            if (o != null) {
                detail = parseDetail(o)
                lineIdx = 0
            } else {
                error = "没有取到详情"
            }
        } else {
            error = res?.optString("error") ?: "详情加载失败"
        }
    }

    LaunchedEffect(detail) {
        if (detail != null) {
            kotlinx.coroutines.delay(200)
            runCatching { playFocus.requestFocus() }
        }
    }

    BackHandler { onBack() }

    val d = detail
    if (d == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (error.isEmpty()) LoadingBox(rem, "正在载入详情…")
            else Text(error, color = Tok.t3, fontSize = rem.sp(1.2f))
        }
        PageHeader(rem, "", onBack = onBack)
        return
    }

    val line = d.line(lineIdx)
    val eps = line?.eps ?: emptyList()

    Box(Modifier.fillMaxSize()) {
        // 背景：海报铺满 + 暗场
        val bg = remoteArt(d.item.pic, d.item.picRef, maxWidth = 720)
        if (bg != null) {
            Image(
                bg, contentDescription = null,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.35f },
                contentScale = ContentScale.Crop
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color(0xCC07070A),
                    0.45f to Color(0xF207070A),
                    1f to Tok.bg
                )
            )
        )

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            PageHeader(rem, "", onBack = onBack) {
                if (busy || tip.isNotEmpty()) LoadingBox(rem, tip.ifEmpty { "正在获取播放地址…" })
            }
            Row(Modifier.padding(start = rem.r(3f), end = rem.r(3f), top = rem.r(1.6f))) {
                /* 左：16:9 预览窗（overlays.css .detail-preview：宽 43.8rem、圆角 1rem、
                   居中 5rem 白色播放圆钮；聚焦时圆钮放大 1.12、外框转白） */
                var prevFocus by remember { mutableStateOf(false) }
                val glowScale by animateFloatAsState(
                    targetValue = if (prevFocus) 1.12f else 1f,
                    animationSpec = tween(180),
                    label = "dpPlay"
                )
                Box(
                    Modifier
                        .width(rem.r(43.8f))
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(rem.r(1f)))
                        .background(Color(0x0FFFFFFF))
                        .border(
                            rem.r(0.1f),
                            if (prevFocus) Color.White else Color(0x24FFFFFF),
                            RoundedCornerShape(rem.r(1f))
                        )
                        .focusRequester(playFocus)
                        .tvFocus(onClick = { eps.firstOrNull()?.let { play(it, 0) } }) { prevFocus = it },
                    contentAlignment = Alignment.Center
                ) {
                    val art = remoteArt(d.item.pic, d.item.picRef, maxWidth = 640)
                    if (art != null) {
                        Image(art, d.item.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    Box(
                        Modifier.fillMaxSize().background(
                            Brush.radialGradient(
                                listOf(Color(0x1A000000), Color(0x70000000))
                            )
                        )
                    )
                    Box(
                        Modifier
                            .size(rem.r(5f))
                            .graphicsLayer { scaleX = glowScale; scaleY = glowScale }
                            .clip(CircleShape)
                            .background(Color(0xEBFFFFFF)),
                        contentAlignment = Alignment.Center
                    ) {
                        PlayGlyph(rem.r(1.9f), Color(0xFF101013))
                    }
                }
                Column(Modifier.padding(start = rem.r(2.2f)).weight(1f)) {
                    Text(
                        d.item.title,
                        color = Tok.ink,
                        /* overlays.css .detail-title：2.5rem / 900 / -0.04rem 字距 */
                        fontSize = rem.sp(2.5f),
                        lineHeight = rem.sp(2.75f),
                        fontWeight = FontWeight.Black,
                        letterSpacing = (-0.016).em,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (d.item.original.isNotEmpty()) {
                        Text(
                            d.item.original,
                            modifier = Modifier.padding(top = rem.r(0.5f)),
                            color = Tok.t3,
                            fontSize = rem.sp(1.0f),
                            letterSpacing = 0.06.em
                        )
                    }
                    Row(
                        Modifier.padding(top = rem.r(0.7f)),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if ((d.item.rating.toFloatOrNull() ?: 0f) > 0f) {
                            Text("★ ${d.item.rating}", color = Color(0xFFFFD479),
                                fontSize = rem.sp(1.0f), fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(rem.r(0.55f)))
                        }
                        val meta = listOf(d.item.year, d.item.genre, d.area, d.duration)
                            .filter { it.isNotEmpty() }.joinToString(" · ")
                        Text(meta, color = Tok.t2, fontSize = rem.sp(1.0f))
                    }
                    /* 标签胶囊（overlays.css .detail-tag：.78rem / padding .22 .6 / 999） */
                    if (d.item.siteName.isNotEmpty()) {
                        Row(Modifier.padding(top = rem.r(0.7f))) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(percent = 50))
                                    .background(Color(0x24FFFFFF))
                                    .padding(horizontal = rem.r(0.6f), vertical = rem.r(0.22f))
                            ) {
                                Text(
                                    d.item.siteName,
                                    color = Color.White,
                                    fontSize = rem.sp(0.78f)
                                )
                            }
                        }
                    }
                    /* 播放胶囊（base.css .btn-play：4.05rem 高 / 左右 2.4rem / 字号 1.4rem）；
                       网页版按钮贴在右栏底部（简介 / 演员之后），顺序保持一致 */
                    var btnFocus by remember { mutableStateOf(false) }
                    val btnScale by animateFloatAsState(
                        targetValue = if (btnFocus) 1.06f else 1f,
                        animationSpec = tween(150),
                        label = "playScale"
                    )
                    if (d.item.desc.isNotEmpty()) {
                        Text(
                            d.item.desc,
                            modifier = Modifier.padding(top = rem.r(0.9f)).widthIn(max = rem.r(56f)),
                            color = Color(0xC7FFFFFF),
                            fontSize = rem.sp(0.94f),
                            lineHeight = rem.sp(1.5f),
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (d.actors.isNotEmpty()) {
                        Text(
                            "演职人员 · ${d.actors}",
                            modifier = Modifier.padding(top = rem.r(0.9f)).widthIn(max = rem.r(56f)),
                            color = Tok.t3, fontSize = rem.sp(0.92f), maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        Modifier
                            .padding(top = rem.r(1.3f))
                            .height(rem.r(4.05f))
                            .graphicsLayer { scaleX = btnScale; scaleY = btnScale }
                            .clip(RoundedCornerShape(percent = 50))
                            .background(Color.White)
                            .border(
                                rem.r(0.16f),
                                if (btnFocus) Color(0x66FFFFFF) else Color.Transparent,
                                RoundedCornerShape(percent = 50)
                            )
                            .tvFocus(onClick = { eps.firstOrNull()?.let { play(it, 0) } }) { btnFocus = it }
                            .padding(horizontal = rem.r(2.4f)),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(rem.r(0.7f))
                    ) {
                        PlayGlyph(rem.r(1.45f), Tok.invertInk)
                        Text(
                            if (eps.isEmpty()) "暂无片源" else "播放",
                            color = Tok.invertInk,
                            fontSize = rem.sp(1.4f),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (d.lines.size > 1) {
                /* overlays.css .detail-block-title：1rem / 700 / 白，margin 1.5rem 0 .75rem */
                Text(
                    "线路 · ${d.lines.size} 条",
                    modifier = Modifier.padding(start = rem.r(3f), top = rem.r(1.5f)),
                    color = Color.White, fontSize = rem.sp(1f), fontWeight = FontWeight.Bold
                )
                Row(
                    Modifier.padding(start = rem.r(3f), end = rem.r(3f), top = rem.r(0.75f)),
                    horizontalArrangement = Arrangement.spacedBy(rem.r(0.6f))
                ) {
                    /* dl-chip：2.6rem 高 / 左右 1.1rem / 圆角 .65rem / 字号 1rem；
                       选中与聚焦都是白底反色，聚焦再放大 1.04 */
                    d.lines.forEachIndexed { i, l ->
                        var focus by remember(i) { mutableStateOf(false) }
                        val on = i == lineIdx
                        val scale by animateFloatAsState(
                            targetValue = if (focus) 1.04f else 1f,
                            animationSpec = tween(180),
                            label = "dlChip"
                        )
                        Box(
                            Modifier
                                .graphicsLayer { scaleX = scale; scaleY = scale }
                                .height(rem.r(2.6f))
                                .clip(RoundedCornerShape(rem.r(0.65f)))
                                .background(if (on || focus) Color.White else Color(0x1AFFFFFF))
                                .border(
                                    rem.r(0.08f),
                                    if (on || focus) Color.White else Color(0x29FFFFFF),
                                    RoundedCornerShape(rem.r(0.65f))
                                )
                                .tvFocus(onClick = { lineIdx = i }) { focus = it }
                                .padding(horizontal = rem.r(1.1f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    l.from.ifEmpty { "线路 ${i + 1}" },
                                    color = if (on || focus) Color(0xFF101013) else Color(0xDBFFFFFF),
                                    fontSize = rem.sp(1f),
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "  ${l.eps.size} 集",
                                    color = if (on || focus) Color(0x8C101013) else Color(0x80FFFFFF),
                                    fontSize = rem.sp(0.86f)
                                )
                            }
                        }
                    }
                }
            }

            if (eps.isNotEmpty()) {
                Text(
                    "选集 · ${eps.size} 集",
                    modifier = Modifier.padding(start = rem.r(3f), top = rem.r(1.5f)),
                    color = Color(0xC7FFFFFF), fontSize = rem.sp(0.92f),
                    fontWeight = FontWeight.Medium
                )
                /* overlays.css .detail-eps-row：6 等分列、gap .8rem；
                   .detail-ep 圆角 .8rem、底 7% 白，封面 54% 高，片名 .86rem */
                val epArt = remoteArt(d.item.pic, d.item.picRef, maxWidth = 240)
                Column(
                    Modifier.padding(start = rem.r(3f), end = rem.r(3f), top = rem.r(0.8f), bottom = rem.r(2.6f)),
                    verticalArrangement = Arrangement.spacedBy(rem.r(0.8f))
                ) {
                    eps.chunked(6).forEachIndexed { rowIdx, row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(rem.r(0.8f))) {
                            row.forEachIndexed { colIdx, ep ->
                                val idx = rowIdx * 6 + colIdx
                                var focus by remember(idx) { mutableStateOf(false) }
                                val s by animateFloatAsState(
                                    targetValue = if (focus) 1.04f else 1f,
                                    animationSpec = tween(180),
                                    label = "epScale"
                                )
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .graphicsLayer { scaleX = s; scaleY = s }
                                        .clip(RoundedCornerShape(rem.r(0.8f)))
                                        .background(Color(0x12FFFFFF))
                                        .border(
                                            rem.r(0.14f),
                                            if (focus) Color.White else Color.Transparent,
                                            RoundedCornerShape(rem.r(0.8f))
                                        )
                                        .tvFocus(onClick = { play(ep, idx) }) { focus = it }
                                ) {
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f / 0.54f)
                                            .background(Tok.posterFallbackMid)
                                    ) {
                                        if (epArt != null) {
                                            Image(
                                                epArt, null,
                                                Modifier.fillMaxSize().graphicsLayer { alpha = 0.72f },
                                                contentScale = ContentScale.Crop
                                            )
                                        }
                                    }
                                    Text(
                                        ep.name,
                                        modifier = Modifier.padding(
                                            start = rem.r(0.6f), end = rem.r(0.6f),
                                            top = rem.r(0.45f), bottom = rem.r(0.6f)
                                        ),
                                        color = Color.White,
                                        fontSize = rem.sp(0.86f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            repeat(6 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            } else {
                Box(Modifier.height(rem.r(6f)))
            }
        }
    }
}

@Composable
fun PlayGlyph(size: androidx.compose.ui.unit.Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.18f, h * 0.08f)
            lineTo(w * 0.86f, h * 0.5f)
            lineTo(w * 0.18f, h * 0.92f)
            close()
        }
        drawPath(path, color)
    }
}

internal fun startPlayer(
    ctx: android.content.Context,
    d: TvDetail,
    header: String,
    url: String,
    epName: String,
    epIndex: Int
) {
    val eps = d.line(NativeHost.lineIdx)?.eps ?: emptyList()
    val extra = JSONObject()
        .put("poster", d.item.pic)
        .put("desc", d.item.desc)
        .put("siteName", d.item.siteName)
        .put("epName", epName)
        .put("epIndex", epIndex)
        .put("fromDetail", 1)
    /* 设置页里的播放项真正落到播放器：画质 / 缓冲 / 画面比例 / 字幕 / 弹幕 */
    DataEngine.prefsSnapshot?.let { p ->
        extra.put("quality", playerQuality(p.optString("quality", "自动")))
        extra.put("scale", playerScale(p.optString("screenScale", "默认")))
        if (p.has("buffer")) extra.put("buffer", p.optInt("buffer", 0))
        if (p.has("subSize")) extra.put("subSize", p.optDouble("subSize", 0.0))
        if (p.has("danmakuSize")) extra.put("dmSize", p.optDouble("danmakuSize", 0.0))
        val api = p.optString("danmakuApi", "")
        if (api.isNotEmpty()) extra.put("danmakuApi", api)
    }
    val arr = JSONArray()
    eps.forEach { arr.put(it.name) }
    extra.put("eps", arr)
    val i = Intent(ctx, PlayerActivity::class.java)
        .putExtra(PlayerActivity.EXTRA_URL, url)
        .putExtra(PlayerActivity.EXTRA_TITLE, d.item.title)
        .putExtra(PlayerActivity.EXTRA_HEADERS, header)
        .putExtra(PlayerActivity.EXTRA_EXTRA, extra.toString())
    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    ctx.startActivity(i)
}

/* 设置页的四档画质 → 播放器的 Q_KEYS（自动 / 高清 / 超清 / 4K） */
private fun playerQuality(v: String): String = when (v) {
    "4K" -> "4K"
    "1080P" -> "超清"
    "720P" -> "高清"
    else -> "自动"
}

/* 设置页的画面比例 → 播放器的 V_SCALE（包含 / 拉伸 / 覆盖） */
private fun playerScale(v: String): String = when (v) {
    "填充" -> "拉伸"
    "裁剪" -> "覆盖"
    else -> "包含"
}

/** 原生界面与播放器之间共享的少量状态（换集解析要用到） */
object NativeHost {
    @Volatile
    var detail: TvDetail? = null

    @Volatile
    var epNames: List<String> = emptyList()

    @Volatile
    var lineIdx: Int = 0

    /** 播放器里点了第 idx 集：回调方（NativeHomeActivity）负责解析地址 */
    @Volatile
    var onEp: ((Int) -> Unit)? = null
}

/* ---------------- 直播 ---------------- */

data class LiveCh(val name: String, val url: String, val group: String, val logo: String)
data class LiveSrc(val key: String, val name: String, val url: String)

@Composable
fun LiveScreen(rem: Rem, engine: DataEngine) {
    val ctx = LocalContext.current
    var sources by remember { mutableStateOf<List<LiveSrc>>(emptyList()) }
    var channels by remember { mutableStateOf<List<LiveCh>>(emptyList()) }
    var srcIdx by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    val firstFocus = remember { FocusRequester() }
    /* 空态/错误态下也要有个焦点落脚点，否则遥控彻底没反应 */
    val actionFocus = remember { FocusRequester() }
    var tick by remember { mutableIntStateOf(0) }

    LaunchedEffect(srcIdx, tick) {
        loading = true
        error = ""
        engine.request("live", JSONObject().put("index", srcIdx)) { obj ->
            loading = false
            if (!obj.optBoolean("ok", true) && obj.optJSONArray("channels") == null) {
                error = obj.optString("error", "直播源加载失败")
                return@request
            }
            val sa = obj.optJSONArray("sources")
            if (sa != null) {
                val list = mutableListOf<LiveSrc>()
                for (i in 0 until sa.length()) {
                    val s = sa.optJSONObject(i) ?: continue
                    list.add(LiveSrc(s.optString("key"), s.optString("name"), s.optString("url")))
                }
                if (list.isNotEmpty()) sources = list
            }
            val ca = obj.optJSONArray("channels")
            val chs = mutableListOf<LiveCh>()
            if (ca != null) {
                for (i in 0 until ca.length()) {
                    val c = ca.optJSONObject(i) ?: continue
                    val u = c.optString("url")
                    if (u.isEmpty()) continue
                    chs.add(LiveCh(c.optString("name"), u, c.optString("group"), c.optString("logo")))
                }
            }
            channels = chs
            if (chs.isEmpty() && error.isEmpty()) error = obj.optString("error", "该直播源没有频道")
        }
    }

    /* 进页焦点落到第一个频道，不要停在顶栏；没频道就落到「重试」上 */
    LaunchedEffect(channels, loading, error) {
        if (!loading) {
            kotlinx.coroutines.delay(180)
            runCatching {
                if (channels.isNotEmpty()) firstFocus.requestFocus()
                else actionFocus.requestFocus()
            }
        }
    }

    fun play(index: Int) {
        val ch = channels.getOrNull(index) ?: return
        val o = JSONObject()
        o.put("index", index)
        o.put("sourceIndex", srcIdx)
        val chs = JSONArray()
        channels.forEach { c ->
            chs.put(
                JSONObject()
                    .put("name", c.name).put("url", c.url)
                    .put("group", c.group).put("logo", c.logo)
            )
        }
        o.put("channels", chs)
        val srcs = JSONArray()
        sources.forEach { s -> srcs.put(JSONObject().put("name", s.name).put("key", s.key)) }
        o.put("sources", srcs)
        val i = Intent(ctx, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_LIVE, o.toString())
            .putExtra(PlayerActivity.EXTRA_TITLE, ch.name)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    /* 分组 chip 的「全部」+ 频道里实际出现过的分组（screens.css .live-group-row） */
    var group by remember { mutableStateOf("全部") }
    val groups = remember(channels) {
        listOf("全部") + channels.map { it.group.ifEmpty { "其他" } }.distinct()
    }
    val shown = if (group == "全部") channels else channels.filter { it.group.ifEmpty { "其他" } == group }

    Column(Modifier.fillMaxSize()) {
        /* 页头：左边「直播」1.5rem/700，右边「刷新」chip（.chip 2.9rem / 1.05rem） */
        Row(
            Modifier.fillMaxWidth()
                .padding(start = rem.r(3f), end = rem.r(3f), top = rem.r(8.6f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("直播", color = Tok.ink, fontSize = rem.sp(1.5f), fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            var refreshFocus by remember { mutableStateOf(false) }
            Box(
                Modifier
                    .height(rem.r(2.9f))
                    .clip(RoundedCornerShape(percent = 50))
                    .background(if (refreshFocus) Tok.invertBg else Tok.hudGlass)
                    .border(
                        1.dp,
                        if (refreshFocus) Color.Transparent else Tok.hudLine,
                        RoundedCornerShape(percent = 50)
                    )
                    .tvFocus(onClick = { tick++ }) { refreshFocus = it }
                    .padding(horizontal = rem.r(1.55f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "刷新",
                    color = if (refreshFocus) Tok.invertInk else Tok.ink,
                    fontSize = rem.sp(1.05f),
                    lineHeight = rem.sp(1.55f),
                    fontWeight = FontWeight.Medium
                )
            }
        }
        if (sources.size > 1) {
            Row(
                Modifier.padding(start = rem.r(3f), top = rem.r(1.5f), bottom = rem.r(0.6f)),
                horizontalArrangement = Arrangement.spacedBy(rem.r(0.8f))
            ) {
                sources.forEachIndexed { i, s ->
                    var focus by remember(i) { mutableStateOf(false) }
                    Box(
                        Modifier
                            .height(rem.r(2.9f))
                            .clip(RoundedCornerShape(percent = 50))
                            /* 焦点必须画出来：之前只记了 focus、样式只看 i == srcIdx，
                               遥控左右按过去屏幕上一点变化都没有，用户以为「按键没反应」 */
                            .background(
                                when {
                                    focus -> Tok.invertBg
                                    i == srcIdx -> Color(0x1FFFFFFF)
                                    else -> Tok.hudGlass
                                }
                            )
                            .border(
                                1.dp,
                                when {
                                    focus -> Color.Transparent
                                    i == srcIdx -> Color(0x6BFFFFFF)
                                    else -> Tok.hudLine
                                },
                                RoundedCornerShape(percent = 50)
                            )
                            .tvFocus(onClick = { srcIdx = i }) { focus = it }
                            .padding(horizontal = rem.r(1.55f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            s.name,
                            color = if (focus) Tok.invertInk else Tok.ink,
                            fontSize = rem.sp(1.05f),
                            lineHeight = rem.sp(1.55f),
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
        /* 分组 chips（.live-group：2.5rem 高 / 左右 1.15rem / 字号 .96rem） */
        if (channels.isNotEmpty() && groups.size > 1) {
            Row(
                Modifier.padding(start = rem.r(3f), end = rem.r(3f), top = rem.r(0.6f), bottom = rem.r(1.6f)),
                horizontalArrangement = Arrangement.spacedBy(rem.r(0.5f))
            ) {
                groups.forEach { g ->
                    var focus by remember(g) { mutableStateOf(false) }
                    val on = g == group
                    Box(
                        Modifier
                            .height(rem.r(2.5f))
                            .clip(RoundedCornerShape(percent = 50))
                            .background(if (on || focus) Tok.invertBg else Tok.hudGlass)
                            .border(
                                1.dp,
                                if (on || focus) Color.Transparent else Tok.hudLine,
                                RoundedCornerShape(percent = 50)
                            )
                            .tvFocus(onClick = { group = g }) { focus = it }
                            .padding(horizontal = rem.r(1.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            g,
                            color = if (on || focus) Tok.invertInk else Tok.t3,
                            fontSize = rem.sp(0.96f),
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingBox(rem, "正在载入直播源…")
            }
            error.isNotEmpty() && channels.isEmpty() -> Box(
                Modifier.fillMaxSize(), contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("直播源连接失败", color = Tok.t3, fontSize = rem.sp(1.2f))
                    Spacer(Modifier.height(rem.r(0.5f)))
                    Text(
                        "换个源试试 · " + error,
                        color = Tok.t4,
                        fontSize = rem.sp(0.9f),
                        maxLines = 2
                    )
                    Spacer(Modifier.height(rem.r(1.6f)))
                    ActionPill(
                        rem, "重试",
                        Modifier.focusRequester(actionFocus)
                    ) { tick++ }
                }
            }
            channels.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("这个直播源没有频道", color = Tok.t3, fontSize = rem.sp(1.2f))
                    Spacer(Modifier.height(rem.r(0.5f)))
                    Text(
                        error.ifEmpty { "换个源试试" },
                        color = Tok.t4,
                        fontSize = rem.sp(0.9f),
                        maxLines = 2
                    )
                    Spacer(Modifier.height(rem.r(1.6f)))
                    ActionPill(rem, "重试", Modifier.focusRequester(actionFocus)) { tick++ }
                }
            }
            else -> LazyVerticalGrid(
                /* screens.css .live-grid：auto-fill minmax(10.6rem, 1fr)、gap 1.4rem 1.2rem */
                columns = GridCells.Adaptive(minSize = rem.r(10.6f)),
                modifier = Modifier.fillMaxSize().padding(start = rem.r(3f), end = rem.r(3f)),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = rem.r(1f)),
                horizontalArrangement = Arrangement.spacedBy(rem.r(1.2f)),
                verticalArrangement = Arrangement.spacedBy(rem.r(1.4f))
            ) {
                items(shown.size, key = { shown[it].name + shown[it].url }) { i ->
                    val ch = shown[i]
                    var focus by remember(i) { mutableStateOf(false) }
                    val lift by animateFloatAsState(
                        targetValue = if (focus) -rem.r(0.3f).value else 0f,
                        animationSpec = tween(150),
                        label = "chLift"
                    )
                    /* .live-ch：圆角 1.1rem、竖排居中、logo 5.2rem 圆角 .9rem、
                       片名 1rem/600、分组 .78rem（聚焦上浮 .3rem + 白圈） */
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .graphicsLayer { translationY = lift * density }
                            .clip(RoundedCornerShape(rem.r(1.1f)))
                            .background(if (focus) Color(0x24FFFFFF) else Tok.hudGlass)
                            .border(
                                if (focus) rem.r(0.18f) else 1.dp,
                                if (focus) Color.White else Tok.hudLine,
                                RoundedCornerShape(rem.r(1.1f))
                            )
                            .then(if (i == 0) Modifier.focusRequester(firstFocus) else Modifier)
                            .tvFocus(onClick = { play(channels.indexOf(ch)) }) { focus = it }
                            .padding(horizontal = rem.r(0.5f), vertical = rem.r(0.9f)),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            Modifier
                                .size(rem.r(5.2f))
                                .clip(RoundedCornerShape(rem.r(0.9f)))
                                .background(Color(0x12FFFFFF)),
                            contentAlignment = Alignment.Center
                        ) {
                            val logo = remoteArt(ch.logo, "", maxWidth = 120)
                            if (logo != null) {
                                Image(logo, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                            } else {
                                Text(
                                    ch.name.take(2),
                                    color = Color(0xDBFFFFFF),
                                    fontSize = rem.sp(1.45f),
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                        Text(
                            ch.name,
                            modifier = Modifier.padding(top = rem.r(0.5f)),
                            color = Color(0xF0FFFFFF),
                            fontSize = rem.sp(1f),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (ch.group.isNotEmpty()) {
                            Text(
                                ch.group,
                                color = Tok.t3,
                                fontSize = rem.sp(0.78f),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

/* ---------------- 云盘（WebDAV） ---------------- */

data class DavEntry(
    val name: String,
    val url: String,
    val path: String,
    val isDir: Boolean,
    val ext: String,
    val size: Long
)

private fun fmtSize(n: Long): String = when {
    n >= 1L shl 30 -> String.format(java.util.Locale.US, "%.1f GB", n / 1073741824.0)
    n >= 1L shl 20 -> String.format(java.util.Locale.US, "%.1f MB", n / 1048576.0)
    n >= 1L shl 10 -> String.format(java.util.Locale.US, "%.0f KB", n / 1024.0)
    n > 0 -> "$n B"
    else -> ""
}

/** 首页首张剧照的低清位图：云盘页磨砂墙、搜索浮层背后的虚化底都用它 */
@Composable
private fun rememberHeroWall(library: Library): androidx.compose.ui.graphics.ImageBitmap? {
    val ctx = LocalContext.current
    val wall = library.heroSlides.firstOrNull()?.backdrop ?: ""
    return remember(wall) {
        if (wall.isEmpty()) null else runCatching {
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }
            ctx.assets.open("web/" + wall.removePrefix("/")).use {
                android.graphics.BitmapFactory.decodeStream(it, null, opts)?.asImageBitmap()
            }
        }.getOrNull()
    }
}

/** 云盘页：旧版是「磨砂底 + 云盘标题 + WebDAV 连接卡 + 面包屑列表」（screens.css .dav-*） */
@Composable
fun DriveScreen(rem: Rem, engine: DataEngine, library: Library) {
    val ctx = LocalContext.current
    val act = ctx as? Activity
    var path by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<DavEntry>>(emptyList()) }
    var auth by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("") }
    var davUrl by remember { mutableStateOf("") }
    var davUser by remember { mutableStateOf("") }
    var davPass by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    val firstFocus = remember { FocusRequester() }
    val actionFocus = remember { FocusRequester() }
    val upFocus = remember { FocusRequester() }
    var tick by remember { mutableIntStateOf(0) }

    val ready = davUrl.startsWith("http://", true) || davUrl.startsWith("https://", true)
    val playable = setOf("mp4", "mkv", "avi", "mov", "flv", "ts", "m3u8", "webm", "m4v")

    /* 设置里的 WebDAV 三项：卡片上要显示，按钮也直接改这份 */
    fun syncPrefs(p: JSONObject?) {
        if (p == null) return
        davUrl = p.optString("davUrl", davUrl)
        davUser = p.optString("davUser", davUser)
        davPass = p.optString("davPass", davPass)
    }

    LaunchedEffect(Unit) {
        engine.request("prefs") { obj -> syncPrefs(obj.optJSONObject("prefs")) }
    }

    LaunchedEffect(path, tick) {
        loading = true
        error = ""
        engine.request("dav", JSONObject().put("path", path)) { obj ->
            loading = false
            if (!obj.optBoolean("ok", true)) {
                error = obj.optString("error", "云盘加载失败")
                return@request
            }
            auth = obj.optString("auth")
            base = obj.optString("base")
            val arr = obj.optJSONArray("entries")
            val list = mutableListOf<DavEntry>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val e = arr.optJSONObject(i) ?: continue
                    val isDir = e.optBoolean("isDir")
                    val ext = e.optString("ext")
                    /* 旧版只列文件夹 + 可播放的视频，其它文件不占行 */
                    if (!isDir && !playable.contains(ext.lowercase())) continue
                    list.add(
                        DavEntry(
                            name = e.optString("name"),
                            url = e.optString("url"),
                            path = e.optString("path"),
                            isDir = isDir,
                            ext = ext,
                            size = e.optLong("size")
                        )
                    )
                }
            }
            entries = list
        }
    }

    LaunchedEffect(entries, loading, error, ready) {
        if (!loading && ready) {
            kotlinx.coroutines.delay(200)
            runCatching {
                if (entries.isNotEmpty() && error.isEmpty()) firstFocus.requestFocus()
                else actionFocus.requestFocus()
            }
        }
    }

    fun play(url: String, name: String) {
        val i = Intent(ctx, PlayerActivity::class.java)
            .putExtra(PlayerActivity.EXTRA_URL, url)
            .putExtra(PlayerActivity.EXTRA_TITLE, name)
            .putExtra(PlayerActivity.EXTRA_HEADERS, if (auth.isEmpty()) "" else "Authorization: $auth")
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
    }

    fun editPref(key: String, title: String, hint: String, value: String, mask: Boolean = false) {
        act?.let {
            NativeInput.show(it, title, hint, value, "") { text ->
                if (text != null) {
                    engine.request(
                        "savePrefs",
                        JSONObject().put("patch", JSONObject().put(key, text))
                    ) { obj ->
                        syncPrefs(obj.optJSONObject("prefs"))
                        if (key == "davUrl") path = ""
                        tick++
                    }
                }
            }
        }
    }

    @Composable
    fun chip(label: String, primary: Boolean, requester: FocusRequester? = null, onClick: () -> Unit) {
        var focus by remember { mutableStateOf(false) }
        Box(
            Modifier
                .height(rem.r(2.7f))
                .clip(RoundedCornerShape(percent = 50))
                .background(
                    when {
                        primary || focus -> Color.White
                        else -> Color(0x17FFFFFF)
                    }
                )
                .border(
                    1.dp,
                    if (primary || focus) Color.Transparent else Color(0x2EFFFFFF),
                    RoundedCornerShape(percent = 50)
                )
                .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
                .tvFocus(onClick = onClick) { focus = it }
                .padding(horizontal = rem.r(1.15f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                label,
                color = if (primary || focus) Tok.invertInk else Color(0xC2FFFFFF),
                fontSize = rem.sp(0.88f),
                fontWeight = if (primary) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1
            )
        }
    }

    /* 底色：旧版 #screen-drive::before 的四层径向光晕 + 158° 深色渐变；
       最底下垫一张首页轮播剧照的低清缩图（旧版 drive-wall 就是这张图，
       缩图拉满全屏自带「磨砂」效果，不依赖 GPU 模糊） */
    Box(Modifier.fillMaxSize()) {
        val wallArt = rememberHeroWall(library)
        if (wallArt != null) {
            Image(
                wallArt,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = 0.55f
                        scaleX = 1.12f
                        scaleY = 1.12f
                    },
                contentScale = ContentScale.Crop
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                Brush.verticalGradient(
                    listOf(
                        Color(0xD907080C), Color(0xA6080A10),
                        Color(0xCC0A0C12), Color(0xEB07080C)
                    )
                )
            )
            drawRect(
                Brush.linearGradient(
                    colors = listOf(Color(0x660A0C12), Color(0x0010141C), Color(0x9907080C)),
                    start = androidx.compose.ui.geometry.Offset(0f, 0f),
                    end = androidx.compose.ui.geometry.Offset(size.width, size.height)
                )
            )
            drawRect(
                Brush.radialGradient(
                    listOf(Color(0x4D6084FF), Color(0x006084FF)),
                    center = androidx.compose.ui.geometry.Offset(size.width * 0.10f, 0f),
                    radius = size.width * 0.62f
                )
            )
            drawRect(
                Brush.radialGradient(
                    listOf(Color(0x1FA8F73C), Color(0x00A8F73C)),
                    center = androidx.compose.ui.geometry.Offset(size.width * 0.94f, size.height * 0.04f),
                    radius = size.width * 0.46f
                )
            )
            drawRect(
                Brush.radialGradient(
                    listOf(Color(0x2EFF6CA6), Color(0x00FF6CA6)),
                    center = androidx.compose.ui.geometry.Offset(size.width * 0.76f, size.height),
                    radius = size.width * 0.58f
                )
            )
        }

        Column(
            Modifier.fillMaxSize()
                /* .drive：padding 10.5rem var(--safe-x) 6vh */
                .padding(start = rem.r(3f), end = rem.r(3f), top = rem.r(10.5f))
        ) {
            Text(
                "云盘",
                color = Tok.ink,
                fontSize = rem.sp(3.1f),
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.04.em
            )
            Text(
                "WebDAV · 飞牛 NAS 私人片库，原码率直连硬解",
                modifier = Modifier.padding(top = rem.r(0.6f)),
                color = Color(0x85FFFFFF),
                fontSize = rem.sp(1.12f)
            )

            /* ── 连接卡（.dav-card：1.8rem 圆角、1.8/2rem 内距、厚玻璃） ── */
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(top = rem.r(2.4f))
                    .clip(RoundedCornerShape(rem.r(1.8f)))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0x24FFFFFF), Color(0x0FFFFFFF))
                        )
                    )
                    .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(rem.r(1.8f)))
                    .padding(horizontal = rem.r(2f), vertical = rem.r(1.8f))
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(rem.r(3.8f))
                            .clip(RoundedCornerShape(rem.r(1.15f)))
                            .background(
                                Brush.radialGradient(
                                    listOf(Color(0x52A8F73C), Color(0x1AA8F73C), Color(0x0DFFFFFF)),
                                    center = androidx.compose.ui.geometry.Offset(rem.r(0.84f).value, 0f),
                                    radius = rem.r(4.56f).value
                                )
                            )
                            .border(1.dp, Color(0x47A8F73C), RoundedCornerShape(rem.r(1.15f))),
                        contentAlignment = Alignment.Center
                    ) {
                        if (ready) CloudGlyph(rem.r(1.6f), Color(0xFFC9FF7D))
                        else KeyGlyph(rem.r(1.6f), Color(0xFFC9FF7D))
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .padding(start = rem.r(1.3f), end = rem.r(1.2f))
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "WebDAV",
                                color = Color(0xEBFFFFFF),
                                fontSize = rem.sp(1.42f),
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.01.em
                            )
                            if (ready) {
                                Box(
                                    Modifier
                                        .padding(start = rem.r(0.75f))
                                        .clip(RoundedCornerShape(percent = 50))
                                        .background(Color(0x1FA8F73C))
                                        .border(1.dp, Color(0x47A8F73C), RoundedCornerShape(percent = 50))
                                        .padding(horizontal = rem.r(0.62f), vertical = rem.r(0.2f))
                                ) {
                                    Text(
                                        "飞牛 NAS",
                                        color = Color(0xFFC9FF7D),
                                        fontSize = rem.sp(0.74f),
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.08.em
                                    )
                                }
                            }
                        }
                        Box(
                            Modifier
                                .padding(top = rem.r(0.55f))
                                .clip(RoundedCornerShape(rem.r(0.55f)))
                                .background(Color(0x38000000))
                                .border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(rem.r(0.55f)))
                                .padding(horizontal = rem.r(0.75f), vertical = rem.r(0.3f))
                        ) {
                            Text(
                                (if (ready) davUrl else "尚未配置 WebDAV 地址").ifEmpty { "尚未配置 WebDAV 地址" },
                                color = Color(0x80FFFFFF),
                                fontSize = rem.sp(0.9f),
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(rem.r(0.7f)),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        chip("地址", false) { editPref("davUrl", "WebDAV 地址", "http://192.168.1.10:5005/", davUrl) }
                        chip("账号", false) { editPref("davUser", "WebDAV 账号", "留空表示匿名", davUser) }
                        chip("密码", false) { editPref("davPass", "WebDAV 密码", "只保存在本机", davPass) }
                        chip(if (ready) "连接 / 刷新" else "连接", true, actionFocus) { tick++ }
                    }
                }
                Text(
                    if (ready) "支持 MP4 / MKV / TS / HLS 直连播放，账号密码只保存在本机"
                    else "填入地址后可浏览 NAS 目录，片源交给 Media3 硬解播放",
                    modifier = Modifier.padding(top = rem.r(1f)),
                    color = Color(0x80FFFFFF),
                    fontSize = rem.sp(0.88f),
                    lineHeight = rem.sp(1.4f)
                )
            }

            /* ── 目录面板（.dav-browser）：外层玻璃 + 面包屑 + 行式列表 ── */
            if (ready) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(top = rem.r(1.6f), bottom = rem.r(1.4f))
                        .clip(RoundedCornerShape(rem.r(1.8f)))
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0x21FFFFFF), Color(0x0DFFFFFF))
                            )
                        )
                        .border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(rem.r(1.8f)))
                ) {
                    /* 面包屑：上一级 chip · 路径 · 项数 */
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color(0x0DFFFFFF), Color(0x00FFFFFF))
                                )
                            )
                            .padding(horizontal = rem.r(1.25f), vertical = rem.r(1f)),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        chip("上一级", false, upFocus) {
                            if (path.isNotEmpty()) path = path.substringBeforeLast('/', "")
                        }
                        Text(
                            "/" + path,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = rem.r(1.2f)),
                            color = Color(0xC2FFFFFF),
                            fontSize = rem.sp(0.94f),
                            letterSpacing = 0.02.em,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(percent = 50))
                                .background(Color(0x17FFFFFF))
                                .border(1.dp, Color(0x1AFFFFFF), RoundedCornerShape(percent = 50))
                                .padding(horizontal = rem.r(0.62f), vertical = rem.r(0.22f))
                        ) {
                            Text(
                                "${entries.size} 项",
                                color = Color(0x80FFFFFF),
                                fontSize = rem.sp(0.8f)
                            )
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x1AFFFFFF)))
                    when {
                        loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            LoadingBox(rem, "正在读取 WebDAV 目录…")
                        }
                        error.isNotEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                error,
                                modifier = Modifier.padding(horizontal = rem.r(2f)),
                                color = Color(0xFFFF9A8A),
                                fontSize = rem.sp(1f),
                                textAlign = TextAlign.Center
                            )
                        }
                        entries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CloudGlyph(rem.r(2.6f), Color(0x66FFFFFF))
                                Spacer(Modifier.height(rem.r(0.9f)))
                                Text(
                                    "空文件夹 · 可返回上一级",
                                    color = Color(0x66FFFFFF),
                                    fontSize = rem.sp(1.05f)
                                )
                            }
                        }
                        else -> LazyColumn(
                            Modifier.fillMaxSize(),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(rem.r(0.55f)),
                            verticalArrangement = Arrangement.spacedBy(rem.r(0.3f))
                        ) {
                            items(entries.size) { i ->
                                val e = entries[i]
                                var focus by remember(path, i) { mutableStateOf(false) }
                                val scale by animateFloatAsState(
                                    targetValue = if (focus) 1.006f else 1f,
                                    animationSpec = tween(150),
                                    label = "davRow"
                                )
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer { scaleX = scale; scaleY = scale }
                                        .clip(RoundedCornerShape(rem.r(1.05f)))
                                        .background(if (focus) Color.White else Color(0x0DFFFFFF))
                                        .border(
                                            1.dp,
                                            if (focus) Color.Transparent else Color(0x1AFFFFFF),
                                            RoundedCornerShape(rem.r(1.05f))
                                        )
                                        .then(if (i == 0) Modifier.focusRequester(firstFocus) else Modifier)
                                        .tvFocus(onClick = {
                                            if (e.isDir) path = e.path else play(e.url, e.name)
                                        }) { focus = it }
                                        .padding(horizontal = rem.r(1f), vertical = rem.r(0.8f)),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        Modifier
                                            .size(rem.r(2.7f))
                                            .clip(RoundedCornerShape(rem.r(0.8f)))
                                            .background(if (focus) Color(0x12000000) else Color(0x1FFFFFFF))
                                            .border(
                                                1.dp,
                                                if (focus) Color(0x0F000000) else Color(0x1AFFFFFF),
                                                RoundedCornerShape(rem.r(0.8f))
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        val ink = if (focus) Color(0xB30D0D0F) else Color(0xC2FFFFFF)
                                        if (e.isDir) CloudGlyph(rem.r(1.18f), ink)
                                        else PlayGlyph(rem.r(1.05f), ink)
                                    }
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .padding(start = rem.r(1.05f), end = rem.r(1.05f))
                                    ) {
                                        Text(
                                            e.name,
                                            color = if (focus) Tok.invertInk else Color(0xEBFFFFFF),
                                            fontSize = rem.sp(1.04f),
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            if (e.isDir) "文件夹"
                                            else listOf(fmtSize(e.size), e.ext.uppercase())
                                                .filter { it.isNotEmpty() }.joinToString(" · "),
                                            modifier = Modifier.padding(top = rem.r(0.2f)),
                                            color = if (focus) Color(0x8C0D0D0F) else Color(0x80FFFFFF),
                                            fontSize = rem.sp(0.84f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        if (e.isDir) "›" else "▶",
                                        modifier = Modifier.width(rem.r(1.05f)),
                                        color = if (focus) Color(0x8C0D0D0F) else Color(0x57FFFFFF),
                                        fontSize = rem.sp(if (e.isDir) 1.2f else 0.8f),
                                        fontWeight = FontWeight.Bold,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Text(
                "ⓘ 地址示例：http://192.168.1.10:5005/（飞牛 NAS 默认 WebDAV 端口 5005）；建议使用局域网 HTTP 或带有效证书的 HTTPS。",
                modifier = Modifier.padding(top = rem.r(1.4f), bottom = rem.r(1.2f)),
                color = Color(0x80FFFFFF),
                fontSize = rem.sp(0.88f),
                lineHeight = rem.sp(1.4f)
            )
        }
    }
}

/** 云朵图标（连接卡左上） */
@Composable
private fun CloudGlyph(size: androidx.compose.ui.unit.Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val sw = w * 0.09f
        drawCircle(color, w * 0.17f, androidx.compose.ui.geometry.Offset(w * 0.32f, w * 0.46f), style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
        drawCircle(color, w * 0.23f, androidx.compose.ui.geometry.Offset(w * 0.53f, w * 0.38f), style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
        drawCircle(color, w * 0.15f, androidx.compose.ui.geometry.Offset(w * 0.73f, w * 0.50f), style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
        drawLine(
            color,
            androidx.compose.ui.geometry.Offset(w * 0.30f, w * 0.64f),
            androidx.compose.ui.geometry.Offset(w * 0.74f, w * 0.64f),
            sw,
            androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}

/** 钥匙图标（未配置地址时） */
@Composable
private fun KeyGlyph(size: androidx.compose.ui.unit.Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val sw = w * 0.1f
        drawCircle(color, w * 0.2f, androidx.compose.ui.geometry.Offset(w * 0.28f, w * 0.36f), style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
        drawLine(
            color,
            androidx.compose.ui.geometry.Offset(w * 0.42f, w * 0.50f),
            androidx.compose.ui.geometry.Offset(w * 0.82f, w * 0.90f),
            sw,
            androidx.compose.ui.graphics.StrokeCap.Round
        )
        drawLine(
            color,
            androidx.compose.ui.geometry.Offset(w * 0.66f, w * 0.74f),
            androidx.compose.ui.geometry.Offset(w * 0.56f, w * 0.84f),
            sw,
            androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}


