@file:OptIn(ExperimentalLayoutApi::class)

package com.possi.tvbox.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.possi.tvbox.NetImages
import com.possi.tvbox.ui.TvItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/* =====================================================================
   首页定稿（k 款）· 浅色液态玻璃
   顶栏：Possi 大字 / 上滑后滑入玻璃胶囊；右上「分类 | 头像」胶囊（52 高）
   海报墙：3 列 2:3；左上角标 + 左下评分
   底栏：首页圆钮 60 + 直播|云盘 托盘 204×60 + 搜索圆钮 60，离底 28
   ===================================================================== */

/** 首页分类：来自当前源仓库（native-engine category.cats），全部 = id "" */
data class HomeCat(val id: String, val name: String)

/** 源站首页常把同一部片重复列两遍（不同 vod id / 同样标题年份）：海报墙按 id + 片名|年份 去重 */
internal fun dedupeHome(items: List<TvItem>): List<TvItem> {
    val ids = HashSet<String>()
    val names = HashSet<String>()
    val out = ArrayList<TvItem>()
    for (it in items) {
        val t = it.title.trim()
        if (t.isEmpty()) continue
        val idOk = it.id.isEmpty() || ids.add(it.id)
        val nameKey = t.lowercase() + "|" + it.year.trim()
        if (idOk && names.add(nameKey)) out.add(it)
    }
    return out
}

/**
 * 首页暖灰底纹：4 个低饱和光斑（静态底图）。
 * 以前用 drawBehind 每帧实时画 4 个全屏径向渐变圆——120Hz 下每秒要做上亿次渐变像素求值，
 * 是 RenderThread/GPU 的固定开销。改成按屏宽 1/4 分辨率预渲染成一张小位图，每帧只有 1 个纹理四边形，
 * 观感完全一致（径向渐变放大 4 倍看不出差别），GPU 填充成本基本归零。
 */
