@file:OptIn(ExperimentalLayoutApi::class)

package com.possi.tvbox.phone

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.possi.tvbox.ui.TvItem
import com.possi.tvbox.ui.parseItems
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/* =====================================================================
   搜索页 · 定稿 C「最佳匹配」（数据：PhoneEngine 的 search 流式分组）
   ===================================================================== */

private val SORTS = listOf("相关度", "最新年份", "评分最高", "片源最多")
private const val SOURCE_ALL = "全部片源"
private const val PREF_SEARCH = "possi_phone"

internal data class PhoneHit(
    val item: TvItem,
    val variants: List<TvItem>
) {
    val key: String get() = item.id.ifEmpty { "h-${item.title}-${item.year}" }
    val title: String get() = item.title
    val en: String get() = item.original
    val poster: String get() = item.pic
    val posterRef: String get() = item.picRef
    val year: Int get() = item.year.toIntOrNull() ?: 0
    val yearText: String get() = item.year.ifEmpty { item.type.ifEmpty { item.genre }.ifEmpty { "—" } }
    val type: String get() = item.type.ifEmpty { item.genre }.ifEmpty { "影片" }
    val genre: String get() = item.genre.ifEmpty { item.type }
    val remarks: String get() = item.remarks
    val rating: Float get() = parseRating(item.rating)
    val region: String get() = item.siteName.ifEmpty { item.siteKey }
    val sourceNames: List<String> get() = variants.map { it.siteName.ifEmpty { it.siteKey } }.filter { it.isNotEmpty() }.distinct()
    /** 打开/播放优先选 CMS 直连接口：聚合结果里排第一的 spider 源可能挂在被拦截的域名上 */
    val playItem: TvItem get() = variants.firstOrNull { it.siteKind == "cms" }
        ?: variants.firstOrNull { !it.siteName.contains("玩偶") && !it.siteKey.contains("玩偶") }
        ?: variants.firstOrNull() ?: item
    fun hasSource(s: String): Boolean = s == "全部" || s == SOURCE_ALL || variants.any { it.siteName.ifEmpty { it.siteKey } == s }
}

private fun normKey(it: TvItem): String =
    (it.title.trim().lowercase().replace(Regex("[\\s·:：\\-—《》]+"), "") + "|" + it.year.trim())

private fun normText(s: String): String =
    s.trim().lowercase().replace(Regex("[\\s\\p{Punct}·，。！？、；：“”‘’《》【】（）()\\-—]+"), "")

private fun lcsLen(a: String, b: String): Int {
    if (a.isEmpty() || b.isEmpty()) return 0
    val dp = IntArray(b.length + 1)
    for (ch in a) {
        var prev = 0
        for (j in 0..b.length - 1) {
            val tmp = dp[j + 1]
            dp[j + 1] = if (ch == b[j]) prev + 1 else maxOf(dp[j + 1], dp[j])
            prev = tmp
        }
    }
    return dp[b.length]
}

private fun isShortDrama(it: TvItem): Boolean {
    val blob = listOf(it.title, it.type, it.genre, it.remarks, it.siteName).joinToString(" ")
    return blob.contains("短剧")
}

/** 标题相关度：完全一致 > 包含 > 高度字序重合；对不上字的直接 0 分剔除 */
private fun relevanceScore(query: String, title: String): Int {
    val q = normText(query)
    val t = normText(title)
    if (q.isEmpty()) return 1
    if (t.isEmpty()) return 0
    if (t == q) return 100
    if (t.contains(q)) return 88 - (t.length - q.length).coerceAtMost(18)
    if (q.contains(t) && t.length >= 2) return 66
    val l = lcsLen(q, t)
    val ratio = l.toFloat() / q.length
    if (l >= 1 && ratio >= 0.72f) return (60f * ratio).toInt()
    return 0
}

