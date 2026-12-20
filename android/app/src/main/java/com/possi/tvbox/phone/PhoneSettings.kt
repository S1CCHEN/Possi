package com.possi.tvbox.phone

import android.app.Activity
import android.content.Context
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.possi.tvbox.DataEngine
import com.possi.tvbox.DataEngineHolder
import com.possi.tvbox.PossiToast
import com.possi.tvbox.ScanUiStyler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/* ==========================================================================
   设置 / 我的 · 真搭线
   --------------------------------------------------------------------------
   PhoneEngine：把 TV 原生界面那套隐藏 WebView 数据引擎（DataEngine）挂进手机版，
   网页版 api.js / data.js 原样复用 → 饭太硬源、多仓、WebDAV、更新检查都是真的。
   PhoneSheet：源仓库（真实站点/仓库切换）、云盘（真实 WebDAV 目录）、
   软件更新（GitHub 最新 Release）、关于（真实版本号）——不再有只弹 toast 的假按钮。
   ========================================================================== */

object PhoneEngine {
    @Volatile
    private var inst: DataEngine? = null

    /** 挂上引擎（幂等）。传入 Activity context 时会往 decorView 塞一个 1x1 隐藏 WebView。 */
    fun ensure(ctx: Context): DataEngine? {
        val app = ctx.applicationContext
        /* 代理服务要在任何 spider 调用之前就起来（和 TV 端 MainActivity 一致）：
           玩偶哥哥等 spider 的 ProxyOrigin.getUrl() 会扫 9978~9999 找宿主服务，找不到就把
           弹幕 / 网盘代理地址写成 127.0.0.1:-1，后续再怎么补端口也拿不到数据。 */
        runCatching { com.possi.tvbox.ProxyServer.start() }
        DataEngineHolder.context = app
        /* 手机一屏十几张海报：图片并发从 TV 的 4 提到 8（配合 OkHttp 连接池），首页出图明显快 */
        runCatching { com.possi.tvbox.NetImages.setConcurrency(8) }
        inst?.let { return it }
        val act = ctx as? Activity
        val e = DataEngine(app)
        if (act != null) {
            val root = act.window.decorView as? ViewGroup
            if (root != null) {
                e.attach(root)
                runCatching {
                    val wv = root.getChildAt(root.childCount - 1)
                    wv.translationX = -400f
                    wv.translationY = -400f
                }
            }
        }
        inst = e
        return e
    }

    suspend fun await(name: String, args: JSONObject = JSONObject(), timeoutMs: Long = 30_000L): JSONObject? {
        /* 引擎 WebView 是首帧画完才挂的（不占启动关键路径）：这里等它就绪，最多 3 秒 */
        var waited = 0L
        while (inst == null && waited < 3000L) {
            kotlinx.coroutines.delay(25)
            waited += 25
        }
        val e = inst ?: return null
        /* 必须带超时：引擎那边若回调没回来（源码站超时 / 蜘蛛抛错），不带超时的 await 会永远挂住，
           界面就卡在骨架屏或「正在获取播放地址…」，点多少次都没反应。超时返 null 让上层显示重试。 */
        return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { e.await(name, args) }
    }

    /** 流式调用（搜索按站点陆续回包）：onUpdate 每次回包都会调，final:true 收尾 */
    fun request(name: String, args: JSONObject = JSONObject(), onUpdate: (JSONObject) -> Unit) {
        inst?.request(name, args, onUpdate)
    }
}

object PhonePrefs {
    private const val SP = "possi_phone"
    private fun sp(ctx: Context) = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)

    fun glassBlur(ctx: Context): Boolean = sp(ctx).getBoolean("glass_blur", true)
    fun setGlassBlur(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("glass_blur", v).apply() }

    fun themeMode(ctx: Context): String = sp(ctx).getString("theme_mode", "跟随系统") ?: "跟随系统"
    fun setThemeMode(ctx: Context, v: String) { sp(ctx).edit().putString("theme_mode", v).apply() }

    fun fxMode(ctx: Context): String = sp(ctx).getString("fx_mode", "自动") ?: "自动"
    fun setFxMode(ctx: Context, v: String) { sp(ctx).edit().putString("fx_mode", v).apply() }

    fun perfMode(ctx: Context): String = sp(ctx).getString("perf_mode", "自动") ?: "自动"
    fun setPerfMode(ctx: Context, v: String) { sp(ctx).edit().putString("perf_mode", v).apply() }

    fun screenScale(ctx: Context): String = sp(ctx).getString("screen_scale", "默认") ?: "默认"
    fun setScreenScale(ctx: Context, v: String) { sp(ctx).edit().putString("screen_scale", v).apply() }

    /** 画面比例可选值（播放页「更多」与设置页共用同一套） */
    val screenScaleOptions: List<String> = listOf("默认", "16:9", "4:3", "拉伸", "裁剪")
    fun nextScreenScale(cur: String): String {
        val i = screenScaleOptions.indexOf(cur).let { if (it < 0) 0 else it }
        return screenScaleOptions[(i + 1) % screenScaleOptions.size]
    }

    fun bufferSec(ctx: Context): Int = sp(ctx).getInt("buffer_sec", 15).coerceIn(8, 40)
    fun setBufferSec(ctx: Context, v: Int) { sp(ctx).edit().putInt("buffer_sec", v).apply() }

    fun defaultSpeed(ctx: Context): Float = sp(ctx).getFloat("default_speed", 1.0f)
    fun setDefaultSpeed(ctx: Context, v: Float) { sp(ctx).edit().putFloat("default_speed", v).apply() }

    fun subSize(ctx: Context): Int = sp(ctx).getInt("sub_size", 20).coerceIn(14, 32)
    fun setSubSize(ctx: Context, v: Int) { sp(ctx).edit().putInt("sub_size", v).apply() }

    fun autoNext(ctx: Context): Boolean = sp(ctx).getBoolean("auto_next", true)
    fun setAutoNext(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("auto_next", v).apply() }

    /* ---- 飞牛 fnOS 云盘账号（本地保存，与 WebDAV 配置并存） ---- */
    fun fnUrl(ctx: Context): String = sp(ctx).getString("fn_url", "") ?: ""
    fun fnUser(ctx: Context): String = sp(ctx).getString("fn_user", "") ?: ""
    fun fnPass(ctx: Context): String = sp(ctx).getString("fn_pass", "") ?: ""
    fun fnLoggedIn(ctx: Context): Boolean = fnUrl(ctx).isNotEmpty() && fnUser(ctx).isNotEmpty() && fnPass(ctx).isNotEmpty()
    fun setFnAccount(ctx: Context, url: String, user: String, pass: String) {
        sp(ctx).edit().putString("fn_url", url).putString("fn_user", user).putString("fn_pass", pass).apply()
    }
    fun clearFnAccount(ctx: Context) {
        sp(ctx).edit().remove("fn_url").remove("fn_user").remove("fn_pass").apply()
    }
    fun fnHost(ctx: Context): String = fnUrl(ctx).removePrefix("http://").removePrefix("https://").trimEnd('/')

    /** 手机性能自动检测：低内存设备 / 可用内存小于 6GB / 核心数 ≤ 4 判为「兼容模式」 */
    fun lowPerf(ctx: Context): Boolean {
        return runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return false
            val mi = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            val ramGb = mi.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)
            val cores = Runtime.getRuntime().availableProcessors()
            am.isLowRamDevice || ramGb < 6.0 || cores <= 4
        }.getOrDefault(false)
    }

    fun perfSummary(ctx: Context): String {
        val cores = Runtime.getRuntime().availableProcessors()
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val mi = android.app.ActivityManager.MemoryInfo()
        am?.getMemoryInfo(mi)
        val ram = ((mi.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)) * 10).toInt() / 10.0
        return "${cores} 核 · ${ram}GB"
    }
}

