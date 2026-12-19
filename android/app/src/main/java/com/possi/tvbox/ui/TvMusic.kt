package com.possi.tvbox.ui

import android.app.Activity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.possi.tvbox.DataEngine
import com.possi.tvbox.NativeInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

/* ==========================================================================
   原生页面（三）：音乐
   --------------------------------------------------------------------------
   搜索 / 封面 / 歌词全部走引擎里的 music.js（网易云官方接口 + 酷我补位），
   直链先用 gdstudio / Meting 抢首播，拿不到再问引擎那条链，最后网易外链硬顶。
   播放器用 Media3 ExoPlayer：这台投影仪（Android 8）上 MediaPlayer 对 302
   跳转的音频一律回 error(38)，ExoPlayer 正常。
   ========================================================================== */

private data class MSong(
    val id: String,
    val name: String,
    val artist: String,
    val album: String,
    val source: String,
    val picId: String,
    val urlId: String,
    val lyricId: String,
    val dur: Int,
    val cv: Boolean
)

private fun JSONObject.mSong(): MSong = MSong(
    id = optString("id"),
    name = optString("name"),
    artist = optString("artist"),
    album = optString("album"),
    source = optString("source", "netease"),
    picId = optString("picId"),
    urlId = optString("urlId"),
    lyricId = optString("lyricId"),
    dur = optInt("dur"),
    cv = optBoolean("cv")
)

private fun MSong.toJson(): JSONObject = JSONObject()
    .put("id", id).put("name", name).put("artist", artist).put("album", album)
    .put("source", source).put("picId", picId).put("urlId", urlId)
    .put("lyricId", lyricId).put("dur", dur)

private data class MLyric(val t: Long, val s: String)

private val MUSIC_HOT = listOf("周杰伦", "晴天", "起风了", "孤勇者", "稻香", "夜曲", "后来", "海阔天空")