private fun buildAmbientBitmap(ctx: android.content.Context, wDp: Int, hDp: Int): android.graphics.Bitmap? {
    return runCatching {
        val density = ctx.resources.displayMetrics.density
        val w = (wDp * density / 4f).toInt().coerceAtLeast(1)
        val h = (hDp * density / 4f).toInt().coerceAtLeast(1)
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawColor(PhoneBg.toArgb())
        val fw = w.toFloat()
        val fh = h.toFloat()
        fun blob(cx: Float, cy: Float, r: Float, color: Color) {
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            p.shader = android.graphics.RadialGradient(
                cx, cy, r,
                intArrayOf(color.toArgb(), Color.Transparent.toArgb()),
                floatArrayOf(0f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            c.drawCircle(cx, cy, r, p)
        }
        blob(fw * 0.10f, fh * 0.06f, fw * 0.95f, Color(0x88CFCFD6))
        blob(fw * 0.95f, fh * 0.12f, fw * 0.82f, Color(0x80C4C4CC))
        blob(fw * 0.92f, fh * 0.86f, fw * 0.9f, Color(0x80D2D2D8))
        blob(fw * 0.05f, fh * 0.95f, fw * 0.85f, Color(0x80C9C9D0))
        bmp
    }.getOrNull()
}

@Composable
internal fun AmbientBackdrop(modifier: Modifier = Modifier) {
    // 兼容模式 / 深色主题：不画光斑，减少 GPU 填充；深色直接纯底
    if (phoneCompatMode || phoneDark) {
        Box(modifier.fillMaxSize().background(PhoneBg))
        return
    }
    val ctx = LocalContext.current
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val wDp = cfg.screenWidthDp
    val hDp = cfg.screenHeightDp
    val bmp = remember(wDp, hDp) {
        buildAmbientBitmap(ctx, wDp, hDp)?.asImageBitmap()
    }
    Box(modifier.fillMaxSize().background(PhoneBg)) {
        if (bmp != null) {
            androidx.compose.foundation.Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
internal fun PossiTopBar(
    tab: String,
    pillText: String,
    scrolled: Boolean,
    haze: dev.chrisbanes.haze.HazeState? = null,
    onBack: () -> Unit,
    onCat: () -> Unit,
    onAvatar: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 84.dp)
            .padding(start = 16.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (tab == "mine") {
            GlassIconButton("back", 52.dp, 23.dp, haze = haze, onClick = onBack)
            Spacer(Modifier.weight(1f))
        } else if (scrolled) {
            // 上滑后不再显示「Possi」字样（定稿：P ossi 大字随滚动淡出）；只有选了分类或切到直播/云盘时才出玻璃胶囊
            // 左侧胶囊占满剩余宽度（上限内按内容收缩），长分类名截断，不再把右侧胶囊挤出屏幕
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (pillText != "Possi") {
                    Box(
                        modifier = Modifier
                            .heightIn(min = 52.dp)
                            .glass(RoundedCornerShape(26.dp), CardFill, haze = haze)
                            .padding(horizontal = 22.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(pillText, color = Ink, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, letterSpacing = 0.2.sp)
                    }
                }
            }
        } else {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Text(
                    if (tab == "history") "历史播放" else "Possi",
                    color = Ink,
                    fontSize = 31.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.9).sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
        // 右上：分类 + 头像 合成一枚胶囊（52 高，圆角 26）
        Row(
            modifier = Modifier
                .heightIn(min = 52.dp)
                .glass(RoundedCornerShape(26.dp), CardFill, haze = haze)
                .padding(horizontal = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp, 44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .clickable(onClick = onCat),
                contentAlignment = Alignment.Center
            ) { PhoneIcon("grid", 23.dp, Ink) }
            Box(Modifier.width(1.dp).height(22.dp).offset(x = (-7.75).dp).background(Hairline))
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onAvatar),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier.size(42.dp).clip(CircleShape).background(Accent),
                    contentAlignment = Alignment.Center
                ) {
                    Text("S", color = OnAccent, fontSize = 17.5.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }
}

/** 底部悬浮导航：历史播放圆钮 60 ｜ 主页·直播 托盘（固定 192×60，不拉伸）｜ 搜索圆钮 60
 *  与顶栏 PossiTopBar 同一套边距（左右各 16dp）：任意系统「显示大小」/ 字体缩放下，左右两枚圆钮始终贴住屏幕两侧 16dp 边距，
 *  中间托盘保持 192dp 固定宽度居中，多出来的宽度只均分到两侧空隙（默认 366dp 屏宽下两侧各 11dp，与旧版完全一致） */
@Composable
internal fun HomeDock(tab: String, haze: dev.chrisbanes.haze.HazeState? = null, onTab: (String) -> Unit, onSearch: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        val historyOn = tab == "history"
        /* 左下圆钮：历史播放 */
        Box(
            modifier = Modifier
                .size(60.dp)
                .glass(CircleShape, CardFill, haze = haze)
                .clickable { onTab("history") },
            contentAlignment = Alignment.Center
        ) { PhoneIcon("history", 26.dp, if (historyOn) Ink else InkDim) }

        /* 中间长胶囊：左 主页 · 右 直播（上限 192dp 固定，不随屏宽拉伸；极窄屏/超大显示时自动收窄，不挤掉两侧圆钮） */
        Row(
            modifier = Modifier
                .weight(1f, fill = false)
                .widthIn(max = 192.dp)
                .heightIn(min = 60.dp)
                .glass(RoundedCornerShape(30.dp), CardFill, haze = haze)
                .padding(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DockSeg("home", "主页", tab == "home", Modifier.weight(1f)) { onTab("home") }
            DockSeg("live", "直播", tab == "live", Modifier.weight(1f)) { onTab("live") }
        }

        Box(
            modifier = Modifier
                .size(60.dp)
                .glass(CircleShape, CardFill, haze = haze)
                .clickable(onClick = onSearch),
            contentAlignment = Alignment.Center
        ) { PhoneIcon("search", 26.dp, InkDim) }
    }
}

@Composable
private fun DockSeg(icon: String, label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(25.dp))
            .background(if (active) CardFillLoud else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            PhoneIcon(icon, 24.dp, if (active) Ink else InkDim)
            Spacer(Modifier.height(2.dp))
            Text(
                label, fontSize = 12.sp,
                fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold,
                color = if (active) Ink else InkDim, lineHeight = 13.sp
            )
        }
    }
}

/* ---------------- 首页海报墙（真实源仓库数据：与 TV 放映厅同一个 category 接口） ---------------- */

private val RatingRegex = Regex("([0-9]+(?:\\.[0-9]+)?)")

internal fun parseRating(r: String): Float {
    if (r.isEmpty()) return 0f
    val m = RatingRegex.find(r) ?: return 0f
    return m.groupValues[1].toFloatOrNull() ?: 0f
}

/* 首页预取：单线程串行 + 代数号。快速滑动时旧批次立刻退出，不会堆一堆协程同时抢网络/解码 */
private val homePrefetchScope = kotlinx.coroutines.CoroutineScope(
    kotlinx.coroutines.SupervisorJob() + Dispatchers.IO.limitedParallelism(1)
)
private val homePrefetchGen = java.util.concurrent.atomic.AtomicInteger(0)

/** 海报墙加载失败 / 空态：提示 + 重试 */
@Composable
private fun WallMessage(title: String, sub: String, action: String? = null, onAction: (() -> Unit)? = null) {
    Column(
        modifier = Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, top = 190.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.size(76.dp).glass(CircleShape, CardFill, elevation = 10.dp), contentAlignment = Alignment.Center) {
            PhoneIcon("film", 30.dp, InkDim)
        }
        Spacer(Modifier.height(16.dp))
        Text(title, fontSize = 17.5.sp, fontWeight = FontWeight.ExtraBold, color = Ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(sub, fontSize = 13.sp, color = InkFaint, textAlign = TextAlign.Center, lineHeight = 19.sp)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(18.dp))
            Box(
                modifier = Modifier.height(46.dp).glass(RoundedCornerShape(23.dp), CardFillStrong, elevation = 6.dp)
                    .clickable(onClick = onAction).padding(horizontal = 22.dp),
                contentAlignment = Alignment.Center
            ) { Text(action, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Ink) }
        }
    }
}

/** 首页骨架屏：真实海报返回前先用灰阶占位，避免空白闪屏 */
@Composable
private fun HomeSkeleton(gridState: LazyGridState, topInset: Dp) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 88.dp + topInset, bottom = 124.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        userScrollEnabled = false
    ) {
        items(9) {
            Column {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(18.dp)).background(InkFill2)
                )
                Spacer(Modifier.height(9.dp))
                Box(Modifier.fillMaxWidth(0.82f).height(13.dp).clip(RoundedCornerShape(6.dp)).background(InkFill2))
                Spacer(Modifier.height(7.dp))
                Box(Modifier.fillMaxWidth(0.45f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(InkFill))
            }
        }
    }
}