object PhoneTheme {
    fun systemDark(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    /** 把 SharedPreferences 里的明暗 / 界面特效 / 性能优化落到全局 Compose 状态 */
    fun apply(ctx: Context) {
        val app = ctx.applicationContext
        phoneDark = when (PhonePrefs.themeMode(app)) {
            "浅色" -> false
            "深色" -> true
            else -> systemDark(app)
        }
        val low = PhonePrefs.lowPerf(app)
        phoneCompatMode = when (PhonePrefs.fxMode(app)) {
            "完整模式" -> false
            "兼容模式" -> true
            else -> low
        }
        phoneGlassBlur = !phoneCompatMode
        phonePerfFast = when (PhonePrefs.perfMode(app)) {
            "流畅优先" -> true
            "画质优先" -> false
            else -> low
        }
        /* 原生扫码层 / 原生 Toast 跟着手机版明暗主题走 */
        ScanUiStyler.setPhoneStyle(true, phoneDark)
        PossiToast.setPhoneStyle(true, phoneDark)
    }

    fun autoFxResolved(ctx: Context): String = if (PhonePrefs.lowPerf(ctx)) "兼容模式" else "完整模式"
}

private data class SheetSite(val key: String, val name: String, val kind: String, val searchable: Boolean)

@Composable
private fun SheetScaffold(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(PhoneBg)) {
        AmbientBackdrop()
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton("back", 46.dp, 20.dp, onClick = onClose)
                Spacer(Modifier.width(12.dp))
                Text(title, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            Box(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding()) { content() }
        }
    }
}

@Composable
private fun SheetCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth().glass(RoundedCornerShape(26.dp), CardFill, elevation = 8.dp)) {
        Column(Modifier.fillMaxWidth()) { content() }
    }
}

@Composable
private fun SheetDivider() {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(Hairline))
}

/** 二级页：source / dav / update / about */
@Composable
internal fun PhoneSheet(kind: String, onClose: () -> Unit, onToast: (String) -> Unit) {
    when (kind) {
        "source" -> SourcePanel(onClose, onToast)
        "dav" -> DavPanel(onClose, onToast)
        "update" -> UpdatePanel(onClose, onToast)
        else -> AboutPanel(onClose)
    }
}

/* ---------------- 源仓库（真实 meta + 多仓增删改 / 站点切换） ---------------- */

private data class RepoEntry(val id: String, val name: String, val url: String)

private fun repoNameFromUrl(url: String): String {
    val m = Regex("^https?://([^/]+)", RegexOption.IGNORE_CASE).find(url.trim())
    return m?.groupValues?.get(1) ?: "源仓库"
}

private fun reposToJson(list: List<RepoEntry>): JSONArray {
    val arr = JSONArray()
    for (r in list) arr.put(JSONObject().put("id", r.id).put("name", r.name).put("url", r.url))
    return arr
}