internal fun mergeHits(items: List<TvItem>, query: String = ""): List<PhoneHit> {
    val map = LinkedHashMap<String, MutableList<TvItem>>()
    for (it in items) {
        if (it.title.isBlank()) continue
        val score = relevanceScore(query, it.title)
        if (score <= 0) continue
        /* 带「短剧」标签但片名并非精确命中的资源一律不进结果 */
        if (isShortDrama(it) && score < 85) continue
        val k = normKey(it)
        val list = map.getOrPut(k) { mutableListOf() }
        if (list.none { v -> v.id == it.id || (v.siteKey == it.siteKey && v.vodId == it.vodId) }) list.add(it)
    }
    return map.values.map { vs -> PhoneHit(vs.first(), vs) }
        .sortedByDescending { relevanceScore(query, it.title) }
}

private fun sortHits(list: List<PhoneHit>, sort: String): List<PhoneHit> = when (sort) {
    "最新年份" -> list.sortedByDescending { it.year }
    "评分最高" -> list.sortedByDescending { it.rating }
    "片源最多" -> list.sortedByDescending { it.variants.size }
    else -> list
}

@Composable
internal fun SearchScreen(
    initialQuery: String,
    onClose: () -> Unit,
    onOpenShow: (TvItem) -> Unit,
    onPlay: (TvItem) -> Unit,
    onToast: (String) -> Unit
) {
    val ctx = LocalContext.current
    val recent = remember { mutableStateListOf<String>() }
    var hotTerms by remember { mutableStateOf<List<String>>(emptyList()) }
    var hotLoading by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        val arr = ctx.getSharedPreferences(PREF_SEARCH, Context.MODE_PRIVATE).getStringSet("recent", null)
        if (!arr.isNullOrEmpty()) recent.addAll(arr)
    }
    // 实时热门搜索：每次打开搜索页向引擎请求当前热门片名（非预设）
    LaunchedEffect(Unit) {
        val res = PhoneEngine.await("hotSearch")
        val ja = res?.optJSONArray("titles")
        val list = ArrayList<String>()
        if (ja != null) for (i in 0 until ja.length()) {
            val t = ja.optString(i).trim()
            if (t.isNotEmpty()) list.add(t)
        }
        if (list.isNotEmpty()) hotTerms = list
        hotLoading = false
    }
    fun rememberQuery(q: String) {
        val k = q.trim()
        if (k.isEmpty()) return
        recent.remove(k)
        recent.add(0, k)
        while (recent.size > 8) recent.removeAt(recent.size - 1)
        ctx.getSharedPreferences(PREF_SEARCH, Context.MODE_PRIVATE).edit().putStringSet("recent", recent.toSet()).apply()
    }

    var query by remember { mutableStateOf(initialQuery) }
    var searching by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<PhoneHit>>(emptyList()) }
    var nonce by remember { mutableIntStateOf(0) }
    var sort by remember { mutableStateOf(SORTS[0]) }
    var typeFilter by remember { mutableStateOf("全部") }
    var sourceFilter by remember { mutableStateOf("全部") }
    var wallOpen by remember { mutableStateOf(false) }
    var filterOpen by remember { mutableStateOf(false) }
    var playedId by remember { mutableStateOf<String?>(null) }
    val gridState = remember { LazyGridState() }
    val scope = rememberCoroutineScope()
    val haze = rememberHazeState()

    val q = query.trim()

    // 真实搜索：按站点流式回包、累积结果
    LaunchedEffect(q, nonce) {
        if (q.isEmpty()) {
            searching = false; finished = false; searchError = ""; hits = emptyList()
            return@LaunchedEffect
        }
        searching = true; finished = false; searchError = ""; hits = emptyList()
        typeFilter = "全部"; sourceFilter = "全部"
        delay(420)
        val acc = LinkedHashMap<String, List<TvItem>>()
        fun emit() { hits = mergeHits(acc.values.flatten(), q) }
        PhoneEngine.request("search", JSONObject().put("kw", q)) { obj ->
            val groups = obj.optJSONArray("groups")
            if (groups != null) {
                for (i in 0 until groups.length()) {
                    val g = groups.optJSONObject(i) ?: continue
                    val key = g.optString("siteKey").ifEmpty { g.optString("siteName") }
                    val items = parseItems(g.optJSONArray("items"))
                    if (items.isNotEmpty() || !acc.containsKey(key)) acc[key] = items
                }
                emit()
            }
            if (obj.optBoolean("final")) {
                searching = false; finished = true
                val err = obj.optString("error")
                if (err.isNotEmpty()) searchError = err
            }
        }
    }

    val allSources = remember(hits) {
        hits.flatMap { it.sourceNames }.distinct()
    }
    val allTypes = remember(hits) {
        hits.map { it.type }.filter { it.isNotBlank() }.distinct().take(8)
    }
    val base = remember(hits) { hits }
    val list = remember(hits, sort, typeFilter, sourceFilter) {
        sortHits(
            base.filter { (typeFilter == "全部" || it.type == typeFilter) && it.hasSource(sourceFilter) },
            sort
        )
    }

    BackHandler {
        when {
            wallOpen -> wallOpen = false
            filterOpen -> filterOpen = false
            else -> onClose()
        }
    }

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val contentTopPad = statusTop + 66.dp
    Box(Modifier.fillMaxSize().background(PhoneBg)) {
        // 内容区从状态栏下方铺起，向上滚动时从悬浮顶栏的毛玻璃下方穿过
        when {
            q.isEmpty() -> Box(Modifier.fillMaxSize().padding(top = contentTopPad)) {
                SearchIdle(recent, hotTerms, hotLoading, onPick = { query = it; rememberQuery(it) }, onClear = {
                    recent.clear()
                    ctx.getSharedPreferences(PREF_SEARCH, Context.MODE_PRIVATE).edit().putStringSet("recent", emptySet()).apply()
                })
            }
            searching && hits.isEmpty() -> Box(Modifier.fillMaxSize().padding(top = contentTopPad)) { SearchSkeleton(q) }
            !searching && hits.isEmpty() -> Box(Modifier.fillMaxSize().padding(top = contentTopPad)) {
                SearchEmpty(q, searchError, hotTerms) { query = it; rememberQuery(it) }
            }
            else -> {
                val best = list.firstOrNull()
                val rest = if (best != null) list.drop(1) else emptyList()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    state = gridState,
                    modifier = Modifier.fillMaxSize().hazeSource(haze),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = contentTopPad + 4.dp, bottom = 130.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                            if (searching) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "searching-tip") {
                                    Text(
                                        "搜索中 · 已找到 ${hits.size} 部",
                                        fontSize = 11.5.sp, color = InkFaint, modifier = Modifier.padding(start = 2.dp)
                                    )
                                }
                            }
                            if (best != null) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "best-${best.key}") {
                                    BestMatchCard(
                                        s = best,
                                        played = playedId == best.key,
                                        onPlay = { playedId = best.key; rememberQuery(query); onPlay(best.playItem) },
                                        onOpen = { rememberQuery(query); onOpenShow(best.playItem) },
                                        onToast = onToast
                                    )
                                }
                            }
                            if (rest.isNotEmpty()) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "hdr") {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                                    ) {
                                        Text("更多结果", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                                        Spacer(Modifier.width(8.dp))
                                        Text("${rest.size} 部", fontSize = 12.sp, color = InkFaint, modifier = Modifier.weight(1f))
                                        Row(
                                            modifier = Modifier.height(36.dp).glass(RoundedCornerShape(18.dp), CardFill, elevation = 6.dp)
                                                .clickable { wallOpen = true }.padding(horizontal = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("全部", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ink)
                                            Spacer(Modifier.width(6.dp))
                                            PhoneIcon("grid", 14.dp, Ink)
                                        }
                                    }
                                }
                                gridItems(rest, key = { it.key }) { s ->
                                    SlimPosterCard(s) { rememberQuery(query); onOpenShow(s.playItem) }
                                }
                            } else if (best != null) {
                                item(span = { GridItemSpan(maxLineSpan) }, key = "allhdr") {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                                        Text("更多结果", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                                        Spacer(Modifier.width(8.dp))
                                        Text("0 部", fontSize = 12.sp, color = InkFaint, modifier = Modifier.weight(1f))
                                        Row(
                                            modifier = Modifier.height(36.dp).glass(RoundedCornerShape(18.dp), CardFill, elevation = 6.dp)
                                                .clickable { wallOpen = true }.padding(horizontal = 14.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("全部", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ink)
                                            Spacer(Modifier.width(6.dp))
                                            PhoneIcon("grid", 14.dp, Ink)
                                        }
                                    }
                                }
                                item(span = { GridItemSpan(maxLineSpan) }, key = "allhint") {
                                    Text("当前筛选无更多结果", fontSize = 12.sp, color = InkFaint)
                                }
                            } else {
                                // 有结果但被筛选清空
                                item(span = { GridItemSpan(maxLineSpan) }, key = "empty-filter") {
                                    Column(Modifier.fillMaxWidth().padding(top = 50.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("当前筛选无结果", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ink)
                                        Spacer(Modifier.height(10.dp))
                                        Box(
                                            modifier = Modifier.height(42.dp).glass(RoundedCornerShape(21.dp), CardFill, elevation = 4.dp)
                                                .clickable { typeFilter = "全部"; sourceFilter = "全部"; sort = SORTS[0] }
                                                .padding(horizontal = 18.dp),
                                            contentAlignment = Alignment.Center
                                        ) { Text("清除筛选", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ink) }
                                    }
                                }
                            }
                        }

                        // ---------- 底栏三件套：筛选 · 排序胶囊 · 回顶 ----------
                        Row(
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            GlassIconButton("sliders", 52.dp, 22.dp, haze = haze, onClick = { filterOpen = true })
                            Row(
                                modifier = Modifier.weight(1f).height(52.dp)
                                    .glass(RoundedCornerShape(26.dp), CardFill, elevation = 14.dp, haze = haze)
                                    .clickable {
                                        val i = SORTS.indexOf(sort)
                                        sort = SORTS[(i + 1) % SORTS.size]
                                        scope.launch { gridState.animateScrollToItem(0) }
                                    }
                                    .padding(start = 20.dp, end = 16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("$sort · ${list.size} 部", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink, maxLines = 1)
                                    Text("点按切换", fontSize = 10.5.sp, color = InkFaint)
                                }
                                PhoneIcon("sort", 20.dp, Ink)
                            }
                            GlassIconButton("arrowUp", 52.dp, 22.dp, haze = haze, onClick = { scope.launch { gridState.animateScrollToItem(0) } })
                        }
                    }
            }

        // ---------- 悬浮顶栏：返回 · 搜索胶囊 · 重新搜索 ----------
        Row(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = statusTop + 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassIconButton("back", 46.dp, 20.dp, onClick = onClose, haze = haze)
            Spacer(Modifier.width(9.dp))
            Row(
                modifier = Modifier.weight(1f).height(46.dp)
                    .glass(RoundedCornerShape(23.dp), CardFill, elevation = 8.dp, haze = haze)
                    .padding(start = 14.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PhoneIcon("search", 18.dp, InkDim)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("搜索影片、剧集、演员", color = InkFaint, fontSize = 15.sp)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium),
                        cursorBrush = SolidColor(Ink),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { rememberQuery(query); nonce++ }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier.size(30.dp).clip(CircleShape).clickable { query = "" },
                        contentAlignment = Alignment.Center
                    ) { PhoneIcon("close", 14.dp, InkDim) }
                }
            }
            Spacer(Modifier.width(9.dp))
            GlassIconButton("refresh", 46.dp, 20.dp, onClick = {
                if (q.isEmpty()) onToast("请输入关键词")
                else { rememberQuery(q); nonce++ }
            }, haze = haze)
        }

        if (filterOpen) {
            FilterSheet(
                sort = sort, type = typeFilter, source = sourceFilter,
                types = allTypes, sources = allSources,
                countFor = { so, ty, sr ->
                    sortHits(base.filter { (ty == "全部" || it.type == ty) && it.hasSource(sr) }, so).size
                },
                onApply = { so, ty, sr ->
                    sort = so; typeFilter = ty; sourceFilter = sr; filterOpen = false
                    scope.launch { gridState.animateScrollToItem(0) }
                },
                onDismiss = { filterOpen = false }
            )
        }

        if (wallOpen) {
            SearchWall(
                hits = base,
                sort = sort,
                sources = allSources,
                onClose = { wallOpen = false },
                onOpenShow = { rememberQuery(query); wallOpen = false; onOpenShow(it) },
                onReroll = { query = it; rememberQuery(it); wallOpen = false },
                onToast = onToast
            )
        }
    }
}

