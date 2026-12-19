package com.possi.tvbox.phone

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.net.Proxy
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * 飞牛 fnOS 原生登录 / 文件浏览客户端（与飞牛 Web 端同一套 WebSocket 协议）。
 *
 * 流程（对照 fnOS Web 前端实现）：
 *   1. ws://host:port/websocket?type=main
 *   2. 发 {"req":"util.crypto.getRSAPub"} 拿 RSA 公钥 + si
 *   3. 生成 32 位 AES key 与 16 字节 IV，RSA(PKCS1 v1.5) 加密 key，
 *      AES-256-CBC 加密 {"req":"user.login", user, password, si, ...} 发 {"req":"encrypted", ...}
 *   4. 登录回包 token + secret（secret 用同一把 AES key/IV 解密得到 HMAC 密钥）
 *   5. 后续请求：Base64(HMAC-SHA256(secretKey, json)) + json 作为文本帧发送
 *   6. file.ls 列目录、file.download / 多文件下载拿播放地址
 */
object FnosClient {
    class FnosError(message: String, val needRelogin: Boolean = false) : Exception(message)

    data class Entry(
        val name: String,
        val path: String,
        val isDir: Boolean,
        val size: Long,
        val mtime: Long
    ) {
        val isVideo: Boolean
            get() = !isDir && ext.lowercase() in VIDEO_EXTS
        val ext: String
            get() = if (name.contains('.')) name.substringAfterLast('.') else ""
    }

    private val VIDEO_EXTS = setOf("mp4", "mkv", "avi", "mov", "ts", "m2ts", "m4v", "webm", "flv", "wmv", "rmvb", "rm", "mpg", "mpeg", "3gp")
    private const val ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"