@Composable
private fun SourcePanel(onClose: () -> Unit, onToast: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf("") }
    var sourceText by remember { mutableStateOf("") }
    var repoUrl by remember { mutableStateOf("") }
    var repoId by remember { mutableStateOf("") }
    var siteKey by remember { mutableStateOf("") }
    var version by remember { mutableStateOf("") }
    var repos by remember { mutableStateOf(listOf<RepoEntry>()) }
    var sites by remember { mutableStateOf(listOf<SheetSite>()) }
    var busy by remember { mutableStateOf(false) }
    /* null = 列表；"add" = 新增；"edit" = 编辑某条仓库 */
    var editMode by remember { mutableStateOf<String?>(null) }
    var editId by remember { mutableStateOf("") }
    var editName by remember { mutableStateOf("") }
    var editUrl by remember { mutableStateOf("") }

    fun load() {
        scope.launch {
            // 触发一次 boot（会后台拉取多仓配置），配置到位前 sourceText 是「连接中…」，轮询等它落地
            PhoneEngine.await("boot")
            var m: JSONObject? = null
            for (tryIdx in 0 until 8) {
                m = PhoneEngine.await("meta")
                val st = m?.optString("sourceText") ?: ""
                val hasSites = (m?.optJSONArray("sites")?.length() ?: 0) > 0
                if (m != null && st.isNotEmpty() && st != "连接中…" && (hasSites || st == "未配置源")) break
                if (m != null && (st.endsWith("失败") || st == "未配置源")) break
                kotlinx.coroutines.delay(700)
            }
            loading = false
            if (m == null) { err = "数据引擎未就绪"; return@launch }
            if (!m.optBoolean("ok", true)) { err = m.optString("error", "读取源仓库失败"); return@launch }
            sourceText = m.optString("sourceText")
            repoUrl = m.optString("repoUrl")
            repoId = m.optString("repoId")
            siteKey = m.optString("siteKey")
            version = m.optString("version")
            val rl = mutableListOf<RepoEntry>()
            m.optJSONArray("repos")?.let { a ->
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    rl.add(RepoEntry(o.optString("id"), o.optString("name"), o.optString("url")))
                }
            }
            repos = rl
            val sl = mutableListOf<SheetSite>()
            m.optJSONArray("sites")?.let { a ->
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    if (!o.optBoolean("searchable")) continue
                    sl.add(SheetSite(o.optString("key"), o.optString("name"), o.optString("kind"), true))
                }
            }
            sites = sl
        }
    }
    LaunchedEffect(Unit) { load() }

    fun save(patch: JSONObject, okMsg: String, done: (() -> Unit)? = null) {
        if (busy) return
        busy = true
        scope.launch {
            val r = PhoneEngine.await("savePrefs", JSONObject().put("patch", patch))
            busy = false
            if (r != null && r.optBoolean("ok", true)) {
                onToast(okMsg)
                done?.invoke()
                load()
            } else onToast("保存失败：" + (r?.optString("error") ?: "引擎未响应"))
        }
    }

    fun openAdd() {
        editMode = "add"; editId = ""; editName = ""; editUrl = ""
    }

    fun openEdit(r: RepoEntry) {
        editMode = "edit"; editId = r.id; editName = r.name; editUrl = r.url
    }

    fun commitEdit() {
        val url = editUrl.trim()
        if (url.isEmpty()) { onToast("请输入源地址"); return }
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            onToast("地址需要以 http:// 或 https:// 开头"); return
        }
        val nm = editName.trim()
        val list = repos.toMutableList()
        val patch = JSONObject()
        if (editMode == "edit") {
            val idx = list.indexOfFirst { it.id == editId }
            if (idx < 0) { onToast("这条仓库已不存在"); editMode = null; return }
            val old = list[idx]
            val item = RepoEntry(old.id, nm.ifEmpty { repoNameFromUrl(url) }, url)
            list[idx] = item
            val active = old.id == repoId
            patch.put("repos", reposToJson(list))
            patch.put("repoId", if (active) item.id else repoId)
            if (active) {
                patch.put("tvbox", url)
                patch.put("siteKey", "")
            }
            save(patch, if (active) "已保存并重新载入：${item.name}" else "已保存：${item.name}") { editMode = null }
        } else {
            val dupIdx = list.indexOfFirst { it.url == url }
            val item: RepoEntry = if (dupIdx >= 0) {
                val old = list[dupIdx]
                RepoEntry(old.id, nm.ifEmpty { old.name.ifEmpty { repoNameFromUrl(url) } }, url).also { list[dupIdx] = it }
            } else {
                RepoEntry("r" + System.currentTimeMillis().toString(36), nm.ifEmpty { repoNameFromUrl(url) }, url).also { list.add(it) }
            }
            patch.put("repos", reposToJson(list))
            patch.put("repoId", item.id)
            patch.put("tvbox", url)
            patch.put("siteKey", "")
            save(patch, "已添加并启用：${item.name}") { editMode = null }
        }
    }

    fun switchRepo(r: RepoEntry) {
        if (busy) return
        if (r.id == repoId) { onToast("当前仓库：${r.name.ifEmpty { r.url }}"); return }
        save(JSONObject().put("repoId", r.id).put("tvbox", r.url).put("siteKey", ""), "已切换仓库：${r.name.ifEmpty { r.url }}")
    }

    fun removeRepo(r: RepoEntry) {
        if (busy) return
        val next = repos.filter { it.id != r.id }
        val wasActive = r.id == repoId
        val newId = when {
            next.isEmpty() -> ""
            wasActive -> next[0].id
            else -> repoId
        }
        val newTvbox = next.firstOrNull { it.id == newId }?.url ?: ""
        val patch = JSONObject().put("repos", reposToJson(next)).put("repoId", newId).put("tvbox", newTvbox)
        if (wasActive || next.isEmpty()) patch.put("siteKey", "")
        save(patch, "已删除「${r.name.ifEmpty { r.url }}」")
    }

    BackHandler(enabled = editMode != null) { editMode = null }

    SheetScaffold("源仓库", onClose) {
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在读取源仓库…", fontSize = 14.sp, color = InkFaint)
            }
            err.isNotEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(err, fontSize = 14.sp, color = InkFaint)
            }
            editMode != null -> {
                val mode = editMode ?: "add"
                SourceEditForm(
                    mode = mode,
                    name = editName, url = editUrl, busy = busy,
                    onName = { editName = it }, onUrl = { editUrl = it },
                    onCancel = { editMode = null },
                    onSave = { commitEdit() }
                )
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    SheetCard {
                        Column(Modifier.padding(16.dp)) {
                            Text("当前源", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkDim)
                            Spacer(Modifier.height(6.dp))
                            Text(sourceText.ifEmpty { "未配置源" }, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                            Spacer(Modifier.height(4.dp))
                            Text(repoUrl.ifEmpty { "未配置仓库地址" }, fontSize = 11.5.sp, color = InkFaint, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (version.isNotEmpty()) {
                                Text("引擎版本 $version", fontSize = 11.sp, color = InkGhost, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    }
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("源仓库（${repos.size}）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDim)
                        Spacer(Modifier.weight(1f))
                        Row(
                            modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(Accent)
                                .clickable(enabled = !busy) { openAdd() }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PhoneIcon("plus", 13.dp, OnAccent, stroke = 2.2f)
                            Spacer(Modifier.width(4.dp))
                            Text("添加地址", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = OnAccent)
                        }
                    }
                }
                item {
                    if (repos.isEmpty()) {
                        SheetCard {
                            Column(Modifier.padding(16.dp)) {
                                Text("还没有源仓库", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "点右上角「添加地址」填一个配置地址（json / txt），保存后自动载入。",
                                    fontSize = 11.5.sp, color = InkFaint, lineHeight = 17.sp
                                )
                            }
                        }
                    } else {
                        SheetCard {
                            repos.forEachIndexed { i, r ->
                                RepoRow(
                                    repo = r, selected = r.id == repoId, busy = busy,
                                    onSwitch = { switchRepo(r) },
                                    onEdit = { openEdit(r) },
                                    onDelete = { removeRepo(r) }
                                )
                                if (i != repos.lastIndex) SheetDivider()
                            }
                        }
                    }
                }
                if (sites.isNotEmpty()) {
                    item { Text("搜索站点（${sites.size}）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDim, modifier = Modifier.padding(start = 4.dp)) }
                    item {
                        SheetCard {
                            sites.forEachIndexed { i, s ->
                                PickRow(name = s.name.ifEmpty { s.key }, sub = "key · ${s.key}", selected = s.key == siteKey) {
                                    if (s.key != siteKey) save(JSONObject().put("siteKey", s.key), "已切换站点：${s.name}") else onToast("当前站点：${s.name}")
                                }
                                if (i != sites.lastIndex) SheetDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RepoRow(
    repo: RepoEntry, selected: Boolean, busy: Boolean,
    onSwitch: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier.weight(1f).clickable(enabled = !busy, onClick = onSwitch)
                .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(repo.name.ifEmpty { repo.url }, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (repo.url.isNotEmpty()) {
                    Text(repo.url, fontSize = 11.sp, color = InkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (selected) {
                Spacer(Modifier.width(8.dp))
                Box(Modifier.size(20.dp).clip(CircleShape).background(Accent), contentAlignment = Alignment.Center) {
                    PhoneIcon("check", 12.dp, OnAccent, stroke = 2.4f)
                }
            }
        }
        RepoAction("edit", enabled = !busy, onClick = onEdit)
        RepoAction("trash", enabled = !busy, onClick = onDelete, endPadding = 6.dp)
    }
}

@Composable
private fun RepoAction(icon: String, enabled: Boolean, endPadding: Dp = 0.dp, onClick: () -> Unit) {
    Box(
        Modifier.padding(end = endPadding).size(40.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        PhoneIcon(icon, 17.dp, if (enabled) InkDim else InkGhost)
    }
}

@Composable
private fun SourceEditForm(
    mode: String, name: String, url: String, busy: Boolean,
    onName: (String) -> Unit, onUrl: (String) -> Unit,
    onCancel: () -> Unit, onSave: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            if (mode == "add") "添加源仓库" else "编辑源仓库",
            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDim, modifier = Modifier.padding(start = 4.dp)
        )
        SheetCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DavInput("名称", name, "给这个源仓库起个名字（可留空）", uri = false, onChange = onName)
                DavInput("源地址", url, "https://example.com/config.json", onChange = onUrl)
            }
        }
        Text(
            "支持 TVBox 配置地址（json / txt），需要以 http:// 或 https:// 开头；名称留空时用域名代替。",
            fontSize = 11.5.sp, color = InkFaint, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 4.dp)
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(25.dp)).background(InkFill)
                    .clickable { onCancel() },
                contentAlignment = Alignment.Center
            ) {
                Text("取消", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ink)
            }
            Box(
                Modifier.weight(1.6f).height(50.dp).clip(RoundedCornerShape(25.dp)).background(Accent)
                    .clickable(enabled = !busy) { onSave() },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (busy) "保存中…" else if (mode == "add") "添加并启用" else "保存修改",
                    fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = OnAccent
                )
            }
        }
    }
}

@Composable
private fun PickRow(name: String, sub: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, fontSize = 11.sp, color = InkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (selected) {
            Box(Modifier.size(22.dp).clip(CircleShape).background(Accent), contentAlignment = Alignment.Center) {
                PhoneIcon("check", 13.dp, OnAccent, stroke = 2.4f)
            }
        } else {
            Box(Modifier.size(22.dp).clip(CircleShape).background(InkFill))
        }
    }
}

/* ---------------- 云盘（飞牛 fnOS 原生登录 / WebDAV 目录浏览） ---------------- */

private data class DavEntry(val name: String, val path: String, val isDir: Boolean, val ext: String)

@Composable
private fun DavInput(
    label: String, value: String, placeholder: String, password: Boolean = false,
    uri: Boolean = true,
    onChange: (String) -> Unit
) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkDim)
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(14.dp)).background(InkFill).padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            if (value.isEmpty()) Text(placeholder, fontSize = 14.sp, color = InkFaint, maxLines = 1)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium),
                cursorBrush = SolidColor(Ink),
                visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = when {
                        password -> KeyboardType.Password
                        uri -> KeyboardType.Uri
                        else -> KeyboardType.Text
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun CloudSeg(label: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(17.dp))
            .background(if (active) Accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, fontSize = 13.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) OnAccent else InkDim
        )
    }
}

