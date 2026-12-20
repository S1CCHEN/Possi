package com.possi.tvbox.phone

import com.possi.tvbox.ui.TvLine
import java.util.Locale
import kotlin.math.roundToInt

/* ============================================================
 * 剧集 / 版本解析（详情页、全部剧集页、播放器选集共用）
 *
 * 三种形态：
 *  1) SERIES   —— 一集一个文件（S01E001 / E180 / 第12集 / 219.4K.mp4 …）：
 *                 每个文件解析出真实集号 + 体积，缺集标灰，特别篇（PV / 总集篇）单独归类。
 *  2) VERSIONS —— 同一部电影的多个制式文件（1080P / 4K HDR / 4K 蓝光 / 4K REMUX…）：
 *                 每个文件解析成一张「版本票根」（清晰度 + 规格 + 体积）。
 *  3) SINGLE   —— 只有一个文件：直接播，副标题顺带展示清晰度/体积。
 * ============================================================ */

internal data class EpSlot(
    val num: Int,        // 真实集号
    val epsIdx: Int,     // 在 TvLine.eps 里的下标（播放器 / startPlay 用它）
    val sizeMb: Int?,    // 文件体积（MB）
    val name: String     // 原始文件名
)

internal data class EpExtra(
    val epsIdx: Int,
    val name: String,
    val sizeMb: Int?
)

internal data class VersionInfo(
    val title: String,      // 1080P / 4K HDR / 4K 蓝光 / 4K REMUX / 正片
    val tag: String,        // WEB-DL / UHD 蓝光 / 蓝光原盘 / 中英字幕 …
    val specs: String,      // 杜比视界 · Atmos · H.265
    val sizeText: String    // 19.46 GB
)

internal enum class LineKind { SERIES, VERSIONS, SINGLE }

/** 集号解析结果：num = 集号；prefix = 集号之前的文件名前缀（归一化后用来给「混着多个发布组」的线路分组） */
internal data class EpParse(val num: Int, val prefix: String)

internal data class LineAnalysis(
    val kind: LineKind,
    val slots: List<EpSlot>,       // SERIES：按集号升序；其它为空
    val extras: List<EpExtra>,     // SERIES：解析不出集号的特别篇
    val minNum: Int,
    val maxNum: Int,
    val missing: List<Int>,        // minNum..maxNum 之间缺的集号
    val quality: String,           // 整个版本的主导清晰度：4K / 1080P / ""
    val sizeMinMb: Int?,
    val sizeMaxMb: Int?,
    val dupIgnored: Int            // 同集号重复文件被合并掉的数量（保留体积较大的那个）
) {
    val isSeries: Boolean get() = kind == LineKind.SERIES
    val isVersions: Boolean get() = kind == LineKind.VERSIONS
    val numberedCount: Int get() = slots.size

    private val byIdx: Map<Int, EpSlot> by lazy { slots.associateBy { it.epsIdx } }

    /** 某个 eps 下标对应的真实集号；特别篇 / 单文件返回 null */
    fun numAt(epsIdx: Int): Int? = byIdx[epsIdx]?.num

    fun slotAt(epsIdx: Int): EpSlot? = byIdx[epsIdx]

    fun slotOfNum(num: Int): EpSlot? = slots.firstOrNull { it.num == num }

    /** 指定集号在当前版本里对应的 eps 下标（找不到返回 null） */
    fun epsIndexOfNum(num: Int): Int? = slotOfNum(num)?.epsIdx

    /** 剧集范围文案：第 180–219 集 / 全 219 集 */
    fun rangeText(): String =
        if (slots.isEmpty()) "" else if (minNum == 1) "全 $maxNum 集" else "第 $minNum–$maxNum 集"

    /** 缺集文案：缺 E216 / 缺 E21、E216 / 空 */
    fun missingText(): String {
        if (missing.isEmpty()) return ""
        return if (missing.size <= 3) "缺 " + missing.joinToString("、") { "E$it" }
        else "缺 ${missing.size} 集（首缺 E${missing.first()}）"
    }
}

internal object PhoneEpisodes {

