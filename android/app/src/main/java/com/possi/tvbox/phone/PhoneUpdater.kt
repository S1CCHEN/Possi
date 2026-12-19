package com.possi.tvbox.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.coroutineContext

/**
 * 手机版应用内更新：从 GitHub Release 流式下载手机 arm64 APK，并调起系统安装器。
 * 下载源只允许 GitHub 域名（含跳转后的 objects.githubusercontent.com），进度回到 Compose 主线程。
 */
internal object PhoneUpdater {
    private const val DIR = "update"
    private const val APK = "possi-update.apk"
    private const val PART = "possi-update.apk.part"

    fun apkFile(c: Context): File = File(File(c.cacheDir, DIR), APK)

    fun hasApk(c: Context): Boolean = apkFile(c).let { it.isFile && it.length() > 1024L * 1024L }

    private fun hostOk(u: URL): Boolean {
        if (!"https".equals(u.protocol, ignoreCase = true)) return false
        val h = (u.host ?: "").lowercase(Locale.ROOT)
        return h == "github.com" || h == "api.github.com" || h.endsWith(".githubusercontent.com")
    }

    /** 流式下载到 cacheDir/update/possi-update.apk（先写 .part 再重命名）。 */
    suspend fun download(ctx: Context, url: String, onProgress: suspend (Long, Long) -> Unit): Result<File> =
        withContext(Dispatchers.IO) {
            val app = ctx.applicationContext
            val dir = File(app.cacheDir, DIR)
            if (!dir.exists()) dir.mkdirs()
            val part = File(dir, PART)
            val apk = File(dir, APK)
            if (part.exists()) part.delete()
            var conn: HttpURLConnection? = null
            var inp: java.io.InputStream? = null
            var out: FileOutputStream? = null
            try {
                var cur = url
                var code = 0
                for (hop in 0 until 6) {
                    val u = URL(cur)
                    if (!hostOk(u)) throw Exception("下载地址不受信任")
                    conn = (u.openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 15000
                        readTimeout = 30000
                        setRequestProperty("User-Agent", "Possi-Phone-Updater")
                        setRequestProperty("Accept", "application/octet-stream")
                        /* 二进制包不做压缩协商，Content-Length 才能和实际字节数对上 */
                        setRequestProperty("Accept-Encoding", "identity")
                    }
                    code = conn.responseCode
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        val loc = conn.getHeaderField("Location")
                        conn.disconnect()
                        conn = null
                        if (loc.isNullOrEmpty()) throw Exception("跳转地址为空")
                        cur = URL(URL(cur), loc).toString()
                        continue
                    }
                    break
                }
                if (code != 200) throw Exception("服务器返回 $code")
                val c = conn ?: throw Exception("连接失败")
                val total = c.contentLengthLong
                out = FileOutputStream(part)
                inp = c.inputStream
                val buf = ByteArray(65536)
                var got = 0L
                var last = 0L
                while (true) {
                    coroutineContext.ensureActive()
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
                out.close(); out = null
                inp.close(); inp = null
                c.disconnect()
                if (got < 1024L * 1024L) throw Exception("下载的安装包不完整")
                if (apk.exists()) apk.delete()
                if (!part.renameTo(apk)) throw Exception("保存安装包失败")
                withContext(Dispatchers.Main.immediate) { onProgress(got, if (total > 0) total else got) }
                Result.success(apk)
            } catch (t: Throwable) {
                runCatching { out?.close() }
                runCatching { inp?.close() }
                runCatching { conn?.disconnect() }
                runCatching { if (part.exists()) part.delete() }
                Result.failure(t)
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