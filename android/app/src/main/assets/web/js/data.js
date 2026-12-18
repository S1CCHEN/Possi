/* ==========================================================================
   Possi · data.js
   演示片库（离线可用）。接口接入后由 api.js 覆盖。
   海报为程序生成的渐变画布，替换真实剧照只需给 item.pic 赋值即可。
   ========================================================================== */

(function () {
  'use strict';

  var ITEMS = {
    /* ---------------- 今日热门剧集 ---------------- */
    lupin: {
      id: 'lupin', title: '亚森·罗宾', original: 'Lupin', year: '2022',
      genre: '犯罪', type: '剧集', rating: 8.1, colors: ['#2d4c66', '#0a1420']
    },
    cyberpunk: {
      id: 'cyberpunk', title: '赛博朋克：边缘行者', original: 'Cyberpunk: Edgerunners', year: '2022',
      genre: '动画', type: '动漫', rating: 9.0, hot: true, colors: ['#f2c94c', '#2b163a']
    },
    terminal: {
      id: 'terminal', title: '终极名单', original: 'The Terminal List', year: '2022',
      genre: '动作', type: '剧集', rating: 7.9, colors: ['#5f736d', '#0f1818']
    },
    supper: {
      id: 'supper', title: '最后的餐桌', original: 'The Last Supper', year: '2026',
      genre: '剧情', type: '剧集', rating: 7.4, colors: ['#8a6a46', '#16110d']
    },
    carrie: {
      id: 'carrie', title: '魔女嘉莉', original: 'Carrie', year: '2026',
      genre: '奇幻', type: '剧集', rating: 7.8, colors: ['#23536e', '#0a1a26']
    },
    vision: {
      id: 'vision', title: '幻视任务', original: 'Vision Quest', year: '2026',
      genre: '科幻', type: '剧集', rating: 8.2, colors: ['#7d2b20', '#190d0a']
    },
    newdayjob: {
      id: 'newdayjob', title: '崭新打工人生', original: 'Brand New Day', year: '2026',
      genre: '剧情', type: '剧集', rating: 7.6, colors: ['#c9a06a', '#1c1611']
    },

    /* ---------------- 今日热门电影 ---------------- */
    clayface: {
      id: 'clayface', title: '泥面人', original: 'Clayface', year: '2026',
      genre: '恐怖', type: '电影', rating: 7.2, colors: ['#7c2018', '#180b09']
    },
    plague: {
      id: 'plague', title: '尸变', original: 'The Plague', year: '2026',
      genre: '惊悚', type: '电影', rating: 6.9, colors: ['#3d4148', '#0c0d11']
    },
    wildwood: {
      id: 'wildwood', title: '荒野丛林', original: 'The Wildwood', year: '2026',
      genre: '冒险', type: '电影', rating: 8.0, colors: ['#2f5c4c', '#0c1613']
    },
    spiderman: {
      id: 'spiderman', title: '蜘蛛侠：崭新之日', original: 'Spider-Man: Brand New Day', year: '2026',
      genre: '科幻/动作', type: '电影', rating: 8.5, hot: true,
      colors: ['#d9a24a', '#2b2536']
    },
    obsession: {
      id: 'obsession', title: '痴迷', original: 'Obsession', year: '2026',
      genre: '爱情', type: '电影', rating: 7.5, colors: ['#4a3a2a', '#12100e']
    },
    hurricane: {
      id: 'hurricane', title: '抗击飓风', original: 'Against the Hurricane', year: '2026',
      genre: '灾难', type: '电影', rating: 7.1, colors: ['#20789a', '#0a1a24']
    },
    friday: {
      id: 'friday', title: '黑色星期五', original: 'Black Friday', year: '2026',
      genre: '悬疑', type: '电影', rating: 7.3, colors: ['#5b2a4a', '#120a10']
    },

    /* ---------------- 今日热门动漫 ---------------- */
    mobpsycho: {
      id: 'mobpsycho', title: '灵能百分百', original: 'Mob Psycho 100', year: '2026',
      genre: '热血', type: '动漫', rating: 8.8, colors: ['#7cc4e8', '#2a1b4a']
    },
    linkclick: {
      id: 'linkclick', title: '时光代理人', original: 'Link Click', year: '2026',
      genre: '悬疑', type: '动漫', rating: 8.6, colors: ['#f0a8c8', '#2a1030']
    },
    cosmo: {
      id: 'cosmo', title: '宇宙小子', original: 'Cosmo Kid', year: '2026',
      genre: '科幻', type: '动漫', rating: 8.0, colors: ['#f2c94c', '#3a1a2a']
    },
    baiyao: {
      id: 'baiyao', title: '非人哉', original: 'Non-human', year: '2026',
      genre: '喜剧', type: '动漫', rating: 8.4, colors: ['#7ad6b0', '#12303a']
    },
    luoxiaohei: {
      id: 'luoxiaohei', title: '罗小黑战记', original: 'The Legend of Hei', year: '2026',
      genre: '奇幻', type: '动漫', rating: 8.9, colors: ['#8fd07a', '#16301f']
    },
    qitan: {
      id: 'qitan', title: '中国奇谭', original: 'Yao-Chinese Folktales', year: '2026',
      genre: '奇幻', type: '动漫', rating: 9.1, colors: ['#e88a5a', '#2a1220']
    },
    wuqiliu: {
      id: 'wuqiliu', title: '伍六七', original: 'Scissor Seven', year: '2026',
      genre: '热血', type: '动漫', rating: 8.7, colors: ['#c8e85a', '#1a2412']
    },

    /* ---------------- 搜索热榜（截图 5） ---------------- */
    kungfunun: {
      id: 'kungfunun', title: '功夫女尼', original: 'Kung Fu Nun', year: '2026',
      genre: '电影', type: '电影', rating: 8.2, heat: 35, hot: true,
      colors: ['#b8892f', '#2a1508']
    },
    fireeye: {
      id: 'fireeye', title: '火遮眼', original: 'Fire Eye', year: '2026',
      genre: '电影', type: '电影', rating: 8.1, heat: 30, hot: true,
      colors: ['#b3342f', '#1b0d0c']
    },
    emptygun: {
      id: 'emptygun', title: '空枪', original: 'Empty Gun', year: '2026',
      genre: '电视剧', type: '剧集', rating: 8.6, heat: 15, hot: true,
      colors: ['#4a5560', '#0f1216']
    },
    winddesert: {
      id: 'winddesert', title: '噪人：风起大漠', original: 'Wind of the Desert', year: '2026',
      genre: '电影', type: '电影', rating: 8.2, heat: 14,
      colors: ['#8a5a2a', '#1a120a']
    },
    snakes: {
      id: 'snakes', title: '捕蛇计划之落音奇记', original: 'Snake Plan', year: '2026',
      genre: '电影', type: '电影', rating: 6.6, heat: 13,
      colors: ['#3f6a4a', '#0d1610']
    },
    xianni: {
      id: 'xianni', title: '仙逆剧场版：弑仙之战', original: 'Renegade Immortal', year: '2026',
      genre: '电影', type: '电影', rating: 7.6, heat: 12, hot: true,
      colors: ['#6f4a9a', '#160c22']
    }
  };

  var hero = {
    id: 'spiderman',
    badge: 'MARVEL STUDIOS',
    logoMain: '蜘蛛侠',
    logoSub: '崭新之日',
    title: '蜘蛛侠：崭新之日',
    original: 'Spider-Man: Brand New Day',
    year: '2026',
    genre: '科幻/动作',
    type: '电影',
    duration: '2小时25分钟',
    rating: '8.5',
    colors: ['#d9a24a', '#2b2536'],
    backdrop: '',
    desc: '彼得·帕克以蜘蛛侠的身份全职打击犯罪，却发现自己身体发生了无法控制的变化。与此同时，一股神秘而强大的新威胁正向他和他所爱之人逼近。'
  };

  function pick(ids) {
    return ids.map(function (id) { return ITEMS[id]; });
  }

  var rows = [
    {
      id: 'tv', title: '今日热门剧集',
      items: pick(['lupin', 'cyberpunk', 'terminal', 'supper', 'carrie', 'vision', 'newdayjob'])
    },
    {
      id: 'movie', title: '今日热门电影',
      items: pick(['clayface', 'plague', 'wildwood', 'spiderman', 'obsession', 'hurricane', 'friday'])
    },
    {
      id: 'anime', title: '今日热门动漫',
      items: pick(['mobpsycho', 'linkclick', 'cosmo', 'baiyao', 'luoxiaohei', 'qitan', 'wuqiliu'])
    }
  ];

  var trending = pick(['kungfunun', 'fireeye', 'emptygun', 'winddesert', 'snakes', 'xianni']);

  var tracks = [
    { id: 't1', title: 'Glass Horizon', artist: 'Possi Studio', time: '03:42', colors: ['#5a7aa8', '#101827'] },
    { id: 't2', title: '城市的背面', artist: '陈默', time: '04:18', colors: ['#a8705a', '#1c1210'] },
    { id: 't3', title: 'Midnight Drive', artist: 'Nova Kids', time: '02:56', colors: ['#7a4aa8', '#160c22'] },
    { id: 't4', title: '雨落霓虹', artist: '林夏', time: '05:07', colors: ['#2f7a6a', '#0c1815'] },
    { id: 't5', title: 'Paper Planes', artist: 'Aki', time: '03:21', colors: ['#c9a06a', '#1c1611'] },
    { id: 't6', title: '深海频率', artist: 'Blue Static', time: '06:12', colors: ['#24506e', '#0a141c'] }
  ];

  window.POLARIS = {
    hero: hero,
    rows: rows,
    items: Object.keys(ITEMS).map(function (k) { return ITEMS[k]; }),
    trending: trending,
    tracks: tracks,
    suggestions: [
      '七天热播国产电影榜',
      '七天热播国产电视剧榜',
      '七天热播国产动漫榜',
      '七天热播综艺榜',
      '七天热播海外剧榜'
    ],
    contacts: {
      email: 'sichen74@outlook.com'
    },
    version: { name: 'Possi无限可能', no: 'V2.3.6' },

    /* 首页轮换（内置剧照池：10 部片子 × 剧照 + 片名 logo。
       每次启动由 app.js 的 pickHeroSlides 随机挑 6 组轮换，源仓库刮不到也用这组） */
    heroSlides: [
      {
        id: 'tang',
        title: '唐朝诡事录之长安',
        sub: 'THE TANG DYNASTY MYSTERIES',
        backdrop: 'img/stage/tang.jpg',
        poster: 'img/stage/tang.jpg',
        logo: 'img/stage/tang.png',
        year: '2026',
        genre: '悬疑 / 古装',
        duration: '45 分钟 / 集',
        rating: '8.9',
        badge: '热播剧集',
        desc: '长安城内怪事频发，苏无名与卢凌风再度联手，循着一具具诡谲尸体，' +
          '查向藏在盛世灯火背后的旧案，也查向彼此心底最深的疤。'
      },
      {
        id: 'spiderman',
        title: '蜘蛛侠：崭新之日',
        sub: 'SPIDER-MAN: BRAND NEW DAY',
        backdrop: 'img/stage/spiderman.jpg',
        poster: 'img/stage/spiderman.jpg',
        logo: 'img/stage/spiderman.png',
        year: '2026',
        genre: '科幻 / 动作',
        duration: '2 小时 25 分钟',
        rating: '8.5',
        badge: '今日推荐',
        desc: '彼得·帕克以蜘蛛侠的身份全职打击犯罪，却发现自己身体出现了无法控制的变化。' +
          '与此同时，一股神秘而强大的新威胁，正向他和他所爱之人一步步逼近。'
      },
      {
        id: 'kimetsu',
        title: '鬼灭之刃',
        sub: '无限城篇 第一章 猗窝座再袭',
        backdrop: 'img/stage/kimetsu.jpg',
        poster: 'img/stage/kimetsu.jpg',
        logo: 'img/stage/kimetsu.png',
        year: '2025',
        genre: '动画 / 奇幻',
        duration: '2 小时 35 分钟',
        rating: '9.1',
        badge: '剧场版',
        desc: '炭治郎与柱们被拖入无限城的迷宫，与上弦之鬼展开最终决战，' +
          '每一层楼阁都在变换，呼吸与血鬼术在黑暗中交错，而他要找的人就在最深处。'
      },
      {
        id: 'zootopia',
        title: '疯狂动物城 2',
        sub: 'ZOOTOPIA 2',
        backdrop: 'img/stage/zootopia.jpg',
        poster: 'img/stage/zootopia.jpg',
        logo: 'img/stage/zootopia.png',
        year: '2025',
        genre: '动画 / 喜剧',
        duration: '1 小时 48 分钟',
        rating: '8.7',
        badge: '合家欢',
        desc: '朱迪与尼克重返动物城，这一次他们要处理的案件，牵动着整座城市里' +
          '每一种动物之间微妙的信任，也考验着他们彼此的默契。'
      },
      {
        id: 'yiren',
        title: '一人之下',
        sub: 'THE OUTCAST',
        backdrop: 'img/stage/yiren.jpg',
        poster: 'img/stage/yiren.jpg',
        logo: 'img/stage/yiren.png',
        year: '2025',
        genre: '国漫 / 热血',
        duration: '24 分钟 / 集',
        rating: '8.8',
        badge: '国漫精选',
        desc: '张楚岚带着爷爷留下的秘密踏入异人世界，在龙虎山与全性之间，' +
          '他必须决定自己到底要站在哪一边，也终于明白异人真正要守的是什么。'
      },
      {
        id: 'toystory',
        title: '反斗奇兵 5',
        sub: 'TOY STORY 5',
        backdrop: 'img/stage/toystory.jpg',
        poster: 'img/stage/toystory.jpg',
        logo: 'img/stage/toystory.png',
        year: '2026',
        genre: '动画 / 冒险',
        duration: '1 小时 40 分钟',
        rating: '8.8',
        badge: '合家欢',
        desc: '胡迪、巴斯光年、翠丝与新老玩具们一起迎来新的小主人，在数字时代里，' +
          '他们要想办法让“陪伴”这件事继续有意义，也重新学会告别。'
      },
      {
        id: 'coco',
        title: '寻梦环游记',
        sub: 'COCO',
        backdrop: 'img/stage/coco.jpg',
        poster: 'img/stage/coco.jpg',
        logo: 'img/stage/coco.png',
        year: '2017',
        genre: '动画 / 家庭',
        duration: '1 小时 45 分钟',
        rating: '9.1',
        badge: '经典重映',
        desc: '热爱音乐的米格误入亡灵世界，在万寿菊铺成的桥上，' +
          '他找到了家族记忆里被藏起来的那个人，也终于听见了曾曾祖父的那首老歌。'
      },
      {
        id: 'player',
        title: '头号玩家',
        sub: 'READY PLAYER ONE',
        backdrop: 'img/stage/player.jpg',
        poster: 'img/stage/player.jpg',
        logo: 'img/stage/player.png',
        year: '2018',
        genre: '科幻 / 冒险',
        duration: '2 小时 20 分钟',
        rating: '8.7',
        badge: '科幻巨制',
        desc: '在虚拟世界「绿洲」里，一场跨越全服的通关竞赛已经开启，' +
          '而真正的答案藏在创作者留下的那句「回到最初」里，也藏在每一次选择里。'
      },
      {
        id: 'batman',
        title: '蝙蝠侠：黑暗骑士',
        sub: 'THE DARK KNIGHT',
        backdrop: 'img/stage/batman.jpg',
        poster: 'img/stage/batman.jpg',
        logo: 'img/stage/batman.png',
        year: '2008',
        genre: '犯罪 / 动作',
        duration: '2 小时 32 分钟',
        rating: '9.2',
        badge: '高分神作',
        desc: '小丑把整座哥谭当成一场实验，蝙蝠侠必须在「英雄」与「恶龙」之间，' +
          '选一个自己还能承受的答案，而这座城市的每个人都在为选择付账。'
      },
      {
        id: 'spirited',
        title: '千与千寻',
        sub: 'SPIRITED AWAY',
        backdrop: 'img/stage/spirited.jpg',
        poster: 'img/stage/spirited.jpg',
        logo: 'img/stage/spirited.png',
        year: '2001',
        genre: '动画 / 奇幻',
        duration: '2 小时 5 分钟',
        rating: '9.4',
        badge: '宫崎骏',
        desc: '穿过那条隧道，千寻在汤屋签下了自己的名字，也在一趟没有回头路的旅程里，' +
          '学会了怎么把名字找回来，也学会了跟这个世界好好告别。'
      }
    ]
  };
})();
