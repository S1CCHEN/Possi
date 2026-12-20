@file:OptIn(ExperimentalLayoutApi::class)

package com.possi.tvbox.phone

import android.content.Context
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/* =====================================================================
   直播 · 定稿 A「今日精选流」
   --------------------------------------------------------------------------
   数据全部来自真实直播源（饭太硬配置里的 lives）：
   - 电视直播（Supprise / Kimentanm 等，自动跳过连不上的源）
   - 虎牙一起看 / 斗鱼一起看 / YY轮播（lunbo.ottiptv.cc 房间，播放前解析 HTML 跳转拿真实流）
   不编造节目单：卡片只显示真实频道名、分组与所属平台。
   ===================================================================== */

internal data class LiveSource(
    val key: String,
    val name: String,
    val url: String,
    val ua: String
)

internal data class LivePlatform(
    val key: String,
    val label: String,
    val indices: List<Int>,
    val accent: Color,
    val short: String
)

internal data class PhoneLiveCh(
    val name: String,
    val url: String,
    val group: String,
    val logo: String,
    val ua: String
)

/** 把直播页的平台列表/当前平台暴露给 PhoneActivity：右上「分类」按钮在直播 tab 下改为切换直播平台 */
internal class LivePlatformBridge {
    var platforms by mutableStateOf<List<LivePlatform>>(emptyList())
    var active by mutableStateOf("tv")
    var request by mutableStateOf("")
    var requestSeq by mutableIntStateOf(0)
    fun select(key: String) { request = key; requestSeq++ }
}

private val LIVE_CLIENT: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()
}

private fun livePlatformsFrom(sources: List<LiveSource>): List<LivePlatform> {
    val tv = ArrayList<Int>()
    val huya = ArrayList<Int>()
    val douyu = ArrayList<Int>()
    val yy = ArrayList<Int>()
    val other = ArrayList<Int>()
    sources.forEachIndexed { i, s ->
        val n = s.name.lowercase()
        when {
            n.contains("虎牙") -> huya.add(i)
            n.contains("斗鱼") -> douyu.add(i)
            n.contains("yy") -> yy.add(i)
            n.contains("电视") || n.contains("央视") || n.contains("iptv") ||
                n.contains("supprise") || n.contains("kimentanm") -> tv.add(i)
            else -> other.add(i)
        }
    }
    val out = ArrayList<LivePlatform>()
    if (tv.isNotEmpty()) out.add(LivePlatform("tv", "电视直播", tv, Color(0xFFD93A32), "电视"))
    if (huya.isNotEmpty()) out.add(LivePlatform("huya", "虎牙一起看", huya, Color(0xFFF58A00), "虎牙"))
    if (douyu.isNotEmpty()) out.add(LivePlatform("douyu", "斗鱼一起看", douyu, Color(0xFFE8481C), "斗鱼"))
    if (yy.isNotEmpty()) out.add(LivePlatform("yy", "YY轮播", yy, Color(0xFF2E8BFF), "YY"))
    if (other.isNotEmpty()) out.add(LivePlatform("other", "更多直播", other, Color(0xFF6B7280), "其它"))
    return out
}

private fun parseLiveChannels(obj: JSONObject?): List<PhoneLiveCh> {
    if (obj == null) return emptyList()
    val ca = obj.optJSONArray("channels") ?: return emptyList()
    val out = ArrayList<PhoneLiveCh>()
    for (i in 0 until ca.length()) {
        val c = ca.optJSONObject(i) ?: continue
        val name = c.optString("name").trim()
        val url = c.optString("url").trim()
        val group = c.optString("group").trim()
        if (name.isEmpty() || url.isEmpty()) continue
        // 源里夹带的「列表更新时间」和 4K 测试轮播不是真实频道，滤掉
        if (group == "列表更新时间" || group == "4K频道") continue
        if (Regex("^\\d{4}-\\d{2}-\\d{2}\\s*\\d").containsMatchIn(name)) continue
        out.add(
            PhoneLiveCh(
                name = name, url = url, group = group,
                logo = c.optString("logo").trim(), ua = c.optString("ua").trim()
            )
        )
    }
    return out.distinctBy { it.name + "|" + it.url }
}

