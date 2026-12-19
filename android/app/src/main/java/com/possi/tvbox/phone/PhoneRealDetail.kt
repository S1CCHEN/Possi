@file:OptIn(ExperimentalLayoutApi::class)

package com.possi.tvbox.phone

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.lifecycle.Lifecycle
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.possi.tvbox.ui.TvDetail
import com.possi.tvbox.ui.TvItem
import com.possi.tvbox.ui.TvLine
import com.possi.tvbox.ui.parseDetail
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import org.json.JSONObject

/* =====================================================================
   真实片源详情页（接 PhoneEngine 的 detail / play）
   ===================================================================== */

/* 详情页顶部大图查豆瓣 1080 宽原图：片名常带「第X季 / 全X集 / 国语」等后缀，去掉后再试；最后再试英文名 */
private suspend fun lookupHiResHero(title: String, year: String, original: String): String? =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val s = title.trim()
        val noParen = s.replace(Regex("[（(【\\[].*?[）)】\\]]"), " ").replace(Regex("\\s+"), " ").trim()
        val noTag = noParen.replace(
            Regex("(第[一二三四五六七八九十百0-9]+[季部]|全[0-9]+集|国语|粤语|中字|中文字幕|高清|蓝光|4K|HD|TC|TS)$", RegexOption.IGNORE_CASE),
            ""
        ).trim()
        val queries = linkedSetOf<String>()
        for (c in listOf(s, noParen, noTag, original.trim())) {
            if (c.isNotEmpty() && c != "未命名" && queries.add(c)) { /* 去重后依次查 */ }
        }
        for (q in queries) {
            val r = runCatching { com.possi.tvbox.NetImages.doubanPoster(q, year, "l") }.getOrNull()
            if (!r.isNullOrEmpty()) return@withContext r
        }
        null
    }