@Composable
private fun CloudTopRow(
    path: String,
    stackNotEmpty: Boolean,
    onUp: () -> Unit,
    rightLabel: String,
    onRight: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (path.isNotEmpty() && stackNotEmpty) {
            Text(
                "← 上一级",
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDim,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onUp() }.padding(horizontal = 8.dp, vertical = 6.dp)
            )
            Text("/${path.trim('/')}", fontSize = 12.sp, color = InkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        } else {
            Spacer(Modifier.weight(1f))
        }
        if (rightLabel.isNotEmpty()) {
            Text(
                rightLabel,
                fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDim,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onRight() }.padding(horizontal = 8.dp, vertical = 6.dp)
            )
        }
    }
}

/* ============ 云盘容器：飞牛 fnOS 登录 ｜ WebDAV ============ */

@Composable
private fun DavPanel(onClose: () -> Unit, onToast: (String) -> Unit) {
    val ctx = LocalContext.current
    var mode by remember {
        mutableStateOf(
            if (PhonePrefs.fnLoggedIn(ctx)) "fn"
            else if (PhonePrefs.fnUrl(ctx).isNotEmpty()) "fn"
            else "fn"
        )
    }
    SheetScaffold("云盘", onClose) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    Modifier.glass(RoundedCornerShape(19.dp), CardFill, elevation = 4.dp).padding(4.dp)
                ) {
                    CloudSeg("飞牛 fnOS", mode == "fn") { mode = "fn" }
                    CloudSeg("WebDAV", mode == "dav") { mode = "dav" }
                }
            }
            if (mode == "fn") FnDriveBody(onToast) else WebDavBody(onToast)
        }
    }
}