    private val RE_SIZE = Regex("""\[\s*([0-9]+(?:\.[0-9]+)?)\s*([KMGT]i?B)\s*\]""", RegexOption.IGNORE_CASE)
    /* 文件名开头的 [969.01MB] / [5.35GB] 每集体积都不同，算「版本分组」时先剥掉 */
    private val RE_SIZE_PREFIX = Regex("""^(\s*\[\s*[0-9]+(?:\.[0-9]+)?\s*[KMGT]i?B\s*\])+\s*""", RegexOption.IGNORE_CASE)
    /* [41733E91] 这类 CRC / 哈希不是集号；不先去掉会被 E91 误认成第 91 集 */
    private val RE_HEX_TAG = Regex("""\[[0-9A-Fa-f]{6,12}\]""")
    private val RE_SXXE = Regex("""(?i)(?:^|[^A-Za-z])S\d{1,2}[\s._-]*E(\d{1,4})(?![0-9])""")
    private val RE_E = Regex("""(?i)(?:^|[^A-Za-z])EP?[\s._-]*(\d{1,4})(?![0-9])""")
    private val RE_CN = Regex("""第\s*0*(\d{1,4})\s*[集话話期]""")
    private val RE_CN_NUM = Regex("""第\s*([零〇一二两三四五六七八九十百]+)\s*[集话話期]""")
    /* 字幕组常见的 [45] / [01] / [03v2] 集号（只认 1~3 位纯数字，[1080P] / [2160P] / [x264] 不会命中） */
    private val RE_BRACKET = Regex("""\[0*(\d{1,3})(?:v\d+)?\]""", RegexOption.IGNORE_CASE)
    private val RE_PURE = Regex("""^(?:\[[^\]]+\]\s*)*0*(\d{1,4})\s*\.\s*(?:mp4|mkv|ts|m4v|avi|flv|mov|wmv|webm)\s*$""", RegexOption.IGNORE_CASE)
    /* "Show Name - 01 (CR 1920x1080 …)" / "… - 03 [1080P]" 这种短横线集号 */
    private val RE_DASH = Regex("""\s[-–—_]\s*0*(\d{1,3})(?:v\d+)?(?=\s*(?:[\[\(（]|$|\.(?:mp4|mkv|ts|m4v|avi|flv|mov|wmv|webm)\b))""", RegexOption.IGNORE_CASE)
    private val RE_NUM4K = Regex("""(?i)(?:^|[^0-9])(\d{1,4})[\s._-]*(?:4K|2160P)""")
    private val RE_MOVIE_TAG = Regex("""(?i)(?:^|[^a-z])(?:2160p|1080p|720p|bluray|blu-ray|bdrip|web-dl|webrip|remux|uhd|hdr|dovi|dv|hdrip)(?![a-z])""")

    /** [19.46GB] → 19.46 * 1024 ≈ 19927 MB */
    fun parseSizeMb(name: String): Int? {
        val m = RE_SIZE.find(name) ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        val unit = m.groupValues[2].uppercase(Locale.ROOT)
        val factor = when {
            unit.startsWith("T") -> 1024.0 * 1024.0
            unit.startsWith("G") -> 1024.0
            unit.startsWith("K") -> 1.0 / 1024.0
            else -> 1.0
        }
        val mb = v * factor
        return if (mb > 0) mb.roundToInt() else null
    }

    fun fmtSize(mb: Int?): String {
        if (mb == null || mb <= 0) return ""
        return if (mb >= 1024) String.format(Locale.US, "%.2f GB", mb / 1024.0)
        else "$mb MB"
    }

    fun fmtSizeRange(minMb: Int?, maxMb: Int?): String {
        if (minMb == null || maxMb == null) return ""
        return when {
            minMb == maxMb -> fmtSize(minMb)
            maxMb >= 1024 -> String.format(Locale.US, "%.1f–%.1f GB", minMb / 1024.0, maxMb / 1024.0)
            else -> "$minMb–$maxMb MB"
        }
    }

    private fun looksLikeMovie(name: String): Boolean = RE_MOVIE_TAG.containsMatchIn(name)

    private fun cnNumToInt(s: String): Int? {
        var total = 0
        var cur = 0
        for (ch in s) {
            when (ch) {
                '零', '〇' -> cur = 0
                '一' -> cur = 1
                '二', '两' -> cur = 2
                '三' -> cur = 3
                '四' -> cur = 4
                '五' -> cur = 5
                '六' -> cur = 6
                '七' -> cur = 7
                '八' -> cur = 8
                '九' -> cur = 9
                '十' -> { if (cur == 0) cur = 1; total += cur * 10; cur = 0 }
                '百' -> { if (cur == 0) cur = 1; total += cur * 100; cur = 0 }
                else -> return null
            }
        }
        return (total + cur).takeIf { it > 0 }
    }

    /** 集号前的前缀归一化：去开头体积、去空白/下划线/连字符差异，用于把同一发布组的文件归到一起 */
    private fun normPrefix(raw: String): String {
        val k = RE_SIZE_PREFIX.replace(raw, " ")
        return k.replace(Regex("""[\s._\-–—]+"""), " ").trim().lowercase(Locale.ROOT)
    }