/* ---------------- 搜前：最近搜索 + 热门 ---------------- */

@Composable
private fun SearchIdle(recent: List<String>, hotTerms: List<String>, hotLoading: Boolean, onPick: (String) -> Unit, onClear: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 40.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp)) {
            Text("最近搜索", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDim, letterSpacing = 0.5.sp, modifier = Modifier.weight(1f))
            if (recent.isNotEmpty()) {
                Text("清空", fontSize = 12.5.sp, color = InkFaint, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClear).padding(4.dp))
            }
        }
        Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), CardFill, elevation = 8.dp)) {
            if (recent.isEmpty()) {
                Text("暂无搜索记录", fontSize = 13.sp, color = InkFaint, modifier = Modifier.padding(18.dp))
            }
            recent.forEachIndexed { i, t ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onPick(t) }.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PhoneIcon("clock", 17.dp, InkFaint)
                    Spacer(Modifier.width(10.dp))
                    Text(t, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ink, modifier = Modifier.weight(1f))
                    PhoneIcon("chev", 16.dp, InkGhost)
                }
                if (i != recent.lastIndex) Spacer(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
            }
        }
        Text(
            "热门搜索", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDim,
            letterSpacing = 0.5.sp, modifier = Modifier.padding(top = 22.dp, bottom = 10.dp)
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            if (hotLoading) {
                Text("正在获取实时热门…", fontSize = 12.5.sp, color = InkFaint, modifier = Modifier.padding(vertical = 6.dp))
            } else if (hotTerms.isEmpty()) {
                Text("暂无实时热门", fontSize = 12.5.sp, color = InkFaint, modifier = Modifier.padding(vertical = 6.dp))
            }
            hotTerms.forEach { t -> PillChip(t, false) { onPick(t) } }
        }
    }
}

