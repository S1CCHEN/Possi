package com.possi.tvbox.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.possi.tvbox.NetImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/* ==========================================================================
   数据引擎回传的 DTO
   --------------------------------------------------------------------------
   字段名和 web/js/native-engine.js 里 dto() 对齐；这里只做解析，不放业务逻辑。
   ========================================================================== */

data class TvItem(
    val id: String = "",
    val title: String = "",
    val original: String = "",
    val year: String = "",
    val genre: String = "",
    val type: String = "",
    val rating: String = "",
    val remarks: String = "",
    val pic: String = "",
    val picRef: String = "",
    val desc: String = "",
    val siteKey: String = "",
    val siteName: String = "",
    val source: String = "",
    val siteKind: String = "",
    val base: String = "",
    val vodId: String = "",
    val colors: List<String> = emptyList()
)

data class TvRail(val title: String, val items: List<TvItem>, val site: Boolean = false)

data class TvEp(
    val name: String,
    val url: String,
    val header: String,
    val from: String,
    val direct: Boolean
)

data class TvLine(val from: String, val eps: List<TvEp>)

data class TvDetail(
    val item: TvItem,
    val actors: String,
    val director: String,
    val area: String,
    val duration: String,
    val lines: List<TvLine>
) {
    fun line(idx: Int): TvLine? = lines.getOrNull(idx) ?: lines.firstOrNull()
}

fun JSONObject.tvItem(): TvItem = TvItem(
    id = optString("id"),
    title = optString("title"),
    original = optString("original"),
    year = optString("year"),
    genre = optString("genre"),
    type = optString("type"),
    rating = optString("rating"),
    remarks = optString("remarks"),
    pic = optString("pic"),
    picRef = optString("picRef"),
    desc = optString("desc"),
    siteKey = optString("siteKey"),
    siteName = optString("siteName"),
    source = optString("source"),
    siteKind = optString("siteKind"),
    base = optString("base"),
    vodId = optString("vodId"),
    colors = optJSONArray("colors")?.let { a ->
        (0 until a.length()).map { a.optString(it) }
    } ?: emptyList()
)

fun parseItems(arr: JSONArray?): List<TvItem> {
    if (arr == null) return emptyList()
    val out = mutableListOf<TvItem>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val it = o.tvItem()
        if (it.title.isNotEmpty()) out.add(it)
    }
    return out
}

fun parseRails(arr: JSONArray?): List<TvRail> {
    if (arr == null) return emptyList()
    val out = mutableListOf<TvRail>()
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val items = parseItems(o.optJSONArray("items"))
        if (items.isNotEmpty()) {
            out.add(TvRail(o.optString("title"), items, o.optBoolean("site", false)))
        }
    }
    return out
}

fun parseDetail(o: JSONObject): TvDetail {
    val item = o.tvItem()
    val lines = mutableListOf<TvLine>()
    val arr = o.optJSONArray("lines")
    if (arr != null) {
        for (i in 0 until arr.length()) {
            val l = arr.optJSONObject(i) ?: continue
            val eps = mutableListOf<TvEp>()
            val ea = l.optJSONArray("eps")
            if (ea != null) {
                for (k in 0 until ea.length()) {
                    val e = ea.optJSONObject(k) ?: continue
                    eps.add(
                        TvEp(
                            name = e.optString("name"),
                            url = e.optString("url"),
                            header = e.optString("header"),
                            from = e.optString("from"),
                            direct = e.optBoolean("direct")
                        )
                    )
                }
            }
            if (eps.isNotEmpty()) lines.add(TvLine(l.optString("from"), eps))
        }
    }
    return TvDetail(
        item = item,
        actors = o.optString("actors"),
        director = o.optString("director"),
        area = o.optString("area"),
        duration = o.optString("duration"),
        lines = lines
    )
}

/** 网络海报：带 Referer 抓字节、按目标宽度降采样，结果进 NetImages 的 LRU */
@Composable
fun remoteArt(url: String, referer: String, maxWidth: Int): ImageBitmap? {
    var bmp by remember(url, referer, maxWidth) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url, referer, maxWidth) {
        if (url.isEmpty()) {
            bmp = null
            return@LaunchedEffect
        }
        val b = withContext(Dispatchers.IO) { NetImages.load(url, referer, maxWidth)?.asImageBitmap() }
        bmp = b
    }
    return bmp
}
