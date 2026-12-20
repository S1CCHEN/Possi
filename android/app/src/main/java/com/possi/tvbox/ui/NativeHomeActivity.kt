package com.possi.tvbox.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.possi.tvbox.DataEngine
import com.possi.tvbox.DataEngineHolder
import com.possi.tvbox.PlayerActivity

/**
 * V2.7.0 · 电视端原生界面
 *
 * 与 WebView 版 MainActivity 并存，桌面入口「Possi TV 原生」。
 * 尺寸全部走 [Rem]：1rem = 0.8333vw，和 base.css 的 html { font-size: .8333vw } 一致。
 * 数据来自 [DataEngine]（隐藏 WebView 跑 api.js），首页轮播底图仍读
 * assets/native/library.json（和 web/js/data.js 同一份内容）。
 */
class NativeHomeActivity : ComponentActivity() {

    private lateinit var engine: DataEngine
    private val uiScope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUi()
        val library = Library.load(this)

        /* 数据引擎：1x1 隐藏 WebView，跑 web/native-engine.html */
        DataEngineHolder.context = this
        engine = DataEngine(this)
        (window.decorView as? ViewGroup)?.let { root ->
            engine.attach(root)
        }

        /* 播放器里换集：它没有页面可问，回调到这里解析地址 */
        NativeHost.onEp = { idx -> playEpisode(idx) }
        PlayerActivity.epHandler = PlayerActivity.EpHandler { idx -> playEpisode(idx) }

        /* 调试入口：am start ... --es route hall 可以直接落到某一页；
           带上 --es kw 三体 则直接进搜索页并开搜 */
        val startRoute = intent?.getStringExtra("route") ?: ""
        val startKw = intent?.getStringExtra("kw") ?: ""