@Composable
internal fun HomeWall(
    items: List<TvItem>,
    loading: Boolean,
    error: String,
    page: Int,
    pageCount: Int,
    siteName: String,
    gridState: LazyGridState,
    topInset: Dp = 0.dp,
    catName: String = "",
    onReload: () -> Unit,
    onLoadMore: () -> Unit,
    onOpen: (TvItem) -> Unit
) {
    when {
        loading && items.isEmpty() -> { HomeSkeleton(gridState, topInset); return }
        error.isNotEmpty() && items.isEmpty() -> {
            WallMessage("海报墙加载失败", error, "重新加载", onReload)
            return
        }
        items.isEmpty() && !loading -> {
            WallMessage(
                "当前片源没有内容",
                if (siteName.isEmpty()) "去「我的 → 源仓库」换一个可用站点试试" else "「$siteName」没有返回推荐作品，去「我的 → 源仓库」换一个站点试试",
                "重新加载", onReload
            )
            return
        }
    }
    val canMore = page < pageCount
    // 滚动期暂停真毛玻璃（Haze 离屏层每帧 2.5ms 是 120Hz 掉帧的主因），停手 220ms 自动恢复
    // 滚到离底部还剩 6 条时自动翻下一页（和 TV 放映厅的分页是同一个接口）
    LaunchedEffect(gridState, items.size, canMore) {
        if (!canMore) return@LaunchedEffect
        snapshotFlow {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= items.size - 6
        }.distinctUntilChanged().collect { if (it) onLoadMore() }
    }
    // 海报预热：当前屏下方紧接着的 9 张（三行）提前丢给图片队列下载，
    // 手指滑下去时图已经解码好落内存/磁盘，不再出现一片灰占位等图转圈
    LaunchedEffect(gridState, items) {
        if (items.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        }.distinctUntilChanged().collect { last ->
            val from = (last + 1).coerceAtLeast(0)
            val to = (last + 9).coerceAtMost(items.size - 1)
            if (to >= from) {
                val gen = homePrefetchGen.incrementAndGet()
                val width = if (phonePerfFast) 300 else 380
                homePrefetchScope.launch {
                    for (i in from..to) {
                        if (gen != homePrefetchGen.get()) break
                        val it = items.getOrNull(i) ?: continue
                        runCatching { NetImages.prefetch(it.pic, it.picRef, width) }
                    }
                }
            }
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 88.dp + topInset, bottom = 124.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        gridItemsIndexed(items, key = { i, s -> "${s.id}#$i" }) { _, s ->
            WallPosterCard(s, catName = catName, onClick = { onOpen(s) })
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                if (canMore) "正在加载更多…" else "已经到底啦 · 共 ${items.size} 部",
                color = InkGhost, fontSize = 11.sp, letterSpacing = 1.3.sp,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp)
            )
        }
    }
}