/* ============ 飞牛 fnOS 登录 + 真实目录浏览 / 视频播放 ============ */

@Composable
private fun FnDriveBody(onToast: (String) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var loggedIn by remember { mutableStateOf(PhonePrefs.fnLoggedIn(ctx)) }
    var showForm by remember { mutableStateOf(!PhonePrefs.fnLoggedIn(ctx)) }
    var saving by remember { mutableStateOf(false) }
    var urlIn by remember { mutableStateOf(PhonePrefs.fnUrl(ctx)) }
    var userIn by remember { mutableStateOf(PhonePrefs.fnUser(ctx)) }
    var passIn by remember { mutableStateOf(PhonePrefs.fnPass(ctx)) }

    var path by remember { mutableStateOf("") }
    var stack by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf(listOf<FnosClient.Entry>()) }
    var tick by remember { mutableStateOf(0) }
    var session by remember { mutableStateOf<FnosClient.Session?>(null) }
    var playing by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose { runCatching { session?.close() } }
    }

    LaunchedEffect(path, tick, showForm, loggedIn) {
        if (showForm) return@LaunchedEffect
        if (!loggedIn) { showForm = true; return@LaunchedEffect }
        loading = true
        err = ""
        try {
            var s = session
            var last: Throwable? = null
            for (attempt in 0..1) {
                try {
                    if (s == null || s.closed) {
                        s = FnosClient.login(PhonePrefs.fnUrl(ctx), PhonePrefs.fnUser(ctx), PhonePrefs.fnPass(ctx))
                        session = s
                    }
                    entries = s.list(path)
                    last = null
                    break
                } catch (e: FnosClient.FnosError) {
                    last = e
                    s?.close(); s = null; session = null
                    if (!e.needRelogin) break
                } catch (e: Throwable) {
                    last = e
                    s?.close(); s = null; session = null
                    break
                }
            }
            last?.let { throw it }
            loading = false
        } catch (e: Throwable) {
            loading = false
            err = e.message?.ifEmpty { "读取飞牛目录失败" } ?: "读取飞牛目录失败"
        }
    }

    fun loginAndSave() {
        val u = urlIn.trim()
        if (u.isEmpty()) { onToast("请输入飞牛 NAS 地址"); return }
        if (userIn.trim().isEmpty()) { onToast("请输入飞牛账号"); return }
        if (passIn.isEmpty()) { onToast("请输入密码"); return }
        if (saving) return
        saving = true
        scope.launch {
            try {
                val s = FnosClient.login(u, userIn.trim(), passIn)
                PhonePrefs.setFnAccount(ctx, s.base, userIn.trim(), passIn)
                session?.close()
                session = s
                loggedIn = true
                showForm = false
                path = ""
                stack = emptyList()
                entries = emptyList()
                err = ""
                tick++
                onToast("飞牛登录成功")
            } catch (e: Throwable) {
                onToast("登录失败：${e.message ?: "未知错误"}")
            } finally {
                saving = false
            }
        }
    }

    fun playEntry(e: FnosClient.Entry) {
        if (playing.isNotEmpty()) return
        playing = e.name
        scope.launch {
            try {
                var s = session
                if (s == null || s.closed) {
                    s = FnosClient.login(PhonePrefs.fnUrl(ctx), PhonePrefs.fnUser(ctx), PhonePrefs.fnPass(ctx))
                    session = s
                }
                val url = s.downloadUrl(e.path, e.name)
                val headers = "Cookie: fnos-token=${s.token}\n"
                PhonePlayerActivity.startReal(
                    ctx = ctx, detailJson = "", title = e.name, poster = "", posterRef = "",
                    lineIdx = 0, epIdx = 0, url = url, header = headers
                )
            } catch (t: Throwable) {
                onToast("打开失败：${t.message ?: "未知错误"}")
            } finally {
                playing = ""
            }
        }
    }

    if (showForm) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SheetCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DavInput("飞牛 NAS 地址", urlIn, "192.168.1.73:5667", onChange = { urlIn = it })
                    DavInput("飞牛账号", userIn, "fnOS 登录用户名", uri = false, onChange = { userIn = it })
                    DavInput("密码", passIn, "fnOS 登录密码", password = true, onChange = { passIn = it })
                }
            }
            Text(
                "使用飞牛 fnOS 系统账号直接登录（不是飞牛 App 的 FN ID），无需在 NAS 上单独开启 WebDAV。地址填浏览器访问飞牛时的地址，例如 192.168.1.73:5667；不写端口会自动尝试 5666 / 5667。",
                fontSize = 11.5.sp, color = InkFaint, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 4.dp)
            )
            Box(
                Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(25.dp)).background(Accent)
                    .clickable { loginAndSave() },
                contentAlignment = Alignment.Center
            ) {
                Text(if (saving) "正在登录…" else "登录并连接", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = OnAccent)
            }
            if (loggedIn) {
                Box(
                    Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(22.dp)).background(InkFill)
                        .clickable { showForm = false; tick++ },
                    contentAlignment = Alignment.Center
                ) {
                    Text("返回目录", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                }
            }
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            CloudTopRow(
                path = path, stackNotEmpty = stack.isNotEmpty(),
                onUp = {
                    val prev = stack.dropLast(1)
                    val to = prev.lastOrNull()?.second ?: ""
                    stack = prev
                    path = to
                },
                rightLabel = "切换账号",
                onRight = { showForm = true }
            )
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("正在读取飞牛云盘…", fontSize = 14.sp, color = InkFaint)
                }
                err.isNotEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 24.dp)) {
                        Text(err, fontSize = 14.sp, color = InkFaint)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text("重试", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink,
                                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { tick++ }.padding(8.dp))
                            Text("重新登录", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink,
                                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { showForm = true }.padding(8.dp))
                        }
                    }
                }
                entries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("空目录", fontSize = 14.sp, color = InkFaint)
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp)
                ) {
                    item {
                        SheetCard {
                            entries.forEachIndexed { i, e ->
                                val clickable = e.isDir || e.isVideo
                                Row(
                                    modifier = Modifier.fillMaxWidth()
                                        .clickable(enabled = clickable) {
                                            when {
                                                e.isDir -> {
                                                    stack = stack + (e.name to path)
                                                    path = e.path
                                                }
                                                e.isVideo -> playEntry(e)
                                                else -> onToast("仅支持播放视频文件")
                                            }
                                        }
                                        .padding(horizontal = 16.dp, vertical = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    PhoneIcon(if (e.isDir) "folder" else "play", 19.dp, if (e.isDir || e.isVideo) Ink else InkDim)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(e.name, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val sub = when {
                                            e.isDir -> "文件夹"
                                            e.isVideo && playing == e.name -> "正在解析播放地址…"
                                            e.isVideo -> "视频 · ${FnosClient.fmtSize(e.size)}".trimEnd(' ', '·')
                                            else -> (e.ext.uppercase().ifEmpty { "文件" }) + (if (e.size > 0) " · ${FnosClient.fmtSize(e.size)}" else "")
                                        }
                                        Text(sub, fontSize = 11.sp, color = InkFaint)
                                    }
                                    if (e.isDir) PhoneIcon("chev", 17.dp, InkGhost)
                                }
                                if (i != entries.lastIndex) SheetDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}

/* ============ WebDAV（沿用引擎真实 PROPFIND 目录） ============ */

@Composable
private fun WebDavBody(onToast: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf(listOf<DavEntry>()) }
    var stack by remember { mutableStateOf(listOf<Pair<String, String>>()) }
    var tick by remember { mutableStateOf(0) }
    var showConfig by remember { mutableStateOf(false) }
    var davUrl by remember { mutableStateOf("") }
    var davUser by remember { mutableStateOf("") }
    var davPass by remember { mutableStateOf("") }

    LaunchedEffect(path, tick) {
        loading = true
        err = ""
        val meta = PhoneEngine.await("meta")
        val prefs = meta?.optJSONObject("prefs")
        if (davUrl.isEmpty()) {
            davUrl = prefs?.optString("davUrl") ?: ""
            davUser = prefs?.optString("davUser") ?: ""
            davPass = prefs?.optString("davPass") ?: ""
        }
        if (davUrl.isBlank()) {
            entries = emptyList()
            loading = false
            err = "未配置 WebDAV"
            showConfig = true
            return@LaunchedEffect
        }
        val r = PhoneEngine.await("dav", JSONObject().put("path", path))
        loading = false
        if (r == null) { err = "数据引擎未就绪"; return@LaunchedEffect }
        if (!r.optBoolean("ok", true)) { err = r.optString("error", "云盘加载失败"); return@LaunchedEffect }
        val list = mutableListOf<DavEntry>()
        r.optJSONArray("entries")?.let { a ->
            for (i in 0 until a.length()) {
                val e = a.optJSONObject(i) ?: continue
                list.add(DavEntry(e.optString("name"), e.optString("path"), e.optBoolean("isDir"), e.optString("ext")))
            }
        }
        entries = list
    }

    fun saveConfig() {
        val u = davUrl.trim()
        if (u.isEmpty()) { onToast("请输入 WebDAV 地址"); return }
        if (saving) return
        saving = true
        scope.launch {
            val patch = JSONObject().put("davUrl", u).put("davUser", davUser.trim()).put("davPass", davPass)
            val r = PhoneEngine.await("savePrefs", JSONObject().put("patch", patch))
            saving = false
            if (r == null || !r.optBoolean("ok", true)) {
                onToast("保存失败：" + (r?.optString("error") ?: "引擎未响应"))
            } else {
                showConfig = false
                path = ""
                stack = emptyList()
                onToast("WebDAV 配置已保存")
                tick++
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        CloudTopRow(
            path = path,
            stackNotEmpty = stack.isNotEmpty(),
            onUp = {
                val prev = stack.dropLast(1)
                val to = prev.lastOrNull()?.second ?: ""
                stack = prev
                path = to
            },
            rightLabel = if (showConfig) "返回列表" else "WebDAV 配置",
            onRight = { showConfig = !showConfig }
        )
        if (showConfig) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SheetCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        DavInput("WebDAV 地址", davUrl, "http://192.168.1.10:5005/", onChange = { davUrl = it })
                        DavInput("账号", davUser, "WebDAV 用户名", uri = false, onChange = { davUser = it })
                        DavInput("密码", davPass, "WebDAV 密码", password = true, onChange = { davPass = it })
                    }
                }
                Text(
                    "支持飞牛 NAS、群晖等标准 WebDAV 服务。地址填写根路径，例如 http://IP:5005/ 或 https://域名/dav/。",
                    fontSize = 11.5.sp, color = InkFaint, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 4.dp)
                )
                Box(
                    Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(25.dp)).background(Accent)
                        .clickable { saveConfig() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(if (saving) "保存中…" else "保存并连接", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = OnAccent)
                }
            }
        } else when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("正在读取云盘…", fontSize = 14.sp, color = InkFaint)
            }
            err.isNotEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 24.dp)) {
                    Text(err, fontSize = 14.sp, color = InkFaint)
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("重试", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink,
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { tick++ }.padding(8.dp))
                        Text("修改配置", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink,
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { showConfig = true }.padding(8.dp))
                    }
                }
            }
            entries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("空目录", fontSize = 14.sp, color = InkFaint)
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp)
            ) {
                item {
                    SheetCard {
                        entries.forEachIndexed { i, e ->
                            val icon = if (e.isDir) "folder" else "play"
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable(enabled = e.isDir) {
                                        if (e.isDir) {
                                            stack = stack + (e.name to path)
                                            path = e.path
                                        }
                                    }
                                    .padding(horizontal = 16.dp, vertical = 13.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                PhoneIcon(icon, 19.dp, if (e.isDir) Ink else InkDim)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(e.name, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val sub = if (e.isDir) "文件夹" else (e.ext.uppercase().ifEmpty { "文件" })
                                    Text(sub, fontSize = 11.sp, color = InkFaint)
                                }
                                if (e.isDir) PhoneIcon("chev", 17.dp, InkGhost)
                            }
                            if (i != entries.lastIndex) SheetDivider()
                        }
                    }
                }
            }
        }
    }
}

