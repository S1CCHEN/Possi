package com.possi.tvbox.phone

/* =====================================================================
   Possi 手机版 · 演示片库（离线内嵌海报 assets/posters · 网盘图标 assets/netdisk）
   注：界面原型阶段使用演示数据，后续接入隐藏 WebView 数据层 / 源解析
   ===================================================================== */

data class MediaSource(
    val name: String,      // 量子资源
    val short: String,     // 量子
    val mark: String,      // 量（圆形占位字）
    val quality: String,   // 4K HDR / 4K / 1080P
    val qShort: String,    // 4K / 1080P
    val ms: Int
)

data class NetdiskLine(
    val key: String,       // quark / baidu / uc / xunlei / aliyun / tianyi / pan123 / pan115
    val name: String,      // 夸克网盘
    val ms: Int
)

data class Show(
    val id: String,
    val title: String,
    val en: String,
    val year: Int,
    val type: String,
    val genre: String,
    val rating: Float,
    val tag: String,
    val hot: Boolean,
    val eps: Int,
    val desc: String,
    val poster: String,
    val region: String,
    val lang: String,
    val duration: String,
    val director: String,
    val writer: String,
    val cast: List<String>,
    val kw: String
) {
    val urlTitle: String get() = title
}

object PhoneData {

    val SHOWS: List<Show> = listOf(
        Show("nezha", "哪吒之魔童闹海", "Ne Zha 2", 2025, "电影", "动画 / 奇幻", 9.3f, "热映", true, 0,
            "天劫之后，哪吒与敖丙重塑肉身，再度迎战四海龙族与天命。", "nezha", "中国大陆", "普通话", "144 分钟",
            "饺子", "饺子", listOf("吕艳婷", "囧森瑟夫", "瀚墨"), "哪吒 魔童闹海 动画 奇幻 春节档"),
        Show("spiderman", "蜘蛛侠：崭新之日", "Spider-Man: Brand New Day", 2026, "电影", "科幻 / 动作", 8.5f, "热映", true, 0,
            "彼得·帕克以蜘蛛侠的身份全职打击犯罪，身体却发生无法控制的变化，新的威胁正在逼近。", "spiderman", "美国", "英语", "132 分钟",
            "德斯汀·克里顿", "克里斯·麦肯纳", listOf("汤姆·赫兰德", "赞达亚", "马克·鲁法洛"), "蜘蛛侠 漫威 科幻 动作 超级英雄"),
        Show("tang", "唐朝诡事录之长安", "The Tang Dynasty Mysteries", 2026, "剧集", "悬疑 / 古装", 8.9f, "全 36 集", false, 36,
            "长安城内怪事频发，苏无名与卢凌风再度联手，循着诡谲尸体查向盛世灯火背后的旧案。", "tang", "中国大陆", "普通话", "全 36 集",
            "柏杉", "魏风华", listOf("杨志刚", "杨旭文", "郜思雯"), "唐朝 诡事录 长安 悬疑 古装 探案"),
        Show("kimetsu", "鬼灭之刃：无限城篇", "Demon Slayer: Infinity Castle", 2025, "电影", "动画 / 奇幻", 9.1f, "新片", true, 0,
            "炭治郎与柱们被拖入无限城，与上弦之鬼展开最终决战。为了将妹妹祢豆子变回人类，少年拔刀迎向命运。", "kimetsu", "日本", "日语", "155 分钟",
            "外崎春雄", "吾峠呼世晴", listOf("花江夏树", "鬼头明里", "下野纮"), "鬼灭之刃 无限城 动漫 动画 热血"),
        Show("zootopia", "疯狂动物城 2", "Zootopia 2", 2025, "电影", "动画 / 喜剧", 8.7f, "热映", true, 0,
            "朱迪与尼克重返动物城，一桩新案件牵动着整座城市的信任与默契。", "zootopia", "美国", "英语", "108 分钟",
            "杰拉德·布什", "杰拉德·布什", listOf("金妮弗·古德温", "杰森·贝特曼", "关继威"), "疯狂动物城 动物城 动画 喜剧 迪士尼"),
        Show("batman", "蝙蝠侠：黑暗骑士", "The Dark Knight", 2008, "电影", "犯罪 / 动作", 9.2f, "高分", false, 0,
            "小丑把哥谭变成一场人性实验，蝙蝠侠必须在英雄与恶龙之间作出选择。", "batman", "美国", "英语", "152 分钟",
            "克里斯托弗·诺兰", "乔纳森·诺兰", listOf("克里斯蒂安·贝尔", "希斯·莱杰", "艾伦·艾克哈特"), "蝙蝠侠 黑暗骑士 诺兰 犯罪 动作 DC"),
        Show("fanhua", "繁花", "Blossoms Shanghai", 2023, "剧集", "剧情 / 年代", 8.7f, "全 30 集", false, 30,
            "上世纪九十年代的上海，机遇涌动、风云际会。阿宝在爷叔的点拨下闯荡股市与商海，一步步成为黄河路上人人称道的「宝总」。玲子、汪小姐、李李、陶陶……各色人物在时代浪潮里起落沉浮。", "fanhua", "中国大陆", "普通话 / 沪语", "全 30 集",
            "王家卫", "秦雯", listOf("胡歌", "马伊琍", "唐嫣", "辛芷蕾"), "繁花 王家卫 胡歌 年代 商战 上海"),
        Show("dune2", "沙丘 2", "Dune: Part Two", 2024, "电影", "科幻 / 冒险", 8.4f, "", false, 0,
            "保罗·厄崔迪与契妮、弗雷曼人联手踏上复仇之路，在复仇与命运之间抵抗他能预见到的可怕未来。", "dune2", "美国", "英语", "166 分钟",
            "丹尼斯·维伦纽瓦", "乔·斯派茨", listOf("提莫西·查拉梅", "赞达亚", "丽贝卡·弗格森"), "沙丘 沙丘2 沙丘 2 科幻 冒险 维伦纽瓦"),
        Show("coco", "寻梦环游记", "Coco", 2017, "电影", "动画 / 家庭", 9.1f, "经典", false, 0,
            "热爱音乐的米格误入亡灵世界，在万寿菊铺成的桥上找回家族被藏起来的记忆。", "coco", "美国", "英语", "105 分钟",
            "李·昂克里奇", "阿德里安·莫利纳", listOf("安东尼·冈萨雷斯", "盖尔·加西亚·贝纳尔", "本杰明·布拉特"), "寻梦环游记 皮克斯 动画 家庭 音乐"),
        Show("santi", "三体", "Three-Body", 2023, "剧集", "科幻 / 悬疑", 8.7f, "全 30 集", false, 30,
            "纳米科学家汪淼被卷入一连串倒计时异象，逐步触碰到三体文明的真相。", "santi", "中国大陆", "普通话", "全 30 集",
            "杨磊", "田良良", listOf("张鲁一", "于和伟", "陈瑾"), "三体 刘慈欣 科幻 悬疑 剧集"),
        Show("oppen", "奥本海默", "Oppenheimer", 2023, "电影", "传记 / 历史", 8.9f, "奥斯卡", false, 0,
            "原子弹之父奥本海默的传奇人生，以及改变世界的那一瞬。", "oppen", "美国", "英语", "180 分钟",
            "克里斯托弗·诺兰", "克里斯托弗·诺兰", listOf("基里安·墨菲", "艾米莉·布朗特", "马特·达蒙"), "奥本海默 诺兰 传记 历史 奥斯卡"),
        Show("spirited", "千与千寻", "Spirited Away", 2001, "电影", "动画 / 奇幻", 9.4f, "经典", false, 0,
            "穿过那条隧道，千寻在汤屋签下名字，也在一趟没有回头路的旅程里学会告别。", "spirited", "日本", "日语", "125 分钟",
            "宫崎骏", "宫崎骏", listOf("柊瑠美", "入野自由", "夏木真理"), "千与千寻 宫崎骏 吉卜力 动画 奇幻"),
        Show("toystory", "反斗奇兵 5", "Toy Story 5", 2026, "电影", "动画 / 冒险", 8.8f, "新片", true, 0,
            "胡迪、巴斯光年与新老玩具们迎来新的小主人，在数字时代重新学习陪伴与告别。", "toystory", "美国", "英语", "100 分钟",
            "安德鲁·斯坦顿", "安德鲁·斯坦顿", listOf("汤姆·汉克斯", "蒂姆·艾伦", "琼·库萨克"), "反斗奇兵 玩具总动员 皮克斯 动画 冒险"),
        Show("yiren", "一人之下", "The Outcast", 2025, "动漫", "国漫 / 热血", 8.8f, "更新至 12 集", true, 12,
            "张楚岚带着爷爷留下的秘密踏入异人世界，在龙虎山与全性之间寻找自己的答案。", "yiren", "中国大陆", "普通话", "更新至 12 集",
            "王昕", "米二", listOf("曹云图", "小连杀", "夏侯落枫"), "一人之下 国漫 热血 异人"),
        Show("qingyu", "庆余年 第二季", "Joy of Life II", 2024, "剧集", "古装 / 权谋", 8.2f, "全 36 集", false, 36,
            "范闲「死而复生」回到京都，在庆国朝堂的权谋棋局中继续落子。", "qingyu", "中国大陆", "普通话", "全 36 集",
            "孙皓", "王倦", listOf("张若昀", "李沁", "陈道明"), "庆余年 古装 权谋 剧集"),
        Show("kuangbiao", "狂飙", "The Knockout", 2023, "剧集", "犯罪 / 剧情", 9.1f, "全 39 集", false, 39,
            "从卖鱼小贩到黑恶势力头目，高启强与刑警安欣纠缠二十年的命运对决。", "kuangbiao", "中国大陆", "普通话", "全 39 集",
            "徐纪周", "朱俊懿", listOf("张译", "张颂文", "李一桐"), "狂飙 扫黑 犯罪 剧情 剧集"),
        Show("earth2", "流浪地球 2", "The Wandering Earth II", 2023, "电影", "科幻 / 灾难", 8.9f, "", false, 0,
            "太阳危机迫近，流浪地球计划全面启动，人类在宇宙之路上争分夺秒。", "earth2", "中国大陆", "普通话", "173 分钟",
            "郭帆", "龚格尔", listOf("吴京", "刘德华", "李雪健"), "流浪地球 流浪地球2 科幻 灾难 郭帆"),
        Show("player", "头号玩家", "Ready Player One", 2018, "电影", "科幻 / 冒险", 8.7f, "经典", false, 0,
            "虚拟世界「绿洲」的通关竞赛开启，真正的答案藏在创作者留下的那句「回到最初」。", "player", "美国", "英语", "140 分钟",
            "史蒂文·斯皮尔伯格", "扎克·佩恩", listOf("泰伊·谢里丹", "奥利维亚·库克", "本·门德尔森"), "头号玩家 斯皮尔伯格 科幻 冒险")
    )