    /**
     * 解析文件名里的集号，同时返回集号前缀。
     * 支持：S01E01 / E01 / EP01 / 第01集 / 第十二集 / [45] / [03v2] / 01.mp4 / 219.4K.mp4 / "剧名 - 01 (CR …)"。
     * 先剥掉 [41733E91] 这类哈希再匹配，避免被误当成第 91 集。
     */
    fun parseEp(name: String): EpParse? {
        val raw = name.trim()
        if (raw.isEmpty()) return null
        val s = RE_HEX_TAG.replace(raw, " ")
        fun ok(v: Int?, start: Int): EpParse? {
            val n = v ?: return null
            if (n !in 1..400) return null
            return EpParse(n, normPrefix(s.substring(0, start.coerceIn(0, s.length))))
        }
        RE_SXXE.find(s)?.let { return ok(it.groupValues[1].toIntOrNull(), it.range.first) }
        RE_CN.find(s)?.let { return ok(it.groupValues[1].toIntOrNull(), it.range.first) }
        RE_CN_NUM.find(s)?.let { return ok(cnNumToInt(it.groupValues[1]), it.range.first) }
        RE_BRACKET.find(s)?.let { return ok(it.groupValues[1].toIntOrNull(), it.range.first) }
        RE_PURE.find(s)?.let { return ok(it.groupValues[1].toIntOrNull(), it.range.first) }
        RE_DASH.find(s)?.let { return ok(it.groupValues[1].toIntOrNull(), it.range.first) }
        RE_E.find(s)?.let { return ok(it.groupValues[1].toIntOrNull(), it.range.first) }
        // 219.4K.mp4 / 201.4K.mp4 这类「集号.4K」裸文件名；带 2160p/BluRay 等电影标签的不算
        if (!looksLikeMovie(s)) {
            RE_NUM4K.find(s)?.let { return ok(it.groupValues[1].toIntOrNull(), it.range.first) }
        }
        return null
    }

    /** 从文件名解析真实集号（1..400），解析不到或像电影制式文件返回 null */
    fun parseEpNum(name: String): Int? = parseEp(name)?.num

    /** 文件名里没有清晰度时按单集体积估算（动漫 / 剧集单集）：≥600MB≈4K，≥250MB≈1080P，≥80MB≈720P */
    private fun qualityFromSize(avgMb: Int?): String = when {
        avgMb == null || avgMb <= 0 -> ""
        avgMb >= 600 -> "2160P"
        avgMb >= 250 -> "1080P"
        avgMb >= 80 -> "720P"
        else -> ""
    }

    /** 从一批文件名里投票出主导清晰度：4K / 1080P / "" */
    private fun majorityQuality(names: List<String>): String {
        var c2160 = 0; var c1080 = 0
        for (n in names) {
            val l = n.lowercase(Locale.ROOT)
            if (l.contains("2160p") || l.contains("4k") || l.contains("uhd")) c2160++
            else if (l.contains("1080p") || l.contains("1080")) c1080++
        }
        return when {
            c2160 == 0 && c1080 == 0 -> ""
            c2160 >= c1080 -> "2160P"
            else -> "1080P"
        }
    }

