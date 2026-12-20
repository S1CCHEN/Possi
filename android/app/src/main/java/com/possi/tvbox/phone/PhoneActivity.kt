package com.possi.tvbox.phone

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.chrisbanes.haze.rememberHazeState
import dev.chrisbanes.haze.hazeSource
import com.possi.tvbox.ScanUiStyler
import com.possi.tvbox.SystemToastHook
import com.possi.tvbox.ui.TvItem
import com.possi.tvbox.ui.parseItems
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.json.JSONObject

/* =====================================================================
   Possi 手机版 · 原生 Compose 主入口
   汇总窗口定稿：
   · 首页：浅色液态玻璃（3 列海报墙 / 右上分类|头像胶囊 / 首页·直播|云盘·搜索 底栏）
   · 搜索：C 方案 最佳匹配（三按钮主卡 + 全部海报墙 + 切源面板）
   · 详情：C 方案 全幅海报（46 圆形玻璃 + 真实网盘图标线路 / 底部浮岛）
   · 播放：D 方案 深色浮岛（PhonePlayerActivity）
   ===================================================================== */

class PhoneActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION")
        window.statusBarColor = AndroidColor.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = AndroidColor.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            // 关闭系统「深色模式强制适配」（Android Q Force Dark / 魅族深色模式）：明暗两套配色由 phoneDark 自己切换，
            // 否则系统在深色模式下会把白色 Accent 按钮再反成深灰，在黑底上糊成一片
            window.decorView.isForceDarkAllowed = false
        }
        val ctl = WindowInsetsControllerCompat(window, window.decorView)
        ctl.isAppearanceLightStatusBars = true
        ctl.isAppearanceLightNavigationBars = true
        // 明暗模式（跟随系统 / 浅色 / 深色）+ 界面特效自动检测 + 性能优化
        PhoneTheme.apply(this)
        // 扫码层换皮 / 系统 Toast 拦截（hiddenapibypass 放开 WindowManagerGlobal / Toast.sService 反射）
        ScanUiStyler.setPhoneStyle(true, phoneDark)
        ScanUiStyler.setHost(this)
        SystemToastHook.install(this)
        // 海报内存/磁盘缓存先就绪（只建目录 + 后台清超量，很轻），首帧就能直接命中磁盘缓存出图
        runCatching { com.possi.tvbox.NetImages.warm(applicationContext) }
        runCatching { com.possi.tvbox.NetImages.setConcurrency(8) }
        // 隐藏 WebView 数据引擎（与 TV 原生版同一套 data.js / api.js）挪到首帧画完再挂：
        // WebView 初始化 + 加载 native-engine.html 要一两百毫秒，放在 onCreate 里会直接拖慢冷启动第一帧
        val actRef = this
        android.view.Choreographer.getInstance().postFrameCallback(object : android.view.Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                android.view.Choreographer.getInstance().postFrameCallback {
                    runCatching { PhoneEngine.ensure(actRef) }
                }
            }
        })
        setContent {
            val dark = phoneDark
            SideEffect {
                val ctl = WindowInsetsControllerCompat(window, window.decorView)
                ctl.isAppearanceLightStatusBars = !dark
                ctl.isAppearanceLightNavigationBars = !dark
            }
            MaterialTheme(
                colorScheme = if (dark) darkColorScheme(
                    background = PhoneBg, surface = PhoneBg, onBackground = Ink, onSurface = Ink
                ) else lightColorScheme(
                    background = PhoneBg, surface = PhoneBg, onBackground = Ink, onSurface = Ink
                )
            ) {
                // MaterialTheme 通过 ProvideTextStyle 注入 bodyLarge（lineHeight 24sp），小字号单行文字会被
                // 多出来的行高把基线压低，在胶囊里明显偏下。直接替换 LocalTextStyle 为空样式，
                // 让每个 Text 都按自身字号的自然行高排版（文字自身仍显式指定 fontSize/color）。
                CompositionLocalProvider(LocalTextStyle provides TextStyle.Default) {
                    PhoneApp()
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        PhoneTheme.apply(this)
    }

    override fun onResume() {
        super.onResume()
        // 从设置 / 系统 / 网盘 App 切回时刷新一次：跟随系统模式能立刻感知系统深浅色变化，
        // 扫码换皮层重新挂到当前页面；网盘 App 确认登录回来后在这里补拉起播（后台启动会被系统拦）
        PhoneTheme.apply(this)
        ScanUiStyler.setHost(this)
        ScanUiStyler.setPhoneStyle(true, phoneDark)
        SystemToastHook.install(this)
        PhonePendingPlay.flush()
    }
}

@Composable
internal fun PhoneApp() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var tab by remember { mutableStateOf("home") }
    var lastMain by remember { mutableStateOf("home") }
    var catOpen by remember { mutableStateOf(false) }
    // 调试入口：am start ... --es possi_q "关键词" 直接带着关键词进搜索页
    val launchQ = remember { ((ctx as? android.app.Activity)?.intent?.getStringExtra("possi_q") ?: "").trim() }
    var searchOpen by remember { mutableStateOf(launchQ.isNotEmpty()) }
    var searchSeed by remember { mutableStateOf(launchQ) }
    var searchKey by remember { mutableIntStateOf(0) }
    var detailItem by remember { mutableStateOf<TvItem?>(null) }
    var detailAuto by remember { mutableStateOf(false) }
    var detailResume by remember { mutableStateOf<HistoryEntry?>(null) }
    /* 右下角「继续播放」悬浮卡：冷启动读最近一条带断点的历史，8 秒无人点自动收起 */
    var resumeEntry by remember { mutableStateOf<HistoryEntry?>(null) }
    var resumeShow by remember { mutableStateOf(false) }
    var resumeRemain by remember { mutableFloatStateOf(0f) }
    var resumeSeq by remember { mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf("") }
    var mineRefresh by remember { mutableIntStateOf(0) }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }

    // ---------------- 首页真实数据（当前源仓库推荐作品，与 TV 放映厅同一个 category 接口） ----------------
    var homeItems by remember { mutableStateOf<List<TvItem>>(emptyList()) }
    var homeCats by remember { mutableStateOf(listOf(HomeCat("", "全部"))) }
    var homeCatId by remember { mutableStateOf("") }
    var homePage by remember { mutableIntStateOf(1) }
    var homePageCount by remember { mutableIntStateOf(1) }
    var homeLoading by remember { mutableStateOf(true) }
    var homeLoadingMore by remember { mutableStateOf(false) }
    var homeError by remember { mutableStateOf("") }
    var homeSiteName by remember { mutableStateOf("") }
    var homeSiteKey by remember { mutableStateOf("") }
    var homeReload by remember { mutableIntStateOf(0) }
    var homeLoadedCat by remember { mutableStateOf<String?>(null) }

    val gridState = remember { LazyGridState() }
    val liveState = remember { LazyListState() }
    val liveBridge = remember { LivePlatformBridge() }
    val driveState = remember { LazyListState() }
    val historyState = remember { LazyGridState() }
    var historyEntries by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    var historyReload by remember { mutableIntStateOf(0) }
    val mineState = remember { LazyListState() }

    fun toast(msg: String) { toastMsg = msg; toastSeq++ }
    LaunchedEffect(toastSeq) {
        if (toastMsg != null) { delay(1800); toastMsg = null }
    }

    // 记住当前站点：从「源仓库」切了站点回来要重新拉首页
    LaunchedEffect(Unit) {
        val m = PhoneEngine.await("meta")
        if (m != null) homeSiteKey = m.optString("siteKey")
    }
    /* 冷启动：最近一条带播放进度的历史 → 弹出右下角继续播放卡（带关键词直达搜索时不打扰） */
    LaunchedEffect(Unit) {
        if (launchQ.isEmpty()) {
            val e = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val first = PhoneHistory.load(ctx).firstOrNull { it.posMs > 0L } ?: return@withContext null
                // 旧记录封面可能是百度图床坏链：按片名查豆瓣海报并预热进内存，卡片不能空白
                kotlinx.coroutines.withTimeoutOrNull(3000L) { PhoneHistory.ensurePoster(ctx, first) } ?: first
            }
            if (e != null) {
                resumeEntry = e
                resumeSeq++
            }
        }
    }
    /* 8 秒倒计时：按帧驱动环形进度，到 0 自动收起 */
    LaunchedEffect(resumeSeq) {
        if (resumeSeq == 0) return@LaunchedEffect
        resumeShow = true
        resumeRemain = 1f
        val t0 = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val f = 1f - ((now - t0) / 1_000_000f) / 8000f
            if (f <= 0f) {
                resumeRemain = 0f
                resumeShow = false
                break
            }
            resumeRemain = f
        }
    }
    LaunchedEffect(mineRefresh) {
        if (mineRefresh == 0) return@LaunchedEffect
        /* 源仓库刚切换后配置还在后台拉（sourceText = 连接中…），等新配置落地再比站点 */
        var m: JSONObject? = null
        for (i in 0 until 8) {
            m = PhoneEngine.await("meta")
            val st = m?.optString("sourceText") ?: ""
            if (m != null && st.isNotEmpty() && st != "连接中…") break
            delay(500)
        }
        val sk = m?.optString("siteKey") ?: ""
        if (sk != homeSiteKey) {
            homeSiteKey = sk
            homeLoadedCat = null
            homeCatId = ""
            homeCats = listOf(HomeCat("", "全部"))
            homeReload++
        }
    }

    // 首页数据：选了分类 / 手动重试 / 换了站点 → 重新拉第一页
    LaunchedEffect(homeCatId, homeReload) {
        /* 冷启动秒出：先把上次的首页海报墙（配合海报磁盘缓存）直接铺上，不等 WebView 引擎和源站接口。
           引擎结果回来后在下面无感替换；切分类 / 换站点时仍然清空重拉。 */
        if (homeCatId.isEmpty() && homeItems.isEmpty() && homeLoadedCat == null) {
            val cached = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { PhoneHomeCache.load(ctx) }.getOrNull()
            }
            if (cached != null && homeCatId.isEmpty() && homeItems.isEmpty()) {
                homeItems = dedupeHome(cached.items)
                if (cached.cats.isNotEmpty()) homeCats = cached.cats
                if (cached.siteName.isNotEmpty()) homeSiteName = cached.siteName
                homeLoading = false
                homeLoadedCat = ""   // 视为「全部」分类已经有内容，不要被下面 catChanged 当切分类清掉
            }
        }
        val catChanged = homeLoadedCat != homeCatId
        if (catChanged) {
            homeLoading = homeItems.isEmpty()
            homeError = ""
            homeItems = emptyList()
            homePage = 1
            homePageCount = 1
        } else {
            homeError = ""
            if (homeItems.isEmpty()) homeLoading = true
        }
        val reqCat = homeCatId
        val r = PhoneEngine.await("category", JSONObject().put("id", reqCat).put("page", 1).put("siteOnly", true))
        if (reqCat != homeCatId) return@LaunchedEffect
        homeLoading = false
        if (r == null) {
            if (homeItems.isEmpty()) homeError = "加载超时，请点重新加载"
            return@LaunchedEffect
        }
        if (!r.optBoolean("ok", true) && r.optJSONArray("items") == null) {
            if (homeItems.isEmpty()) homeError = r.optString("error", "分类加载失败")
            return@LaunchedEffect
        }
        val ca = r.optJSONArray("cats")
        if (ca != null) {
            val list = mutableListOf<HomeCat>()
            for (i in 0 until ca.length()) {
                val c = ca.optJSONObject(i) ?: continue
                list.add(HomeCat(c.optString("id"), c.optString("name")))
            }
            if (list.isNotEmpty()) homeCats = list
        }
        val fresh = dedupeHome(parseItems(r.optJSONArray("items")))
        if (fresh.isNotEmpty() || homeItems.isEmpty()) homeItems = fresh
        homeLoadedCat = reqCat
        homePage = r.optInt("page", 1)
        homePageCount = r.optInt("pageCount", 1).coerceAtLeast(1)
        homeSiteName = r.optString("siteName", homeSiteName)
        if (r.optString("error").isNotEmpty() && homeItems.isEmpty()) homeError = r.optString("error")
        if (reqCat.isEmpty() && homeItems.isNotEmpty()) {
            val snapItems = homeItems
            val snapCats = homeCats
            val snapSite = homeSiteName
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { PhoneHomeCache.save(ctx, snapSite, snapCats, snapItems) }
            }
        }
    }

    fun loadMoreHome() {
        if (homeLoading || homeLoadingMore || homePage >= homePageCount) return
        homeLoadingMore = true
        val next = homePage + 1
        val cat = homeCatId
        scope.launch {
            val r = PhoneEngine.await("category", JSONObject().put("id", cat).put("page", next).put("siteOnly", true))
            homeLoadingMore = false
            if (r == null || !r.optBoolean("ok", true)) return@launch
            if (cat != homeCatId) return@launch
            val more = parseItems(r.optJSONArray("items"))
            if (more.isEmpty()) {
                homePage = homePageCount
            } else {
                homeItems = dedupeHome(homeItems + more)
                homePage = r.optInt("page", next)
                homePageCount = r.optInt("pageCount", homePageCount).coerceAtLeast(1)
            }
        }
    }

    LaunchedEffect(tab, historyReload, detailItem) {
        if (tab == "history" && detailItem == null) {
            historyEntries = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PhoneHistory.load(ctx) }
        }
    }

    val catLabel = homeCats.firstOrNull { it.id == homeCatId }?.name ?: "全部"
    val pillText = when (tab) {
        "home" -> if (homeCatId.isEmpty()) "Possi" else "$catLabel · ${homeItems.size} 部"
        "live" -> "直播"
        "history" -> "历史播放"
        "drive" -> "云盘"
        else -> "Possi"
    }

    // 上滑检测：> 26px 时左上滑入玻璃胶囊（derivedStateOf 只在跨过阈值时失效重组，不再每帧跑 snapshotFlow 协程）
    val scrolled by remember(gridState, liveState, driveState, historyState) {
        androidx.compose.runtime.derivedStateOf {
            when (tab) {
                "home" -> gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 26
                "live" -> liveState.firstVisibleItemIndex > 0 || liveState.firstVisibleItemScrollOffset > 26
                "history" -> historyState.firstVisibleItemIndex > 0 || historyState.firstVisibleItemScrollOffset > 26
                "drive" -> driveState.firstVisibleItemIndex > 0 || driveState.firstVisibleItemScrollOffset > 26
                else -> false
            }
        }
    }

    fun switchTab(t: String) {
        if (t == tab) return
        if (t == "mine" && tab != "mine") lastMain = tab
        catOpen = false
        tab = t
    }

    Box(Modifier.fillMaxSize().background(PhoneBg)) {
        val homeHaze = rememberHazeState()
        val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

        // ---------------- 主内容区：内容一直滚到屏幕最顶（含状态栏下方），也一直铺到屏幕最底、
        // 从悬浮底栏玻璃下面穿过（不做底部留白，不加底部遮罩） ----------------
        // 全屏覆盖层（搜索 / 详情 / 设置子页）打开时，底下的首页整棵树不再参与组合与绘制：
        // 否则首页海报墙 + Haze 离屏层会一直垫在覆盖层下面白耗 GPU/内存（返回时靠 remember 的状态与
        // NetImages 内存缓存瞬间还原，海报同步命中内存、不闪白）
        val hasOverlay = searchOpen || detailItem != null || sheet.isNotEmpty()
        if (!hasOverlay) {
        Box(Modifier.fillMaxSize().glassSource(homeHaze)) {
            AmbientBackdrop()
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (tab) {
                        "home" -> HomeWall(
                            items = homeItems,
                            loading = homeLoading,
                            error = homeError,
                            page = homePage,
                            pageCount = homePageCount,
                            siteName = homeSiteName,
                            gridState = gridState,
                            topInset = statusTop,
                            catName = catLabel,
                            onReload = { homeReload++ },
                            onLoadMore = ::loadMoreHome
                        ) { item ->
                            detailAuto = false
                            detailResume = null
                            detailItem = item
                        }
                        "live" -> LiveScreen(liveState, topInset = statusTop, {}, ::toast, bridge = liveBridge)
                        "history" -> HistoryScreen(
                            entries = historyEntries, gridState = historyState, topInset = statusTop,
                            onOpen = { item -> detailAuto = false; detailResume = null; detailItem = item },
                            onClear = {
                                PhoneHistory.clear(ctx)
                                historyEntries = emptyList()
                                toast("已清空历史播放")
                            }
                        )
                        "drive" -> DriveScreen(driveState, topInset = statusTop, ::toast, onOpenSheet = { catOpen = false; sheet = it })
                        else -> MineScreen(mineState, topInset = statusTop, refreshKey = mineRefresh, onOpenSheet = { catOpen = false; sheet = it }, onToast = ::toast)
                    }
                }
            }
        }

        // 状态栏：全透明沉浸式——内容直接滚到状态栏下方显示（与详情页一致），不再盖灰色雾化带。
        // 图标颜色靠 windowLightStatusBars（深色图标），与截图 图2 同款效果。

        // ---------------- 顶部悬浮栏 ----------------
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().statusBarsPadding()) {
            PossiTopBar(
                tab = tab,
                pillText = pillText,
                scrolled = scrolled,
                haze = homeHaze,
                onBack = { switchTab(if (lastMain == "mine") "home" else lastMain) },
                onCat = {
                    if (tab == "live") {
                        // 直播页：分类按钮不再是首页电影分类，改为直播平台（电视直播 / 虎牙一起看 / 斗鱼一起看 …）
                        if (liveBridge.platforms.size > 1) catOpen = !catOpen
                    } else {
                        catOpen = !catOpen
                    }
                },
                onAvatar = { if (tab != "mine") switchTab("mine") else switchTab(if (lastMain == "mine") "home" else lastMain) }
            )
        }

        // ---------------- 底部悬浮导航（贴着手势条上方 4dp，比原来再下移 12dp） ----------------
        // 不加整片底部磨砂遮罩：列表视口在底栏上方收口（见上方 Column 的 bottom padding），内容永远不会被底栏盖住。
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 4.dp)
        ) {
            HomeDock(tab = tab, haze = homeHaze, onTab = { switchTab(it) }, onSearch = {
                searchSeed = ""; searchKey++; searchOpen = true; catOpen = false
            })
        }

        // ---------------- 右下角「继续播放」悬浮卡（C 款：海报卡 + 卡内底部玻璃条 + 右上角 8 秒环形倒计时） ----------------
        // 只在竖屏首页、没有打开任何覆盖层时出现；冷启动弹出一次，8 秒无人点自动收起
        val cfg = LocalConfiguration.current
        val portrait = cfg.screenHeightDp >= cfg.screenWidthDp
        val resumeNow = resumeEntry
        if (resumeShow && resumeNow != null && tab == "home" && !hasOverlay && !catOpen && portrait) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 14.dp, bottom = 90.dp)
            ) {
                ResumeCard(entry = resumeNow, remain = resumeRemain) {
                    resumeShow = false
                    detailAuto = false
                    detailResume = resumeNow
                    detailItem = resumeNow.item
                }
            }
        }

        // ---------------- 分类弹层 ----------------
        if (catOpen) {
            if (tab == "live") {
                val liveCats = liveBridge.platforms.map { HomeCat(it.key, it.label) }
                if (liveCats.isNotEmpty()) {
                    CategoryMenu(
                        cats = liveCats,
                        current = liveBridge.active,
                        haze = homeHaze,
                        onPick = { k ->
                            liveBridge.select(k)
                            catOpen = false
                        },
                        onClose = { catOpen = false }
                    )
                }
            } else {
                CategoryMenu(
                    cats = homeCats,
                    current = homeCatId,
                    haze = homeHaze,
                    onPick = { k ->
                        val changed = k != homeCatId
                        homeCatId = k
                        catOpen = false
                        if (changed) {
                            scope.launch { runCatching { gridState.scrollToItem(0) } }
                        }
                    },
                    onClose = { catOpen = false }
                )
            }
        }
        }

        // ---------------- 搜索页（全屏覆盖） ----------------
        if (searchOpen) {
            key(searchKey) {
                SearchScreen(
                    initialQuery = searchSeed,
                    onClose = { searchOpen = false },
                    onOpenShow = { item -> detailAuto = false; detailResume = null; detailItem = item },
                    onPlay = { item -> detailAuto = true; detailResume = null; detailItem = item },
                    onToast = ::toast
                )
            }
        }

        // ---------------- 详情页（全屏覆盖 · 真实片源） ----------------
        val dItem = detailItem
        if (dItem != null) {
            key(dItem.id.ifEmpty { dItem.title }) {
                RealDetailScreen(
                    item = dItem,
                    autoPlay = detailAuto,
                    resume = detailResume,
                    onBack = { detailItem = null; detailAuto = false; detailResume = null },
                    onToast = ::toast,
                    onSearchFallback = { kw ->
                        detailItem = null; detailAuto = false; detailResume = null
                        searchSeed = kw; searchKey++; searchOpen = true
                    }
                )
            }
        }

        // ---------------- 设置子页（源仓库 / 云盘 / 软件更新 / 关于）：全屏覆盖，真数据 ----------------
        if (sheet.isNotEmpty()) {
            key(sheet) {
                PhoneSheet(sheet, onClose = { sheet = ""; mineRefresh++ }, onToast = ::toast)
            }
        }

        // ---------------- Toast（液态玻璃胶囊，盖在所有全屏子页之上） ----------------
        if (toastMsg != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 110.dp, start = 24.dp, end = 24.dp)
                    .glass(RoundedCornerShape(26.dp), CardFillLoud, elevation = 18.dp)
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Text(
                    toastMsg ?: "", color = Ink, fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, lineHeight = 19.sp
                )
            }
        }
    }

    // 根级返回键
    BackHandler(enabled = !searchOpen && detailItem == null) {
        when {
            sheet.isNotEmpty() -> { sheet = ""; mineRefresh++ }
            catOpen -> catOpen = false
            tab != "home" -> switchTab("home")
            else -> Unit
        }
    }
}