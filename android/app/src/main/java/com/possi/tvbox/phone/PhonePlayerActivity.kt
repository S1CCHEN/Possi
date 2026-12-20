package com.possi.tvbox.phone

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.util.TypedValue
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import android.content.res.Configuration
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.ParsingLoadable
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.possi.tvbox.Danmaku
import com.possi.tvbox.DanmakuView
import com.possi.tvbox.IjkPlayerCore
import com.possi.tvbox.PlayUrls
import com.possi.tvbox.PossiPlayer
import com.possi.tvbox.PossiToast
import com.possi.tvbox.ScanUiStyler
import java.io.ByteArrayInputStream
import com.possi.tvbox.ui.TvDetail
import com.possi.tvbox.ui.TvItem
import com.possi.tvbox.ui.TvLine
import com.possi.tvbox.ui.parseDetail
import com.possi.tvbox.ui.parseItems
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.math.abs

/* =====================================================================
   播放页 · 定稿 D「深色浮岛」
   - 顶部：返回圆钮 · 标题胶囊「繁花 · 第 8 集 / 30」· 投屏 / 画中画 / 更多
   - 底部深色液态玻璃浮岛：进度条 + 左（选集圆钮 · 倍速胶囊）中（快退 10s · 白圆播放 58 · 快进 10s）右（字幕 · 弹幕）
   - 选集面板：可切线路（夸父 / 量子 / 优西）+ 集数网格
   - 手势：单击控制层 / 双击播放暂停 / 左右双击快退快进 / 横滑进度 / 左侧亮度 / 右侧音量 / 长按 2x / 锁定
   - 演示片源：Big Buck Bunny HLS 测试流（离线时回退海报底 + 控件照常可用）
   ===================================================================== */

private const val DEMO_STREAM = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8"
private val SPEEDS = listOf(1.0f, 1.25f, 1.5f, 2.0f)
private val DM_SIZE_OPTS = listOf(12f, 14f, 17f, 20f, 24f, 28f)
private val DM_ALPHA_OPTS = listOf(30, 50, 70, 85, 100)
private val DM_AREA_OPTS = listOf(30, 50, 75, 100)
private val DM_SPEED_OPTS = listOf(8f, 10f, 12f, 15f, 18f)

internal data class RealPlaySpec(
    val title: String,
    val poster: String,
    val posterRef: String,
    val itemId: String,
    val lines: List<TvLine>,
    val startLine: Int,
    val startEp: Int,
    val initialUrl: String,
    val initialHeader: String,
    val initialFormat: String = "",
    val danmaku: String = "",
    val vertical: Boolean = false,
    /** 断点续播：起播后跳到这个位置（毫秒），0 = 从头播 */
    val startPosMs: Long = 0L
)

/** 请求头：必须带默认 UA（ExoPlayer 自带的 ExoPlayerLib UA 在不少点播 CDN 上会 403，TV 端一直是同一套默认 UA） */
private fun parseHeaderMap(text: String): Map<String, String> {
    val out = linkedMapOf("User-Agent" to PlayUrls.UA_DEFAULT)
    if (text.isBlank()) return out
    text.split('\n', '\r').forEach { raw ->
        val line = raw.trim()
        if (line.isEmpty()) return@forEach
        val i = line.indexOf(':')
        if (i > 0) {
            val k = line.substring(0, i).trim()
            val v = line.substring(i + 1).trim()
            if (k.isNotEmpty() && v.isNotEmpty()) {
                if (k.equals("user-agent", ignoreCase = true)) out["User-Agent"] = v
                else out[k] = v
            }
        }
    }
    return out
}

/* 403/404 时的 UA 兜底顺序（社区「伪装成华为播放器」的实质就是让 CDN 的 UA 白名单放行）：
   桌面 Chrome → 华为平板/TV 播放器 UA。只在带 HTTP 状态码的失败时各试一次 */
private val UA_FALLBACKS = listOf(
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
    "Mozilla/5.0 (Linux; Android 12; HUAWEI SCMR-W09) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/114.0.0.0 Safari/537.36"
)

/** 把 header 文本里的 User-Agent 换成指定 UA（原文本没有 UA 就补上），其余头原样保留 */
private fun headerWithUa(text: String, ua: String): String {
    val kept = text.split('\n', '\r').map { it.trim() }.filter { line ->
        line.isNotEmpty() && !(line.contains(':') &&
            line.substringBefore(':').trim().equals("user-agent", ignoreCase = true))
    }
    return (listOf("User-Agent: $ua") + kept).joinToString("\r\n")
}

/** 从地址 / 服务端给的 format 猜媒体类型；null = 不强制，交给 ExoPlayer 按扩展名和内容嗅探 */
private fun guessMime(url: String, format: String = ""): String? {
    val path = runCatching { android.net.Uri.parse(url).path ?: "" }.getOrDefault("").lowercase()
    val ext = if (path.contains('.')) path.substringAfterLast('.') else ""
    when (ext) {
        "m3u8" -> return MimeTypes.APPLICATION_M3U8
        "mpd" -> return MimeTypes.APPLICATION_MPD
        "mp4", "m4v", "mov" -> return "video/mp4"
        "flv" -> return "video/x-flv"
        "mkv" -> return "video/x-matroska"
        "webm" -> return "video/webm"
        "ts" -> return "video/mp2t"
        "avi" -> return "video/avi"
    }
    val low = url.lowercase()
    val fmt = format.lowercase()
    return when {
        low.contains(".m3u8") || low.contains("m3u8") || low.contains("live.php") || fmt.contains("mpegurl") -> MimeTypes.APPLICATION_M3U8
        low.contains(".mpd") || fmt.contains("dash+xml") -> MimeTypes.APPLICATION_MPD
        fmt.startsWith("video/") -> fmt
        else -> null
    }
}

/** 地址没有明确扩展名（接口 / 代理地址）才值得在失败时互换 MIME 重试一次 */
private fun mimeAmbiguous(url: String): Boolean {
    val path = runCatching { android.net.Uri.parse(url).path ?: "" }.getOrDefault("").lowercase()
    val ext = if (path.contains('.')) path.substringAfterLast('.') else ""
    return ext.isEmpty() || ext !in setOf("m3u8", "mpd", "mp4", "m4v", "mov", "flv", "mkv", "webm", "ts", "avi")
}

/**
 * 点播 m3u8 修补解析器（只在点播播放器里启用，直播/预览仍走默认解析）。
 *
 * 不少采集站给的点播 m3u8 没写 `#EXT-X-ENDLIST`，ExoPlayer 会把它当直播流：
 * 一直刷新播放列表，20 秒后发现内容没变就抛 `PlaylistStuckException`，表现就是
 * 「播一会儿 / 刚出画面就失败」。这里给缺 ENDLIST 的媒体播放列表补一行，
 * 让它按 VOD 处理（播完就结束，不再刷新、不再判 stuck）。
 * 多码率主列表（带 #EXT-X-STREAM-INF）不动，子列表会各自过这里。
 */
@androidx.annotation.OptIn(UnstableApi::class)
private class VodHlsParserFactory : HlsPlaylistParserFactory {
    override fun createPlaylistParser(): ParsingLoadable.Parser<HlsPlaylist> =
        wrap(HlsPlaylistParser())

    override fun createPlaylistParser(
        multivariantPlaylist: HlsMultivariantPlaylist,
        mediaPlaylist: HlsMediaPlaylist?
    ): ParsingLoadable.Parser<HlsPlaylist> =
        wrap(HlsPlaylistParser(multivariantPlaylist, mediaPlaylist))

    private fun wrap(delegate: HlsPlaylistParser): ParsingLoadable.Parser<HlsPlaylist> =
        ParsingLoadable.Parser { uri, inputStream ->
            val text = runCatching { inputStream.readBytes().toString(Charsets.UTF_8) }.getOrNull()
            if (text.isNullOrEmpty()) {
                delegate.parse(uri, ByteArrayInputStream(ByteArray(0)))
            } else {
                delegate.parse(uri, ByteArrayInputStream(patchVodPlaylist(text).toByteArray(Charsets.UTF_8)))
            }
        }

    companion object {
        internal fun patchVodPlaylist(text: String): String {
            if (!text.contains("#EXT-X-STREAM-INF") && text.contains("#EXTINF") && !text.contains("#EXT-X-ENDLIST")) {
                val nl = if (text.endsWith("\n")) "" else "\n"
                return text + nl + "#EXT-X-ENDLIST\n"
            }
            return text
        }
    }
}

/**
 * 真正交给 ExoPlayer 的 MediaSource：
 * - 先 PlayUrls.fix：spider/网盘源给的 http://127.0.0.1:-1/… 占位端口换成内置代理真实端口，p2p:// 改写；
 * - 再 PlayUrls.encodeUrl：网盘代理地址里带中文片名和空格（…/proxy/play/夸父盘/三川镇秘事/1080P 中字.mp4），
 *   不编码时 HttpURLConnection 的请求行会被空格拆坏 → 播放直接报错；
 * - 默认 UA + 服务端 header + 和 TV 同一份点播磁盘缓存；
 * - MIME：有明确扩展名 / 调用方强制才指定，否则让 ExoPlayer 嗅探。
 *   （原来所有无扩展名 http 地址一律当 HLS，网盘/接口给的 MP4 直链全失败。）
 * - forceVodHls：点播 HLS 用 [VodHlsParserFactory]（缺 #EXT-X-ENDLIST 的 m3u8 补成 VOD）。
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal fun mediaSourceFor(
    ctx: Context, rawUrl: String, header: String,
    mimeOverride: String? = null, format: String = "",
    forceVodHls: Boolean = false
): MediaSource {
    val url = PlayUrls.encodeUrl(PlayUrls.fix(ctx, rawUrl))
    val http = DefaultHttpDataSource.Factory()
        .setDefaultRequestProperties(parseHeaderMap(header))
        .setAllowCrossProtocolRedirects(true)
        /* 8~10 秒快速失败：坏线路 / 死 CDN 不再白等 20 秒才交给换线 */
        .setConnectTimeoutMs(10_000)
        .setReadTimeoutMs(12_000)
    val upstream: androidx.media3.datasource.DataSource.Factory = PlayUrls.wrapCache(ctx, http)
    val mime = mimeOverride ?: guessMime(url, format)
    val item = MediaItem.Builder().setUri(url).apply { if (mime != null) setMimeType(mime) }.build()
    /* 不少采集站的 TS 分片没有 AUD / 没有 IDR 关键帧，Exo 默认解析器会一直卡在缓冲；
       打开这两个标志（media3 1.11 在 DefaultTsPayloadReaderFactory 上）能明显减少「有地址但不出画面」 */
    val tsFlags = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
        DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS
    if (forceVodHls && mime == MimeTypes.APPLICATION_M3U8) {
        return HlsMediaSource.Factory(upstream)
            .setExtractorFactory(DefaultHlsExtractorFactory(tsFlags, true))
            .setPlaylistParserFactory(VodHlsParserFactory())
            .createMediaSource(item)
    }
    return DefaultMediaSourceFactory(upstream, DefaultExtractorsFactory().setTsExtractorFlags(tsFlags))
        .createMediaSource(item)
}

/*
 * 播放控制抽象：Exo 为主，IJK（FFmpeg）为兜底。
 * 界面只认这个接口，切内核时上层的进度 / 手势 / 倍速代码不用分叉。
 */
internal class PlayCtl {
    var exo: ExoPlayer? = null
    var ijk: IjkPlayerCore? = null

    val useIjk: Boolean get() = ijk != null