    fun analyze(line: TvLine): LineAnalysis {
        val eps = line.eps
        val sizes = eps.map { parseSizeMb(it.name) }
        val parses = eps.map { parseEp(it.name) }

        if (eps.size > 1) {
            /* 同一条线路里可能混着好几个发布组 / 版本的剧集（阿里盘线路尤其常见：4K 字幕组 + 1080P 字幕组 + 合集 45–55…）。
               按「集号前缀」分组，同组才算一套连续编号；取集数最多、清晰度最高、集号从 1 开始的那一组作为选集，
               其余文件归入 extras。这样不会把 1080P 的 1–11 和合集 45–55 混成 1–55 再冒出一堆「缺」。 */
            val groups = LinkedHashMap<String, MutableList<Int>>()
            for (i in eps.indices) {
                val p = parses[i] ?: continue
                groups.getOrPut(p.prefix) { mutableListOf() }.add(i)
            }
            var bestByNum: LinkedHashMap<Int, Int>? = null
            var bestDup = 0
            var bestScore = 0L
            var bestTotal = 0L
            var bestStartOne = false
            for (idxs in groups.values) {
                val byNum = LinkedHashMap<Int, Int>()
                var dup = 0
                var score = 0L
                for (i in idxs) {
                    val n = parses[i]!!.num
                    val old = byNum[n]
                    if (old == null) byNum[n] = i
                    else {
                        dup++
                        val ns = sizes[i] ?: -1
                        val os = sizes[old] ?: -1
                        if (ns > os) byNum[n] = i
                    }
                }
                if (byNum.size < 2) continue
                for (i in byNum.values) {
                    val l = eps[i].name.lowercase(Locale.ROOT)
                    if (l.contains("2160p") || l.contains("4k") || l.contains("uhd") || l.contains("3840x2160")) score += 2
                    else if (l.contains("1080p") || l.contains("1920x1080")) score += 1
                }
                val total = byNum.values.sumOf { (sizes[it] ?: 0).toLong() }
                val startOne = byNum.keys.min() == 1
                val cur = bestByNum
                val better = cur == null ||
                    byNum.size > cur.size ||
                    (byNum.size == cur.size && score > bestScore) ||
                    (byNum.size == cur.size && score == bestScore && startOne && !bestStartOne) ||
                    (byNum.size == cur.size && score == bestScore && startOne == bestStartOne && total > bestTotal)
                if (better) {
                    bestByNum = byNum; bestDup = dup; bestScore = score; bestTotal = total; bestStartOne = startOne
                }
            }
            val best = bestByNum
            if (best != null) {
                val chosen = best.values.toSet()
                val rawSlots = best.entries.sortedBy { it.key }.map { EpSlot(it.key, it.value, sizes[it.value], eps[it.value].name) }
                val minRaw = rawSlots.first().num
                val maxRaw = rawSlots.last().num
                /* 字幕组用全系列累计集号命名时（如「锻刀村篇」第一季度的第 45–55 集），选集按本季从第 1 集起展示；
                   只有连续无缺的整段才归一化，真有缺集的仍按原集号显示缺集 */
                val contiguousShift = minRaw > 1 && (maxRaw - minRaw + 1) == rawSlots.size
                val shift = if (contiguousShift) minRaw - 1 else 0
                val slots = if (shift == 0) rawSlots else rawSlots.map { EpSlot(it.num - shift, it.epsIdx, it.sizeMb, it.name) }
                val extras = eps.indices.filter { it !in chosen }.map { EpExtra(it, eps[it].name, sizes[it]) }
                val minN = slots.first().num
                val maxN = slots.last().num
                val missing = if (shift != 0) emptyList()
                    else if (maxN - minN in 0..6000) (minN..maxN).filter { it !in best } else emptyList()
                val sz = slots.mapNotNull { it.sizeMb }
                val nameQuality = majorityQuality(slots.map { eps[it.epsIdx].name })
                return LineAnalysis(
                    kind = LineKind.SERIES,
                    slots = slots,
                    extras = extras,
                    minNum = minN,
                    maxNum = maxN,
                    missing = missing,
                    quality = nameQuality.ifEmpty { qualityFromSize(if (sz.isEmpty()) null else sz.sum() / sz.size) },
                    sizeMinMb = sz.minOrNull(),
                    sizeMaxMb = sz.maxOrNull(),
                    dupIgnored = bestDup
                )
            }
        }

        val kind = if (eps.size > 1) LineKind.VERSIONS else LineKind.SINGLE
        val sz = sizes.filterNotNull()
        return LineAnalysis(
            kind = kind,
            slots = emptyList(),
            extras = emptyList(),
            minNum = 0,
            maxNum = 0,
            missing = emptyList(),
            quality = majorityQuality(eps.map { it.name }),
            sizeMinMb = sz.minOrNull(),
            sizeMaxMb = sz.maxOrNull(),
            dupIgnored = 0
        )
    }

