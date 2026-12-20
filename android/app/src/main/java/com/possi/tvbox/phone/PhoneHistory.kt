package com.possi.tvbox.phone

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import com.possi.tvbox.ui.TvItem
import org.json.JSONArray
import org.json.JSONObject

/* =====================================================================
   本地播放历史：在详情页点「立即播放」时记一条，存 SharedPreferences（最多 80 条，按最近播放倒序）。
   左下角「历史播放」圆钮进入，点卡片回到详情页。
   ===================================================================== */

internal data class HistoryEntry(
    val item: TvItem,
    val epLabel: String,
    val lineLabel: String,
    val ts: Long,
    val posMs: Long = 0L,
    val durMs: Long = 0L
)

internal object PhoneHistory {
    private const val PREFS = "possi_history_v1"
    private const val KEY = "items"
    private const val MAX = 80

    @Synchronized
    fun record(ctx: Context, item: TvItem, epLabel: String, lineLabel: String, posterOverride: String = "") {
        runCatching {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val arr = runCatching { JSONArray(prefs.getString(KEY, "[]") ?: "[]") }.getOrDefault(JSONArray())
            val key = item.id.ifEmpty { item.title }
            var oldPos = 0L; var oldDur = 0L
            val out = JSONArray()
            var added = 0
            // 同一部片重播：沿用上一次进度（等播放器上报新进度再覆盖），并移到最前
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val k = o.optString("id").ifEmpty { o.optString("title") }
                if (k == key) {
                    if (oldPos == 0L) { oldPos = o.optLong("posMs"); oldDur = o.optLong("durMs") }
                    continue
                }
                if (added < MAX - 1) { out.put(o); added++ }
            }
            val fresh = JSONArray()
            fresh.put(entryJson(HistoryEntry(item, epLabel, lineLabel, System.currentTimeMillis(), oldPos, oldDur), posterOverride))
            for (i in 0 until out.length()) fresh.put(out.get(i))
            prefs.edit().putString(KEY, fresh.toString()).apply()
        }
    }

    /** 历史里记的封面是百度图床转存（gimg）这类坏链时，按片名查豆瓣海报替换并回写，继续播放卡才不会空白 */
    fun ensurePoster(ctx: Context, e: HistoryEntry): HistoryEntry {
        val p = e.item.pic
        val bad = p.isBlank() || Regex("gimg\\d*\\.baidu\\.com/gimg|127\\.0\\.0\\.1:-1").containsMatchIn(p)
        if (!bad) return e
        val found = runCatching { com.possi.tvbox.NetImages.doubanPoster(e.item.title, e.item.year, "m") }.getOrNull()
        if (found.isNullOrEmpty()) return e
        val ref = "https://movie.douban.com/"
        updatePoster(ctx, e.item.id.ifEmpty { e.item.title }, e.item.title, found, ref)
        return e.copy(item = e.item.copy(pic = found, picRef = ref))
    }

    @Synchronized
    private fun updatePoster(ctx: Context, key: String, title: String, pic: String, picRef: String) {
        runCatching {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val arr = runCatching { JSONArray(prefs.getString(KEY, "[]") ?: "[]") }.getOrDefault(JSONArray())
            var changed = false
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val t = o.optString("title")
                if ((key.isNotEmpty() && id == key) || (title.isNotEmpty() && t == title)) {
                    o.put("pic", pic); o.put("picRef", picRef)
                    changed = true
                    break
                }
            }
            if (changed) prefs.edit().putString(KEY, arr.toString()).apply()
        }
    }

    /** 播放器上报断点：按条目 id / 片名匹配，更新已看时长与总时长（不新增条目） */
    @Synchronized
    fun updateProgress(ctx: Context, key: String, title: String, posMs: Long, durMs: Long) {
        if (posMs <= 0L) return
        runCatching {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val arr = runCatching { JSONArray(prefs.getString(KEY, "[]") ?: "[]") }.getOrDefault(JSONArray())
            if (arr.length() == 0) return
            var changed = false
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val t = o.optString("title")
                if ((key.isNotEmpty() && id == key) || (title.isNotEmpty() && t == title)) {
                    o.put("posMs", posMs)
                    if (durMs > 0L) o.put("durMs", durMs)
                    o.put("ts", System.currentTimeMillis())
                    changed = true
                    break
                }
            }
            if (changed) prefs.edit().putString(KEY, arr.toString()).apply()
        }
    }

    fun load(ctx: Context): List<HistoryEntry> {
        return runCatching {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val arr = JSONArray(prefs.getString(KEY, "[]") ?: "[]")
            val list = mutableListOf<HistoryEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(parseEntry(o))
            }
            list
        }.getOrDefault(emptyList())
    }

    fun clear(ctx: Context) {
        runCatching {
            ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
        }
    }

    private fun entryJson(e: HistoryEntry, posterOverride: String = ""): JSONObject {
        val it = if (posterOverride.isNotEmpty()) {
            e.item.copy(
                pic = posterOverride,
                picRef = if (posterOverride.contains("doubanio.com")) "https://movie.douban.com/" else e.item.picRef
            )
        } else e.item
        return JSONObject()
            .put("id", it.id).put("title", it.title).put("original", it.original)
            .put("year", it.year).put("genre", it.genre).put("type", it.type)
            .put("rating", it.rating).put("remarks", it.remarks)
            .put("pic", it.pic).put("picRef", it.picRef).put("desc", it.desc)
            .put("siteKey", it.siteKey).put("siteName", it.siteName)
            .put("source", it.source).put("siteKind", it.siteKind)
            .put("base", it.base).put("vodId", it.vodId)
            .put("epLabel", e.epLabel).put("lineLabel", e.lineLabel).put("ts", e.ts)
            .put("posMs", e.posMs).put("durMs", e.durMs)
    }

    private fun parseEntry(o: JSONObject): HistoryEntry {
        val item = TvItem(
            id = o.optString("id"), title = o.optString("title"), original = o.optString("original"),
            year = o.optString("year"), genre = o.optString("genre"), type = o.optString("type"),
            rating = o.optString("rating"), remarks = o.optString("remarks"),
            pic = o.optString("pic"), picRef = o.optString("picRef"), desc = o.optString("desc"),
            siteKey = o.optString("siteKey"), siteName = o.optString("siteName"),
            source = o.optString("source"), siteKind = o.optString("siteKind"),
            base = o.optString("base"), vodId = o.optString("vodId")
        )
        return HistoryEntry(
            item, o.optString("epLabel"), o.optString("lineLabel"), o.optLong("ts"),
            o.optLong("posMs"), o.optLong("durMs")
        )
    }
}