        setContent {
            val cfg = LocalConfiguration.current
            /* 「界面字号」和网页版一样分两层：
               uiScale 缩放整张界面（根字号 1rem），textScale 只放大文字（--tsp） */
            var uiScale by remember { mutableStateOf(1f) }
            var textScale by remember { mutableStateOf(1f) }
            val rem = remember(cfg.screenWidthDp, uiScale, textScale) {
                Rem(cfg.screenWidthDp.toFloat(), uiScale, textScale)
            }
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Tok.bg,
                    surface = Tok.bg,
                    primary = Tok.invertBg,
                    onPrimary = Tok.invertInk
                )
            ) {
                CompositionLocalProvider(
                    LocalRem provides rem,
                    /* M3 默认把 bodyLarge（行高 24sp）灌给所有 Text，小字号（.78rem 副行、
                       .82rem 分组标题）会被硬撑出一行多余行高，卡片下方那一行就被顶高、
                       整页行距发挤。网页没有这层继承，这里按网页的排版给回默认值。 */
                    androidx.compose.material3.LocalTextStyle provides
                        androidx.compose.ui.text.TextStyle.Default
                ) {
                    NativeRoot(rem, library, engine, startRoute, startKw) { p ->
                        when (p.optString("fontScale")) {
                            "大" -> { uiScale = 1.04f; textScale = 1.06f }
                            "特大" -> { uiScale = 1.08f; textScale = 1.13f }
                            else -> { uiScale = 1f; textScale = 1f }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        NativeHost.onEp = null
        if (PlayerActivity.epHandler != null) PlayerActivity.epHandler = null
        uiScope.cancel()
        engine.destroy()
        super.onDestroy()
    }

    /** 播放器点了第 idx 集：解析地址后重新起播（singleTop，走 onNewIntent） */
    private fun playEpisode(idx: Int) {
        val d = NativeHost.detail ?: return
        val eps = d.line(NativeHost.lineIdx)?.eps ?: return
        val ep = eps.getOrNull(idx) ?: return
        uiScope.launch {
            val args = JSONObject()
                .put("id", d.item.id)
                .put("from", ep.from)
                .put("playId", ep.url)
                .put("name", ep.name)
                .put("header", ep.header)
            val res = engine.await("play", args) ?: return@launch
            if (!res.optBoolean("ok")) return@launch
            val url = res.optString("url")
            if (url.isEmpty()) return@launch
            startPlayer(this@NativeHomeActivity, d, res.optString("header"), url, ep.name, idx)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    private fun hideSystemUi() {
        window.setFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
            WindowManager.LayoutParams.FLAG_FULLSCREEN
        )
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
    }
}

/* ==========================================================================
   根：路由 + 顶栏
   ========================================================================== */

private val NAVS = listOf(
    NavItem("home", "首页"),
    NavItem("live", "直播"),
    NavItem("hall", "放映厅"),
    NavItem("drive", "云盘"),
    NavItem("music", "音乐")
)

@Composable
private fun NativeRoot(
    rem: Rem,
    library: Library,
    engine: DataEngine,
    startRoute: String = "",
    startKw: String = "",
    onPrefs: (JSONObject) -> Unit = {}
) {
    var route by remember { mutableStateOf(if (startRoute.isNotEmpty()) startRoute else "home") }
    var lastMain by remember { mutableStateOf("home") }
    /* 详情 / 搜索各自记「我从哪来」：从搜索结果点进去的详情，返回要回搜索，
       而不是被 lastMain 一把带回首页 */
    var detailBack by remember { mutableStateOf("home") }
    var searchBack by remember { mutableStateOf("home") }
    var detailId by remember { mutableStateOf("") }
    var searchKw by remember { mutableStateOf(startKw) }
    var sourceText by remember { mutableStateOf("连接中…") }
    var rows by remember { mutableStateOf<List<TvRail>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    /* 设置页进来时停哪一页：左上角「源」直接落到源仓库（第 4 页） */
    var settingsTab by remember { mutableIntStateOf(0) }
    /* 用户是否已经自己导航过（「启动页」设置别把人从正在看的页面顶走） */
    var navigated by remember { mutableStateOf(false) }

    /* 数据引擎：boot 拿源状态，home 流式铺海报行（豆瓣先到先上屏） */
    LaunchedEffect(Unit) {
        engine.onEvent = { obj ->
            if (obj.optString("type") == "source") {
                val t = obj.optString("text")
                if (t.isNotEmpty()) sourceText = t
            }
        }
        engine.request("boot") { obj ->
            val t = obj.optString("sourceText")
            if (t.isNotEmpty()) sourceText = t
            obj.optJSONObject("prefs")?.let { p ->
                onPrefs(p)
                /* 「启动页」设置：boot 回来后落到来选的那一页（用户已经自己点过就不动） */
                if (startRoute.isEmpty() && !navigated && route == "home") {
                    val target = when (p.optString("startPage", "首页")) {
                        "放映厅" -> "hall"
                        "云盘" -> "drive"
                        "直播" -> "live"
                        else -> "home"
                    }
                    if (target != "home") {
                        route = target
                        lastMain = target
                    }
                }
            }
        }
        engine.request("home") { obj ->
            val t = obj.optString("sourceText")
            if (t.isNotEmpty()) sourceText = t
            val list = parseRails(obj.optJSONArray("rows"))
            if (list.isNotEmpty()) rows = list
            if (obj.optBoolean("final")) loaded = true
        }
    }

    val mainRoutes = setOf("home", "hall", "live", "drive", "music", "settings")

    Box(Modifier.fillMaxSize().background(Tok.bg)) {
        when (route) {
            "home" -> HomeScreen(rem, library, rows) { item ->
                lastMain = "home"; detailBack = "home"; detailId = item.id; route = "detail"
            }
            "hall" -> HallScreen(rem, engine) { item ->
                lastMain = "hall"; detailBack = "hall"; detailId = item.id; route = "detail"
            }
            "live" -> LiveScreen(rem, engine)
            "drive" -> DriveScreen(rem, engine, library)
            "music" -> MusicScreen(rem, engine)
            "settings" -> SettingsScreen(
                rem, engine, settingsTab,
                onClose = { route = lastMain }
            ) { p -> onPrefs(p) }
            "search" -> SearchScreen(
                rem, engine, library,
                initialKw = searchKw,
                onBack = { route = searchBack },
                onPick = { item -> detailBack = "search"; detailId = item.id; route = "detail" }
            )
            "detail" -> DetailScreen(
                rem, engine, detailId,
                onSearch = { kw -> searchKw = kw; searchBack = "detail"; route = "search" },
                onBack = { route = detailBack }
            )
        }

        if (route in mainRoutes) {
            TopBar(
                rem = rem,
                navs = NAVS,
                current = route,
                sourceText = sourceText,
                onNav = { navigated = true; route = it },
                onSearch = { navigated = true; lastMain = route; searchBack = route; searchKw = ""; route = "search" },
                onSettings = { navigated = true; lastMain = route; settingsTab = 0; route = "settings" },
                onSources = { navigated = true; lastMain = route; settingsTab = 2; route = "settings" }
            )
        }

        /* 主页面按返回别直接退出应用：回首页 */
        BackHandler(enabled = route in mainRoutes && route != "home") {
            route = "home"
        }
    }
}

/* ==========================================================================
   首页
   --------------------------------------------------------------------------
   hero 高度：calc(--stage-h * .88 + 10.2rem)（fx.css §4 把台阶下移 180px 的结果）
   rows 上边距：-13.83rem（-6.6 - 10.2 + 3.90625 - 0.94）
   文案块：底部 4.8rem + 整体上移 10.2rem
   ========================================================================== */

private const val HERO_MS = 10000

@Composable
private fun HomeScreen(
    rem: Rem,
    library: Library,
    rows: List<TvRail>,
    onPick: (TvItem) -> Unit
) {
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { e ->
                // 用户一旦按过方向键，后续获焦才允许 bringIntoView（见 FocusGate）
                if (e.type == KeyEventType.KeyDown) FocusGate.userMoved = true
                false
            }
    ) {
        val screenHeight = maxHeight
        val slides = remember(library) { library.heroSlides.take(6).ifEmpty { library.heroSlides } }
        var index by remember { mutableIntStateOf(0) }
        var progress by remember { mutableStateOf(0f) }

        // 轮播：10 秒一张，进度条同步
        LaunchedEffect(index, slides.size) {
            progress = 0f
            val step = 50L
            var t = 0L
            while (t < HERO_MS) {
                delay(step)
                t += step
                progress = (t.toFloat() / HERO_MS).coerceIn(0f, 1f)
            }
            if (slides.isNotEmpty()) index = (index + 1) % slides.size
        }

        val heroHeight = screenHeight * 0.88f + rem.r(10.2f)
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        /* 播放键是否拿着焦点：回顶协程靠它判断「用户有没有又按走」 */
        var playFocused by remember { mutableStateOf(false) }
        val slide = slides.getOrNull(index) ?: slides.firstOrNull()

        // 网页版初始焦点落在 Hero 的「播放」上，不是顶栏首页。
        // 必须等布局量完再请求：首帧就 bringIntoView 会把整页滚到底。
        val playFocus = remember { androidx.compose.ui.focus.FocusRequester() }
        /* 首行第一张海报：Hero 的三个按钮按「下」直接落到它身上。
           Hero 和海报行在视觉上是负边距叠在一起的（网页版 .rail 上移 13.83rem），
           纯靠几何找焦点会判成「同一行」，按下键就彻底没反应 —— 这里显式接上链子。 */
        val firstCardFocus = remember { androidx.compose.ui.focus.FocusRequester() }
        LaunchedEffect(Unit) {
            delay(300)
            runCatching { playFocus.requestFocus() }
            // Compose 的 scrollable 在子节点获焦时会自行滚动，首帧量完之前它的目标位置
            // 算错过一次，会把整页顶到底。这里把滚动位置连续压回 0，盖掉那次动画。
            repeat(10) {
                delay(120)
                scroll.scrollTo(0)
            }
        }

        // 磨砂墙：固定层，从 20vh 往下铺满，底图是当前剧照的缩图（放大插值当模糊）
        Wall(rem, slide, screenHeight)

        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Hero(
                rem = rem,
                slide = slide,
                height = heroHeight,
                index = index,
                total = slides.size,
                progress = progress,
                onPick = { index = it },
                playFocus = playFocus,
                downTarget = firstCardFocus,
                /* 焦点回到 Hero 播放键时整页滚回顶部：和网页版一样，
                   别把剧照标题留在顶栏下面半截。Compose 在焦点变化后会补一次
                   自己的滚动，所以这里在 1 秒内连续压住位置；用户一按走
                   （播放键失焦）立刻收手，不跟人抢。 */
                onPlayFocus = { has ->
                    playFocused = has
                    if (has) {
                        scope.launch {
                            repeat(10) {
                                if (!playFocused) return@launch
                                scroll.scrollTo(0)
                                delay(100)
                            }
                        }
                    }
                }
            )
            Box(Modifier.offset(y = -rem.r(13.83f))) {
                Column(Modifier.padding(bottom = rem.r(4f))) {
                    /* 引擎偶尔会回两条同名行（比如连着两个「非凡资源 · 更多」），
                       首页就会连着铺两行一样的标题。这里按标题合并：只留第一行的
                       标题，条目并进去并按 id 去重（同名不同页的行也合成一行）。 */
                    val show = remember(rows) {
                        val src = if (rows.isEmpty()) fallbackRails(library) else rows
                        val merged = mutableListOf<TvRail>()
                        val index = HashMap<String, Int>()
                        src.forEach { r ->
                            val key = r.title.replace(Regex("\\s+"), "")
                            val at = index[key]
                            if (at == null) {
                                index[key] = merged.size
                                merged.add(r)
                            } else {
                                val prev = merged[at]
                                val ids = prev.items.map { it.id }.toHashSet()
                                merged[at] = prev.copy(
                                    items = prev.items + r.items.filter { ids.add(it.id) }
                                )
                            }
                        }
                        merged
                    }
                    show.forEachIndexed { ri, rail ->
                        HomeRail(
                            rem, rail, onPick,
                            /* 第一行的第一张：「上」回 Hero 播放键，「下」交给系统接第二行 */
                            firstFocus = if (ri == 0) firstCardFocus else null,
                            upTarget = if (ri == 0) playFocus else null
                        )
                    }
                }
            }
        }
    }
}

/* ---------------- 磨砂墙 ---------------- */

@Composable
private fun Wall(rem: Rem, slide: HeroSlide?, screenHeight: Dp) {
    val ctx = LocalContext.current
    val bmp = remember(slide?.backdrop) {
        slide?.backdrop?.let { Bitmaps.load(ctx, it, maxWidth = 96) }
    }
    Box(Modifier.fillMaxSize()) {
        if (bmp != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    // .home-wall { top: 20vh }
                    .padding(top = screenHeight * 0.2f)
                    .drawWithContent {
                        drawImage(
                            image = bmp,
                            dstSize = androidx.compose.ui.unit.IntSize(
                                size.width.toInt(),
                                size.height.toInt()
                            ),
                            filterQuality = FilterQuality.Low
                        )
                    }
                    .background(Color(0x0D000000))
            )
        }
    }
}

/* ---------------- Hero ---------------- */

@Composable
private fun Hero(
    rem: Rem,
    slide: HeroSlide?,
    height: Dp,
    index: Int,
    total: Int,
    progress: Float,
    onPick: (Int) -> Unit,
    playFocus: androidx.compose.ui.focus.FocusRequester,
    downTarget: androidx.compose.ui.focus.FocusRequester? = null,
    onPlayFocus: (Boolean) -> Unit = {}
) {
    Box(Modifier.fillMaxWidth().height(height)) {
        // 剧照：交叉淡入；底部 14rem→2.5rem 淡出，露出磨砂墙
        Crossfade(
            targetState = slide,
            animationSpec = tween(1150),
            modifier = Modifier.fillMaxSize(),
            label = "heroBg"
        ) { s ->
            HeroBackdrop(rem, s)
        }

        // 文案块：底部 4.8rem，再整体上移（网页实测比 10.2rem 再高 1.75rem）
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .offset(y = -rem.r(11.95f))
                .padding(bottom = rem.r(4.8f))
                .widthIn(max = rem.r(100f))
                .fillMaxWidth(0.92f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (slide != null) {
                HeroLogo(rem, slide)
                HeroMeta(rem, slide)
                Text(
                    slide.desc,
                    modifier = Modifier
                        .padding(top = rem.r(0.95f))
                        .widthIn(max = rem.r(42.5f)),
                    color = Color(0xD6FFFFFF),
                    fontSize = rem.sp(0.94f),
                    lineHeight = rem.sp(1.38f),
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    Modifier.padding(top = rem.r(1.9f)),
                    horizontalArrangement = Arrangement.spacedBy(rem.r(0.78f)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PlayButton(rem, playFocus, downTarget, onPlayFocus) { }
                    RoundButton(rem, downTarget) { PlusGlyph(it, Tok.ink) }
                    RoundButton(rem, downTarget) { VolumeGlyph(it, Tok.ink, rem) }
                }
            }
        }

        // 右侧轮播指示：短粗圆点，当前项拉长成竖条并走进度
        // 位置按网页实测走 .hero-bars 的 top:46%（hero 高度），不是 fx.css 的 22.77rem
        Column(
            Modifier
                .align(Alignment.TopEnd)
                .padding(end = rem.r(2f), top = height * 0.46f),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(rem.r(0.5f))
        ) {
            repeat(total) { i ->
                val on = i == index
                val h = if (on) rem.r(1.6f) else rem.r(0.62f)
                Box(
                    Modifier
                        .width(rem.r(0.62f))
                        .height(h)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(if (on) Color(0x3DFFFFFF) else Color(0x61FFFFFF)),
                    contentAlignment = Alignment.TopCenter
                ) {
                    if (on) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(progress)
                                .background(Color.White)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroBackdrop(rem: Rem, slide: HeroSlide?) {
    val ctx = LocalContext.current
    val bmp = remember(slide?.backdrop) {
        slide?.backdrop?.let { Bitmaps.load(ctx, it, maxWidth = 1280) }
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                // mask：底部 14rem 起淡出，到 2.5rem 完全透明
                val h = size.height
                val start = (h - rem.r(14f).toPx()).coerceAtLeast(0f)
                val end = (h - rem.r(2.5f).toPx()).coerceAtLeast(start + 1f)
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.White,
                        (start / h).coerceIn(0f, 1f) to Color.White,
                        (end / h).coerceIn(0f, 1f) to Color.Transparent,
                        1f to Color.Transparent
                    ),
                    blendMode = BlendMode.DstIn
                )
            }
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Medium
            )
        }
    }
}

@Composable
private fun HeroLogo(rem: Rem, slide: HeroSlide) {
    val ctx = LocalContext.current
    val logo = remember(slide.logo) { Bitmaps.load(ctx, slide.logo, maxWidth = 900) }
    if (logo != null) {
        Image(
            bitmap = logo,
            contentDescription = slide.title,
            modifier = Modifier.height(rem.r(9.8f)).widthIn(max = rem.r(30f)),
            contentScale = ContentScale.Fit,
            filterQuality = FilterQuality.Medium
        )
    } else {
        Text(
            slide.title,
            fontSize = rem.sp(5.6f),
            fontWeight = FontWeight.Black,
            letterSpacing = 0.1.em,
            style = androidx.compose.ui.text.TextStyle(
                brush = Brush.verticalGradient(
                    listOf(Color(0xFFFF5D5D), Color(0xFFE11D48), Color(0xFF2F6FD6))
                )
            )
        )
        if (slide.sub.isNotEmpty()) {
            Text(
                slide.sub,
                color = Color.White,
                fontSize = rem.sp(2.55f),
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.3.em,
                modifier = Modifier.padding(top = rem.r(0.7f))
            )
        }
    }
}

/** meta 行：年份 · 类型 · 时长 · ★ 评分（点号 50% 透明） */
@Composable
private fun HeroMeta(rem: Rem, slide: HeroSlide) {
    Row(
        Modifier.padding(top = rem.r(1.55f)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MetaText(rem, slide.year)
        MetaDot(rem)
        MetaText(rem, slide.genre)
        MetaDot(rem)
        MetaText(rem, slide.duration)
        MetaDot(rem)
        Text(
            "★ ${slide.rating}",
            color = Color(0xE0FFFFFF),
            fontSize = rem.sp(0.85f),
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.09.em
        )
    }
}

@Composable
private fun MetaText(rem: Rem, text: String) {
    Text(
        text,
        color = Color(0xC7FFFFFF),
        fontSize = rem.sp(0.85f),
        letterSpacing = 0.09.em
    )
}

@Composable
private fun MetaDot(rem: Rem) {
    Text(
        "·",
        color = Color(0x80FFFFFF),
        fontSize = rem.sp(0.85f),
        modifier = Modifier.padding(horizontal = rem.r(0.3f))
    )
}

/* ==========================================================================
   海报行（首页）
   --------------------------------------------------------------------------
   #screen-home .rail-title { 1.26rem / 500 / t-2 / padding-left 3.1rem }
   #screen-home .rail       { padding-bottom: .55rem }
   .rail .poster-item       { width: 17rem }
   ========================================================================== */

@Composable
private fun HomeRail(
    rem: Rem,
    rail: TvRail,
    onPick: (TvItem) -> Unit,
    firstFocus: androidx.compose.ui.focus.FocusRequester? = null,
    upTarget: androidx.compose.ui.focus.FocusRequester? = null
) {
    val rowState = rememberLazyListState()
    /* 横向焦点自己管：LazyRow 只组装屏幕内的卡，按到最右那张后，
       Compose 的二维焦点搜索会去找「右上方」的顶栏搜索圆，看着就是光标乱跳。
       这里左右键只在本行走，下一张没上屏就先滚一格再交焦点，和旧版 focus.js 一致。 */
    val focusReqs = remember(rail.items.size) {
        List(rail.items.size) { FocusRequester() }
    }
    var focusIdx by remember { mutableIntStateOf(0) }
    val rowScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val stepPx = with(density) { (rem.r(13.45f) + rem.r(3.4f)).toPx() }
    /* 行内滚动只留一个在跑：连按右键时如果每次 keydown 都起一个 animateScrollBy，
       几个动画叠在一起会把行来回拉，表现就是「按一下抖一下」 */
    var railJob by remember { mutableStateOf<Job?>(null) }
    /* 横向滚动时把右边还没进来的 3 张先拉下来（走同一套缓存/闸门），滚过去就是现成的 */
    LaunchedEffect(rowState, rail.items.size) {
        snapshotFlow { rowState.firstVisibleItemIndex }.collectLatest { first ->
            for (k in (first + 3)..(first + 5)) {
                val it = rail.items.getOrNull(k) ?: continue
                withContext(Dispatchers.IO) {
                    com.possi.tvbox.NetImages.prefetch(it.pic, it.picRef, 240)
                }
            }
        }
    }
    Text(
        rail.title,
        modifier = Modifier.padding(start = rem.r(3.1f), bottom = rem.r(0.2f)),
        color = Tok.t2,
        fontSize = rem.sp(1.26f),
        fontWeight = FontWeight.Medium
    )
    LazyRow(
        state = rowState,
        modifier = Modifier
            .padding(bottom = rem.r(0.55f))
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (e.key != Key.DirectionLeft && e.key != Key.DirectionRight) {
                    return@onKeyEvent false
                }
                val dir = if (e.key == Key.DirectionRight) 1 else -1
                val next = focusIdx + dir
                if (next !in rail.items.indices) return@onKeyEvent true
                val visible = rowState.layoutInfo.visibleItemsInfo.any { it.index == next }
                if (visible && runCatching { focusReqs[next].requestFocus() }.isSuccess) {
                    focusIdx = next
                    return@onKeyEvent true
                }
                /* 先把上一段滚动停掉再滚：连按时多个 animateScrollBy 会叠着拉，
                   行看着就是来回抖。这里始终只留一个滚动作业 */
                railJob?.cancel()
                railJob = rowScope.launch {
                    runCatching { rowState.animateScrollBy(if (dir > 0) stepPx else -stepPx) }
                    repeat(10) {
                        if (runCatching { focusReqs[next].requestFocus() }.isSuccess) {
                            focusIdx = next
                            return@launch
                        }
                        delay(35)
                    }
                }
                true
            },
        /* 网页版 #screen-home .rail-track：padding 2.6rem 2.1rem .25rem 5.3rem、gap 3.4rem。
           左侧 5.3rem 是序号槽，右 2.1rem 让最后一张不贴边 */
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = rem.r(5.3f),
            end = rem.r(2.1f),
            top = rem.r(2.6f),
            bottom = rem.r(0.25f)
        ),
        horizontalArrangement = Arrangement.spacedBy(rem.r(3.4f))
    ) {
        items(rail.items.size, key = { rail.items[it].id }) { i ->
            var m: androidx.compose.ui.Modifier =
                androidx.compose.ui.Modifier.width(rem.r(13.45f)).focusRequester(focusReqs[i])
            if (i == 0) {
                if (firstFocus != null) m = m.focusRequester(firstFocus)
                if (upTarget != null) {
                    m = m.focusProperties { up = upTarget }
                }
            }
            HomePosterCard(
                rem, rail.items[i], i, m,
                onFocus = { if (it) focusIdx = i }
            ) { onPick(rail.items[i]) }
        }
    }
}

/** 引擎还没回来时用离线片库兜底（和 webpage 的 fallbackRailsHTML 同一份内容） */
private fun fallbackRails(library: Library): List<TvRail> = library.rows.map { r ->
    TvRail(
        r.title,
        r.items.map { it ->
            TvItem(
                id = it.id,
                title = it.title,
                original = it.original,
                year = it.year,
                genre = it.genre,
                type = it.type,
                rating = it.rating.toString(),
                remarks = it.remarks ?: "",
                colors = it.colors
            )
        }
    )
}

/* ==========================================================================
   放映厅 / 设置 / 音乐都搬到 TvPages.kt
   ========================================================================== */

/* ==========================================================================
   按钮
   ========================================================================== */

@Composable
private fun PlayButton(
    rem: Rem,
    focusRequester: androidx.compose.ui.focus.FocusRequester,
    downTarget: androidx.compose.ui.focus.FocusRequester? = null,
    onFocus: (Boolean) -> Unit = {},
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier
            .height(rem.r(3.32f))
            .clip(RoundedCornerShape(percent = 50))
            .background(Tok.invertBg)
            .focusRequester(focusRequester)
            .focusProperties {
                down = downTarget ?: androidx.compose.ui.focus.FocusRequester.Default
            }
            /* autoScroll = false：Hero 播放键自己接回顶逻辑（见 HomeScreen.onPlayFocus），
               交给 bringIntoView 会把页面停在「刚好露出播放键」的半截位置 */
            .tvFocus(onClick = onClick, autoScroll = false) {
                focused = it
                onFocus(it)
            }
            .padding(horizontal = rem.r(2f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(rem.r(0.5f))
    ) {
        Canvas(Modifier.size(rem.r(1.5f))) {
            val path = Path().apply {
                moveTo(size.width * 0.18f, size.height * 0.08f)
                lineTo(size.width * 0.86f, size.height * 0.5f)
                lineTo(size.width * 0.18f, size.height * 0.92f)
                close()
            }
            drawPath(path, Tok.invertInk)
        }
        Text(
            "播放",
            color = Tok.invertInk,
            fontSize = rem.sp(1.24f),
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.02.em
        )
    }
}

@Composable
private fun RoundButton(
    rem: Rem,
    downTarget: androidx.compose.ui.focus.FocusRequester? = null,
    glyph: @Composable (Dp) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(rem.r(3.32f))
            .clip(CircleShape)
            .background(if (focused) Tok.invertBg else Tok.liteGlass)
            .border(1.dp, if (focused) Color.Transparent else Tok.liteLine, CircleShape)
            .focusProperties {
                down = downTarget ?: androidx.compose.ui.focus.FocusRequester.Default
            }
            .tvFocus(onClick = { }) { focused = it },
        contentAlignment = Alignment.Center
    ) {
        glyph(rem.r(1.55f))
    }
}

@Composable
private fun PlusGlyph(size: Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width * 0.12f
        drawLine(color, Offset(this.size.width * 0.5f, this.size.height * 0.18f),
            Offset(this.size.width * 0.5f, this.size.height * 0.82f), w, StrokeCap.Round)
        drawLine(color, Offset(this.size.width * 0.18f, this.size.height * 0.5f),
            Offset(this.size.width * 0.82f, this.size.height * 0.5f), w, StrokeCap.Round)
    }
}