    val playbackState: Int
        get() {
            val k = ijk
            if (k != null) return when (k.state()) {
                PossiPlayer.S_BUFFERING -> Player.STATE_BUFFERING
                PossiPlayer.S_READY -> Player.STATE_READY
                PossiPlayer.S_ENDED -> Player.STATE_ENDED
                else -> Player.STATE_IDLE
            }
            return exo?.playbackState ?: Player.STATE_IDLE
        }

    val isPlaying: Boolean get() = ijk?.isPlaying ?: (exo?.isPlaying ?: false)
    val currentPosition: Long get() = ijk?.position() ?: (exo?.currentPosition ?: 0L)
    val duration: Long get() = ijk?.duration() ?: (exo?.duration ?: 0L)

    fun play() { if (ijk != null) ijk?.play() else exo?.play() }
    fun pause() { if (ijk != null) ijk?.pause() else exo?.pause() }
    fun seekTo(ms: Long) { if (ijk != null) ijk?.seekTo(ms) else exo?.seekTo(ms) }
    fun setPlaybackSpeed(f: Float) { if (ijk != null) ijk?.setSpeed(f) else exo?.setPlaybackSpeed(f) }
    fun setVolume(v: Float) { if (ijk != null) ijk?.setVolume(v) else exo?.volume = v }
}

private fun fmtTime(ms: Long): String {
    val total = (ms.coerceAtLeast(0)) / 1000
    return "%02d:%02d".format(total / 60, total % 60)
}

private fun buildSpecFromIntent(
    playUrl: String, playHeader: String, playTitle: String, poster: String, posterRef: String,
    lineIdx: Int, epIdx: Int, detailJson: String, format: String = "", danmaku: String = "",
    startPosMs: Long = 0L
): RealPlaySpec {
    var parsed: TvDetail? = null
    try { if (detailJson.isNotEmpty()) parsed = parseDetail(JSONObject(detailJson)) } catch (_: Throwable) { }
    return RealPlaySpec(
        title = playTitle.ifEmpty { parsed?.item?.title ?: "正在播放" },
        poster = poster.ifEmpty { parsed?.item?.pic.orEmpty() },
        posterRef = posterRef.ifEmpty { parsed?.item?.picRef.orEmpty() },
        itemId = parsed?.item?.id.orEmpty(),
        lines = PhoneLines.filterLines(parsed?.lines ?: emptyList()),
        startLine = lineIdx,
        startEp = epIdx,
        initialUrl = playUrl,
        initialHeader = playHeader,
        initialFormat = format,
        danmaku = danmaku,
        vertical = isShortDramaSpec(playTitle.ifEmpty { parsed?.item?.title.orEmpty() }, parsed),
        startPosMs = startPosMs.coerceAtLeast(0L)
    )
}

/* 短剧：详情类型/题材含短剧，或是竖屏短剧常见标题特征；播放时若实际画面为竖屏也会自动切竖屏 */
private fun isShortDramaSpec(title: String, parsed: TvDetail?): Boolean {
    val meta = listOfNotNull(parsed?.item?.type, parsed?.item?.genre, parsed?.item?.remarks, title).joinToString(" ")
    return meta.contains("短剧") || meta.contains("竖屏")
}

class PhonePlayerActivity : ComponentActivity() {
    private var verticalNow = false
    private var resumedNow = false
    @Volatile var activePlayer: Player? = null
    override fun onResume() { super.onResume(); resumedNow = true }
    override fun onPause() { super.onPause(); resumedNow = false }
    override fun onStop() {
        super.onStop()
        // 不在小窗里时退到后台就暂停，避免关掉界面还在出声
        if (!isInPictureInPictureMode) activePlayer?.let { it.playWhenReady = false; it.pause() }
    }
    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // 小窗被叉掉/关闭而不是回到全屏：停止播放并结束页面
        if (!isInPictureInPictureMode && !resumedNow) {
            activePlayer?.let { it.playWhenReady = false; it.pause() }
            finish()
        }
    }
    fun switchToVertical() {
        if (verticalNow) return
        verticalNow = true
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.decorView.isForceDarkAllowed = false
        }
        val showId = intent.getStringExtra("show_id") ?: "fanhua"
        val ep = intent.getIntExtra("ep", 0)
        val playUrl = intent.getStringExtra("play_url").orEmpty()
        val playHeader = intent.getStringExtra("play_header").orEmpty()
        val playTitle = intent.getStringExtra("play_title").orEmpty()
        val poster = intent.getStringExtra("poster").orEmpty()
        val posterRef = intent.getStringExtra("poster_ref").orEmpty()
        val lineIdx = intent.getIntExtra("line_idx", 0)
        val epIdx = intent.getIntExtra("ep_idx", 0)
        val detailJson = intent.getStringExtra("detail_json").orEmpty()
        val usePending = intent.getBooleanExtra("use_pending_real", false)
        val realSpec: RealPlaySpec? = if (usePending) {
            /* 播放规格是同进程静态槽传进来的；Activity 被系统回收重建时槽可能已被消费掉一半，
               保留 lastReal 兜底；实在拿不到（进程被杀）就直接结束，绝不拿空 URL 去建 ExoPlayer 崩掉 */
            val s = pendingReal ?: lastReal
            pendingReal = null
            s ?: buildSpecFromIntent(playUrl, playHeader, playTitle, poster, posterRef, lineIdx, epIdx, detailJson)
        } else if (playUrl.isNotEmpty()) {
            buildSpecFromIntent(playUrl, playHeader, playTitle, poster, posterRef, lineIdx, epIdx, detailJson)
        } else null
        if (usePending && (realSpec == null || realSpec.initialUrl.isEmpty())) {
            finish()
            return
        }
        verticalNow = realSpec?.vertical == true
        requestedOrientation = if (verticalNow) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (realSpec != null) {
            PhoneEngine.ensure(this)
            ScanUiStyler.setHost(this)
            PossiToast.setPhoneStyle(true, true)
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Color.Black, surface = Color.Black)) {
                // 与 PhoneActivity 相同：清掉 MaterialTheme 注入的 bodyLarge 行高，避免小字号文字在胶囊里偏下
                CompositionLocalProvider(LocalTextStyle provides TextStyle.Default) {
                    if (realSpec != null) {
                        PlayerScreen(real = realSpec, onBack = { finish() })
                    } else {
                        PlayerScreen(show = PhoneData.byId(showId), startEp = ep, onBack = { finish() })
                    }
                }
            }
        }
    }

    fun tryEnterPip(): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        return try {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
            true
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        /* 详情 JSON 可能很大，走 Intent 会触发 TransactionTooLargeException 闪退；同进程用静态槽传递 */
        @Volatile private var pendingReal: RealPlaySpec? = null
        @Volatile private var lastReal: RealPlaySpec? = null

        fun start(ctx: Context, showId: String, ep: Int) {
            val i = Intent(ctx, PhonePlayerActivity::class.java)
            i.putExtra("show_id", showId)
            i.putExtra("ep", ep)
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        }

        fun startReal(
            ctx: Context, detailJson: String, title: String, poster: String, posterRef: String,
            lineIdx: Int, epIdx: Int, url: String, header: String, format: String = "", danmaku: String = "",
            startPosMs: Long = 0L
        ) {
            PhoneEngine.ensure(ctx)
            PossiToast.setPhoneStyle(true, true)
            val spec = buildSpecFromIntent(url, header, title, poster, posterRef, lineIdx, epIdx, detailJson, format, danmaku, startPosMs)
            lastReal = spec
            pendingReal = spec
            val i = Intent(ctx, PhonePlayerActivity::class.java)
            i.putExtra("use_pending_real", true)
            if (ctx !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        }
    }
}

@Composable
internal fun PlayerScreen(show: Show, startEp: Int, onBack: () -> Unit) {
    PlayerStage(show = show, startEp = startEp, real = null, onBack = onBack)
}

@Composable
internal fun PlayerScreen(real: RealPlaySpec, onBack: () -> Unit) {
    PlayerStage(show = null, startEp = 0, real = real, onBack = onBack)
}