    fun byId(id: String): Show = SHOWS.firstOrNull { it.id == id } ?: SHOWS.first()

    fun byTitle(title: String): Show? = SHOWS.firstOrNull { it.title == title }

    /** 搜索：标题 / 英文名 / 类型 / 标签 / 关键词 */
    fun matchQ(s: Show, q: String): Boolean {
        val k = q.trim().lowercase()
        if (k.isEmpty()) return false
        return (s.title + " " + s.en + " " + s.genre + " " + s.type + " " + s.kw).lowercase().contains(k)
    }

    /* ---------------- 片源（每个条目 2~4 家，确定性生成） ---------------- */

    private val SOURCE_DEFS = listOf(
        Triple("量子资源", "量子", "量"),
        Triple("夸父资源", "夸父", "夸"),
        Triple("非凡资源", "非凡", "非"),
        Triple("优西资源", "优西", "优")
    )

    fun sources(s: Show): List<MediaSource> {
        val h = (s.id.hashCode() and 0x7fffffff)
        val high = s.rating >= 8.8f || s.year >= 2024
        val list = ArrayList<MediaSource>()
        list += MediaSource("量子资源", "量子", "量", if (high) "4K HDR" else "4K", if (high) "4K" else "4K", 32 + h % 24)
        list += MediaSource("夸父资源", "夸父", "夸", if (high && h % 3 != 0) "4K" else "1080P", if (high && h % 3 != 0) "4K" else "1080P", 52 + h % 28)
        list += MediaSource("非凡资源", "非凡", "非", "1080P", "1080P", 78 + h % 34)
        if (s.hot || s.rating >= 9.0f) list += MediaSource("优西资源", "优西", "优", if (h % 2 == 0) "4K" else "1080P", if (h % 2 == 0) "4K" else "1080P", 46 + h % 30)
        return list
    }

