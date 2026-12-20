package com.possi.tvbox.ui

import android.app.Activity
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.possi.tvbox.DataEngine
import com.possi.tvbox.NativeInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/* ==========================================================================
   原生页面（二）：放映厅 / 设置 / 音乐
   --------------------------------------------------------------------------
   和 TvScreens.kt 一样：只负责画与焦点，数据全部走隐藏 WebView 里的引擎。
   ========================================================================== */

/* ---------------- 放映厅：一整面海报墙 + 翻页 ---------------- */

@Composable
fun HallScreen(
    rem: Rem,
    engine: DataEngine,
    onPick: (TvItem) -> Unit
) {
    var catId by remember { mutableStateOf("") }
    var items by remember { mutableStateOf<List<TvItem>>(emptyList()) }
    var page by remember { mutableIntStateOf(1) }
    var pageCount by remember { mutableIntStateOf(1) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var siteName by remember { mutableStateOf("") }
    val firstFocus = remember { FocusRequester() }
    val actionFocus = remember { FocusRequester() }
    val gridState = rememberLazyGridState()
    /* 当前聚焦格：左右只在本行走，走到行首/行尾就停住。
       不拦的话 Compose 会按二维距离把焦点甩到右上角的顶栏搜索上，
       表现就是「按一下跳一下」 */
    var focusIdx by remember { mutableIntStateOf(0) }

    fun load(id: String, p: Int) {
        loading = true
        error = ""
        engine.request("category", JSONObject().put("id", id).put("page", p)) { obj ->
            loading = false
            if (!obj.optBoolean("ok", true) && obj.optJSONArray("items") == null) {
                error = obj.optString("error", "分类加载失败")
                return@request
            }
            val ca = obj.optJSONArray("cats")
            if (ca != null && catId.isEmpty()) {
                /* 旧版放映厅没有任何分类条：只记下默认分类，不参与排版 */
                val c0 = ca.optJSONObject(0)
                if (c0 != null) catId = c0.optString("id")
            }
            items = parseItems(obj.optJSONArray("items"))
            catId = obj.optString("catId", id)
            page = obj.optInt("page", p)
            pageCount = obj.optInt("pageCount", 1).coerceAtLeast(1)
            siteName = obj.optString("siteName", siteName)
            if (obj.optString("error").isNotEmpty() && items.isEmpty()) error = obj.optString("error")
        }
    }

    LaunchedEffect(Unit) { load("", 1) }

    /* 切页进来焦点要落在墙上，不能停在顶栏；空态落到「重试」，别让遥控彻底失灵 */
    LaunchedEffect(items, loading, error) {
        if (!loading) {
            delay(180)
            runCatching {
                if (items.isNotEmpty()) firstFocus.requestFocus()
                else actionFocus.requestFocus()
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        /* 旧版 .hall-wall：当前海报缩到 32px 再拉伸回来当磨砂底（brightness .44）；
           分辨率越低拉伸后越接近高斯模糊的平滑过渡，96px 会有明显的方块 */
        val wallBmp = remoteArt(
            items.firstOrNull()?.pic ?: "",
            items.firstOrNull()?.picRef ?: "",
            maxWidth = 32
        )
        if (wallBmp != null) {
            Image(
                wallBmp, null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.FillBounds,
                alpha = 0.56f
            )
        }
        Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                loading && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    LoadingBox(rem, "正在载入${if (catId.isEmpty()) "海报墙" else "分类"}…")
                }
                error.isNotEmpty() && items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(error, color = Tok.t3, fontSize = rem.sp(1.2f))
                        Spacer(Modifier.height(rem.r(1.6f)))
                        ActionPill(rem, "重试", Modifier.focusRequester(actionFocus)) {
                            load(catId, page)
                        }
                    }
                }
                items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("这个分类没有条目", color = Tok.t3, fontSize = rem.sp(1.2f))
                        Spacer(Modifier.height(rem.r(1.6f)))
                        ActionPill(rem, "重试", Modifier.focusRequester(actionFocus)) {
                            load(catId, page)
                        }
                    }
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(6),
                    state = gridState,
                    /* 旧版 .hall-grid：页面顶部 8.6rem + 网格自身 .4rem、底部 4rem，
                       gap 2.4rem 2.6rem */
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = rem.r(3f), end = rem.r(3f))
                        .onKeyEvent { e ->
                            if (e.type == KeyEventType.KeyDown) {
                                val col = focusIdx % 6
                                if ((e.key == Key.DirectionRight && col == 5) ||
                                    (e.key == Key.DirectionLeft && col == 0)
                                ) return@onKeyEvent true
                            }
                            false
                        },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        top = rem.r(9f), bottom = rem.r(1.2f)
                    ),
                    horizontalArrangement = Arrangement.spacedBy(rem.r(2.6f)),
                    verticalArrangement = Arrangement.spacedBy(rem.r(2.4f))
                ) {
                    items(items.size, key = { items[it].id }) { i ->
                        val m = Modifier.fillMaxWidth()
                        HomePosterCard(
                            rem, items[i],
                            index = i,
                            modifier = if (i == 0) m.focusRequester(firstFocus) else m,
                            showIndex = false,
                            hall = true,
                            nameSize = 1.02f,
                            lineSize = 0.8f,
                            metaTop = 0.38f,
                            onFocus = { if (it) focusIdx = i }
                        ) { onPick(items[i]) }
                    }
                }
            }
            /* 分页只留右下角两颗小胶囊：原来底部整条「第 x / y 页」纯占高度，把这一条让给海报墙 */
            if (items.isNotEmpty() && !loading) {
                Row(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = rem.r(3f), bottom = rem.r(1f)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PagerPill(rem, "上一页", enabled = page > 1) {
                        if (page > 1) load(catId, page - 1)
                    }
                    Spacer(Modifier.width(rem.r(0.8f)))
                    PagerPill(rem, "下一页", enabled = page < pageCount) {
                        if (page < pageCount) load(catId, page + 1)
                    }
                }
            }
        }
    }
}
}