private fun historyTime(ts: Long): String {
    if (ts <= 0L) return ""
    val diff = System.currentTimeMillis() - ts
    val m = diff / 60000L
    return when {
        m < 1 -> "刚刚"
        m < 60 -> "${m} 分钟前"
        m < 60 * 24 -> "${m / 60} 小时前"
        m < 60 * 24 * 7 -> "${m / (60 * 24)} 天前"
        else -> {
            val cal = java.util.Calendar.getInstance().apply { timeInMillis = ts }
            "${cal.get(java.util.Calendar.MONTH) + 1}月${cal.get(java.util.Calendar.DAY_OF_MONTH)}日"
        }
    }
}

/** 历史播放页：3 列海报墙 + 顶部「历史播放 / 清空」标题行 */
@Composable
internal fun HistoryScreen(
    entries: List<HistoryEntry>,
    gridState: LazyGridState,
    topInset: Dp = 0.dp,
    onOpen: (TvItem) -> Unit,
    onClear: () -> Unit
) {
    if (entries.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(72.dp).glass(CircleShape, CardFill, elevation = 4.dp),
                    contentAlignment = Alignment.Center
                ) { PhoneIcon("history", 32.dp, InkFaint) }
                Spacer(Modifier.height(16.dp))
                Text("还没有播放记录", fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                Spacer(Modifier.height(6.dp))
                Text("播放过的影片会出现在这里", fontSize = 12.5.sp, color = InkFaint)
            }
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topInset + 78.dp, bottom = 124.dp),
        horizontalArrangement = Arrangement.spacedBy(13.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                Text("共 ${entries.size} 条", fontSize = 12.sp, color = InkFaint, modifier = Modifier.padding(end = 10.dp))
                Row(
                    modifier = Modifier.heightIn(min = 32.dp).glass(RoundedCornerShape(16.dp), CardFill, elevation = 2.dp)
                        .clickable(onClick = onClear).padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PhoneIcon("trash", 13.dp, InkDim)
                    Spacer(Modifier.width(4.dp))
                    Text("清空", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = InkDim)
                }
            }
        }
        itemsIndexed(entries, key = { _, e -> (e.item.id.ifEmpty { e.item.title }) + "@" + e.ts }) { _, e ->
            HistoryCard(e, onOpen = { onOpen(e.item) })
        }
    }
}

private fun fmtClock(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val total = ms / 1000L
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val sec = total % 60L
    return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, sec)
    else String.format(java.util.Locale.US, "%02d:%02d", m, sec)
}