    /** 电影单个文件 → 版本票根信息（清晰度大标 + 来源标 + 规格 + 体积） */
    fun versionInfo(name: String, sizeMb: Int? = parseSizeMb(name)): VersionInfo {
        val l = name.lowercase(Locale.ROOT)
        fun has(vararg ks: String) = ks.any { l.contains(it) }
        var is4k = has("2160p", "4k", "uhd")
        var is1080 = !is4k && has("1080p", "1080")
        /* 文件名没写清晰度时按整片体积估算：≥12GB≈4K，≥2GB≈1080P */
        if (!is4k && !is1080 && !has("720p")) {
            val mb = sizeMb ?: 0
            if (mb >= 12000) is4k = true else if (mb >= 2000) is1080 = true
        }
        val dv = Regex("""(?<![a-z])(?:dv|dovi)(?![a-z])""").containsMatchIn(l) || has("dolby vision", "杜比视界")
        val hdr = has("hdr10+", "hdr10", "hdr")
        val remux = has("remux")
        val bluray = has("bluray", "blu-ray", "蓝光", "bdrip")
        val web = has("web-dl", "webrip", "web.")
        val hevc = has("hevc", "h.265", "h265", "x265")
        val h264 = !hevc && has("h.264", "h264", "x264")
        val tenbit = has("10bit", "10-bit")
        val atmos = has("atmos")
        val truehd = has("truehd")
        val dts = has("dts-hd", "dts")
        val dd = has("ddp", "dd5", "dd+", "ac3", "eac3", "dd2.0")
        val sub = when {
            has("中英字幕", "中英双字", "中英字幕") -> "中英字幕"
            has("中字", "中文字幕", "简中", "繁中", "字幕") -> "中字"
            else -> ""
        }

        /* 清晰度行只写纯分辨率（2160P / 1080P / 720P），REMUX / 蓝光 / HDR 全部放到下面的规格行，避免长串被截断 */
        val title = when {
            is4k -> "2160P"
            is1080 -> "1080P"
            has("720p") -> "720P"
            remux -> "原盘"
            else -> "正片"
        }
        val tag = when {
            remux -> "蓝光原盘"
            bluray && is4k -> "UHD 蓝光"
            bluray -> "蓝光"
            web -> "WEB-DL"
            sub.isNotEmpty() -> sub
            else -> ""
        }
        val specs = mutableListOf<String>()
        if (dv) specs.add("杜比视界") else if (hdr) specs.add("HDR")
        if (atmos) specs.add("Atmos")
        if (truehd) specs.add("TrueHD")
        if (dts) specs.add("DTS-HD")
        if (specs.isEmpty() && dd) specs.add("DDP 5.1")
        if (hevc) specs.add("H.265") else if (h264) specs.add("H.264")
        if (tenbit) specs.add("10bit")
        if (specs.isEmpty() && sub.isNotEmpty() && tag != sub) specs.add(sub)
        return VersionInfo(
            title = title,
            tag = tag,
            specs = specs.take(4).joinToString(" · "),
            sizeText = fmtSize(sizeMb)
        )
    }

    /** 网盘名（线路 from + 下标）→ 「百度网盘」；认不出时返回 displayName */
    fun hostLabel(from: String, idx: Int): String {
        val d = PhoneLines.displayName(from, idx)
        return if (PhoneLines.brand(from) != null) "${d}网盘" else d
    }

    /** 简短体积（选集格子里的小字）：1.2G / 395M */
    fun fmtSizeShort(mb: Int?): String {
        if (mb == null || mb <= 0) return ""
        return if (mb >= 1024) String.format(Locale.US, "%.1fG", mb / 1024.0)
        else "${mb}M"
    }

    /** 版本票根里的线路名：谐音前缀换成真实网盘（嘟嘟无限2 → 百度无限2，夸父原1 → 夸克原1） */
    fun lineVersionName(from: String, idx: Int): String {
        val f = from.trim()
        val b = PhoneLines.brand(f)
        if (b != null) return b.name + f.drop(2)
        return f.ifEmpty { "线路 ${idx + 1}" }
    }

    /** 切版本/换线路后尽量停在同一个真实集号；没有就停最近的一集 */
    fun bestIndexForNum(a: LineAnalysis, num: Int?): Int {
        if (!a.isSeries || num == null) return 0
        a.slotOfNum(num)?.let { return it.epsIdx }
        return (a.slots.minByOrNull { kotlin.math.abs(it.num - num) } ?: return 0).epsIdx
    }

    /** 剧集版本票根的副标题：百度无限2 · 全 219 集 / 夸克原1 · 第 180–219 集 */
    fun seriesTicketSub(from: String, idx: Int, a: LineAnalysis): String {
        val host = lineVersionName(from, idx)
        val range = a.rangeText()
        return if (range.isEmpty()) host else "$host · $range"
    }

    /** 票根脚注用的紧凑范围：0.4–2.3G / 395M–1.2G */
    fun fmtSizeRangeShort(minMb: Int?, maxMb: Int?): String {
        if (minMb == null || maxMb == null) return ""
        return when {
            minMb == maxMb -> fmtSizeShort(minMb)
            maxMb >= 1024 -> String.format(Locale.US, "%.1f–%.1fG", minMb / 1024.0, maxMb / 1024.0)
            else -> "${minMb}–${maxMb}M"
        }
    }

    /** 剧集版本票根的脚注：只留体积范围（0.4–2.3G/集），不再写缺多少集 / 共多少集 */
    fun seriesTicketFoot(a: LineAnalysis): String {
        val sr = fmtSizeRangeShort(a.sizeMinMb, a.sizeMaxMb)
        return if (sr.isNotEmpty()) "$sr/集" else ""
    }
}