/* ---------------- 搜索中：骨架屏 ---------------- */

@Composable
private fun SearchSkeleton(q: String) {
    val tr = rememberInfiniteTransition(label = "sk")
    val pulse by tr.animateFloat(
        initialValue = 0.42f, targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(620), RepeatMode.Reverse), label = "pulse"
    )
    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 6.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().glass(RoundedCornerShape(32.dp), CardFill, elevation = 10.dp).padding(14.dp)
        ) {
            Row {
                Box(Modifier.width(112.dp).height(168.dp).clip(RoundedCornerShape(20.dp)).background(InkFill).alpha(pulse))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.width(128.dp).height(24.dp).clip(RoundedCornerShape(12.dp)).background(InkFill).alpha(pulse))
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth(0.8f).height(24.dp).clip(RoundedCornerShape(8.dp)).background(InkFill).alpha(pulse))
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth(0.6f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(InkFill).alpha(pulse))
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth(0.9f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(InkFill).alpha(pulse))
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(26.dp)).background(InkFill).alpha(pulse))
                Box(Modifier.size(52.dp).clip(CircleShape).background(InkFill).alpha(pulse))
                Box(Modifier.size(52.dp).clip(CircleShape).background(InkFill).alpha(pulse))
            }
        }
        Spacer(Modifier.height(18.dp))
        Text("正在搜索「$q」…", fontSize = 12.5.sp, color = InkFaint, modifier = Modifier.padding(start = 4.dp))
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(3) {
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(16.dp)).background(InkFill).alpha(pulse))
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth(0.7f).height(11.dp).clip(RoundedCornerShape(6.dp)).background(InkFill).alpha(pulse))
                }
            }
        }
    }
}

