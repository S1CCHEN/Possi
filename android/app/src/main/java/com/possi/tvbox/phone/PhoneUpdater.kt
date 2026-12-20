package com.possi.tvbox.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 手机版应用内更新：多源选择 + 分片并发下载手机 arm64 APK，并调起系统安装器。
 *
 * 解决国内直连 GitHub Release CDN（release-assets.githubusercontent.com）经常 DNS 解析失败 / 只有几十 KB 的问题：
 *  1. 候选源 = 多个 GitHub 镜像（按实测速度排序）+ GitHub 官方直连，所有源并发探测（各读 128KB 测真实速度，最多 3 秒）；
 *  2. 选吞吐最快的可用源；支持 Range 时用 6 路 Range 分片并发写 .part（每片独立计数，重试清零不虚增进度），
 *     每片失败重试，仍失败则换下一个源重来（不跨源拼接，避免坏源污染）；
 *  3. 完成后校验：文件长度必须等于总大小 + APK 签名必须与当前已安装 App 一致（镜像站无法塞包）；
 *  4. 单个源失败自动依次回退其余源；全部失败才报错（更新页提供「用浏览器下载」兜底）。
 * 进度按真实已写字节统计，永远不会超过总大小。
 */
internal object PhoneUpdater {
    private const val DIR = "update"
    private const val APK = "possi-update.apk"
    private const val PART = "possi-update.apk.part"

    /** 并发分片数 */
    private const val PARALLEL = 6
    /** 小于 1MB 的包不值得分片 */
    private const val MIN_PARALLEL = 1L * 1024 * 1024
    /** 每片最小 256KB */
    private const val MIN_SEG = 256L * 1024
    /** 探针读取字节数 */
    private const val PROBE_BYTES = 128 * 1024

    /** GitHub 镜像前缀（按实测速度排序，镜像 URL = 前缀 + 原始 GitHub 链接） */
    private val MIRRORS = listOf(
        "https://hk.gh-proxy.org/",
        "https://hk.gh-proxy.com/",
        "https://gh-proxy.org/",
        "https://ghfast.top/",
        "https://gh-proxy.com/"
    )
    private val MIRROR_HOSTS = setOf(
        "hk.gh-proxy.org", "hk.gh-proxy.com", "gh-proxy.org", "ghfast.top", "gh-proxy.com"
    )

    fun apkFile(c: Context): File = File(File(c.cacheDir, DIR), APK)

    fun hasApk(c: Context): Boolean = apkFile(c).let { it.isFile && it.length() > 1024L * 1024L }

    /** 浏览器兜底下载链接（走最快的镜像） */
    fun browserUrl(orig: String): String =
        if (orig.startsWith("https://github.com/")) MIRRORS[0] + orig else orig

    private fun hostOk(u: URL): Boolean {
        if (!"https".equals(u.protocol, ignoreCase = true)) return false
        val h = (u.host ?: "").lowercase(Locale.ROOT)
        return h == "github.com" || h == "api.github.com" || h.endsWith(".githubusercontent.com") || MIRROR_HOSTS.contains(h)
    }

    private fun open(u: URL, range: String? = null, readMs: Int = 20000): HttpURLConnection =
        (u.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 7000
            readTimeout = readMs
            setRequestProperty("User-Agent", "Possi-Phone-Updater")
            setRequestProperty("Accept", "application/octet-stream")
            /* 二进制包不做压缩协商，Content-Length / Range 才能和实际字节数对上 */
            setRequestProperty("Accept-Encoding", "identity")
            if (range != null) setRequestProperty("Range", range)
        }

