package com.possi.tvbox.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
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
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * 手机版应用内更新：从 GitHub Release 下载手机 arm64 APK，并调起系统安装器。
 *
 * 下载策略（多源并发）：
 *  1. 先探测释放地址：跟随 302 拿到 objects.githubusercontent.com 的最终签名地址、总大小、是否支持 Range；
 *  2. 支持 Range 时按 6 个分片并发拉取（多连接并行，避免单连接被 CDN 限速到几十 KB/s），
 *     每片失败自动重试 3 次，任一分片最终失败则清掉 .part 回退单流；
 *  3. 不支持 Range / 文件太小 / 分片失败 → 回退原来的单连接流式下载。
 * 下载源只允许 GitHub 域名（含跳转后的 objects.githubusercontent.com），进度回到 Compose 主线程。
 */
internal object PhoneUpdater {
    private const val DIR = "update"
    private const val APK = "possi-update.apk"
    private const val PART = "possi-update.apk.part"

    /** 并发分片数：手机网络下 6 路足够把单连接限速吃满，又不至于被 CDN 判成滥用 */
    private const val PARALLEL = 6
    /** 小于 2MB 的包不值得分片 */
    private const val MIN_PARALLEL = 2L * 1024 * 1024
    /** 每片最小 512KB，避免小包切出一堆碎片 */
    private const val MIN_SEG = 512L * 1024

    fun apkFile(c: Context): File = File(File(c.cacheDir, DIR), APK)

    fun hasApk(c: Context): Boolean = apkFile(c).let { it.isFile && it.length() > 1024L * 1024L }

    private fun hostOk(u: URL): Boolean {
        if (!"https".equals(u.protocol, ignoreCase = true)) return false
        val h = (u.host ?: "").lowercase(Locale.ROOT)
        return h == "github.com" || h == "api.github.com" || h.endsWith(".githubusercontent.com")
    }

    private fun open(u: URL, range: String? = null): HttpURLConnection =
        (u.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15000
            readTimeout = 30000
            setRequestProperty("User-Agent", "Possi-Phone-Updater")
            setRequestProperty("Accept", "application/octet-stream")
            /* 二进制包不做压缩协商，Content-Length / Range 才能和实际字节数对上 */
            setRequestProperty("Accept-Encoding", "identity")
            if (range != null) setRequestProperty("Range", range)
        }

