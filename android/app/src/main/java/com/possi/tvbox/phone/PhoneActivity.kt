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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
        // 挂上隐藏 WebView 数据引擎（与 TV 原生版同一套 data.js / api.js）：源仓库 / 云盘 / 更新 都走真实数据
        PhoneEngine.ensure(this)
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
    var scrolled by remember { mutableStateOf(false) }
    var catOpen by remember { mutableStateOf(false) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchSeed by remember { mutableStateOf("") }
    var searchKey by remember { mutableIntStateOf(0) }
    var detailItem by remember { mutableStateOf<TvItem?>(null) }
    var detailAuto by remember { mutableStateOf(false) }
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

    val gridState = remember { LazyGridState() }
    val liveState = remember { LazyListState() }
    val liveBridge = remember { LivePlatformBridge() }
    val driveState = remember { LazyListState() }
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
            homeCatId = ""
            homeCats = listOf(HomeCat("", "全部"))
            homeReload++
        }
    }

    // 首页数据：选了分类 / 手动重试 / 换了站点 → 重新拉第一页
    LaunchedEffect(homeCatId, homeReload) {
        homeLoading = true
        homeError = ""
        homeItems = emptyList()
        homePage = 1
        homePageCount = 1
        val r = PhoneEngine.await("category", JSONObject().put("id", homeCatId).put("page", 1).put("siteOnly", true))
        homeLoading = false
        if (r == null) {
            homeError = "加载超时，请点重新加载"
            homeItems = emptyList()
            return@LaunchedEffect
        }
        if (!r.optBoolean("ok", true) && r.optJSONArray("items") == null) {
            homeError = r.optString("error", "分类加载失败")
            homeItems = emptyList()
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
        homeItems = dedupeHome(parseItems(r.optJSONArray("items")))
        homePage = r.optInt("page", 1)
        homePageCount = r.optInt("pageCount", 1).coerceAtLeast(1)
        homeSiteName = r.optString("siteName", homeSiteName)
        if (r.optString("error").isNotEmpty() && homeItems.isEmpty()) homeError = r.optString("error")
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

    val catLabel = homeCats.firstOrNull { it.id == homeCatId }?.name ?: "全部"
    val pillText = when (tab) {
        "home" -> if (homeCatId.isEmpty()) "Possi" else "$catLabel · ${homeItems.size} 部"
        "live" -> "直播"
        "drive" -> "云盘"
        else -> "Possi"
    }

    // 上滑检测：> 26px 时左上滑入玻璃胶囊
    LaunchedEffect(tab) {
        snapshotFlow {
            when (tab) {
                "home" -> gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 26
                "live" -> liveState.firstVisibleItemIndex > 0 || liveState.firstVisibleItemScrollOffset > 26
                "drive" -> driveState.firstVisibleItemIndex > 0 || driveState.firstVisibleItemScrollOffset > 26
                else -> false
            }
        }.distinctUntilChanged().collect { scrolled = it }
    }

    fun switchTab(t: String) {
        if (t == tab) return
        if (t == "mine" && tab != "mine") lastMain = tab
        catOpen = false
        tab = t
        scrolled = false
    }

    Box(Modifier.fillMaxSize().background(PhoneBg)) {
        val homeHaze = rememberHazeState()
        val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

        // ---------------- 主内容区：内容一直滚到屏幕最顶（含状态栏下方），也一直铺到屏幕最底、
        // 从悬浮底栏玻璃下面穿过（不做底部留白，不加底部遮罩） ----------------
        Box(Modifier.fillMaxSize().hazeSource(homeHaze)) {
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
                            onReload = { homeReload++ },
                            onLoadMore = ::loadMoreHome
                        ) { item ->
                            detailAuto = false
                            detailItem = item
                        }
                        "live" -> LiveScreen(liveState, topInset = statusTop, {}, ::toast, bridge = liveBridge)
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

        // ---------------- 底部悬浮导航（离手势条 10dp，比原来更贴底） ----------------
        // 不加整片底部磨砂遮罩：列表视口在底栏上方收口（见上方 Column 的 bottom padding），内容永远不会被底栏盖住。
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 16.dp)
        ) {
            HomeDock(tab = tab, haze = homeHaze, onTab = { switchTab(it) }, onSearch = {
                searchSeed = ""; searchKey++; searchOpen = true; catOpen = false
            })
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

        // ---------------- 搜索页（全屏覆盖） ----------------
        if (searchOpen) {
            key(searchKey) {
                SearchScreen(
                    initialQuery = searchSeed,
                    onClose = { searchOpen = false },
                    onOpenShow = { item -> detailAuto = false; detailItem = item },
                    onPlay = { item -> detailAuto = true; detailItem = item },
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
                    onBack = { detailItem = null; detailAuto = false },
                    onToast = ::toast,
                    onSearchFallback = { kw ->
                        detailItem = null; detailAuto = false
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