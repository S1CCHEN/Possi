package com.possi.tvbox.ui

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/* ==========================================================================
   离线演示片库
   --------------------------------------------------------------------------
   数据来自 web/js/data.js 的 window.POLARIS，构建前用无头浏览器导出成
   assets/native/library.json（保持和网页版同一份内容，截图才能对得上）。
   接上源仓库以后，这里会由数据层替换成远端结果，结构保持不变。
   ========================================================================== */

data class LibItem(
    val id: String,
    val title: String,
    val original: String,
    val year: String,
    val genre: String,
    val type: String,
    val rating: Double,
    val remarks: String?,
    val colors: List<String>
)

data class LibRail(val title: String, val items: List<LibItem>)

data class HeroSlide(
    val id: String,
    val title: String,
    val sub: String,
    val backdrop: String,
    val logo: String,
    val year: String,
    val genre: String,
    val duration: String,
    val rating: String,
    val desc: String
)

class Library(
    val heroSlides: List<HeroSlide>,
    val rows: List<LibRail>
) {
    companion object {
        fun load(ctx: Context): Library {
            val text = ctx.assets.open("native/library.json").bufferedReader().use { it.readText() }
            val root = JSONObject(text)

            val slides = mutableListOf<HeroSlide>()
            val slideArr = root.optJSONArray("heroSlides") ?: JSONArray()
            for (i in 0 until slideArr.length()) {
                val o = slideArr.optJSONObject(i) ?: continue
                slides.add(
                    HeroSlide(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        sub = o.optString("sub"),
                        backdrop = o.optString("backdrop"),
                        logo = o.optString("logo"),
                        year = o.optString("year"),
                        genre = o.optString("genre"),
                        duration = o.optString("duration"),
                        rating = o.optString("rating"),
                        desc = o.optString("desc")
                    )
                )
            }

            val rows = mutableListOf<LibRail>()
            val rowArr = root.optJSONArray("rows") ?: JSONArray()
            for (i in 0 until rowArr.length()) {
                val o = rowArr.optJSONObject(i) ?: continue
                rows.add(LibRail(o.optString("title"), parseItems(o.optJSONArray("items"))))
            }
            return Library(slides, rows)
        }

        fun parseItems(arr: JSONArray?): List<LibItem> {
            if (arr == null) return emptyList()
            val out = mutableListOf<LibItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val colors = mutableListOf<String>()
                val c = o.optJSONArray("colors")
                if (c != null) {
                    for (k in 0 until c.length()) colors.add(c.optString(k))
                }
                out.add(
                    LibItem(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        original = o.optString("original"),
                        year = o.optString("year"),
                        genre = o.optString("genre"),
                        type = o.optString("type"),
                        rating = o.optDouble("rating", 0.0),
                        remarks = o.optString("remarks").takeIf { it.isNotEmpty() },
                        colors = colors
                    )
                )
            }
            return out
        }
    }
}
