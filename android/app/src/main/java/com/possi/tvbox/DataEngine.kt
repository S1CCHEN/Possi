package com.possi.tvbox

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.LruCache
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/* ==========================================================================
   原生界面的数据引擎
   --------------------------------------------------------------------------
   网页版 33k 行前端里，真正难搬家的是 api.js（1728 行源适配：苹果CMS、
   TVBox 配置、csp_* 蜘蛛、网盘、WebDAV、豆瓣）。整套搬到 Kotlin 要重写一遍
   而且必然走样，所以这里换个思路：跑一个 1x1 的隐藏 WebView，把 data.js /
   api.js 原样加载进去，当数据层用；原生界面只管画。

   api.js 只依赖 window.PossiNative 的这几个方法（和 MainActivity 里那套
   签名完全一致），结果统一走 window.__possiNetDone(id, text) 回传。
   ========================================================================== */

class DataEngine(private val ctx: Context) {

    private var webView: WebView? = null
    private var pageReady = false
    private var seq = 0
    private val pending = HashMap<String, (JSONObject) -> Unit>()
    private val queued = mutableListOf<() -> Unit>()
    private val handler = Handler(Looper.getMainLooper())

    /** 引擎空闲超时：网页版的请求最长 180 秒（网盘扫码），这里放宽到 240 秒 */
    private val callTimeoutMs = 240_000L

    /** 真空闲时的监听（首页刷新用） */
    var onEvent: ((JSONObject) -> Unit)? = null

    fun attach(root: ViewGroup) {
        if (webView != null) return
        /* 海报磁盘缓存目录 + 清超量老图 */
        runCatching { NetImages.warm(ctx) }
        val wv = WebView(ctx)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = true
            allowFileAccessFromFileURLs = true
            allowUniversalAccessFromFileURLs = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
        }
        wv.setBackgroundColor(0)
        wv.isVerticalScrollBarEnabled = false
        wv.isHorizontalScrollBarEnabled = false
        val bridge = EngineBridge(this)
        wv.addJavascriptInterface(bridge, "PossiNative")
        wv.addJavascriptInterface(bridge, "EngineHost")
        /* 调试包才开 WebView 调试端口：原生页面出问题时用 _tools/_engine_cdp.py 直接看引擎 */
        if (ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                pageReady = true
                val list = queued.toList()
                queued.clear()
                list.forEach { runCatching { it() } }
                /* 顺手把设置快照拿一份：播放页 / 换集要用画质、缓冲这些偏好，
                   但它自己不方便在这时候挂起等引擎 */
                request("prefs") { }
            }
        }
        webView = wv
        root.addView(wv, ViewGroup.LayoutParams(1, 1))
        wv.loadUrl("file:///android_asset/web/native-engine.html")
    }

    fun destroy() {
        pending.clear()
        queued.clear()
        runCatching {
            webView?.let {
                it.loadUrl("about:blank")
                it.destroy()
            }
        }
        webView = null
    }

    /** 引擎页面里的调用：立即返回，结果分一次或多次回调 */
    fun request(name: String, args: JSONObject = JSONObject(), onUpdate: (JSONObject) -> Unit) {
        val run = Runnable {
            val wv = webView
            if (wv == null) return@Runnable
            val id = "c" + (++seq)
            pending[id] = onUpdate
            val js = "window.Engine&&window.Engine.call(" +
                JSONObject.quote(name) + "," +
                JSONObject.quote(args.toString()) + "," +
                JSONObject.quote(id) + ");"
            runCatching { wv.evaluateJavascript(js, null) }
            handler.postDelayed({ pending.remove(id) }, callTimeoutMs)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (pageReady) run.run() else queued.add { run.run() }
        } else {
            handler.post { if (pageReady) run.run() else queued.add { run.run() } }
        }
    }

    /** 挂起版：等到 final:true 的那一条（流式调用中间的进度会被丢掉） */
    suspend fun await(name: String, args: JSONObject = JSONObject()): JSONObject? =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                request(name, args) { obj ->
                    if (cont.isActive && obj.optBoolean("final", true)) cont.resume(obj)
                }
            }
        }

    /* ---------------- 给 JS 用 ---------------- */

    internal fun deliver(cbId: String, text: String) {
        post {
            val wv = webView ?: return@post
            runCatching {
                wv.evaluateJavascript(
                    "window.__possiNetDone&&window.__possiNetDone(" +
                        JSONObject.quote(cbId) + "," + JSONObject.quote(text) + ");",
                    null
                )
            }
        }
    }

    internal fun engineDone(cbId: String, json: String) {
        post {
            val cb = pending[cbId] ?: return@post
            val obj = runCatching { JSONObject(json) }.getOrNull() ?: return@post
            /* prefs / meta / savePrefs 这些回包里都带一份设置，留作播放页的默认值 */
            obj.optJSONObject("prefs")?.let { prefsSnapshot = it }
            if (obj.optBoolean("final", true)) pending.remove(cbId)
            runCatching { cb(obj) }
        }
    }

    internal fun engineEvent(json: String) {
        post {
            val obj = runCatching { JSONObject(json) }.getOrNull() ?: return@post
            runCatching { onEvent?.invoke(obj) }
        }
    }

    private fun post(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else handler.post(block)
    }

    companion object {
        private const val TAG = "PossiEngine"

        /** 最近一次读到的设置（引擎返回值里的 prefs），播放器拼 extra 时直接用 */
        @Volatile
        var prefsSnapshot: JSONObject? = null

        fun log(s: String) {
            runCatching { Log.w(TAG, s) }
        }
    }
}

