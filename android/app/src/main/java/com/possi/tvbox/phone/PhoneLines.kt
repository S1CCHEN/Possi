package com.possi.tvbox.phone

import com.possi.tvbox.NetdiskBrands
import com.possi.tvbox.ui.TvLine

/**
 * 手机版播放线路的两条统一规则：
 *  1) 谐音来源名映射真实网盘：优汐→UC、夸父→夸克、阿狸→阿里、嘟嘟→百度 …… 显示真实名称前两个字；
 *  2) 只保留原质量线路，蜘蛛带「智 / 智能」字样的转码线路不展示。
 */
internal object PhoneLines {

    fun brand(from: String): NetdiskBrands.Brand? = NetdiskBrands.match(from)

    /** 线路显示名：真实网盘名前两个字（UC / 夸克 / 阿里 / 百度 …），认不出时退回原名前两字 */
    fun displayName(from: String, idx: Int = 0): String {
        val f = from.trim()
        brand(f)?.let { return it.name }
        return f.take(2).ifEmpty { "L${idx + 1}" }
    }

    fun iconKey(from: String): String? = brand(from)?.key

    fun isSmartQuality(from: String): Boolean {
        val f = from.trim()
        return f.contains("智") || f.contains("智能")
    }

    /** 过滤掉智能质量线路；若整份数据全是智能线路（极端情况），保留原列表避免详情变空 */
    fun filterLines(lines: List<TvLine>): List<TvLine> {
        if (lines.isEmpty()) return lines
        val kept = lines.filter { ln ->
            val label = ln.from.ifEmpty { ln.eps.firstOrNull()?.from.orEmpty() }
            !isSmartQuality(label)
        }
        return if (kept.isNotEmpty()) kept else lines
    }
}

/**
 * 网盘扫码确认后常常是「离开 Possi 去网盘 App 点确认，再返回」：
 * 播放地址回来时 Activity 还在后台，这时直接 startActivity 会被 Android 拦掉。
 * 先把起播动作挂起，等 PhoneActivity.onResume 回到前台再执行。
 */
internal object PhonePendingPlay {
    @Volatile
    private var action: (() -> Unit)? = null

    fun set(block: () -> Unit) { action = block }

    fun clear() { action = null }

    fun flush() {
        val f = action
        action = null
        if (f != null) runCatching { f() }
    }
}