/* ---------------- 无结果 ---------------- */

@Composable
private fun SearchEmpty(q: String, error: String, hotTerms: List<String>, onPick: (String) -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 70.dp, bottom = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier.size(76.dp).glass(CircleShape, CardFill, elevation = 10.dp),
            contentAlignment = Alignment.Center
        ) { PhoneIcon("search", 30.dp, InkDim) }
        Spacer(Modifier.height(18.dp))
        Text("没有找到「$q」", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(
            error.ifEmpty { "请尝试其他关键词" },
            fontSize = 13.sp, color = InkFaint, textAlign = TextAlign.Center, lineHeight = 19.sp
        )
        Spacer(Modifier.height(22.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            hotTerms.take(6).forEach { t -> PillChip(t, false) { onPick(t) } }
        }
    }
}

/* ---------------- 最佳匹配主卡（C 定稿 · 三按钮） ---------------- */

@Composable
private fun BestMatchCard(
    s: PhoneHit,
    played: Boolean,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    onToast: (String) -> Unit
) {
    var fav by remember(s.key) { mutableStateOf(false) }
    var added by remember(s.key) { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(32.dp), CardFillStrong, elevation = 16.dp)
            .padding(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).clickable(onClick = onOpen)
        ) {
            WebPoster(
                url = s.poster, referer = s.posterRef,
                modifier = Modifier.width(112.dp).height(168.dp)
                    .shadow(12.dp, RoundedCornerShape(20.dp), clip = false, ambientColor = Color(0x55181C24), spotColor = Color(0x55181C24)),
                radius = 20.dp, maxWidth = 360
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(Accent).padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PhoneIcon("spark", 11.dp, OnAccent)
                    Spacer(Modifier.width(4.dp))
                    Text("最佳匹配", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = OnAccent, letterSpacing = 0.5.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text(s.title, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis, letterSpacing = (-0.3).sp, lineHeight = 26.sp)
                if (s.en.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    Text(s.en.uppercase(), fontSize = 10.sp, color = InkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis, letterSpacing = 0.4.sp)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    listOf(s.yearText, s.type, s.genre, s.remarks).filter { it.isNotBlank() && it != "—" }.distinct().joinToString(" · "),
                    fontSize = 11.5.sp, color = InkDim, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (s.rating > 0f) {
                        PhoneIcon("starFill", 13.dp, Ink)
                        Spacer(Modifier.width(3.dp))
                        Text(String.format(java.util.Locale.US, "%.1f", s.rating), fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        if (s.variants.size > 1) "${s.region} 等 ${s.variants.size} 个片源" else s.region.ifEmpty { "当前片源" },
                        fontSize = 11.5.sp, color = InkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .background(Accent)
                    .clickable(onClick = onPlay)
                    .padding(horizontal = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.size(38.dp).clip(CircleShape).background(OnAccent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    PhoneIcon("play", 15.dp, OnAccent)
                }
                Spacer(Modifier.width(11.dp))
                Text(
                    if (played) "继续播放" else "立即播放",
                    fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = OnAccent, letterSpacing = 0.6.sp
                )
            }
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .then(if (fav) Modifier.clip(CircleShape).background(Accent) else Modifier.glass(CircleShape, CardFill, elevation = 10.dp))
                    .clickable {
                        fav = !fav
                        onToast(if (fav) "已收藏《${s.title}》" else "已取消收藏")
                    },
                contentAlignment = Alignment.Center
            ) { PhoneIcon(if (fav) "heartFill" else "heart", 21.dp, if (fav) OnAccent else Ink) }
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .then(if (added) Modifier.clip(CircleShape).background(Accent) else Modifier.glass(CircleShape, CardFill, elevation = 10.dp))
                    .clickable {
                        added = !added
                        onToast(if (added) "已加入片单" else "已从片单移除")
                    },
                contentAlignment = Alignment.Center
            ) { PhoneIcon(if (added) "check" else "plus", 21.dp, if (added) OnAccent else Ink) }
        }
    }
}

/* ---------------- 结果页小海报卡 ---------------- */

@Composable
private fun SlimPosterCard(s: PhoneHit, onClick: () -> Unit) {
    /* 圆角只作用在海报上；底部只留片名，避免小字被圆角/行高裁切 */
    Column(Modifier.clickable(onClick = onClick)) {
        Box {
            WebPoster(
                url = s.poster, referer = s.posterRef,
                modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                radius = 16.dp, maxWidth = 420
            )
            if (s.remarks.isNotEmpty() || s.variants.size > 1) {
                Box(
                    modifier = Modifier.padding(7.dp).height(20.dp)
                        .glass(RoundedCornerShape(10.dp), CardFillStrong, elevation = 3.dp).padding(horizontal = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(s.remarks.ifEmpty { "${s.variants.size} 源" }.take(8), fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, color = Ink, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(s.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/* ---------------- 结果页筛选面板（排序 / 类型 / 片源） ---------------- */

@Composable
private fun FilterSheet(
    sort: String,
    type: String,
    source: String,
    types: List<String>,
    sources: List<String>,
    countFor: (String, String, String) -> Int,
    onApply: (String, String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var tSort by remember { mutableStateOf(sort) }
    var tType by remember { mutableStateOf(type) }
    var tSource by remember { mutableStateOf(source) }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color(0x47141620)).clickable(onClick = onDismiss))
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 10.dp, end = 10.dp, bottom = 12.dp)
                .fillMaxWidth()
                .glass(RoundedCornerShape(34.dp), CardFillLoud, elevation = 20.dp)
                .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 18.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).width(38.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(InkGhost))
            Spacer(Modifier.height(12.dp))
            Text("筛选与排序", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
            Spacer(Modifier.height(14.dp))
            Text("排序", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = InkDim)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SORTS.forEach { o -> PillChip(o, tSort == o) { tSort = o } }
            }
            Spacer(Modifier.height(14.dp))
            Text("类型", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = InkDim)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("全部") + types).forEach { o -> PillChip(o, tType == o) { tType = o } }
            }
            Spacer(Modifier.height(14.dp))
            Text("片源", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = InkDim)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf("全部") + sources.take(12)).forEach { o -> PillChip(o, tSource == o) { tSource = o } }
            }
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier.height(52.dp).glass(RoundedCornerShape(26.dp), CardFill, elevation = 6.dp)
                        .clickable { tSort = SORTS[0]; tType = "全部"; tSource = "全部" }
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center
                ) { Text("重置", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ink) }
                Row(
                    modifier = Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(26.dp)).background(Accent)
                        .clickable { onApply(tSort, tType, tSource) },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
                ) {
                    Text("查看 ${countFor(tSort, tType, tSource)} 个结果", fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold, color = OnAccent)
                }
            }
        }
    }
}

