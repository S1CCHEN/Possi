/* ==========================================================================
   Possi · api.js
   本地设置 + 数据源适配层
   - 苹果CMS(macCMS10)：ac=videolist / ac=detail
   - TVBox 配置：sites / lives（饭太硬等源仓库）
   - 直播源：m3u / txt 频道列表
   - WebDAV：PROPFIND 列目录（飞牛 NAS 等），优先走 Android 原生桥
   - 离线演示：data.js 内置片库
   ========================================================================== */

window.PossiAPI = (function () {
  'use strict';

  var KEY = 'possi.prefs.v1';
  var LEGACY_KEY = 'polaris.prefs.v1';

  var DEFAULTS = {
    motion: true,
    safeArea: true,
    theme: '深色',
    fontScale: '标准',
    quality: '自动',
    /* 缓冲预载上限（秒）：8 / 15 / 25 / 40，落到播放器 LoadControl */
    buffer: 25,
    /* 字幕字号（sp）：18 / 20 / 24 / 28 */
    subSize: 20,
    /* 界面特效（2026-10-29 改版，复刻参考版三档）：
       自动 = 按内核实测选档；完整特效 = GPU 毛玻璃全开；兼容模式 = 特效全关 + 滚动瞬移。
       旧值「高 / 中 / 低」在 getPrefs 里一次性迁移过来。 */
    fx: '自动',
    /* 性能优化（三档）：只动资源预算 —— 预加载窗口、滚动动画时长、海报解码宽度 */
    perf: '自动',
    /* 图形兼容（三档）：自动 = 系统默认图层；开启 = 强制 WebView 硬件层；
       关闭 = 软件渲染。只在驱动异常 / 花屏时用，原生侧落 SharedPreferences */
    hwAccel: '自动',
    /* 启动页：开机 / 冷启动后直接落到哪个页面（首页 / 放映厅 / 云盘） */
    startPage: '首页',
    /* 海报墙（首页）：关掉 = 首页整页不渲染（不拉剧照、不建海报行、不跑轮播），
       启动直接落放映厅。低配机器靠这个省掉最重的一屏。 */
    homeWall: true,
    api: '',
    tvbox: 'http://www.饭太硬.cc/tv',
    siteKey: '',
    kernel: 'Media3',
    posterRatio: 'auto',
    /* 首页海报推荐：豆瓣热播（默认）/ 站点推荐 */
    homePoster: '豆瓣热播',
    /* 首页底部海报展示：开=现在的样子（继续观看 + 豆瓣/站点海报行）；
       关=主页只留上半屏剧照轮播，底部整块海报区收起 */
    posterRail: true,
    /* 文字清晰：开=去掉首页小字的模糊投影、半透明白提成实白，body 挂 crisp-text。
       投影/老电视上小字被 text-shadow 光晕和半透明字色糊掉时用（见 fx.css 末尾）。 */
    crispText: false,
    /* 画面缩放方式：默认 / 16:9 / 4:3 / 填充 / 原始 / 裁剪（播放器里生效） */
    screenScale: '默认',
      /* 弹幕接口模板。占位符两种：
         {url} → 按视频直链反查；{title} → 按片名搜索剧集再取弹幕。
         留空则用内置候选列表（几个公共弹幕库按顺序试，谁先有弹幕用谁）。 */
      danmakuApi: '',
    /* 弹幕字号（sp）：15 / 17 / 20 / 24 */
    danmakuSize: 17,
    /* 弹幕源：勾了哪几个就联合请求哪几个（合并去重）。全关 = 只用内置候选顺序兜底 */
    danmakuSrc: { dmku: true, danmuicu: true, lyz: true, uxi: true },
    /* 记录继续观看：退出播放器时记进度，首页出「继续观看」行 */
    resumeOn: true,
    /* 多仓：源仓库列表 [{id,name,url}] 与当前选中的 id。
       老版本只存了单个 tvbox 字符串，启动时 migrateRepos() 会补成一条。 */
    repos: null,
    repoId: '',
    hwDecode: true,
    autoPlay: true,
    /* 图片缓存（跟原生 SharedPreferences 同步）：关掉 = 不跨会话保留 */
    imgCache: true,
    /* 缓存保留天数：0 = 永久 */
    cacheDays: 7,
    /* 开机自启（跟原生 SharedPreferences 同步） */
    bootStart: false,
    /* 引导页看过没有 */
    guideDone: false,
    davUrl: '',
    davUser: '',
    davPass: '',
    davMusic: '/音乐'
  };

  var UA_BROWSER = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
    '(KHTML, like Gecko) Chrome/126.0 Safari/537.36';
  var UA_TVBOX = 'okhttp/3.15.3';

  /* 聚合搜索的短时缓存：关键词 → { t, groups }。
     电视上同一个词反复搜很常见（搜错了返回再搜、换季重搜），
     2 分钟内直接复用上次结果，不用把几十个站点再问一遍 */
  var SEARCH_CACHE = {};

  /* ---------------- 原生异步网络桥 ----------------
     同步 @JavascriptInterface 会阻塞 WebView 的 JS 线程（开屏动画会卡住），
     所以原生侧立即返回，结果通过 window.__possiNetDone(id, text) 回传。 */

  var netSeq = 0;
  var netPending = {};

  function nativeNet(method, args, timeoutSec) {
    return new Promise(function (resolve, reject) {
      var bridge = window.PossiNative;
      if (!bridge || typeof bridge[method] !== 'function') {
        reject(new Error('native bridge unavailable'));
        return;
      }
      var id = 'n' + (++netSeq);
      /* 上限从 120 提到 300：网盘源（百度/夸克）首次播放会等人扫码登录，180 秒够用 */
      var sec = Math.max(3, Math.min(300, timeoutSec || 20));
      var timer = setTimeout(function () {
        if (!netPending[id]) return;
        delete netPending[id];
        reject(new Error('timeout'));
      }, sec * 1000 + 2500);
      netPending[id] = { resolve: resolve, reject: reject, timer: timer };
      try {
        bridge[method].apply(bridge, args.concat([id]));
      } catch (e) {
        clearTimeout(timer);
        delete netPending[id];
        reject(e);
      }
    });
  }

  window.__possiNetDone = function (id, text) {
    var slot = netPending[id];
    if (!slot) return;
    delete netPending[id];
    clearTimeout(slot.timer);
    var raw = String(text === null || text === undefined ? '' : text);
    if (raw.indexOf('__ERROR__:') === 0) {
      slot.reject(new Error(raw.slice(10) || 'native net error'));
    } else {
      slot.resolve(raw);
    }
  };

  /* ---------------- 设置 ---------------- */

  function getPrefs() {
    var raw = null;
    try {
      raw = window.localStorage.getItem(KEY);
      if (!raw) raw = window.localStorage.getItem(LEGACY_KEY);
    } catch (e) { raw = null; }
    var prefs = {};
    for (var k in DEFAULTS) {
      if (Object.prototype.hasOwnProperty.call(DEFAULTS, k)) prefs[k] = DEFAULTS[k];
    }
    if (raw) {
      try {
        var saved = JSON.parse(raw);
        for (var key in saved) {
          if (Object.prototype.hasOwnProperty.call(saved, key)) prefs[key] = saved[key];
        }
      } catch (e) { /* ignore */ }
    }
    /* 2026-10-29 迁移：fx 原来是「高 / 中 / 低」，现在改成
       「自动 / 完整特效 / 兼容模式」。中档就是现在这套烘焙模糊，正好等于「自动」
       在 Chrome 76 以下内核上的落点，所以 中 → 自动、高 → 完整特效、低 → 兼容模式。
       幂等：迁过一次就再也匹配不上。 */
    if (prefs.fx === '高') prefs.fx = '完整特效';
    else if (prefs.fx === '中') prefs.fx = '自动';
    else if (prefs.fx === '低') prefs.fx = '兼容模式';
    /* 「低配模式」这一档已下线（改成设置里的「海报墙（首页）」开关），
       老机器上残留的档位值迁回「自动」，不然设置行会显示一个不存在的档位 */
    if (prefs.fx === '低配模式') prefs.fx = '自动';
    return prefs;
  }

  function savePrefs(prefs) {
    try { window.localStorage.setItem(KEY, JSON.stringify(prefs)); } catch (e) { /* ignore */ }
  }

  /* ---------------- 网络：优先原生桥，其次 fetch ---------------- */

  function timeoutFetch(url, opts, ms) {
    opts = opts || {};
    var ctrl = window.AbortController ? new AbortController() : null;
    var timer = null;
    return new Promise(function (resolve, reject) {
      timer = setTimeout(function () {
        if (ctrl) ctrl.abort();
        reject(new Error('timeout'));
      }, ms || 12000);
      fetch(url, {
        method: opts.method || 'GET',
        headers: opts.headers || {},
        body: opts.body,
        signal: ctrl ? ctrl.signal : undefined
      }).then(function (res) {
        clearTimeout(timer);
        if (!res.ok) throw new Error('http ' + res.status);
        return res.text();
      }).then(resolve).catch(function (err) {
        clearTimeout(timer);
        reject(err);
      });
    });
  }

  function httpText(url, ua, timeoutSec) {
    if (!/^https?:\/\//i.test(url || '')) {
      return Promise.reject(new Error('地址必须以 http(s):// 开头'));
    }
    if (window.PossiNative && window.PossiNative.httpGetAsync) {
      return nativeNet('httpGetAsync', [url, ua || UA_BROWSER, timeoutSec || 20], timeoutSec || 20);
    }
    if (window.PossiNative && window.PossiNative.httpGet) {
      try {
        var raw = window.PossiNative.httpGet(url, ua || UA_BROWSER, timeoutSec || 20);
        if (raw && raw.indexOf('__ERROR__:') === 0) {
          return Promise.reject(new Error(raw.slice(10) || 'native http error'));
        }
        return Promise.resolve(String(raw || ''));
      } catch (e) {
        return Promise.reject(e);
      }
    }
    if (!window.fetch) return Promise.reject(new Error('当前环境不支持网络请求'));
    return timeoutFetch(url, { headers: { 'Accept': '*/*' } }, (timeoutSec || 20) * 1000);
  }

  function httpJson(url, ua, timeoutSec) {
    return httpText(url, ua, timeoutSec || 20).then(function (text) {
      var raw = String(text || '').replace(/^\uFEFF/, '').replace(/^\s+/, '');
      if (raw.charAt(0) === '<') {
        var cands = extractCandidates(raw, url);
        var err = new Error('该地址返回的是网页而不是数据接口');
        err.candidates = cands;
        throw err;
      }
      try {
        return JSON.parse(raw);
      } catch (e) {
        var e2 = new Error('返回内容不是合法 JSON');
        e2.candidates = extractCandidates(raw, url);
        throw e2;
      }
    });
  }

  function extractCandidates(text, exclude) {
    var out = [];
    var seen = {};
    var m;
    function accept(u) {
      u = String(u || '').replace(/&amp;/g, '&').replace(/^\s+|\s+$/g, '');
      if (!/^https?:\/\//i.test(u)) return '';
      if (exclude && u.replace(/\/+$/, '') === String(exclude).replace(/\/+$/, '')) return '';
      // 仓库主页（github.com/xxx/TV）不是配置，跳过；raw / releases 才是
      if (/^https?:\/\/(github\.com|gitee\.com|gitlab\.com|jihulab\.com)\//i.test(u) &&
          !/\/(raw|releases|-\/raw)\//i.test(u) && !/\.(json|txt|m3u)(\?|$)/i.test(u)) return '';
      if (/\.(png|jpe?g|gif|webp|css|js|ico|svg)(\?|$)/i.test(u) && !/tvbox|json|\.bmp/i.test(u)) return '';
      if (/(googletagmanager|baidu\.com|quark\.cn|henghost|ksust|zstatic|gimg)/i.test(u)) return '';
      if (/(json|tvbox|api\.php|\/tv\/?$)/i.test(u) || /\.(json|txt|m3u|bmp)(\?|$)/i.test(u)) return u;
      return '';
    }
    function add(u, name) {
      var ok = accept(u);
      if (!ok) return;
      if (seen[ok]) return;
      seen[ok] = 1;
      out.push({ url: ok, name: String(name || '').replace(/\s+/g, ' ').slice(0, 24) });
    }

    // 饭太硬这类导航页：<div class="copy-btn" data-clipboard-text="URL"><span>名字</span></div>
    var reCopy = /data-clipboard-text\s*=\s*["']([^"']+)["']([\s\S]{0,400})/gi;
    while ((m = reCopy.exec(text))) {
      var label = /<span[^>]*>\s*([^<]{1,40})\s*<\/span>/i.exec(m[2]) ||
                  /<h3[^>]*>\s*([^<]{1,40})\s*<\/h3>/i.exec(m[2]) ||
                  /title\s*=\s*["']([^"']{1,40})["']/i.exec(m[2]);
      add(m[1], label ? label[1] : '');
    }

    var re = /(?:data-url|href|src)\s*=\s*["']([^"']+)["']/gi;
    while ((m = re.exec(text))) add(m[1]);

    // 页面里的纯文本 URL（含被转义的）
    var re2 = /(https?:\/\/[^\s"'<>\\]+)/gi;
    while ((m = re2.exec(text))) add(m[1]);
    return out.slice(0, 14);
  }

  /* ---------------- 苹果CMS ---------------- */

  function absUrl(u, base) {
    if (!u) return '';
    if (/^https?:\/\//i.test(u)) return u;
    if (u.indexOf('//') === 0) return 'https:' + u;
    var origin = (/^(https?:\/\/[^\/]+)/i.exec(base || '') || [])[1] || '';
    if (u.charAt(0) === '/') return origin + u;
    return origin ? (origin + '/' + u.replace(/^\/+/, '')) : u;
  }

  /**
   * CatVod 的「URL 带请求头」写法：
   *   https://img3.doubanio.com/xxx.jpg@Referer=https://api.douban.com/@User-Agent=Mozilla/5.0...
   * 这种串直接拿去请求会被当成路径的一部分（豆瓣回 418、片源回 404），
   * 必须先按 @Referer= / @User-Agent= 拆开，头单独带上。
   */
  function splitCatvodUrl(raw) {
    var s = String(raw || '');
    var out = { url: s, referer: '', ua: '' };
    var marks = ['@Referer=', '@referer=', '@User-Agent=', '@user-agent=', '@Origin='];
    var cut = -1;
    for (var i = 0; i < marks.length; i++) {
      var p = s.indexOf(marks[i]);
      if (p > 0 && (cut < 0 || p < cut)) cut = p;
    }
    if (cut < 0) return out;
    out.url = s.slice(0, cut);
    var parts = s.slice(cut + 1).split('@');
    for (var j = 0; j < parts.length; j++) {
      var eq = parts[j].indexOf('=');
      if (eq <= 0) continue;
      var k = parts[j].slice(0, eq).toLowerCase();
      var v = parts[j].slice(eq + 1);
      if (k === 'referer') out.referer = v;
      else if (k === 'user-agent') out.ua = v;
    }
    return out;
  }

  /** 把 referer / ua 拼成原生播放器要的头字符串 */
  function headerText(referer, ua) {
    var lines = [];
    if (referer) lines.push('Referer: ' + referer);
    if (ua) lines.push('User-Agent: ' + ua);
    return lines.join('\r\n');
  }

  /** 拆线路：苹果CMS 的 vod_play_from / vod_play_url 用 $$$ 分隔多条线路 */  function parseLines(v) {
    var froms = String(v.vod_play_from || '').split('$$$');
    var groups = String(v.vod_play_url || '').split('$$$');
    var lines = [];
    for (var g = 0; g < groups.length; g++) {
      var fromName = froms[g] || ('线路 ' + (g + 1));
      var eps = [];
      var parts = String(groups[g] || '').split('#');
      for (var i = 0; i < parts.length; i++) {
        var ep = parts[i];
        if (!ep) continue;
        var cut = ep.lastIndexOf('$');
        var name = cut > 0 ? ep.slice(0, cut) : ('第 ' + (i + 1) + ' 集');
        var url = cut > 0 ? ep.slice(cut + 1) : ep;
        if (!url) continue;
        var sp = splitCatvodUrl(url);
        eps.push({
          name: name || ('第 ' + (i + 1) + ' 集'),
          url: sp.url,
          referer: sp.referer,
          ua: sp.ua,
          header: headerText(sp.referer, sp.ua),
          from: fromName,
          isUrl: /^https?:\/\//i.test(sp.url),
          direct: /\.(m3u8|mp4|mkv|flv|ts|mov|avi|webm|m4v)(\?|#|$)/i.test(sp.url)
        });
      }
      if (eps.length) lines.push({ from: fromName, eps: eps });
    }
    /* 直链线路优先：量子这类站的第一条线路给的是 share 网页（要解析），
       第二条才是真 m3u8；按「直链比例」排序后默认用能直接播的那条 */
    lines.sort(function (a, b) {
      return directRatio(b.eps) - directRatio(a.eps);
    });
    return lines;
  }

  function directRatio(eps) {
    if (!eps || !eps.length) return 0;
    var n = 0;
    for (var i = 0; i < eps.length; i++) if (eps[i].direct) n++;
    return n / eps.length;
  }

  function parseEpisodes(v) {
    var lines = parseLines(v);
    if (!lines.length) return [];
    return lines[0].eps.slice();
  }

  function mapMacCMS(v, base, site) {
    var lines = parseLines(v);
    var episodes = lines.length ? lines[0].eps.slice() : [];
    var pic = splitCatvodUrl(v.vod_pic || '');
    var item = {
      id: 'maccms-' + (v.vod_id || v.vod_name || Math.random()),
      title: v.vod_name || '未命名',
      original: v.vod_sub || v.vod_en || '',
      year: String(v.vod_year || ''),
      genre: v.type_name || v.vod_class || '影片',
      type: v.type_name || '影片',
      rating: v.vod_score || '',
      heat: v.vod_hits || '',
      pic: absUrl(pic.url, base),
      picRef: pic.referer || '',
      remarks: v.vod_remarks || '',
      area: v.vod_area || '',
      director: v.vod_director || '',
      actors: v.vod_actor || '',
      desc: String(v.vod_blurb || v.vod_content || '').replace(/<[^>]+>/g, '').slice(0, 120),
      episodes: episodes,
      lines: lines,
      url: (episodes.length && episodes[0].direct) ? episodes[0].url : '',
      colors: ['#3a4a5e', '#10141c'],
      source: 'maccms',
      base: base,
      vodId: v.vod_id
    };
    if (site) {
      item.siteKey = site.key || '';
      item.siteName = site.name || '';
      item.siteKind = site.kind || 'cms';
    }
    return item;
  }

  function cmsUrl(base, action, extra) {
    return base + (base.indexOf('?') === -1 ? '?' : '&') + 'ac=' + action + extra;
  }

  /* 搜索单站超时 10 秒就够：CMS 接口正常都是 1~2 秒回，
     20 秒还没响的基本就是死了，白等 20 秒把整屏结果都拖没 */
  function cmsSearch(api, kw, siteName) {
    var url = cmsUrl(api, 'videolist', '&wd=' + encodeURIComponent(kw || '')) +
      '&limit=30&page=1';
    return httpJson(url, UA_TVBOX, 10).then(function (json) {
      var list = (json && (json.list || (json.data && json.data.list))) || [];
      var items = list.map(function (v) { return mapMacCMS(v, api); });
      return items;
    }).then(function (items) {
      return { items: items, source: 'maccms', sourceName: siteName || '', error: null };
    });
  }

  function cmsDetail(item) {
    if (!item || !item.base || !item.vodId) return Promise.reject(new Error('缺少接口信息'));
    var url = cmsUrl(item.base, 'detail', '&ids=' + encodeURIComponent(item.vodId));
    return httpJson(url, UA_TVBOX).then(function (json) {
      var list = (json && (json.list || (json.data && json.data.list))) || [];
      if (!list.length) return item;
      var mapped = mapMacCMS(list[0], item.base);
      mapped.base = item.base;
      mapped.vodId = item.vodId;
      return mapped;
    });
  }

  function cmsLatest(api, page) {
    var url = cmsUrl(api, 'videolist', '&limit=24&page=' + (page || 1));
    return httpJson(url, UA_TVBOX).then(function (json) {
      var list = (json && (json.list || (json.data && json.data.list))) || [];
      return list.map(function (v) { return mapMacCMS(v, api); });
    });
  }

  /* ---------------- 配置解码 ----------------
     饭太硬 / 影视仓 的“源仓库”经常把 JSON 藏起来：
       - 伪装成图片：JPEG/BMP 二进制后面直接拼 Base64 的 JSON
       - Content-Type 谎报成 image/jpeg，内容却是明文 JSON
     所以这里不能信任 Content-Type，要先把正文还原成 JSON 文本。 */

  function b64ToText(b64) {
    var s = String(b64 || '').replace(/[\r\n\t]/g, '').replace(/\s+/g, '');
    if (!s || !window.atob) return '';
    var bin = window.atob(s);
    var bytes = [];
    var i;
    for (i = 0; i < bin.length; i++) bytes.push(bin.charCodeAt(i) & 0xff);
    if (window.TextDecoder) {
      try { return new window.TextDecoder('utf-8').decode(new Uint8Array(bytes)); } catch (e) { /* fallthrough */ }
    }
    var out = '';
    i = 0;
    while (i < bytes.length) {
      var b = bytes[i];
      var c = 0;
      var n = 0;
      if (b < 0x80) { c = b; n = 1; }
      else if ((b & 0xE0) === 0xC0) { c = b & 0x1F; n = 2; }
      else if ((b & 0xF0) === 0xE0) { c = b & 0x0F; n = 3; }
      else if ((b & 0xF8) === 0xF0) { c = b & 0x07; n = 4; }
      else { out += '\uFFFD'; i++; continue; }
      if (i + n > bytes.length) break;
      for (var k = 1; k < n; k++) c = (c << 6) | (bytes[i + k] & 0x3F);
      out += String.fromCharCode(c);
      i += n;
    }
    return out;
  }

  /* ---------------- 宽容 JSON ----------------
     TVBox 生态的配置几乎都带 JS 风格注释（Fastjson 默认放行），
     直接用 JSON.parse 会整体失败，于是站点列表 / 搜索全废。
     这里先把字符串外的行注释、块注释、尾逗号去掉，再解析。 */
  function stripLooseJson(text) {
    var t = String(text || '').replace(/^\uFEFF/, '');
    var out = '';
    var i = 0;
    var n = t.length;
    var inStr = false;
    var esc = false;
    while (i < n) {
      var c = t.charAt(i);
      if (inStr) {
        out += c;
        if (esc) esc = false;
        else if (c === '\\') esc = true;
        else if (c === '"') inStr = false;
        i++;
        continue;
      }
      if (c === '"') { inStr = true; out += c; i++; continue; }
      if (c === '/' && t.charAt(i + 1) === '/') {
        var j = t.indexOf('\n', i);
        i = j < 0 ? n : j;
        continue;
      }
      if (c === '/' && t.charAt(i + 1) === '*') {
        var k = t.indexOf('*/', i);
        i = k < 0 ? n : k + 2;
        continue;
      }
      out += c;
      i++;
    }
    return out.replace(/,\s*([}\]])/g, '$1');
  }

  function parseLooseJson(text) {
    var raw = String(text || '').replace(/^\uFEFF/, '').replace(/^\s+/, '');
    if (!raw) return null;
    try { return JSON.parse(raw); } catch (e) { /* 继续尝试 */ }
    try { return JSON.parse(stripLooseJson(raw)); } catch (e2) { /* ignore */ }
    var i = raw.indexOf('{');
    var j = raw.lastIndexOf('}');
    if (i >= 0 && j > i) {
      try { return JSON.parse(stripLooseJson(raw.slice(i, j + 1))); } catch (e3) { /* ignore */ }
    }
    return null;
  }

  function decodeConfigText(text) {
    var raw = String(text || '');
    var t = raw.replace(/^\uFEFF/, '').replace(/^\s+/, '');
    if (t.charAt(0) === '{' || t.charAt(0) === '[') return t;
    // 图片 + 尾部 Base64
    var tail = /([A-Za-z0-9+\/=]{200,})\s*$/.exec(raw);
    if (tail) {
      try {
        var d = b64ToText(tail[1]);
        var idx = d.indexOf('{');
        if (idx >= 0) return d.slice(idx);
      } catch (e) { /* ignore */ }
    }
    // 整段 Base64
    var compact = t.replace(/\s+/g, '');
    if (/^[A-Za-z0-9+\/=]{200,}$/.test(compact)) {
      try {
        var d2 = b64ToText(compact);
        var idx2 = d2.indexOf('{');
        if (idx2 >= 0) return d2.slice(idx2);
      } catch (e2) { /* ignore */ }
    }
    return '';
  }

  /* ---------------- TVBox 配置 ---------------- */

  function cacheBust(url) {
    var u = String(url || '');
    if (!u || u.indexOf('?') > 0) return u;
    return u;
  }

  function parseRepo(json) {
    var repos = [];
    var raw = (json && json.urls) || [];
    for (var i = 0; i < raw.length; i++) {
      var r = raw[i] || {};
      var u = String(r.url || '');
      if (!/^https?:\/\//i.test(u)) continue;
      repos.push({ name: String(r.name || ('仓库 ' + (i + 1))), url: u, key: 'repo-' + i });
    }
    return {
      kind: 'repo',
      name: String(json.name || '多仓配置'),
      spider: '',
      sites: [],
      lives: [],
      repos: repos,
      raw: json
    };
  }

  /** 配置里的 ext 可能是字符串，也可能是对象（饭太硬里大量是 {"Cloud-drive":"..."}）。
      原生桥的 String 参数会把对象变成 "[object Object]"，站点的 init 拿到就解析不了，
      所以解析配置时统一序列化成字符串。 */
  function extText(ext) {
    if (ext === null || ext === undefined) return '';
    if (typeof ext === 'object') {
      try { return JSON.stringify(ext); } catch (e) { return ''; }
    }
    return String(ext);
  }

  function parseTVBox(json, base) {
    var spider = String((json && json.spider) || '');
    var rawSites = (json && json.sites) || [];
    var sites = [];
    var skipped = 0;
    for (var i = 0; i < rawSites.length; i++) {
      var s = rawSites[i] || {};
      var api = String(s.api || '');
      var type = parseInt(s.type, 10);
      if (isNaN(type)) type = /^https?:/i.test(api) ? 1 : 3;
      var isHttp = /^https?:\/\//i.test(api);
      var canCms = isHttp && (type === 0 || type === 1);
      /* type=3 + http api 的是 drpy（api 指向 drpy2.min.js）：要有 JS 引擎才跑得动，
         本壳的加固包只认 csp_ 类名，标出来但不让它参与搜索，免得每次白等超时 */
      var isJs = !canCms && isHttp && !!spider;
      var canSpider = !canCms && !isJs && !!spider && (type === 3 || type === 4 || !isHttp);
      if (!canCms && !canSpider && !isJs) { skipped++; continue; }
      var searchable = canCms || canSpider;
      if (s.searchable === 0 || s.searchable === '0') searchable = false;
      sites.push({
        key: String(s.key || ('site-' + i)),
        name: String(s.name || ('站点 ' + (i + 1))),
        api: api,
        type: type,
        ext: extText(s.ext),
        kind: canCms ? 'cms' : (isJs ? 'js' : 'spider'),
        /* 站点自己带一份 spider 地址：搜索/详情是拿站点去调的，
           调用方手里只有 site 对象，不带上就得一路把顶层 spider 传下去 */
        spider: canSpider ? spider : '',
        searchable: isJs ? false : searchable,
        quick: s.quickSearch !== 0,
        note: canCms
          ? '苹果CMS 接口 · 可直连'
          : (isJs ? 'drpy JS 源 · 需要 JS 引擎，本壳暂不支持' : 'spider 内核 · 本地解析')
      });
    }
    var rawLives = (json && json.lives) || [];
    var lives = [];
    /* 第二种形态：lives 直接就是频道表（饭太硬 / 部分影视仓配置）
       [{ group:'央视', name:'CCTV-1', url:'http://...', logo:'' }, ...]
       和「直播源」形态的区别只有一个：带 group 的是频道，不带的才是 m3u/txt 源 */
    var liveChannels = [];
    for (var j = 0; j < rawLives.length; j++) {
      var l = rawLives[j] || {};
      var lurl = String(l.url || '');
      if (!/^https?:\/\//i.test(lurl)) continue;
      if (l.group) {
        liveChannels.push({
          id: 'cfgch-' + (liveChannels.length + 1),
          name: String(l.name || ('频道 ' + (liveChannels.length + 1))),
          group: String(l.group || '直播'),
          url: lurl,
          logo: String(l.logo || ''),
          ua: l.ua || ''
        });
        continue;
      }
      lives.push({
        key: String(l.key || ('live-' + j)),
        name: String(l.name || ('直播源 ' + (j + 1))),
        url: lurl,
        ua: l.ua || '',
        epg: l.epg || '',
        logo: l.logo || '',
        playerType: l.playerType || ''
      });
    }
    return {
      kind: 'config',
      name: String(json.name || '源仓库'),
      spider: spider,
      sites: sites,
      lives: lives,
      liveChannels: liveChannels,
      skipped: skipped,
      headers: json.headers || {},
      parses: json.parses || [],
      raw: json
    };
  }

  /* ---------------- 源仓库配置缓存 ----------------
     冷启动时把「读配置」这一趟网络省掉：配置本身不大（十几 KB），
     但地址经常要 1~3 秒，遇上源站抽风还会拖到超时，开屏就一直转圈。
     命中缓存先返回，网络请求放后台刷新下一次的缓存（force=真正点「刷新」时跳过读缓存）。 */
  var CFG_CACHE_PREFIX = 'possi:cfg:v1:';
  var CFG_CACHE_TTL = 3 * 24 * 60 * 60 * 1000;

  function cfgCacheRead(url) {
    try {
      var raw = window.localStorage.getItem(CFG_CACHE_PREFIX + url);
      if (!raw) return null;
      var wrap = JSON.parse(raw);
      if (!wrap || !wrap.cfg) return null;
      if (Date.now() - (wrap.at || 0) > CFG_CACHE_TTL) return null;
      return wrap.cfg;
    } catch (e) { return null; }
  }

  function cfgCacheWrite(url, cfg) {
    if (!cfg || (!cfg.sites && !cfg.repos)) return;
    try {
      /* 解析完的 cfg 还挂着整份原始 JSON（raw，饭太硬那份几百 KB），
         解析之后就没人再用它了，存进缓存纯属白占配额，剔掉再写 */
      var slim = {};
      for (var k in cfg) {
        if (!Object.prototype.hasOwnProperty.call(cfg, k) || k === 'raw') continue;
        slim[k] = cfg[k];
      }
      window.localStorage.setItem(CFG_CACHE_PREFIX + url,
        JSON.stringify({ at: Date.now(), cfg: slim }));
    } catch (e) { /* 配额满了就放弃缓存 */ }
  }

  function loadTVBoxConfig(url, opts) {
    if (!url) return Promise.reject(new Error('未配置源仓库地址'));
    var force = !!(opts && opts.force);

    function readConfig(text, from, hop) {
      var jsonText = decodeConfigText(text);
      if (jsonText) {
        var json = parseLooseJson(jsonText);
        if (json) {
          if (json.urls && json.urls.length) return parseRepo(json);
          if (json.sites && json.sites.length) return parseTVBox(json, from);
          if (json.spider) {
            throw new Error('这个配置只有 spider，没有站点列表（可能要多仓/子仓库）');
          }
          throw new Error('配置里没有 sites / lives');
        }
      }

      // 有些中转（gh-proxy / ghfast）先返回一个 JS 跳转页，跟一次
      var jsRedir = /window\.location\.replace\(\s*['"]([^'"]+)['"]/.exec(text);
      if (jsRedir && hop < 2) {
        var next = jsRedir[1].replace(/&amp;/g, '&');
        if (/^https?:\/\//i.test(next) && next !== from) {
          return httpText(next, UA_BROWSER, 25).then(function (t2) {
            return readConfig(t2, next, hop + 1);
          });
        }
      }

      // 纯文本导航（有些域名只回一行行配置地址，比如 “安卓电视接口：\nhttps://…json”）
      if (!/[<{]/.test(text)) {
        var listed = extractCandidates(text, from);
        if (listed.length && hop < 2) {
          return httpText(listed[0].url, UA_TVBOX, 25).then(function (t3) {
            return readConfig(t3, listed[0].url, hop + 1);
          }).catch(function () {
            var e3 = new Error('该地址只返回了配置列表，第一条也读不到');
            e3.candidates = listed;
            throw e3;
          });
        }
      }

      var cands = extractCandidates(text, from);
      var err = new Error(cands.length
        ? '该地址是导航页 / 返回了网页，请选择下面的真实配置'
        : '该地址返回的不是可用的源配置（可能是加密或需要额外内核的格式）');
      err.candidates = cands;
      throw err;
    }

    // 源仓库普遍按 UA 分流：okhttp（TVBox 客户端）才给真 JSON，
    // 浏览器 UA 往往只给“请用 APP”的提示页。所以先用 okhttp UA，失败再换浏览器 UA。
    var net = function () {
      return httpText(url, UA_TVBOX, 25).then(function (text) {
        var first;
        try {
          return readConfig(text, url, 0);
        } catch (e1) {
          first = e1;
          return httpText(url, UA_BROWSER, 25).then(function (t2) {
            try {
              return readConfig(t2, url, 0);
            } catch (e2) {
              // 两种 UA 都不行，优先展示信息更全的那次错误
              throw (e2.candidates && e2.candidates.length) ? e2 : first;
            }
          });
        }
      });
    };

    var cached = force ? null : cfgCacheRead(url);
    if (!cached) return net().then(function (cfg) { cfgCacheWrite(url, cfg); return cfg; });
    /* 缓存命中：立刻把配置交出去，网络请求在后台跑一趟，把下次启动的缓存刷新到最新 */
    net().then(function (cfg) { cfgCacheWrite(url, cfg); }, function () { /* 后台刷新失败无所谓 */ });
    return Promise.resolve(cached);
  }

  /* ---------------- spider（TVBox csp_* 爬虫） ---------------- */

  function safeJson(text) {
    var raw = String(text || '').replace(/^\uFEFF/, '').replace(/^\s+/, '');
    if (!raw) return {};
    var parsed = parseLooseJson(raw);
    if (parsed) return parsed;
    throw new Error('spider 返回的不是 JSON');
  }

  function spiderRaw(spider, site, op, a, b, c, timeoutSec) {
    var bridge = window.PossiNative;
    if (!bridge || typeof bridge.spiderAsync !== 'function') {
      return Promise.reject(new Error('当前环境没有 spider 内核（请在安装版里使用）'));
    }
    if (!spider) return Promise.reject(new Error('该配置缺少 spider'));
    /* SpiderHost 拿到 ext 会先 URLDecoder.decode，所以这里必须先编码：
       配置里的 ext 常是 base64（带 + / =），不编码会被当成转义解成空格，
       站点 init 直接失败、首页/搜索全空（光影、奶酪这类站点就是这么坏的）。 */
    var ext = extText(site && site.ext);
    if (ext) {
      try { ext = encodeURIComponent(ext); } catch (e) { /* 编码失败就原样发 */ }
    }
    return nativeNet('spiderAsync',
      [spider, (site && site.api) || '', ext, op, a || '', b || '', c || ''],
      /* 30 秒封顶：投影仪只有 1.7G 内存，一条 spider 卡 60 秒会把
         整批搜索都拖住，用户看到的只是「转圈」 */
      timeoutSec || 30);
  }

  function normalizeClasses(list) {
    var out = [];
    for (var i = 0; i < (list || []).length; i++) {
      var c = list[i] || {};
      var id = String(c.type_id === undefined ? (c.id === undefined ? '' : c.id) : c.type_id);
      var name = String(c.type_name || c.name || '');
      if (!id || !name) continue;
      out.push({ id: id, name: name });
    }
    return out;
  }

  function spiderHome(spider, site) {
    return spiderRaw(spider, site, 'home', '1').then(function (text) {
      var cfg = safeJson(text);
      var items = (cfg.list || []).map(function (v) { return mapMacCMS(v, site.api, site); });
      return {
        classes: normalizeClasses(cfg.class),
        items: items,
        filters: cfg.filters || {}
      };
    });
  }

  function spiderCategory(spider, site, tid, page, extend) {
    return spiderRaw(spider, site, 'category', String(tid || ''), String(page || 1),
      extend || '').then(function (text) {
      var cfg = safeJson(text);
      return {
        items: (cfg.list || []).map(function (v) { return mapMacCMS(v, site.api, site); }),
        page: parseInt(cfg.page, 10) || parseInt(page, 10) || 1,
        pageCount: parseInt(cfg.pagecount, 10) || 1,
        total: parseInt(cfg.total, 10) || 0
      };
    });
  }

  function spiderSearch(spider, site, kw) {
    /* 搜索给 22 秒上限：加固包里的站点有的要过云解析，慢，但不能把整个
       「正在并发搜索」卡到一分钟 —— 超时就当这个源没结果，其它源照常上屏 */
    return spiderRaw(spider, site, 'search', kw, '1', '1', 22).then(function (text) {
      var cfg = safeJson(text);
      return (cfg.list || []).map(function (v) { return mapMacCMS(v, site.api, site); });
    });
  }

  function spiderDetail(spider, site, vodId) {
    /* 玩偶哥哥这类网盘源详情要顺着网盘目录翻完所有集，年番实测 40 秒以上；
       30 秒封顶会让长剧详情永远加载失败（影视仓没有这么短的超时） */
    return spiderRaw(spider, site, 'detail', String(vodId), '', '', 85).then(function (text) {
      var cfg = safeJson(text);
      var list = (cfg.list || []);
      if (!list.length) return null;
      var it = mapMacCMS(list[0], site.api, site);
      it.base = site.api;
      it.vodId = String(vodId);
      return it;
    });
  }

  function spiderPlayer(spider, site, flag, id, _retried) {
    var t0 = Date.now();
    /* 网盘线路第一次播放会弹扫码登录层，可能等一两分钟，超时给足 180 秒 */
    return spiderRaw(spider, site, 'player', flag || '', id || '', '', 180).then(function (text) {
      var cfg = safeJson(text);
      var msg = String((cfg && (cfg.msg || cfg.errMsg)) || '');
      if (msg.indexOf('扫码') >= 0) {
        /* 蜘蛛把「扫码超时」缓存在站点实例里，取消后不重置会一直秒回“请退出重进”；
           即时清掉实例，下次点击就能重新弹二维码 */
        try {
          if (window.PossiNative && typeof window.PossiNative.spiderReset === 'function') {
            window.PossiNative.spiderReset();
          }
        } catch (e) { /* ignore */ }
        /* 秒回（0.8 秒内）说明是上一轮残留的超时状态，用户根本没看到二维码：自动重试一次；
           阈值别设太大，否则用户刚看到二维码就按返回取消也会被当成残留状态再弹一次 */
        if (!_retried && Date.now() - t0 < 800) {
          return spiderPlayer(spider, site, flag, id, true);
        }
      }
      return cfg;
    });
  }


  function parseLivePlaylist(text, sourceName) {
    var raw = String(text || '').replace(/^\uFEFF/, '');
    var channels = [];
    var lines = raw.split(/\r?\n/);
    var group = sourceName || '直播';

    if (raw.indexOf('#EXTINF') !== -1) {
      var pending = null;
      for (var i = 0; i < lines.length; i++) {
        var line = lines[i].replace(/^\s+|\s+$/g, '');
        if (!line) continue;
        if (line.indexOf('#EXTINF') === 0) {
          var nameM = /,(.+)$/.exec(line);
          var name = nameM ? nameM[1].trim() : '频道 ' + (channels.length + 1);
          var groupM = /group-title="([^"]*)"/i.exec(line);
          var logoM = /tvg-logo="([^"]*)"/i.exec(line);
          var uaM = /http-user-agent="([^"]*)"/i.exec(line);
          pending = {
            name: name,
            group: groupM ? groupM[1] : group,
            logo: logoM ? logoM[1] : '',
            ua: uaM ? uaM[1] : ''
          };
        } else if (line.indexOf('#') !== 0 && pending) {
          pending.url = line;
          pending.id = 'live-' + (channels.length + 1);
          channels.push(pending);
          pending = null;
        }
      }
      return channels;
    }

    for (var k = 0; k < lines.length; k++) {
      var l = lines[k].replace(/^\s+|\s+$/g, '');
      if (!l || l.indexOf('#') === 0) continue;
      if (/,#genre#\s*$/i.test(l)) {
        group = l.replace(/,#genre#\s*$/i, '');
        continue;
      }
      var comma = l.indexOf(',');
      if (comma <= 0) continue;
      var chName = l.slice(0, comma).trim();
      var chUrl = l.slice(comma + 1).trim();
      if (!/^(https?|rtmp|rtsp):\/\//i.test(chUrl)) continue;
      channels.push({
        id: 'live-' + (channels.length + 1),
        name: chName || ('频道 ' + (channels.length + 1)),
        group: group,
        logo: '',
        ua: '',
        url: chUrl
      });
    }
    return channels;
  }

  function loadLiveList(live) {
    if (!live || !live.url) return Promise.reject(new Error('直播源地址为空'));
    return httpText(live.url, live.ua || UA_TVBOX, 25).then(function (text) {
      var list = parseLivePlaylist(text, live.name);
      if (!list.length) throw new Error('该直播源没有解析到频道');
      return list;
    });
  }

  /* ---------------- WebDAV ---------------- */

  function davJoin(base, path) {
    if (!base) return '';
    var b = String(base).replace(/\/+$/, '') + '/';
    var p = String(path || '').replace(/^\/+|\/+$/g, '');
    if (!p) return b;
    return b + p.split('/').map(encodeURIComponent).join('/') + '/';
  }

  function davOrigin(base) {
    return (/^(https?:\/\/[^\/]+)/i.exec(base || '') || [])[1] || '';
  }

  function davAuth(user, pass) {
    if (!user && !pass) return '';
    var raw = String(user || '') + ':' + String(pass || '');
    var b64;
    try {
      b64 = btoa(unescape(encodeURIComponent(raw)));
    } catch (e) {
      b64 = btoa(raw);
    }
    return 'Basic ' + b64;
  }

  function xmlTag(block, name) {
    var re = new RegExp('<(?:[a-zA-Z0-9]+:)?' + name + '\\b[^>]*>([\\s\\S]*?)<\\/(?:[a-zA-Z0-9]+:)?' + name + '>', 'i');
    var m = re.exec(block);
    return m ? m[1] : '';
  }

  function decodeHref(h) {
    try { return decodeURIComponent(h); } catch (e) { return h; }
  }

  function fileNameOf(href) {
    var clean = String(href || '').replace(/\/+$/, '');
    var parts = clean.split('/');
    var last = parts[parts.length - 1] || '';
    return decodeHref(last);
  }

  function extOf(name) {
    var m = /\.([a-zA-Z0-9]{1,6})$/.exec(name || '');
    return m ? m[1].toLowerCase() : '';
  }

  function parseDav(xml, requestUrl, path) {
    var blocks = String(xml || '').match(/<(?:[a-zA-Z0-9]+:)?response\b[\s\S]*?<\/(?:[a-zA-Z0-9]+:)?response>/gi) || [];
    var origin = davOrigin(requestUrl);
    var selfPath = requestUrl.replace(/\?.*$/, '').replace(/\/+$/, '');
    var entries = [];
    for (var i = 0; i < blocks.length; i++) {
      var b = blocks[i];
      var href = decodeHref(xmlTag(b, 'href').replace(/&amp;/g, '&'));
      if (!href) continue;
      var full = /^https?:\/\//i.test(href) ? href : (origin + (href.charAt(0) === '/' ? '' : '/') + href);
      var normalized = full.replace(/\?.*$/, '').replace(/\/+$/, '');
      if (normalized === selfPath) continue;
      var name = xmlTag(b, 'displayname') || fileNameOf(href);
      if (!name) continue;
      var isDir = /<(?:[a-zA-Z0-9]+:)?collection\b/i.test(b) || /\/$/.test(href);
      var size = parseInt(xmlTag(b, 'getcontentlength'), 10) || 0;
      var type = xmlTag(b, 'getcontenttype') || '';
      var ext = extOf(name);
      entries.push({
        name: decodeHref(name),
        url: full,
        isDir: isDir,
        size: size,
        type: type,
        ext: ext,
        path: (path ? path.replace(/\/+$/g, '') + '/' : '') + name
      });
    }
    entries.sort(function (a, c) {
      if (a.isDir !== c.isDir) return a.isDir ? -1 : 1;
      return a.name.localeCompare(c.name);
    });
    return { entries: entries, path: path || '', url: requestUrl };
  }

  function davList(base, user, pass, path) {
    var url = davJoin(base, path);
    if (!url) return Promise.reject(new Error('未配置 WebDAV 地址'));
    var auth = davAuth(user, pass);
    if (window.PossiNative && window.PossiNative.webdavAsync) {
      return nativeNet('webdavAsync', [url, user || '', pass || '', '1'], 20).then(function (raw) {
        return parseDav(raw, url, path);
      });
    }
    if (window.PossiNative && window.PossiNative.webdav) {
      try {
        var raw = window.PossiNative.webdav(url, user || '', pass || '', '1');
        if (raw && raw.indexOf('__ERROR__:') === 0) {
          return Promise.reject(new Error(raw.slice(10) || 'WebDAV 请求失败'));
        }
        return Promise.resolve(parseDav(raw, url, path));
      } catch (e) {
        return Promise.reject(e);
      }
    }
    var headers = { 'Depth': '1', 'Content-Type': 'application/xml; charset=utf-8' };
    if (auth) headers['Authorization'] = auth;
    var body = '<?xml version="1.0" encoding="utf-8"?>' +
      '<d:propfind xmlns:d="DAV:"><d:prop>' +
      '<d:displayname/><d:resourcetype/><d:getcontentlength/><d:getcontenttype/>' +
      '</d:prop></d:propfind>';
    return fetch(url, { method: 'PROPFIND', headers: headers, body: body })
      .then(function (res) {
        if (!res.ok) throw new Error('WebDAV HTTP ' + res.status);
        return res.text();
      })
      .then(function (xml) { return parseDav(xml, url, path); });
  }

  function davBasic(user, pass) {
    return davAuth(user, pass);
  }

  /* ==========================================================================
     内置直连源（苹果CMS v10）
     饭太硬 / 影视仓 这类配置的站点 99% 是 type=3 的 csp_* spider，而且现在都套了
     加固壳（dex 里只有壳，真实现放在加密的 .guard + ARM 原生库里），第三方壳跑不了。
     所以内置一组真正能直连的 CMS 接口：搜索、分类、详情、播放全部走标准 ac= 协议，
     不依赖任何 spider 内核。
     ========================================================================== */

  var BUILTIN_SITES = [
    { key: 'in-lz', name: '量子资源', api: 'https://cj.lziapi.com/api.php/provide/vod/' },
    { key: 'in-ffzy', name: '非凡资源', api: 'https://api.ffzyapi.com/api.php/provide/vod/' },
    { key: 'in-modu', name: '魔都资源', api: 'https://caiji.moduapi.cc/api.php/provide/vod/' }
  ];

  function builtinSites() {
    return BUILTIN_SITES.map(function (s) {
      return {
        key: s.key, name: s.name, api: s.api, kind: 'cms', type: 1,
        searchable: true, builtin: true, note: '内置直连 · 苹果CMS'
      };
    });
  }

  /* ==========================================================================
     豆瓣热播（影视仓首页的「豆瓣」刮削）
     走 movie.douban.com 的 j/ 接口，不需要 key。
     豆瓣图床有防盗链（无 Referer 直接 418），所以图片统一交给原生层带 Referer 抓成
     data URI；浏览器里预览时退化成直连地址。
     ========================================================================== */

  var DOUBAN_KINDS = [
    { id: 'movie', label: '豆瓣热播 · 电影', type: 'movie', tag: '热门' },
    { id: 'tv', label: '豆瓣热播 · 剧集', type: 'tv', tag: '热门' },
    { id: 'show', label: '豆瓣热播 · 综艺', type: 'tv', tag: '综艺' },
    { id: 'anime', label: '豆瓣热播 · 动漫', type: 'tv', tag: '动漫' }
  ];

  var doubanCache = {};
  var doubanYearCache = {};

  function doubanYear(subjectId) {
    var id = String(subjectId || '');
    if (!id) return Promise.resolve('');
    if (doubanYearCache[id] !== undefined) return Promise.resolve(doubanYearCache[id]);
    var u = 'https://movie.douban.com/j/subject_abstract?subject_id=' + encodeURIComponent(id);
    return httpText(u, UA_BROWSER, 8).then(function (t) {
      var j = parseLooseJson(t) || {};
      var s = j.subject || {};
      var y = String(s.release_year || '').trim();
      if (!y) {
        var m = /\((\d{4})\)/.exec(String(s.title || ''));
        if (m) y = m[1];
      }
      doubanYearCache[id] = y;
      return y;
    }).catch(function () {
      doubanYearCache[id] = '';
      return '';
    });
  }

  function doubanList(kindId, limit) {
    var kind = null;
    for (var i = 0; i < DOUBAN_KINDS.length; i++) {
      if (DOUBAN_KINDS[i].id === kindId) { kind = DOUBAN_KINDS[i]; break; }
    }
    if (!kind) return Promise.resolve([]);
    if (doubanCache[kindId]) return Promise.resolve(doubanCache[kindId]);

    var url = 'https://movie.douban.com/j/search_subjects?type=' + kind.type +
      '&tag=' + encodeURIComponent(kind.tag) +
      '&sort=recommend&page_limit=' + (limit || 18) + '&page_start=0';
    return httpText(url, UA_BROWSER, 15).then(function (text) {
      var json = parseLooseJson(text);
      var subs = (json && json.subjects) || [];
      var items = subs.map(function (s) {
        return {
          id: 'douban-' + s.id,
          title: s.title || '',
          original: '',
          year: '',
          genre: kind.label.replace('豆瓣热播 · ', ''),
          type: kind.label.replace('豆瓣热播 · ', ''),
          rating: s.rate || '',
          remarks: s.is_new ? '新片' : '',
          pic: s.cover || '',
          picRef: 'https://movie.douban.com/',
          desc: '',
          source: 'douban',
          doubanId: s.id,
          siteName: '豆瓣',
          colors: ['#3f4a3a', '#12160f']
        };
      }).filter(function (x) { return x.title && x.pic; });
      /* 榜单接口不带年份：并发补齐（每个条目只取一次，带内存缓存），失败则留空 */
      var next = 0;
      function worker() {
        if (next >= items.length) return Promise.resolve();
        var it = items[next++];
        if (!it || !it.doubanId) return worker();
        return doubanYear(it.doubanId).then(function (y) {
          if (y) it.year = y;
          return worker();
        });
      }
      return Promise.all([worker(), worker(), worker(), worker()]).then(function () {
        doubanCache[kindId] = items;
        return items;
      });
    }).catch(function () {
      return [];
    });
  }

  /** 首页豆瓣热播：4 个分类并发，返回 [{title, items}] */
  function doubanRows(limit) {
    return Promise.all(DOUBAN_KINDS.map(function (k) {
      return doubanList(k.id, limit).then(function (items) {
        return { id: k.id, title: k.label, items: items };
      });
    })).then(function (rows) {
      return rows.filter(function (r) { return r.items && r.items.length; });
    });
  }

  /** 实时热门搜索：从豆瓣当前热门榜单动态取片名（每次实时请求，不用预设词） */
  function hotSearchTitles() {
    return Promise.all(DOUBAN_KINDS.map(function (k) {
      var url = 'https://movie.douban.com/j/search_subjects?type=' + k.type +
        '&tag=' + encodeURIComponent(k.tag) +
        '&sort=recommend&page_limit=12&page_start=0';
      return httpText(url, UA_BROWSER, 12).then(function (text) {
        var json = parseLooseJson(text);
        var subs = (json && json.subjects) || [];
        return subs.map(function (s) { return String((s && s.title) || '').replace(/^\s+|\s+$/g, ''); });
      }).catch(function () { return []; });
    })).then(function (lists) {
      var out = [], seen = {};
      var maxLen = 0;
      for (var i = 0; i < lists.length; i++) if (lists[i].length > maxLen) maxLen = lists[i].length;
      for (var row = 0; row < maxLen && out.length < 12; row++) {
        for (var j = 0; j < lists.length && out.length < 12; j++) {
          var t = lists[j][row];
          if (!t || seen[t]) continue;
          seen[t] = 1;
          out.push(t);
        }
      }
      return out;
    });
  }

  /* --------------------------------------------------------------------------
     演职人员名单（详情页用）
     --------------------------------------------------------------------------
     源给的 actors 只是一个逗号串，往往只有两三个人、导演还混在里面。这里走
     豆瓣的两步 JSON 接口补齐「导演 + 主演」：
       j/subject_suggest  （片名 → subject id）
       j/subject_abstract （id → directors / actors / 年份 / 评分）
     注意：豆瓣的「人名 → 头像」那条链路（frodo / celebrity 页 / 影人页 HTML）
     全部被风控挡住（400/403 + JS 挑战页），所以这里只拿名单，头像仍是名字首字。
     片名对不上就返回 null，绝不猜 —— 猜错的名单比没有更糟。
     -------------------------------------------------------------------------- */

  var castCache = {};

  /** 只保留中日韩汉字、拉丁字母和数字，用来比片名（标点/空格/大小写都不参与） */
  function castNorm(s) {
    return String(s || '').replace(/[^0-9a-z\u4e00-\u9fa5]/gi, '').toLowerCase();
  }

  function doubanCast(title, year) {
    title = String(title || '').replace(/^\s+|\s+$/g, '');
    if (!title) return Promise.resolve(null);
    var y = String(year || '').replace(/[^0-9]/g, '').slice(0, 4);
    var key = title + '|' + y;
    if (castCache[key] !== undefined) return Promise.resolve(castCache[key]);

    var want = castNorm(title);
    var url = 'https://movie.douban.com/j/subject_suggest?q=' + encodeURIComponent(title);
    return httpText(url, UA_BROWSER, 12).then(function (text) {
      var list = parseLooseJson(text) || [];
      var best = null, bestScore = -1;
      for (var i = 0; i < list.length; i++) {
        var c = list[i] || {};
        var raw = String(c.title || '');
        var got = castNorm(raw);
        if (!got) continue;
        var score = 0;
        if (got === want) score += 100;                 /* 完全同名 */
        else if (got.indexOf(want) === 0 || want.indexOf(got) === 0) score += 40;
        else continue;                                   /* 对不上就不猜 */
        if (y && String(c.year || '') === y) score += 20;
        else if (y) {
          var dy = Math.abs(parseInt(c.year, 10) - parseInt(y, 10));
          if (dy <= 1) score += 8;
        }
        /* 电影/剧集优先：同名综艺、短片排在后面 */
        if (c.type === 'movie' || c.type === 'tv') score += 3;
        if (score > bestScore) { bestScore = score; best = c; }
      }
      if (!best || !best.id) {
        castCache[key] = null;
        return null;
      }
      var aur = 'https://movie.douban.com/j/subject_abstract?subject_id=' + best.id;
      return httpText(aur, UA_BROWSER, 12).then(function (t2) {
        var j = parseLooseJson(t2);
        var s = (j && j.subject) || null;
        if (!s) { castCache[key] = null; return null; }
        var out = {
          id: best.id,
          title: s.title || best.title || title,
          year: s.release_year || best.year || '',
          rate: s.rate || '',
          directors: s.directors || [],
          actors: s.actors || []
        };
        castCache[key] = (out.directors.length || out.actors.length) ? out : null;
        return castCache[key];
      });
    }).catch(function () {
      /* 网络/风控失败：这次不缓存，下次打开详情页可以再试 */
      return null;
    });
  }

  /* ---------------- 防盗链图片：原生层带 Referer 抓成 data URI ---------------- */

  var imgSeq = 0;
  var imgPending = {};
  var imgCache = {};

  window.__possiImgDone = function (id, b64) {
    var slot = imgPending[id];
    if (!slot) return;
    delete imgPending[id];
    clearTimeout(slot.timer);
    var raw = String(b64 || '');
    if (!raw || raw.indexOf('__ERROR__:') === 0) {
      slot.reject(new Error(raw.slice(10) || 'image error'));
      return;
    }
    var uri;
    if (raw.indexOf('file:') === 0) {
      /* 原生已落盘，直接给本地文件路径：不再把整张图 base64 搬到主线程来解 */
      uri = raw;
    } else {
      uri = 'data:image/jpeg;base64,' + raw;
    }
    imgCache[slot.key || slot.url] = uri;
    slot.resolve(uri);
  };

  /* width 可选：小缩略图传 160，原生按这个宽度缩图并单独落盘缓存（-w160.jpg），
     避免为 40px 的圆头像去解一张 360 宽的大封面（7 张一起解在极米上要冻 300~400ms） */
  function imageDataUri(url, referer, width) {
    if (!url) return Promise.reject(new Error('空图片地址'));
    var w = width > 0 ? Math.round(width) : 0;
    var key = w ? (url + '#w' + w) : url;
    if (imgCache[key]) return Promise.resolve(imgCache[key]);
    var bridge = window.PossiNative;
    if (!bridge || typeof bridge.imgGetAsync !== 'function') {
      return Promise.resolve(url);
    }
    return new Promise(function (resolve, reject) {
      var id = 'i' + (++imgSeq);
      var timer = setTimeout(function () {
        if (!imgPending[id]) return;
        delete imgPending[id];
        reject(new Error('timeout'));
      }, 16000);
      imgPending[id] = { resolve: resolve, reject: reject, timer: timer, url: url, key: key };
      try {
        if (w && typeof bridge.imgGetWAsync === 'function') bridge.imgGetWAsync(url, referer || '', id, w);
        else bridge.imgGetAsync(url, referer || '', id);
      } catch (e) {
        clearTimeout(timer);
        delete imgPending[id];
        reject(e);
      }
    });
  }

  /** 把一批带防盗链的条目图片换成本地缓存地址（file:// 或 data URI；失败就保留原地址） */
  function hydratePics(items) {
    var list = (items || []).filter(function (it) { return it && it.pic && it.picRef; });
    if (!list.length) return Promise.resolve(items);
    return Promise.all(list.map(function (it) {
      return imageDataUri(it.pic, it.picRef).then(function (uri) {
        /* 记住原始网络地址：本地缓存随时可能被淘汰，落盘缓存要存回它 */
        if (!it.picRemote) it.picRemote = it.pic;
        it.pic = uri;
      }, function () { /* 保持原图 */ });
    })).then(function () { return items; });
  }

  /* ---------------- 聚合搜索：内置直连源 + 配置里的 CMS 站点 ---------------- */

  function searchOne(site, kw) {
    /* spider 站点（饭太硬/影视仓的 csp_*）和 CMS 站点的搜索入口不一样：
       CMS 是 ?ac=videolist&wd=，spider 得把 keyword 交给 jar 里的 searchContent。 */
    var task = (site.kind === 'spider' && site.spider)
      ? spiderSearch(site.spider, site, kw).then(function (items) { return { items: items }; })
      : cmsSearch(site.api, kw, site.name);
    return task.then(function (res) {
      var items = (res.items || []).map(function (it) {
        it.siteKey = site.key;
        it.siteName = site.name;
        it.siteKind = site.kind || 'cms';
        return it;
      });
      return { key: site.key, name: site.name, items: items, error: null };
    }).catch(function (e) {
      return { key: site.key, name: site.name, items: [], error: e.message || 'network' };
    });
  }

  /* 搜索参数（由 app.js 的设置同步过来）：
     threads = 并发线程数（对齐影视仓 mobile_thread_count，2~16，默认 6）
     exact   = 精确匹配：只保留片名包含关键词的条目；模糊模式保留全部 */
  var SEARCH_CFG = { threads: 6, exact: false };
  function setSearchConfig(cfg) {
    if (!cfg) return;
    var t = parseInt(cfg.threads, 10);
    if (t >= 2 && t <= 16) SEARCH_CFG.threads = t;
    if (cfg.exact !== undefined) SEARCH_CFG.exact = !!cfg.exact;
  }

  /** 精确匹配过滤：去掉 HTML 标签后按空白/全角标点拆词，片名必须包含所有词 */
  function filterExact(items, kw) {
    var terms = String(kw || '').toLowerCase().replace(/<[^>]+>/g, ' ')
      .split(/[\s\u3000,，、;；:：·•\-—《》【】\[\]()（）!！?？"'“”‘’]+/)
      .filter(function (x) { return !!x; });
    if (!terms.length) return items || [];
    return (items || []).filter(function (it) {
      var t = String((it && it.title) || '').toLowerCase();
      for (var i = 0; i < terms.length; i++) {
        if (t.indexOf(terms[i]) < 0) return false;
      }
      return true;
    });
  }

  /* 关键词容错：用户输入常带全角逗号 / 空格（「鬼灭之刃，猗窝座再袭」），
     CMS 的 LIKE 按整串匹配会直接 0 结果。拆成若干候选依次兜底：
     原文 → 空格连写 → 去标点连写 → 最长一段（最有辨识度的副标题/片名）→ 首段。
     正常单词查询只返回原文一个候选，不多发请求。 */
  function kwVariants(kw) {
    var raw = String(kw || '').replace(/^\s+|\s+$/g, '');
    if (!raw) return [''];
    var parts = raw.split(/[\s\u3000,，、;；:：·•\-—《》【】\[\]()（）!！?？"'“”‘’]+/)
      .filter(function (x) { return !!x; });
    var out = [];
    function add(x) {
      x = String(x || '').replace(/^\s+|\s+$/g, '');
      if (x && out.indexOf(x) < 0) out.push(x);
    }
    add(raw);
    if (parts.length > 1) {
      add(parts.join(' '));
      add(parts.join(''));
      var longest = parts.slice().sort(function (a, b) { return b.length - a.length; })[0];
      add(longest);
      add(parts[0]);
    } else {
      var core = raw.replace(/剧场版|劇場版|电影版|电影|电视剧|全集|在线观看|高清|蓝光|国语|粤语|中字/g, ' ')
        .replace(/\s+/g, ' ').replace(/^\s+|\s+$/g, '');
      if (core && core !== raw) add(core);
    }
    return out.slice(0, 5);
  }

  /** 豆瓣联想：把用户的口语/缺字查询纠正成官方片名（排序与「最佳匹配」用）。
      先试原文，没结果再用拆出来的核心词（如「猗窝座再袭」）试一次。 */
  function doubanSuggest(kw) {
    var vars = kwVariants(kw);
    function one(q) {
      var url = 'https://movie.douban.com/j/subject_suggest?q=' + encodeURIComponent(q);
      return httpText(url, UA_BROWSER, 6).then(function (text) {
        var list = parseLooseJson(text) || [];
        if (!Array.isArray(list)) return [];
        var out = [];
        for (var i = 0; i < list.length; i++) {
          var c = list[i] || {};
          var title = String(c.title || '').replace(/^\s+|\s+$/g, '');
          if (!title) continue;
          out.push({
            id: String(c.id || ''),
            title: title,
            year: String(c.year || ''),
            type: String(c.type || ''),
            subTitle: String(c.sub_title || '')
          });
        }
        return out.slice(0, 6);
      }).catch(function () { return []; });
    }
    // 依次尝试每个候选词，命中即停（口语查询往往要试到「核心段」才有结果）
    var qi = 0;
    function next() {
      if (qi >= vars.length) return Promise.resolve([]);
      var pick = vars[qi++];
      return one(pick).then(function (r) { return r.length ? r : next(); });
    }
    return next();
  }

  /** 单站点按候选词依次搜，命中即停；网络错误不换词重试（避免死站点放大请求） */
  function searchSiteVariants(site, variants, idx) {
    return searchOne(site, variants[idx]).then(function (g) {
      if (g && g.items && g.items.length) return g;
      if (g && g.error) return g;
      if (idx + 1 < variants.length) return searchSiteVariants(site, variants, idx + 1);
      return g;
    });
  }

  /** sites: 额外要搜的站点；onGroup: 每搜完一个站点就回调一次（边搜边出结果）
      onProgress: 有站点完成/出错时回调 {done,total,site}；缓存命中会一次性回调满进度
      shouldAbort: 可选，返回 true 表示这次搜索已被新关键词取代 → 不再派发后面的站点、不再回调、结果不入缓存 */
  function aggregateSearch(kw, sites, onGroup, onProgress, shouldAbort) {
    function aborted() { try { return !!(shouldAbort && shouldAbort()); } catch (e) { return false; } }
    /* 同一个关键词 2 分钟内再搜，直接拿缓存先上屏：
       电视上反复搜索很常见，没必要每次把几十个站点再问一遍。
       缓存键带精确/模糊模式，切模式后不吃旧结果。 */
    var exact = !!SEARCH_CFG.exact;
    var ck = String(kw || '').toLowerCase() + (exact ? '|exact' : '');
    var hit = SEARCH_CACHE[ck];
    if (hit && Date.now() - hit.t < 120000 && hit.groups.length) {
      if (aborted()) return Promise.resolve([]);
      if (onGroup) {
        hit.groups.forEach(function (g) {
          try { onGroup(g); } catch (e) { /* 渲染出错不影响其它站点 */ }
        });
      }
      if (onProgress) {
        try { onProgress({ done: hit.groups.length, total: hit.groups.length, cached: true }); } catch (e) { }
      }
      return Promise.resolve(hit.groups);
    }

    var pool = [];
    var seen = {};
    var extra = sites || [];
    for (var i = 0; i < extra.length; i++) {
      var s = extra[i];
      if (!s || !s.api || seen[s.api]) continue;
      seen[s.api] = 1;
      pool.push(s);
    }
    /* 内置 CMS 只当兜底：配置里一个能搜的站点都没有时才用。
       以前不论有没有配置都掺 3 个内置源、再把池子截到 6 个，
       结果饭太硬的 49 个站点只搜 4 个，屏幕上却挂着「量子资源」，
       看起来就像根本没读到配置。 */
    if (!pool.length) {
      var base = builtinSites();
      for (var j = 0; j < base.length; j++) {
        if (seen[base[j].api]) continue;
        seen[base[j].api] = 1;
        pool.push(base[j]);
      }
    }
    /* 并发数可调（影视仓 FastSearchActivity 的 mobile_thread_count 同款思路）：
       默认 6；站点多/网络好可以在设置里调到 8~12，老盒子/源站弱就降到 2~4。
       死站点 10 秒淘汰，总预算 40 秒，没轮到的直接放弃（已出结果的照常留在屏上）。 */
    var LIMIT = Math.max(2, Math.min(16, SEARCH_CFG.threads || 6));
    var deadline = Date.now() + 40000;
    var next = 0;
    var groups = [];
    var total = pool.length;
    var doneCount = 0;
    if (onProgress) {
      try { onProgress({ done: 0, total: total }); } catch (e) { }
    }
    function noteDone(site) {
      doneCount++;
      if (onProgress) {
        try { onProgress({ done: doneCount, total: total, site: site && site.name }); } catch (e) { }
      }
    }

    var branches = kwVariants(kw);
    /* 不要用 Promise.all 一把梭：spider 站点要跑加固包里的网络请求，
       慢的一个能拖到几十秒，整批结果全被它卡住 —— 谁先回来谁先上屏。 */
    function worker() {
      if (aborted()) return Promise.resolve();
      if (next >= pool.length || Date.now() > deadline) return Promise.resolve();
      var site = pool[next];
      var idx = next;
      next++;
      return searchSiteVariants(site, branches, 0).then(function (g) {
        if (aborted()) return Promise.resolve();
        g.order = idx;
        if (exact && g && g.items && g.items.length) {
          var before = g.items.length;
          g.items = filterExact(g.items, kw);
          if (before && !g.items.length) g.exactFiltered = before;
        }
        if (g && g.items && g.items.length) groups.push(g);
        noteDone(site);
        if (onGroup && g && g.items && g.items.length) {
          try { onGroup(g); } catch (e) { /* 渲染出错不能影响其它站点 */ }
        }
        return worker();
      }, function () {
        /* searchOne 自己已经 catch 了，这里只是兜底，保证链不断 */
        noteDone(site);
        return worker();
      });
    }

    var workers = [];
    var count = Math.min(LIMIT, pool.length);
    for (var w = 0; w < count; w++) workers.push(worker());
    return Promise.all(workers).then(function () {
      if (aborted()) return [];
      var out = groups.filter(function (g) { return g && g.items && g.items.length; })
        .sort(function (a, b) { return a.order - b.order; });
      /* 只缓存有结果的，避免把「全部失败」也钉住 2 分钟 */
      if (out.length) {
        var keys = Object.keys(SEARCH_CACHE);
        if (keys.length > 24) delete SEARCH_CACHE[keys[0]];
        SEARCH_CACHE[ck] = { t: Date.now(), groups: out };
      }
      return out;
    });
  }

  /* ---------------- 分享页 → 真实播放地址 ----------------
     有些线路给的是 /share/xxxx 这种播放页（HTML），真正地址在页面里，
     这里做个通用提取：先找 .m3u8 / .mp4 直链，再找 player 配置里的 url。 */
  function extractMediaUrl(url) {
    return httpText(url, UA_BROWSER, 15).then(function (text) {
      var body = String(text || '').replace(/\\\//g, '/');
      var m = /(https?:\/\/[^\s"'<>\\]+?\.(?:m3u8|mp4|flv)(?:\?[^\s"'<>\\]*)?)/i.exec(body);
      if (m) return m[1];
      var m2 = /["'](?:url|source|src|video)["']\s*[:=]\s*["']([^"']{8,})["']/i.exec(body);
      if (m2 && /^https?:\/\//i.test(m2[1])) return m2[1].replace(/\\\//g, '/');
      throw new Error('分享页里没有找到播放地址');
    });
  }

  /* ---------------- 演示片库 / 搜索 ---------------- */

  function demoSearch(kw) {
    var items = window.POLARIS.items;
    if (!kw) return window.POLARIS.trending.slice();
    var q = String(kw).toLowerCase();
    return items.filter(function (it) {
      return (it.title + ' ' + (it.original || '') + ' ' + (it.genre || '')).toLowerCase().indexOf(q) !== -1;
    });
  }

  function search(kw, opts) {
    opts = opts || {};
    var api = String(opts.api || '').replace(/^\s+|\s+$/g, '');
    if (!api) {
      if (opts.strict) return Promise.resolve({ items: [], source: 'none', sourceName: '', error: null });
      return Promise.resolve({ items: demoSearch(kw), source: 'demo', sourceName: '', error: null });
    }
    return cmsSearch(api, kw, opts.siteName).catch(function (err) {
      if (opts.strict) {
        return { items: [], source: 'cms', sourceName: opts.siteName || '', error: err.message || 'network' };
      }
      return { items: demoSearch(kw), source: 'demo', sourceName: opts.siteName || '', error: err.message || 'network' };
    });
  }

  function copyText(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      return navigator.clipboard.writeText(text);
    }
    return new Promise(function (resolve) {
      var ta = document.createElement('textarea');
      ta.value = text;
      ta.style.position = 'fixed';
      ta.style.opacity = '0';
      document.body.appendChild(ta);
      ta.select();
      try { document.execCommand('copy'); } catch (e) { /* ignore */ }
      document.body.removeChild(ta);
      resolve();
    });
  }

  /* ---------------- 通用请求（音源脚本用） ----------------
     洛雪的 request 是回调式：request(url, opts, (err, resp) => ...)。
     这里把原生的 JSON 回包拆成洛雪那套 { statusCode, headers, body }。 */

  function httpRequest(method, url, headersJson, body, timeoutSec, cb) {
    function safeCb(err, status, headers, text) {
      try {
        cb(err, status, headers, text);
      } catch (e) { /* 脚本回调里抛错不能往上冒，否则会打穿整个调用栈 */ }
    }
    if (!/^https?:\/\//i.test(url || '')) {
      safeCb(new Error('地址必须以 http(s):// 开头'));
      return;
    }
    if (!window.PossiNative || typeof window.PossiNative.httpRequestAsync !== 'function') {
      /* 老版本原生没有这个桥，GET 还能用 httpText 顶一下 */
      if (String(method || 'GET').toUpperCase() === 'GET') {
        httpText(url, '', timeoutSec || 20).then(function (t) {
          safeCb(null, 200, '{}', t);
        }).catch(function (e) {
          safeCb(e);
        });
      } else {
        safeCb(new Error('当前版本不支持 ' + method + ' 请求'));
      }
      return;
    }
    nativeNet('httpRequestAsync',
      [String(method || 'GET').toUpperCase(), url, headersJson || '{}',
        body == null ? '' : String(body), timeoutSec || 20],
      timeoutSec || 20).then(function (raw) {
        var o;
        try {
          o = JSON.parse(raw);
        } catch (e) {
          safeCb(new Error('响应不是合法 JSON'));
          return;
        }
        safeCb(null, o.status, JSON.stringify(o.headers || {}),
          o.body == null ? '' : String(o.body));
      }).catch(function (e) {
        safeCb(e);
      });
  }

  /* ---------------- 洛雪音源脚本仓库 ---------------- */

  function nv() {
    return window.PossiNative || {};
  }

  function lxList() {
    try {
      return JSON.parse(nv().lxList ? nv().lxList() : '[]') || [];
    } catch (e) {
      return [];
    }
  }

  function lxPending() {
    try {
      return JSON.parse(nv().lxPending ? nv().lxPending() : '[]') || [];
    } catch (e) {
      return [];
    }
  }

  function lxRead(id) {
    try {
      return nv().lxRead ? String(nv().lxRead(id) || '') : '';
    } catch (e) {
      return '';
    }
  }

  /** 导入一段脚本文本，返回新 id；失败返回空串 */
  function lxImport(fileName, code, name) {
    try {
      return nv().lxImport ? String(nv().lxImport(fileName || 'source.js', code, name || '') || '') : '';
    } catch (e) {
      return '';
    }
  }

  function lxDelete(id) {
    try { return nv().lxDelete ? !!nv().lxDelete(id) : false; } catch (e) { return false; }
  }

  function lxSetEnabled(id, on) {
    try { if (nv().lxSetEnabled) nv().lxSetEnabled(id, !!on); } catch (e) { /* ignore */ }
  }

  function lxMarkPending(id) {
    try { if (nv().lxMarkPending) nv().lxMarkPending(id); } catch (e) { /* ignore */ }
  }

  function lxClearPending(id) {
    try { if (nv().lxClearPending) nv().lxClearPending(id); } catch (e) { /* ignore */ }
  }

  function lxScanStart() {
    try { if (nv().lxScanStart) nv().lxScanStart(); } catch (e) { /* ignore */ }
  }

  function lxScanStop() {
    try { if (nv().lxScanStop) nv().lxScanStop(); } catch (e) { /* ignore */ }
  }

  /* ---------------- 应用更新：GitHub 最新 Release ---------------- */

  /* 读取本端 GitHub 仓库的最新 Release（公开仓库，匿名可读，不需要 token）。
     手机版与 TV 版分开两个仓库、两条独立版本线：
       手机版 → S1CCHEN/Possi-Phone（版本号 V0.2.x 起）
       TV 版  → S1CCHEN/Possi（版本号 V2.x）
     product 传 'phone' 或 'tv'（缺省 tv）。
     原生桥走 Net.request 带上 GitHub 要求的 Accept / User-Agent；浏览器预览走 httpText。 */
  function githubLatestRelease(product) {
    var isPhone = (String(product || 'tv').toLowerCase() === 'phone');
    var repo = isPhone ? 'S1CCHEN/Possi-Phone' : 'S1CCHEN/Possi';
    return new Promise(function (resolve, reject) {
      var url = 'https://api.github.com/repos/' + repo + '/releases/latest?ts=' + Date.now();
      var headers = JSON.stringify({
        'Accept': 'application/vnd.github+json',
        'User-Agent': isPhone ? 'Possi-Phone-Updater' : 'Possi-TV-Updater'
      });
      httpRequest('GET', url, headers, '', 15, function (err, status, hs, body) {
        if (err) {
          reject(new Error((err && err.message) ? err.message : '网络连接失败'));
          return;
        }
        if (status === 404) { reject(new Error(isPhone ? '手机版仓库还没有发布版本' : '仓库还没有发布版本')); return; }
        if (status !== 200) { reject(new Error('GitHub 返回 ' + status)); return; }
        try {
          resolve(JSON.parse(body));
        } catch (e) {
          reject(new Error('版本信息格式异常'));
        }
      });
    });
  }

  return {
    getPrefs: getPrefs,
    savePrefs: savePrefs,
    githubLatestRelease: githubLatestRelease,
    search: search,
    detail: cmsDetail,
    latest: cmsLatest,
    loadTVBoxConfig: loadTVBoxConfig,
    decodeConfigText: decodeConfigText,
    loadLiveList: loadLiveList,
    davList: davList,
    davJoin: davJoin,
    davBasic: davBasic,
    httpText: httpText,
    httpRequest: httpRequest,
    lxList: lxList,
    lxPending: lxPending,
    lxRead: lxRead,
    lxImport: lxImport,
    lxDelete: lxDelete,
    lxSetEnabled: lxSetEnabled,
    lxMarkPending: lxMarkPending,
    lxClearPending: lxClearPending,
    lxScanStart: lxScanStart,
    lxScanStop: lxScanStop,
    copyText: copyText,
    demoSearch: demoSearch,
    spiderHome: spiderHome,
    spiderCategory: spiderCategory,
    spiderSearch: spiderSearch,
    spiderDetail: spiderDetail,
    spiderPlayer: spiderPlayer,
    builtinSites: builtinSites,
    aggregateSearch: aggregateSearch,
    setSearchConfig: setSearchConfig,
    doubanList: doubanList,
    doubanRows: doubanRows,
    hotSearchTitles: hotSearchTitles,
    doubanSuggest: doubanSuggest,
    kwVariants: kwVariants,
    doubanCast: doubanCast,
    hydratePics: hydratePics,
    imageDataUri: imageDataUri,
    extractMediaUrl: extractMediaUrl,
    parseLooseJson: parseLooseJson,
    DOUBAN_KINDS: DOUBAN_KINDS
  };
})();

window.PossiAPI = window.PossiAPI;
window.PolarisAPI = window.PossiAPI;