@Composable
private fun HistoryCard(e: HistoryEntry, onOpen: () -> Unit) {
    val s = e.item
    val sub = remember(e.epLabel, s.type, e.ts) {
        val ep = e.epLabel.removePrefix("看到").trim().ifEmpty { s.type }
        listOf(ep, historyTime(e.ts)).filter { it.isNotBlank() }.joinToString(" · ")
    }
    val ratio = remember(e.posMs, e.durMs) {
        if (e.durMs > 0L) (e.posMs.toFloat() / e.durMs.toFloat()).coerceIn(0f, 1f) else 0f
    }
    // 与首页海报墙同款卡片（海报 2:3 圆角 18 + 标题 + 灰字），卡片底部改为上次播放进度
    Column(modifier = Modifier.clickable(onClick = onOpen)) {
        Box {
            WebPoster(
                url = s.pic,
                referer = s.picRef,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .shadow(10.dp, RoundedCornerShape(18.dp), clip = false, ambientColor = Color(0x50181C24), spotColor = Color(0x50181C24)),
                radius = 18.dp,
                maxWidth = 380
            )
            Box(Modifier.matchParentSize().clip(RoundedCornerShape(18.dp)).background(Color(0x1F000000)))
            Box(
                Modifier.align(Alignment.BottomEnd).padding(7.dp).size(26.dp)
                    .background(Color(0xB30C0D10), CircleShape),
                contentAlignment = Alignment.Center
            ) { PhoneIcon("play", 12.dp, Color.White) }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            s.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis, lineHeight = 17.sp
        )
        Spacer(Modifier.height(3.dp))
        Text(
            sub, fontSize = 10.5.sp, color = InkFaint,
            maxLines = 1, overflow = TextOverflow.Ellipsis, lineHeight = 14.sp
        )
        Spacer(Modifier.height(6.dp))
        /* 卡片底部：上次播放进度条 + 已看时长 / 总时长 */
        Box(
            Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp))
                .background(if (phoneDark) Color(0x33FFFFFF) else Color(0x1F0C0D10))
        ) {
            if (ratio > 0f) {
                Box(
                    Modifier.fillMaxWidth(ratio).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Ink)
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            if (e.posMs > 0L) "已看 ${fmtClock(e.posMs)}" + (if (e.durMs > 0L) " / ${fmtClock(e.durMs)}" else "")
            else "上次播放",
            fontSize = 10.sp, color = InkFaint, maxLines = 1, overflow = TextOverflow.Ellipsis, lineHeight = 13.sp
        )
    }
}

/**
 * 右下角「继续播放」悬浮卡（C 款）：
 * 和主页卡片墙同款 2:3 海报卡（缩小到 128×192、圆角 20），卡内底部嵌一条液态玻璃条
 * （左「继续播放」黑字 + 右黑色圆播放钮），右上角半透明黑圆底 + 白色环形进度 + 数字 8。
 * remain: 1f → 0f 的剩余时间比例（8 秒倒计时），由外层按帧驱动；到 0 自动收起。
 */
@Composable
internal fun ResumeCard(entry: HistoryEntry, remain: Float, onClick: () -> Unit) {
    val s = entry.item
    val frac = remain.coerceIn(0f, 1f)
    Box(
        Modifier
            .size(width = 128.dp, height = 192.dp)
            .shadow(16.dp, RoundedCornerShape(20.dp), clip = false, ambientColor = Color(0x50181C24), spotColor = Color(0x50181C24))
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
    ) {
        WebPoster(
            url = s.pic,
            referer = s.picRef,
            modifier = Modifier.matchParentSize(),
            radius = 20.dp,
            maxWidth = 380
        )
        // 底部压暗（对应设计稿 shade.soft：高 46%，让玻璃条和海报自然衔接）
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(96.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0x660A0B0E), Color(0xC20A0B0E))
                    )
                )
        )
        // 右上角倒计时：半透明黑圆底 + 白色环形进度 + 数字
        Box(
            Modifier.align(Alignment.TopEnd).padding(8.dp).size(30.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.matchParentSize()) {
                val r = size.minDimension / 2f - 2.8.dp.toPx()
                val stroke = 2.25.dp.toPx()
                drawCircle(Color(0x9E0C0D10), radius = size.minDimension / 2f - 0.8.dp.toPx())
                drawCircle(Color(0x47FFFFFF), radius = r, style = Stroke(stroke))
                if (frac > 0f) {
                    drawArc(
                        color = Color.White,
                        startAngle = -90f,
                        sweepAngle = 360f * frac,
                        useCenter = false,
                        topLeft = Offset(center.x - r, center.y - r),
                        size = Size(r * 2f, r * 2f),
                        style = Stroke(stroke, cap = StrokeCap.Round)
                    )
                }
            }
            Text(
                ceil(frac * 8f).coerceIn(1f, 8f).toInt().toString(),
                color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 12.sp
            )
        }
        // 卡内底部液态玻璃条：左「继续播放」+ 右黑色圆形播放键
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(7.dp)
                .fillMaxWidth()
                .height(40.dp)
                .glass(RoundedCornerShape(15.dp), Color(0xE0FFFFFF), elevation = 6.dp)
                .padding(start = 11.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("继续播放", color = Color(0xFF0C0D10), fontSize = 12.5.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(28.dp).background(Color(0xFF0C0D10), CircleShape),
                contentAlignment = Alignment.Center
            ) { PhoneIcon("play", 13.dp, Color.White) }
        }
    }
}