    /** 跟随跳转（最多 6 跳），拿到最终地址；每一跳都校验 GitHub 域名。 */
    private fun resolveUrl(url: String, range: String? = null): Pair<String, HttpURLConnection> {
        var cur = url
        for (hop in 0 until 6) {
            val u = URL(cur)
            if (!hostOk(u)) throw Exception("下载地址不受信任")
            val c = open(u, range)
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

    private class Probe(val url: String, val total: Long, val ranged: Boolean)

    /** 用 Range: bytes=0-0 探测最终地址、总大小与是否支持分片。 */
    private fun probe(url: String): Probe {
        val (finalUrl, c) = resolveUrl(url, "bytes=0-0")
        try {
            val code = c.responseCode
            val cr = c.getHeaderField("Content-Range")
            val len = c.contentLengthLong
            if (code == 206 && cr != null && cr.contains("/")) {
                val total = cr.substringAfterLast("/").trim().toLongOrNull() ?: -1L
                if (total > 0) return Probe(finalUrl, total, true)
            }
            return Probe(finalUrl, if (code == 200) len else -1L, false)
        } finally {
            runCatching { c.disconnect() }
        }
    }

    /** 下载到 cacheDir/update/possi-update.apk（先写 .part 再重命名）。 */
    suspend fun download(ctx: Context, url: String, onProgress: suspend (Long, Long) -> Unit): Result<File> =
        withContext(Dispatchers.IO) {
            val app = ctx.applicationContext
            val dir = File(app.cacheDir, DIR)
            if (!dir.exists()) dir.mkdirs()
            val part = File(dir, PART)
            val apk = File(dir, APK)
            if (part.exists()) part.delete()
            try {
                if (apk.exists()) apk.delete()
                val pr = probe(url)
                var total = pr.total
                if (pr.ranged && pr.total >= MIN_PARALLEL) {
                    try {
                        parallelDownload(pr.url, pr.total, part, onProgress)
                        if (part.length() < 1024L * 1024L) throw Exception("下载的安装包不完整")
                        if (!part.renameTo(apk)) throw Exception("保存安装包失败")
                        withContext(Dispatchers.Main.immediate) { onProgress(pr.total, pr.total) }
                        return@withContext Result.success(apk)
                    } catch (e: Throwable) {
                        if (e is CancellationException) throw e
                        /* 分片失败：清掉残片，回退单流再试一次 */
                        runCatching { if (part.exists()) part.delete() }
                    }
                }
                singleDownload(pr.url, total, part, onProgress)
                if (part.length() < 1024L * 1024L) throw Exception("下载的安装包不完整")
                if (apk.exists()) apk.delete()
                if (!part.renameTo(apk)) throw Exception("保存安装包失败")
                val done = part.length().let { if (it > 0) it else total }
                withContext(Dispatchers.Main.immediate) { onProgress(done, if (total > 0) total else done) }
                Result.success(apk)
            } catch (t: Throwable) {
                runCatching { if (part.exists()) part.delete() }
                Result.failure(t)
            }
        }

    /** 单连接流式下载（回退方案）。total 仅用于进度展示，未知传 -1。 */
    private suspend fun singleDownload(
        url: String,
        knownTotal: Long,
        part: File,
        onProgress: suspend (Long, Long) -> Unit
    ) {
        val (_, c0) = resolveUrl(url)
        val c = c0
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
                    withContext(Dispatchers.Main.immediate) { onProgress(got, total) }
                }
            }
            out.flush()
        } finally {
            runCatching { out?.close() }
            runCatching { inp?.close() }
            runCatching { c.disconnect() }
        }
    }

    /** 多连接分片并发下载：6 片并行 Range 拉取，各自随机写 .part 的不重叠区间。 */
    private suspend fun parallelDownload(
        finalUrl: String,
        total: Long,
        part: File,
        onProgress: suspend (Long, Long) -> Unit
    ) {
        val n = minOf(PARALLEL.toInt(), maxOf(2, (total / MIN_SEG).toInt()))
        val seg = (total + n - 1) / n
        RandomAccessFile(part, "rw").use { it.setLength(total) }
        val got = AtomicLong(0)
        val lastEmit = AtomicLong(0)
        coroutineScope {
            val pump = launch {
                while (isActive) {
                    val g = got.get()
                    val now = System.currentTimeMillis()
                    if (now - lastEmit.get() >= 200) {
                        lastEmit.set(now)
                        withContext(Dispatchers.Main.immediate) { onProgress(g, total) }
                    }
                    delay(120)
                }
            }
            try {
                val jobs = (0 until n).map { i ->
                    val start = i * seg
                    val end = minOf(total, start + seg) - 1
                    if (start > end) null else launch(Dispatchers.IO) {
                        fetchRange(finalUrl, part, start, end, got)
                    }
                }
                jobs.forEach { it?.join() }
            } finally {
                pump.cancel()
            }
        }
        if (got.get() < total) throw Exception("分段下载不完整")
    }

    private fun fetchRange(finalUrl: String, part: File, start: Long, end: Long, got: AtomicLong) {
        var attempt = 0
        while (true) {
            try {
                var cur = finalUrl
                var conn: HttpURLConnection? = null
                /* 签名地址过期 / 再次跳转都能跟（最多 4 跳） */
                for (hop in 0 until 4) {
                    val u = URL(cur)
                    if (!hostOk(u)) throw Exception("下载地址不受信任")
                    val c = open(u, "bytes=$start-$end")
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
                    if (code != 206 && code != 200) throw Exception("分段下载返回 $code")
                    RandomAccessFile(part, "rw").use { raf ->
                        raf.seek(start)
                        c.inputStream.use { inp ->
                            val buf = ByteArray(65536)
                            var pos = start
                            var added = 0L
                            while (pos <= end) {
                                val want = minOf(buf.size.toLong(), end - pos + 1).toInt()
                                val n = inp.read(buf, 0, want)
                                if (n < 0) break
                                raf.write(buf, 0, n)
                                pos += n
                                added += n
                                /* 每 128KB 汇总一次，避免多线程抢 AtomicLong */
                                if (added >= 131072L) {
                                    got.addAndGet(added)
                                    added = 0
                                }
                            }
                            if (added > 0) got.addAndGet(added)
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
                if (attempt >= 3) throw e
                runCatching { Thread.sleep(400L * attempt) }
            }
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