/* ==========================================================================
   api.js 依赖的原生桥（签名与 MainActivity.NativeBridge 保持一致）
   ========================================================================== */

class EngineBridge(private val engine: DataEngine) {

    private fun message(e: Throwable): String {
        val m = e.message
        return if (m.isNullOrEmpty()) e.javaClass.simpleName else m
    }

    @JavascriptInterface
    fun httpGet(url: String?, ua: String?, timeoutSec: Int): String {
        return try {
            Net.get(url, ua, timeoutSec)
        } catch (e: Throwable) {
            "__ERROR__:" + message(e)
        }
    }

    @JavascriptInterface
    fun httpGetAsync(url: String?, ua: String?, timeoutSec: Int, cbId: String?) {
        Thread({
            val result = try {
                Net.get(url, ua, timeoutSec)
            } catch (e: Throwable) {
                "__ERROR__:" + message(e)
            }
            engine.deliver(cbId ?: "", result)
        }, "possi-engine-http").start()
    }

    @JavascriptInterface
    fun httpRequestAsync(
        method: String?, url: String?, headersJson: String?, body: String?,
        timeoutSec: Int, cbId: String?
    ) {
        Thread({
            val result = try {
                Net.request(method, url, headersJson, body, timeoutSec)
            } catch (e: Throwable) {
                "__ERROR__:" + message(e)
            }
            engine.deliver(cbId ?: "", result)
        }, "possi-engine-req").start()
    }

    @JavascriptInterface
    fun webdav(url: String?, user: String?, pass: String?, depth: String?): String {
        return try {
            Net.propfind(url, user, pass, depth, 20)
        } catch (e: Throwable) {
            "__ERROR__:" + message(e)
        }
    }

    @JavascriptInterface
    fun webdavAsync(url: String?, user: String?, pass: String?, depth: String?, cbId: String?) {
        Thread({
            val result = try {
                Net.propfind(url, user, pass, depth, 20)
            } catch (e: Throwable) {
                "__ERROR__:" + message(e)
            }
            engine.deliver(cbId ?: "", result)
        }, "possi-engine-dav").start()
    }

    @JavascriptInterface
    fun spiderAsync(
        spider: String?, api: String?, ext: String?, op: String?,
        a: String?, b: String?, c: String?, cbId: String?
    ) {
        val ctx = DataEngineHolder.context
        /* 手机版原生详情/播放也走这条链：先让扫码换皮层挂到当前 Activity 并开始监听 */
        runCatching { ScanUiStyler.armHost() }
        Thread({
            val result = try {
                SpiderHost.call(ctx, spider, api, ext, op, a, b, c).ifBlank { "{}" }
            } catch (e: Throwable) {
                runCatching { SpiderHost.note("engine spider $op($api) error: " + message(e)) }
                "__ERROR__:" + message(e)
            }
            engine.deliver(cbId ?: "", result)
        }, "possi-engine-spider").start()
    }