@Composable
internal fun WallPosterCard(s: TvItem, catName: String = "", onClick: () -> Unit) {
    val rating = remember(s.id, s.rating) { parseRating(s.rating) }
    val rawTag = s.remarks.trim()
    // 方案 C：封面只写纯清晰度（4K / 1080P / 720P），没写就不显示角标；
    // 灰字 = 分类 · 第 N 集 / 共 N 集，不再显示年份
    val qual = remember(rawTag) { qualityLabel(rawTag) }
    val cat = remember(s.id, s.type, s.title, rawTag, catName) { categoryLabel(s, catName) }
    val ep = remember(rawTag) { episodeLabel(rawTag) }
    // 注意：圆角裁切只作用在海报图上（Poster 自带）——整个卡片 Column 不能再 clip(RoundedCornerShape)，
    // 否则下面标题与「电影 · 2025」年份行会跟着被圆角削掉左右下角，字体显示不全。
    Column(
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Box {
            WebPoster(
                url = s.pic,
                referer = s.picRef,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .shadow(10.dp, RoundedCornerShape(18.dp), clip = false, ambientColor = Color(0x50181C24), spotColor = Color(0x50181C24)),
                radius = 18.dp,
                maxWidth = 380
            )
            Box(
                Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0x29000000))
            )
            if (qual.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .heightIn(min = 21.dp)
                        .glass(RoundedCornerShape(11.dp), CardFillStrong, elevation = 4.dp)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        qual, fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold,
                        color = Ink, maxLines = 1, letterSpacing = 0.3.sp
                    )
                }
            }
            if (rating > 0f) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp)
                        .heightIn(min = 22.dp)
                        .glass(RoundedCornerShape(11.dp), CardFillStrong, elevation = 4.dp)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PhoneIcon("starFill", 10.dp, Ink)
                    Spacer(Modifier.width(3.dp))
                    Text(
                        String.format(java.util.Locale.US, "%.1f", rating),
                        fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold, color = Ink
                    )
                }
            }
        }
        Spacer(Modifier.height(9.dp))
        Text(
            s.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis, letterSpacing = 0.1.sp,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
        if (cat.isNotEmpty() || ep.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(cat, fontSize = 10.5.sp, color = InkFaint, maxLines = 1)
                if (cat.isNotEmpty() && ep.isNotEmpty()) MetaSep()
                if (ep.isNotEmpty()) {
                    Text(ep, fontSize = 10.5.sp, color = InkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                }
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}

/** 分类弹层（右上胶囊下方 · 紧凑玻璃面板：168 宽 / 38 行高 / 14sp；分类来自当前源站，可上下滑） */
@Composable
internal fun CategoryMenu(cats: List<HomeCat>, current: String, haze: dev.chrisbanes.haze.HazeState? = null, onPick: (String) -> Unit, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().clickable(onClick = onClose))
        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 92.dp, end = 16.dp)
                .width(168.dp)
                .glass(RoundedCornerShape(24.dp), CardFillLoud, haze = haze)
                .padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 7.dp)
        ) {
            Text(
                "分类", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = InkFaint,
                letterSpacing = 1.0.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
            )
            Column(
                modifier = Modifier
                    .heightIn(max = 396.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                cats.forEach { c ->
                    val on = c.id == current
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 38.dp)
                            .then(
                                if (on) Modifier.glass(RoundedCornerShape(19.dp), CardFillStrong, elevation = 6.dp)
                                else Modifier.clip(RoundedCornerShape(19.dp))
                            )
                            .clickable { onPick(c.id) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (on) {
                            Box(Modifier.align(Alignment.CenterStart).padding(start = 11.dp)) {
                                PhoneIcon("check", 15.dp, Ink)
                            }
                        }
                        Text(c.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink, letterSpacing = 0.1.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(1.dp))
                }
            }
        }
    }
}