    private val plainClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .build()
    }

    /** 飞牛 NAS 常用自签 HTTPS：仅在 https 场景下信任本机证书（与 Net.java 的 WeChat WebView 策略一致） */
    private val insecureClient: OkHttpClient by lazy {
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(tm), SecureRandom())
        OkHttpClient.Builder()
            .sslSocketFactory(ctx.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .build()
    }

    private fun clientFor(base: String): OkHttpClient =
        if (base.startsWith("https://", true)) insecureClient else plainClient

    private fun randStr(n: Int): String {
        val r = SecureRandom()
        val sb = StringBuilder(n)
        repeat(n) { sb.append(ALPHABET[r.nextInt(ALPHABET.length)]) }
        return sb.toString()
    }

    private fun b64(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun aesCrypt(encrypt: Boolean, data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        val sk = SecretKeySpec(key, "AES")
        val ivs = IvParameterSpec(iv)
        if (encrypt) c.init(Cipher.ENCRYPT_MODE, sk, ivs) else c.init(Cipher.DECRYPT_MODE, sk, ivs)
        return c.doFinal(data)
    }

    private fun rsaEncrypt(pubPem: String, plain: ByteArray): ByteArray {
        val clean = pubPem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .replace(Regex("\\s"), "")
        val spec = X509EncodedKeySpec(Base64.decode(clean, Base64.DEFAULT))
        val pub = KeyFactory.getInstance("RSA").generatePublic(spec)
        val c = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        c.init(Cipher.ENCRYPT_MODE, pub)
        return c.doFinal(plain)
    }

    private fun hmacSign(hmacKey: ByteArray, json: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(hmacKey, "HmacSHA256"))
        return b64(mac.doFinal(json.toByteArray(Charsets.UTF_8)))
    }

    /** 把用户输入的地址整理成可尝试的 http(s) 基地址列表；不写端口时依次试 5666 / 5667 */
    fun candidateBases(raw: String): List<String> {
        var s = raw.trim().trimEnd('/')
        if (s.isEmpty()) return emptyList()
        var scheme = "http://"
        if (s.startsWith("https://", true)) { scheme = "https://"; s = s.substring(8) } else if (s.startsWith("http://", true)) {
            scheme = "http://"; s = s.substring(7)
        }
        val slash = s.indexOf('/')
        val hostPart = if (slash >= 0) s.substring(0, slash) else s
        val tail = if (slash >= 0) s.substring(slash) else ""
        val hasPort = hostPart.contains(':') && !hostPart.endsWith("]")
        return if (hasPort) listOf("$scheme$hostPart$tail") else listOf("$scheme$hostPart:5666$tail", "$scheme$hostPart:5667$tail")
    }

    internal class InboxListener : WebSocketListener() {
        val inbox = LinkedBlockingQueue<String>()
        @Volatile var opened = false
        @Volatile var failed: Throwable? = null
        override fun onOpen(webSocket: WebSocket, response: Response) { opened = true }
        override fun onMessage(webSocket: WebSocket, text: String) { inbox.offer(text) }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) { inbox.offer(bytes.utf8()) }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { inbox.offer("{\"__closed__\":true}") }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            failed = t
            inbox.offer("{\"__closed__\":true}")
        }
    }

    class Session internal constructor(
        val base: String,
        internal val ws: WebSocket,
        internal val listener: InboxListener,
        val token: String,
        internal val hmacKey: ByteArray,
        val uid: Int,
        val userName: String
    ) {
        @Volatile var closed = false
            internal set

        fun close() {
            closed = true
            runCatching { ws.close(1000, null) }
        }

        suspend fun list(path: String): List<Entry> = withContext(Dispatchers.IO) {
            val req = JSONObject().put("req", "file.ls")
            if (path.isNotEmpty()) req.put("path", path)
            val r = request(this@Session, req)
            val files = r.optJSONArray("files") ?: JSONArray()
            val out = ArrayList<Entry>(files.length())
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                val name = f.optString("name")
                if (name.isEmpty()) continue
                val isDir = f.optInt("dir", 0) == 1
                val full = if (path.isEmpty()) {
                    val v = f.optInt("v", 1)
                    val u = f.optInt("uid", uid)
                    "vol$v/$u/$name"
                } else {
                    "${path.trimEnd('/')}/$name"
                }
                out.add(
                    Entry(
                        name = name,
                        path = full,
                        isDir = isDir,
                        size = f.optLong("size", 0L),
                        mtime = f.optLong("mtim", f.optLong("btim", 0L))
                    )
                )
            }
            out.sortedWith(compareByDescending<Entry> { it.isDir }.thenBy { it.name.lowercase() })
        }

        /** 取单个文件的直链：优先 file.download，失败回退 /multiple-download（与网页端「下载」一致） */
        suspend fun downloadUrl(path: String, name: String): String = withContext(Dispatchers.IO) {
            var url = ""
            try {
                val req = JSONObject().put("req", "file.download")
                    .put("files", JSONArray().put(path))
                val r = request(this@Session, req)
                val arr = r.optJSONArray("download")
                if (arr != null && arr.length() > 0) {
                    val first = arr.opt(0)
                    url = when (first) {
                        is String -> first
                        is JSONObject -> first.optString("url").ifEmpty { first.optString("path") }
                        else -> ""
                    }
                }
            } catch (_: Throwable) { }
            if (url.isEmpty()) {
                val body = JSONObject()
                    .put("token", token)
                    .put("paths", JSONArray().put(path))
                    .put("downloadLimit", 2)
                    .put("noZipWhenSingleFile", true)
                    .put("zipFileName", name)
                val req = Request.Builder()
                    .url("$base/multiple-download")
                    .post(RequestBody.create(MediaType.parse("application/json"), body.toString()))
                    .header("Cookie", "fnos-token=$token")
                    .build()
                val resp = clientFor(base).newCall(req).execute()
                resp.use { r ->
                    val text = r.body()?.string().orEmpty()
                    if (!r.isSuccessful) throw FnosError("获取播放地址失败（HTTP ${r.code()}）")
                    val tk = runCatching { JSONObject(text).optString("token") }.getOrDefault("")
                    if (tk.isEmpty()) throw FnosError("获取播放地址失败")
                    url = "$base/multiple-download?token=$tk"
                }
            }
            absoluteUrl(base, url)
        }
    }

    private fun absoluteUrl(base: String, u: String): String {
        if (u.startsWith("http://", true) || u.startsWith("https://", true)) return u
        return if (u.startsWith("/")) base + u else "$base/$u"
    }

    private fun awaitMessage(inbox: LinkedBlockingQueue<String>, reqid: String, timeoutSec: Long = 12): JSONObject {
        val deadline = System.currentTimeMillis() + timeoutSec * 1000
        while (true) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) throw FnosError("连接超时，请检查地址和端口")
            val raw = inbox.poll(left, TimeUnit.MILLISECONDS) ?: throw FnosError("连接超时，请检查地址和端口")
            if (raw.contains("\"__closed__\"")) throw FnosError("连接已断开", needRelogin = true)
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: continue
            if (obj.optString("reqid") == reqid) return obj
            // 心跳 / 设备通知等无 reqid 或其它 reqid 的消息直接跳过
        }
    }

    private fun checkResult(r: JSONObject, action: String) {
        val errno = r.optInt("errno", 0)
        val result = r.optString("result")
        if (result == "fail" || errno != 0) {
            val msg = when (errno) {
                4224 -> "登录已过期，请重新登录"
                131072 -> "用户名或密码错误"
                131073 -> "用户名不存在"
                135168 -> "登录凭证无效"
                65534 -> "签名校验失败"
                8192 -> "请求参数错误"
                4100 -> "文件或目录不存在"
                4352 -> "权限不足"
                else -> r.optString("errmsg").ifEmpty { "$action 失败（错误码 $errno）" }
            }
            throw FnosError(msg, needRelogin = errno == 4224)
        }
    }

    private fun request(s: Session, req: JSONObject): JSONObject {
        if (s.closed) throw FnosError("连接已断开", needRelogin = true)
        val reqid = "p${System.currentTimeMillis()}${(Math.random() * 100000).toInt()}"
        val body = JSONObject()
        body.put("reqid", reqid)
        val keys = req.keys()
        while (keys.hasNext()) { val k = keys.next(); body.put(k, req.get(k)) }
        val json = body.toString()
        val sign = hmacSign(s.hmacKey, json)
        val sent = s.ws.send(sign + json)
        if (!sent) throw FnosError("连接已断开", needRelogin = true)
        val r = awaitMessage(s.listener.inbox, reqid)
        checkResult(r, req.optString("req"))
        return r
    }

    private suspend fun openAndLogin(base: String, user: String, pass: String): Session = withContext(Dispatchers.IO) {
        val wsUrl = (if (base.startsWith("https://", true)) "wss://" else "ws://") + base.substringAfter("://") + "/websocket?type=main"
        val listener = InboxListener()
        val req = Request.Builder().url(wsUrl).build()
        val ws = clientFor(base).newWebSocket(req, listener)
        try {
            // 等连接打开（onOpen 或 onFailure）
            val deadline = System.currentTimeMillis() + 7000
            while (!listener.opened) {
                listener.failed?.let { throw FnosError("无法连接：${it.message ?: "网络错误"}") }
                if (System.currentTimeMillis() > deadline) throw FnosError("连接超时，请检查地址和端口")
                Thread.sleep(30)
            }

            // 1) 取 RSA 公钥 + si
            val pubReq = JSONObject().put("req", "util.crypto.getRSAPub").put("reqid", "p0")
            ws.send(pubReq.toString())
            val pubR = awaitMessage(listener.inbox, "p0")
            val pub = pubR.optString("pub")
            val si = pubR.optString("si")
            if (pub.isEmpty()) throw FnosError("获取登录公钥失败")

            // 2) AES key / IV + RSA 加密 key
            val aesKeyStr = randStr(32)
            val aesKey = aesKeyStr.toByteArray(Charsets.UTF_8)
            val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
            val rsa = rsaEncrypt(pub, aesKey)
            val did = "possi-" + randStr(16)

            val loginBody = JSONObject()
                .put("req", "user.login")
                .put("reqid", "p1")
                .put("user", user)
                .put("password", pass)
                .put("deviceType", "Browser")
                .put("deviceName", "Android-Possi")
                .put("stay", true)
                .put("si", si)
                .put("did", did)
            val cipherText = aesCrypt(true, loginBody.toString().toByteArray(Charsets.UTF_8), aesKey, iv)
            val encFrame = JSONObject()
                .put("req", "encrypted")
                .put("iv", b64(iv))
                .put("rsa", b64(rsa))
                .put("aes", b64(cipherText))
            ws.send(encFrame.toString())

            val r = awaitMessage(listener.inbox, "p1", 15)
            val result = r.optString("result")
            val errno = r.optInt("errno", 0)
            if (result == "fail" || errno != 0) {
                val msg = when (errno) {
                    131072 -> "用户名或密码错误"
                    131073 -> "用户名不存在"
                    8192 -> "请求参数错误"
                    else -> r.optString("errmsg").ifEmpty { "登录失败（错误码 $errno）" }
                }
                throw FnosError(msg)
            }

            val isBind2fa = r.optBoolean("isBindTwofaSecret", false)
            val isTrusted = r.optBoolean("isTrustedDevice", false)
            val token = r.optString("token")
            if (token.isEmpty()) {
                throw FnosError(
                    if (isBind2fa && !isTrusted) "该飞牛账号已开启两步验证，暂不支持在 Possi 内登录；可在飞牛中新建一个未开启两步验证的账号使用"
                    else "该飞牛账号需要两步验证，暂不支持在 Possi 内登录"
                )
            }
            val secretEnc = r.optString("secret")
            if (secretEnc.isEmpty()) throw FnosError("登录失败：未返回签名密钥")
            val secretStr = String(aesCrypt(false, Base64.decode(secretEnc, Base64.DEFAULT), aesKey, iv), Charsets.UTF_8)
            val hmacKey = Base64.decode(secretStr, Base64.DEFAULT)
            val uid = r.optInt("uid", 1000).let { if (it <= 0) 1000 else it }
            Session(base, ws, listener, token, hmacKey, uid, user)
        } catch (e: Throwable) {
            runCatching { ws.close(1000, null) }
            throw e
        }
    }

    /** 用地址 / 账号 / 密码登录；地址未写端口时自动尝试 5666 与 5667 */
    suspend fun login(rawUrl: String, user: String, pass: String): Session {
        if (user.isBlank()) throw FnosError("请输入飞牛账号")
        if (pass.isEmpty()) throw FnosError("请输入密码")
        val bases = candidateBases(rawUrl)
        if (bases.isEmpty()) throw FnosError("请输入飞牛 NAS 地址")
        var lastErr: Throwable? = null
        for (b in bases) {
            try {
                return openAndLogin(b, user.trim(), pass)
            } catch (e: FnosError) {
                lastErr = e
                // 凭据错误 / 两步验证等业务错误：地址已通，直接抛，不再试其它端口
                if (e.message?.contains("超时") != true && e.message?.contains("无法连接") != true && e.message?.contains("断开") != true) throw e
            } catch (e: Throwable) {
                lastErr = e
            }
        }
        throw FnosError(lastErr?.message?.ifEmpty { "连接失败，请检查地址和端口" } ?: "连接失败，请检查地址和端口")
    }

    fun fmtSize(bytes: Long): String {
        if (bytes <= 0) return ""
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = bytes.toDouble()
        var i = 0
        while (v >= 1024 && i < units.size - 1) { v /= 1024; i++ }
        return if (i == 0) "${bytes}B" else String.format("%.1f%s", v, units[i])
    }
}