@Composable
private fun PlayerStage(show: Show?, startEp: Int, real: RealPlaySpec?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? PhonePlayerActivity
    val scope = rememberCoroutineScope()
    val isPortrait = LocalConfiguration.current.screenWidthDp < LocalConfiguration.current.screenHeightDp

    /* 当前片源（可被「自动换源」替换成同片的另一个站点）：线路 / 条目 id / 标题都走这里 */
    var linesNow by remember(real) { mutableStateOf(real?.lines ?: emptyList()) }
    var itemIdNow by remember(real) { mutableStateOf(real?.itemId.orEmpty()) }
    var titleNow by remember(real) { mutableStateOf(real?.title ?: show?.title ?: "") }
    fun lineAt(idx: Int): TvLine? = linesNow.getOrNull(idx)
    var lineIdx by remember(real) { mutableIntStateOf(real?.startLine ?: 0) }
    val curLine = lineAt(lineIdx)
    val totalEps = if (real != null) (curLine?.eps?.size?.coerceAtLeast(1) ?: 1) else (show?.eps ?: 0)
    /* 真实剧集（文件名带集号）：选集面板 / 顶部标题 / HUD 都显示真实集号（第 219 集），不再用 01/02 序号 */
    val curAnalysis = remember(curLine) { curLine?.let { PhoneEpisodes.analyze(it) } }
    /* 多制式电影（VERSIONS / SINGLE）不算剧集，避免把多个版本文件显示成「第 01/02 集」 */
    val isSeries = if (real != null) (curAnalysis?.isSeries ?: (totalEps > 1)) else totalEps > 1
    val numbered = isSeries && curAnalysis?.isSeries == true
    var ep by remember(real) {
        mutableIntStateOf(
            if (real != null) (real.startEp + 1).coerceIn(1, totalEps)
            else if ((show?.eps ?: 0) > 0) startEp.coerceIn(1, show!!.eps).let { if (it == 0) 1 else it } else 0
        )
    }
    fun epNoAt(idx: Int): Int = (if (numbered) curAnalysis?.numAt(idx) else null) ?: (idx + 1)
    val curEpNo = epNoAt((ep - 1).coerceAtLeast(0))
    val titleText = titleNow
    val itemId = itemIdNow

    // ---------- ExoPlayer（读取设置里的缓冲预载 / 默认倍速 / 自动下一集） ----------
    val initSpeed = remember { PhonePrefs.defaultSpeed(ctx).let { s -> if (SPEEDS.contains(s)) s else 1.0f } }
    val autoNextPref = remember { PhonePrefs.autoNext(ctx) }
    /* 当前媒体描述（失败重试 / 换 MIME / 软解重建 / 切 IJK 都靠这组状态） */
    var curUrl by remember(real) { mutableStateOf(real?.initialUrl?.ifEmpty { null } ?: DEMO_STREAM) }
    var baseHeader by remember(real) { mutableStateOf(real?.initialHeader.orEmpty()) }
    var curHeader by remember(real) { mutableStateOf(real?.initialHeader.orEmpty()) }
    var curFormat by remember(real) { mutableStateOf(real?.initialFormat.orEmpty()) }
    var curDanmaku by remember(real) { mutableStateOf(real?.danmaku.orEmpty()) }
    var mimeOverride by remember(real) { mutableStateOf<String?>(null) }
    var softwareMode by remember(real) { mutableStateOf(false) }
    var playerReload by remember(real) { mutableIntStateOf(0) }
    var resumeSeek by remember(real) { mutableLongStateOf(0L) }
    var triedMime by remember(real) { mutableStateOf(false) }
    var triedSoftware by remember(real) { mutableStateOf(false) }
    var triedVod by remember(real) { mutableStateOf(false) }
    var retriedSame by remember(real) { mutableStateOf(false) }
    /* 403/404 换 UA 的档位（0 = 原始 UA）；换过 UA 后记录在 curHeader */
    var uaAttempt by remember(real) { mutableIntStateOf(0) }
    /* 自动换源：当前片源所有线路都失败后，按片名去聚合搜索换另一个站点再试 */
    var triedSource by remember(real) { mutableStateOf(false) }
    var altSearching by remember(real) { mutableStateOf(false) }
    /* 已经试过的线路下标：失败时把其余线路逐条试完，不再只换一条就放弃 */
    val triedLines = remember(real) { mutableSetOf(real?.startLine ?: 0) }
    var autoSwitched by remember(real) { mutableStateOf(false) }
    var autoSwitchReq by remember(real) { mutableIntStateOf(0) }
    /* IJK（FFmpeg）兜底内核：Exo 硬解、软解都解不动时切过去（手机版没有 FFmpeg 扩展，靠 IJK） */
    var ijkOn by remember(real) { mutableStateOf(false) }
    var ijkHardware by remember(real) { mutableStateOf(true) }
    var ijkRequest by remember(real) { mutableIntStateOf(0) }
    var ijkKeepPos by remember(real) { mutableLongStateOf(0L) }
    var ijkSurfaceView by remember(real) { mutableStateOf<SurfaceView?>(null) }
    var triedIjk by remember(real) { mutableStateOf(false) }
    var triedIjkSoft by remember(real) { mutableStateOf(false) }
    val ctl = remember(real) { PlayCtl() }
    var errText by remember(real) { mutableStateOf("") }
    var mediaError by remember(real) { mutableStateOf(false) }
    var bootErr by remember(playerReload) { mutableStateOf<String?>(null) }

    val player = remember(real, playerReload) {
        val bufMax = PhonePrefs.bufferSec(ctx).coerceIn(8, 40) * 1000
        val loadControl = DefaultLoadControl.Builder()
            /* 起播缓冲门槛 1200→400ms、卡顿重缓 2500→1200ms：网络正常时少等 0.8 秒才出第一帧；
               总缓冲 bufMin/bufMax 仍由设置里的「缓冲预载」控制，长视频播放稳定性不变 */
            .setBufferDurationsMs(bufMax, bufMax * 2, 400, 1200)
            .setTargetBufferBytes(48 * 1024 * 1024)
            .setBackBuffer(0, false)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
        val renderers = DefaultRenderersFactory(ctx)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        if (softwareMode) {
            // 硬解（尤其 HEVC 10bit / AV1 / 高码率 4K）初始化或解码失败后优先走软解解码器
            renderers.setMediaCodecSelector { mime, secure, tunneling ->
                runCatching { MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling) }.getOrDefault(emptyList())
                    .sortedBy { info ->
                        val n = info.name.lowercase()
                        if (n.startsWith("c2.android.") || n.contains(".sw.") || n.contains("ffmpeg") || n.startsWith("omx.google.")) 0 else 1
                    }
            }
        }
        try {
            ExoPlayer.Builder(ctx)
                .setRenderersFactory(renderers)
                .setLoadControl(loadControl)
                .build()
                .also { ex ->
                    ex.setAudioAttributes(
                        androidx.media3.common.AudioAttributes.Builder()
                            .setUsage(androidx.media3.common.C.USAGE_MEDIA)
                            .setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE)
                            .build(),
                        true
                    )
                    ex.setHandleAudioBecomingNoisy(true)
                    ex.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
                    ex.repeatMode = if (real != null && totalEps > 1 && autoNextPref) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
                    ex.setPlaybackSpeed(initSpeed)
                    ex.setMediaSource(mediaSourceFor(ctx, curUrl, curHeader, mimeOverride, curFormat, true))
                    ex.prepare()
                    val seekAt = if (resumeSeek > 0L) resumeSeek else (real?.startPosMs ?: 0L)
                    if (seekAt > 0L) ex.seekTo(seekAt)
                    ex.playWhenReady = true
                }
        } catch (t: Throwable) {
            // 绝不让播放器初始化异常冒到主线程（直接闪退）；降级成裸播放器并提示
            bootErr = "播放器初始化失败：${t.message ?: t.javaClass.simpleName}"
            runCatching { ExoPlayer.Builder(ctx).build() }.getOrElse { ExoPlayer.Builder(ctx).build() }
        }
    }
    var playing by remember { mutableStateOf(true) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var switching by remember { mutableStateOf(false) }
    // 画面比例自动判定：真实视频宽高比 + 画面上下是否自带黑边
    var videoAspect by remember { mutableStateOf<Float?>(null) }
    var contentHasBars by remember { mutableStateOf(false) }
    var extraZoom by remember { mutableFloatStateOf(1f) }
    var probeGen by remember { mutableIntStateOf(0) }
    val playerViewRef = remember { arrayOfNulls<PlayerView>(1) }
    val fallbackDuration = if (isSeries) 2_712_000L else 6_060_000L

    /* 把当前地址按 VOD 规则重新交给 Exo（失败重试 / 换 MIME / 补 ENDLIST 都走这里，保留进度） */
    fun reloadExo(keep: Long, useMime: String? = mimeOverride) {
        runCatching {
            player.setMediaSource(mediaSourceFor(ctx, curUrl, curHeader, useMime, curFormat, true))
            player.prepare()
            if (keep > 0) player.seekTo(keep)
            player.playWhenReady = true
        }.onFailure { t ->
            errText = "播放失败：${t.message ?: t.javaClass.simpleName}"
            mediaError = true
        }
    }

    /* 解码层兜底：切到 IJK（FFmpeg）内核继续播 */
    fun switchToIjk(keep: Long) {
        if (!IjkPlayerCore.available()) return
        triedIjk = true
        ijkKeepPos = keep
        // Exo 软解都失败过 → 直接 FFmpeg 软解；否则先试 IJK 硬解
        ijkHardware = !softwareMode
        runCatching { player.pause() }
        ijkOn = true
        ijkRequest++
    }

    /* 自动换源实现（定义在 applyPlayUrl 之后，走这个引用回填，避免局部函数前向引用） */
    var tryOtherSourceFn: (suspend (String) -> Boolean)? = null

    /* 当前线路彻底不行了：换下一条没试过的线路 → 全试完先自动换源 → 还不行才报错 */
    fun escalateLine(reason: String) {
        val rp = real
        if (rp != null && linesNow.size > 1 && linesNow.indices.any { it !in triedLines }) {
            autoSwitched = true
            autoSwitchReq++
            return
        }
        if (rp != null && !triedSource && !altSearching) {
            val fn = tryOtherSourceFn
            if (fn != null) {
                triedSource = true
                altSearching = true
                mediaError = false
                errText = ""
                scope.launch {
                    val ok = runCatching { fn(reason) }.getOrDefault(false)
                    altSearching = false
                    if (!ok) {
                        errText = "所有线路与片源都无法播放（$reason）"
                        mediaError = true
                    }
                }
                return
            }
        }
        errText = reason
        mediaError = true
    }

    DisposableEffect(player) {
        activity?.activePlayer = player
        ctl.exo = player
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = isPlaying }
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                // 真实画面为竖屏（短剧）时自动切到竖屏播放界面
                if (videoSize.width > 0 && videoSize.height > 0 && videoSize.height > videoSize.width) {
                    activity?.switchToVertical()
                }
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val pr = if (videoSize.pixelWidthHeightRatio > 0f) videoSize.pixelWidthHeightRatio else 1f
                    videoAspect = videoSize.width * pr / videoSize.height
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                val chain = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
                val isStuck = chain.any { it.javaClass.simpleName.contains("PlaylistStuck") }
                val isDecodeErr = (error is androidx.media3.exoplayer.ExoPlaybackException &&
                    error.type == androidx.media3.exoplayer.ExoPlaybackException.TYPE_RENDERER) ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES

                // 1) 点播 m3u8 缺 #EXT-X-ENDLIST 被当直播 → 20 秒后 PlaylistStuck：按 VOD 重新解析重放
                if (isStuck && !triedVod) {
                    triedVod = true
                    reloadExo(player.currentPosition.coerceAtLeast(0L))
                    return
                }
                // 2) 解码器层失败（硬解不支持 / 码流异常）：先换软解重建；还不行且有 IJK 就切 FFmpeg 内核
                if (isDecodeErr) {
                    if (!triedSoftware) {
                        triedSoftware = true
                        resumeSeek = player.currentPosition.coerceAtLeast(0L)
                        softwareMode = true
                        playerReload++
                        return
                    }
                    if (!triedIjk) {
                        switchToIjk(player.currentPosition.coerceAtLeast(0L))
                        return
                    }
                    escalateLine("解码失败：${error.errorCodeName}")
                    return
                }
                // 3) 无扩展名的接口 / 网盘代理地址确实像容器/格式对不上时，才做 HLS ↔ 渐进式 MP4 互换一次
                val isFormat = chain.any {
                    val n = it.javaClass.simpleName
                    n.contains("UnrecognizedInputFormat") || n.contains("ParserException")
                }
                if (isFormat && !triedMime && mimeAmbiguous(curUrl)) {
                    val base = mimeOverride ?: guessMime(curUrl, curFormat)
                    val next = if (base == MimeTypes.APPLICATION_M3U8) "video/mp4" else MimeTypes.APPLICATION_M3U8
                    val keep = player.currentPosition.coerceAtLeast(0L)
                    triedMime = true
                    mimeOverride = next
                    reloadExo(keep, useMime = next)
                    return
                }
                // 4) CDN 防盗链 / UA 白名单（403/404）：依次换 UA 重试，Referer 等其余头保持原样
                val isHttpStatus = error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                if (isHttpStatus && uaAttempt < UA_FALLBACKS.size) {
                    val keep = player.currentPosition.coerceAtLeast(0L)
                    curHeader = headerWithUa(baseHeader, UA_FALLBACKS[uaAttempt])
                    uaAttempt++
                    retriedSame = false
                    reloadExo(keep)
                    return
                }
                // 5) 网络类瞬时错误（非 HTTP 4xx/5xx）：同一条地址先等半秒重试一次，再谈换线
                if (!retriedSame && !isHttpStatus) {
                    retriedSame = true
                    val keep = player.currentPosition.coerceAtLeast(0L)
                    scope.launch {
                        delay(600)
                        reloadExo(keep)
                    }
                    return
                }
                // 5) 当前线路不行了：换下一条没试过的线路
                escalateLine("播放失败：${error.errorCodeName}")
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) { mediaError = false; errText = "" }
            }
        }
        player.addListener(listener)
        onDispose {
            /* 离开播放页：最后补报一次断点 */
            runCatching {
                if (real != null) {
                    val hp = player.currentPosition
                    val hd = player.duration
                    if (hp > 1000L) PhoneHistory.updateProgress(ctx, real.itemId, real.title, hp, hd)
                }
            }
            if (activity?.activePlayer === player) activity?.activePlayer = null
            player.removeListener(listener)
            player.release()
            runCatching { ctl.ijk?.release() }
            ctl.ijk = null
        }
    }
    LaunchedEffect(bootErr) {
        bootErr?.let { if (it.isNotEmpty()) { errText = it; mediaError = true } }
    }
    /* IJK 兜底内核：等 SurfaceView 挂上来后创建并起播；ijkRequest 变化 = 重建（换软解 / 换地址重试） */
    LaunchedEffect(ijkOn, ijkSurfaceView, ijkRequest) {
        if (!ijkOn) return@LaunchedEffect
        val sv = ijkSurfaceView ?: return@LaunchedEffect
        runCatching { ctl.ijk?.release() }
        ctl.ijk = null
        val core = IjkPlayerCore(ctx, sv, ijkHardware)
        core.setListener(object : PossiPlayer.Listener {
            override fun onStateChanged(state: Int) {
                if (state == PossiPlayer.S_READY) { mediaError = false; errText = "" }
            }
            override fun onIsPlayingChanged(playingNow: Boolean) { playing = playingNow }
            override fun onVideoSizeChanged(w: Int, h: Int) {
                if (w > 0 && h > 0 && h > w) activity?.switchToVertical()
                if (w > 0 && h > 0) videoAspect = w.toFloat() / h
            }
            override fun onTracksChanged() {}
            override fun onError(codeName: String, message: String, decodeError: Boolean) {
                // 硬解失败 → FFmpeg 软解再试一次；还不行就收起 IJK、回到 Exo 的线路自动切换
                val keep = runCatching { ctl.ijk?.position() ?: 0L }.getOrDefault(0L).coerceAtLeast(0L)
                if (!triedIjkSoft && ijkHardware) {
                    triedIjkSoft = true
                    ijkHardware = false
                    ijkKeepPos = keep
                    ijkRequest++
                    return
                }
                runCatching { ctl.ijk?.release() }
                ctl.ijk = null
                ijkOn = false
                retriedSame = false
                escalateLine("解码失败（IJK）：$codeName")
            }
        })
        ctl.ijk = core
        runCatching {
            core.prepare(curUrl, parseHeaderMap(curHeader), ijkKeepPos, true, null, null)
            if (initSpeed != 1f) core.setSpeed(initSpeed)
        }.onFailure { t ->
            ctl.ijk = null
            ijkOn = false
            escalateLine("IJK 启动失败：${t.message ?: t.javaClass.simpleName}")
        }
    }
    val totalMs = if (duration > 0) duration else fallbackDuration

    // ---------- UI 状态 ----------
    var controls by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var epsOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    var speedIdx by remember { mutableIntStateOf(SPEEDS.indexOf(initSpeed).let { if (it < 0) 0 else it }) }
    val prefScale = remember { PhonePrefs.screenScale(ctx).let { if (it in PhonePrefs.screenScaleOptions) it else "默认" } }
    var scaleMode by remember { mutableStateOf(prefScale) }
    val prefSubSize = remember { PhonePrefs.subSize(ctx) }
    var subtitleOn by remember { mutableStateOf(false) }
    var danmakuOn by remember { mutableStateOf(true) }
    var dmView by remember { mutableStateOf<DanmakuView?>(null) }
    var dmCount by remember { mutableIntStateOf(0) }
    var dmLoading by remember { mutableStateOf(false) }
    var dmReload by remember { mutableIntStateOf(0) }
    var dmSetOpen by remember { mutableStateOf(false) }
    val dmSp = remember { ctx.getSharedPreferences("possi_phone", 0) }
    val dmSizeInit = remember {
        val saved = dmSp.getFloat("dm_size", -1f)
        if (saved > 0f) saved else (runCatching {
            com.possi.tvbox.DataEngine.prefsSnapshot?.optDouble("danmakuSize", 17.0) ?: 17.0
        }.getOrNull() ?: 17.0).toFloat()
    }
    var dmSizeIdx by remember { mutableIntStateOf(DM_SIZE_OPTS.indices.minByOrNull { kotlin.math.abs(DM_SIZE_OPTS[it] - dmSizeInit) } ?: 2) }
    var dmAlphaIdx by remember { mutableIntStateOf(DM_ALPHA_OPTS.indexOf(dmSp.getInt("dm_alpha", 100)).let { if (it < 0) 4 else it }) }
    var dmAreaIdx by remember { mutableIntStateOf(DM_AREA_OPTS.indexOf(dmSp.getInt("dm_area", 50)).let { if (it < 0) 1 else it }) }
    var dmSpeedIdx by remember { mutableIntStateOf(DM_SPEED_OPTS.indexOf(dmSp.getFloat("dm_speed", 12f)).let { if (it < 0) 2 else it }) }
    fun persistDm() {
        dmSp.edit()
            .putFloat("dm_size", DM_SIZE_OPTS[dmSizeIdx])
            .putInt("dm_alpha", DM_ALPHA_OPTS[dmAlphaIdx])
            .putInt("dm_area", DM_AREA_OPTS[dmAreaIdx])
            .putFloat("dm_speed", DM_SPEED_OPTS[dmSpeedIdx])
            .apply()
    }
    var sourceIdx by remember { mutableIntStateOf(if (real != null) real.startLine else 1) }
    var hud by remember { mutableStateOf<String?>(null) }
    var seekPreview by remember { mutableStateOf<Long?>(null) }
    val sources: List<LineChip> = remember(linesNow, show?.id) {
        if (real != null) linesNow.mapIndexed { i, l ->
            val nm = PhoneLines.displayName(l.from, i)
            /* 同网盘的原画 / 智能两条线路会并排出现，chip 上带播放形态区分 */
            val label = if (PhoneLines.brand(l.from) != null) "$nm·${PhoneLines.playMode(l.from)}" else nm
            LineChip(label, label)
        }
        else PhoneData.sources(show!!).take(3).map { LineChip(it.name, it.short) }
    }

    // 手势累加
    var dragMode by remember { mutableIntStateOf(0) }
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var dragStartX by remember { mutableFloatStateOf(0f) }
    var dragStartPos by remember { mutableLongStateOf(0L) }
    var dragStartVol by remember { mutableFloatStateOf(1f) }
    var dragStartBright by remember { mutableFloatStateOf(1f) }
    var volume by remember { mutableFloatStateOf(1f) }
    var brightness by remember { mutableFloatStateOf(-1f) } // -1 表示跟随系统
    var boosting by remember { mutableStateOf(false) }
    var interaction by remember { mutableIntStateOf(0) }

    fun applyBright(v: Float) {
        val w = activity?.window ?: return
        val lp = w.attributes
        lp.screenBrightness = v.coerceIn(0.02f, 1f)
        w.attributes = lp
    }
    fun showHud(text: String) { hud = text; interaction++ }
    fun toggleDanmaku() {
        danmakuOn = !danmakuOn
        dmView?.setDanmakuEnabled(danmakuOn)
        if (danmakuOn && dmCount == 0 && !dmLoading) dmReload++
        showHud(when {
            !danmakuOn -> "弹幕：关"
            dmCount > 0 -> "弹幕：开 · $dmCount 条"
            dmLoading -> "弹幕：开 · 加载中"
            else -> "弹幕：开 · 暂无弹幕"
        })
    }

    /* 播放进度轮询：只在控制层 / 选集 / 更多面板 / 拖拽进度条可见时更新 position。
       以前每 250ms 写一次 position，整个播放页（含所有按钮/胶囊）每秒被重组 4 次，
       就算控制层隐藏了也照跑；现在纯播放态 0 重组，UI 可见时 5Hz 也只刷新进度条 */
    val needPos by rememberUpdatedState(controls || epsOpen || moreOpen || seekPreview != null || dragMode != 0)
    LaunchedEffect(real) {
        var histTick = 0
        while (true) {
            if (needPos) position = ctl.currentPosition.coerceAtLeast(0L)
            val d = ctl.duration
            if (d > 0 && d != duration) duration = d
            val p = ctl.isPlaying
            if (p != playing) playing = p
            val dv = dmView
            if (dv != null) {
                dv.setPosition(ctl.currentPosition.coerceAtLeast(0L))
                dv.setPlaying(ctl.isPlaying)
            }
            /* 播放历史断点：每 3 秒上报一次当前进度（200ms × 15），历史页卡片底部显示 已看 / 总时长 */
            histTick++
            if (real != null && histTick % 15 == 0) {
                val hp = runCatching { ctl.currentPosition }.getOrDefault(0L)
                val hd = runCatching { ctl.duration }.getOrDefault(0L)
                if (hp > 1000L) PhoneHistory.updateProgress(ctx, real.itemId, real.title, hp, hd)
            }
            delay(200)
        }
    }

    fun applyPlayUrl(url: String, header: String, format: String = "", keepPos: Long = 0L, danmaku: String = "") {
        curUrl = url
        curDanmaku = danmaku
        baseHeader = header
        curHeader = header
        curFormat = format
        mimeOverride = null
        triedMime = false
        triedSoftware = false
        triedVod = false
        retriedSame = false
        triedIjk = false
        triedIjkSoft = false
        softwareMode = false
        autoSwitched = false
        uaAttempt = 0
        triedSource = false
        altSearching = false
        errText = ""
        mediaError = false
        position = keepPos
        duration = 0L
        videoAspect = null
        contentHasBars = false
        extraZoom = 1f
        probeGen++
        val ik = ctl.ijk
        if (ik != null) {
            // 已经在 IJK 兜底内核上：换集 / 换线直接交给 IJK 重新 prepare
            runCatching {
                ik.prepare(url, parseHeaderMap(header), keepPos, true, null, null)
            }.onFailure { t ->
                errText = "地址无法播放：${t.message ?: t.javaClass.simpleName}"
                mediaError = true
            }
            return
        }
        runCatching {
            player.setMediaSource(mediaSourceFor(ctx, url, header, null, format, true))
            player.prepare()
            if (keepPos > 0) player.seekTo(keepPos)
            player.playWhenReady = true
        }.onFailure { t ->
            errText = "地址无法播放：${t.message ?: t.javaClass.simpleName}"
            mediaError = true
        }
    }

    /* 自动换源（最后一级兜底）：当前片源所有线路都失败后，按片名走聚合搜索，
       挑同名正片（玩偶/CMS 优先）拉详情 → 找对应集 → 解析真实地址并整片切过去 */
    tryOtherSourceFn = fallback@{ reason: String ->
        val q = titleNow.trim()
        if (q.isEmpty() || q == "未命名") return@fallback false
        val res = PhoneEngine.await("search", JSONObject().put("kw", q), 18_000L) ?: return@fallback false
        val groups = res.optJSONArray("groups") ?: return@fallback false
        val raw = mutableListOf<TvItem>()
        for (i in 0 until groups.length()) {
            val g = groups.optJSONObject(i) ?: continue
            raw.addAll(parseItems(g.optJSONArray("items")))
        }
        fun normT(s: String) = s.trim().lowercase().replace(Regex("[\\s·:：\\-—《》]+"), "")
        val want = normT(q)
        val cands = raw.asSequence()
            .filter { it.id.isNotEmpty() && it.id != itemIdNow }
            .filter {
                val t = normT(it.title)
                t.isNotEmpty() && (t == want || t.contains(want) || want.contains(t))
            }
            .distinctBy { it.id }
            .sortedWith(compareBy({ if (isWoggSite(it)) 0 else 1 }, { if (it.siteKind == "cms") 0 else 1 }))
            .take(4).toList()
        val keepEpName = linesNow.getOrNull(lineIdx)?.eps?.getOrNull((ep - 1).coerceAtLeast(0))?.name.orEmpty()
        for (cand in cands) {
            val dRes = PhoneEngine.await("detail", JSONObject().put("id", cand.id), 12_000L) ?: continue
            val o = dRes.optJSONObject("item") ?: continue
            val d = parseDetail(o)
            val lines = PhoneLines.filterLines(d.lines).filter { it.eps.isNotEmpty() }
            if (lines.isEmpty()) continue
            var wantLine = 0
            var wantEp = (ep - 1).coerceAtLeast(0)
            if (keepEpName.isNotEmpty()) {
                outer@ for (li in lines.indices) {
                    val hit = lines[li].eps.indexOfFirst { it.name.trim() == keepEpName.trim() }
                    if (hit >= 0) { wantLine = li; wantEp = hit; break@outer }
                }
            }
            wantEp = wantEp.coerceIn(0, lines[wantLine].eps.size - 1)
            val epObj = lines[wantLine].eps[wantEp]
            val pRes = PhoneEngine.await("play", JSONObject()
                .put("id", cand.id)
                .put("from", epObj.from)
                .put("playId", epObj.url)
                .put("name", epObj.name)
                .put("header", epObj.header), 15_000L)
            if (pRes == null || !pRes.optBoolean("ok") || pRes.optString("url").isEmpty()) continue
            linesNow = lines
            itemIdNow = cand.id
            if (cand.title.isNotBlank()) titleNow = cand.title
            triedLines.clear()
            triedLines.add(wantLine)
            lineIdx = wantLine
            ep = wantEp + 1
            sourceIdx = wantLine
            applyPlayUrl(pRes.optString("url"), pRes.optString("header"), pRes.optString("format"), danmaku = pRes.optString("danmaku"))
            showHud("已自动换源：${cand.siteName.ifEmpty { cand.siteKey }}")
            return@fallback true
        }
        false
    }

    fun retryPlay() {
        val keep = position.coerceAtLeast(0L)
        errText = ""
        mediaError = false
        triedMime = false
        triedVod = false
        retriedSame = false
        autoSwitched = false
        triedSource = false
        altSearching = false
        uaAttempt = 0
        curHeader = baseHeader
        contentHasBars = false
        extraZoom = 1f
        probeGen++
        val ik = ctl.ijk
        if (ik != null) {
            runCatching { ik.prepare(curUrl, parseHeaderMap(curHeader), keep, true, null, null) }
                .onFailure { t ->
                    errText = "重试失败：${t.message ?: t.javaClass.simpleName}"
                    mediaError = true
                }
            return
        }
        runCatching {
            mimeOverride = null
            player.setMediaSource(mediaSourceFor(ctx, curUrl, curHeader, null, curFormat, true))
            player.prepare()
            if (keep > 0) player.seekTo(keep)
            player.playWhenReady = true
        }.onFailure { t ->
            errText = "重试失败：${t.message ?: t.javaClass.simpleName}"
            mediaError = true
        }
    }

    fun switchEpisode(wantLine: Int, wantEp: Int, auto: Boolean = false) {
        val rp = real
        if (rp == null) {
            lineIdx = wantLine
            ep = wantEp + 1
            sourceIdx = wantLine
            epsOpen = false
            showHud("已切换至第 ${wantEp + 1} 集")
            return
        }
        val ln = linesNow.getOrNull(wantLine) ?: return
        val e = ln.eps.getOrNull(wantEp) ?: return
        if (switching) return
        switching = true
        /* HUD 里的集号：能解析出真实集号就用真实集号（第 219 集），否则退回序号 */
        val targetAnalysis = PhoneEpisodes.analyze(ln)
        val targetLabel = if (targetAnalysis.isSeries) targetAnalysis.numAt(wantEp)?.let { "第 $it 集" } ?: "第 ${wantEp + 1} 集" else "第 ${wantEp + 1} 集"
        scope.launch {
            val args = JSONObject()
                .put("id", itemIdNow)
                .put("from", e.from)
                .put("playId", e.url)
                .put("name", e.name)
                .put("header", e.header)
            // 网盘 / 扫码线路解析可能要等用户扫码，给足 3 分钟；超时不再永久卡住
            val res = PhoneEngine.await("play", args, 180_000L)
            switching = false
            if (res != null && res.optBoolean("ok") && res.optString("url").isNotEmpty()) {
                lineIdx = wantLine
                ep = wantEp + 1
                sourceIdx = wantLine
                epsOpen = false
                if (!auto) {
                    // 用户手动换线路 / 换集：重新开始一轮「逐条线路 + 换源」兜底
                    triedLines.clear()
                    triedLines.add(wantLine)
                    triedSource = false
                }
                applyPlayUrl(res.optString("url"), res.optString("header"), res.optString("format"), danmaku = res.optString("danmaku"))
                if (!auto) autoSwitched = false
                val lnLabel = PhoneLines.displayName(ln.from, wantLine) + if (PhoneLines.brand(ln.from) != null) "·${PhoneLines.playMode(ln.from)}" else ""
                showHud(if (auto) "已切换线路：$lnLabel" else "已切换至$targetLabel")
            } else {
                val msg = res?.optString("error")?.ifEmpty { null } ?: if (res == null) "解析超时，请更换线路" else "切换失败，请更换线路"
                showHud(msg)
                if (auto) {
                    // 这条线路连地址都解析不出来：继续试下一条没试过的线路
                    escalateLine(msg)
                }
            }
        }
    }

    LaunchedEffect(autoSwitchReq) {
        if (autoSwitchReq > 0 && real != null && linesNow.isNotEmpty()) {
            val next = linesNow.indices.firstOrNull { it !in triedLines }
            if (next == null) {
                escalateLine("所有线路都无法播放")
                return@LaunchedEffect
            }
            triedLines.add(next)
            showHud("当前线路不可用，自动切换线路…")
            while (switching) delay(200)
            /* 换到另一条线路时按真实集号对齐（不同网盘线路集号范围/缺集不一样） */
            val na = linesNow.getOrNull(next)?.let { PhoneEpisodes.analyze(it) }
            val wantIdx = if (na != null && na.isSeries) PhoneEpisodes.bestIndexForNum(na, if (numbered) curEpNo else null) else ep - 1
            switchEpisode(next, wantIdx, true)
        }
    }

    // 自动下一集：剧集播放结束且设置开启时自动切下一集（剧集按真实集号顺序走，跳过 PV/总集篇这类特别篇）
    LaunchedEffect(real, ep, lineIdx, totalEps, numbered, curAnalysis) {
        while (true) {
            delay(400)
            if (real != null && ctl.playbackState == Player.STATE_ENDED && PhonePrefs.autoNext(ctx)) {
                val nextIdx: Int? = if (numbered && curAnalysis != null) {
                    curAnalysis.slots.map { it.epsIdx }.firstOrNull { it > ep - 1 }
                } else if (ep < totalEps) ep else null
                if (nextIdx != null) {
                    switchEpisode(lineIdx, nextIdx)
                    delay(1200)
                }
            }
        }
    }

    // 自动隐藏控制层（以最近一次交互 / HUD 为准重新计时）
    LaunchedEffect(controls, playing, locked, epsOpen, moreOpen, dmSetOpen, hud, interaction) {
        if (controls && playing && !locked && !epsOpen && !moreOpen && !dmSetOpen && hud == null) {
            delay(4200)
            controls = false
        }
    }
    // HUD 自动消失
    LaunchedEffect(hud) {
        if (hud != null) { delay(900); if (!boosting) hud = null }
    }

    // 返回键：先关面板 / 解锁 / 退出
    BackHandler {
        when {
            dmSetOpen -> dmSetOpen = false
            moreOpen -> moreOpen = false
            epsOpen -> epsOpen = false
            locked -> locked = false
            controls -> controls = false
            else -> onBack()
        }
    }

    // ---------- 弹幕：优先源站自带（玩偶哥哥 4K弹幕 的 danmaku 代理），拿不到再回退公共接口 ----------
    LaunchedEffect(dmView, curUrl, curDanmaku, dmReload, real, curEpNo) {
        val dv = dmView ?: return@LaunchedEffect
        dv.clear()
        dmCount = 0
        if (real == null) return@LaunchedEffect
        dmLoading = true
        val videoUrl = runCatching { PlayUrls.fix(ctx, curUrl) }.getOrDefault(curUrl)
        val wantTitle = titleNow
        val dmRaw = curDanmaku
        val apiTpl = runCatching { com.possi.tvbox.DataEngine.prefsSnapshot?.optString("danmakuApi").orEmpty() }.getOrDefault("")
        val items = withContext(Dispatchers.IO) {
            runCatching { Danmaku.fetchSmart(videoUrl, wantTitle, dmRaw, apiTpl, curEpNo) }.getOrDefault(emptyList())
        }
        if (dmView !== dv) return@LaunchedEffect
        dmLoading = false
        dmCount = items.size
        if (items.isNotEmpty()) {
            dv.setItems(items)
            dv.setDanmakuEnabled(danmakuOn)
            dv.setPosition(ctl.currentPosition.coerceAtLeast(0L))
            Log.i("PossiDanmaku", "loaded ${items.size} for $wantTitle (spiderUrl=${dmRaw.isNotEmpty()})")
        } else {
            Log.i("PossiDanmaku", "no danmaku for $wantTitle (spiderUrl=${dmRaw.isNotEmpty()})")
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // ---------- 视频区域：纯黑底，不垫海报/模糊背景 ----------
        val canvasRatio: Float? = when (scaleMode) {
            "16:9" -> 16f / 9f
            "4:3" -> 4f / 3f
            else -> null
        }
        // 画面比例：默认 / 16:9 在横屏下自动判定——
        //   画面上下没有黑边（含 16:9 满屏视频）→ 原样适配，不裁切；
        //   视频画面本身带上下黑边（黑边嵌在视频帧里）→ 裁切掉黑边铺满。
        val autoFit = scaleMode == "默认" || scaleMode == "16:9"
        val resizeWant = when {
            scaleMode == "拉伸" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            scaleMode == "裁剪" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            !isPortrait && autoFit -> if (contentHasBars) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
            else -> resizeModeFor(scaleMode)
        }
        // 采样视频画面：连续多次确认上下边缘纯黑（片源内嵌黑边）才切裁切，避免暗场 / 开场误判
        LaunchedEffect(player, probeGen, isPortrait, scaleMode, videoAspect) {
            if (ijkOn) return@LaunchedEffect
            if (isPortrait || (scaleMode != "默认" && scaleMode != "16:9")) return@LaunchedEffect
            val va = videoAspect ?: return@LaunchedEffect
            var streak = 0
            var clear = 0
            var barFrac = 0f
            /* 最多探测 14 次（约 7 秒）；而且一旦连续几帧画面正常、上下都没黑边就直接收手——
               原来无论有没有黑边都探测满 34 次（15 秒），期间每 450ms 做一次 PixelCopy 显存回读，
               起播头十几秒会周期性抢 GPU 造成微卡顿 */
            repeat(14) {
                if (ctl.playbackState == Player.STATE_READY && ctl.isPlaying) {
                    val sv = findPlayerSurface(playerViewRef[0])
                    if (sv != null && sv.width > 0 && sv.height > 0) {
                        val pr = probeBlackBars(sv, va)
                        if (pr != null) {
                            Log.i("PossiPlayer", "probe va=${"%.3f".format(va)} top=${"%.3f".format(pr.topFrac)} bottom=${"%.3f".format(pr.bottomFrac)} mid=${"%.1f".format(pr.centerLuma)}")
                            if (pr.centerLuma > 26f && pr.topFrac > 0.03f && pr.bottomFrac > 0.03f) {
                                streak++
                                barFrac = maxOf(barFrac, (pr.topFrac + pr.bottomFrac) / 2f)
                                if (streak >= 3) {
                                    val viewAspect = sv.width.toFloat() / sv.height.toFloat()
                                    val fVis = if (va < viewAspect) va / viewAspect else 1f
                                    val contentFrac = (1f - 2f * barFrac).coerceIn(0.3f, 1f)
                                    extraZoom = (fVis / contentFrac).coerceIn(1f, 1.6f)
                                    contentHasBars = true
                                    Log.i("PossiPlayer", "bars detected frac=${"%.3f".format(barFrac)} extra=${"%.3f".format(extraZoom)}")
                                    return@LaunchedEffect
                                }
                            } else {
                                streak = 0
                                // 画面中央有内容、上下条带都没到黑边阈值：连续 4 帧一致就判「无黑边」提前退出
                                if (pr.centerLuma > 26f && pr.topFrac <= 0.03f && pr.bottomFrac <= 0.03f) clear++ else clear = 0
                                if (clear >= 4) return@LaunchedEffect
                            }
                        }
                    }
                }
                delay(500)
            }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            AndroidView(
                factory = { c ->
                    PlayerView(c).apply {
                        useController = false
                        resizeMode = resizeWant
                        setShutterBackgroundColor(android.graphics.Color.BLACK)
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                        setBackgroundColor(android.graphics.Color.BLACK)
                        playerViewRef[0] = this
                    }
                },
                update = { v ->
                    if (v.player !== player) v.player = player
                    val want = resizeWant
                    if (v.resizeMode != want) v.resizeMode = want
                    v.subtitleView?.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, prefSubSize.toFloat())
                    // IJK 兜底内核用独立 SurfaceView 出画面：Exo 的 PlayerView 让位（GONE 不参与合成）
                    val vis = if (ijkOn) View.GONE else View.VISIBLE
                    if (v.visibility != vis) v.visibility = vis
                },
                modifier = (if (canvasRatio != null) {
                    if (isPortrait) Modifier.fillMaxWidth().aspectRatio(canvasRatio)
                    else Modifier.fillMaxHeight().aspectRatio(canvasRatio)
                } else Modifier.fillMaxSize()).graphicsLayer {
                    // 检测到内嵌黑边时，裁切后再补一点放大，把残留黑边也裁干净
                    val s = if (contentHasBars) extraZoom else 1f
                    scaleX = s
                    scaleY = s
                }
            )
            if (ijkOn) {
                AndroidView(
                    factory = { c -> SurfaceView(c).also { ijkSurfaceView = it } },
                    modifier = Modifier.fillMaxSize()
                )
            }
            // 弹幕层：视频之上、手势/控制层之下
            AndroidView(
                factory = { c ->
                    DanmakuView(c).also { v ->
                        v.setTextSizeSp(DM_SIZE_OPTS[dmSizeIdx])
                        v.setAlphaPct(DM_ALPHA_OPTS[dmAlphaIdx])
                        v.setAreaPct(DM_AREA_OPTS[dmAreaIdx])
                        v.setSpeedSec(DM_SPEED_OPTS[dmSpeedIdx])
                        v.setDanmakuEnabled(danmakuOn)
                        dmView = v
                    }
                },
                update = { v ->
                    if (v.isDanmakuEnabled != danmakuOn) v.setDanmakuEnabled(danmakuOn)
                },
                onRelease = { v ->
                    if (dmView === v) dmView = null
                    runCatching { v.release() }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        // ---------- 手势层 ----------
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(locked) {
                    if (locked) return@pointerInput
                    detectTapGestures(
                        onTap = { controls = !controls },
                        onDoubleTap = { off ->
                            if (off.x < size.width * 0.34f) {
                                // 左右双击：快退 10s
                                val target = (ctl.currentPosition.coerceAtLeast(0L) - 10_000L).coerceIn(0L, totalMs)
                                ctl.seekTo(target); position = target; showHud("快退 10s")
                            } else if (off.x > size.width * 0.66f) {
                                val target = (ctl.currentPosition.coerceAtLeast(0L) + 10_000L).coerceIn(0L, totalMs)
                                ctl.seekTo(target); position = target; showHud("快进 10s")
                            } else {
                                if (ctl.isPlaying) ctl.pause() else ctl.play()
                                showHud(if (ctl.isPlaying) "暂停" else "播放")
                            }
                        },
                        onPress = {
                            coroutineScope {
                                val job = launch {
                                    delay(420)
                                    boosting = true
                                    ctl.setPlaybackSpeed(2.0f)
                                    showHud("2.0x 倍速")
                                }
                                tryAwaitRelease()
                                job.cancel()
                                if (boosting) {
                                    boosting = false
                                    ctl.setPlaybackSpeed(SPEEDS[speedIdx])
                                    hud = null
                                }
                            }
                        }
                    )
                }
                .pointerInput(locked) {
                    if (locked) return@pointerInput
                    detectDragGestures(
                        onDragStart = { off ->
                            dragMode = 0; dragX = 0f; dragY = 0f
                            dragStartX = off.x
                            dragStartPos = ctl.currentPosition.coerceAtLeast(0L)
                            dragStartVol = volume
                            dragStartBright = if (brightness < 0f) 0.5f else brightness
                        },
                        onDrag = { change, drag ->
                            change.consume()
                            dragX += drag.x; dragY += drag.y
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            if (dragMode == 0 && (abs(dragX) > 14f || abs(dragY) > 14f)) {
                                dragMode = if (abs(dragX) > abs(dragY)) 1 else if (dragStartX < w / 2f) 2 else 3
                            }
                            when (dragMode) {
                                1 -> {
                                    val target = (dragStartPos + (dragX / w) * 2.4f * totalMs).toLong().coerceIn(0L, totalMs)
                                    seekPreview = target
                                    hud = "${fmtTime(target)} / ${fmtTime(totalMs)}"
                                }
                                2 -> {
                                    val v = (dragStartBright - dragY / (h * 0.75f)).coerceIn(0.02f, 1f)
                                    brightness = v
                                    applyBright(v)
                                    hud = "亮度 ${(v * 100).toInt()}%"
                                }
                                3 -> {
                                    val v = (dragStartVol - dragY / (h * 0.75f)).coerceIn(0f, 1f)
                                    volume = v
                                    ctl.setVolume(v)
                                    hud = "音量 ${(v * 100).toInt()}%"
                                }
                            }
                        },
                        onDragEnd = {
                            if (dragMode == 1) {
                                seekPreview?.let { ctl.seekTo(it); position = it }
                            }
                            seekPreview = null
                            dragMode = 0
                            hud = null
                        },
                        onDragCancel = {
                            seekPreview = null
                            dragMode = 0
                            hud = null
                        }
                    )
                }
        )

        // ---------- 顶部栏 ----------
        AnimatedVisibility(
            visible = controls && !locked,
            modifier = Modifier.align(Alignment.TopCenter),
            enter = fadeIn(), exit = fadeOut()
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                // 左：返回
                DarkCircleButton("back", 44.dp, 20.dp) {
                    if (moreOpen) moreOpen = false else if (epsOpen) epsOpen = false else onBack()
                }
                // 中：标题胶囊（仅横屏；竖屏宽度窄，与返回/画中画/更多挤在一起会打架）
                // 最大宽度按屏宽扣除两侧按钮（右 3 枚 40 + 间距、左返回 44）对称留白，长剧名省略号，绝不压到两侧按钮
                if (!isPortrait) {
                    val pillMaxW = (maxWidth - 288.dp).coerceAtLeast(72.dp)
                    Box(
                        modifier = Modifier.align(Alignment.Center).heightIn(min = 40.dp).widthIn(max = pillMaxW)
                            .glass(RoundedCornerShape(20.dp), DarkGlassTint, elevation = 10.dp, border = DarkGlassBorder)
                            .padding(horizontal = 18.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            if (isSeries) (if (numbered) "$titleText · 第 $curEpNo 集" else "$titleText · 第 ${if (ep < 10) "0$ep" else "$ep"} 集 / $totalEps") else "$titleText · 正片",
                            fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                // 右：投屏 · 画中画 · 更多
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!isPortrait) DarkCircleButton("cast", 40.dp, 18.dp) { showHud("未发现可用投屏设备") }
                    DarkCircleButton("pip", 40.dp, 18.dp) {
                        val ok = activity?.tryEnterPip() ?: false
                        if (!ok) showHud("设备不支持画中画")
                    }
                    DarkCircleButton("more", 40.dp, 18.dp) { moreOpen = !moreOpen }
                }
            }
        }

        // ---------- 底部深色浮岛 ----------
        AnimatedVisibility(
            visible = controls && !locked,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(), exit = fadeOut()
        ) {
            // 去掉外层大胶囊托盘：进度条与各按钮直接悬浮在画面上，底部只垫一层极淡的黑色渐变保证白字可读
            Box(Modifier.fillMaxWidth()) {
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0.00f to Color.Transparent,
                            0.45f to Color(0x59000000),
                            1.00f to Color(0xB3000000)
                        )
                    )
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                // 进度行：当前时间 — 细进度线 — 总时长
                val shownPos = seekPreview ?: position
                val frac = (shownPos.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(fmtTime(shownPos), fontSize = 11.5.sp, color = Color(0xD9FFFFFF), fontWeight = FontWeight.SemiBold)
                    Box(
                        modifier = Modifier.weight(1f).padding(horizontal = 12.dp).height(22.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x52FFFFFF))) {
                            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(Color.White))
                        }
                        Box(
                            modifier = Modifier.align(Alignment.CenterStart)
                                .padding(start = 0.dp)
                                .fillMaxWidth(frac)
                        ) {
                            Box(Modifier.align(Alignment.CenterEnd).size(11.dp).clip(CircleShape).background(Color.White))
                        }
                    }
                    Text(fmtTime(totalMs), fontSize = 11.5.sp, color = Color(0xA6FFFFFF), fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))

                if (isPortrait) {
                    // 竖屏：选集 · 快退10 · 播放 · 快进10 · 倍速（字幕/弹幕/比例在右上角更多里）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        DarkCircleButton("list", 44.dp, 19.dp) {
                            if (isSeries) { epsOpen = true; moreOpen = false } else showHud("单集影片，无可选集数")
                        }
                        DarkCircleButton("rew10", 46.dp, 22.dp) {
                            val target = (ctl.currentPosition.coerceAtLeast(0L) - 10_000L).coerceIn(0L, totalMs)
                            ctl.seekTo(target); position = target; showHud("快退 10s")
                        }
                        Box(
                            modifier = Modifier.size(62.dp).clip(CircleShape).background(Color.White).clickable {
                                interaction++
                                if (ctl.isPlaying) ctl.pause() else ctl.play()
                            },
                            contentAlignment = Alignment.Center
                        ) { PhoneIcon(if (playing) "pause" else "play", 25.dp, Color(0xFF0C0D10)) }
                        DarkCircleButton("fwd10", 46.dp, 22.dp) {
                            val target = (ctl.currentPosition.coerceAtLeast(0L) + 10_000L).coerceIn(0L, totalMs)
                            ctl.seekTo(target); position = target; showHud("快进 10s")
                        }
                        Box(
                            modifier = Modifier.heightIn(min = 42.dp)
                                .glass(RoundedCornerShape(21.dp), DarkGlassTint, elevation = 6.dp, border = DarkGlassBorder)
                                .clickable {
                                    speedIdx = (speedIdx + 1) % SPEEDS.size
                                    ctl.setPlaybackSpeed(SPEEDS[speedIdx])
                                    showHud("${SPEEDS[speedIdx]}x 倍速")
                                }
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (speedIdx == 0) "1.0x" else "${SPEEDS[speedIdx]}x",
                                fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color.White
                            )
                        }
                    }
                } else {
                // 三栏等宽网格：左（选集·倍速） 中（快退10 · 播放58 · 快进10） 右（字幕·弹幕）
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    // 左
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DarkCircleButton("list", 40.dp, 18.dp) {
                            if (isSeries) { epsOpen = true; moreOpen = false } else showHud("单集影片，无可选集数")
                        }
                        Box(
                            modifier = Modifier.heightIn(min = 40.dp)
                                .glass(RoundedCornerShape(20.dp), DarkGlassTint, elevation = 6.dp, border = DarkGlassBorder)
                                .clickable {
                                    speedIdx = (speedIdx + 1) % SPEEDS.size
                                    ctl.setPlaybackSpeed(SPEEDS[speedIdx])
                                    showHud("${SPEEDS[speedIdx]}x 倍速")
                                }
                                .padding(horizontal = 14.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (speedIdx == 0) "1.0x" else "${SPEEDS[speedIdx]}x",
                                fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White
                            )
                        }
                    }
                    // 中
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        DarkCircleButton("rew10", 44.dp, 21.dp) {
                            val target = (ctl.currentPosition.coerceAtLeast(0L) - 10_000L).coerceIn(0L, totalMs)
                            ctl.seekTo(target); position = target; showHud("快退 10s")
                        }
                        Spacer(Modifier.width(16.dp))
                        Box(
                            modifier = Modifier.size(58.dp).clip(CircleShape).background(Color.White).clickable {
                                interaction++
                                if (ctl.isPlaying) ctl.pause() else ctl.play()
                            },
                            contentAlignment = Alignment.Center
                        ) { PhoneIcon(if (playing) "pause" else "play", 23.dp, Color(0xFF0C0D10)) }
                        Spacer(Modifier.width(16.dp))
                        DarkCircleButton("fwd10", 44.dp, 21.dp) {
                            val target = (ctl.currentPosition.coerceAtLeast(0L) + 10_000L).coerceIn(0L, totalMs)
                            ctl.seekTo(target); position = target; showHud("快进 10s")
                        }
                    }
                    // 右
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.End
                    ) {
                        val chipBg = if (subtitleOn) Color.White else DarkGlassTint
                        Box(
                            modifier = Modifier.size(40.dp).glass(CircleShape, chipBg, elevation = 6.dp, border = DarkGlassBorder)
                                .clickable { subtitleOn = !subtitleOn; showHud(if (subtitleOn) "字幕：开" else "字幕：关") },
                            contentAlignment = Alignment.Center
                        ) { PhoneIcon("subtitle", 18.dp, if (subtitleOn) Color(0xFF0C0D10) else Color.White) }
                        Spacer(Modifier.width(8.dp))
                        val dmBg = if (danmakuOn) Color.White else DarkGlassTint
                        Box(
                            modifier = Modifier.size(40.dp).glass(CircleShape, dmBg, elevation = 6.dp, border = DarkGlassBorder)
                                .clickable { toggleDanmaku() },
                            contentAlignment = Alignment.Center
                        ) { PhoneIcon("danmaku", 18.dp, if (danmakuOn) Color(0xFF0C0D10) else Color.White) }
                    }
                }
                }
            }
            }
        }

        // ---------- 锁定后的解锁圆钮 ----------
        if (locked) {
            Box(
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 18.dp)
                    .size(46.dp).glass(CircleShape, DarkGlassTint, elevation = 14.dp, border = DarkGlassBorder)
                    .clickable { locked = false },
                contentAlignment = Alignment.Center
            ) { PhoneIcon("lock", 20.dp, Color.White) }
        } else if (controls) {
            // 锁定入口（左下角，控制层显示时出现）
            Box(
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 74.dp, end = 16.dp)
                    .size(36.dp).glass(CircleShape, DarkGlassTint, elevation = 8.dp, border = DarkGlassBorder)
                    .clickable { locked = true; controls = false; showHud("已锁定屏幕") },
                contentAlignment = Alignment.Center
            ) { PhoneIcon("lockOpen", 16.dp, Color(0xD9FFFFFF)) }
        }

        // ---------- 手势 HUD ----------
        if (hud != null && !locked) {
            Box(
                modifier = Modifier.align(Alignment.Center)
                    .glass(RoundedCornerShape(22.dp), DarkGlassTint2, elevation = 16.dp, border = DarkGlassBorder)
                    .padding(horizontal = 18.dp, vertical = 10.dp)
            ) { Text(hud ?: "", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White) }
        }

        // ---------- 选集面板 ----------
        if (epsOpen && isSeries) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().clickable { epsOpen = false })
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .navigationBarsPadding()
                        .padding(bottom = 12.dp)
                        .glass(RoundedCornerShape(28.dp), DarkGlassTint2, elevation = 24.dp, border = DarkGlassBorder)
                        .padding(16.dp)
                ) {
                    Box(Modifier.align(Alignment.CenterHorizontally).width(38.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x40FFFFFF)))
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("选集", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (numbered && curAnalysis != null) "共 ${curAnalysis.numberedCount} 集 · 当前第 $curEpNo 集"
                            else "共 $totalEps 集 · 当前第 ${if (ep < 10) "0$ep" else "$ep"} 集",
                            fontSize = 12.sp, color = Color(0x99FFFFFF), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier.size(30.dp).clip(CircleShape).background(Color(0x24FFFFFF)).clickable { epsOpen = false },
                            contentAlignment = Alignment.Center
                        ) { PhoneIcon("close", 13.dp, Color.White) }
                    }
                    Spacer(Modifier.height(8.dp))
                    // 线路切换：单独一行、可横向滑动，线路多或大字号时不会把标题和集数挤没
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        sources.forEachIndexed { i, s ->
                            val on = if (real != null) i == lineIdx else i == sourceIdx
                            Box(
                                modifier = Modifier.heightIn(min = 30.dp)
                                    .clip(RoundedCornerShape(15.dp))
                                    .background(if (on) Color.White else Color(0x24FFFFFF))
                                    .clickable {
                                        if (real != null) {
                                            val keepEp = if (numbered) {
                                                val target = linesNow.getOrNull(i) ?: linesNow[lineIdx]
                                                PhoneEpisodes.bestIndexForNum(PhoneEpisodes.analyze(target), curEpNo)
                                            } else (ep - 1).coerceIn(0, (totalEps - 1).coerceAtLeast(0))
                                            if (i != lineIdx) switchEpisode(i, keepEp)
                                            else showHud("当前线路：${s.name}")
                                        } else {
                                            sourceIdx = i
                                            showHud("已切换线路：${s.name}")
                                        }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(s.short, fontSize = 12.sp, fontWeight = if (on) FontWeight.ExtraBold else FontWeight.SemiBold, color = if (on) Color(0xFF0C0D10) else Color(0xD9FFFFFF), maxLines = 1)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    val panelNums: List<Int> =
                        if (numbered && curAnalysis != null) (curAnalysis.minNum..curAnalysis.maxNum).toList()
                        else (1..totalEps).toList()
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(if (isPortrait) 5 else 10),
                        modifier = Modifier.fillMaxWidth().height(if (isPortrait) 292.dp else 168.dp),
                        contentPadding = PaddingValues(bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        gridItems(panelNums, key = { it }) { n ->
                            val slot = if (numbered) curAnalysis?.slotOfNum(n) else null
                            val present = if (numbered) slot != null else true
                            val cur = if (numbered) slot != null && slot.epsIdx == ep - 1 else n == ep
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (cur) Color.White else if (present) Color(0x1FFFFFFF) else Color.Transparent)
                                    .border(1.dp, if (cur) Color.Transparent else if (present) Color(0x26FFFFFF) else Color(0x1AFFFFFF), RoundedCornerShape(12.dp))
                                    .clickable {
                                        if (real != null) {
                                            if (numbered && slot == null) {
                                                showHud("第 $n 集在当前线路缺失")
                                            } else if (!cur) {
                                                switchEpisode(lineIdx, if (numbered) slot!!.epsIdx else n - 1)
                                            } else {
                                                epsOpen = false
                                            }
                                        } else {
                                            ep = n
                                            epsOpen = false
                                            showHud("已切换到第 $n 集")
                                        }
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    if (present) "$n" else "缺", fontSize = 13.5.sp,
                                    fontWeight = if (cur) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    color = if (cur) Color(0xFF0C0D10) else if (present) Color(0xD9FFFFFF) else Color(0x59FFFFFF),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }

        // ---------- 更多面板 ----------
        if (moreOpen) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().clickable { moreOpen = false })
                Column(
                    modifier = Modifier
                        .align(if (isPortrait) Alignment.Center else Alignment.CenterEnd)
                        .padding(end = 16.dp)
                        .widthIn(max = 220.dp)
                        .glass(RoundedCornerShape(26.dp), DarkGlassTint2, elevation = 22.dp, border = DarkGlassBorder)
                        .padding(8.dp)
                ) {
                    val menu = if (real != null) listOf(
                        "sliders" to "清晰度 · 自动",
                        "screen" to "画面比例：$scaleMode",
                        "subtitle" to (if (subtitleOn) "字幕：开" else "字幕：关"),
                        "danmaku" to (if (danmakuOn) "弹幕：开" else "弹幕：关"),
                        "dmset" to "弹幕设置：字号 · 透明度 · 区域",
                        "speed" to "倍速：${SPEEDS[speedIdx]}x",
                        "info" to "片源：$titleNow"
                    ) else listOf(
                        "sliders" to "清晰度 · 自动（4K）",
                        "screen" to "画面比例：$scaleMode",
                        "subtitle" to "字幕设置",
                        "danmaku" to "弹幕设置",
                        "dmset" to "弹幕设置：字号 · 透明度 · 区域",
                        "speed" to "倍速：${SPEEDS[speedIdx]}x",
                        "info" to "片源信息"
                    )
                    menu.forEach { (ic, label) ->
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(18.dp))
                                .clickable {
                                    moreOpen = false
                                    when {
                                        ic == "screen" -> {
                                            val next = PhonePrefs.nextScreenScale(scaleMode)
                                            scaleMode = next
                                            PhonePrefs.setScreenScale(ctx, next)
                                            showHud("画面比例：$next")
                                        }
                                        ic == "subtitle" -> { subtitleOn = !subtitleOn; showHud(if (subtitleOn) "字幕：开" else "字幕：关") }
                                        ic == "danmaku" -> toggleDanmaku()
                                        ic == "dmset" -> { dmSetOpen = true; interaction++ }
                                        ic == "speed" -> {
                                            speedIdx = (speedIdx + 1) % SPEEDS.size
                                            ctl.setPlaybackSpeed(SPEEDS[speedIdx])
                                            showHud("${SPEEDS[speedIdx]}x 倍速")
                                        }
                                        else -> showHud(label)
                                    }
                                }.padding(horizontal = 14.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            PhoneIcon(if (ic == "speed") "bolt" else ic, 17.dp, Color(0xE6FFFFFF))
                            Spacer(Modifier.width(10.dp))
                            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // ---------- 弹幕设置面板：字号 / 透明度 / 显示区域 / 速度，即时生效并保存 ----------
        if (dmSetOpen) {
            Box(
                Modifier.fillMaxSize().background(Color(0x73000000)).clickable { dmSetOpen = false },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 24.dp).widthIn(max = 336.dp).fillMaxWidth()
                        .glass(RoundedCornerShape(26.dp), DarkGlassTint2, elevation = 24.dp, border = DarkGlassBorder)
                        .clickable { }
                        .padding(horizontal = 18.dp, vertical = 15.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("弹幕设置", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        Spacer(Modifier.width(8.dp))
                        Text("即时生效 · 自动保存", fontSize = 10.sp, color = Color(0x80FFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(6.dp))
                    DmStepperRow("字体大小", "${DM_SIZE_OPTS[dmSizeIdx].toInt()} sp",
                        onMinus = {
                            val i = (dmSizeIdx - 1).coerceAtLeast(0)
                            dmSizeIdx = i; dmView?.setTextSizeSp(DM_SIZE_OPTS[i]); persistDm()
                        },
                        onPlus = {
                            val i = (dmSizeIdx + 1).coerceAtMost(DM_SIZE_OPTS.lastIndex)
                            dmSizeIdx = i; dmView?.setTextSizeSp(DM_SIZE_OPTS[i]); persistDm()
                        })
                    DmStepperRow("透明度", "${DM_ALPHA_OPTS[dmAlphaIdx]}%",
                        onMinus = {
                            val i = (dmAlphaIdx - 1).coerceAtLeast(0)
                            dmAlphaIdx = i; dmView?.setAlphaPct(DM_ALPHA_OPTS[i]); persistDm()
                        },
                        onPlus = {
                            val i = (dmAlphaIdx + 1).coerceAtMost(DM_ALPHA_OPTS.lastIndex)
                            dmAlphaIdx = i; dmView?.setAlphaPct(DM_ALPHA_OPTS[i]); persistDm()
                        })
                    DmStepperRow("显示区域", "屏幕上方 ${DM_AREA_OPTS[dmAreaIdx]}%",
                        onMinus = {
                            val i = (dmAreaIdx - 1).coerceAtLeast(0)
                            dmAreaIdx = i; dmView?.setAreaPct(DM_AREA_OPTS[i]); persistDm()
                        },
                        onPlus = {
                            val i = (dmAreaIdx + 1).coerceAtMost(DM_AREA_OPTS.lastIndex)
                            dmAreaIdx = i; dmView?.setAreaPct(DM_AREA_OPTS[i]); persistDm()
                        })
                    DmStepperRow("滚动速度", "${DM_SPEED_OPTS[dmSpeedIdx].toInt()} 秒 / 屏",
                        onMinus = {
                            val i = (dmSpeedIdx - 1).coerceAtLeast(0)
                            dmSpeedIdx = i; dmView?.setSpeedSec(DM_SPEED_OPTS[i]); persistDm()
                        },
                        onPlus = {
                            val i = (dmSpeedIdx + 1).coerceAtMost(DM_SPEED_OPTS.lastIndex)
                            dmSpeedIdx = i; dmView?.setSpeedSec(DM_SPEED_OPTS[i]); persistDm()
                        })
                    Spacer(Modifier.height(4.dp))
                    Text("透明度越低越不挡画面；显示区域越大轨道越多", fontSize = 10.sp, color = Color(0x73FFFFFF))
                }
            }
        }

        // ---------- 切换线路/集数时解析地址 ----------
        if (switching) {
            Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
                Row(
                    modifier = Modifier.heightIn(min = 44.dp).glass(RoundedCornerShape(22.dp), DarkGlassTint2, elevation = 14.dp, border = DarkGlassBorder).padding(horizontal = 18.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) { Text("正在解析播放地址…", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1) }
            }
        }

        // ---------- 缓冲 / 自动换源提示 ----------
        if (altSearching) {
            Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
                Row(
                    modifier = Modifier.heightIn(min = 44.dp).glass(RoundedCornerShape(22.dp), DarkGlassTint2, elevation = 14.dp, border = DarkGlassBorder).padding(horizontal = 18.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) { Text("当前片源不可用，正在自动换源…", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1) }
            }
        } else if (!switching && hud == null && playing && ctl.playbackState == Player.STATE_BUFFERING && !mediaError) {
            Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center) {
                Text("缓冲中…", fontSize = 13.sp, color = Color(0xB3FFFFFF))
            }
        }

        // ---------- 播放失败面板（放在最顶层，能正常点到按钮；此前放在手势层下面会被吞掉点击） ----------
        if (mediaError) {
            Box(Modifier.fillMaxSize().background(Color(0xB8000000)).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }, contentAlignment = Alignment.Center) {
                Column(
                    modifier = Modifier.padding(horizontal = 28.dp)
                        .glass(RoundedCornerShape(26.dp), DarkGlassTint2, elevation = 22.dp, border = DarkGlassBorder)
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(Modifier.size(46.dp).glass(CircleShape, DarkGlassTint, elevation = 8.dp, border = DarkGlassBorder), contentAlignment = Alignment.Center) {
                        PhoneIcon("film", 22.dp, Color(0xD9FFFFFF))
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        if (real != null) "当前线路无法播放" else "演示片源不可用",
                        fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = Color.White
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        errText.ifEmpty { if (real != null) "片源可能失效，可重试或换一条线路" else "请检查网络后重试" },
                        fontSize = 11.5.sp, color = Color(0x99FFFFFF),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        maxLines = 3, overflow = TextOverflow.Ellipsis, lineHeight = 16.sp
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.heightIn(min = 40.dp).glass(RoundedCornerShape(20.dp), Color(0x33FFFFFF), elevation = 8.dp, border = DarkGlassBorder)
                                .clickable { retryPlay() }.padding(horizontal = 20.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) { Text("重试", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1) }
                        if (real != null && linesNow.size > 1) {
                            Box(
                                modifier = Modifier.heightIn(min = 40.dp).glass(RoundedCornerShape(20.dp), Color(0xE6FFFFFF), elevation = 8.dp)
                                    .clickable {
                                        val nxt = (lineIdx + 1) % linesNow.size
                                        val na = linesNow.getOrNull(nxt)?.let { PhoneEpisodes.analyze(it) }
                                        val wantIdx = if (na != null && na.isSeries) PhoneEpisodes.bestIndexForNum(na, if (numbered) curEpNo else null) else (ep - 1).coerceAtLeast(0)
                                        switchEpisode(nxt, wantIdx)
                                    }.padding(horizontal = 20.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) { Text("换线路", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0C0D10), maxLines = 1) }
                        }
                        Box(
                            modifier = Modifier.heightIn(min = 40.dp).glass(RoundedCornerShape(20.dp), Color(0x33FFFFFF), elevation = 8.dp, border = DarkGlassBorder)
                                .clickable { onBack() }.padding(horizontal = 18.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center
                        ) { Text("返回", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1) }
                    }
                }
            }
        }
    }
}

private data class LineChip(val name: String, val short: String)

private fun resizeModeFor(scale: String): Int = when (scale) {
    "拉伸" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    "裁剪" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
}

/* -------------------- 画面黑边探测 -------------------- */
private data class BarProbe(val topFrac: Float, val bottomFrac: Float, val centerLuma: Float)

private fun findPlayerSurface(v: View?): SurfaceView? {
    if (v == null) return null
    if (v is SurfaceView) return v
    if (v is ViewGroup) {
        for (i in 0 until v.childCount) findPlayerSurface(v.getChildAt(i))?.let { return it }
    }
    return null
}

/** 取指定区域画面，返回每一行的平均亮度（0~255）。失败返回 null */
private suspend fun pixelCopyRowLuma(src: SurfaceView, rect: Rect): FloatArray? = suspendCancellableCoroutine { cont ->
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || rect.width() <= 0 || rect.height() <= 0) {
        cont.resume(null)
        return@suspendCancellableCoroutine
    }
    val bmp = try {
        Bitmap.createBitmap(rect.width(), rect.height(), Bitmap.Config.ARGB_8888)
    } catch (t: Throwable) {
        cont.resume(null)
        return@suspendCancellableCoroutine
    }
    try {
        PixelCopy.request(src, rect, bmp, { result ->
            var out: FloatArray? = null
            if (result == PixelCopy.SUCCESS) {
                val w = bmp.width
                val h = bmp.height
                val px = IntArray(w * h)
                bmp.getPixels(px, 0, w, 0, 0, w, h)
                out = FloatArray(h)
                for (y in 0 until h) {
                    var sum = 0.0
                    var n = 0
                    var x = 0
                    while (x < w) {
                        val p = px[y * w + x]
                        sum += 0.299f * ((p shr 16) and 0xFF) + 0.587f * ((p shr 8) and 0xFF) + 0.114f * (p and 0xFF)
                        n++
                        x += 2
                    }
                    out[y] = (sum / n).toFloat()
                }
            }
            runCatching { bmp.recycle() }
            if (cont.isActive) cont.resume(out)
        }, Handler(Looper.getMainLooper()))
    } catch (t: Throwable) {
        runCatching { bmp.recycle() }
        if (cont.isActive) cont.resume(null)
    }
}

/** 在当前 FIT 布局下按视频宽高比算出画面显示区域，逐行扫描顶部 / 底部 30% 是否为纯黑（片源内嵌黑边），返回黑边占画面高度的比例 */
private suspend fun probeBlackBars(sv: SurfaceView, aspect: Float): BarProbe? {
    val w = sv.width
    val h = sv.height
    if (w <= 0 || h <= 0) return null
    val va = aspect.coerceIn(0.2f, 8f)
    val viewAspect = w.toFloat() / h
    val dispW: Float
    val dispH: Float
    if (va > viewAspect) { dispW = w.toFloat(); dispH = w / va } else { dispH = h.toFloat(); dispW = h * va }
    val ox = (w - dispW) / 2f
    val oy = (h - dispH) / 2f
    val x0 = (ox + dispW * 0.30f).toInt().coerceIn(0, w - 2)
    val x1 = (ox + dispW * 0.70f).toInt().coerceIn(x0 + 1, w)
    val bandFrac = 0.30f
    val inset = 0.004f
    val topRect = Rect(x0, (oy + dispH * inset).toInt().coerceIn(0, h - 2), x1, (oy + dispH * bandFrac).toInt().coerceIn(1, h))
    val botRect = Rect(x0, (oy + dispH * (1f - bandFrac)).toInt().coerceIn(0, h - 2), x1, (oy + dispH * (1f - inset)).toInt().coerceIn(1, h))
    val topRows = pixelCopyRowLuma(sv, topRect) ?: return null
    val botRows = pixelCopyRowLuma(sv, botRect) ?: return null
    val midRect = Rect(x0, (oy + dispH * 0.42f).toInt().coerceIn(0, h - 2), x1, (oy + dispH * 0.58f).toInt().coerceIn(1, h))
    val midRows = pixelCopyRowLuma(sv, midRect) ?: return null
    // 纯黑阈值：压缩黑边解码后 RGB 接近 0；暗蓝夜景背景（如 0,9,62）平均亮度 ~12，不算黑边
    val black = 6f
    var t = 0
    while (t < topRows.size && topRows[t] < black) t++
    var b = 0
    val bn = botRows.size
    while (b < bn && botRows[bn - 1 - b] < black) b++
    val spanFrac = bandFrac - inset
    val topFrac = t.toFloat() / topRows.size * spanFrac
    val bottomFrac = b.toFloat() / bn * spanFrac
    var midSum = 0f
    for (v in midRows) midSum += v
    val midLuma = midSum / midRows.size.coerceAtLeast(1)
    return BarProbe(topFrac, bottomFrac, midLuma)
}

@Composable
private fun DarkCircleButton(icon: String, size: androidx.compose.ui.unit.Dp, iconSize: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(size)
            .glass(CircleShape, DarkGlassTint, elevation = 10.dp, border = DarkGlassBorder)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { PhoneIcon(icon, iconSize, Color.White, stroke = 1.9f) }
}


@Composable
private fun DmStepperRow(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = Color(0xE6FFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(30.dp).clip(CircleShape).background(Color(0x26FFFFFF)).clickable { onMinus() }, contentAlignment = Alignment.Center) {
                Text("−", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
            Text(value, Modifier.widthIn(min = 96.dp), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1)
            Box(Modifier.size(30.dp).clip(CircleShape).background(Color(0x26FFFFFF)).clickable { onPlus() }, contentAlignment = Alignment.Center) {
                Text("+", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }
        }
    }
}