    @JavascriptInterface
    fun spiderReady(): String = "1"

    @JavascriptInterface
    fun spiderReset(): Int {
        return try {
            SpiderHost.resetInstances()
        } catch (e: Throwable) {
            0
        }
    }

    /* ---------------- 引擎自身 ---------------- */

    @JavascriptInterface
    fun onDone(cbId: String?, json: String?) {
        engine.engineDone(cbId ?: "", json ?: "{}")
    }

    @JavascriptInterface
    fun onEvent(json: String?) {
        engine.engineEvent(json ?: "{}")
    }
}

/** SpiderHost 要 Context；引擎在 Activity 生命周期里创建，这里留一份全局引用 */
object DataEngineHolder {
    lateinit var context: Context
}

/**
 * 豆瓣图床清晰度档位（2026-12-19 实测 p2938352566）：
 * s_ratio_poster = 270×378（列表接口默认给的缩略图）、m_ratio_poster = 540×756、l_ratio_poster = 1080×1512。
 * 把地址里的档位段换成目标档位；非豆瓣地址原样返回。
 */
fun doubanUpgrade(url: String, level: String = "m"): String {
    if (url.isEmpty() || !url.contains("doubanio.com")) return url
    var out = url
    for (old in listOf("s_ratio_poster", "q_ratio_poster", "m_ratio_poster", "l_ratio_poster")) {
        out = out.replace("/view/photo/$old/", "/view/photo/${level}_ratio_poster/")
    }
    return out
}

/* ==========================================================================
   网络图片（海报）：豆瓣图床必须带 Referer，普通 <img> 拿不到
   ========================================================================== */

object NetImages {

