package com.possi.tvbox.phone

import android.content.Context
import com.possi.tvbox.ui.TvItem
import com.possi.tvbox.ui.parseItems
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 首页海报墙磁盘缓存：冷启动先把上次的首页秒出来（配合 NetImages 的磁盘海报缓存，一进 App 就有海报墙），
 * 引擎的网络结果回来后再无感替换。以前每次冷启动都要等 WebView 初始化 + 源站首屏接口（1~3 秒骨架屏）。
 */
object PhoneHomeCache {
    private const val FILE = "phone_home_cache.json"
    private const val MAX_AGE_MS = 24L * 3600_000L

    data class Data(
        val siteName: String,
        val cats: List<HomeCat>,
        val items: List<TvItem>
    )

    private fun file(ctx: Context) = File(ctx.cacheDir, FILE)

    fun save(ctx: Context, siteName: String, cats: List<HomeCat>, items: List<TvItem>) {
        runCatching {
            val root = JSONObject()
            root.put("ts", System.currentTimeMillis())
            root.put("siteName", siteName)
            val ca = JSONArray()
            cats.forEach { ca.put(JSONObject().put("id", it.id).put("name", it.name)) }
            root.put("cats", ca)
            val ia = JSONArray()
            items.forEach { it ->
                ia.put(JSONObject().apply {
                    put("id", it.id); put("title", it.title); put("original", it.original)
                    put("year", it.year); put("genre", it.genre); put("type", it.type)
                    put("rating", it.rating); put("remarks", it.remarks)
                    put("pic", it.pic); put("picRef", it.picRef); put("desc", it.desc)
                    put("siteKey", it.siteKey); put("siteName", it.siteName)
                    put("source", it.source); put("siteKind", it.siteKind)
                    put("base", it.base); put("vodId", it.vodId)
                })
            }
            root.put("items", ia)
            val f = file(ctx)
            val tmp = File(f.absolutePath + ".tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(f)) {
                f.writeText(root.toString())
                tmp.delete()
            }
        }
    }

    fun load(ctx: Context): Data? {
        return runCatching {
            val f = file(ctx)
            if (!f.exists() || f.length() <= 0L || f.length() > 2_000_000L) return null
            val root = JSONObject(f.readText())
            if (System.currentTimeMillis() - root.optLong("ts") > MAX_AGE_MS) return null
            val cats = ArrayList<HomeCat>()
            root.optJSONArray("cats")?.let { a ->
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    val name = o.optString("name")
                    if (name.isNotEmpty()) cats.add(HomeCat(o.optString("id"), name))
                }
            }
            val items = parseItems(root.optJSONArray("items"))
            if (items.isEmpty()) return null
            Data(root.optString("siteName"), cats, items)
        }.getOrNull()
    }
}