private fun parseLiveSources(obj: JSONObject?): List<LiveSource> {
    val sa = obj?.optJSONArray("sources") ?: return emptyList()
    val out = ArrayList<LiveSource>()
    for (i in 0 until sa.length()) {
        val s = sa.optJSONObject(i) ?: continue
        out.add(
            LiveSource(
                key = s.optString("key"),
                name = s.optString("name"),
                url = s.optString("url"),
                ua = s.optString("ua")
            )
        )
    }
    return out
}

/** 分组名美化：央视IPV4 → 央视；zonghe → 综合 */
private fun liveGroupLabel(g: String): String = when (g) {
    "央视IPV4", "央视IPV6" -> "央视"
    "卫视IPV4", "卫视IPV6" -> "卫视"
    "4K8K频道" -> "4K/8K"
    "原创IP" -> "原创"
    "zonghe" -> "综合"
    "car" -> "汽车"
    else -> g
}

private fun liveHeaderFor(ch: PhoneLiveCh, src: LiveSource?): String {
    val ua = ch.ua.ifBlank { src?.ua.orEmpty().ifBlank { "okHttp/Mod-1.5.0.0" } }
    val lines = ArrayList<String>()
    lines.add("User-Agent: $ua")
    val u = ch.url.lowercase()
    when {
        u.contains("huya") -> lines.add("Referer: https://www.huya.com/")
        u.contains("douyu") -> lines.add("Referer: https://www.douyu.com/")
        u.contains("/yy/") -> lines.add("Referer: https://www.yy.com/")
    }
    return lines.joinToString("\n")
}

/**
 * 虎牙/斗鱼/YY 房间地址（lunbo.ottiptv.cc）返回的是一个 <a href="...flv?..."> 跳转页，
 * 不是视频流本身。播放前先把里面的真实流地址解出来。
 */
private fun resolveLiveStream(rawUrl: String, header: String): String {
    if (!rawUrl.contains("lunbo.ottiptv.cc", ignoreCase = true)) return rawUrl
    val ua = header.lineSequence().firstOrNull { it.startsWith("User-Agent:", true) }
        ?.substringAfter(':')?.trim().orEmpty().ifBlank { "okHttp/Mod-1.5.0.0" }
    var cur = rawUrl
    repeat(3) {
        try {
            val req = Request.Builder().url(cur)
                .header("User-Agent", ua)
                .header("Accept", "*/*")
                .build()
            LIVE_CLIENT.newCall(req).execute().use { resp ->
                val finalUrl = resp.request().url().toString()
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                val body = resp.body()
                val looksText = ct.contains("html") || ct.contains("text") || ct.isEmpty()
                if (body == null || !looksText) return finalUrl
                val src = body.source()
                src.request(65536)
                val text = src.buffer().clone().readUtf8()
                val href = Regex("href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                    .find(text)?.groupValues?.getOrNull(1)
                    ?.trim()?.replace("&amp;", "&")
                if (!href.isNullOrEmpty() && (href.startsWith("http://") || href.startsWith("https://"))) {
                    cur = href
                    return@repeat
                }
                val media = Regex("(https?://[^\\s\"'<>]+?\\.(?:m3u8|flv|mp4)(?:\\?[^\\s\"'<>]*)?)", RegexOption.IGNORE_CASE)
                    .find(text)?.groupValues?.getOrNull(1)
                    ?.replace("\\/", "/")?.replace("&amp;", "&")
                if (!media.isNullOrEmpty()) {
                    cur = media
                    return@repeat
                }
                return cur
            }
        } catch (_: Throwable) {
            return cur
        }
    }
    return cur
}

private fun liveInitial(name: String): String {
    val n = name.trim()
    if (n.isEmpty()) return "直"
    // CCTV1 / CCTV5+ → C1 / C5
    val cctv = Regex("^CCTV[-_ ]?(\\d+\\+?)", RegexOption.IGNORE_CASE).find(n)
    if (cctv != null) return "C" + cctv.groupValues[1]
    return n.take(2)
}

private fun liveBadgeTag(name: String): String? = when {
    name.contains("4K", true) -> "4K"
    name.contains("8K", true) -> "8K"
    name.contains("HD", true) -> "HD"
    else -> null
}

@Composable
private fun LivePlatformLogo(name: String, logo: String, platform: LivePlatform?, size: Dp = 46.dp, radius: Dp = 16.dp) {
    if (logo.isNotEmpty()) {
        WebPoster(logo, "", Modifier.size(size), radius = radius, maxWidth = 160)
        return
    }
    val ctx = LocalContext.current
    // 真实图标：电视直播全部用真实电视台台标；虎牙/斗鱼无头像时用官方 App 图标
    val tvSlugName = name.trim()
    val isTvLogo = platform == null || platform.key == "tv"
    val assetKey = if (isTvLogo) "tv:$tvSlugName" else when (platform?.key) {
        "huya" -> "huya"
        "douyu" -> "douyu"
        else -> null
    }
    if (assetKey != null) {
        val bmp by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(
            initialValue = null, assetKey
        ) {
            value = withContext(Dispatchers.IO) {
                val b = if (assetKey.startsWith("tv:")) PhoneAssets.tvLogo(ctx, tvSlugName)
                else PhoneAssets.liveIcon(ctx, assetKey)
                b?.asImageBitmap()
            }
        }
        val isTv = assetKey.startsWith("tv:")
        val hasLogo = bmp != null
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(radius))
                .background(
                    when {
                        isTv && hasLogo -> Color(0xFF1E2129)
                        assetKey == "cctv6" -> Color.White
                        else -> Color(0xFFE9E9EC)
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            val b = bmp
            if (b != null) {
                if (isTv) {
                    androidx.compose.foundation.Image(
                        bitmap = b, contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.matchParentSize().padding(3.dp)
                    )
                } else {
                    androidx.compose.foundation.Image(
                        bitmap = b, contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.matchParentSize()
                    )
                }
            }
        }
        // 台标加载完自动替换；未命中的小众频道回落到文字台标
        if (hasLogo) return
    }
    val colors = when (platform?.key) {
        "tv" -> listOf(Color(0xFFE23B38), Color(0xFFA9141A))
        "huya" -> listOf(Color(0xFFFFB629), Color(0xFFF07A00))
        "douyu" -> listOf(Color(0xFFFF8A3D), Color(0xFFE23A0A))
        "yy" -> listOf(Color(0xFF5DA9FF), Color(0xFF2364C9))
        else -> listOf(Color(0xFF667085), Color(0xFF2A303D))
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(radius))
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            liveInitial(name), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold,
            color = Color.White, maxLines = 1
        )
    }
}