    private val cache = object : LruCache<String, android.graphics.Bitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int = value.byteCount
    }
    private val failed = HashMap<String, Long>()
    /* 同一 URL 最近解出的那张图（弱引用，不额外占内存）：详情页把已缓存的小海报先当占位，
       不必等 1080 大图下载解码完才出画面；也方便列表回收后再进入时同步取到图 */
    private val lastByUrl = java.util.concurrent.ConcurrentHashMap<String, java.lang.ref.WeakReference<android.graphics.Bitmap>>()

    /* 内存命中同步返回（LruCache.get 本身线程安全）：WebPoster 用它做 produceState 初值，
       避免「先灰一帧、等 IO 线程回来才出图」的闪烁与延迟 */
    fun peek(url: String, maxWidth: Int): android.graphics.Bitmap? {
        if (url.isEmpty() || url.startsWith("data:")) return null
        return cache.get("$url@$maxWidth")
    }

    private fun normUrlKey(url: String): String {
        if (!url.contains("doubanio.com")) return url
        return url.replace(Regex("/(s|q|m|l)_ratio_poster/"), "/x_ratio_poster/")
    }

    /** 同一 URL 任意档位的已缓存图（详情 hiRes 加载前先用列表里的小图顶着） */
    fun peekAny(url: String): android.graphics.Bitmap? {
        if (url.isEmpty() || url.startsWith("data:")) return null
        val key = normUrlKey(url)
        val ref = lastByUrl[key] ?: return null
        val b = ref.get()
        if (b != null && !b.isRecycled) return b
        lastByUrl.remove(key, ref)
        return null
    }

    private fun remember(url: String, bmp: android.graphics.Bitmap) {
        if (lastByUrl.size > 256) lastByUrl.clear()
        lastByUrl[normUrlKey(url)] = java.lang.ref.WeakReference(bmp)
    }

    /* 解码闸门：一次滚动进来 6~9 张新海报时，网络可以并行，但解码（CPU + 内存分配 + 纹理上传）
       同时干太多会抢主线程/RenderThread 的时间片，限 4 个并发最稳 */
    private val decodeGate = java.util.concurrent.Semaphore(4, true)
    private inline fun <T> decodeLimited(block: () -> T): T {
        try { decodeGate.acquire() } catch (e: InterruptedException) { return block() }
        return try { block() } finally { decodeGate.release() }
    }

    /* 失败过的图 4 分钟后允许重试：之前失败一次就永远显示灰绿占位 */
    private fun isFailed(key: String): Boolean = synchronized(failed) {
        val t = failed[key] ?: return false
        if (System.currentTimeMillis() - t > 4 * 60_000) {
            failed.remove(key)
            false
        } else true
    }

    /* 同一张图滚动时被多张卡同时要，只让一个去下载，其余等结果 */
    private val inflight = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /* 并发闸门：TV 投影仪默认 4（十几张海报一起进来会掉帧）；手机版启动时调到 8。
       用 wait/notify 自己数，支持运行中动态改并发。 */
    @Volatile private var maxConcurrent = 4
    private val gateLock = Object()
    private var gateActive = 0

    fun setConcurrency(n: Int) {
        maxConcurrent = n.coerceIn(2, 16)
        synchronized(gateLock) { gateLock.notifyAll() }
    }

    private fun acquireGate() {
        synchronized(gateLock) {
            while (gateActive >= maxConcurrent) {
                try { gateLock.wait() } catch (e: InterruptedException) { throw e }
            }
            gateActive++
        }
    }

    private fun releaseGate() {
        synchronized(gateLock) {
            if (gateActive > 0) gateActive--
            gateLock.notifyAll()
        }
    }

    /* OkHttp 连接池 + HTTP/2 多路复用：原来每张海报都是一次新的 TCP/TLS 握手（Net.getBytes 还带 Connection: close），
       手机首页一屏十几张图光握手就要好几秒；换成共享连接池后同域名复用连接，实测出图快一截。 */
    private val client: okhttp3.OkHttpClient by lazy {
        val disp = okhttp3.Dispatcher().apply {
            maxRequests = 24
            maxRequestsPerHost = 10
        }
        okhttp3.OkHttpClient.Builder()
            .dispatcher(disp)
            .connectionPool(okhttp3.ConnectionPool(24, 5, java.util.concurrent.TimeUnit.MINUTES))
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(16, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /* ---- 豆瓣大图：片源站自带海报普遍只有 220~270 宽，详情页铺满全屏会糊。
       按片名问豆瓣 suggest 接口，把结果里的缩略图换成 l_ratio_poster（1080 宽）。 ---- */
    private val doubanLookup = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val doubanInflight = java.util.concurrent.ConcurrentHashMap<String, Any>()
    private val titleStripRegex = Regex("[\\s·:：\\-—–_!！?？,，.。'\"()（）\\[\\]【】]")

    private fun normalizeTitle(s: String): String = s.lowercase().replace(titleStripRegex, "")

    private fun fetchText(url: String, referer: String): String? {
        val b = okhttp3.Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Accept", "application/json,text/plain,*/*")
        if (referer.isNotBlank()) b.header("Referer", referer)
        client.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) return null
            return r.body()?.string()?.takeIf { it.isNotEmpty() }
        }
    }

    /** 按片名查豆瓣条目大图（level=l → 1080 宽）；查不到返回 null。成功/无结果都进进程内缓存，网络失败不缓存。 */
    fun doubanPoster(title: String, year: String = "", level: String = "l"): String? {
        val q = title.trim()
        if (q.isEmpty() || q == "未命名") return null
        val key = "$q|${year.trim()}|$level"
        doubanLookup[key]?.let { return it.ifEmpty { null } }
        /* 详情页刚进来时「条目标题」与「详情标题」两个 LaunchedEffect 会同时查同一部片：
           只让第一个发 suggest 请求，第二个等它落地（原来会发两次重复网络请求） */
        val mine = Any()
        if (doubanInflight.putIfAbsent(key, mine) != null) {
            val until = System.currentTimeMillis() + 6000
            while (System.currentTimeMillis() < until && doubanInflight.containsKey(key)) {
                try { Thread.sleep(25) } catch (e: InterruptedException) { break }
            }
            return doubanLookup[key]?.ifEmpty { null }
        }
        try {
            val text = try {
                fetchText(
                    "https://movie.douban.com/j/subject_suggest?q=" + java.net.URLEncoder.encode(q, "UTF-8"),
                    "https://movie.douban.com/"
                )
            } catch (e: Throwable) {
                null
            } ?: return null
            val arr = runCatching { org.json.JSONArray(text) }.getOrNull() ?: return null
            val nq = normalizeTitle(q)
            var best = ""
            var bestScore = 0
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val img = o.optString("img")
                if (img.isEmpty()) continue
                val nt = normalizeTitle(o.optString("title"))
                var score = when {
                    nt == nq -> 4
                    nt.startsWith(nq) || nq.startsWith(nt) -> 3
                    nt.contains(nq) || nq.contains(nt) -> 2
                    else -> 0
                }
                if (score <= 0) continue
                if (year.isNotBlank() && o.optString("year").trim() == year.trim()) score += 2
                if (score > bestScore) { bestScore = score; best = img }
            }
            if (best.isEmpty()) {
                doubanLookup[key] = ""
                return null
            }
            val out = doubanUpgrade(best, level)
            doubanLookup[key] = out
            return out
        } finally {
            doubanInflight.remove(key, mine)
        }
    }

    /* ---- 豆瓣评分 + 名单：subject_suggest 找条目 → subject_abstract 拿 rate / directors / actors ----
       片源站接口不返回评分，详情页用它补上豆瓣评分（失败不缓存，下次再试）。 ---- */
    private val doubanMetaCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun doubanMeta(title: String, year: String = ""): org.json.JSONObject? {
        val q = title.trim()
        if (q.isEmpty() || q == "未命名") return null
        val y = year.trim()
        val key = "$q|$y"
        doubanMetaCache[key]?.let { return if (it.isEmpty()) null else runCatching { org.json.JSONObject(it) }.getOrNull() }
        return try {
            val text = fetchText(
                "https://movie.douban.com/j/subject_suggest?q=" + java.net.URLEncoder.encode(q, "UTF-8"),
                "https://movie.douban.com/"
            ) ?: return null
            val arr = runCatching { org.json.JSONArray(text) }.getOrNull() ?: return null
            val nq = normalizeTitle(q)
            var bestId = ""
            var bestScore = 0
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isEmpty()) continue
                val nt = normalizeTitle(o.optString("title"))
                var score = when {
                    nt == nq -> 100
                    nt.startsWith(nq) || nq.startsWith(nt) -> 40
                    nt.contains(nq) || nq.contains(nt) -> 12
                    else -> 0
                }
                if (score <= 0) continue
                val cy = o.optString("year").trim()
                if (y.isNotEmpty() && cy == y) score += 20
                else if (y.isNotEmpty() && cy.isNotEmpty()) {
                    val dy = kotlin.math.abs((cy.toIntOrNull() ?: 9999) - (y.toIntOrNull() ?: 0))
                    if (dy <= 1) score += 8
                }
                val tp = o.optString("type")
                if (tp == "movie" || tp == "tv") score += 3
                if (score > bestScore) { bestScore = score; bestId = id }
            }
            if (bestId.isEmpty()) { doubanMetaCache[key] = ""; return null }
            val t2 = fetchText(
                "https://movie.douban.com/j/subject_abstract?subject_id=" + bestId,
                "https://movie.douban.com/"
            ) ?: return null
            val j = runCatching { org.json.JSONObject(t2) }.getOrNull() ?: return null
            val s = j.optJSONObject("subject") ?: return null
            val out = org.json.JSONObject()
            out.put("rate", s.optString("rate"))
            out.put("directors", s.optJSONArray("directors") ?: org.json.JSONArray())
            out.put("actors", s.optJSONArray("actors") ?: org.json.JSONArray())
            out.put("year", s.optString("release_year"))
            doubanMetaCache[key] = out.toString()
            out
        } catch (e: Throwable) {
            null
        }
    }

    private fun fetchImage(url: String, referer: String): ByteArray? {
        val full = PlayUrls.encodeUrl(url.trim())
        try {
            val b = okhttp3.Request.Builder().url(full)
                .header("User-Agent", UA)
                /* 不声明 avif：Android 8 的 BitmapFactory 解不了，图床看到 avif 会回 AVIF 缩略图直接裂掉 */
                .header("Accept", "image/webp,image/png,image/jpeg,image/*;q=0.8,*/*;q=0.5")
            if (referer.isNotBlank()) b.header("Referer", referer.trim())
            client.newCall(b.build()).execute().use { r ->
                if (!r.isSuccessful) return null
                val body = r.body() ?: return null
                val bytes = body.bytes()
                return if (bytes.isEmpty()) null else bytes
            }
        } catch (e: Throwable) {
            /* 个别自签证书 / 老旧 TLS 站点 OkHttp 不认，回退原来的手写连接（带信任全部证书重试） */
            return runCatching { Net.getBytes(full, UA, referer, 10) }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
    }

    private const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/126.0 Safari/537.36"

    /* ---- 磁盘缓存：重启后海报直接出图，不用再等网络 ---- */
    @Volatile
    private var diskDir: java.io.File? = null
    private const val DISK_BUDGET = 200L * 1024 * 1024

    /** 挂载时调一次：指定缓存目录并把超量的老图清掉 */
    fun warm(ctx: android.content.Context) {
        val d = java.io.File(ctx.cacheDir, "poster")
        if (!d.exists()) d.mkdirs()
        diskDir = d
        Thread {
            runCatching { trimDisk(d) }
        }.apply { priority = Thread.MIN_PRIORITY }.start()
    }

    /** 预热：只走 load 的缓存链路，不关心返回值；已在内存里的直接跳过 */
    fun prefetch(url: String, referer: String, maxWidth: Int) {
        if (url.isEmpty() || url.startsWith("data:")) return
        if (peek(url, maxWidth) != null) return
        runCatching { load(url, referer, maxWidth) }
    }

    private fun diskKey(key: String): String {
        val md = java.security.MessageDigest.getInstance("MD5")
        val b = md.digest(key.toByteArray())
        val sb = StringBuilder()
        for (x in b) sb.append(String.format("%02x", x))
        return sb.toString()
    }

    private fun diskFile(key: String): java.io.File? {
        val dir = diskDir ?: return null
        return java.io.File(dir, diskKey(key) + ".img")
    }

    private fun sampleFor(width: Int, maxWidth: Int): Int {
        var sample = 1
        if (maxWidth > 0 && width > maxWidth) {
            while (width / (sample * 2) >= maxWidth) sample *= 2
        }
        return sample
    }

    /* 百度图床对失效/防盗链的转存图（gimg*.baidu.com/gimg/...?src=...）会回 200 + 一张 1x1 的占位 gif，
       解码出来非空，界面就成了一块灰底（看着像「没封面」却不会去试备选图）。宽高这么小的直接当失败。 */
    private const val MIN_POSTER_PX = 48

    private fun decodeBytes(bytes: ByteArray, maxWidth: Int): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth < MIN_POSTER_PX || bounds.outHeight < MIN_POSTER_PX) return null
        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sampleFor(bounds.outWidth, maxWidth)
            /* maxWidth=0 是详情页全幅大图（不降采样）：用 32 位色，避免 RGB_565 在暗场渐变上出色带 */
            inPreferredConfig = if (maxWidth == 0) android.graphics.Bitmap.Config.ARGB_8888 else android.graphics.Bitmap.Config.RGB_565
        }
        return android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun decodeDisk(f: java.io.File, maxWidth: Int): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.absolutePath, bounds)
        if (bounds.outWidth < MIN_POSTER_PX || bounds.outHeight < MIN_POSTER_PX) return null
        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sampleFor(bounds.outWidth, maxWidth)
            inPreferredConfig = if (maxWidth == 0) android.graphics.Bitmap.Config.ARGB_8888 else android.graphics.Bitmap.Config.RGB_565
        }
        return android.graphics.BitmapFactory.decodeFile(f.absolutePath, opts)
    }

    private fun saveDisk(key: String, bytes: ByteArray) {
        val f = diskFile(key) ?: return
        runCatching {
            val tmp = java.io.File(f.absolutePath + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(f)) tmp.delete()
        }
    }

    private fun trimDisk(dir: java.io.File) {
        val files = dir.listFiles() ?: return
        var total = 0L
        for (f in files) total += f.length()
        if (total <= DISK_BUDGET) return
        val sorted = files.sortedBy { it.lastModified() }
        var left = total
        for (f in sorted) {
            if (left <= DISK_BUDGET / 2) break
            left -= f.length()
            f.delete()
        }
    }

    /* 多候选封面竞速用的共享线程池（条目有多个片源封面时同时拉，谁先成功用谁） */
    private val racePool = java.util.concurrent.Executors.newFixedThreadPool(6) { r ->
        Thread(r, "poster-race").apply { isDaemon = true }
    }

    /** 多张候选图竞速：同时拉，谁先成功用谁（主封面失效/占位图时快速兜底，不必逐张等超时）。 */
    fun loadFirst(candidates: List<Pair<String, String>>, maxWidth: Int): android.graphics.Bitmap? {
        val list = candidates.filter { it.first.isNotEmpty() && !it.first.startsWith("data:") }
        if (list.isEmpty()) return null
        if (list.size == 1) return load(list[0].first, list[0].second, maxWidth)
        val found = java.util.concurrent.atomic.AtomicReference<android.graphics.Bitmap?>(null)
        val latch = java.util.concurrent.CountDownLatch(1)
        for (c in list) {
            racePool.execute {
                val b = runCatching { load(c.first, c.second, maxWidth) }.getOrNull()
                if (b != null && found.compareAndSet(null, b)) latch.countDown()
            }
        }
        runCatching { latch.await(15, java.util.concurrent.TimeUnit.SECONDS) }
        return found.get()
    }

    fun load(url: String, referer: String, maxWidth: Int): android.graphics.Bitmap? {
        if (url.isEmpty() || url.startsWith("data:")) return null
        val key = "$url@$maxWidth"
        cache.get(key)?.let { return it }
        if (isFailed(key)) return null

        /* 先看磁盘：上次启动存下来的图直接解码上屏 */
        diskFile(key)?.let { f ->
            if (f.exists() && f.length() > 0) {
                val b = runCatching { decodeLimited { decodeDisk(f, maxWidth) } }.getOrNull()
                if (b != null) {
                    cache.put(key, b)
                    remember(url, b)
                    f.setLastModified(System.currentTimeMillis())
                    return b
                }
                runCatching { f.delete() }
            }
        }

        val mine = Any()
        if (inflight.putIfAbsent(key, mine) != null) {
            /* 别人正在下同一张：等它落缓存（最多 18 秒，OkHttp 超时 16 秒），不重复发请求 */
            val until = System.currentTimeMillis() + 18000
            while (System.currentTimeMillis() < until) {
                cache.get(key)?.let { return it }
                if (isFailed(key)) return null
                if (!inflight.containsKey(key)) break
                try { Thread.sleep(40) } catch (e: InterruptedException) { return null }
            }
            cache.get(key)?.let { return it }
            if (isFailed(key)) return null
            if (inflight.putIfAbsent(key, mine) != null) return null
        }

        var acquired = false
        return try {
            acquireGate()
            acquired = true
            /* 排队期间可能已经有人下好了 */
            cache.get(key)?.let { return it }
            val bytes = fetchImage(url, referer)
            if (bytes == null) {
                synchronized(failed) { failed[key] = System.currentTimeMillis() }
                return null
            }
            val bmp = decodeLimited { decodeBytes(bytes, maxWidth) }
            if (bmp != null) {
                cache.put(key, bmp)
                remember(url, bmp)
                saveDisk(key, bytes)
            } else {
                /* 假图（1x1 占位 gif）也按失败记 4 分钟，别每次都重新拉一遍 */
                synchronized(failed) { failed[key] = System.currentTimeMillis() }
            }
            bmp
        } catch (e: Throwable) {
            synchronized(failed) { failed[key] = System.currentTimeMillis() }
            null
        } finally {
            inflight.remove(key, mine)
            if (acquired) releaseGate()
        }
    }
}
