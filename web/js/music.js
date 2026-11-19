/* ==========================================================================
   Possi · music.js
   在线音乐引擎（LX 音源同款能力：搜索 / 播放直链 / 封面 / 歌词）

   为什么单独一个文件：
   - 全部走「接口 → 归一化 → 给 UI」三段式，换源只改 SOURCES 和 parse 函数，
     页面代码一行都不用动；
   - 接口走原生桥（PossiAPI.httpText），file:// 页面里没有跨域问题。

   接口约定（一条链路四个 type，都是 JSON）：
     ?types=search&source=&name=&count=&pages=
     ?types=url&source=&id=&br=
     ?types=pic&source=&id=&size=
     ?types=lyric&source=&id=
   ========================================================================== */

window.PossiMusic = (function () {
  'use strict';

  var HOST = 'https://music-api.gdstudio.xyz/api.php';

  /* 内置搜索源。
     注意这里只列**实测能用**的：
       netease 搜索/直链/歌词全通
       joox    能搜到，但拿不到播放直链（gdstudio 那边没接）
       tencent 上游 503，时好时坏
       kugou / kuwo / migu 已被 gdstudio 下架，返回 source not supported
     以前 UI 上摆五个 chip，四个是死的，等于骗人。现在只留真的能用的，
     播放能力不足的部分交给用户导入的洛雪音源兜底。 */
  var SOURCES = [
    { k: 'netease', n: '网易云', play: true },
    { k: 'joox', n: 'JOOX', play: false }
  ];

  /* ---------------------------------------------------------------------
     直链平台 —— 和上面的「搜索源」是两件不同的事，别混在一起看：

       搜索：只有网易云真能搜。gdstudio 那套接口把 kuwo/kugou/migu 下架了，
             洛雪的自定义音源又**不提供搜索**（搜索在洛雪客户端里，脚本没有）。
             所以搜索结果永远是网易云的库，这一点改不了。
       直链：一首歌的地址可以从任意一个导入的音源平台拿。洛雪的 key 是
             kw/kg/tx/wy/mg，脚本内部会拿 songmid 或歌名歌手去各自平台匹配。

     所以抽屉里列的是「播放音源」，不是「搜索音源」。选酷我 = 还搜网易云，
     但播放时去酷我要地址。这是唯一说得通的模型 —— 假装能按平台搜索是骗人。
     --------------------------------------------------------------------- */
  var PLAY_SRC = [
    { k: 'auto', n: '自动', key: '' },
    { k: 'netease', n: '网易云', key: 'wy' },
    { k: 'kw', n: '酷我', key: 'kw' },
    { k: 'tx', n: 'QQ', key: 'tx' },
    { k: 'kg', n: '酷狗', key: 'kg' },
    { k: 'mg', n: '咪咕', key: 'mg' }
  ];

  /* 自动档的尝试顺序。
     网易云排第一不是因为它快，是因为它**准**：搜索结果本来就是网易云的库，
     每首歌自带精确的 songmid，网易云有版权的歌一定对得上。
     别的平台只能拿歌名 + 歌手去猜，同名不同版本（Live / 翻唱 / 伴奏）会串。
     所以：先让网易云答，答不上来才轮到后面四个救场。
     酷我排第二是因为它连 id 都不需要、只按歌名歌手搜，命中率最高（实测 0.2s）。 */
  var AUTO_ORDER = ['wy', 'kw', 'tx', 'kg', 'mg'];

  var playPref = 'auto';

  var UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
           '(KHTML, like Gecko) Chrome/120.0 Safari/537.36';

  function enc(v) {
    return encodeURIComponent(String(v == null ? '' : v));
  }

  function httpText(url) {
    var api = window.PossiAPI;
    if (!api || !api.httpText) return Promise.reject(new Error('网络层不可用'));
    return api.httpText(url, UA, 18);
  }

  function httpJson(url) {
    return httpText(url).then(function (text) {
      var raw = String(text || '').replace(/^\uFEFF/, '').replace(/^\s+/, '');
      if (!raw) throw new Error('接口没有返回内容');
      if (raw.charAt(0) === '<') throw new Error('接口返回了网页，可能被拦了');
      try {
        return JSON.parse(raw);
      } catch (e) {
        throw new Error('接口返回的不是 JSON');
      }
    });
  }

  function api(params) {
    var qs = [];
    for (var k in params) {
      if (!Object.prototype.hasOwnProperty.call(params, k)) continue;
      qs.push(k + '=' + enc(params[k]));
    }
    var url = HOST + '?' + qs.join('&');
    /* 上游（gdstudio）间歇性被 Cloudflare 拦 / 抖动超时：
       失败自动补试，最多 3 次 —— 别让用户对着一屏「搜索失败」手动重试。
       GET 幂等，重试无副作用；典型恢复时间 1~3 秒，间隔递增。 */
    return httpJson(url).catch(function () {
      return new Promise(function (resolve) {
        setTimeout(function () { resolve(httpJson(url)); }, 900);
      });
    }).catch(function () {
      return new Promise(function (resolve) {
        setTimeout(function () { resolve(httpJson(url)); }, 2200);
      });
    });
  }

  /** 给单步加硬超时：洛雪脚本在网络差时会一直不回来，不能让整条链一起卡死 */
  function timeout(p, ms, label) {
    return new Promise(function (resolve, reject) {
      var done = false;
      var t = setTimeout(function () {
        if (done) return;
        done = true;
        reject(new Error((label || '请求') + '超时'));
      }, ms);
      p.then(function (v) {
        if (done) return;
        done = true; clearTimeout(t); resolve(v);
      }, function (e) {
        if (done) return;
        done = true; clearTimeout(t); reject(e);
      });
    });
  }

  /* =====================================================================
     v22 · 原生接口（不再把 gdstudio 当主路）
     ---------------------------------------------------------------------
     真机（极米投影仪 2026-10-29 实测）：
       gdstudio 搜索 1.8s / 8.1s / 10.1s，直链 1.6~4.2s，而且热门歌
       （晴天 id=186016）直接回 {"url":""} —— 这就是「音源老加载失败」。
       music.163.com 官方三个接口：搜索 236ms、歌曲详情 101ms、歌词 107ms。
     所以搜索 / 封面 / 歌词改走官方接口（快 20 倍，而且自带原唱排序），
     gdstudio 只留兜底；直链官方要加密签名，仍旧交给洛雪音源 + 酷我 antiserver。
     ===================================================================== */
  var NE = 'https://music.163.com';

  function neSearch(keyword, page, count) {
    var off = (Math.max(1, page || 1) - 1) * (count || 30);
    var u = NE + '/api/search/get/web?csrf_token=&s=' + enc(keyword) + '&type=1' +
            '&offset=' + off + '&total=true&limit=' + (count || 30);
    return httpJson(u).then(function (d) {
      var songs = (d && d.result && d.result.songs) || [];
      var out = [];
      for (var i = 0; i < songs.length; i++) {
        var s = songs[i];
        if (!s || !s.id) continue;
        var ar = s.artists || s.ar || [];
        var names = [];
        for (var j = 0; j < ar.length; j++) {
          if (ar[j] && ar[j].name) names.push(String(ar[j].name));
        }
        var alb = (s.album && s.album.name) || (s.al && s.al.name) || '';
        out.push({
          id: String(s.id),
          name: String(s.name || '未知歌曲'),
          artist: names.join(' / ') || '未知歌手',
          album: String(alb || ''),
          picId: String(s.id),
          urlId: String(s.id),
          lyricId: String(s.id),
          source: 'netease',
          dur: Number(s.duration || s.dt || 0) || 0
        });
      }
      return out;
    });
  }

  /** 封面：官方详情接口一次给全，比 gdstudio 的 pic 快得多 */
  function neDetail(id) {
    return httpJson(NE + '/api/song/detail/?id=' + enc(id) + '&ids=%5B' + enc(id) + '%5D')
      .then(function (d) {
        var s = d && d.songs && d.songs[0];
        var u = s && s.album && s.album.picUrl;
        if (!u) throw new Error('无封面');
        return String(u);
      });
  }

  function neLyric(id) {
    return httpJson(NE + '/api/song/lyric?id=' + enc(id) + '&lv=1&kv=1&tv=-1')
      .then(function (d) {
        var lrc = d && d.lrc && d.lrc.lyric;
        if (!lrc) throw new Error('无歌词');
        return {
          lrc: String(lrc),
          tlrc: (d.tlyric && d.tlyric.lyric) ? String(d.tlyric.lyric) : ''
        };
      });
  }

  /* ---------- 酷我原生：备用直链，唯一不依赖洛雪脚本的一条路 ----------
     搜索 0.35s、直链立即可播（真机实测 cur 1.85s/4s）。
     它的搜索质量一般（KTV/翻唱多），所以只用来兜底，不用它当主搜索。 */

  function kwUnesc(s) {
    return String(s == null ? '' : s)
      .replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&')
      .replace(/&quot;/g, '"').replace(/&#(\d+);/g, function (_, n) {
        return String.fromCharCode(Number(n));
      })
      .replace(/\\+u([0-9a-fA-F]{4})/g, function (_, h) {
        return String.fromCharCode(parseInt(h, 16));
      })
      .replace(/<[^>]+>/g, '')
      .replace(/\s+/g, ' ')
      .replace(/^\s+|\s+$/g, '');
  }

  function kwSearch(keyword, page, count) {
    var pn = (Math.max(1, page || 1) - 1) * (count || 30);
    var u = 'http://search.kuwo.cn/r.s?all=' + enc(keyword) +
            '&ft=music&itemset=web_2013&client=kt&pn=' + pn +
            '&rn=' + (count || 30) + '&rformat=json&encoding=utf8';
    return httpText(u).then(function (t) {
      var txt = String(t || '');
      var at = txt.indexOf("'abslist':[");
      if (at < 0) return [];
      var body = txt.slice(at + 10);
      var out = [];
      var chunks = [];
      /* 按花括号深度切：酷我的条目里有嵌套对象（'bookpayinfo':{...}），
         用简单的单层大括号正则会把条目切成碎片，一条都解析不出来。 */
      var depth = 0, st = -1;
      for (var ci = 0; ci < body.length; ci++) {
        var ch = body.charAt(ci);
        if (ch === '{') { if (depth === 0) st = ci; depth++; }
        else if (ch === '}') {
          depth--;
          if (depth === 0 && st >= 0) { chunks.push(body.slice(st, ci + 1)); st = -1; }
        }
      }
      for (var k = 0; k < chunks.length; k++) {
        var chunk = chunks[k];
        if (chunk.indexOf("'MUSICRID'") < 0 && chunk.indexOf("'DC_TARGETID'") < 0) continue;
        var f = {};
        var re2 = /'([A-Za-z_0-9]+)'\s*:\s*'((?:\\'|[^'])*)'/g;
        var m2;
        while ((m2 = re2.exec(chunk))) f[m2[1]] = m2[2];
        var rid = f.DC_TARGETID || String(f.MUSICRID || '').replace(/^MUSIC_/, '');
        if (!rid) continue;
        out.push({
          id: String(rid),
          name: kwUnesc(f.SONGNAME || f.NAME) || '未知歌曲',
          artist: kwUnesc(f.ARTIST) || kwUnesc(f.AARTIST) || '未知歌手',
          album: kwUnesc(f.ALBUM),
          picId: String(rid),
          urlId: String(rid),
          lyricId: String(rid),
          source: 'kw',
          dur: (Number(f.DURATION) || 0) * 1000
        });
      }
      return out;
    });
  }

  /** 酷我直链：antiserver 回的是纯文本 URL */
  function kwUrl(rid) {
    var u = 'http://antiserver.kuwo.cn/anti.s?type=convert_url&format=mp3&response=url&rid=MUSIC_' + enc(rid);
    return httpText(u).then(function (t) {
      var s = String(t || '').trim();
      if (!/^https?:\/\//i.test(s)) throw new Error('酷我没给地址');
      return s;
    });
  }

  /** 比对歌手：'周杰伦' 命中 '周杰伦&五月天' / 'Jay Chou' */
  function artistHit(a, b) {
    var x = String(a || '').toLowerCase().replace(/[\s&,，、\/·.\-']/g, '');
    var y = String(b || '').toLowerCase().replace(/[\s&,，、\/·.\-']/g, '');
    if (!x || !y) return false;
    return x.indexOf(y) >= 0 || y.indexOf(x) >= 0;
  }

  /**
   * 拿「歌名 + 歌手」去酷我重新匹配一次。
   * 只接受**原唱**：歌名去掉括号后完全一致、歌手命中、且不带
   * 伴奏 / KTV / DJ / 翻唱 / 现场 这类标记 —— 宁可报错去走别的路，
   * 也不能让用户点「晴天」听到一段 KTV 伴奏。
   */
  function kwRescue(song) {
    var want = coreTitle(song.name);
    return kwSearch(String(song.name || '') + ' ' + String(song.artist || ''), 1, 30)
      .then(function (list) {
        if (!list.length) throw new Error('酷我没搜到');
        var pick = null;
        for (var i = 0; i < list.length; i++) {
          var it = list[i];
          if (coreTitle(it.name) !== want) continue;
          if (CV_CJK.test(it.name) || CV_LATIN.test(it.name)) continue;
          if (/伴奏|KTV|cover|翻唱|现场|演唱会/i.test(it.name)) continue;
          if (!artistHit(song.artist, it.artist)) continue;
          pick = it;
          break;
        }
        if (!pick) throw new Error('酷我没原唱');
        return kwUrl(pick.urlId);
      });
  }

  /** 自定义音源管理器（可能还没加载完，用之前先看存在性） */
  function lx() {
    return window.PossiLxMgr || null;
  }

  /* ---------- 归一化 ---------- */

  function joinArtist(a) {
    if (!a) return '';
    if (typeof a === 'string') return a;
    if (a.length) {
      var out = [];
      for (var i = 0; i < a.length; i++) {
        var n = a[i] && (a[i].name || a[i]);
        if (n) out.push(String(n));
      }
      return out.join(' / ');
    }
    return '';
  }

  function normSong(s, source) {
    if (!s) return null;
    var id = s.id || s.songid || s.song_id || '';
    if (!id) return null;
    return {
      id: String(id),
      name: String(s.name || s.title || '未知歌曲'),
      artist: joinArtist(s.artist || s.artists || s.singer) || '未知歌手',
      album: String(s.album || ''),
      /* 封面 / 播放 / 歌词 三个 id 接口会分开给，缺就退回主 id */
      picId: String(s.pic_id || s.picId || id),
      urlId: String(s.url_id || s.urlId || id),
      lyricId: String(s.lyric_id || s.lyricId || id),
      source: s.source || source,
      dur: Number(s.duration || s.dur || 0) || 0
    };
  }

  /* ---------- 对外能力 ---------- */

  /* ---------------------------------------------------------------------
     原唱优先排序。
     搜「晴天」出来的第一页几乎全是翻唱（深情版 / 钢琴版 / DJ 版 / 女声版…），
     原版反而排在后面。上游接口不带热度也不带「是否原唱」字段，只能从
     歌名/歌手/专辑里的**版本标记**推断：带标记的降权、精确匹配的加权，
     稳定排序后原版落在最前面，翻唱沉到底部并打上「翻唱」标签。

     只降权不删除：小众歌可能只有翻唱，全删了用户会看到「没找到」。
     --------------------------------------------------------------------- */
  /* 拉丁系标记：词边界匹配，防止 'live' 误伤 'Living' 这类 */
  var CV_LATIN = /\b(cover|covers|inst|instrumental|remix|remaster|karaoke|aoke|dj|live|acoustic|piano|guitar|8d|sped\s*up|speed\s*up|slowed|reverb|nightcore|lofi|lo-fi|version|ver\.)\b/i;
  /* 中文标记：直接子串匹配 */
  var CV_CJK = /(翻唱|原唱|伴奏|消音|混音|抖音|现场|演唱会|钢琴|吉他|古筝|小提琴|大提琴|纯音乐|女声|男声|男生版|女生版|童声|合唱|串烧|慢速|加速|降调|升调|加长|剪辑|片段|铃声|和声|说唱|电音|重制|变声|纯享|修音|哄睡|白噪音|助眠|胎教|轻音乐|电子琴|音乐盒|八音盒)/;
  /* 专辑名里的翻唱窝标记 —— 权重轻一些：正版合辑也可能叫这些名字 */
  var CV_ALBUM = /(翻唱|抖音|车载|热歌|锁屏|助眠|白噪音|轻音乐|钢琴曲|热门华语|网络歌|合辑|大全|bgm|BGM|sleep|Sleep|healing|Healing|relax|Relax)/;

  /** 歌名去版本后缀：把各种括号里的内容摘掉，剩下的才是「核心歌名」 */
  function coreTitle(name) {
    return String(name || '')
      .replace(/[（(【\[（].*?[）)】\]）]/g, ' ')
      .replace(/\s*[-–—]\s*(live|remix|cover|inst|acoustic|piano|dj).*$/i, ' ')
      .replace(/\s+/g, ' ')
      .trim()
      .toLowerCase();
  }

  /**
   * 给一条结果打分。分高的排前面。
   *   干净的精确歌名 > 艺人命中 > 带后缀/翻唱标记的沉底
   * 括号后缀只要长得像「版本号」（深情版 / R&B版 / LiveHouse / 0.8x）就当翻唱，
   * 这一条比枚举关键词管用 —— 网易云的翻唱命名就这几种套路。
   */
  function coverScore(it, q) {
    var s = 0;
    var core = coreTitle(it.name);
    var artistStr = String(it.artist || '').toLowerCase();
    var q2 = q.toLowerCase();

    /* 摘出所有括号后缀（版本信息都在这里） */
    var brackets = String(it.name || '').match(/[（(【\[][^）)】\]]*[）)】\]]/g) || [];
    var extra = brackets.join(' ');

    var nameHit = core === q2 ? 2 : (core.indexOf(q2) >= 0 ? 1 : 0);
    var artistHit = artistStr.indexOf(q2) >= 0;

    /* 版本标记：括号后缀带「版/live/remix」类，或歌名里直接有标记词 */
    var cv = CV_CJK.test(it.name) || CV_LATIN.test(it.name) ||
             /(版|ver\.?|live|cover|伴奏|remix|inst|dj|抖音|女声|男声|钢琴|吉他|纯音乐|和声|remaster|sped|slowed|reverb|nightcore|lofi|8d|autotune|修音|串烧|\d\.\d+x|\d+x)/i.test(extra);
    /* 歌手名一看就是翻唱账号 / DJ 改编号 */
    if (/(翻唱|cover)/i.test(artistStr) || /(^|\/|\s)dj/i.test(String(it.artist || ''))) cv = true;
    /* 专辑一看就是翻唱窝（权重低一些：正版合辑也可能撞名） */
    var albumCv = CV_ALBUM.test(it.album || '');

    if (artistHit && nameHit) s += 320;
    else if (nameHit === 2 && !cv) s += 300;    /* 搜歌名：干净的精确命中，最想要的就是这个 */
    else if (artistHit && !cv) s += 280;        /* 搜歌手：这个歌手自己的歌 */
    else if (nameHit === 2) s += 150;           /* 精确命中但带标记 */
    else if (nameHit === 1) s += 90;
    else s += 10;

    if (cv) s -= 260;
    else if (extra) s -= 30;                    /* 有括号后缀但不像翻唱（feat/影视名）：轻罚 */
    if (albumCv) { s -= 80; if (!cv && /翻唱|抖音|车载/.test(it.album || '')) cv = true; }

    it.cv = cv;
    return s;
  }

  function rankResults(list, keyword) {
    var q = String(keyword || '').trim();
    if (!q) return list;
    var scored = [];
    var seen = {};
    for (var i = 0; i < list.length; i++) {
      var it = list[i];
      var s = coverScore(it, q);
      /* 完全同名的重复条目（同歌同歌手出现两次）压后一位，不删 */
      var dk = coreTitle(it.name) + '|' + String(it.artist || '').toLowerCase();
      if (seen[dk] !== undefined) s -= 80;
      seen[dk] = 1;
      scored.push({ it: it, s: s, i: i });
    }
    scored.sort(function (a, b) { return b.s - a.s || a.i - b.i; });
    var out = [];
    for (var j = 0; j < scored.length; j++) out.push(scored[j].it);
    return out;
  }

  /* ---------------------------------------------------------------------
     搜歌手时滤掉非原唱。
     搜「周杰伦」出来的却是「周杰伦经典歌曲串烧」「晴天（女声版）」「DJ 版」——
     上游没有「是否原唱」字段，但歌手名里有没有关键词可以直接判：
     用户搜的是歌手时，命中的是 artist 字段，而不是歌名。
     判定：artist 命中 ≥ 3 条，且「artist 命中多于歌名命中」或「占比 ≥ 1/3」
     （搜歌名时 artist 命中率几乎为 0，不会误判）。
     只留「artist 命中 && 非翻唱」；全滤光了退一步只留 artist 命中，
     再空就退回原样 —— 小众歌手只有翻唱时也不能让用户看着空屏。
     --------------------------------------------------------------------- */
  var artistModeCache = {};

  function isArtistQuery(list, q) {
    var q2 = String(q || '').toLowerCase();
    /* 单字查询不判：搜「周」这类词，命中歌手和命中歌名的概率一样高 */
    if (!q2 || q2.length < 2 || !list.length) return false;
    var nA = 0, nN = 0;
    for (var i = 0; i < list.length; i++) {
      if (artistHit(list[i].artist, q)) nA++;
      var core = coreTitle(list[i].name);
      if (core === q2 || core.indexOf(q2) >= 0) nN++;
    }
    return nA >= 3 && (nA > nN || nA * 3 >= list.length);
  }

  /** 分页时沿用第一页的判定：第二页单独看样本太少，容易判反 */
  function isArtistQueryPage(list, keyword, page) {
    var ck = String(keyword || '').toLowerCase();
    if (page > 1 && artistModeCache[ck] !== undefined) return artistModeCache[ck];
    var r = isArtistQuery(list, keyword);
    if (page <= 1) artistModeCache[ck] = r;
    return r;
  }

  function onlyOriginals(list, q) {
    var hit = [], clean = [];
    for (var i = 0; i < list.length; i++) {
      var it = list[i];
      if (!artistHit(it.artist, q)) continue;
      hit.push(it);
      if (!it.cv) clean.push(it);
    }
    return clean.length ? clean : hit;
  }

  /**
   * 排序 →（搜歌手时）过滤 → 截断。
   * rawLen 记的是过滤前的条数：翻唱被滤掉后一页可能凑不满 30 条，
   * 上层靠它才知道上游还有下一页，不会误判成「到底了」。
   */
  function finishResults(out, keyword, page, n) {
    var list = rankResults(out, keyword);
    if (isArtistQueryPage(out, keyword, page)) list = onlyOriginals(list, keyword);
    var pageItems = list.slice(0, Math.max(n, 30));
    pageItems.rawLen = out.length;
    return pageItems;
  }

  function search(keyword, source, page, count) {
    keyword = String(keyword || '').replace(/^\s+|\s+$/g, '');
    if (!keyword) return Promise.resolve([]);
    var n = count || 30;

    function norm(a) { return a && a.length ? a : []; }

    /* 网易云（官方，236ms）+ 酷我（原生，350ms）并行拉，合并去重后统一排序。
       两边的库不一样：周杰伦这类网易云接口没版权的歌，酷我那边有原唱；
       而网易云的元数据（封面/歌词）更全。只用一个库会一半歌搜不到原唱。 */
    return Promise.all([
      neSearch(keyword, page, n).then(norm, norm.bind(null, null)),
      kwSearch(keyword, page, n).then(norm, norm.bind(null, null))
    ]).then(function (res) {
      var kw = res[1] || [];
      var ne = res[0] || [];
      var out = [];
      var seen = {};
      function push(it) {
        var k = coreTitle(it.name) + '|' +
                String(it.artist || '').toLowerCase().replace(/\s+/g, '');
        if (seen[k]) return;
        seen[k] = 1;
        out.push(it);
      }
      /* 网易云排前面：它的元数据（歌词/封面）最全，歌词页才有东西可显示。
         酷我只补位 —— 网易云库里没有的歌（翻唱多、老歌）从酷我补上，
         这些条目的歌词再用「网易云影子匹配」补（见 neShadowId）。 */
      for (var j2 = 0; j2 < ne.length; j2++) push(ne[j2]);
      for (var i2 = 0; i2 < kw.length; i2++) push(kw[i2]);
      if (!out.length) throw new Error('没搜到');
      return finishResults(out, keyword, page, n);
    }).catch(function (e1) {
      /* 两条都断了才走 gdstudio */
      return api({
        types: 'search', source: source || 'netease',
        name: keyword, count: n, pages: page || 1
      }).then(function (list) {
        var out = [];
        for (var i2 = 0; i2 < (list || []).length; i2++) {
          var it = normSong(list[i2], source);
          if (it) out.push(it);
        }
        if (!out.length) throw e1;
        return finishResults(out, keyword, page, n);
      });
    });
  }

  /** 当前档位要按什么顺序问哪些平台（洛雪 key） */
  function playKeys() {
    if (playPref === 'auto') return AUTO_ORDER.slice();
    for (var i = 0; i < PLAY_SRC.length; i++) {
      if (PLAY_SRC[i].k === playPref) {
        return PLAY_SRC[i].key ? [PLAY_SRC[i].key] : AUTO_ORDER.slice();
      }
    }
    return AUTO_ORDER.slice();
  }

  function setPlaySrc(k) {
    playPref = String(k || 'auto');
  }

  function playSrc() {
    return playPref;
  }

  function playSources() {
    return PLAY_SRC.slice();
  }

  function playSrcName(k) {
    k = String(k || playPref || 'auto');
    for (var i = 0; i < PLAY_SRC.length; i++) {
      if (PLAY_SRC[i].k === k) return PLAY_SRC[i].n;
    }
    return k;
  }

  /**
   * 取播放地址。
   *
   * 两条路：内置接口（gdstudio）和用户导入的音源。
   * 内置只剩网易云这一条 —— 别的平台它已经下架，去问也是白等一次超时，
   * 所以「自动」和「指定平台」两种档位下，要不要先问内置是不同的：
   *   顺序里有 wy  → 先问内置（网易云有版权的歌它能秒回，比走脚本快）
   *   顺序里没 wy  → 直接进音源，别浪费那一次请求
   *
   * 第一个参数既可以是 id 也可以是整首歌对象，内部统一成对象，
   * 因为自定义源要歌名歌手才能做匹配。
   */
  /** 谁先给出地址用谁；全部失败/超时再往前走（洛雪脚本偶尔会卡死几十秒） */
  function firstOk(fns, ms, label) {
    return new Promise(function (resolve, reject) {
      var pending = fns.length;
      var done = false;
      var errs = [];
      if (!pending) { reject(new Error('没有可用的音源')); return; }
      var timer = setTimeout(function () {
        if (done) return;
        done = true;
        reject(new Error((label || '音源') + '超时'));
      }, ms);
      for (var i = 0; i < fns.length; i++) {
        (function (fn) {
          Promise.resolve().then(fn).then(function (v) {
            if (done) return;
            done = true; clearTimeout(timer); resolve(v);
          }, function (e) {
            errs.push((e && e.message) || '失败');
            if (--pending === 0 && !done) {
              done = true; clearTimeout(timer);
              reject(new Error(errs.join('；')));
            }
          });
        })(fns[i]);
      }
    });
  }

  /** 给车道打标签：成功时才把标签记进 via，避免「第一条车道」冒充胜者 */
  function fnTag(tag, fn, via) {
    return function () {
      return Promise.resolve().then(fn).then(function (v) {
        via.v = tag;
        return v;
      });
    };
  }

  function url(idOrSong, source, br) {
    var song = (idOrSong && typeof idOrSong === 'object')
      ? idOrSong
      : { urlId: String(idOrSong == null ? '' : idOrSong), source: source, name: '' };
    var quality = br || 320;
    var keys = playKeys();
    var errs = [];

    /* 并行车道：酷我原生匹配 + 内置接口（网易云精确 id）同时跑，谁先回用谁。
       洛雪脚本这台机上实测 4 个平台全部 >13s 不返回，所以它只占一个 6 秒兜底位：
       能用算赚到，不能用也拖不住首播。 */
    var lane = [];
    var via = { v: '' };

    if (song.source === 'kw' && song.urlId) {
      lane.push(fnTag('kw', function () { return kwUrl(song.urlId); }, via));
    } else {
      lane.push(fnTag('kw', function () { return kwRescue(song); }, via));
      if (keys.indexOf('wy') >= 0) {
        lane.push(fnTag('gd', function () {
          return timeout(api({
            types: 'url', source: 'netease', id: song.urlId || song.id, br: quality
          }).then(function (d) {
            var u = d && d.url;
            if (!u) throw new Error('内置接口无地址');
            return String(u);
          }), 8000, '内置接口');
        }, via));
      }
    }
    lane.push(fnTag('lx', function () {
      var m = lx();
      if (!m) throw new Error('没有导入音源');
      return timeout(m.playUrl(song, quality >= 320 ? '320k' : '128k', keys).then(function (r) {
        if (!r || !r.url) throw new Error('音源没给地址');
        return String(r.url);
      }), 6000, '音源');
    }, via));

    var t0 = Date.now();
    return firstOk(lane, 9000, '取直链').then(function (u) {
      lastUrl = { via: via.v || '?', ms: Date.now() - t0, host: String(u).split('/')[2] || '' };
      return u;
    }, function (e) {
      errs.push((e && e.message) || '失败');
      throw new Error(errs.join('；'));
    });
  }

  /* 最近一次取直链走的哪条路（自检用，界面不读） */
  var lastUrl = { via: '', ms: 0, host: '' };
  function lastUrlInfo() { return lastUrl; }

  /** 换源专用：强制走某个平台重新匹配一次（酷我走原生，其它走洛雪单平台） */
  function altUrl(song, key) {
    if (key === 'kw') {
      return timeout(kwRescue(song), 8000, '酷我').then(function (u) {
        return { url: u, key: key };
      });
    }
    var m = lx();
    if (!m) return Promise.reject(new Error('没有导入音源'));
    return timeout(
      m.playUrl(song, '320k', [key]).then(function (r) {
        if (!r || !r.url) throw new Error('没给地址');
        return r.url;
      }), 8000, SRC_NAME[key] || key).then(function (u) {
        return { url: String(u), key: key };
      });
  }

  var SRC_NAME = { kw: '酷我', kg: '酷狗', tx: 'QQ', wy: '网易云', mg: '咪咕' };

  /** 换源尝试顺序：酷我最稳（原生直链），网易云第二，其余靠洛雪脚本 */
  function playOrder() {
    /* 只留两条真能用的：酷我原生 + 网易云（洛雪）。换源轮次太多，
       每次都要等超时，用户体感就是「转圈转不停」。 */
    return ['kw', 'wy'];
  }

  /** 现在哪些平台的音源真的能用（key 数组），给界面标「未接入」 */
  function lxKeys() {
    var m = lx();
    if (!m) return [];
    try { return m.availableKeys() || []; } catch (e) { return []; }
  }

  /* 酷我/其它平台的条目没有网易云 id，直接问歌词接口会被 400。
     用「歌名 + 歌手」去网易云官方搜索找一条同名的，拿它的 id 作「影子」，
     歌词和封面就都能用了。结果按 歌名|歌手 缓存，一首歌只查一次。 */
  var shadowCache = {};

  function neShadowId(song) {
    var key = String(song.name || '') + '|' + String(song.artist || '');
    if (Object.prototype.hasOwnProperty.call(shadowCache, key)) {
      return Promise.resolve(shadowCache[key]);
    }
    return timeout(neSearch(String(song.name || '') + ' ' + String(song.artist || ''), 1, 10), 6000, '影子搜索')
      .then(function (list) {
        var want = coreTitle(song.name);
        var pick = null;
        for (var i = 0; i < list.length; i++) {
          if (coreTitle(list[i].name) !== want) continue;
          if (song.artist && !artistHit(song.artist, list[i].artist)) continue;
          pick = list[i];
          break;
        }
        if (!pick && list.length) {
          for (var j = 0; j < list.length; j++) {
            if (coreTitle(list[j].name) === want) { pick = list[j]; break; }
          }
        }
        var id = pick ? String(pick.id) : '';
        shadowCache[key] = id;
        return id;
      }, function () {
        shadowCache[key] = '';
        return '';
      });
  }

  function pic(idOrSong, source, size) {
    var song = (idOrSong && typeof idOrSong === 'object')
      ? idOrSong
      : { picId: String(idOrSong == null ? '' : idOrSong), source: source };
    var src = song.source || source || 'netease';
    var id = song.picId || song.id;

    /* 洛雪单平台封面（酷我/酷狗这类只有自家 id 的走这条） */
    function byLx() {
      var m = lx();
      if (!m) return Promise.reject(new Error('无封面'));
      var s2 = {
        picId: id, id: id, urlId: song.urlId || id, source: src, lxKey: src,
        name: song.name || '', artist: song.artist || ''
      };
      return m.pic(s2).then(function (u) {
        if (!u) throw new Error('无封面');
        return u;
      });
    }
    /* gdstudio 兜底 */
    function byGd() {
      return api({ types: 'pic', source: src, id: id, size: size || 300 }).then(function (d) {
        if (d && d.url) return String(d.url);
        throw new Error('无封面');
      });
    }

    if (src === 'netease' && id) {
      return timeout(neDetail(id), 6000, '封面')
        .then(function (u) { return sized(u, size || 200); })
        .catch(function () { return byLx(); })
        .catch(function () { return byGd(); });
    }
    /* 别的平台：先用影子 id 去网易云要封面（最全），不行再问洛雪/内置 */
    return neShadowId(song).then(function (sid) {
      if (!sid) throw new Error('无影子');
      return timeout(neDetail(sid), 6000, '封面')
        .then(function (u) { return sized(u, size || 200); });
    }).catch(function () { return byLx(); }).catch(function () { return byGd(); });
  }

  /* 网易云 CDN 支持 ?param=NxN 取缩略图。album.picUrl 动辄 2160×2160
     （单张 200KB+），列表里几十张封面全下原图，TV 的 GPU 还要逐张
     降采样 —— 又慢又占显存。按真实显示尺寸取（列表 200、大封面 400）
     就够清楚，把大图留给详情页。 */
  function sized(u, n) {
    u = String(u || '');
    if (!u || !/music\.126\.net/.test(u) || u.indexOf('param=') >= 0) return u;
    return u + (u.indexOf('?') >= 0 ? '&' : '?') + 'param=' + n + 'y' + n;
  }

  function lyric(idOrSong, source) {
    var song = (idOrSong && typeof idOrSong === 'object')
      ? idOrSong
      : { lyricId: String(idOrSong == null ? '' : idOrSong), source: source };
    var src = song.source || source || 'netease';
    var id = song.lyricId || song.id;

    function byGd() {
      return api({ types: 'lyric', source: src, id: id }).then(function (d) {
        var lrc = (d && (d.lyric || d.lrc)) ? String(d.lyric || d.lrc) : '';
        if (!lrc) throw new Error('无歌词');
        return {
          lrc: lrc,
          tlrc: (d && (d.tlyric || d.tlrc)) ? String(d.tlyric || d.tlrc) : ''
        };
      });
    }
    function byLx() {
      var m = lx();
      if (!m) return Promise.reject(new Error('无歌词'));
      var s2 = {
        lyricId: id, id: id, urlId: song.urlId || id, source: src, lxKey: src,
        name: song.name || '', artist: song.artist || ''
      };
      return m.lyric(s2).then(function (r) {
        if (!r || !r.lrc) throw new Error('无歌词');
        return { lrc: r.lrc, tlrc: r.tlrc || '' };
      });
    }

    if (src === 'netease' && id) {
      return timeout(neLyric(id), 6000, '歌词')
        .catch(function () { return byLx(); })
        .catch(function () { return byGd(); });
    }
    /* 别的平台：影子 id 去网易云拿歌词（400 那种错就不会再出现），
       拿不到再问洛雪脚本，最后才用内置接口 */
    return neShadowId(song).then(function (sid) {
      if (!sid) throw new Error('无影子');
      return timeout(neLyric(sid), 6000, '歌词');
    }).catch(function () { return byLx(); }).catch(function () { return byGd(); });
  }

  /* ---------- LRC 解析 ---------- */

  var RE_LINE = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]/g;

  /**
   * 把 LRC 拆成 [{ t: 毫秒, s: 文本 }]，按时间升序。
   * 一行歌词可能挂多个时间戳（[00:12][01:20]副歌），所以每个戳都要出条。
   * 纯元信息行（作词/作曲/编曲）保留 —— 用户就爱看这个。
   */
  function parseLrc(text) {
    var lines = String(text || '').split(/\r?\n/);
    var out = [];
    for (var i = 0; i < lines.length; i++) {
      var line = lines[i];
      if (!line) continue;
      RE_LINE.lastIndex = 0;
      var stamps = [];
      var m;
      while ((m = RE_LINE.exec(line))) {
        var min = parseInt(m[1], 10) || 0;
        var sec = parseInt(m[2], 10) || 0;
        var frac = m[3] ? parseInt(m[3], 10) : 0;
        if (m[3] && m[3].length === 2) frac *= 10;
        if (m[3] && m[3].length === 1) frac *= 100;
        stamps.push((min * 60 + sec) * 1000 + frac);
      }
      if (!stamps.length) continue;
      var body = line.replace(RE_LINE, '').replace(/^\s+|\s+$/g, '');
      if (!body) continue;
      for (var j = 0; j < stamps.length; j++) {
        out.push({ t: stamps[j], s: body });
      }
    }
    out.sort(function (a, b) { return a.t - b.t; });
    return out;
  }

  /** 二分找当前时间对应的行号；没有歌词返回 -1 */
  function lineAt(lines, ms) {
    if (!lines || !lines.length) return -1;
    var lo = 0;
    var hi = lines.length - 1;
    var ans = -1;
    while (lo <= hi) {
      var mid = (lo + hi) >> 1;
      if (lines[mid].t <= ms) { ans = mid; lo = mid + 1; }
      else hi = mid - 1;
    }
    return ans;
  }

  function fmt(sec) {
    sec = Math.max(0, Math.floor(Number(sec) || 0));
    var m = Math.floor(sec / 60);
    var s = sec % 60;
    return (m < 10 ? '0' : '') + m + ':' + (s < 10 ? '0' : '') + s;
  }

  /** 界面用的源列表（内置搜索源，只有真能用的） */
  function sources() {
    return SOURCES.slice();
  }

  /** 自定义音源的状态，给界面显示「已接入 N 个源」 */
  function lxStatus() {
    var m = lx();
    if (!m) return { ready: false, loading: false, keys: [], ok: 0, total: 0 };
    var s = m.snapshot();
    var ok = 0;
    for (var i = 0; i < (s.items || []).length; i++) {
      if (s.items[i].ok) ok++;
    }
    return {
      ready: !!s.loaded,
      loading: !!s.loading,
      keys: (s.sources || []).map(function (x) { return x.key; }),
      ok: ok,
      total: (s.items || []).length
    };
  }

  return {
    HOST: HOST,
    SOURCES: SOURCES,
    sources: sources,
    /* 播放音源（直链平台） */
    PLAY_SRC: PLAY_SRC,
    playSources: playSources,
    playSrc: playSrc,
    playSrcName: playSrcName,
    playOrder: playOrder,
    lastUrlInfo: lastUrlInfo,
    altUrl: altUrl,
    setPlaySrc: setPlaySrc,
    lxKeys: lxKeys,
    lxStatus: lxStatus,
    search: search,
    url: url,
    pic: pic,
    lyric: lyric,
    parseLrc: parseLrc,
    lineAt: lineAt,
    fmt: fmt
  };
})();
