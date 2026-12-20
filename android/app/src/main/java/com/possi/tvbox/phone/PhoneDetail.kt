@file:OptIn(ExperimentalLayoutApi::class)

package com.possi.tvbox.phone

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/* =====================================================================
   详情页 · 定稿 C「全幅海报」
   上半屏整幅海报 + 暗场白字；下方 34 圆角浅色面板；滚动后顶栏变浅色磨砂
   底部浮岛（上滑后出现）：左 52 圆钮（选集）｜中黑胶囊 52（立即播放 / 继续播放·第 N 集）｜右 52 圆钮（收藏）
   线路用 46 圆形玻璃 + 真实网盘图标（夸克/百度/UC/迅雷/阿里/天翼/123/115），不显示网盘文字
   ===================================================================== */

private fun pad2(n: Int): String = if (n < 10) "0$n" else "$n"

@Composable
internal fun DetailScreen(
    show: Show,
    onBack: () -> Unit,
    onPlay: (Show, Int) -> Unit,
    onOpenShow: (Show) -> Unit,
    onToast: (String) -> Unit
) {
    val scroll = rememberScrollState()
    val haze = rememberHazeState()
    val density = LocalDensity.current
    val screenW = LocalConfiguration.current.screenWidthDp
    val headerPx = with(density) { (screenW.dp / 0.70f).toPx() }
    val scrolled by remember { derivedStateOf { scroll.value > (headerPx * 0.52f).toInt() } }

    var ep by remember(show.id) { mutableIntStateOf(if (show.eps > 0) minOf(8, show.eps) else 0) }
    var lineIdx by remember(show.id) { mutableIntStateOf(0) }
    var optIdx by remember(show.id) { mutableIntStateOf(0) }
    var fav by remember(show.id) { mutableStateOf(false) }
    var follow by remember(show.id) { mutableStateOf(false) }
    var expanded by remember(show.id) { mutableStateOf(false) }
    var gridOpen by remember { mutableStateOf(false) }
    var actionsOpen by remember { mutableStateOf(false) }
    val lines = remember(show.id) { PhoneData.lines(show) }
    val line = lines[lineIdx.coerceIn(0, lines.lastIndex)]
    val similar = remember(show.id) { PhoneData.SHOWS.filter { it.id != show.id && it.type == show.type }.take(8) }

    // 系统返回 / 左右边缘侧滑返回：先关选集与更多面板，再退出详情回上一页（原来这里没接 BackHandler，
    // 系统返回会直接落到 Activity 默认行为把整个 App 退回桌面）
    BackHandler {
        when {
            gridOpen -> gridOpen = false
            actionsOpen -> actionsOpen = false
            else -> onBack()
        }
    }

    Box(Modifier.fillMaxSize().background(PhoneBg)) {
        // ---------------- 滚动内容（hazeSource：供顶栏胶囊 / 底部浮岛的真实毛玻璃取样） ----------------
        Column(
            modifier = Modifier
                .fillMaxSize()
                .glassSource(haze)
                .verticalScroll(scroll)
                .background(PhoneBg)
        ) {
            // ----- 1. 全幅海报 -----
            Box(Modifier.fillMaxWidth().aspectRatio(0.70f)) {
                Poster(show.poster, Modifier.fillMaxSize(), radius = 0.dp)
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to Color(0x40000000),
                            0.22f to Color.Transparent,
                            0.52f to Color(0x59000000),
                            0.80f to Color(0xCC000000),
                            1f to Color(0xF0000000)
                        )
                    )
                )
                Column(
                    modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, bottom = 52.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (show.tag.isNotEmpty()) {
                            Box(
                                modifier = Modifier.height(27.dp).glass(RoundedCornerShape(14.dp), Color(0x730C0D10), elevation = 0.dp)
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(show.tag, fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                            }
                        }
                        Box(
                            modifier = Modifier.height(27.dp).glass(RoundedCornerShape(14.dp), Color(0x40FFFFFF), elevation = 0.dp)
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(PhoneData.bestQuality(show), fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                        }
                        if (show.eps > 0) {
                            Box(
                                modifier = Modifier.height(27.dp).glass(RoundedCornerShape(14.dp), Color(0x40FFFFFF), elevation = 0.dp)
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("全 ${show.eps} 集", fontSize = 11.5.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        show.title, fontSize = 31.sp, fontWeight = FontWeight.ExtraBold, color = Color.White,
                        lineHeight = 37.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, letterSpacing = (-0.3).sp
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(show.en, fontSize = 13.5.sp, color = Color(0xB8FFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PhoneIcon("starFill", 14.dp, Color.White)
                        Spacer(Modifier.width(4.dp))
                        Text(String.format(java.util.Locale.US, "%.1f", show.rating), fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                        Text(" · ${show.year} · ${show.type} · ${show.genre}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xE6FFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            // ----- 2. 浅色面板（上移 30 叠住海报底部） -----
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(y = (-30).dp)
                    .clip(RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp))
                    .background(PhoneBg)
                    .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 130.dp)
            ) {
                // ----- 继续播放 / 立即播放 黑胶囊 -----
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(66.dp)
                        .clip(RoundedCornerShape(33.dp))
                        .background(Accent)
                        .clickable { onPlay(show, ep) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.size(48.dp).clip(CircleShape).background(OnAccent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) { PhoneIcon("play", 19.dp, OnAccent) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (show.eps > 0) "继续播放" else "立即播放",
                                fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = OnAccent, letterSpacing = 0.4.sp
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                if (show.eps > 0) "第 ${pad2(ep)} 集 · 看到 21:36 / 45:12" else "正片 · 4K 超清 · ${show.duration}",
                                fontSize = 12.sp, color = OnAccent.copy(alpha = 0.72f), maxLines = 1
                            )
                        }
                        PhoneIcon("chev", 18.dp, OnAccent.copy(alpha = 0.6f))
                        Spacer(Modifier.width(8.dp))
                    }
                    Box(
                        Modifier.align(Alignment.BottomStart).padding(start = 40.dp)
                            .fillMaxWidth(0.32f).height(2.dp).background(OnAccent.copy(alpha = 0.4f))
                    )
                }

                Spacer(Modifier.height(16.dp))

                // ----- 4 个圆钮：收藏 / 追剧(想看) / 缓存 / 分享 -----
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DetailAction(
                        icon = if (fav) "heartFill" else "heart", label = "收藏", active = fav,
                        onClick = { fav = !fav; onToast(if (fav) "已收藏《${show.title}》" else "已取消收藏") }
                    )
                    DetailAction(
                        icon = if (show.eps > 0) "bell" else (if (follow) "bookmarkFill" else "bookmark"),
                        label = if (show.eps > 0) "追剧" else "想看", active = follow,
                        onClick = { follow = !follow; onToast(if (follow) (if (show.eps > 0) "已加入追剧" else "已加入想看") else "已取消") }
                    )
                    DetailAction(
                        icon = "download", label = "缓存", active = false,
                        onClick = { onToast("已加入缓存队列 · 演示") }
                    )
                    DetailAction(
                        icon = "share", label = "分享", active = false,
                        onClick = { onToast("已复制《${show.title}》分享链接") }
                    )
                }

                Spacer(Modifier.height(16.dp))

                // ----- 玻璃卡 1：选集 / 播放选项 + 播放线路 -----
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .glass(RoundedCornerShape(30.dp), CardFill, elevation = 10.dp)
                        .padding(16.dp)
                ) {
                    if (show.eps > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("选集", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                            Spacer(Modifier.width(8.dp))
                            Text("全 ${show.eps} 集 · 更新至 ${show.eps} 集", fontSize = 12.5.sp, color = InkFaint, modifier = Modifier.weight(1f), maxLines = 1)
                            Row(
                                modifier = Modifier.height(36.dp).glass(RoundedCornerShape(18.dp), CardFillStrong, elevation = 4.dp)
                                    .clickable { gridOpen = true }.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("全部", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ink)
                                Spacer(Modifier.width(5.dp))
                                PhoneIcon("grid", 14.dp, Ink)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        val from = (ep - 2).coerceAtLeast(1)
                        val to = (from + 8).coerceAtMost(show.eps)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (n in from..to) {
                                EpTile(n, current = n == ep, watched = n < ep) {
                                    ep = n
                                    onToast("切换到第 $n 集")
                                }
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("播放选项", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                            Spacer(Modifier.width(8.dp))
                            Text(if (optIdx == 0) "4K 超清" else if (optIdx == 1) "1080P" else "预告片", fontSize = 12.5.sp, color = InkFaint)
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OptionChip("正片", "4K 超清", optIdx == 0) { optIdx = 0; onToast("已选择 正片 · 4K 超清") }
                            OptionChip("正片", "1080P", optIdx == 1) { optIdx = 1; onToast("已选择 正片 · 1080P") }
                            OptionChip("预告片", "02:15", optIdx == 2) { optIdx = 2; onToast("已选择 预告片") }
                        }
                        Spacer(Modifier.height(14.dp))
                    }

                    Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
                    Spacer(Modifier.height(14.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("播放线路", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                        Spacer(Modifier.width(10.dp))
                        NetdiskBadge(line.key, 26.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("${line.ms} ms", fontSize = 12.5.sp, color = InkFaint)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        lines.forEachIndexed { i, l ->
                            val sel = i == lineIdx
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .background(if (sel) Ink else CardFillStrong)
                                    .then(if (sel) Modifier else Modifier.border(1.dp, Color(0xE6FFFFFF), CircleShape))
                                    .clickable {
                                        lineIdx = i
                                        onToast("已切换到 ${l.name} · ${l.ms} ms")
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                NetdiskBadge(l.key, 32.dp)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // ----- 玻璃卡 2：简介 + 资料 + 演职员 + 相似推荐 -----
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .glass(RoundedCornerShape(30.dp), CardFill, elevation = 10.dp)
                        .padding(16.dp)
                ) {
                    Text("简介", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        show.desc + " " + show.desc,
                        fontSize = 14.sp, color = InkDim, lineHeight = 24.sp,
                        maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { expanded = !expanded }.padding(vertical = 4.dp)
                    ) {
                        Text(if (expanded) "收起" else "展开全部", fontSize = 13.5.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                        Spacer(Modifier.width(3.dp))
                        PhoneIcon("chevDown", 15.dp, Ink, stroke = 2.1f)
                    }
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
                    Spacer(Modifier.height(12.dp))
                    InfoRow("导演", show.director)
                    InfoRow("编剧", show.writer)
                    InfoRow("主演", show.cast.joinToString(" / "))
                    InfoRow("地区", show.region)
                    InfoRow("语言", show.lang)
                    InfoRow("上映", "${show.year}")
                    InfoRow("片长", show.duration)
                    Spacer(Modifier.height(14.dp))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
                    Spacer(Modifier.height(14.dp))
                    Text("演职员", fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        (listOf(show.director) + show.cast).take(6).forEachIndexed { i, name ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(56.dp)) {
                                Box(
                                    modifier = Modifier.size(46.dp).clip(CircleShape)
                                        .background(if (i == 0) Ink else CardFillStrong),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        name.take(1), fontSize = 16.sp, fontWeight = FontWeight.ExtraBold,
                                        color = if (i == 0) Color.White else Ink
                                    )
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    if (i == 0) "导演 $name" else name, fontSize = 11.sp, color = InkDim,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("相似推荐", fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        similar.forEach { s ->
                            Column(
                                modifier = Modifier.width(104.dp).clip(RoundedCornerShape(16.dp)).clickable { onOpenShow(s) }
                            ) {
                                Poster(
                                    s.poster,
                                    Modifier.fillMaxWidth().aspectRatio(2f / 3f)
                                        .shadow(8.dp, RoundedCornerShape(16.dp), clip = false, ambientColor = Color(0x45181C24), spotColor = Color(0x45181C24)),
                                    radius = 16.dp
                                )
                                Spacer(Modifier.height(7.dp))
                                Text(s.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(s.year.toString(), fontSize = 10.5.sp, color = InkFaint)
                                    MetaSep()
                                    Text("★ ${String.format(java.util.Locale.US, "%.1f", s.rating)}", fontSize = 10.5.sp, color = InkFaint)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 状态栏：全透明沉浸式，滚动后内容直接穿过状态栏下方（不盖雾化带）

        // ---------------- 顶栏浮层 ----------------
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DetailCircleButton(icon = "back", scrolled = scrolled, haze = haze) { onBack() }
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(52.dp)
                    .then(if (scrolled) Modifier.glass(RoundedCornerShape(26.dp), CardFill, elevation = 10.dp, haze = haze) else Modifier)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (scrolled) {
                    Text(
                        show.title, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            DetailCircleButton(icon = "more", scrolled = scrolled, haze = haze) { actionsOpen = true }
        }

        // ---------------- 底部浮岛（上滑后出现） ----------------
        AnimatedVisibility(
            visible = scrolled && !gridOpen && !actionsOpen,
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 12.dp),
            enter = slideInVertically { it / 2 } + fadeIn(),
            exit = slideOutVertically { it / 2 } + fadeOut()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                GlassIconButton("list", 52.dp, 22.dp, haze = haze, onClick = {
                    if (show.eps > 0) gridOpen = true else onToast("单集影片 · 无可选集数")
                })
                Row(
                    modifier = Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(26.dp)).background(Accent)
                        .clickable { onPlay(show, ep) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    PhoneIcon("play", 16.dp, OnAccent)
                    Spacer(Modifier.width(9.dp))
                    Text(
                        if (show.eps > 0) "继续播放 · 第 ${pad2(ep)} 集" else "立即播放",
                        fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, color = OnAccent, letterSpacing = 0.5.sp
                    )
                }
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .then(if (fav) Modifier.clip(CircleShape).background(Accent) else Modifier.glass(CircleShape, CardFill, elevation = 12.dp, haze = haze))
                        .clickable { fav = !fav; onToast(if (fav) "已收藏《${show.title}》" else "已取消收藏") },
                    contentAlignment = Alignment.Center
                ) { PhoneIcon(if (fav) "heartFill" else "heart", 21.dp, if (fav) OnAccent else Ink) }
            }
        }

        // ---------------- 选集面板（30 集网格） ----------------
        if (gridOpen && show.eps > 0) {
            EpisodeGridSheet(
                total = show.eps, current = ep,
                onPick = { n -> ep = n; gridOpen = false; onToast("已选集第 $n 集，回到播放页继续") },
                onDismiss = { gridOpen = false }
            )
        }

        // ---------------- ⋯ Action Sheet ----------------
        if (actionsOpen) {
            ActionSheet(
                onPick = { label ->
                    actionsOpen = false
                    onToast(label)
                },
                onDismiss = { actionsOpen = false }
            )
        }
    }
}

@Composable
private fun DetailCircleButton(icon: String, scrolled: Boolean, haze: HazeState? = null, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(52.dp)
            .let { base ->
                if (scrolled) base.glass(CircleShape, CardFill, elevation = 10.dp, haze = haze)
                else base.clip(CircleShape).background(Color(0x590C0D10)).border(1.dp, Color(0x33FFFFFF), CircleShape)
            }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        PhoneIcon(icon, 22.dp, if (scrolled) Ink else Color.White, stroke = 2.0f)
    }
}

@Composable
private fun DetailAction(icon: String, label: String, active: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(72.dp)) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .then(if (active) Modifier.clip(CircleShape).background(Accent) else Modifier.glass(CircleShape, CardFill, elevation = 10.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) { PhoneIcon(icon, 21.dp, if (active) OnAccent else Ink) }
        Spacer(Modifier.height(8.dp))
        Text(label, fontSize = 12.sp, color = InkDim, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun EpTile(n: Int, current: Boolean, watched: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .width(54.dp)
            .height(54.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (current) Ink else InkFill)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                pad2(n), fontSize = 16.sp,
                fontWeight = if (current) FontWeight.ExtraBold else FontWeight.Bold,
                color = if (current) OnAccent else if (watched) InkDim else Ink
            )
            if (watched) {
                Spacer(Modifier.height(3.dp))
                Box(Modifier.size(4.dp).clip(CircleShape).background(InkDim))
            }
        }
    }
}

@Composable
private fun OptionChip(title: String, sub: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .height(46.dp)
            .then(
                if (selected) Modifier.clip(RoundedCornerShape(23.dp)).background(Accent)
                else Modifier.glass(RoundedCornerShape(23.dp), CardFillStrong, elevation = 4.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PhoneIcon("play", 14.dp, if (selected) OnAccent else Ink)
        Spacer(Modifier.width(8.dp))
        Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.ExtraBold, color = if (selected) OnAccent else Ink)
        Spacer(Modifier.width(6.dp))
        Text(sub, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = if (selected) Color(0xB3FFFFFF) else InkFaint)
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(label, fontSize = 13.sp, color = InkFaint, modifier = Modifier.width(60.dp))
        Text(value, fontSize = 13.5.sp, color = Ink, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
    }
}

/* ---------------- 选集网格面板（每 10 集分段 · 正序/倒序） ---------------- */

@Composable
private fun EpisodeGridSheet(total: Int, current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    var desc by remember { mutableStateOf(false) }
    val all: List<Int> = remember(total, desc) {
        val base = (1..total).toList()
        if (desc) base.reversed() else base
    }
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color(0x660C0D10)).clickable(onClick = onDismiss))
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .glass(RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp), Color(0xF5FFFFFF), elevation = 24.dp)
                .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 22.dp)
        ) {
            Box(Modifier.align(Alignment.CenterHorizontally).width(38.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x290C0D10)))
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("选集", fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, color = Ink)
                Spacer(Modifier.width(8.dp))
                Text("共 $total 集 · 当前第 ${pad2(current)} 集", fontSize = 12.5.sp, color = InkFaint, modifier = Modifier.weight(1f))
                Row(
                    modifier = Modifier.height(34.dp).glass(RoundedCornerShape(17.dp), CardFill, elevation = 3.dp)
                        .clickable { desc = !desc }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (desc) "倒序" else "正序", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Ink)
                    Spacer(Modifier.width(4.dp))
                    PhoneIcon("sort", 13.dp, Ink)
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier.size(34.dp).clip(CircleShape).background(InkFill).clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center
                ) { PhoneIcon("close", 14.dp, Ink) }
            }
            Spacer(Modifier.height(14.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(5),
                modifier = Modifier.fillMaxWidth().height(330.dp),
                contentPadding = PaddingValues(bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                gridItems(all, key = { it }) { n ->
                    val cur = n == current
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (cur) Ink else InkFill)
                            .clickable { onPick(n) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            pad2(n), fontSize = 15.5.sp,
                            fontWeight = if (cur) FontWeight.ExtraBold else FontWeight.Bold,
                            color = if (cur) OnAccent else if (n < current) InkDim else Ink
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionSheet(onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val items = listOf(
        "plus" to "加入片单",
        "share" to "分享给朋友",
        "download" to "缓存本片",
        "edit" to "复制片名",
        "refresh" to "刷新片源"
    )
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().background(Color(0x47141620)).clickable(onClick = onDismiss))
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 10.dp, end = 10.dp, bottom = 12.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().glass(RoundedCornerShape(34.dp), Color(0xF2FFFFFF), elevation = 20.dp)
                    .padding(horizontal = 6.dp, vertical = 8.dp)
            ) {
                items.forEachIndexed { i, (ic, label) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(22.dp))
                            .clickable { onPick(label) }.padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PhoneIcon(ic, 19.dp, Ink)
                        Spacer(Modifier.width(12.dp))
                        Text(label, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier.fillMaxWidth().height(56.dp).glass(RoundedCornerShape(28.dp), Color(0xF2FFFFFF), elevation = 16.dp)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center
            ) { Text("取消", fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = Ink) }
        }
    }
}