/* ---------------- 软件更新（手机版独立 Release：检查 → 下载 → 调起系统安装器） ---------------- */

/** 进程级下载状态：离开更新页 / 切后台 / 重建页面都不打断下载 */
private object UpdateBus {
    var dlState by mutableStateOf("idle")
    var got by mutableLongStateOf(0L)
    var total by mutableLongStateOf(0L)
    var msg by mutableStateOf("")
    var job: Job? = null
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
}

@Composable
private fun UpdatePanel(onClose: () -> Unit, onToast: (String) -> Unit) {
    val ctx = LocalContext.current
    val act = ctx as? Activity
    val scope = rememberCoroutineScope()
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf("") }
    var tag by remember { mutableStateOf("") }
    var latestVer by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var published by remember { mutableStateOf("") }
    var releaseUrl by remember { mutableStateOf("") }
    var assetUrl by remember { mutableStateOf("") }
    var assetSize by remember { mutableLongStateOf(0L) }
    var curVer by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }

    /* idle / downloading / done（已下载，可安装）—— 状态在进程级 UpdateBus，离开页面下载不中断 */
    val dlState = UpdateBus.dlState
    val got = UpdateBus.got
    val total = UpdateBus.total
    val msg = UpdateBus.msg
    /* 已跳去「安装未知应用」授权页，返回后自动继续安装 */
    var pendingPerm by remember { mutableStateOf(false) }

    LaunchedEffect(tick) {
        loading = true
        err = ""
        if (UpdateBus.dlState != "downloading") { UpdateBus.dlState = "idle"; UpdateBus.msg = ""; UpdateBus.got = 0; UpdateBus.total = 0 }
        curVer = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" }.getOrDefault("")
        /* product=phone：只取手机版独立版本线（phone-vX.Y.Z 标签，或只附手机 APK 的 Release） */
        val r = PhoneEngine.await("update", JSONObject().put("product", "phone"))
        loading = false
        if (r == null) { err = "数据引擎未就绪"; return@LaunchedEffect }
        if (!r.optBoolean("ok", true)) { err = r.optString("error", "检查更新失败"); return@LaunchedEffect }
        tag = r.optString("tag")
        latestVer = r.optString("version").ifEmpty { tag.trimStart('v', 'V') }
        name = r.optString("name")
        notes = r.optString("notes")
        published = r.optString("published").take(10)
        releaseUrl = r.optString("url")
        /* 在 Release 附件里挑手机包：优先 Phone + arm64，退回任意 Phone 包 */
        var pick: JSONObject? = null
        val arr = r.optJSONArray("assets")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val n = o.optString("name")
                if (!n.endsWith(".apk", true) || !n.contains("phone", true)) continue
                val hit64 = n.contains("arm64", true)
                if (pick == null || hit64) pick = o
                if (hit64) break
            }
        }
        assetUrl = pick?.optString("url") ?: ""
        assetSize = pick?.optLong("size") ?: 0L
    }

    fun fmtMb(bytes: Long): String = if (bytes > 0) String.format("%.1f", bytes / 1048576.0) else ""

    fun doInstall() {
        val a = act
        if (a == null) { UpdateBus.msg = "当前页面无法调起安装器"; return }
        when (val res = PhoneUpdater.install(a)) {
            "started" -> { UpdateBus.dlState = "done"; UpdateBus.msg = "已调起系统安装器，按提示覆盖安装即可" }
            "need-permission" -> { pendingPerm = true; UpdateBus.msg = "请打开「允许安装未知应用」，返回后自动继续安装" }
            "no-apk" -> { UpdateBus.dlState = "idle"; UpdateBus.msg = "安装包不存在，请重新下载" }
            else -> UpdateBus.msg = res.removePrefix("error:")
        }
    }

    /* 从「安装未知应用」设置页返回：已授权就直接调起系统安装器 */
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && pendingPerm) {
                pendingPerm = false
                val a = act
                if (a == null) { UpdateBus.msg = "当前页面无法调起安装器" }
                else if (!PhoneUpdater.canInstall(a)) { UpdateBus.msg = "未授予「安装未知应用」权限，无法安装更新" }
                else when (val res = PhoneUpdater.install(a)) {
                    "started" -> UpdateBus.msg = "已调起系统安装器，按提示覆盖安装即可"
                    "need-permission" -> { pendingPerm = true; UpdateBus.msg = "请打开「允许安装未知应用」，返回后自动继续安装" }
                    "no-apk" -> { UpdateBus.dlState = "idle"; UpdateBus.msg = "安装包不存在，请重新下载" }
                    else -> UpdateBus.msg = res.removePrefix("error:")
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    fun startDownload() {
        if (assetUrl.isEmpty() || UpdateBus.dlState == "downloading") return
        UpdateBus.dlState = "downloading"; UpdateBus.got = 0; UpdateBus.total = assetSize; UpdateBus.msg = ""
        val appCtx = ctx.applicationContext
        UpdateBus.job = UpdateBus.scope.launch {
            val res = PhoneUpdater.download(appCtx, assetUrl) { g, t ->
                UpdateBus.got = g
                if (t > 0) UpdateBus.total = t
            }
            res.onSuccess { f ->
                UpdateBus.dlState = "done"
                UpdateBus.msg = "下载完成（${fmtMb(f.length())} MB），点击「立即安装」"
            }.onFailure { e ->
                if (e is CancellationException) {
                    UpdateBus.dlState = "idle"; UpdateBus.got = 0; UpdateBus.total = assetSize
                    UpdateBus.msg = "已取消下载"
                } else {
                    UpdateBus.dlState = "idle"
                    UpdateBus.got = 0; UpdateBus.total = assetSize
                    UpdateBus.msg = "下载失败：" + (e.message ?: "未知错误")
                }
            }
        }
    }

    SheetScaffold("软件更新", onClose) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("正在检查更新…", fontSize = 14.sp, color = InkFaint)
                }
                err.isNotEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(err, fontSize = 14.sp, color = InkFaint)
                        Spacer(Modifier.height(10.dp))
                        Text("重试", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { tick++ }.padding(10.dp))
                    }
                }
                else -> Column(Modifier.fillMaxSize()) {
                    val upToDate = tag.isNotEmpty() && latestVer.trimStart('v', 'V') == curVer.trimStart('v', 'V')
                    SheetCard {
                        Column(Modifier.padding(16.dp)) {
                            Text("当前版本", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkDim)
                            Text("V$curVer", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("最新版本", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkDim)
                                Spacer(Modifier.width(10.dp))
                                Text("V${latestVer.ifEmpty { "—" }}", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (upToDate) "已是最新" else "有更新",
                                    fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                                    color = if (upToDate) InkFaint else Color(0xFF1E9E4A)
                                )
                            }
                            if (published.isNotEmpty()) Text("发布于 $published", fontSize = 11.sp, color = InkGhost, modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("更新说明", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDim, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
                    SheetCard(Modifier.weight(1f)) {
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
                            item {
                                Text(
                                    (name + "\n\n" + notes).trim().ifEmpty { "暂无更新说明" },
                                    fontSize = 13.sp, color = InkDim, lineHeight = 19.sp
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    when {
                        upToDate -> Text(
                            "当前已是最新版本",
                            fontSize = 13.sp, color = InkFaint, textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)
                        )
                        assetUrl.isEmpty() -> {
                            Text("该版本未附带手机版安装包", fontSize = 12.5.sp, color = InkFaint,
                                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp))
                            if (releaseUrl.isNotEmpty()) {
                                Box(
                                    Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(25.dp)).background(InkFill)
                                        .clickable { if (!PhoneUpdater.openUrl(ctx, releaseUrl)) onToast("无法打开浏览器") },
                                    contentAlignment = Alignment.Center
                                ) { Text("打开发布页手动下载", fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = Ink) }
                            }
                        }
                        else -> {
                            if (dlState == "downloading") {
                                val frac = if (total > 0) (got.toFloat() / total).coerceIn(0f, 1f) else 0f
                                Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(InkFill)) {
                                    Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(Accent))
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "正在下载 ${fmtMb(got)} MB" + (if (total > 0) " / ${fmtMb(total)} MB（${(frac * 100).toInt()}%）" else ""),
                                    fontSize = 12.sp, color = InkDim, modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
                                )
                            }
                            Box(
                                Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(26.dp)).background(Accent)
                                    .clickable {
                                        when (dlState) {
                                            "downloading" -> {
                                                UpdateBus.job?.cancel(); UpdateBus.job = null
                                                UpdateBus.dlState = "idle"; UpdateBus.got = 0; UpdateBus.total = assetSize; UpdateBus.msg = "已取消下载"
                                            }
                                            "done" -> doInstall()
                                            else -> startDownload()
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    when (dlState) {
                                        "downloading" -> "取消下载"
                                        "done" -> "立即安装"
                                        else -> "下载并更新" + (if (assetSize > 0) "（${fmtMb(assetSize)} MB）" else "")
                                    },
                                    fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, color = OnAccent
                                )
                            }
                        }
                    }
                    if (msg.isNotEmpty()) {
                        Text(msg, fontSize = 12.sp, color = InkDim, lineHeight = 17.sp,
                            modifier = Modifier.padding(start = 4.dp, top = 8.dp))
                    }
                    if (msg.startsWith("下载失败") && assetUrl.isNotEmpty()) {
                        Text(
                            "用浏览器下载安装包",
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink,
                            modifier = Modifier.padding(start = 4.dp, top = 6.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (!PhoneUpdater.openUrl(ctx, PhoneUpdater.browserUrl(assetUrl))) onToast("无法打开浏览器")
                                }
                                .padding(horizontal = 6.dp, vertical = 6.dp)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

/* ---------------- 关于 ---------------- */

@Composable
private fun AboutPanel(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var ver by remember { mutableStateOf("") }
    var sourceText by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" }.getOrDefault("")
        val m = PhoneEngine.await("meta")
        if (m != null) sourceText = m.optString("sourceText")
    }
    SheetScaffold("关于 Possi", onClose) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            SheetCard {
                Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(Accent), contentAlignment = Alignment.Center) {
                        Text("P", color = OnAccent, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("Possi", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                    Spacer(Modifier.height(6.dp))
                    Text("V$ver", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = InkDim)
                }
            }
            Spacer(Modifier.height(12.dp))
            SheetCard {
                AboutRow("当前源仓库", sourceText.ifEmpty { "未配置" })
                SheetDivider()
                AboutRow("数据引擎", "DataEngine")
                SheetDivider()
                AboutRow("界面框架", "Jetpack Compose")
                SheetDivider()
                AboutRow("开源仓库", "github.com/S1CCHEN/Possi-Phone")
            }
        }
    }
}

@Composable
private fun AboutRow(k: String, v: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp)) {
        Text(k, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkDim)
        Spacer(Modifier.height(2.dp))
        Text(v, fontSize = 14.sp, color = Ink)
    }
}