    fun hasSrc(s: Show, name: String): Boolean = name == "全部" || sources(s).any { it.name == name }

    val SOURCE_NAMES: List<String> = listOf("全部片源", "量子资源", "夸父资源", "非凡资源", "优西资源")

    fun bestQuality(s: Show): String {
        val l = sources(s)
        return when {
            l.any { it.qShort == "4K" } -> "4K"
            else -> "1080P"
        }
    }

    /* ---------------- 网盘线路（真实官方图标） ---------------- */

    val NETDISKS: List<NetdiskLine> = listOf(
        NetdiskLine("quark", "夸克网盘", 12),
        NetdiskLine("baidu", "百度网盘", 14),
        NetdiskLine("uc", "UC网盘", 21),
        NetdiskLine("xunlei", "迅雷网盘", 28),
        NetdiskLine("aliyun", "阿里云盘", 35),
        NetdiskLine("tianyi", "天翼网盘", 44),
        NetdiskLine("pan123", "123云盘", 58),
        NetdiskLine("pan115", "115网盘", 72)
    )

    fun lines(s: Show): List<NetdiskLine> {
        val n = 5 + (s.id.hashCode() and 0x7fffffff) % 3
        return NETDISKS.take(n)
    }

    /* ---------------- 直播频道 / 云盘 / 我的 ---------------- */