/* ---------------- 直播：实现已迁到 PhoneLive.kt（定稿 A + 真实直播源） ---------------- */

@Composable
internal fun PillChip(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 38.dp)
            .then(
                if (active) Modifier.glass(RoundedCornerShape(19.dp), Accent, elevation = 6.dp)
                else Modifier.glass(RoundedCornerShape(19.dp), CardFill, elevation = 6.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, fontSize = 13.sp, maxLines = 1,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) OnAccent else Ink
        )
    }
}

/* ---------------- 云盘 ---------------- */

@Composable
internal fun DriveScreen(listState: LazyListState, topInset: Dp = 0.dp, onToast: (String) -> Unit, onOpenSheet: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val fnLogged = PhonePrefs.fnLoggedIn(ctx)
    val fnHost = PhonePrefs.fnHost(ctx)
    val fnUser = PhonePrefs.fnUser(ctx)
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 88.dp + topInset, bottom = 124.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("云盘", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                    Spacer(Modifier.height(2.dp))
                    Text("飞牛 fnOS · WebDAV", fontSize = 12.sp, color = InkFaint)
                }
                GlassIconButton("plus", 46.dp, 20.dp, onClick = { onOpenSheet("dav") })
            }
        }
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .glass(RoundedCornerShape(28.dp), CardFill, elevation = 10.dp)
                    .clickable { onOpenSheet("dav") }
                    .padding(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(44.dp).glass(RoundedCornerShape(16.dp), CardFillStrong, elevation = 4.dp),
                        contentAlignment = Alignment.Center
                    ) { PhoneIcon("cloud", 22.dp, Ink) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (fnLogged) "飞牛 NAS" else "飞牛 / WebDAV", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ink)
                        Text(
                            if (fnLogged) "fnOS · $fnUser@$fnHost · 已登录" else "点击登录飞牛账号或配置 WebDAV",
                            fontSize = 11.5.sp, color = InkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(Modifier.size(9.dp).clip(CircleShape).background(if (fnLogged) GoodGreen else InkGhost))
                }
                Spacer(Modifier.height(14.dp))
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(InkFill2)) {
                    Box(Modifier.fillMaxWidth(0.47f).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Ink))
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth()) {
                    Text("已用 2.8 TB", fontSize = 11.5.sp, color = InkDim, modifier = Modifier.weight(1f))
                    Text("共 6.0 TB", fontSize = 11.5.sp, color = InkFaint)
                }
            }
        }
        item { SectionTitle("文件夹", "5 个目录") }
        items(PhoneData.DRIVE_FOLDERS, key = { it.name }) { f ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glass(RoundedCornerShape(22.dp), CardFillSoft, elevation = 6.dp)
                    .clickable { onToast("打开 · ${f.name}") }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(InkFill),
                    contentAlignment = Alignment.Center
                ) { PhoneIcon(f.icon, 20.dp, Ink) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Text(f.count, fontSize = 11.5.sp, color = InkFaint)
                }
                PhoneIcon("chev", 18.dp, InkGhost)
            }
        }
        item { SectionTitle("最近添加", "媒体库自动刮削") }
        items(PhoneData.DRIVE_FILES, key = { it.name }) { f ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .glass(RoundedCornerShape(22.dp), CardFillSoft, elevation = 6.dp)
                    .clickable { onToast("打开 · ${f.name}") }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Accent),
                    contentAlignment = Alignment.Center
                ) { PhoneIcon("play", 16.dp, OnAccent) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(f.meta, fontSize = 11.sp, color = InkFaint)
                }
                PhoneIcon("chev", 18.dp, InkGhost)
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, small: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp, bottom = 2.dp)) {
        Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDim, letterSpacing = 0.4.sp)
        Spacer(Modifier.width(8.dp))
        Text(small, fontSize = 11.sp, color = InkFaint)
    }
}

