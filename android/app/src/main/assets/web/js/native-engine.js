/* ==========================================================================
   Possi · native-engine.js
   --------------------------------------------------------------------------
   原生界面（Compose）用的数据引擎。整页跑在一个 1x1 的隐藏 WebView 里，
   直接加载 data.js / api.js，所有源适配、蜘蛛、网盘解析都复用网页版那份代码，
   不再用 Kotlin 重写一遍。

   协议：
     原生 → JS：window.Engine.call(name, argsJson, cbId)
     JS → 原生：window.EngineHost.onDone(cbId, json)   // json 里 final 表示结束
               window.EngineHost.onEvent(json)         // 主动推送（源仓库状态变化等）

   每条结果都是一个 JSON 对象，统一带 ok / error 字段；流式调用（搜索、首页）
   会分多次回同一个 cbId，最后一次 final:true。
   ========================================================================== */

(function () {
  'use strict';

  var API = window.PossiAPI;
  var D = window.POLARIS || {};

  var PREFS = null;
  var CFG = null;          // 当前源仓库配置
  var CFG_P = null;        // 正在加载配置的 promise
  var CFG_URL = '';        // 配置对应的地址（多仓切换后要重载）
  var HOME = { key: '', items: [], classes: [], p: null };
  var RAW = {};            // id → api.js 原始条目（详情/播放要用到 lines、base 之类）
  var LAST_DETAIL = {};    // id → 详情原始条目

  /* ---------------- 基础 ---------------- */

  function send(cbId, obj) {
    try {
      if (window.EngineHost && window.EngineHost.onDone) {
        window.EngineHost.onDone(cbId, JSON.stringify(obj || {}));
      }
    } catch (e) { /* 原生层已经销毁，忽略 */ }
  }

  function event(obj) {
    try {
      if (window.EngineHost && window.EngineHost.onEvent) {
        window.EngineHost.onEvent(JSON.stringify(obj || {}));
      }
    } catch (e) { /* ignore */ }
  }

  function msg(e) {
    return String((e && e.message) || e || 'unknown');
  }

  function prefs() {
    if (!PREFS) {
      try { PREFS = API.getPrefs(); } catch (e) { PREFS = {}; }
    }
    return PREFS;
  }

  function repoUrl() {
    var p = prefs();
    var list = p.repos;
    if (list && list.length && p.repoId) {
      for (var i = 0; i < list.length; i++) {
        if (list[i] && list[i].id === p.repoId && list[i].url) return list[i].url;
      }
    }
    return p.tvbox || '';
  }

  function siteList() { return (CFG && CFG.sites) ? CFG.sites : []; }

  function builtin() {
    try { return API.builtinSites() || []; } catch (e) { return []; }
  }

  function siteByKey(key) {
    if (!key) return null;
    var i, list = siteList();
    for (i = 0; i < list.length; i++) if (list[i].key === key) return list[i];
    var base = builtin();
    for (i = 0; i < base.length; i++) if (base[i].key === key) return base[i];
    return null;
  }

  /* 和 app.js 的 activeSite() 同一套规则：用户选过的优先，其次第一个可搜的 CMS 站点 */
  function activeSite() {
    var sites = siteList();
    var want = prefs().siteKey;
    var i, base = builtin();
    if (want) {
      for (i = 0; i < base.length; i++) if (base[i].key === want) return base[i];
      for (i = 0; i < sites.length; i++) if (sites[i].key === want) return sites[i];
    }
    for (i = 0; i < sites.length; i++) {
      if (sites[i].searchable && sites[i].kind === 'cms') return sites[i];
    }
    if (base.length) return base[0];
    for (i = 0; i < sites.length; i++) if (sites[i].searchable) return sites[i];
    return sites.length ? sites[0] : null;
  }

  function sourceText() {
    var p = prefs();
    if (!repoUrl()) return '未配置源';
    if (!CFG) return '连接中…';
    var s = activeSite();
    if (s) return s.name;
    if (CFG.kind === 'repo') return '多仓配置';
    return (siteList().length || 0) + ' 个站点';
  }

  function ensureConfig(force) {
    var url = repoUrl();
    if (!url) return Promise.reject(new Error('未配置源仓库地址'));
    if (!force && CFG && CFG_URL === url) return Promise.resolve(CFG);
    if (!force && CFG_P) return CFG_P;
    var p = API.loadTVBoxConfig(url, { force: !!force }).then(function (cfg) {
      CFG = cfg;
      CFG_URL = url;
      CFG_P = null;
      HOME = { key: '', items: [], classes: [], p: null };
      event({ type: 'source', text: sourceText() });
      return cfg;
    }, function (e) {
      CFG_P = null;
      event({ type: 'source', text: '源仓库载入失败' });
      throw e;
    });
    CFG_P = p;
    return p;
  }

  /* ---------------- 条目 DTO ---------------- */

  /* 源站简介/演员里常带 HTML 实体（&nbsp; &amp;），网页版靠 innerHTML 自动解码，
     原生直接画文本，这里先解一遍。
     源站经常把 &nbsp; 再转义一次写成 &amp;nbsp;，只解一遍会留下字面量，
     所以整串解两遍（第二遍解出来的仍然是实体串时才算数，普通文本解两遍不变）。 */
  function unescOnce(s) {
    return String(s === null || s === undefined ? '' : s)
      .replace(/&nbsp;/gi, ' ')
      .replace(/&lt;/gi, '<')
      .replace(/&gt;/gi, '>')
      .replace(/&quot;/gi, '"')
      .replace(/&#39;/g, "'")
      .replace(/&ldquo;|&rdquo;/gi, '"')
      .replace(/&mdash;/gi, '—')
      .replace(/&amp;/gi, '&');
  }

  function unesc(s) {
    var t = unescOnce(s);
    /* 解完还带实体（&amp;nbsp; 这类二次转义）就再解一遍 */
    if (/&(nbsp|amp|lt|gt|quot|#39|ldquo|rdquo|mdash);/i.test(t)) t = unescOnce(t);
    return t.replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').replace(/^\s+|\s+$/g, '');
  }

  function dto(it) {
    if (!it) return null;
    return {
      id: String(it.id || ''),
      title: unesc(it.title),
      original: String(it.original || ''),
      year: String(it.year || ''),
      genre: String(it.genre || ''),
      type: String(it.type || ''),
      rating: String(it.rating === undefined || it.rating === null ? '' : it.rating),
      remarks: unesc(it.remarks),
      pic: String(it.pic || ''),
      picRef: String(it.picRef || ''),
      desc: unesc(it.desc),
      siteKey: String(it.siteKey || ''),
      siteName: String(it.siteName || ''),
      source: String(it.source || ''),
      siteKind: String(it.siteKind || ''),
      base: String(it.base || ''),
      vodId: String(it.vodId === undefined || it.vodId === null ? '' : it.vodId),
      url: String(it.url || ''),
      colors: it.colors || []
    };
  }

  function dtos(list) {
    var out = [], i, d;
    for (i = 0; i < (list || []).length; i++) {
      d = dto(list[i]);
      if (d && d.title) {
        RAW[d.id] = list[i];
        out.push(d);
      }
    }
    return out;
  }

  function epDTO(ep) {
    return {
      name: String(ep.name || ''),
      url: String(ep.url || ''),
      header: String(ep.header || ''),
      from: String(ep.from || ''),
      direct: !!ep.direct
    };
  }

  function detailDTO(it, site) {
    var lines = [], i, k;
    var src = (it.lines && it.lines.length) ? it.lines : [];
    if (!src.length && it.episodes && it.episodes.length) src = [{ from: '线路 1', eps: it.episodes }];
    for (i = 0; i < src.length; i++) {
      var eps = [];
      for (k = 0; k < (src[i].eps || []).length; k++) eps.push(epDTO(src[i].eps[k]));
      if (eps.length) lines.push({ from: String(src[i].from || ('线路 ' + (i + 1))), eps: eps });
    }
    var d = dto(it) || {};
    d.actors = unesc(it.actors);
    d.director = unesc(it.director);
    d.area = String(it.area || '');
    d.lang = String(it.lang || '');
    d.duration = String(it.duration || '');
    d.lines = lines;
    if (site) {
      d.siteKey = site.key || d.siteKey;
      d.siteName = site.name || d.siteName;
    }
    return d;
  }

  /* ---------------- 首页 ---------------- */

  function loadSiteHome(site) {
    if (!site || !site.api) return Promise.resolve({ items: [], classes: [] });
    if (HOME.key === site.key && HOME.items && HOME.items.length) {
      return Promise.resolve({ items: HOME.items, classes: HOME.classes });
    }
    if (HOME.p && HOME.key === site.key) return HOME.p;
    HOME.key = site.key;
    var p;
    if (site.kind === 'spider') {
      if (!CFG || !CFG.spider) return Promise.reject(new Error('该配置缺少 spider'));
      p = API.spiderHome(CFG.spider, site).then(function (res) {
        return { items: res.items || [], classes: res.classes || [] };
      });
    } else {
      p = API.latest(site.api).then(function (items) {
        return { items: items || [], classes: [] };
      });
    }
    HOME.p = p.then(function (r) {
      HOME.items = r.items;
      HOME.classes = r.classes;
      HOME.p = null;
      return r;
    }, function (e) {
      HOME.p = null;
      throw e;
    });
    return HOME.p;
  }

  function siteRails(name, items) {
    var chunks = [], i;
    for (i = 0; i < items.length && chunks.length < 3; i += 8) {
      var part = items.slice(i, i + 8);
      if (part.length < 3) break;
      chunks.push({
        title: chunks.length === 0 ? name + ' · 热门推荐' : name + ' · 更多',
        site: true,
        items: part
      });
    }
    if (!chunks.length && items.length) {
      chunks.push({ title: name + ' · 最新', site: true, items: items.slice(0, 8) });
    }
    return chunks;
  }

  /* 豆瓣四榜：放映厅的 db-* 分类直接用这份数据本地过滤，不发请求 */
  var DB_CATS = [
    { id: 'db-movie', name: '电影', db: 'movie' },
    { id: 'db-tv', name: '剧集', db: 'tv' },
    { id: 'db-show', name: '综艺', db: 'show' },
    { id: 'db-anime', name: '动漫', db: 'anime' }
  ];
  var DB_ROWS = null;
  var DB_P = null;

  function loadDoubanRows(limit) {
    if (DB_ROWS && DB_ROWS.length) return Promise.resolve(DB_ROWS);
    if (DB_P) return DB_P;
    DB_P = API.doubanRows(limit || 18).then(function (list) {
      DB_ROWS = (list || []).map(function (r) {
        return { id: String(r.id || ''), title: r.title, items: r.items || [] };
      }).filter(function (r) { return r.id && r.items.length; });
      DB_P = null;
      return DB_ROWS;
    }, function (e) {
      DB_P = null;
      throw e;
    });
    return DB_P;
  }

  function callHome(cbId) {
    var doubanRows = null, siteRows = null;

    function flush(final) {
      var rows = [];
      var preferSite = prefs().homePoster === '站点推荐';
      var db = doubanRows || [];
      var st = siteRows || [];
      rows = preferSite ? st.concat(db) : db.concat(st);
      send(cbId, {
        rows: rows,
        sourceText: sourceText(),
        site: (activeSite() || {}).name || '',
        final: !!final
      });
    }

    loadDoubanRows(18).then(function (list) {
      doubanRows = list.map(function (r) {
        return { id: r.id, title: r.title, items: dtos(r.items) };
      }).filter(function (r) { return r.items.length; });
      flush(false);
    }).catch(function () {
      doubanRows = [];
      flush(false);
    });

    ensureConfig(false).then(function () {
      var s = activeSite();
      if (!s) return null;
      return loadSiteHome(s).then(function (h) {
        return { site: s, home: h };
      });
    }).then(function (r) {
      if (r) {
        siteRows = siteRails(r.site.name || '源仓库', dtos(r.home.items));
        HOME.classes = r.home.classes || [];
      }
      flush(true);
    }).catch(function (e) {
      siteRows = siteRows || [];
      flush(true);
      event({ type: 'toast', text: '站点内容加载失败：' + msg(e) });
    });
  }

  /* ---------------- 搜索（流式） ---------------- */

  /* 搜索代号：每次新搜索 / 主动取消都 +1。旧的 callSearch 看到代号变了就停手：
     队列里还没派发的站点不再请求、不再往原生回包（省流量/资源，旧关键词的结果也不会串到新结果里） */
  var SEARCH_GEN = 0;

  function callSearch(cbId, a) {
    var kw = String(a.kw || '').replace(/^\s+|\s+$/g, '');
    if (!kw) {
      send(cbId, { ok: false, error: '请输入关键词', final: true });
      return;
    }
    var myGen = ++SEARCH_GEN;
    function stale() { return myGen !== SEARCH_GEN; }
    var groups = [];
    var finished = false;

    function flush(final, extra) {
      if (stale()) { if (final) finished = true; return; }
      var o = { groups: groups.slice(), final: !!final };
      if (extra) for (var k in extra) o[k] = extra[k];
      send(cbId, o);
      if (final) finished = true;
    }
    /* 被新搜索取代时，给旧 cbId 回一个 cancelled + final，让原生侧的请求表能清理掉，不再有后续回调 */
    function closeCancelled() {
      if (finished) return;
      finished = true;
      send(cbId, { ok: true, cancelled: true, groups: [], final: true });
    }

    ensureConfig(false).then(function () {
      if (stale()) { closeCancelled(); return; }
      var cur = activeSite();
      var sites = siteList().filter(function (s) { return s && s.api && s.searchable; });
      /* 搜索顺序：当前站点 → 玩偶哥哥 → CMS 直连 → 其它 spider。
         玩偶哥哥资源准、起播稳，排前面让它最先回包上屏（原生搜索页也会把它置顶）。 */
      function sitePrio(s) {
        if (cur && s.key === cur.key) return 0;
        var n = String(s.name || '') + ' ' + String(s.key || '');
        if (n.indexOf('玩偶') >= 0 || /wogg/i.test(n)) return 1;
        return s.kind === 'cms' ? 2 : 3;
      }
      sites = sites.slice().sort(function (a, b) { return sitePrio(a) - sitePrio(b); });
      API.setSearchConfig({ threads: 6, exact: false });
      return API.aggregateSearch(kw, sites, function (g) {
        if (stale()) return;
        groups.push({
          siteKey: g.key || '',
          siteName: g.name || '',
          error: g.error || '',
          items: dtos(g.items)
        });
        if (!finished) flush(false);
      }, function (prog) {
        if (stale()) return;
        if (prog && prog.total > 0 && prog.done >= prog.total && !finished) flush(true);
      }, stale);
    }).then(function () {
      if (finished) return;
      if (stale()) closeCancelled(); else flush(true);
    }).catch(function (e) {
      if (finished) return;
      if (stale()) { closeCancelled(); return; }
      finished = true;
      send(cbId, { ok: false, error: msg(e), final: true });
    });
  }

  /* ---------------- 实时热门搜索 ---------------- */

  function callHotSearch(cbId) {
    API.hotSearchTitles().then(function (titles) {
      send(cbId, { ok: true, titles: titles || [], final: true });
    }).catch(function (e) {
      send(cbId, { ok: false, error: msg(e), titles: [], final: true });
    });
  }

  /* ---------------- 搜索预判（豆瓣联想） ---------------- */

  function callSuggest(cbId, a) {
    var kw = String(a.kw || '').replace(/^\s+|\s+$/g, '');
    if (!kw || !API.doubanSuggest) {
      send(cbId, { ok: true, items: [], final: true });
      return;
    }
    API.doubanSuggest(kw).then(function (list) {
      send(cbId, { ok: true, items: list || [], final: true });
    }).catch(function () {
      send(cbId, { ok: true, items: [], final: true });
    });
  }

  /* ---------------- 详情 ---------------- */

  function callDetail(cbId, a) {
    var key = String(a.id || '');
    var it = RAW[key] || LAST_DETAIL[key];
    if (!it) {
      send(cbId, { ok: false, error: '条目已过期，请重新搜索', final: true });
      return;
    }
    var site = siteByKey(it.siteKey) || activeSite();
    ensureConfig(false).catch(function () { return null; }).then(function () {
      site = siteByKey(it.siteKey) || activeSite();
      var p;
      if (site && site.kind === 'spider' && CFG && CFG.spider) {
        p = API.spiderDetail(CFG.spider, site, it.vodId || it.id);
      } else if (it.base && it.vodId) {
        p = API.detail({ base: it.base, vodId: it.vodId });
      } else {
        p = Promise.resolve(it);
      }
      return p;
    }).then(function (full) {
      if (!full) {
        send(cbId, { ok: false, error: '没有取到详情', final: true });
        return;
      }
      if (!full.siteKey && site) full.siteKey = site.key;
      if (!full.siteName && site) full.siteName = site.name;
      LAST_DETAIL[key] = full;
      RAW[full.id || key] = full;
      var d = detailDTO(full, site);
      var out = { ok: true, item: d, final: true };
      /* 豆瓣 / 精选条目本来就没有片源（网页版点开是「按片名搜一次」），
         原生这边同样把片名带回去，让界面直接转成搜索 */
      if (!d.lines || !d.lines.length) out.searchTitle = d.title || '';
      send(cbId, out);
    }).catch(function (e) {
      send(cbId, { ok: false, error: msg(e), final: true });
    });
  }

  /* ---------------- 播放地址 ---------------- */

  function spiderHeaderText(h) {
    if (!h) return '';
    if (typeof h === 'string') {
      var t = h.replace(/^\s+|\s+$/g, '');
      if (!t) return '';
      if (t.charAt(0) !== '{' && t.charAt(0) !== '[') return t;
      try { return spiderHeaderText(JSON.parse(t)); } catch (e) { return ''; }
    }
    if (typeof h === 'object') {
      var out = [];
      for (var k in h) {
        if (!Object.prototype.hasOwnProperty.call(h, k)) continue;
        var v = h[k];
        if (v === null || v === undefined || v === '') continue;
        out.push(k + ': ' + String(v).replace(/[\r\n]+/g, ' '));
      }
      return out.join('\r\n');
    }
    return '';
  }

  function normName(n) {
    return String(n || '').replace(/[\s\u3000]+/g, '').toLowerCase();
  }

  /* 候选线路：当前线路排第一，其余线路里同名的那一集依次兜底（同 app.js playCandidates 的骨架） */
  function candidates(it, from, playId, epName) {
    var lines = (it && it.lines) || [];
    var list = [{ from: from || '', playId: playId || '' }];
    var want = normName(epName);
    for (var k = 0; k < lines.length; k++) {
      if (lines[k].from === from) continue;
      var eps = lines[k].eps || [];
      for (var m = 0; m < eps.length; m++) {
        if (want && normName(eps[m].name) === want) {
          list.push({ from: lines[k].from, playId: eps[m].url });
          break;
        }
      }
    }
    return list;
  }

  /* ---------------- parse=1 解析（TVBox 的 jx 接口） ---------------- */

  /* 从解析接口的返回（JSON 或网页）里抠出真正的播放直链。
     常见形态：{url:"..."} / {data:{url:"..."}} / {data:"https://..."} / 网页里嵌 m3u8。 */
  function pickMediaFromParse(text) {
    var body = String(text || '').replace(/\\\//g, '/');
    if (!body) return '';
    var raw = body.replace(/^\uFEFF/, '').replace(/^\s+/, '');
    if (raw.charAt(0) === '{' || raw.charAt(0) === '[') {
      var o = null;
      try { o = JSON.parse(raw); } catch (e) { o = null; }
      if (!o) { try { o = API.parseLooseJson(body); } catch (e2) { o = null; } }
      var cand = [];
      if (o && typeof o === 'object') {
        cand.push(o.url, o.playUrl, o.play_url, o.src, o.video, o.videoUrl);
        if (o.data && typeof o.data === 'object') cand.push(o.data.url, o.data.playUrl, o.data.play_url, o.data);
        else if (typeof o.data === 'string') cand.push(o.data);
        if (o.result && typeof o.result === 'object') cand.push(o.result.url, o.result.playUrl);
      }
      for (var i = 0; i < cand.length; i++) {
        var u = cand[i];
        if (typeof u === 'string' && /^https?:\/\//i.test(u)) return u;
      }
    }
    var m = /https?:\/\/[^\s"'<>\\]+?\.(?:m3u8|mp4|flv)(?:\?[^\s"'<>\\]*)?/i.exec(body);
    if (m) return m[0];
    var m2 = /["']url["']\s*:\s*["']([^"']{8,})["']/i.exec(body);
    if (m2 && /^https?:\/\//i.test(m2[1])) return m2[1];
    return '';
  }

  /* parse=1：playerContent 给的通常不是直链，而是网页/播放页地址。
     按源仓库配置里的 parses（jx 解析接口）逐个试：把地址拼到接口后取回真直链。
     全部失败返回 ''，调用方再兜底原地址 / 下一条候选。 */
  function resolveParseUrl(targetUrl) {
    var list = (CFG && CFG.parses) || [];
    if (!/^https?:\/\//i.test(targetUrl || '') || !list.length) return Promise.resolve('');
    var i = 0;
    function next() {
      if (i >= list.length) return Promise.resolve('');
      var p = list[i++] || {};
      var base = String(p.url || '');
      if (!/^https?:\/\//i.test(base)) return next();
      var api = base + encodeURIComponent(targetUrl);
      return API.httpText(api, 'Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36', 12).then(function (text) {
        var u = pickMediaFromParse(text);
        if (u) return u;
        return next();
      }, function () { return next(); });
    }
    return next();
  }

  function danmakuUrlOf(res) {
    var d = res && res.danmaku;
    if (!d) return '';
    if (typeof d === 'string') return d.trim();
    if (Array.isArray(d)) {
      for (var i = 0; i < d.length; i++) {
        var x = d[i];
        if (x && x.url) return String(x.url).trim();
        if (typeof x === 'string' && x.trim()) return x.trim();
      }
    }
    if (typeof d === 'object' && d.url) return String(d.url).trim();
    return '';
  }

  function callPlay(cbId, a) {
    var key = String(a.id || '');
    var it = LAST_DETAIL[key] || RAW[key];
    if (!it) {
      send(cbId, { ok: false, error: '条目已过期', final: true });
      return;
    }
    var site = siteByKey(it.siteKey) || activeSite();
    var from = String(a.from || '');
    var playId = String(a.playId || '');
    var epName = String(a.name || '');

    /* 直链站点（苹果CMS 且集地址本身就是 http）：直接播 */
    if (!(site && site.kind === 'spider') || !CFG || !CFG.spider) {
      if (/^https?:\/\//i.test(playId)) {
        send(cbId, {
          ok: true,
          url: playId,
          header: String(a.header || ''),
          name: epName,
          from: from,
          final: true
        });
        return;
      }
      /* 分享页 / 播放页：抠一次直链 */
      API.extractMediaUrl(playId).then(function (real) {
        send(cbId, { ok: true, url: real, header: String(a.header || ''), name: epName, from: from, final: true });
      }).catch(function (e) {
        send(cbId, { ok: false, error: msg(e), final: true });
      });
      return;
    }

    var cands = candidates(it, from, playId, epName);
    if (!cands.length || !cands[0].playId) {
      send(cbId, { ok: false, error: '该片源没有播放标识', final: true });
      return;
    }
    var lastMsg = '';

    function attempt(i) {
      if (i >= cands.length) {
        send(cbId, {
          ok: false,
          error: lastMsg || '这条线路取不到播放地址，换个线路试试',
          final: true
        });
        return;
      }
      var c = cands[i];
      API.spiderPlayer(CFG.spider, site, c.from, c.playId).then(function (res) {
        var url = (res && (res.url || res.playUrl)) || '';
        var header = spiderHeaderText(res && res.header);
        var needParse = res && (res.parse === 1 || res.parse === '1');
        var m = String((res && (res.msg || res.errMsg)) || '');
        if (m) lastMsg = m;
        if (m && m.indexOf('扫码') >= 0) {
          send(cbId, { ok: false, error: '扫码登录未完成，重新点播放可再次弹出二维码', final: true });
          return;
        }
        if (!url) { attempt(i + 1); return; }
        function finish(realUrl) {
          send(cbId, {
            ok: true,
            url: realUrl,
            header: header,
            name: epName,
            from: c.from || from,
            format: String((res && res.format) || ''),
            danmaku: danmakuUrlOf(res),
            switched: i > 0,
            final: true
          });
        }
        if (!needParse) { finish(url); return; }
        /* parse=1：先按配置里的 jx 解析接口解一次；都解不出来就把原地址原样交给播放器试
           （有些源标了 parse=1，其实 url 本身就能播；真播不了播放器会继续换线） */
        resolveParseUrl(url).then(function (real) {
          finish(real || url);
        }, function () { finish(url); });
      }).catch(function () { attempt(i + 1); });
    }
    attempt(0);
  }

  /* ---------------- 直播 ---------------- */

  function liveDTO(l) {
    return {
      key: String(l.key || ''),
      name: String(l.name || ''),
      url: String(l.url || l.api || ''),
      ua: String(l.ua || '')
    };
  }

  function callLive(cbId, a) {
    ensureConfig(false).then(function () {
      var lives = (CFG && CFG.lives) || [];
      var sources = [];
      for (var i = 0; i < lives.length; i++) sources.push(liveDTO(lives[i]));
      var idx = parseInt(a.index, 10);
      if (isNaN(idx) || idx < 0 || idx >= lives.length) idx = 0;
      if (!lives.length) {
        send(cbId, { ok: false, error: '源仓库里没有直播源', sources: [], channels: [], final: true });
        return;
      }
      API.loadLiveList(lives[idx]).then(function (chs) {
        var out = [];
        for (var k = 0; k < chs.length; k++) {
          out.push({
            name: String(chs[k].name || ''),
            url: String(chs[k].url || ''),
            group: String(chs[k].group || ''),
            logo: String(chs[k].logo || ''),
            ua: String(chs[k].ua || '')
          });
        }
        send(cbId, { sources: sources, index: idx, channels: out, final: true });
      }).catch(function (e) {
        send(cbId, { ok: false, error: msg(e), sources: sources, index: idx, channels: [], final: true });
      });
    }).catch(function (e) {
      send(cbId, { ok: false, error: msg(e), final: true });
    });
  }

  /* ---------------- 云盘（WebDAV） ---------------- */

  function callDav(cbId, a) {
    var p = prefs();
    var base = String(a.base || p.davUrl || '');
    var user = String(a.user || p.davUser || '');
    var pass = String(a.pass || p.davPass || '');
    var path = String(a.path || '');
    if (!base) {
      send(cbId, { ok: false, error: '未配置 WebDAV 地址', final: true });
      return;
    }
    API.davList(base, user, pass, path).then(function (res) {
      var entries = [];
      for (var i = 0; i < (res.entries || []).length; i++) {
        var e = res.entries[i];
        entries.push({
          name: String(e.name || ''),
          url: String(e.url || ''),
          path: String(e.path || ''),
          isDir: !!e.isDir,
          size: e.size || 0,
          ext: String(e.ext || '')
        });
      }
      send(cbId, {
        entries: entries,
        path: res.path || path,
        base: base,
        auth: API.davBasic(user, pass),
        final: true
      });
    }).catch(function (e) {
      send(cbId, { ok: false, error: msg(e), final: true });
    });
  }

  /* ---------------- 放映厅：分类 + 翻页 ---------------- */

  /* 和 app.js 的 hallCats() 一套规则：全部 + 豆瓣四榜 + 源仓库自己的分类 */
  function hallCats() {
    var out = [{ id: '', name: '全部' }];
    var used = { '全部': 1 };
    var i;
    for (i = 0; i < DB_CATS.length; i++) {
      used[DB_CATS[i].name] = 1;
      out.push({ id: DB_CATS[i].id, name: DB_CATS[i].name });
    }
    var list = HOME.classes || [];
    for (i = 0; i < list.length; i++) {
      var c = list[i] || {};
      var name = String(c.name || '');
      if (!name || used[name]) continue;
      used[name] = 1;
      out.push({ id: String(c.id === undefined ? '' : c.id), name: name });
    }
    return out;
  }

  /* 手机版首页分类：全部 + 源站自己的分类（电影 / 电视剧 / 短剧…）。
     不带豆瓣四榜：手机首页要能直接点开播放，豆瓣条目没有线路；而且源站分类同名（电影/剧集）时不能被豆瓣挤掉。 */
  function siteCats() {
    var out = [{ id: '', name: '全部' }];
    var used = { '全部': 1 };
    var list = HOME.classes || [];
    for (var i = 0; i < list.length; i++) {
      var c = list[i] || {};
      var name = String(c.name || '');
      if (!name || used[name]) continue;
      used[name] = 1;
      out.push({ id: String(c.id === undefined ? '' : c.id), name: name });
    }
    return out;
  }

  /* 全部 = 豆瓣四榜 + 站点首屏，按「片名|年份」去重（同 app.js 的 hallAggregate） */
  function aggregateHome(site) {
    var seen = {};
    var out = [];
    function push(list) {
      for (var i = 0; i < (list || []).length; i++) {
        var it = list[i];
        if (!it || !it.title) continue;
        var k = String(it.title) + '|' + String(it.year || '');
        if (seen[k]) continue;
        seen[k] = 1;
        out.push(it);
      }
    }
    return loadDoubanRows(18).catch(function () { return []; }).then(function (rows) {
      for (var i = 0; i < rows.length; i++) push(rows[i].items);
      if (!site) return out;
      return loadSiteHome(site).then(function (h) {
        push(h.items);
        return out;
      }, function () { return out; });
    });
  }

  function callCategory(cbId, a) {
    var catId = String(a.id === undefined || a.id === null ? '' : a.id);
    var siteOnly = !!a.siteOnly;
    var page = parseInt(a.page, 10);
    if (isNaN(page) || page < 1) page = 1;

    function catsNow() { return siteOnly ? siteCats() : hallCats(); }

    function pack(site, items, p, pageCount) {
      send(cbId, {
        ok: true,
        cats: catsNow(),
        catId: catId,
        page: p,
        pageCount: pageCount || 1,
        siteName: (site && site.name) || '',
        items: dtos(items),
        final: true
      });
    }

    /* 豆瓣分类：本地过滤已经拉过的四榜，不发请求 */
    if (catId.indexOf('db-') === 0) {
      var kind = catId.slice(3);
      loadDoubanRows(18).then(function (rows) {
        var row = null;
        for (var i = 0; i < rows.length; i++) if (rows[i].id === kind) { row = rows[i]; break; }
        send(cbId, {
          ok: true,
          cats: hallCats(),
          catId: catId,
          page: 1,
          pageCount: 1,
          siteName: '豆瓣',
          items: dtos(row ? row.items : []),
          final: true
        });
      }).catch(function (e) {
        send(cbId, {
          ok: false, error: msg(e), cats: catsNow(), catId: catId,
          items: [], page: 1, pageCount: 1, final: true
        });
      });
      return;
    }

    ensureConfig(false).then(function () {
      var site = activeSite();
      if (!catId) {
        /* 手机首页（siteOnly）：只拉当前站点自己的首屏，不走豆瓣聚合 ——
           省掉豆瓣四榜的一长串请求，首屏海报墙直接出；也避免豆瓣失败时把源站分类/内容一起吞掉。 */
        if (siteOnly) {
          if (!site) throw new Error('还没有片源，先去「源仓库」选一个站点');
          return loadSiteHome(site).then(function (h) {
            if (h && h.classes && h.classes.length) HOME.classes = h.classes;
            return { site: site, items: h.items || [], page: 1, pageCount: 1 };
          });
        }
        return aggregateHome(site).then(function (items) {
          return { site: site, items: items, page: 1, pageCount: 1 };
        });
      }
      if (!site) throw new Error('还没有片源，先去「源仓库」选一个站点');
      if (site.kind === 'spider' && CFG && CFG.spider) {
        return API.spiderCategory(CFG.spider, site, catId, page, '').then(function (r) {
          return { site: site, items: r.items || [], page: r.page || page, pageCount: r.pageCount || 1 };
        });
      }
      /* CMS 站点没有分类接口：用最新列表按 type / genre 过滤 */
      return API.latest(site.api, page).then(function (items) {
        var filtered = (items || []).filter(function (it) {
          return catId === '全部' || it.type === catId || it.genre === catId;
        });
        return { site: site, items: filtered, page: page, pageCount: 6 };
      });
    }).then(function (r) {
      pack(r.site, r.items, r.page, r.pageCount);
    }).catch(function (e) {
      send(cbId, {
        ok: false, error: msg(e), cats: catsNow(), catId: catId,
        items: [], page: 1, pageCount: 1, final: true
      });
    });
  }

  /* ---------------- 音乐（复用 web/js/music.js 那套引擎） ---------------- */

  function musicDTO(s) {
    return {
      id: String(s.id || ''),
      name: unesc(s.name || ''),
      artist: unesc(s.artist || ''),
      album: unesc(s.album || ''),
      source: String(s.source || 'netease'),
      picId: String(s.picId || s.id || ''),
      urlId: String(s.urlId || s.id || ''),
      lyricId: String(s.lyricId || s.id || ''),
      dur: Number(s.dur || 0) || 0,
      cv: !!s.cv
    };
  }

  function songOf(a) {
    var s = a.song || {};
    return {
      id: String(s.id || ''),
      name: String(s.name || ''),
      artist: String(s.artist || ''),
      album: String(s.album || ''),
      source: String(s.source || 'netease'),
      picId: String(s.picId || s.id || ''),
      urlId: String(s.urlId || s.id || ''),
      lyricId: String(s.lyricId || s.id || ''),
      dur: Number(s.dur || 0) || 0
    };
  }

  function musicEngine() {
    var M = window.PossiMusic;
    if (!M) throw new Error('音乐引擎未加载');
    return M;
  }

  function callMusicSearch(cbId, a) {
    var kw = String(a.kw || '').replace(/^\s+|\s+$/g, '');
    var page = parseInt(a.page, 10);
    if (isNaN(page) || page < 1) page = 1;
    if (!kw) {
      send(cbId, { ok: true, items: [], page: 1, kw: kw, final: true });
      return;
    }
    var p;
    try { p = musicEngine().search(kw, 'netease', page, 30); } catch (e) {
      send(cbId, { ok: false, error: msg(e), items: [], final: true });
      return;
    }
    p.then(function (list) {
      var out = [], i;
      for (i = 0; i < (list || []).length; i++) out.push(musicDTO(list[i]));
      send(cbId, { ok: true, items: out, page: page, kw: kw, final: true });
    }).catch(function (e) {
      send(cbId, { ok: false, error: msg(e), items: [], page: page, kw: kw, final: true });
    });
  }

  function callMusicUrl(cbId, a) {
    var song = songOf(a);
    var p;
    try { p = musicEngine().url(song, song.source, 320); } catch (e) {
      send(cbId, { ok: false, error: msg(e), final: true });
      return;
    }
    p.then(function (u) {
      send(cbId, { ok: true, url: String(u || ''), song: song, final: true });
    }).catch(function (e) {
      send(cbId, { ok: false, error: msg(e), song: song, final: true });
    });
  }

  /* 封面包 / 歌词都是「拿不到就当没有」，不抛错 */
  function callMusicPic(cbId, a) {
    var song = songOf(a);
    var p;
    try { p = musicEngine().pic(song, song.source, 300); } catch (e) {
      send(cbId, { ok: false, url: '', final: true });
      return;
    }
    p.then(function (u) {
      send(cbId, { ok: !!u, url: String(u || ''), final: true });
    }).catch(function () {
      send(cbId, { ok: false, url: '', final: true });
    });
  }

  function callMusicLyric(cbId, a) {
    var song = songOf(a);
    var p;
    try { p = musicEngine().lyric(song, song.source); } catch (e) {
      send(cbId, { ok: false, error: msg(e), final: true });
      return;
    }
    p.then(function (r) {
      var lines = [];
      try {
        var parsed = window.PossiMusic.parseLrc(r && r.lrc ? r.lrc : '');
        for (var i = 0; i < (parsed || []).length; i++) {
          lines.push({ t: parsed[i].t, s: unesc(parsed[i].s) });
        }
      } catch (e) { lines = []; }
      send(cbId, {
        ok: true,
        lrc: String((r && r.lrc) || ''),
        tlrc: String((r && r.tlrc) || ''),
        lines: lines,
        final: true
      });
    }).catch(function (e) {
      send(cbId, { ok: false, error: msg(e), lines: [], final: true });
    });
  }

  /* ---------------- 设置（只读写 localStorage 里那一份，和网页版共用） ---------------- */

  function callPrefs() {
    return { prefs: prefs(), sourceText: sourceText() };
  }

  function callSavePrefs(a) {
    var p = prefs();
    var patch = a.patch || {};
    for (var k in patch) {
      if (Object.prototype.hasOwnProperty.call(patch, k)) p[k] = patch[k];
    }
    API.savePrefs(p);
    PREFS = p;
    CFG = null;
    CFG_URL = '';
    CFG_P = null;
    /* 换源 / 换仓之后把首页缓存一起作废，下次 home 重新拉 */
    HOME = { key: '', items: [], classes: [], p: null };
    return { prefs: p, sourceText: sourceText() };
  }

  /* 设置页要的「源仓库」「多仓列表」「版本」一次性给全 */
  function callMeta() {
    var p = prefs();
    var repos = [];
    var list = p.repos || [];
    for (var i = 0; i < list.length; i++) {
      repos.push({
        id: String(list[i].id || ''),
        name: String(list[i].name || ''),
        url: String(list[i].url || '')
      });
    }
    var sites = [];
    var all = siteList();
    for (i = 0; i < all.length; i++) {
      sites.push({
        key: String(all[i].key || ''),
        name: String(all[i].name || ''),
        kind: String(all[i].kind || ''),
        searchable: !!all[i].searchable
      });
    }
    return {
      prefs: p,
      repos: repos,
      sites: sites,
      repoId: String(p.repoId || ''),
      repoUrl: repoUrl(),
      siteKey: (activeSite() || {}).key || '',
      siteName: (activeSite() || {}).name || '',
      version: String((D.version && D.version.no) || ''),
      appName: String((D.version && D.version.name) || 'Possi'),
      sourceText: sourceText()
    };
  }

  function callUpdate(args) {
    var product = (args && args.product) ? String(args.product) : 'tv';
    return API.githubLatestRelease(product).then(function (rel) {
      var assets = [];
      var arr = (rel && rel.assets) || [];
      for (var i = 0; i < arr.length; i++) {
        assets.push({
          name: String(arr[i].name || ''),
          url: String(arr[i].browser_download_url || ''),
          size: Number(arr[i].size || 0)
        });
      }
      var tag = String((rel && rel.tag_name) || '');
      /* 纯版本号（去掉 phone-/tv- 前缀和 v）：两端的比较 / 展示都用这个 */
      var version = tag.replace(/^(phone|tv)[-_]/i, '').replace(/^v/i, '');
      return {
        tag: tag,
        version: version,
        name: String((rel && rel.name) || ''),
        notes: String((rel && rel.body) || ''),
        url: String((rel && rel.html_url) || ''),
        published: String((rel && rel.published_at) || ''),
        assets: assets
      };
    });
  }

  /* ---------------- 启动 ---------------- */

  function callBoot() {
    var p = prefs();
    var sites = [];
    var i;
    var list = siteList();
    for (i = 0; i < list.length; i++) {
      sites.push({
        key: String(list[i].key || ''),
        name: String(list[i].name || ''),
        kind: String(list[i].kind || ''),
        api: String(list[i].api || ''),
        searchable: !!list[i].searchable
      });
    }
    var base = builtin();
    for (i = 0; i < base.length; i++) {
      sites.push({
        key: String(base[i].key || ''),
        name: String(base[i].name || ''),
        kind: 'cms',
        api: String(base[i].api || ''),
        searchable: true
      });
    }
    /* 配置在后台拉：开屏不等它，回来再推事件改顶栏 */
    ensureConfig(false).catch(function () { });

    return {
      prefs: p,
      sourceText: sourceText(),
      site: (activeSite() || {}).name || '',
      sites: sites,
      builtin: base.length,
      configured: !!repoUrl(),
      version: 1
    };
  }

  /* ---------------- 路由 ---------------- */

  var CALLS = {
    boot: function (a, cbId) { return callBoot(); },
    home: function (a, cbId) { callHome(cbId); return null; },
    search: function (a, cbId) { callSearch(cbId, a); return null; },
    /* 输入被清空 / 还在拼音组合时调一下：把正在跑的那轮搜索作废掉（剩余站点不再请求） */
    cancelSearch: function () { SEARCH_GEN++; return { cancelled: true }; },
    detail: function (a, cbId) { callDetail(cbId, a); return null; },
      hotSearch: function (a, cbId) { callHotSearch(cbId); return null; },
    suggest: function (a, cbId) { callSuggest(cbId, a); return null; },
    play: function (a, cbId) { callPlay(cbId, a); return null; },
    live: function (a, cbId) { callLive(cbId, a); return null; },
    dav: function (a, cbId) { callDav(cbId, a); return null; },
    category: function (a, cbId) { callCategory(cbId, a); return null; },
    musicSearch: function (a, cbId) { callMusicSearch(cbId, a); return null; },
    musicUrl: function (a, cbId) { callMusicUrl(cbId, a); return null; },
    musicPic: function (a, cbId) { callMusicPic(cbId, a); return null; },
    musicLyric: function (a, cbId) { callMusicLyric(cbId, a); return null; },
    meta: function () { return callMeta(); },
    update: function (a) { return callUpdate(a); },
    prefs: function () { return callPrefs(); },
    savePrefs: function (a) { return callSavePrefs(a); },
    classes: function () { return { classes: HOME.classes || [] }; }
  };

  window.Engine = {
    ready: true,
    call: function (name, argsJson, cbId) {
      var args = {};
      try { args = JSON.parse(argsJson || '{}'); } catch (e) { args = {}; }
      var fn = CALLS[name];
      if (!fn) {
        send(cbId, { ok: false, error: '未知调用 ' + name, final: true });
        return;
      }
      try {
        var res = fn(args, cbId);
        if (res && typeof res.then === 'function') {
          res.then(function (r) {
            if (r) send(cbId, Object.assign({ ok: true }, r, { final: true }));
          }, function (e) {
            send(cbId, { ok: false, error: msg(e), final: true });
          });
        } else if (res) {
          send(cbId, Object.assign({ ok: true }, res, { final: true }));
        }
      } catch (e) {
        send(cbId, { ok: false, error: msg(e), final: true });
      }
    }
  };
})();
