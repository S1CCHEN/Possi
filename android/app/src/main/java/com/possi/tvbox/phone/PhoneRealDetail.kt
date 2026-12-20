@file:OptIn(ExperimentalLayoutApi::class)

package com.possi.tvbox.phone

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.lifecycle.Lifecycle
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import com.possi.tvbox.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.possi.tvbox.ui.TvDetail
import com.possi.tvbox.ui.TvItem
import com.possi.tvbox.ui.TvLine
import com.possi.tvbox.ui.parseDetail
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    resume: HistoryEntry? = null,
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
    /* 片源不返回评分：详情就绪后按片名+年份查豆瓣补一个评分（查不到就不显示） */
    var dbRate by remember(item.id) { mutableStateOf("") }
    /* 继续播放（右下角断点卡片）：起播时跳到上次看到的位置，匹配上次看的版本线路与集数 */
    var resumePosMs by remember(item.id) { mutableLongStateOf(0L) }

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

    LaunchedEffect(detail?.item?.title, detail?.item?.year) {
        val d = detail?.item ?: return@LaunchedEffect
        val local = parseRating(d.rating.ifEmpty { item.rating })
        if (local > 0f || dbRate.isNotEmpty()) return@LaunchedEffect
        val t = d.title.ifEmpty { item.title }
        val y = d.year.ifEmpty { item.year }
        val meta = withContext(Dispatchers.IO) {
            runCatching { com.possi.tvbox.NetImages.doubanMeta(t, y) }.getOrNull()
        }
        val r = meta?.optString("rate")?.trim().orEmpty()
        if (r.isNotEmpty() && r != "0" && r != "0.0") dbRate = r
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
        /* 原画 + 智能线路都保留（同一网盘在票根里分成「原画 / 智能」两张）；谐音来源名统一映射真实网盘 */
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
        lineIdx = 0; epIdx = 0; resumePosMs = 0L
        /* 断点续播：按上次记录的版本名找回线路，按「看到第 N 集」找回真实集号 */
        val r = resume
        if (r != null) {
            val li = d.lines.indices.firstOrNull {
                PhoneEpisodes.lineVersionName(d.lines[it].from, it) == r.lineLabel
            } ?: 0
            val targetLine = d.lines.getOrNull(li)
            val wantNum = Regex("(\\d+)").find(r.epLabel)?.groupValues?.getOrNull(1)?.toIntOrNull()
            var ei = 0
            if (targetLine != null && wantNum != null) {
                val an = PhoneEpisodes.analyze(targetLine)
                ei = an.slots.firstOrNull { it.num == wantNum }?.epsIdx ?: 0
            }
            if (targetLine != null && ei >= targetLine.eps.size) ei = 0
            lineIdx = li; epIdx = ei
            resumePosMs = r.posMs.coerceAtLeast(0L)
        }
    }

    fun goodTitle(t: String): String = t.trim().takeIf { it.isNotEmpty() && it != "未命名" } ?: item.title
    fun goodPic(t: String): String = t.trim().takeIf { it.isNotEmpty() && it != item.base } ?: item.pic

    fun startPlay(wantEp: Int = epIdx, wantLine: Int = lineIdx, startPosMs: Long = 0L) {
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
            /* 网盘扫码/跳 App 授权可能要等用户在网盘 App 里点确认，超时放宽到 3 分钟 */
            val res = PhoneEngine.await("play", args, 180_000L)
            resolving = false
            if (res == null || !res.optBoolean("ok")) {
                onToast(res?.optString("error")?.ifEmpty { null } ?: "获取播放地址失败")
                return@launch
            }
            val url = res.optString("url")
            if (url.isEmpty()) { onToast("当前线路无播放地址"); return@launch }
            val playHist = PhoneEpisodes.analyze(line)
            val launchPlay = {
                /* 本地播放历史：记下片名 / 看到第几集 / 版本（对齐剧集真实集号） */
                runCatching {
                    val histA = playHist
                    val epNum = histA.slots.firstOrNull { it.epsIdx == wantEp }?.num
                    val epLabel = when {
                        epNum != null -> "看到第 $epNum 集"
                        else -> {
                            val vt = PhoneEpisodes.versionInfo(ep.name, PhoneEpisodes.parseSizeMb(ep.name)).title
                            if (vt == "正片") "" else vt
                        }
                    }
                    PhoneHistory.record(
                        ctx, item, epLabel, PhoneEpisodes.lineVersionName(line.from, wantLine),
                        posterOverride = heroPic.ifEmpty { goodPic(d.item.pic) }
                    )
                }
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
                    format = res.optString("format"),
                    danmaku = res.optString("danmaku"),
                    startPosMs = startPosMs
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

    // 从搜索「立即播放」/ 右下角继续播放卡片进来：详情就绪后直接起播（续播带上次位置）
    LaunchedEffect(detail, autoPlay, resume) {
        if ((autoPlay || resume != null) && !autoPlayed && detail != null) {
            autoPlayed = true
            startPlay(epIdx, lineIdx, resumePosMs)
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
                /* 剧集 / 多制式电影 / 单片：按真实文件名解析（集号、体积、清晰度、版本规格） */
                val lineAnalyses = remember(d.lines) { d.lines.map { PhoneEpisodes.analyze(it) } }
                val analysis = lineAnalyses.getOrElse(lineIdx) { lineAnalyses.firstOrNull() ?: PhoneEpisodes.analyze(line) }
                val isSeries = analysis.isSeries
                /* 播放线路按网盘品牌合并：多条线路都叫「夸克」时顶部只显示一个「夸克」圆钮，
                   同一网盘的多个文件/版本在下方「版本」票根里分开显示（夸克原1 / 夸克原2）；不同网盘仍各占一个圆钮 */
                val brandGroups = remember(d.lines) {
                    val map = LinkedHashMap<String, MutableList<Int>>()
                    d.lines.forEachIndexed { i, ln ->
                        val key = PhoneLines.displayName(ln.from, i)
                        map.getOrPut(key) { mutableListOf() }.add(i)
                    }
                    map.values.map { it.toList() }
                }
                val selectedGroup = brandGroups.firstOrNull { lineIdx in it } ?: brandGroups.firstOrNull() ?: listOf(0)
                /* 票根标题：网盘名（夸克 / UC / 阿里 …）+ 播放形态小胶囊（原画 = 网盘原始文件直链；智能 = 源站转码流，按网速自适应清晰度）；
                   同一网盘同一形态有多条线路时网盘名后编号（夸克 1 / 夸克 2），认不出网盘的写「线路 N」、不带胶囊 */
                val versionHeads: List<Pair<String, String>> = remember(d.lines) {
                    val brandName = d.lines.mapIndexed { i, ln -> if (PhoneLines.brand(ln.from) != null) PhoneLines.displayName(ln.from, i) else "" }
                    val mode = d.lines.map { ln -> if (PhoneLines.brand(ln.from) != null) PhoneLines.playMode(ln.from) else "" }
                    val total = HashMap<String, Int>()
                    for (i in d.lines.indices) {
                        val k = brandName[i] + "|" + mode[i]
                        total[k] = (total[k] ?: 0) + 1
                    }
                    val seen = HashMap<String, Int>()
                    d.lines.indices.map { i ->
                        if (brandName[i].isEmpty()) {
                            "线路 ${i + 1}" to ""
                        } else {
                            val k = brandName[i] + "|" + mode[i]
                            val nm = if ((total[k] ?: 0) > 1) {
                                val n = (seen[k] ?: 0) + 1; seen[k] = n
                                "${brandName[i]} $n"
                            } else brandName[i]
                            nm to mode[i]
                        }
                    }
                }
                /* 电影：把当前网盘分组下所有线路的全部文件摊平成版本票根（同网盘多线路、单线路多制式文件都列全；
                   以前只在「分组全是单文件」或「当前线路本身多文件」时才出票根，一条多文件 + 一条单文件混在一起就整块不显示） */
                val movieVersions: List<Pair<Int, Int>> = if (isSeries) emptyList() else selectedGroup.flatMap { li ->
                    if (lineAnalyses.getOrNull(li)?.kind == LineKind.SERIES) emptyList()
                    else d.lines.getOrNull(li)?.eps?.indices?.map { ei -> li to ei } ?: emptyList()
                }
                /* 电影：只要当前网盘分组里有资源就出「版本」票根，哪怕只有 1 个也显示（不少网盘只给单文件）；
                   超过 1 个时同网盘多线路 / 单线路多制式文件全部摊平列出来供点选切换 */
                val isVersions = !isSeries && movieVersions.isNotEmpty()
                val curSlot = if (isSeries) analysis.slotAt(curEp) else null
                val curNum: Int? = curSlot?.num
                val curEpText = if (isSeries) "第 ${curNum ?: (curEp + 1)} 集" else ""
                val curVer = if (!isSeries && eps.isNotEmpty()) {
                    val e = eps[curEp]
                    PhoneEpisodes.versionInfo(e.name, PhoneEpisodes.parseSizeMb(e.name))
                } else null
                val lineName = PhoneEpisodes.lineVersionName(line.from, lineIdx)
                val hostName = PhoneEpisodes.hostLabel(line.from, lineIdx)
                val playTitle = "立即播放"
                val rating = parseRating(d.item.rating.ifEmpty { item.rating })
                val ratingText = if (rating > 0f) String.format(java.util.Locale.US, "%.1f", rating) else dbRate
                val desc = cleanDesc(
                    d.item.desc.ifEmpty { item.desc },
                    listOf(d.item.siteName, item.siteName, lineName)
                )
                val region = d.area.trim().ifEmpty { "" }
                val year = d.item.year.ifEmpty { item.year }
                val type = d.item.type.ifEmpty { item.genre }.ifEmpty { item.type }
                val genre = d.item.genre.ifEmpty { item.genre }
                val original = d.item.original.ifEmpty { item.original }
                /* 选集分段：每 50 集一段，按集号对齐（1–50 / 51–100 …），默认落在当前集所在段 */
                val segBlocks = remember(analysis) { if (isSeries) buildSegBlocks(analysis.minNum, analysis.maxNum) else emptyList() }
                var selSeg by remember(item.id, lineIdx) { mutableIntStateOf(Int.MIN_VALUE) }
                val curSegStart = segBlocks.lastOrNull { (curNum ?: analysis.minNum) in it.first..it.last }?.first
                    ?: segBlocks.firstOrNull()?.first ?: 0
                val activeSeg = if (segBlocks.any { it.first == selSeg }) selSeg else curSegStart
                /* 顶部大图不再固定 0.70 裁切：按海报真实宽高比撑开高度（Fit 完整显示），比例太宽的风景图保底 340dp 深色底 */
                var heroRatio by remember(item.id) { mutableFloatStateOf(0.70f) }

                Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    Column(Modifier.fillMaxWidth().glassSource(haze)) {
                        // ---------- 全幅海报（按真实比例完整展示，不裁切） ----------
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val ratio = heroRatio.coerceIn(0.42f, 2.4f)
                            val heroHeight = maxOf(maxWidth / ratio, 340.dp)
                            Box(Modifier.fillMaxWidth().height(heroHeight).background(Color(0xFF101114))) {
                            WebPoster(
                                url = heroPic.ifEmpty { goodPic(d.item.pic) },
                                referer = heroRef.ifEmpty { d.item.picRef.ifEmpty { item.picRef } },
                                modifier = Modifier.fillMaxSize(), radius = 0.dp, maxWidth = 0, hiRes = true,
                                contentScale = ContentScale.Fit, bg = Color(0xFF101114),
                                onImageSize = { w, h -> if (w > 0 && h > 0) heroRatio = w.toFloat() / h.toFloat() }
                            )
                            // 文字区压暗：只在标题/标签背后压暗，越接近海报底部越收掉，避免整条底边发黑导致与浅色面板接缝生硬
                            Box(
                                Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(
                                        0.00f to Color(0x66000000), 0.28f to Color(0x14000000),
                                        0.52f to Color(0x2E000000), 0.76f to Color(0x7A000000),
                                        0.88f to Color(0x5C000000), 1.00f to Color(0x1F000000)
                                    )
                                )
                            )
                            /* 海报底部 → 浅色面板的柔和过渡：只占最下面约 24dp，多点缓动（透明 → PhoneBg），
                               既把硬接缝化成雾化过渡，又尽量少遮挡海报底部；面板上沿圆角两侧也被 PhoneBg 盖平，不露月牙边 */
                            Box(
                                Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(
                                        0.000f to Color.Transparent,
                                        0.898f to Color.Transparent,
                                        0.912f to PhoneBg.copy(alpha = 0.12f),
                                        0.925f to PhoneBg.copy(alpha = 0.42f),
                                        0.936f to PhoneBg.copy(alpha = 0.76f),
                                        0.943f to PhoneBg,
                                        1.000f to PhoneBg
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
                                    if (ratingText.isNotEmpty()) {
                                        PhoneIcon("starFill", 15.dp, Color(0xFFFFC83D))
                                        Spacer(Modifier.width(4.dp))
                                        Text(ratingText, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFFFFD24A))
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
                                    val statusText = when {
                                        isSeries && (d.item.remarks.contains("完结") || d.item.remarks.contains("全集")) -> "已完结"
                                        isSeries -> "更新至第 ${analysis.maxNum} 集"
                                        else -> ""
                                    }
                                    val tags = buildList {
                                        if (isSeries) {
                                            if (statusText.isNotEmpty()) add(statusText)
                                        } else if (d.item.remarks.isNotEmpty()) {
                                            add(prettyRemark(d.item.remarks))
                                        }
                                        if (d.item.siteName.isNotEmpty()) add(d.item.siteName)
                                        if (isVersions && movieVersions.size > 1) add("${movieVersions.size} 个版本")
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
                            Box(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                                    .clip(RoundedCornerShape(25.dp)).background(Accent)
                                    .clickable { startPlay(curEp, lineIdx) }
                                    .padding(horizontal = 5.dp, vertical = 5.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(Modifier.align(Alignment.CenterStart).size(38.dp).clip(CircleShape).background(OnAccent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                    PhoneIcon("play", 16.dp, OnAccent)
                                }
                                Text(
                                    playTitle,
                                    fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = OnAccent, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }

                            // ---------- 播放线路（剧集 / 电影统一：按网盘品牌合并圆钮；多网盘时先选网盘，再在下方选版本） ----------
                            if (!isSeries || brandGroups.size > 1) {
                                Spacer(Modifier.height(20.dp))
                                Text("播放线路", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                                Spacer(Modifier.height(10.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    itemsIndexed(brandGroups) { _, group ->
                                        val rep = group.firstOrNull { it == lineIdx } ?: group.first()
                                        val ln = d.lines[rep]
                                        val on = lineIdx in group
                                        val brand = PhoneLines.brand(ln.from)
                                        val label = PhoneLines.displayName(ln.from, rep)
                                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(68.dp)) {
                                            Box(
                                                modifier = Modifier.size(52.dp)
                                                    .glass(CircleShape, if (on) Accent else CardFill, elevation = 4.dp,
                                                        border = if (on) Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)) else PhoneGlassBorder)
                                                    .clickable {
                                                        if (lineIdx !in group) {
                                                            val oldVerTitle = curVer?.title
                                                            val oldNum = curNum
                                                            val target = group.first()
                                                            lineIdx = target
                                                            val na = lineAnalyses.getOrNull(target) ?: PhoneEpisodes.analyze(d.lines[target])
                                                            epIdx = when {
                                                                na.isSeries -> bestIndexForNum(na, oldNum)
                                                                na.isVersions && oldVerTitle != null ->
                                                                    (0 until d.lines[target].eps.size).firstOrNull {
                                                                        PhoneEpisodes.versionInfo(d.lines[target].eps[it].name).title == oldVerTitle
                                                                    } ?: 0
                                                                else -> 0
                                                            }
                                                            onToast("已切换线路：$label")
                                                        }
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                if (brand != null) {
                                                    /* 真实网盘图标（assets/netdisk/<key>.jpg）替换文字徽标 */
                                                    NetdiskBadge(brand.key, 40.dp)
                                                } else {
                                                    Text(
                                                        lineBadge(ln.from, rep), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold,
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
                            }

                            // ---------- 版本（剧集：只列当前网盘下的原画 / 智能线路，不把所有网盘混成一堆票根） ----------
                            if (isSeries && selectedGroup.size > 1) {
                                Spacer(Modifier.height(22.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("版本", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                                    Spacer(Modifier.width(8.dp))
                                    Text("共 ${selectedGroup.size} 个 · 点选切换", fontSize = 12.sp, color = InkFaint, modifier = Modifier.weight(1f))
                                }
                                Spacer(Modifier.height(10.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    selectedGroup.chunked(2).forEach { rowIdxs ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                            rowIdxs.forEach { i ->
                                                val ln = d.lines[i]
                                                val a = lineAnalyses.getOrNull(i) ?: PhoneEpisodes.analyze(ln)
                                                /* 顶部版本名：网盘图标 + 网盘名 + 播放形态小胶囊（原画 / 智能），认不出的线路写「线路 N」 */
                                                val (hdr, hdrMode) = versionHeads.getOrElse(i) { "线路 ${i + 1}" to "" }
                                                val nm = if (hdrMode.isNotEmpty()) "$hdr $hdrMode" else hdr
                                                /* C 款大票根：第一行 网盘图标 + 版本名，第二行 清晰度大字，下面集数范围 / 体积压底 */
                                                VersionTicket(
                                                    name = hdr,
                                                    mode = hdrMode,
                                                    title = a.quality.ifEmpty { "剧集" },
                                                    tag = seriesTag(ln),
                                                    sub = "",
                                                    foot = PhoneEpisodes.seriesTicketFoot(a),
                                                    icon = PhoneLines.brand(ln.from)?.key,
                                                    selected = i == lineIdx,
                                                    modifier = Modifier.weight(if (rowIdxs.size == 1) 2f else 1f)
                                                ) {
                                                    if (i == lineIdx) {
                                                        onToast("当前版本：$nm")
                                                    } else {
                                                        val oldNum = curNum
                                                        lineIdx = i
                                                        epIdx = bestIndexForNum(a, oldNum)
                                                        onToast("已切换版本：$nm")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // ---------- 版本（电影：当前网盘线路下的全部资源，2 列票根；同网盘多线路也合并到这里） ----------
                            if (isVersions) {
                                Spacer(Modifier.height(22.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("版本", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (movieVersions.size > 1) "共 ${movieVersions.size} 个 · 点选切换" else "共 1 个资源", fontSize = 12.sp, color = InkFaint, modifier = Modifier.weight(1f))
                                }
                                Spacer(Modifier.height(10.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                    /* 选中网盘分组里每条线路的每个文件各占一张票根：
                                       同网盘多线路 → 夸克原1 / 夸克原2；同一线路多制式 → 1080P / 2160P / 蓝光原盘…
                                       点哪张卡就切到对应线路的那个文件 */
                                    movieVersions.chunked(2).forEach { rowItems ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                            rowItems.forEach { (li, ei) ->
                                                val ln = d.lines[li]
                                                val e = ln.eps[ei]
                                                val v = PhoneEpisodes.versionInfo(e.name, PhoneEpisodes.parseSizeMb(e.name))
                                                val lineKnown = PhoneLines.brand(ln.from) != null
                                                val (hdr, hdrMode) = if (lineKnown) versionHeads.getOrElse(li) { "版本 ${li + 1}" to "" } else ("版本 ${ei + 1}" to "")
                                                VersionTicket(
                                                    name = hdr,
                                                    mode = hdrMode,
                                                    title = v.title, tag = v.tag, sub = v.specs, foot = v.sizeText,
                                                    icon = PhoneLines.brand(ln.from)?.key,
                                                    selected = li == lineIdx && ei == curEp,
                                                    modifier = Modifier.weight(if (rowItems.size == 1) 2f else 1f)
                                                ) {
                                                    if (li != lineIdx || ei != curEp) {
                                                        lineIdx = li
                                                        epIdx = ei
                                                        onToast("已选 ${v.title}")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // ---------- 选集（剧集：真实集号 + 体积，50 集分段） ----------
                            if (isSeries) {
                                Spacer(Modifier.height(20.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("选集", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                                    Spacer(Modifier.width(8.dp))
                                    val subText = "共 ${analysis.numberedCount} 集"
                                    Text(subText, fontSize = 12.sp, color = InkFaint, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Row(
                                        modifier = Modifier.heightIn(min = 34.dp).glass(RoundedCornerShape(17.dp), CardFill, elevation = 2.dp)
                                            .clickable { gridOpen = true }.padding(horizontal = 12.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("全部", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Ink)
                                        Spacer(Modifier.width(5.dp))
                                        PhoneIcon("grid", 13.dp, Ink)
                                    }
                                }
                                if (segBlocks.size > 1) {
                                    Spacer(Modifier.height(10.dp))
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        itemsIndexed(segBlocks.reversed()) { _, r ->
                                            val on = r.first == activeSeg
                                            val label = if (r.last == analysis.maxNum) "最新 ${r.first}–${r.last}" else "${r.first}–${r.last}"
                                            Box(
                                                modifier = Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(16.dp))
                                                    .background(if (on) Accent else CardFill)
                                                    .clickable { selSeg = r.first }
                                                    .padding(horizontal = 13.dp, vertical = 4.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    label, fontSize = 12.sp,
                                                    fontWeight = if (on) FontWeight.ExtraBold else FontWeight.SemiBold,
                                                    color = if (on) OnAccent else InkDim
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                val activeRange = segBlocks.firstOrNull { it.first == activeSeg } ?: (analysis.minNum..analysis.minNum)
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    (activeRange.first..activeRange.last).toList().chunked(6).forEach { rowNums ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            rowNums.forEach { n ->
                                                val slot = analysis.slotOfNum(n)
                                                EpisodeCell(
                                                    num = n,
                                                    sizeText = PhoneEpisodes.fmtSizeShort(slot?.sizeMb),
                                                    selected = slot != null && slot.epsIdx == curEp,
                                                    present = slot != null,
                                                    modifier = Modifier.weight(1f),
                                                    onClick = {
                                                        if (slot != null) {
                                                            epIdx = slot.epsIdx
                                                            onToast("已选第 $n 集")
                                                        } else {
                                                            onToast("第 $n 集在当前版本缺失，可切换其他版本")
                                                        }
                                                    }
                                                )
                                            }
                                            repeat(6 - rowNums.size) { Spacer(Modifier.weight(1f)) }
                                        }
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

                            // 资料（主演/导演已由下方「演职员」头像区展示，这里不再重复写人名）
                            val info = buildList {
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

                // ---------- 顶部浮层（返回 + 滚动后居中显示的同尺寸剧名胶囊） ----------
                Box(
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Box(
                        modifier = Modifier.align(Alignment.CenterStart).size(52.dp)
                            .glass(CircleShape, if (scrolled) CardFill else Color(0x3D000000), elevation = 8.dp,
                                border = if (scrolled) PhoneGlassBorder else Brush.linearGradient(listOf(Color(0x3DFFFFFF), Color(0x1FFFFFFF))), haze = haze)
                            .clickable(onClick = onBack),
                        contentAlignment = Alignment.Center
                    ) { PhoneIcon("back", 21.dp, if (scrolled) Ink else Color.White) }
                    if (scrolled) {
                        Box(
                            modifier = Modifier.align(Alignment.Center).fillMaxWidth().padding(horizontal = 64.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier.height(52.dp).glass(RoundedCornerShape(26.dp), CardFill, elevation = 8.dp, haze = haze)
                                    .padding(horizontal = 22.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    d.item.title.let(::goodTitle), fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold,
                                    color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // ---------- 滚动后底部浮岛（左：选集圆钮，右：播放圆钮，同尺寸同款式） ----------
                if (scrolled) {
                    Box(
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
                    ) {
                        if (isSeries) {
                            Box(
                                modifier = Modifier.align(Alignment.CenterStart).size(52.dp)
                                    .glass(CircleShape, CardFill, elevation = 10.dp, haze = haze)
                                    .clickable { gridOpen = true },
                                contentAlignment = Alignment.Center
                            ) { PhoneIcon("list", 21.dp, Ink) }
                        }
                        Box(
                            modifier = Modifier.align(Alignment.CenterEnd).size(52.dp)
                                .glass(CircleShape, CardFill, elevation = 10.dp, haze = haze)
                                .clickable { startPlay(curEp, lineIdx) },
                            contentAlignment = Alignment.Center
                        ) { PhoneIcon("play", 20.dp, Ink) }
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

                // ---------- 全屏「全部剧集」页（只显示当前选中的那个版本，8 列 × 14 行满屏密排） ----------
                if (gridOpen && isSeries) {
                    AllEpisodesPage(
                        title = goodTitle(d.item.title),
                        lineName = lineName,
                        analysis = analysis,
                        curEp = curEp,
                        onClose = { gridOpen = false },
                        onPick = { slot ->
                            epIdx = slot.epsIdx
                            gridOpen = false
                            onToast("已选第 ${slot.num} 集")
                        },
                        onToast = onToast
                    )
                }
            }
        }
    }
}

/* ====================== 方案 A 组件：版本票根 / 选集格 / 全部剧集页 ====================== */

/** 详情页选集分段：每页 48 集（6 列 × 8 行放满，底部对齐），按集号顺序一页接一页 */
private fun buildSegBlocks(minNum: Int, maxNum: Int): List<IntRange> {
    if (maxNum < minNum) return emptyList()
    return (minNum..maxNum).toList().chunked(48).map { it.first()..it.last() }
}

/** 切版本后尽量停在同一个真实集号；没有就停最近的一集 */
private fun bestIndexForNum(a: LineAnalysis, num: Int?): Int {
    if (!a.isSeries || num == null) return 0
    a.slotOfNum(num)?.let { return it.epsIdx }
    return (a.slots.minByOrNull { kotlin.math.abs(it.num - num) } ?: return 0).epsIdx
}

/** 剧集版本票根右上角的规格小标（多数文件带 WEB-DL / H.265 / HDR 时才显示） */
private fun seriesTag(ln: TvLine): String {
    val names = ln.eps.map { it.name.lowercase(java.util.Locale.ROOT) }
    if (names.isEmpty()) return ""
    val third = names.size / 3
    val web = names.count { it.contains("web-dl") || it.contains("webrip") }
    val h265 = names.count { it.contains("h265") || it.contains("h.265") || it.contains("hevc") || it.contains("x265") }
    val hdr = names.count { it.contains("hdr") }
    return buildList {
        if (web > third) add("WEB-DL")
        if (h265 > third) add("H.265")
        if (hdr > third) add("HDR")
    }.take(1).joinToString(" ")
}

/** 版本卡第二行兜底：从网盘文件名里去掉扩展名 / 方括号体积 / 清晰度词 / 分隔符，留下可读的版本名；没东西就返回空 */
private fun versionFileLabel(raw: String, title: String): String {
    var t = raw.substringBeforeLast('.', raw)
    t = Regex("""\[\s*[0-9]+(?:\.[0-9]+)?\s*[KMGT]i?B\s*\]""", RegexOption.IGNORE_CASE).replace(t, " ")
    t = Regex("""(?i)(?:^|[^a-z0-9])(?:2160p|1080p|720p|4k|uhd|hdr10\+?|hdr|web[-.]?dl|webrip|bluray|blu-ray|remux|hevc|h\.?265|x265|h\.?264|x264|10bit)(?![a-z0-9])""").replace(t, " ")
    t = t.replace(Regex("""[._\-]+"""), " ")
    t = t.replace(Regex("""\s+"""), " ").trim(' ', '[', ']', '(', ')', '-', '·', '|')
    if (t.length < 2 || t.equals(title, ignoreCase = true) || t.matches(Regex("""[0-9.\s]+"""))) return ""
    return t.take(24)
}

/** 版本票根（R 款单色官标：第一行 网盘图标 + 版本名；第二行 清晰度大字；第三行 官方标志统一单色对齐；底部左侧体积、右侧文字规格） */
@Composable
private fun VersionTicket(
    name: String, title: String, tag: String, sub: String, foot: String, selected: Boolean,
    icon: String? = null, mode: String = "", modifier: Modifier = Modifier, onClick: () -> Unit
) {
    val shape = RoundedCornerShape(18.dp)
    val fg = if (selected) OnAccent else Ink
    val dim = if (selected) OnAccent.copy(alpha = 0.68f) else InkFaint
    val logoColor = if (selected) fg.copy(alpha = 0.9f) else Ink.copy(alpha = 0.84f)
    Column(
        modifier = modifier.height(118.dp).clip(shape)
            .background(if (selected) Accent else CardFill)
            .border(1.dp, if (selected) Color.Transparent else Hairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                NetdiskBadge(icon, 24.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                name, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = dim,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
            )
            /* 播放形态小胶囊：原画 / 智能 */
            if (mode.isNotEmpty()) {
                Spacer(Modifier.width(5.dp))
                Box(
                    modifier = Modifier.heightIn(min = 17.dp).clip(RoundedCornerShape(9.dp))
                        .background(if (selected) OnAccent.copy(alpha = 0.16f) else Ink.copy(alpha = 0.07f))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        mode, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                        color = if (selected) OnAccent.copy(alpha = 0.86f) else InkDim,
                        maxLines = 1, softWrap = false
                    )
                }
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            title, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = fg, lineHeight = 22.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        /* 规格拆成「官方标志」和「文字规格」：杜比视界 / Atmos / 蓝光 / HDR / DTS 用真实官方图形，
           统一单色（浅底黑、深底白）并统一视觉高度；WEB-DL、H.265、字幕、10bit 等文字放底部 */
        val metaItems = (listOf(tag) + sub.split(" · ")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        fun badgeKind(m: String): String? {
            val u = m.uppercase()
            return when {
                u.contains("杜比视界") || u.contains("DOLBY VISION") || u == "DV" -> "DV"
                u.contains("ATMOS") -> "ATMOS"
                m.contains("蓝光") || m.contains("原盘") -> "BLURAY"
                u.contains("DTS") -> "DTS"
                u.contains("TRUEHD") || u.contains("TRUE HD") -> "TRUEHD"
                u.contains("HDR") -> "HDR"
                else -> null
            }
        }
        fun logoWidth(kind: String): Float = when (kind) {
            "DV" -> 37.5f; "ATMOS" -> 51f; "BLURAY" -> 31.5f; "HDR" -> 32f; "DTS" -> 34f; else -> 0f
        }
        val textItems = mutableListOf<String>()
        val logoItems = mutableListOf<Pair<String, String>>()
        for (m in metaItems) {
            val k = badgeKind(m)
            if (k != null && k != "TRUEHD") logoItems.add(k to m) else textItems.add(m)
        }
        val shownLogos = mutableListOf<Pair<String, String>>()
        var usedW = 0f
        for (item in logoItems) {
            val w = logoWidth(item.first)
            val need = if (shownLogos.isEmpty()) w else w + 6f
            if (usedW + need <= 136f) {
                shownLogos.add(item); usedW += need
            } else {
                textItems.add(item.second)
            }
        }
        if (shownLogos.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.height(18.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                shownLogos.forEach { (k, t) -> MetaBadge(k, t, logoColor) }
            }
        } else if (textItems.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                textItems.joinToString(" · "), fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold,
                color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.weight(1f))
        /* 体积压在官方标志正下方（左下角），不再把卡片中部撑出一块空白 */
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (foot.isNotEmpty()) {
                Text(
                    foot, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                    color = if (selected) fg.copy(alpha = 0.9f) else InkDim,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            if (shownLogos.isNotEmpty() && textItems.isNotEmpty()) {
                if (foot.isNotEmpty()) Spacer(Modifier.width(6.dp))
                Text(
                    textItems.joinToString(" · "), fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold,
                    color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** 规格徽标：直接使用官方宣传标志（Dolby Vision / Dolby Atmos / Blu-ray Disc / HDR10 / DTS 原图），不再手绘；统一按前景色调成单色 */
@Composable
private fun MetaBadge(kind: String?, text: String, color: Color) {
    when (kind) {
        "DV" -> FormatLogo(R.drawable.fmt_dv, 250f / 94f, 14.dp, color)
        "ATMOS" -> FormatLogo(R.drawable.fmt_atmos, 250f / 64f, 13.dp, color)
        "BLURAY" -> FormatLogo(R.drawable.fmt_bluray, 250f / 135f, 17.dp, color)
        "HDR" -> FormatLogo(R.drawable.fmt_hdr, 250f / 90f, 11.5.dp, color)
        "DTS" -> FormatLogo(R.drawable.fmt_dts, 250f / 99f, 13.5.dp, color)
        else -> Text(text, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 官方 logo 原图；保留官方图形，统一按当前前景色着单色（选中黑底白标、未选浅底深标） */
@Composable
private fun FormatLogo(res: Int, ratio: Float, height: Dp, tint: Color?) {
    Image(
        painter = painterResource(res), contentDescription = null,
        modifier = Modifier.height(height).aspectRatio(ratio),
        contentScale = ContentScale.Fit,
        colorFilter = tint?.let { ColorFilter.tint(it) }
    )
}

@Composable
private fun EpisodeCell(
    num: Int, sizeText: String, selected: Boolean, present: Boolean,
    modifier: Modifier = Modifier, height: Dp = 54.dp, onClick: () -> Unit
) {
    val compact = height < 48.dp
    val shape = RoundedCornerShape(if (compact) 10.dp else 14.dp)
    Column(
        modifier = modifier.heightIn(min = height).clip(shape)
            .background(if (selected) Accent else if (present) CardFill else Color.Transparent)
            .then(if (selected) Modifier else Modifier.border(1.dp, if (present) Hairline else Hairline.copy(alpha = 0.55f), shape))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            if (present) "$num" else "缺",
            fontSize = if (compact) 13.5.sp else 14.5.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
            color = when { selected -> OnAccent; present -> Ink; else -> InkGhost },
            maxLines = 1, lineHeight = if (compact) 15.sp else 16.sp
        )
        if (present && sizeText.isNotEmpty()) {
            Text(
                sizeText, fontSize = if (compact) 8.sp else 8.5.sp,
                color = if (selected) OnAccent.copy(alpha = 0.68f) else InkFaint,
                maxLines = 1, lineHeight = if (compact) 9.sp else 10.sp
            )
        } else if (!present) {
            Text(" ", fontSize = 8.sp, lineHeight = if (compact) 9.sp else 10.sp)
        }
    }
}

@Composable
private fun AllEpisodesPage(
    title: String, lineName: String, analysis: LineAnalysis, curEp: Int,
    onClose: () -> Unit, onPick: (EpSlot) -> Unit, onToast: (String) -> Unit
) {
    /* 全部剧集：只显示当前选中的那个版本，6 列大格（与详情页选集格同尺寸），不翻页，整份列表上下滑 */
    val curNum = analysis.slotAt(curEp)?.num
    val nums = remember(analysis) { (analysis.minNum..analysis.maxNum).toList() }
    val curIdx = remember(analysis, curEp) {
        val hit = nums.indexOf(curNum)
        if (hit >= 0) hit else 0
    }
    val gridState = rememberLazyGridState(initialFirstVisibleItemIndex = curIdx)

    Box(Modifier.fillMaxSize().background(PhoneBg)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                GlassIconButton("back", 46.dp, 20.dp, onClick = onClose)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("全部剧集", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                    val subText = buildList {
                        add(lineName.ifEmpty { title })
                        if (analysis.quality.isNotEmpty()) add(analysis.quality)
                        add("共 ${analysis.numberedCount} 集")
                    }.joinToString(" · ")
                    Text(subText, fontSize = 11.5.sp, color = InkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(6),
                state = gridState,
                modifier = Modifier.fillMaxWidth().weight(1f).navigationBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                gridItems(nums, key = { it }) { n ->
                    val slot = analysis.slotOfNum(n)
                    EpisodeCell(
                        num = n, sizeText = PhoneEpisodes.fmtSizeShort(slot?.sizeMb),
                        selected = slot != null && slot.epsIdx == curEp, present = slot != null, height = 54.dp
                    ) {
                        if (slot != null) onPick(slot)
                        else onToast("第 $n 集在当前版本缺失，可切换其他版本")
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

/* ---- 片源站演职员 / 简介脏数据清洗 ----
 * 部分源站（推片等多线路 CMS）把主演写成 BBCode 列表：
 *   [a=cr:{"id":"彭楚粤/pg","name":"彭楚粤"}]彭楚粤[/a] [a=cr:...]陈泽希[/a] ...
 * 直接展示会把整段标记当文字显示在「主演」和「演职员」里（乱码），这里统一剥成干净的人名。 */
private val BBCodeActorRe = Regex("""\[a=[^\]]*\]\s*(.*?)\s*\[/a\]""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val HtmlTagRe = Regex("""</?[a-zA-Z][^>]*>""")
private val BracketsRe = Regex("""\[[^\[\]]*\]""")

private fun decodeEntities(s: String): String = s
    .replace("&nbsp;", " ")
    .replace("&amp;", "&")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&apos;", "'")
    .replace("&lt;", "<")
    .replace("&gt;", ">")

/** 清洗单段文本：BBCode [a=...]名字[/a] → 名字；去 HTML 标签、去残留 [] 片段、解实体 */
private fun cleanPersonText(raw: String): String {
    var t = raw
    t = BBCodeActorRe.replace(t) { it.groupValues[1] }
    t = HtmlTagRe.replace(t, " ")
    t = BracketsRe.replace(t, " ")
    t = decodeEntities(t)
    return t.trim()
}

/** 演职员字符串 → 人名列表（兼容 / 、 , 和空格分隔；中文名按空白拆，英文名只在标点处拆） */
private fun splitPeople(raw: String): List<String> {
    val t = cleanPersonText(raw)
    if (t.isEmpty()) return emptyList()
    val parts = if (t.any { it.code > 0x2E80 }) t.split(Regex("[\\s/、,，;；|]+"))
    else t.split(Regex("\\s*[/、,，;；|]\\s*"))
    return parts.map { it.trim().trim('"', '\'') }
        .filter { it.isNotEmpty() && it != "未知" && !it.startsWith("{") && !it.contains("\":") }
        .distinct()
}

/** 简介清洗：<br> 转换行，去 HTML 标签 / 方括号占位、解实体，剥掉源站水印 / 推广前缀（如「免费分享」「玩偶哥哥」「xxx.com」），只留正文 */
private fun cleanDesc(raw: String, sourceNames: List<String> = emptyList()): String {
    var t = raw.trim()
    if (t.isEmpty()) return ""
    t = Regex("""(?i)<br\s*/?>""").replace(t, "\n")
    t = Regex("""(?i)</p\s*>""").replace(t, "\n")
    t = HtmlTagRe.replace(t, "")
    t = BracketsRe.replace(t, "")
    t = decodeEntities(t)
    /* 网址 / 域名水印 */
    t = Regex("""(?i)(?:https?://|www\.)[^\s，。；;、]+""").replace(t, " ")
    t = Regex("""(?i)\b[a-z0-9-]+\.(?:com|cn|net|tv|cc|top|xyz|org|me|vip|la|io)\b[^\s，。；;、]*""").replace(t, " ")
    /* 常见站名 / 推广话术（整词剥掉，不碰正文里的「哥哥」等正常词） */
    val generic = listOf(
        "玩偶哥哥", "玩偶", "免费分享", "免费观看", "免费在线观看", "免费在线", "免费高清", "免费下载",
        "免费播放", "免费", "在线观看", "高清完整版", "高清免费", "最新更新", "每日更新", "极速更新",
        "更多资源", "资源来自网络", "本站", "公众号", "微信公众号"
    )
    val tokens = (generic + sourceNames.flatMap { it.split(Regex("""[|｜/\\\s·,，-]+""")) })
        .map { it.trim() }.filter { it.length >= 2 || it == "免费" }.distinct().sortedByDescending { it.length }
    for (tk in tokens) {
        if (tk.matches(Regex("""(?:4K|2K|1080P|720P|480P|HD|超清|高清|蓝光|弹幕|中字|国语|粤语|手机版|电脑版)""", RegexOption.IGNORE_CASE))) continue
        t = Regex(Regex.escape(tk), RegexOption.IGNORE_CASE).replace(t, " ")
    }
    /* 开头的「简介：」「剧情简介：」之类标签 */
    t = Regex("""^\s*(?:剧情简介|影片简介|内容简介|简介)\s*[:：]\s*""").replace(t, "")
    t = t.replace(Regex("""[ \t\u00A0]+"""), " ")
    /* 每行行首行尾残留的标点 / 分隔符收干净 */
    t = t.lines().joinToString("\n") { line ->
        line.trim().trim('：', ':', '-', '_', '|', '/', '，', ',', '。', '、', '·', ' ', '\u3000')
    }
    t = t.replace(Regex("""\n{3,}"""), "\n\n")
    return t.trim()
}

private fun parseCast(director: String, actors: String): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    splitPeople(director).take(2).forEach { out.add(it to "导演") }
    splitPeople(actors).take(12).forEach { out.add(it to "演员") }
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