    data class Channel(val name: String, val group: String, val ch: String, val cur: String, val progress: Int, val hd: Boolean)

    val CHANNELS: List<Channel> = listOf(
        Channel("CCTV-1 综合", "央视", "1", "新闻联播 · 19:00", 62, true),
        Channel("CCTV-5 体育", "体育", "5", "NBA 常规赛 · 湖人 vs 勇士", 41, true),
        Channel("CCTV-6 电影", "央视", "6", "电影《流浪地球》", 78, true),
        Channel("CCTV-13 新闻", "央视", "13", "新闻直播间", 24, false),
        Channel("湖南卫视", "卫视", "芒", "你好，星期六", 55, true),
        Channel("浙江卫视", "卫视", "浙", "奔跑吧 · 茶马古道篇", 33, true),
        Channel("东方卫视", "卫视", "东", "欢乐喜剧人", 12, true),
        Channel("江苏卫视", "卫视", "苏", "非诚勿扰", 86, true),
        Channel("北京卫视", "卫视", "京", "档案 · 特别节目", 47, false),
        Channel("金鹰卡通", "少儿", "鹰", "麦咭大闯关", 68, false)
    )

    val LIVE_GROUPS = listOf("全部", "央视", "卫视", "少儿", "体育")

    data class DriveFolder(val name: String, val count: String, val icon: String)
    data class DriveFile(val name: String, val meta: String)

    val DRIVE_FOLDERS = listOf(
        DriveFolder("电影", "128 个项目", "film"),
        DriveFolder("剧集", "46 个项目", "tv"),
        DriveFolder("动漫", "37 个项目", "spark"),
        DriveFolder("纪录片", "18 个项目", "globe"),
        DriveFolder("相册", "2,146 张照片", "image")
    )

    val DRIVE_FILES = listOf(
        DriveFile("流浪地球2.2023.4K.HDR.mkv", "12.6 GB · 今天 14:02"),
        DriveFile("繁花.S01E01.2160p.mkv", "4.2 GB · 昨天 21:47"),
        DriveFile("沙丘2.2024.IMAX.mkv", "9.8 GB · 昨天 20:15"),
        DriveFile("蓝色星球.S01E01.2160p.mkv", "5.6 GB · 12-16 09:30")
    )

    val HOT_SEARCH = listOf("哪吒之魔童闹海", "繁花", "三体", "沙丘 2", "千与千寻", "蝙蝠侠：黑暗骑士", "流浪地球 2", "狂飙")
    val WALL_HINTS = listOf("三体", "流浪地球 2", "奥本海默")

    fun suggestions(): List<String> = WALL_HINTS
}