@Composable
fun MusicScreen(rem: Rem, engine: DataEngine) {
    val ctx = LocalContext.current
    val act = ctx as? Activity
    val scope = rememberCoroutineScope()

    /* 播放器状态挂在 MusicBus 上：离开这一页音乐继续放，回来还是原来那首 */
    var kw by MusicBus.kw
    var songs by MusicBus.songs
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var recent by remember { mutableStateOf(listOf<String>()) }

    var playing by MusicBus.playing
    var index by MusicBus.index
    var isPlaying by MusicBus.isPlaying
    var position by MusicBus.position
    var duration by MusicBus.duration
    var status by MusicBus.status
    var lyrics by MusicBus.lyrics
    var cover by MusicBus.cover

    val player = MusicBus
    val boxFocus = remember { FocusRequester() }

    DisposableEffect(Unit) {
        /* 页面走了只摘掉「自动下一首」的回调，播放器本身留着 */
        onDispose { player.onEnd = null }
    }

    fun playAt(i: Int) {
        val s = songs.getOrNull(i) ?: return
        index = i
        playing = s
        status = "正在取播放地址…"
        isPlaying = false
        lyrics = emptyList()
        cover = ""
        position = 0
        duration = s.dur
        player.onEnd = { n ->
            if (n < songs.size) playAt(n) else isPlaying = false
        }

        // 封面 / 歌词和直链并行：直链慢的时候界面也不会空着
        scope.launch {
            val p = engine.await("musicPic", JSONObject().put("song", s.toJson()))
            if (p != null && p.optBoolean("ok")) cover = p.optString("url")
        }
        scope.launch {
            val l = engine.await("musicLyric", JSONObject().put("song", s.toJson()))
            val arr = l?.optJSONArray("lines")
            val list = mutableListOf<MLyric>()
            if (arr != null) {
                for (j in 0 until arr.length()) {
                    val o = arr.optJSONObject(j) ?: continue
                    val text = o.optString("s")
                    if (text.isEmpty()) continue
                    list.add(MLyric(o.optLong("t"), text))
                }
            }
            lyrics = list
        }

        scope.launch {
            var url = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                fastAudioUrl(s.urlId.ifEmpty { s.id })
            } ?: ""
            if (url.isEmpty()) {
                val res = engine.await("musicUrl", JSONObject().put("song", s.toJson()))
                if (res != null && res.optBoolean("ok")) url = res.optString("url")
            }
            if (url.isEmpty()) {
                url = "https://music.163.com/song/media/outer/url?id=" +
                    java.net.URLEncoder.encode(s.urlId.ifEmpty { s.id }, "UTF-8") + ".mp3"
            }
            status = ""
            player.play(ctx, url)
        }
    }

    // 播放进度（播完由 ExoPlayer 的 STATE_ENDED 拉下一首）
    LaunchedEffect(Unit) {
        while (true) {
            delay(400)
            if (isPlaying) {
                position = player.currentPos()
                duration = player.currentDuration().coerceAtLeast(duration)
            }
        }
    }

    fun search(k: String) {
        val key = k.trim()
        if (key.isEmpty()) return
        kw = key
        recent = (listOf(key) + recent.filter { it != key }).distinct().take(8)
        loading = true
        error = ""
        songs = emptyList()
        engine.request("musicSearch", JSONObject().put("kw", key).put("page", 1)) { obj ->
            loading = false
            if (!obj.optBoolean("ok", true)) {
                error = obj.optString("error", "搜索失败")
                return@request
            }
            val arr = obj.optJSONArray("items")
            val list = mutableListOf<MSong>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (o.optString("id").isEmpty()) continue
                    list.add(o.mSong())
                }
            }
            songs = list
            if (list.isEmpty()) error = "没搜到「$key」"
        }
    }

    fun openInput() {
        act?.let {
            NativeInput.show(it, "音乐搜索", "歌名 / 歌手", kw, "例如：晴天") { text ->
                if (text != null) search(text)
            }
        }
    }

    LaunchedEffect(Unit) {
        delay(200)
        runCatching { boxFocus.requestFocus() }
    }

    Row(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            // 搜索胶囊
            Row(
                Modifier.padding(start = rem.r(3f), end = rem.r(3f), top = rem.r(8.6f)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                var focus by remember { mutableStateOf(false) }
                Row(
                    Modifier
                        .height(rem.r(3.6f))
                        .widthIn(min = rem.r(34f))
                        .clip(RoundedCornerShape(percent = 50))
                        .background(if (focus) Tok.invertBg else Tok.hudGlass)
                        .border(
                            1.dp,
                            if (focus) Color.Transparent else Tok.hudLine,
                            RoundedCornerShape(percent = 50)
                        )
                        .focusRequester(boxFocus)
                        .tvFocus(onClick = { openInput() }) { focus = it }
                        .padding(horizontal = rem.r(1.6f)),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SearchGlyph(rem.r(1.15f), if (focus) Tok.invertInk else Tok.ink, rem)
                    Text(
                        if (kw.isEmpty()) "搜歌名、歌手（网易云）" else kw,
                        modifier = Modifier.padding(start = rem.r(0.8f)),
                        color = if (focus) Tok.invertInk else if (kw.isEmpty()) Tok.t4 else Tok.ink,
                        fontSize = rem.sp(1.2f),
                        fontWeight = FontWeight.Medium
                    )
                }
                if (loading) {
                    Spacer(Modifier.width(rem.r(1.4f)))
                    LoadingBox(rem, "正在搜索…")
                }
            }

            when {
                kw.isEmpty() -> Column(Modifier.padding(start = rem.r(3f), top = rem.r(2.2f))) {
                    if (recent.isNotEmpty()) {
                        Text("最近搜索", color = Tok.t2, fontSize = rem.sp(1.1f), fontWeight = FontWeight.Medium)
                        ChipsRow(rem, recent) { search(it) }
                    }
                    Text(
                        "热门搜索",
                        modifier = Modifier.padding(top = rem.r(1.6f)),
                        color = Tok.t2,
                        fontSize = rem.sp(1.1f),
                        fontWeight = FontWeight.Medium
                    )
                    ChipsRow(rem, MUSIC_HOT) { search(it) }
                }
                error.isNotEmpty() && songs.isEmpty() -> Box(
                    Modifier.fillMaxSize(), contentAlignment = Alignment.Center
                ) { Text(error, color = Tok.t3, fontSize = rem.sp(1.2f)) }
                else -> LazyColumn(
                    Modifier.fillMaxSize().padding(start = rem.r(3f), end = rem.r(3f), top = rem.r(1.4f)),
                    verticalArrangement = Arrangement.spacedBy(rem.r(0.5f))
                ) {
                    items(songs.size) { i ->
                        val s = songs[i]
                        var focus by remember(i) { mutableStateOf(false) }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(rem.r(5.2f))
                                .clip(RoundedCornerShape(rem.r(0.8f)))
                                .background(
                                    when {
                                        focus -> Tok.invertBg
                                        i == index -> Color(0x16FFFFFF)
                                        else -> Color.Transparent
                                    }
                                )
                                .tvFocus(onClick = { playAt(i) }) { focus = it }
                                .padding(horizontal = rem.r(1.2f)),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SongCover(rem, engine, s, 4f)
                            Column(Modifier.padding(start = rem.r(1.2f)).weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        s.name,
                                        color = if (focus) Tok.invertInk else Tok.ink,
                                        fontSize = rem.sp(1.15f),
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (s.cv) {
                                        Text(
                                            "翻唱",
                                            modifier = Modifier
                                                .padding(start = rem.r(0.6f))
                                                .clip(RoundedCornerShape(rem.r(0.25f)))
                                                .background(if (focus) Color(0x33000000) else Color(0x24FFFFFF))
                                                .padding(horizontal = rem.r(0.4f)),
                                            color = if (focus) Tok.invertInk else Tok.t3,
                                            fontSize = rem.sp(0.72f)
                                        )
                                    }
                                }
                                Text(
                                    s.artist + if (s.album.isEmpty()) "" else " · " + s.album,
                                    color = if (focus) Color(0x99000000) else Tok.t3,
                                    fontSize = rem.sp(0.9f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (i == index && isPlaying) {
                                Text(
                                    "播放中",
                                    color = if (focus) Tok.invertInk else Tok.t2,
                                    fontSize = rem.sp(0.85f)
                                )
                            }
                        }
                    }
                    item { Spacer(Modifier.height(rem.r(14f))) }
                }
            }
        }

        // 右：正在播放 + 歌词
        Column(
            Modifier
                .width(rem.r(38f))
                .fillMaxHeight()
                .padding(end = rem.r(3f), top = rem.r(8.6f))
        ) {
            Text("正在播放", color = Tok.t2, fontSize = rem.sp(1.1f), fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(rem.r(1.2f)))
            Box(
                Modifier
                    .size(rem.r(14f))
                    .clip(RoundedCornerShape(rem.r(1.2f)))
                    .background(Tok.posterFallbackMid)
            ) {
                val art = remoteArt(cover, "", 360)
                if (art != null) {
                    Image(art, playing?.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            Text(
                playing?.name ?: "还没有播放",
                modifier = Modifier.padding(top = rem.r(1.4f)).widthIn(max = rem.r(32f)),
                color = Tok.ink,
                fontSize = rem.sp(1.35f),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                playing?.artist ?: "搜索一首歌开始播放",
                color = Tok.t3,
                fontSize = rem.sp(0.95f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (status.isNotEmpty()) {
                Text(
                    status,
                    modifier = Modifier.padding(top = rem.r(0.6f)),
                    color = Color(0xFFFF9F0A),
                    fontSize = rem.sp(0.85f)
                )
            }

            val frac = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .padding(top = rem.r(1f), end = rem.r(2f))
                    .height(rem.r(0.22f))
            ) {
                drawRect(Color(0x33FFFFFF))
                drawRect(
                    Color.White,
                    size = androidx.compose.ui.geometry.Size(size.width * frac, size.height)
                )
            }
            Row(Modifier.padding(top = rem.r(0.4f))) {
                Text(fmtTime(position), color = Tok.t4, fontSize = rem.sp(0.8f))
                Spacer(Modifier.weight(1f))
                Text(
                    fmtTime(if (duration > 0) duration else (playing?.dur ?: 0)),
                    color = Tok.t4,
                    fontSize = rem.sp(0.8f)
                )
            }

            Row(
                Modifier.padding(top = rem.r(1.2f)),
                horizontalArrangement = Arrangement.spacedBy(rem.r(0.8f)),
                verticalAlignment = Alignment.CenterVertically
            ) {
                MusicBtn(rem, "上一首") {
                    if (index > 0) playAt(index - 1) else if (songs.isNotEmpty()) playAt(0)
                }
                MusicBtn(rem, if (isPlaying) "暂停" else "播放") {
                    if (isPlaying) {
                        player.pause()
                        isPlaying = false
                    } else if (playing != null) {
                        if (player.resume()) isPlaying = true else playAt(if (index >= 0) index else 0)
                    } else if (songs.isNotEmpty()) {
                        playAt(0)
                    }
                }
                MusicBtn(rem, "下一首") {
                    if (index in 0 until songs.size - 1) playAt(index + 1)
                }
            }

            if (lyrics.isNotEmpty()) {
                val lyricState = rememberLazyListState()
                val cur = lyrics.indexOfLast { it.t <= position.toLong() }
                LaunchedEffect(cur) {
                    if (cur >= 0) runCatching { lyricState.animateScrollToItem((cur - 2).coerceAtLeast(0)) }
                }
                Spacer(Modifier.height(rem.r(1.2f)))
                LazyColumn(Modifier.fillMaxHeight(), state = lyricState) {
                    items(lyrics.size) { i ->
                        val on = i == cur
                        Text(
                            lyrics[i].s,
                            modifier = Modifier.padding(vertical = rem.r(0.35f)),
                            color = if (on) Tok.ink else Tok.t4,
                            fontSize = rem.sp(if (on) 1.05f else 0.9f),
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                Spacer(Modifier.height(rem.r(1.2f)))
                Text(
                    if (playing == null) "" else "暂无歌词",
                    color = Tok.t4,
                    fontSize = rem.sp(0.9f)
                )
            }
        }
    }
}

@Composable
private fun ChipsRow(rem: Rem, list: List<String>, onPick: (String) -> Unit) {
    LazyRow(
        modifier = Modifier.padding(top = rem.r(0.9f)),
        horizontalArrangement = Arrangement.spacedBy(rem.r(0.7f))
    ) {
        items(list.size) { i ->
            var focus by remember(i) { mutableStateOf(false) }
            Box(
                Modifier
                    .height(rem.r(2.8f))
                    .clip(RoundedCornerShape(percent = 50))
                    .background(if (focus) Tok.invertBg else Tok.hudGlass)
                    .border(
                        1.dp,
                        if (focus) Color.Transparent else Tok.hudLine,
                        RoundedCornerShape(percent = 50)
                    )
                    .tvFocus(onClick = { onPick(list[i]) }) { focus = it }
                    .padding(horizontal = rem.r(1.3f)),
                contentAlignment = Alignment.Center
            ) {
                Text(list[i], color = if (focus) Tok.invertInk else Tok.ink, fontSize = rem.sp(1.0f))
            }
        }
    }
}

@Composable
private fun MusicBtn(rem: Rem, text: String, onClick: () -> Unit) {
    var focus by remember { mutableStateOf(false) }
    Box(
        Modifier
            .height(rem.r(3f))
            .clip(RoundedCornerShape(percent = 50))
            .background(if (focus) Tok.invertBg else Tok.hudGlass)
            .border(1.dp, if (focus) Color.Transparent else Tok.hudLine, RoundedCornerShape(percent = 50))
            .tvFocus(onClick = onClick) { focus = it }
            .padding(horizontal = rem.r(1.4f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = if (focus) Tok.invertInk else Tok.ink,
            fontSize = rem.sp(0.98f),
            fontWeight = FontWeight.Medium
        )
    }
}

/** 列表封面：进入可见区域时向引擎要一次封图地址（和网页版同一套接口） */
@Composable
private fun SongCover(rem: Rem, engine: DataEngine, song: MSong, sizeRem: Float) {
    var url by remember(song.id) { mutableStateOf("") }
    LaunchedEffect(song.id) {
        val r = engine.await("musicPic", JSONObject().put("song", song.toJson()))
        if (r != null && r.optBoolean("ok")) url = r.optString("url")
    }
    val art = remoteArt(url, "", 200)
    Box(
        Modifier
            .size(rem.r(sizeRem))
            .clip(RoundedCornerShape(rem.r(0.45f)))
            .background(Tok.posterFallbackMid)
    ) {
        if (art != null) {
            Image(art, song.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

private fun fmtTime(ms: Int): String {
    if (ms <= 0) return "0:00"
    val s = ms / 1000
    return (s / 60).toString() + ":" + (s % 60).toString().padStart(2, '0')
}

/* ==========================================================================
   直链 / 播放器
   ========================================================================== */

private const val UA_MUSIC = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
    "(KHTML, like Gecko) Chrome/120.0 Safari/537.36"

private val METING_HOSTS = listOf(
    "https://api.injahow.cn/meting/",
    "https://api.qijieya.cn/meting/"
)

/**
 * 快速直链：gdstudio（320k）→ Meting 镜像。
 * 都拿不到回 null（不拿网易外链的 404 冒充地址），调用方再去问引擎。
 *
 * 2026-12-19：gdstudio 全天 521（Cloudflare 源站挂了）；网易外链对 VIP 歌
 * 直接 302 到 /404（孤勇者这类全军覆没）。Meting 那两个镜像实测 VIP 歌也能
 * 302 到 audio/mpeg，所以现在是主力。
 */
private fun fastAudioUrl(id: String): String? {
    if (id.isEmpty()) return null
    val eid = java.net.URLEncoder.encode(id, "UTF-8")
    val gd = "https://music-api.gdstudio.xyz/api.php?types=url&source=netease&id=$eid&br=320"
    httpTextOf(gd, "https://music-api.gdstudio.xyz/")?.let { t ->
        runCatching {
            val u = JSONObject(t).optString("url")
            if (u.startsWith("http")) return u
        }
    }
    for (h in METING_HOSTS) {
        val u = redirectTarget("$h?type=url&id=$eid")
        if (u != null && u.startsWith("http") && !u.contains("404")) return u
    }
    return null
}

private fun httpTextOf(url: String, referer: String): String? {
    return try {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", UA_MUSIC)
        c.setRequestProperty("Referer", referer)
        if (c.responseCode !in 200..299) return null
        c.inputStream.bufferedReader().use { it.readText() }
    } catch (e: Exception) {
        null
    }
}

/** 只取「重定向到了哪」，不把音频字节读进内存 */
private fun redirectTarget(url: String): String? {
    return try {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = 6000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", UA_MUSIC)
        c.setRequestProperty("Referer", "https://music.163.com/")
        val loc = c.getHeaderField("Location")
        if (!loc.isNullOrEmpty()) {
            loc
        } else {
            val ct = c.contentType ?: ""
            if (c.responseCode in 200..299 && ct.contains("json")) {
                val t = c.inputStream.bufferedReader().use { it.readText() }
                JSONObject(t).optString("url").ifEmpty { null }
            } else {
                null
            }
        }
    } catch (e: Exception) {
        null
    }
}

/** 进程级音乐播放器：离开音乐页不停止（ExoPlayer 常驻），回到页面接着放 */
private object MusicBus {
    val kw = mutableStateOf("")
    val songs = mutableStateOf<List<MSong>>(emptyList())
    val playing = mutableStateOf<MSong?>(null)
    val index = mutableIntStateOf(-1)
    val isPlaying = mutableStateOf(false)
    val position = mutableIntStateOf(0)
    val duration = mutableIntStateOf(0)
    val status = mutableStateOf("")
    val lyrics = mutableStateOf<List<MLyric>>(emptyList())
    val cover = mutableStateOf("")

    /** 播完一首：页面在时往下一首走，页面不在了就停 */
    var onEnd: ((Int) -> Unit)? = null

    private var player: androidx.media3.exoplayer.ExoPlayer? = null
    private var appCtx: android.content.Context? = null

    private fun ensure(ctx: android.content.Context): androidx.media3.exoplayer.ExoPlayer {
        player?.let { return it }
        appCtx = ctx.applicationContext
        val p = androidx.media3.exoplayer.ExoPlayer.Builder(ctx.applicationContext).build()
        p.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == androidx.media3.common.Player.STATE_ENDED) {
                    isPlaying.value = false
                    onEnd?.invoke(index.value + 1)
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                isPlaying.value = false
                status.value = "播放出错：" + error.errorCodeName
            }
        })
        player = p
        return p
    }

    fun play(ctx: android.content.Context, url: String) {
        val p = ensure(ctx)
        status.value = ""
        runCatching {
            p.stop()
            p.clearMediaItems()
        }
        p.setMediaItem(androidx.media3.common.MediaItem.fromUri(url))
        p.prepare()
        p.playWhenReady = true
        isPlaying.value = true
    }

    fun pause() {
        runCatching { player?.pause() }
        isPlaying.value = false
    }

    fun resume(): Boolean {
        val p = player ?: return false
        return try {
            p.play()
            isPlaying.value = true
            true
        } catch (e: Exception) {
            false
        }
    }

    fun currentPos(): Int = runCatching { player?.currentPosition?.toInt() ?: 0 }.getOrDefault(0)

    fun currentDuration(): Int {
        val d = runCatching { player?.duration ?: 0L }.getOrDefault(0L)
        return if (d > 0) d.toInt() else 0
    }
}