@Composable
internal fun RealDetailScreen(
    item: TvItem,
    autoPlay: Boolean = false,
    onBack: () -> Unit,
    onToast: (String) -> Unit,
    onSearchFallback: (String) -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var detail by remember(item.id) { mutableStateOf<TvDetail?>(null) }
    var detailJson by remember(item.id) { mutableStateOf("") }
    var loading by remember(item.id) { mutableStateOf(true) }
    var error by remember(item.id) { mutableStateOf("") }
    var searchFallback by remember(item.id) { mutableStateOf("") }
    var reload by remember(item.id) { mutableIntStateOf(0) }
    var lineIdx by remember(item.id) { mutableIntStateOf(0) }
    var epIdx by remember(item.id) { mutableIntStateOf(0) }
    var gridOpen by remember(item.id) { mutableStateOf(false) }
    var resolving by remember(item.id) { mutableStateOf(false) }
    var autoPlayed by remember(item.id) { mutableStateOf(false) }
    var descOpen by remember(item.id) { mutableStateOf(false) }

    /* 详情页顶部全幅背景要高清：片源站自带海报普遍只有 220~270 宽，铺满 1080 宽屏必糊。
       豆瓣搜片名拿 l_ratio_poster（1080 宽，32 位色原图）替换背景；拿不到再退回片源海报（豆瓣地址会升档）。 */
    var heroPic by remember(item.id) { mutableStateOf(com.possi.tvbox.doubanUpgrade(item.pic, "l")) }
    var heroRef by remember(item.id) { mutableStateOf(item.picRef) }
    var heroFound by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id) {
        val found = lookupHiResHero(item.title, item.year, item.original)
        if (!found.isNullOrEmpty()) {
            heroPic = found
            heroRef = "https://movie.douban.com/"
            heroFound = true
        }
    }
    /* 进页时那条可能没有英文名/正式片名，详情回来后用更完整的字段再查一次 */
    LaunchedEffect(detail?.item?.title, detail?.item?.original, detail?.item?.year) {
        if (heroFound) return@LaunchedEffect
        val d = detail?.item ?: return@LaunchedEffect
        val found = lookupHiResHero(d.title, d.year.ifEmpty { item.year }, d.original.ifEmpty { item.original })
        if (!found.isNullOrEmpty()) {
            heroPic = found
            heroRef = "https://movie.douban.com/"
            heroFound = true
        }
    }

    LaunchedEffect(item.id, reload) {
        loading = true; error = ""; searchFallback = ""; detail = null
        val res = PhoneEngine.await("detail", JSONObject().put("id", item.id))
        loading = false
        if (res == null || !res.optBoolean("ok")) {
            /* 详情取不到时不再卡在错误页：自动按片名搜索 */
            val q = item.title.trim()
            if (q.isNotEmpty() && q != "未命名") {
                onToast("未获取到详情，已按片名搜索《$q》")
                onSearchFallback(q)
            } else {
                error = "详情加载失败"
            }
            return@LaunchedEffect
        }
        val fallback = res.optString("searchTitle")
        val o = res.optJSONObject("item")
        if (o == null) {
            val q = fallback.ifEmpty { item.title }.trim()
            if (q.isNotEmpty() && q != "未命名") {
                onToast("未获取到详情，已按片名搜索《$q》")
                onSearchFallback(q)
            } else error = "详情数据为空"
            return@LaunchedEffect
        }
        val raw = parseDetail(o)
        /* 只保留原质量线路，蜘蛛的「智 / 智能」转码线路不展示；谐音来源名统一映射真实网盘 */
        val d = raw.copy(lines = PhoneLines.filterLines(raw.lines))
        if (d.lines.none { it.eps.isNotEmpty() }) {
            val q = fallback.ifEmpty { item.title }.trim()
            if (q.isNotEmpty() && q != "未命名") {
                onToast("当前片源无《$q》播放线路，已按片名搜索")
                onSearchFallback(q)
            } else {
                error = "当前片源无可播线路"
            }
            return@LaunchedEffect
        }
        detailJson = o.toString()
        detail = d
        lineIdx = 0; epIdx = 0
    }

    fun goodTitle(t: String): String = t.trim().takeIf { it.isNotEmpty() && it != "未命名" } ?: item.title
    fun goodPic(t: String): String = t.trim().takeIf { it.isNotEmpty() && it != item.base } ?: item.pic

    fun startPlay(wantEp: Int = epIdx, wantLine: Int = lineIdx) {
        val d = detail ?: return
        val line = d.lines.getOrNull(wantLine) ?: return
        val ep = line.eps.getOrNull(wantEp) ?: return
        if (resolving) return
        resolving = true
        scope.launch {
            val args = JSONObject()
                .put("id", item.id)
                .put("from", ep.from)
                .put("playId", ep.url)
                .put("name", ep.name)
                .put("header", ep.header)
            val res = PhoneEngine.await("play", args)
            resolving = false
            if (res == null || !res.optBoolean("ok")) {
                onToast(res?.optString("error")?.ifEmpty { null } ?: "获取播放地址失败")
                return@launch
            }
            val url = res.optString("url")
            if (url.isEmpty()) { onToast("当前线路无播放地址"); return@launch }
            val launchPlay = {
                PhonePlayerActivity.startReal(
                    ctx,
                    detailJson = detailJson,
                    title = goodTitle(d.item.title),
                    poster = heroPic.ifEmpty { goodPic(d.item.pic) },
                    posterRef = heroRef.ifEmpty { d.item.picRef.ifEmpty { item.picRef } },
                    lineIdx = wantLine,
                    epIdx = wantEp,
                    url = url,
                    header = res.optString("header"),
                    format = res.optString("format")
                )
            }
            /* 网盘扫码确认后返回：结果可能在 Possi 还在后台时回来，此时直接起播放会被系统拦，
               先挂起，等 Activity 回到前台（onResume）再拉起播放页 */
            val owner = ctx as? androidx.lifecycle.LifecycleOwner
            if (owner == null || owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                launchPlay()
            } else {
                PhonePendingPlay.set(launchPlay)
            }
        }
    }

    // 从搜索「立即播放」进来：详情就绪后直接起播
    LaunchedEffect(detail, autoPlay) {
        if (autoPlay && !autoPlayed && detail != null) {
            autoPlayed = true
            startPlay(0, 0)
        }
    }

    BackHandler {
        if (gridOpen) gridOpen = false else onBack()
    }

    val scroll = rememberScrollState()
    val haze = rememberHazeState()
    val scrolled by remember { derivedStateOf { scroll.value > 260 } }

    Box(Modifier.fillMaxSize().background(PhoneBg)) {
        when {
            loading -> {
                RealDetailLoading(item, heroPic, heroRef, onBack)
            }
            detail == null -> {
                RealDetailError(
                    title = item.title, error = error, searchFallback = searchFallback,
                    onBack = onBack, onRetry = { reload++ },
                    onSearch = { q -> onSearchFallback(q) }
                )
            }
            else -> {
                val d = detail!!
                val line: TvLine = d.lines.getOrNull(lineIdx) ?: d.lines.first()
                val eps = line.eps
                val curEp = epIdx.coerceIn(0, (eps.size - 1).coerceAtLeast(0))
                val isSeries = eps.size > 1
                val rating = parseRating(d.item.rating.ifEmpty { item.rating })
                val desc = d.item.desc.ifEmpty { item.desc }.trim()
                val dir = d.director.trim().ifEmpty { "" }
                val actors = d.actors.trim()
                val region = d.area.trim().ifEmpty { "" }
                val year = d.item.year.ifEmpty { item.year }
                val type = d.item.type.ifEmpty { item.genre }.ifEmpty { item.type }
                val genre = d.item.genre.ifEmpty { item.genre }
                val original = d.item.original.ifEmpty { item.original }

                Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    Column(Modifier.fillMaxWidth().hazeSource(haze)) {
                        // ---------- 全幅海报（保持 0.70 比例不动） ----------
                        Box(Modifier.fillMaxWidth().aspectRatio(0.70f)) {
                            WebPoster(
                                url = heroPic.ifEmpty { goodPic(d.item.pic) },
                                referer = heroRef.ifEmpty { d.item.picRef.ifEmpty { item.picRef } },
                                modifier = Modifier.fillMaxSize(), radius = 0.dp, maxWidth = 0, hiRes = true
                            )
                            // 文字区压暗：顶部给状态栏/返回键留底，越往下越暗保证白字可读
                            Box(
                                Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(
                                        0.00f to Color(0x66000000), 0.28f to Color(0x14000000),
                                        0.52f to Color(0x3D000000), 0.80f to Color(0x99000000),
                                        1.00f to Color(0x99000000)
                                    )
                                )
                            )
                            /* 底部融入页面底色：最下方缓动渐隐到 PhoneBg 实色，和下方圆角面板无缝衔接（渐隐带压在最底部，给文字下移留出暗场）
                               终点提前到 0.95：面板上提 30dp 后其圆角位于 0.943 处，渐隐到这里已是 PhoneBg 实色，圆角处不会露出海报 */
                            Box(
                                Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(
                                        0.00f to Color.Transparent, 0.86f to Color.Transparent,
                                        0.905f to PhoneBg.copy(alpha = 0.42f),
                                        0.935f to PhoneBg.copy(alpha = 0.85f),
                                        0.95f to PhoneBg, 1.00f to PhoneBg
                                    )
                                )
                            )
                            Column(
                                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                    .padding(start = 20.dp, end = 20.dp, bottom = 56.dp)
                            ) {
                                Text(
                                    d.item.title.let(::goodTitle), fontSize = 32.sp, fontWeight = FontWeight.ExtraBold,
                                    color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 36.sp
                                )
                                if (original.isNotEmpty()) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(original.uppercase(), fontSize = 11.sp, color = Color(0xBFFFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis, letterSpacing = 0.6.sp)
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (rating > 0f) {
                                        PhoneIcon("starFill", 14.dp, Color.White)
                                        Spacer(Modifier.width(4.dp))
                                        Text(String.format(java.util.Locale.US, "%.1f", rating), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                                        MetaSep(color = Color(0xBFFFFFFF))
                                    }
                                    val meta = listOf(year, type, genre).filter { it.isNotBlank() }.distinct()
                                    meta.forEachIndexed { i, s ->
                                        if (i > 0) MetaSep(color = Color(0xBFFFFFFF))
                                        Text(s, fontSize = 12.sp, color = Color(0xE6FFFFFF), fontWeight = FontWeight.Medium, maxLines = 1)
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    val tags = buildList {
                                        if (d.item.remarks.isNotEmpty()) add(d.item.remarks)
                                        if (d.item.siteName.isNotEmpty()) add(d.item.siteName)
                                        if (isSeries) add("全 ${eps.size} 集")
                                    }
                                    tags.forEach { t ->
                                        Box(
                                            modifier = Modifier.height(26.dp).glass(RoundedCornerShape(13.dp), Color(0x59FFFFFF), elevation = 0.dp)
                                                .padding(horizontal = 10.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(t, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }

                        // ---------- 浅色面板 ----------
                        /* 海报尺寸与文字位置完全不动：仅把面板内容（立即播放及以下）整体上提 30dp，
                           叠进海报底部原本空着的暗场渐隐带里；bottom 相应减小，滚动末尾留白不变 */
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(top = 0.dp)
                                .offset(y = (-30).dp)
                                .clip(RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp))
                                .background(PhoneBg)
                                .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 10.dp)
                        ) {
                            // 黑色播放大胶囊
                            Row(
                                modifier = Modifier.fillMaxWidth().height(66.dp)
                                    .clip(RoundedCornerShape(33.dp)).background(Accent)
                                    .clickable { startPlay(curEp, lineIdx) }
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(Modifier.size(50.dp).clip(CircleShape).background(OnAccent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                    PhoneIcon("play", 20.dp, OnAccent)
                                }
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        if (isSeries) "立即播放 · 第 ${curEp + 1} 集" else "立即播放",
                                        fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = OnAccent, maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        if (isSeries) "${PhoneLines.displayName(line.from, lineIdx)} · 共 ${eps.size} 集"
                                        else "${d.item.siteName.ifEmpty { "当前片源" }} · 正片",
                                        fontSize = 11.sp, color = OnAccent.copy(alpha = 0.72f), maxLines = 1,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                                PhoneIcon("chev", 18.dp, OnAccent.copy(alpha = 0.6f))
                            }

                            if (isSeries) {
                                Spacer(Modifier.height(20.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("选集", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                                    Spacer(Modifier.width(8.dp))
                                    Text("${eps.size} 集", fontSize = 12.sp, color = InkFaint, modifier = Modifier.weight(1f))
                                    Row(
                                        modifier = Modifier.height(34.dp).glass(RoundedCornerShape(17.dp), CardFill, elevation = 2.dp)
                                            .clickable { gridOpen = true }.padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("全部", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Ink)
                                        Spacer(Modifier.width(5.dp))
                                        PhoneIcon("grid", 13.dp, Ink)
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    itemsIndexed(eps) { i, ep ->
                                        val on = i == curEp
                                        Box(
                                            modifier = Modifier.height(44.dp).width(58.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(if (on) Accent else CardFill)
                                                .clickable { epIdx = i; onToast("已选第 ${i + 1} 集") },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                "%02d".format(i + 1), fontSize = 13.5.sp,
                                                fontWeight = if (on) FontWeight.ExtraBold else FontWeight.SemiBold,
                                                color = if (on) OnAccent else Ink
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(20.dp))
                            Text("播放线路", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                            Spacer(Modifier.height(10.dp))
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                itemsIndexed(d.lines) { i, ln ->
                                    val on = i == lineIdx
                                    val brand = PhoneLines.brand(ln.from)
                                    val label = PhoneLines.displayName(ln.from, i)
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(68.dp)) {
                                        Box(
                                            modifier = Modifier.size(52.dp)
                                                .glass(CircleShape, if (on) Accent else CardFill, elevation = 4.dp,
                                                    border = if (on) Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)) else PhoneGlassBorder)
                                                .clickable { lineIdx = i; epIdx = 0; onToast("已切换线路：$label") },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (brand != null) {
                                                /* 真实网盘图标（assets/netdisk/<key>.jpg）替换文字徽标 */
                                                NetdiskBadge(brand.key, 40.dp)
                                            } else {
                                                Text(
                                                    lineBadge(ln.from, i), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold,
                                                    color = if (on) OnAccent else Ink, maxLines = 1
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(5.dp))
                                        Text(
                                            label, fontSize = 10.5.sp, color = if (on) Ink else InkFaint,
                                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }

                            // 简介
                            Spacer(Modifier.height(22.dp))
                            Text("简介", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                            Spacer(Modifier.height(8.dp))
                            if (desc.isEmpty()) {
                                Text("暂无简介", fontSize = 13.sp, color = InkFaint)
                            } else {
                                Text(
                                    desc, fontSize = 13.5.sp, color = InkDim, lineHeight = 21.sp,
                                    maxLines = if (descOpen) 40 else 4, overflow = TextOverflow.Ellipsis
                                )
                                if (desc.length > 80) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        if (descOpen) "收起" else "展开全部",
                                        fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Ink,
                                        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { descOpen = !descOpen }.padding(vertical = 2.dp, horizontal = 2.dp)
                                    )
                                }
                            }

                            // 资料
                            val info = buildList {
                                if (directorLine(dir).isNotEmpty()) add("导演" to directorLine(dir))
                                if (actors.isNotEmpty()) add("主演" to actors)
                                if (region.isNotEmpty()) add("地区" to region)
                                if (year.isNotEmpty()) add("年份" to year)
                                if (d.duration.isNotEmpty()) add("片长" to d.duration)
                                if (d.item.siteName.ifEmpty { item.siteName }.isNotEmpty()) add("片源" to d.item.siteName.ifEmpty { item.siteName })
                            }
                            if (info.isNotEmpty()) {
                                Spacer(Modifier.height(22.dp))
                                Text("资料", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                                Spacer(Modifier.height(10.dp))
                                Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(22.dp), CardFill, elevation = 2.dp).padding(horizontal = 14.dp, vertical = 4.dp)) {
                                    info.forEachIndexed { i, (k, v) ->
                                        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
                                            Text(k, fontSize = 12.5.sp, color = InkFaint, modifier = Modifier.width(46.dp))
                                            Text(v, fontSize = 13.sp, color = Ink, modifier = Modifier.weight(1f), lineHeight = 19.sp)
                                        }
                                        if (i != info.lastIndex) Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
                                    }
                                }
                            }

                            // 演职员
                            val cast = remember(d.director, d.actors) { parseCast(d.director, d.actors) }
                            if (cast.isNotEmpty()) {
                                Spacer(Modifier.height(22.dp))
                                Text("演职员", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                                Spacer(Modifier.height(10.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    itemsIndexed(cast) { _, p ->
                                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(62.dp)) {
                                            Box(Modifier.size(46.dp).clip(CircleShape).background(InkFill), contentAlignment = Alignment.Center) {
                                                Text(p.first.take(1), fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                                            }
                                            Spacer(Modifier.height(5.dp))
                                            Text(p.first, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(p.second, fontSize = 9.5.sp, color = InkFaint, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // ---------- 顶部浮层 ----------
                Row(
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.size(52.dp).glass(CircleShape, if (scrolled) CardFill else Color(0x3D000000), elevation = 8.dp,
                            border = if (scrolled) PhoneGlassBorder else Brush.linearGradient(listOf(Color(0x3DFFFFFF), Color(0x1FFFFFFF))), haze = haze)
                            .clickable(onClick = onBack),
                        contentAlignment = Alignment.Center
                    ) { PhoneIcon("back", 21.dp, if (scrolled) Ink else Color.White) }
                    if (scrolled) {
                        Spacer(Modifier.width(10.dp))
                        Box(
                            modifier = Modifier.height(44.dp).glass(RoundedCornerShape(22.dp), CardFill, elevation = 8.dp, haze = haze)
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(d.item.title.let(::goodTitle), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                // ---------- 滚动后底部浮岛 ----------
                if (scrolled) {
                    Row(
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (isSeries) {
                            Box(
                                modifier = Modifier.size(52.dp).glass(CircleShape, CardFill, elevation = 10.dp, haze = haze)
                                    .clickable { gridOpen = true },
                                contentAlignment = Alignment.Center
                            ) { PhoneIcon("list", 21.dp, Ink) }
                        }
                        Row(
                            modifier = Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(26.dp)).background(Accent)
                                .clickable { startPlay(curEp, lineIdx) }.padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(38.dp).clip(CircleShape).background(OnAccent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                PhoneIcon("play", 15.dp, OnAccent)
                            }
                            Spacer(Modifier.width(11.dp))
                            Text(
                                if (isSeries) "立即播放 · 第 ${curEp + 1} 集" else "立即播放",
                                fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold, color = OnAccent
                            )
                        }
                    }
                }

                // 取播放地址遮罩
                if (resolving) {
                    Box(Modifier.fillMaxSize().background(Color(0x66141620)), contentAlignment = Alignment.Center) {
                        Row(
                            modifier = Modifier.height(46.dp).glass(RoundedCornerShape(23.dp), CardFillLoud, elevation = 16.dp).padding(horizontal = 20.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("正在解析播放地址…", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink)
                        }
                    }
                }

                // ---------- 全屏选集网格 ----------
                if (gridOpen && isSeries) {
                    Box(Modifier.fillMaxSize().background(PhoneBg)) {
                        Column(Modifier.fillMaxSize().statusBarsPadding().padding(top = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                                GlassIconButton("back", 48.dp, 20.dp, onClick = { gridOpen = false })
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("选集", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                                    Text("${PhoneLines.displayName(line.from, lineIdx)} · 共 ${eps.size} 集", fontSize = 12.sp, color = InkFaint, maxLines = 1)
                                }
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(5),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 40.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                itemsIndexed(eps) { i, _ ->
                                    val on = i == curEp
                                    Box(
                                        modifier = Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(14.dp))
                                            .background(if (on) Accent else CardFill)
                                            .clickable {
                                                epIdx = i; gridOpen = false; onToast("已选第 ${i + 1} 集")
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "%02d".format(i + 1), fontSize = 14.sp,
                                            fontWeight = if (on) FontWeight.ExtraBold else FontWeight.SemiBold,
                                            color = if (on) OnAccent else Ink
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun lineBadge(from: String, idx: Int): String {
    val f = from.trim()
    if (f.isEmpty()) return "L${idx + 1}"
    val m = Regex("(\\d+)").find(f)
    if (m != null) return "L${m.groupValues[1]}"
    return f.take(2)
}

private fun directorLine(d: String): String = d.trim()

private fun parseCast(director: String, actors: String): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    fun split(s: String): List<String> = s.split('/', '、', ',', '，').map { it.trim() }.filter { it.isNotEmpty() && it != "未知" }
    split(director).take(2).forEach { out.add(it to "导演") }
    split(actors).take(12).forEach { out.add(it to "演员") }
    return out.distinctBy { it.first }.take(16)
}

@Composable
private fun RealDetailLoading(item: TvItem, pic: String, picRef: String, onBack: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xFF14161B))) {
        WebPoster(pic.ifEmpty { item.pic }, picRef.ifEmpty { item.picRef }, Modifier.fillMaxSize(), radius = 0.dp, maxWidth = 0, hiRes = true)
        Box(Modifier.fillMaxSize().background(Color(0xB3000000)))
        Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 16.dp, top = 8.dp)) {
            Box(
                modifier = Modifier.size(52.dp).glass(CircleShape, Color(0x3D000000), elevation = 6.dp,
                    border = Brush.linearGradient(listOf(Color(0x3DFFFFFF), Color(0x1FFFFFFF))))
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) { PhoneIcon("back", 21.dp, Color.White) }
        }
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(item.title, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, maxLines = 2, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Box(Modifier.height(38.dp).glass(RoundedCornerShape(19.dp), Color(0x33FFFFFF), elevation = 0.dp).padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                Text("正在载入…", fontSize = 13.sp, color = Color.White)
            }
        }
    }
}

@Composable
private fun RealDetailError(
    title: String, error: String, searchFallback: String,
    onBack: () -> Unit, onRetry: () -> Unit, onSearch: (String) -> Unit
) {
    Box(Modifier.fillMaxSize().background(PhoneBg)) {
        Box(Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 16.dp, top = 8.dp)) {
            GlassIconButton("back", 52.dp, 21.dp, onClick = onBack)
        }
        Column(Modifier.align(Alignment.Center).padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(72.dp).glass(CircleShape, CardFill, elevation = 6.dp), contentAlignment = Alignment.Center) {
                PhoneIcon("film", 28.dp, InkDim)
            }
            Spacer(Modifier.height(16.dp))
            Text(title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Ink, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            Text(error.ifEmpty { "详情加载失败" }, fontSize = 13.sp, color = InkFaint, textAlign = TextAlign.Center, lineHeight = 19.sp)
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.height(46.dp).glass(RoundedCornerShape(23.dp), CardFill, elevation = 4.dp).clickable(onClick = onRetry).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                    Text("重试", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink)
                }
                if (searchFallback.isNotEmpty()) {
                    Box(Modifier.height(46.dp).clip(RoundedCornerShape(23.dp)).background(Accent).clickable { onSearch(searchFallback) }.padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                        Text("按片名搜索", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = OnAccent)
                    }
                }
            }
        }
    }
}