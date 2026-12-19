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
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.layout.ContentScale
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

    Column(modifier) {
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
               （网页版是 position:absolute; right: calc(100% + .58rem); bottom: -.26rem） */
            if (showIndex) {
                Text(
                    (index + 1).toString(),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .offset(x = rem.r(-3.78f), y = rem.r(0.26f))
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

@Composable
fun SearchScreen(
    rem: Rem,
    engine: DataEngine,
    initialKw: String = "",
    onBack: () -> Unit,
    onPick: (TvItem) -> Unit
) {
    val ctx = LocalContext.current
    val act = ctx as? Activity
    var kw by remember { mutableStateOf(initialKw) }
    var groups by remember { mutableStateOf<List<SearchGroup>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0 to 0) }
    var error by remember { mutableStateOf("") }
    val boxFocus = remember { FocusRequester() }

    LaunchedEffect(kw) {
        if (kw.isEmpty()) {
            groups = emptyList()
            error = ""
            searching = false
            return@LaunchedEffect
        }
        groups = emptyList()
        error = ""
        searching = true
        progress = 0 to 0
        engine.request("search", JSONObject().put("kw", kw)) { obj ->
            if (!obj.optBoolean("ok", true)) {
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

    LaunchedEffect(Unit) { boxFocus.requestFocus() }
    BackHandler { onBack() }

    Column(Modifier.fillMaxSize()) {
        PageHeader(rem, "搜索", if (kw.isEmpty()) "" else "关键词 · $kw", onBack) {
            if (searching) LoadingBox(rem, "正在搜索 ${progress.first}/${progress.second}")
        }
        Row(
            Modifier
                .padding(start = rem.r(3f), end = rem.r(3f), top = rem.r(2f)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            var focus by remember { mutableStateOf(false) }
            Row(
                Modifier
                    /* 旧版 .search-bar 实测 1119×51（3.98rem 高）、圆角 1.15rem、字号 1.22rem */
                    .height(rem.r(3.98f))
                    .widthIn(min = rem.r(30f))
                    .clip(RoundedCornerShape(rem.r(1.15f)))
                    .background(if (focus) Tok.invertBg else Tok.hudGlass)
                    .border(
                        1.dp,
                        if (focus) Color.Transparent else Tok.hudLine,
                        RoundedCornerShape(rem.r(1.15f))
                    )
                    .focusRequester(boxFocus)
                    .tvFocus(onClick = {
                        act?.let {
                            NativeInput.show(it, "搜索", "输入片名 / 演员", kw, "例如：三体") { text ->
                                if (text != null) kw = text.trim()
                            }
                        }
                    }) { focus = it }
                    .padding(horizontal = rem.r(1.6f)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SearchGlyph(rem.r(1.15f), if (focus) Tok.invertInk else Tok.ink, rem)
                Text(
                    if (kw.isEmpty()) "搜索片名、演员、导演" else kw,
                    modifier = Modifier.padding(start = rem.r(0.8f)),
                    color = if (focus) Tok.invertInk else if (kw.isEmpty()) Tok.t4 else Tok.ink,
                    fontSize = rem.sp(1.22f),
                    lineHeight = rem.sp(1.5f),
                    fontWeight = FontWeight.Medium
                )
            }
        }

        when {
            kw.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("按确认键输入关键词，结果会按站点分组上屏", color = Tok.t4, fontSize = rem.sp(1.1f))
            }
            error.isNotEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(error, color = Tok.t3, fontSize = rem.sp(1.2f))
            }
            groups.isEmpty() && !searching -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("没有找到「$kw」", color = Tok.t3, fontSize = rem.sp(1.2f))
            }
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(top = rem.r(1.4f)),
                verticalArrangement = Arrangement.spacedBy(rem.r(0.6f))
            ) {
                items(groups.size) { gi ->
                    val g = groups[gi]
                    Text(
                        "${g.siteName} · ${g.items.size}",
                        modifier = Modifier.padding(start = rem.r(3.1f), top = rem.r(1.2f)),
                        color = Tok.t2,
                        fontSize = rem.sp(1.2f),
                        fontWeight = FontWeight.Medium
                    )
                    LazyRow(
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = rem.r(3f), end = rem.r(3f),
                            top = rem.r(1.4f), bottom = rem.r(1.2f)
                        ),
                        horizontalArrangement = Arrangement.spacedBy(rem.r(1.3f))
                    ) {
                        items(g.items.size) { i ->
                            TvPosterCard(
                                rem, g.items[i],
                                Modifier.width(rem.r(15f)).height(rem.r(22.5f))
                            ) { onPick(g.items[i]) }
                        }
                    }
                }
            }
        }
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

data class DavEntry(val name: String, val url: String, val path: String, val isDir: Boolean, val ext: String)

@Composable
fun DriveScreen(rem: Rem, engine: DataEngine) {
    val ctx = LocalContext.current
    var path by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<DavEntry>>(emptyList()) }
    var auth by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    val firstFocus = remember { FocusRequester() }
    val actionFocus = remember { FocusRequester() }
    var tick by remember { mutableIntStateOf(0) }

    LaunchedEffect(entries, loading, error) {
        if (!loading) {
            kotlinx.coroutines.delay(180)
            runCatching {
                if (entries.isNotEmpty()) firstFocus.requestFocus()
                else actionFocus.requestFocus()
            }
        }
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
            val arr = obj.optJSONArray("entries")
            val list = mutableListOf<DavEntry>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val e = arr.optJSONObject(i) ?: continue
                    list.add(
                        DavEntry(
                            name = e.optString("name"),
                            url = e.optString("url"),
                            path = e.optString("path"),
                            isDir = e.optBoolean("isDir"),
                            ext = e.optString("ext")
                        )
                    )
                }
            }
            entries = list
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

    val playable = setOf("mp4", "mkv", "avi", "mov", "flv", "ts", "m3u8", "webm", "m4v")

    Box(Modifier.fillMaxSize()) {
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingBox(rem, "正在读取云盘…")
            }
            error.isNotEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(error, color = Tok.t3, fontSize = rem.sp(1.2f))
                    Spacer(Modifier.height(rem.r(0.5f)))
                    Text(
                        "到 设置 → 直播与云盘 填写 WebDAV 地址、账号、密码",
                        color = Tok.t4,
                        fontSize = rem.sp(0.9f)
                    )
                    Spacer(Modifier.height(rem.r(1.6f)))
                    ActionPill(rem, "重试", Modifier.focusRequester(actionFocus)) { tick++ }
                }
            }
            entries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("这个文件夹是空的", color = Tok.t3, fontSize = rem.sp(1.2f))
                    Spacer(Modifier.height(rem.r(1.6f)))
                    ActionPill(rem, "重试", Modifier.focusRequester(actionFocus)) { tick++ }
                }
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier.fillMaxSize().padding(start = rem.r(3f), end = rem.r(3f), top = rem.r(8.6f)),
                horizontalArrangement = Arrangement.spacedBy(rem.r(1.2f)),
                verticalArrangement = Arrangement.spacedBy(rem.r(1.2f))
            ) {
                items(entries.size) { i ->
                    val e = entries[i]
                    var focus by remember(i, path) { mutableStateOf(false) }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(rem.r(4.6f))
                            .clip(RoundedCornerShape(rem.r(0.7f)))
                            .background(if (focus) Tok.invertBg else Tok.hudGlass)
                            .border(
                                1.dp,
                                if (focus) Color.Transparent else Tok.hudLine,
                                RoundedCornerShape(rem.r(0.7f))
                            )
                            .then(if (i == 0) Modifier.focusRequester(firstFocus) else Modifier)
                            .tvFocus(onClick = {
                                if (e.isDir) path = e.path
                                else if (playable.contains(e.ext.lowercase())) play(e.url, e.name)
                            }) { focus = it }
                            .padding(horizontal = rem.r(1.2f)),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Column {
                            Text(
                                e.name,
                                color = if (focus) Tok.invertInk else Tok.ink,
                                fontSize = rem.sp(1.0f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                if (e.isDir) "文件夹" else e.ext.uppercase(),
                                color = if (focus) Color(0x99000000) else Tok.t4,
                                fontSize = rem.sp(0.76f)
                            )
                        }
                    }
                }
            }
        }
    }
}