/* ---------------- 全屏海报墙（C 定稿） ---------------- */

@Composable
private fun SearchWall(
    hits: List<PhoneHit>,
    sort: String,
    sources: List<String>,
    onClose: () -> Unit,
    onOpenShow: (TvItem) -> Unit,
    onReroll: (String) -> Unit,
    onToast: (String) -> Unit
) {
    var wallSource by remember { mutableStateOf(SOURCE_ALL) }
    var sheetOpen by remember { mutableStateOf(false) }
    val visible = remember(hits, wallSource, sort) {
        sortHits(if (wallSource == SOURCE_ALL) hits else hits.filter { it.hasSource(wallSource) }, sort)
    }
    val srcNames = remember(hits) {
        hits.flatMap { it.sourceNames }.distinct()
    }
    val sortNote = if (sort == "最新年份" || sort == "评分最高" || sort == "片源最多") "$sort · " else ""

    BackHandler {
        if (sheetOpen) sheetOpen = false else onClose()
    }

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val haze = rememberHazeState()
    Box(Modifier.fillMaxSize().background(PhoneBg)) {
        // 海报墙从屏幕最顶（状态栏下方）铺起，向上滚动时从悬浮顶栏玻璃下面穿过
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize().hazeSource(haze),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = statusTop + 62.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "wall-summary") {
                Text(
                    "${sortNote}${visible.size} 部 · ${srcNames.size} 个片源",
                    fontSize = 12.sp, color = InkFaint,
                    modifier = Modifier.padding(start = 2.dp, bottom = 10.dp)
                )
            }
            gridItems(visible, key = { it.key }) { s ->
                Column(Modifier.clickable { onOpenShow(s.playItem) }) {
                    Box {
                        WebPoster(
                            url = s.poster, referer = s.posterRef,
                            modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                            radius = 16.dp, maxWidth = 420
                        )
                        if (s.remarks.isNotEmpty()) {
                            Box(
                                modifier = Modifier.align(Alignment.TopStart).padding(7.dp).height(20.dp)
                                    .glass(RoundedCornerShape(10.dp), CardFillStrong, elevation = 2.dp).padding(horizontal = 7.dp),
                                contentAlignment = Alignment.Center
                            ) { Text(s.remarks.take(8), fontSize = 9.5.sp, fontWeight = FontWeight.ExtraBold, color = Ink, maxLines = 1) }
                        }
                        if (s.variants.size > 1) {
                            Box(
                                modifier = Modifier.align(Alignment.BottomEnd).padding(7.dp).height(22.dp)
                                    .glass(RoundedCornerShape(11.dp), CardFillStrong, elevation = 2.dp).padding(horizontal = 7.dp),
                                contentAlignment = Alignment.Center
                            ) { Text("${s.variants.size} 源", fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, color = Ink, maxLines = 1) }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(s.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }, key = "wall-foot") {
                Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("相关搜索", fontSize = 12.sp, color = InkFaint)
                    Spacer(Modifier.height(10.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        PhoneData.WALL_HINTS.take(4).forEach { t -> PillChip(t, false) { onReroll(t) } }
                    }
                }
            }
        }

        // 悬浮顶栏（只保留返回 + 右上角片源按钮；中间不再重复显示「全部片源」）
        Row(
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = statusTop + 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GlassIconButton("back", 48.dp, 20.dp, onClick = onClose, haze = haze)
            Spacer(Modifier.weight(1f))
            GlassIconButton("layers", 48.dp, 19.dp, onClick = { sheetOpen = true }, haze = haze)
        }

        if (sheetOpen) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().background(Color(0x47141620)).clickable { sheetOpen = false })
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(start = 10.dp, end = 10.dp, bottom = 12.dp)
                        .fillMaxWidth()
                        .glass(RoundedCornerShape(34.dp), CardFillLoud, elevation = 20.dp)
                        .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 20.dp)
                ) {
                    Box(Modifier.align(Alignment.CenterHorizontally).width(38.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(InkGhost))
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("切换片源", fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Ink, modifier = Modifier.weight(1f))
                        Box(Modifier.size(34.dp).clip(CircleShape).clickable { sheetOpen = false }, contentAlignment = Alignment.Center) {
                            PhoneIcon("close", 15.dp, InkDim)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("仅显示所选片源", fontSize = 12.sp, color = InkFaint)
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                        (listOf(SOURCE_ALL) + srcNames).forEach { name ->
                            val on = name == wallSource
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                                    .background(if (on) InkFill else Color.Transparent)
                                    .clickable { wallSource = name; sheetOpen = false }
                                    .padding(horizontal = 14.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(name, fontSize = 14.5.sp, fontWeight = if (on) FontWeight.ExtraBold else FontWeight.Medium, color = Ink, modifier = Modifier.weight(1f), maxLines = 1)
                                Text(
                                    "${if (name == SOURCE_ALL) hits.size else hits.count { it.hasSource(name) }} 部",
                                    fontSize = 12.sp, color = InkFaint
                                )
                                if (on) { Spacer(Modifier.width(8.dp)); PhoneIcon("check", 15.dp, Ink) }
                            }
                        }
                    }
                }
            }
        }
    }
}