@Composable
private fun VolumeGlyph(size: Dp, color: Color, rem: Rem) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val p = Path().apply {
            moveTo(w * 0.12f, h * 0.36f)
            lineTo(w * 0.34f, h * 0.36f)
            lineTo(w * 0.56f, h * 0.14f)
            lineTo(w * 0.56f, h * 0.86f)
            lineTo(w * 0.34f, h * 0.64f)
            lineTo(w * 0.12f, h * 0.64f)
            close()
        }
        drawPath(p, color)
        drawArc(
            color = color,
            startAngle = -50f,
            sweepAngle = 100f,
            useCenter = false,
            topLeft = Offset(w * 0.42f, h * 0.22f),
            size = Size(w * 0.46f, h * 0.56f),
            style = Stroke(width = w * 0.1f, cap = StrokeCap.Round)
        )
    }
}

/* ==========================================================================
   位图加载（assets/web 下的剧照与片名 logo）
   ========================================================================== */

private object Bitmaps {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun load(ctx: Context, assetPath: String, maxWidth: Int = 0): ImageBitmap? {
        if (assetPath.isEmpty()) return null
        val key = "$assetPath@$maxWidth"
        cache.get(key)?.let { return it.asImageBitmap() }
        return try {
            val path = "web/" + assetPath.removePrefix("/")
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.assets.open(path).use { BitmapFactory.decodeStream(it, null, opts) }
            var sample = 1
            if (maxWidth > 0 && opts.outWidth > maxWidth) {
                while (opts.outWidth / (sample * 2) >= maxWidth) sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = ctx.assets.open(path).use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return null
            cache.put(key, bmp)
            bmp.asImageBitmap()
        } catch (e: Exception) {
            null
        }
    }
}