@Composable
internal fun LiveScreen(
    listState: LazyListState,
    topInset: Dp = 0.dp,
    onScrolled: (Boolean) -> Unit,
    onToast: (String) -> Unit,
    bridge: LivePlatformBridge? = null
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var sources by remember { mutableStateOf<List<LiveSource>>(emptyList()) }
    var platforms by remember { mutableStateOf<List<LivePlatform>>(emptyList()) }
    var activePlat by remember { mutableStateOf("tv") }
    var activeSrcIdx by remember { mutableIntStateOf(-1) }
    var activeSrcName by remember { mutableStateOf("") }
    var channels by remember { mutableStateOf<List<PhoneLiveCh>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var tick by remember { mutableIntStateOf(0) }
    var forceSrc by remember { mutableIntStateOf(-1) }
    var bypassCache by remember { mutableStateOf(false) }
    var group by remember { mutableStateOf("全部") }
    var playing by remember { mutableStateOf("") }
    var previewState by remember { mutableStateOf("idle") }
    val cache = remember { mutableMapOf<String, Pair<Int, List<PhoneLiveCh>>>() }

    // 顶部大卡内嵌播放器：进页面自动播放当前平台首个频道的直播画面
    val preview = remember(ctx) { ExoPlayer.Builder(ctx).build() }
    DisposableEffect(preview) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> previewState = "playing"
                    Player.STATE_BUFFERING -> previewState = "loading"
                    Player.STATE_ENDED -> previewState = "ended"
                    else -> {}
                }
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                previewState = "error"
            }
        }
        preview.addListener(listener)
        onDispose {
            preview.removeListener(listener)
            preview.release()
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, preview) {
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> preview.pause()
                Lifecycle.Event.ON_START -> {
                    if (preview.playbackState != Player.STATE_IDLE && preview.playbackState != Player.STATE_ENDED) {
                        preview.playWhenReady = true
                    }
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(activePlat, tick) {
        val cached = cache[activePlat]
        if (!bypassCache && cached != null) {
            activeSrcIdx = cached.first
            activeSrcName = sources.getOrNull(cached.first)?.name.orEmpty()
            channels = cached.second
            loading = false
            error = ""
            group = "全部"
            return@LaunchedEffect
        }
        loading = true
        error = ""
        group = "全部"
        channels = emptyList()
        playing = ""

        var srcs = sources
        var plats = platforms
        if (srcs.isEmpty()) {
            val r0 = PhoneEngine.await("live", JSONObject().put("index", 0))
            srcs = parseLiveSources(r0)
            if (srcs.isNotEmpty()) {
                sources = srcs
                plats = livePlatformsFrom(srcs)
                platforms = plats
            } else if (r0 == null) {
                loading = false
                error = "数据引擎还没就绪，请稍后重试"
                return@LaunchedEffect
            }
        }
        if (plats.isEmpty()) {
            loading = false
            error = error.ifEmpty { "源仓库里没有直播源" }
            return@LaunchedEffect
        }
        val plat = plats.firstOrNull { it.key == activePlat } ?: plats.first().also { activePlat = it.key }
        val order = if (forceSrc >= 0) listOf(forceSrc) + plat.indices.filter { it != forceSrc } else plat.indices
        var lastErr = ""
        var ok = false
        for (idx in order) {
            val r = PhoneEngine.await("live", JSONObject().put("index", idx))
            val list = parseLiveChannels(r)
            if (list.isNotEmpty()) {
                activeSrcIdx = idx
                activeSrcName = srcs.getOrNull(idx)?.name.orEmpty().ifEmpty { plat.label }
                channels = list
                cache[plat.key] = idx to list
                loading = false
                error = ""
                ok = true
                break
            }
            lastErr = r?.optString("error").orEmpty().ifEmpty { "该直播源没有频道" }
        }
        bypassCache = false
        forceSrc = -1
        if (!ok) {
            loading = false
            error = lastErr.ifEmpty { "直播源连接失败" }
        }
    }

    val groups = remember(channels) {
        val gs = ArrayList<String>()
        gs.add("全部")
        channels.forEach { c ->
            if (c.group.isNotEmpty() && c.group !in gs) gs.add(c.group)
        }
        gs
    }
    val shown = remember(channels, group) {
        if (group == "全部") channels else channels.filter { it.group == group }
    }
    val plat = platforms.firstOrNull { it.key == activePlat }
    val feature = shown.firstOrNull()

    fun selectPlatform(key: String) {
        if (key == activePlat && tick > 0) return
        activePlat = key
        forceSrc = -1
        bypassCache = false
        tick++
    }

    fun refresh() {
        bypassCache = true
        cache.remove(activePlat)
        forceSrc = -1
        tick++
    }

    fun switchOrRefreshSource() {
        val p = plat ?: return
        if (p.indices.size > 1) {
            val cur = p.indices.indexOf(activeSrcIdx).let { if (it < 0) 0 else it }
            val next = p.indices[(cur + 1) % p.indices.size]
            forceSrc = next
            bypassCache = true
            tick++
            onToast("切换直播源 · ${sources.getOrNull(next)?.name.orEmpty().ifEmpty { "直播源 ${next + 1}" }}")
        } else {
            refresh()
            onToast("正在刷新直播源")
        }
    }

    fun playChannel(ch: PhoneLiveCh) {
        if (playing.isNotEmpty()) return
        playing = ch.name
        runCatching { preview.pause() }
        val src = sources.getOrNull(activeSrcIdx)
        val header = liveHeaderFor(ch, src)
        onToast("正在进入直播 · ${ch.name}")
        scope.launch {
            val resolved = withContext(Dispatchers.IO) {
                runCatching { resolveLiveStream(ch.url, header) }.getOrDefault(ch.url)
            }
            playing = ""
            PhonePlayerActivity.startReal(
                ctx = ctx,
                detailJson = "",
                title = ch.name,
                poster = ch.logo,
                posterRef = "",
                lineIdx = 0,
                epIdx = 0,
                url = resolved,
                header = header
            )
        }
    }

    // 右上分类弹层改用直播平台列表（电视直播 / 虎牙一起看 / 斗鱼一起看 …）
    LaunchedEffect(platforms) { bridge?.platforms = platforms }
    LaunchedEffect(activePlat) { bridge?.active = activePlat }
    LaunchedEffect(bridge?.requestSeq) {
        val b = bridge ?: return@LaunchedEffect
        if (b.requestSeq > 0 && b.request.isNotEmpty() && b.request != activePlat) selectPlatform(b.request)
    }

    // 顶部窗口自动播放：拿到首个频道后解析真实流并入播放器，切平台 / 切分组 / 刷新都会重来
    LaunchedEffect(feature?.url, feature?.name, activeSrcIdx) {
        val ch = feature
        if (ch == null) {
            runCatching { preview.stop(); preview.clearMediaItems() }
            previewState = "idle"
            return@LaunchedEffect
        }
        previewState = "loading"
        val src = sources.getOrNull(activeSrcIdx)
        val header = liveHeaderFor(ch, src)
        val resolved = withContext(Dispatchers.IO) {
            runCatching { resolveLiveStream(ch.url, header) }.getOrDefault(ch.url)
        }
        runCatching {
            preview.setMediaSource(mediaSourceFor(ctx, resolved, header))
            preview.prepare()
            preview.playWhenReady = true
        }.onFailure { previewState = "error" }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 88.dp + topInset, bottom = 124.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        when {
            loading && channels.isEmpty() -> {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(RoundedCornerShape(28.dp))
                            .background(Brush.linearGradient(listOf(Color(0xFF1A1D24), Color(0xFF232834), Color(0xFF111317)))),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("正在载入直播源…", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.86f))
                            Spacer(Modifier.height(6.dp))
                            Text(
                                when (plat?.key) {
                                    "huya", "douyu", "yy" -> "直播房间列表较大，稍等片刻"
                                    else -> "正在连接饭太硬直播源"
                                },
                                fontSize = 10.5.sp, color = Color.White.copy(alpha = 0.45f)
                            )
                        }
                    }
                }
            }
            error.isNotEmpty() && channels.isEmpty() -> {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .glass(RoundedCornerShape(24.dp), CardFillSoft, elevation = 8.dp)
                            .padding(horizontal = 18.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        PhoneIcon("info", 26.dp, InkFaint)
                        Spacer(Modifier.height(10.dp))
                        Text("直播源连接失败", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink)
                        Spacer(Modifier.height(5.dp))
                        Text(
                            error,
                            fontSize = 11.sp, color = InkFaint, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(14.dp))
                        Box(
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(Accent)
                                .clickable { refresh() }
                                .padding(horizontal = 22.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("重试", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = OnAccent)
                        }
                    }
                }
            }
            channels.isNotEmpty() -> {
                // 顶部大卡：当前平台第一个频道 / 房间
                if (feature != null) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(206.dp)
                                .clip(RoundedCornerShape(28.dp))
                                .background(Color.Black)
                        ) {
                            // 自动播放的直播画面
                            AndroidView(
                                factory = { c ->
                                    PlayerView(c).apply {
                                        useController = false
                                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                                        layoutParams = android.view.ViewGroup.LayoutParams(
                                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                            android.view.ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                    }
                                },
                                update = { it.player = preview },
                                modifier = Modifier.fillMaxSize()
                            )
                            // 压暗渐变 + 点击整卡进入全屏
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                Color(0xB3000000), Color(0x1A000000),
                                                Color(0x33000000), Color(0xC0000000)
                                            )
                                        )
                                    )
                                    .clickable { playChannel(feature) }
                            )
                            if (previewState == "loading" || previewState == "error") {
                                Column(
                                    modifier = Modifier.align(Alignment.Center),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Text(
                                        if (previewState == "error") "直播画面加载失败 · 点全屏重试" else "正在加载直播画面…",
                                        fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                                        color = Color.White.copy(alpha = 0.86f)
                                    )
                                }
                            }
                            Column(Modifier.fillMaxSize().padding(16.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(7.dp))
                                            .background(Color(0xF0FF3B30))
                                            .padding(horizontal = 6.dp, vertical = 3.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(Modifier.size(5.dp).clip(CircleShape).background(Color.White))
                                        Spacer(Modifier.width(4.dp))
                                        Text("正在直播", fontSize = 8.5.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                                    }
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        "${feature.name} · ${liveGroupLabel(feature.group).ifEmpty { plat?.label ?: "直播" }}",
                                        fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.86f),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        "线路 ${activeSrcIdx + 1}/${sources.size}",
                                        fontSize = 9.5.sp, color = Color.White.copy(alpha = 0.60f)
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                Text(
                                    "正在播放 · ${liveGroupLabel(feature.group).ifEmpty { plat?.label ?: "直播" }}",
                                    fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.66f)
                                )
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    feature.name,
                                    fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, color = Color.White,
                                    letterSpacing = (-0.4).sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(5.dp))
                                Text(
                                    "${plat?.label ?: "直播"} · ${activeSrcName.ifEmpty { "饭太硬直播源" }} · 实时信号",
                                    fontSize = 10.sp, color = Color.White.copy(alpha = 0.68f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(12.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        if (previewState == "playing") "自动播放 · 实时画面" else "直播预览",
                                        fontSize = 10.sp, color = Color.White.copy(alpha = 0.62f)
                                    )
                                    Spacer(Modifier.weight(1f))
                                    Row(
                                        modifier = Modifier
                                            .heightIn(min = 34.dp)
                                            .clip(RoundedCornerShape(17.dp))
                                            .background(Color.White)
                                            .clickable { playChannel(feature) }
                                            .padding(horizontal = 14.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        PhoneIcon("expand", 13.dp, Color(0xFF0C0D10), stroke = 2.4f)
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            if (playing.isNotEmpty()) "进入中…" else "全屏",
                                            fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = Color(0xFF0C0D10)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 分组 chips
                if (groups.size > 1) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(vertical = 1.dp),
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            groups.forEach { g ->
                                val on = g == group
                                val label = if (g == "全部") "全部" else liveGroupLabel(g)
                                Box(
                                    modifier = Modifier
                                        .heightIn(min = 33.dp)
                                        .clip(RoundedCornerShape(17.dp))
                                        .then(
                                            if (on) Modifier.background(Accent)
                                            else Modifier.glass(RoundedCornerShape(17.dp), CardFillSoft, elevation = 4.dp)
                                        )
                                        .clickable { group = g }
                                        .padding(horizontal = 14.dp, vertical = 4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        label, fontSize = 12.sp,
                                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                        color = if (on) OnAccent else InkDim, maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 1.dp, bottom = 0.dp)
                    ) {
                        Text(
                            when (plat?.key) {
                                "tv" -> "正在热播"
                                else -> "一起看 · 正在热播"
                            },
                            fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, color = Ink
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            when (plat?.key) {
                                "tv" -> "实时频道 · ${shown.size}"
                                else -> "${plat?.short ?: ""}房间 · ${shown.size}"
                            },
                            fontSize = 10.5.sp, color = InkFaint
                        )
                    }
                }

                items(shown, key = { it.url + "|" + it.name }) { ch ->
                    LiveChannelRow(
                        ch = ch,
                        platform = plat,
                        sourceName = activeSrcName,
                        entering = playing == ch.name,
                        onClick = { playChannel(ch) }
                    )
                }
            }
        }
    }
}