@Composable
private fun PagerPill(rem: Rem, text: String, enabled: Boolean, onClick: () -> Unit) {    var focus by remember { mutableStateOf(false) }
    Box(
        Modifier
            .height(rem.r(2.7f))
            .clip(RoundedCornerShape(percent = 50))
            .background(
                when {
                    !enabled -> Color(0x14FFFFFF)
                    focus -> Tok.invertBg
                    else -> Tok.hudGlass
                }
            )
            .border(1.dp, if (focus && enabled) Color.Transparent else Tok.hudLine, RoundedCornerShape(percent = 50))
            .tvFocus(onClick = { if (enabled) onClick() }) { focus = it }
            .padding(horizontal = rem.r(1.4f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = when {
                !enabled -> Tok.t4
                focus -> Tok.invertInk
                else -> Tok.ink
            },
            fontSize = rem.sp(0.98f),
            fontWeight = FontWeight.Medium
        )
    }
}

/* ==========================================================================
   设置：和网页版同一张「纸」
   --------------------------------------------------------------------------
   外观对齐 web/css/overlays.css 的 .settings-sheet（深色分支见 theme.css §15）：
   70vw × 88vh 的圆角纸、头部「头像 + Possi 用户 + 关闭」、左侧 14.2rem 导航
   （分组小标题 + 3rem 导航项）、右侧行卡（两列、行高 3.05rem、开关是绿色拨钮）。
   ========================================================================== */

/** 一个可循环切换的选项 */
private class Opt(val label: String, val value: Any)

private class SetRow(
    val key: String,
    val label: String,
    val hint: String = "",
    val opts: List<Opt>? = null,
    val input: Boolean = false,
    val toggle: Boolean = false,
    val info: Boolean = false,
    val fixed: String = "",
    val actionText: String = "",
    val onAction: (() -> Unit)? = null
)

/** 设置页里的一张面板卡：标题 + 两列行 + 底部说明 */
private class SetPanel(
    val title: String,
    val icon: String,
    val rows: List<SetRow>,
    val note: String = ""
)

private class SetTab(val label: String, val icon: String)

private val SET_NAV: List<Pair<String, List<SetTab>>> = listOf(
    "外观与播放" to listOf(
        SetTab("外观与首页", "monitor"),
        SetTab("播放与画面", "layers")
    ),
    "内容" to listOf(
        SetTab("源与音乐", "server"),
        SetTab("字幕与弹幕", "doc")
    ),
    "网络与数据" to listOf(
        SetTab("网络与搜索", "cloud"),
        SetTab("存储与同步", "download")
    ),
    "系统" to listOf(
        SetTab("系统与关于", "info")
    )
)

private val SET_TABS: List<SetTab> = SET_NAV.flatMap { it.second }

/* theme.css §15 的深色纸面数值 */
private val SetSheetBg = Color(0xF2181A1F)
private val SetSheetLine = Color(0x1AFFFFFF)
private val SetSideBg = Color(0x0EFFFFFF)
private val SetPanelBg = Color(0x0FFFFFFF)
private val SetPanelLine = Color(0x14FFFFFF)
private val SetRowText = Color(0xEBFFFFFF)
private val SetRowValue = Color(0x80FFFFFF)
private val SetRowChev = Color(0x4DFFFFFF)
private val SetRowLine = Color(0x12FFFFFF)
private val SetFocusBg = Color(0xFFF3F3F5)
private val SetFocusInk = Color(0xFF17171A)
private val SetFocusValue = Color(0xFF3A3A40)
private val SetSwitchOn = Color(0xFF34C759)
private val SetSwitchOff = Color(0xFFD8D8DB)

private fun intOpts(vararg v: Int) = v.map { Opt(it.toString(), it) }
private fun opts(vararg v: String) = v.map { Opt(it, it) }

@Composable
fun SettingsScreen(
    rem: Rem,
    engine: DataEngine,
    initialTab: Int = 0,
    onClose: () -> Unit = {},
    onPrefs: (JSONObject) -> Unit = {}
) {
    val ctx = LocalContext.current
    val act = ctx as? Activity
    var tab by remember(initialTab) {
        mutableIntStateOf(initialTab.coerceIn(0, SET_TABS.size - 1))
    }
    var prefs by remember { mutableStateOf(JSONObject()) }
    var meta by remember { mutableStateOf(JSONObject()) }
    var updateText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    /* 焦点链：关闭键 ↔ 左列 7 项 ↔ 正文行卡，全部显式接上，不靠空间搜索 */
    val navFocus = remember { List(SET_TABS.size) { FocusRequester() } }
    val closeFocus = remember { FocusRequester() }
    val firstRow = remember { FocusRequester() }

    fun applyPrefs(o: JSONObject) {
        o.optJSONObject("prefs")?.let {
            prefs = it
            onPrefs(it)
        }
    }

    LaunchedEffect(Unit) {
        val r = engine.await("prefs")
        if (r != null) applyPrefs(r)
        val m = engine.await("meta")
        if (m != null) {
            meta = m
            applyPrefs(m)
        }
    }

    fun save(patch: JSONObject) {
        engine.request("savePrefs", JSONObject().put("patch", patch)) { obj ->
            applyPrefs(obj)
            engine.request("meta") { m -> meta = m }
        }
    }

    fun toast(s: String) {
        android.widget.Toast.makeText(ctx, s, android.widget.Toast.LENGTH_SHORT).show()
    }

    fun clearCacheNow() {
        runCatching { ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() } }
        toast("缓存已清空")
    }

    fun clearSearchHistNow() {
        ctx.getSharedPreferences("possi_tv_search", android.content.Context.MODE_PRIVATE)
            .edit().clear().apply()
        toast("搜索历史已清空")
    }

    var davText by remember { mutableStateOf("") }

    fun panelsFor(t: String): List<SetPanel> = when (t) {
        "外观与首页" -> listOf(
            SetPanel(
                "外观与阅读", "monitor",
                listOf(
                    SetRow("theme", "明暗主题", "", opts("深色", "浅色", "跟随日出日落")),
                    SetRow("fontScale", "字体大小", "", opts("标准", "大", "特大")),
                    SetRow("fx", "界面特效", "", opts("自动", "完整特效", "兼容模式")),
                    SetRow("perf", "性能优化", "", opts("自动", "流畅优先", "画质优先")),
                    SetRow("motion", "聚焦缩放动画", "", toggle = true),
                    SetRow("safeArea", "电视安全区", "", toggle = true)
                ),
                "界面特效决定「好不好看」（毛玻璃、模糊、过渡），性能优化决定「花多少内存」。两者互不干扰，卡的时候先看性能优化。"
            ),
            SetPanel(
                "首页布局", "layers",
                listOf(
                    SetRow("homeWall", "海报墙（首页）", "", toggle = true),
                    SetRow(
                        "homePoster", "首页海报推荐", "",
                        opts("豆瓣热播", "站点推荐")
                    ),
                    SetRow("posterRail", "首页海报展示", "", toggle = true)
                ),
                "海报墙关掉后首页不再加载（剧照轮播、海报行取色全部跳过）；海报推荐决定首页热播/历史两列的先后。"
            )
        )

        "播放与画面" -> listOf(
            SetPanel(
                "播放与解码", "layers",
                listOf(
                    SetRow("hwDecode", "优先硬件解码", "", toggle = true),
                    SetRow("autoPlay", "自动播放", "", toggle = true),
                    SetRow(
                        "buffer", "缓冲预载", "单位：秒",
                        listOf(Opt("8 秒", "8"), Opt("15 秒", "15"), Opt("25 秒", "25"), Opt("40 秒", "40"))
                    ),
                    SetRow(
                        "quality", "画质上限", "",
                        listOf(Opt("自动", "自动"), Opt("高清", "高清"), Opt("超清", "超清"), Opt("4K", "4K"))
                    ),
                    SetRow(
                        "screenScale", "画面缩放方式", "",
                        listOf(
                            Opt("默认", "默认"), Opt("16:9", "16:9"), Opt("4:3", "4:3"),
                            Opt("填充", "填充"), Opt("原始", "原始"), Opt("裁剪", "裁剪")
                        )
                    )
                ),
                "解码 / 缓冲 / 画质 / 画面比例都在播放器里生效：画质上限只影响多码率片源，单码率不会降质；硬解失败会自动落软解重试。"
            ),
            SetPanel(
                "播放兼容性", "monitor",
                listOf(
                    SetRow("hwAccel", "图形兼容", "", opts("自动", "开启", "关闭"))
                ),
                "图形兼容改的是渲染层：自动走窗口级硬件加速；只有画面花屏 / 撕裂 / 整屏黑时才去动它。"
            )
        )

        "源与音乐" -> {
            val sites = meta.optJSONArray("sites")
            val siteOpts = mutableListOf<Opt>()
            if (sites != null) {
                for (i in 0 until sites.length()) {
                    val s = sites.optJSONObject(i) ?: continue
                    val name = s.optString("name")
                    if (name.isNotEmpty()) siteOpts.add(Opt(name, s.optString("key")))
                }
            }
            val repos = meta.optJSONArray("repos")
            val repoOpts = mutableListOf(Opt("默认（单仓地址）", ""))
            if (repos != null) {
                for (i in 0 until repos.length()) {
                    val r = repos.optJSONObject(i) ?: continue
                    repoOpts.add(Opt(r.optString("name", "仓库 ${i + 1}"), r.optString("id")))
                }
            }
            listOf(
                SetPanel(
                    "源仓库", "server",
                    listOf(
                        SetRow("siteKey", "当前站点", "", if (siteOpts.isEmpty()) null else siteOpts),
                        SetRow("repoId", "多仓切换", "", repoOpts),
                        SetRow("tvbox", "源仓库地址", "填一个配置地址（json / txt）", input = true)
                    ),
                    "切过的仓会重新拉配置；改完地址回首页会重新载入。"
                ),
                SetPanel(
                    "接口与音乐", "layers",
                    listOf(
                        SetRow("api", "苹果CMS 接口", "留空 = 跟随源仓库", input = true),
                        SetRow("musicMode", "音乐来源", "", opts("在线音乐", "云盘音乐")),
                        SetRow("", "播放音源", "", info = true, fixed = "自动（网易云优先）"),
                        SetRow(
                            "musicBit", "音质", "",
                            listOf(Opt("标准 · 128k", "128"), Opt("高品质 · 320k", "320"), Opt("无损 · 999k", "999"))
                        ),
                        SetRow("musicAlt", "自动换源", "", toggle = true),
                        SetRow(
                            "", "清空音乐缓存", "点一下清掉", fixed = "点一下清掉",
                            onAction = { clearCacheNow() }
                        )
                    ),
                    "苹果CMS 接口只在你手动填了独立接口时才生效；音乐来源 / 音质 / 自动换源作用于「音乐」页的在线音源。"
                )
            )
        }

        "字幕与弹幕" -> listOf(
            SetPanel(
                "在线字幕", "doc",
                listOf(
                    SetRow("assrtToken", "assrt 射手 Token", "未配置", input = true),
                    SetRow("osubKey", "OpenSubtitles Key", "未配置", input = true),
                    SetRow(
                        "subSize", "字幕字号", "",
                        listOf(Opt("小", "18"), Opt("标准", "20"), Opt("大", "24"), Opt("特大", "28"))
                    ),
                    SetRow("", "怎么用", "", info = true, fixed = "播放器 → 字幕 → 在线字幕")
                ),
                ""
            ),
            SetPanel(
                "弹幕", "layers",
                listOf(
                    SetRow("", "弹幕源", "", info = true, fixed = "内置默认 · 4 个源联合"),
                    SetRow(
                        "danmakuSize", "弹幕字号", "",
                        listOf(Opt("小", "15"), Opt("标准", "17"), Opt("大", "20"), Opt("特大", "24"))
                    ),
                    SetRow("danmakuApi", "自定义弹幕接口", "留空 = 用内置候选", input = true)
                ),
                "两项都在播放器里生效：字幕走「播放器 → 字幕 → 在线字幕」，弹幕按内置候选联合请求（多个源合并去重）。"
            )
        )

        "网络与搜索" -> listOf(
            SetPanel(
                "搜索", "cloud",
                listOf(
                    SetRow(
                        "searchThreads", "搜索并发线程", "",
                        listOf(
                            Opt("2 线程", "2"), Opt("4 线程", "4"), Opt("6 线程", "6"),
                            Opt("8 线程", "8"), Opt("12 线程", "12"), Opt("16 线程", "16")
                        )
                    ),
                    SetRow("searchMode", "搜索匹配方式", "", opts("模糊匹配", "精确匹配")),
                    SetRow("searchHistOn", "记住搜索历史", "", toggle = true),
                    SetRow(
                        "searchHistMax", "搜索历史上限", "",
                        listOf(
                            Opt("10 条", "10"), Opt("20 条", "20"), Opt("30 条", "30"),
                            Opt("50 条", "50"), Opt("100 条", "100")
                        )
                    ),
                    SetRow("", "清空搜索历史", "点一下清掉", fixed = "点一下清掉",
                        onAction = { clearSearchHistNow() })
                ),
                "搜索线程越多并发越高，默认 6；老盒子建议 4~6。精确匹配会过滤掉片名不含关键词的结果。"
            ),
            SetPanel(
                "网络与直播引擎", "server",
                listOf(
                    SetRow(
                        "doh", "安全 DNS（DoH）", "",
                        listOf(
                            Opt("关闭（系统 DNS）", "off"), Opt("阿里 DNS", "alidns"),
                            Opt("腾讯 DNS", "dnspod"), Opt("360 DNS", "360")
                        )
                    ),
                    SetRow("p2pOn", "P2P 直播引擎", "", toggle = true),
                    SetRow("", "P2P 引擎状态", "", info = true,
                        fixed = if (prefOn(prefs, "p2pOn")) "已开启 · TVBus 兼容层" else "已关闭")
                ),
                "安全 DNS 走加密查询解析片源与接口域名；P2P 引擎开启后支持 p2p://、tvbus://、jp:// 直播协议。"
            )
        )

        "存储与同步" -> listOf(
            SetPanel(
                "本地缓存", "download",
                listOf(
                    SetRow("videoCache", "视频磁盘缓存", "", toggle = true),
                    SetRow("", "缓存管理", "", fixed = "点一下清空",
                        onAction = { clearCacheNow() }),
                    SetRow(
                        "cacheDays", "缓存保留天数", "",
                        listOf(
                            Opt("永久", "0"), Opt("3 天", "3"),
                            Opt("7 天", "7"), Opt("30 天", "30")
                        )
                    ),
                    SetRow("imgCache", "图片缓存", "", toggle = true)
                ),
                "视频磁盘缓存会把看过的分片存到本机（上限 512MB，自动淘汰）；缓存管理可一键清空海报 / 爬虫 / 视频缓存。"
            ),
            SetPanel(
                "网络存储 · WebDAV", "cloud",
                listOf(
                    SetRow("davUrl", "服务器地址", "https://…", input = true),
                    SetRow("davUser", "账号", "", input = true),
                    SetRow("davPass", "密码", "", input = true),
                    SetRow("davMusic", "音乐目录", "默认 /音乐", input = true),
                    SetRow("", "连接测试", "",
                        fixed = davText.ifEmpty { "点一下测试" },
                        onAction = {
                            davText = "测试中…"
                            scope.launch {
                                val r = engine.await(
                                    "dav",
                                    JSONObject().put("path", "/")
                                )
                                davText = when {
                                    r == null -> "连接失败"
                                    !r.optBoolean("ok", true) -> "失败：" + r.optString("error")
                                    else -> "连接成功"
                                }
                            }
                        })
                ),
                "填好地址与账号后，顶栏「云盘」直接浏览视频文件；「音乐目录」是音乐页选「云盘音乐」时读的路径。"
            )
        )

        "软件更新" -> listOf(
            SetPanel(
                "软件更新", "download",
                listOf(
                    SetRow(
                        "", "当前版本", info = true,
                        fixed = meta.optString("version", "V2.6.0") + " · " + meta.optString("appName", "Possi")
                    ),
                    SetRow(
                        "__update", "检查更新", "",
                        fixed = updateText.ifEmpty { "从 GitHub 取最新 Release" },
                        actionText = "检查",
                        onAction = {
                            if (!busy) {
                                busy = true
                                updateText = "正在检查…"
                                scope.launch {
                                    val r = engine.await("update", org.json.JSONObject().put("product", "tv"))
                                    busy = false
                                    updateText = when {
                                        r == null -> "检查失败"
                                        !r.optBoolean("ok") -> "检查失败：" + r.optString("error")
                                        else -> {
                                            val tag = r.optString("tag")
                                            val latestVer = r.optString("version").trimStart('v', 'V')
                                            val cur2 = meta.optString("version").trimStart('v', 'V')
                                            if (tag.isEmpty()) "没取到版本号"
                                            else "最新 $tag" + (if (latestVer == cur2) " · 已是最新" else " · 有新版")
                                        }
                                    }
                                }
                            }
                        }
                    )
                ),
                "从 GitHub Release 取最新版本号，与当前安装版本对比，点确认键开始检查。"
            )
        )

        else -> listOf(
            SetPanel(
                "系统", "info",
                listOf(
                    SetRow("resumeOn", "记录继续观看", "", toggle = true),
                    SetRow("startPage", "启动页", "", opts("首页", "放映厅", "云盘")),
                    SetRow("bootStart", "开机自启", "", toggle = true)
                ),
                "启动页只决定冷启动 / 开机自启后落到哪一页，不影响返回栈；「记录继续观看」关闭后不再写入本地播放进度。"
            ),
            SetPanel(
                "关于与更新", "info",
                listOf(
                    SetRow("", "应用", "", info = true,
                        fixed = meta.optString("appName", "Possi") + " · " + meta.optString("version", "V2.6.0")),
                    SetRow("", "界面", "", info = true, fixed = "电视端原生界面（Compose）"),
                    SetRow("", "数据层", "", info = true, fixed = "隐藏 WebView 跑 api.js，与网页版同一份源适配"),
                    SetRow("", "站点", "", info = true,
                        fixed = meta.optString("siteName").ifEmpty { "未选择" } + " · " + meta.optString("siteCount", "")),
                    SetRow("", "引擎", "", info = true, fixed = "Possi Engine v1 · native-engine.js"),
                    SetRow(
                        "__update", "检查更新", "",
                        fixed = updateText.ifEmpty { "从 GitHub 取最新 Release" },
                        onAction = {
                            if (!busy) {
                                busy = true
                                updateText = "正在检查…"
                                scope.launch {
                                    val r = engine.await("update", JSONObject().put("product", "tv"))
                                    busy = false
                                    updateText = when {
                                        r == null -> "检查失败"
                                        !r.optBoolean("ok") -> "检查失败：" + r.optString("error")
                                        else -> {
                                            val tag = r.optString("tag")
                                            val latestVer = r.optString("version").trimStart('v', 'V')
                                            val cur2 = meta.optString("version").trimStart('v', 'V')
                                            if (tag.isEmpty()) "没取到版本号"
                                            else "最新 $tag" + (if (latestVer == cur2) " · 已是最新" else " · 有新版")
                                        }
                                    }
                                }
                            }
                        }
                    )
                ),
                "原生界面只负责画与焦点，取源、解析、起播全部走引擎，和网页版同一套源适配。"
            )
        )
    }

    val panels = panelsFor(SET_TABS[tab].label)

    /* 切页后回正文第一行；进页那一次落在左列当前项上（和网页版一致） */
    RequestFocusWhenReady(navFocus[initialTab.coerceIn(0, SET_TABS.size - 1)])

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sheetW = minOf(maxWidth * 0.7f, rem.r(146f))
        val sheetH = minOf(maxHeight * 0.88f, rem.r(94f))

        // 幕布：40% 黑，压住背后页面的噪点
        Box(Modifier.fillMaxSize().background(Color(0x66000000)))

        Column(
            Modifier
                .align(Alignment.Center)
                .width(sheetW)
                .height(sheetH)
                .clip(RoundedCornerShape(rem.r(1.8f)))
                .background(SetSheetBg)
                .border(1.dp, SetSheetLine, RoundedCornerShape(rem.r(1.8f)))
                .padding(horizontal = rem.r(1.25f), vertical = rem.r(1.15f))
        ) {
            /* 头部：头像 + 名字 + 关闭 */
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = rem.r(0.55f), end = rem.r(0.55f),
                        top = rem.r(0.2f), bottom = rem.r(0.75f)
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                UserAvatar(rem, rem.r(2.3f))
                Text(
                    "Possi 用户",
                    modifier = Modifier.padding(start = rem.r(0.8f)),
                    color = Tok.ink,
                    fontSize = rem.sp(1.02f),
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.weight(1f))
                var closeOn by remember { mutableStateOf(false) }
                Box(
                    Modifier
                        .size(rem.r(2.2f))
                        .clip(CircleShape)
                        .background(if (closeOn) Color(0x24FFFFFF) else Color.Transparent)
                        .focusRequester(closeFocus)
                        .focusProperties { down = navFocus[0] }
                        .tvFocus(onClick = onClose) { closeOn = it },
                    contentAlignment = Alignment.Center
                ) {
                    SetIcon("close", rem.r(1.15f), if (closeOn) Color.White else Color(0x8CFFFFFF))
                }
            }

            Row(Modifier.fillMaxWidth().weight(1f)) {
                /* 左：导航 */
                Column(
                    Modifier
                        .width(rem.r(14.2f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(rem.r(1.2f)))
                        .background(SetSideBg)
                        .padding(horizontal = rem.r(0.7f), vertical = rem.r(1.2f))
                ) {
                    Text(
                        "设置",
                        modifier = Modifier.padding(start = rem.r(0.8f)),
                        color = Tok.ink,
                        fontSize = rem.sp(1.2f),
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.02.em
                    )
                    Spacer(Modifier.height(rem.r(0.8f)))
                    var navIdx = 0
                    SET_NAV.forEachIndexed { gi, group ->
                        if (group.first.isNotEmpty()) {
                            Text(
                                group.first,
                                modifier = Modifier.padding(
                                    start = rem.r(0.8f),
                                    top = if (gi == 0) 0.dp else rem.r(0.8f),
                                    bottom = rem.r(0.2f)
                                ),
                                color = Color(0x66FFFFFF),
                                fontSize = rem.sp(0.82f),
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.08.em
                            )
                        }
                        group.second.forEach { t ->
                            val i = navIdx++
                            var on by remember(t.label) { mutableStateOf(false) }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(rem.r(3f))
                                    .clip(RoundedCornerShape(rem.r(0.7f)))
                                    .background(
                                        when {
                                            on -> Color.White
                                            i == tab -> Color(0x1FFFFFFF)
                                            else -> Color.Transparent
                                        }
                                    )
                                    .focusRequester(navFocus[i])
                                    .focusProperties {
                                        up = if (i > 0) navFocus[i - 1] else closeFocus
                                        down = if (i < navFocus.size - 1) navFocus[i + 1]
                                        else FocusRequester.Default
                                        right = firstRow
                                    }
                                    .tvFocus(onClick = { tab = i }) { on = it }
                                    .padding(horizontal = rem.r(0.8f)),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SetIcon(t.icon, rem.r(1.1f), if (on) SetFocusInk else Color(0x7AFFFFFF))
                                Text(
                                    t.label,
                                    modifier = Modifier.padding(start = rem.r(0.8f)),
                                    color = if (on) SetFocusInk else Color(0xCCFFFFFF),
                                    fontSize = rem.sp(0.98f),
                                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.width(rem.r(0.65f)))

                /* 右：正文（面板卡 + 两列行） */
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                ) {
                    var focusAssigned = false
                    panels.forEach { panel ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = rem.r(1.2f))
                                .clip(RoundedCornerShape(rem.r(1.1f)))
                                .background(SetPanelBg)
                                .border(1.dp, SetPanelLine, RoundedCornerShape(rem.r(1.1f)))
                                .padding(
                                    start = rem.r(1.1f), end = rem.r(1.1f),
                                    top = rem.r(0.75f), bottom = rem.r(0.4f)
                                )
                        ) {
                            Row(
                                Modifier.padding(bottom = rem.r(0.2f)),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SetIcon(panel.icon, rem.r(1.1f), Color(0x9EFFFFFF))
                                Text(
                                    panel.title,
                                    modifier = Modifier.padding(start = rem.r(0.6f)),
                                    color = SetRowText,
                                    fontSize = rem.sp(1f),
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            panel.rows.chunked(2).forEach { pair ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(rem.r(1.4f))
                                ) {
                                    pair.forEachIndexed { k, row ->
                                        val req = if (!focusAssigned && !row.info) {
                                            focusAssigned = true
                                            firstRow
                                        } else null
                                        SettingsRow(
                                            rem, row,
                                            value = rowValue(prefs, row, meta),
                                            modifier = Modifier.weight(1f),
                                            requester = req
                                        ) { patch -> save(patch) }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                            if (panel.note.isNotEmpty()) {
                                Text(
                                    panel.note,
                                    modifier = Modifier.padding(top = rem.r(0.5f), bottom = rem.r(0.35f)),
                                    color = Color(0x70FFFFFF),
                                    fontSize = rem.sp(0.92f),
                                    lineHeight = rem.sp(1.55f * 0.92f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 头像：网页版是 img/avatar.png，这里用同一套粉/绿双色渐变画个圆 */
@Composable
private fun UserAvatar(rem: Rem, size: androidx.compose.ui.unit.Dp) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(
                androidx.compose.ui.graphics.Brush.linearGradient(
                    listOf(Color(0xFFF7B6D2), Color(0xFFDCDCDE), Color(0xFF8BE0C4))
                )
            )
            .border(1.5.dp, Color(0x29FFFFFF), CircleShape)
    )
}

/** 行的值显示：选项行回显当前档位，输入行回显已存的值，信息行直接用固定文案 */
private fun rowValue(prefs: JSONObject, row: SetRow, meta: JSONObject): String {
    /* 「当前站点」直接跟引擎算出来的 activeSite 走：prefs.siteKey 指向的站点
       在配置里被换掉时，顶栏和设置页会显示成两个不同的名字 */
    if (row.key == "siteKey") {
        val t = meta.optString("sourceText")
        if (t.isNotEmpty()) return t
    }
    if (row.fixed.isNotEmpty()) return row.fixed
    if (row.input) return prefs.optString(row.key, "")
    /* 开关行没有 opts，必须单独读布尔值：以前这里直接落进 opts == null 的分支，
       存下去的值永远回显成「关」，看着就像点了没反应 */
    if (row.toggle) {
        val v = prefs.opt(row.key)
        return when (v) {
            is Boolean -> if (v) "开" else "关"
            null, JSONObject.NULL -> "关"
            else -> if (v.toString() == "true" || v.toString() == "开") "开" else "关"
        }
    }
    if (row.opts == null) return ""
    val raw = if (prefs.has(row.key)) prefs.opt(row.key) else null
    for (o in row.opts) {
        if (looseEq(o.value, raw)) return o.label
    }
    return row.opts.firstOrNull()?.label ?: ""
}

/** 开关型偏好：Boolean / "1" / "true" / "开" 都算开 */
private fun prefOn(prefs: JSONObject, key: String): Boolean {
    val v = prefs.opt(key)
    return when (v) {
        is Boolean -> v
        null, JSONObject.NULL -> false
        else -> v.toString() == "true" || v.toString() == "1" || v.toString() == "开"
    }
}

private fun looseEq(a: Any, b: Any?): Boolean {    if (b == null || b == JSONObject.NULL) return false
    if (a is Boolean) return b is Boolean && a == b
    if (a is Int) {
        val n = when (b) {
            is Int -> b
            is Double -> b.toInt()
            is String -> b.toIntOrNull()
            else -> null
        }
        return n == a
    }
    return a.toString() == b.toString()
}

@Composable
private fun SettingsRow(
    rem: Rem,
    row: SetRow,
    value: String,
    modifier: Modifier = Modifier,
    requester: FocusRequester? = null,
    onSave: (JSONObject) -> Unit
) {
    val ctx = LocalContext.current
    val act = ctx as? Activity
    var focus by remember { mutableStateOf(false) }
    val interactive = !row.info
    val shape = RoundedCornerShape(rem.r(0.5f))

    fun activate() {
        when {
            row.toggle -> onSave(JSONObject().put(row.key, value != "开"))
            row.opts != null && row.opts.isNotEmpty() -> {
                val idx = row.opts.indexOfFirst { it.label == value }
                val next = if (idx < 0) row.opts[0] else row.opts[(idx + 1) % row.opts.size]
                onSave(JSONObject().put(row.key, next.value))
            }
            row.input -> act?.let {
                NativeInput.show(it, row.label, row.hint, value, "") { text ->
                    if (text != null) onSave(JSONObject().put(row.key, text.trim()))
                }
            }
            else -> row.onAction?.invoke()
        }
    }

    Box(
        modifier
            .height(rem.r(3.05f))
            .then(if (requester != null) Modifier.focusRequester(requester) else Modifier)
            .clip(shape)
            .background(if (focus) SetFocusBg else Color.Transparent)
            .border(
                if (focus) rem.r(0.11f) else 0.dp,
                if (focus) SetFocusInk else Color.Transparent,
                shape
            )
            .then(
                if (interactive) Modifier.tvFocus(onClick = { activate() }) { focus = it }
                else Modifier
            )
            .padding(horizontal = rem.r(0.5f))
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                row.label,
                modifier = Modifier.weight(1f),
                color = when {
                    focus -> SetFocusInk
                    row.info -> Color(0x99FFFFFF)
                    else -> SetRowText
                },
                fontSize = rem.sp(1f),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (row.toggle) {
                SetSwitch(rem, on = value == "开", focused = focus)
            } else if (value.isNotEmpty()) {
                Text(
                    value,
                    modifier = Modifier
                        .padding(start = rem.r(0.8f))
                        .widthIn(max = rem.r(11f)),
                    color = if (focus) SetFocusValue else SetRowValue,
                    fontSize = rem.sp(0.95f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (interactive && !row.toggle) {
                ChevronGlyph(rem.r(0.9f), if (focus) SetFocusInk else SetRowChev)
            }
        }
        // 行底分隔线（web 里是 .srow::after）
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(1.dp)
                .background(SetRowLine)
        )
    }
}

/** iOS 风格拨钮：3rem × 1.7rem，开 = #34c759，关 = 半透明白 */
@Composable
private fun SetSwitch(rem: Rem, on: Boolean, focused: Boolean) {
    val knob = rem.r(1.36f)
    val shape = RoundedCornerShape(percent = 50)
    Box(
        Modifier
            .padding(start = rem.r(0.8f))
            .width(rem.r(3f))
            .height(rem.r(1.7f))
            .clip(shape)
            .background(if (on) SetSwitchOn else SetSwitchOff)
            .then(
                if (focused) Modifier.border(1.5.dp, SetFocusInk, shape) else Modifier
            ),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(
            Modifier
                .padding(horizontal = rem.r(0.17f))
                .size(knob)
                .clip(CircleShape)
                .background(Color.White)
        )
    }
}

/** 行尾的 › */
@Composable
private fun ChevronGlyph(size: androidx.compose.ui.unit.Dp, color: Color) {
    Canvas(Modifier.padding(start = 4.dp).size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.16f
        drawLine(
            color,
            Offset(w * 0.34f, h * 0.16f),
            Offset(w * 0.68f, h * 0.5f), sw,
            androidx.compose.ui.graphics.StrokeCap.Round
        )
        drawLine(
            color,
            Offset(w * 0.68f, h * 0.5f),
            Offset(w * 0.34f, h * 0.84f), sw,
            androidx.compose.ui.graphics.StrokeCap.Round
        )
    }
}

/** 设置页的小图标：24 栅格简化成几笔线，1.1rem 下够用就行 */
@Composable
private fun SetIcon(name: String, size: androidx.compose.ui.unit.Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.1f
        fun ln(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(
                color,
                Offset(w * x1, h * y1),
                Offset(w * x2, h * y2), sw,
                androidx.compose.ui.graphics.StrokeCap.Round
            )
        }
        when (name) {
            "monitor" -> {
                drawRoundRect(
                    color,
                    topLeft = Offset(w * 0.08f, h * 0.14f),
                    size = Size(w * 0.84f, h * 0.58f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.12f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw)
                )
                ln(0.5f, 0.72f, 0.5f, 0.88f)
                ln(0.28f, 0.9f, 0.72f, 0.9f)
            }
            "layers" -> {
                ln(0.5f, 0.12f, 0.9f, 0.32f)
                ln(0.9f, 0.32f, 0.5f, 0.52f)
                ln(0.5f, 0.52f, 0.1f, 0.32f)
                ln(0.1f, 0.32f, 0.5f, 0.12f)
                ln(0.12f, 0.62f, 0.5f, 0.82f)
                ln(0.5f, 0.82f, 0.88f, 0.62f)
            }
            "server" -> {
                drawRoundRect(
                    color,
                    topLeft = Offset(w * 0.12f, h * 0.14f),
                    size = Size(w * 0.76f, h * 0.3f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.1f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw)
                )
                drawRoundRect(
                    color,
                    topLeft = Offset(w * 0.12f, h * 0.56f),
                    size = Size(w * 0.76f, h * 0.3f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.1f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw)
                )
                drawCircle(color, w * 0.055f, Offset(w * 0.27f, h * 0.29f))
                drawCircle(color, w * 0.055f, Offset(w * 0.27f, h * 0.71f))
            }
            "doc" -> {
                drawRoundRect(
                    color,
                    topLeft = Offset(w * 0.18f, h * 0.1f),
                    size = Size(w * 0.64f, h * 0.8f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.08f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw)
                )
                ln(0.32f, 0.36f, 0.68f, 0.36f)
                ln(0.32f, 0.54f, 0.68f, 0.54f)
                ln(0.32f, 0.72f, 0.54f, 0.72f)
            }
            "cloud" -> {
                drawCircle(
                    color, w * 0.16f, Offset(w * 0.34f, h * 0.5f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw)
                )
                drawCircle(
                    color, w * 0.2f, Offset(w * 0.56f, h * 0.44f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw)
                )
                drawCircle(
                    color, w * 0.14f, Offset(w * 0.74f, h * 0.56f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw)
                )
                ln(0.28f, 0.74f, 0.74f, 0.74f)
            }
            "download" -> {
                ln(0.5f, 0.12f, 0.5f, 0.58f)
                ln(0.3f, 0.4f, 0.5f, 0.6f)
                ln(0.7f, 0.4f, 0.5f, 0.6f)
                ln(0.2f, 0.84f, 0.8f, 0.84f)
            }
            "info" -> {
                drawCircle(
                    color, w * 0.38f, Offset(w * 0.5f, h * 0.5f),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(sw)
                )
                drawCircle(color, w * 0.055f, Offset(w * 0.5f, h * 0.32f))
                ln(0.5f, 0.46f, 0.5f, 0.7f)
            }
            "close" -> {
                ln(0.24f, 0.24f, 0.76f, 0.76f)
                ln(0.76f, 0.24f, 0.24f, 0.76f)
            }
        }
    }
}