/* ---------------- 我的 ---------------- */

@Composable
internal fun MineScreen(
    listState: LazyListState,
    topInset: Dp = 0.dp,
    refreshKey: Int = 0,
    onOpenSheet: (String) -> Unit = {},
    onToast: (String) -> Unit = {}
) {
    val ctx = LocalContext.current
    var sourceText by remember { mutableStateOf("读取中…") }
    var davUrl by remember { mutableStateOf("") }
    var appVer by remember { mutableStateOf("") }
    var prefTick by remember { mutableStateOf(0) }

    fun applyPref(msg: String) {
        PhoneTheme.apply(ctx)
        prefTick++
        onToast(msg)
    }

    LaunchedEffect(refreshKey) {
        appVer = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" }.getOrDefault("")
        // 触发 boot 让引擎后台拉多仓配置；配置没到位时 sourceText 是「连接中…」，轮询等它落地
        PhoneEngine.await("boot")
        var m: org.json.JSONObject? = null
        for (tryIdx in 0 until 8) {
            m = PhoneEngine.await("meta")
            val st = m?.optString("sourceText") ?: ""
            if (st.isNotEmpty() && st != "连接中…") break
            kotlinx.coroutines.delay(700)
        }
        if (m != null) {
            sourceText = m.optString("sourceText").ifEmpty { "未配置源" }
            davUrl = m.optJSONObject("prefs")?.optString("davUrl") ?: ""
        } else sourceText = "数据引擎未就绪"
    }

    val cloudDesc = when {
        PhonePrefs.fnLoggedIn(ctx) -> "飞牛 · ${PhonePrefs.fnHost(ctx)}"
        davUrl.isNotEmpty() -> davUrl
        else -> "未配置"
    }
    val g1 = listOf(
        Triple("globe", "源仓库", sourceText),
        Triple("cloud", "云盘", cloudDesc)
    )
    val g2 = listOf(
        Triple("download", "软件更新", "当前 V$appVer"),
        Triple("info", "关于 Possi", "版本信息")
    )
    Box(Modifier.fillMaxSize()) {
        key(prefTick) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 88.dp + topInset, bottom = 124.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Column(Modifier.padding(bottom = 4.dp)) {
                    Text("我的", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                    Text("本地模式", fontSize = 12.sp, color = InkFaint)
                }
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .glass(RoundedCornerShape(28.dp), CardFill, elevation = 10.dp)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(56.dp).clip(CircleShape).background(Accent), contentAlignment = Alignment.Center) {
                        Text("S", color = OnAccent, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("SICHEN", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = Ink, letterSpacing = 0.3.sp)
                        Text("本地账户", fontSize = 11.5.sp, color = InkFaint)
                    }
                    Box(
                        Modifier.height(26.dp).glass(RoundedCornerShape(13.dp), CardFillStrong, elevation = 2.dp).padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center
                    ) { Text("V$appVer", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Ink) }
                }
            }
            item { SectionTitle("片源与云盘", sourceText) }
            item {
                Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), CardFill, elevation = 8.dp)) {
                    g1.forEachIndexed { i, (ic, name, v) ->
                        val key = if (name == "源仓库") "source" else "dav"
                        MineRow(ic, name, v, onClick = { onOpenSheet(key) })
                        if (i != g1.lastIndex) Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
                    }
                }
            }
            item { SectionTitle("外观与显示", "") }
            item {
                val themeMode = PhonePrefs.themeMode(ctx)
                val themeNow = if (themeMode == "跟随系统") "跟随系统" else themeMode
                val fxMode = PhonePrefs.fxMode(ctx)
                val perfMode = PhonePrefs.perfMode(ctx)
                Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), CardFill, elevation = 8.dp)) {
                    MineRow("brightness", "明暗模式", themeNow, onClick = {
                        val next = when (themeMode) { "跟随系统" -> "浅色"; "浅色" -> "深色"; else -> "跟随系统" }
                        PhonePrefs.setThemeMode(ctx, next); applyPref("明暗模式：$next")
                    })
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
                    MineRow("spark", "界面特效", fxMode, onClick = {
                        val next = when (fxMode) { "自动" -> "完整模式"; "完整模式" -> "兼容模式"; else -> "自动" }
                        PhonePrefs.setFxMode(ctx, next); applyPref("界面特效：$next")
                    })
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
                    MineRow("cpu", "性能优化", perfMode, onClick = {
                        val next = when (perfMode) { "自动" -> "流畅优先"; "流畅优先" -> "画质优先"; else -> "自动" }
                        PhonePrefs.setPerfMode(ctx, next); applyPref("性能优化：$next")
                    })
                }
            }
            item { SectionTitle("播放与字幕", "") }
            item {
                Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), CardFill, elevation = 8.dp)) {
                    val scale = PhonePrefs.screenScale(ctx)
                    MineRow("film", "画面比例", scale, onClick = {
                        val next = PhonePrefs.nextScreenScale(scale)
                        PhonePrefs.setScreenScale(ctx, next); applyPref("画面比例：$next")
                    })
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
                    val buf = PhonePrefs.bufferSec(ctx)
                    val bufOpts = listOf(8, 15, 25, 40)
                    MineRow("download", "缓冲预载", "${buf} 秒", onClick = {
                        val i = bufOpts.indexOf(buf).let { if (it < 0) 1 else it }
                        val next = bufOpts[(i + 1) % bufOpts.size]
                        PhonePrefs.setBufferSec(ctx, next); applyPref("缓冲预载：${next} 秒")
                    })
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
                    val spd = PhonePrefs.defaultSpeed(ctx)
                    val spdOpts = listOf(1.0f, 1.25f, 1.5f, 2.0f)
                    MineRow("bolt", "默认倍速", "${spd}x", onClick = {
                        val i = spdOpts.indexOf(spd).let { if (it < 0) 0 else it }
                        val next = spdOpts[(i + 1) % spdOpts.size]
                        PhonePrefs.setDefaultSpeed(ctx, next); applyPref("默认倍速：${next}x")
                    })
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
                    val autoNext = PhonePrefs.autoNext(ctx)
                    MineRow("play", "自动下一集", if (autoNext) "开启" else "关闭", onClick = {
                        val next = !autoNext
                        PhonePrefs.setAutoNext(ctx, next); applyPref(if (next) "自动下一集：开启" else "自动下一集：关闭")
                    })
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
                    val sub = PhonePrefs.subSize(ctx)
                    val subOpts = listOf(18, 20, 24, 28)
                    MineRow("subtitle", "字幕字号", "${sub}sp", onClick = {
                        val i = subOpts.indexOf(sub).let { if (it < 0) 1 else it }
                        val next = subOpts[(i + 1) % subOpts.size]
                        PhonePrefs.setSubSize(ctx, next); applyPref("字幕字号：${next}sp")
                    })
                }
            }
            item { SectionTitle("系统", "V$appVer") }
            item {
                Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), CardFill, elevation = 8.dp)) {
                    g2.forEachIndexed { i, (ic, name, v) ->
                        val key = if (name == "软件更新") "update" else "about"
                        MineRow(ic, name, v, onClick = { onOpenSheet(key) })
                        if (i != g2.lastIndex) Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun MineRow(
    icon: String,
    name: String,
    value: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(InkFill),
            contentAlignment = Alignment.Center
        ) { PhoneIcon(icon, 19.dp, Ink) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text(value, fontSize = 11.5.sp, color = InkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) trailing() else PhoneIcon("chev", 18.dp, InkGhost)
    }
}