@Composable
private fun LiveChannelRow(
    ch: PhoneLiveCh,
    platform: LivePlatform?,
    sourceName: String,
    entering: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glass(RoundedCornerShape(22.dp), CardFillSoft, elevation = 8.dp)
            .clickable(enabled = !entering, onClick = onClick)
            .padding(11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LivePlatformLogo(ch.name, ch.logo, platform, 46.dp, 16.dp)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    ch.name, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = Ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                )
                val tag = liveBadgeTag(ch.name)
                if (tag != null) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (phoneDark) Color(0x26FFFFFF) else Color(0x140C0D10))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    ) {
                        Text(tag, fontSize = 8.5.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(5.5.dp).clip(CircleShape).background(Color(0xFFFF3B30)))
                Spacer(Modifier.width(5.dp))
                Text(
                    "正在直播",
                    fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = InkDim
                )
                val gl = liveGroupLabel(ch.group)
                if (gl.isNotEmpty()) {
                    MetaSep()
                    Text(gl, fontSize = 11.5.sp, color = InkDim, maxLines = 1)
                }
                if (sourceName.isNotEmpty()) {
                    MetaSep()
                    Text(
                        platform?.short ?: sourceName,
                        fontSize = 11.5.sp, color = InkFaint,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier.size(38.dp).clip(CircleShape).background(Accent),
            contentAlignment = Alignment.Center
        ) {
            if (entering) {
                Text("…", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = OnAccent)
            } else {
                PhoneIcon("play", 16.dp, OnAccent)
            }
        }
    }
}