    /** 跟随跳转（最多 6 跳），每一跳都校验允许的主机；返回最终 URL 与已拿到的连接。 */
    private fun resolve(url: String, range: String?, readMs: Int = 20000): Pair<String, HttpURLConnection> {
        var cur = url
        for (hop in 0 until 6) {
            val u = URL(cur)
            if (!hostOk(u)) throw Exception("下载地址不受信任")
            val c = open(u, range, readMs)
            val code = c.responseCode
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                val loc = c.getHeaderField("Location")
                c.disconnect()
                if (loc.isNullOrEmpty()) throw Exception("跳转地址为空")
                cur = URL(URL(cur), loc).toString()
                continue
            }
            return cur to c
        }
        throw Exception("跳转次数过多")
    }

    private class Src(val url: String, val finalUrl: String, val total: Long, val ranged: Boolean, val speed: Long)

    /** 探测单个源：读最多 128KB（最多 3 秒）测吞吐，返回 null 表示不可用。 */
    private fun probe(cand: String): Src? {
        val t0 = System.nanoTime()
        try {
            val (finalUrl, c) = resolve(cand, "bytes=0-${PROBE_BYTES - 1}", 6000)
            try {
                val code = c.responseCode
                if (code != 206 && code != 200) return null
                val cr = c.getHeaderField("Content-Range")
                val total: Long
                val ranged: Boolean
                if (code == 206 && cr != null && cr.contains("/")) {
                    total = cr.substringAfterLast("/").trim().toLongOrNull() ?: -1L
                    ranged = total > 0
                } else {
                    total = c.contentLengthLong
                    ranged = false
                }
                var got = 0L
                try {
                    c.inputStream.use { inp ->
                        val buf = ByteArray(16384)
                        while (got < PROBE_BYTES) {
                            val want = minOf(buf.size.toLong(), PROBE_BYTES - got).toInt()
                            val n = inp.read(buf, 0, want)
                            if (n < 0) break
                            got += n
                            if (System.nanoTime() - t0 > 3_000_000_000L) break
                        }
                    }
                } catch (_: Throwable) {
                    /* 读超时也按已读字节算速度 */
                }
                if (got < 8192) return null
                val ms = maxOf(1L, (System.nanoTime() - t0) / 1_000_000L)
                return Src(cand, finalUrl, total, ranged, got * 1000L / ms)
            } finally {
                runCatching { c.disconnect() }
            }
        } catch (_: Throwable) {
            return null
        }
    }

    /** 所有候选源并发探测，按实测速度从快到慢返回可用源。 */
    private fun pickSources(orig: String): List<Src> {
        val cands = ArrayList<String>()
        for (m in MIRRORS) cands.add(m + orig)
        cands.add(orig)
        val pool = Executors.newFixedThreadPool(cands.size)
        val results: MutableList<Src> = Collections.synchronizedList(ArrayList())
        val latch = CountDownLatch(cands.size)
        for (c in cands) {
            pool.execute {
                try {
                    probe(c)?.let { results.add(it) }
                } finally {
                    latch.countDown()
                }
            }
        }
        try {
            latch.await(7500, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        runCatching { pool.shutdownNow() }
        return synchronized(results) { results.sortedByDescending { it.speed } }
    }

    /** 下载到 cacheDir/update/possi-update.apk（先写 .part，校验通过再重命名）。 */
    suspend fun download(ctx: Context, url: String, onProgress: suspend (Long, Long) -> Unit): Result<File> =
        withContext(Dispatchers.IO) {
            val app = ctx.applicationContext
            val dir = File(app.cacheDir, DIR)
            if (!dir.exists()) dir.mkdirs()
            val part = File(dir, PART)
            val apk = File(dir, APK)
            if (part.exists()) part.delete()
            try {
                val sources = pickSources(url)
                if (sources.isEmpty()) throw Exception("所有下载源均连接失败，请检查网络")
                var lastErr: Throwable? = null
                for (src in sources) {
                    try {
                        if (part.exists()) part.delete()
                        val total = src.total
                        if (src.ranged && total >= MIN_PARALLEL) {
                            try {
                                parallelDownload(src, part, onProgress)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                /* 并行失败：清掉残片，换同一源单流再试 */
                                runCatching { if (part.exists()) part.delete() }
                                singleDownload(src.finalUrl, total, part, onProgress)
                            }
                        } else {
                            singleDownload(src.finalUrl, total, part, onProgress)
                        }
                        val len = part.length()
                        if (len < 1024L * 1024L) throw Exception("安装包不完整")
                        if (total > 0 && len != total) throw Exception("安装包大小不一致（$len/$total）")
                        if (!sameSignature(app, part)) throw Exception("安装包签名校验失败，已拒绝该下载源")
                        if (apk.exists()) apk.delete()
                        if (!part.renameTo(apk)) throw Exception("保存安装包失败")
                        val done = len
                        withContext(Dispatchers.Main.immediate) { onProgress(done, if (total > 0) total else done) }
                        return@withContext Result.success(apk)
                    } catch (e: Throwable) {
                        if (e is CancellationException) throw e
                        lastErr = e
                        runCatching { if (part.exists()) part.delete() }
                    }
                }
                throw Exception(lastErr?.message ?: "下载失败")
            } catch (t: Throwable) {
                runCatching { if (part.exists()) part.delete() }
                if (t is CancellationException) throw t
                Result.failure(t)
            }
        }

    /** 单连接流式下载（回退方案）。knownTotal 仅用于进度展示，未知传 -1。 */
    private suspend fun singleDownload(
        url: String,
        knownTotal: Long,
        part: File,
        onProgress: suspend (Long, Long) -> Unit
    ) {
        val (_, c) = resolve(url, null)
        var inp: java.io.InputStream? = null
        var out: FileOutputStream? = null
        try {
            val code = c.responseCode
            if (code != 200) throw Exception("服务器返回 $code")
            val total = if (c.contentLengthLong > 0) c.contentLengthLong else knownTotal
            out = FileOutputStream(part)
            inp = c.inputStream
            val buf = ByteArray(65536)
            var got = 0L
            var last = 0L
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                got += n
                val now = System.currentTimeMillis()
                if (now - last >= 200) {
                    last = now
                    val g = if (total > 0 && got > total) total else got
                    withContext(Dispatchers.Main.immediate) { onProgress(g, total) }
                }
            }
            out.flush()
        } finally {
            runCatching { out?.close() }
            runCatching { inp?.close() }
            runCatching { c.disconnect() }
        }
    }

    /** 多连接分片并发下载：每片独立计数（重试清零），总进度 = 各片真实已写字节之和，绝不超过总大小。 */
    private suspend fun parallelDownload(src: Src, part: File, onProgress: suspend (Long, Long) -> Unit) {
        val total = src.total
        val n = minOf(PARALLEL, maxOf(2, (total / MIN_SEG).toInt()))
        val seg = (total + n - 1) / n
        RandomAccessFile(part, "rw").use { it.setLength(total) }
        val counts = Array(n) { AtomicLong(0) }
        val lastEmit = AtomicLong(0)
        coroutineScope {
            val pump = launch {
                while (isActive) {
                    val now = System.currentTimeMillis()
                    if (now - lastEmit.get() >= 200) {
                        lastEmit.set(now)
                        var sum = 0L
                        for (c in counts) sum += c.get()
                        if (sum > total) sum = total
                        withContext(Dispatchers.Main.immediate) { onProgress(sum, total) }
                    }
                    delay(100)
                }
            }
            try {
                val jobs = (0 until n).map { i ->
                    val start = i * seg
                    val end = minOf(total, start + seg) - 1
                    if (start > end) null else launch(Dispatchers.IO) {
                        fetchRange(src.finalUrl, part, start, end, counts[i])
                    }
                }
                jobs.forEach { it?.join() }
            } finally {
                pump.cancel()
            }
        }
        var sum = 0L
        for (c in counts) sum += c.get()
        if (sum < total) throw Exception("分段下载不完整")
    }

    /** 下载单个分片 [start, end]；每次重试先把该片计数清零再计。 */
    private fun fetchRange(finalUrl: String, part: File, start: Long, end: Long, segGot: AtomicLong) {
        var attempt = 0
        while (true) {
            segGot.set(0)
            try {
                var cur = finalUrl
                var conn: HttpURLConnection? = null
                for (hop in 0 until 4) {
                    val u = URL(cur)
                    if (!hostOk(u)) throw Exception("下载地址不受信任")
                    val c = open(u, "bytes=$start-$end", 20000)
                    val code = c.responseCode
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        val loc = c.getHeaderField("Location")
                        c.disconnect()
                        if (loc.isNullOrEmpty()) throw Exception("跳转地址为空")
                        cur = URL(URL(cur), loc).toString()
                        continue
                    }
                    conn = c
                    break
                }
                val c = conn ?: throw Exception("分段连接失败")
                try {
                    val code = c.responseCode
                    if (code != 206) throw Exception("分段下载返回 $code")
                    RandomAccessFile(part, "rw").use { raf ->
                        raf.seek(start)
                        c.inputStream.use { inp ->
                            val buf = ByteArray(65536)
                            var pos = start
                            var pending = 0L
                            while (pos <= end) {
                                val want = minOf(buf.size.toLong(), end - pos + 1).toInt()
                                val n = inp.read(buf, 0, want)
                                if (n < 0) break
                                raf.write(buf, 0, n)
                                pos += n
                                pending += n
                                if (pending >= 65536L) {
                                    segGot.addAndGet(pending)
                                    pending = 0
                                }
                            }
                            if (pending > 0) segGot.addAndGet(pending)
                            if (pos <= end) throw Exception("分段下载中断")
                        }
                    }
                    return
                } finally {
                    runCatching { c.disconnect() }
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                attempt++
                if (attempt >= 4) throw e
                runCatching { Thread.sleep(300L * attempt) }
            }
        }
    }

    /** 校验下载的 APK 签名与当前已安装 App 一致（防止镜像站返回被篡改的包）。 */
    private fun sameSignature(ctx: Context, apk: File): Boolean {
        return try {
            val pm = ctx.packageManager
            val archive = if (Build.VERSION.SDK_INT >= 28) {
                pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apk.absolutePath, PackageManager.GET_SIGNATURES)
            } ?: return false
            val installed = if (Build.VERSION.SDK_INT >= 28) {
                pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES)
            }
            val a = if (Build.VERSION.SDK_INT >= 28) archive.signingInfo?.apkContentsSigners else {
                @Suppress("DEPRECATION") archive.signatures
            }
            val b = if (Build.VERSION.SDK_INT >= 28) installed.signingInfo?.apkContentsSigners else {
                @Suppress("DEPRECATION") installed.signatures
            }
            if (a.isNullOrEmpty() || b.isNullOrEmpty()) return false
            val setB = b.map { Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) }.toSet()
            a.all { Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP) in setB }
        } catch (_: Throwable) {
            false
        }
    }

    fun canInstall(act: Activity): Boolean =
        Build.VERSION.SDK_INT < 26 || act.packageManager.canRequestPackageInstalls()

    /** 调起系统安装器；返回 started / need-permission / no-apk / error:xxx。 */
    fun install(act: Activity): String {
        if (!hasApk(act)) return "no-apk"
        if (!canInstall(act)) {
            try {
                val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.packageName))
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                act.startActivity(i)
                return "need-permission"
            } catch (t: Throwable) {
                return "error:无法打开安装权限设置"
            }
        }
        return if (launch(act)) "started" else "error:无法调起系统安装器"
    }

    private fun launch(act: Activity): Boolean {
        return try {
            val apk = apkFile(act)
            if (!apk.isFile) return false
            val uri = FileProvider.getUriForFile(act, act.packageName + ".fileprovider", apk)
            val i = Intent(Intent.ACTION_VIEW)
            i.setDataAndType(uri, "application/vnd.android.package-archive")
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            act.startActivity(i)
            true
        } catch (t: Throwable) {
            false
        }
    }

    fun openUrl(ctx: Context, url: String): Boolean {
        return try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            true
        } catch (t: Throwable) {
            false
        }
    }
}