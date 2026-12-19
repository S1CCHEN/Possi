/* ==========================================================================
   Possi · app.js
   页面渲染 + 路由 + 遥控按键 + 开屏 / 搜索 / 源仓库 / WebDAV / 播放器
   兼容 ES5 语法，适配 Android WebView / 电视盒
   ========================================================================== */

(function () {
  'use strict';

  /* ---------------- 老 WebView 兼容垫片 ---------------- */
  if (!Element.prototype.matches) {
    Element.prototype.matches = Element.prototype.msMatchesSelector;
  }
  if (!Element.prototype.closest) {
    Element.prototype.closest = function (sel) {
      var node = this;
      while (node && node.nodeType === 1) {
        if (node.matches(sel)) return node;
        node = node.parentElement;
      }
      return null;
    };
  }

  var D = window.POLARIS;
  var API = window.PossiAPI;
  var LOGO = 'img/logo-ribbon.png';

  /* 首页轮换池在 data.js 里放了 10 组（剧照 + 片名 logo），每次启动随机挑 6 组。
     放在这里而不是渲染时挑：heroIndex、进度条根数都按最终数组算，
     中途换数组会让页码和进度条对不上。 */
  (function pickHeroSlides() {
    var all = (D && D.heroSlides) || [];
    if (all.length <= 6) return;
    for (var i = all.length - 1; i > 0; i--) {
      var j = Math.floor(Math.random() * (i + 1));
      var t = all[i]; all[i] = all[j]; all[j] = t;
    }
    D.heroSlides = all.slice(0, 6);
  })();

  var S = {
    route: 'home',
    filter: '全部',
    heroIndex: 0,
    heroTimer: null,
    prefs: API.getPrefs(),
    overlay: null,
    stack: [],
    stackLand: [],          /* 每层浮层下面那层的焦点落点，见 openOverlay */
    booting: true,
    settingsPane: 'display',
    /* 设置页的二级菜单：{ key, anchor } —— anchor 是触发它的那一行，
       收起时焦点要回到它身上 */
    setMenu: null,
    /* 设置页最后聚焦的那一行（data-key）。源仓库状态一变就会重画整块正文，
       重画后靠这个 key 把焦点找回来，否则遥控器就「丢光标」了 */
    settingsFocus: '',
    /* 设置页里的法务文档二级页：'privacy' | 'terms' | '' */
    settingsDoc: '',
    /* 从哪一行点进文档的，返回时焦点要回到那一行 */
    docBackKey: '',
    /* 缓存管理的原生数据 {dir,img,imgCount,dex,free}，进面板时拉一次 */
    cache: null,
    /* WebDAV 连接测试结果 {state:'testing'|'ok'|'fail', count, msg} */
    davTest: null,
    /* 引导页当前步骤 */
    guideStep: 0,
    search: { query: '', tab: 0, items: D.trending.slice(), loading: false, source: 'demo', error: null },
    prompt: { key: '', label: '', value: '', placeholder: '' },
    player: { item: D.hero, playing: true, progress: 0.06, duration: 8700, timer: null, video: null },
    source: {
      config: null, loading: false, error: '', candidates: [],
      view: 'sites', channels: [], live: null, channelsLoading: false,
      classes: [], cats: [], clsName: '', clsId: '',
      catItems: [], catLoading: false, catPage: 1, catPageCount: 1,
      homeItems: [], homeLoading: false, homeApi: '', homePromise: null, repo: null
    },
    detail: { item: null, loading: false, error: '', episodes: [], from: '', lines: [], lineIdx: 0 },
    live: { key: '', channels: [], loading: false, error: '', group: '全部', loadedKey: '', sourceIndex: 0 },
    mediaInfo: {},
    douban: { loading: false, loaded: false, rows: [] },
    search: {
      query: '', tab: 0, items: [], loading: false, source: 'demo', error: null,
      groups: [], active: '全部', sources: [], done: false, kbHidden: false,
      /* cands = 首字母猜出来的候选（「你可能在找」那条），tried = 这次实际搜的是哪一个 */
      py: null, expand: '', cands: [], tried: ''
    },
    dav: { path: '', entries: [], loading: false, error: '' },
    musicDav: { path: '', entries: [], loading: false, error: '' },
    /* 音乐页：mode = 'online'（搜索在线音乐）| 'dav'（WebDAV 音乐目录）
       list 是在线搜索结果；cur 是正在播的那首在 list 里的下标（-1 表示没在播） */
    music: {
      mode: 'online', q: '', source: 'netease',
      /* tab：单曲 / 歌手 / 歌单 —— 聚合搜索的三个分类 */
      tab: 'song',
      /* list 是搜索回来的原始单曲；queue 是真正在放的那串（点歌单时会换成整张专辑） */
      list: [], queue: [], loading: false, error: '',
      cur: -1, playing: false, t: 0, dur: 0,
      cover: '', lyricText: '', lines: [], line: -1,
      audio: null, urlCache: {}, picCache: {},
      /* 换源重试：当前源放不出来时按 altSrcs 逐个试，tryIdx 记试到第几个 */
      altSrcs: [], tryIdx: 0, wall: '',
      /* 分页：page 已取到第几页，more 上游还有没有，loadingMore 追加中 */
      page: 0, more: true, loadingMore: false,
      /* 长按 OK 出来的行抽屉：null = 没开；kind = 'row' | 'src' */
      menu: null, menuI: -1, menuKind: 'row',
      /* 焦点记忆：离开音乐页再回来落回原来那一首 */
      focusI: -1,
      /* paintMusicRows 用：上一次画成「在播」的行号 */
      __paintedCur: -1
    },
    /* 扫码推送源仓库：url = 原生起的局域网接收页地址 */
    qr: { url: '', error: '', done: false, running: false },
    /* 扫码导入音源：done 是本次已导入的个数 */
    lxQr: { url: '', error: '', done: 0 },
    /* P2P / TVBus 直播引擎状态缓存（设置页点刷新时由原生返回） */
    p2p: { info: null }
  };

  /* 音乐相关偏好的默认值：老用户存下来的 prefs 里没有这几个键，
     不在这里补一份，「自动换源」会被判成关、音源会是空字符串。 */
  if (S.prefs.musicAlt === undefined) S.prefs.musicAlt = true;
  if (!S.prefs.musicSrc) S.prefs.musicSrc = 'netease';
  if (!S.prefs.musicBit) S.prefs.musicBit = 320;
  if (!S.prefs.musicMode) S.prefs.musicMode = 'online';
  /* 播放音源：auto = 按「酷我→QQ→酷狗→咪咕→网易云」逐档试；
     写死某个平台 = 只用它（网易云还要先问一次内置接口） */
  if (!S.prefs.musicPlaySrc) S.prefs.musicPlaySrc = 'auto';
  S.music.source = S.prefs.musicSrc;
  S.music.mode = S.prefs.musicMode === 'dav' ? 'dav' : 'online';
  try { if (PM().setPlaySrc) PM().setPlaySrc(S.prefs.musicPlaySrc); } catch (e) { /* 音乐模块还没就绪 */ }

  /* V2.5.0 新增偏好默认值：搜索线程 / 匹配模式 / 安全 DNS / 视频磁盘缓存 / P2P 引擎 */
  if (S.prefs.searchThreads === undefined || S.prefs.searchThreads === '') S.prefs.searchThreads = 6;
  if (!S.prefs.searchMode) S.prefs.searchMode = '模糊匹配';
  if (S.prefs.searchMode === '模糊') S.prefs.searchMode = '模糊匹配';
  if (S.prefs.searchMode === '精确') S.prefs.searchMode = '精确匹配';
  if (!S.prefs.doh) S.prefs.doh = 'off';
  if (S.prefs.videoCache === undefined || S.prefs.videoCache === '') S.prefs.videoCache = true;
  /* P2P 直播引擎默认开启（影视仓也是 App.onCreate 就初始化 P2P），
     设置里可关；arm64 手机没有 32 位 libjp.so 时原生侧会安全降级为未运行 */
  if (S.prefs.p2pOn === undefined || S.prefs.p2pOn === '') S.prefs.p2pOn = true;
  if (S.prefs.searchHistOn === undefined || S.prefs.searchHistOn === '') S.prefs.searchHistOn = true;
  if (!S.prefs.searchHistMax) S.prefs.searchHistMax = 30;

  function syncSearchConfig() {
    try {
      API.setSearchConfig({
        threads: parseInt(S.prefs.searchThreads, 10) || 6,
        exact: S.prefs.searchMode === '精确匹配'
      });
    } catch (e) { /* 浏览器预览 / API 未就绪 */ }
  }

  function syncNativeTuning(keys) {
    var N = window.PossiNative;
    if (!N) return;
    var all = !keys;
    function want(k) { return all || keys.indexOf(k) >= 0; }
    try {
      if (want('doh') && N.setDoh) {
        var curDoh = (S.prefs.doh || 'off');
        var changed = !N.getDoh || curDoh !== N.getDoh();
        if (changed) N.setDoh(curDoh);
      }
    } catch (e) { }
    try {
      if (want('videoCache') && N.setVideoCache) {
        N.setVideoCache(!!S.prefs.videoCache && S.prefs.videoCache !== '0');
      }
    } catch (e) { }
    try {
      if (want('p2pOn') && N.setP2P) N.setP2P(!!S.prefs.p2pOn && S.prefs.p2pOn !== '0');
    } catch (e) { }
  }
  syncSearchConfig();
  try { syncNativeTuning(); } catch (e) { }

  /* 当前应用版本：优先读原生 PackageManager（和 build.gradle 保持一致），
     浏览器预览时退回 data.js 的占位版本。关于页和更新检测都用它。 */
  var APP_VER = { code: 0, name: '2.3.0', abi: 'armv7', native: false };
  (function () {
    try {
      var AN = window.PossiNative;
      if (AN && typeof AN.appInfo === 'function') {
        var ao = JSON.parse(AN.appInfo() || '{}');
        if (ao && ao.name) {
          APP_VER.code = ao.code || 0;
          APP_VER.name = String(ao.name);
          APP_VER.abi = ao.abi || 'armv7';
          APP_VER.native = true;
        }
      }
    } catch (e) { /* 预览环境没有原生桥 */ }
    APP_VER.no = 'V' + APP_VER.name;
    if (D.version) D.version.no = APP_VER.no;
  })();

  /* 应用更新状态：检查 → 发现新版本 → 下载 → 调起系统安装器。
     GitHub Release 的 tag 用 vX.Y.Z（对应 build.gradle versionName），
     资产里按 ABI 放 TV(armv7) / Phone(arm64) 两个 APK，这里按本机 ABI 自动挑。 */
  S.update = {
    checking: false, checked: false, state: 'idle', error: '',
    info: null, downloading: false, done: false, progress: 0, got: 0, total: 0,
    installMsg: ''
  };

  var el = {
    topbar: document.getElementById('topbar'),
    screens: document.getElementById('screens'),
    overlayRoot: document.getElementById('overlay-root'),
    meter: document.getElementById('page-meter'),
    fill: document.getElementById('pm-fill'),
    toast: document.getElementById('toast')
  };

  var pageFocus = null;
  var toastTimer = null;
  var searchTimer = null;
  /* 每发起一次搜索就 +1。多候选搜索要连搜好几次，
     旧的那几路回来时拿这个数一比对就知道「已经不是当前这次了」，直接丢掉结果 */
  var searchRun = 0;

  /* ============================ 图标 ============================ */

  var PATHS = {
    search: '<circle cx="11" cy="11" r="6.4" stroke-width="2.6"/><path d="M16.2 16.2L20.5 20.5" stroke-width="2.6"/>',
    /* 三角：先 fill 再描同色 2.4 的圆角描边，三个角就被磨圆了（参考图是圆角三角）。
       尺寸对齐参考图：三角墨迹高 ≈ 按钮高的 33%，底边/顶点的包围盒中心落在 x=12，
       否则三角会整体偏右、和「播放」之间的缝看起来比左边大。 */
    play: '<path d="M6.9 5.2v13.6L17.7 12z" fill="currentColor" stroke="currentColor" stroke-width="2.4" stroke-linejoin="round"/>',
    pause: '<rect x="7" y="5" width="3.6" height="14" rx="1.2" fill="currentColor" stroke="none"/><rect x="13.4" y="5" width="3.6" height="14" rx="1.2" fill="currentColor" stroke="none"/>',
    plus: '<path d="M12 5.2v13.6M5.2 12h13.6"/>',
    /* 参考图（Apple TV 风格）：音量画成 4 根圆头竖条，不是喇叭。
       四根条撑满 24 宽的画布（x 2.4→21.0），高度比参考图 18:34:26:14 等比缩到
       最高 12.8，这样放进 1.9rem 的框里墨迹宽度 ≈ 按钮的 59%，和参考图一致。 */
    volume: '<path d="M2.4 8.6v6.8M8.6 5.6v12.8M14.8 7.1v9.8M21 9.35v5.3" stroke-width="2.8"/>',
    dots: '<circle cx="5.2" cy="12" r="1.45" fill="currentColor" stroke="none"/><circle cx="12" cy="12" r="1.45" fill="currentColor" stroke="none"/><circle cx="18.8" cy="12" r="1.45" fill="currentColor" stroke="none"/>',
    close: '<path d="M6.2 6.2l11.6 11.6M17.8 6.2L6.2 17.8"/>',
    chevronRight: '<path d="M9.2 5l7 7-7 7"/>',
    chevronDown: '<path d="M6 9.4l6 6 6-6"/>',
    compass: '<circle cx="12" cy="12" r="8.6"/><path d="M15.4 8.6l-1.9 4.9-4.9 1.9 1.9-4.9z"/>',
    monitor: '<rect x="3" y="4.4" width="18" height="12.6" rx="2.2"/><path d="M9 20.2h6M12 17v3.2"/>',
    sliders: '<path d="M5.2 7.4h13.6M5.2 12h13.6M5.2 16.6h13.6"/><circle cx="9" cy="7.4" r="2.1"/><circle cx="15.2" cy="12" r="2.1"/><circle cx="7.6" cy="16.6" r="2.1"/>',
    info: '<circle cx="12" cy="12" r="8.6"/><path d="M12 10.8v6"/><circle cx="12" cy="7.6" r=".95" fill="currentColor" stroke="none"/>',
    mail: '<rect x="3" y="5.4" width="18" height="13.2" rx="2.6"/><path d="M4 7.2l8 5.8 8-5.8"/>',
    users: '<circle cx="9.2" cy="9" r="3.4"/><path d="M3.6 19c.8-3.2 3-5 5.6-5s4.8 1.8 5.6 5"/><path d="M16.6 6.2a3.2 3.2 0 010 6"/><path d="M18.2 14.2c1.6.7 2.7 2.3 3.1 4.8"/>',
    shield: '<path d="M12 3.4l7.2 2.7v5.6c0 4.3-2.9 7.6-7.2 8.9-4.3-1.3-7.2-4.6-7.2-8.9V6.1z"/><path d="M8.9 11.9l2.2 2.2 4.1-4.1"/>',
    copy: '<rect x="8.4" y="8.4" width="11.2" height="11.2" rx="2.5"/><path d="M15.6 5.4H6.6a2 2 0 00-2 2v9"/>',
    back: '<path d="M14.4 5.4L7.8 12l6.6 6.6"/>',
    rew: '<path d="M11.6 12l7.2-5.6v11.2z" fill="currentColor" stroke="none"/><path d="M5.4 6.2v11.6"/>',
    fwd: '<path d="M12.4 12l-7.2-5.6v11.2z" fill="currentColor" stroke="none"/><path d="M18.6 6.2v11.6"/>',
    sparkle: '<path d="M12 4l1.75 4.45L18.2 10.2l-4.45 1.75L12 16.4l-1.75-4.45L5.8 10.2l4.45-1.75z" fill="currentColor" stroke="none"/>',
    cloud: '<path d="M7.2 18.4h9.6a3.5 3.5 0 00.4-6.97 5.5 5.5 0 00-10.5-1.3 3.9 3.9 0 00.5 8.27z"/>',
    music: '<circle cx="8" cy="17.2" r="2.6"/><circle cx="18.2" cy="15.2" r="2.6"/><path d="M10.6 17.2V7.4l10-2v9.8"/>',
    disc: '<circle cx="12" cy="12" r="8.6"/><circle cx="12" cy="12" r="2.3"/>',
    mic: '<rect x="9" y="3.2" width="6" height="10.2" rx="3"/><path d="M5.6 11.4a6.4 6.4 0 0012.8 0"/><path d="M12 17.8v3"/>',
    expand: '<path d="M9.4 4.4H4.4v5M14.6 4.4h5v5M19.6 14.6v5h-5M4.4 14.6v5h5"/>',
    del: '<path d="M9.2 6.4h8.8a2 2 0 012 2v7.2a2 2 0 01-2 2H9.2L4.4 12z"/><path d="M12.4 9.6l4.2 4.8M16.6 9.6l-4.2 4.8"/>',
    trash: '<path d="M5.2 7.2h13.6M9.6 7.2V4.8h4.8v2.4M7.4 7.2l.8 12h7.6l.8-12"/>',
    key: '<circle cx="8.4" cy="15.6" r="3.6"/><path d="M11 13l8-8M16.4 7.6l2.2 2.2M14.2 9.8l2.2 2.2"/>',
    list: '<path d="M4.2 7.2h9.6M4.2 12h9.6M4.2 16.8h9.6"/><path d="M18.4 7.2v9.6"/>',
    /* 对勾：参考图里它和三角一样大（墨迹 33×26 / 按钮 80），
       所以横向铺到 4.0→19.4、纵向 5.8→17.6，配合 1.5rem 的框刚好 */
    check: '<path d="M4 11.8l5.2 5.8L19.4 5.8" stroke-width="3"/>',
    qr: '<rect x="3.6" y="3.6" width="6.2" height="6.2" rx="1.3"/><rect x="14.2" y="3.6" width="6.2" height="6.2" rx="1.3"/>' +
      '<rect x="3.6" y="14.2" width="6.2" height="6.2" rx="1.3"/>' +
      '<path d="M14.2 14.2h2.6v2.6h-2.6zM20.4 14.2v2.6M14.2 20.4h2.6M20.4 20.4h.01"/>',
    server: '<rect x="3.4" y="4.4" width="17.2" height="6.2" rx="1.8"/>' +
      '<rect x="3.4" y="13.4" width="17.2" height="6.2" rx="1.8"/>' +
      '<path d="M6.8 7.5h.01M6.8 16.5h.01"/>',
    refresh: '<path d="M20 12a8 8 0 11-2.4-5.7"/><path d="M20.2 4.6v4.8h-4.8"/>',
    edit: '<path d="M4.4 19.6h4L19 9a2.2 2.2 0 10-3.1-3.1L4.4 16.5z"/>',
    image: '<rect x="3.4" y="4.6" width="17.2" height="14.8" rx="2.6"/><circle cx="8.6" cy="9.6" r="1.6"/>' +
      '<path d="M4 16.6l4.6-4.2 3.4 3 3-2.6 5 4.2"/>',
    layers: '<path d="M12 3.6l8.2 4.2L12 12 3.8 7.8z"/><path d="M3.8 12.4L12 16.6l8.2-4.2"/>' +
      '<path d="M3.8 16.6L12 20.8l8.2-4.2"/>',
    power: '<path d="M12 3.6v7.8"/><path d="M7.4 6.6a7.2 7.2 0 109.2 0"/>',
    bug: '<rect x="7.4" y="7.6" width="9.2" height="11.2" rx="4.6"/>' +
      '<path d="M12 4.4v3.2M4.6 11.2h2.8M16.6 11.2h2.8M5.4 17.2l2.4-1.4M18.6 17.2l-2.4-1.4"/>',
    type: '<path d="M5 6.4h14M12 6.4v11.2M8.6 17.6h6.8"/>',
    doc: '<path d="M6.4 3.6h7.2l4 4v12.8H6.4z"/><path d="M13.4 3.8v4.2h4"/>' +
      '<path d="M9 12.4h6M9 16h4.6"/>'
  };

  function icon(name, cls) {
    return '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.3" ' +
      'stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" class="' + (cls || '') + '">' +
      (PATHS[name] || '') + '</svg>';
  }

  /* ============================ 海报生成 ============================ */

  function hash(str) {
    var h = 0;
    str = String(str || 'possi');
    for (var i = 0; i < str.length; i++) {
      h = (h * 31 + str.charCodeAt(i)) | 0;
    }
    return Math.abs(h);
  }

  function posterArt(item) {
    var c1 = (item.colors && item.colors[0]) || '#3a4a5e';
    var c2 = (item.colors && item.colors[1]) || '#10141c';
    var h = hash(item.id || item.title);
    var cx = 70 + (h % 240);
    var cy = 60 + ((h >> 3) % 150);
    var rot = (h % 34) - 17;
    var r2 = 90 + ((h >> 5) % 80);

    var svg =
      '<svg xmlns="http://www.w3.org/2000/svg" width="400" height="600" viewBox="0 0 400 600">' +
        '<defs>' +
          '<linearGradient id="g" x1="0" y1="0" x2="0.85" y2="1">' +
            '<stop offset="0" stop-color="' + c1 + '"/><stop offset="1" stop-color="' + c2 + '"/>' +
          '</linearGradient>' +
          '<radialGradient id="r" cx="0.5" cy="0.5" r="0.5">' +
            '<stop offset="0" stop-color="' + c1 + '" stop-opacity="0.95"/>' +
            '<stop offset="0.55" stop-color="' + c1 + '" stop-opacity="0.35"/>' +
            '<stop offset="1" stop-color="' + c1 + '" stop-opacity="0"/>' +
          '</radialGradient>' +
          '<linearGradient id="s" x1="0" y1="0" x2="1" y2="1">' +
            '<stop offset="0" stop-color="#ffffff" stop-opacity="0.22"/>' +
            '<stop offset="0.6" stop-color="#ffffff" stop-opacity="0"/>' +
          '</linearGradient>' +
        '</defs>' +
        '<rect width="400" height="600" fill="url(#g)"/>' +
        '<ellipse cx="' + cx + '" cy="' + cy + '" rx="' + r2 + '" ry="' + (r2 + 30) + '" fill="url(#r)"/>' +
        '<g opacity="0.14" stroke="#ffffff" stroke-width="1.1" transform="rotate(' + rot + ' 200 300)">' +
          '<path d="M-60 470L460 130"/><path d="M-60 540L460 200"/><path d="M-60 610L460 270"/>' +
        '</g>' +
        '<circle cx="318" cy="132" r="86" fill="#ffffff" opacity="0.07"/>' +
        '<rect width="400" height="600" fill="url(#s)"/>' +
      '</svg>';

    return "url('data:image/svg+xml," + encodeURIComponent(svg) + "')";
  }

  function posterBg(item) {
    if (item && item.pic) return "url('" + item.pic + "')";
    return posterArt(item || D.hero);
  }

  /* ============================ 工具 / 数据源状态 ============================ */

  var VIDEO_EXT = { mp4: 1, mkv: 1, avi: 1, ts: 1, m2ts: 1, mov: 1, webm: 1, flv: 1, wmv: 1, m3u8: 1, mpd: 1 };
  var AUDIO_EXT = { mp3: 1, flac: 1, wav: 1, aac: 1, m4a: 1, ogg: 1, ape: 1, wma: 1 };

  function esc(s) {
    return String(s === null || s === undefined ? '' : s)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }

  function fmtSize(n) {
    n = Number(n) || 0;
    if (!n) return '—';
    var units = ['B', 'KB', 'MB', 'GB', 'TB'];
    var i = 0;
    while (n >= 1024 && i < units.length - 1) { n /= 1024; i++; }
    return (n >= 10 ? Math.round(n) : n.toFixed(1)) + ' ' + units[i];
  }

  function siteList() {
    var cfg = S.source.config;
    return (cfg && cfg.sites) ? cfg.sites : [];
  }

  function siteByKey(key) {
    var sites = siteList();
    var i;
    for (i = 0; i < sites.length; i++) {
      if (sites[i].key === key) return sites[i];
    }
    var builtin = API.builtinSites();
    for (i = 0; i < builtin.length; i++) {
      if (builtin[i].key === key) return builtin[i];
    }
    return null;
  }

  function activeSite() {
    var sites = siteList();
    var want = S.prefs.siteKey;
    var i;
    var builtin = API.builtinSites();
    /* 用户显式选过哪个站点就用哪个 —— 以前这里会把 spider 站点跳过去、
       强行退回内置的量子资源，结果「源仓库里点了玩偶哥哥，标题却还写着量子资源」。
       现在 SpiderHost 能把加固包跑起来，spider 站点没有理由再被降级。 */
    if (want) {
      for (i = 0; i < builtin.length; i++) {
        if (builtin[i].key === want) return builtin[i];
      }
      for (i = 0; i < sites.length; i++) {
        if (sites[i].key === want) return sites[i];
      }
    }
    for (i = 0; i < sites.length; i++) {
      if (sites[i].searchable && sites[i].kind === 'cms') return sites[i];
    }
    if (builtin.length) return builtin[0];
    for (i = 0; i < sites.length; i++) {
      if (sites[i].searchable) return sites[i];
    }
    return sites.length ? sites[0] : null;
  }

  function findSiteOf(item) {
    if (!item) return null;
    if (item.siteKey) {
      var s = siteByKey(item.siteKey);
      if (s) return s;
    }
    return activeSite();
  }

  function ensureSource() {
    if (S.source.config) return Promise.resolve(S.source.config);
    if (S.source.promise) return S.source.promise;
    if (!S.prefs.tvbox) return Promise.resolve(null);
    return loadSource(false, true);
  }

  function loadSource(force, silent) {
    var url = S.prefs.tvbox;
    if (!url) {
      S.source.error = '未配置源仓库地址';
      return Promise.reject(new Error(S.source.error));
    }
    if (!force && S.source.config) return Promise.resolve(S.source.config);
    if (!force && S.source.promise) return S.source.promise;

    S.source.loading = true;
    S.source.error = '';
    S.source.candidates = [];
    refreshSourceUI();

    var promise = API.loadTVBoxConfig(url, { force: force }).then(function (cfg) {
      S.source.config = cfg;
      S.source.loading = false;
      S.source.error = '';
      S.source.classes = [];
      S.source.homeItems = [];
      S.source.homeApi = '';
      S.source.clsId = '';
      S.source.clsName = '';
      S.source.catItems = [];
      if (cfg.kind === 'repo') {
        S.source.repo = cfg;
        refreshSourceUI();
        if (!silent) toast('多仓配置 · 共 ' + cfg.repos.length + ' 个子仓库');
        return cfg;
      }
      S.source.repo = null;
      var site = activeSite();
      if (site && S.prefs.siteKey !== site.key) {
        S.prefs.siteKey = site.key;
        API.savePrefs(S.prefs);
      }
      refreshSourceUI();
      if (site) loadSiteHome(site, true);
      if (!silent) {
        toast('源仓库已载入 · ' + cfg.sites.length + ' 站点 / ' + cfg.lives.length + ' 直播源');
      }
      return cfg;
    }).catch(function (err) {
      S.source.loading = false;
      S.source.error = err.message || '源仓库载入失败';
      S.source.candidates = err.candidates || [];
      refreshSourceUI();
      if (!silent) toast('源仓库载入失败：' + S.source.error);
      throw err;
    });

    S.source.promise = promise;
    function clear() { if (S.source.promise === promise) S.source.promise = null; }
    promise.then(clear, clear);
    return promise;
  }

  /* ============================ 多仓：源仓库列表 ============================
     以前 prefs.tvbox 只存一个地址，换源就把上一条覆盖掉。
     现在同时并存多条 {id,name,url}，prefs.repoId 指向当前那条；
     prefs.tvbox 继续保留并始终等于当前仓库地址 —— 协议层、原生播放器、
     WebDAV、调试参数都还在读它，不动最省事。 */

  function repoNameFromUrl(url) {
    var m = /^https?:\/\/([^\/]+)/i.exec(String(url || ''));
    return m ? m[1] : '源仓库';
  }

  function repoList() {
    if (!S.prefs.repos) S.prefs.repos = [];
    return S.prefs.repos;
  }

  function repoActive() {
    var list = repoList();
    for (var i = 0; i < list.length; i++) {
      if (list[i].id === S.prefs.repoId) return list[i];
    }
    return list.length ? list[0] : null;
  }

  /** 启动时跑一次：把老版本的单条 tvbox 迁移成列表 */
  function migrateRepos() {
    var list = repoList();
    var changed = false;
    if (!list.length) {
      if (S.prefs.tvbox) {
        list.push({ id: 'r1', name: repoNameFromUrl(S.prefs.tvbox), url: S.prefs.tvbox });
        S.prefs.repoId = 'r1';
        changed = true;
      }
    } else {
      list.forEach(function (r, i) {
        if (!r.id) { r.id = 'r' + (i + 1); changed = true; }
        if (!r.name) { r.name = repoNameFromUrl(r.url); changed = true; }
      });
    }
    var hit = null;
    for (var i = 0; i < list.length; i++) if (list[i].id === S.prefs.repoId) hit = list[i];
    if (!hit && list.length) {
      S.prefs.repoId = list[0].id;
      S.prefs.tvbox = list[0].url;
      changed = true;
    }
    if (changed) API.savePrefs(S.prefs);
  }

  /** 清空所有「跟着源仓库走」的缓存，换仓时用 */
  function resetSourceState() {
    S.source.config = null;
    S.source.promise = null;
    S.source.loading = false;
    S.source.error = '';
    S.source.candidates = [];
    S.source.repo = null;
    S.source.classes = [];
    S.source.homeItems = [];
    S.source.homeApi = '';
    S.source.homeError = '';
    S.source.clsId = '';
    S.source.clsName = '';
    S.source.catItems = [];
    S.source.cats = [];
    S.live.key = '';
    S.live.channels = [];
    S.live.loadedKey = '';
    S.prefs.siteKey = '';
  }

  /** 新增（或更新）一条源仓库；同地址视为同一条，只更新名称 */
  function addRepo(name, url) {
    url = String(url || '').replace(/^\s+|\s+$/g, '');
    if (!url) { toast('地址不能为空'); return null; }
    if (!/^https?:\/\//i.test(url)) { toast('地址需要以 http:// 或 https:// 开头'); return null; }
    var list = repoList();
    var item = null;
    for (var i = 0; i < list.length; i++) {
      if (list[i].url === url) { item = list[i]; break; }
    }
    if (item) {
      if (name) item.name = name;
    } else {
      item = { id: 'r' + Date.now().toString(36), name: name || repoNameFromUrl(url), url: url };
      list.push(item);
    }
    S.prefs.repos = list;
    S.prefs.repoId = item.id;
    S.prefs.tvbox = url;
    API.savePrefs(S.prefs);
    return item;
  }

  function removeRepo(id) {
    var list = repoList();
    var next = list.filter(function (r) { return r.id !== id; });
    var wasActive = S.prefs.repoId === id;
    S.prefs.repos = next;
    if (!next.length) {
      S.prefs.repoId = '';
      S.prefs.tvbox = '';
      resetSourceState();
      API.savePrefs(S.prefs);
      refreshSourceUI();
      return;
    }
    if (wasActive) {
      S.prefs.repoId = next[0].id;
      S.prefs.tvbox = next[0].url;
      resetSourceState();
    }
    API.savePrefs(S.prefs);
    refreshSourceUI();
    if (wasActive) loadSource(true, true).catch(function () {});
  }

  function switchRepo(id) {
    var list = repoList();
    var r = null;
    for (var i = 0; i < list.length; i++) if (list[i].id === id) r = list[i];
    if (!r) return;
    if (r.id === S.prefs.repoId && S.prefs.tvbox === r.url && S.source.config) {
      toast('已经在用「' + r.name + '」');
      return;
    }
    S.prefs.repoId = r.id;
    S.prefs.tvbox = r.url;
    resetSourceState();
    API.savePrefs(S.prefs);
    refreshSourceUI();
    toast('正在切换到「' + r.name + '」…');
    loadSource(true, false).then(function () {
      refreshHomeRows();
      refreshHall();
    }).catch(function () {});
  }

  function categoriesOf(items, classes) {
    if (classes && classes.length) {
      return classes.map(function (c) { return { id: c.id, name: c.name }; });
    }
    var out = [];
    var seen = {};
    (items || []).forEach(function (it) {
      var t = it.type || it.genre || '其他';
      if (!t || seen[t]) return;
      seen[t] = 1;
      out.push({ id: t, name: t });
    });
    return out.slice(0, 14);
  }

  /* ====================== 站点首页缓存（开屏 / 切源不干等） ======================
     spider 站点的首页要过一遍加固包里的网络请求，快的 2 秒、慢的 8~10 秒；
     以前开屏必须等它回来，遥控按下去半天没反应，看着就像「跑不动」。
     这里把上一份首页（条目 + 分类）落到 localStorage：冷启动 / 切回该站点先上屏，
     真正的网络刷新在后台跑，回来再替换（失败就保留旧内容）。 */
  var HOME_CACHE_PREFIX = 'possi:home:v1:';
  var HOME_CACHE_TTL = 3 * 24 * 60 * 60 * 1000;
  var HOME_CACHE_MAX = 8;

  function homeCacheKey(site) {
    return HOME_CACHE_PREFIX + (S.prefs.repoId || 'r0') + ':' + site.key + ':' + site.api;
  }

  function homeCacheWrite(site) {
    if (!site || !S.source.homeItems || !S.source.homeItems.length) return;
    try {
      localStorage.setItem(homeCacheKey(site), JSON.stringify({
        at: Date.now(),
        /* 落盘只存回网络地址：本地 file:// / data URI 存进去既占配额，
           缓存文件被淘汰后还会变成裂图；恢复后走一次懒加载即可 */
        items: S.source.homeItems.map(function (it) {
          if (!it) return it;
          var o = {};
          for (var k in it) if (it.hasOwnProperty(k)) o[k] = it[k];
          if (o.picRemote) o.pic = o.picRemote;
          return o;
        }),
        classes: S.source.classes || []
      }));
      /* 只留最近 8 个站点，别把 localStorage 塞满（海报地址一多很容易几 MB） */
      var keys = [];
      for (var i = 0; i < localStorage.length; i++) {
        var k = localStorage.key(i);
        if (!k || k.indexOf(HOME_CACHE_PREFIX) !== 0) continue;
        var at = 0;
        try { at = (JSON.parse(localStorage.getItem(k)) || {}).at || 0; } catch (e) { at = 0; }
        keys.push({ k: k, at: at });
      }
      if (keys.length > HOME_CACHE_MAX) {
        keys.sort(function (a, b) { return a.at - b.at; });
        for (var j = 0; j < keys.length - HOME_CACHE_MAX; j++) localStorage.removeItem(keys[j].k);
      }
    } catch (e) { /* 配额满了就放弃缓存，不影响正常使用 */ }
  }

  function homeCacheRestore(site) {
    if (!site) return false;
    try {
      var raw = localStorage.getItem(homeCacheKey(site));
      if (!raw) return false;
      var wrap = JSON.parse(raw);
      if (!wrap || !wrap.items || !wrap.items.length) return false;
      if (Date.now() - (wrap.at || 0) > HOME_CACHE_TTL) return false;
      S.source.homeApi = site.key;
      S.source.homeItems = wrap.items;
      S.source.classes = wrap.classes || [];
      /* 记下这份缓存的写入时间：太新的就不必马上再拉一遍网络（见 init 里的 10 分钟窗口） */
      S.source.homeCachedAt = wrap.at || 0;
      S.source.cats = categoriesOf(S.source.homeItems, S.source.classes);
      S.source.homeError = '';
      S.source.homeLoading = false;
      adaptPosterRatio(S.source.homeItems);
      refreshHero();
      refreshHomeRows();
      refreshHall();
      return true;
    } catch (e) { return false; }
  }

  function loadSiteHome(site, silent, force) {
    if (!site) return Promise.resolve(null);
    var cfg = S.source.config;
    if (S.source.homeLoading) return S.source.homePromise || Promise.resolve(null);
    if (!force && S.source.homeApi === site.key && S.source.homeItems.length) return Promise.resolve(S.source.homeItems);
    /* 先把「能上屏的东西」摆出来，网络刷新在后面跑：
       - 切到别的站点：本地有上一份缓存就先铺上去；
       - 同站点强制刷新（设置里点重新载入 / 开屏后台刷新）：屏上本来就有内容，别闪白。
       这样整个刷新期间列表都是满的，遥控不会出现「按下去半天没反应」。 */
    var hadCache = (S.source.homeApi === site.key && !!(S.source.homeItems || []).length);
    if (!hadCache && !force) hadCache = homeCacheRestore(site);
    S.source.homeLoading = true;
    S.source.homeApi = site.key;
    if (!hadCache) {
      S.source.homeItems = [];
      S.source.classes = [];
    }
    S.source.homeError = '';

    /* 开屏要等「站点首页就绪」才算组件齐活，所以这里得留一个可等待的 promise。
       失败也算就绪（resolve），不然网络一抖就卡在开屏页 */
    var settle;
    var homePromise = new Promise(function (resolve) { settle = resolve; });
    S.source.homePromise = homePromise;

    function finish(items, classes) {
      S.source.homeLoading = false;
      S.source.homePromise = null;
      S.source.homeItems = items || [];
      S.source.classes = classes || [];
      S.source.cats = categoriesOf(S.source.homeItems, S.source.classes);
      adaptPosterRatio(S.source.homeItems);
      refreshHero();
      refreshHomeRows();
      refreshHall();
      if (settle) { settle(S.source.homeItems); settle = null; }
      /* 落盘交给下次冷启动 / 切回该站点用（写完再画提示，不挡首屏） */
      S.source.homeCachedAt = Date.now();
      homeCacheWrite(site);
      /* 有些站点首页只给分类、不给推荐列表（看球 / 有声小说 / MTV 这类），
         以前只提示「0 部」看起来像切换失败，这里说清楚还能怎么用 */
      if (!silent) {
        toast(S.source.homeItems.length
          ? (site.name + ' · ' + S.source.homeItems.length + ' 部')
          : (site.name + ' · 首页没有推荐，可以进分类或直接搜索'));
      }
    }

    function fail(err) {
      S.source.homeLoading = false;
      S.source.homePromise = null;
      var raw = String((err && err.message) || 'network');
      var msg = raw;
      if (/ELF|UnsatisfiedLink|EM_AARCH64|EM_X86_64|dlopen/i.test(raw)) {
        msg = '该源的 spider 自带 ARM 原生库，x86 模拟器加载不了；ARM 电视盒子上可以正常使用';
      } else if (/NoClassDefFound|ClassNotFound/i.test(raw) || /^[A-Za-z_][\w]*(\.[A-Za-z0-9_]+)+$/.test(raw)) {
        msg = 'spider 类加载失败（' + raw + '）。常见原因是该源的蜘蛛需要 ARM 原生库或依赖类；' +
          'ARM 电视盒子上更可能正常，也可以先换一个 CMS 站点';
      }
      S.source.homeError = msg;
      console.log('[Possi] site home failed: ' + raw);
      refreshHomeRows();
      if (settle) { settle(null); settle = null; }
      if (!silent) toast('站点内容加载失败：' + msg);
    }

    if (site.kind === 'spider') {
      if (!cfg || !cfg.spider) { fail(new Error('该配置缺少 spider')); return homePromise; }
      API.spiderHome(cfg.spider, site).then(function (res) {
        finish(res.items, res.classes);
      }).catch(fail);
    } else {
      API.latest(site.api).then(function (items) {
        finish(items, []);
      }).catch(fail);
    }
    return homePromise;
  }

  /** 放映厅 / 分类页：真正去源仓库取某一分类的列表 */
  function loadCategory(cat, page, silent) {
    var site = activeSite();
    var cfg = S.source.config;
    if (!site || !cfg) return Promise.reject(new Error('未选择源仓库站点'));
    page = page || 1;
    S.source.clsId = cat.id;
    S.source.clsName = cat.name;
    S.source.catLoading = true;
    S.source.catPage = page;
    refreshHall();

    function done(res) {
      S.source.catLoading = false;
      S.source.catItems = (res.items || []).concat(page > 1 ? S.source.catItems : []);
      S.source.catPageCount = res.pageCount || 1;
      S.source.catPage = res.page || page;
      adaptPosterRatio(S.source.catItems);
      refreshHall();
      Focus.refresh('.hall-grid .poster-card');
    }
    function fail(err) {
      S.source.catLoading = false;
      refreshHall();
      toast('分类加载失败：' + (err.message || 'network'));
      throw err;
    }

    if (site.kind === 'spider') {
      S.source.catItems = page > 1 ? S.source.catItems : [];
      return API.spiderCategory(cfg.spider, site, cat.id, page, '').then(done).catch(fail);
    }
    // CMS 站点没有分类接口：用最新列表按 type 过滤
    S.source.catItems = [];
    return API.latest(site.api, page).then(function (items) {
      var filtered = (items || []).filter(function (it) {
        if (cat.id === '全部') return true;
        return (it.type === cat.id) || (it.genre === cat.id);
      });
      done({ items: filtered, page: page, pageCount: 3 });
    }).catch(fail);
  }

  /** 内置精选（6 部轮播的竖版海报），源仓库没内容时用来撑起海报墙 */
  function curatedItems() {
    return (D.heroSlides || []).map(function (s) {
      return {
        id: 'curated-' + s.id,
        title: s.title,
        original: s.sub || '',
        year: s.year,
        genre: s.genre,
        type: String(s.genre || '').split('/')[0].trim() || '精选',
        rating: s.rating,
        remarks: s.badge || '',
        pic: s.poster || '',
        railPic: s.backdrop || s.poster || '',
        desc: s.desc || '',
        source: 'curated',
        siteName: '内置精选',
        colors: ['#2a3f52', '#0b1016']
      };
    });
  }

  /** 没有源仓库内容时：内置精选 + 演示片库，保证海报墙永远不空 */
  function fallbackRailsHTML() {
    var rows = [];
    var cur = curatedItems();
    if (cur.length) rows.push({ title: '今日热门剧集', items: cur });
    (D.rows || []).forEach(function (r) { rows.push(r); });
    return rows.map(railHTML).join('');
  }

  /** 豆瓣热播：影视仓首页的「豆瓣」刮削，海报走原生带 Referer 抓取 */
  function doubanRailsHTML() {
    var rows = S.douban.rows || [];
    if (!rows.length) return '';
    return rows.map(function (r) {
      return railHTML({ title: r.title, items: r.items });
    }).join('');
  }

  function loadDouban(silent) {
    if (S.douban.loading) return S.douban.promise || Promise.resolve([]);
    if (S.douban.loaded) return Promise.resolve(S.douban.rows);
    S.douban.loading = true;
    var p = API.doubanRows(18).then(function (rows) {
      S.douban.loading = false;
      S.douban.loaded = true;
      S.douban.rows = rows || [];
      /* 豆瓣热播是「大众正在看的片子」，正好当首字母预测的素材：
         收进学习库以后，V 打 ST 就能看到「三体」，不用把片名打完 */
      S.douban.rows.forEach(function (r) { learnTitles(r.items, 'film'); });
      // 先上屏（用豆瓣原图地址），再把防盗链图片换成 data URI
      refreshHomeRows();
      refreshHall();
      var pics = [];
      S.douban.rows.forEach(function (r) {
        // 只抓首屏能看到的几张，避免一次拉几十张图
        for (var i = 0; i < r.items.length && i < 8; i++) pics.push(r.items[i]);
      });
      adaptPosterRatio(pics);
      if (pics.length) {
        API.hydratePics(pics).then(function () {
          refreshHomeRows();
          refreshHall();
        });
      }
      if (!silent && rows.length) toast('豆瓣热播已更新 · ' + rows.length + ' 个榜单');
      return S.douban.rows;
    }).catch(function () {
      S.douban.loading = false;
      return [];
    });
    S.douban.promise = p;
    return p;
  }

  /* ============================ 继续观看 ============================
     播放器退出时把进度写进原生 SharedPreferences("possi_resume")，
     这里读出来铺成首页第一行。没有图片信息（记录里只有 url / title / 进度），
     所以卡片用深色底 + 片名 + 进度条，跟竖版海报同尺寸，不破坏整行高度。 */

  /* 原生续播记录（首页「继续观看」和搜索页「历史播放」共用这一份）
     opts.ignoreSwitch：搜索页的「历史播放」不受「记录继续观看」开关影响，
                        开关只管首页那一行；
     opts.allowNoPoster：没有封面的记录也放出来（搜索页用首字占位块兜底） */
  function resumeRecords(opts) {
    opts = opts || {};
    if (!opts.ignoreSwitch && S.prefs.resumeOn === false) return [];
    var list = window.__possiDemoResume || null;
    if (!list) {
      var N = window.PossiNative;
      if (!N || typeof N.resumeList !== 'function') return [];
      try { list = JSON.parse(N.resumeList() || '[]'); } catch (e) { list = []; }
    }
    return usableResume(list, opts.allowNoPoster);
  }

  function resumeRailsHTML() {
    var list = resumeRecords();
    /* 一条能用的都没有就整行不铺：首页第一行自动让给豆瓣热播
       （sourceRailHTML 是「继续观看 + 豆瓣热播」直接拼接，这里返回空串即可），
       否则会留下一行深色空卡，看着像界面坏了。 */
    if (!list.length) return '';
    var cards = list.slice(0, 12).map(resumeCardHTML).join('');
    return '<section class="rail rail-resume">' +
      '<h2 class="rail-title">继续观看</h2>' +
      '<div class="rail-track">' + cards + '</div>' +
    '</section>';
  }

  /** 哪些「继续观看」记录值得铺出来：
      ① 没有片名 / 地址 / 时长 —— 算不出进度条，铺出来也是一张空卡；
      ② pos ≤ 0 或已经看到 97% —— 没什么可续的（原生只在没看完时写，这里兜老数据）；
      ③ 没有封面 —— 记录里只有 title/url/pos，卡片就剩一块深色底，
         用户看到的第一反应是「这行坏了」，不如不铺（搜索页传 allowNoPoster
         放行，那边会用片名首字占位块兜底）。
      全被过滤掉时返回空数组，首页第一行自动换成豆瓣热播。 */
  function usableResume(list, allowNoPoster) {
    if (!list || !list.length) return [];
    var out = [];
    for (var i = 0; i < list.length; i++) {
      var r = list[i];
      if (!r) continue;
      /* 老记录里可能有整张海报的 data URI：绝不把它再塞进 DOM / 原生设置 */
      if (r.poster && r.poster.indexOf('data:') === 0 && r.poster.length > 4096) {
        var clean = {};
        for (var ck in r) if (r.hasOwnProperty(ck)) clean[ck] = r[ck];
        clean.poster = '';
        r = clean;
      }
      var dur = Number(r.dur) || 0;
      var pos = Number(r.pos) || 0;
      if (!r.title || !r.url || dur <= 0 || pos <= 0) continue;
      if (pos >= dur * 0.97 || dur - pos < 60000) continue;
      if (!r.poster && !allowNoPoster) continue;
      out.push(r);
    }
    /* 最近看的排前面（原生已经是倒序，这里再按 at 兜一次，老数据也有序） */
    out.sort(function (a, b) { return (Number(b.at) || 0) - (Number(a.at) || 0); });
    /* 同一部剧的不同集数原生会各记一条，按片名去重只留最近看的那一集，
       否则两列里一行接一行全是同一部剧（实测 8 条里 6 条都是同一部）。
       片名里的版本后缀（（臻彩）/[电影解说]/【国语】）不算片名，比对时去掉。 */
    var uniq = [], seen = {};
    for (var j = 0; j < out.length; j++) {
      var t = String(out[j].title);
      var key = t.replace(/[\s\u3000]/g, '').replace(/（[^）]*）|\([^)]*\)|【[^】]*】|\[[^\]]*\]/g, '');
      if (!key) key = t;
      if (seen[key]) continue;
      seen[key] = 1;
      uniq.push(out[j]);
    }
    return uniq;
  }

  function resumeCardHTML(r, i) {
    var dur = Number(r.dur) || 0;
    var pos = Number(r.pos) || 0;
    var pct = dur > 0 ? Math.max(2, Math.min(100, Math.round(pos / dur * 100))) : 0;
    var leftMin = dur > pos ? Math.max(1, Math.round((dur - pos) / 60000)) : 0;
    var leftTxt = leftMin > 0 ? ('剩余 ' + leftMin + ' 分钟') : '已看到结尾';
    /* 有海报就铺海报（和整行竖版海报同比例），没有就退回深色底 + 片名。
       走的是和普通海报卡同一套懒加载：只挂 data-bg，滚到视口附近才真正
       发请求（lazyScan 里的 bgMeasure），不会因为首页一进来就多打几个请求。 */
    var pic = r.poster || '';
    var artCls = 'resume-art' + (pic ? ' poster-art has-pic' : '');
    var artAttr = pic ? ' data-bg="' + esc("url('" + pic + "')") + '"' : '';
    return '<div class="poster-item">' +
      '<button class="poster-card is-resume' + (pic ? ' has-pic' : '') + '" data-focusable ' +
        'data-action="resume-play" ' +
        'data-url="' + esc(r.url) + '" data-title="' + esc(r.title) + '" ' +
        'data-poster="' + esc(pic) + '" ' +
        'data-pos="' + pos + '" ' +
        /* 集名 / 线路：标题+直链算不出「这是第几集」，续播记录要把锚点带回去，
           否则下次这条记录就没法按当前线路重新解析地址了 */
        'data-ep="' + esc(r.epName || '') + '" data-from="' + esc(r.from || '') + '" ' +
        'aria-label="继续播放 ' + esc(r.title) + '">' +
        '<span class="' + artCls + '"' + artAttr + '>' +
          '<span class="resume-name">' + esc(r.title) + '</span>' +
        '</span>' +
        '<span class="resume-bar"><i style="width:' + pct + '%"></i></span>' +
        '<span class="resume-left">' + leftTxt + '</span>' +
      '</button>' +
    '</div>';
  }

  function sourceRailHTML() {
    var items = S.source.homeItems || [];
    /* 站点推荐里的片名也是「这台机器上真的有人想看的东西」，
       一并收进学习库，首字母预测的覆盖面就跟着实时长 */
    if (items.length) learnTitles(items, 'film');
    var douban = doubanRailsHTML();
    var resume = resumeRailsHTML();
    /* 首页海报推荐（设置 · 显示）：豆瓣热播 / 站点推荐，默认豆瓣热播。
       只决定「先放谁」，另一路照样接在后面，不会因为选了一路就看不到另一路。 */
    var preferSite = S.prefs.homePoster === '站点推荐';
    if (!items.length) return resume + (douban || fallbackRailsHTML());
    var site = activeSite();
    var name = site ? site.name : '源仓库';
    var chunks = [];
    for (var i = 0; i < items.length && chunks.length < 3; i += 8) {
      var part = items.slice(i, i + 8);
      if (part.length < 3) break;
      chunks.push({
        title: chunks.length === 0 ? name + ' · 热门推荐' : name + ' · 更多',
        items: part
      });
    }
    if (!chunks.length) chunks.push({ title: name + ' · 最新', items: items.slice(0, 8) });
    var siteHTML = chunks.map(railHTML).join('');
    if (preferSite) return resume + siteHTML + (douban || fallbackRailsHTML());
    return resume + (douban || '') + siteHTML + (douban ? '' : fallbackRailsHTML());
  }

  /* 首页第一行海报按「上」直接回到 Hero 的播放按钮。
     纯几何算的话，左上角「已连接」胶囊离得更近，会把焦点抢走 —— 用户就会觉得
     「从海报墙往上按不动、光标不见了」。显式指定上方向，路径变成：
     海报行 → 播放按钮 → 顶栏导航，一路都看得见。 */
  function wireRailNav() {
    var rails = document.querySelectorAll('#screen-home .rows .rail');
    for (var i = 0; i < rails.length; i++) {
      var cards = rails[i].querySelectorAll('.poster-card');
      for (var k = 0; k < cards.length; k++) {
        if (i === 0) {
          cards[k].setAttribute('data-nav-up', '.hero-actions .btn-play');
        } else {
          cards[k].removeAttribute('data-nav-up');
        }
      }
    }
  }

  /* ---------------- 首页海报行：先铺第一行，其余分帧补 ----------------
   * 真机上把 #screen-home 从 display:none 变可见时（放映厅按返回回首页），
   * Chrome 62 要给 .rows 里 78 张卡做整树 style recalc + layout，实测 345~397ms
   * —— 这就是那一下「按了没反应」的延迟来源（按键处理本身只有 13.5ms）。
   * 只留第一行时同一操作约 100ms；其余行本来就在视口外，分帧补进来，
   * 每帧只排一行，第一屏画面不变。
   * contain:layout / paint / style 三种都实测无效（仍是 350ms），只能靠分帧。
   * 约定：首页不在当前路由时，.rows 里只挂第一行，其余行放在 homeRailTail。 */
  var homeRailTail = [];    /* 第一行以外、还没挂回 DOM 的行（保持文档顺序） */
  /* 补行任务的令牌：换新任务 / 取消时把旧令牌置空，旧回调看到令牌换了就停手 */
  var homeFillToken = null;

  function homeFillStop() { homeFillToken = null; }

  /* 隔一会儿补一行。间隔而不是每帧接着补：每挂一行都要排一次版（真机 50~130ms），
     连着补会把切页那 160ms 的入场动画整段堵住，看着是「卡一下再动」。
     等第一帧画完（140ms）再开始，行与行之间也留出空隙。 */
  function homeFillStart() {
    var rows = document.querySelector('#screen-home .rows');
    if (!rows || !homeRailTail.length || homeFillToken) return;
    var token = {};
    homeFillToken = token;
    var step = function () {
      if (homeFillToken !== token) return;
      if (S.route !== 'home') { homeFillToken = null; return; }
      var node = homeRailTail.shift();
      if (!node) { homeFillToken = null; return; }
      rows.appendChild(node);
      if (homeRailTail.length) { setTimeout(step, 110); return; }
      homeFillToken = null;
      /* 全挂完才扫一次懒加载（每行都扫会把已挂的行反复量一遍 rect） */
      lazyScan(rows);
    };
    setTimeout(step, 140);
  }

  /* 离开首页时把第一行以外的行摘成游离节点：这时候首页已经 display:none，
     摘和排都不产生开销；回来时也就不必把 78 张卡一次排完。 */
  function homeRowsTrim() {
    var rows = document.querySelector('#screen-home .rows');
    if (!rows) return;
    homeFillStop();
    var extra = [];
    while (rows.children.length > 1) extra.push(rows.removeChild(rows.lastChild));
    for (var i = extra.length - 1; i >= 0; i--) homeRailTail.unshift(extra[i]);
  }

  function refreshHomeRows() {
    var rows = document.querySelector('#screen-home .rows');
    if (!rows) return;
    var focused = Focus.current();
    var real = sourceRailHTML();
    homeFillStop();
    homeRailTail.length = 0;
    if (!real) {
      rows.innerHTML = '<div class="rows-empty">' +
        (S.source.homeError
          ? S.source.homeError
          : (S.source.homeLoading
            ? '正在从源仓库拉取影片…'
            : '还没有片源内容 · 点右上角「源仓库」选一个站点')) +
      '</div>';
      wireRailNav();
      lazyScan(rows);
      if (focused && !document.contains(focused)) Focus.refresh('.hero .btn-play');
      return;
    }
    /* 已经滚到中段时不能分帧：内容会先变短，scrollTop 会被夹回顶部。
       那种情况一次铺完（和以前一样）。 */
    var deepScroll = S.route === 'home' && el.screens && el.screens.scrollTop > 8;
    /* 先在一棵游离树上解析（innerHTML 解析不排版），再只挂第一行同步排版 */
    var tmp = document.createElement('div');
    tmp.innerHTML = real;
    rows.innerHTML = '';
    while (tmp.firstChild) {
      var node = tmp.removeChild(tmp.firstChild);
      if (!deepScroll && rows.children.length) homeRailTail.push(node);
      else rows.appendChild(node);
    }
    wireRailNav();
    if (!deepScroll && homeRailTail.length) {
      /* 首页可见才补；不可见就先留在 tail 里，等切回来再挂（见 go） */
      if (S.route === 'home') homeFillStart();
    } else {
      lazyScan(rows);
    }
    if (focused && !document.contains(focused)) Focus.refresh('.hero .btn-play');
  }

  function refreshHero() {
    renderHero();
  }

  /* ====================== 海报图懒补水（豆瓣防盗链） ======================
   * 豆瓣图床对没有 Referer 的请求直接回 418，WebView 里的 <img> 和
   * background-image 都拿不到图 —— 只能走原生层带 Referer 抓字节、转成
   * data URI 再塞回 background-image。
   *
   * 但放映厅现在是「一面 80 张」的墙，全量转一遍要好几十次 IPC + 好几兆内存，
   * 电视盒子扛不住，首屏也会卡住。所以：先补视口上下各 360px 内的，
   * 其余的等滚到附近再补（bindScroll 每帧顺带扫一次）。 */
  var lazyPend = [];
  var lazyBusy = 0;
  var lazyLast = 0;
  var lazyApplied = 0;
  var lazyFailed = 0;
  var LAZY_PARALLEL = 4;

  /* 补到的是「条目」不是「节点」。
     放映厅会反复重画（豆瓣回来一次、切分类一次、补水完再一次），
     如果把节点引用排进队列，等图抓回来那个节点早被 innerHTML 换掉了，
     图就贴到一棵已经脱离文档的树上 —— 屏幕上什么都不会变。
     所以：抓回 data URI 后写回 item.pic（下次渲染直接就带上），
     再按 data-id 找当前活着的节点刷新一次。 */
  /* ---------------- 背景图「滚到附近才挂」 ----------------
   * 渲染时海报只带 data-bg（真实地址），不挂 background-image。
   * 原因：Chrome 对「有 background-image 的元素」是不管在不在屏幕里都会去
   * 请求 + 解码 + 建纹理的 —— 放映厅一进去 180 张全排进去，等于 180 份图片
   * 工作同时开跑，进页面那一秒和滚动帧全被它们抢掉（Graphics 内存 300MB+）。
   * 现在只有视口上下各 900px 内的卡才挂（首页约 2 行、放映厅约 4 行），
   * 其余等滚过去由 lazyScan 顺手补。
   * 背景图不影响布局，所以逐张读 rect 顺手写 style 不会触发重排。 */
  var BG_MARGIN = 900;

  /* 「这张卡的背景该不该挂」—— 只管量，不写 DOM。
     量 / 写拆成两步，为的是让一轮扫描能「先全读、后全写」：
     读 rect 与写 style 交替，会让每一次读都把前面写过的样式重新排一遍。 */
  function bgMeasure(art) {
    if (!art || !art.getAttribute) return '';
    var url = art.getAttribute('data-bg');
    if (!url) return '';
    var card = art.parentNode;
    if (!card || !card.getBoundingClientRect) return '';
    var vh = window.innerHeight || 720;
    var r = card.getBoundingClientRect();
    /* 宽高为 0 = 这张卡在自己那一屏里、而那一屏没被显示（或还没排版）。
       隐藏屏的卡先别挂图，等切过去 / 滚过去再挂，否则「另一屏 180 张」
       会被当成「就在视口里」全部挂上，白挂。 */
    if (r.width < 1 || r.height < 1) return '';
    if (r.bottom < -BG_MARGIN || r.top > vh + BG_MARGIN) return '';
    return url;
  }

  function bgApply(art, url) {
    art.style.backgroundImage = url;
    art.removeAttribute('data-bg');
  }

  function bgTryApply(art) {
    var url = bgMeasure(art);
    if (!url) return false;
    bgApply(art, url);
    return true;
  }

  /* ---------------- 预解码下一行的海报 ----------------
   * 卡顿实测：滚动停下、焦点翻进「还没见过的新一行」时，那一行的背景图要
   * 现场解码 + 栅格化，100~450ms 一帧（9~10fps）；同屏再按方向键就是满帧。
   * 这台机器是 Chrome 62，没有 img.decode()，所以用离屏 canvas drawImage 强制
   * 解码：解码结果留在渲染侧的解码缓存里，等真正滚过去挂 background-image
   * 时直接复用，不再现场解。
   * 只在兼容模式（fx=low）跑；滚动停下 350ms 后才开始，一按方向键立刻作废，
   * 绝不跟用户的操作抢主线程。 */
  var warmTimer = 0, warmCan = null, warmCtx = null, warmSeq = 0, warmSeen = {};

  function warmNextSoon() {
    clearTimeout(warmTimer);
    warmSeq++;
    if (fxLevel() !== 'low') return;
    /* data-nowarm 只给 A/B 量帧率用，真机上不会有 */
    if (document.body.hasAttribute('data-nowarm')) return;
    warmTimer = setTimeout(warmNextRow, 350);
  }

  function warmNextRow() {
    if (fxLevel() !== 'low' || document.body.hasAttribute('data-nowarm')) return;
    var vh = window.innerHeight || 720;
    var arts = document.querySelectorAll('.poster-art[data-bg]');
    var list = [];
    for (var i = 0; i < arts.length && list.length < 6; i++) {
      var r = arts[i].getBoundingClientRect();
      if (r.width < 1 || r.height < 1) continue;
      if (r.top <= vh + 8 || r.top > vh + 900) continue;
      list.push({ art: arts[i], w: r.width, h: r.height });
    }
    if (!list.length) return;
    warmPaint(list, 0, warmSeq, Math.min(2, window.devicePixelRatio || 1));
  }

  function warmPaint(list, idx, seq, dpr) {
    if (idx >= list.length || seq !== warmSeq) return;
    var label = list[idx].art.getAttribute('data-bg') || '';
    var m = /url\(['"]?([^'")]+)['"]?\)/.exec(label);
    var src = m ? m[1] : '';
    if (!src || src.indexOf('data:') === 0) { warmPaint(list, idx + 1, seq, dpr); return; }
    var key = src + '@' + Math.round(list[idx].w) + 'x' + Math.round(list[idx].h);
    if (warmSeen[key]) { warmPaint(list, idx + 1, seq, dpr); return; }
    if ((warmSeen.__n || 0) > 200) warmSeen = {};
    warmSeen[key] = 1;
    warmSeen.__n = (warmSeen.__n || 0) + 1;
    if (!warmCan) { warmCan = document.createElement('canvas'); warmCtx = warmCan.getContext('2d'); }
    var w = Math.round(list[idx].w * dpr), h = Math.round(list[idx].h * dpr);
    var im = new Image();
    im.onload = function () {
      if (seq !== warmSeq) { warmPaint(list, idx + 1, seq, dpr); return; }
      try {
        if (w > warmCan.width) warmCan.width = w;
        if (h > warmCan.height) warmCan.height = h;
        warmCtx.drawImage(im, 0, 0, w, h);
      } catch (e) { /* 解不出来就算了，滚动不受影响 */ }
      warmPaint(list, idx + 1, seq, dpr);
    };
    im.onerror = function () { warmPaint(list, idx + 1, seq, dpr); };
    im.src = src;
  }

  function lazyApply(item, uri) {
    /* 原始网络地址留一份：本地缓存会被淘汰，落盘缓存里要存回它 */
    if (!item.picRemote && item.pic && item.pic !== uri) item.picRemote = item.pic;
    item.pic = uri;
    var nodes = document.querySelectorAll('.poster-card[data-id]');
    var id = String(item.id);
    for (var i = 0; i < nodes.length; i++) {
      if (nodes[i].getAttribute('data-id') !== id) continue;
      var art = nodes[i].querySelector('.poster-art');
      if (!art) continue;
      if (art.getAttribute('data-bg')) {
        /* 还没轮到它上屏：只改「待挂」的地址，别在这里就把图挂上去 */
        art.setAttribute('data-bg', "url('" + uri + "')");
        bgTryApply(art);   /* 如果它就在屏幕里，立刻显示；屏幕外就等滚过去 */
      } else {
        art.style.backgroundImage = "url('" + uri + "')";
      }
    }
  }

  function lazyPump() {
    while (lazyBusy < LAZY_PARALLEL && lazyPend.length) {
      (function (item) {
        lazyBusy++;
        API.imageDataUri(item.pic, item.picRef).then(function (uri) {
          /* 原生优先回 file://（解码不进主线程），老机器/写盘失败时才回 data URI */
          if (uri && (uri.indexOf('data:') === 0 || uri.indexOf('file:') === 0)) { lazyApply(item, uri); lazyApplied++; }
          else lazyFailed++;
        }, function () {
          /* 抓不到就保持原样，卡片还有渐变兜底，不弹错 */
          lazyFailed++;
        }).then(function () {
          lazyBusy--;
          lazyPump();
        });
      })(lazyPend.shift());
    }
  }

  /* 视口内海报背景分批挂（2026-12-19）
     极米实测：进放映厅首屏 18 张 280 宽小海报如果一次性 bgApply，Mali 要连着
     解 18 张图，rAF 出现 350 / 317 / 383ms 的连环冻帧（同步切页倒只有 30~90ms）。
     低档改为每 ~34ms 挂 2 张（先同步挂第一排前 2 张保首屏），其余在一两百毫秒
     内依次浮现，观感只多了极短的占位到出图，帧耗时从 350ms 降到 ~30ms 级。
     中/高档机器性能足够，仍一次性挂，行为不变。 */
  var bgPaintQ = [];
  var bgPaintTimer = 0;

  function bgPaintFlush() {
    bgPaintTimer = 0;
    if (!bgPaintQ.length) return;
    var n = 2;
    while (n-- > 0 && bgPaintQ.length) {
      var job = bgPaintQ.shift();
      if (job.art && job.art.__bgQ) job.art.__bgQ = 0;
      if (!job.art || !document.contains(job.art)) continue;
      if (job.uri) { job.art.style.backgroundImage = "url('" + job.uri + "')"; continue; }
      if (job.art.getAttribute('data-bg') !== job.label) continue;
      bgApply(job.art, job.url);
    }
    if (bgPaintQ.length) bgPaintTimer = setTimeout(bgPaintFlush, 34);
  }

  function bgPaintEnqueue(todo) {
    if (fxLevel() !== 'low') {
      for (var i = 0; i < todo.length; i++) bgApply(todo[i].art, todo[i].url);
      return;
    }
    for (var j = 0; j < todo.length; j++) {
      var art = todo[j].art;
      if (!art || art.__bgQ) continue;
      art.__bgQ = 1;
      bgPaintQ.push({ art: art, url: todo[j].url, label: todo[j].label });
    }
    if (!bgPaintTimer) bgPaintFlush();
  }

  function lazyScan(root) {
    var scope = root || document;
    if (!scope.querySelectorAll) return;
    var vh = window.innerHeight || 720;
    /* 背景挂载 + 防盗链补水合并成「先全读、后全写」的一轮扫描。
       以前是 syncBgs 里「读一次 rect 顺手写一次 style」，写完再读卡片 rect
       又要把刚写过的样式重新排一遍；放映厅一屏 180 张卡，每次滚动 tick
       都白付一次全量重排。 */
    var bgTodo = [];
    var arts = scope.querySelectorAll('.poster-art[data-bg]');
    for (var i = 0; i < arts.length; i++) {
      var url = bgMeasure(arts[i]);
      if (url) bgTodo.push({ art: arts[i], url: url, label: arts[i].getAttribute('data-bg') });
    }
    var nodes = scope.querySelectorAll('.poster-card[data-id]');
    /* 只读不写地先过一遍：先把「哪些卡在屏幕附近」算出来，再统一改 DOM。
       以前是「读一次 rect 顺手 setAttribute 一次」，放映厅 180 张卡就变成
       180 次「样式失效 → 强制重排」，遥控一动整页重排十几遍，
       实测掉到 18~20fps（p90 180ms）；改成先读后写，重排只剩一次。 */
    var todo = [];
    for (var j = 0; j < nodes.length; j++) {
      var node = nodes[j];
      if (node.getAttribute('data-lazy') === 'done') continue;
      var r = node.getBoundingClientRect();
      todo.push({
        node: node,
        near: !(r.bottom < -360 || r.top > vh + 360)
      });
    }
    /* 只写：背景分批挂（低档每 tick 2 张），卡片标记随后，这一遍之后再没有 rect 读取 */
    if (bgTodo.length) bgPaintEnqueue(bgTodo);
    if (!todo.length) return;   /* 没有待处理的卡，连条目索引都不用建 */
    var map = {};
    var pool = allKnownItems();
    for (var i = 0; i < pool.length; i++) if (pool[i] && pool[i].id) map[pool[i].id] = pool[i];
    for (var k = 0; k < todo.length; k++) {
      var nd = todo[k].node;
      /* 屏幕外的卡先不动：它离得还远，等滚回来再判定，省掉无意义的属性写入 */
      if (!todo[k].near) continue;
      var item = map[nd.getAttribute('data-id')];
      if (!item || !item.pic || !item.picRef || item.pic.indexOf('data:') === 0 || item.pic.indexOf('file:') === 0) {
        nd.setAttribute('data-lazy', 'done');
        continue;
      }
      nd.setAttribute('data-lazy', 'done');
      if (item.__lazyQueued) continue;   /* 同一张图别重复排队 */
      item.__lazyQueued = 1;
      lazyPend.push(item);
    }
    lazyPump();
  }

  /* ---------------- 开屏海报预热 ----------------
   * 开屏那几秒本来就在等网络（源仓库 / 豆瓣 / 音乐源），主线程基本是空着的。
   * 这里趁这段时间把「进放映厅第一眼」的前两屏海报（二十来张）先让原生抓回来：
   * 抓到的字节进磁盘缓存（cache/img/<hash>-wNNN.jpg）、地址进 api.js 的内存 imgCache，
   * 于是真正进放映厅时 imageDataUri 立刻回 file://，不再一张张等网络；
   * 解码也走图片线程，不压主线程。
   * 三点约束：
   *   1) 已经排进懒加载队列（__lazyQueued）的条目一律跳过 —— 首页视口里那几张
   *      开屏时本来就在懒加载，别重复发一次请求；
   *   2) 抓到就用 lazyApply 写回（和懒加载成功路径完全同一套逻辑），
   *      卡片不会停在占位图上，滚动时的懒加载也只是少排一次队；
   *   3) 并发 3、总时长封顶 PREWARM_MS（开屏本来就有的网络等待里跑完，
   *      并发压得比懒加载还低一档，别跟开屏的其他组件抢主线程）。超时就当没预热完，
   *      没轮到的条目把 __lazyQueued 还回去，仍由滚动懒加载补。
   *      预热失败 / 慢网络都不影响开屏时长上限，也不会让任何一张卡露空。 */
  var PREWARM_MS = 4000;
  var PREWARM_MAX = 24;

  function prewarmPosters() {
    /* 调试：?nowarm=1 跳过预热，方便 A/B 量开屏时长 */
    if (/[?&]nowarm=1/.test(window.location.search)) return Promise.resolve();
    if (!API || !API.imageDataUri) return Promise.resolve();
    return new Promise(function (resolve) {
      var list = [];
      try { list = hallList() || []; } catch (e) { list = []; }
      var seen = {};
      var queue = [];
      for (var i = 0; i < list.length && queue.length < PREWARM_MAX; i++) {
        var it = list[i];
        if (!it || !it.id || !it.pic || !it.picRef) continue;
        if (it.__lazyQueued) continue;
        /* 已经是本地地址（缓存命中过 / 占位 SVG）就不用再抓 */
        if (it.pic.indexOf('data:') === 0 || it.pic.indexOf('file:') === 0) continue;
        if (seen[it.pic]) continue;
        seen[it.pic] = 1;
        it.__lazyQueued = 1;
        queue.push(it);
      }
      if (!queue.length) { resolve(); return; }

      var idx = 0, active = 0, ended = false;
      var timer = setTimeout(finish, PREWARM_MS);

      function finish() {
        if (ended) return;
        ended = true;
        clearTimeout(timer);
        /* 还没轮到的放开占位，回去让懒加载补 */
        for (var k = idx; k < queue.length; k++) queue[k].__lazyQueued = 0;
        resolve();
      }

      function worker() {
        if (ended || idx >= queue.length) return;
        var item = queue[idx++];
        active++;
        API.imageDataUri(item.pic, item.picRef).then(function (uri) {
          if (uri && (uri.indexOf('data:') === 0 || uri.indexOf('file:') === 0)) {
            lazyApply(item, uri);
            lazyApplied++;
          } else {
            item.__lazyQueued = 0;
          }
        }, function () {
          item.__lazyQueued = 0;
        }).then(function () {
          active--;
          if (ended) return;
          if (idx >= queue.length && active === 0) { finish(); return; }
          worker();
        });
      }

      for (var w = 0; w < 3 && w < queue.length; w++) worker();
    });
  }

  /* 放映厅第一行按「上」直接回顶栏导航。
     纯几何算的话，最左边那张卡的「上」会被左上角「已连接」胶囊抢走，
     用户的感觉就是「光标上移回不到导航栏」。这里显式指定路径：
     第一行海报 → 当前导航项，其余行保持正常的逐行上移。
     注意这条只在「墙已经滚到顶」时才生效（见 focus.js move() 的 lockIn）：
     墙还能往上滚时，按上先滚墙，不会一步跨回导航栏。
     判定「第一行」用 offsetTop（相对 .hall-grid），不能用 getBoundingClientRect
     —— 后者会随滚动位置变，滚动状态下重建页面会把当前可见那一行误标成首行。 */
  function wireHallNav() {
    var grid = document.getElementById('hall-grid');
    if (!grid) return;
    var cards = grid.querySelectorAll('.poster-card');
    if (!cards.length) return;
    /* .hall-grid 是固定 6 列的 CSS Grid（screens.css），第一行永远是最前面
       6 张卡。以前逐张读 offsetTop 再比对最小值，24 张卡就是 24 次布局查询 ——
       而这时刚切到放映厅、整面墙还没排版，这一读直接强制一次整页 layout。
       按列数直接标第一行，零布局查询，行为与原来一致。 */
    var cols = 6;
    var firstRow = Math.min(cols, cards.length);
    var i;
    for (i = 0; i < cards.length; i++) {
      if (i < firstRow) {
        cards[i].setAttribute('data-nav-up', '.nav-item.is-current');
      } else {
        cards[i].removeAttribute('data-nav-up');
      }
    }
  }

  /* 放映厅上一版内容的签名（见 refreshHall：数据没变就不重建 80 张卡） */
  var hallSig = '';
  /* 分块重建的令牌：每重建一次换一个新对象，旧的 rAF 链看到令牌换了就停手 */
  var hallBuild = null;
  /* 每块 24 张 = 6 列 4 行，正好盖住第一屏（含首行回导航的标线） */
  var HALL_CHUNK = 18;   /* 6 列 × 3 行 = 刚好铺满 720p 首屏可见区（第 3 行露一半） */
  /* 离开放映厅时只把第一块（24 张）留在 DOM 里，其余卡片摘成游离节点；
     回来时 24 张先立刻可聚焦，剩余按批补回（和首页 .rows 的「先一后几」同一套）。
     2026-12-19 真机实测：放映厅 60 张卡 display:none→block 一次排版 250~290ms，
     只留 24 张约 100ms，剩下的在首帧之后分 3 批（每批 12 张、间隔 90ms）补。 */
  var hallTail = [];
  var hallTailSig = '';
  var hallFillToken = null;

  function hallFillStop() { hallFillToken = null; }

  function hallFillStart() {
    if (hallFillToken || !hallTail.length) return;
    var grid = document.querySelector('#hall-grid');
    if (!grid) return;
    var token = {};
    hallFillToken = token;
    var step = function () {
      if (hallFillToken !== token) return;
      if (S.route !== 'hall') { hallFillToken = null; return; }
      var n = Math.min(12, hallTail.length);
      for (var i = 0; i < n; i++) grid.appendChild(hallTail.shift());
      if (hallTail.length) { setTimeout(step, 90); return; }
      hallFillToken = null;
      try { lazyScan(grid); } catch (e) { /* ignore */ }
    };
    setTimeout(step, 90);
  }

  function hallRowsTrim() {
    hallFillStop();
    if (hallBuild) { cancelAnimationFrame(hallBuild.raf); hallBuild = null; }
    var grid = document.querySelector('#hall-grid');
    if (!grid) { hallTail = []; hallTailSig = ''; return; }
    var extra = [];
    while (grid.children.length > HALL_CHUNK) {
      extra.push(grid.removeChild(grid.lastChild));
    }
    if (extra.length) {
      extra.reverse();
      hallTail = extra.concat(hallTail);
      hallTailSig = hallSig;
    }
  }

  /* 放映厅空闲预热（2026-12-19）：首次点「放映厅」要现建 18 张卡 + 样式布局
     （真机冷着点一次 277~667ms）。开机空闲 2 秒后趁没人操作，把整面墙先建在
     隐藏屏里并强制排版一次（此时 screen 是 absolute height:0/opacity:0，
     看不见也不占滚动高度），真正切过去 refreshHall 命中同一个签名直接复用。
     任何按键/点击都会刷新 warmLastInput，把预热往后顺延，绝不抢用户输入。 */
  var hallPrewarmTimer = 0;

  function hallPrewarmTotal(list, sig) {
    if (!list) return 0;
    var built = 0;
    try {
      var sc = document.getElementById('screen-hall');
      if (sc) built = sc.querySelectorAll('.hall-grid .poster-card').length;
    } catch (e) { built = 0; }
    var tailOk = hallTailSig === sig;
    return built + (tailOk ? hallTail.length : 0);
  }

  function scheduleHallPrewarm(delay) {
    clearTimeout(hallPrewarmTimer);
    hallPrewarmTimer = setTimeout(function () {
      hallPrewarmTimer = 0;
      if (S.booting || S.route !== 'home' || S.overlay || S.stack.length || document.hidden) return;
      if (!homeWallOn() || hallBuild) return;
      var idleLeft = 1400 - (Date.now() - warmLastInput);
      if (idleLeft > 0) { scheduleHallPrewarm(idleLeft); return; }
      if (!searchWarmNode && searchWarmTimer) { scheduleHallPrewarm(800); return; }
      var list = hallList();
      if (!list.length) { scheduleHallPrewarm(1800); return; }
      var sig = hallSignatureOf(list);
      if (sig === hallSig && hallPrewarmTotal(list, sig) === list.length) return;
      hallPrewarmNow(list, sig);
    }, delay || 2400);
  }

  function hallPrewarmNow(list, sig) {
    var screen = document.getElementById('screen-hall');
    if (!screen || !list.length) return;
    hallFillStop();
    if (hallBuild) { cancelAnimationFrame(hallBuild.raf); hallBuild = null; }
    hallTail = [];
    hallTailSig = '';
    hallSig = sig;
    screen.innerHTML = hallHTML(true);
    var grid = screen.querySelector('#hall-grid');
    if (!grid) { hallSig = ''; return; }
    /* 只把首屏 3 行（HALL_CHUNK 张）真正挂进 DOM 并强制排一次版（隐藏态一次
       ~120ms）；其余卡片在当前任务里解析成游离节点放进 hallTail，不触发排版。
       进放映厅时 refreshHall 看到 totalBuilt === list.length 直接复用首屏，
       剩下 42 张按批每 90ms 补回来（hallFillStart），不会在开机空闲期连卡 4 次。 */
    var at = Math.min(HALL_CHUNK, list.length);
    var html = '';
    for (var i = 0; i < at; i++) html += cardHTML(list[i], i, { below: true });
    grid.insertAdjacentHTML('beforeend', html);
    try { void grid.offsetHeight; } catch (e) { /* ignore */ }
    wireHallNav();
    if (at < list.length) {
      var rest = '';
      for (var j = at; j < list.length; j++) rest += cardHTML(list[j], j, { below: true });
      var tmp = document.createElement('div');
      tmp.innerHTML = rest;
      var tail = [];
      while (tmp.firstChild) {
        var nd = tmp.removeChild(tmp.firstChild);
        /* cardHTML 最外层是 .poster-item 包着 .poster-card，直接收元素节点 */
        if (nd.nodeType === 1) tail.push(nd);
      }
      if (tail.length) {
        hallTail = tail;
        hallTailSig = sig;
      }
    }
  }

  /* 上一次画出来的放映厅「签名」—— 数据没变就不重建 DOM。
     签名取「站点 + 载入态 + 每张卡的 id/片名/角标/海报」，任何一个变了才重画；
     其余情况复用现有 DOM，已经挂上的海报图、data-lazy 标记、滚轴位置全都保住。 */
  function hallSignatureOf(list) {
    list = list || [];
    var site = activeSite();
    var sig = ((site || {}).key || '-') + '#' + (S.source.catLoading ? 1 : 0) + '#' + list.length;
    for (var si = 0; si < list.length; si++) {
      var sItem = list[si];
      sig += '#' + sItem.id + '~' + (sItem.title || '') + '~' + (sItem.remarks || '') +
        '~' + (sItem.pic ? String(sItem.pic).slice(0, 48) : '');
    }
    return sig;
  }

  function refreshHall() {
    if (S.route !== 'hall') return;
    var screen = document.getElementById('screen-hall');
    if (!screen) return;
    var focused = Focus.current();

    var list = hallList();
    var sig = hallSignatureOf(list);
    var built = screen.querySelectorAll('.hall-grid .poster-card').length;
    /* 被摘到 hallTail 里的卡也算「已经画过」；数据没变就直接挂回来 */
    var tailOk = hallTailSig === sig;
    var totalBuilt = built + (tailOk ? hallTail.length : 0);
    /* 分块重建期间 built 天然小于 list.length，这不是「没画完」，别当成要重画 */
    if (sig !== hallSig || (!hallBuild && totalBuilt !== list.length)) {
      hallSig = sig;
      hallFillStop();
      hallTail = [];
      hallTailSig = '';
      if (hallBuild) { cancelAnimationFrame(hallBuild.raf); hallBuild = null; }
      /* 只有「墙停在顶端」才分块。已经滚到中段时视口里的那几行可能落在后面几块，
         分块会让它们先空几帧；这种边角情况不如一次画完。 */
      var chunked = list.length > HALL_CHUNK && (!el.screens || el.screens.scrollTop < 8);
      screen.innerHTML = hallHTML(chunked);
      var grid = screen.querySelector('#hall-grid');
      if (grid && list.length) {
        if (chunked) {
          var token = { raf: 0 };
          hallBuild = token;
          var at = 0;
          var step = function () {
            if (hallBuild !== token) return;   /* 被新的一次重建顶掉了 */
            var end = Math.min(at + HALL_CHUNK, list.length);
            var html = '';
            for (; at < end; at++) html += cardHTML(list[at], at, { below: true });
            grid.insertAdjacentHTML('beforeend', html);
            if (at < list.length) { token.raf = requestAnimationFrame(step); return; }
            hallBuild = null;
            /* 最后几块都在视口下方，不用再扫懒加载：滚过去时 scroll 会补 */
          };
          step();          /* 第一块同步插入：第一屏立刻有内容、可聚焦 */
          wireHallNav();   /* 首行整行都在第一块里，这里标一次就够 */
        } else {
          wireHallNav();
        }
      }
    }
    /* 复用已有 DOM（包括开机时 hallHTML() 已经画好的那一份）也要把首行
       「按上回顶栏」标线补齐；wireHallNav 现在零布局查询，开销可以忽略 */
    if (!hallBuild) {
      var g2 = screen.querySelector('#hall-grid');
      if (g2) wireHallNav();
      if (g2 && hallTail.length && hallTailSig === sig) hallFillStart();
    }
    /* 背景分两套：
       · 完整 / 均衡特效 → 剧照缩图铺满 + 放大插值当模糊（见 setWall 上面的注释）；
       · 兼容模式（原「低」）→ 和首页「往下滑之后」完全一致：取色色晕 + 深色底。
         低档不挂 GPU 模糊，那张缩图在低档里既跟首页不是一个调子，又要在
         6 列海报墙后面一直铺着；换成色晕后两页背景是同一套颜色语言。 */
    var wall = document.getElementById('hall-wall');
    var src = heroWallSrc();
    if (wall) {
      if (fxLevel() === 'low') {
        wall.classList.remove('is-thumb');
        wall.style.backgroundImage = '';
        /* 取色源优先用「首页磨砂墙那张剧照」—— 两页用的是同一组颜色，
           放映厅的背景才会跟首页滑下来之后一模一样（改成取墙上海报的色，
           第一张是暖调海报时整屏会偏橙，跟首页的冷调搭不上）。
           首页还没出图时退回放映厅第一张。 */
        var colorSrc = src || (list[0] && list[0].pic);
        if (colorSrc) {
          wallColors(colorSrc, function (cols) {
            if (S.route !== 'hall') return;
            var node = document.getElementById('hall-wall');
            if (node) node.style.backgroundImage = wallGradient(cols);
          });
        }
      } else if (src) {
        thumbBg(wall, src);
      }
    }
    if (!focused || !document.contains(focused)) {
      Focus.refresh('.hall-grid .poster-card');
    }
    lazyScan(screen);
  }

  function refreshSourceUI() {
    refreshSettingsMain();
    refreshTopbar();
    if (S.overlay === 'sources') renderOverlay();
  }

  function adaptPosterRatio(items) {
    if (S.prefs.posterRatio !== 'auto') return;
    var urls = [];
    var seen = {};
    for (var i = 0; i < (items || []).length && urls.length < 10; i++) {
      var pic = items[i].pic;
      if (pic && /^https?:\/\//i.test(pic) && !seen[pic]) { seen[pic] = 1; urls.push(pic); }
    }
    if (!urls.length) return;
    var ratios = [];
    var finished = false;
    var timer = setTimeout(done, 3200);
    function done() {
      if (finished) return;
      finished = true;
      clearTimeout(timer);
      if (!ratios.length) return;
      ratios.sort(function (a, b) { return a - b; });
      var mid = ratios[Math.floor(ratios.length / 2)];
      /* 下限锁 2:3（1.5），2026-10-30：以前是 Math.max(0.56, ...)，即允许把卡片
         压成 16:9 那种矮条。放映厅这类页面量到的是横版剧照（≈1.25），而
         --poster-pad 写在 :root 上、全站共用 —— 逛一次放映厅，首页下面那排
         海报也跟着变矮。海报就该是竖的：封面偏横时裁切（object-fit: cover），
         不缩卡片高度；偏高的（1.5~2.0）照旧跟随。 */
      mid = Math.max(1.5, Math.min(2.0, mid));
      var pct = Math.round(mid * 10000) / 100;
      if (S.posterPad && Math.abs(S.posterPad - pct) < 2) return;
      S.posterPad = pct;
      document.documentElement.style.setProperty('--poster-pad', pct + '%');
    }
    urls.forEach(function (u) {
      var img = new Image();
      img.onload = function () {
        if (img.naturalWidth > 80 && img.naturalHeight > 80) {
          ratios.push(img.naturalHeight / img.naturalWidth);
        }
        if (ratios.length >= Math.min(4, urls.length)) done();
      };
      img.onerror = function () { if (ratios.length >= 1) done(); };
      img.src = u;
    });
  }

  function davAuthHeader() {
    return API.davBasic(S.prefs.davUser, S.prefs.davPass);
  }

  function refreshDavScreen(kind) {
    var route = kind === 'music' ? 'music' : 'drive';
    if (S.route !== route) return;
    var screen = document.getElementById('screen-' + route);
    if (!screen) return;
    if (route === 'music') {
      /* 音乐页现在有在线 / 云盘两种模式，重画走统一入口，别把正在播的那首冲掉 */
      refreshMusicScreen('.mz-search');
      return;
    }
    screen.innerHTML = driveHTML();
    paintDriveWall();
    Focus.refresh('[data-action="dav-refresh"]');
  }

  function loadDav(kind, path, silent) {
    if (!davReady()) {
      if (!silent) toast('请先配置 WebDAV 地址');
      return Promise.reject(new Error('未配置 WebDAV'));
    }
    kind = kind === 'music' ? 'music' : 'video';
    var st = kind === 'music' ? S.musicDav : S.dav;
    if (path === undefined || path === null) {
      if (kind === 'music') {
        path = st.path || S.prefs.davMusic || '';
      } else {
        path = st.path || '';
      }
    }
    path = String(path).replace(/^\/+|\/+$/g, '');
    st.path = path;
    st.loading = true;
    st.error = '';
    refreshDavScreen(kind);
    return API.davList(S.prefs.davUrl, S.prefs.davUser, S.prefs.davPass, path).then(function (res) {
      st.loading = false;
      st.path = (res.path || '').replace(/^\/+|\/+$/g, '');
      st.entries = res.entries || [];
      refreshDavScreen(kind);
      if (!silent) toast('WebDAV · ' + st.entries.length + ' 项');
      return res;
    }).catch(function (err) {
      st.loading = false;
      st.error = err.message || 'WebDAV 连接失败';
      refreshDavScreen(kind);
      if (!silent) toast('WebDAV 失败：' + st.error);
      throw err;
    });
  }

  function davParent(path) {
    var parts = String(path || '').split('/');
    parts.pop();
    return parts.filter(function (p) { return !!p; }).join('/');
  }

  /* 设置页里所有会落到播放器上的档位，统一从这里出。
     两条起播路径（片源播放 nativePlay / 直连与网盘 playUrlItem）必须带同一份，
     否则「画质上限 / 缓冲预载 / 字幕字号 / 弹幕字号」只在网盘里生效，
     从片源点进去还是老样子 —— 那就是空设置。 */
  /* 写进原生续播记录的海报：优先原网络地址，超大 data URI 直接丢弃 */
  function posterForRecord(opts) {
    var it = opts && opts.item;
    var p = (opts && opts.poster) || '';
    if (it && it.picRemote) p = it.picRemote;
    if (p && p.indexOf('data:') === 0 && p.length > 4096) p = '';
    return p;
  }

  function playerExtra(opts) {
    opts = opts || {};
    var d = S.detail || {};
    var eps = opts.eps || d.episodes || [];
    var names = [];
    for (var i = 0; i < eps.length; i++) names.push(eps[i].name || ('第 ' + (i + 1) + ' 集'));
    var epIdx = -1;
    if (opts.ep) {
      for (var j = 0; j < eps.length; j++) {
        if (eps[j] === opts.ep) { epIdx = j; break; }
      }
      /* 对象换了引用（比如从详情接口重新拉了一遍）就退回按集名对齐 */
      if (epIdx < 0 && opts.ep.name) {
        for (var k = 0; k < eps.length; k++) {
          if (eps[k].name === opts.ep.name) { epIdx = k; break; }
        }
      }
    }
    var it = opts.item || d.item || null;
    /* 正在播的是哪一集、哪条线路：播放器退出时连同进度一起存进原生，
       详情页预览窗续播时靠它用「当前集数」重新解析地址 ——
       只存播放当时的直链，过几天签名过期就 403，续播等于失效。 */
    var curLine = (d.lines && (d.lines[d.lineIdx || 0] || d.lines[0])) || null;
    var epName = (opts.ep && opts.ep.name) || opts.epName || (epIdx >= 0 ? names[epIdx] : '') || '';
    var lineFrom = (opts.ep && opts.ep.from) || opts.from || '';
    if (!lineFrom && epName) lineFrom = (curLine && curLine.from) || '';
    return JSON.stringify({
      scale: S.prefs.screenScale || '默认',
      hw: S.prefs.hwDecode !== false,
      danmakuApi: danmakuApiForPlay(),
      quality: S.prefs.quality || '自动',
      buffer: parseInt(S.prefs.buffer, 10) || 25,
      subSize: parseFloat(S.prefs.subSize) || 20,
      dmSize: parseFloat(S.prefs.danmakuSize) || 17,
      /* 继续观看：点「继续观看」进来时带上次的位置，普通起播是 0 */
      resume: opts.resume || 0,
      /* 海报：播放器退出时连同进度一起存进原生，首页「继续观看」用它当封面。
         优先存原网络地址：file:// 缓存会被淘汰、data: 大图会把 SharedPreferences 撑爆
         （历史记录里一张 base64 封面几百 KB，搜索页每次打开都要把它塞进 DOM）。 */
      poster: posterForRecord(opts),
      /* 集数：播放器的「选集 / 下一集」要靠它，换集时反过来回调 __possiPlayEp */
      eps: names,
      epIndex: epIdx,
      /* 续播锚点：集名 + 线路标识，见 saveResume() */
      epName: epName,
      from: lineFrom,
      /* 从详情页点进全屏的：返回时原生把播放器交回小窗继续播 */
      fromDetail: S.overlay === 'detail' ? 1 : 0,
      desc: (it && it.desc) || '',
      siteName: (it && it.siteName) || '',
      /* 在线字幕凭据：设置页里填一次，播放器直接拿来用，不用在遥控上敲 32 位 token */
      assrtToken: S.prefs.assrtToken || '',
      osubKey: S.prefs.osubKey || ''
    });
  }

  function playUrlItem(opts) {
    opts = opts || {};
    if (!opts.url) { toast('没有可播放地址'); return; }
    /* 进原生播放器前先把详情页的小窗收掉、把在线音乐停掉：
       几个音源叠在一起谁也听不清 */
    if (!opts.resume) {
      var carry = previewPositionMs();
      if (carry) opts.resume = carry;
    }
    previewStopNative();
    try { musicStopSoft(); } catch (e) { /* ignore */ }
    var N = window.PossiNative;
    if (N && (N.play2 || N.play)) {
      try {
        if (typeof N.play2 === 'function') {
          N.play2(opts.url, opts.title || '影片', opts.auth || '', playerExtra(opts));
        } else {
          N.play(opts.url, opts.title || '影片', opts.auth || '');
        }
        toast('内置播放器 · 菜单键 更多设置');
        return;
      } catch (e) { /* fall through */ }
    }
    startPlayback({
      title: opts.title || '影片',
      genre: opts.genre || '直连',
      year: opts.year || '',
      pic: opts.pic || '',
      url: opts.url,
      auth: opts.auth || '',
      source: 'direct'
    });
  }

  /* ============================ 渲染：顶部栏 ============================ */

  function sourceStatus() {
    var cfg = S.source.config;
    if (S.source.loading) return { cls: 'is-loading', text: '连接中' };
    if (cfg) return { cls: 'is-ok', text: '已连接' };
    return { cls: S.source.error ? 'is-bad' : '', text: '未连接' };
  }

  function topbarHTML() {
    var navs = [
      ['home', '首页'], ['live', '直播'], ['hall', '放映厅'], ['drive', '云盘'], ['music', '音乐']
    ];
    /* 关了海报墙就不该还留一个点不进去的「首页」入口 */
    if (!homeWallOn()) navs = navs.filter(function (n) { return n[0] !== 'home'; });
    var navHTML = navs.map(function (n) {
      return '<button class="nav-item' + (S.route === n[0] ? ' is-current' : '') + '" ' +
        'data-focusable data-action="route" data-route="' + n[0] + '">' + n[1] + '</button>';
    }).join('');
    var st = sourceStatus();

    return '<button class="discover-pill source-pill ' + st.cls + '" data-focusable ' +
        'data-action="open-sources" data-view="sites" aria-label="源仓库状态">' +
        '<span class="src-dot"></span>' +
        '<span class="src-pill-text">' + esc(st.text) + '</span></button>' +
      '<div class="capsule-wrap">' +
        '<nav class="capsule">' + navHTML + '</nav>' +
        '<button class="nav-search" data-focusable data-action="open-search" aria-label="搜索">' +
          icon('search') + '</button>' +
      '</div>' +
      '<div class="topbar-right">' +
        /* 时间 + 头像本来是同一个胶囊，聚焦必须落在整个胶囊上。
           以前只给里面的头像加了 data-focusable，结果聚焦时只有头像亮一圈，
           时间还杵在旁边像个死物 —— 现在整颗胶囊就是那个按钮。 */
        '<button class="hud-pill" data-focusable data-action="open-settings" aria-label="时间与用户设置">' +
          '<span class="hud-time" id="hud-clock">--:--</span>' +
          '<span class="avatar"></span>' +
        '</button>' +
      '</div>';
  }

  function refreshTopbar() {
    if (el.topbar) el.topbar.innerHTML = topbarHTML();
  }

  function startClock() {
    /* 只显示 时:分，不带秒：顶栏胶囊能短一截。
       顺带把「每秒跳一次」的重绘降到「每分钟一次」——
       极米上一帧全屏重绘哪怕只坏几十像素也要几毫秒，能省就省。 */
    function tick() {
      var node = document.getElementById('hud-clock');
      if (!node) return;
      var d = new Date();
      var txt = ('0' + d.getHours()).slice(-2) + ':' + ('0' + d.getMinutes()).slice(-2);
      if (node.textContent !== txt) node.textContent = txt;
    }
    tick();
    setInterval(tick, 5000);
  }

  /* ============================ 渲染：首页 ============================ */

  /* ---------------- 首页轮播 ---------------- */
  /* 轮播间隔 10 秒（2026-10-30 由 6500ms 调长）。
     下方进度条的 animation-duration 直接读这个值，改一处即可 */
  var HERO_MS = 10000;
  /* 用户最后一次操作的时间：有人动的时候先别轮播。
     换片要「文案重排 + 剧照整屏交叉淡入」，极米（Mali-G51）上这一次能让
     正在滚动的海报墙掉好几帧，实测一屏 17 秒里正好撞上 2 次，帧率直接腰斩。
     */
  var heroLastInput = 0;
  /* 兼容模式（设置 → 性能 → 兼容模式）下的加强版：外部操作期间轮换整段暂停，
     空闲判定从 20 秒拉到 30 秒 —— 少换一次片就少一次整屏大图解码与合成。
     （该档的动画本来就被 fx.css 里的 animation:none 全关了，进度条也不会动，
     所以这里只需要停轮换本身。） */
  var HERO_IDLE = 20000;
  var HERO_IDLE_LOW = 30000;
  var heroHeld = false;

  function heroTouch() {
    heroLastInput = Date.now();
    if (fxLevel() !== 'low' || heroHeld) return;
    heroHeld = true;
    var hero = document.querySelector('#screen-home .hero');
    if (hero) hero.classList.add('is-hold');
  }

  /** 手停下来：解除暂停，进度条继续走 */
  function heroRelease() {
    if (!heroHeld) return;
    heroHeld = false;
    var hero = document.querySelector('#screen-home .hero');
    if (hero) hero.classList.remove('is-hold');
  }

  /* 遥控按键之外，触屏 / 鼠标 / 滚轮 / 滚动也算「有人在动」 */
  (function bindHeroInput() {
    var on = function () { heroTouch(); };
    var opt = { passive: true };
    document.addEventListener('pointerdown', on, opt);
    document.addEventListener('touchstart', on, opt);
    document.addEventListener('wheel', on, opt);
    document.addEventListener('scroll', on, true);
  })();

  function heroSlides() {
    return D.heroSlides || [];
  }

  function heroIndex() {
    var n = heroSlides().length;
    return n ? (S.heroIndex % n) : 0;
  }

  /* ---------------- 我的片单（收藏） ----------------
     只按片名判重：同一部剧在轮播、详情页、搜索结果里片名是一致的，
     拉上年份反而会因为两条记录的年份缺失/不一致被判成两部。 */
  var FAV_KEY = 'possi:fav:v1';

  function favKey(title) {
    return String(title || '').replace(/\s+/g, '').toLowerCase();
  }
  function favList() {
    try {
      var raw = JSON.parse(window.localStorage.getItem(FAV_KEY) || '[]');
      return Array.isArray(raw) ? raw : [];
    } catch (e) { return []; }
  }
  function favHas(title) {
    var k = favKey(title);
    return !!k && favList().indexOf(k) >= 0;
  }
  function favToggle(title) {
    var k = favKey(title);
    if (!k) return false;
    var list = favList();
    var i = list.indexOf(k);
    if (i >= 0) list.splice(i, 1); else list.push(k);
    try { window.localStorage.setItem(FAV_KEY, JSON.stringify(list)); } catch (e) { /* 存不进去就只当次生效 */ }
    return i < 0;
  }
  /** 片单圆钮：没收藏是加号，收藏过是勾 */
  function favBtnHTML(title) {
    var on = favHas(title);
    return '<button class="btn-round' + (on ? ' is-fav' : '') + '" data-focusable ' +
      'data-action="toggle-fav" data-title="' + esc(title || '') + '" ' +
      'aria-label="' + (on ? '取消收藏' : '加入我的片单') + '">' +
      icon(on ? 'check' : 'plus', on ? 'i-check' : 'i-plus') + '</button>';
  }
  /** 收藏状态变了只换那颗按钮，不整块重画（重画会把遥控焦点打断） */
  function favRepaint(btn, on) {
    if (!btn) return;
    btn.classList.toggle('is-fav', on);
    btn.innerHTML = icon(on ? 'check' : 'plus', on ? 'i-check' : 'i-plus');
  }

  function heroContentHTML(s) {
    var logo = s.logo
      ? '<img class="hero-logo-img" src="' + esc(s.logo) + '" alt="' + esc(s.title) + '">'
      : '<h1 class="hero-logo"><span class="logo-main">' + esc(s.title) + '</span>' +
        (s.sub ? '<span class="logo-sub">' + esc(s.sub) + '</span>' : '') + '</h1>';
    return logo +
      '<div class="hero-meta">' +
        '<span>' + esc(s.year) + '</span><span class="dot">·</span>' +
        '<span>' + esc(s.genre) + '</span><span class="dot">·</span>' +
        '<span>' + esc(s.duration) + '</span><span class="dot">·</span>' +
        '<span class="hero-rating">★ ' + esc(s.rating) + '</span>' +
      '</div>' +
      '<p class="hero-desc">' + esc(s.desc) + '</p>' +
      '<div class="hero-actions">' +
        '<button class="btn-play" data-focusable data-action="hero-play">' + icon('play') + '播放</button>' +
        favBtnHTML(s.title) +
        '<button class="btn-round" data-focusable data-action="toast" data-msg="声音已开启">' +
          icon('volume', 'i-vol') + '</button>' +
      '</div>';
  }

  function heroBarsHTML() {
    var slides = heroSlides();
    return slides.map(function (x, i) {
      var on = i === heroIndex();
      /* 进度条只给「展开成长条」的那一根。圆点态不渲染 .hb-fill，
         否则 10 秒的 scaleY 动画会在每个小圆点里也走一遍。 */
      return '<button class="hero-bar' + (on ? ' is-on' : '') + '" data-focusable data-nav-skip ' +
        'data-action="hero-go" data-i="' + i + '" aria-label="' + esc(x.title) + '">' +
        (on ? '<span class="hb-fill" style="animation-duration:' + HERO_MS + 'ms"></span>' : '') +
      '</button>';
    }).join('');
  }

  function heroHTML() {
    var slides = heroSlides();
    var s = slides[heroIndex()] || {};
    var bg = s.backdrop || '';
    var styleA = bg ? ' style="background-image:url(\'' + bg + '\');"' : ' style="background-image:none;"';
    return '<section class="hero" data-cur-bg="a">' +
      '<div class="hero-bg a is-on"' + styleA + '></div>' +
      '<div class="hero-bg b"></div>' +
      '<div class="hero-vignette"></div>' +
      '<div class="hero-content">' + heroContentHTML(s) + '</div>' +
      '<div class="hero-bars">' + heroBarsHTML() + '</div>' +
    '</section>';
  }

  /** 切换轮播：剧照交叉淡入 + 文案先淡出再逐行上浮 */
  var heroSwapToken = 0;
  /* 剧照切换序号：解码是异步的，连续换片时只认最后一次请求 */
  var heroSwapSeq = 0;
  /* 剧照预解码缓存。以前是「先挂 background-image 再立刻淡入」：
     新图还没解码完，那一层就是空的，淡入期间看到的是后面的磨砂墙
     （那张墙是上一片的糊图）—— 观感就是「别的背景上闪了一张图」。
     现在改成：先解码，解码完再淡入；淡入期间旧层保持不透明垫在下面。 */
  var heroBgLoaded = {};
  function preloadHeroBg(src) {
    if (!src || heroBgLoaded[src]) return;
    var im = new Image();
    im.onload = function () { heroBgLoaded[src] = 1; };
    im.src = src;
  }
  function renderHero() {
    var hero = document.querySelector('#screen-home .hero');
    var slides = heroSlides();
    if (!hero || !slides.length) return;
    var s = slides[heroIndex()] || {};
    var layers = hero.querySelectorAll('.hero-bg');
    if (layers.length >= 2 && s.backdrop) {
      var curA = hero.getAttribute('data-cur-bg') === 'a';
      var cur = curA ? layers[0] : layers[1];
      var next = curA ? layers[1] : layers[0];
      var url = s.backdrop;
      var seq = ++heroSwapSeq;
      var fadeIn = function () {
        /* 连点/连续轮换时只认最后一次，避免旧的回调把图层顺序打乱 */
        if (seq !== heroSwapSeq) return;
        next.classList.remove('is-off');
        next.style.backgroundImage = "url('" + url + "')";
        /* 新层压在上面，旧层保持不透明垫着：淡入期间永远有画面，
           不会露出一帧空背景 */
        next.style.zIndex = '2';
        cur.style.zIndex = '1';
        next.classList.add('is-on');
        hero.setAttribute('data-cur-bg', curA ? 'b' : 'a');
        setTimeout(function () {
          if (seq !== heroSwapSeq) return;
          cur.classList.remove('is-on');
          cur.classList.add('is-off');
          cur.style.zIndex = '0';
          next.style.zIndex = '';
        }, 1250);
        /* 这一张已经上屏，顺手把下一张预解码，下一次轮换就是即时的 */
        var nx = slides[(heroIndex() + 1) % slides.length];
        if (nx && nx.backdrop) preloadHeroBg(nx.backdrop);
      };
      if (heroBgLoaded[url]) {
        fadeIn();
      } else {
        var im = new Image();
        im.onload = function () { heroBgLoaded[url] = 1; fadeIn(); };
        im.onerror = fadeIn;
        im.src = url;
      }
    }
    /* 文案：先淡出（240ms），再换内容淡入。
       用 token 防止快速连切时旧定时器覆盖新内容 */
    var content = hero.querySelector('.hero-content');
    if (content) {
      var token = ++heroSwapToken;
      var focusedNow = Focus.current();
      var focusInside = !!(focusedNow && content.contains(focusedNow));
      content.classList.add('is-leaving');
      setTimeout(function () {
        if (token !== heroSwapToken || !content.parentNode) return;
        content.innerHTML = heroContentHTML(s);
        content.classList.remove('is-leaving');
        /* 换内容会销毁原按钮，光标如果正停在里面要重新落位，否则会「消失」 */
        if (focusInside && Focus.current() === focusedNow) {
          Focus.refresh('.hero-actions .btn-play');
        }
      }, 240);
    }
    var bars = hero.querySelector('.hero-bars');
    if (bars) bars.innerHTML = heroBarsHTML();
    /* 磨砂墙跟着轮播走：换片时把新剧照的缩图淡进来（setWall 负责交叉淡入） */
    var wall = document.getElementById('home-wall');
    var wallSrc = heroWallSrc();
    if (wall && wallSrc && wallSrc !== heroWallKey) {
      heroWallKey = wallSrc;
      setWall(wall, wallSrc);
    }
  }

  /* ------------------------------------------------------------------
     磨砂墙优化：不再用 CSS filter:blur(46px)
     原来那块表面是 2380×4218 物理像素，每帧都要重新做 46px 高斯模糊，
     极米实测只有 29fps。改成先用 canvas 把底图缩成小图再放大，
     浏览器双线性插值天然就是模糊效果，几乎零开销（实测 87fps）。
     饱和度和亮度直接烘进小图，省掉整屏 filter。

     2026-10-28 二次修正：上一版缩到 24×14，放大 80 倍以后底图彻底没有结构，
     顶上那层玻璃（顶栏/胶囊的 backdrop-filter）就等于贴在一块纯色板上，
     看不出玻璃效果。现在改成 320×180 一档降采样，再叠 CSS 6px 的模糊：
     放大倍数降到 6 倍，色块只有几像素，模糊后是「看得出来是张海报的雾」，
     而不是一片色带。canvas 里只烘饱和度和亮度，模糊交给 CSS 合成层
     （只光栅化一次，不进每帧预算）。
     注意不要用 ctx.filter 的 blur：canvas 边缘会往外取到透明像素，
     整面墙会出现一圈暗边。
     ------------------------------------------------------------------ */
  var wallThumbCache = {};
  /* 上一次墙底图用的特效档位：切档时用来判断要不要重做底图 */
  var wallTier = '';
  function wallThumb(src, cb, soft) {
    if (!src) return cb('');
    /* 缓存键带上特效档位：完整特效要「清晰底图 + CSS 模糊」，
       均衡/兼容要「烘焙模糊图」，两种图不能共用一份缓存，
       否则切档之后墙会停在上一档的质感。soft 是更重的一档雾面
       （详情页用），也要单独缓存，不然和首页的底图互相顶掉。 */
    var tier = fxLevel();
    var cacheKey = src + '|' + tier + (soft ? '|soft' : '');
    if (wallThumbCache[cacheKey]) return cb(wallThumbCache[cacheKey]);
    var img = new Image();
    img.onload = function () {
      var out = src;
      try {
        /* 2026-10-29 三版：640×360 —— 显示放大倍数从 6× 降到 3×，
           真机上看不到像素结构（上一版 320 宽被用户反馈「锯齿很高」）。
           降采样到 80 宽保证雾面强度，再 80→240→480→640 三段插值回升，
           每段都是双线性，放大路径平滑无锯齿。体积 ~30KB，一次性成本。 */
        /* 2026-10-30：完整特效的墙改成 1280 宽。原来三档都用 640，
           完整特效是「640 缩图 + CSS blur(6px)」直接放大到 1920 显示，
           放大 3 倍再模糊，块状结构还是看得出来 —— 用户反馈下滑后
           「能看到底图的马赛克」。1280 只有 1.5 倍，模糊后是连续的雾。
           中/低档仍是 640 的烘焙糊图（它们的观感是「一片色雾」，不需要细节）。 */
        var hiRes = tier === 'high';
        var w = hiRes ? 1280 : 640;
        var h = Math.max(hiRes ? 720 : 360, Math.round(w * img.naturalHeight / img.naturalWidth));
        var cv = document.createElement('canvas');
        cv.width = w;
        cv.height = h;
        var ctx = cv.getContext('2d');
        if ('filter' in ctx) ctx.filter = 'saturate(1.35) brightness(.94)';
        ctx.drawImage(img, 0, 0, w, h);
        if (tier === 'high') {
          /* 完整特效（2026-10-30）：不烘焙，只做 640 宽缩图 + 轻微调色，
             模糊交给 CSS 的 blur(6px) —— 这样磨砂里还能看出剧照的轮廓、
             光线方向和色彩层次，是设计稿那种「隔着毛玻璃」的质感。
             如果这里也走下面的降采样烘焙、再叠 CSS 模糊，就是「糊上糊」：
             640 的图内部被压到 72 宽再放回来，结构早就没了，
             再 blur 一次只剩一团均匀的色块 —— 那正是旧版「完整特效」的问题。 */
          out = cv.toDataURL('image/jpeg', .92);
        } else {
          /* 中间刀：首页 72 宽；详情页要「隔着毛玻璃」的雾面感，
             压到 32 宽（72→48→32 逐档试下来的位置：海报只剩明暗和光晕，
             再小就退化成纯色块了） */
          var sw = soft ? 32 : 72;
          var sh = Math.max(8, Math.round(sw * h / w));
          var s1 = document.createElement('canvas');
          s1.width = sw;
          s1.height = sh;
          var x1 = s1.getContext('2d');
          x1.imageSmoothingEnabled = true;
          x1.drawImage(cv, 0, 0, sw, sh);
          /* 三段回升：80→240→480→640，倍数控制在 3× 以内，插值才平滑 */
          var stepW = sw, stepH = sh, cur = s1;
          while (stepW < w) {
            stepW = Math.min(w, stepW * 3);
            stepH = Math.round(stepW * h / w);
            var nx = document.createElement('canvas');
            nx.width = stepW;
            nx.height = stepH;
            var nx2 = nx.getContext('2d');
            nx2.imageSmoothingEnabled = true;
            nx2.drawImage(cur, 0, 0, stepW, stepH);
            cur = nx;
          }
          ctx.filter = 'none';
          ctx.imageSmoothingEnabled = true;
          ctx.clearRect(0, 0, w, h);
          ctx.drawImage(cur, 0, 0, w, h);
          /* 不能 JPEG：平坦渐变上 JPEG 4:2:0 会出彩色斑块（用户说的「严重杂色」）。
             但也别死守 PNG：这张 640×360 纯渐变 PNG 要 330~380KB base64，
             每次打开详情页都塞进 inline style（实测详情页打开 191ms 里
             Focus.refresh 占 149ms，大头就是解析这 380KB 属性），内存也白白占着。
             Chromium 62 支持 WebP 编码：同图 q=.92 只有 ~12KB，平坦渐变无 JPEG 色块，
             体积缩 30 倍、观感一致；不支持 WebP 的老内核再退回 PNG。 */
          var webp = '';
          try { webp = cv.toDataURL('image/webp', 0.92); } catch (e2) { webp = ''; }
          out = (webp && webp.indexOf('data:image/webp') === 0) ? webp : cv.toDataURL('image/png');
        }
      } catch (e) { /* 跨域或老内核拿不到画布就退回原图 */ }
      wallThumbCache[cacheKey] = out;
      cb(out);
    };
    img.onerror = function () { cb(''); };
    img.src = src;
  }

  /* ------------------------------------------------------------------
     取色假背景（2026-10-29）：从剧照缩图里提取 3 个主色，
     生成音乐页同款的「径向色晕 + 深色底」背景 —— 低档不用图片。
     画布 tainted（跨域）时退回默认色板（音乐页那三色）。
     ------------------------------------------------------------------ */
  var wallColorCache = {};
  var WALL_FALLBACK = ['96,132,255', '255,108,166', '110,240,224'];

  /* RGB↔HSL：取出的主色要做饱和度/亮度归一（见 wallColors 内注释） */
  function rgb2hsl(r, g, b) {
    r /= 255; g /= 255; b /= 255;
    var mx = Math.max(r, g, b), mn = Math.min(r, g, b), h = 0, s = 0, l = (mx + mn) / 2;
    if (mx !== mn) {
      var d = mx - mn;
      s = l > .5 ? d / (2 - mx - mn) : d / (mx + mn);
      if (mx === r) h = ((g - b) / d + (g < b ? 6 : 0));
      else if (mx === g) h = (b - r) / d + 2;
      else h = (r - g) / d + 4;
      h *= 60;
    }
    return { h: h, s: s, l: l };
  }
  function hsl2rgb(h, s, l) {
    var c = (1 - Math.abs(2 * l - 1)) * s, x = c * (1 - Math.abs((h / 60) % 2 - 1)), m = l - c / 2, r, g, b;
    if (h < 60) { r = c; g = x; b = 0; }
    else if (h < 120) { r = x; g = c; b = 0; }
    else if (h < 180) { r = 0; g = c; b = x; }
    else if (h < 240) { r = 0; g = x; b = c; }
    else if (h < 300) { r = x; g = 0; b = c; }
    else { r = c; g = 0; b = x; }
    return [Math.round((r + m) * 255), Math.round((g + m) * 255), Math.round((b + m) * 255)];
  }

  function wallColors(src, cb) {
    if (!src) return cb(WALL_FALLBACK);
    if (wallColorCache[src]) return cb(wallColorCache[src]);
    var img = new Image();
    img.onload = function () {
      var cols = null;
      try {
        var w = 32, h = 18;
        var cv = document.createElement('canvas');
        cv.width = w; cv.height = h;
        var ctx = cv.getContext('2d');
        ctx.drawImage(img, 0, 0, w, h);
        var data = ctx.getImageData(0, 0, w, h).data;
        /* 5bit/通道 分桶统计，按出现次数排 */
        var buckets = {};
        for (var i = 0; i < data.length; i += 4) {
          if (data[i + 3] < 128) continue;
          var r = data[i], g = data[i + 1], b = data[i + 2];
          /* 太暗的像素（阴影）和太灰的（低饱和）不配当主色 */
          var mx = Math.max(r, g, b), mn = Math.min(r, g, b);
          if (mx < 40) continue;
          if (mx - mn < 28) continue;
          var key = ((r >> 5) << 6) | ((g >> 5) << 3) | (b >> 5);
          var e = buckets[key] || (buckets[key] = { n: 0, r: 0, g: 0, b: 0 });
          e.n++; e.r += r; e.g += g; e.b += b;
        }
        var list = [];
        for (var k in buckets) {
          var t = buckets[k];
          list.push({ r: Math.round(t.r / t.n), g: Math.round(t.g / t.n), b: Math.round(t.b / t.n), n: t.n });
        }
        list.sort(function (x, y) { return y.n - x.n; });
        var picked = [];
        for (var j = 0; j < list.length && picked.length < 3; j++) {
          var c = list[j], ok = true;
          for (var m = 0; m < picked.length; m++) {
            var p = picked[m];
            var d = (c.r - p.r) * (c.r - p.r) + (c.g - p.g) * (c.g - p.g) + (c.b - p.b) * (c.b - p.b);
            if (d < 3600) { ok = false; break; }   /* 欧氏距离 < 60 视为同色 */
          }
          if (ok) picked.push(c);
        }
        /* 主色 HSL 归一：红色实验证明墙的渲染没问题，「黑」全是颜色本身太暗
           （rgb(17,45,136) 这种 l≈30% 的暗海军蓝，半透明叠深底肉眼看就是黑）。
           亮度统一提进 48~62%、饱和 50~80% —— 这是「色晕看得见」的下限 */
        cols = picked.map(function (c) {
          var hsl = rgb2hsl(c.r, c.g, c.b);
          if (hsl.s < .14) return null;   /* 近灰像素堆出来的桶，不配当主色 */
          var s = Math.min(Math.max(hsl.s, .50), .80);
          var l = Math.min(Math.max(hsl.l, .48), .62);
          var rgb = hsl2rgb(hsl.h, s, l);
          return rgb[0] + ',' + rgb[1] + ',' + rgb[2];
        }).filter(function (x) { return !!x; });
      } catch (e) { cols = null; /* 画布 tainted：跨域图拿不到像素 */ }
      if (!cols || cols.length < 3) {
        cols = (cols || []).concat(WALL_FALLBACK).slice(0, 3);
      }
      wallColorCache[src] = cols;
      cb(cols);
    };
    img.onerror = function () { cb(WALL_FALLBACK); };
    img.src = src;
  }

  function wallGradient(cols) {
    var c0 = cols[0], c1 = cols[1] || cols[0], c2 = cols[2] || cols[0];
    /* 三团色晕盖住画面中部；alpha 给足 —— 红色实验证明墙渲染无遮挡，
       之前发黑全是颜色本身太暗，不是被盖住 */
    return 'radial-gradient(75% 65% at 16% 6%, rgba(' + c0 + ',.90), rgba(' + c0 + ',0) 74%),' +
           'radial-gradient(70% 60% at 86% 90%, rgba(' + c1 + ',.78), rgba(' + c1 + ',0) 74%),' +
           'radial-gradient(60% 52% at 55% 46%, rgba(' + c2 + ',.60), rgba(' + c2 + ',0) 76%),' +
           'linear-gradient(160deg, #0d1017 0%, #10141d 50%, #0a0c11 100%)';
  }

  /* 低档（兼容模式）首页背景：把原 `.home-wall` 的色晕 + 22% 压暗直接画到
     #stage 的背景上，隐藏那面 fixed 整屏墙。真机 CDP 实测 fixed 墙会让首页
     多拆出 20+ 个合成层（33 层 / 14.9 屏面积），搬走后只剩 12 层 / 5.8 屏；
     #stage 与原来 fixed 墙同为 1280×720 视口尺寸，渐变与压暗逐像素对应。 */
  var stageWallCols = null;
  var LOW_WALL_SCRIM = 'linear-gradient(rgba(7,7,10,.22),rgba(7,7,10,.22))';
  function paintStageWall(cols) {
    var stage = document.getElementById('stage');
    if (!stage) return;
    if (fxLevel() === 'low' && S.route === 'home' && homeWallOn()) {
      stage.style.backgroundColor = '#101014';
      stage.style.backgroundImage = cols ? (LOW_WALL_SCRIM + ', ' + wallGradient(cols)) : '';
    } else {
      stage.style.backgroundColor = '';
      stage.style.backgroundImage = '';
    }
  }

  /* 音乐页的「透视主页」底图（2026-10-30）：直接复用首页那张磨砂墙图。
     只在拿到 data URL 时才写进 CSS 变量 —— 跨域退回原图时 thumb === src，
     那是个很长的远程地址，塞进变量等于让音乐页再下载一次；
     拿不到就清掉，音乐页回落自己的光晕渐变。 */
  function setMusicBackdrop(thumb) {
    try {
      var r = document.documentElement;
      if (thumb && thumb.indexOf('data:') === 0) {
        r.style.setProperty('--mz-backdrop', "url('" + thumb + "')");
      } else {
        r.style.removeProperty('--mz-backdrop');
      }
    } catch (e) { /* ignore */ }
  }

  /* 当前轮播剧照的 3 个主色，写成 CSS 变量 --tint-1/2/3（值形如 "112,146,255"）。
     用途：浮层背后那层「色晕」——搜索 / 详情 / 源配置的玻璃如果只透出压暗的
     黑幕，看着就是一整块死黑；把这三个色晕垫在玻璃后面，玻璃才有东西可透，
     跟音乐页是同一套语言（那边是直接铺墙图，这里用取色，省一层大位图）。
     只在完整特效档被 fx.css 用上，中/低档不拼这些渐变，没有额外成本。 */
  function setTints(cols, node) {
    try {
      var r = node || document.documentElement;
      var list = cols && cols.length ? cols : WALL_FALLBACK;
      for (var i = 0; i < 3; i++) {
        var c = list[i] || list[0];
        if (c) r.style.setProperty('--tint-' + (i + 1), c);
      }
    } catch (e) { /* ignore */ }
  }

  /* 这台机器到底有没有 backdrop-filter（极米投影仪 Chrome 62 实测为 false）。
     探测结果挂在 body.no-backdrop 上，只用一处：fx.css 2.13 那层
     「淡深色 + 发丝边」的兜底玻璃。 */
  function backdropOK() {
    var s = window.CSS && CSS.supports;
    if (!s) return false;
    try {
      return CSS.supports('backdrop-filter', 'blur(2px)') ||
        CSS.supports('-webkit-backdrop-filter', 'blur(2px)');
    } catch (e) { return false; }
  }

  function setWall(wall, src) {
    if (!wall || !src) return;
    /* 浮层（设置 / 源配置 / 搜索）的背景要复用「当前这面墙」：
       把原图地址挂到 :root，fx.css 里 .overlay::before 用 var(--wall-src)
       铺满 + 同一档模糊。用原图地址而不是 canvas 缩图 —— 跨域拿不到缩图
       的机器（真机多数如此）也能用；拿不到这个变量时那层是空的，
       浮层自动退回原来的黑幕 + 色晕。 */
    try { document.documentElement.style.setProperty('--wall-src', "url('" + src + "')"); } catch (e0) { /* ignore */ }
    var a = wall.querySelector('.wall-a');
    var b = wall.querySelector('.wall-b');
    /* 低档（兼容模式）首页只看 #stage 上的取色色晕，.home-wall 整块 display:none。
       以前这里还会跑 canvas 降采样→三段插值→640×360 PNG→330KB base64，写进
       隐藏的 .wall-layer 和 --mz-backdrop，每次轮播换片还要再来一遍 —— 全是白干的，
       还把 DOM / 内存撑大。低档只算 3 个主色更新色晕，跳过缩图生成。 */
    if (fxLevel() === 'low') {
      try { document.documentElement.style.removeProperty('--mz-backdrop'); } catch (e0) {}
      wallColors(src, function (cols) {
        setTints(cols);
        stageWallCols = cols;
        paintStageWall(cols);
      });
      return;
    }
    if (!a || !b) {
      /* 兜底：老的单层结构 */
      wall.style.backgroundImage = "url('" + src + "')";
      wallColors(src, function (cols) {
        setTints(cols);
        stageWallCols = cols;
        paintStageWall(cols);
      });
      wallThumb(src, function (thumb) {
        if (!thumb || thumb === src) return;
        wall.style.backgroundImage = "url('" + thumb + "')";
        wall.classList.add('is-thumb');
        setMusicBackdrop(thumb);
      });
      return;
    }
    if (a.getAttribute('data-src') === src || b.getAttribute('data-src') === src) return;
    var curName = wallLayerCur;
    var nextName = curName === 'a' ? 'b' : 'a';
    var next = nextName === 'a' ? a : b;
    var prev = curName === 'a' ? a : b;
    var token = ++wallSwapToken;
    wallThumb(src, function (thumb) {
      if (!thumb || token !== wallSwapToken) return;
      next.style.backgroundImage = "url('" + thumb + "')";
      next.setAttribute('data-src', src);
      /* 音乐页「透视」跟着首页墙走：换片音乐页底色也换 */
      setMusicBackdrop(thumb);
      /* 缩图没拿到（跨域画布）时退回原图，交给 .is-raw 的整层模糊 */
      if (thumb === src) next.classList.add('is-raw'); else next.classList.remove('is-raw');
      next.classList.add('is-on');
      prev.classList.remove('is-on');
      wallLayerCur = nextName;
      /* 取色假背景：挂在墙容器上。中/高档由 CSS 剥掉容器背景、用图片层；
         低档隐藏图片层、只显示这组色晕（见 fx.css 低档注释）。 */
      wallColors(src, function (cols) {
        if (token !== wallSwapToken) return;
        wall.style.backgroundImage = wallGradient(cols);
        setTints(cols);
        stageWallCols = cols;
        paintStageWall(cols);
      });
      /* 淡出结束就把旧层清空：.is-raw 那层是整屏 46px 模糊，别让它一直占着 */
      setTimeout(function () {
        if (token !== wallSwapToken) return;
        prev.style.backgroundImage = '';
        prev.removeAttribute('data-src');
        prev.classList.remove('is-raw');
      }, 820);
    });
  }

  /** 通用版：把任意节点的背景换成缩图（详情页磨砂底也走这条路） */
  function thumbBg(node, src, soft) {
    if (!node || !src) return;
    /* 兼容模式没有 CSS 模糊兜底：先铺原图会闪一下清晰海报，
       所以低档直接等烘焙糊图，中途宁可黑着 */
    if (fxLevel() !== 'low') node.style.backgroundImage = "url('" + src + "')";
    wallThumb(src, function (thumb) {
      if (!thumb || !node.parentNode) return;
      node.style.backgroundImage = "url('" + thumb + "')";
      node.classList.add('is-thumb');
    }, soft);
  }

  /**
   * 详情页背景：原来直接拿竖版海报铺满全屏 + saturate，放大 6 倍以后
   * 锯齿、颗粒全糊在脸上，很脏。现在和首页一样先缩到 96px 宽的缩图
   * 再放大，浏览器双线性插值天然就是「磨砂半透玻璃」，看不出锯齿。
   */
  function frostDetailBg() {
    var it = S.detail.item || {};
    var node = document.querySelector('#overlay-detail .detail-bg');
    if (!node || !it.pic) return;
    thumbBg(node, it.pic, true);
    /* 详情页的色晕取这部片自己的海报 —— 用首页那三色的话，
       玻璃后面透出来的颜色跟画面完全不搭（看着像串台）。
       变量写在 overlay 自己身上而不是 :root：关掉详情页就自动失效，
       不会把首页/搜索页的色晕一起改掉。 */
    var ov = document.getElementById('overlay-detail');
    wallColors(it.pic, function (cols) { if (ov) setTints(cols, ov); });
  }

  function heroGo(i) {
    var slides = heroSlides();
    if (!slides.length) return;
    S.heroIndex = ((i % slides.length) + slides.length) % slides.length;
    /* 手动换片说明人就等着看下一张，别让兼容模式的暂停状态把新进度条一起冻住 */
    heroRelease();
    renderHero();
    restartHeroTimer();
  }

  function restartHeroTimer() {
    clearTimeout(S.heroTimer);
    /* 没有首页就没有轮播：空转的定时器只会让低配机器做无用的取图和重排 */
    if (!homeWallOn()) return;
    S.heroTimer = setTimeout(function () {
      /* 不在首页时轮播不转：否则人在放映厅/音乐页，后台还在换首页剧照、
         跑取色 canvas，既抢 CPU 又把首页布局/图片缓存搅热（真机切页耗时抖动的主因之一） */
      if (S.stack.length || S.overlay || S.route !== 'home') { restartHeroTimer(); return; }
      /* 正在用遥控翻页、或者海报墙已经滚下去看不到剧照了：这一轮跳过，
         过 10 秒再看一次。轮播是「没人动的时候自己转」的点缀，
         不该跟用户的操作抢渲染（实测抢起来时海报墙只有 25~30fps）。 */
      var scrolled = el.screens && el.screens.scrollTop > 200;
      var idleMs = fxLevel() === 'low' ? HERO_IDLE_LOW : HERO_IDLE;
      if (scrolled || Date.now() - heroLastInput < idleMs) { restartHeroTimer(); return; }
      heroRelease();
      heroGo(heroIndex() + 1);
    }, HERO_MS);
  }

  /* 海报墙（首页）开关翻转后重建：顶栏导航项、首页整页内容都要跟着变。
     关闭时首页直接换成空内容（剧照墙 / 海报行当场卸载），开启时重新生成。 */
  function rebuildHomeWall() {
    try { el.topbar.innerHTML = topbarHTML(); } catch (e) { /* 顶栏还没初始化时忽略 */ }
    var sec = document.getElementById('screen-home');
    if (sec) sec.innerHTML = homeHTML();
    var w = document.getElementById('home-wall');
    if (w && heroWallKey) setWall(w, heroWallKey);
    if (homeWallOn()) restartHeroTimer();
    else clearTimeout(S.heroTimer);
  }

  /** 带片名去搜索页搜一次（openSearch 会清空 query，所以必须开完再写） */
  function searchByTitle(title) {
    var name = String(title || '').replace(/^\s+|\s+$/g, '');
    if (!name) return;
    openSearch();
    S.search.query = name;
    S.search.done = false;
    S.search.kbHidden = true;
    updateSearchQuery();
    setTimeout(function () { runSearch({ focusFirst: false }); }, 60);
  }

  /** 轮播里的「播放」：直接在搜索里搜这部片的名字，展示搜索结果 */
  function heroPlay() {
    var s = heroSlides()[heroIndex()] || {};
    if (!s.title) { openSources('sites'); return; }
    searchByTitle(s.title);
  }

  /** 海报下方的信息块：片名 + 「年份 · 状态 · 来源」
   *  放映厅和搜索结果都用这个（豆瓣条目没有年份，就用评分/新片补位，别让第二行空着） */
  function posterMetaHTML(item) {
    var bits = [];
    if (item.year) bits.push(String(item.year));
    if (item.rating) bits.push(item.rating + ' 分');
    else if (item.remarks) bits.push(String(item.remarks).slice(0, 6));
    var src = item.siteName || (item.source === 'douban' ? '豆瓣' : '');
    if (src) bits.push(src);
    return '<div class="poster-meta">' +
      '<strong class="poster-name">' + esc(item.title || '') + '</strong>' +
      (bits.length ? '<span class="poster-line">' + esc(bits.join(' · ')) + '</span>' : '') +
    '</div>';
  }

  function cardHTML(item, index, opts) {
    opts = opts || {};
    var title = item.title || '';
    var titleCls = 'poster-title' + (title.length > 6 ? ' is-long' : '');
    var badge = item.remarks
      ? '<span class="poster-badge">' + esc(String(item.remarks).slice(0, 8)) + '</span>'
      : '';
    var art = (opts.face && item.railPic) ? "url('" + item.railPic + "')" : posterBg(item);
    /* 豆瓣图床不带 Referer 必回 418：别让 WebView 白发这个注定失败的请求，
       先摆占位图，等原生带 Referer 把字节抓回来再换（见 lazyApply）。
       放映厅 180 张里有近百张是豆瓣的，等于省掉近百次必失败的请求。 */
    if (item.source === 'douban' && item.picRef && /^url\('https?:/.test(art)) art = posterArt(item);
    /* 背景图先只写在 data-bg 上，等卡片滚到视口附近再由 syncBgs 真正挂上去。
       Chrome 对「有 background-image 的元素」不管在不在屏幕里都会发请求 + 解码，
       放映厅一次 180 张就是 180 份，进页面那一秒全在跟首帧抢 GPU。
       没有图源的卡也一起走这条路（占位 SVG 同样要栅格化，屏幕外没必要画）。 */
    var artAttr = ' data-bg="' + esc(art) + '"';
    var foot = '';

    if (opts.rank) {
      foot = '<div class="poster-foot">' +
        '<span class="poster-idx">' + (index + 1) + '</span>' +
        '<span class="poster-info">' +
          '<strong>' + esc(title) + '</strong>' +
          '<span>' + esc([item.year, item.type || item.genre].filter(Boolean).join(' · ')) + '</span>' +
        '</span>' +
      '</div>';
    }

    /* below：片名放到海报底下（放映厅 / 搜索结果），不叠在图上 */
    var onArt = opts.below ? '' : '<span class="' + titleCls + '">' + esc(title) + '</span>';
    var meta = opts.below ? posterMetaHTML(item) : '';

    return '<div class="poster-item">' +
      '<button class="poster-card' + (opts.face ? ' is-face' : '') + (opts.below ? ' is-below' : '') + '" data-focusable ' +
        'data-action="open-detail" data-id="' + esc(item.id) + '" aria-label="' + esc(title) + '">' +
        '<span class="poster-art"' + artAttr + '></span>' +
        '<span class="poster-shade"></span>' + badge + onArt +
      '</button>' + meta + foot +
    '</div>';
  }

  function railHTML(row) {
    return '<section class="rail">' +
      '<h2 class="rail-title">' + esc(row.title) + '</h2>' +
      '<div class="rail-track">' +
        row.items.map(function (item, i) { return cardHTML(item, i, { rank: true }); }).join('') +
      '</div>' +
    '</section>';
  }

  /* 磨砂墙用的底图：跟随轮播当前那一张（以前固定取第一张，所以墙永远是同一团色）。
     换图不再是重设整屏模糊表面：底图早已缩成 24×14 的小图，两层只过渡 opacity，
     单帧开销可以忽略，见 setWall 与 fx.css 里 .wall-layer 的说明。 */
  function heroWallSrc() {
    var slides = heroSlides();
    var s = slides[heroIndex()] || slides[0];
    return (s && s.backdrop) || '';
  }
  var heroWallKey = '';
  /* 磨砂墙是两层（.wall-a / .wall-b）交叉淡入：background-image 没法做过渡，
     所以把新图放到隐藏的那层、只过渡 opacity。wallLayerCur 记着哪层是当前层 */
  var wallLayerCur = 'a';
  var wallSwapToken = 0;

  function homeHTML() {
    /* 海报墙关闭：首页整页不生成（剧照墙 / 轮播 / 海报行全都不建），
       这是低配机器最实在的省法 —— 省的是整屏的取色、解码和常驻内存 */
    if (!homeWallOn()) return '';
    var wallSrc = heroWallSrc();
    heroWallKey = wallSrc;
    wallLayerCur = 'a';
    /* 第一帧先把原图铺在 A 层（.is-raw 自带模糊），setWall 拿到缩图后淡到 B 层，
       这样开机不会出现「先黑一下再有墙」的闪白 */
    var wall = wallSrc ? ' style="background-image:url(\'' + wallSrc + '\')"' : '';
    return '<div class="home-wall" id="home-wall">' +
        '<div class="wall-layer wall-a is-on is-raw"' + wall + '></div>' +
        '<div class="wall-layer wall-b"></div>' +
      '</div>' +
      heroHTML() +
      '<div class="rows">' + sourceRailHTML() + '</div>';
  }
  /* ============================ 渲染：放映厅 ============================ */

  /* 放映厅顶部的分类卡片。源仓库给了分类就用源的；
     没给（量子资源这类只有首屏的站）就退回豆瓣四个榜单，保证永远有卡片可点。 */
  var HALL_DB_CATS = [
    { id: 'db-movie', name: '电影', db: 'movie', colors: ['#ff7a5c', '#3a1414'] },
    { id: 'db-tv', name: '剧集', db: 'tv', colors: ['#48c6ff', '#0e2438'] },
    { id: 'db-show', name: '综艺', db: 'show', colors: ['#ffcc4d', '#3a2a0e'] },
    { id: 'db-anime', name: '动漫', db: 'anime', colors: ['#a97bff', '#241038'] }
  ];
  /* 源仓库分类没有配色的，按这个顺序轮着上色 */
  var HALL_CAT_COLORS = [
    ['#5a6bff', '#141a3a'], ['#ff7a5c', '#3a1414'], ['#48c6ff', '#0e2438'],
    ['#ffcc4d', '#3a2a0e'], ['#a97bff', '#241038'], ['#43d6a0', '#0c2c22']
  ];

  /** 分类卡片：豆瓣四榜永远排在最前面（整面墙就是豆瓣热搜聚合，
   *  按这四个大类筛最直观），源仓库自己的分类接在后面当补充。
   *  同名的不重复上卡（源里也常有「电影」「电视剧」这种分类）。 */
  function hallCats() {
    var out = [{ id: '', name: '全部', colors: ['#8f9bb3', '#171a22'] }];
    var used = { '全部': 1 };
    HALL_DB_CATS.forEach(function (c) {
      used[c.name] = 1;
      out.push({ id: c.id, name: c.name, db: c.db, colors: c.colors });
    });
    (S.source.cats || []).forEach(function (c, i) {
      if (!c || !c.name || used[c.name]) return;
      used[c.name] = 1;
      out.push({
        id: c.id, name: c.name,
        colors: c.colors || HALL_CAT_COLORS[i % HALL_CAT_COLORS.length]
      });
    });
    return out;
  }

  function hallDoubanRow(kind) {
    var rows = S.douban.rows || [];
    for (var i = 0; i < rows.length; i++) {
      if (rows[i].id === kind) return rows[i];
    }
    return null;
  }

  /** 放映厅首屏：把「豆瓣热搜全部封面」和源仓库首屏内容聚合成一整面海报墙 */
  function hallAggregate() {
    var seen = {};
    var out = [];
    function push(list) {
      (list || []).forEach(function (it) {
        if (!it || !it.title) return;
        var k = String(it.title) + '|' + String(it.year || '');
        if (seen[k]) return;
        seen[k] = 1;
        out.push(it);
      });
    }
    /* 豆瓣热搜四个分类（电影 / 电视剧 / 综艺 / 动漫）全量铺开 */
    (S.douban.rows || []).forEach(function (r) { push(r.items); });
    /* 源仓库首屏内容补在后面，保证点开都有真实片源 */
    push(S.source.homeItems);
    push(curatedItems());
    return out;
  }

  function hallList() {
    var id = S.source.clsId || '';
    if (!id) return hallAggregate();
    /* 豆瓣分类：本地过滤，不发请求 */
    if (id.indexOf('db-') === 0) {
      var row = hallDoubanRow(id.slice(3));
      return row ? row.items : [];
    }
    if (S.source.catItems && S.source.catItems.length) return S.source.catItems;
    return [];
  }

  /* 放映厅 = 一整面海报墙，没有标题、没有分类。
     进这一页就是「全屏海报」，一屏两行半，往下滚继续看。
     chunked=true 时只给「墙 + 空网格」，卡片留给 refreshHall 分块填
     （切页时一下拼两百张卡，光 innerHTML 解析就要卡一拍）。 */
  function hallHTML(chunked) {
    var items = hallList();
    var site = activeSite();
    var grid = items.length
      ? '<div class="hall-grid" id="hall-grid">' +
          (chunked ? '' : items.map(function (item, i) { return cardHTML(item, i, { below: true }); }).join('')) +
        '</div>'
      : '<div class="rl-empty">' +
          (S.source.catLoading ? '正在载入…' :
            (site ? '这个源暂时没有内容，换一个站点试试' : '还没有片源，先去「源仓库」选一个站点')) +
        '</div>';
    return '<div class="hall-wall" id="hall-wall"></div>' + grid;
  }

  /* ============================ 渲染：直播 ============================ */

  function liveSources() {
    var cfg = S.source.config;
    if (!cfg) return [];
    var out = [];
    /* 配置里直接写死的频道表（带 group 的那种），当成一个内置「源」 */
    var builtin = cfg.liveChannels || [];
    if (builtin.length) out.push({ key: '__config', name: '配置频道', channels: builtin });
    return out.concat(cfg.lives || []);
  }

  function liveActive() {
    var list = liveSources();
    if (!list.length) return null;
    for (var i = 0; i < list.length; i++) {
      if (list[i].key === S.live.key) return list[i];
    }
    return list[0];
  }

  function liveGroups() {
    var out = ['全部'];
    var seen = { '全部': 1 };
    (S.live.channels || []).forEach(function (c) {
      var g = c.group || '其他';
      if (!seen[g]) { seen[g] = 1; out.push(g); }
    });
    return out;
  }

  function liveFiltered() {
    var g = S.live.group || '全部';
    var all = S.live.channels || [];
    if (g === '全部') return all;
    return all.filter(function (c) { return (c.group || '其他') === g; });
  }

  function liveHTML() {
    var list = liveSources();
    var cur = liveActive();
    var groups = liveGroups();
    var items = liveFiltered();

    var srcChips = list.length > 1
      ? '<div class="live-src-row">' + list.map(function (l) {
          var on = cur && l.key === cur.key;
          return '<button class="chip' + (on ? ' is-current' : '') + '" data-focusable ' +
            'data-action="live-pick" data-key="' + esc(l.key) + '">' + esc(l.name) + '</button>';
        }).join('') + '</div>'
      : '';

    var groupChips = groups.length > 1
      ? '<div class="live-group-row">' + groups.map(function (g) {
          var on = g === (S.live.group || '全部');
          return '<button class="live-group' + (on ? ' is-current' : '') + '" data-focusable ' +
            'data-action="live-group" data-group="' + esc(g) + '">' + esc(g) + '</button>';
        }).join('') + '</div>'
      : '';

    var body;
    if (!list.length) {
      body = '<div class="rl-empty">当前配置没有直播源 · 先去「源仓库」载入一份带 lives 的配置</div>';
    } else if (S.live.loading) {
      body = '<div class="rl-empty">正在解析直播源…</div>';
    } else if (S.live.error) {
      body = '<div class="rl-empty">直播源解析失败：' + esc(S.live.error) + '</div>';
    } else if (!items.length) {
      body = '<div class="rl-empty">这个分组暂时没有频道</div>';
    } else {
      body = '<div class="live-grid" id="live-grid">' + items.map(function (c, i) {
        var hasLogo = !!c.logo;
        var logoStyle = hasLogo ? ' style="background-image:url(\'' + esc(c.logo) + '\')"' : '';
        return '<button class="live-ch' + (hasLogo ? ' has-logo' : '') + '" data-focusable ' +
          'data-action="live-ch" data-url="' + esc(c.url) + '" data-name="' + esc(c.name) + '">' +
          '<span class="live-logo"' + logoStyle + '>' +
            (hasLogo ? '' : esc(String(c.name || '?').slice(0, 2))) + '</span>' +
          '<span class="live-name">' + esc(c.name) + '</span>' +
          '<span class="live-grp">' + esc(c.group || '直播') + '</span>' +
        '</button>';
      }).join('') + '</div>';
    }

    return '<div class="hall-head live-head">' +
        '<div class="hall-title-wrap">' +
          '<h1 class="hall-title">直播</h1>' +
          '<p class="hall-sub">' + (cur ? esc(cur.name) + ' · ' : '') +
            (items.length ? items.length + ' 个频道' : '等待直播源') + '</p>' +
        '</div>' +
        '<div class="hall-tools">' +
          '<button class="chip" data-focusable data-action="live-reload">刷新</button>' +
          '<button class="chip" data-focusable data-action="open-sources" data-view="lives">直播源</button>' +
        '</div>' +
      '</div>' + srcChips + groupChips + body;
  }

  function refreshLive() {
    var scr = document.getElementById('screen-live');
    if (!scr) return;
    scr.innerHTML = liveHTML();
    if (S.route !== 'live') return;
    var cur = Focus.current();
    if (!cur || !document.contains(cur)) {
      var first = scr.querySelector('.live-grid .live-ch') ||
        scr.querySelector('.live-group') || scr.querySelector('.hall-tools .chip');
      if (first) Focus.focus(first);
    }
  }

  /** 同组同名的频道只留第一条（源里经常同一个台挂好几条线路，列表里会重复） */
  function dedupeChannels(list) {
    var seen = {};
    var out = [];
    (list || []).forEach(function (c) {
      if (!c || !c.url) return;
      var k = String(c.group || '') + '|' + String(c.name || '');
      if (seen[k]) return;
      seen[k] = 1;
      out.push(c);
    });
    return out;
  }

  /** 进入直播页 / 换源：解析一份直播源（m3u 与 TVBox 的 #genre# txt 都支持） */
  function loadLiveScreen(key) {
    var list = liveSources();
    if (!list.length) { refreshLive(); return; }
    var pick = null;
    for (var i = 0; i < list.length; i++) {
      if (key && list[i].key === key) pick = list[i];
    }
    if (!pick) {
      for (var j = 0; j < list.length; j++) {
        if (list[j].key === S.live.key) pick = list[j];
      }
    }
    if (!pick) pick = list[0];
    if (!key && S.live.key === pick.key && S.live.channels.length) { refreshLive(); return; }
    S.live.key = pick.key;
    S.live.error = '';
    S.live.group = '全部';
    /* 配置里写死的频道表不用解析，直接用 */
    if (pick.channels) {
      S.live.loading = false;
      S.live.channels = dedupeChannels(pick.channels);
      refreshLive();
      return;
    }
    S.live.loading = true;
    S.live.channels = [];
    refreshLive();
    var token = pick.key;
    API.loadLiveList(pick).then(function (channels) {
      if (S.live.key !== token) return;
      S.live.loading = false;
      S.live.channels = dedupeChannels(channels);
      refreshLive();
    }).catch(function (err) {
      if (S.live.key !== token) return;
      S.live.loading = false;
      S.live.channels = [];
      S.live.error = (err && err.message) || 'network';
      refreshLive();
    });
  }

  /* ============================ 直播 · 全屏播放 ============================ */

  /** 取某个直播源的频道表（有缓存就复用），返回 Promise */
  function ensureLiveChannels(key) {
    var list = liveSources();
    if (!list.length) return Promise.resolve([]);
    var pick = null;
    var idx = 0;
    for (var i = 0; i < list.length; i++) {
      if (key && list[i].key === key) { pick = list[i]; idx = i; }
    }
    if (!pick) {
      for (var j = 0; j < list.length; j++) {
        if (list[j].key === S.live.key) { pick = list[j]; idx = j; }
      }
    }
    if (!pick) { pick = list[0]; idx = 0; }
    S.live.key = pick.key;
    S.live.sourceIndex = idx;
    if (pick.channels) {
      S.live.channels = dedupeChannels(pick.channels);
      S.live.loadedKey = pick.key;
      return Promise.resolve(S.live.channels);
    }
    if (S.live.loadedKey === pick.key && S.live.channels.length) {
      return Promise.resolve(S.live.channels);
    }
    return API.loadLiveList(pick).then(function (channels) {
      var list2 = dedupeChannels(channels);
      S.live.channels = list2;
      S.live.loadedKey = pick.key;
      return list2;
    });
  }

  /** 把频道表 + 直播源表交给原生播放器的直播模式 */
  function p2pAdaptUrl(u) {
    if (!S.prefs.p2pOn) return u || '';
    try {
      var N = window.PossiNative;
      if (N && N.p2pAdaptUrl) return N.p2pAdaptUrl(u || '') || u || '';
    } catch (e) { }
    return u || '';
  }

  function playLive(channels, index) {
    if (!channels || !channels.length) { toast('这个直播源没有可用频道'); return; }
    var list = liveSources();
    var i = Math.max(0, Math.min(channels.length - 1, index || 0));
    var payload = {
      index: i,
      sourceIndex: S.live.sourceIndex || 0,
      channels: channels.map(function (c) {
        return { name: c.name || '', url: p2pAdaptUrl(c.url || ''), group: c.group || '', logo: c.logo || '' };
      }),
      sources: list.map(function (l) { return { key: l.key, name: l.name }; })
    };
    var N = window.PossiNative;
    if (N && typeof N.playLive === 'function') {
      try { N.playLive(JSON.stringify(payload)); return; } catch (err) { /* 落到下面兜底 */ }
    }
    /* 浏览器 / 老宿主没有直播模式：退回内置播放页 */
    var ch = channels[i];
    playUrlItem({ title: ch.name || '直播', url: ch.url, genre: '直播' });
  }

  /** 主页点「直播」：立即全屏播放（用上次的源和频道，没有就从第一个开始） */
  function startLive(opt) {
    opt = opt || {};
    if (!S.source.config) {
      toast('还没有载入源仓库，先去设置里连一个带直播源的配置');
      return;
    }
    if (!liveSources().length) {
      toast('当前配置没有直播源');
      return;
    }
    var key = opt.key || S.live.key;
    /* 已经解析过就直接起播，点下去零等待 */
    if (!opt.key && S.live.channels.length && S.live.loadedKey === (S.live.key || S.live.loadedKey)) {
      playLive(S.live.channels, opt.index || 0);
      return;
    }
    toast('正在加载直播源…');
    ensureLiveChannels(key).then(function (channels) {
      if (!channels.length) { toast('这个直播源没有解析到频道'); go('live'); refreshLive(); return; }
      playLive(channels, opt.index || 0);
    }).catch(function (err) {
      toast('直播源解析失败：' + ((err && err.message) || 'network'));
      go('live');
      refreshLive();
    });
  }

  /* 播放器里换了直播源 → 原生回调这里，用新源重新拉频道再起播 */
  window.__possiLiveSource = function (idx) {
    var list = liveSources();
    var pick = list[idx];
    if (!pick) return;
    S.live.channels = [];
    S.live.loadedKey = '';
    startLive({ key: pick.key });
  };

  /* ============================ 渲染：云盘 / 音乐 ============================ */

  function davReady() {
    return !!(S.prefs.davUrl && /^https?:\/\//i.test(S.prefs.davUrl));
  }

  function davCardHTML() {
    var ready = davReady();
    return '<div class="dav-card">' +
      '<div class="dav-head">' +
        '<span class="dav-ico">' + icon(ready ? 'cloud' : 'key') + '</span>' +
        '<div class="dav-main">' +
          '<div class="dav-name">WebDAV' + (ready ? '<span class="dav-pill">飞牛 NAS</span>' : '') + '</div>' +
          '<div class="dav-url">' + esc(ready ? S.prefs.davUrl : '尚未配置 WebDAV 地址') + '</div>' +
        '</div>' +
        '<div class="dav-actions">' +
          '<button class="chip-btn" data-focusable data-action="open-config" data-key="davUrl">地址</button>' +
          '<button class="chip-btn" data-focusable data-action="open-config" data-key="davUser">账号</button>' +
          '<button class="chip-btn" data-focusable data-action="open-config" data-key="davPass">密码</button>' +
          '<button class="chip-btn is-primary" data-focusable data-action="dav-refresh">' +
            (ready ? '连接 / 刷新' : '连接') + '</button>' +
        '</div>' +
      '</div>' +
      '<div class="dav-note">' +
        (ready
          ? '支持 MP4 / MKV / TS / HLS 直连播放，账号密码只保存在本机'
          : '填入地址后可浏览 NAS 目录，片源交给 Media3 硬解播放') +
      '</div>' +
    '</div>';
  }

  function davListHTML(kind) {
    if (!davReady()) return '';
    var st = kind === 'music' ? S.musicDav : S.dav;
    var rows = [];
    var list = st.entries || [];
    for (var i = 0; i < list.length; i++) {
      var en = list[i];
      if (!en.isDir && !(kind === 'music' ? AUDIO_EXT[en.ext] : VIDEO_EXT[en.ext])) continue;
      rows.push(en);
    }
    var content;
    if (st.loading) content = '<div class="rl-empty">' + icon('refresh') + '正在读取 WebDAV 目录…</div>';
    else if (st.error) content = '<div class="rl-empty dav-error">' + icon('info') + esc(st.error) + '</div>';
    else if (!rows.length) content = '<div class="rl-empty">' + icon('cloud') + '空文件夹 · 可返回上一级</div>';
    else {
      content = rows.map(function (en) {
        var sub = en.isDir
          ? '文件夹'
          : (fmtSize(en.size) + (en.ext ? ' · ' + en.ext.toUpperCase() : ''));
        return '<button class="dav-row" data-focusable data-action="dav-open" ' +
          'data-dir="' + (en.isDir ? '1' : '0') + '" data-kind="' + kind + '" ' +
          'data-name="' + esc(en.name) + '" data-url="' + esc(en.url) + '">' +
          '<span class="dr-ico">' + icon(en.isDir ? 'cloud' : (kind === 'music' ? 'music' : 'play')) + '</span>' +
          '<span class="dr-main">' +
            '<span class="dr-name">' + esc(en.name) + '</span>' +
            '<span class="dr-sub">' + sub + '</span>' +
          '</span>' +
          '<span class="dr-chev">' + (en.isDir ? icon('chevronRight') : icon('play')) + '</span>' +
        '</button>';
      }).join('');
    }
    return '<div class="dav-browser">' +
      '<div class="dav-crumbs">' +
        '<button class="chip-btn" data-focusable data-action="dav-up" data-kind="' + kind + '">' +
          icon('back') + '上一级</button>' +
        '<span class="dav-path">' + esc(st.path ? ('/' + st.path) : '/') + '</span>' +
        '<span class="dav-count">' + rows.length + ' 项</span>' +
      '</div>' +
      '<div class="dav-list" id="dav-list-' + kind + '">' + content + '</div>' +
    '</div>';
  }

  function driveHTML() {
    return '<div class="drive-wall" id="drive-wall"></div>' +
      '<h1 class="pad-title">云盘</h1>' +
      '<p class="pad-sub">WebDAV · 飞牛 NAS 私人片库，原码率直连硬解</p>' +
      davCardHTML() +
      davListHTML('video') +
      '<div class="drive-hint">' + icon('info') +
        ' 地址示例：<b>http://192.168.1.10:5005/</b>（飞牛 NAS 默认 WebDAV 端口 5005）；' +
        '建议使用局域网 HTTP 或带有效证书的 HTTPS。</div>';
  }

  /* 页面背景「磨砂剧照墙」的统一画法：云盘 / 音乐搜索页共用。
     墙铺的是当前首页轮播剧照的缩图（wallThumb 走缓存，重画整页后同一帧
     就能贴回去，不会闪）；兼容档没有 GPU 模糊，改成和首页下滑后一样的取色色晕。 */
  function paintWallLayer(id) {
    var wall = document.getElementById(id);
    if (!wall) return;
    var src = heroWallSrc();
    if (fxLevel() === 'low') {
      wall.classList.remove('is-thumb');
      wall.style.backgroundImage = '';
      if (src) {
        wallColors(src, function (cols) {
          var node = document.getElementById(id);
          if (node) node.style.backgroundImage = wallGradient(cols);
        });
      }
    } else if (src) {
      thumbBg(wall, src);
    }
  }
  function paintDriveWall() { paintWallLayer('drive-wall'); }
  function paintMusicWall() { paintWallLayer('mz-wall'); }

  /* ============================ 音乐（在线 + 云盘） ============================
     在线这一路完全走 window.PossiMusic：搜索 / 播放直链 / 封面 / 歌词四条接口，
     页面上只负责「摆」和「放」，不做任何接口细节。
     云盘那一路是原来就有的 WebDAV 音乐目录，保留下来，用一个 chip 切换。
     ========================================================================== */

  function PM() {
    return window.PossiMusic || { SOURCES: [], search: function () { return Promise.reject(new Error('音乐模块缺失')); } };
  }

  function musicSourceName(k) {
    var list = PM().SOURCES || [];
    for (var i = 0; i < list.length; i++) {
      if (list[i].k === k) return list[i].n;
    }
    /* 搜出来的歌可能来自酷我（SOURCES 里没有这个 key），别把 'kw' 直接甩到界面上 */
    var map = { kw: '酷我', kg: '酷狗', tx: 'QQ', wy: '网易云', mg: '咪咕' };
    return map[k] || k || '';
  }

  /**
   * 音源按钮上写什么。
   * 写的是「播放音源」——搜索源只有网易云一条路，写它等于告诉用户一句废话。
   * 例外：用 JOOX 找过歌（m.source === 'joox'）时如实写 JOOX，
   * 否则用户会以为还在搜网易云。
   */
  function musicSrcButtonName() {
    if (S.music.source === 'joox') return 'JOOX';
    var p = PM();
    if (!p.playSrcName) return '网易云';
    return p.playSrcName(p.playSrc());
  }

  /** 隐藏的 audio 元素，只建一次；事件都在这里挂好 */
  function musicAudio() {
    var m = S.music;
    if (m.audio) return m.audio;
    var a = document.createElement('audio');
    a.id = 'possi-audio';
    a.setAttribute('preload', 'auto');
    a.setAttribute('playsinline', '');
    a.style.display = 'none';
    document.body.appendChild(a);
    /* 暂停后 timeupdate 停发，播放态变化必须在这里推给歌词页，
       否则唱臂/唱片不会停（它们只在 paintLyricTick 里同步） */
    a.addEventListener('playing', function () { m.playing = true; paintMusicBar(); if (S.overlay === 'lyric') paintLyricTick(); });
    a.addEventListener('pause', function () { m.playing = false; paintMusicBar(); if (S.overlay === 'lyric') paintLyricTick(); lyricAutoCancel(); });
    a.addEventListener('timeupdate', onMusicTick);
    a.addEventListener('loadedmetadata', function () {
      if (a.duration && isFinite(a.duration)) { m.dur = a.duration; paintMusicBar(); }
    });
    /* 只有真的放到结尾才会进「常听」：中途切歌 / 换源失败都不会走到这里 */
    a.addEventListener('ended', function () { musicNoteComplete(); musicStep(1); });
    a.addEventListener('error', function () {
      m.playing = false;
      paintMusicBar();
      if (m.cur < 0) return;
      /* 直链拿到了却放不出来（格式不支持 / 流断了）也算这次尝试失败，
         交给换源逻辑接着试下一个音源。
         audioSeq 是「这次 src 属于第几次尝试」，对不上说明是旧 src 的迟到错误，忽略。 */
      if (m.audioSeq !== m.playSeq) return;
      musicFailAttempt();
    });
    m.audio = a;
    return a;
  }

  function onMusicTick() {
    var m = S.music;
    var a = m.audio;
    if (!a) return;
    m.t = a.currentTime || 0;
    /* 自动进歌词只在**真的放出声**之后计时：playing 事件在缓冲里也会先来，
       而失败换源时也会闪一下 playing；要求进度真的走过 1 秒最稳。 */
    if (m.playing && m.t >= 1) lyricAutoArm();
    if (a.duration && isFinite(a.duration)) m.dur = a.duration;
    paintMusicBar();
    if (S.overlay === 'lyric') paintLyricTick();
  }

  /** 只改字段、不重画整块 —— timeupdate 每 250ms 调一次，
      重画会重建按钮节点（焦点丢）+ 重绘封面（闪）。
      只在「之前是空的」或「换歌了」时才重建 innerHTML。 */
  function paintMusicBar() {
    var m = S.music;
    var bar = document.getElementById('music-bar');
    var mz = document.querySelector('#screen-music .mz');
    if (!bar) {
      /* 进页面时还没在播 → 没有 dock 空壳，只能整页重画这一次 */
      if (m.cur >= 0) refreshMusicScreen();
      return;
    }
    var it = m.cur >= 0 ? (m.queue[m.cur] || m.list[m.cur]) : null;
    if (!it) {
      bar.classList.add('is-hidden');
      bar.innerHTML = '';
      if (mz) mz.classList.remove('has-dock');
      return;
    }
    var wasHidden = bar.classList.contains('is-hidden');
    bar.classList.remove('is-hidden');
    syncDockNav();
    if (wasHidden || !bar.firstChild || bar.getAttribute('data-cur') !== String(m.cur)) {
      bar.innerHTML = musicDockInner(it);
      bar.setAttribute('data-cur', String(m.cur));
      if (mz) mz.classList.add('has-dock');
      syncMusicFade();
    }
    var cov = document.getElementById('mb-cover');
    if (cov) {
      if (m.cover) { cov.style.backgroundImage = 'url("' + m.cover + '")'; cov.classList.add('has-pic'); }
      else { cov.style.backgroundImage = ''; cov.classList.remove('has-pic'); }
    }
    var tEl = document.getElementById('mb-title');
    if (tEl) tEl.textContent = it.name;
    var aEl = document.getElementById('mb-artist');
    if (aEl) aEl.textContent = it.artist + (it.album ? (' · ' + it.album) : '');
    var timeEl = document.getElementById('mb-time');
    if (timeEl) timeEl.textContent = PM().fmt(m.t) + ' / ' + PM().fmt(m.dur || it.dur || 0);
    var fill = document.getElementById('mb-fill');
    if (fill) {
      var pct = (m.dur > 0) ? (m.t / m.dur) : 0;
      fill.style.width = Math.max(0, Math.min(100, pct * 100)).toFixed(2) + '%';
    }
    var tg = document.getElementById('mb-toggle');
    if (tg) tg.innerHTML = icon(m.playing ? 'pause' : 'play');
    /* 全屏歌词里的唱片跟着走：停了就别转，不然看着像还在放 */
    var disc = document.getElementById('lc2-disc');
    if (disc) disc.classList.toggle('is-paused', !m.playing);
  }

  /* ---------------- 在线搜索 ---------------- */

  /**
   * 搜歌。
   * @param kw   拿去搜的关键词（首字母已经翻成中文了）
   * @param alt  首字母猜错时的兜底串（一般就是用户原来敲的那串）
   * @param alts 一组候选（拼音索引给的）：第一个没结果就自动换下一个
   */
  function musicSearch(kw, alt, alts) {
    var m = S.music;
    kw = (kw || '').replace(/^\s+|\s+$/g, '');
    if (!kw) { toast('先输入歌名或歌手'); return; }
    /* 把还没试过的候选排成队，交给下面的空结果分支用 */
    var fallbacks = [];
    if (alts && alts.length) {
      for (var ai = 0; ai < alts.length; ai++) {
        if (alts[ai] && alts[ai] !== kw && fallbacks.indexOf(alts[ai]) < 0) fallbacks.push(alts[ai]);
      }
    }
    if (alt && alt !== kw && fallbacks.indexOf(alt) < 0) fallbacks.push(alt);
    m.q = kw;
    m.mode = 'online';
    m.loading = true;
    m.error = '';
    m.tab = 'song';
    m.list = [];
    m.queue = [];
    m.cur = -1;
    m.page = 0;
    m.more = true;
    m.loadingMore = false;
    m.menu = null;
    m.__paintedCur = -1;
    refreshMusicScreen();
    var src = m.source;
    PM().search(kw, src, 1, 30).then(function (list) {
      if (m.q !== kw || m.source !== src) return;
      /* 拼音展开出来的中文名一条都没搜到：按候选顺序再试，最后试用户原来敲的那串 ——
         比如他其实想搜歌手 zhoujielun，不该因为本地索引猜错就空手而归 */
      if (!list.length && fallbacks.length) {
        musicSearch(fallbacks.shift(), '', fallbacks);
        return;
      }
      /* 搜到的这一屏歌名收进学习库：下次打首字母就能直接预测出来 */
      learnTitles(list, 'music');
      m.loading = false;
      m.list = list;
      /* 搜索结果就是默认播放队列：点单曲从这里开始放，上下曲也在这个队列里走 */
      m.queue = list.slice();
      m.page = 1;
      /* 满 30 条才认为上游还有下一页。
         搜歌手时翻唱会被滤掉，这一屏可能不足 30 条 —— 但 rawLen（过滤前）
         满 30 就说明上游还有下一页，不能就此判定到底。
         ⚠ 空结果不写 m.error：「搜不到」和「网断了」是两种状态，
           文案和下一步动作都不一样，混在一起用户会去重启路由器。 */
      m.more = list.length >= 30 || (list.rawLen || 0) >= 30;
      /* 搜完落首行：键盘流里「打字 → OK 直接播」最省事，
         焦点留在搜索框等于逼用户再按一次 ↓ 才够得着结果。 */
      refreshMusicScreen(list.length
        ? '[data-action="music-row"][data-i="0"]'
        : '.mz-search');
      loadMusicCovers();
    }).catch(function (e) {
      if (m.q !== kw || m.source !== src) return;
      m.loading = false;
      m.error = (e && e.message) ? e.message : '搜索失败，检查一下网络';
      refreshMusicScreen();
    });
  }

  /** 封面单独补：接口一次只给一张，按并发 5 慢慢填，不挡住列表出来 */
  function loadMusicCovers() {
    var m = S.music;
    m.picCache = m.picCache || {};
    var queue = [];
    for (var i = 0; i < m.list.length; i++) {
      var it = m.list[i];
      if (it.picId && !m.picCache[it.picId]) queue.push(it);
    }
    var running = 0;
    var idx = 0;
    function next() {
      while (running < 5 && idx < queue.length) {
        var it = queue[idx++];
        running++;
        (function (song) {
          PM().pic(song, song.source, 200).then(function (u) {
            running--;
            if (u) {
              m.picCache[song.picId] = u;
              var nodes = document.querySelectorAll('[data-pic="' + song.picId + '"]');
              for (var j = 0; j < nodes.length; j++) {
                nodes[j].style.backgroundImage = 'url("' + u + '")';
                nodes[j].classList.add('has-pic');
              }
              if (m.cur >= 0 && m.queue[m.cur] && m.queue[m.cur].picId === song.picId && !m.cover) {
                m.cover = u;
                paintMusicBar();
              }
            }
            next();
          }).catch(function () { running--; next(); });
        })(it);
      }
    }
    next();
  }

  /* ---------------- 播放 ---------------- */

  /* ---------------- 播放（带自动换源） ----------------
     点一首歌，当前音源可能拿不到直链（版权 / VIP / 接口抽风），
     甚至直链拿到了但浏览器放不出来（格式 / 断流）。
     这两种都算失败，不能弹个错就完事 —— 拿「歌名 + 歌手」去别的音源再搜一遍，
     找到同一首接着放，一直试到没有音源可试为止。
     ---------------------------------------------------- */

  /** 备选音源的尝试顺序：先别的音源，最后拿当前音源重试一次
      （内置只有网易云真能放，但很多失败只是那一下网络抽风，重试经常就回来了） */
  /* 换源的顺序是**播放平台**，不是搜索源：以前这里拿的是 SOURCES
     （netease/joox），换到 joox 上去搜等于换个地方再失败一次。
     现在按 playOrder()（酷我→网易云→酷狗→QQ→咪咕）逐个试。 */
  function musicAltSources(cur) {
    var p = PM();
    var order = (p.playOrder ? p.playOrder() : ['kw', 'wy', 'kg', 'tx', 'mg']);
    var out = [];
    for (var i = 0; i < order.length; i++) {
      if (order[i] === cur) continue;
      out.push(order[i]);
    }
    out.push(cur);
    return out;
  }

  /** 播放平台的中文名（换源提示用；SOURCES 里没有 kl 这些 key） */
  function musicPlaySrcName(k) {
    var map = { kw: '酷我', wy: '网易云', kg: '酷狗', tx: 'QQ', mg: '咪咕' };
    return map[k] || (PM().playSrcName ? PM().playSrcName(k) : k) || k;
  }

  /** 设置里选的音质。拿不到这个档位时接口会自己降，不用我们操心 */
  function musicBitrate() {
    var b = Number(S.prefs.musicBit);
    return (b === 128 || b === 320 || b === 999) ? b : 320;
  }

  /** 设置里的「自动换源」，默认开 */
  function musicAutoAlt() {
    return S.prefs.musicAlt !== false;
  }

  /** 比对歌名时把空格标点全去掉，「说好的幸福呢 (Live)」和「说好的幸福呢」算同一首 */
  function musicNormName(s) {
    return String(s || '').toLowerCase()
      .replace(/[\s\-_·・,，.。!！?？'"“”‘’()（）\[\]【】]/g, '');
  }

  function musicLoadCover(it, i) {
    var m = S.music;
    if (!it.picId) return;
    var hit = m.picCache && m.picCache[it.picId];
    if (hit) { m.cover = hit; paintMusicBar(); paintLyricArt(); return; }
    PM().pic(it, it.source, 400).then(function (u) {
      if (m.cur !== i || !u) return;
      m.picCache[it.picId] = u;
      m.cover = u;
      paintMusicBar();
      if (S.overlay === 'lyric') paintLyricArt();
    }).catch(function () {});
  }

  function musicLoadLyric(it, i) {
    var m = S.music;
    PM().lyric(it, it.source).then(function (r) {
      if (m.cur !== i) return;
      m.lyricText = r.lrc || '';
      m.lines = PM().parseLrc(r.lrc || '');
      m.line = -1;
      if (S.overlay === 'lyric') renderOverlay();
    }).catch(function () {
      if (m.cur !== i) return;
      m.lyricText = '';
      m.lines = [];
      if (S.overlay === 'lyric') renderOverlay();
    });
  }

  /** 这一次尝试失败了：序号往前推一格，迟到的回调就全算过期，然后试下一个源 */
  function musicFailAttempt() {
    var m = S.music;
    if (m.cur < 0) return;
    /* 设置里把自动换源关了：不折腾，直接告诉用户 */
    if (!musicAutoAlt()) { toast('这首歌放不出来，去设置里换个音源试试'); return; }
    var next = (m.tryIdx || 0) + 1;
    m.playSeq = (m.playSeq || 0) + 1;
    musicTryPlay(next);
  }

  function musicTryPlay(attempt) {
    var m = S.music;
    var curIdx = m.cur;
    if (curIdx < 0 || !m.queue[curIdx]) return;
    var it = m.queue[curIdx];

    /* 0 = 当前源；1..N = 备选源。备选源试完就收手，别无限转 */
    if (attempt > m.altSrcs.length) {
      toast('这首歌所有音源都试过了，还是放不出来');
      return;
    }

    var seq = ++m.playSeq;
    m.tryIdx = attempt;
    function alive() { return m.cur === curIdx && m.playSeq === seq; }

    function ok(url) {
      if (!alive()) return;
      var a = musicAudio();
      m.audioSeq = seq;
      a.src = url;
      var p = a.play();
      if (p && p.catch) p.catch(function () { if (alive()) musicFailAttempt(); });
    }
    function fail() { if (alive()) musicFailAttempt(); }

    /* 兜底：换源这一路可能卡在网络上（joox 那台接口常常十几秒才超时），
       给每次尝试 10 秒上限，还没出声就当下一次失败，接着试下一个，别让人干等 */
    setTimeout(function () {
      if (!alive()) return;
      var a = m.audio;
      /* 出声了就算成功；只有「playing 但进度一直 0」（卡在缓冲/直链坏了）才判失败 */
      if (m.audioSeq === seq && m.playing && a && a.currentTime > 0.3) return;
      musicFailAttempt();
    }, 10000);

    if (attempt === 0) {
      var key = it.source + ':' + it.urlId;
      var cached = m.urlCache[key];
      var getUrl = cached
        ? Promise.resolve(cached)
        : PM().url(it, it.source, musicBitrate()).then(function (u) {
            m.urlCache[key] = u;
            return u;
          });
      getUrl.then(ok).catch(fail);
      return;
    }

    var src = m.altSrcs[attempt - 1];

    /* 同一个音源重试：把缓存的直链扔掉，重新要一次 */
    if (src === it.source) {
      delete m.urlCache[it.source + ':' + it.urlId];
      PM().url(it, it.source, musicBitrate()).then(ok).catch(fail);
      return;
    }

    /* 换源：直接让音源模块去这个平台重新匹配（酷我走原生搜索，其它走洛雪单平台）。
       以前是先 search 再 url，两条都会被上游的坏接口拖住，现在一步到位。 */
    var alt = PM().altUrl ? PM().altUrl(it, src) : Promise.reject(new Error('不支持换源'));
    alt.then(function (r) {
      if (!alive()) return;
      toast('当前音源放不了，已切到「' + musicPlaySrcName(src) + '」');
      ok(r.url);
    }).catch(fail);
  }

  function musicPlay(i) {
    var m = S.music;
    if (i < 0 || i >= m.queue.length) return;
    var it = m.queue[i];
    m.cur = i;
    m.t = 0;
    m.dur = it.dur || 0;
    m.cover = (m.picCache && m.picCache[it.picId]) || '';
    m.lines = [];
    m.line = -1;
    m.lyricText = '';
    m.playing = false;
    m.tryIdx = 0;
    m.playSeq = (m.playSeq || 0) + 1;
    /* 换歌就换波形的「指纹」：同一首歌不会变，不同歌一定不同 */
    lcWaveSeed = (function (x) {
      var str = String((x && (x.id || x.name)) || '');
      var h = 2166136261;
      for (var i = 0; i < str.length; i++) { h ^= str.charCodeAt(i); h = (h * 16777619) >>> 0; }
      return (h % 97) + 1;
    })(it);
    lcWaveHit = 0;
    m.altSrcs = musicAutoAlt() ? musicAltSources(it.source) : [];
    paintMusicBar();          /* dock 内容 + .mz.has-dock */
    paintMusicRows(i);        /* 只动受影响的两行，不 re-render */
    /* dock 出现后列表矮了 6.4rem，焦点行可能被挤到渐隐里 —— 补一次滚 */
    var curEl = Focus.current();
    if (curEl && curEl.classList && curEl.classList.contains('mz-song')) Focus.focus(curEl);
    toast('正在加载：' + it.name + ' · ' + it.artist);
    musicTryPlay(0);
    musicLoadCover(it, i);
    musicLoadLyric(it, i);
  }

  function musicToggle() {
    var m = S.music;
    if (m.cur < 0) {
      if (m.queue.length) musicPlay(0);
      else toast('先搜一首歌');
      return;
    }
    var a = musicAudio();
    if (a.paused) {
      if (!a.src) { musicPlay(m.cur); return; }
      var p = a.play();
      if (p && p.catch) p.catch(function () {});
    } else {
      a.pause();
    }
  }

  function musicStep(delta) {
    var m = S.music;
    if (!m.queue.length) return;
    var next = m.cur + delta;
    if (next < 0) next = m.queue.length - 1;
    if (next >= m.queue.length) next = 0;
    musicPlay(next);
  }

  /** 要交给原生播放器放视频了：先把歌停了，别两个声音叠在一起 */
  function musicStopSoft() {
    var m = S.music;
    if (m.audio && !m.audio.paused) {
      try { m.audio.pause(); } catch (e) { /* ignore */ }
    }
    m.playing = false;
    paintMusicBar();
  }

  /* ---------------- 渲染 ---------------- */

  function musicDavRowsHTML() {
    var dav = S.musicDav;
    var audio = [];
    for (var i = 0; i < (dav.entries || []).length; i++) {
      var en = dav.entries[i];
      if (!en.isDir && AUDIO_EXT[en.ext]) audio.push(en);
    }
    if (!audio.length) {
      return '<div class="music-empty">' + icon('cloud') +
        '<b>云盘里还没有音乐</b><span>在设置 → 云盘 → 音乐目录里指定一个 WebDAV 目录</span></div>';
    }
    return audio.map(function (en, idx) {
      return '<button class="track" data-focusable data-action="music-play" ' +
        'data-name="' + esc(en.name) + '" data-url="' + esc(en.url) + '">' +
        '<span class="t-idx">' + (idx + 1) + '</span>' +
        '<span class="t-cover t-cover-icon">' + icon('music') + '</span>' +
        '<span class="t-main">' +
          '<span class="t-title" style="display:block">' + esc(en.name.replace(/\.[^.]+$/, '')) + '</span>' +
          '<span class="t-artist" style="display:block">WebDAV · ' + (en.ext || '').toUpperCase() + '</span>' +
        '</span>' +
        '<span class="t-time">' + fmtSize(en.size) + '</span>' +
      '</button>';
    }).join('');
  }

  /* ---------------- 聚合：单曲 / 歌手 / 歌单 ----------------
     接口只给了单曲搜索（types=artist / sheet 实测直接回「not supported」），
     所以歌手和歌单都在这一次搜索结果上就地聚合 —— 一次搜索、三份视图，
     切标签不用再等一轮网络。歌单按专辑归并，平铺成大卡片：电视屏幕大，一屏能摆下不少。
     ---------------------------------------------------- */

  function musicArtists() {
    var m = S.music;
    var map = {};
    var out = [];
    for (var i = 0; i < m.list.length; i++) {
      var it = m.list[i];
      /* 合作曲写成「A / B」，取第一个当主唱，不然同一个人会散成好几张卡 */
      var name = String(it.artist || '').split(/[\/、,&]/)[0].replace(/^\s+|\s+$/g, '');
      if (!name) name = '未知歌手';
      if (!map[name]) {
        map[name] = { name: name, artist: name, n: 0, pic: '', picId: it.picId || '' };
        out.push(map[name]);
      }
      map[name].n++;
      if (!map[name].pic && it.picId) {
        map[name].picId = it.picId;
        map[name].pic = (m.picCache && m.picCache[it.picId]) || '';
      }
    }
    return out;
  }

  /** 专辑名很多是空的，空的时候按「歌手 · 热门单曲」兜一档，别全挤进「未知专辑」 */
  function musicAlbumKey(it) {
    return it.album || ((it.artist || '未知歌手') + ' · 热门单曲');
  }

  function musicAlbums() {
    var m = S.music;
    var map = {};
    var out = [];
    for (var i = 0; i < m.list.length; i++) {
      var it = m.list[i];
      var key = musicAlbumKey(it);
      if (!map[key]) {
        map[key] = { key: key, name: key, artist: it.artist || '', n: 0, pic: '', picId: it.picId || '' };
        out.push(map[key]);
      }
      map[key].n++;
      if (!map[key].pic && it.picId) {
        map[key].picId = it.picId;
        map[key].pic = (m.picCache && m.picCache[it.picId]) || '';
      }
    }
    return out;
  }

  /* ---- 单首可播判定 ----
     music.js 的 SOURCES 带 play 标记：JOOX 能搜到但拿不到播放直链。
     以前 UI 上不区分，点进去就是转圈到超时，用户以为是自己网络差。
     这里按「源能力」判，不猜 url / songId 这种上游未必给的字段名。 */
  function musicPlayable(it) {
    if (!it) return false;
    if (it.play === false) return false;
    var list = PM().SOURCES || [];
    for (var i = 0; i < list.length; i++) {
      if (list[i].k === it.source) return list[i].play !== false;
    }
    return true;
  }

  /* 副标题三档：
     ① album === name → 只显示歌手（否则「修炼爱情 · 修炼爱情」复读，同名歌反而分不出来）
     ② 歌手空 → 只显示专辑
     ③ 都空 → 元素仍然渲染，靠 CSS 里 .mz-sub::after 的零宽空格撑住行高
     ⚠ 必须永远渲染 <span class="mz-sub">，不能"空了就不渲染"，
       否则相邻两行的标题基线会错开约 1rem。 */
  function musicSubHTML(it) {
    var sub = it.artist || '';
    if (it.album && it.album !== it.name) sub = sub ? sub + ' · ' + it.album : it.album;
    return '<span class="mz-sub">' + (sub ? esc(sub) : '') + '</span>';
  }

  /* ---------------- 常听：只记「完整听完」的歌曲 ----------------
     用户提过两件事：
       ① 搜索前（空态）要能看到常听的歌；
       ② 只统计完整播完的 —— 放错了、放几秒就切走的不算。
     所以记账只挂在 audio 的 ended 上（见 musicAudio），并且要求这段音频本身够长
     （短于 45 秒的几乎都是试听片段 / 放错的小文件）。
     ----------------------------------------------------------------- */
  var MUSIC_HIT_KEY = 'possi:music:hits:v1';
  var MUSIC_HIT_MAX = 12;
  /* 单独存一条「上次听完的那首」：常听是按次数排的，只听过一遍的那首会被
     挤到后面看不见，所以「上次听到」必须有自己的记录 */
  var MUSIC_LAST_KEY = 'possi:music:last:v1';

  /** 同名同歌手跨音源合并成一条：网易云和酷我搜到的是同一首歌 */
  function musicHitKey(it) {
    return (String(it.name || '') + '|' + String(it.artist || ''))
      .replace(/\s+/g, '').toLowerCase();
  }

  /** 读历史；坏数据 / 老格式一律当空 —— 不能让首页空态整块崩掉 */
  function musicHits() {
    var out = [];
    try {
      var raw = JSON.parse(window.localStorage.getItem(MUSIC_HIT_KEY) || '[]');
      if (!Array.isArray(raw)) return out;
      for (var i = 0; i < raw.length; i++) {
        var h = raw[i];
        /* 没有 source / urlId 的记了也点不开，直接跳过 */
        if (h && h.it && h.it.name && h.it.urlId && h.it.source) out.push(h);
      }
    } catch (e) { return []; }
    out.sort(function (a, b) { return (b.n - a.n) || (b.at - a.at); });
    return out;
  }

  /** 上次完整听完的那一首（只有一条）；坏数据当没有 */
  function musicLast() {
    try {
      var raw = JSON.parse(window.localStorage.getItem(MUSIC_LAST_KEY) || 'null');
      if (raw && raw.it && raw.it.name && raw.it.urlId && raw.it.source) return raw;
    } catch (e) { /* ignore */ }
    return null;
  }

  /** 一首歌真的放到结尾才记账：中途切歌 / 换源失败 / 出错都不会走到这里 */
  function musicNoteComplete() {
    var m = S.music;
    var a = m.audio;
    var it = m.cur >= 0 ? m.queue[m.cur] : null;
    if (!it || !it.urlId || !it.source) return;   /* 云盘 / 本地项没有可重放的来源 */
    var dur = (a && a.duration && isFinite(a.duration)) ? a.duration : (m.dur || 0);
    if (dur && dur < 45) return;
    var k = musicHitKey(it);
    if (!k) return;

    var list = musicHits();
    var hit = null;
    for (var i = 0; i < list.length; i++) if (list[i].k === k) { hit = list[i]; break; }
    if (!hit) { hit = { k: k, n: 0, at: 0, it: null, pic: '' }; list.push(hit); }
    hit.n = (hit.n || 0) + 1;
    hit.at = Date.now();
    /* dur 统一存成「秒」：搜索接口给的是毫秒（PM().fmt 和进度条都按秒算），
       直接照搬会让右栏显示出 3858:43 这种鬼数字 */
    var durSec = (it.dur && it.dur > 100000) ? Math.round(it.dur / 1000)
      : (it.dur || Math.round(dur || 0));
    /* 每次播完都用最新这一份覆盖：urlId 可能换过，封面也刚缓存到 */
    hit.it = {
      id: it.id, name: it.name, artist: it.artist, album: it.album || '',
      picId: it.picId || it.id, urlId: it.urlId, lyricId: it.lyricId || it.urlId,
      source: it.source, dur: durSec
    };
    hit.pic = m.cover || (m.picCache && m.picCache[it.picId]) || '';

    list.sort(function (x, y) { return (y.n - x.n) || (y.at - x.at); });
    if (list.length > MUSIC_HIT_MAX) {
      list = list.slice(0, MUSIC_HIT_MAX);
      /* 刚播完的这一首不能被截掉：空态里「上次听到」那一行要能点开它 */
      var has = false;
      for (var z = 0; z < list.length; z++) if (list[z].k === k) { has = true; break; }
      if (!has) list[MUSIC_HIT_MAX - 1] = hit;
    }
    try { window.localStorage.setItem(MUSIC_HIT_KEY, JSON.stringify(list)); }
    catch (e) { /* 存不下就算了，别为它打断播放 */ }
    /* 再单独记一条「上次听到」，和常听表分开存 */
    try {
      window.localStorage.setItem(MUSIC_LAST_KEY, JSON.stringify({
        k: k, at: hit.at, it: hit.it, pic: hit.pic
      }));
    } catch (e2) { /* ignore */ }
  }

  /** 空态里的「常听」；没有历史就返回空串，由调用方退回原来的空态 */
  function musicHitRowsHTML() {
    var hits = musicHits();
    if (!hits.length) return '';
    var m = S.music;
    m.picCache = m.picCache || {};
    var anyDur = false;
    for (var d = 0; d < hits.length; d++) {
      if (hits[d].it.dur) { anyDur = true; break; }
    }
    m.__anyDur = anyDur;

    var rows = '';
    for (var i = 0; i < hits.length; i++) {
      var h = hits[i];
      /* 封面在播完那一刻一起存了，塞进缓存省一次网络请求 */
      if (h.pic && !m.picCache[h.it.picId]) m.picCache[h.it.picId] = h.pic;
      rows += musicSongHTML(h.it, i, 'music-hit', h.n > 1 ? '播完 ' + h.n + ' 次' : '');
    }

    /* 「上次听到」放最上面：常听按次数排，只听过一遍的那首可能沉在下面，
       但它往往正是用户想接着听的那首。点它 = 从常听表里那一首开始放，
       所以 data-i 用的是它在常听表里的下标，播放队列天然接得上。 */
    var lastBlock = '';
    var last = musicLast();
    if (last) {
      var lk = musicHitKey(last.it);
      var li = -1;
      for (var j = 0; j < hits.length; j++) if (hits[j].k === lk) { li = j; break; }
      if (li >= 0) {
        if (last.pic && !m.picCache[hits[li].it.picId]) m.picCache[hits[li].it.picId] = last.pic;
        lastBlock = '<div class="mz-hit-head" data-nav-skip><b>上次听到</b>' +
          '<em>上次完整播完的那一首</em></div>' +
          musicSongHTML(hits[li].it, li, 'music-last', '上次听完');
      }
    }

    return '<div class="mz-grid is-song">' +
      lastBlock +
      '<div class="mz-hit-head" data-nav-skip><b>常听</b>' +
        '<em>只记完整听完的歌 · 按播放次数排</em></div>' +
      rows +
      '<div class="mz-end" data-nav-skip>遥控器打字慢，也可以直接按拼音首字母：SHDXFN → 说好的幸福呢</div>' +
    '</div>';
  }

  /** 点常听里的那一行：把整张常听表当播放队列，从这一首开始 */
  function musicPlayHit(i) {
    var hits = musicHits();
    if (i < 0 || i >= hits.length) return;
    var q = [];
    for (var k = 0; k < hits.length; k++) q.push(hits[k].it);
    S.music.queue = q;
    S.music.list = [];         /* 常听不是搜索结果，别让它混进 list */
    S.music.focusI = i;
    musicPlay(i);
  }

  function musicSongHTML(it, i, act, tagText) {
    var m = S.music;
    var cached = (m.picCache && m.picCache[it.picId]) || '';
    var on = (i === m.cur);

    /* 只 pin 三类，其余交几何打分 —— pin 多了某些方向会出不去 */
    var nav = (i % 2 === 0) ? ' data-nav-left="none"' : ' data-nav-right="none"';
    if (i < 2) nav += ' data-nav-up=".mz-search"';
    /* data-nav-hard-down 是必须的：末 band ↓ 进播放条是规格落点，
       而焦点引擎在「滚动容器还能往下滚」时会忽略 data-nav-down（lockIn），
       不加 hard 标记，最后一行按 ↓ 会 wrap 回列表顶部。
       常听列表没有 list，长度判断会算出负数，所以先要求 list 非空。 */
    if (m.cur >= 0 && m.list.length && i >= m.list.length - 2) {
      nav += ' data-nav-down=".mb-btn.is-main" data-nav-hard-down="1"';
    }

    /* 右栏下行只标异常：30 行都写「网易云」是噪音。
       ⚠ 播放时绝不在这里写「播放中」：同名歌靠音源消歧，状态不能吃掉数据字段，
         状态只由封面上的 .mz-eq 跳动条表达。 */
    var tag = '';
    var tagCls = 'mz-src-tag';
    if (tagText) { tag = tagText; tagCls += ' is-dim'; }
    else if (!musicPlayable(it)) { tag = '不可播'; tagCls += ' is-warn'; }
    else if (it.cv) { tag = '翻唱'; tagCls += ' is-dim'; }
    else if (it.source && it.source !== m.source) { tag = musicSourceName(it.source); }

    return '<button class="mz-song' + (on ? ' is-playing' : '') + '"' +
      ' data-focusable data-action="' + (act || 'music-row') + '" data-i="' + i + '"' + nav + '>' +
      '<span class="mz-cov' + (cached ? ' has-pic' : '') + '" data-pic="' + esc(it.picId) + '"' +
        (cached ? ' style="background-image:url(\'' + cached + '\')"' : '') + '>' +
        (cached ? '' : icon('music')) +
        /* 暂停也不摘掉跳动条，只加 .is-paused —— 否则用户丢掉「哪首在放」的定位 */
        (on ? '<i class="mz-eq' + (m.playing ? '' : ' is-paused') + '"><b></b><b></b><b></b></i>' : '') +
      '</span>' +
      '<span class="mz-meta">' +
        '<span class="mz-name">' + esc(it.name) + '</span>' +
        musicSubHTML(it) +
      '</span>' +
      '<span class="mz-side">' +
        (m.__anyDur ? '<span class="mz-dur">' + (it.dur ? PM().fmt(it.dur) : '') + '</span>' : '') +
        '<span class="' + tagCls + '">' + esc(tag) + '</span>' +
      '</span>' +
    '</button>';
  }

  /* 骨架行：形状和真行一致，只把内容换成灰块。
     用骨架不用转圈 —— 转圈会闪，而且「空 → 有」时列表高度会跳一下。 */
  function musicSkeletonRows(n) {
    var one = '<div class="mz-sk-row"><span class="mz-sk-cov"></span>' +
      '<span class="mz-sk-meta"><i class="mz-sk-l1"></i><i class="mz-sk-l2"></i></span></div>';
    var out = '';
    for (var i = 0; i < (n || 6); i++) out += one;
    return out;
  }

  function musicArtistHTML(a) {
    return '<button class="mz-ar" data-focusable data-action="music-artist" data-name="' + esc(a.name) + '">' +
      '<span class="mz-ar-face' + (a.pic ? ' has-pic' : '') + '" data-pic="' + esc(a.picId || '') + '"' +
        (a.pic ? ' style="background-image:url(\'' + a.pic + '\')"' : '') + '>' +
        (a.pic ? '' : icon('mic')) + '</span>' +
      '<span class="mz-ar-name">' + esc(a.name) + '</span>' +
      '<span class="mz-ar-n">' + a.n + ' 首</span>' +
    '</button>';
  }

  function musicAlbumHTML(al) {
    return '<button class="mz-al" data-focusable data-action="music-album" data-name="' + esc(al.key) + '">' +
      '<span class="mz-al-cov' + (al.pic ? ' has-pic' : '') + '" data-pic="' + esc(al.picId || '') + '"' +
        (al.pic ? ' style="background-image:url(\'' + al.pic + '\')"' : '') + '>' +
        (al.pic ? '' : icon('disc')) +
        '<i class="mz-al-play">' + icon('play') + '</i>' +
      '</span>' +
      '<span class="mz-al-name">' + esc(al.name) + '</span>' +
      '<span class="mz-al-sub">' + al.n + ' 首 · ' + esc(al.artist || '') + '</span>' +
    '</button>';
  }

  function musicBodyHTML() {
    var m = S.music;
    if (m.mode === 'dav') {
      var dav = S.musicDav;
      return (dav.error ? '<div class="dav-notice">' + esc(dav.error) + '</div>' : '') +
        (davReady() ? '' : '<div class="dav-notice">还没配置 WebDAV：设置 → 云盘 → 服务器地址</div>') +
        '<div class="track-list">' + musicDavRowsHTML() + '</div>';
    }

    if (m.loading) return '<div class="mz-skeleton">' + musicSkeletonRows(6) + '</div>';

    if (m.error) {
      return '<div class="mz-empty"><b>' + esc(m.error) + '</b>' +
        '<span>检查一下网络，或者换个音源再试</span>' +
        '<button class="mz-btn" data-focusable data-action="music-retry" data-nav-down="none">重试</button>' +
      '</div>';
    }
    if (!m.list.length) {
      /* 未输入 vs 无结果：两种空态文案不同，别合成一句 */
      if (!m.q) {
        /* 没输入关键词时先摆「常听」—— 最近真的完整听完的那几首，
           点开就能接着放；一条历史都没有才退回原来那句提示 */
        var hitsHtml = musicHitRowsHTML();
        if (hitsHtml) return hitsHtml;
        return '<div class="mz-empty"><b>搜一首歌</b>' +
          '<span>遥控器打字慢，可以直接按拼音首字母：SHDXFN → 说好的幸福呢</span></div>';
      }
      return '<div class="mz-empty"><b>没找到「' + esc(m.q) + '」</b>' +
        '<span>换个关键词，或者用拼音首字母试试</span></div>';
    }
    if (m.tab === 'artist') {
      return '<div class="mz-grid is-artist">' + musicArtists().map(musicArtistHTML).join('') + '</div>';
    }
    if (m.tab === 'playlist') {
      return '<div class="mz-grid is-album">' + musicAlbums().map(musicAlbumHTML).join('') + '</div>';
    }

    /* 上游一条时长都没给（gdstudio 的搜索接口时有时无）时，
       整列 30 个 --:-- 就是噪音 —— 宁可留空，也不要一排一样的占位符。 */
    var anyDur = false;
    for (var d = 0; d < m.list.length; d++) { if (m.list[d].dur) { anyDur = true; break; } }
    m.__anyDur = anyDur;

    var rows = '';
    /* 翻唱分组：原唱排完了，插一行分隔再放翻唱/改编，
       不解释的话用户只会觉得「顺序乱了」而不知道为什么。 */
    var firstCv = -1, cvN = 0;
    for (var c = 0; c < m.list.length; c++) {
      if (m.list[c].cv) { if (firstCv < 0) firstCv = c; cvN++; }
    }
    for (var i = 0; i < m.list.length; i++) {
      if (i === firstCv && firstCv > 0) {
        rows += '<div class="mz-div" data-nav-skip>以下 ' + cvN + ' 首为翻唱 / 其他版本</div>';
      }
      rows += musicSongHTML(m.list[i], i);
    }
    if (m.loadingMore) rows += '<div class="mz-more" data-nav-skip>' + musicSkeletonRows(2) + '</div>';
    if (!m.more) {
      rows += '<div class="mz-end" data-nav-skip>没有更多了 · 共 ' + m.list.length + ' 首</div>';
    }
    return '<div class="mz-grid is-song">' + rows + '</div>';
  }

  /** 三个分类 chip。加载态保留 ghost（去 data-focusable、压暗）——
      不能 return ''：chips 一消失，flex:1 的搜索框会从 52.8rem 突变成 100%，
      下一帧又变回来，用户看到的就是 head 在抖。 */
  function musicTabsHTML() {
    var m = S.music;
    if (m.mode === 'dav') return '';
    var ghost = !!m.loading;
    if (!ghost && !m.list.length) return '';   /* 空态/错误态不摆一排 0 */

    var n = ghost
      ? { song: 0, artist: 0, playlist: 0 }
      : { song: m.list.length, artist: musicArtists().length, playlist: musicAlbums().length };

    function chip(k, label, extra) {
      return '<button class="mz-chip' + (m.tab === k ? ' is-on' : '') + (ghost ? ' is-ghost' : '') + '"' +
        (ghost ? ' data-nav-skip' : ' data-focusable') +
        ' data-action="music-tab" data-tab="' + k + '"' + extra +
        ' data-nav-up=".nav-item.is-current" data-nav-down=".mz-song">' +
        label + '<em>' + n[k] + '</em></button>';
    }
    return '<div class="mz-chips">' +
      chip('song', '单曲', ' data-nav-left=".mz-search"') +
      chip('artist', '歌手', '') +
      chip('playlist', '歌单', ' data-nav-right=".mz-src"') +
    '</div>';
  }

  /** dock 的内容。单独拆出来：paintMusicBar 只换这一段，不动外层结构 */
  function musicDockInner(it) {
    var m = S.music;
    return '<span class="mb-cover' + (m.cover ? ' has-pic' : '') + '" id="mb-cover"' +
        (m.cover ? ' style="background-image:url(\'' + m.cover + '\')"' : '') + '></span>' +
      '<span class="mb-main">' +
        '<span class="mb-title" id="mb-title">' + esc(it.name) + '</span>' +
        '<span class="mb-artist" id="mb-artist">' + esc(it.artist) + '</span>' +
      '</span>' +
      '<span class="mb-transport">' +
        '<button class="mb-btn" data-focusable data-action="music-prev" data-nav-left="none" data-nav-down="none">' +
          icon('rew') + '</button>' +
        '<button class="mb-btn is-main" data-focusable data-action="music-toggle" id="mb-toggle" data-nav-down="none">' +
          icon(m.playing ? 'pause' : 'play') + '</button>' +
        '<button class="mb-btn" data-focusable data-action="music-next" data-nav-down="none">' +
          icon('fwd') + '</button>' +
      '</span>' +
      '<span class="mb-progress"><i id="mb-fill" style="width:0%"></i></span>' +
      '<span class="mb-time" id="mb-time">' + PM().fmt(m.t) + ' / ' + PM().fmt(m.dur) + '</span>' +
      '<button class="mb-full" data-focusable data-action="music-lyric" data-nav-right="none" data-nav-down="none">' +
        icon('expand') + '</button>';
  }

  function musicBarHTML() {
    var m = S.music;
    /* 用 queue 取歌，不用 list：点歌单播放时 queue 是整张专辑、list 还是搜索结果，
       按 list[m.cur] 取会显示成另一首（上下曲也不同步）。 */
    var it = m.cur >= 0 ? (m.queue[m.cur] || m.list[m.cur]) : null;
    if (!it) return '<div class="mz-dock is-hidden" id="music-bar"></div>';
    return '<div class="mz-dock" id="music-bar">' + musicDockInner(it) + '</div>';
  }

  function musicHTML() {
    var m = S.music;
    var hasDock = m.cur >= 0;
    /* 没有 chips 时（空态/错误态/云盘）竖线没有「左半边」，会变成一根悬空的线 */
    var bare = (m.mode === 'dav') || (!m.loading && !m.list.length);
    return '<div class="mz-wall" id="mz-wall"></div>' +
      '<div class="mz' + (hasDock ? ' has-dock' : '') + (m.menu ? ' has-menu' : '') + '">' +
        /* 内部整体 1.2 倍：.mz 面板尺寸/毛玻璃不动，只把里面的排版放大 ——
           以前 4.4rem 行高在 720p 上只有 47px，歌曲名 1.06rem ≈ 11px，
           远看像一排小字。缩放走 transform（盒子按 1/1.2 布局再放大），
           所以不会溢出面板，也不会有任何一处分尺寸要单独改。 */
        '<div class="mz-in">' +
        '<div class="mz-head' + (bare ? ' is-bare' : '') + '">' +
          '<button class="mz-search" data-focusable data-action="music-q"' +
            ' data-nav-up=".nav-item.is-current" data-nav-down=".mz-song"' +
            ' data-nav-left="none" data-nav-right=".mz-chip[data-tab=\'song\']">' +
            '<span class="mz-sico">' + icon('search') + '</span>' +
            '<span class="mz-stext' + (m.q ? '' : ' is-ph') + '">' +
              (m.q ? esc(m.q) : '搜索歌曲、歌手、专辑') + '</span>' +
          '</button>' +
          musicTabsHTML() +
          /* 1px 分组竖线：不加它，音源按钮会被读成「第 4 个分类标签」。
             它换的是数据源，不是视图 —— 这是两种不同的东西。 */
          '<i class="mz-divider" aria-hidden="true"></i>' +
          '<button class="mz-src" data-focusable data-action="music-src"' +
            ' data-nav-left=".mz-chip[data-tab=\'playlist\']" data-nav-right="none"' +
            ' data-nav-up=".nav-item.is-current" data-nav-down=".mz-song">' +
            '<span class="mz-src-name">' + esc(musicSrcButtonName()) + '</span>' +
            '<span class="mz-src-caret">' + icon('chevronDown') + '</span>' +
          '</button>' +
        '</div>' +
        /* ⚠ 必须套一层 .mz-scroll：.mz-fade 挂在它上面 bottom:0。
           直接挂 .mz 上用 bottom:calc(1.6rem+6.4rem) 在 dock 隐藏时必错。 */
        '<div class="mz-scroll">' +
          '<div class="mz-body" data-pad-bot="2.4">' + musicBodyHTML() + '</div>' +
          '<div class="mz-fade"></div>' +
        '</div>' +
        musicBarHTML() +
        (m.menu ? musicMenuHTML() : '') +
        '</div>' +
      '</div>';
  }

  /* ---------------- 行抽屉（长按 OK / 菜单键） ---------------- */

  var MUSIC_MENU_ROW = [
    { label: '播放', act: 'music-menu-play' },
    { label: '下一首播放', act: 'music-menu-next' },
    { label: '用 JOOX 找这首歌', act: 'music-menu-find' },
    { label: '看这位歌手', act: 'music-menu-artist' },
    { label: '放整张专辑', act: 'music-menu-album' }
  ];

  /**
   * 音源抽屉。
   *
   * 列的是「播放音源」不是「搜索音源」—— 搜索只有网易云一条路（洛雪脚本
   * 不提供搜索），能选的只有「播放时去哪个平台要直链」。
   * 所以每项后面标两种尾巴：当前 / 未接入（没有导入支持这个平台的音源）。
   */
  function musicMenuHTML() {
    var mn = S.music.menu;
    if (!mn) return '';
    var isSrc = mn.kind === 'src';
    var items = isSrc
      ? (PM().playSources ? PM().playSources() : [])
      : MUSIC_MENU_ROW;
    var cur = isSrc ? PM().playSrc() : '';
    var keys = isSrc ? (PM().lxKeys ? PM().lxKeys() : []) : [];

    /* 抽屉浮在行上面，把那一行盖住了 —— 不写一行标题，用户按完 OK
       就不知道这叠操作是针对哪首歌的。音源抽屉同理，标出「播放音源」。 */
    var head = '';
    if (isSrc) {
      head = '<div class="mi-head">播放音源<em class="mi-note">只决定去哪儿取直链，搜索仍走网易云</em></div>';
    } else {
      var mt = S.music.list[mn.i];
      if (mt) {
        head = '<div class="mi-head">' + esc(mt.name || '') +
          (mt.artist ? '<em>' + esc(mt.artist) + '</em>' : '') + '</div>';
      }
    }

    return '<div class="mz-menu' + (isSrc ? ' is-src' : '') + '" id="music-menu">' +
      head + items.map(function (o, i) {
      var label = isSrc ? o.n : o.label;
      var act = isSrc ? 'music-play-src' : o.act;
      var tail = '';
      var off = false;
      if (isSrc) {
        if (o.k === cur) tail = '当前';
        else if (o.key && keys.indexOf(o.key) < 0) { tail = '未接入'; off = true; }
      }
      return '<button class="mz-menu-item' + (off ? ' is-off' : '') + '" data-focusable' +
        ' data-action="' + act + '" data-k="' + i + '" data-key="' + esc(o.k || '') + '"' +
        ' data-nav-left="none" data-nav-right="none">' + esc(label) +
        (tail ? '<span class="mi-tail">' + esc(tail) + '</span>' : '') + '</button>';
    }).join('') + '</div>';
  }

  /* 打开：不加遮罩层，只给 .mz 挂 has-menu 把内容压暗；scope 切到抽屉 */
  function openMusicMenu(i, kind) {
    S.music.menu = { kind: kind || 'row', i: i };
    S.music.menuI = i;
    refreshMusicScreen();
    var menu = document.getElementById('music-menu');
    if (!menu) return;
    Focus.setScope(menu);
    Focus.focus(menu.querySelector('.mz-menu-item'), { scroll: false });
  }

  function closeMusicMenu() {
    if (!S.music.menu) return;
    var i = S.music.menuI;
    S.music.menu = null;
    Focus.setScope(document.body);
    /* i < 0 = 音源抽屉，焦点回音源按钮；否则回原行 */
    refreshMusicScreen(i >= 0
      ? '[data-action="music-row"][data-i="' + i + '"]'
      : '.mz-src');
  }

  /** 局部重画音乐页：只在当前就在这一页时动手，焦点尽量留在原位 */
  function refreshMusicScreen(focusSel) {
    if (S.route !== 'music') return;
    var screen = document.getElementById('screen-music');
    if (!screen) return;

    /* ← bug 1：innerHTML 全量重画会生成新节点，scrollTop 天然归零。
       节点被替换就清零，跟数据无关 —— 所以只能自己记住再写回。 */
    var oldBody = screen.querySelector('.mz-body');
    var keepScroll = oldBody ? oldBody.scrollTop : 0;

    var prev = Focus.current();
    var keep = '';
    if (prev && screen.contains(prev)) {
      var act = prev.getAttribute('data-action') || '';
      if (act === 'music-row' || act === 'music-hit') keep = '[data-action="' + act + '"][data-i="' + prev.getAttribute('data-i') + '"]';
      else if (act === 'music-tab') keep = '[data-action="music-tab"][data-tab="' + prev.getAttribute('data-tab') + '"]';
      else if (act) keep = '[data-action="' + act + '"]';
    }

    screen.innerHTML = musicHTML();
    paintMusicWall();       /* 整页重画会把墙一起换掉，这里补回去（走缩图缓存，同帧完成） */

    /* 直接写回，不走 animScroll —— 这是「位置没变」，不该有动画 */
    var nb = screen.querySelector('.mz-body');
    if (nb) nb.scrollTop = keepScroll;

    /* 落点：有结果落首行；无结果/报错落搜索框；从别的路由回来用 focusI 恢复 */
    var fallback = '.mz-search';
    if (!focusSel && !keep && S.music.list.length && !S.music.error) {
      var fi = S.music.focusI;
      fallback = (fi >= 0 && fi < S.music.list.length)
        ? '[data-action="music-row"][data-i="' + fi + '"]'
        : '[data-action="music-row"][data-i="0"]';
    }
    Focus.refresh(focusSel || keep || fallback);
    syncMusicFade();
    syncDockNav();
  }

  /** 末行的 ↓ 必须落到播放条（data-nav-hard-down，焦点引擎会跳过 lockIn 直接用）。
      以前只在渲染那一刻按 m.list.length-2 挂，而渲染时 m.cur 还是 -1（还没点歌），
      等点了歌 dock 出现时这两个属性再没人补 —— 结果是列表滚到底、光标卡在最后
      一行按 ↓ 什么都不发生，用户根本摸不到播放条上的「全屏歌词」按钮。
      改成：任何时候状态变了就重挂，且认「最后一行整排」（按 offsetTop 分排，
      不依赖写死几列 —— 列数改了也不会错）。 */
  function syncDockNav() {
    var rows = [].slice.call(document.querySelectorAll('#screen-music .mz-song[data-i]'));
    if (!rows.length) return;
    var m = S.music;
    var maxTop = -1;
    var i;
    for (i = 0; i < rows.length; i++) {
      if (rows[i].offsetTop > maxTop) maxTop = rows[i].offsetTop;
    }
    var on = m.cur >= 0 && !m.error;
    for (i = 0; i < rows.length; i++) {
      var el = rows[i];
      if (on && el.offsetTop === maxTop) {
        el.setAttribute('data-nav-down', '.mb-btn.is-main');
        el.setAttribute('data-nav-hard-down', '1');
      } else {
        el.removeAttribute('data-nav-down');
        el.removeAttribute('data-nav-hard-down');
      }
    }
  }

  /* ---------------- 播放态：只改两个行 + dock，绝不整页重画 ---------------- */

  /** 只切「哪一行在播」：上一行摘掉跳动条、下一行加上；右栏下行跟着改。
      绝不 re-render —— 一 re-render 就是 scrollTop 归零 + 焦点跑出视口。 */
  function paintMusicRows(nextI) {
    var m = S.music;
    var prev = m.__paintedCur;
    var list = [prev, nextI];
    for (var k = 0; k < list.length; k++) {
      var idx = list[k];
      if (idx == null || idx < 0) continue;
      var row = document.querySelector('#screen-music .mz-song[data-i="' + idx + '"]');
      if (!row) continue;
      var it = m.list[idx];
      var cov = row.querySelector('.mz-cov');
      var eq = cov && cov.querySelector('.mz-eq');
      var on = (idx === m.cur);
      if (on && cov && !eq) {
        var n = document.createElement('i');
        n.className = 'mz-eq';
        n.innerHTML = '<b></b><b></b><b></b>';
        cov.appendChild(n);
        eq = n;
      } else if (!on && eq) {
        cov.removeChild(eq);
        eq = null;
      }
      if (eq) eq.classList[m.playing ? 'remove' : 'add']('is-paused');
      row.classList[on ? 'add' : 'remove']('is-playing');

      /* 右栏音源字段：播放态【不改写它】。同名歌靠音源消歧，
         状态只由跳动条表达 —— 这里绝不出现「播放中」。 */
      var tag = row.querySelector('.mz-src-tag');
      if (tag && it) {
        if (!musicPlayable(it)) { tag.textContent = '不可播'; tag.className = 'mz-src-tag is-warn'; }
        else if (it.source && it.source !== m.source) { tag.textContent = musicSourceName(it.source); tag.className = 'mz-src-tag'; }
        else { tag.textContent = ''; tag.className = 'mz-src-tag'; }
      }
      /* 末两行的 ↓ 落点依赖 m.cur，变了要重挂 data-nav-down */
      if (idx >= m.list.length - 2) {
        var other = document.querySelector('#screen-music .mz-song[data-i="' + idx + '"]');
        if (other) {
          if (m.cur >= 0) {
            other.setAttribute('data-nav-down', '.mb-btn.is-main');
            other.setAttribute('data-nav-hard-down', '1');
          } else {
            other.removeAttribute('data-nav-down');
            other.removeAttribute('data-nav-hard-down');
          }
        }
      }
    }
    m.__paintedCur = nextI;
    syncDockNav();
  }

  /* ---------------- 自动追加（分页） ---------------- */

  function musicMaybeMore(i) {
    var m = S.music;
    /* 空态摆的是「常听」，没有搜索结果可翻页；q 为空时上游也只会回空 */
    if (!m.q) return;
    if (!m.more || m.loadingMore || m.mode === 'dav') return;
    if (m.list.length - i > 6) return;
    musicAppendPage();
  }

  function musicAppendPage() {
    var m = S.music;
    if (!m.more || m.loadingMore) return;
    m.loadingMore = true;

    /* 先插 1 band 骨架：appendChild，绝不动 scrollTop */
    var grid = document.querySelector('#screen-music .mz-grid.is-song');
    if (!grid) { m.loadingMore = false; return; }
    var ph = document.createElement('div');
    ph.className = 'mz-more';
    ph.setAttribute('data-nav-skip', '');
    ph.innerHTML = musicSkeletonRows(2);
    grid.appendChild(ph);

    var src = m.source;
    var kw = m.q;
    PM().search(kw, src, m.page + 1, 30).then(function (res) {
      if (m.q !== kw || m.source !== src) { m.loadingMore = false; return; }
      var seen = {};
      var i;
      for (i = 0; i < m.list.length; i++) seen[m.list[i].urlId + '|' + m.list[i].source] = 1;
      var added = 0;
      var html = '';
      for (i = 0; i < res.length; i++) {
        var key = res[i].urlId + '|' + res[i].source;
        if (seen[key]) continue;
        seen[key] = 1;
        m.list.push(res[i]);
        /* 别忘 queue：否则上下曲断在第 30 首 */
        m.queue.push(res[i]);
        html += musicSongHTML(res[i], m.list.length - 1);
        added++;
      }
      m.page++;
      m.loadingMore = false;
      if (ph.parentNode) ph.parentNode.removeChild(ph);

      if (!added) m.more = false;           /* 去重后 0 条 → 立即到底 */
      else if (res.length < 30 && (res.rawLen || 0) < 30) m.more = false;

      /* 增量 append：insertAdjacentHTML 不重建已有节点，scrollTop 不动 */
      var g2 = document.querySelector('#screen-music .mz-grid.is-song');
      if (g2 && html) g2.insertAdjacentHTML('beforeend', html);
      if (!m.more) musicMarkEnd();
      syncMusicFade();
    }).catch(function () {
      m.loadingMore = false;
      if (ph.parentNode) ph.parentNode.removeChild(ph);
      /* 失败：出一行可聚焦的「没加载到更多 · OK 重试」，跨两列 */
      var g3 = document.querySelector('#screen-music .mz-grid.is-song');
      if (g3) {
        g3.insertAdjacentHTML('beforeend',
          '<button class="mz-song mz-more-retry" style="grid-column:1/-1" data-focusable ' +
          'data-action="music-more-retry">没加载到更多 · OK 重试</button>');
      }
    });
  }

  function musicMarkEnd() {
    var m = S.music;
    var g = document.querySelector('#screen-music .mz-grid.is-song');
    if (g && !g.querySelector('.mz-end')) {
      g.insertAdjacentHTML('beforeend',
        '<div class="mz-end" data-nav-skip>没有更多了 · 共 ' + m.list.length + ' 首</div>');
    }
    var mz = document.querySelector('#screen-music .mz');
    if (mz) mz.classList.add('is-end');     /* 取消底部渐隐 */
  }

  /** 底部渐隐只在该出现时出现：到底了就不该再暗示「下面还有」 */
  function syncMusicFade() {
    var mz = document.querySelector('#screen-music .mz');
    var body = document.querySelector('#screen-music .mz-body');
    if (!mz || !body) return;
    var atEnd = (body.scrollTop + body.clientHeight) >= (body.scrollHeight - 8);
    mz.classList[(atEnd || !S.music.more) ? 'add' : 'remove']('is-end');
  }

  /* ---------------- 歌词页 ---------------- */

  /* ---------- v26 · 唱片「磁环」径向辐条 ----------
     参考图胶片上那层很浅的方格，其实是「环绕在圆上」的：一圈圈刻线 + 极淡的径向
     扇形辐条（像 iPhone 磁吸环），缩小时只看得见环形刻线，凑近才看得出方向。
     径向辐条不能用 conic-gradient（Chrome 62 没有），改成生成一张 SVG 数据 URI，
     128 根细线从圆心向外辐射，比刻线更淡。

     2026-10-30 环形刻线也搬进这张 SVG：
     原来刻线是 .lc2-disc 上的 repeating-radial-gradient，色标 1px 硬边。
     Chrome 的渐变按像素取色、相邻像素之间没有过渡，而刻线在盘子左右两侧
     几乎是竖直的 —— 那条 1px 的线只能在两列像素之间来回跳，于是环线看上去
     断断续续（上下两侧接近水平才连贯）；唱片还要绕圆心旋转，断口跟着抖更明显。
     矢量圆环没有这个问题：圆弧的覆盖面积按亚像素算，任何角度都是连续的。 */
  var DISC_SPOKES_URI = (function () {
    /* 盘子直径 27rem = 432px@1920，而 SVG 的 viewBox 是 200 ——
       1 CSS px = 200/432 个用户单位，下面所有尺寸都按这个换算。 */
    var U = 200 / 432;
    var n = 128, d = [];
    for (var i = 0; i < n; i++) {
      var a = (i / n) * Math.PI * 2;
      var x = 100 + 100 * Math.sin(a);
      var y = 100 - 100 * Math.cos(a);
      d.push('M100 100 L' + x.toFixed(1) + ' ' + y.toFixed(1));
    }
    /* 环形刻线：1px 亮线 + 紧邻 1px 暗槽，从封面圆的边缘（盘半径的 57%）
       一直画到盘边。
       2026-10-30：周期 7px → 10px。用户反馈刻线太密，整片看上去像一块
       灯芯绒；7px 时盘面外圈有 13 圈，10px 剩 9 圈，间距拉开、线本身不变，
       才是「一圈圈很淡的宽纹」。 */
    var rings = '', step = 10 * U, w = 1 * U;
    for (var r = 57; r <= 99.5; r += step) {
      rings += '<circle cx="100" cy="100" r="' + r.toFixed(2) + '" fill="none" ' +
        'stroke="rgba(255,255,255,.05)" stroke-width="' + w.toFixed(2) + '"/>';
      rings += '<circle cx="100" cy="100" r="' + (r + w).toFixed(2) + '" fill="none" ' +
        'stroke="rgba(0,0,0,.26)" stroke-width="' + w.toFixed(2) + '"/>';
    }
    var svg = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 200">' +
      '<path d="' + d.join('') + '" fill="none" stroke="rgba(255,255,255,.009)" stroke-width="1"/>' +
      rings +
      '</svg>';
    /* url() 内用单引号：这个串会拼进 style="background-image:..." 的双引号属性里，
       用双引号会提前闭合属性、整段被截断成 background-image:url( */
    return "url('data:image/svg+xml;utf8," + encodeURIComponent(svg) + "')";
  })();

  function lyricHTML() {
    var m = S.music;
    var it = m.cur >= 0 ? m.queue[m.cur] : null;
    var lines;
    /* 对唱版式：只要出现「男：/女：」标记，整块歌词切成双列说话——
       男声贴左缘、女声贴右缘，两边向中间靠拢；「合：」居中。
       没有标记的歌（独唱）按参考图左对齐成一块。 */
    var duetMode = false;
    if (m.lines.length) {
      lines = m.lines.map(function (l, i) {
        var s = String(l.s == null ? '' : l.s);
        var who = '';
        /* 2026-10-30：「男：/女：/合：」只用来判定版式，显示前必须剥掉 ——
           标签留在行首会把男声的首字顶开，左对齐的锚点就偏了一截；
           而且很多歌并不是真对唱，屏幕上顶着「男/女」很出戏。 */
        var tag = /^[\s\u3000]*(男声?|男|女声?|女|合唱?|齐)[\s\u3000]*[:：][\s\u3000]*/;
        var hit = s.match(tag);
        if (hit) {
          if (/^男/.test(hit[1])) { who = ' is-male'; duetMode = true; }
          else if (/^女/.test(hit[1])) { who = ' is-female'; duetMode = true; }
          else { who = ' is-duet'; }
          s = s.slice(hit[0].length);
        }
        return '<div class="lc-line' + who + (i === m.line ? ' is-on' : '') + '">' + esc(s) + '</div>';
      }).join('');
    } else {
      lines = '<div class="lc-line is-on">' +
        (m.lyricText ? '纯音乐，请欣赏' : '正在加载歌词…') + '</div>';
    }
    var cov = m.cover ? (' style="background-image:url(\'' + m.cover + '\')"') : '';
    /* 纯净全屏：唱片 + 唱臂 + 歌词，没有任何按钮。
       出口只有遥控返回键（goBack → closeOverlay）；
       lc-back 留在 DOM 里但 CSS 隐形成 .is-ghost —— 焦点引擎需要一个落点，
       空选择器会把焦点塞给浮层后面的列表页。OK 键按在它上面 = 返回，和 back 等效。 */
    return '<div class="overlay is-lyric" id="overlay-lyric">' +
      '<div class="lc2-wall' + (m.cover ? ' has-pic' : '') + '" id="lc2-wall"' + cov + '></div>' +
      /* 底部音阶律动：连续波浪，垫在半透明遮罩后面当「呼吸的底光」。
         跨域音频拿不到 FFT（AnalyserNode 会把流静音），用播放态驱动的合成波。 */
      '<canvas class="lc2-wave" id="lc2-wave"></canvas>' +
      '<div class="lc2-veil"></div>' +
      '<div class="lc2-left">' +
        /* 先唱片后唱臂：唱针落下时要压在黑胶上面（DOM 序决定层叠） */
        '<div class="lc2-disc' + (m.playing ? '' : ' is-paused') + '" id="lc2-disc">' +
          '<div class="lc2-spokes" style="background-image:' + DISC_SPOKES_URI + '"></div>' +
          '<div class="lc2-art' + (m.cover ? ' has-pic' : '') + '" id="lc2-art"' + cov + '>' +
            (m.cover ? '' : icon('disc')) + '</div>' +
        '</div>' +
        '<div class="lc2-arm' + (m.playing ? '' : ' is-up') + '" id="lc2-arm">' + armSVG() + '</div>' +
      '</div>' +
      '<div class="lc2-right' + (duetMode ? ' is-duet' : '') + '">' +
        '<div class="lc2-head">' +
          '<div class="lc2-name">' + esc(it ? it.name : '未在播放') + '</div>' +
          '<div class="lc2-artist">' + esc(it ? it.artist : '') + '</div>' +
        '</div>' +
        '<div class="lc2-lyr"><div class="lc-scroll' + (duetMode ? ' is-duet' : '') + '" id="lc-scroll">' + lines + '</div></div>' +
      '</div>' +
      /* 2026-10-30：这枚隐形落点原来绑的是 close-overlay（OK = 返回）。
         用户要求「全屏歌词里按遥控中键暂停/再按播放」，改成 lyric-toggle；
         退出仍然走遥控返回键 / 系统返回（goBack → closeOverlay），两边不冲突。 */
      '<button class="lc-back is-ghost" data-focusable data-action="lyric-toggle">' + icon('pause') + '</button>' +
    '</div>';
  }

  /* ---------- 弯唱臂 SVG（v18 · 按参考图逐像素实测重画）----------
     轴心球 → 上段近垂直、下段折弯的管 → 细长唱头，整根绕球心旋转：
     播放 = 搭在胶片上，暂停 = 绕球心向外摆起。 */
  function armSVG() {
    /* v19 · 按「全屏图 + 唱片特写」两张参考图逐像素实测重画
       （盘径 574px 记作 100 单位，盘心 = (50,80)，1 单位 = 1% 盘径）：
       · 轴心球 ø5.2，球心在盘心正上方 1.53R（高出盘沿 0.53R）→ (51.0,3.7)
       · 管 ø1.8：从球下方近乎垂直起步，中段一个小反弯，再斜 38° 甩向唱头；
         控制点是参考图中心线 14 个采样点做最小二乘拟合出来的
       · 唱头 = 薄板（ø2.7、长 9.4）+ 端头略宽的「唱片夹」（ø3.5、长 5），
         接头处一个深色方孔，夹子上一条很淡的横槽 —— 和特写图一致
       · 落针点 0.86R ≈ 1 点钟方向；暂停时绕球心逆时针 24° 抬到盘外（1.2R）
       · 底下垫一层加宽 1.6 单位的 20% 黑描边当投影（不用 blur：老 WebView 丢 filter）
       · ⚠ v25 修接缝：管末端原本落在 (71.6,41.8)，换算到唱头局部坐标是 (8.4,-0.3)——
         已经插进「唱片夹」(x 7.4~12.4) 里，细管(ø1.8)戳进粗夹(ø3.5)还偏上 0.3，
         看着就是「没接上、歪了」。现收到薄板中段 (局部 2.5,0)：正好套进薄板、
         沿管中心线，前后都有唱头延伸（右长左短），和参考图「管套入唱头」一致。 */
    var TUBE = 'M 51.4 6.2 C 55.7 25.7, 54.2 28.3, 66.8 38.4';
    var HEAD_T = 'translate(64.8 36.9) rotate(38)';
    var SHADOW = 'translate(.5 1.0)';
    return '<svg viewBox="0 0 100 130" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">' +
      /* 投影层：同形状、加宽、压暗 */
      '<g ' + SHADOW + '>' +
        '<path d="' + TUBE + '" fill="none" stroke="rgba(0,0,0,.20)" stroke-width="3.4" stroke-linecap="round"/>' +
        '<g transform="' + HEAD_T + '" fill="rgba(0,0,0,.20)" stroke="rgba(0,0,0,.20)" stroke-width="1.1">' +
          '<rect x="-2" y="-1.35" width="9.4" height="2.7" rx=".8"/>' +
          '<rect x="7.4" y="-1.75" width="5" height="3.5" rx=".9"/>' +
        '</g>' +
        '<circle cx="51" cy="3.7" r="3.4" fill="rgba(0,0,0,.20)"/>' +
      '</g>' +
      /* 管 */
      '<path d="' + TUBE + '" fill="none" stroke="#ffffff" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/>' +
      /* 唱头：薄板(管套入) + 唱片夹(略厚) + 淡分割线 + 前端深色唱针座
         ⚠ 分割线放在薄板/夹子交界处，别放在管末端——否则管像被一道黑线「切断」 */
      '<g transform="' + HEAD_T + '">' +
        '<rect x="-2" y="-1.35" width="9.4" height="2.7" rx=".8" fill="#ffffff"/>' +
        '<rect x="7.4" y="-1.75" width="5" height="3.5" rx=".9" fill="#ffffff"/>' +
        '<rect x="-.4" y="-1.35" width="1.45" height="1.25" rx=".3" fill="#26262c"/>' +
        '<rect x="7.15" y="-1.6" width=".5" height="3.2" fill="rgba(0,0,0,.26)"/>' +
        '<rect x="10.55" y="-1.35" width=".38" height="2.7" fill="rgba(0,0,0,.22)"/>' +
      '</g>' +
      /* 轴心球 */
      '<circle cx="51" cy="3.7" r="2.6" fill="#ffffff"/>' +
      '</svg>';
  }

  /** 只换胶片圆心和背景墙那张图，不重画整页 —— 重画会把唱片的旋转动画重置掉 */
  function paintLyricArt() {
    var m = S.music;
    var art = document.getElementById('lc2-art');
    if (!art) return;
    var wall = document.getElementById('lc2-wall');
    var css = m.cover ? ('url("' + m.cover + '")') : '';
    art.style.backgroundImage = css;
    art.classList.toggle('has-pic', !!m.cover);
    if (wall) {
      wall.style.backgroundImage = css;
      wall.classList.toggle('has-pic', !!m.cover);
      /* 磨砂墙：canvas 预糊化（CSS blur 在老 WebView 上会被静默丢弃，不可靠） */
      if (m.cover) frostWall(wall, m.cover);
      else { wall.innerHTML = ''; frostUrl = ''; }
    }
    /* 封面是晚到的（网络回来才有）：背景变了，深/白字也要跟着重判 */
    applyLyricTheme();
  }

  /* ---------- 磨砂玻璃背景墙 ----------
     把封面缩到 32x18 再平滑放大：下采样本身就把细节抹掉了，
     放大靠浏览器双线性插值补成柔雾。不依赖 CSS filter（Mali-G51 上全屏
     blur 会被丢），不读像素（跨域图床画进 canvas 只污染导出、不污染显示）。 */
  var frostUrl = '';
  /**
   * 磨砂背景墙（2026-10-30 重写）。
   *
   * 以前固定 32x18（后来 360x216）就交给 CSS 放大，等于「把封面缩小再拉大」——
   * 结构还在，一眼就认出是哪张专辑图（用户原话：要看不出来是那张图）。
   * 现在画布跟随墙的实际显示尺寸（480~1024 宽），模糊用 canvas 的 ctx.filter
   * 做（Skia 实现，不依赖 imageSmoothingEnabled），再把颜色推浓、压暗角。
   *   ① 饱和度混合：把颜色推浓一点，像参考图那样是「一片色氛」而不是灰雾；
   *   ② 径向压暗：中间亮、四周沉下去，字压在上面才清楚（参考图的暗角）。
   * 不读像素（跨域图床画进 canvas 会污染、getImageData 直接抛），
   * 也不依赖 CSS filter（Mali-G51 上全屏 blur 会被静默丢掉）。
   */
  var frostBright = null;
  /* 自检计数：真机上看 window.__frostDbg 就知道卡在哪一步（calls→loads→drew） */
  var frostDbg = { calls: 0, loads: 0, errors: 0, drew: 0, path: '', err: '' };
  window.__frostDbg = frostDbg;

  /* canvas 自带的 ctx.filter 能不能真的生效（2026-10-30）：
     兼容模式下 CSS filter 被全局关掉，只剩这张烘焙图撑场面。旧链路
     「10x6 → 60x36 → 360x216」靠 imageSmoothingEnabled 做平滑放大，
     部分 WebView（MuMu 这类软件渲染的）会退化成最近邻 —— 整面墙变成
     一格一格的方块马赛克。所以先探一次 ctx.filter 的真实能力：
     1px 黑点画在白底上，滤过之后中心应变成浅灰，没滤过仍是纯黑。 */
  var frostFilterOK = null;
  function canvasFilterSupported() {
    if (frostFilterOK !== null) return frostFilterOK;
    frostFilterOK = false;
    try {
      var c = document.createElement('canvas');
      c.width = c.height = 8;
      var x = c.getContext('2d');
      if (!x || !('filter' in x)) return frostFilterOK;
      x.fillStyle = '#fff';
      x.fillRect(0, 0, 8, 8);
      x.filter = 'blur(3px)';
      x.fillStyle = '#000';
      x.fillRect(3, 3, 1, 1);
      x.filter = 'none';
      var d = x.getImageData(3, 3, 1, 1).data;
      frostFilterOK = d[0] > 60;
    } catch (e) { frostFilterOK = false; }
    return frostFilterOK;
  }
  function frostWall(wall, url, bright) {
    frostDbg.calls++;
    if (frostUrl === url && frostBright === bright && wall.querySelector('.lc2-frost')) return;
    frostUrl = url;
    frostBright = !!bright;
    var img = new Image();
    img.onerror = function () { frostDbg.errors++; frostDbg.err = 'onerror'; };
    img.onload = function () {
      frostDbg.loads++;
      if (frostUrl !== url) return;         /* 已经切歌了，丢弃 */
      var cur = document.getElementById('lc2-wall');
      if (!cur) return;                     /* 歌词页已经关了 */
      try {
        var iw = img.width || 1, ih = img.height || 1;
        /* 按 16:9 居中裁切，先把封面切成和屏幕同比例的方图 */
        var tr = 16 / 9, sr = iw / ih, sw, sh, sx, sy;
        if (sr > tr) { sh = ih; sw = ih * tr; sx = (iw - sw) / 2; sy = 0; }
        else { sw = iw; sh = iw / tr; sx = 0; sy = (ih - sh) / 2; }

        /* 画布尺寸跟着墙的实际大小走（wall 上有 scale(1.25)，
           getBoundingClientRect 拿到的是缩放后的显示尺寸）。
           为什么要跟到实际尺寸：兼容模式下 CSS blur 被全局关掉，这同时是
           唯一可见的图层。以前固定 360x216（更早是 32x18），被 CSS 拉到
           1300+ 宽时（放大 3~6 倍），老内核/软件渲染的插值一退化成最近邻
           就变成一格一格的方块马赛克（用户 2026-10-30 报的就是这个）。
           画布本身做到接近 1:1，就算插值再差，每个方块也只有 1~2 像素。 */
        var rect = cur.getBoundingClientRect();
        var W = Math.max(480, Math.min(1024, Math.round(rect.width || 960)));
        var H = Math.round(W * 9 / 16);
        var big = document.createElement('canvas');
        big.width = W; big.height = H;
        big.className = 'lc2-frost';
        var g = big.getContext('2d');

        if (canvasFilterSupported()) {
          /* 主路（2026-10-30）：先缩到 1/8 抹掉结构，再用 ctx.filter 做
             高斯模糊。走 Skia 的滤镜，不依赖 imageSmoothingEnabled，
             就算中间那步退化成了最近邻，大半径模糊也会把格子化成雾。
             外扩 15% 再画：模糊要吃画布外的源像素，不留余量四边会有
             一圈透明暗边（小于模糊半径就会露出来）。 */
          frostDbg.path = 'filter';
          var tw = Math.max(96, Math.round(W / 8)), th = Math.round(tw * 9 / 16);
          var tmp = document.createElement('canvas');
          tmp.width = tw; tmp.height = th;
          var tctx = tmp.getContext('2d');
          tctx.imageSmoothingEnabled = true;
          tctx.drawImage(img, sx, sy, sw, sh, 0, 0, tw, th);

          var ow = W * 1.15, oh = H * 1.15;
          /* 2026-10-30：brightness 从 .92 提到 1.0 —— 用户反馈全屏歌词背景太暗，
               烘焙这一步先不压亮度，剩下的对比度交给 .lc2-veil 和暗角控制 */
          g.filter = 'blur(' + Math.round(W * 0.05) + 'px) saturate(1.45) brightness(1)';
          g.drawImage(tmp, -(ow - W) / 2, -(oh - H) / 2, ow, oh);
          g.filter = 'none';
        } else {
          /* 兜底（老内核没有 ctx.filter）：递进下采样
             10x6 → 60x36 → 240x144 → W×H。每一跳最多放大 4 倍，
             就算全走最近邻，最后一跳的方块也只有 5px 左右。 */
          frostDbg.path = 'thumb';
          var c1 = document.createElement('canvas');
          c1.width = 10; c1.height = 6;
          var g1 = c1.getContext('2d');
          g1.imageSmoothingEnabled = true;
          g1.drawImage(img, sx, sy, sw, sh, 0, 0, 10, 6);

          var c2 = document.createElement('canvas');
          c2.width = 60; c2.height = 36;
          var g2 = c2.getContext('2d');
          g2.imageSmoothingEnabled = true;
          g2.drawImage(c1, 0, 0, 60, 36);

          var c3 = document.createElement('canvas');
          c3.width = 240; c3.height = 144;
          var g3 = c3.getContext('2d');
          g3.imageSmoothingEnabled = true;
          g3.drawImage(c2, 0, 0, 240, 144);

          g.imageSmoothingEnabled = true;
          g.drawImage(c3, 0, 0, W, H);
        }

        /* ① 颜色推浓：saturation 混合只改饱和度、不动色相，
              灰调封面也不会被染成怪色（老 WebView 不支持就静默跳过） */
        try {
          g.globalCompositeOperation = 'saturation';
          g.fillStyle = 'hsla(28, 95%, 50%, .55)';
          g.fillRect(0, 0, W, H);
          g.globalCompositeOperation = 'source-over';
        } catch (e1) { g.globalCompositeOperation = 'source-over'; }

        if (bright) {
          /* 亮封面（整体亮度 >= 145）：文字走深色，背景就得提亮而不是压暗，
             否则深字压深底，屏幕直接糊成一片。 */
          g.fillStyle = 'rgba(255,255,255,.30)';
          g.fillRect(0, 0, W, H);
        } else {
          /* ② 暗角：中间亮 / 四周沉，歌词和唱片压在上面才立得住
             2026-10-30：用户要背景亮一些，暗角从 .22/.62 收到 .14/.44，
             只留「四周稍微沉一点」的层次，不再把边缘压黑 */
          var rg = g.createRadialGradient(W * .36, H * .44, H * .14, W * .5, H * .5, W * .69);
          rg.addColorStop(0, 'rgba(0,0,0,0)');
          rg.addColorStop(0.55, 'rgba(0,0,0,.14)');
          rg.addColorStop(1, 'rgba(0,0,0,.44)');
          g.fillStyle = rg;
          g.fillRect(0, 0, W, H);
        }

        cur.innerHTML = '';
        cur.appendChild(big);
        frostDbg.drew++;
      } catch (e) {
        /* 画不出来就保持原图，不致命；但把原因记下来，真机有据可查 */
        frostDbg.err = 'draw:' + ((e && e.message) || e);
      }
    };
    img.src = url;
  }

  /** 歌词滚动：把当前行顶到可视区中间偏上，跟着唱。
      顺带同步唱臂：播放时搭在唱片上，暂停时抬起。 */
  var lcLastPlaying = null;
  function paintLyricTick() {
    var m = S.music;
    var scroll = document.getElementById('lc-scroll');
    if (lcLastPlaying !== m.playing) {
      lcLastPlaying = m.playing;
      var disc = document.getElementById('lc2-disc');
      if (disc) disc.classList.toggle('is-paused', !m.playing);
      var arm = document.getElementById('lc2-arm');
      if (arm) arm.classList.toggle('is-up', !m.playing);
    }
    if (!scroll) return;
    var idx = PM().lineAt(m.lines, m.t * 1000);
    if (idx !== m.line) {
      /* 换行 = 一次「唱到这一句」的冲击，底光跟着抬一下 —— 这是最便宜也最像
         「跟着歌词跳」的信号（真 FFT 拿不到：跨域音频接 WebAudio 会静音）。 */
      if (m.playing && idx >= 0 && m.line >= 0) lcWaveHit = 1;
      m.line = idx;
      var nodes = scroll.children;
      for (var i = 0; i < nodes.length; i++) {
        if (i === idx) nodes[i].classList.add('is-on');
        else nodes[i].classList.remove('is-on');
      }
    }
    if (idx < 0 || !scroll.children.length) return;
    var line = scroll.children[idx];
    if (!line) return;
    var box = scroll.parentNode.clientHeight || 0;
    /* 当前行落在歌词区 38% 高度处 —— 对应参考图里当前行在整屏 46% 的位置
       （歌词区 13%~99%：13 + 0.38 × 86 ≈ 46），上面露 3 行、下面露 4~5 行 */
    var y = line.offsetTop + line.offsetHeight / 2 - box * 0.38;
    if (y < 0) y = 0;
    scroll.style.transform = 'translate3d(0,' + (-y) + 'px,0)';
  }

  /* ---------- 歌词页顶部歌名区：3 秒无操作自动收起 ----------
     收起后整列歌词上移占满屏高（参考图里就是纯歌词，没有歌名）；
     任何遥控按键把它唤回来，重新计 3 秒。 */
  var lyricRestTimer = 0;
  function lyricRestHide() {
    var ov = document.getElementById('overlay-lyric');
    if (!ov) return;
    ov.classList.add('is-resting');
    paintLyricTick();          /* 歌词区高度变了，重新把当前行居中 */
  }
  function lyricRestShow() {
    var ov = document.getElementById('overlay-lyric');
    if (!ov) return;
    ov.classList.remove('is-resting');
    if (lyricRestTimer) clearTimeout(lyricRestTimer);
    lyricRestTimer = setTimeout(function () {
      lyricRestTimer = 0;
      if (S.overlay !== 'lyric') return;
      lyricRestHide();
      setTimeout(paintLyricTick, 480);   /* 过渡结束后再校一次位 */
    }, 3000);
  }
  function lyricRestCancel() {
    if (lyricRestTimer) { clearTimeout(lyricRestTimer); lyricRestTimer = 0; }
  }

  /* ---------- 歌词页自动弹出：空闲 10 秒后弹回来 ----------
     条件：正在播放、在音乐页、没有任何浮层。任何遥控按键都会重置这 10 秒；
     用户按返回退出歌词页后，同一首歌不再自动弹回（切歌才重新武装）。 */
  var lyricAutoTimer = 0;
  var lyricAutoBack = -1;
  var lyricAutoDue = 0;

  function lyricAutoFire() {
    lyricAutoTimer = 0;
    if (S.route === 'music' && !S.stack.length && S.music.playing && S.music.cur >= 0) {
      openOverlay('lyric');
    }
  }
  function lyricAutoSchedule(ms) {
    if (lyricAutoTimer) { clearTimeout(lyricAutoTimer); lyricAutoTimer = 0; }
    lyricAutoDue = Date.now() + ms;
    lyricAutoTimer = setTimeout(lyricAutoFire, ms);
  }
  /* 播放开始 = 只「起步」一次。以前这里每次都 clearTimeout 再重排，
     而这台机器上音频卡顿重连会反复触发 playing（实测 5 秒一次），
     倒计时被一路刷新，10 秒永远到不了 —— 用户看到的就是「自动进歌词没生效」。
     现在：同一首歌已经在倒计时就直接返回，只有用户按键（lyricAutoTouch）才重新计时。 */
  function lyricAutoArm() {
    if (lyricAutoBack === S.music.cur) return;
    if (lyricAutoTimer) return;
    lyricAutoSchedule(10000);
  }
  function lyricAutoCancel() {
    if (lyricAutoTimer) { clearTimeout(lyricAutoTimer); lyricAutoTimer = 0; }
    lyricAutoDue = 0;
  }
  function lyricAutoTouch() {
    if (S.music.playing) lyricAutoSchedule(10000);
    else lyricAutoCancel();
  }

  /* ---------- 底部音阶律动 ----------
     密集台阶式音阶：12px 宽、5px 间距的方柱，高度按三层正弦叠加采样后
     量化到 4px 一档 —— 远看是涌动的浪，近看是一格一格的台阶。
     画在 veil 之前（DOM 序），所以天然被半透明遮罩压暗一档。
     暂停时振幅平滑缩到 8%，柱子躺平但不停转 —— 完全静止反而像死了。 */
  var lcWaveRAF = 0;
  var lcWaveAmp = 0.1;
  var lcWaveSeed = 1;      /* 每首歌一个种子：波形频率 / BPM 都不同 */
  var lcWaveHit = 0;       /* 歌词换行时的冲击，指数衰减 */
  var lc2SpinDeg = 0;
  var lcSpinLast = 0;
  var lcDiscRAF = 0;              /* 兼容模式专用的胶片心跳（见 lcDiscStart） */
  var lcDiscLast = 0;
  var lcWaveGrad = null;          /* 渐变每帧重建是最贵的开销之一 —— 尺寸不变就复用 */
  var lcWaveGradH = 0;
  var lcWaveLastDraw = 0;         /* 画布上一次重绘的时间戳（限帧用，见 frame） */
  var lcWavePts = new Array(80);
  var lcSmT = 0;                  /* v26 平滑时钟基准：m.t 只在 timeupdate(~4Hz) 更新，直接当相位会一顿一顿 */
  var lcSmWall = 0;

  /* ---------- 兼容模式的胶片转动 ----------
     胶片原本只由律动那条 rAF 循环逐帧推 transform（见 frame() 里的 lc2-disc），
     而兼容模式为省 CPU 把整个循环关掉了 —— 连胶片一起停住，用户看到的
     就是「兼容模式下全屏歌词里的胶片不转」。
     这里补一条极轻的心跳：只改一个 transform、完全不碰 canvas。
     2026-10-30：原来是 setInterval 60ms（约 16fps），用户反馈「转得非常卡」。
     换成 rAF：一帧只写一次 transform（合成器直接改矩阵，不重排不重绘），
     和完整模式同一个转速（18 秒一圈），画质/流畅度都不降级；
     隐藏时浏览器自动停 rAF，比定时器更省。 */
  function lcDiscStart() {
    if (lcDiscRAF) return;
    lcDiscLast = 0;
    function step(now) {
      var disc = document.getElementById('lc2-disc');
      if (!disc) {                     /* 歌词浮层关了：心跳自杀 */
        cancelAnimationFrame(lcDiscRAF);
        lcDiscRAF = 0;
        lcDiscLast = 0;
        return;
      }
      var dt = lcDiscLast ? Math.min(now - lcDiscLast, 250) : 16.7;
      lcDiscLast = now;
      if (S.music.playing) lc2SpinDeg = (lc2SpinDeg + dt * 0.02) % 360;
      disc.style.transform = 'rotate(' + lc2SpinDeg.toFixed(2) + 'deg)';
      lcDiscRAF = requestAnimationFrame(step);
    }
    lcDiscRAF = requestAnimationFrame(step);
  }
  function lcDiscStop() {
    if (lcDiscRAF) { cancelAnimationFrame(lcDiscRAF); lcDiscRAF = 0; }
    lcDiscLast = 0;
  }

  function lcWaveStart() {
    /* 兼容模式不跑：这条约 60fps 的 canvas 动画每帧都要重画整条带
       （clear + 渐变填充 + 64 点折线），还要逐帧给唱盘推 transform。
       极米这类 Chromium 62 的机器上，它是全屏播放页最贵的一层；
       兼容模式只保留静态底光，省下来的帧全给视频解码。 */
    if (fxLevel() === 'low') {
      var cvLow = document.getElementById('lc2-wave');
      if (cvLow) cvLow.style.display = 'none';
      lcDiscStart();          /* 波形省掉，但胶片还得转 */
      return;
    }
    lcDiscStop();             /* 完整模式由下面的 rAF 逐帧推，别让两条线同时写 transform */
    if (lcWaveRAF) return;
    var lastT = 0;
    function frame(now) {
      var t0 = window.performance ? performance.now() : 0;
      var cv = document.getElementById('lc2-wave');
      if (!cv) { lcWaveRAF = 0; return; }   /* 浮层关了，循环自杀 */
      /* 播放中切到兼容模式：立刻停，别让隐藏的 canvas 继续算；
         胶片交给 lcDiscStart 的轻心跳继续转（同一颗唱盘，不能停） */
      if (fxLevel() === 'low') {
        cv.style.display = 'none';
        lcWaveRAF = 0;
        lcDiscStart();
        return;
      }
      var m = S.music;
      var dt = lastT ? Math.min(now - lastT, 64) : 16.7;
      /* 转速单独用「真实经过时间」算：dt 被夹在 64ms 是为了缓动别跳变，
         但夹住之后掉帧时转速会跟着变慢（96s 才转一圈）。这里单独记一份。 */
      var dtSpin = lcSpinLast ? Math.min(now - lcSpinLast, 250) : 16.7;
      lcSpinLast = now;
      lastT = now;

      /* 胶片转动：帧率无关的匀速。
         ⚠ v23 修正：这里原来是 0.2727°/ms —— 那是 1.3 秒一圈（转速 273°/s），
         黑胶看着像要起飞。真实唱机 33⅓ 转是 1.8 秒一圈，但那在电视上也太抢眼；
         现在按 18 秒一圈（0.02°/ms）当氛围转动，肉眼能看出在转、又不晃眼。 */
      var disc = document.getElementById('lc2-disc');
      if (disc) {
        if (m.playing) lc2SpinDeg = (lc2SpinDeg + dtSpin * 0.02) % 360;
        disc.style.transform = 'rotate(' + lc2SpinDeg.toFixed(2) + 'deg)';
      }

      /* 2026-10-30：底光按约 30fps 重画。
         它是整屏面积最大的一块逐帧填充（clear + 渐变 + 64 点折线），波形本身
         却是低频正弦，60fps 和 30fps 肉眼看不出差别，但填充量差一倍 ——
         完整模式在极米上「非常卡」，一半的帧预算是这块吃掉的。
         唱片转动在上面已经按每帧写过 transform（合成器改矩阵，几乎零成本），
         所以这里早退不影响转动，也不用重排 rAF 链。 */
      if (now - lcWaveLastDraw < 33) { lcWaveRAF = requestAnimationFrame(frame); return; }
      /* 缓动用「两次重绘之间的真实间隔」（≈33ms），不是两次 rAF 的间隔，
         否则振幅收敛和换句冲击的衰减都会慢一倍 */
      var dtDraw = lcWaveLastDraw ? Math.min(now - lcWaveLastDraw, 66) : 16.7;
      lcWaveLastDraw = now;

      var W = cv.clientWidth, H = cv.clientHeight;
      if (!W || !H) { lcWaveRAF = requestAnimationFrame(frame); return; }
      /* 底光本来就是糊的，不必 1:1 像素画：横向压到 1/3 交给浏览器拉伸，
         每帧填充面积降到 1/9 —— 这台机器从「PPT」回到顺滑的关键。 */
      var cw = Math.max(180, Math.round(W / 4));
      if (cv.width !== cw || cv.height !== H) {
        cv.width = cw; cv.height = H;
        lcWaveGrad = null;
      }
      var ctx = cv.getContext('2d');
      ctx.clearRect(0, 0, cw, H);
      if (document.hidden) { lcWaveRAF = requestAnimationFrame(frame); return; }

      /* 振幅缓动按 dt 归一：掉帧时不会「一段一段爬」 */
      var target = m.playing ? 1 : 0.06;
      lcWaveAmp += (target - lcWaveAmp) * (1 - Math.pow(0.86, dtDraw / 16.7));

      /* ---------- v23 · 律动真正跟着歌走 ----------
         病根：相位跑的是 now/1000（墙钟），跟音乐一点关系没有 ——
         所以暂停时它还在动，每首歌长得一模一样，看着就是「原地循环同一段波」。
         现在三件事一起改：
           ① 相位用音频时钟 m.t：暂停即冻结，拖动进度波也跟着跳；
           ② 每首歌有自己的种子 lcWaveSeed → 波形频率、滚动速度、BPM 都不一样，
              换歌一定变样，不可能两首歌同款；
           ③ 电平 = 节拍函数（BPM 由种子定）+ 歌词换行冲击 lcWaveHit（0.2s 衰减）
              + 8~15 秒的「主歌/副歌」能量起伏，所以它跟着歌词和拍子在跳。 */
      /* ---------- v26 · 平滑时钟（修「卡」）----------
         m.t 只在 timeupdate 里更新，浏览器 timeupdate 约 4Hz —— 直接拿来当相位，
         波每 250ms 跳一格，看着就是「卡、不流畅」。两次 timeupdate 之间用墙钟
         线性外推：播放时逐帧连续增长，暂停冻结，拖动进度时 m.t 跳变、自动重锚。 */
      var nowWall = window.performance ? performance.now() : 0;
      var ts;
      if (m.playing) {
        if (m.t !== lcSmT) { lcSmT = m.t; lcSmWall = nowWall; }
        ts = Math.max(0, lcSmT + (nowWall - lcSmWall) / 1000);
      } else {
        lcSmT = m.t || 0; lcSmWall = nowWall; ts = lcSmT;
      }
      var seed = lcWaveSeed;
      var bpm = 72 + (seed % 58);
      var ph = ts * (bpm / 60) * 6.28318;
      var beat = 0.30
        + 0.55 * Math.pow(Math.abs(Math.sin(ph)), 6)
        + 0.32 * Math.pow(Math.abs(Math.sin(ph / 2)), 10);
      var sway = 0.78 + 0.22 * Math.sin(ts * (0.42 + (seed % 5) * 0.03) + (seed % 11));
      lcWaveHit *= Math.pow(0.5, dtDraw / 190);
      if (lcWaveHit < 0.002) lcWaveHit = 0;
      var lvl = m.playing ? (sway * (beat + 1.25 * lcWaveHit)) : 0.55;
      if (lvl > 1.45) lvl = 1.45;          /* 冲击叠太多会顶成一面白墙 */
      var top0 = H * 0.62;
      /* 幅度只给 6% 屏高：它是一条「底光」，不是主体。
         之前 34% 直接把下半屏刷成一块白色，看着像曝光过度；8% 仍偏明显 → 收到 6%。
         ⚠ v24：这里的 H 是画布条带高度，不是屏幕高度；振幅一律按视口高度算。 */
      var vh = window.innerHeight || 720;
      var amp = vh * 0.06 * lcWaveAmp * lvl;

      var f1 = 3.1 + (seed % 9) * 0.27;
      var f2 = 7.4 + (seed % 5) * 0.51;
      var f3 = 1.6 + (seed % 7) * 0.19;
      var v1 = 0.85 + (seed % 13) * 0.055;
      var v2 = -(0.62 + (seed % 4) * 0.21);
      var v3 = 0.40 + (seed % 3) * 0.13;
      var N = 64, step = cw / N;
      for (var i = 0; i <= N; i++) {
        var u = i / N;
        lcWavePts[i] = top0 - amp * (
          Math.sin(u * f1 + ts * v1) * 0.55 +
          Math.sin(u * f2 - ts * v2) * 0.26 +
          Math.sin(u * f3 + ts * v3 + 1.7) * 0.19);
      }

      /* 渐变只建一次（顶透明→底渐亮），亮度靠 globalAlpha 调 */
      if (!lcWaveGrad || lcWaveGradH !== H) {
        var g = ctx.createLinearGradient(0, H * 0.18, 0, H);
        /* v26：去掉第二层叠影 + 描边后，单层已比原来淡一半；渐变峰值维持 .46，
           这样是「淡淡的底光」而不是「几乎看不见」 */
        g.addColorStop(0, 'rgba(255,255,255,0)');
        g.addColorStop(0.45, 'rgba(255,247,240,.10)');
        g.addColorStop(0.85, 'rgba(255,247,240,.30)');
        g.addColorStop(1, 'rgba(255,250,244,.46)');
        lcWaveGrad = g;
        lcWaveGradH = H;
      }

      /* v26：单层填充，不再叠第二层、也不描边 —— 用户要「淡一点、边缘别描边」 */
      var a0 = 0.46 * Math.min(1, lcWaveAmp);
      ctx.globalAlpha = a0;
      ctx.fillStyle = lcWaveGrad;
      ctx.beginPath();
      ctx.moveTo(0, lcWavePts[0]);
      for (var k = 1; k <= N; k++) ctx.lineTo(k * step, lcWavePts[k]);
      ctx.lineTo(cw, H + 8);
      ctx.lineTo(0, H + 8);
      ctx.closePath();
      ctx.fill();
      ctx.globalAlpha = 1;

      /* 自检计数：真机上直接读 __possiWavePerf 就知道还在不在掉帧 */
      var pf = window.__possiWavePerf || (window.__possiWavePerf = { frames: 0, long: 0, gap: 0 });
      pf.frames++;
      if (dt > 34) pf.long++;
      if (dt > pf.gap) pf.gap = dt;
      pf.cost = (pf.cost || 0) + ((window.performance ? performance.now() : 0) - t0);

      lcWaveRAF = requestAnimationFrame(frame);
    }
    lcWaveRAF = requestAnimationFrame(frame);
  }

  /* ---------- 封面亮度 → 文字自动反色 ----------
     网易云图床不带 CORS 头，网页里 canvas 一读就污染，拿不到像素；
     原生 imgLumaAsync 把封面缩到 8x8 算平均亮度回传，这里按阈值切深字。 */
  var lumaCache = {};
  var lumaSeq = 0;
  var lumaPending = {};
  window.__possiLumaDone = function (id, v) {
    var slot = lumaPending[id];
    if (!slot) return;
    delete lumaPending[id];
    clearTimeout(slot.timer);
    var n = parseInt(v, 10);
    if (isNaN(n)) { slot.reject(new Error(String(v))); return; }
    lumaCache[slot.url] = n;
    slot.resolve(n);
  };
  function coverLuma(url) {
    if (!url) return Promise.resolve(-1);
    if (lumaCache[url] !== undefined) return Promise.resolve(lumaCache[url]);
    var native = window.PossiNative;
    if (!native || !native.imgLumaAsync) return canvasLuma(url);
    return new Promise(function (resolve) {
      var id = 'luma' + (++lumaSeq);
      lumaPending[id] = {
        url: url, resolve: resolve,
        timer: setTimeout(function () { delete lumaPending[id]; resolve(canvasLuma(url)); }, 9000)
      };
      native.imgLumaAsync(url, id);
    }).catch(function () { return canvasLuma(url); });
  }
  /* 网页侧兜底：带 CORS 的图床能用 canvas 直接读像素（网易云无 CORS 才走原生桥）。
     读失败/污染返回 -1，由上层维持白字兜底，不瞎猜。 */
  function canvasLuma(url) {
    return new Promise(function (resolve) {
      var img = new Image();
      img.crossOrigin = 'anonymous';
      img.onload = function () {
        try {
          var c = document.createElement('canvas');
          c.width = 8; c.height = 8;
          var g = c.getContext('2d');
          g.drawImage(img, 0, 0, 8, 8);
          var px = g.getImageData(0, 0, 8, 8).data;
          var lum = 0;
          for (var i = 0; i < px.length; i += 4) {
            lum += 0.2126 * px[i] + 0.7152 * px[i + 1] + 0.0722 * px[i + 2];
          }
          resolve(Math.round(lum / 64));
        } catch (e) {
          resolve(-1);   /* canvas 被 CORS 污染 → 回退白字 */
        }
      };
      img.onerror = function () { resolve(-1); };
      img.src = url;
    });
  }
  function applyLyricTheme() {
    var ov = document.getElementById('overlay-lyric');
    var m = S.music;
    if (!ov) return;
    if (!m.cover) { ov.classList.remove('is-bright'); return; }
    coverLuma(m.cover).then(function (lum) {
      /* -1 = 超时/无桥/canvas 污染：维持白字兜底，不瞎猜 */
      var cur = document.getElementById('overlay-lyric');
      if (!cur) return;
      var bright = lum >= 145;
      cur.classList.toggle('is-bright', bright);
      /* 亮/暗封面要两种底：亮封面提亮（配深字），暗封面压暗角（配白字） */
      var wall = document.getElementById('lc2-wall');
      if (wall && m.cover) frostWall(wall, m.cover, bright);
    });
  }


  /* ============================ 渲染：源仓库 ============================ */

  function apiHost(url) {
    var m = /^https?:\/\/([^\/]+)/i.exec(url || '');
    return m ? m[1] : '';
  }

  function sourceTabsHTML() {
    var cfg = S.source.config;
    var counts;
    if (!cfg) counts = ['未载入', '未载入'];
    else if (cfg.kind === 'repo') counts = [cfg.repos.length + ' 个子仓库', '未载入'];
    else counts = [cfg.sites.length + ' 个站点', cfg.lives.length + ' 个直播源'];
    function tab(view, label, sub) {
      return '<button class="src-tab' + (S.source.view === view ? ' is-current' : '') + '" ' +
        'data-focusable data-action="src-view" data-view="' + view + '">' +
        '<span class="st-name">' + label + '</span>' +
        '<span class="st-sub">' + sub + '</span>' +
      '</button>';
    }
    return '<div class="src-tabs">' +
      tab('sites', '点播站点', counts[0]) +
      tab('lives', '直播频道', S.source.view === 'channels' ? '正在浏览频道' : counts[1]) +
    '</div>';
  }

  function sourceRowsHTML() {
    var src = S.source;
    if (src.loading) {
      return '<div class="rl-empty">正在读取源仓库配置…</div>';
    }
    if (src.error) {
      var h = '<div class="src-error">' +
        '<div class="src-error-title">源仓库载入失败</div>' +
        '<div class="src-error-msg">' + esc(src.error) + '</div>' +
        '<button class="chip-btn" data-focusable data-action="src-refresh">重试</button>' +
        '</div>';
      if (src.candidates.length) {
        h += '<div class="src-cands-title">检测到 ' + src.candidates.length + ' 个真实配置，选中即用：</div>' +
          src.candidates.map(function (c, i) {
            var u = c && c.url ? c.url : String(c || '');
            var nm = c && c.name ? c.name : '';
            return '<button class="src-row" data-focusable data-action="src-candidate" ' +
              'data-url="' + esc(u) + '">' +
              '<span class="src-num">' + (i + 1) + '</span>' +
              '<span class="src-main"><span class="src-name">' + esc(nm || (u.length > 52 ? u.slice(0, 52) + '…' : u)) + '</span>' +
                '<span class="src-sub">' + esc(apiHost(u)) + '</span></span>' +
              '<span class="src-tag">使用</span>' +
            '</button>';
          }).join('');
      }
      return h;
    }
    var cfg = src.config;
    if (!cfg) {
      return '<div class="rl-empty">还没有载入源仓库<br>请先在设置中填写地址并刷新</div>' +
        '<button class="src-row" data-focusable data-action="src-refresh">' +
          '<span class="src-main"><span class="src-name">立即载入</span>' +
            '<span class="src-sub">' + esc(S.prefs.tvbox || '未配置地址') + '</span></span>' +
          '<span class="src-tag">刷新</span>' +
        '</button>';
    }

    if (cfg.kind === 'repo') {
      if (!cfg.repos.length) return '<div class="rl-empty">这个多仓里没有可用的子仓库</div>';
      return '<div class="src-cands-title">多仓配置 · 选择一个子仓库：</div>' +
        cfg.repos.map(function (r, i) {
          return '<button class="src-row" data-focusable data-action="src-candidate" ' +
            'data-url="' + esc(r.url) + '">' +
            '<span class="src-num">' + (i + 1) + '</span>' +
            '<span class="src-main"><span class="src-name">' + esc(r.name) + '</span>' +
              '<span class="src-sub">' + esc(apiHost(r.url)) + '</span></span>' +
            '<span class="src-tag">使用</span>' +
          '</button>';
        }).join('');
    }

    if (src.view === 'channels') {
      if (src.channelsLoading) return '<div class="rl-empty">正在解析直播频道…</div>';
      if (!src.channels.length) return '<div class="rl-empty">该直播源没有可用频道</div>';
      return src.channels.map(function (ch, i) {
        return '<button class="src-row" data-focusable data-action="live-play" ' +
          'data-name="' + esc(ch.name) + '" data-url="' + esc(ch.url) + '">' +
          '<span class="src-num">' + (i + 1) + '</span>' +
          '<span class="src-main"><span class="src-name">' + esc(ch.name) + '</span>' +
            '<span class="src-sub">' + esc(ch.group || '直播') + ' · ' + esc(apiHost(ch.url)) + '</span></span>' +
          '<span class="src-tag is-live">直播</span>' +
        '</button>';
      }).join('');
    }

    if (src.view === 'lives') {
      if (!cfg.lives.length) return '<div class="rl-empty">该配置没有直播源</div>';
      return cfg.lives.map(function (live, i) {
        return '<button class="src-row" data-focusable data-action="live-source-pick" ' +
          'data-key="' + esc(live.key) + '">' +
          '<span class="src-num">' + (i + 1) + '</span>' +
          '<span class="src-main"><span class="src-name">' + esc(live.name) + '</span>' +
            '<span class="src-sub">' + esc(apiHost(live.url)) + ' · 点击解析频道</span></span>' +
          '<span class="src-tag">直播源</span>' +
        '</button>';
      }).join('');
    }

    var site = activeSite();
    var builtin = API.builtinSites();
    /* 内置源放到列表最后：以前它排在最前面，一打开源面板焦点就落在「量子资源」，
       遥控一按就把饭太硬的站点顶掉了，看着像配置根本没生效 */
    var builtinBlock = '<div class="src-cands-title">内置直连源 · 配置站点都搜不到时兜底：</div>' +
      builtin.map(function (s, i) {
        /* 以前这里无条件画 ✓，不管当前选中的是不是它 */
        var isCur = site && site.key === s.key;
        return '<button class="src-row is-builtin' + (isCur ? ' is-current' : '') + '" data-focusable ' +
          'data-action="site-pick" data-key="' + esc(s.key) + '">' +
          '<span class="src-num">' + (i + 1) + '</span>' +
          '<span class="src-main">' +
            '<span class="src-name">' + esc(s.name) + (isCur ? '<i class="src-check">✓</i>' : '') + '</span>' +
            '<span class="src-sub">' + esc(apiHost(s.api)) + '</span>' +
          '</span>' +
          '<span class="src-tag is-ok">直连</span>' +
        '</button>';
      }).join('');

    if (!cfg.sites.length) {
      return '<div class="rl-empty">该配置没有可读取的点播站点</div>' + builtinBlock;
    }
    var spiderCount = 0;
    var body = cfg.sites.map(function (s, i) {
      /* 以前只有 CMS 站点会打 ✓，spider 站点切过去后列表里看不出来选中了谁 */
      var cur = site && site.key === s.key;
      if (s.kind === 'spider') spiderCount++;
      var tag, tagCls;
      if (s.kind === 'cms') { tag = s.searchable ? '直连' : '不可用'; tagCls = s.searchable ? ' is-ok' : ' is-off'; }
      else if (s.kind === 'spider') { tag = s.searchable ? '可搜' : '仅首页'; tagCls = s.searchable ? ' is-ok' : ' is-off'; }
      else { tag = 'JS 源'; tagCls = ' is-off'; }
      return '<button class="src-row' + (cur ? ' is-current' : '') + '" data-focusable ' +
        'data-action="site-pick" data-key="' + esc(s.key) + '">' +
        '<span class="src-num">' + (i + 1) + '</span>' +
        '<span class="src-main">' +
          '<span class="src-name">' + esc(s.name) + (cur ? '<i class="src-check">✓</i>' : '') + '</span>' +
          '<span class="src-sub">' + esc(s.note) + '</span>' +
        '</span>' +
        '<span class="src-tag' + tagCls + '">' + tag + '</span>' +
      '</button>';
    }).join('');
    var tip = '<div class="src-note">点一下即切换首页源。「可搜」= 首页 + 搜索都能用；' +
      '「仅首页」= 配置关了搜索，只能看推荐/分类；「JS 源」= drpy 脚本，本壳暂不支持。' +
      (spiderCount ? ' 配置里 ' + spiderCount + ' 个 spider 站点都由本地加固包解析，搜索时全部并发、谁先回来谁先上屏。' : '') +
      '</div>';
    return '<div class="src-cands-title">配置站点 · ' + cfg.sites.length + ' 个</div>' + body + tip +
      builtinBlock;
  }

  /* ---------------- 源配置中心 ----------------
     原来这里只有一张「TVBox 配置」的站点长列表（点播站点 / 直播频道两个页签），
     音乐源得再绕去 设置 → 音乐源 → 音源管理 才能管，扫码入口也散在两处。

     现在并成一套：顶部「视频源 / 音乐源」两个页签 ——
       · 视频源：源仓库增删切换、地址填写、扫码推送、重新载入、点播站点、直播频道
       · 音乐源：洛雪音源列表（启用/停用/删除）、扫码导入、重新载入
     设置里的「源配置」页和这个浮层共用同一份渲染，只有一层实现，不会两边不一样。 */
  function hubTabBtn(tab, label, sub, ic) {
    var cur = (S.source.hubTab === 'music' ? 'music' : 'video') === tab;
    return '<button class="hub-tab' + (cur ? ' is-current' : '') + '" ' +
      'data-focusable data-action="src-hub" data-tab="' + tab + '" data-key="hub-' + tab + '">' +
      '<span class="hub-tab-ic">' + icon(ic) + '</span>' +
      '<span class="hub-tab-main">' +
        '<span class="hub-tab-name">' + label + '</span>' +
        '<span class="hub-tab-sub">' + esc(sub) + '</span>' +
      '</span>' +
    '</button>';
  }

  /** 源仓库列表：一行一条，点名字即切换，右侧垃圾桶删除 */
  function hubReposHTML() {
    var list = repoList();
    if (!list.length) {
      return '<div class="hub-empty">还没有源仓库' +
        '<span>点「添加地址」填一个配置地址，或者「扫码导入」让手机把地址推上来</span></div>';
    }
    return '<div class="hub-repos">' + list.map(function (r) {
      var on = r.id === S.prefs.repoId;
      return '<div class="hub-row' + (on ? ' is-on' : '') + '">' +
        '<button class="hub-hit" data-focusable data-action="repo-switch" data-id="' + esc(r.id) + '">' +
          '<span class="hub-name">' + esc(r.name) + (on ? '<i class="hub-on">使用中</i>' : '') + '</span>' +
          /* 名称本来就是从域名取的，这时候再显示一遍地址等于重复，只有两者不同才补一行 */
          (shortUrl(r.url) && shortUrl(r.url) !== r.name
            ? '<span class="hub-sub">' + esc(shortUrl(r.url)) + '</span>'
            : '') +
        '</button>' +
        '<button class="hub-x" data-focusable data-action="repo-remove" data-id="' + esc(r.id) + '" ' +
          'aria-label="删除源仓库">' + icon('trash') + '</button>' +
      '</div>';
    }).join('') + '</div>';
  }

  /** 音乐源列表：沿用洛雪音源那套状态（可用 / 不可用 / 缺接口），点一行启停 */
  function hubLxRowsHTML() {
    var m = lxMgr();
    var st = m ? m.snapshot() : { items: [], loading: false, total: 0, done: 0, current: '', sources: [] };
    if (!st.items.length) {
      return '<div class="hub-empty">还没有导入音源' +
        '<span>点下面「扫码导入」，手机扫一下把洛雪音源的 .js 传上来</span></div>';
    }
    return '<div class="hub-repos">' + st.items.map(function (it) {
      var meta = [];
      if (it.keys && it.keys.length) {
        meta.push(it.keys.map(function (k) { return LX_KEY_NAME[k] || k; }).join('/'));
      }
      if (it.size) meta.push(fmtSize(it.size));
      if (!it.ok && it.error) meta.push(it.error);
      return '<div class="hub-row' + lxStatusClass(it) + '">' +
        '<button class="hub-hit" data-focusable data-action="lx-toggle" data-id="' + esc(it.id) + '">' +
          '<span class="lx-dot"></span>' +
          '<span class="hub-name">' + esc(it.name) + '</span>' +
          '<span class="hub-sub">' + esc(meta.join(' · ')) + '</span>' +
        '</button>' +
        '<span class="hub-state">' + lxStatusText(it) + '</span>' +
        '<button class="hub-x" data-focusable data-action="lx-del" data-id="' + esc(it.id) + '" ' +
          'aria-label="删除音源">' + icon('trash') + '</button>' +
      '</div>';
    }).join('') + '</div>';
  }

  function hubVideoHTML(compact) {
    var cfg = S.source.config;
    var state;
    if (S.source.loading) state = '正在读取…';
    else if (S.source.error) state = '载入失败';
    else if (cfg) state = cfg.sites.length + ' 站点 · ' + cfg.lives.length + ' 直播源';
    else state = '未载入';
    return '<div class="hub-sec">' +
        '<div class="hub-sec-h"><span>源仓库</span><span class="hub-sec-sub">' + esc(state) + '</span></div>' +
        hubReposHTML() +
        '<div class="hub-btns">' +
          '<button class="hub-btn is-main" data-focusable data-action="repo-add">' +
            icon('plus') + '<span>添加地址</span></button>' +
          '<button class="hub-btn" data-focusable data-action="repo-qr">' +
            icon('qr') + '<span>扫码导入</span></button>' +
          '<button class="hub-btn" data-focusable data-action="src-refresh">' +
            icon('refresh') + '<span>重新载入</span></button>' +
        '</div>' +
      '</div>' +
      (compact ? '' : sourceTabsHTML() +
        '<div class="src-body" id="src-body">' + sourceRowsHTML() + '</div>');
  }

  function hubMusicHTML() {
    var m = lxMgr();
    var st = m ? m.snapshot() : { items: [], loading: false, total: 0, done: 0, current: '', sources: [] };
    var keys = (st.sources || []).map(function (x) { return LX_KEY_NAME[x.key] || x.key; });
    var ok = 0;
    for (var i = 0; i < st.items.length; i++) if (st.items[i].ok) ok++;
    var sub;
    if (st.loading) sub = '正在载入 ' + st.done + '/' + st.total + ' · ' + (st.current || '');
    else if (!st.items.length) sub = '还没有导入音源';
    else sub = ok + ' 个可用' + (keys.length ? ' · 覆盖 ' + keys.join(' / ') : '');
    /* 扫码/重新载入必须常驻可见：21 个音源一多，按钮如果放在列表下面就被滚走了 */
    return '<div class="hub-sec hub-fill">' +
        '<div class="hub-sec-h"><span>音源</span><span class="hub-sec-sub">' + esc(sub) + '</span></div>' +
        '<div class="hub-btns">' +
          '<button class="hub-btn is-main" data-focusable data-action="lx-scan">' +
            icon('qr') + '<span>扫码导入</span></button>' +
          '<button class="hub-btn" data-focusable data-action="lx-reload">' +
            icon('refresh') + '<span>重新载入</span></button>' +
        '</div>' +
        '<div class="hub-scroll">' + hubLxRowsHTML() + '</div>' +
        '<div class="hub-note">手机扫码把洛雪音源的 .js 传上来；点一行可停用/启用，右侧垃圾桶删除。' +
          '音乐源和视频源各自独立 —— 视频源仓库挂了也不影响这里放歌。</div>' +
      '</div>';
  }

  function sourceHubHTML(compact) {
    var tab = S.source.hubTab === 'music' ? 'music' : 'video';
    var cfg = S.source.config;
    var vsub = cfg ? (cfg.sites.length + ' 站点 · ' + cfg.lives.length + ' 直播源') : '未载入';
    var m = lxMgr();
    var snap = m ? m.snapshot() : null;
    var msub = (snap && snap.items.length) ? (snap.items.length + ' 个音源') : '未导入';
    return '<div class="hub-tabs">' +
        hubTabBtn('video', '视频源', vsub, 'server') +
        hubTabBtn('music', '音乐源', msub, 'music') +
      '</div>' +
      (tab === 'music' ? hubMusicHTML() : hubVideoHTML(compact));
  }

  function sourcesSheetHTML() {
    return '<div class="overlay" id="overlay-sources">' +
      '<div class="sheet sources-sheet">' +
        '<div class="sh-head">' +
          '<div class="src-head">' +
            '<div class="src-head-title">源配置</div>' +
            '<div class="src-head-sub">视频源与音乐源都在这配 · 扫码导入 / 切换仓库 / 增删音源</div>' +
          '</div>' +
          '<button class="sh-close" data-focusable data-action="close-overlay" aria-label="关闭">' +
            icon('close') + '</button>' +
        '</div>' +
        '<div class="src-hub">' + sourceHubHTML() + '</div>' +
      '</div>' +
    '</div>';
  }

  /* ============================ 渲染：影片详情 ============================ */

  /** 从文件名 / 播放器回传信息里提取影片技术信息（拿不到就留空显示 —） */
  /* 文件信息只留「看得懂的文件名」。
     spider 片源的 url 里塞的是一整串 extra（JSON / query），原样摊在详情页上又长又没意义，
     这类值一律丢掉 —— 读不到就不显示，比显示一屏「—」干净。 */
  function tidyFile(v) {
    var s = String(v == null ? '' : v);
    if (!s || s === '—') return '';
    if (/^[\[{]/.test(s) || s.indexOf('"') >= 0) return '';
    try { s = decodeURIComponent(s); } catch (e) { }
    s = String(s).split('?')[0].split('#')[0];
    var cut = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
    if (cut >= 0) s = s.slice(cut + 1);
    if (/^https?:/i.test(s)) return '';
    return s.length > 40 ? s.slice(0, 38) + '…' : s;
  }

  function mediaInfoOf(item, ep) {
    var url = (ep && ep.url) || (item && item.url) || '';
    /* 蜘蛛的播放地址是自家格式（index.m3u8$0$1$0$0$0），不是真文件名：
       拿去推分辨率/编码只会得到一堆假信息，直接当没有 */
    if (url.indexOf('$') >= 0 && !/^https?:\/\//i.test(url)) url = '';
    var raw = '';
    try { raw = decodeURIComponent(url.split('?')[0].split('/').pop() || ''); } catch (e) { raw = url; }
    var info = { file: tidyFile(raw), res: '', video: '', audio: '', channels: '', container: '', subs: '', size: '', rate: '' };
    var ext = (/\.([a-z0-9]{2,5})$/i.exec(raw) || [])[1] || '';
    if (ext) info.container = ext.toUpperCase();
    var res = /(\d{3,4})\s*[x×]\s*(\d{3,4})/i.exec(raw) || /(2160p|1080p|720p|480p|4k)/i.exec(raw);
    if (res) info.res = res[0].toUpperCase();
    if (/h\.?265|hevc|x265/i.test(raw)) info.video = 'HEVC';
    else if (/h\.?264|avc|x264/i.test(raw)) info.video = 'H.264';
    if (/\.(mkv)$/i.test(raw)) info.subs = '内封（自动匹配）';
    if (/\.(mp4|m4v)$/i.test(raw)) info.subs = '外挂（自动匹配）';
    if (/dts/i.test(raw)) info.audio = 'DTS';
    else if (/ac3|eac3|ddp|5\.1/i.test(raw)) info.audio = 'AC3/EAC3';
    else if (/aac/i.test(raw)) info.audio = 'AAC';
    var cached = S.mediaInfo || {};
    var hit = cached[item && item.title];
    if (hit) {
      info.res = hit.height ? (hit.width + '×' + hit.height) : info.res;
      info.video = hit.videoCodec || info.video;
      info.audio = hit.audioCodec || info.audio;
      info.channels = hit.channels || info.channels;
      info.container = hit.container || info.container;
      info.rate = hit.bitrate || info.rate;
      info.file = tidyFile(hit.file) || info.file;
    }
    return info;
  }

  function castRowHTML(names) {
    var out = [];
    for (var i = 0; i < names.length && out.length < 8; i++) {
      var name = String(names[i] == null ? '' : names[i]).replace(/^\s+|\s+$/g, '');
      if (!name) continue;
      out.push('<span class="cast-item"><span class="cast-avatar">' +
        esc(name.slice(0, 1)) + '</span><span class="cast-name">' + esc(name) + '</span></span>');
    }
    return out.join('');
  }

  function castHTML(item) {
    return castRowHTML(String(item.actors || item.director || '').split(/[,，、/]/));
  }

  /* 演职人员名单异步补全（2026-10-30）：
     源给的 actors 是逗号串，常常只有两三个人；豆瓣条目能给更完整的
     「导演 + 主演」名单（人名头像接口被豆瓣风控封了，所以头像仍是首字）。
     时机：详情页渲染完再补，拿不到就保持源给的名单 —— 不占首屏时间。 */
  var castReqSeq = 0;
  function enrichDetailCast(it) {
    if (!it || !it.title || !API || !API.doubanCast) return;
    var row = el.overlayRoot.querySelector('.detail-cast .cast-row');
    /* 本来没有演员块就不新增：晚到的内容会把版式顶开，比没有更难看 */
    if (!row || row.getAttribute('data-cast-src') === 'douban') return;
    var seq = ++castReqSeq;
    API.doubanCast(it.title, it.year).then(function (res) {
      if (!res || seq !== castReqSeq) return;
      if (S.overlay !== 'detail') return;
      var row2 = el.overlayRoot.querySelector('.detail-cast .cast-row');
      if (!row2) return;
      var names = [];
      var seen = {};
      var push = function (arr) {
        for (var i = 0; i < arr.length; i++) {
          var n = String(arr[i] == null ? '' : arr[i]).replace(/^\s+|\s+$/g, '');
          if (n && !seen[n]) { seen[n] = 1; names.push(n); }
        }
      };
      push(res.directors || []);
      push(res.actors || []);
      var html = castRowHTML(names);
      if (!html) return;
      row2.innerHTML = html;
      row2.setAttribute('data-cast-src', 'douban');
    }).catch(function () { /* 静默：保持源给的名单 */ });
  }

  /* 选集一页 30 集 = 6 列 × 5 行。超过一页给分页条（216 集 → 8 页），
     以前是硬切 eps.slice(0, 60)，第 61 集之后直接看不见了。
     60 → 30：一页 10 行在投影上要滚两屏才看到底，30 集一屏半就全露出来了，
     页码也更细（长剧每页少、翻得准）。 */
  var EPS_PER_PAGE = 30;

  /** 选集整块（标题 + 分页条 + 网格）。单独抽出来，翻页时只换这一块，
      不重画整页 —— 重画会把 .detail-body 的滚动位置弹回顶部。 */
  function epsBlockHTML(it, eps, page) {
    if (!(eps && eps.length > 1)) return '';
    var pages = Math.max(1, Math.ceil(eps.length / EPS_PER_PAGE));
    var cur = parseInt(page, 10);
    if (!(cur >= 0)) cur = 0;
    if (cur > pages - 1) cur = pages - 1;
    var start = cur * EPS_PER_PAGE;
    var list = eps.slice(start, start + EPS_PER_PAGE);

    var pager = '';
    if (pages > 1) {
      var chips = [];
      if (pages <= 10) {
        /* 页数不多：直接铺数字，遥控左右键一路扫过去最快 */
        for (var p = 0; p < pages; p++) {
          chips.push('<button class="dep-page' + (p === cur ? ' is-on' : '') + '" data-focusable ' +
            'data-action="eps-page" data-page="' + p + '">' + (p + 1) + '</button>');
        }
      } else {
        /* 页数太多（几千集的番剧）：只给上一页 / 当前页号 / 下一页，首尾循环 */
        chips.push('<button class="dep-page is-step" data-focusable data-action="eps-page" ' +
          'data-page="' + (cur === 0 ? pages - 1 : cur - 1) + '">‹</button>');
        chips.push('<span class="dep-page-num">' + (cur + 1) + ' / ' + pages + '</span>');
        chips.push('<button class="dep-page is-step" data-focusable data-action="eps-page" ' +
          'data-page="' + (cur === pages - 1 ? 0 : cur + 1) + '">›</button>');
      }
      pager = '<div class="detail-eps-pager">' + chips.join('') + '</div>';
    }

    return '<div class="detail-eps" id="detail-eps">' +
      '<div class="detail-eps-title">选集 · ' + eps.length + ' 集' +
        (eps[0].from ? '<span class="detail-eps-from">' + esc(eps[0].from) + '</span>' : '') +
        pager +
      '</div>' +
      '<div class="detail-eps-row">' +
        list.map(function (e, i) {
          /* data-i 必须是「整条线路里的绝对序号」—— 翻到第 3 页时
             第 1 张也得是 121，否则点开会播成第 1 集 */
          var gi = start + i;
          var name = String(e.name || ('第 ' + (gi + 1) + ' 集'));
          /* 名字不再 slice(0,12)：长名字交给 markEpsMarquee() 量宽度后滚动播放 */
          return '<button class="detail-ep" data-focusable data-action="ep-play" data-i="' + gi + '">' +
            '<span class="dep-art" style="background-image:' + posterBg(it) + '"></span>' +
            '<span class="dep-name"><span class="dep-text">' + esc(name) + '</span></span>' +
          '</button>';
        }).join('') +
      '</div>' +
    '</div>';
  }

  /** 选集卡片名字超出卡片宽度时滚动播放。
      量完写两个 CSS 变量：--dep-dist（要挪多远）、--dep-dur（挪多久，按距离算）。
      溢出太多（几十张同时跑）就只让「聚焦的那一张」跑，别在投影的 Mali-G51 上
      同时开几十条合成动画。 */
  function markEpsMarquee() {
    var root = document.getElementById('detail-eps');
    if (!root) return;
    var names = root.querySelectorAll('.dep-name');
    var over = 0;
    for (var i = 0; i < names.length; i++) {
      var box = names[i];
      var txt = box.firstElementChild;
      if (!txt) continue;
      var cs = getComputedStyle(box);
      var avail = box.clientWidth - parseFloat(cs.paddingLeft) - parseFloat(cs.paddingRight);
      var dist = txt.offsetWidth - avail;
      if (dist > 2) {
        over++;
        box.classList.add('is-overflow');
        box.style.setProperty('--dep-dist', (-(dist + 8)) + 'px');
        box.style.setProperty('--dep-dur', Math.max(4, Math.min(14, (dist + 8) / 16)) + 's');
      } else {
        box.classList.remove('is-overflow');
      }
    }
    /* 一页最多 EPS_PER_PAGE 张，全都溢出也就 30 条：transform 动画在
       合成层上跑，这点小矩形的代价可以忽略，所以默认让它们自己滚；
       真到了极限（以后要是把一页放大到几百张）就退回「只滚聚焦的那一张」 */
    if (over > 0 && over <= EPS_PER_PAGE) root.classList.add('is-marquee');
    else root.classList.remove('is-marquee');
  }

  function detailSheetHTML() {
    var d = S.detail;
    var it = d.item || {};
    var pic = it.pic || '';
    var bg = pic ? "url('" + pic + "')" : posterArt(it);
    /* 兼容模式：原图会先闪一下清晰海报、等烘焙糊图回来才磨砂；低档干脆
       留空，让 frostDetailBg 把糊图直接填进来（底下是 scrim 的深色，
       不会白屏）。其它档照旧先上原图，后台再换糊图。 */
    if (pic && fxLevel() === 'low') bg = 'none';
    var meta = [it.year, it.type || it.genre, it.area, it.rating ? '★ ' + it.rating : '', it.remarks]
      .filter(function (x) { return !!x; }).map(esc).join(' · ');
    var eps = d.episodes || [];
    var info = mediaInfoOf(it, eps[0]);

    /* 数据还没回来就先只画一张「正在读取」的等待页（海报做底、不能播放），
       等详情接口回来、线路/集数都齐了再整页出画面 —— 用户点封面后看到的
       一定是完整可播的详情页，而不是一个没有集数的空壳。 */
    if (d.gate) {
      return '<div class="overlay detail-overlay" id="overlay-detail">' +
        '<div class="detail-bg" style="background-image:' + bg + '"></div>' +
        '<div class="detail-scrim"></div>' +
        '<button class="sh-close detail-close" data-focusable data-action="close-overlay" aria-label="返回">' +
          icon('close') + '</button>' +
        '<div class="detail-body detail-gate">' +
          '<div class="detail-loading">' + esc(d.note || '正在读取片源详情…') + '</div>' +
        '</div>' +
      '</div>';
    }

    /* 线路切换：蜘蛛一次给好几条线路（夸父 / 优西 / 量子…），
       每条线路的集数各自独立。以前只认第一条，用户根本没得选。 */
    var linesBlock = '';
    if ((d.lines || []).length > 1) {
      linesBlock = '<div class="detail-lines">' +
        '<div class="detail-block-title">线路 · ' + d.lines.length + ' 条</div>' +
        '<div class="detail-lines-row">' +
          d.lines.map(function (ln, i) {
            var n = (ln.eps || []).length;
            return '<button class="dl-chip' + (i === d.lineIdx ? ' is-on' : '') + '" data-focusable ' +
              'data-action="ep-line" data-i="' + i + '">' +
              '<span class="dl-name">' + esc(ln.from || ('线路 ' + (i + 1))) + '</span>' +
              '<span class="dl-count">' + n + ' 集</span>' +
            '</button>';
          }).join('') +
        '</div>' +
      '</div>';
    }

    var epsHTML = epsBlockHTML(it, eps, d.epsPage);
    /* 只有「真的什么都没有」时才出现阻塞态；有内容就直接给页面。
       error 一定配「重试」，不能让用户对着死页面按返回 */
    var status = '';
    if (d.loading) {
      status = '<div class="detail-loading">' + esc(d.note || '正在读取片源详情…') + '</div>';
    } else if (d.error) {
      status = '<div class="detail-error">' + esc(d.error) +
        '<button class="detail-retry" data-focusable data-action="detail-retry">重试</button>' +
      '</div>';
    }
    var tags = '';
    if (it.siteName) tags += '<span class="detail-tag">' + esc(it.siteName) + '</span>';
    if (it.siteKind === 'spider') tags += '<span class="detail-tag">Spider 内核</span>';
    else if (it.source === 'maccms' || it.siteKind === 'cms') tags += '<span class="detail-tag">CMS</span>';

    var cast = castHTML(it);
    /* 演职人员放在简介下面、播放按钮上面，只占一行（多出来的直接裁掉） */
    var castBlock = cast
      ? '<div class="detail-cast"><div class="detail-cast-label">演职人员</div>' +
          '<div class="cast-row">' + cast + '</div></div>'
      : '';

    /* 读不到的字段直接不显示，全部读不到就整块收起来 */
    var infoRows = [
      ['文件信息', info.file],
      ['文件大小', info.size],
      ['码率', info.rate],
      ['视频流', info.video],
      ['分辨率', info.res],
      ['音频流', info.audio],
      ['声道', info.channels],
      ['封装格式', info.container],
      ['字幕流', info.subs]
    ].filter(function (r) { return !!r[1] && r[1] !== '—'; });
    /* 片源信息补全状态：正在同步 / 没同步上（给重试）。
       以前这一步是整页转圈，现在只占影片信息下面一行，内容照常可读可播 */
    var syncHint = '';
    if (d.stale) {
      syncHint = '<div class="detail-syncing is-stale">片源信息没同步上' +
        '<button class="detail-retry" data-focusable data-action="detail-retry">重试</button></div>';
    } else if (d.syncing) {
      syncHint = '<div class="detail-syncing">正在同步片源信息…</div>';
    }
    var mediaBlock = infoRows.length
      ? '<div class="detail-media">' +
          '<div class="detail-block-title">影片信息</div>' +
          '<div class="media-grid">' + infoRows.map(function (r) {
            return '<div class="media-cell"><span class="mc-k">' + esc(r[0]) + '</span>' +
              '<span class="mc-v">' + esc(r[1]) + '</span></div>';
          }).join('') + '</div>' +
        '</div>'
      : '';

    return '<div class="overlay detail-overlay" id="overlay-detail">' +
      '<div class="detail-bg" style="background-image:' + bg + '"></div>' +
      '<div class="detail-scrim"></div>' +
      '<button class="sh-close detail-close" data-focusable data-action="close-overlay" aria-label="返回">' +
        icon('close') + '</button>' +
      '<div class="detail-body">' +
        '<div class="detail-row">' +
          /* 封面换成 16:9 预览窗：聚焦后按确认直接全屏播放，
             播放器是原生 Activity，返回键回来时这一页还停在原地 */
          '<button class="detail-preview" data-focusable data-action="detail-preview" ' +
            'aria-label="播放预览">' +
            '<span class="dp-art" style="background-image:' + bg + '"></span>' +
            '<span class="dp-veil"></span>' +
            '<span class="dp-play">' + icon('play') + '</span>' +
          '</button>' +
          '<div class="detail-info">' +
            '<h1 class="detail-title">' + esc(it.title || '未命名') + '</h1>' +
            '<div class="detail-meta">' + meta + '</div>' +
            '<div class="detail-tags">' + tags + '</div>' +
            '<p class="detail-desc">' + esc(it.desc || '暂无简介') + '</p>' +
            castBlock +
            status +
            '<div class="detail-actions">' +
              '<button class="btn-play" data-focusable data-action="detail-play">' +
                icon('play') + '播放</button>' +
              favBtnHTML(it.title) +
            '</div>' +
          '</div>' +
        '</div>' +
        linesBlock +
        syncHint +
        epsHTML +
        mediaBlock +
      '</div>' +
    '</div>';
  }

  /* ============================ 渲染：搜索 ============================ */

  /* ---------------------------- 拼音检索 ----------------------------
     用户敲的是字母，接口要的是中文 —— 中间这一层负责翻译。
     索引分三级（细节见 js/pinyin.js 的注释）：
       学习库（这台机器上真搜过的） > 静态索引（5000 首歌 + 700 部影视） > 原样搜。
     以前这里还挂着一张写死 34 部片子的 INITIAL_DICT，现在整张表都搬进
     tools/film-titles.txt 走了正式索引，同一部片子不会再维护两遍。
     ------------------------------------------------------------------ */

  /** 当前场景该先猜哪一类：影视搜索猜片名，音乐搜索猜歌名 */
  function queryKind() {
    if (S.overlay === 'prompt') return S.prompt.key === 'music-q' ? 'music' : '';
    return 'film';
  }

  function resolveQuery(raw, kind) {
    var s = String(raw == null ? '' : raw);
    var r = window.PossiPY ? window.PossiPY.resolve(s, kind || queryKind()) : null;
    if (r && r.hit) return r;
    return {
      q: s.replace(/^\s+|\s+$/g, ''),
      cands: [], hit: false, exact: false, mode: '', input: '', kind: ''
    };
  }

  /** 把真实出现的片名 / 歌名喂给学习库：下次打首字母就能直接预测出来 */
  function learnTitles(list, kind) {
    if (!window.PossiPY || !list || !list.length) return;
    try { window.PossiPY.learnAll(list, kind === 'music' ? 1 : 0); } catch (e) { /* 学习失败不能影响搜索 */ }
  }

  /** 当前输入框里的拼音状态。查询变了就把「换一个」的游标归零 */
  function syncPinyin() {
    var q = String(S.search.query || '').replace(/^\s+|\s+$/g, '');
    if (S.search.pyInput !== q) {
      S.search.pyInput = q;
      S.search.pyPick = 0;
    }
    var r = resolveQuery(q, 'film');
    /* 命中但结果跟原串一样（比如直接输了中文）就不算「展开」，别在提示条上自说自话 */
    if (!r.hit || !q || r.q === q) {
      S.search.py = null;
      S.search.expand = '';
      S.search.cands = [];
      return null;
    }
    /* 候选条只放「精确前缀命中」的那些：子序列 / 近似匹配是兜底，
       混进「你可能在找」里纯属添乱。只有精确命中不足 2 个时才放宽 */
    var strong = r.cands.filter(function (c) { return (c.tier || 0) === 0 || !!c.learned; });
    if (strong.length) r.cands = strong;
    var pick = S.search.pyPick || 0;
    if (pick >= r.cands.length) pick = 0;
    if (r.cands[pick]) r.q = r.cands[pick].name;
    S.search.pyPick = pick;
    S.search.py = r;
    S.search.expand = r.q;
    S.search.cands = r.cands.map(function (c) { return c.name; });
    return r;
  }

  /** 提示条文案：SHD → 说好的幸福呢 · 1/3 */
  function pyHintText(r) {
    if (!r) return '';
    var t = r.input + ' → ' + r.q;
    if (r.cands.length > 1) t += ' · ' + ((S.search.pyPick || 0) + 1) + '/' + r.cands.length;
    return t;
  }

  /** 换一个候选：把 pyPick 往后挪一格，重画结果区（不重画键盘，焦点不会丢） */
  function pyNext() {
    var r = S.search.py || syncPinyin();
    if (!r || r.cands.length < 2) {
      toast(r ? '只有这一个候选，多打几个字母能搜得更准' : '先输入歌名首字母，比如 SHD');
      return;
    }
    S.search.pyPick = ((S.search.pyPick || 0) + 1) % r.cands.length;
    syncPinyin();
    updateResults();
  }

  function searchGroup() {
    var groups = S.search.groups || [];
    if (!groups.length) return { key: 'all', name: '结果', items: S.search.items || [] };
    if (S.search.active && S.search.active !== '全部') {
      for (var i = 0; i < groups.length; i++) {
        if (groups[i].key === S.search.active) return groups[i];
      }
    }
    return { key: 'all', name: '全部', items: S.search.items || [] };
  }

  /* 搜索页空态：用豆瓣热播里能刮到真实海报的条目填 8 张 */
  function doubanHotPick(n) {
    var rows = S.douban.rows || [];
    if (!rows.length) return [];
    var maxLen = 0;
    rows.forEach(function (r) { if (r.items.length > maxLen) maxLen = r.items.length; });
    var pool = [];
    /* 按「第 1 名 → 各分类第 1 名 → 第 2 名 → 各分类第 2 名」交替取，保证类型有变化 */
    for (var i = 0; i < maxLen && pool.length < n; i++) {
      for (var k = 0; k < rows.length && pool.length < n; k++) {
        var it = rows[k].items[i];
        if (it && it.pic) pool.push(it);
      }
    }
    return pool;
  }

  var SEARCH_PLACEHOLDER = '片名 / 歌名，支持拼音全拼或首字母…';

  /**
   * 「你可能在找」候选条 —— 紧贴在搜索框正下方的一条横向胶囊（仿搜索引擎的
   * suggest 栏），不再是塞在结果区顶上的小按钮。理由：
     · 触屏机型上离手指最近，胶囊也放大了一号，一指头就能点中；
     · 遥控上从搜索框按一下下键就到候选，再一下才进结果区；
     · 结果区会滚动，候选条跟着滚走就再也找不到了 —— 现在它钉在搜索栏下面不动。
   * 搜索页和音乐搜索弹层共用（stripHTML），只是候选集和提示语不同。
   */
  function stripHTML(cands, cur, label) {
    var list = (cands || []).slice(0, 8);
    if (list.length < 2) return '';
    return '<span class="s-strip-t">' + (label || '你可能在找') + '</span>' +
      list.map(function (n) {
        return '<button class="s-cand' + (n === cur ? ' is-on' : '') + '" data-focusable ' +
          'data-action="py-pick" data-q="' + esc(n) + '">' + esc(n) + '</button>';
      }).join('');
  }

  function searchStripHTML() {
    return stripHTML(S.search.cands, S.search.expand || '');
  }

  function promptStripHTML() {
    var cands = (S.prompt.py && S.prompt.py.cands) ? S.prompt.py.cands.map(function (c) { return c.name; }) : [];
    return stripHTML(cands, S.prompt.value || '', '你想搜的可能是');
  }

  /* ---------------- 搜索空态：左边两列竖排（热播 / 历史播放） ----------------
     参考图 2 的排法：每行「序号 + 小封面 + 片名(+HOT) + 一行信息 + 箭头」。
     热播用豆瓣四榜混排；历史播放用原生续播记录（与首页「继续观看」同一份数据）。
     以前空态铺的是 8 张竖版海报，被右侧键盘一压只剩两列窄格，片名全截断。 */
  function hotPickItems() {
    var rows = S.douban.rows || [];
    var out = [];
    /* 四个榜单轮流取，只取电影榜会不像「热播」 */
    for (var n = 0; n < 7; n++) {
      for (var r = 0; r < rows.length; r++) {
        var it = rows[r].items && rows[r].items[n];
        if (it && it.title) {
          out.push(it);
          if (out.length >= 7) return out;
        }
      }
    }
    return out;
  }

  function hotRowHTML(it, i, kind) {
    var meta;
    var attrs;
    if (kind === 'hist') {
      var dur = Number(it.dur) || 0;
      var pos = Number(it.pos) || 0;
      var pct = dur > 0 ? Math.max(2, Math.min(100, Math.round(pos / dur * 100))) : 0;
      var leftMin = dur > pos ? Math.max(1, Math.round((dur - pos) / 60000)) : 0;
      meta = [it.epName, '看到 ' + pct + '%', leftMin > 0 ? ('剩余 ' + leftMin + ' 分钟') : '已看到结尾'];
      attrs = 'data-action="resume-play" ' +
        'data-url="' + esc(it.url) + '" data-title="' + esc(it.title) + '" ' +
        'data-poster="' + esc(it.poster || '') + '" data-pos="' + pos + '" ' +
        'data-ep="' + esc(it.epName || '') + '" data-from="' + esc(it.from || '') + '" ';
    } else {
      meta = [it.type, it.year, it.rating ? ('★' + it.rating) : '', it.remarks];
      attrs = 'data-action="open-detail" data-id="' + esc(it.id) + '" ';
    }
    var pic = it.pic || it.poster || '';
    /* 豆瓣图床不带 Referer 一律回 418 —— 续播记录里存的都是豆瓣海报原址，
       直接交给 <img> 必然一个都出不来。所以网络图统一带上 referer 交原生层抓，
       抓不到再退成片名首字占位块（不留黑方块）。 */
    var picRef = it.picRef || (/douban(io)?\.com/i.test(remotePic || pic) ? 'https://movie.douban.com/' : '');
    var remotePic = it.picRemote || '';
    if (!remotePic && /^https?:\/\//i.test(pic)) remotePic = pic;
    var localPic = /^(file:|data:)/i.test(pic);
    /* 豆瓣条目的 pic 已被首页补水成 360 宽 file://，但热播缩略图只显示 40px：
       有大图本地路径又有原网络地址时，走 data-pic 让原生抓 160 宽小图，
       别把 360 宽大图塞进 40px 圆里解码（7 张一起解要冻 300~400ms） */
    var inlinePic = localPic && !remotePic;
    return '<button class="hot-row" data-focusable ' + attrs +
      'aria-label="' + esc(it.title) + '">' +
      '<span class="hot-idx">' + (i + 1) + '</span>' +
      '<span class="hot-thumb' + (pic ? '' : ' is-empty') + '"' +
        (inlinePic ? ' style="background-image:' + posterBg({ pic: pic }) + '"' : '') +
        (remotePic ? ' data-pic="' + esc(remotePic) + '" data-ref="' + esc(picRef) + '"' : '') + '>' +
        /* 非本地图不在 HTML 里直接挂远程 src：豆瓣带 referer 才回图，先挂就是 7 个必败请求 + 一次失败解码；
           等 hydrateHotThumbs 拿原生缓存后的 file:// 地址再填 src */
        (remotePic ? '<img class="hot-thumb-img" alt="">' : '') +
        '<i class="hot-ph">' + esc((it.title || '?').slice(0, 1)) + '</i>' +
      '</span>' +
      '<span class="hot-main">' +
        '<span class="hot-name"><span class="hot-title">' + esc(it.title) + '</span>' +
          (kind === 'hot' ? '<i class="hot-badge">HOT</i>' : '') +
        '</span>' +
        '<span class="hot-meta">' + esc(meta.filter(function (x) { return !!x; }).join(' · ')) + '</span>' +
      '</span>' +
      '<span class="hot-chev">' + icon('chevronRight') + '</span>' +
    '</button>';
  }

  function hotColHTML(title, sub, items, kind) {
    var body;
    if (items.length) {
      body = items.map(function (it, i) { return hotRowHTML(it, i, kind); }).join('');
    } else {
      body = '<div class="hot-empty">' + (kind === 'hist'
        ? '还没有观看记录 · 看过的片子会出现在这里'
        : '正在拉取豆瓣热播…') + '</div>';
    }
    return '<div class="hot-col">' +
      '<div class="hot-col-title">' + title + '<span class="hot-col-sub">' + sub + '</span></div>' +
      '<div class="hot-list">' + body + '</div>' +
    '</div>';
  }

  function discoverHTML() {
    var hist = searchHistory();
    var histHTML = '';
    if (hist.length) {
      histHTML = '<div class="search-hist">' +
        '<div class="hot-col-title">最近搜索<span class="search-hist-sub">点一下再搜一次</span></div>' +
        '<div class="search-hist-row">' + hist.slice(0, 10).map(function (q) {
          return '<button class="live-group search-hist-chip" data-focusable data-action="search-hist" data-q="' +
            esc(q) + '">' + esc(q) + '</button>';
        }).join('') + '</div>' +
      '</div>';
    }
    return histHTML + '<div class="hot-cols">' +
      hotColHTML('热播', '豆瓣 · 这周大家都在看', hotPickItems(), 'hot') +
      hotColHTML('历史播放', '接着上次看到的地方',
        resumeRecords({ ignoreSwitch: true, allowNoPoster: true }).slice(0, 7), 'hist') +
    '</div>';
  }

  /* 搜索关键词历史：只存本地 localStorage，最多 30 条，重复搜索会提到最前 */
  var SEARCH_HIST_KEY = 'possi_search_hist';
  function searchHistory() {
    try {
      var a = JSON.parse(localStorage.getItem(SEARCH_HIST_KEY) || '[]');
      return Array.isArray(a) ? a.filter(function (x) { return !!x; }) : [];
    } catch (e) { return []; }
  }
  function recordSearchHistory(q) {
    if (S.prefs.searchHistOn === false || S.prefs.searchHistOn === '0') return;
    var v = String(q || '').replace(/^\s+|\s+$/g, '');
    if (!v) return;
    if (v.length > 40) v = v.slice(0, 40);
    var max = parseInt(S.prefs.searchHistMax, 10) || 30;
    max = Math.max(5, Math.min(100, max));
    var a = searchHistory().filter(function (x) {
      return String(x).toLowerCase() !== v.toLowerCase();
    });
    a.unshift(v);
    if (a.length > max) a = a.slice(0, max);
    try { localStorage.setItem(SEARCH_HIST_KEY, JSON.stringify(a)); } catch (e) { }
  }

  /* 搜索空态两列的封面补水：网络地址（豆瓣/百度反链）直连要么 403 要么一直挂着，
     走原生图片缓存（带 UA、落盘 file://）才能出来。3.2 秒还没出图就先退成片名
     首字占位块（豆瓣那一路经常一直挂着不报错），缓存回来有图再换上去。 */
  function hydrateHotThumbs(root) {
    var nodes = root.querySelectorAll('.hot-thumb[data-pic]');
    var list = Array.prototype.slice.call(nodes);
    if (!list.length) return;
    var idx = 0;

    function hydrateOne(node) {
      if (node.getAttribute('data-hyd') === 'done') return;
      node.setAttribute('data-hyd', 'done');
      var img = node.querySelector('.hot-thumb-img');
      var timer = setTimeout(function () {
        if (document.contains(node)) node.classList.add('is-empty');
      }, 3200);
      function ok() {
        clearTimeout(timer);
        node.classList.remove('is-empty');
      }
      function fail() {
        clearTimeout(timer);
        if (document.contains(node)) node.classList.add('is-empty');
      }
      API.imageDataUri(node.getAttribute('data-pic'), node.getAttribute('data-ref') || '', 160).then(function (uri) {
        if (!document.contains(node)) { clearTimeout(timer); return; }
        if (uri && (uri.indexOf('data:') === 0 || uri.indexOf('file:') === 0)) {
          if (img) { img.onload = ok; img.onerror = fail; img.src = uri; }
          else { node.style.backgroundImage = "url('" + uri + "')"; ok(); }
        } else {
          fail();
        }
      }, fail);
    }

    function batch() {
      if (!document.contains(root) || !root.querySelector('.hot-cols')) return;
      var end = Math.min(idx + 3, list.length);
      while (idx < end) hydrateOne(list[idx++]);
      if (idx < list.length) setTimeout(batch, 40);
    }
    /* 2026-12-19 极米真机实测：搜索空态 7 张热播封面如果跟着浮层首帧一起
       解码 + 栅格化，打开搜索会多冻 100~200ms。改成浮层画出首帧后再分批
       （每拍 3 张、间隔 40ms）补封面；占位首字先显示，观感不变但首帧轻很多。 */
    requestAnimationFrame(function () { setTimeout(batch, 0); });
  }

  /* 搜索结果单张卡片：resultHTML 与增量渲染共用同一份模板，避免两边跑偏。
     远程海报不再直接塞进 background-image：60~200 张结果全挂 URL，WebView 会
     全部发请求 + 解码（真机搜「斗破」请求了 109~200 张外站大图，结果卡还经常
     裂图/空白）。改成 data-pic 占位，等卡片滚到视口附近再由下方
     searchObserveArt 走原生按 280 宽抓取落盘，跟首页海报同一套缓存。 */
  function searchCardHTML(it) {
    var meta = it.source === 'douban'
      ? [(it.rating ? it.rating + ' 分' : ''), it.type, '豆瓣'].filter(function (x) { return !!x; })
      : [it.year, it.remarks, it.siteName || it.type].filter(function (x) { return !!x; });
    var pic = String(it.pic || '');
    var artAttr = '';
    if (pic && /^https?:\/\//i.test(pic)) {
      artAttr = ' data-pic="' + esc(pic) + '" data-ref="' + esc(it.picRef || '') + '"';
    } else {
      artAttr = ' style="background-image:' + posterBg(it) + '"';
    }
    return '<button class="s-card" data-focusable data-action="open-detail" data-id="' + esc(it.id) + '">' +
      '<span class="s-art"' + artAttr + '></span>' +
      '<span class="s-title">' + esc(it.title) + '</span>' +
      '<span class="s-meta">' + esc(meta.join(' · ')) + '</span>' +
    '</button>';
  }

  /* ---------------- 搜索结果海报按需补水 ----------------
     视口外（上下多留 400px）的卡不抓图；进入视口附近才排队，并发 3，
     每张走 API.imageDataUri(..., 280) 原生小图缓存（落盘 file://，解码不进主线程）。 */
  var searchImgIO = null;
  var searchImgQ = [];
  var searchImgBusy = 0;

  function searchImgReset() {
    searchImgQ.length = 0;
    if (searchImgIO) {
      try { searchImgIO.disconnect(); } catch (e) { /* ignore */ }
      searchImgIO = null;
    }
  }

  function searchImgPump() {
    while (searchImgBusy < 4 && searchImgQ.length) {
      (function (job) {
        searchImgBusy++;
        API.imageDataUri(job.pic, job.ref, 280).then(function (uri) {
          if (uri && (uri.indexOf('data:') === 0 || uri.indexOf('file:') === 0) &&
              job.art && document.contains(job.art)) {
            if (fxLevel() === 'low' && !job.art.__bgQ) {
              /* 低档跟列表海报共用分批挂载，避免几张结果海报同时解码糊一帧 */
              job.art.__bgQ = 1;
              bgPaintQ.push({ art: job.art, uri: uri });
              if (!bgPaintTimer) bgPaintFlush();
            } else if (fxLevel() !== 'low') {
              job.art.style.backgroundImage = "url('" + uri + "')";
            }
          }
        }, function () {}).then(function () {
          searchImgBusy--;
          searchImgPump();
        });
      })(searchImgQ.shift());
    }
  }

  function searchImgEnqueue(art) {
    if (!art || !art.getAttribute) return;
    var pic = art.getAttribute('data-pic');
    if (!pic) return;
    art.removeAttribute('data-pic');
    art.__obs = 0;
    searchImgQ.push({ art: art, pic: pic, ref: art.getAttribute('data-ref') || '' });
    searchImgPump();
  }

  function searchImgEnsureIO() {
    if (searchImgIO) return searchImgIO;
    if (typeof IntersectionObserver === 'undefined') return null;
    searchImgIO = new IntersectionObserver(function (entries) {
      for (var i = 0; i < entries.length; i++) {
        if (!entries[i].isIntersecting) continue;
        var art = entries[i].target;
        try { searchImgIO.unobserve(art); } catch (e) { /* ignore */ }
        searchImgEnqueue(art);
      }
    }, { rootMargin: '400px 0px' });
    return searchImgIO;
  }

  function searchObserveArt(art) {
    if (!art || !art.getAttribute || !art.getAttribute('data-pic')) return;
    if (art.__obs) return;
    var io = searchImgEnsureIO();
    if (!io) {
      /* 老内核没有 IntersectionObserver：退回直接加载（和旧行为一致） */
      var pic = art.getAttribute('data-pic');
      art.removeAttribute('data-pic');
      art.style.backgroundImage = "url('" + pic + "')";
      return;
    }
    art.__obs = 1;
    io.observe(art);
  }

  function resultsHTML() {
    /* 空态（还没输字）：整块换成两列竖排，见上面的 discoverHTML */
    if (!S.search.query) return discoverHTML();
    if (S.search.loading) {
      var pg = S.search.progress;
      var pgNum = pg && pg.total ? ' ' + (pg.done || 0) + '/' + pg.total : '';
      return '<div class="rl-empty rl-empty-col">' + icon('search') +
        '<span id="rl-load-main">正在各个数据源并发搜索…' + pgNum + '</span>' +
        '<span class="rl-hint" id="rl-load-sub">并发线程 ' +
          (parseInt(S.prefs.searchThreads, 10) || 6) + ' · 先返回的源先上屏</span>' +
      '</div>';
    }
    /* 打了字但还没点「搜索」：不要拿热门搜索的 8 张图冒充结果。
       给两行文字挂 id，updateResults 里边打边改 textContent，
       不再每按一个字母都重建整块 innerHTML（含重新解析搜索图标）。 */
    if (!S.search.done) {
      /* 候选已经钉在搜索栏正下方（#search-strip），这里只提示「还没搜」 */
      return '<div class="rl-empty rl-empty-col">' + icon('search') +
        '<span id="rl-pend-main">按「搜索」开始查找' + (S.search.expand ? '：' + esc(S.search.expand) : '') + '</span>' +
        '<span class="rl-hint" id="rl-pend-q">关键词：' + esc(S.search.query) + '</span>' +
      '</div>';
    }
    var view = searchGroup();
    var items = view.items || [];
    if (!items.length) {
      return '<div class="rl-empty rl-empty-col">' + icon('search') +
        '<span>没有找到相关影片</span>' +
        '<span class="rl-hint">换个关键词，或换一个数据源试试</span>' +
      '</div>';
    }
    /* 两种态分开算：
       · 键盘收起（全屏结果页）→ 全量渲染、5 列，靠滚动看更多；
       · 键盘还在（从全屏按返回回来）→ 只放 9 张、3 列 3 行：
         那块区域被键盘压到 330px 宽，塞 12 张每张才 70px，
         字和封面全糊在一起，不如少放几张、每张大一圈。 */
    var kbUp = !S.search.kbHidden;
    var shown = kbUp ? items.slice(0, 9) : items;
    return '<div class="s-result-grid' + (kbUp ? ' is-kb3' : '') + '">' + shown.map(searchCardHTML).join('') + '</div>';
  }

  function searchSourcesHTML() {
    var groups = S.search.groups || [];
    if (!groups.length) return '<div class="s-sources-title">数据源</div>' +
      '<div class="s-src-empty">搜索后按数据源筛选</div>';
    var rows = [{ key: '全部', name: '全部', count: (S.search.items || []).length }];
    groups.forEach(function (g) {
      rows.push({ key: g.key, name: g.name, count: g.items.length });
    });
    var current = S.search.active || '全部';
    return '<div class="s-sources-title">数据源</div>' +
      rows.map(function (r) {
        return '<button class="s-source' + (current === r.key ? ' is-current' : '') + '" ' +
          'data-focusable data-action="search-source" data-key="' + esc(r.key) + '">' +
          '<span class="s-src-name">' + esc(r.name) + '</span>' +
          '<span class="s-src-count">' + r.count + '</span>' +
        '</button>';
      }).join('');
  }

  /* ============================ 软键盘（内置拼音输入法） ============================
     主路径就是这台应用自己内置的拼音输入法，不再依赖系统输入法：
       · 打字母（首字母或全拼都行）→ 搜索框下面的候选条直接出汉字
         （词库 = 6407 条影视/音乐索引，词组级注音，FANHUA → 繁花）；
       · 按候选 = 直接搜那一个；按「搜索」= 自动取第一个候选去搜，
         猜错了自动换第 2、3 个候选（runSearch 的多候选串行）；
       · 一排韵母块（ANG / ING…），一个键顶三下，全拼不用按十几次。
     系统输入法降级为辅助：键盘上留了一个「系统键盘」键，触屏手机点输入框
     也会原生弹系统键盘 —— 系统输入法好用的机器（手机）两条路都能走，
     电视盒子 / 投影仪没有或系统输入法难用的，内置键盘完全够用。
     ============================================================== */

  var KB_LETTER_ROWS = [
    ['q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p'],
    ['a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l'],
    ['z', 'x', 'c', 'v', 'b', 'n', 'm']
  ];

  var KB_DIGITS = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '0'];

  /* 全拼要连打十几个字母，一屏一屏点太累。给一排成块的韵母，一个键顶三下。
     只放一排 —— 再多一排键盘就顶出弹层了，电视上看得见按不着更难受 */
  var KB_FULL_ROWS = [
    ['an', 'ang', 'ao', 'en', 'eng', 'in', 'ing', 'ong', 'ie', 'iao']
  ];

  var KB_PLAIN_ROWS = [
    ['1', '2', '3', '4', '5', '6', '7', '8', '9', '0'],
    ['q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p'],
    ['a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l'],
    ['z', 'x', 'c', 'v', 'b', 'n', 'm'],
    [':', '/', '.', '-', '_', '?', '=', '&']
  ];

  /** 当前这套键盘该不该走拼音布局：搜索页、音乐搜索走拼音，其余（网址/密码）走全字符 */
  function kbIsPinyin() {
    if (S.overlay === 'search') return true;
    if (S.overlay === 'prompt') return S.prompt.key === 'music-q';
    return false;
  }

  function kbKeyHTML(k, label) {
    var txt = label || k.toUpperCase();
    /* 韵母键（ANG / IAO…）比单个字母长，字号收一点，不然撑出格子 */
    return '<button class="kb-key' + (txt.length > 1 ? ' is-chunk' : '') +
      '" data-focusable data-action="kb-key" data-key="' + k + '">' + txt + '</button>';
  }

  function kbRowHTML(row) {
    return '<div class="kb-row">' + row.map(function (k) { return kbKeyHTML(k); }).join('') + '</div>';
  }

  /** 只出字母区，不含底部动作行 —— 收放键盘时这块不用跟着换 */
  function kbLetterRowsHTML() {
    /* 拼音布局：数字排（矮一排）+ 三排字母 + 一排韵母块。
       数字排放在最上面：当年它被韵母块顶掉过，但键盘上方本来就是空的，
       压成半高塞回去，打年份/序号不用再切二级面板。 */
    return '<div class="kb-row is-num-row">' + KB_DIGITS.map(function (k) {
      return kbKeyHTML(k);
    }).join('') + '</div>' +
      KB_LETTER_ROWS.map(kbRowHTML).join('') +
      '<div class="kb-row is-vowel-row">' + KB_FULL_ROWS[0].map(function (k) {
        return kbKeyHTML(k, k.toUpperCase());
      }).join('') + '</div>';
  }

  function keyboardRowsHTML(opts) {
    opts = opts || {};
    var pinyin = opts.pinyin !== undefined ? opts.pinyin : kbIsPinyin();
    var html;

    if (!pinyin) {
      html = KB_PLAIN_ROWS.map(kbRowHTML).join('');
    } else {
      html = kbLetterRowsHTML();
    }

    /* 音乐搜索也走 prompt，但它的动作是「搜索」不是「保存」 */
    var submitLabel = (S.overlay === 'prompt' && S.prompt.key !== 'music-q') ? '保存' : '搜索';
    html += '<div class="kb-row">' +
      '<button class="kb-key wide is-wide-2" data-focusable data-action="kb-clear">清空</button>' +
      (pinyin
        ? '<button class="kb-key wide is-wide-2" data-focusable data-action="py-next">换一个</button>'
        : '<button class="kb-key wide is-wide-3" data-focusable data-action="kb-space">空格</button>') +
      '<button class="kb-key wide is-wide-2" data-focusable data-action="kb-del" aria-label="删除">' +
        icon('del') + '</button>' +
      '<button class="kb-key wide is-wide-3 is-accent" data-focusable data-action="search-submit">' +
        submitLabel + '</button>' +
    '</div>';
    return html;
  }

  function kbHeadHTML() {
    if (!kbIsPinyin()) {
      return '<div class="kb-head"><span>软键盘</span>' +
        '<span class="kb-hint">方向键移动 · 确认键输入</span></div>';
    }
    return '<div class="kb-head">' +
      '<span>内置拼音输入</span>' +
      '<span class="kb-hint">全拼或首字母都行 · 数字键也能直接输入</span>' +
      '<button class="kb-key is-mini" data-focusable data-action="ime-open">系统键盘</button>' +
      '</div>';
  }

  function keyboardHTML() {
    var pinyin = kbIsPinyin();
    return '<div class="kb-panel">' +
      kbHeadHTML() +
      '<div class="kb-rows">' + keyboardRowsHTML({ pinyin: pinyin }) + '</div>' +
    '</div>';
  }

  /* ============================ 系统输入法 ============================
     这是给 V 的核心交互：在搜索框按确认键，把光标交给系统的拼音输入法
     （搜狗 / 百度 / Gboard 都行），汉字由输入法自己上屏，准确率不用我们操心。

     搜索框本身就是一只真实的 <input>（.sb-real，样式成搜索框的样子），
     不再玩「透明贴纸 input」那套。原因（都是实测踩出来的）：
       · 真输入框在触屏上点一下，Chromium 自己就会拉输入法 —— 这是
         最可靠的路径，不需要任何 hack；
       · 浏览器预览（电脑上直接开 index.html）也能看到真实光标，
         「按了有没有反应」一目了然；
       · 电视盒子的确认键走 imeOpen()：JS focus + 原生 showIme() 双保险。

     其余要点：
       · 组字过程（输入法候选还没上屏）也会触发 input，value 里是拼音字母，
         照样同步给状态做预测 —— 打 nihao 时提示条已经在预测「你好」；
       · 输入框有焦点时绝不反向写它的 value（会打断组字），只读；
       · 电视盒子常常根本没装输入法：1.2 秒后焦点没落到输入框上就提示一句，
         把焦点还给屏幕字母键。
     ================================================================== */

  var ime = { composing: false, failed: false, vh0: 0, shown: false, session: 0, refocusTimer: 0, failTimer: 0, watch: 0 };

  /* 当前浮层里那只真实输入框（搜索页 / 音乐搜索弹层各一只） */
  function imeEl() {
    if (S.overlay === 'prompt') return document.getElementById('prompt-value');
    return document.getElementById('search-query');
  }

  function imeFocused() {
    var el = imeEl();
    return !!(el && document.activeElement === el);
  }

  /* 输入法到底弹出来没有，不靠猜：软键盘顶上来会让可视区变矮。
     变矮了才把屏幕键盘收掉（body.is-ime），没变矮就说明这台机器压根没弹，
     这时候屏幕键盘必须留着，否则用户面前一块空白、什么也按不了。 */
  function imeOnResize() {
    if (ime.shown || !imeFocused()) return;
    var vh = window.visualViewport ? window.visualViewport.height : window.innerHeight;
    if (ime.vh0 && vh < ime.vh0 - 60) {
      ime.shown = true;
      document.body.classList.add('is-ime');
    }
  }
  window.addEventListener('resize', imeOnResize);
  if (window.visualViewport) window.visualViewport.addEventListener('resize', imeOnResize);

  function imeValue() {
    if (S.overlay === 'prompt') return S.prompt.value || '';
    return S.search.query || '';
  }

  /* 真实输入框的 input / 组字事件走 document 委托：
     浮层每次重画输入框都是新节点，逐个绑事件既啰嗦又容易漏 */
  document.addEventListener('compositionstart', function (e) {
    if (imeEl() && e.target === imeEl()) ime.composing = true;
  });
  document.addEventListener('compositionend', function (e) {
    if (imeEl() && e.target === imeEl()) {
      ime.composing = false;
      imeSync(e.target.value);
    }
  });
  document.addEventListener('input', function (e) {
    if (imeEl() && e.target === imeEl()) imeSync(e.target.value);
  });

  /** 把输入法里的内容写回页面状态（组字中也写，只用于显示与预测） */
  function imeSync(v) {
    v = String(v == null ? '' : v);
    if (S.overlay === 'prompt') {
      S.prompt.value = v;
      updatePromptValue();
      return;
    }
    if (S.overlay === 'search') {
      S.search.query = v;
      S.search.done = false;
      updateResults();
    }
  }

  /** 屏幕键盘 / 候选点选改了状态，把值回写给输入框。
      输入框有焦点时绝不能写（会打断输入法的组字），焦点不在才同步 */
  function imePush(v) {
    var el = imeEl();
    if (!el || document.activeElement === el || ime.composing) return;
    el.value = String(v == null ? '' : v);
  }

  /** 原生输入框回传：写回输入框并直接提交，等于键盘上按「搜索」 */
  window.__possiNativeInput = function (text) {
    if (text == null) return;
    text = String(text);
    if (S.overlay === 'prompt') {
      S.prompt.value = text;
      imePush(text);
      updatePromptValue();
      savePrompt();
    } else if (S.overlay === 'search') {
      S.search.query = text;
      S.search.done = false;
      imePush(text);
      runSearch({ focusFirst: true });
    }
  };

  /** 搜索框按确认键：唤起系统输入法 */
  function imeOpen() {
    var el = imeEl();
    if (!el) return;
    /* 这台投影仪的 WebView 唤不起输入法：Chromium 根本没建输入连接，
       showSoftInput 返回 true、系统里 mInputShown 一直是 false（实测）。
       有原生桥就弹原生 EditText 输入框，输入法交给系统；输入法认原生控件。
       没桥（浏览器里预览）才继续走下面这套 WebView 路径。 */
    if (window.PossiNative && window.PossiNative.nativeInput) {
      window.PossiNative.nativeInput(el.value || '', '拼音 / 字母 / 数字');
      return;
    }
    ime.vh0 = window.visualViewport ? window.visualViewport.height : window.innerHeight;
    ime.shown = false;
    try {
      el.focus({ preventScroll: true });
    } catch (e) {
      try { el.focus(); } catch (e2) { /* ignore */ }
    }
    /* 光标放末尾，别让用户在一个词的中间接着打 */
    try {
      var n = el.value.length;
      el.setSelectionRange(n, n);
    } catch (e) { /* ignore */ }
    ime.failed = false;
    /* 会话令牌：每次 imeOpen 都换一个号，旧会话的定时器醒来发现号对不上就自杀。
       不做这个的话：按 OK 打开输入法 → 1.2 秒内按搜索/再按 OK，
       imeSubmit 收键盘跑搜索把输入框 blur 掉 —— 旧的兜底定时器这时才醒来，
       一看「焦点不在输入框」就误判成没有输入法，弹出吓人的提示还抢走焦点。 */
    var session = ++ime.session;
    if (ime.refocusTimer) { clearTimeout(ime.refocusTimer); ime.refocusTimer = 0; }
    if (ime.failTimer) { clearTimeout(ime.failTimer); ime.failTimer = 0; }
    /* 遥控器的确认键不是「用户手势」，Chromium 可能不自动拉输入法；
       原生 showIme() 会把窗口软键盘状态掰成 ALWAYS_VISIBLE 再 SHOW_FORCED，
       只要设备装了输入法就一定弹 */
    try {
      if (window.PossiNative && window.PossiNative.showIme) window.PossiNative.showIme();
    } catch (e) { /* 预览环境没有原生桥 */ }
    /* 有些机型第一次 focus 不弹（WebView 还没热），补一次 */
    ime.refocusTimer = setTimeout(function () {
      ime.refocusTimer = 0;
      if (session !== ime.session || imeFocused()) return;
      try { el.focus(); } catch (e) { /* ignore */ }
      try {
        if (window.PossiNative && window.PossiNative.showIme) window.PossiNative.showIme();
      } catch (e) { /* ignore */ }
    }, 150);
    /* 焦点看门狗：软键盘弹出引发窗口重排时，有的 WebView 会把 DOM 焦点
       丢回 body（MuMu 实测弹出后约 300ms 丢一次）—— 焦点一丢，输入法
       打的字没人接收，用户看到的就是「键盘调不出来」。
       每 350ms 巡一次：焦点掉到 body（哪儿都没落）就补回输入框。
       只救 body，不抢别的控件（比如用户正点「清空」按钮时的焦点）；
       会话结束（imeClose）或开了新会话就自动停。 */
    if (ime.watch) clearInterval(ime.watch);
    ime.watch = setInterval(function () {
      if (session !== ime.session) { clearInterval(ime.watch); ime.watch = 0; return; }
      if (ime.composing || imeFocused()) return;
      var ae = document.activeElement;
      if (ae && ae !== document.body) return;   /* 焦点在别的控件上，别抢 */
      try { el.focus({ preventScroll: true }); } catch (e) {
        try { el.focus(); } catch (e2) { /* ignore */ }
      }
    }, 350);
    /* 兜底：焦点始终落不进输入框（电视盒子常常根本没装输入法）才提示。
       到点后不急着宣判 —— 先再补一次 focus + showIme，有些慢 ROM 要两轮；
       输入法明明已经弹出（可视区变矮过）就更不能吓唬用户 */
    ime.failTimer = setTimeout(function () {
      ime.failTimer = 0;
      if (session !== ime.session) return;      /* 会话已换 / 已收键盘 */
      if (imeFocused() || ime.shown) return;    /* 焦点在 / 输入法已弹出 */
      if (S.overlay !== 'search' && S.overlay !== 'prompt') return;
      try { el.focus(); } catch (e) { /* ignore */ }
      try {
        if (window.PossiNative && window.PossiNative.showIme) window.PossiNative.showIme();
      } catch (e) { /* ignore */ }
      ime.failTimer = setTimeout(function () {
        ime.failTimer = 0;
        if (session !== ime.session || imeFocused() || ime.shown) return;
        if (S.overlay !== 'search' && S.overlay !== 'prompt') return;
        ime.failed = true;
        ime.shown = false;
        document.body.classList.remove('is-ime');
        toast('没唤出输入法：用屏幕字母键打字，或到系统设置里装一个输入法');
        var kb = document.querySelector('.kb-key.is-accent') || document.querySelector('.kb-key');
        if (kb) Focus.focus(kb);
      }, 600);
    }, 1200);
  }

  function imeClose() {
    ime.session++;                    /* 作废所有还在飞的兜底定时器 */
    if (ime.refocusTimer) { clearTimeout(ime.refocusTimer); ime.refocusTimer = 0; }
    if (ime.failTimer) { clearTimeout(ime.failTimer); ime.failTimer = 0; }
    if (ime.watch) { clearInterval(ime.watch); ime.watch = 0; }
    ime.shown = false;
    document.body.classList.remove('is-ime');
    var el = imeEl();
    if (el && document.activeElement === el) {
      try { el.blur(); } catch (e) { /* ignore */ }
    }
    try {
      if (window.PossiNative && window.PossiNative.hideIme) window.PossiNative.hideIme();
    } catch (e) { /* 预览环境没有原生桥 */ }
  }

  /** 输入法上按「搜索 / 完成」 */
  function imeSubmit() {
    imeClose();
    if (S.overlay === 'prompt') { savePrompt(); return; }
    if (S.overlay === 'search') { runSearch({ focusFirst: true }); }
  }

  /** 搜索完成且有结果、键盘收起 → 结果页铺满全屏（返回键先回到键盘态） */
  function searchIsFull() {
    return !!(S.search.kbHidden && S.search.done && S.search.items.length);
  }

  function searchSheetHTML() {
    var queryText = S.search.query;
    var hasGroups = (S.search.groups || []).length > 0;
    /* 输入字母串时这里实时显示「SHD → 说好的幸福呢」，让用户看得见自己在搜什么 */
    var predict = '<span class="sb-predict" id="search-predict"></span>';

    return '<div class="overlay" id="overlay-search">' +
      '<div class="sheet search-sheet' + (hasGroups ? ' is-multi' : '') +
        (S.search.kbHidden ? ' is-nokb' : '') +
        (searchIsFull() ? ' is-full' : '') + '">' +
        '<div class="search-bar">' +
          '<span class="sb-icon">' + icon('search') + '</span>' +
          /* 焦点停在这里按确认键 = 调出系统输入法；触屏直接点输入框，原生弹键盘 */
          '<div class="sb-field' + (queryText ? ' has-value' : '') + '" id="search-field" ' +
            'data-focusable data-action="kb-open" tabindex="0" ' +
            'aria-label="搜索输入框，按确认键弹出拼音键盘">' +
            '<input class="sb-real" id="search-query" type="text" value="' + esc(queryText) + '" ' +
              'placeholder="' + SEARCH_PLACEHOLDER + '" enterkeyhint="search" ' +
              'autocomplete="off" autocorrect="off" autocapitalize="off" spellcheck="false" ' +
              'aria-label="搜索关键词">' +
          '</div>' +
          predict +
          '<button class="sb-clear" data-focusable data-action="search-clear" aria-label="清空">' +
            icon('close') + '</button>' +
        '</div>' +
        /* 首字母猜出来的候选，钉在搜索栏正下方（不跟结果区一起滚） */
        '<div class="s-strip" id="search-strip">' + searchStripHTML() + '</div>' +
        '<div class="search-body">' +
          '<div class="search-sources" id="search-sources">' + searchSourcesHTML() + '</div>' +
          '<div class="search-left">' +
            '<div class="result-list" id="search-results">' + resultsHTML() + '</div>' +
          '</div>' +
          keyboardHTML() +
        '</div>' +
      '</div>' +
    '</div>';
  }

  /* ============================ 渲染：设置 ============================ */

  /* 一行一个设置：左边标题，右边「当前值 ›」。点这一行弹出二级菜单，
     所有可选项和说明文字都收进菜单里 —— 一屏能放下八个设置，
     而不是原来那样三行就把可视区塞满。 */
  /* 存真布尔的偏好 */
  var BOOL_PREFS = {
    motion: 1, safeArea: 1, hwDecode: 1, autoPlay: 1,
    imgCache: 1, bootStart: 1, resumeOn: 1, musicAlt: 1,
    /* 首页底部海报展示（设置 · 显示）：默认开，关掉后主页只剩剧照轮播 */
    posterRail: 1,
    /* 文字清晰（设置 · 外观）：关掉首页小字模糊投影 + 半透明白提实白 */
    crispText: 1,
    /* EXO 视频磁盘缓存 / P2P 直播引擎（V2.5.0） */
    videoCache: 1, p2pOn: 1, searchHistOn: 1
  };
  /* 存数字的偏好（菜单里用 '8' / '20' 这种字符串当 value，落库转成数字，
     不然 cacheDays 的 '0'（永久）会被当成布尔 false，变成「关」） */
  var NUM_PREFS = { buffer: 1, subSize: 1, danmakuSize: 1, cacheDays: 1, musicBit: 1, searchThreads: 1, searchHistMax: 1 };

  function prefValue(key) {
    var v = S.prefs[key];
    /* 菜单里有明确档位的直接显示那一档文案：
       否则缓冲会显示成裸数字 25、保留天数 0 会被当成「关」 */
    var menu = MENUS[key];
    if (menu && v !== undefined && v !== null && v !== '') {
      for (var i = 0; i < menu.length; i++) {
        var mv = menu[i].value !== undefined ? menu[i].value : menu[i].label;
        if (String(mv) === String(v)) return menu[i].label;
      }
    }
    if (v === true || v === '1') return '开';
    if (v === false || v === '0') return '关';
    if (v === undefined || v === null || v === '') return '未设置';
    return String(v);
  }

  function prefIsOn(key) {
    var v = S.prefs[key];
    return v === true || v === '1';
  }

  /* 海报墙（首页）开关：默认开，只有明确关掉才是关 */
  function homeWallOn() {
    return S.prefs.homeWall !== false && S.prefs.homeWall !== '0';
  }

  function sameValue(key, val) {
    /* 数值型偏好不能走布尔比较：cacheDays 的 '0' 是「永久」，
       按布尔算会把「3 天」也判成勾中「永久」 */
    if (!NUM_PREFS[key] && (val === '1' || val === '0')) {
      return prefIsOn(key) === (val === '1');
    }
    return String(S.prefs[key]) === String(val);
  }

  function setPref(key, val) {
    if (BOOL_PREFS[key] && (val === '1' || val === '0')) {
      S.prefs[key] = (val === '1');
    } else if (NUM_PREFS[key]) {
      S.prefs[key] = Number(val);
    } else {
      S.prefs[key] = val;
    }
    /* 图片缓存 / 开机自启 这两项原生侧也要知道：
       一个是冷启动时决定要不要清缓存目录，一个是 BOOT_COMPLETED 要不要拉起来。
       所以改完顺手写一份进 SharedPreferences，两边不能只改一边。 */
    if (key === 'imgCache' || key === 'bootStart') {
      var N = window.PossiNative;
      try {
        if (key === 'imgCache' && N && N.setImgCache) N.setImgCache(S.prefs.imgCache !== false);
        if (key === 'bootStart' && N && N.setBootStart) N.setBootStart(!!S.prefs.bootStart);
      } catch (e) { /* 浏览器里预览时没有原生桥，忽略 */ }
    }
    if (key === 'doh' || key === 'videoCache' || key === 'p2pOn') {
      syncNativeTuning([key]);
      if (key === 'doh') {
        var dN = window.PossiNative;
        if (dN && dN.setDoh) toast('安全 DNS 已切换，后续网络请求生效');
      }
    }
    if (key === 'searchThreads' || key === 'searchMode') syncSearchConfig();
  }

  /* o: { value, info, action, attrs, cls }
     info=true 是只读信息行（无箭头、不可聚焦） */
  /* 开关型偏好：iOS 风格拨钮，点击直接翻转（toggle-pref），替代「开/关」子菜单 */
  function setSwitchRow(key, title) {
    return '<button class="srow" data-focusable data-action="toggle-pref" data-key="' + key + '">' +
      '<span class="srow-t">' + title + '</span>' +
      '<span class="srow-r"><span class="switch' + (prefIsOn(key) ? ' is-on' : '') + '"></span></span>' +
    '</button>';
  }

  function setRow(key, title, o) {
    o = o || {};
    var cls = 'srow' + (o.cls ? ' ' + o.cls : '');
    var value = o.value !== undefined ? o.value : prefValue(key);
    if (o.info) {
      return '<div class="' + cls + ' is-info">' +
        '<span class="srow-t">' + title + '</span>' +
        '<span class="srow-v">' + value + '</span>' +
      '</div>';
    }
    var action = o.action || 'set-menu';
    var attrs = o.attrs || ('data-key="' + key + '"');
    return '<button class="' + cls + '" data-focusable data-action="' + action + '" ' + attrs + '>' +
      '<span class="srow-t">' + title + '</span>' +
      '<span class="srow-r">' +
        '<span class="srow-v">' + value + '</span>' +
        '<span class="srow-chev">' + icon('chevronRight') + '</span>' +
      '</span>' +
    '</button>';
  }

  /* 二级菜单定义。item 三种形态：
       { label, desc, value }        → 写进 prefs[key]，当前值打勾
       { label, desc, act, attrs }   → 直接走已有的 data-action（不打勾）
       { sep: true }                 → 分隔线
     字符串类选项没写 value，就用 label 本身当值。 */
  var MENUS = {
    theme: [
      { label: '深色', desc: '黑底浅字，暗房间看电视最舒服（默认）' },
      { label: '浅色', desc: '按白色设计稿来的亮色界面，白天更通透' },
      { label: '跟随日出日落', desc: '06:30 后自动切浅色，18:00 后切回深色' }
    ],
    fontScale: [
      { label: '标准', desc: '按 1920×1080 设计稿 1:1 还原，一屏信息量最大' },
      { label: '大', desc: '界面整体放大 4%，文字再放大到 110%：沙发上看着更轻松' },
      { label: '特大', desc: '界面整体放大 8%，文字放大到 122%：远距离 / 老花眼友好' }
    ],
    homePoster: [
      { label: '豆瓣热播', desc: '首页先铺豆瓣四榜：电影 / 剧集 / 综艺 / 动漫' },
      { label: '站点推荐', desc: '先铺当前站点的热门推荐；两路都会显示，只决定谁排在前面' }
    ],
    screenScale: [
      { label: '默认', desc: '按片源自身比例铺满，不改动画面' },
      { label: '16:9', desc: '强制 16:9，去掉上下黑边' },
      { label: '4:3', desc: '强制 4:3，老片 / 电视剧常用' },
      { label: '填充', desc: '拉伸铺满整块屏幕，比例会变形' },
      { label: '原始', desc: '不放大，保留片源原尺寸' },
      { label: '裁剪', desc: '铺满并裁掉多余部分，不变形但会切边' }
    ],
    /* 界面特效（复刻参考版三档）。「自动」的说明带检测结果，见 menuDef 里
       对 fx / perf / hwAccel 三个 key 的动态拼接 —— 换机器能看到真实判定。 */
    fx: [
      { label: '自动', desc: '推荐 · 按内核与实际渲染方式选择' },
      { label: '完整特效', desc: '磨砂墙用清晰底图做高斯模糊（能看出剧照结构）、双层文字投影、焦点卡大投影，面板毛玻璃全开；最接近设计稿，弱 GPU 上滑动会明显掉帧' },
      { label: '兼容模式', desc: '关掉毛玻璃等高负载特效，软件渲染或老显卡使用；帧率最高、延迟最低。有人操作时首页剧照轮换自动暂停，静置 30 秒后才恢复' }
    ],
    /* 性能优化：不动画质，只动「资源预算」——
       预加载窗口（同时挂多少张图）、滚动动画时长、海报解码宽度。 */
    perf: [
      { label: '自动', desc: '推荐 · 按内核与内存自动选择' },
      { label: '流畅优先', desc: '只挂视口附近的图、动画更短、海报按 280 宽解码：最省资源' },
      { label: '画质优先', desc: '提前挂好上下两屏的图、动画更从容、海报按 640 宽解码' }
    ],
    /* 图形兼容：落到原生 WebView 的图层类型，改完立刻生效并写进 SharedPreferences */
    hwAccel: [
      { label: '自动', desc: '由系统决定（默认）。走窗口级硬件加速，定制固件最稳' },
      { label: '开启', desc: '强制开启 WebView 硬件加速；仅在驱动异常、画面花屏时试' },
      { label: '关闭', desc: '软件渲染；仅在花屏 / 黑屏排查时用，否则更易闪烁、更吃 CPU' }
    ],
    /* 启动页：只影响冷启动 / 开机自启后的落点，不影响返回栈 */
    startPage: [
      { label: '首页', desc: '海报墙首页（默认）' },
      { label: '放映厅', desc: '直接进分类片库，跳过首页' },
      { label: '云盘', desc: '直接进 WebDAV 网盘浏览' }
    ],
    quality: [
      { label: '自动', desc: '按片源与带宽自动选择输出分辨率' },
      { label: '高清', desc: '优先请求 720P 档位' },
      { label: '超清', desc: '优先请求 1080P 档位' },
      { label: '4K', desc: '优先请求 2160P 档位，片源和带宽都要够' }
    ],
    /* 搜索并发 / 匹配模式（对齐影视仓 FastSearchActivity 的线程数与精确搜索） */
    searchThreads: [
      { label: '2 线程', value: '2', desc: '源站很弱或老盒子：最稳，慢一点但不容易把源打挂' },
      { label: '4 线程', value: '4', desc: '保守并发，弱网 / 老旧电视推荐' },
      { label: '6 线程', value: '6', desc: '默认：快慢兼顾，和影视仓默认线程数一致' },
      { label: '8 线程', value: '8', desc: '站点多、带宽好时更快出结果' },
      { label: '12 线程', value: '12', desc: '极限并发：大量站点同时返回，界面刷新更频繁' },
      { label: '16 线程', value: '16', desc: '仅在高性能设备尝试；某些源站可能限流' }
    ],
    searchMode: [
      { label: '模糊匹配', desc: '源站返回什么就显示什么，命中率最高（默认）' },
      { label: '精确匹配', desc: '过滤掉片名不含关键词的条目，结果更干净但可能漏掉别名影片' }
    ],
    searchHistMax: [
      { label: '10 条', value: '10', desc: '只留最近 10 次搜索' },
      { label: '20 条', value: '20', desc: '只留最近 20 次搜索' },
      { label: '30 条', value: '30', desc: '默认，只留最近 30 次搜索' },
      { label: '50 条', value: '50', desc: '保留更多历史关键词' },
      { label: '100 条', value: '100', desc: '上限 100 条，超过自动截断' }
    ],
    /* 安全 DNS（DoH）：交给本机代理统一解析，蜘蛛包 / EXO / 原生网络共用 */
    doh: [
      { label: '关闭（系统 DNS）', value: 'off', desc: '使用系统默认 DNS，兼容性最好' },
      { label: '阿里 DNS', value: 'alidns', desc: 'dns.alidns.com 加密查询，CDN 调度更准' },
      { label: '腾讯 DNS', value: 'dnspod', desc: 'doh.pub 加密查询，备用线路' },
      { label: '360 DNS', value: '360', desc: 'doh.360.cn 加密查询' }
    ],
    motion: [
      { label: '开', value: '1', desc: '苹果式 1.07 倍缩放与柔和阴影，手感最好' },
      { label: '关', value: '0', desc: '不做缩放，最省 GPU，老盒子建议关' }
    ],
    safeArea: [
      { label: '开', value: '1', desc: '自动留出画面边缘，避免被电视过扫描裁切' },
      { label: '关', value: '0', desc: '铺满整块屏幕，边角可能被裁掉一点' }
    ],
    hwDecode: [
      { label: '开', value: '1', desc: '交给电视芯片 MediaCodec 硬解，省电且流畅' },
      { label: '关', value: '0', desc: '强制软解，硬解花屏 / 绿屏时改这里' }
    ],
    autoPlay: [
      { label: '开', value: '1', desc: '打开片源后立即起播，遥控器只管暂停 / 快进' },
      { label: '关', value: '0', desc: '先停在详情页，确认后再播' }
    ],
    /* 缓冲预载：落到播放器 LoadControl 的 maxBufferMs，改完下次起播生效 */
    buffer: [
      { label: '8 秒', value: '8', desc: '最省内存，网络好时够用；128MB 堆的老盒子推荐' },
      { label: '15 秒', value: '15', desc: '折中档' },
      { label: '25 秒', value: '25', desc: '默认，弱网下更抗卡顿' },
      { label: '40 秒', value: '40', desc: '最抗卡顿，但囤的数据也最多' }
    ],
    /* 字幕字号：落到 PlayerView 的 SubtitleView，内嵌字幕轨跟着变 */
    subSize: [
      { label: '小', value: '18', desc: '离得近、不想挡画面时用' },
      { label: '标准', value: '20', desc: '默认字号' },
      { label: '大', value: '24', desc: '沙发距离 3 米左右刚好' },
      { label: '特大', value: '28', desc: '远距离 / 视力不好时用' }
    ],
    /* 弹幕字号：落到 DanmakuView 的轨道高度，改完立刻重排 */
    danmakuSize: [
      { label: '小', value: '15', desc: '不挡画面，弹幕多的时候清爽' },
      { label: '标准', value: '17', desc: '默认字号' },
      { label: '大', value: '20', desc: '远看更清楚' },
      { label: '特大', value: '24', desc: '弹幕少、想看得清楚时用' }
    ],
    /* 缓存保留天数：超过就清掉海报缓存，0 = 一直留着 */
    cacheDays: [
      { label: '永久', value: '0', desc: '不清，只在超过总上限时按最旧淘汰' },
      { label: '3 天', value: '3', desc: '每次启动清掉三天没碰过的海报' },
      { label: '7 天', value: '7', desc: '每次启动清掉一周没碰过的海报' },
      { label: '30 天', value: '30', desc: '每次启动清掉一个月没碰过的海报' }
    ],
    imgCache: [
      { label: '开', value: '1', desc: '海报存本机缓存，下次开屏直接读盘，最省流量' },
      { label: '关', value: '0', desc: '每次启动重新下载海报，省存储空间（关掉会立刻清掉已存的）' }
    ],
    bootStart: [
      { label: '开', value: '1', desc: '电视开机后自动进入 Possi（部分定制系统需自行加白名单）' },
      { label: '关', value: '0', desc: '开机停在桌面，手动打开' }
    ],
    resumeOn: [
      { label: '开', value: '1', desc: '退出时记住看到哪，首页出「继续观看」一行' },
      { label: '关', value: '0', desc: '不记录播放进度，首页也不显示这一行' }
    ],
    /* ---------- 音乐 ---------- */
    musicMode: [
      { label: '在线音乐', value: 'online', desc: '搜索网易云等在线音源，边下边放' },
      { label: '云盘音乐', value: 'dav', desc: '直接放 WebDAV 音乐目录里的文件，不联网搜' }
    ],
    musicBit: [
      { label: '标准 · 128k', value: '128', desc: '省流量，小水管也跟得上' },
      { label: '高品质 · 320k', value: '320', desc: '默认档，绝大多数歌都能拿到' },
      { label: '无损 · 999k', value: '999', desc: '要音源支持；拿不到会自动退回 320k' }
    ],
    musicAlt: [
      { label: '开', value: '1', desc: '当前音源放不出来，自动换别的音源再搜同一首，直到放出声' },
      { label: '关', value: '0', desc: '只放当前音源，放不出来就停' }
    ]
  };

  /* 弹幕源：跟 Danmaku.java 里的内置候选一一对应。
     勾几个就联合请求几个（原生侧合并去重），这就是「联合加载」的真实现。 */
  var DM_SOURCES = [
    { id: 'dmku', name: '直链反查', desc: 'dmku.hls.one · 按视频直链查，命中率看片源',
      api: 'https://dmku.hls.one/?ac=dm&url={url}' },
    { id: 'danmuicu', name: '弹弹play 主站', desc: 'api.danmu.icu · 按片名匹配剧集',
      api: 'https://api.danmu.icu/api/v2' },
    { id: 'lyz', name: '弹弹play 镜像 1', desc: 'fc.lyz05.cn · 主站连不上时用',
      api: 'https://fc.lyz05.cn/87654321/api/v2' },
    { id: 'uxi', name: '弹弹play 镜像 2', desc: 'danmu.56uxi.com · 再一个备用镜像',
      api: 'https://danmu.56uxi.com/api/v2' }
  ];

  /** 拼给原生播放器的弹幕接口串：勾选的源 + 自定义接口，用 || 分隔 */
  function danmakuApiForPlay() {
    var src = S.prefs.danmakuSrc || {};
    var list = [];
    for (var i = 0; i < DM_SOURCES.length; i++) {
      if (src[DM_SOURCES[i].id]) list.push(DM_SOURCES[i].api);
    }
    var custom = String(S.prefs.danmakuApi || '').replace(/^\s+|\s+$/g, '');
    if (custom) list.push(custom);
    return list.join('||');
  }

  /* 动态菜单：源仓库 / 缓存 / 邮箱 要现算（仓列表会变） */
  function menuDef(key) {
    /* 「自动」这一档要显示真实检测结果（复刻参考版「检测：硬件加速 …」那行）。
       每次开菜单现算：换机器、换内核都能看到当下判定，不是写死的文案。 */
    if (key === 'fx' || key === 'perf' || key === 'hwAccel') {
      var d = menuAutoDesc(key);
      return { items: MENUS[key].map(function (it) {
        return it.label === '自动' ? { label: it.label, desc: d } : it;
      }) };
    }
    if (MENUS[key]) return { items: MENUS[key] };
    /* 播放音源列表是运行时可变的（取决于导入了哪些洛雪音源），不能在 MENUS 里写死 */
    if (key === 'musicSrc') {
      var plist = (PM().playSources ? PM().playSources() : []);
      var avail = (PM().lxKeys ? PM().lxKeys() : []);
      var curSrc = PM().playSrc ? PM().playSrc() : 'auto';
      return {
        items: plist.map(function (s) {
          return {
            label: s.n, value: s.k,
            checked: s.k === curSrc,
            desc: s.key
              ? (avail.indexOf(s.key) >= 0
                  ? '可以从这个平台取直链'
                  : '没有音源，选了会退到别的平台')
              : '先问网易云，不行再换平台'
          };
        })
      };
    }
    if (key === 'repo') {
      var act = repoActive();
      var actId = act ? act.id : '';
      var items = repoList().map(function (r) {
        return {
          label: esc(r.name), desc: esc(r.url),
          act: 'repo-switch', attrs: 'data-id="' + esc(r.id) + '"',
          checked: r.id === actId
        };
      });
      if (!items.length) {
        items.push({ label: '还没有源仓库', desc: '先手动添加一个，或用手机扫码推送', act: 'noop' });
      }
      items.push({ sep: true });
      items.push({ label: '手动添加', desc: '填一个源仓库配置地址（json / txt / m3u）', act: 'repo-add' });
      items.push({ label: '扫码推送', desc: '电视上出二维码，手机微信扫一扫填地址', act: 'repo-qr' });
      items.push({ label: '重新载入', desc: '清掉配置缓存，从当前仓库重新拉一次', act: 'src-refresh' });
      return { items: items };
    }
    if (key === 'danmakuSrc') {
      var src = S.prefs.danmakuSrc || {};
      var items = DM_SOURCES.map(function (s) {
        return {
          label: s.name, desc: s.desc, toggle: true,
          value: s.id, checked: !!src[s.id]
        };
      });
      items.push({ sep: true });
      items.push({
        label: '自定义接口',
        desc: S.prefs.danmakuApi ? esc(S.prefs.danmakuApi) : '填一个带 {url} 或 {title} 的模板',
        act: 'open-config', attrs: 'data-key="danmakuApi"'
      });
      items.push({
        label: '恢复内置默认',
        desc: '取消全部勾选，交给内置候选按顺序兜底',
        act: 'danmaku-src-reset'
      });
      return { items: items };
    }
    return null;
  }

  function paneDisplayHTML() {
    return '<div class="panel">' +
        '<div class="panel-h">' + icon('monitor') + '外观与阅读</div>' +
        '<div class="set-grid">' +
          setRow('theme', '明暗主题') +
          setRow('fontScale', '字体大小') +
          /* 三档：界面特效管画质，性能优化管资源 —— 两行分开列，
             老机器可以「完整特效 + 流畅优先」，新机器可以「兼容模式 + 画质优先」 */
          setRow('fx', '界面特效') +
          setRow('perf', '性能优化') +
          setSwitchRow('motion', '聚焦缩放动画') +
          setSwitchRow('safeArea', '电视安全区') +
        '</div>' +
        '<div class="panel-note">界面特效决定「好不好看」（毛玻璃、模糊、过渡），' +
          '性能优化决定「花多少内存」（同时挂几张图、动画走多久、海报解多大）。' +
          '两者互不干扰，卡的时候先看性能优化。</div>' +
      '</div>' +
      '<div class="panel">' +
        '<div class="panel-h">' + icon('image') + '首页布局</div>' +
        '<div class="set-grid">' +
          setSwitchRow('homeWall', '海报墙（首页）') +
          setRow('homePoster', '首页海报推荐') +
          /* 开关型偏好：开=现状（继续观看 + 海报行），
             关=主页只留上半屏剧照轮播，底部海报区整块收起（body.no-rail） */
          setSwitchRow('posterRail', '首页海报展示') +
        '</div>' +
        '<div class="panel-note">海报墙关掉后首页不再加载（剧照轮播、海报行、取色全部跳过），' +
          '顶栏也不再有「首页」，开机直接落放映厅：配置低的机器靠这一项就能流畅起来。' +
          '海报推荐决定首页热播/历史那两列是否展示。</div>' +
      '</div>';
  }

  /** 播放与画面：跟「怎么看片」相关的设置集中在这里，不再和首页/外观混在一起 */
  function panePlaybackHTML() {
    return '<div class="panel">' +
        '<div class="panel-h">' + icon('layers') + '播放与解码</div>' +
        '<div class="set-grid">' +
          setSwitchRow('hwDecode', '优先硬件解码') +
          setSwitchRow('autoPlay', '自动播放') +
          setRow('buffer', '缓冲预载') +
          setRow('quality', '画质上限') +
          setRow('screenScale', '画面缩放方式') +
        '</div>' +
        '<div class="panel-note">解码 / 缓冲 / 画质 / 画面比例都在播放器里生效：' +
          '画质上限只影响多码率片源，单码率不会降质；硬解失败会自动落软解重试。</div>' +
      '</div>' +
      '<div class="panel">' +
        '<div class="panel-h">' + icon('monitor') + '播放兼容性</div>' +
        '<div class="set-grid">' +
          setRow('hwAccel', '图形兼容') +
        '</div>' +
        '<div class="panel-note">图形兼容改的是 WebView 的渲染层：' +
          '「自动」走窗口级硬件加速，是绝大多数机器的正确选择；' +
          '只有画面花屏 / 撕裂 / 整屏黑时才去动它。' +
          '强制开启后若整屏全黑，按一次遥控器的「菜单键」即可恢复自动。</div>' +
      '</div>';
  }

  /** 网络与搜索：DoH / P2P 直播引擎 / 搜索并发与历史，统一归到「网络」域 */
  function paneNetworkHTML() {
    return '<div class="panel">' +
        '<div class="panel-h">' + icon('compass') + '搜索</div>' +
        '<div class="set-grid">' +
          setRow('searchThreads', '搜索并发线程') +
          setRow('searchMode', '搜索匹配方式') +
          setSwitchRow('searchHistOn', '记住搜索历史') +
          setRow('searchHistMax', '搜索历史上限') +
          setRow('searchHistClear', '清空搜索历史', { value: '点一下清掉', action: 'search-hist-clear' }) +
        '</div>' +
        '<div class="panel-note">搜索线程越多并发越高，默认 6；老盒子建议 4~6。' +
          '精确匹配会过滤掉片名不含关键词的结果，模糊匹配保留源站全部返回。</div>' +
      '</div>' +
      '<div class="panel">' +
        '<div class="panel-h">' + icon('cloud') + '网络与直播引擎</div>' +
        '<div class="set-grid">' +
          setRow('doh', '安全 DNS（DoH）') +
          setSwitchRow('p2pOn', 'P2P 直播引擎') +
          setRow('p2pStatus', 'P2P 引擎状态', { value: p2pStatusLabel(), action: 'p2p-refresh' }) +
        '</div>' +
        '<div class="panel-note">安全 DNS 走加密查询解析片源与接口域名，开启后蜘蛛包 / EXO / 原生网络 / IJK 中继共用；' +
          'P2P 引擎（TVBus/TVCore 兼容层 + libjp.so）开启后支持 p2p://、tvbus://、jp:// 直播协议。</div>' +
      '</div>';
  }

  /** 存储与同步：本地缓存 + WebDAV 远程存储；清缓存/查占用都在这一页 */
  function paneStorageHTML() {
    return '<div class="panel">' +
        '<div class="panel-h">' + icon('layers') + '本地缓存</div>' +
        '<div class="set-grid">' +
          setSwitchRow('videoCache', '视频磁盘缓存') +
          setRow('cache', '缓存管理', { value: cacheLabel(), action: 'open-cache' }) +
          setRow('cacheDays', '缓存保留天数') +
          setSwitchRow('imgCache', '图片缓存') +
        '</div>' +
        '<div class="panel-note">视频磁盘缓存会把看过的分片存到本机（上限 512MB，自动淘汰），' +
          '4K 弱网回看、拖动更快；在「缓存管理」里可一键清空海报 / 爬虫 / 视频缓存。</div>' +
      '</div>' + paneWebdavHTML();
  }

  /** 系统与关于：系统行为 + 法务/帮助/更新/版本信息，收进最后一页 */
  function paneSystemHTML() {
    return '<div class="panel">' +
        '<div class="panel-h">' + icon('power') + '系统</div>' +
        '<div class="set-grid">' +
          setSwitchRow('resumeOn', '记录继续观看') +
          setRow('startPage', '启动页') +
          setSwitchRow('bootStart', '开机自启') +
        '</div>' +
        '<div class="panel-note">启动页只决定冷启动 / 开机自启后落到哪一页，不影响返回栈；' +
          '「记录继续观看」关闭后不再写入本地播放进度。</div>' +
      '</div>' + paneAboutHTML();
  }

  /* ============================ 设置面板：按「源」拆开 ============================
     原来源仓库 / 音乐 / 字幕 / WebDAV / 播放缓存 / 系统 全塞在「高级」一页里，
     遥控要一路往下滚才找得到一行。现在按「这是什么」拆成独立页，左侧导航
     用分组大标题：外观 / 源仓库（只放视频源与音乐源）/ 字幕与弹幕 / 网络存储 / 系统。
     ==================================================================== */

  /* 导航页里扫出来的候选配置：源仓库换地址、拉取失败时才出现，跟视频源放一起 */
  function sourceCandidatesHTML() {
    var out = '';
    if (S.source.error && S.source.candidates && S.source.candidates.length) {
      out = '<div class="panel">' +
        '<div class="panel-h">' + icon('compass') + '导航页里找到的候选配置</div>' +
        '<div class="set-grid">' +
          S.source.candidates.map(function (u) {
            return '<button class="srow" data-focusable data-action="src-candidate" ' +
                'data-url="' + esc(u) + '">' +
              '<span class="srow-t">' + esc(u) + '</span>' +
              '<span class="srow-r"><span class="srow-chev">' + icon('chevronRight') + '</span></span>' +
            '</button>';
          }).join('') +
        '</div>' +
      '</div>';
    }
    return out;
  }

  /* 设置里的「源配置」页 = 左侧「源仓库」大类的首页。
     上半是「视频源 / 音乐源」两个页签 + 源仓库列表 + 三个按钮
     （添加地址 / 扫码导入 / 重新载入），只放这几个东西；
     点播站点与直播频道那种长列表不放这儿 —— 首页顶栏左上角的源状态胶囊点一下
     就是同一个浮层，两处出现等于两套入口。
     下半「补充设置」：源仓库列表管不到、但确实属于源的几项
     （苹果CMS 直连接口、音乐来源 / 音质 / 自动换源 / 清缓存）。 */
  function paneSourcesHTML() {
    var p = S.prefs;
    return '<div class="panel hub-panel">' +
        '<div class="panel-h">' + icon('server') + '源仓库</div>' +
        '<div class="hub-in-settings">' + sourceHubHTML(true) + '</div>' +
      '</div>' +
      '<div class="panel">' +
        '<div class="panel-h">' + icon('sliders') + '接口与音乐</div>' +
        '<div class="set-grid">' +
          setRow('api', '苹果CMS 接口', {
            value: p.api ? '已配置' : '跟随源仓库',
            action: 'open-config', attrs: 'data-key="api"'
          }) +
          setRow('musicMode', '音乐来源', { value: rowValueText('musicMode') }) +
          setRow('musicSrc', '播放音源', { value: rowValueText('musicSrc') }) +
          setRow('musicBit', '音质', { value: rowValueText('musicBit') }) +
          setSwitchRow('musicAlt', '自动换源') +
          setRow('musicClear', '清空音乐缓存', {
            value: '点一下清掉', action: 'music-cache-clear'
          }) +
        '</div>' +
        '<div class="panel-note">苹果CMS 接口只在你手动填了独立接口时才生效；' +
          '音乐来源 / 音质 / 自动换源作用于「音乐」页的在线音源。' +
          '点播站点、直播频道的完整列表在首页左上角的源状态胶囊里点开。</div>' +
      '</div>';
  }


  /* 音乐源：在线音源 / 洛雪音源 / 云盘音乐 */

  /* 字幕与弹幕：在线字幕 Key、字号、弹幕源都归这一类 */
  function paneSubtitleHTML() {
    var p = S.prefs;
    return '<div class="panel">' +
        '<div class="panel-h">' + icon('doc') + '在线字幕</div>' +
        '<div class="set-grid">' +
          setRow('assrtToken', 'assrt 射手 Token', {
            value: p.assrtToken ? '已配置' : '未配置',
            action: 'open-config', attrs: 'data-key="assrtToken"'
          }) +
          setRow('osubKey', 'OpenSubtitles Key', {
            value: p.osubKey ? '已配置' : '未配置',
            action: 'open-config', attrs: 'data-key="osubKey"'
          }) +
          setRow('subSize', '字幕字号') +
          setRow('subHint', '怎么用', { value: '播放器 → 字幕 → 在线字幕', info: true }) +
        '</div>' +
      '</div>' +
      '<div class="panel">' +
        '<div class="panel-h">' + icon('layers') + '弹幕</div>' +
        '<div class="set-grid">' +
          setRow('danmakuSrc', '弹幕源', { value: danmakuSrcLabel() }) +
          setRow('danmakuSize', '弹幕字号') +
        '</div>' +
        '<div class="panel-note">两项都在播放器里生效：字幕走「播放器 → 字幕 → 在线字幕」，' +
          '弹幕按这里勾选的源联合请求（多个源合并去重，全不勾则用内置候选兜底）。</div>' +
      '</div>';
  }

  /* 网络存储：WebDAV 一整套 */
  function paneWebdavHTML() {
    var p = S.prefs;
    return '<div class="panel">' +
        '<div class="panel-h">' + icon('cloud') + '网络存储 · WebDAV</div>' +
        '<div class="set-grid">' +
          setRow('davUrl', '服务器地址', {
            value: p.davUrl ? esc(shortUrl(p.davUrl)) : '未配置',
            action: 'open-config', attrs: 'data-key="davUrl"'
          }) +
          setRow('davUser', '账号', {
            value: p.davUser ? esc(p.davUser) : '未填写',
            action: 'open-config', attrs: 'data-key="davUser"'
          }) +
          setRow('davPass', '密码', {
            value: p.davPass ? '已设置' : '未填写',
            action: 'open-config', attrs: 'data-key="davPass"'
          }) +
          setRow('davMusic', '音乐目录', {
            value: esc(p.davMusic || '/音乐'),
            action: 'open-config', attrs: 'data-key="davMusic"'
          }) +
          setRow('davTest', '连接测试', {
            value: davTestLabel(), action: 'dav-test'
          }) +
        '</div>' +
        '<div class="panel-note">填好地址与账号后，顶栏「云盘」直接浏览视频文件；' +
          '「音乐目录」是音乐页选「云盘音乐」时读的路径。' +
          '地址支持 http / https，带自签证书的请先在系统里信任。</div>' +
      '</div>';
  }

  /** 地址太长时只显示域名部分，跟 macOS 设置里那种省略一致 */
  function shortUrl(u) {
    var s = String(u || '');
    var m = /^[a-z]+:\/\/([^\/]+)/i.exec(s);
    return m ? m[1] : s;
  }

  /** 弹幕源：勾了几个显示几个 */
  function danmakuSrcLabel() {
    var src = S.prefs.danmakuSrc || {};
    var n = 0;
    for (var k in src) {
      if (Object.prototype.hasOwnProperty.call(src, k) && src[k]) n++;
    }
    return n ? n + ' 个源' : '内置默认';
  }

  /** 缓存管理行的值：拿原生报的大小，没拿到就显示「--」 */
  function cacheLabel() {
    if (!S.cache) return '计算中…';
    /* 浏览器里预览没有原生目录，别显示成「0 B」骗人 */
    if (S.cache.preview) return '预览环境';
    return fmtSize((S.cache.img || 0) + (S.cache.dex || 0) + (S.cache.video || 0));
  }

  /** P2P / TVBus 引擎状态行文案（点一下会实时刷新） */
  function p2pStatusLabel() {
    if (!S.prefs.p2pOn) return '已关闭';
    var info = S.p2p && S.p2p.info;
    if (!info) return '点一下刷新状态';
    if (info.running) {
      return '运行中 · 端口 ' + info.port + (info.version ? ' · ' + info.version : '');
    }
    return info.error ? ('未运行 · ' + info.error) : '未运行';
  }

  function fmtSize(bytes) {
    var b = Number(bytes) || 0;
    if (b < 1024) return b + ' B';
    if (b < 1024 * 1024) return (b / 1024).toFixed(0) + ' KB';
    if (b < 1024 * 1024 * 1024) return (b / 1024 / 1024).toFixed(1) + ' MB';
    return (b / 1024 / 1024 / 1024).toFixed(2) + ' GB';
  }

  function davTestLabel() {
    var t = S.davTest;
    if (!t) return '未测试';
    if (t.state === 'testing') return '测试中…';
    if (t.state === 'ok') return t.count + ' 项 · 通';
    return '失败';
  }

  /* ============================ 应用更新 ============================
     更新源：GitHub Releases（S1CCHEN/Possi，公开仓库）。
     前端负责检查版本、展示更新说明与进度、决定下载哪个架构的 APK；
     真正的流式下载、地址校验、安装权限与调起系统安装器在原生 AppUpdater。 */

  function verParts(s) {
    var m = String(s || '').replace(/^v/i, '').match(/\d+(?:\.\d+)*/);
    if (!m) return null;
    return m[0].split('.').map(function (x) { return parseInt(x, 10) || 0; });
  }

  function verCmp(a, b) {
    if (!a || !b) return 0;
    var n = Math.max(a.length, b.length);
    for (var i = 0; i < n; i++) {
      var d = (a[i] || 0) - (b[i] || 0);
      if (d) return d > 0 ? 1 : -1;
    }
    return 0;
  }

  function updateAsset(release) {
    var list = (release && release.assets) || [];
    var apks = [];
    for (var i = 0; i < list.length; i++) {
      if (/\.apk$/i.test(list[i].name || '')) apks.push(list[i]);
    }
    var is64 = /arm64/i.test(APP_VER.abi);
    var want = is64 ? /(arm64|phone)/i : /(armv7|armeabi|tv)/i;
    for (var j = 0; j < apks.length; j++) {
      if (want.test(apks[j].name || '')) return apks[j];
    }
    return apks.length ? apks[0] : null;
  }

  function updateProgressLabel(u) {
    var pct = (u.progress || 0);
    if (u.total > 0) {
      return '已下载 ' + pct + '%（' + fmtSize(u.got || 0) + ' / ' + fmtSize(u.total) + '）';
    }
    return '已下载 ' + pct + '%（' + fmtSize(u.got || 0) + '）';
  }

  function updateRowLabel() {
    var u = S.update;
    if (u.downloading) return '下载中 ' + (u.progress || 0) + '%';
    if (u.state === 'checking') return '正在检查…';
    if (u.state === 'available' && u.info) return '发现 ' + u.info.tag;
    if (u.state === 'done') return '已下载 · 待安装';
    if (u.state === 'latest') return '已是最新版本';
    if (u.state === 'error') return '检查失败，点此重试';
    return '当前 ' + (APP_VER.no || '');
  }

  function updateBadgeText() {
    var u = S.update;
    if (u.downloading) return '下载中 ' + (u.progress || 0) + '%';
    if (u.state === 'available' && u.info) return '有新版本';
    if (u.state === 'done') return '待安装';
    return '最新版';
  }

  function syncUpdateRow() {
    var row = document.querySelector('#settings-main [data-key="update"]');
    if (!row) return;
    var v = row.querySelector('.srow-v');
    if (v) v.textContent = updateRowLabel();
    var badge = document.querySelector('#settings-main .version-state');
    if (badge) badge.textContent = updateBadgeText();
  }

  function updateBtn(label, ico, action, main) {
    return '<button class="fb-btn' + (main ? ' is-main' : '') +
      '" data-focusable data-action="' + action + '">' +
      icon(ico) + label + '</button>';
  }

  function updateSheetHTML() {
    var u = S.update, info = u.info || {}, st = u.state;
    var cur = APP_VER.no || ('V' + APP_VER.name);
    var title = '软件更新', lead = '', body = '', acts = '';

    if (st === 'checking') {
      title = '正在检查更新…';
      lead = '正在连接 GitHub 获取最新版本信息，请稍候。';
      acts = updateBtn('关闭', 'close', 'close-overlay', false);
    } else if (st === 'error') {
      title = '检查更新失败';
      lead = '未能获取更新信息：' + esc(u.error || '网络异常') + '。请检查网络后重试。';
      acts = updateBtn('重新检查', 'refresh', 'update-recheck', true) + updateBtn('关闭', 'close', 'close-overlay', false);
    } else if (st === 'available' && u.info) {
      title = '发现新版本 ' + info.tag;
      lead = '当前版本 ' + esc(cur) + '，最新版本 ' + esc(info.tag) +
        (info.size ? '，安装包约 ' + fmtSize(info.size) : '') + '。';
      body = info.notes
        ? '<div class="fb-lead upd-notes-h">更新说明</div><pre class="fb-pre upd-notes">' + esc(info.notes) + '</pre>'
        : '';
      acts = updateBtn('立即更新', 'refresh', 'update-start', true) + updateBtn('稍后', 'close', 'close-overlay', false);
    } else if (st === 'downloading') {
      title = '正在下载更新…';
      lead = '正在下载 ' + esc(info.tag || '新版本') + ' 安装包，请保持网络畅通。';
      body = '<div class="upd-prog"><i id="update-bar" style="width:' + (u.progress || 0) + '%"></i></div>' +
        '<div class="upd-status" id="update-status">' + esc(updateProgressLabel(u)) + '</div>';
      acts = updateBtn('取消下载', 'close', 'update-cancel', true);
    } else if (st === 'done') {
      title = '更新包已下载';
      lead = u.installMsg || '更新包已下载完成，正在调起系统安装器；若没有弹出安装界面，可点击下方按钮重试。';
      acts = updateBtn('安装更新', 'check', 'update-install', true) + updateBtn('稍后', 'close', 'close-overlay', false);
    } else if (st === 'latest') {
      title = '已是最新版本';
      lead = '当前版本 ' + esc(cur) + '，GitHub 上暂无可用的新版本。';
      acts = updateBtn('重新检查', 'refresh', 'update-recheck', true) + updateBtn('关闭', 'close', 'close-overlay', false);
    } else {
      title = '软件更新';
      lead = '当前版本 ' + esc(cur) + '。点击下方按钮检查 GitHub Releases 上的最新版本。';
      acts = updateBtn('检查更新', 'refresh', 'update-recheck', true) + updateBtn('关闭', 'close', 'close-overlay', false);
    }

    return '<div class="overlay" id="overlay-update">' +
      '<div class="sheet fb-sheet upd-sheet">' +
        '<div class="sh-head">' +
          '<div class="fb-title">' + icon('refresh') + esc(title) + '</div>' +
          '<button class="sh-close" data-focusable data-action="close-overlay" aria-label="关闭">' +
            icon('close') + '</button>' +
        '</div>' +
        '<div class="fb-body">' +
          '<div class="fb-lead">' + lead + '</div>' +
          body +
          '<div class="fb-actions">' + acts + '</div>' +
        '</div>' +
      '</div>' +
    '</div>';
  }

  function checkUpdate(silent) {
    var u = S.update;
    if (u.checking) return;
    if (u.downloading) {
      if (!silent) toast('正在下载更新，请稍候');
      return;
    }
    u.checking = true;
    u.error = '';
    if (!silent) {
      u.state = 'checking';
      if (S.overlay === 'update') renderOverlay();
      syncUpdateRow();
    }
    API.githubLatestRelease('tv').then(function (rel) {
      u.checking = false;
      u.checked = true;
      var tag = (rel && rel.tag_name) ? String(rel.tag_name) : '';
      var latest = verParts(tag);
      var cur = verParts(APP_VER.name);
      var newer = !!(latest && cur && verCmp(latest, cur) > 0);
      var asset = updateAsset(rel);
      u.info = {
        tag: tag || '未命名版本',
        title: (rel && rel.name) || tag || '',
        notes: (rel && rel.body) || '',
        url: (rel && rel.html_url) || '',
        asset: asset,
        newer: newer,
        size: asset ? (asset.size || 0) : 0
      };
      u.state = newer ? 'available' : 'latest';
      try { localStorage.setItem('possi.update.checkedAt', String(Date.now())); } catch (e) {}
      syncUpdateRow();
      if (S.overlay === 'update') {
        /* 手动检查时重画面板，焦点落在主按钮上 */
        renderOverlay();
      }
      if (silent && newer) {
        toast('发现新版本 ' + u.info.tag + '，可在 设置 → 系统与关于 检查更新');
      }
    }).catch(function (err) {
      u.checking = false;
      u.state = 'error';
      u.error = (err && err.message) ? err.message : '网络异常';
      syncUpdateRow();
      if (S.overlay === 'update') renderOverlay();
      else if (!silent) toast('检查更新失败：' + u.error);
    });
  }

  function updateStart() {
    var u = S.update, info = u.info;
    if (u.downloading) return;
    if (!info || !info.newer || !info.asset || !info.asset.browser_download_url) {
      toast('当前没有可下载的安装包');
      return;
    }
    var N = window.PossiNative;
    if (!N || typeof N.updateDownload !== 'function') {
      toast('当前环境不支持应用内更新，请在浏览器打开 GitHub Releases 下载');
      return;
    }
    u.downloading = true;
    u.done = false;
    u.state = 'downloading';
    u.progress = 0;
    u.got = 0;
    u.total = info.size || 0;
    u.installMsg = '';
    var ok = false;
    try { ok = !!N.updateDownload(info.asset.browser_download_url); } catch (e) { ok = false; }
    if (!ok) {
      u.downloading = false;
      u.state = 'error';
      u.error = '无法开始下载，请稍后重试';
    }
    if (S.overlay === 'update') renderOverlay();
    syncUpdateRow();
  }

  function updateCancel() {
    if (!S.update.downloading) return;
    var N = window.PossiNative;
    try { if (N && typeof N.updateCancel === 'function') N.updateCancel(); } catch (e) {}
    var st = document.getElementById('update-status');
    if (st) st.textContent = '正在取消下载…';
  }

  function updateInstall() {
    var u = S.update;
    var N = window.PossiNative;
    if (!N || typeof N.updateInstall !== 'function') {
      toast('当前环境不支持应用内安装');
      return;
    }
    var r = '';
    try { r = String(N.updateInstall() || ''); } catch (e) { r = 'error:调用失败'; }
    if (r === 'started') {
      u.state = 'done';
      u.installMsg = '已调起系统安装器，请在电视上确认安装。';
    } else if (r === 'need-permission') {
      u.state = 'done';
      u.installMsg = '请在系统设置中允许本应用安装未知应用；授权后返回会自动继续安装。';
      toast('请允许安装未知应用');
    } else if (r === 'no-apk') {
      u.state = (u.info && u.info.newer) ? 'available' : 'latest';
      u.installMsg = '';
      toast('更新包不存在，请重新下载');
    } else {
      u.state = 'done';
      u.installMsg = '无法调起系统安装器：' + (r.indexOf('error:') === 0 ? r.slice(6) : r);
      toast('无法调起安装，请稍后重试');
    }
    if (S.overlay === 'update') renderOverlay();
    syncUpdateRow();
  }

  /* 原生 AppUpdater 通过 evaluateJavascript 回调到这里：
     {state:'progress',got,total} / {state:'done',size} / {state:'cancelled'}
     / {state:'error',msg} / {state:'permission-denied'} */
  window.__possiUpdate = function (ev) {
    if (!ev || typeof ev !== 'object') return;
    var u = S.update;
    var st = ev.state;
    if (st === 'progress') {
      if (!u.downloading) { u.downloading = true; u.state = 'downloading'; }
      u.got = Number(ev.got) || 0;
      u.total = Number(ev.total) > 0 ? Number(ev.total) : (u.total || 0);
      u.progress = u.total > 0 ? Math.min(100, Math.round(u.got * 1000 / u.total) / 10) : 0;
      /* 进度事件很密，只改进度条和文字，不整块重画面板 */
      var bar = document.getElementById('update-bar');
      if (bar) bar.style.width = u.progress + '%';
      var status = document.getElementById('update-status');
      if (status) status.textContent = updateProgressLabel(u);
      if (S.overlay !== 'update') {
        var rowv = document.querySelector('#settings-main [data-key="update"] .srow-v');
        if (rowv) rowv.textContent = updateRowLabel();
      }
    } else if (st === 'done') {
      u.downloading = false;
      u.done = true;
      u.progress = 100;
      u.got = Number(ev.size) || u.total;
      u.state = 'done';
      u.installMsg = '';
      if (S.overlay === 'update') {
        renderOverlay();
      } else {
        syncUpdateRow();
        toast('更新包已下载完成，准备安装');
      }
      setTimeout(function () { updateInstall(); }, 120);
    } else if (st === 'cancelled') {
      u.downloading = false;
      u.state = (u.info && u.info.newer) ? 'available' : 'latest';
      u.installMsg = '';
      if (S.overlay === 'update') renderOverlay(); else syncUpdateRow();
    } else if (st === 'permission-denied') {
      u.installMsg = '未授予安装未知应用权限，更新未完成；点击「安装更新」可重试。';
      if (S.overlay === 'update') renderOverlay();
      toast('未授予安装权限');
    } else if (st === 'error') {
      u.downloading = false;
      u.state = 'error';
      u.error = ev.msg ? String(ev.msg) : '下载失败';
      if (S.overlay === 'update') renderOverlay();
      else { syncUpdateRow(); openOverlay('update'); }
    }
  };

  function paneAboutHTML() {
    var c = D.contacts;
    var v = D.version;
    return '<div class="panel">' +
        '<div class="panel-h">' + icon('doc') + '法务条款</div>' +
        '<div class="set-grid">' +
          setRow('privacy', '隐私政策', {
            value: '查看', action: 'open-doc', attrs: 'data-doc="privacy"'
          }) +
          setRow('terms', '用户协议', {
            value: '查看', action: 'open-doc', attrs: 'data-doc="terms"'
          }) +
        '</div>' +
      '</div>' +
      '<div class="panel">' +
        '<div class="panel-h">' + icon('users') + '帮助与联系</div>' +
        '<div class="set-grid">' +
          setRow('mail', '作者邮箱', {
            value: esc(c.email), action: 'copy', attrs: 'data-copy="' + esc(c.email) + '"'
          }) +
          setRow('feedback', '问题反馈', {
            value: '带上诊断信息更快定位', action: 'open-feedback'
          }) +
          setRow('guide', '使用教程', {
            value: '六步完整教程', action: 'open-guide'
          }) +
        '</div>' +
      '</div>' +
      '<div class="panel">' +
        '<div class="panel-h">' + icon('refresh') + '软件更新</div>' +
        '<div class="set-grid">' +
          setRow('update', '检查更新', {
            value: esc(updateRowLabel()), action: 'check-update', attrs: 'data-key="update"'
          }) +
        '</div>' +
        '<div class="panel-note">从 GitHub Releases 获取最新版本，按本机架构自动选择安装包；下载完成后交由系统安装器覆盖安装。</div>' +
      '</div>' +
      '<div class="panel">' +
        '<div class="panel-h">' + icon('info') + '版本信息</div>' +
        '<div class="brand-row">' +
          '<span class="brand-mark"><img src="' + LOGO + '" alt="Possi"></span>' +
          '<span class="brand-copy"><span class="brand-name" style="display:block">Possi无限可能</span>' +
            '<span class="brand-slogan" style="display:block">' + v.no + '</span></span>' +
          '<span class="version-state">' + esc(updateBadgeText()) + '</span>' +
        '</div>' +
        '<div class="brand-meta">' +
          '<span>' + v.name + ' ' + v.no + '</span><span class="dot">·</span>' +
          '<span>Media3 1.11.1</span><span class="dot">·</span><span>Android TV</span>' +
        '</div>' +
        '<div class="about-list">' +
          '<div class="about-item"><b>播放内核</b>Media3 ExoPlayer 1.11.1（硬解优先，失败自动软解）</div>' +
          '<div class="about-item"><b>源仓库协议</b>兼容 sites / lives / spider / 多仓 urls 的公开配置格式</div>' +
          '<div class="about-item"><b>解析执行</b>自研 DexClassLoader 宿主，可直接运行 csp_* 爬虫脚本，无需额外内核</div>' +
          '<div class="about-item"><b>基于开源项目</b>TVBoxOSC、FongMi/TV、AndroidX Media3、CatVodTVSpider、lx-music-desktop（洛雪音乐），各自遵循其原始开源协议</div>' +
          '<div class="about-item"><b>音乐接口</b>洛雪自定义音源脚本（LX 音源格式，可自行导入 .js）、GD Studio 音乐 API、网易云 Web 接口，仅供个人搜索与播放使用</div>' +
        '</div>' +
        '<div class="panel-note">本应用只做界面与播放，不提供任何影视内容；片源均来自你自己配置的源仓库。</div>' +
      '</div>';
  }

  /* ============================ 法务文档 ============================
     设置 · 关于 · 法务条款 点进去的二级页。左侧导航还在，右侧换成文档 + 返回。
     文档内容按本应用的真实行为写（没有账号体系、不上传数据、片源由用户自备），
     不抄通用模板 —— 抄模板会出现「我们收集你的手机号」这种跟实现不符的条款。 */

  var DOCS = {
    privacy: {
      title: '隐私政策',
      ver: 'V1.0 · 2026 年 10 月 28 日生效',
      lead: [
        '在使用 Possi 无限可能（以下简称「本应用」）前，请先阅读本隐私政策，了解本应用会接触哪些数据、这些数据存在哪里、你如何删除它们。',
        '一句话总结：本应用没有账号体系，也不向开发者的服务器上传任何数据。你的源仓库、WebDAV 账号和观看记录只存在这台电视上。'
      ],
      sections: [
        { h: '第一条 本应用会处理的数据', items: [
          '1.1 源仓库地址与配置：用于拉取片源列表，保存在本机 localStorage 与缓存目录。',
          '1.2 WebDAV 服务器地址、账号、密码：仅用于访问你自己的 NAS，保存在本机 localStorage，除该服务器本身外不会发送给任何第三方。',
          '1.3 播放进度与观看记录：保存在本机，用于「继续观看」；可在设置里关掉记录，或直接清除。',
          '1.4 海报与剧照缓存：下载后保存在本机缓存目录，可在「存储与同步 · 缓存管理」中一键清除。'
        ]},
        { h: '第二条 本应用不会收集的信息', items: [
          '2.1 不收集姓名、手机号、身份证件、位置、通讯录、设备唯一标识等个人信息。',
          '2.2 不申请存储、相机、麦克风、通讯录等与播放无关的权限。',
          '2.3 不含任何统计 SDK、广告 SDK 或第三方埋点。'
        ]},
        { h: '第三条 会发生的第三方网络请求', items: [
          '3.1 向你自己配置的源仓库地址请求配置、分类、详情与播放地址。',
          '3.2 向片源所在的 CDN 请求视频流与海报图片。',
          '3.3 开启弹幕时，向弹幕接口发送片名或视频直链以匹配弹幕；接口地址可在「字幕与弹幕 · 弹幕源」里查看和修改。',
          '上述请求均由本机直接发出，不经过开发者服务器。对方服务器会按其自身隐私政策记录访问日志。'
        ]},
        { h: '第四条 数据的删除', items: [
          '4.1 「存储与同步 · 缓存管理」可清除全部海报缓存、spider 解压缓存与视频磁盘缓存。',
          '4.2 卸载本应用会一并删除本机保存的全部设置、记录与缓存。'
        ]},
        { h: '第五条 未成年人', items: [
          '5.1 本应用不面向未满 14 周岁的儿童单独提供服务。未成年人应在监护人陪同下使用，并由监护人负责所配置片源的合法性。'
        ]},
        { h: '第六条 政策变更', items: [
          '6.1 本政策随版本更新调整，实质变更会在版本说明中提示。继续使用即视为接受变更后的政策。'
        ]}
      ]
    },
    terms: {
      title: '用户服务协议',
      ver: 'V1.0 · 2026 年 10 月 28 日生效',
      lead: [
        '本协议是你与本应用开发者之间关于使用 Possi 无限可能（以下简称「本应用」）的约定。安装或使用本应用，即表示你已阅读并同意本协议全部内容。',
        '请特别注意：本应用只提供界面与播放能力，不提供、不存储、不传播任何影视内容。'
      ],
      sections: [
        { h: '第一条 软件性质', items: [
          '1.1 本应用是一个播放器外壳，用于读取并播放你自己配置的源仓库（公开的源配置协议）与 WebDAV 网盘中的媒体文件。',
          '1.2 本应用不内置任何片源、频道或下载地址，也不对第三方源仓库的可用性、合法性作任何担保。'
        ]},
        { h: '第二条 你的责任', items: [
          '2.1 你应确保所使用的源仓库、直播源与网盘内容来源合法，并自行承担由此产生的全部责任。',
          '2.2 你不得利用本应用传播违法信息，或从事侵犯他人著作权、商业秘密等行为。',
          '2.3 你应遵守所在国家或地区的法律法规。'
        ]},
        { h: '第三条 免责声明', items: [
          '3.1 本应用按「现状」提供，不对播放中断、片源失效、画质异常等作任何明示或默示担保。',
          '3.2 因第三方源仓库变更、网络故障、设备兼容性导致的问题，开发者不承担责任。',
          '3.3 因使用本应用产生的任何直接或间接损失，开发者不承担赔偿责任。'
        ]},
        { h: '第四条 知识产权', items: [
          '4.1 本应用的界面设计、图标与自研代码归开发者所有。',
          '4.2 本应用参考的开源项目（TVBoxOSC、FongMi/TV、Media3、CatVodTVSpider 等）版权归各自作者所有，遵循其原始开源协议。'
        ]},
        { h: '第五条 协议变更与终止', items: [
          '5.1 开发者可随版本更新调整本协议，更新后继续使用即视为接受。',
          '5.2 你若不同意本协议任何条款，应停止使用并卸载本应用。'
        ]}
      ]
    }
  };

  function docHTML(doc) {
    var d = DOCS[doc] || DOCS.privacy;
    var html = '<div class="doc-head">' +
        '<button class="doc-back" data-focusable data-action="doc-back">' +
          icon('back') + '<span>返回</span></button>' +
        '<div class="doc-title">' + icon('doc') + d.title + '</div>' +
      '</div>' +
      '<div class="doc-ver">' + esc(d.ver) + '　·　上下键翻页</div>' +
      '<div class="doc-body" data-focusable data-action="doc-scroll" tabindex="-1">';
    for (var i = 0; i < d.lead.length; i++) {
      html += '<div class="doc-lead">' + esc(d.lead[i]) + '</div>';
    }
    for (var s = 0; s < d.sections.length; s++) {
      var sec = d.sections[s];
      html += '<div class="doc-h">' + esc(sec.h) + '</div>';
      for (var k = 0; k < sec.items.length; k++) {
        html += '<p class="doc-p">' + esc(sec.items[k]) + '</p>';
      }
    }
    html += '<div class="doc-foot">— 完 —</div>';
    html += '</div>';
    return '<div class="panel doc-panel">' + html + '</div>';
  }

  function paneHTML() {
    /* 法务文档是「设置里的二级页」：左侧导航还在，右侧换成文档 + 返回 */
    if (S.settingsDoc) return docHTML(S.settingsDoc);
    if (S.settingsPane === 'sources') return paneSourcesHTML();
    if (S.settingsPane === 'playback') return panePlaybackHTML();
    if (S.settingsPane === 'network') return paneNetworkHTML();
    if (S.settingsPane === 'subtitle') return paneSubtitleHTML();
    if (S.settingsPane === 'storage') return paneStorageHTML();
    if (S.settingsPane === 'system' || S.settingsPane === 'about' || S.settingsPane === 'advanced') {
      return paneSystemHTML();
    }
    return paneDisplayHTML();
  }

  /* 左侧导航和右侧正文原本是两块互不相通的区域：
     导航最后一项（关于）按「下」找不到任何东西，焦点就卡死在左边，进不去正文。
     现在正文是两列网格，按几何位置算「右键」会按导航项的纵向位置落到不同行上
     （从「高级」按右键会直接跳到右边那一列的第二行）。所以固定死：
     导航任意一项按右键都进第一行，正文第一行/第一行右边那格按上键都回当前导航项。 */
  function wireSettingsNav() {
    var side = document.querySelector('#overlay-settings .set-side');
    var main = document.getElementById('settings-main');
    if (!side || !main) return;
    var navs = side.querySelectorAll('.set-nav');
    if (!navs.length) return;
    var rows = main.querySelectorAll('.srow[data-focusable], .hub-tab[data-focusable], [data-focusable]');
    if (!rows.length) return;
    var first = rows[0];
    first.setAttribute('data-settings-first', '1');
    /* 顶上一排（最多两格）往上都能回导航 */
    for (var i = 0; i < rows.length && i < 2; i++) {
      rows[i].setAttribute('data-nav-up', '.set-nav.is-current');
    }
    for (var j = 0; j < navs.length; j++) {
      navs[j].setAttribute('data-nav-right', '[data-settings-first]');
    }
    navs[navs.length - 1].setAttribute('data-nav-down', '[data-settings-first]');
  }

  function refreshSettingsMain() {
    var main = document.getElementById('settings-main');
    if (!main) return;
    /* 二级菜单挂在某一行下面，正文一重画那行就没了 —— 先收掉菜单 */
    if (S.setMenu) closeSetMenu(false);
    /* 左侧导航的高亮要跟着面板走：原来只重画正文，点「高级」正文换了、
       导航还亮着「关于」，看着像点错了。 */
    var side = document.querySelector('#overlay-settings .set-side');
    if (side) {
      var navs = side.querySelectorAll('.set-nav');
      for (var i = 0; i < navs.length; i++) {
        navs[i].classList.toggle('is-current', navs[i].getAttribute('data-pane') === S.settingsPane);
      }
    }
    /* 重画设置正文时要「原地换内容」：
       以前直接 innerHTML = ... 再 Focus.refresh('.set-nav.is-current')，
       结果每次源仓库状态一变，焦点就从你正在调的那一行跳回左边导航 ——
       用户说的「聚焦跟按钮走、按下键看不到下面的字」有一半是这个原因。 */
    var cur = Focus.current();
    var restore = null;
    if (cur && main.contains(cur)) {
      var sel = '';
      var act = cur.getAttribute('data-action');
      if (act) sel += '[data-action="' + act + '"]';
      var key = cur.getAttribute('data-key');
      if (key) sel += '[data-key="' + key + '"]';
      var val = cur.getAttribute('data-value');
      if (val) sel += '[data-value="' + val + '"]';
      var rid = cur.getAttribute('data-id');
      if (rid) sel += '[data-id="' + rid + '"]';
      if (sel) restore = sel;
    }
    /* 焦点已经落在被删掉的老节点上（异步重画把整块正文换了）：按记住的 key 找回来。
       这里不能限定 data-action —— 同样 key 的行在不同面板里 action 可能不同
       （「隐私政策」是 open-doc，文档返回后要能回到它身上）。 */
    if (!restore && S.settingsFocus) {
      restore = '[data-key="' + S.settingsFocus + '"]';
    }
    var keepTop = main.scrollTop;
    main.innerHTML = paneHTML();
    main.scrollTop = keepTop;
    /* 文档页要「标题固定、正文滚动」，靠这个 class 把 set-main 换成 flex 竖排 */
    main.classList.toggle('is-doc', !!S.settingsDoc);
    wireSettingsNav();
    /* 高级页的「缓存管理」要显示真实占用：进面板时补拉一次原生数据。
       放到下一个 tick，等 main.innerHTML 换完再改行值，否则改的是旧节点。 */
    if (S.settingsPane === 'storage' && !S.cache) {
      setTimeout(function () { loadCacheInfo(false); }, 0);
    }
    if (restore) {
      var next = main.querySelector(restore);
      if (next) {
        if (cur) cur.classList.remove('is-focused');
        Focus.focus(next, { scroll: false });
        return;
      }
    }
    Focus.refresh('.set-nav.is-current');
  }

  function settingsSheetHTML() {
    /* 设置重新按「你正在调什么」归类成 7 页 4 组：
       外观与播放（看什么/怎么显示）→ 内容（片源/字幕）→ 网络与数据（网络/搜索/缓存/WebDAV）→ 系统与关于。
       分组标题是不可聚焦的普通 div，遥控上下键会直接跳过它们。 */
    var navGroups = [
      { title: '外观与播放', items: [
        ['display', '外观与首页', 'monitor'],
        ['playback', '播放与画面', 'layers']
      ] },
      { title: '内容', items: [
        ['sources', '源与音乐', 'server'],
        ['subtitle', '字幕与弹幕', 'doc']
      ] },
      { title: '网络与数据', items: [
        ['network', '网络与搜索', 'compass'],
        ['storage', '存储与同步', 'cloud']
      ] },
      { title: '系统', items: [
        ['system', '系统与关于', 'info']
      ] }
    ];
    var navHTML = navGroups.map(function (g, gi) {
      /* 没有标题的那一组（字幕 / 网络存储）前面加一条分隔线：
         否则「音乐源」下面紧接着就是它们，看着像还是源仓库的子项 */
      var sep = (!g.title && gi > 0) ? '<div class="set-side-sep"></div>' : '';
      return sep + (g.title ? '<div class="set-side-group">' + g.title + '</div>' : '') +
        g.items.map(function (p) {
          return '<button class="set-nav' + (S.settingsPane === p[0] ? ' is-current' : '') + '" ' +
            'data-focusable data-action="settings-pane" data-pane="' + p[0] + '">' +
            icon(p[2]) + '<span>' + p[1] + '</span></button>';
        }).join('');
    }).join('');

    return '<div class="overlay" id="overlay-settings">' +
      '<div class="sheet settings-sheet">' +
        '<div class="sh-head">' +
          '<div class="sh-user"><span class="sh-avatar"><img src="img/avatar.png" alt=""></span>Possi 用户</div>' +
          '<button class="sh-close" data-focusable data-action="close-overlay" aria-label="关闭">' +
            icon('close') + '</button>' +
        '</div>' +
        '<div class="sh-body">' +
          '<aside class="set-side">' +
            '<div class="set-side-title">设置</div>' + navHTML +
            '<div class="set-side-sep"></div>' +
          '</aside>' +
          '<section class="set-main" id="settings-main">' + paneHTML() + '</section>' +
        '</div>' +
        '<div class="set-menu-layer" id="set-menu-layer"></div>' +
      '</div>' +
    '</div>';
  }

  /** 把原生那份设置（图片缓存 / 开机自启）同步回页面副本 */
  function syncNativePrefs() {
    var N = window.PossiNative;
    if (!N) return;
    var dirty = false;
    try {
      if (typeof N.getImgCache === 'function') {
        var on = !!N.getImgCache();
        if (S.prefs.imgCache !== on) { S.prefs.imgCache = on; dirty = true; }
      }
      if (typeof N.getBootStart === 'function') {
        var bs = !!N.getBootStart();
        if (S.prefs.bootStart !== bs) { S.prefs.bootStart = bs; dirty = true; }
      }
      /* 缓存保留天数：启动时按 mtime 清一次超期的海报（原生侧异步删，不阻塞开屏） */
      var days = parseInt(S.prefs.cacheDays, 10) || 0;
      if (days > 0 && typeof N.trimCache === 'function') N.trimCache(days);
    } catch (e) { /* 浏览器预览时没有原生桥 */ }
    if (dirty) API.savePrefs(S.prefs);
  }

  /* ============================ 缓存管理 ============================
     参考 macOS 那种「点设置 → 弹一张卡片」：位置、占用、清理按钮都在一处。
     数字全部来自原生 cacheInfo()（getCacheDir 下 img / spider_dex 两块），
     清理走 clearCache(kind)，清完重新拉一次数字，用户能立刻看到存储回来了。 */

  function loadCacheInfo(showLoading) {
    var N = window.PossiNative;
    if (!N || !N.cacheInfo) {
      /* 浏览器里预览：给一份假数据，方便看版式 */
      S.cache = { dir: '（预览环境，无原生缓存目录）', img: 0, imgCount: 0, dex: 0, free: 0,
        preview: true };
      syncCacheRow();
      if (S.overlay === 'cache') renderOverlay();
      return;
    }
    if (showLoading) { S.cache = null; }
    try {
      var raw = N.cacheInfo();
      S.cache = JSON.parse(raw || '{}');
    } catch (e) {
      S.cache = { dir: '', img: 0, imgCount: 0, dex: 0, free: 0 };
    }
    /* 面板开着就重画一下，让数字跟着变 */
    if (S.overlay === 'cache') renderOverlay();
    syncCacheRow();
  }

  /** 设置页里「缓存管理」那一行的值跟着变 */
  function syncCacheRow() {
    var row = document.querySelector('#settings-main [data-key="cache"] .srow-v');
    if (row) row.textContent = cacheLabel();
  }

  /** 行右边那格显示什么：多数直接取 prefs 值，少数（弹幕源 / 缓存 / 测试结果）要现算 */
  function rowValueText(key) {
    if (key === 'danmakuSrc') return danmakuSrcLabel();
    if (key === 'cache') return cacheLabel();
    if (key === 'davTest') return davTestLabel();
    if (key === 'musicSrc') {
      return PM().playSrcName ? PM().playSrcName(S.prefs.musicPlaySrc || 'auto') : '自动';
    }
    if (key === 'musicBit') {
      var b = Number(S.prefs.musicBit) || 320;
      return b === 999 ? '无损' : (b === 128 ? '标准 128k' : '高品质 320k');
    }
    if (key === 'musicMode') return S.music.mode === 'dav' ? '云盘音乐' : '在线音乐';
    if (key === 'musicAlt') return S.prefs.musicAlt === false ? '关' : '开';
    return prefValue(key);
  }

  /** 清掉页面自己存的首页数据缓存（localStorage 里 possi:home:v1:*） */
  function clearHomeCache() {
    try {
      var drop = [];
      for (var i = 0; i < window.localStorage.length; i++) {
        var k = window.localStorage.key(i);
        if (k && k.indexOf(HOME_CACHE_PREFIX) === 0) drop.push(k);
      }
      for (var j = 0; j < drop.length; j++) window.localStorage.removeItem(drop[j]);
    } catch (e) { /* ignore */ }
  }

  function cacheSheetHTML() {
    var c = S.cache;
    /* 浏览器里预览没有原生缓存目录：整块都显示「预览环境」，别报一串 0 B */
    var pv = !!(c && c.preview);
    var imgSize = c && !pv ? fmtSize(c.img) : (pv ? '—' : '…');
    var dexSize = c && !pv ? fmtSize(c.dex) : (pv ? '—' : '…');
    var total = c && !pv ? fmtSize((c.img || 0) + (c.dex || 0)) : (pv ? '预览环境' : '…');
    var free = c && c.free ? fmtSize(c.free) : '未知';
    return '<div class="overlay" id="overlay-cache">' +
      '<div class="sheet cache-sheet">' +
        '<div class="sh-head">' +
          '<div class="cache-title">' + icon('layers') + '缓存管理</div>' +
          '<button class="sh-close" data-focusable data-action="close-overlay" aria-label="关闭">' +
            icon('close') + '</button>' +
        '</div>' +
        '<div class="cache-body">' +
          '<div class="cache-total"><b>' + total + '</b>' +
            '<span>海报 ' + imgSize + ' · spider ' + dexSize + '</span></div>' +
          '<div class="cache-rows">' +
            '<div class="cache-row"><span class="cache-k">缓存位置</span>' +
              '<span class="cache-v" title="' + esc(c && c.dir || '') + '">' +
                esc(c && c.dir || '读取中…') + '</span></div>' +
            '<div class="cache-row"><span class="cache-k">海报文件</span>' +
              '<span class="cache-v">' + (c ? (c.imgCount || 0) + ' 个' : '…') + '</span></div>' +
            '<div class="cache-row"><span class="cache-k">保留天数</span>' +
              '<span class="cache-v">' + prefValue('cacheDays') + '</span></div>' +
            '<div class="cache-row"><span class="cache-k">可用空间</span>' +
              '<span class="cache-v">' + free + '</span></div>' +
          '</div>' +
          '<div class="cache-actions">' +
            '<button class="cache-btn" data-focusable data-action="cache-clear" data-kind="img">' +
              icon('image') + '清理海报缓存</button>' +
            '<button class="cache-btn is-main" data-focusable data-action="cache-clear" data-kind="all">' +
              icon('trash') + '清理全部缓存</button>' +
          '</div>' +
          '<div class="cache-note">清理后海报要重新下载，源仓库配置也会重新拉一次。' +
            '保留天数在「存储与同步 · 本地缓存」里改。</div>' +
        '</div>' +
      '</div>' +
    '</div>';
  }

  /* ============================ BUG 反馈 ============================
     没有服务端，所以不做「提交」这种假按钮：直接把诊断信息摊开，
     一键复制发给作者。信息里带设备、播放器、源仓库、缓存状态，
     这三样基本能定位九成问题。 */

  function feedbackText() {
    var p = S.prefs;
    var repo = repoActive();
    var cfg = S.source.config;
    var N = window.PossiNative;
    var dev = '未知设备';
    try { if (N && N.deviceInfo) dev = N.deviceInfo(); } catch (e) { /* ignore */ }
    var lines = [
      '【Possi 问题反馈】',
      '版本：' + D.version.name + ' ' + D.version.no,
      '设备：' + dev,
      '播放器：Media3 1.11.1',
      '源仓库：' + (repo ? repo.name + ' (' + repo.url + ')' : '未配置'),
      '载入状态：' + (S.source.error ? ('失败 - ' + S.source.error)
        : cfg ? (cfg.sites.length + ' 站点 / ' + cfg.lives.length + ' 直播源') : '尚未载入'),
      '当前站点：' + ((activeSite() && activeSite().name) || '未选择'),
      '缓存：' + cacheLabel() + (S.cache ? '（海报 ' + (S.cache.imgCount || 0) + ' 个）' : ''),
      '设置：主题 ' + p.theme + ' · 缩放 ' + p.screenScale + ' · 画质 ' + p.quality +
        ' · 缓冲 ' + p.buffer + 's · 硬解 ' + (p.hwDecode !== false ? '开' : '关'),
      '时间：' + new Date().toLocaleString('zh-CN'),
      '',
      '【问题描述】',
      '（在这里补充：哪个片子、点了什么、出现了什么现象）'
    ];
    return lines.join('\n');
  }

  function feedbackSheetHTML() {
    return '<div class="overlay" id="overlay-feedback">' +
      '<div class="sheet fb-sheet">' +
        '<div class="sh-head">' +
          '<div class="fb-title">' + icon('bug') + '问题反馈</div>' +
          '<button class="sh-close" data-focusable data-action="close-overlay" aria-label="关闭">' +
            icon('close') + '</button>' +
        '</div>' +
        '<div class="fb-body">' +
          '<div class="fb-lead">把下面这段诊断信息连同问题描述一起发给作者，定位会快很多。' +
            '点「复制」后粘到邮件或聊天窗口即可。</div>' +
          '<pre class="fb-pre">' + esc(feedbackText()) + '</pre>' +
          '<div class="fb-actions">' +
            '<button class="fb-btn is-main" data-focusable data-action="copy-feedback">' +
              icon('copy') + '复制诊断信息</button>' +
            '<button class="fb-btn" data-focusable data-action="copy" ' +
              'data-copy="' + esc(D.contacts.email) + '">' + icon('mail') + '复制邮箱</button>' +
          '</div>' +
          '<div class="fb-mail">作者邮箱：' + esc(D.contacts.email) + '</div>' +
        '</div>' +
      '</div>' +
    '</div>';
  }

  /* ============================ 引导页 / 使用教程 ============================
     首次安装自动弹一次（guideDone 记住）；设置 → 系统与关于 → 使用教程 可随时重开。
     六步讲完：能干什么 → 遥控器 → 配源 → 浏览搜索 → 播放字幕 → 网盘音乐。
     每一步都写「从哪进、按什么、看到什么算成功、不成怎么办」，不是一句话带过。 */

  var GUIDE_STEPS = [
    {
      title: '欢迎使用',
      lead: 'Possi 无限可能是给电视遥控器设计的私人影音播放器：方向键走焦点，OK 确认，返回退一层。' +
        '看完这六步，你就能自己配源、找片、播放、接网盘。',
      blocks: [
        { h: '它能做什么', p: '首页海报墙、直播频道、搜索、影片详情、内置播放器（硬解优先）、在线字幕与弹幕、' +
          'WebDAV 网盘浏览、音乐播放。内容全部来自你自己配置的源仓库或网盘，软件本身不含任何片源。' },
        { h: '你需要准备', p: '最少一个源仓库地址（一段 http/https 链接，json / txt / m3u 都行）就能用；' +
          '有 NAS 的话再准备 WebDAV 地址、账号、密码。暂时没有也能先看完界面。' },
        { h: '六步顺序', p: '① 遥控器怎么按 → ② 配置源仓库 → ③ 首页与搜索 → ④ 播放与字幕 → ⑤ 网盘与音乐 → ⑥ 常见问题。' +
          '每步都能用左边的列表或底部「上一步 / 下一步」切换。' }
      ]
    },
    {
      title: '遥控器操作',
      lead: '整套界面只用五个键：上下左右、OK、返回。没有二级菜单，焦点在哪就是选中哪。',
      blocks: [
        { h: '方向键 = 移动高亮', p: '上下左右移动白色高亮框。海报墙里左右走同一行、上下换一行；' +
          '设置里上下走行、左右在「侧栏 ↔ 右侧内容」之间跳。' },
        { h: 'OK / 确定 = 打开', p: '高亮到海报按 OK 进详情，详情里按 OK 直接播放；' +
          '高亮到按钮或设置行按 OK 等于点一下（比如「添加地址」「重新载入」）。' },
        { h: '返回 = 退一层', p: '播放器里按返回退出播放；有弹层时按返回收起弹层；' +
          '在设置里按返回回到设置首页，再按一次退回主界面。首页按返回不会退出软件。' },
        { h: '找不到焦点', p: '随便按一下方向键，高亮框就会回到上次停留的位置。' },
        { h: '长按 / 连续按', p: '在列表里一直按同一个方向键会连续滚动；播放器里长按左右是快速拖动进度。' }
      ]
    },
    {
      title: '配置源仓库',
      lead: '这一步最关键：源仓库决定了你能搜到、看到哪些片。入口只有一处 —— 设置 → 源与音乐。',
      blocks: [
        { h: '① 进页面', p: '设置 → 源与音乐，页面上只有三样东西：视频源 / 音乐源 两个页签、源仓库列表、' +
          '「添加地址 / 扫码导入 / 重新载入」三个按钮。' },
        { h: '② 添加地址', p: '点「添加地址」，用遥控器把地址敲进去（或先在电脑上复制，再扫码导入）。' +
          '回车确认后会自动拉取配置；多仓地址（一个地址里套多个仓库）会自动展开成多条子仓库。' },
        { h: '③ 扫码导入（推荐）', p: '点「扫码导入」，电视上出现二维码；手机扫一下，在手机上粘贴地址并提交，' +
          '电视会自动收下这条地址并立即载入，不用一个字一个字敲。' },
        { h: '④ 切换与删除', p: '列表里一行就是一个仓库，点一下即切换，标着「使用中」的是当前生效的那个；' +
          '右侧垃圾桶是删除，删除当前仓库会自动切到列表里剩下的第一个。' },
        { h: '⑤ 载入失败怎么办', p: '先点「重新载入」清掉缓存重拉一次；还是失败就把地址放到手机浏览器里试，' +
          '能打开才说明地址有效；最后换一条别的仓库再试。载入成功后首页左上角会显示源名与站点数。' }
      ]
    },
    {
      title: '首页与搜索',
      lead: '配好源之后，首页、搜索、放映厅、直播都会自动有内容，不需要再单独设置。',
      blocks: [
        { h: '首页怎么看', p: '最上面是大幅推荐图（按左右可以换一部），往下是几行海报墙（今日热门、剧集、电影等），' +
          '底部一行是「继续观看」。焦点停在某张海报上，右侧会出现片名与简介。' },
        { h: '搜索怎么用', p: '点顶栏放大镜，或直接按遥控器上的搜索键，弹出软键盘：数字排常驻，字母区按 OK 输入；' +
          '边打边出候选条，按 OK 选中候选就能直接搜，不用把片名打完。' },
        { h: '筛选与分类', p: '放映厅和搜索结果页顶部可以按类型、年份、地区筛选，选完按 OK 应用，再按返回取消。' },
        { h: '详情页怎么读', p: '海报按 OK 进详情：上半是海报、评分、简介与演员，下半是播放线路与剧集列表；' +
          '先选一条线路，再选集数，按 OK 开始播放。' },
        { h: '继续观看', p: '播到一半退出，进度会记在本机；下次首页底部「继续观看」里直接续播。' }
      ]
    },
    {
      title: '播放与字幕',
      lead: '播放器是内嵌的 Media3，默认硬解优先，解不了会自动退回软解，不用手动切。',
      blocks: [
        { h: '播放器按键', p: '按 OK 呼出 / 收起控制条；左右方向键快退快进（长按拖动进度）；上下键调音量；返回退出播放。' },
        { h: '卡顿 / 黑屏', p: '先回详情页换一条播放线路；仍不行就去设置 → 播放与画面关掉「优先硬件解码」再试；' +
          '还卡可以把「缓冲预载」调大一点。' },
        { h: '在线字幕', p: '播放器 → 字幕 → 在线字幕，按片名自动匹配；想改字幕大小在设置 → 字幕与弹幕 → 字幕字号。' },
        { h: '弹幕', p: '播放器控制条上有弹幕开关；弹幕源与字号在设置 → 字幕与弹幕里勾选，' +
          '勾多个源会合并去重，一个都不勾就用内置候选。' }
      ]
    },
    {
      title: '网盘与音乐',
      lead: 'NAS 上的片子不必搬进源仓库，WebDAV 接上就能直接浏览播放。',
      blocks: [
        { h: '① 填 WebDAV', p: '设置 → 存储与同步：填服务器地址（例如 http://192.168.1.10:5005/）、账号、密码、音乐目录，' +
          '点「连接测试」，显示「N 项 · 通」就说明地址和账号都对了。' },
        { h: '② 云盘播放', p: '顶栏「云盘」里直接浏览 NAS 的文件夹与视频文件，按 OK 播放，进度同样记进「继续观看」。' },
        { h: '③ 音乐', p: '顶栏「音乐」有在线音源、洛雪音源、云盘音乐三个入口；洛雪音源的 .js 文件在' +
          '设置 → 源与音乐 → 音乐源 → 扫码导入，导入后点一行可启用 / 停用。' },
        { h: '常见问题', p: '首页空 → 源仓库没配或载入失败；播放黑屏 → 换线路或关硬解；' +
          '搜索没结果 → 该站点不支持搜索，换「可搜」站点；一直转圈 → 检查网络或换源。' },
        { h: '随时重看', p: '这份教程在「设置 → 系统与关于 → 使用教程」里随时能重新打开，也可以在这里点「开始使用」进入主界面。' }
      ]
    }
  ];

  function guideSheetHTML() {
    var step = Math.max(0, Math.min(GUIDE_STEPS.length - 1, S.guideStep || 0));
    var g = GUIDE_STEPS[step];
    var side = GUIDE_STEPS.map(function (s, i) {
      return '<div class="guide-step-item' + (i === step ? ' is-current' : '') +
        (i < step ? ' is-done' : '') + '">' +
        '<span class="guide-dot">' + (i < step ? icon('check') : (i + 1)) + '</span>' +
        '<span>' + esc(s.title) + '</span></div>';
    }).join('');
    var blocks = g.blocks.map(function (b) {
      return '<div class="guide-block"><div class="guide-block-h">' + esc(b.h) + '</div>' +
        '<div class="guide-block-p">' + esc(b.p) + '</div></div>';
    }).join('');
    return '<div class="overlay" id="overlay-guide">' +
      '<div class="sheet guide-sheet">' +
        '<div class="guide-head">' +
          '<div class="guide-title">' + esc(g.title) + '</div>' +
          '<div class="guide-count">第 ' + (step + 1) + ' 步 / 共 ' + GUIDE_STEPS.length + ' 步</div>' +
        '</div>' +
        '<div class="guide-body">' +
          '<aside class="guide-side">' + side + '</aside>' +
          '<section class="guide-main">' +
            '<div class="guide-lead">' + esc(g.lead) + '</div>' + blocks +
          '</section>' +
        '</div>' +
        '<div class="guide-foot">' +
          '<button class="guide-btn is-ghost" data-focusable data-action="guide-done">跳过</button>' +
          '<div class="guide-nav">' +
            (step > 0 ? '<button class="guide-btn" data-focusable data-action="guide-prev">上一步</button>' : '') +
            '<button class="guide-btn is-main" data-focusable data-action="guide-next">' +
              (step === GUIDE_STEPS.length - 1 ? '开始使用' : '下一步') + '</button>' +
          '</div>' +
        '</div>' +
      '</div>' +
    '</div>';
  }

  function finishGuide() {
    S.prefs.guideDone = true;
    API.savePrefs(S.prefs);
    S.guideStep = 0;
    closeOverlay();
  }

  /* ============================ WebDAV 连接测试 ============================
     真发一次 PROPFIND：通了说明地址 / 账号 / 密码都对，比「看起来填对了」靠谱。
     结果写到 S.davTest，行值显示「N 项 · 通」或「失败」。 */

  function runDavTest() {
    var p = S.prefs;
    if (!p.davUrl) { toast('先填服务器地址'); return; }
    S.davTest = { state: 'testing' };
    var row = document.querySelector('#settings-main [data-key="davTest"] .srow-v');
    if (row) row.textContent = davTestLabel();
    API.davList(p.davUrl, p.davUser || '', p.davPass || '', '').then(function (res) {
      var n = (res && res.entries ? res.entries.length : 0);
      S.davTest = { state: 'ok', count: n };
      if (row) row.textContent = davTestLabel();
      toast('连接成功 · 读到 ' + n + ' 项');
    }).catch(function (err) {
      S.davTest = { state: 'fail', msg: (err && err.message) || '失败' };
      if (row) row.textContent = davTestLabel();
      toast('连接失败：' + ((err && err.message) || '未知原因'));
    });
  }

  /* ============================ 二级菜单 ============================
     贴着触发那一行往下展开，右边缘对齐行尾（参考 macOS 设置的下拉）。
     电视端要点：菜单是独立焦点域（Focus.setScope），上下选、OK 确认、返回收起；
     收起后焦点必须回到刚才那一行，否则遥控器就「找不到自己了」。 */

  function setMenuInner(def, key) {
    return def.items.map(function (it) {
      if (it.sep) return '<div class="sm-sep"></div>';
      var checked = it.checked;
      if (checked === undefined) {
        if (it.value !== undefined) checked = sameValue(key, it.value);
        else if (it.act === undefined) checked = sameValue(key, it.label);
        else checked = false;
      }
      /* 多选项（弹幕源那种）：点一下切换勾选，菜单不关，可以连着勾好几个 */
      if (it.toggle) {
        return '<button class="sm-item' + (checked ? ' is-checked' : '') + '" data-focusable ' +
            'data-action="set-toggle" data-key="' + key + '" ' +
            'data-value="' + esc(it.value) + '">' +
          '<span class="sm-body">' +
            '<span class="sm-t">' + it.label + '</span>' +
            (it.desc ? '<span class="sm-d">' + it.desc + '</span>' : '') +
          '</span>' +
          '<span class="sm-check">' + icon('check') + '</span>' +
        '</button>';
      }
      var value = it.value !== undefined ? it.value : it.label;
      var attrs = it.act
        ? (it.attrs || '')
        : 'data-key="' + key + '" data-value="' + esc(value) + '"';
      return '<button class="sm-item' + (checked ? ' is-checked' : '') + '" data-focusable ' +
          'data-action="' + (it.act || 'set-pick') + '" ' + attrs + '>' +
        '<span class="sm-body">' +
          '<span class="sm-t">' + it.label + '</span>' +
          (it.desc ? '<span class="sm-d">' + it.desc + '</span>' : '') +
        '</span>' +
        '<span class="sm-check">' + icon('check') + '</span>' +
      '</button>';
    }).join('');
  }

  function placeMenu(box, anchor) {
    var sheet = document.querySelector('#overlay-settings .settings-sheet');
    if (!sheet || !box) return;
    var sr = sheet.getBoundingClientRect();
    var ar = anchor.getBoundingClientRect();
    var bw = box.offsetWidth;
    var bh = box.offsetHeight;
    var left = ar.right - sr.left - bw;
    if (left < 8) left = ar.left - sr.left;
    if (left + bw > sr.width - 8) left = sr.width - bw - 8;
    if (left < 8) left = 8;
    var top = ar.bottom - sr.top + 6;
    if (top + bh > sr.height - 8) {
      var above = ar.top - sr.top - bh - 6;
      top = above >= 8 ? above : Math.max(8, sr.height - bh - 8);
    }
    box.style.left = Math.round(left) + 'px';
    box.style.top = Math.round(top) + 'px';
  }

  function openSetMenu(key, anchor, focusValue) {
    var def = menuDef(key);
    if (!def || !anchor) return;
    var layer = document.getElementById('set-menu-layer');
    if (!layer) return;
    if (S.setMenu) closeSetMenu(false);
    S.setMenu = { key: key, anchor: anchor };
    layer.innerHTML = '<div class="set-menu" id="set-menu">' + setMenuInner(def, key) + '</div>';
    var box = layer.firstElementChild;
    placeMenu(box, anchor);
    layer.classList.add('is-open');
    Focus.setScope(box);
    /* focusValue：多选菜单重画后把焦点留在刚才点的那一项上，别跳回第一项 */
    var first = focusValue
      ? box.querySelector('[data-value="' + focusValue + '"]')
      : null;
    if (!first) first = box.querySelector('.sm-item.is-checked') || box.querySelector('[data-focusable]');
    Focus.focus(first, { scroll: false });
  }

  function closeSetMenu(restoreFocus) {
    var m = S.setMenu;
    if (!m) return false;
    S.setMenu = null;
    var layer = document.getElementById('set-menu-layer');
    if (layer) {
      layer.classList.remove('is-open');
      layer.innerHTML = '';
    }
    var ov = document.getElementById('overlay-settings');
    Focus.setScope(ov || document.body);
    if (restoreFocus !== false && m.anchor && document.contains(m.anchor)) {
      Focus.focus(m.anchor, { scroll: false });
    }
    return true;
  }

  /* ============================ 渲染：扫码推送源仓库 ============================
     电视上打字太难受，所以让手机填：原生在 8899 端口起一个极小 HTTP 服务，
     电视这边把地址画成二维码；手机微信扫码 → 网页填名称 + 地址 → 提交，
     原生通过 __possiRepoPush(name,url) 回调过来，这边直接 addRepo + 载入。 */

  function repoQrHTML() {
    var q = S.qr;
    var boxCls = q.url ? 'qr-box' : 'qr-box is-empty';
    return '<div class="overlay" id="overlay-qr">' +
      '<div class="sheet qr-sheet">' +
        '<div class="sh-head">' +
          '<div class="qr-title">扫码推送源仓库</div>' +
          '<button class="sh-close" data-focusable data-action="close-overlay" aria-label="关闭">' +
            icon('close') + '</button>' +
        '</div>' +
        '<div class="qr-body">' +
          '<div class="' + boxCls + '" id="qr-box">' +
            (q.url ? ''
                   : (q.error ? '接收服务启动失败' : '正在启动接收服务…')) +
          '</div>' +
          '<div class="qr-side">' +
            '<ol class="qr-steps">' +
              '<li>手机连和电视<b>同一个 Wi-Fi</b>，用<b>微信「扫一扫」</b>扫左边的码</li>' +
              '<li>网页里填「源仓库名称」和「源仓库地址」</li>' +
              '<li>点「推送到 Possi」，电视这边会自动添加并载入</li>' +
            '</ol>' +
            '<div class="qr-url">' + esc(q.url || (q.error ? '—' : '…')) + '</div>' +
            (q.error ? '<div class="qr-err">' + esc(q.error) + '</div>' : '') +
            '<div class="qr-state' + (q.done ? ' is-done' : '') + '">' +
              (q.done ? '已收到手机推送，正在载入源仓库…' : '等待手机提交…') + '</div>' +
          '</div>' +
        '</div>' +
        '<div class="qr-foot">' +
          '<button class="chip-btn" data-focusable data-action="repo-qr-retry">' + icon('refresh') + '重新生成</button>' +
          '<button class="chip-btn is-primary" data-focusable data-action="close-overlay">关闭</button>' +
        '</div>' +
      '</div>' +
    '</div>';
  }

  /* 画二维码：直接铺 canvas 像素，quiet zone 留 4 个模块 */
  /**
   * 把二维码画成一段 SVG 字符串。
   *
   * 为什么不用 canvas：真机（Android WebView）上实测，画布里的点阵数据明明在
   * （getImageData 数得出 8 万多个黑点），但合成到屏幕上是一片白 ——
   * canvas 被放在带圆角 + overflow:hidden 的弹层里，纹理上传失败。
   * SVG 是普通矢量节点，走的是常规绘制路径，任何 WebView 都不会翻车。
   */
  function qrSVG(text) {
    var m;
    try { m = window.PossiQR.matrix(text, 'M'); } catch (e) { m = null; }
    if (!m) return '';
    var quiet = 4;
    var n = m.size + quiet * 2;
    var d = '';
    for (var y = 0; y < m.size; y++) {
      for (var x = 0; x < m.size; x++) {
        if (m.bits[y * m.size + x]) {
          d += 'M' + (x + quiet) + ' ' + (y + quiet) + 'h1v1h-1z';
        }
      }
    }
    return '<svg class="qr-svg" viewBox="0 0 ' + n + ' ' + n + '"' +
      ' shape-rendering="crispEdges" xmlns="http://www.w3.org/2000/svg">' +
      '<rect width="' + n + '" height="' + n + '" fill="#ffffff"/>' +
      '<path d="' + d + '" fill="#101013"/></svg>';
  }

  function paintQR() {
    ensureQR(paintQRNow);
  }

  /* qrcode.js 已经挪出首屏脚本（扫码是低频功能，59KB 没必要挡开屏）。
     第一次真要用二维码时如果它还没下完，就在这里补载一次，回来再画；
     同时刻只发一次请求，后来的调用挂到同一次回调上。 */
  var qrLoading = false;
  var qrWaiters = [];
  function ensureQR(cb) {
    if (window.PossiQR) { cb(); return; }
    qrWaiters.push(cb);
    if (qrLoading) return;
    qrLoading = true;
    var s = document.createElement('script');
    s.src = 'js/qrcode.js';
    s.onload = s.onerror = function () {
      qrLoading = false;
      var ws = qrWaiters;
      qrWaiters = [];
      for (var i = 0; i < ws.length; i++) {
        try { ws[i](); } catch (e) { /* 单次绘制失败不影响其他 */ }
      }
    };
    document.body.appendChild(s);
  }

  function paintQRNow() {
    /* 两个弹层共用同一个 #qr-box，按当前栈顶决定用哪份地址 */
    var box = document.getElementById('qr-box');
    if (!box) return;
    var url = S.overlay === 'lx-qr' ? S.lxQr.url : S.qr.url;
    if (!url) return;
    var svg = qrSVG(url);
    if (!svg) return;
    box.className = 'qr-box';
    box.innerHTML = svg;
  }

  function stopRepoServer() {
    var N = window.PossiNative;
    S.qr.running = false;
    if (N && typeof N.stopRepoServer === 'function') {
      try { N.stopRepoServer(); } catch (e) { /* ignore */ }
    }
  }

  function openQr() {
    S.qr = { url: '', error: '', done: false, running: false };
    openOverlay('repo-qr');
    var N = window.PossiNative;
    if (!N || typeof N.startRepoServer !== 'function') {
      S.qr.error = '当前内核不支持扫码推送，请用「手动添加」';
      renderOverlay();
      return;
    }
    S.qr.running = true;
    try { N.startRepoServer(); } catch (e) {
      S.qr.error = '接收服务启动失败：' + (e.message || e);
      renderOverlay();
    }
  }

  /* 调试出口：真机排查时用 CDP 直接读页面状态（S 是闭包里的，外面拿不到） */
  window.__possiState = function () { return S; };
  /* 调试用：不启播放器也能看到「这一集会被当成第几集」 */
  window.__possiExtra = function (opts) { return playerExtra(opts); };

  /* 原生播放器的「选集 / 下一集」调到这里：换集必须重新问蜘蛛要地址，
     这件事只有页面做得了。走一遍完整的 playEpisode（含跨线路回退），
     解析出地址后再 play2 回播放器 —— 播放器是 singleTop，会走 onNewIntent 无缝换源。 */
  window.__possiPlayEp = function (idx) {
    var d = S.detail;
    if (!d || !d.item || !d.episodes || !d.episodes[idx]) {
      toast('这一集暂时取不到');
      return;
    }
    detailPrev.ep = d.episodes[idx];
    detailPrev.epName = d.episodes[idx].name || '';
    playEpisode(d.item, d.episodes[idx]);
  };

  /* 播放器把 EXO→IJK→软解全试完还是失败（PlayerActivity 回调）：
     按片名自动聚合搜索，优先挑一个「不是刚失败站点」的结果直接打开详情并起播；
     4K 网盘源/死源播不出来时会自动换到别的线路，而不是把错误卡留在屏上。
     同一片名+集数 90 秒内最多自动换 2 次，避免在几个坏源之间来回跳。 */
  var __autoSwitchGuard = { key: '', t: 0, n: 0 };
  window.__possiPlayError = function (title, ep, site) {
    var t = String(title || '').replace(/^\s+|\s+$/g, '');
    if (!t) return;
    var k = t + '|' + String(ep || '');
    var now = Date.now();
    if (__autoSwitchGuard.key !== k || now - __autoSwitchGuard.t > 90000) {
      __autoSwitchGuard.key = k;
      __autoSwitchGuard.t = now;
      __autoSwitchGuard.n = 0;
    }
    __autoSwitchGuard.n++;
    if (__autoSwitchGuard.n > 2) {
      toast('这部片暂时没有更多可用片源');
      return;
    }
    toast('《' + t + '》当前片源播放失败，正在自动聚搜其他片源…');
    function closeLayers() {
      try {
        var guard = 0;
        while (S.overlay && guard < 4) {
          if (!closeOverlay()) break;
          guard++;
        }
      } catch (e) { }
    }
    closeLayers();
    var handled = false;
    var guardTimer = null;
    var want = t.replace(/\s+/g, '').toLowerCase();
    function normTitle(s) {
      return String(s || '').replace(/<[^>]+>/g, '').replace(/\s+/g, '').toLowerCase();
    }
    function pickFrom(group) {
      if (!group || !group.items || !group.items.length) return null;
      /* 跳过刚失败的站点（按名称或 key 匹配） */
      if (site && (group.name === site || group.key === site)) return null;
      var exact = null, loose = null;
      for (var i = 0; i < group.items.length; i++) {
        var it = group.items[i];
        var nt = normTitle(it && it.title);
        if (!nt) continue;
        if (nt === want) { exact = it; break; }
        if (!loose && nt.indexOf(want) >= 0) loose = it;
      }
      /* 只认片名对得上的结果：源站对无关关键词有时也会塞默认列表，
         拿第一条会把「故障测试」这种搜索词开成毫不相干的剧 */
      return exact || loose;
    }
    var altJob = (typeof ensureSource === 'function' ? ensureSource().catch(function () { return null; }) : Promise.resolve(null))
      .then(function () {
        return API.aggregateSearch(t, searchSites(), function (g) {
          if (handled) return;
          var pick = pickFrom(g);
          if (!pick) return;
          handled = true;
          if (guardTimer) clearTimeout(guardTimer);
          var srcName = pick.siteName || g.name || '其他片源';
          toast('已找到其他片源：' + srcName + '，正在打开…');
          try {
            openDetail(pick);
          } catch (e) {
            searchByTitle(t);
          }
        }, function () { });
      });
    /* 6 秒还没找到可用结果：退回搜索页把结果铺给用户自己挑 */
    guardTimer = setTimeout(function () {
      if (handled) return;
      handled = true;
      closeLayers();
      searchByTitle(t);
    }, 6000);
    altJob.catch(function () {
      if (handled) return;
      handled = true;
      if (guardTimer) clearTimeout(guardTimer);
      closeLayers();
      searchByTitle(t);
    });
  };

  window.__possiRepoServer = function (url) {
    S.qr.url = String(url || '');
    S.qr.error = '';
    if (S.overlay === 'repo-qr') {
      var box = document.getElementById('qr-box');
      if (box) {
        box.className = 'qr-box';
      }
      paintQR();
      var st = document.querySelector('.qr-state');
      if (st && !S.qr.done) st.textContent = '等待手机提交…';
      var u = document.querySelector('.qr-url');
      if (u) u.textContent = S.qr.url;
    }
  };

  window.__possiRepoServerError = function (msg) {
    S.qr.error = String(msg || '接收服务启动失败');
    if (S.overlay === 'repo-qr') renderOverlay();
  };

  window.__possiRepoPush = function (name, url) {
    var item = addRepo(name, url);
    if (!item) {
      toast('推送的地址无效');
      return;
    }
    S.qr.done = true;
    if (S.overlay === 'repo-qr') renderOverlay();
    toast('已收到「' + item.name + '」，正在载入…');
    resetSourceState();
    refreshSourceUI();
    loadSource(true, false).then(function () {
      refreshHomeRows();
      refreshHall();
      toast('源仓库已切换：' + item.name);
    }).catch(function () {});
  };

  /* ============================ 渲染：输入弹层 ============================ */

  function promptSheetHTML() {
    var p = S.prompt;
    /* 音乐搜索也是搜索框，同样给拼音提示；网址 / 密码不需要 */
    var isMusic = p.key === 'music-q';
    return '<div class="overlay" id="overlay-prompt">' +
      '<div class="sheet prompt-sheet">' +
        '<div class="prompt-head">' +
          '<div class="prompt-title">' + p.label + '</div>' +
          '<div class="prompt-sub">' + (p.sub || (isMusic
            ? '按确认键调出输入法，直接打歌名或歌手'
            : '输入地址后按「保存」生效')) + '</div>' +
        '</div>' +
        '<div class="search-bar">' +
          '<span class="sb-icon">' + icon(isMusic ? 'search' : 'key') + '</span>' +
          /* 和搜索页一致：真实输入框，确认键 / 点按 → 系统输入法 */
          '<div class="sb-field' + (p.value ? ' has-value' : '') + '" id="prompt-field" ' +
            'data-focusable data-action="kb-open" tabindex="0" ' +
            'aria-label="输入框，按确认键弹出拼音键盘">' +
            '<input class="sb-real" id="prompt-value" type="text" value="' + esc(p.value || '') + '" ' +
              'placeholder="' + esc(isMusic ? '歌名 / 歌手，支持拼音全拼或首字母' : (p.placeholder || '')) + '" ' +
              'enterkeyhint="' + (isMusic ? 'search' : 'done') + '" ' +
              'autocomplete="off" autocorrect="off" autocapitalize="off" spellcheck="false">' +
          '</div>' +
          (isMusic ? '<span class="sb-predict" id="prompt-predict"></span>' : '') +
        '</div>' +
        (isMusic ? '<div class="s-strip" id="prompt-strip">' + promptStripHTML() + '</div>' : '') +
        '<div class="kb-panel">' +
          kbHeadHTML() +
          '<div class="kb-rows">' + keyboardRowsHTML() + '</div>' +
        '</div>' +
        '<div class="prompt-actions">' +
          '<button class="sheet-btn" data-focusable data-action="prompt-cancel">取消</button>' +
          '<button class="sheet-btn is-primary" data-focusable data-action="prompt-save">' +
            (p.ok || '保存') + '</button>' +
        '</div>' +
      '</div>' +
    '</div>';
  }

  /* ============================ 渲染：播放器 ============================ */

  function formatTime(sec) {
    sec = Math.max(0, Math.floor(sec));
    var h = Math.floor(sec / 3600);
    var m = Math.floor((sec % 3600) / 60);
    var s = sec % 60;
    var mm = (m < 10 ? '0' : '') + m;
    var ss = (s < 10 ? '0' : '') + s;
    return h > 0 ? (h + ':' + mm + ':' + ss) : (mm + ':' + ss);
  }

  function playerHTML() {
    var it = S.player.item || D.hero;
    var pct = Math.max(0, Math.min(100, S.player.progress * 100));
    var meta = [it.year, it.genre, it.rating ? ('★ ' + it.rating) : ''].filter(Boolean).join(' · ');
    var isDirect = !!it.url;
    var videoHTML = isDirect
      ? '<video class="player-video" id="possi-video" src="' + esc(it.url) + '" autoplay playsinline preload="auto"></video>'
      : '';
    var hint = isDirect
      ? 'Media3 / 浏览器直连片源 · 支持 HLS · 4K 硬解'
      : '演示播放器 · 配置源仓库后播放真实片源';

    return '<div class="overlay is-player" id="overlay-player">' +
      '<div class="player-surface" style="background-image:' + posterBg(it) + '"></div>' +
      videoHTML +
      '<div class="player-top">' +
        '<button class="player-back" data-focusable data-action="close-overlay">' +
          icon('back') + '返回</button>' +
        '<div class="player-back" style="pointer-events:none">' + icon('volume') + '杜比音效</div>' +
      '</div>' +
      '<div class="player-info">' +
        '<h2>' + esc(it.title) + '</h2>' +
        '<div class="pi-meta">' + meta + '</div>' +
        '<div class="pi-hint">' + icon('info') + ' ' + hint + '</div>' +
      '</div>' +
      '<div class="player-bar">' +
        '<div class="player-seek" data-focusable data-action="seek" tabindex="0">' +
          '<span class="seek-track">' +
            '<span class="seek-buffer" style="width:' + Math.min(100, pct + (isDirect ? 2 : 18)) + '%"></span>' +
            '<span class="seek-fill" id="seek-fill" style="width:' + pct + '%"></span>' +
            '<span class="seek-knob" id="seek-knob" style="left:' + pct + '%"></span>' +
          '</span>' +
        '</div>' +
        '<div class="player-seek-time"><span id="seek-cur">' +
          formatTime(S.player.progress * S.player.duration) + '</span>' +
          '<span>' + formatTime(S.player.duration) + '</span></div>' +
        '<div class="player-controls">' +
          '<button class="pl-btn is-main" data-focusable data-action="toggle-play" id="btn-play">' +
            icon(S.player.playing ? 'pause' : 'play') + '</button>' +
          '<button class="pl-text" data-focusable data-action="toast" data-msg="字幕：简体中文">字幕</button>' +
          '<button class="pl-text" data-focusable data-action="toast" data-msg="选集面板开发中">选集</button>' +
          '<button class="pl-text" data-focusable data-action="toast" data-msg="倍速 1.0×">倍速 1.0×</button>' +
        '</div>' +
      '</div>' +
    '</div>';
  }

  /* ============================ 弹层管理 ============================ */

  /* ---------------- 音源管理 ---------------- */

  function lxMgr() {
    return window.PossiLxMgr || null;
  }

  /** 设置页里那一行显示的摘要 */
  function lxSummaryText() {
    var m = lxMgr();
    if (!m) return '不可用';
    var s = m.snapshot();
    if (s.loading) return '载入中…';
    if (!s.items.length) return '未导入';
    var ok = 0;
    for (var i = 0; i < s.items.length; i++) {
      if (s.items[i].ok) ok++;
    }
    return ok + ' / ' + s.items.length + ' 可用';
  }

  /**
   * 音源加载进度有变化。这个回调由 lx-manager 在每个源加载完时触发 ——
   * 音源是后台慢慢载的，页面早就画好了，不主动刷一下 chip 会一直停在
   * 「导入音源」上，用户以为没生效。
   */
  /** 音乐页那颗「音源 N」chip：按当前状态就地改文字与配色 */
  function refreshLxChip() {
    /* 音乐页上不再摆音源 chip（都收进设置了），这里改成刷设置里「音源管理」那行的当前值 */
    var row = document.querySelector('.srow[data-key="lxsrc"] .srow-v');
    if (!row) return;
    var st = PM().lxStatus ? PM().lxStatus() : null;
    var label = '未导入';
    if (st && st.loading) label = '载入中…';
    else if (st && st.ok > 0) label = '已接入 ' + st.ok + ' 个';
    if (row.textContent !== label) row.textContent = label;
  }

  window.__possiLxChanged = function () {
    if (S.overlay === 'lxsrc') refreshLxScreen();
    /* 音源是在启动 2.5 秒后才开始载的，那时候用户多半还在首页，
       所以只在音乐页时才改 chip 是不够的 —— 进音乐页时也要补一次 */
    if (S.route === 'music') refreshLxChip();
  };

  /** 源 key -> 中文名 */
  var LX_KEY_NAME = {
    kw: '酷我', kg: '酷狗', tx: 'QQ', wy: '网易云', mg: '咪咕',
    qsvip: '汽水', local: '本地'
  };

  function lxStatusText(it) {
    if (it.crashed) return '上次卡死';
    if (!it.enabled) return '已禁用';
    if (it.ok) return '可用';
    return '失败';
  }

  function lxStatusClass(it) {
    if (it.crashed) return ' is-crash';
    if (!it.enabled) return ' is-off';
    if (it.ok) return ' is-ok';
    return ' is-bad';
  }

  function lxSrcHTML() {
    var m = lxMgr();
    var s = m ? m.snapshot() : { items: [], loading: false, total: 0, done: 0, current: '', sources: [] };

    /* 把「有哪些平台能用」汇总成一行，用户最关心这个 */
    var keys = (s.sources || []).map(function (x) {
      return LX_KEY_NAME[x.key] || x.key;
    });
    var okCount = 0;
    for (var i = 0; i < s.items.length; i++) {
      if (s.items[i].ok) okCount++;
    }

    var sub;
    if (s.loading) {
      sub = '正在载入 ' + s.done + '/' + s.total + ' · ' + (s.current || '');
    } else if (!s.items.length) {
      sub = '还没有导入音源';
    } else {
      sub = okCount + ' 个可用' + (keys.length ? (' · 覆盖 ' + keys.join(' / ')) : '');
    }

    var rows;
    if (!s.items.length) {
      rows = '<div class="lx-empty">' + icon('music') +
        '<b>还没有音源</b><span>用手机扫下面的码，把洛雪音源的 .js 传上来</span></div>';
    } else {
      rows = s.items.map(function (it) {
        var meta = [];
        if (it.keys && it.keys.length) {
          meta.push(it.keys.map(function (k) { return LX_KEY_NAME[k] || k; }).join('/'));
        }
        if (it.size) meta.push(fmtSize(it.size));
        if (!it.ok && it.error) meta.push(it.error);
        return '<div class="lx-row' + lxStatusClass(it) + '">' +
          '<button class="lx-hit" data-focusable data-action="lx-toggle" data-id="' + esc(it.id) + '">' +
            '<span class="lx-dot"></span>' +
            '<span class="lx-main">' +
              '<span class="lx-name">' + esc(it.name) + '</span>' +
              '<span class="lx-meta">' + esc(meta.join(' · ')) + '</span>' +
            '</span>' +
            '<span class="lx-state">' + lxStatusText(it) + '</span>' +
          '</button>' +
          '<button class="lx-del" data-focusable data-action="lx-del" data-id="' + esc(it.id) + '" ' +
            'aria-label="删除">' + icon('close') + '</button>' +
        '</div>';
      }).join('');
    }

    return '<div class="overlay" id="overlay-lx">' +
      '<div class="sheet lx-sheet">' +
        '<div class="sh-head">' +
          '<div>' +
            '<div class="lx-title">音乐音源</div>' +
            '<div class="lx-sub">' + esc(sub) + '</div>' +
          '</div>' +
          '<button class="sh-close" data-focusable data-action="close-overlay" aria-label="关闭">' +
            icon('close') + '</button>' +
        '</div>' +
        '<div class="lx-tools">' +
          '<button class="lx-tool is-primary" data-focusable data-action="lx-scan">' +
            icon('qr') + '扫码导入</button>' +
          '<button class="lx-tool" data-focusable data-action="lx-reload">' +
            icon('refresh') + '重新加载</button>' +
        '</div>' +
        '<div class="lx-list">' + rows + '</div>' +
        '<div class="lx-foot">' +
          '<span class="lx-tip">按 OK 启用 / 禁用 · 右侧 × 删除</span>' +
          '<button class="chip-btn is-primary" data-focusable data-action="close-overlay">完成</button>' +
        '</div>' +
      '</div>' +
    '</div>';
  }

  function lxQrHTML() {
    var q = S.lxQr;
    var boxCls = q.url ? 'qr-box' : 'qr-box is-empty';
    return '<div class="overlay" id="overlay-lxqr">' +
      '<div class="sheet qr-sheet">' +
        '<div class="sh-head">' +
          '<div class="qr-title">扫码导入音源</div>' +
          '<button class="sh-close" data-focusable data-action="close-overlay" aria-label="关闭">' +
            icon('close') + '</button>' +
        '</div>' +
        '<div class="qr-body">' +
          '<div class="' + boxCls + '" id="qr-box">' +
            (q.url ? ''
                   : (q.error ? '接收服务启动失败' : '正在启动接收服务…')) +
          '</div>' +
          '<div class="qr-side">' +
            '<ol class="qr-steps">' +
              '<li>手机连和电视<b>同一个 Wi-Fi</b>，用<b>微信「扫一扫」</b>扫左边的码</li>' +
              '<li>点「选文件」，可以<b>一次选多个</b> .js 音源脚本</li>' +
              '<li>点「上传到电视」，这边会自动重新加载</li>' +
            '</ol>' +
            '<div class="qr-url">' + esc(q.url || (q.error ? '—' : '…')) + '</div>' +
            (q.error ? '<div class="qr-err">' + esc(q.error) + '</div>' : '') +
            '<div class="qr-state' + (q.done ? ' is-done' : '') + '">' +
              (q.done ? ('已导入 ' + q.done + ' 个音源，正在重新加载…') : '等待手机上传…') +
            '</div>' +
          '</div>' +
        '</div>' +
        '<div class="qr-foot">' +
          '<button class="chip-btn" data-focusable data-action="lx-scan-retry">' +
            icon('refresh') + '重新生成</button>' +
          '<button class="chip-btn is-primary" data-focusable data-action="close-overlay">关闭</button>' +
        '</div>' +
      '</div>' +
    '</div>';
  }

  /** 重新画音源页（只在当前就在这一页时动手） */
  function refreshLxScreen() {
    if (S.overlay !== 'lxsrc') return;
    var box = document.getElementById('overlay-lx');
    if (!box) return;
    var prev = Focus.current();
    var keep = '';
    if (prev && box.contains(prev)) {
      var act = prev.getAttribute('data-action') || '';
      var id = prev.getAttribute('data-id') || '';
      if (act && id) keep = '[data-action="' + act + '"][data-id="' + id + '"]';
      else if (act) keep = '[data-action="' + act + '"]';
    }
    el.overlayRoot.innerHTML = lxSrcHTML();
    Focus.setScope(el.overlayRoot.firstElementChild);
    Focus.refresh(keep || '.lx-hit');
  }

  function openLxSrc() {
    openOverlay('lxsrc');
    /* 第一次进来才去载入，别在启动时拖慢开屏 */
    var m = lxMgr();
    if (!m) return;
    m.ensure().then(function () {
      refreshLxScreen();
    }).catch(function () {
      refreshLxScreen();
    });
  }

  function startLxScan() {
    S.lxQr = { url: '', error: '', done: 0 };
    openOverlay('lx-qr');
    var m = lxMgr();
    if (!m) {
      S.lxQr.error = '音源模块未加载';
      renderOverlay();
      return;
    }
    m._onScan = function (url) {
      S.lxQr.url = url;
      S.lxQr.error = '';
      if (S.overlay === 'lx-qr') renderOverlay();
    };
    m._onScanError = function (msg) {
      S.lxQr.error = msg;
      if (S.overlay === 'lx-qr') renderOverlay();
    };
    m._onImported = function (list) {
      S.lxQr.done = (list || []).length;
      if (S.overlay === 'lx-qr') renderOverlay();
      toast('已导入 ' + S.lxQr.done + ' 个音源');
      refreshLxScreen();
    };
    m.scanStart();
  }

  function stopLxScan() {
    var m = lxMgr();
    if (m) m.scanStop();
  }

  /* ---------------- 音源管理结束 ---------------- */

  function overlayHTML(kind) {
    if (kind === 'search') return searchSheetHTML();
    if (kind === 'settings') return settingsSheetHTML();
    if (kind === 'prompt') return promptSheetHTML();
    if (kind === 'sources') return sourcesSheetHTML();
    if (kind === 'player') return playerHTML();
    if (kind === 'detail') return detailSheetHTML();
    if (kind === 'repo-qr') return repoQrHTML();
    if (kind === 'lxsrc') return lxSrcHTML();
    if (kind === 'lx-qr') return lxQrHTML();
    if (kind === 'lyric') return lyricHTML();
    if (kind === 'cache') return cacheSheetHTML();
    if (kind === 'feedback') return feedbackSheetHTML();
    if (kind === 'guide') return guideSheetHTML();
    if (kind === 'update') return updateSheetHTML();
    return '';
  }

  function initialSelector(kind) {
    /* 搜索页默认焦点落在软键盘上（第一个字母键 Q）：进搜索就是要打字，
       落在第一张海报上会让人误以为先要挑片子，方向键还得挪一圈才回到键盘 */
    if (kind === 'search') return '.kb-panel [data-key="q"]';
    if (kind === 'settings') return '.set-nav.is-current';
    if (kind === 'prompt') return '.kb-key';
    /* 源配置浮层：焦点先落在页签上，再往下走列表 */
    if (kind === 'sources') return '.hub-tab.is-current';
    if (kind === 'player') return '.pl-btn.is-main';
    if (kind === 'detail') return '.detail-actions .btn-play';
    if (kind === 'repo-qr') return '#overlay-qr .qr-foot .chip-btn';
    if (kind === 'lxsrc') return '.lx-tool.is-primary';
    if (kind === 'lx-qr') return '#overlay-lxqr .qr-foot .chip-btn';
    /* 缓存 / 反馈：焦点直接落在主按钮上，省得先按一圈方向键 */
    if (kind === 'cache') return '#overlay-cache .cache-btn.is-main';
    if (kind === 'feedback') return '#overlay-feedback .fb-btn.is-main';
    if (kind === 'guide') return '#overlay-guide .guide-btn.is-main';
    if (kind === 'update') {
      if (S.update.state === 'available') return '#overlay-update [data-action="update-start"]';
      if (S.update.state === 'downloading') return '#overlay-update [data-action="update-cancel"]';
      if (S.update.state === 'done') return '#overlay-update [data-action="update-install"]';
      if (S.update.state === 'error' || S.update.state === 'latest' || S.update.state === 'idle') {
        return '#overlay-update [data-action="update-recheck"]';
      }
      return '#overlay-update [data-action="close-overlay"]';
    }
    /* 全屏歌词页是纯净页：没有可见控件，唯一的隐形落点是返回钮 */
    if (kind === 'lyric') return '#overlay-lyric .lc-back';
    return '[data-focusable]';
  }

  /* 关闭浮层时的「退场」计时器令牌：
     以前关浮层是直接把 overlayRoot.innerHTML 清空，幕布 + 面板一帧内消失，
     按返回键就是硬切（用户反馈「缩小没过渡，太突兀」）。
     现在先把 .is-leaving 挂上去播 190ms 的退场动画再清空；
     令牌用来防「退场还没播完就又打开了新浮层」——那时旧的 setTimeout
     会把新面板一起清掉。 */
  var overlayCloseSeq = 0;

  /* ============================ 搜索浮层预热缓存 ============================
     2026-12-19 极米真机实测：搜索浮层每次打开都要重新 innerHTML + 栅格化，
     88 个带 border-radius 的元素在这台 Mali GPU 上一次栅格要 230~400ms（冻 14~24 帧）。
     但同一个节点只要已经栅格化过，用 opacity 0→1 显隐只需 16.7ms（零掉帧）。
     所以这里常驻一份「空搜索态」DOM（.is-warm 透明、不接收指针、Focus 不可见），
     打开搜索时直接拿来用并淡入；关闭时如果还是空态就原地转回缓存，
     否则丢掉并在空闲时后台重建。换来的就是：打开搜索跟打开一个普通按钮一样跟手。 */
  var searchWarmNode = null;
  var searchWarmSig = '';
  var searchWarmTimer = 0;
  var wantWarmSearch = false;
  /* 从搜索结果点进详情 / 其它浮层时，搜索浮层不销毁，只压到最底 opacity:0 寄存：
     返回时原样抬回来（结果卡、已加载的小海报、滚动位置、焦点落点全在）。
     以前返回会把 200 张结果卡重新 innerHTML 一遍（真机实测返回卡 477ms，
     200 张外站海报重新开始下载）。 */
  var searchParkNode = null;
  var searchParkDepth = 0;
  var warmLastInput = Date.now();
  document.addEventListener('keydown', function () { warmLastInput = Date.now(); }, true);
  document.addEventListener('pointerdown', function () { warmLastInput = Date.now(); }, true);

  function resetSearchFields() {
    S.search.query = '';
    S.search.loading = false;
    S.search.done = false;
    S.search.kbHidden = false;
    S.search.tab = 0;
    S.search.groups = [];
    S.search.active = '全部';
    /* 拼音候选游标也归零，别把上次的「换一个」位置带进来 */
    S.search.pyInput = '';
    S.search.pyPick = 0;
    S.search.py = null;
    S.search.expand = '';
    S.search.cands = [];
    S.search.tried = '';
    resetSearchHot();
  }

  function searchStatePristine() {
    return S.search.query === '' && !S.search.loading && !S.search.done &&
      S.search.kbHidden === false && S.search.tab === 0 &&
      !(S.search.groups && S.search.groups.length) &&
      !(S.search.cands && S.search.cands.length) &&
      !S.search.pyInput && !S.search.expand;
  }

  /* 热播/历史内容变了（豆瓣刷新、看完了新片）缓存就不能再复用 */
  function searchWarmSignature() {
    var hot = '';
    try {
      hot = hotPickItems().map(function (it) {
        return it.id + '|' + (it.title || '') + '|' + (it.picRemote || it.pic || '');
      }).join(';');
    } catch (e) { hot = ''; }
    var hist = '';
    try {
      hist = resumeRecords({ ignoreSwitch: true, allowNoPoster: true }).slice(0, 7).map(function (it) {
        return (it.title || '') + '|' + (it.poster || '') + '|' + (it.pos || 0) + '|' + (it.url || '');
      }).join(';');
    } catch (e2) { hist = ''; }
    return hot + '#' + hist;
  }

  function removeWarmSearch() {
    if (searchWarmNode && searchWarmNode.parentNode) {
      searchWarmNode.parentNode.removeChild(searchWarmNode);
    }
    searchWarmNode = null;
    searchWarmSig = '';
  }

  /* 浮层打开时暂停首页轮播进度条（10 秒 scaleY 动画），否则它每帧提交合成、
     叠上半透明浮层后整机掉到 ~45fps；只改内联样式，避免 body class 触发整页样式重算 */
  function setBgAnimPaused(paused) {
    var fills = document.querySelectorAll('.hb-fill');
    for (var i = 0; i < fills.length; i++) {
      /* 低档通用规则 body[data-fx="low"] * { animation: none !important } 把
         animation-play-state 也重置成 running !important，普通内联压不过它，
         必须带 important 一起写 */
      if (paused) fills[i].style.setProperty('animation-play-state', 'paused', 'important');
      else fills[i].style.removeProperty('animation-play-state');
    }
  }

  /* 只清活动浮层，保留指定的节点（keep 可以是单节点或节点数组） */
  function removeOverlayDomExcept(keep) {
    var root = el.overlayRoot;
    if (!root) return;
    var isArr = Object.prototype.toString.call(keep) === '[object Array]';
    var kids = Array.prototype.slice.call(root.children);
    for (var i = 0; i < kids.length; i++) {
      if (isArr ? keep.indexOf(kids[i]) >= 0 : (keep && kids[i] === keep)) continue;
      root.removeChild(kids[i]);
    }
  }

  function scheduleSearchWarm(delay) {
    clearTimeout(searchWarmTimer);
    searchWarmTimer = setTimeout(function () {
      searchWarmTimer = 0;
      try {
        if (S.booting || S.overlay || S.stack.length || document.hidden) return;
        /* 后台重建一份缓存本身要 150~200ms 栅格：只在用户停手 0.9s 后才做，
           免得刚按返回、正在首页连续切焦点时突然卡一下（有输入就往后顺延） */
        var idleLeft = 900 - (Date.now() - warmLastInput);
        if (idleLeft > 0) { scheduleSearchWarm(idleLeft); return; }
        if (searchWarmNode && document.contains(searchWarmNode)) {
          if (searchWarmSig === searchWarmSignature()) return;
          removeWarmSearch();
        }
        resetSearchFields();
        var tmp = document.createElement('div');
        tmp.innerHTML = overlayHTML('search');
        var node = tmp.firstElementChild;
        if (!node) return;
        /* 先确保浮层里没有活动内容，再把缓存挂到最后（z-index 压在活动浮层下） */
        removeOverlayDomExcept(null);
        node.classList.add('is-warm');
        /* 显隐只用内联 opacity / z-index + data-warm：绝不能改 pointer-events ——
           它是继承属性，切一下会让 Blink 重算整棵 196 节点子树样式（极米实测 103ms）。
           .screens / .topbar / .page-meter 层级都在 1~60，隐藏缓存 z-index:0 压在最底下，
           既收不到点击也不挡主干交互；真正打开时 z-index 抬到 100、opacity 放 1 即可（<1ms）。 */
        node.style.opacity = '0';
        node.style.zIndex = '0';
        node.setAttribute('data-warm', '1');
        node.setAttribute('aria-hidden', 'true');
        el.overlayRoot.appendChild(node);
        searchWarmNode = node;
        searchWarmSig = searchWarmSignature();
        node.__warmSig = searchWarmSig;
        hydrateHotThumbs(node);
      } catch (e) { /* 预热失败不影响正常打开（打开时会现场建） */ }
    }, delay || 0);
  }

  function renderOverlay() {
    var kind = S.stack.length ? S.stack[S.stack.length - 1] : null;
    S.overlay = kind;
    if (kind) overlayCloseSeq++;
    /* 浮层整体重画时二级菜单跟着作废（它的锚点行已经不存在了） */
    S.setMenu = null;
    /* 详情页左上角的原生预览小窗：只要不在详情页就收起，
       别在别的页面上留一块视频（也不让声音跟着跑到主页） */
    if (kind !== 'detail') previewStopNative();
    /* 详情 / 播放器是整屏不透明的，底下的页面不用再画：
       否则每帧都要把放映厅那 80 张卡重画一遍（实测 10ms/帧）。 */
    if (kind === 'detail' || kind === 'player') document.body.classList.add('is-veiled');
    else document.body.classList.remove('is-veiled');
    if (!kind) {
      var closing = el.overlayRoot.querySelector('.overlay:not([data-warm]):not([data-parked])');
      /* 焦点回落到主页这一步很贵（首页 300+ 张卡会整屏重排，极米实测卡住 ~700ms）。
         以前它和「清空浮层」在同一个任务里跑，退场动画被这段主线程阻塞吃掉了，
         所以按返回永远是硬切。现在先让退场动画跑，播完再清 DOM + 还焦点。 */
      var restorePage = function () {
        setBgAnimPaused(false);
        el.meter.classList.remove('is-hidden');
        Focus.setScope(document.body);
        if (pageFocus && pageFocus.nodeType === 1 && document.contains(pageFocus)) {
          Focus.focus(pageFocus, { scroll: false });
        } else {
          Focus.refresh();
        }
        updateMeter();
        /* 海报墙刚关掉而当前还在首页（首页已被清空）：浮层收完立刻把落点挪到放映厅 */
        if (!homeWallOn() && S.route === 'home') go('hall');
      };
      /* 收尾：清掉活动浮层；搜索如果还停在空态（没输入过东西）就直接转成
         下一次的预热缓存（保留已经栅格化的图层，下次打开 16ms 淡入）。
         否则丢弃，等空闲时后台重建一份。 */
      var finishDom = function () {
        if (closing && closing.id === 'overlay-search') searchImgReset();
        if (searchParkNode) {
          searchImgReset();
          if (searchParkNode.parentNode) searchParkNode.parentNode.removeChild(searchParkNode);
          searchParkNode = null;
          searchParkDepth = 0;
        }
        var keepSearch = closing && closing.id === 'overlay-search' &&
          searchStatePristine() && closing.__warmSig === searchWarmSignature();
        if (keepSearch) {
          removeOverlayDomExcept(closing);
          closing.classList.remove('is-leaving');
          closing.classList.add('is-warm');
          closing.style.opacity = '0';
          closing.style.zIndex = '0';
          closing.setAttribute('data-warm', '1');
          closing.setAttribute('aria-hidden', 'true');
          searchWarmNode = closing;
          searchWarmSig = closing.__warmSig;
        } else {
          var keepWarm = (searchWarmNode && document.contains(searchWarmNode)) ? searchWarmNode : null;
          removeOverlayDomExcept(keepWarm);
          if (!keepWarm || searchWarmSig !== searchWarmSignature()) scheduleSearchWarm(700);
          if (S.route === 'home' && homeWallOn()) scheduleHallPrewarm(1600);
        }
      };
      if (!closing) {
        document.body.classList.remove('is-locked');
        restorePage();
        return;
      }
      if (!closing.classList.contains('is-leaving')) {
        /* 先播退场（幕布淡出 + 面板缩小淡出，见 overlays.css），播完再清 DOM。
           为什么不写死 190ms：极米那台 WebView（Chrome 62 / Mali-G51）上，
           浮层上的动画/样式变更实测要 0.2~0.4s 才真正提交（大面板首帧太贵），
           固定短超时会在动画还没开始就把面板删掉——按返回就是硬切。
           所以改成等 animationend（幕布那条），并留一个兜底超时：
           真机上哪怕动画被跳过，也不会把面板永远留在屏幕上。 */
        closing.classList.add('is-leaving');
        var seq = ++overlayCloseSeq;
        var ended = false;
        var finishClose = function () {
          if (ended) return;
          ended = true;
          if (seq !== overlayCloseSeq) return;
          finishDom();
          restorePage();
        };
        closing.addEventListener('animationend', function (e) {
          if (e.target === closing) finishClose();
        }, false);
        setTimeout(finishClose, 700);
      } else {
        finishDom();
        restorePage();
      }
      document.body.classList.remove('is-locked');
      return;
    }
    var adopted = false;
    if (kind === 'search') {
      var useWarm = wantWarmSearch;
      wantWarmSearch = false;
      if (searchParkNode && document.contains(searchParkNode) &&
          S.stack.length === searchParkDepth) {
        /* 从详情 / 其它浮层按返回：把寄存的搜索浮层原样抬回来（不碰滚动和 DOM） */
        var pn = searchParkNode;
        searchParkNode = null;
        searchParkDepth = 0;
        pn.removeAttribute('data-parked');
        pn.style.opacity = '1';
        pn.style.zIndex = '100';
        removeOverlayDomExcept(pn);
        adopted = true;
      } else {
        if (searchParkNode) {
          if (searchParkNode.parentNode) searchParkNode.parentNode.removeChild(searchParkNode);
          searchParkNode = null;
          searchParkDepth = 0;
        }
        var wn = searchWarmNode;
        if (useWarm && wn && document.contains(wn) &&
            wn.__warmSig && wn.__warmSig === searchWarmSignature()) {
          searchWarmNode = null;
          searchWarmSig = '';
          /* 只改内联 opacity / z-index，不动 pointer-events / class（见 scheduleSearchWarm 注释） */
          wn.style.opacity = '1';
          wn.style.zIndex = '100';
          wn.removeAttribute('data-warm');
          wn.removeAttribute('aria-hidden');
          var scrs = wn.querySelectorAll('.result-list, .hot-list');
          for (var si2 = 0; si2 < scrs.length; si2++) scrs[si2].scrollTop = 0;
          removeOverlayDomExcept(wn);
          adopted = true;
        } else {
          removeWarmSearch();
          removeOverlayDomExcept(null);
          el.overlayRoot.insertAdjacentHTML('afterbegin', overlayHTML(kind));
        }
      }
    } else {
      var prevAct = el.overlayRoot.querySelector('.overlay:not([data-warm]):not([data-parked])');
      var kept = [];
      if (searchWarmNode && document.contains(searchWarmNode)) kept.push(searchWarmNode);
      if (prevAct && prevAct.id === 'overlay-search' &&
          S.stack.length >= 2 && S.stack[S.stack.length - 2] === 'search') {
        prevAct.setAttribute('data-parked', '1');
        prevAct.style.opacity = '0';
        prevAct.style.zIndex = '0';
        searchParkNode = prevAct;
        searchParkDepth = S.stack.length - 1;
        kept.push(prevAct);
      } else if (searchParkNode && document.contains(searchParkNode)) {
        searchParkNode.style.opacity = '0';
        searchParkNode.style.zIndex = '0';
        kept.push(searchParkNode);
      }
      removeOverlayDomExcept(kept);
      el.overlayRoot.insertAdjacentHTML('afterbegin', overlayHTML(kind));
      if (searchParkNode && document.contains(searchParkNode)) {
        var nv = el.overlayRoot.firstElementChild;
        if (nv && nv.style) nv.style.zIndex = '101';
      }
    }
    document.body.classList.add('is-locked');
    el.meter.classList.add('is-hidden');
    setBgAnimPaused(true);
    if (kind === 'detail') {
      frostDetailBg();
      markEpsMarquee();
      /* 预览小窗：这一帧排版落定后再量位置起播；焦点落定（1.02 缩放）之后
         再把矩形对一次，别让视频层和网页里的框错位 */
      bindDetailPreview();
      requestAnimationFrame(function () { startDetailPreview(false); });
      setTimeout(previewSyncRect, 160);
      /* 演职人员名单后台补全（豆瓣），拿不到就保持源给的那几个名字 */
      enrichDetailCast(S.detail.item);
    }
    var scope = el.overlayRoot.querySelector('.overlay:not([data-warm]):not([data-parked])');
    Focus.setScope(scope);
    /* 搜索页是整块 innerHTML 一次画出来的，不经过 updateResults，
       空态两列的封面补水要在这里单独挂一次；预热复用来的已经补过图 */
    if (kind === 'search') {
      if (!adopted) hydrateHotThumbs(el.overlayRoot);
      if (scope) scope.__warmSig = searchWarmSignature();
    }
    if (kind === 'settings') wireSettingsNav();
    /* 输入弹层可能带着上次的值（音乐搜索会记住关键词），
       进来先刷一次，拼音提示条才不会空着 */
    if (kind === 'prompt') updatePromptValue();
    var land = S.stackLand[S.stack.length];
    S.stackLand[S.stack.length] = null;
    Focus.refresh(land || initialSelector(kind));
    if (kind === 'player') startPlayerTimer();
    if (kind === 'repo-qr') paintQR();
    if (kind === 'lx-qr') paintQR();
    /* 歌词页：画完先按当前播放位置对一次行，别等下一个 timeupdate 才滚到位 */
    if (kind === 'lyric') {
      S.music.line = -1;
      lcLastPlaying = null;   /* 强制下一帧对齐一次播放态图标和唱片转速 */
      paintLyricTick();
      setTimeout(paintLyricTick, 60);
      /* 调试开关：CDP 里设 window.__possiNoWave=1 / __possiNoLuma=1 逐个排除真机崩溃源 */
      if (!window.__possiNoWave) {
        lcWaveStart();        /* 底部音阶律动；浮层关闭时 canvas 消失，循环自杀 */
      }
      if (!window.__possiNoLuma) {
        applyLyricTheme();    /* 按封面亮度切深/白字，白封面上白字看不见 */
      }
      /* 封面往往在歌词页打开前就到了 —— 打开时补一次磨砂墙和深/白字判定 */
      paintLyricArt();
      /* 顶部歌名区只停留 3 秒，之后收起把整列高度让给歌词（任何按键重新唤出） */
      lyricRestShow();
    }
  }

  /* 把「当前焦点」翻译成一个重画后还能找到它的选择器。
     浮层是一层层叠的，关掉上层必须回到它下面那层里的原位置 ——
     以前统一用 initialSelector()，于是从「音源管理」退回来焦点永远跳回侧栏顶部，
     用户按返回后找不到自己刚才在哪一行，感觉就是「退了一层但乱了」。 */
  function focusSelectorOf(el) {
    if (!el || el.nodeType !== 1) return '';
    var act = el.getAttribute('data-action');
    if (act) {
      var i = el.getAttribute('data-i');
      return '[data-action="' + act + '"]' + (i !== null ? '[data-i="' + i + '"]' : '');
    }
    var key = el.getAttribute('data-key');
    if (key) return '[data-key="' + key + '"]';
    var pane = el.getAttribute('data-pane');
    if (pane) return '[data-pane="' + pane + '"]';
    return '';
  }

  function openOverlay(kind) {
    if (!S.stack.length) pageFocus = Focus.current();
    /* stackLand[i] = 压入第 i 层时，它下面那一层里焦点的位置 */
    else S.stackLand[S.stack.length] = focusSelectorOf(Focus.current());
    S.stack.push(kind);
    renderOverlay();
  }

  function closeOverlay() {
    if (!S.stack.length) return false;
    var kind = S.stack.pop();

    if (kind === 'player') stopWebPlayback();
    if (kind === 'repo-qr') stopRepoServer();
    if (kind === 'lx-qr') stopLxScan();
    /* 用户明确退出了歌词页：同一首歌不再自动弹回，切歌后才重新武装 */
    if (kind === 'lyric') lyricAutoBack = S.music.cur;
    lyricAutoCancel();
    lyricRestCancel();
    imeClose();
    renderOverlay();
    return true;
  }

  function closeAllOverlays() {
    while (S.stack.length) {
      var kind = S.stack.pop();
      if (kind === 'player') stopWebPlayback();
      if (kind === 'repo-qr') stopRepoServer();
    }
    imeClose();
    renderOverlay();
  }

  function stopWebPlayback() {
    stopPlayerTimer();
    if (S.player.video) {
      try { S.player.video.pause(); } catch (e) { /* ignore */ }
      S.player.video = null;
    }
  }

  function toast(msg) {
    el.toast.textContent = msg;
    el.toast.classList.add('is-show');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () {
      el.toast.classList.remove('is-show');
    }, 2200);
  }

  /* ============================ 搜索逻辑 ============================ */

  /* 屏幕键盘 / 候选点选改了状态，把值回写给真实输入框（输入框有焦点时不碰它） */
  function updateSearchQuery() {
    imePush(S.search.query || '');
    var field = el.overlayRoot && el.overlayRoot.querySelector('#search-field');
    if (field) {
      var hv = !!S.search.query;
      if (field.classList.contains('has-value') !== hv) field.classList.toggle('has-value', hv);
    }
  }

  /* ------------------------------------------------------------------
     搜索面板「换形态」的过渡（2026-10-31）
     用户反馈：「按了搜索后会全屏展示，缺过渡，太突兀；从全屏按返回键
     缩小也缺过渡动画」。
     面板有三种形态：带软键盘的两列 / 收起键盘的全宽 / 有结果的全屏，
     差别是 grid 列数和 display 的瞬切 —— 这台机器的内核是 Chrome 62，
     grid-template-columns 和 display 都补不了间，类名一改就是硬切。
     试过两种写法，都在这台机器上翻车：
       · 克隆旧画面盖住做交叉淡化：克隆层要把软键盘 + 几十张海报重新栅格化，
         实测首帧卡 440ms 再一步跳到终点；
       · 给面板自己挂 opacity / scale 动画：换形态本来就要重画结果区
         （实测 JS 10~130ms、布局 77ms），面板一挂动画，合成器要把整块重新
         栅格化，正向卡 350ms、返回卡 800ms，动画全程冻在首帧，
         用户看到的是「半透明面板定住再一跳」。
     现在只用一层纯色幕（.shape-dip）：换形态的同一帧铺一张全屏深色矩形，
     然后按时间把它的 opacity 线性推到 0。纯色矩形的重绘几乎免费，也不依赖
     合成器动画的启动时机 —— 逐帧步进走 setTimeout，主线程实测是通的。
     幕本身盖住整块面板，列数 / 尺寸的硬切换就藏在它底下完成了。
     ------------------------------------------------------------------ */

  function searchShapeOf(sheet) {
    return (sheet.classList.contains('is-multi') ? 'm' : '') +
      (sheet.classList.contains('is-nokb') ? 'k' : '') +
      (sheet.classList.contains('is-full') ? 'f' : '');
  }

  var shapeDipSeq = 0;

  /* 换形态时铺一层幕：先压到 .55，380ms 内推到 0（按真实时间算，
     主线程被打断也不会把过渡拖长）。
     时长不能再短：换形态的同一帧主线程就要卡 ~200ms（重画结果区），
     这段里根本没有新帧，幕停在一个值上不动；380ms 留出的后半段
     才是真正看得见的那截淡出。 */
  function playShapeDip(sheet) {
    var overlay = sheet.parentNode;
    if (!overlay) return;
    var seq = ++shapeDipSeq;
    var olds = overlay.querySelectorAll('.shape-dip');
    for (var i = 0; i < olds.length; i++) {
      if (olds[i].parentNode) olds[i].parentNode.removeChild(olds[i]);
    }
    var dip = document.createElement('div');
    dip.className = 'shape-dip';
    dip.style.opacity = '0.55';
    overlay.appendChild(dip);
    var t0 = Date.now();
    var step = function () {
      if (seq !== shapeDipSeq) return;
      var p = (Date.now() - t0) / 380;
      if (p >= 1) {
        if (dip.parentNode) dip.parentNode.removeChild(dip);
        return;
      }
      dip.style.opacity = (0.55 * (1 - p)).toFixed(3);
      setTimeout(step, 30);
    };
    setTimeout(step, 30);
  }

  /* ------------------------------------------------------------------
     搜索结果增量渲染（2026-12-19）
     搜索是多源并发的：每回来一个站，S.search.items 就变一次。
     旧做法每次都整块 innerHTML = resultsHTML()，把已经上屏的 20/40/62 张卡
     全删掉重建。极米实测搜索「斗破」呈阶梯状大卡顿：同步 111ms，
     首帧 167ms，随后 264ms / 300ms / 133ms 各卡一帧（每来一组源重排重绘一次）。
     现在按卡片 key 复用节点：新结果只把「新增的卡」分批（每帧一排）插进来，
     已经上屏的卡（连同已解码的海报）原样保留；换数据源筛选也只是去掉/挂回节点。
     ------------------------------------------------------------------ */
  var searchGridSeq = 0;

  function searchGridBatch(kbUp) { return kbUp ? 3 : 5; }

  function updateSearchGrid(box, items, kbUp) {
    var cls = 's-result-grid' + (kbUp ? ' is-kb3' : '');
    var grid = box.firstElementChild;
    if (!grid || !grid.classList || !grid.classList.contains('s-result-grid')) {
      box.innerHTML = '<div class="' + cls + '"></div>';
      grid = box.firstElementChild;
      grid.__nodes = {};
    } else if (grid.className !== cls) {
      grid.className = cls;
    }
    box.__mode = 'grid';
    box.__h = '';
    var seq = ++searchGridSeq;
    grid.__seq = seq;
    var nodes = grid.__nodes || (grid.__nodes = {});
    var desired = [];
    var seen = {};
    for (var i = 0; i < items.length; i++) {
      var it = items[i] || {};
      var key = String(it.id != null ? it.id : (it.title || '')) + '|' + String(it.siteName || it.type || '');
      if (seen[key] != null) { seen[key]++; key += '#' + seen[key]; } else { seen[key] = 0; }
      var node = nodes[key];
      if (!node) {
        var tpl = document.createElement('div');
        tpl.innerHTML = searchCardHTML(it);
        node = tpl.firstElementChild;
        if (!node) continue;
        node.__key = key;
        nodes[key] = node;
      }
      desired.push(node);
    }
    /* 不再需要的卡从 DOM 摘掉，同时清掉映射，防止旧关键词的卡越攒越多 */
    for (var k in nodes) {
      if (!Object.prototype.hasOwnProperty.call(nodes, k)) continue;
      var old = nodes[k];
      var keep = false;
      for (var d = 0; d < desired.length; d++) { if (desired[d] === old) { keep = true; break; } }
      if (!keep) {
        if (old.parentNode === grid) grid.removeChild(old);
        var oldArt = old.querySelector && old.querySelector('.s-art');
        if (oldArt && searchImgIO) {
          try { searchImgIO.unobserve(oldArt); } catch (e) { /* ignore */ }
          oldArt.__obs = 0;
        }
        delete nodes[k];
      }
    }
    /* 已上屏节点顺序和期望不一致（切数据源/回全部）时按期望顺序归位 */
    var connected = [];
    for (var c = 0; c < desired.length; c++) {
      if (desired[c].parentNode === grid) connected.push(desired[c]);
    }
    var same = true;
    var cur = grid.firstChild;
    for (var q = 0; q < connected.length; q++) {
      if (connected[q] !== cur) { same = false; break; }
      cur = cur.nextSibling;
    }
    if (!same) {
      for (var m = 0; m < connected.length; m++) grid.appendChild(connected[m]);
    }
    /* 新增卡分帧插：第一排同步出现（焦点/首屏立刻有东西），后面的每帧补一排 */
    var pending = [];
    for (var p = 0; p < desired.length; p++) {
      if (desired[p].parentNode !== grid) pending.push(desired[p]);
    }
    if (!pending.length) return;
    var batchSize = searchGridBatch(kbUp);
    var idxOf = {};
    for (var x = 0; x < desired.length; x++) idxOf[desired[x].__key] = x;
    function flush() {
      if (grid.__seq !== seq || !grid.parentNode) return;
      var n = Math.min(batchSize, pending.length);
      var last = null;
      for (var b = 0; b < n; b++) {
        var node2 = pending.shift();
        var pos = idxOf[node2.__key];
        var anchor = null;
        for (var a = pos + 1; a < desired.length; a++) {
          if (desired[a].parentNode === grid) { anchor = desired[a]; break; }
        }
        if (anchor) grid.insertBefore(node2, anchor);
        else grid.appendChild(node2);
        searchObserveArt(node2.querySelector('.s-art'));
        last = node2;
      }
      if (pending.length) {
        var go2 = function () { flush(); };
        if (window.requestAnimationFrame) requestAnimationFrame(go2);
        else setTimeout(go2, 16);
      }
    }
    flush();
  }

  function updateResults() {
    var root = el.overlayRoot;
    if (!root || S.overlay !== 'search') return;
    var focused = Focus.current();
    /* 有结果了要把「数据源」那一列放出来（空态时是藏掉的），
       否则搜索回来以后筛选列永远不出现 */
    var sheet = root.querySelector('.search-sheet');
    /* 记下改类名之前的形态，末尾跟新形态一比就知道该套哪种过渡 */
    var fromShape = sheet ? searchShapeOf(sheet) : '';
    if (sheet) {
      var hasGroups = (S.search.groups || []).length > 0;
      if (hasGroups) sheet.classList.add('is-multi');
      else sheet.classList.remove('is-multi');
      /* 点过「搜索」之后把右侧软键盘收起来，整片区域让给海报 */
      if (S.search.kbHidden) sheet.classList.add('is-nokb');
      else sheet.classList.remove('is-nokb');
      /* 键盘收起 + 有结果 = 全屏结果页；这里和 setSearchKeyboard 两头都要同步 */
      if (searchIsFull()) sheet.classList.add('is-full');
      else sheet.classList.remove('is-full');
    }
    /* 2026-10-30：三块区域都改成「内容真的变了才写 DOM」。
       以前每按一个键都无条件 innerHTML 重建一遍，哪怕没搜索时数据源列
       就是那两行死文字、结果区就是同一句提示 —— 白白让整张面板作废重画。
       对照用的 __h 挂在节点自己身上：浮层重建时节点是新的，__h 为
       undefined，一定会画一次，不存在「残留旧内容」的问题。 */
    var srcBox = root.querySelector('#search-sources');
    if (srcBox) {
      var srcHtml = searchSourcesHTML();
      if (srcBox.__h !== srcHtml) { srcBox.innerHTML = srcHtml; srcBox.__h = srcHtml; }
    }
    /* 先算候选，再画结果 —— 搜索栏底下的「你可能在找」要用到 S.search.cands。
       以前是先渲结果后算提示，候选条永远慢一拍 */
    var py = syncPinyin();
    var strip = root.querySelector('#search-strip');
    if (strip) {
      var stripHtml = searchStripHTML();
      if (strip.__h !== stripHtml) { strip.innerHTML = stripHtml; strip.__h = stripHtml; }
    }
    var box = root.querySelector('#search-results');
    if (box) {
      var pending = !!(S.search.query && !S.search.loading && !S.search.done);
      if (pending && box.__mode === 'pending' && box.querySelector('#rl-pend-main')) {
        /* 待搜索态：只改两行文字，不动整块 DOM，省掉每键一次 innerHTML + 重排 */
        var pm = box.querySelector('#rl-pend-main');
        var pt = '按「搜索」开始查找' + (S.search.expand ? '：' + S.search.expand : '');
        if (pm.textContent !== pt) pm.textContent = pt;
        var pq = box.querySelector('#rl-pend-q');
        var qt = '关键词：' + S.search.query;
        if (pq.textContent !== qt) pq.textContent = qt;
      } else {
        var view = searchGroup();
        var vItems = view.items || [];
        var isGrid = !!(S.search.query && !S.search.loading && S.search.done && vItems.length);
        if (isGrid) {
          /* 一整块 62 张的结果网格不再每次源回来都推倒重建：按 key 复用 + 新卡每帧补一排 */
          updateSearchGrid(box, S.search.kbHidden ? vItems : vItems.slice(0, 9), !S.search.kbHidden);
        } else {
          var resHtml = resultsHTML();
          if (box.__h !== resHtml) {
            box.innerHTML = resHtml;
            box.__h = resHtml;
            box.__mode = pending ? 'pending' : 'other';
            hydrateHotThumbs(box);
          }
        }
      }
    }
    /* 边打边翻译：字母串一旦对上索引，这里立刻显示「SHD → 说好的幸福呢」 */
    var hint = root.querySelector('#search-predict');
    if (hint) {
      var txt = pyHintText(py);
      var hintHtml = txt ? esc(txt) : '';
      if (hint.__h !== hintHtml) {
        hint.innerHTML = hintHtml;
        hint.__h = hintHtml;
        hint.className = 'sb-predict' + (txt ? ' is-on' : '');
      }
    }
    /* 只有原先的焦点确实被重绘掉了才重新落点，避免把焦点从软键盘上抢走；
       点左侧数据源时按钮被重建属于正常，调用方会自己把焦点落回新按钮，这里别抢去结果卡 */
    if (focused && !document.contains(focused) &&
        !(focused.classList && focused.classList.contains('s-source'))) {
      var first = box && box.querySelector('.s-card');
      if (first) Focus.focus(first, { scroll: false });
      else Focus.refresh('.kb-key');
    }
    /* 形态真的变了才做过渡（类名同步已经在上面生效，fromShape 是改之前的） */
    if (sheet) {
      var toShape = searchShapeOf(sheet);
      if (fromShape && fromShape !== toShape) playShapeDip(sheet);
    }
  }

  /** 搜索页键盘显隐：true=弹出键盘（要打字），false=收起键盘（看结果） */
  /** 弹出内置拼音键盘（遥控 OK 的主路径），焦点落到第一个键上 */
  function openPinyinKb() {
    if (S.overlay === 'search') setSearchKeyboard(true);
    var first = document.querySelector('.kb-panel .kb-key');
    if (first) Focus.focus(first, { scroll: false });
  }

  function setSearchKeyboard(show) {
    S.search.kbHidden = !show;
    if (S.overlay !== 'search') return;
    var sheet = document.querySelector('.search-sheet');
    if (!sheet) return;
    /* is-nokb / is-full 不在这里改：updateResults 会按 S 的状态同步类名，
       而且它要拿「改之前的形态」去决定套哪条过渡（见 playShapeAnim）。
       在这里先改一遍，fromShape 就成了新形态，过渡方向就判错了。 */
    /* 结果区要跟着重渲染：全屏态是全量 5 列，键盘态是 9 张 3 列
       （列数和条数都不同，只切类名救不了已有的 DOM） */
    updateResults();
    /* 收键盘时焦点可能正停在某个键上，得把它挪到第一张海报，
       否则焦点留在一个 display:none 的键上，方向键直接失灵 */
    var cur = Focus.current();
    if (S.search.kbHidden) {
      if (cur && cur.closest('.kb-panel')) {
        var first = document.querySelector('#search-results .s-card');
        if (first) Focus.focus(first);
        else Focus.refresh('.sb-clear');
      }
    } else {
      if (cur && cur.closest('#search-results')) {
        var kb = document.querySelector('.kb-key.is-accent') || document.querySelector('.kb-key');
        if (kb) Focus.focus(kb);
      }
    }
  }

  /** 能真正搜的站点：当前站点排第一，其余先苹果CMS（快）再 spider（慢） */
  function searchSites() {
    var cfg = S.source.config;
    if (!cfg || !cfg.sites) return [];
    var list = cfg.sites.filter(function (s) {
      /* spider 站点现在也能搜 —— SpiderHost 已经把饭太硬的加固包跑起来了，
         而这里以前只放 kind==='cms'，所以选了玩偶哥哥、搜索结果里还是只有量子资源。 */
      return s.searchable && (s.kind === 'cms' || (s.kind === 'spider' && s.spider));
    });
    var cur = activeSite();
    var rest = list.filter(function (s) { return !cur || s.key !== cur.key; });
    /* CMS 走 http 直连，几十毫秒就回来；spider 要跑加固包，慢一个量级。
       先让快的铺满屏，spider 的结果晚一步插进来 */
    rest.sort(function (a, b) {
      return (a.kind === 'cms' ? 0 : 1) - (b.kind === 'cms' ? 0 : 1);
    });
    /* 以前这里 .slice(0, 4)：饭太硬 49 个站点只有 4 个能搜，用户在「数据源」
       里永远看不到剩下的站点。现在全部都搜，慢的由 aggregateSearch 限流 + 边搜边出；
       当前站点若是不在配置里的内置直连源，也要一起带上。 */
    return cur ? [cur].concat(rest) : rest;
  }

  /**
   * 跑一次搜索。
   * 首字母猜出来的候选不止一个（SHD 可能是「说好的幸福呢」也可能是「神魂颠倒」），
   * 所以这里一次准备 3 个候选：第 1 个边搜边上屏，没结果就自动换第 2、第 3 个，
   * 最后一定再拿用户原串兜一次 —— 本地索引猜错也不会让人空手而归。
   */
  function runSearch(opts) {
    opts = opts || {};
    clearTimeout(searchTimer);
    var exec = function () {
      var raw = String(S.search.query || '').replace(/^\s+|\s+$/g, '');
      if (!raw) {
        S.search.loading = false;
        updateResults();
        return;
      }
      var py = resolveQuery(raw, 'film');
      var tries = [];
      if (py.hit && py.cands) {
        py.cands.slice(0, 3).forEach(function (c) {
          if (c && c.name && tries.indexOf(c.name) < 0) tries.push(c.name);
        });
      }
      if (tries.indexOf(raw) < 0) tries.push(raw);

      var myRun = ++searchRun;
      function live() {
        return myRun === searchRun &&
          raw === String(S.search.query || '').replace(/^\s+|\s+$/g, '');
      }

      S.search.loading = true;
      S.search.done = false;
      S.search.active = '全部';
      S.search.tried = '';
      S.search.progress = null;
      recordSearchHistory(raw);
      /* 点了搜索就把软键盘收起来 —— 结果要占满整片区域，两行海报看得全 */
      S.search.kbHidden = true;
      updateResults();

      /* 搜索进度：只改加载态那两行文字，不重建结果 DOM（避免越搜越卡） */
      function onSearchProgress(p) {
        if (!live()) return;
        S.search.progress = p;
        var main = document.getElementById('rl-load-main');
        if (main) {
          main.textContent = '正在各个数据源并发搜索… ' + (p.done || 0) + '/' + (p.total || 0) +
            (p.cached ? ' · 来自缓存' : '');
        }
        var sub = document.getElementById('rl-load-sub');
        if (sub) {
          sub.textContent = p.site ? ('刚完成：' + p.site) :
            ('并发线程 ' + (parseInt(S.prefs.searchThreads, 10) || 6) + ' · 先返回的源先上屏');
        }
      }

      var ratioSeen = {};
      function adaptOnce() {
        var key = S.search.tried || raw;
        if (ratioSeen[key]) return;
        ratioSeen[key] = 1;
        adaptPosterRatio(S.search.items);
      }

      /* 上屏 + 顺手把这一屏的片名喂给学习库：搜过一次，下次打首字母就出来 */
      function paint(groups, query) {
        S.search.groups = (groups || []).filter(function (g) {
          return g && g.items && g.items.length;
        });
        S.search.items = [];
        S.search.groups.forEach(function (g) {
          for (var i = 0; i < g.items.length; i++) S.search.items.push(g.items[i]);
        });
        S.search.active = '全部';
        S.search.tried = query;
        updateResults();
        adaptOnce();
        if (S.search.items.length) learnTitles(S.search.items, 'film');
      }

      function attempt(i) {
        if (!live()) return Promise.resolve(true);
        /* 候选都试完还是空的：最后用内置直连源再搜一次首选候选。
           配置里的站点可能刚好全挂了（源仓库拼错、spider 跑不起来），
           这时候不该让用户「什么都搜不到」——预测本身是对的，是源的问题 */
        if (i >= tries.length) {
          var lastQ = tries[0] || raw;
          return API.aggregateSearch(lastQ, [], function () {}, onSearchProgress).then(function (groups) {
            if (!live()) return true;
            paint(groups, lastQ);
            return S.search.items.length > 0;
          }).catch(function () { return false; });
        }
        var q = tries[i];

        if (i === 0) {
          /* 第一个候选边搜边出：哪个源先回来就先上屏，
             别让一个慢的 spider 源把整页结果按住 */
          var partial = [];
          return ensureSource().catch(function () { return null; }).then(function () {
            // 内置直连源 + 配置里能直连的站点，一起并发搜
            return API.aggregateSearch(q, searchSites(), function (g) {
              if (!live()) return;
              var replaced = false;
              for (var k = 0; k < partial.length; k++) {
                if (partial[k].key === g.key) { partial[k] = g; replaced = true; break; }
              }
              if (!replaced) partial.push(g);
              S.search.groups = partial.slice();
              S.search.items = [];
              S.search.groups.forEach(function (x) {
                for (var j = 0; j < x.items.length; j++) S.search.items.push(x.items[j]);
              });
              S.search.loading = false;
              S.search.done = true;
              S.search.tried = q;
              updateResults();
              adaptOnce();
            }, onSearchProgress);
          }).then(function (groups) {
            if (!live()) return true;
            paint(groups, q);
            if (S.search.items.length) return true;
            return attempt(i + 1);
          });
        }

        /* 后续候选安静地搜：屏幕上已经有「正在搜索」，别再闪来闪去 */
        return API.aggregateSearch(q, searchSites(), function () {}, onSearchProgress).then(function (groups) {
          if (!live()) return true;
          paint(groups, q);
          if (S.search.items.length) return true;
          return attempt(i + 1);
        });
      }

      attempt(0).then(function (found) {
        if (!live()) return;
        S.search.loading = false;
        S.search.done = true;
        if (!found) S.search.tried = '';
        updateResults();
        if (opts.focusFirst) {
          /* 搜完先把焦点落到左侧「数据源 · 全部」，别直接跳进结果卡片 */
          var srcAll = el.overlayRoot.querySelector('.s-source[data-key="全部"]');
          var first = srcAll || el.overlayRoot.querySelector('.s-card');
          if (first) Focus.focus(first, { scroll: false });
        }
        toast(S.search.items.length
          ? ('找到 ' + S.search.items.length + ' 条 · ' + S.search.groups.length + ' 个数据源')
          : '没有搜到相关影片');
      }).catch(function (err) {
        if (!live()) return;
        S.search.loading = false;
        S.search.done = true;
        S.search.groups = [];
        S.search.items = [];
        updateResults();
        toast('搜索失败：' + (err.message || 'network'));
      });
    };
    if (opts.delay) searchTimer = setTimeout(exec, opts.delay);
    else exec();
  }

  function updatePromptValue() {
    var root = el.overlayRoot;
    if (!root) return;
    /* 屏幕键盘打的字回写给真实输入框（输入框有焦点时不碰它，见 imePush） */
    imePush(S.prompt.value || '');
    var field = root.querySelector('#prompt-field');
    if (field) {
      var hv = !!S.prompt.value;
      if (field.classList.contains('has-value') !== hv) field.classList.toggle('has-value', hv);
    }
    /* 音乐搜索框也要边打边翻译，规则跟搜索页完全一致 */
    var hint = root.querySelector('#prompt-predict');
    if (hint) {
      var r = resolveQuery(S.prompt.value, 'music');
      var txt = (r.hit && S.prompt.value && r.q !== S.prompt.value) ? pyHintText(r) : '';
      var hintHtml = txt ? esc(txt) : '';
      if (hint.__h !== hintHtml) {
        hint.innerHTML = hintHtml;
        hint.__h = hintHtml;
      }
      var hcls = 'sb-predict' + (txt ? ' is-on' : '');
      if (hint.className !== hcls) hint.className = hcls;
      S.prompt.py = txt ? r : null;
    }
    /* 音乐搜索的候选条同样钉在输入框正下方：内容没变就不写 DOM */
    var strip = root.querySelector('#prompt-strip');
    if (strip) {
      var stripHtml = promptStripHTML();
      if (strip.__h !== stripHtml) {
        strip.innerHTML = stripHtml;
        strip.__h = stripHtml;
      }
    }
  }

  /**
   * 拼音模式下字母一律存大写。
   * 首字母检索本来就是「SHD」这种大写串，输入框里显示小写会让人以为自己打错了；
   * 网址 / 密码这些地方大小写有意义，原样保留。
   */
  function kbNormalize(ch) {
    if (!kbIsPinyin()) return ch;
    return /^[a-z]$/.test(ch) ? ch.toUpperCase() : ch;
  }

  /** 屏幕键盘打的字要同步回那只真实的输入框；
      输入框正被系统输入法占着（有焦点 / 组字中）时绝不能写，会打断组字 */
  function imePush(v) {
    var el = imeEl();
    if (!el || ime.composing || document.activeElement === el) return;
    var s = String(v == null ? '' : v);
    if (el.value !== s) el.value = s;
  }

  function appendChar(ch) {
    ch = kbNormalize(ch);
    if (S.overlay === 'prompt') {
      S.prompt.value += ch;
      imePush(S.prompt.value);
      updatePromptValue();
      return;
    }
    if (S.overlay === 'search') {
      S.search.query += ch;
      imePush(S.search.query);
      S.search.done = false;
      /* 键盘收起来的时候用遥控数字键 / 外接键盘打字，把键盘再叫回来 */
      if (S.search.kbHidden) setSearchKeyboard(true);
      updateSearchQuery();
      updateResults();
      /* 只更新输入框，不自动搜 —— 用户没点「搜索」之前不要预加载结果，
         每敲一个字就跑一遍全源并发搜索既慢又费流量 */
    }
  }

  function deleteChar() {
    if (S.overlay === 'prompt') {
      S.prompt.value = S.prompt.value.slice(0, -1);
      imePush(S.prompt.value);
      updatePromptValue();
      return;
    }
    if (S.overlay === 'search') {
      S.search.query = S.search.query.slice(0, -1);
      imePush(S.search.query);
      S.search.done = false;
      updateSearchQuery();
      updateResults();
      /* 同上：退格也不自动搜，等用户按「搜索」 */
    }
  }

  function clearInput() {
    if (S.overlay === 'prompt') {
      S.prompt.value = '';
      imePush('');
      updatePromptValue();
      return;
    }
    if (S.overlay === 'search') {
      S.search.query = '';
      S.search.cands = [];
      S.search.tried = '';
      imePush('');
      /* 上一次搜索留下的分组要一起清掉，否则 updateResults 还会认为「有结果」，
         把空的「数据源」列又放出来 */
      S.search.groups = [];
      S.search.active = '全部';
      S.search.done = false;
      resetSearchHot();
      updateSearchQuery();
      updateResults();
    }
  }

  /* 搜索页空态：换成豆瓣热播（有真实海报），没加载过就先拉一次 */
  function resetSearchHot() {
    S.search.items = doubanHotPick(8);
    if (S.search.items.length) return;
    loadDouban(true).then(function () {
      if (S.overlay !== 'search' || S.search.query) return;
      S.search.items = doubanHotPick(8);
      updateResults();
    });
  }

  function openSearch() {
    resetSearchFields();
    wantWarmSearch = true;
    openOverlay('search');
  }

  function openConfig(key) {
    /* 源仓库不再有「默认地址」：点手动添加就是从空开始填一条新的 */
    if (key === 'tvbox') {
      S.prompt = {
        key: 'repo-new', label: '源仓库地址', value: '',
        placeholder: 'https://example.com/config.json'
      };
      openOverlay('prompt');
      return;
    }
    var map = {
      api: ['数据接口', 'https://example.com/api.php/provide/vod'],
      danmakuApi: ['弹幕接口（{url} 按直链查 · {title} 按片名查）', 'https://api.example.com/api/v2'],
      davUrl: ['WebDAV 服务器地址', 'http://192.168.1.10:5005/'],
      davUser: ['WebDAV 账号', 'admin'],
      davPass: ['WebDAV 密码', '••••••••'],
      davMusic: ['WebDAV 音乐目录', '/音乐'],
      assrtToken: ['assrt 射手 Token（assrt.net 注册后在「我的」里复制）', '32 位 token'],
      osubKey: ['OpenSubtitles API Key（opensubtitles.com 申请）', 'Api-Key']
    };
    var meta = map[key] || ['输入内容', ''];
    var value = S.prefs[key] || '';
    S.prompt = {
      key: key,
      label: meta[0],
      value: value,
      placeholder: meta[0] === 'WebDAV 密码' ? '输入密码' : meta[1]
    };
    openOverlay('prompt');
  }

  function savePrompt() {
    var key = S.prompt.key;
    var value = (S.prompt.value || '').replace(/^\s+|\s+$/g, '');
    if (key === 'music-q') {
      closeOverlay();
      if (!value) { toast('输入歌名或歌手再搜'); return; }
      /* 拼音键盘打的是字母，接口要中文 —— 这里翻译一次再交给音乐引擎。
         候选不止一个时，把前几个都带上：第一个没结果引擎会自动试下一个 */
      var pyq = resolveQuery(value, 'music');
      var alt = pyq.hit ? pyq.cands.slice(0, 3).map(function (c) { return c.name; }) : [];
      if (pyq.hit) window.PossiPY.bump(pyq.q);
      musicSearch(pyq.hit ? pyq.q : value, value, alt);
      return;
    }
    if (key === 'repo-name') {
      var rid = S.prompt.repoId;
      repoList().forEach(function (r) { if (r.id === rid) r.name = value || r.name; });
      API.savePrefs(S.prefs);
      closeOverlay();
      refreshSourceUI();
      toast('已改名为「' + value + '」');
      return;
    }
    if (key === 'repo-new') {
      var added = addRepo('', value);
      closeOverlay();
      if (!added) return;
      toast('已添加「' + added.name + '」，正在载入…');
      resetSourceState();
      refreshSourceUI();
      loadSource(true, false).then(function () {
        refreshHomeRows();
        refreshHall();
      }).catch(function () {});
      return;
    }
    if (key === 'api') {
      S.prefs.api = value;
      API.savePrefs(S.prefs);
      closeOverlay();
      toast(value ? '已保存苹果CMS 接口' : '已清空接口');
      return;
    }
    if (key === 'tvbox') {
      /* 老入口（源仓库页里的「换地址」）也走多仓：地址变了就当新仓库加一条 */
      if (!value) {
        closeOverlay();
        toast('已清空源仓库');
        return;
      }
      var sw = addRepo('', value);
      closeOverlay();
      if (!sw) return;
      resetSourceState();
      refreshSourceUI();
      toast('已切换到「' + sw.name + '」，正在载入…');
      loadSource(true, false).then(function () {
        refreshHomeRows();
        refreshHall();
      }).catch(function () {});
      return;
    }
    if (key === 'davUrl' || key === 'davUser' || key === 'davPass' || key === 'davMusic') {
      S.prefs[key] = value;
      API.savePrefs(S.prefs);
      S.dav.entries = [];
      S.dav.path = '';
      S.musicDav.entries = [];
      S.musicDav.path = '';
      closeOverlay();
      toast(value ? 'WebDAV 设置已保存' : '已清空');
      if (S.prefs.davUrl) {
        loadDav(S.route === 'music' ? 'music' : 'video', key === 'davMusic' ? value : undefined, true);
      }
      refreshSettingsMain();
      if (S.route === 'drive') refreshDavScreen('video');
      if (S.route === 'music') refreshDavScreen('music');
      return;
    }
    if (key === 'danmakuApi') {
      S.prefs.danmakuApi = value;
      API.savePrefs(S.prefs);
      closeOverlay();
      refreshSettingsMain();
      toast(value ? '弹幕接口已保存' : '已恢复内置弹幕接口');
      return;
    }
    closeOverlay();
    toast(value ? '已保存' : '已清空');
  }

  /* ============================ 播放逻辑 ============================ */

  function allKnownItems() {
    var out = [];
    function push(list) {
      for (var i = 0; i < (list || []).length; i++) if (list[i]) out.push(list[i]);
    }
    push(S.source.homeItems);
    push(S.source.catItems);
    push(S.search.items);
    (S.search.groups || []).forEach(function (g) { push(g.items); });
    (S.douban.rows || []).forEach(function (r) { push(r.items); });
    /* 内置精选也要能点开：放映厅/首页在没有源仓库内容时会拿它撑墙 */
    push(curatedItems());
    push(D.items);
    return out;
  }

  function findItem(id) {
    if (!id) return null;
    var pool = allKnownItems();
    for (var i = 0; i < pool.length; i++) {
      if (pool[i].id === id) return pool[i];
    }
    return null;
  }

  /* ---------------- 详情：数据回来再进页面 ----------------
     以前点开海报会一直停在「正在读取片源详情…」：openDetail 先压一个 loading 壳，
     然后干等第二次网络回来；豆瓣条目更狠，要先把所有站点搜一遍（预算 40 秒）。

     现在的规则：
     ① 纯等待：详情没回来之前只画一张海报底 + 一行「正在读取」，不会先看到空壳详情页；
     ② 10 分钟缓存命中 → 秒开（左上角预览窗也直接用这份数据起播）；
     ③ 最多等 20 秒，失败 / 超时给「重试」，不会无限转圈。
     焦点停在海报上 500ms 就预取（影视仓也是这么干的），快速划过不发请求。 */
  var DETAIL_TTL = 10 * 60 * 1000;
  /* 详情没回来之前不进详情页（点封面后「加载完再进」）。
     夸父这类蜘蛛详情实测要 17 秒，玩偶哥哥的网盘年番要 40 秒以上（翻网盘目录），
     所以放宽到 90 秒；失败 / 超时仍然给「重试」，不会无限转圈。 */
  var DETAIL_TIMEOUT = 90000;
  var DETAIL_CACHE = {};
  var detailPrefetchTimer = null;
  var detailPrefetching = {};
  /* 豆瓣条目 → 匹配到的直连源条目：同一张豆瓣海报第二次点开就不用再搜一遍 */
  var DOUBAN_MAP = {};

  function detailKey(item) {
    if (!item) return '';
    return (item.siteKey || '') + '|' + (item.vodId || item.id || '');
  }

  function detailCacheGet(item) {
    var k = detailKey(item);
    var hit = k ? DETAIL_CACHE[k] : null;
    if (hit && Date.now() - hit.t < DETAIL_TTL) return hit.item;
    return null;
  }

  function detailCacheSet(item) {
    var k = detailKey(item);
    if (!k || !item) return;
    DETAIL_CACHE[k] = { t: Date.now(), item: item };
    /* 电视上逛一小时能点几百部片子，留最近 60 条就够 */
    var keys = Object.keys(DETAIL_CACHE);
    if (keys.length > 60) delete DETAIL_CACHE[keys[0]];
  }

  /** 只发请求、不碰 UI —— openDetail 与预取共用同一条网络路径 */
  function fetchDetail(item) {
    var site = findSiteOf(item);
    var cfg = S.source.config;
    if (item.vodId && site && site.kind === 'spider' && cfg && cfg.spider) {
      return API.spiderDetail(cfg.spider, site, item.vodId);
    }
    if (item.vodId && item.base) {
      return API.detail(item);
    }
    if (site && site.kind === 'spider' && cfg && cfg.spider && item.title) {
      /* 片单类源列表里只给片名：拿片名去它自己的搜索里捞一次，再取详情 */
      return API.spiderSearch(cfg.spider, site, item.title).then(function (list) {
        var want = String(item.title || '').replace(/\s+/g, '');
        var hit = null;
        for (var i = 0; i < (list || []).length; i++) {
          if (String(list[i].title || '').replace(/\s+/g, '') === want) { hit = list[i]; break; }
        }
        if (!hit) hit = (list || [])[0];
        if (!hit || !hit.vodId) return null;
        return API.spiderDetail(cfg.spider, site, hit.vodId);
      });
    }
    return null;
  }

  /** 焦点停在海报上先偷偷取详情：停留 500ms 才发，快速划过不产生请求 */
  function prefetchDetail(el) {
    if (detailPrefetchTimer) { clearTimeout(detailPrefetchTimer); detailPrefetchTimer = null; }
    if (!el || el.getAttribute('data-action') !== 'open-detail') return;
    var id = el.getAttribute('data-id');
    if (!id) return;
    detailPrefetchTimer = setTimeout(function () {
      detailPrefetchTimer = null;
      var item = findItem(id);
      /* 豆瓣条目要跨站搜，预取代价太大，留给点开时那套「谁先命中谁先开」 */
      if (!item || item.source === 'douban') return;
      var k = detailKey(item);
      if (!k || detailCacheGet(item) || detailPrefetching[k]) return;
      detailPrefetching[k] = 1;
      var req = fetchDetail(item);
      if (!req) { delete detailPrefetching[k]; return; }
      req.then(function (full) {
        delete detailPrefetching[k];
        if (full) detailCacheSet(full);
      }, function () { delete detailPrefetching[k]; });
    }, 500);
  }

  function openDetail(idOrItem, opt) {
    opt = opt || {};
    var item = typeof idOrItem === 'string' ? findItem(idOrItem) : idOrItem;
    if (!item) { toast('片源信息缺失'); return; }

    /* 豆瓣条目只有海报和片名：点进去先按片名去直连源里匹配一部可播的。
       匹配过的记在 DOUBAN_MAP 里，第二次点同一张海报直接走直连源，不再搜一遍 */
    if (item.source === 'douban') {
      var mapped = DOUBAN_MAP[item.id];
      if (mapped) { openDetail(mapped); return; }
      S.detail = {
        item: item, loading: true, gate: true, error: '', episodes: [],
        note: '正在匹配可播片源…'
      };
      if (S.overlay === 'detail') renderOverlay(); else openOverlay('detail');
      matchDouban(item);
      return;
    }

    var cached = opt.force ? null : detailCacheGet(item);
    var seed = cached || item;
    var seedLines = (seed.lines || []).slice();
    var hasLines = !!seedLines.length;
    /* 点海报就进详情：只有「10 分钟缓存里还有这一条」才秒开。
       列表行自带的线路/集数不够用 —— 预览小窗要从第一个线路第一集起播，
       线路集数也常常要等详情接口回来才齐。所以没缓存就先把数据取回来，
       期间只给一张「正在读取」的等待页，不再先压一个按播放没反应的壳。 */
    var needLoad = !cached;
    S.detail = {
      item: seed,
      loading: needLoad,
      gate: needLoad,
      note: needLoad ? '正在读取片源详情（网盘源较慢，请稍候）…' : '',
      syncing: false,
      error: '',
      stale: false,
      episodes: (hasLines ? seedLines[0].eps : (seed.episodes || item.episodes || [])).slice(),
      lines: seedLines,
      lineIdx: 0
    };
    /* 豆瓣匹配完成后会在同一层里换成真实片源，不能重复压栈（否则要按两次返回） */
    if (S.stack.length && S.stack[S.stack.length - 1] === 'detail') renderOverlay();
    else openOverlay('detail');

    var req = fetchDetail(item);
    if (!req) {
      /* 这条目根本没有可查的接口（纯本地片单之类）：别留一个永远转的状态 */
      S.detail.syncing = false;
      S.detail.gate = false;
      S.detail.loading = false;
      if (!hasLines) S.detail.stale = true;
      if (S.overlay === 'detail') renderOverlay();
      return;
    }

    var settled = false;
    var timer = setTimeout(function () {
      if (settled) return;
      settled = true;
      /* 超时不再无限转圈：已有内容原样留着，挂个「重试」 */
      if (S.detail.syncing) S.detail.stale = true;
      S.detail.syncing = false;
      S.detail.gate = false;
      S.detail.loading = false;
      if (S.overlay === 'detail') renderOverlay();
    }, DETAIL_TIMEOUT);

    req.then(function (full) {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      finishDetail(item, full, seedLines);
    }, function (err) {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      S.detail.syncing = false;
      S.detail.gate = false;
      S.detail.loading = false;
      /* 列表里已经有线路：失败就静默降级，别拿红字糊用户一脸 */
      if (hasLines) S.detail.stale = true;
      else S.detail.error = '详情读取失败：' + (err.message || 'network');
      if (S.overlay === 'detail') renderOverlay();
    });
  }

  function finishDetail(item, full, seedLines) {
    S.detail.syncing = false;
    S.detail.gate = false;
    S.detail.loading = false;
    if (!full) {
      if (!(seedLines || []).length) S.detail.stale = true;
      if (S.overlay === 'detail') renderOverlay();
      return;
    }
    var site = findSiteOf(item);
    full.siteKey = item.siteKey || (site && site.key);
    full.siteName = item.siteName || (site && site.name);
    full.siteKind = item.siteKind || (site && site.kind);
    full.episodes = full.episodes || [];
    /* 详情偶尔只给线路不给集数：这时退回列表里那份，别把选集清空 */
    if (!(full.lines || []).length && (seedLines || []).length) full.lines = seedLines;
    S.detail.item = full;
    S.detail.lines = (full.lines || []).slice();
    /* 默认线路的挑法：集数多的优先；同集数时「智能/直连」压过「原画」
       （原画线路走 127.0.0.1 内置代理，代理没起来就是黑屏） */
    var bestScore = -1;
    for (var li = 0; li < S.detail.lines.length; li++) {
      var sc = lineScore(S.detail.lines[li]);
      if (sc > bestScore) { bestScore = sc; S.detail.lineIdx = li; }
    }
    if (!S.detail.lines.length) S.detail.lineIdx = 0;
    S.detail.episodes = (S.detail.lines.length
      ? S.detail.lines[S.detail.lineIdx].eps
      : full.episodes) || [];
    /* 接口回来了却一条集数都没有：说明这批数据是不完整的，别给一个
       「看着能播、按下去没反应」的页面，直接把重试摆出来 */
    S.detail.error = S.detail.episodes.length ? '' : '这条线路没返回可播放的集数';
    S.detail.loading = false;
    S.detail.stale = false;
    S.detail.note = '';
    adaptPosterRatio([full].concat(full.episodes || []));
    detailCacheSet(full);
    if (S.overlay === 'detail') renderOverlay();
  }

  /* ---------------- 详情页左上角预览小窗（原生 ExoPlayer 叠层） ----------------
     WebView 播不了 m3u8，所以这块 16:9 预览窗不放在网页里：原生在 WebView 上
     叠一个不可点击的小窗，位置 / 尺寸由这里量好传过去（CSS 像素 + window 尺寸，
     原生按 WebView 实际宽高换算，页面缩放怎么变都对得齐）。
     起播点：有「继续观看」记录且同名片子 → 上次那条地址 + 进度；
     没有 → 第一个线路的第一集，从头播。 */
  var detailPrev = { key: '', token: 0, raf: 0, failKey: '', ep: null, epName: '', handoffKey: '' };
  /* 已经解析过的播放地址（同一详情里刚播过 / 刚预览过）：网盘线路下次预览直接复用，
     不再触发一次 playerContent / 扫码层 */
  var PREVIEW_CACHE = {};

  function previewBridge() {
    var N = window.PossiNative;
    return (N && typeof N.previewStart === 'function') ? N : null;
  }

  function previewEl() {
    return document.querySelector('#overlay-detail .detail-preview');
  }

  function previewRectOf(el) {
    var r = el.getBoundingClientRect();
    return {
      x: Math.round(r.left), y: Math.round(r.top),
      w: Math.round(r.width), h: Math.round(r.height),
      vw: Math.round(window.innerWidth || document.documentElement.clientWidth || 0),
      vh: Math.round(window.innerHeight || document.documentElement.clientHeight || 0)
    };
  }

  function previewStopNative() {
    var N = previewBridge();
    if (N) { try { N.previewStop(); } catch (e) { /* 预览环境没有原生桥 */ } }
    detailPrev.key = '';
    detailPrev.token++;
    detailPrev.failKey = '';
    detailPrev.handoffKey = '';
  }

  /** 滚动 / 焦点变化后把新位置报给原生：每帧最多一次，不重建播放器 */
  function previewSyncRect() {
    if (detailPrev.raf) return;
    detailPrev.raf = requestAnimationFrame(function () {
      detailPrev.raf = 0;
      var N = previewBridge();
      var el = previewEl();
      if (!N || !el || !detailPrev.key) return;
      try { N.previewRect(JSON.stringify(previewRectOf(el))); } catch (e) { /* ignore */ }
    });
  }

  /** 「继续观看」里同名片子的那条记录（有进度、没看完才有意义） */
  function previewResumeOf(title) {
    var N = window.PossiNative;
    if (!N || typeof N.resumeList !== 'function') return null;
    var list;
    try { list = JSON.parse(N.resumeList() || '[]'); } catch (e) { return null; }
    var want = String(title || '').replace(/\s+/g, '');
    if (!want) return null;
    for (var i = 0; i < (list || []).length; i++) {
      var r = list[i];
      if (!r || !r.url) continue;
      if (String(r.title || '').replace(/\s+/g, '') !== want) continue;
      var pos = Number(r.pos) || 0;
      var dur = Number(r.dur) || 0;
      if (pos < 5000) continue;
      if (dur > 0 && pos >= dur * 0.97) continue;
      return r;
    }
    return null;
  }

  /** 某一集 → 可播地址；蜘蛛线路要过一遍 player 接口拿直链 */
  function previewPlayableOf(item, ep) {
    if (!ep) return Promise.resolve(null);
    var site = findSiteOf(item);
    var cfg = S.source.config;
    if (site && site.kind === 'spider' && cfg && cfg.spider) {
      var cands = playCandidates(item, ep);
      if (!cands.length) cands = [{ from: ep.from || '', playId: ep.url || ep.id || '', lineNo: 0 }];
      return new Promise(function (resolve) {
        var i = 0;
        function next() {
          if (i >= cands.length) { resolve(null); return; }
          var c = cands[i++];
          API.spiderPlayer(cfg.spider, site, c.from, c.playId).then(function (res) {
            var url = (res && (res.url || res.playUrl)) || '';
            var needParse = res && (res.parse === 1 || res.parse === '1');
            var msg = String((res && (res.msg || res.errMsg)) || '');
            /* 一旦出现扫码就直接收手，不再顺延去试其它线路：
               同片多条网盘线路会每试一条弹一次二维码 */
            if (msg.indexOf('扫码') >= 0) { resolve(null); return; }
            if (!url || needParse) { next(); return; }
            resolve({ url: url, header: spiderHeaderText(res.header) });
          }, next);
        }
        next();
      });
    }
    var direct = (ep.url && /^https?:/i.test(ep.url)) ? ep.url
      : (/^https?:/i.test(item.url || '') ? item.url : '');
    if (!direct) return Promise.resolve(null);
    return Promise.resolve({ url: direct, header: ep.header || item.auth || '' });
  }

  /** 第一个线路的第一集 */
  function previewFirstPlayable(item) {
    var d = S.detail || {};
    var lines = d.lines || [];
    var line = lines[d.lineIdx || 0] || lines[0] || null;
    var eps = (line && line.eps) || d.episodes || [];
    var ep0 = eps[0] || null;
    if (isCloudLine(line)) {
      /* 百度等需要扫码的网盘线路：只在之前已经拿到过可播地址（刚播过这一集）时
         才用小窗预览；没播过就保持海报，不能为了预览把二维码弹出来 */
      var cached = previewCacheGet(item, ep0);
      return Promise.resolve(cached);
    }
    return previewPlayableOf(item, ep0).then(function (hit) {
      return (hit && hit.url) ? { url: hit.url, header: hit.header || '', ep: ep0 } : null;
    });
  }

  /** 按续播记录里的集名，在当前详情（可能稍后才加载完）里找对应那一集 */
  function findEpByResumeName(name) {
    var want = String(name || '').replace(/\s+/g, '');
    if (!want) return null;
    var d = S.detail || {};
    var lines = d.lines || [];
    var i, j;
    for (i = 0; i < lines.length; i++) {
      var eps = (lines[i] && lines[i].eps) || [];
      for (j = 0; j < eps.length; j++) {
        if (String(eps[j].name || '').replace(/\s+/g, '') === want) return eps[j];
      }
    }
    var deps = d.episodes || [];
    for (j = 0; j < deps.length; j++) {
      if (String(deps[j].name || '').replace(/\s+/g, '') === want) return deps[j];
    }
    return null;
  }

  /** 「继续观看」命中的那一集：记录里有集名就用当前详情重新解析地址。
      旧直链多带时效签名，几天后就是 403 —— 只认直链等于没续播；
      解析不出来再退回记录里的原地址，仍然不行交给预览失败回调重来。 */
  function previewResumePlayable(item, resume) {
    var want = String((resume && resume.epName) || '').replace(/\s+/g, '');
    var ep = findEpByResumeName(want);
    if (!ep && want) {
      var lines = (item && item.lines) || [];
      for (var i = 0; i < lines.length && !ep; i++) {
        var eps = (lines[i] && lines[i].eps) || [];
        for (var j = 0; j < eps.length; j++) {
          if (String(eps[j].name || '').replace(/\s+/g, '') === want) { ep = eps[j]; break; }
        }
      }
    }
    function direct() {
      return (resume && resume.url) ? { url: resume.url, header: resume.header || '', ep: ep } : null;
    }
    if (!ep) return Promise.resolve(direct());
    if (isCloudEpisode(ep)) {
      var cached = previewCacheGet(item, ep);
      return Promise.resolve(cached || direct());
    }
    return previewPlayableOf(item, ep).then(function (hit) {
      return (hit && hit.url) ? { url: hit.url, header: hit.header || '', ep: ep } : direct();
    }, function () { return direct(); });
  }

  /** 详情页数据就绪后起预览：同一个片子 + 同一条线路只起一次 */
  function startDetailPreview(skipResume) {
    var N = previewBridge();
    if (!N) return;
    if (S.overlay !== 'detail' || !S.detail || S.detail.gate) { previewStopNative(); return; }
    var el = previewEl();
    var item = S.detail.item;
    if (!el || !item) { previewStopNative(); return; }
    var key = detailKey(item) + '|' + (S.detail.lineIdx || 0);
    if (detailPrev.key === key) return;
    /* 刚从全屏交棒回来的小窗：同一部片同一条线不要再重新解析一遍 */
    if (detailPrev.key === 'handoff' && detailPrev.handoffKey === key) return;
    detailPrev.key = key;
    detailPrev.ep = null;
    var token = ++detailPrev.token;

    function fire(hit) {
      if (token !== detailPrev.token || S.overlay !== 'detail') return;
      var box = previewEl();
      if (!box) return;
      if (!hit || !hit.url) { detailPrev.ep = null; previewStopNative(); return; }
      detailPrev.ep = hit.ep || findEpByResumeName(detailPrev.epName) || null;
      var payload = previewRectOf(box);
      payload.url = hit.url;
      payload.headers = hit.header || '';
      payload.start = Math.max(0, Math.round(hit.pos || 0));
      /* 小窗自带声音，先把在线音乐停掉，别两路音频叠着 */
      try { musicStopSoft(); } catch (e) { /* ignore */ }
      try { N.previewStart(JSON.stringify(payload)); } catch (e) { /* ignore */ }
    }

    /* 当前选的是百度等网盘线路时，旧续播地址可能来自别的线路 / 已过期，
       不能一打开详情就拿它起小窗（会先黑一下再退回失败），直接用缓存判断 */
    var dcur = S.detail || {};
    var curLine = (dcur.lines && dcur.lines.length) ? (dcur.lines[dcur.lineIdx || 0] || dcur.lines[0]) : null;
    var resume = (!skipResume && !isCloudLine(curLine)) ? previewResumeOf(item.title) : null;
    detailPrev.epName = (resume && resume.epName) || '';
    if (resume) {
      previewResumePlayable(item, resume).then(function (hit) {
        if (token !== detailPrev.token) return;
        fire(hit && hit.url ? { url: hit.url, header: hit.header, pos: resume.pos, ep: hit.ep } : null);
      }, function () {
        if (token === detailPrev.token) previewStopNative();
      });
      return;
    }
    previewFirstPlayable(item).then(function (hit) {
      if (token !== detailPrev.token) return;
      fire(hit ? { url: hit.url, header: hit.header, pos: 0, ep: hit.ep } : null);
    }, function () {
      if (token === detailPrev.token) previewStopNative();
    });
  }

  /** 小窗现在播到哪了（毫秒）：点「播放」进全屏时从这里接着播 */
  function previewPositionMs() {
    var N = previewBridge();
    if (!detailPrev.key || S.overlay !== 'detail') return 0;
    if (!N || typeof N.previewPos !== 'function') return 0;
    var v = 0;
    try { v = Number(N.previewPos()) || 0; } catch (e) { v = 0; }
    return v > 5000 ? v : 0;
  }

  /** 全屏播放器点返回：原生把「正在播的那个播放器」交回来，直接贴到左上角小窗 ——
      同一个 ExoPlayer 实例，不重新拉流，声音也不断。原生接不住就退回按进度重新起播 */
  window.__possiDetailAdopt = function () {
    var N = previewBridge();
    if (!N || typeof N.previewAdopt !== 'function') return;
    if (S.overlay !== 'detail' || !S.detail || S.detail.gate) { previewStopNative(); return; }
    var el = previewEl();
    if (!el) { previewStopNative(); return; }
    var ok = false;
    try { ok = !!N.previewAdopt(JSON.stringify(previewRectOf(el))); } catch (e) { ok = false; }
    if (ok) {
      /* 小窗里已经是那一路播放器，记成当前预览，滚动 / 关闭照常走 */
      detailPrev.key = 'handoff';
      detailPrev.handoffKey = detailKey(S.detail.item) + '|' + (S.detail.lineIdx || 0);
      if (!detailPrev.ep) {
        detailPrev.ep = findEpByResumeName(detailPrev.epName)
            || (S.detail.episodes && S.detail.episodes[0]) || null;
      }
      detailPrev.token++;
      detailPrev.failKey = '';
      previewSyncRect();
      return;
    }
    /* 交棒没接住（IJK / 已播完 / 出错）：保持海报，不重新拉流再来一遍 */
    detailPrev.key = '';
    detailPrev.ep = null;
    detailPrev.handoffKey = '';
    previewStopNative();
  };

  /** 原生那边小窗起播失败（地址过期 / 403）：退回第一个线路的第一集再试一次 */
  window.__possiDetailPreviewFail = function () {
    if (S.overlay !== 'detail' || !S.detail) return;
    var key = detailPrev.key;
    if (!key || detailPrev.failKey === key) return;
    detailPrev.failKey = key;
    detailPrev.key = '';
    startDetailPreview(true);
  };

  /** 详情页重画后重新挂滚动监听：页面内部滚动时小窗要跟着走 */
  function bindDetailPreview() {
    var body = document.querySelector('#overlay-detail .detail-body');
    if (!body || body.__possiPreviewBound) return;
    body.__possiPreviewBound = 1;
    body.addEventListener('scroll', previewSyncRect, { passive: true });
  }

  /** 豆瓣条目 → 直连源匹配：谁先搜到谁先开，不再等所有站点收工 */
  function matchDouban(item) {
    /* 这次匹配属于哪一次详情打开：用户等不及关掉详情后，后台匹配结果回来
       不能再把详情重新弹出来（真机回归测试里 400ms 关掉、1 秒后自己又弹回来了） */
    var owner = S.detail;
    function alive() { return S.detail === owner && S.overlay === 'detail'; }
    var want = String(item.title || '').replace(/\s+/g, '');
    var plain = String(item.title || '').split(/[（(：:\/·]/)[0].replace(/\s+/g, '');
    var kw = plain || want;
    var opened = false;
    var firstHit = null;
    var groups = 0;
    var t0 = Date.now();
    var deadline;

    function close(msg) {
      if (opened) return;
      opened = true;
      clearTimeout(deadline);
      if (!alive()) return;
      S.detail.loading = false;
      S.detail.gate = false;
      S.detail.note = '';
      S.detail.error = msg;
      renderOverlay();
    }

    function pick(list) {
      for (var i = 0; i < (list || []).length; i++) {
        var t = String(list[i].title || '').replace(/\s+/g, '');
        if (t === want || t === plain) return list[i];
      }
      return null;
    }

    function launch(hit) {
      if (opened || !hit) return;
      opened = true;
      clearTimeout(deadline);
      if (!alive()) return;
      if (item.id) DOUBAN_MAP[item.id] = hit;
      openDetail(hit);
    }

    function note() {
      if (!alive()) return;
      var el = document.querySelector('#overlay-detail .detail-loading');
      if (el) el.textContent = '正在匹配片源 · 已查 ' + groups + ' 站…';
    }

    /* 站点是一个个回来的（aggregateSearch 边搜边回调）：
       命中同名立刻开；没有同名就先攒着，2.5 秒后拿第一个，别干等长尾站点 */
    function onGroup(g) {
      if (opened || !g) return;
      if (!alive()) { opened = true; clearTimeout(deadline); return; }
      groups++;
      var exact = pick(g.items);
      if (exact) { launch(exact); return; }
      if (!firstHit && (g.items || []).length) firstHit = g.items[0];
      note();
      if (firstHit && Date.now() - t0 >= 2500) launch(firstHit);
    }

    deadline = setTimeout(function () {
      if (opened) return;
      if (!alive()) { opened = true; return; }
      if (firstHit) { launch(firstHit); return; }
      close('直连源里暂时没有《' + (item.title || '') + '》，换个片名搜一下');
    }, 10000);

    API.aggregateSearch(kw, searchSites(), onGroup).then(function (allGroups) {
      if (opened) return;
      clearTimeout(deadline);
      if (!alive()) return;
      var pool = [];
      (allGroups || []).forEach(function (g) {
        for (var i = 0; i < (g.items || []).length; i++) pool.push(g.items[i]);
      });
      if (!pool.length) { close('直连源里暂时没有《' + (item.title || '') + '》，换个片名搜一下'); return; }
      launch(pick(pool) || pool[0]);
    }).catch(function (e) {
      if (opened) return;
      clearTimeout(deadline);
      if (!alive()) return;
      close('匹配片源失败：' + (e.message || 'network'));
    });
  }

  function openPlayer(idOrItem) {
    openDetail(idOrItem);
  }

  /** 线路排序权重：集数为主，同集数时「智能 / 直连」压过「原画」 */
  function lineScore(ln) {
    if (!ln) return -1;
    var n = (ln.eps || []).length;
    var name = String(ln.from || '');
    /* 智能 / 直连 / 秒播 这类走转码直链，不依赖加固包的内置代理，起播最稳 */
    var bonus = /智|直连|秒播|转码/.test(name) ? 1 : 0;
    /* 原画 / 原盘 走 127.0.0.1 内置代理，代理没起来就是黑屏 */
    var penalty = /原画|原盘|原/.test(name) ? 1 : 0;
    return n * 4 + bonus - penalty;
  }

  /** 蜘蛛的 header 是 JSON（{"cookie":"…","Referer":"…"}），
      原生播放器吃的是「Key: Value」逐行文本，这里统一转一道。
      之前直接把它当文本塞进去，parseHeaders 按行找冒号全落空，
      cookie / Referer 一个都没带上 —— 夸父盘的 m3u8 就是这么 403 的。 */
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

  /** 判断是不是加固包的内置代理地址（127.0.0.1:6677/proxy/play/…） */
  function isLocalProxyUrl(url) {
    return /^https?:\/\/(127\.0\.0\.1|localhost|0\.0\.0\.0)(:\d+)?\//i.test(String(url || ''));
  }

  /** 网盘/云盘线路：点开详情页不能自动预览，否则会直接弹扫码登录；
      集名形如「[701.98MB] xxx.mp4」或线路名带夸父/嘟嘟/百度/夸克等 */
  function isCloudEpisode(ep) {
    var n = String((ep && ep.name) || '');
    if (!n) return false;
    if (/^\[\s*\d+(?:\.\d+)?\s*(?:GB|MB|KB)\s*\]/i.test(n)) return true;
    return /\.(mp4|mkv|ts|flv|avi|mov|webm|m4v|mp3|flac|m4a|wav)\s*$/i.test(n);
  }

  function isCloudLine(line) {
    if (!line) return false;
    var s = String(line.from || '');
    /* 夸父盘走加固包内置代理，不需要扫码登录，可以直接预览 */
    if (/夸父/.test(s)) return false;
    if (/百度|网盘|云盘|夸克|UC|阿里|嘟嘟|天翼|115|迅雷|磁力|pikpak|onedrive|google\s*drive/i.test(s)) return true;
    var eps = line.eps || [];
    for (var i = 0; i < eps.length && i < 4; i++) {
      if (isCloudEpisode(eps[i])) return true;
    }
    return false;
  }

  function previewCacheKey(item, ep) {
    var id = (item && (item.vodId || item.id || item.title)) || '';
    var pid = (ep && (ep.url || ep.id || ep.name)) || '';
    return id + '|' + pid;
  }

  function previewCacheGet(item, ep) {
    if (!ep) return null;
    var k = previewCacheKey(item, ep);
    var c = PREVIEW_CACHE[k];
    if (!c) return null;
    if (Date.now() - c.t > 15 * 60 * 1000) {
      delete PREVIEW_CACHE[k];
      return null;
    }
    return { url: c.url, header: c.header || '', ep: ep };
  }

  function previewCachePut(item, ep, url, header) {
    if (!ep || !url) return;
    PREVIEW_CACHE[previewCacheKey(item, ep)] = {
      url: url, header: header || '', t: Date.now()
    };
  }

  function normEpName(s) {
    return String(s || '')
      .replace(/\.(mp4|mkv|ts|m3u8|avi|flv|mov|webm|m4v)$/i, '')
      .replace(/\s+/g, '')
      .toLowerCase();
  }

  /** 当前这一集在其它线路里对应的条目：先按集名对齐，对不上再按序号兜底。
      不同线路集数往往不一样（夸父原1 有 46 集、夸父原2 有 155 集），
      只按序号硬对齐会播成另一集。 */
  function playCandidates(item, ep) {
    var d = S.detail || {};
    var lines = (d.lines && d.lines.length) ? d.lines : (item.lines || []);
    var curIdx = d.lineIdx || 0;
    var cur = lines[curIdx] || null;

    var epIdx = -1;
    if (cur && cur.eps) {
      for (var i = 0; i < cur.eps.length; i++) {
        if (cur.eps[i] === ep) { epIdx = i; break; }
      }
      if (epIdx < 0 && ep) {
        var want = normEpName(ep.name);
        for (var j = 0; j < cur.eps.length; j++) {
          if (want && normEpName(cur.eps[j].name) === want) { epIdx = j; break; }
        }
      }
    }

    var list = [{ from: (ep && ep.from) || '', playId: (ep && (ep.url || ep.id)) || item.url || '', lineNo: curIdx }];

    for (var k = 0; k < lines.length; k++) {
      if (k === curIdx) continue;
      var ln = lines[k];
      var eps = (ln && ln.eps) || [];
      if (!eps.length) continue;
      var pick = null;
      if (ep) {
        var want2 = normEpName(ep.name);
        if (want2) {
          for (var m = 0; m < eps.length; m++) {
            if (normEpName(eps[m].name) === want2) { pick = eps[m]; break; }
          }
        }
      }
      if (!pick && epIdx >= 0 && epIdx < eps.length) pick = eps[epIdx];
      if (!pick) continue;
      list.push({ from: ln.from || pick.from || '', playId: pick.url || pick.id || '', lineNo: k });
    }

    /* 去掉重复的播放标识（同一集多条线路给的 id 常常完全一样） */
    var seen = {};
    var uniq = [];
    for (var q = 0; q < list.length; q++) {
      var key = list[q].from + '|' + list[q].playId;
      if (!list[q].playId || seen[key]) continue;
      seen[key] = 1;
      uniq.push(list[q]);
    }
    return uniq;
  }

  /** 同一个时间只允许一条播放地址解析在跑：
      等了扫码时重复点「播放」会连开两条 playerContent，蜘蛛叠出多个二维码 */
  var playBusy = false;

  /** 统一播放入口：spider / CMS / 直链 都在这里分流 */
  function playEpisode(item, ep) {
    if (!item) { toast('片源信息缺失'); return; }

    /* 内置精选没有真实片源：按片名去源仓库里找 */
    if (item.source === 'curated') {
      var pool = S.source.homeItems || [];
      var key = String(item.title || '').replace(/\s+/g, '');
      for (var i = 0; i < pool.length; i++) {
        var t = String(pool[i].title || '').replace(/\s+/g, '');
        if (t && (t.indexOf(key) >= 0 || key.indexOf(t) >= 0)) {
          playEpisode(pool[i], null);
          return;
        }
      }
      toast('源仓库里没找到《' + item.title + '》，去搜索看看');
      searchByTitle(item.title);
      return;
    }

    var site = findSiteOf(item);
    var cfg = S.source.config;

    if (site && site.kind === 'spider' && cfg && cfg.spider) {
      var playId = (ep && (ep.url || ep.id)) || item.url || '';
      if (!playId) { toast('该片源没有播放标识'); return; }
      if (playBusy) { toast('正在等待扫码登录，请先完成或按返回取消'); return; }
      playBusy = true;
      /* 点播放时收掉详情页小窗、作废还没回来的预览请求 */
      detailPrev.key = '';
      detailPrev.token++;
      previewStopNative();
      toast('正在获取播放地址…');
      /* 当前线路拿不到地址才顺延试下一条；拿到地址就立刻起播，
         内置代理地址也是可播的，不再为了找「真 m3u8」把每条线路都问一遍 */
      var cands = playCandidates(item, ep);
      if (!cands.length) cands = [{ from: (ep && ep.from) || '', playId: playId, lineNo: 0 }];

      var lastMsg = '';
      function done() { playBusy = false; }
      function attempt(i) {
        if (i >= cands.length) {
          if (lastMsg.indexOf('扫码') >= 0) {
            toast('扫码登录未完成，重新点播放可再次弹出二维码');
          } else {
            toast(lastMsg || '这条线路取不到播放地址，换个线路试试');
          }
          done();
          return;
        }
        var c = cands[i];
        API.spiderPlayer(cfg.spider, site, c.from, c.playId).then(function (res) {
          var url = (res && (res.url || res.playUrl)) || '';
          var header = spiderHeaderText(res && res.header);
          var needParse = res && (res.parse === 1 || res.parse === '1');
          var msg = String((res && (res.msg || res.errMsg)) || '');
          if (msg) lastMsg = msg;
          /* 扫码取消/超时：直接停住，不再顺延去试别的网盘线路，
             否则取消一个二维码又弹下一个，体验上就是「一直等待」 */
          if (msg.indexOf('扫码') >= 0) {
            toast('扫码登录未完成，重新点播放可再次弹出二维码');
            done();
            return;
          }
          if (!url || needParse) { attempt(i + 1); return; }
          done();
          previewCachePut(item, ep, url, header);
          if (i > 0) toast('已自动切到「' + (c.from || ('线路 ' + (c.lineNo + 1))) + '」');
          nativePlay(url, item.title, header, { poster: item.pic, item: item, ep: ep });
        }, function () { attempt(i + 1); });
      }
      attempt(0);
      return;
    }

    var direct = (ep && ep.url && /^https?:/i.test(ep.url)) ? ep.url
      : (/^https?:/i.test(item.url || '') ? item.url : '');
    /* 片源常把 Referer/UA 写在地址后面（@Referer=…），拆出来当请求头带过去 */
    var directHeader = (ep && ep.header) || item.auth || '';
    /* 起播时把 item / ep 一起带过去：播放器要靠它算「第几集」和「下一集」，
       漏了就会出现永远显示 1/N、下一集点不动的问题 */
    var playOpts = { poster: item.pic, item: item, ep: ep };
    if (direct) {
      /* 分享页（/share/xxx、/play/xxx…）先抓一次，把里面的 m3u8 抠出来 */
      if (!/\.(m3u8|mp4|mkv|flv|ts|mov|avi|webm|m4v)(\?|#|$)/i.test(direct)) {
        toast('正在解析播放地址…');
        API.extractMediaUrl(direct).then(function (real) {
          nativePlay(real, item.title, directHeader, playOpts);
        }).catch(function () {
          nativePlay(direct, item.title, directHeader, playOpts);
        });
        return;
      }
      nativePlay(direct, item.title, directHeader, playOpts);
      return;
    }

    if (item.base && item.vodId) {
      toast('正在获取播放地址…');
      API.detail(item).then(function (full) {
        var eps = (full.episodes || []).filter(function (e) { return e.isUrl !== false && /^https?:/i.test(e.url); });
        if (!eps.length) { toast('该片源没有可用播放地址'); return; }
        var first = eps[0];
        nativePlay(first.url, full.title || item.title, first.header || '',
          { poster: full.pic || item.pic, item: item, ep: first, eps: eps });
      }).catch(function (err) {
        toast('获取播放地址失败：' + (err.message || 'network'));
      });
      return;
    }
    toast('该片源没有可用播放地址');
  }

  /* 片源起播也走 play2 + 同一份 extra：
     画质上限、缓冲预载、字幕/弹幕字号、海报，全都靠它带进 PlayerActivity。 */
  /** 详情页「播放」/ 点小窗 / 点集数：
      如果小窗正播的就是这一集，直接把同一个 ExoPlayer 交给全屏（不重解析、不重拉流）；
      否则走普通解析起播 */
  function playDetailFull(ep) {
    var d = S.detail || {};
    var item = d.item;
    if (!item) return;
    if (!detailPrev.ep && detailPrev.epName) {
      detailPrev.ep = findEpByResumeName(detailPrev.epName);
    }
    var target = ep || detailPrev.ep || (d.episodes && d.episodes[0]) || null;
    var N = previewBridge();
    /* 预览可能是在详情数据回来之前就按「继续观看」起播的，这时 ep 还没对上；
       只要小窗在播、目标集也是当前要播的这一集，就允许原实例交棒 */
    var epMatch = detailPrev.ep === target
        || (!detailPrev.ep && !!target && !!detailPrev.key && detailPrev.key !== 'fullscreen');
    if (target && N && typeof N.previewToFull === 'function'
        && detailPrev.key && detailPrev.key !== 'fullscreen' && epMatch) {
      try {
        if (N.previewToFull(item.title || '', playerExtra({ poster: item.pic, item: item, ep: target }))) {
          detailPrev.ep = target;
          detailPrev.epName = target.name || detailPrev.epName || '';
          detailPrev.key = 'fullscreen';
          detailPrev.token++;
          return;
        }
      } catch (e) { /* 落到普通起播 */ }
    }
    playEpisode(item, target);
  }

  function nativePlay(url, title, headers, opts) {
    /* 小窗正播着这部片子时点「播放」：从它现在的位置接着播，别再从头来一遍 */
    var carry = (opts && opts.resume) || previewPositionMs();
    if (carry) { opts = opts || {}; opts.resume = carry; }
    /* 进全屏播放器前先收掉详情页的小窗：播放器是另一个 Activity，
       两路 ExoPlayer 同时出声会叠音 */
    previewStopNative();
    var N = window.PossiNative;
    if (N && typeof N.play2 === 'function') {
      try {
        N.play2(url, title || '影片', headers || '', playerExtra(opts));
        if (S.overlay === 'detail' && opts && opts.ep) {
          detailPrev.ep = opts.ep;
          detailPrev.epName = opts.ep.name || '';
          detailPrev.key = 'fullscreen';
        }
        return true;
      } catch (e) { /* 落到老接口 */ }
    }
    if (N && N.play) {
      try {
        N.play(url, title || '影片', headers || '');
        if (S.overlay === 'detail' && opts && opts.ep) {
          detailPrev.ep = opts.ep;
          detailPrev.epName = opts.ep.name || '';
          detailPrev.key = 'fullscreen';
        }
        return true;
      } catch (e) { /* ignore */ }
    }
    toast('当前环境不能调用内置播放器');
    return false;
  }

  function startPlayback(item) {
    playEpisode(item, null);
  }

  function startPlayerTimer() {
    stopPlayerTimer();
    var video = document.getElementById('possi-video');
    S.player.video = video || null;
    if (video) {
      bindVideo(video);
      return;
    }
    S.player.timer = setInterval(function () {
      if (!S.player.playing) return;
      S.player.progress += 0.5 / S.player.duration;
      if (S.player.progress >= 1) {
        S.player.progress = 1;
        S.player.playing = false;
      }
      renderSeek();
    }, 500);
  }

  function bindVideo(video) {
    if (!video || video.__possiBound) return;
    video.__possiBound = true;
    S.player.progress = 0;
    S.player.duration = 0;
    S.player.playing = true;
    video.addEventListener('loadedmetadata', function () {
      S.player.duration = isFinite(video.duration) ? video.duration : 0;
      renderSeek();
    });
    video.addEventListener('timeupdate', function () {
      if (!isFinite(video.duration) || !video.duration) return;
      S.player.duration = video.duration;
      S.player.progress = video.currentTime / video.duration;
      renderSeek();
    });
    video.addEventListener('play', function () {
      S.player.playing = true;
      updatePlayBtn();
    });
    video.addEventListener('pause', function () {
      S.player.playing = false;
      updatePlayBtn();
    });
    video.addEventListener('ended', function () {
      S.player.playing = false;
      updatePlayBtn();
    });
    video.addEventListener('error', function () {
      toast('直连播放失败 · 该格式建议使用 APK 内的 Media3 播放器');
    });
    if (S.prefs.autoPlay !== false) {
      try {
        var p = video.play();
        if (p && p.catch) p.catch(function () {});
      } catch (e) { /* ignore */ }
    }
  }

  function stopPlayerTimer() {
    if (S.player.timer) {
      clearInterval(S.player.timer);
      S.player.timer = null;
    }
  }

  function updatePlayBtn() {
    var btn = document.getElementById('btn-play');
    if (btn) btn.innerHTML = icon(S.player.playing ? 'pause' : 'play');
  }

  function renderSeek() {
    var video = S.player.video;
    var duration = video && isFinite(video.duration) ? video.duration : S.player.duration;
    if (video && duration) {
      S.player.duration = duration;
      S.player.progress = video.currentTime / duration;
    }
    var pct = Math.max(0, Math.min(100, S.player.progress * 100));
    var fill = document.getElementById('seek-fill');
    var knob = document.getElementById('seek-knob');
    var cur = document.getElementById('seek-cur');
    if (fill) fill.style.width = pct + '%';
    if (knob) knob.style.left = pct + '%';
    if (cur) cur.textContent = formatTime(S.player.progress * duration);
  }

  function togglePlay() {
    var video = S.player.video;
    if (video) {
      if (video.paused) {
        try { video.play(); } catch (e) { /* ignore */ }
      } else {
        video.pause();
      }
      return;
    }
    S.player.playing = !S.player.playing;
    updatePlayBtn();
  }

  function seekBy(seconds) {
    var video = S.player.video;
    if (video) {
      var d = isFinite(video.duration) ? video.duration : 0;
      video.currentTime = Math.max(0, Math.min(d || 0, video.currentTime + seconds));
      renderSeek();
      return;
    }
    S.player.progress = Math.max(0, Math.min(1, S.player.progress + seconds / S.player.duration));
    renderSeek();
  }

  /* ============================ 源仓库 / WebDAV 操作 ============================ */

  function openSources(view) {
    /* view: sites / lives / channels（视频源页签）· music（音乐源页签） */
    if (view === 'music') {
      S.source.hubTab = 'music';
      S.source.view = 'sites';
    } else {
      S.source.hubTab = 'video';
      S.source.view = view || 'sites';
    }
    if (S.source.view !== 'channels') {
      S.source.live = null;
      S.source.channels = [];
    }
    openOverlay('sources');
    if (!S.source.config) {
      ensureSource().then(function () {
        if (S.overlay === 'sources') renderOverlay();
      }).catch(function () {
        if (S.overlay === 'sources') renderOverlay();
      });
    }
  }

  function pickSite(key) {
    var cfg = S.source.config;
    if (!cfg) return;
    var site = null;
    var i;
    for (i = 0; i < cfg.sites.length; i++) {
      if (cfg.sites[i].key === key) site = cfg.sites[i];
    }
    if (!site) {
      // 内置直连源（不在配置里）
      var builtin = API.builtinSites();
      for (i = 0; i < builtin.length; i++) {
        if (builtin[i].key === key) site = builtin[i];
      }
    }
    if (!site) return;
    /* spider 站点里有一部分配置写了 searchable=0（看球 / 多多 / MTV 这类），
       它们不能搜但首页/分类照样能读 —— 以前一律拦掉，用户切过去只会看到
       「该站点缺少可用的接口或 spider」，所以这里按能不能加载首页来判断。 */
    var canOpen = site.kind === 'js'
      ? false
      : (site.kind === 'spider' ? !!site.spider : !!site.api);
    if (!canOpen) {
      toast(site.kind === 'js'
        ? '这是 drpy JS 源，需要 JS 引擎，本壳暂时跑不了；换一个别的站点'
        : '该站点没有可用的接口或 spider，暂时读不到内容');
      return;
    }
    S.prefs.siteKey = site.key;
    API.savePrefs(S.prefs);
    S.source.catItems = [];
    S.source.clsId = '';
    S.source.clsName = '';
    toast('已切换到：' + site.name);
    loadSiteHome(site, false);
    if (S.overlay === 'sources') renderOverlay();
    refreshSettingsMain();
  }

  function pickLiveSource(key) {
    var cfg = S.source.config;
    if (!cfg) return;
    var live = null;
    for (var i = 0; i < cfg.lives.length; i++) {
      if (cfg.lives[i].key === key) live = cfg.lives[i];
    }
    if (!live) return;
    S.source.live = live;
    S.source.view = 'channels';
    S.source.channels = [];
    S.source.channelsLoading = true;
    renderOverlay();
    API.loadLiveList(live).then(function (channels) {
      S.source.channelsLoading = false;
      S.source.channels = channels;
      renderOverlay();
      toast(live.name + ' · ' + channels.length + ' 个频道');
    }).catch(function (err) {
      S.source.channelsLoading = false;
      S.source.channels = [];
      renderOverlay();
      toast('直播源解析失败：' + (err.message || 'network'));
    });
  }

  function useCandidate(url) {
    if (!url) return;
    /* 导航页里挑出来的真实配置：当作一条新的源仓库加进多仓列表，
       以后还能在设置里切回来，而不是把上一条直接覆盖掉 */
    var item = addRepo('', url);
    if (!item) return;
    resetSourceState();
    S.source.view = 'sites';
    toast('正在载入「' + item.name + '」…');
    loadSource(true, false).catch(function () {});
    refreshSourceUI();
  }

  function handleDavRefresh(kind) {
    if (!davReady()) { openConfig('davUrl'); return; }
    kind = kind === 'music' ? 'music' : 'video';
    var st = kind === 'music' ? S.musicDav : S.dav;
    var path = kind === 'music' ? (st.path || S.prefs.davMusic || '') : (st.path || '');
    loadDav(kind, path, false);
  }

  function handleDavOpen(target) {
    var kind = target.getAttribute('data-kind') || 'video';
    var isDir = target.getAttribute('data-dir') === '1';
    var name = target.getAttribute('data-name') || '';
    var url = target.getAttribute('data-url') || '';
    var st = kind === 'music' ? S.musicDav : S.dav;
    if (isDir) {
      var next = st.path ? (st.path.replace(/\/+$/, '') + '/' + name) : name;
      loadDav(kind, next, false);
      return;
    }
    playUrlItem({
      title: name.replace(/\.[^.]+$/, ''),
      url: url,
      auth: davAuthHeader(),
      genre: kind === 'music' ? '音乐' : '云盘'
    });
  }

  /* ============================ 设置逻辑 ============================ */

  function isDaytime() {
    var now = new Date();
    var h = now.getHours() + now.getMinutes() / 60;
    // 简化日出日落：06:30 天亮 · 18:00 天黑（不依赖定位，任何盒子都能用）
    return h >= 6.5 && h < 18;
  }

  function resolvedTheme() {
    var t = S.prefs.theme || '深色';
    if (t === '浅色') return 'light';
    if (t === '深色') return 'dark';
    return isDaytime() ? 'light' : 'dark';
  }

  function applyTheme() {
    var mode = resolvedTheme();
    document.body.setAttribute('data-theme', mode);
  }

  /**
   * 根字号统一按「真实布局宽度」换算（1920 设计稿 -> 100rem）。
   * 之前用 CSS 的 .8333vw，在部分 WebView/模拟器上 vw 取的是被缩放过的宽度，
   * 结果 rem 偏大 1.5 倍，所有贴右/贴底的元素都会被挤出屏幕。
   */
  function fitRoot() {
    // 16:9 舞台（index.html 里的内联脚本）负责框的大小与位置，这里只按舞台宽度换算 rem
    if (window.__possiStageFit) window.__possiStageFit();
    var stage = document.getElementById('stage');
    var w = stage ? stage.clientWidth : (window.innerWidth || 1280);
    if (!w) w = 1280;
    /* 字号三档：UI 整体倍率 1 / 1.04 / 1.08；文字再按 --tsp 单独放大（css/fontscale.css）。
       data-font 是给 CSS 切的档位标记，和根字号一起设，切档不会出现「盒子变了字没变」的中间态。 */
    var f = S.prefs.fontScale || '标准';
    var ui = f === '特大' ? 1.08 : (f === '大' ? 1.04 : 1);
    document.documentElement.setAttribute('data-font', f === '特大' ? 'xl' : (f === '大' ? 'lg' : 'std'));
    document.documentElement.style.fontSize = (w / 100 * ui) + 'px';
  }

  /**
   * 历史遗留的整页 zoom 必须清掉：它会连带缩放 fixed 定位，导致弹层/主页偏向右下。
   * 16:9 舞台已经保证不裁切，这里只做清理。
   */
  function ensureFit() {
    if (document.documentElement.style.zoom) document.documentElement.style.zoom = '';
  }

  /* ============================ 三档：界面特效 / 性能优化 / 图形兼容 ============================
     这两档是分开的，别混：
       · 界面特效（fx）管「画质」—— 磨砂玻璃要不要挂 GPU 模糊、透明与过渡全不全开；
       · 性能优化（perf）管「资源」—— 同时挂多少张图、滚动动画走多久、海报解多大。
     所以老机器上「完整特效 + 流畅优先」是合法组合：画面拉满，但资源省着花。
     ==================================================================== */

  /* 当前内核版本（Chrome/xx）：Chrome 76 是分水岭 —— backdrop-filter 从 76 起才支持，
     低于它的机器「完整特效」只能退化成实色兜底，所以自动档不会选它。 */
  var __chromeVerCache = -1;
  function chromeVer() {
    if (__chromeVerCache >= 0) return __chromeVerCache;
    var m = /Chrome\/(\d+)/.exec(navigator.userAgent || '');
    __chromeVerCache = m ? parseInt(m[1], 10) : 0;
    return __chromeVerCache;
  }

  /* 是否电视 / 投影 / 盒子这类大屏设备。
     以前「自动」只看内核版本：只要 WebView ≥ Chrome 76 就当成强机，
     直接给「完整特效 + 画质优先」。但很多电视的内核是新的、GPU 却很弱
     （4 核盒子 / 投影），全开毛玻璃 + 640 宽海报反而更卡。
     这里按 UA 关键字和 Android 无触屏 + 低并发两项兜底判断，
     命中后自动档最高只到均衡档（烘焙模糊，视觉几乎一样）、资源走流畅优先。 */
  var __tvCache = -1;
  function isTvDevice() {
    if (__tvCache >= 0) return !!__tvCache;
    var ua = navigator.userAgent || '';
    var tv = /\b(TV|SmartTV|Smart TV|Android TV|Google TV|GoogleTV|BRAVIA|Fire TV|AFT[A-Z]?|XGIMI|Hisense|Skyworth|Changhong|MiTV|MIBOX|Amlogic|Projector)\b/i.test(ua);
    if (!tv && /Android/i.test(ua)) {
      var touch = navigator.maxTouchPoints || 0;
      var cores = navigator.hardwareConcurrency || 0;
      if (touch === 0 && cores > 0 && cores <= 4) tv = true;
    }
    __tvCache = tv ? 1 : 0;
    return tv;
  }

  function uaShort() {
    var v = chromeVer();
    return v ? ('Chromium ' + v) : '未知内核';
  }

  /* 「界面特效 = 自动」落到哪一档：内核够新 + 真的支持毛玻璃 + 不是电视设备
     才给完整特效，否则给均衡档（模糊烘进图片，视觉几乎一样但不挂 CSS filter）。
     结果缓存：滚动 / 按键事件里会高频调用 fxLevel()，以前每次都要重新跑
     CSS.supports（极米上实测单次 ~15ms），等于每滚一帧都白付一次。 */
  var __fxAutoCache = '';
  function fxAutoLevel() {
    if (__fxAutoCache) return __fxAutoCache;
    var glass = !!(window.CSS && CSS.supports && CSS.supports('backdrop-filter', 'blur(2px)'));
    __fxAutoCache = (chromeVer() >= 76 && glass && !isTvDevice()) ? 'high' : 'mid';
    return __fxAutoCache;
  }

  function fxLevel() {
    var v = S.prefs.fx || '自动';
    /* 兼容旧值（未迁移完的 localStorage）：高 / 中 / 低 照样认 */
    if (v === '完整特效' || v === '高') return 'high';
    if (v === '兼容模式' || v === '低') return 'low';
    if (v === '均衡档' || v === '中') return 'mid';
    return fxAutoLevel();
  }

  /* 「性能优化 = 自动」：内核新、渲染管线快的机器给画质优先，其余省资源。
     极米这台（Chromium 62）自动落在流畅优先；电视 / 投影即使内核 ≥ 76
     也一律走流畅优先（大屏海报多、GPU 弱，640 宽海报和长缓动会更卡）。 */
  function perfAutoLevel() {
    if (isTvDevice()) return '流畅优先';
    return chromeVer() >= 76 ? '画质优先' : '流畅优先';
  }

  function perfLevel() {
    var v = S.prefs.perf || '自动';
    if (v === '流畅优先' || v === '画质优先') return v;
    return perfAutoLevel();
  }

  function menuAutoDesc(key) {
    if (key === 'fx') {
      return '推荐 · 按内核与设备类型自动选择 · 检测：' + uaShort() +
        (isTvDevice() ? ' / 电视设备' : '') + ' → ' +
        (fxAutoLevel() === 'high' ? '完整特效（支持毛玻璃）' : '均衡档（模糊烘进图片，不挂滤镜）');
    }
    if (key === 'perf') {
      return '推荐 · 按内核与内存自动选择 · 检测：' + uaShort() +
        (isTvDevice() ? ' / 电视设备' : '') + ' → ' + perfAutoLevel();
    }
    if (key === 'hwAccel') {
      return '由系统决定（默认） · 检测：' + uaShort() + ' → 窗口级硬件加速';
    }
    return '';
  }

  /* 把性能档落到三个真实开关上：
       1) BG_MARGIN  —— 视口上下各预挂多少像素的海报（越多越吃内存和绘制）
       2) __possiEaseScale —— focus.js 里滚动缓动的时长系数
       3) 原生海报解码宽度 —— 360 / 640（同一张图解出来差 3 倍内存）
     三项都不影响布局和视觉结构，只影响「花多少资源」。 */
  function applyPerf() {
    var lv = perfLevel();
    var smooth = lv === '流畅优先';
    /* 760 不是拍脑袋：原来固定 900，改成 600 时快滑会出现「图还没挂上」的空卡，
       760 大约是视口上下各留一行，既省掉远端两行又不会露白。 */
    BG_MARGIN = smooth ? 760 : 1400;
    window.__possiEaseScale = smooth ? 0.70 : 1.25;
    var N = window.PossiNative;
    /* 流畅优先用 280 宽：首页/放映厅海报实际显示宽 ~172css × DPR1.5 ≈ 258 物理像素，
       280 刚好还略高于 1:1，肉眼观感与 360 宽无差；解码像素少 40%，
       首次滑过一排新海报时少一大截解码/栅格掉帧，磁盘与内存占用也同步下降。 */
    var w = smooth ? 280 : 640;
    try {
      if (N && typeof N.setImgWidth === 'function') N.setImgWidth(w);
    } catch (e) { /* 浏览器预览时没有原生桥 */ }
    /* 换档后按新窗口补一次挂图：只会把视口附近的图补上，
       不会拆已有 DOM（缩窗口要等下次重画才生效，视觉上无所谓） */
    if (el && el.screens) {
      try { lazyScan(el.screens); } catch (e2) { /* 初始化早期还没有卡片，忽略 */ }
    }
  }

  /* 图形兼容：落原生图层类型。改完立刻生效（原生侧 setLayerType 会自行重绘），
     同时写进 SharedPreferences —— 下次冷启动在页面加载前就生效，避免闪一下。 */
  function applyHwAccel() {
    var N = window.PossiNative;
    if (!N || typeof N.setHwAccel !== 'function') return;
    try { N.setHwAccel(S.prefs.hwAccel || '自动'); } catch (e) { /* ignore */ }
  }

  function applyPrefs() {
    fitRoot();
    ensureFit();
    document.body.classList.toggle('no-safe', !S.prefs.safeArea);
    document.body.classList.toggle('no-motion', !S.prefs.motion);
    /* 文字清晰：给 body 挂 crisp-text，CSS 里去掉小字模糊投影、提实白 */
    document.body.classList.toggle('crisp-text', prefIsOn('crispText'));
    /* 首页底部海报展示：关掉时给 body 挂 no-rail，
       CSS 里把 .rows 收起、hero 撑满整屏（见 fx.css 末尾一节） */
    document.body.classList.toggle('no-rail', !prefIsOn('posterRail'));
    document.body.setAttribute('data-fx', fxLevel());
    /* 没有 backdrop-filter 的机器（极米 Chrome 62）顶栏只走 fx.css 2.13 的兜底 */
    document.body.classList.toggle('no-backdrop', !backdropOK());
    /* 切档位后把歌词页的两条心跳重新点一次：完整模式走 rAF（波形 + 胶片），
       兼容模式只走胶片那条轻心跳（lcWaveStart 内部自己分流）。
       歌词浮层没开的话两条都会在第一帧发现元素不存在、自己退出，没有成本 */
    try { lcWaveStart(); } catch (e0) { /* ignore */ }
    /* 特效档位变了要重新摆共享焦点环：兼容模式摆上，其它档位收掉。
       （环只在兼容模式用，见 focus.js / fx.css 的 .focus-ring） */
    try { if (window.Focus && Focus.ringRefresh) Focus.ringRefresh(); } catch (e) {}
    /* 磨砂墙的底图也要跟着换：完整特效用「清晰底图 + CSS 模糊」，
       均衡/兼容用「烘焙模糊图」。缓存键里带了档位，这里只要把
       heroWallKey 清掉再重设一次，墙就会立刻用新档位的图。 */
    try {
      if (wallTier !== fxLevel()) {
        wallTier = fxLevel();
        var _w = document.getElementById('home-wall');
        var _s = heroWallSrc();
        if (_w && _s) { heroWallKey = ''; setWall(_w, _s); }
        paintStageWall(stageWallCols);
        if (fxLevel() === 'low' && !stageWallCols && _s) {
          wallColors(_s, function (cols) { stageWallCols = cols; paintStageWall(cols); });
        }
      }
    } catch (e3) { /* 首页数据还没到时忽略 */ }
    applyPerf();
    /* 图形兼容不在这里推给原生：applyPrefs 每次改任意设置都会跑，
       在这儿调会让原生每次都 setLayerType + 弹一次 toast。
       存档在 set-pick 里单独推（见 'hwAccel' 分支），冷启动由原生自己按偏好应用。 */
    applyTheme();
  }

  function setPane(pane) {
    S.settingsPane = pane;
    refreshSettingsMain();
  }

  /* ============================ 按键 ============================ */

  function keyName(e) {
    var k = e.key;
    if (k === 'Up' || k === 'Down' || k === 'Left' || k === 'Right') return 'Arrow' + k;
    if (k === 'GoBack' || k === 'BrowserBack') return 'Escape';
    if (k === 'Select') return 'Enter';
    /* 遥控器上的播放/暂停键。电视上没人愿意为了按暂停把光标一路挪到播放条上，
       这个键必须直接管用 —— 这是 TV 端最基本的一条肌肉记忆。 */
    if (k === 'MediaPlayPause' || k === 'MediaPlay' || k === 'MediaPause'
        || k === 'Play' || k === 'Pause') return 'MediaPlayPause';
    if (k === 'MediaTrackNext' || k === 'MediaNext' || k === 'TrackNext') return 'MediaNext';
    if (k === 'MediaTrackPrevious' || k === 'MediaPrevious' || k === 'TrackPrevious') return 'MediaPrev';
    if (!k || k === 'Unidentified') {
      var map = {
        19: 'ArrowUp', 20: 'ArrowDown', 21: 'ArrowLeft', 22: 'ArrowRight',
        23: 'Enter', 13: 'Enter', 66: 'Enter',
        4: 'Escape', 27: 'Escape', 8: 'Backspace', 111: 'Escape',
        179: 'MediaPlayPause', 85: 'MediaPlayPause', 126: 'MediaPlayPause', 127: 'MediaPlayPause',
        87: 'MediaNext', 176: 'MediaNext', 208: 'MediaNext',
        88: 'MediaPrev', 175: 'MediaPrev', 209: 'MediaPrev'
      };
      return map[e.keyCode] || '';
    }
    return k;
  }

  /* 长按 OK 的状态机：timer 到点 = 已经弹了抽屉；抬手时不再算「按了一下」 */
  var musicHold = { timer: 0, fired: false };

  /* 返回键的唯一实现。
     原生遥控的返回走 MainActivity.onBackPressed → window.Possi.back()，
     页面内按键走 keydown 的 Escape —— 以前这是两段各自维护的代码，
     back() 少了「抽屉」和「二级菜单」两层：抽屉开着按遥控返回会直接退到首页，
     S.music.menu 却留在内存里，下次进音乐页整页就带着 has-menu（变暗 + 点不动）。
     现在两边都走这一个函数，顺序就是「最上层先收」。 */
  function goBack() {
    if (S.music.menu) { closeMusicMenu(); return true; }
    if (closeSetMenu(true)) return true;
    if (S.overlay === 'search' && S.search.kbHidden) { setSearchKeyboard(true); return true; }
    if (closeOverlay()) return true;
    if (S.route !== 'home') { go('home'); return true; }
    return false;
  }

  function bindKeys() {
    document.addEventListener('keyup', function (e) {
      var k = keyName(e);
      if (k !== 'Enter' && k !== ' ') return;
      /* 输入法里的回车是「上屏 / 搜索」，不能顺手把当前焦点也点一下 */
      if (imeFocused()) return;
      if (musicHold.timer) {
        clearTimeout(musicHold.timer);
        musicHold.timer = 0;
        Focus.activate();
      } else if (musicHold.fired) {
        musicHold.fired = false;      /* 吞掉：抽屉已经开了，这一下不算 OK */
      }
    });

    document.addEventListener('keydown', function (e) {
      var k = keyName(e);
      if (!k) return;
      heroTouch();
      lyricAutoTouch();
      if (S.overlay === 'lyric') lyricRestShow();   /* 一按键：歌名区唤回，重新计 3 秒 */

      /* 系统输入法正在输入时，按键归输入法 —— 这里再拦一道就会出现
         「按一个字母上屏两个」；只有方向键 / 返回键还由我们接管 */
      if (imeFocused()) {
        if (k === 'Escape') { e.preventDefault(); imeClose(); return; }
        if (k === 'Enter' || k === ' ') { e.preventDefault(); imeSubmit(); return; }
        if (!/^Arrow(Up|Down|Left|Right)$/.test(k)) return;
        imeClose();      /* 方向键：先收起输入法，再照常走焦点引擎 */
      }

      var inputMode = (S.overlay === 'search' || S.overlay === 'prompt');

      if (inputMode && k.length === 1 && /^[a-zA-Z0-9 :/.\-_?=&]$/.test(k)) {
        e.preventDefault();
        appendChar(k === ' ' ? ' ' : k.toLowerCase());
        return;
      }

      if (k === 'Escape') {
        e.preventDefault();
        goBack();
        return;
      }

      if (k === 'MediaPlayPause') {
        e.preventDefault();
        if (S.music.cur >= 0) { musicToggle(); }
        return;
      }
      /* 切歌同理：媒体键直连播放条上的那两个按钮，省得把光标挪下去 */
      if (k === 'MediaNext' || k === 'MediaPrev') {
        e.preventDefault();
        var mb = document.querySelector('#screen-music [data-action="' +
          (k === 'MediaNext' ? 'music-next' : 'music-prev') + '"]');
        if (mb) mb.click();
        return;
      }

      if (k === 'Backspace') {
        e.preventDefault();
        if (closeSetMenu(true)) return;
        if (inputMode) { deleteChar(); return; }
        if (closeOverlay()) return;
        return;
      }

      if (k === 'Enter' || k === ' ') {
        e.preventDefault();
        /* 长按会连发 keydown，不过滤就是弹 N 次抽屉 */
        if (e.repeat) return;

        var cur0 = Focus.current();
        var act0 = cur0 && cur0.getAttribute('data-action');

        /* 音乐行：短按 = 播放（放到 keyup 里做，见下面的 keyup），
           长按 450ms = 出行抽屉。两者分开才不会「弹了抽屉又播了歌」。 */
        if (act0 === 'music-row' && !S.music.menu) {
          musicHold.timer = setTimeout(function () {
            musicHold.timer = 0;
            musicHold.fired = true;
            openMusicMenu(cur0.getAttribute('data-i') * 1, 'row');
          }, 450);
          return;
        }

        if (S.overlay === 'player') {
          var cur = Focus.current();
          if (cur && cur.getAttribute('data-action') === 'seek') { togglePlay(); return; }
        }
        Focus.activate();
        return;
      }

      if ((k === 'ArrowLeft' || k === 'ArrowRight') && S.overlay === 'player') {
        var focused = Focus.current();
        if (focused && focused.getAttribute('data-action') === 'seek') {
          e.preventDefault();
          seekBy(k === 'ArrowLeft' ? -10 : 10);
          return;
        }
      }

      /* 法务文档：整块正文是一个可聚焦的滚动区，上下键翻页而不是移动焦点。
         文档里除了「返回」没有别的可聚焦元素，交给 Focus.move 会原地不动。 */
      if ((k === 'ArrowUp' || k === 'ArrowDown') && S.settingsDoc) {
        var docEl = Focus.current();
        if (docEl && docEl.classList && docEl.classList.contains('doc-body')) {
          e.preventDefault();
          docEl.scrollTop += (k === 'ArrowDown' ? 1 : -1) * Math.round(docEl.clientHeight * 0.5);
          return;
        }
      }

      if (k === 'ArrowUp' || k === 'ArrowDown' || k === 'ArrowLeft' || k === 'ArrowRight') {
        e.preventDefault();
        Focus.move({
          ArrowUp: 'up', ArrowDown: 'down', ArrowLeft: 'left', ArrowRight: 'right'
        }[k]);
      }
    });
  }

  /* ============================ 点击分发 ============================ */

  /* 记住设置页最后聚焦的那一行。设置正文会因为源仓库状态变化被异步重画，
     重画后 DOM 全是新节点，光靠「当前焦点元素」找不到原来那一行。 */
  /* 列表滚到底就不该再暗示「下面还有」。
     .mz-body 每次重画都是新节点，绑节点必然漏，所以在捕获阶段挂一次全局。 */
  document.addEventListener('scroll', function (e) {
    var t = e.target;
    if (t && t.classList && t.classList.contains('mz-body')) syncMusicFade();
  }, true);

  document.addEventListener('focus:change', function (e) {
    var el = e.detail && e.detail.el;
    if (!el || !el.classList) return;
    if (el.classList.contains('srow')) {
      S.settingsFocus = el.getAttribute('data-key') || '';
    } else if (el.classList.contains('set-nav') || el.classList.contains('sh-close')) {
      S.settingsFocus = '';
    } else if (el.classList.contains('mz-song')) {
      /* 离开音乐页再回来，落回原来那一首；顺手预取下一页 */
      var mi = el.getAttribute('data-i');
      if (mi !== null) {
        mi = mi * 1;
        if (!isNaN(mi)) { S.music.focusI = mi; musicMaybeMore(mi); }
      }
    }
  });

  function bindClicks() {
    /* 焦点停在海报上 500ms 就预取详情（影视仓同款）：
       等用户按确认时，详情多半已经躺在缓存里，页面是直接完整的。
       快速划过一整行不会产生任何请求，只在"停留"时发一次 */
    document.addEventListener('focus:change', function (e) {
      try { prefetchDetail(e.detail && e.detail.el); } catch (err) { /* 预取失败不影响正常流程 */ }
    });
    document.addEventListener('click', function (e) {
      heroTouch();
      var target = e.target.closest('[data-action]');
      if (!target) return;
      var action = target.getAttribute('data-action');

      /* 二级菜单里除了「选项本身」以外的动作（切换源仓库、扫码、重新载入…）
         都先把菜单收掉：这些动作会重画正文 / 再压一层浮层，
         菜单再挂着就锚在一个已经被删掉的行上了。
         多选项（set-toggle）例外：它就是要在菜单里连续勾选，不能收。 */
      if (S.setMenu && target.closest('#set-menu') &&
          action !== 'set-pick' && action !== 'set-toggle') {
        closeSetMenu(false);
      }

      switch (action) {
        case 'route':
          /* 顶栏点「直播」直接全屏播起来，不再进频道列表页 */
          if (target.getAttribute('data-route') === 'live') startLive();
          else go(target.getAttribute('data-route'));
          break;

        case 'open-search':
          openSearch();
          break;

        case 'open-settings':
          openOverlay('settings');
          break;

        case 'open-sources':
          openSources(target.getAttribute('data-view') || 'sites');
          break;

        case 'src-view':
          S.source.view = target.getAttribute('data-view') || 'sites';
          S.source.live = null;
          S.source.channels = [];
          renderOverlay();
          break;

        /* 视频源 / 音乐源 页签：浮层与设置页共用同一套渲染 */
        case 'src-hub':
          S.source.hubTab = target.getAttribute('data-tab') === 'music' ? 'music' : 'video';
          if (S.overlay === 'sources') renderOverlay();
          else refreshSettingsMain();
          break;

        case 'src-refresh':
          if (!S.prefs.tvbox) { openConfig('tvbox'); break; }
          loadSource(true, false).catch(function () {});
          break;

        case 'src-candidate':
          useCandidate(target.getAttribute('data-url'));
          break;

        case 'site-pick':
          pickSite(target.getAttribute('data-key'));
          break;

        case 'live-source-pick':
          pickLiveSource(target.getAttribute('data-key'));
          break;

        case 'live-play':
          playUrlItem({
            title: target.getAttribute('data-name') || '直播',
            url: target.getAttribute('data-url'),
            genre: '直播'
          });
          break;

        case 'live-ch': {
          /* 列表页点频道：也进全屏直播模式，这样上下键能接着换台 */
          var chUrl = target.getAttribute('data-url');
          var chIdx = 0;
          for (var ci = 0; ci < (S.live.channels || []).length; ci++) {
            if (S.live.channels[ci].url === chUrl) { chIdx = ci; break; }
          }
          playLive(S.live.channels, chIdx);
          break;
        }

        case 'live-pick':
          loadLiveScreen(target.getAttribute('data-key'));
          break;

        case 'live-group':
          S.live.group = target.getAttribute('data-group') || '全部';
          refreshLive();
          Focus.focus('.live-grid .live-ch');
          break;

        case 'live-reload':
          loadLiveScreen(S.live.key);
          break;

        case 'dav-refresh':
          handleDavRefresh(target.getAttribute('data-kind'));
          break;

        case 'dav-open':
          handleDavOpen(target);
          break;

        case 'dav-up':
          var davKind = target.getAttribute('data-kind') === 'music' ? 'music' : 'video';
          var davState = davKind === 'music' ? S.musicDav : S.dav;
          loadDav(davKind, davParent(davState.path), false);
          break;

        case 'music-up':
          loadDav('music', davParent(S.musicDav.path), false);
          break;

        /* ---------- 在线音乐 ---------- */

        case 'music-q':
          S.prompt = {
            key: 'music-q', label: '搜索音乐',
            value: S.music.q || '', placeholder: '歌名 / 歌手 / 专辑',
            sub: '输入歌名或歌手，按「搜索」开始', ok: '搜索'
          };
          openOverlay('prompt');
          break;

        /* 音源按钮 = 打开抽屉（不直接切）：直接切源会让「当前是哪个」和
           「有哪些」这两件事同时变，用户按一下不知道自己刚才改了什么。 */
        case 'music-src':
          openMusicMenu(-1, 'src');
          break;

        /* 选播放平台：只换「去哪儿要直链」，不重新搜索 ——
           搜索结果永远是网易云那一份，重搜一遍拿回来的还是同样的 30 首。 */
        case 'music-play-src':
          var pk = target.getAttribute('data-key') || 'auto';
          closeMusicMenu();
          if (pk === PM().playSrc()) break;
          PM().setPlaySrc(pk);
          S.prefs.musicPlaySrc = pk;
          /* 缓存里存的是上一个平台的地址，不清掉的话「切到酷我」还是照放网易云的 */
          S.music.urlCache = {};
          API.savePrefs(S.prefs);
          refreshMusicScreen();
          toast('播放音源：' + PM().playSrcName(pk));
          break;

        /* 清掉播放直链和封面的内存缓存：换音源 / 换音质之后旧地址就废了 */
        case 'music-cache-clear':
          S.music.urlCache = {};
          S.music.picCache = {};
          toast('音乐缓存已清空');
          break;

        /* ---------- 音源管理 ---------- */

        case 'lx-open':
          openLxSrc();
          break;

        case 'lx-scan':
          startLxScan();
          break;

        case 'lx-scan-retry':
          stopLxScan();
          startLxScan();
          break;

        case 'lx-reload':
          var lm = lxMgr();
          if (!lm) { toast('音源模块未加载'); break; }
          toast('正在重新加载音源…');
          lm.reload().then(function () {
            refreshLxScreen();
            toast('音源已重新加载');
          }).catch(function () {
            refreshLxScreen();
          });
          break;

        case 'lx-toggle':
          var tid = target.getAttribute('data-id') || '';
          var lm2 = lxMgr();
          if (!lm2 || !tid) break;
          var snap = lm2.snapshot();
          var row = null;
          for (var ri = 0; ri < snap.items.length; ri++) {
            if (snap.items[ri].id === tid) { row = snap.items[ri]; break; }
          }
          if (!row) break;
          toast(row.enabled ? ('已禁用：' + row.name) : ('正在启用：' + row.name));
          lm2.setEnabled(tid, !row.enabled).then(function () {
            refreshLxScreen();
          }).catch(function () {
            refreshLxScreen();
          });
          break;

        case 'lx-del':
          var did = target.getAttribute('data-id') || '';
          var lm3 = lxMgr();
          if (!lm3 || !did) break;
          /* 删除是不可逆的，用二次确认（再按一次同一个按钮） */
          if (S.lxDelId !== did) {
            S.lxDelId = did;
            S.lxDelTimer && clearTimeout(S.lxDelTimer);
            S.lxDelTimer = setTimeout(function () { S.lxDelId = ''; }, 3000);
            toast('再按一次确认删除');
            break;
          }
          S.lxDelId = '';
          lm3.remove(did).then(function () {
            refreshLxScreen();
            toast('已删除');
          }).catch(function () {
            refreshLxScreen();
          });
          break;

        case 'music-mode':
          if (target.getAttribute('data-mode') === 'dav') {
            S.music.mode = 'dav';
            refreshMusicScreen('[data-action="music-mode"]');
            if (davReady() && !S.musicDav.entries.length && !S.musicDav.loading) {
              loadDav('music', S.prefs.davMusic || '', true);
            }
          } else {
            S.music.mode = 'online';
            refreshMusicScreen('.mz-search');
          }
          break;

        case 'music-row':
          musicPlay(parseInt(target.getAttribute('data-i'), 10) || 0);
          break;

        /* 常听里的行：队列换成整张常听表，从这一首开始放 */
        case 'music-hit':
          musicPlayHit(parseInt(target.getAttribute('data-i'), 10) || 0);
          break;

        /* 「上次听到」那一行：和常听行共用一套队列，只是标签不同 */
        case 'music-last':
          musicPlayHit(parseInt(target.getAttribute('data-i'), 10) || 0);
          break;

        /* 聚合分类切换：只是换视图，不重新搜 */
        case 'music-tab':
          S.music.tab = target.getAttribute('data-tab') || 'song';
          refreshMusicScreen('[data-action="music-tab"][data-tab="' + S.music.tab + '"]');
          break;

        /* 点歌手 = 按这个歌手再搜一次，落到单曲列表里看他的歌 */
        case 'music-artist':
          var arName = target.getAttribute('data-name') || '';
          if (!arName) break;
          musicSearch(arName);
          break;

        /* 点歌单 = 把这张专辑的歌排成播放队列，从第一首开始放 */
        case 'music-album':
          var alKey = target.getAttribute('data-name') || '';
          var picks = [];
          for (var ai = 0; ai < S.music.list.length; ai++) {
            if (musicAlbumKey(S.music.list[ai]) === alKey) picks.push(S.music.list[ai]);
          }
          if (!picks.length) break;
          S.music.queue = picks;
          musicPlay(0);
          toast('已开始播放「' + alKey + '」· ' + picks.length + ' 首');
          break;

        case 'music-toggle':
          musicToggle();
          break;

        case 'music-prev':
          musicStep(-1);
          break;

        case 'music-next':
          musicStep(1);
          break;

        case 'music-lyric':
          if (S.music.cur < 0) { toast('先放一首歌'); break; }
          openOverlay('lyric');
          break;

        case 'music-retry':
          if (S.music.q) musicSearch(S.music.q);
          else { S.music.error = ''; refreshMusicScreen(); }
          break;

        case 'music-more-retry':
          S.music.more = true;
          musicAppendPage();
          break;

        case 'music-menu-play':
          var mpi = S.music.menuI;
          closeMusicMenu();
          if (mpi >= 0) musicPlay(mpi);
          break;

        /* 下一首播放：插到 cur+1，不动 list（list 是搜索结果，不是播放顺序） */
        case 'music-menu-next':
          var mni = S.music.menuI;
          var mnit = S.music.list[mni];
          closeMusicMenu();
          if (!mnit) break;
          var at = S.music.cur + 1;
          if (at <= 0) at = S.music.queue.length;
          S.music.queue.splice(at, 0, mnit);
          toast('已排在下一首：' + mnit.name);
          break;

        case 'music-menu-find':
          var mfi = S.music.menuI;
          var mfit = S.music.list[mfi];
          closeMusicMenu();
          if (!mfit) break;
          S.music.source = 'joox';
          S.prefs.musicSrc = 'joox';
          API.savePrefs(S.prefs);
          musicSearch(mfit.name);
          break;

        case 'music-menu-artist':
          var mai = S.music.menuI;
          var mait = S.music.list[mai];
          closeMusicMenu();
          if (mait && mait.artist) musicSearch(mait.artist);
          break;

        case 'music-menu-album':
          var mbi = S.music.menuI;
          var mbit = S.music.list[mbi];
          closeMusicMenu();
          if (!mbit || !mbit.album) { toast('这首没有专辑信息'); break; }
          S.music.tab = 'playlist';
          refreshMusicScreen();
          toast('已按「' + mbit.album + '」聚合到歌单');
          break;

        case 'music-play':
          playUrlItem({
            title: (target.getAttribute('data-name') || '音乐').replace(/\.[^.]+$/, ''),
            url: target.getAttribute('data-url'),
            auth: davAuthHeader(),
            genre: '音乐'
          });
          break;

        case 'close-overlay':
          closeOverlay();
          break;

        case 'discover':
          toast('发现 · 接口接入后展示个性化推荐');
          break;

        case 'open-detail':
        case 'play-item':
          openDetail(target.getAttribute('data-id'));
          break;

        case 'hero-play':
          heroPlay();
          break;

        case 'toggle-fav': {
          var favTitle = target.getAttribute('data-title') || '';
          var favOn = favToggle(favTitle);
          favRepaint(target, favOn);
          toast(favOn ? '已加入我的片单' : '已取消收藏');
          break;
        }

        case 'hero-go':
          heroGo(parseInt(target.getAttribute('data-i'), 10) || 0);
          break;

        case 'detail-retry':
          /* 详情/线路没下来时的手动重来：绕过缓存强制再取一次 */
          openDetail(S.detail.item, { force: true });
          break;

        case 'detail-play':
          playDetailFull();
          break;

        case 'detail-preview':
          /* 16:9 预览窗：确认即全屏播放。小窗正在播就原实例交棒，不重新加载 */
          playDetailFull();
          break;

        /* 选集分页：只重画选集那一块，页面滚动位置不动 */
        case 'eps-page':
          var pgTo = parseInt(target.getAttribute('data-page'), 10);
          if (isNaN(pgTo) || !S.detail || !S.detail.episodes) break;
          S.detail.epsPage = pgTo;
          var epsHost = document.getElementById('detail-eps');
          if (epsHost) {
            epsHost.outerHTML = epsBlockHTML(S.detail.item, S.detail.episodes, pgTo);
            markEpsMarquee();
            Focus.refresh();
            var onChip = document.querySelector('.dep-page.is-on');
            if (onChip) Focus.focus(onChip, { scroll: false });
          }
          break;

        case 'ep-play':
          var epIdx = parseInt(target.getAttribute('data-i'), 10) || 0;
          playDetailFull(S.detail.episodes[epIdx] || null);
          break;

        /* 切线路：换成这条线路的集数列表，焦点留在刚点的那个 chip 上 */
        case 'ep-line':
          var lnIdx = parseInt(target.getAttribute('data-i'), 10) || 0;
          if (!S.detail.lines || !S.detail.lines[lnIdx]) break;
          S.detail.lineIdx = lnIdx;
          S.detail.episodes = (S.detail.lines[lnIdx].eps || []).slice();
          S.detail.epsPage = 0;      /* 换线路 = 换了一套集数，页码必须回到第 1 页 */
          renderOverlay();
          Focus.refresh('[data-action="ep-line"][data-i="' + lnIdx + '"]');
          toast('已切到「' + (S.detail.lines[lnIdx].from || ('线路 ' + (lnIdx + 1))) + '」· ' +
            S.detail.episodes.length + ' 集');
          break;

        case 'hall-cat':
          var catId = target.getAttribute('data-id') || '';
          var cats = hallCats();
          var cat = null;
          for (var ci = 0; ci < cats.length; ci++) {
            if (cats[ci].id === catId) { cat = cats[ci]; break; }
          }
          if (!cat) { toast('该分类不可用'); break; }
          /* 豆瓣榜单是本地过滤，不走网络 */
          if (cat.db || !cat.id) {
            S.source.clsId = cat.id;
            S.source.clsName = cat.name;
            S.source.catItems = [];
            S.source.catLoading = false;
            refreshHall();
            Focus.refresh('.hall-grid .poster-card');
            break;
          }
          loadCategory(cat, 1, false).catch(function () {});
          Focus.refresh('.hall-grid .poster-card');
          break;

        case 'hall-refresh':
          if (S.source.clsId && S.source.clsId.indexOf('db-') === 0) {
            /* 豆瓣榜单只在本地过滤，刷新就是重画 */
            refreshHall();
          } else if (S.source.clsId) {
            loadCategory({ id: S.source.clsId, name: S.source.clsName }, 1, false)
              .catch(function () {});
          } else {
            S.source.homeApi = '';
            loadSiteHome(activeSite(), false);
          }
          break;

        case 'search-source': {
          /* 切数据源只做局部更新：以前这里 renderOverlay() 会把整个搜索浮层
             （含全部结果卡和内联海报）推倒重建，真机点一下卡 400ms、图片全重下。
             现在 updateSearchGrid 按 key 把不符合的卡摘掉 / 挂回，逐个源都是瞬切。 */
          var srcKey = target.getAttribute('data-key') || '全部';
          S.search.active = srcKey;
          updateResults();
          var srcBtns = el.overlayRoot.querySelectorAll('.s-source');
          for (var sb = 0; sb < srcBtns.length; sb++) {
            if (srcBtns[sb].getAttribute('data-key') === srcKey) {
              Focus.focus(srcBtns[sb], { scroll: false });
              break;
            }
          }
          break;
        }

        case 'hall-filter':
          S.filter = target.getAttribute('data-value');
          refreshHall();
          break;

        case 'search-tab':
          S.search.tab = parseInt(target.getAttribute('data-i'), 10) || 0;
          var tabs = el.overlayRoot.querySelectorAll('.sugg-tab');
          Array.prototype.forEach.call(tabs, function (t, i) {
            t.classList.toggle('is-current', i === S.search.tab);
          });
          break;

        case 'search-clear':
          clearInput();
          break;

        case 'kb-key':
          appendChar(target.getAttribute('data-key'));
          break;

        case 'kb-space':
          appendChar(' ');
          break;

        case 'kb-del':
          deleteChar();
          break;

        case 'kb-clear':
          clearInput();
          break;

        /* 搜索框按确认键：
           遥控 OK 走到这里是 Focus.activate() 的合成点击（isTrusted=false）
           → 弹内置拼音键盘（不依赖系统输入法）；
           触屏手机真实点按输入框（isTrusted=true）→ 系统输入法，
           手机上搜狗/百度比九宫格软键盘快得多，两条路都留。 */
        case 'kb-open':
          if (e && e.isTrusted) imeOpen();
          else openPinyinKb();
          break;

        /* 键盘上的「系统键盘」键：明确要调系统输入法时用 */
        case 'ime-open':
          imeOpen();
          break;

        /* 「你可能在找」里点了一个候选：直接拿那一部片子去搜 */
        case 'py-pick': {
          var pickQ = target.getAttribute('data-q') || '';
          if (!pickQ) break;
          if (S.overlay === 'prompt') {
            S.prompt.value = pickQ;
            imePush(pickQ);
            updatePromptValue();
            closeOverlay();
            musicSearch(pickQ, pickQ);
            break;
          }
          if (window.PossiPY) window.PossiPY.bump(pickQ);
          S.search.query = pickQ;
          S.search.expand = pickQ;
          S.search.pyPick = Math.max(0, (S.search.cands || []).indexOf(pickQ));
          imePush(pickQ);
          updateSearchQuery();
          runSearch({ focusFirst: true });
          break;
        }

        /* 换一个候选：「SHD」往往不止一首歌，按这个轮着看 */
        case 'py-next':
          if (S.overlay === 'prompt') {
            var pr = resolveQuery(S.prompt.value, 'music');
            if (!pr.hit || pr.cands.length < 2) { toast('先输入歌名首字母，比如 SHD'); break; }
            S.prompt.pyPick = ((S.prompt.pyPick || 0) + 1) % pr.cands.length;
            S.prompt.value = pr.cands[S.prompt.pyPick].name;
            updatePromptValue();
          } else {
            pyNext();
          }
          break;

        case 'search-hist': {
          var hq = target.getAttribute('data-q') || '';
          if (!hq) break;
          S.search.query = hq;
          S.search.kbHidden = true;
          S.search.done = false;
          try { updateSearchQuery(); } catch (e) { }
          runSearch({ focusFirst: true });
          break;
        }

        case 'search-submit':
          if (S.overlay === 'prompt') { savePrompt(); }
          else if (S.overlay === 'search') {
            runSearch({ focusFirst: true });
          }
          break;

        case 'settings-pane':
          setPane(target.getAttribute('data-pane'));
          break;

        case 'set-menu':
          openSetMenu(target.getAttribute('data-key'), target);
          break;

        case 'set-pick': {
          /* set-pick 里拿到 pk / val 后会走 setPref（其中已同步 DoH/缓存/P2P/搜索配置） */
          var pk = target.getAttribute('data-key');
          var pv = target.getAttribute('data-value');
          var pm = S.setMenu;
          setPref(pk, pv);
          API.savePrefs(S.prefs);
          applyPrefs();
          /* 图形兼容：只有用户真的在菜单里选了才推给原生 ——
             这里会立刻 setLayerType 并弹 toast 提示怎么恢复，
             跟在 applyPrefs 里做（每次改设置都触发）完全不是一回事 */
          if (pk === 'hwAccel') applyHwAccel();
          /* 首页海报推荐换了要立刻重排首页（豆瓣热播 / 站点推荐谁在前） */
          if (pk === 'homePoster') refreshHomeRows();
          /* 特效档切了要重铺放映厅背景：兼容模式给取色色晕，其它档给剧照缩图 */
          if (pk === 'fx') refreshHall();
          /* 图片缓存一关原生会立刻清目录，面板上的数字得跟着变 */
          if (pk === 'imgCache') loadCacheInfo(false);
          /* 音乐这几项要立刻生效，不能等下次进音乐页 */
          if (pk === 'musicMode') {
            S.music.mode = (pv === 'dav') ? 'dav' : 'online';
            if (S.music.mode === 'dav' && davReady()
                && !S.musicDav.loading && !S.musicDav.entries.length) {
              loadDav('music', S.prefs.davMusic || '', true);
            }
            if (S.route === 'music') refreshMusicScreen('.mz-search');
          }
          if (pk === 'musicSrc') {
            /* 这一行管的是「去哪儿要直链」，不是「去哪儿搜」——
               搜索固定网易云（洛雪脚本不提供搜索）。
               不把 pv 写回 musicSrc，否则下次启动会拿 kw/kg 去搜，必然 404。 */
            if (PM().setPlaySrc) PM().setPlaySrc(pv);
            S.prefs.musicPlaySrc = pv;
            S.prefs.musicSrc = 'netease';
            S.music.source = 'netease';
            S.music.urlCache = {};
            API.savePrefs(S.prefs);
            if (S.route === 'music') refreshMusicScreen();
          }
          if (pk === 'musicBit') S.music.urlCache = {};
          /* 只改这一行右边的值文字，不整块重画 —— 重画会把焦点和滚动位置都打乱 */
          if (pm && pm.anchor && document.contains(pm.anchor)) {
            var cell = pm.anchor.querySelector('.srow-v');
            if (cell) cell.textContent = rowValueText(pk);
          }
          closeSetMenu(true);
          break;
        }

        /* 多选菜单（弹幕源）：切换勾选但不关菜单，可以连着勾几个 */
        case 'set-toggle': {
          var tk = target.getAttribute('data-key');
          var tv = target.getAttribute('data-value');
          var tmap = S.prefs[tk] || {};
          tmap[tv] = !tmap[tv];
          S.prefs[tk] = tmap;
          API.savePrefs(S.prefs);
          var tanchor = S.setMenu && S.setMenu.anchor;
          openSetMenu(tk, tanchor, tv);
          if (tanchor && document.contains(tanchor)) {
            var tcell = tanchor.querySelector('.srow-v');
            if (tcell) tcell.textContent = rowValueText(tk);
          }
          break;
        }

        case 'danmaku-src-reset': {
          S.prefs.danmakuSrc = { dmku: false, danmuicu: false, lyz: false, uxi: false };
          S.prefs.danmakuApi = '';
          API.savePrefs(S.prefs);
          var ranchor = S.setMenu && S.setMenu.anchor;
          if (ranchor) openSetMenu('danmakuSrc', ranchor);
          toast('已恢复内置默认');
          break;
        }

        /* ---------------- 继续观看 ---------------- */
        case 'resume-play':
          playUrlItem({
            id: 'resume',
            title: target.getAttribute('data-title') || '继续观看',
            url: target.getAttribute('data-url') || '',
            poster: target.getAttribute('data-poster') || '',
            resume: parseInt(target.getAttribute('data-pos'), 10) || 0,
            epName: target.getAttribute('data-ep') || '',
            from: target.getAttribute('data-from') || ''
          });
          break;

        /* ---------------- 缓存管理 ---------------- */
        case 'open-cache':
          loadCacheInfo(true);
          openOverlay('cache');
          break;

        case 'cache-clear': {
          var kind = target.getAttribute('data-kind') || 'all';
          var NC = window.PossiNative;
          if (NC && NC.clearCache) {
            try { NC.clearCache(kind); } catch (e) { /* 预览环境没有原生桥 */ }
          }
          if (kind === 'all' || kind === 'img') clearHomeCache();
          toast('已清理');
          setTimeout(function () { loadCacheInfo(false); }, 500);
          break;
        }

        /* ---------------- 法务文档（设置内二级页） ---------------- */
        case 'open-doc':
          S.docBackKey = target.getAttribute('data-key') || '';
          S.settingsDoc = target.getAttribute('data-doc') || 'privacy';
          refreshSettingsMain();
          Focus.focus(document.querySelector('#settings-main .doc-body'), { scroll: false });
          break;

        case 'doc-back':
          S.settingsDoc = '';
          S.settingsFocus = S.docBackKey || '';
          S.docBackKey = '';
          refreshSettingsMain();
          break;

        /* ---------------- 反馈 / 引导 / WebDAV 测试 ---------------- */
        case 'open-feedback':
          /* 诊断信息里要带缓存占用，先把数字拉回来再开面板 */
          if (!S.cache) loadCacheInfo(false);
          openOverlay('feedback');
          break;

        case 'copy-feedback':
          API.copyText(feedbackText()).then(function () {
            toast('诊断信息已复制');
          });
          break;

        case 'open-guide':
          S.guideStep = 0;
          openOverlay('guide');
          break;

        /* ---------------- 应用更新 ---------------- */
        case 'check-update':
          if (S.update.downloading) {
            if (S.overlay !== 'update') openOverlay('update');
            break;
          }
          S.update.error = '';
          S.update.state = 'checking';
          if (S.overlay === 'update') renderOverlay();
          else openOverlay('update');
          checkUpdate(false);
          break;

        case 'update-recheck':
          checkUpdate(false);
          break;

        case 'update-start':
          updateStart();
          break;

        case 'update-cancel':
          updateCancel();
          break;

        case 'update-install':
          updateInstall();
          break;

        case 'guide-next':
          if (S.guideStep < 2) { S.guideStep++; renderOverlay(); }
          else finishGuide();
          break;

        case 'guide-prev':
          if (S.guideStep > 0) { S.guideStep--; renderOverlay(); }
          break;

        case 'guide-done':
          finishGuide();
          break;

        case 'dav-test':
          runDavTest();
          break;

        case 'search-hist-clear':
          try { localStorage.removeItem(SEARCH_HIST_KEY); } catch (e) { }
          toast('已清空搜索历史');
          break;

        case 'p2p-refresh': {
          var PN = window.PossiNative;
          if (!PN || !PN.p2pStatus) { toast('当前环境没有 P2P 引擎'); break; }
          try {
            if (S.prefs.p2pOn && PN.setP2P) PN.setP2P(true);
            var info = JSON.parse(PN.p2pStatus() || '{}');
            S.p2p.info = info;
            toast(info.running ? ('P2P 引擎运行中 · 127.0.0.1:' + info.port) :
              ('P2P 引擎未运行' + (info.error ? '：' + info.error : '')));
            refreshSettingsMain();
          } catch (e) {
            toast('P2P 状态读取失败');
          }
          break;
        }

        case 'noop':
          break;

        case 'toggle-pref':
          var key = target.getAttribute('data-key');
          S.prefs[key] = !S.prefs[key];
          API.savePrefs(S.prefs);
          /* 图片缓存 / 开机自启原生侧也要知道（同 setPref 的同步逻辑），
             不然开关切换后 SharedPreferences 还是旧值 */
          if (key === 'imgCache' || key === 'bootStart') {
            var N = window.PossiNative;
            try {
              if (key === 'imgCache' && N && N.setImgCache) N.setImgCache(S.prefs.imgCache !== false);
              if (key === 'bootStart' && N && N.setBootStart) N.setBootStart(!!S.prefs.bootStart);
            } catch (e) { /* 无原生桥时忽略 */ }
          }
          if (key === 'videoCache' || key === 'p2pOn') syncNativeTuning([key]);
          var sw = target.querySelector('.switch');
          if (sw) sw.classList.toggle('is-on', !!S.prefs[key]);
          applyPrefs();
          /* 海报墙翻转：顶栏导航要重画（去掉 / 恢复「首页」），首页内容也要重建 */
          if (key === 'homeWall') rebuildHomeWall();
          break;

        case 'seg-pref':
          var pKey = target.getAttribute('data-key');
          S.prefs[pKey] = target.getAttribute('data-value');
          API.savePrefs(S.prefs);
          var seg = target.closest('.seg');
          if (seg) {
            Array.prototype.forEach.call(seg.querySelectorAll('.seg-item'), function (s) {
              s.classList.toggle('is-current', s === target);
            });
          }
          applyPrefs();
          /* 首页海报推荐换了要立刻重排首页（豆瓣热播 / 站点推荐谁在前） */
          if (pKey === 'homePoster') refreshHomeRows();
          break;

        case 'open-config':
          openConfig(target.getAttribute('data-key'));
          break;

        case 'repo-switch':
          switchRepo(target.getAttribute('data-id'));
          break;

        case 'repo-remove':
          var rpId = target.getAttribute('data-id');
          var rpName = '';
          repoList().forEach(function (r) { if (r.id === rpId) rpName = r.name; });
          removeRepo(rpId);
          toast('已删除「' + (rpName || '源仓库') + '」');
          break;

        case 'repo-rename':
          var rpId2 = target.getAttribute('data-id');
          var rpCur = '';
          repoList().forEach(function (r) { if (r.id === rpId2) rpCur = r.name; });
          S.prompt = {
            key: 'repo-name', label: '源仓库名称', value: rpCur,
            placeholder: '给这个源仓库起个名字', repoId: rpId2
          };
          openOverlay('prompt');
          break;

        case 'repo-add':
          openConfig('tvbox');
          break;

        case 'repo-qr':
        case 'repo-qr-retry':
          openQr();
          break;

        case 'prompt-save':
          savePrompt();
          break;

        case 'prompt-cancel':
          closeOverlay();
          break;

        case 'copy':
          var text = target.getAttribute('data-copy') || '';
          if (!text) { toast('暂无可复制内容'); break; }
          API.copyText(text).then(function () { toast('已复制：' + text); });
          break;

        case 'seek':
          var seekEl = target;
          var rect = seekEl.getBoundingClientRect();
          if (e.clientX) {
            var frac = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width));
            if (S.player.video && isFinite(S.player.video.duration)) {
              S.player.video.currentTime = frac * S.player.video.duration;
            } else {
              S.player.progress = frac;
            }
            renderSeek();
          }
          break;

        case 'toggle-play':
          togglePlay();
          break;

        /* 全屏歌词页：遥控中键 = 暂停 / 继续播放。
           唱片停转 + 唱臂抬起的动效由 paintMusicBar / paintLyricTick 跟着
           m.playing 自动同步，这里只需要拨一下播放器状态。 */
        case 'lyric-toggle':
          musicToggle();
          if (S.overlay === 'lyric') lyricRestShow();
          break;

        case 'toast':
          toast(target.getAttribute('data-msg') || '');
          break;

        default:
          break;
      }
    });
  }

  /* ============================ 路由 ============================ */

  /* 启动页（设置 → 高级 → 启动页）：只决定冷启动 / 开机自启的落点。
     故意走「顶栏导航被点一下」的同一条路径 —— 放映厅要刷分类、云盘要拉目录，
     这些副作用都在那条路径里，自己再实现一遍必然漏一半。 */
  function applyStartPage() {
    var v = S.prefs.startPage || '首页';
    var route = v === '放映厅' ? 'hall' : (v === '云盘' ? 'drive' : 'home');
    /* 关了海报墙就不能落首页：即便启动页还写着「首页」，也直接进放映厅 */
    if (route === 'home' && !homeWallOn()) route = 'hall';
    if (route === 'home') return;
    var btn = document.querySelector('.nav-item[data-route="' + route + '"]');
    if (btn) btn.click();
    else go(route);
    /* go() 只管显隐，不搬焦点；不补这一下，焦点还留在首页的海报上，
       遥控器一按等于在看不见的页面上乱走 */
    setTimeout(function () {
      var sc = document.getElementById('screen-' + route);
      if (!sc || !sc.classList.contains('is-active')) return;
      var first = sc.querySelector('[data-focusable]');
      if (first) Focus.focus(first, { scroll: false });
    }, 80);
  }

  function go(route) {
    /* 海报墙关闭后首页不存在：返回键 / 启动页 / 直达参数里想去首页的，统一改落放映厅 */
    if (route === 'home' && !homeWallOn()) route = 'hall';
    var prevRoute = S.route;
    S.route = route;
    /* 当前屏写到 body 上：theme.css 用它决定「首页底部 7% 收边」这类
       只属于某一页的装饰层要不要出现（CSS 没法自己判断哪个 screen 在显示） */
    document.body.setAttribute('data-route', route);
    var screens = el.screens.querySelectorAll('.screen');
    Array.prototype.forEach.call(screens, function (s) {
      s.classList.toggle('is-active', s.id === 'screen-' + route);
    });
    /* 切屏只改 class，MutationObserver 监听不到；#screens 的滚动总高变了，
       通知 Focus 把各滚动容器的上限缓存作废 */
    if (Focus.invalidateScroll) Focus.invalidateScroll();
    /* 低档色晕只属于首页：切走时清掉 #stage 内联背景，回首页再铺回来 */
    if (fxLevel() === 'low') paintStageWall(stageWallCols);
    /* 首页海报行「先一后几」：离开时把第一行以外的行摘掉（display:none 下不产生
       排版），回来时再逐帧挂 —— 否则回到首页那一下要把 78 张卡一次排完（真机 ~350ms）。
       详见 refreshHomeRows 上面的注释。 */
    if (prevRoute === 'home' && route !== 'home') homeRowsTrim();
    else if (route === 'home' && prevRoute !== 'home') homeFillStart();
    if (prevRoute === 'hall' && route !== 'hall') hallRowsTrim();
    var navs = document.querySelectorAll('.nav-item');
    Array.prototype.forEach.call(navs, function (n) {
      n.classList.toggle('is-current', n.getAttribute('data-route') === route);
    });
    if (el.screens) el.screens.scrollTop = 0;
    window.scrollTo(0, 0);
    updateMeter();
    if (route === 'drive' && davReady() && !S.dav.loading && !S.dav.entries.length) {
      loadDav('video', S.dav.path || '', true);
    }
    if (route === 'drive') paintDriveWall();
    if (route === 'music') paintMusicWall();
    if (route === 'music' && S.music.mode === 'dav' && davReady()
        && !S.musicDav.loading && !S.musicDav.entries.length) {
      loadDav('music', S.prefs.davMusic || '', true);
    }
    /* 音乐页：进来就把焦点放在搜索框（有歌单就放在第一首）上。
       以前不指定的话焦点会落在顶栏，遥控一按直接弹出 TVBox 配置，很莫名其妙。 */
    if (route === 'music') {
      /* 上一轮可能是「抽屉开着就被返回键带走」的，别把 has-menu 带进来 */
      S.music.menu = null;
      Focus.refresh(S.music.list.length ? '.mz-song' : '.mz-search');
      /* 音源是启动后台载的，载完时用户可能不在音乐页 —— 进来时补刷一次 chip */
      refreshLxChip();
    }
    /* 直播页：第一次进来（或者上次解析失败）就解析一份直播源 */
    if (route === 'live' && !S.live.loading && !S.live.channels.length) {
      loadLiveScreen('');
    }
    /* 放映厅的聚合墙靠豆瓣热搜撑起来：开机那次没拉到（冷启动网络抖）就在这里补一次 */
    if (route === 'hall') {
      if (!S.douban.loaded && !S.douban.loading) loadDouban(true);
      /* 首页渲染 hallHTML 时豆瓣还没回来，进这一页要按最新数据重画一遍 */
      refreshHall();
    }

    /* 切页之后焦点必须落在新页面上。
       旧页 display:none 后元素仍然挂着 .is-focused、rect 变成 0×0，
       方向键的第一下会被拿去「自救」重新找目标 —— 用户看到的是
       「按返回回到首页了，再按一下却没动静」，实际那一下用去恢复了。
       顶上这条兜底只在新页面里找，不会把焦点扔回顶栏。 */
    var pageScr = document.getElementById('screen-' + route);
    var cur0 = Focus.current();
    /* 先判「焦点是不是本来就在这一页里」——句柄不可见时 rect 宽高为 0。
       以前不管什么情况都先量一次 rect，而切页正是刚做完一遍大排版，
       这一读就等于把整页再强制排一次。焦点在别的页时答案必定是「换」，
       不量也知道，于是这次强制布局整个省掉；只有焦点已经在本页里
       （重复进同一页、或浮层关掉回来）才需要量一下确认它没被藏起来。 */
    var lost = !cur0 || !pageScr || !pageScr.contains(cur0) ||
      cur0.getBoundingClientRect().width < 3;
    if (pageScr && lost) {
      var land = pageScr.querySelector('[data-focusable]');
      if (land) Focus.focus(land, { scroll: false });
    }
  }

  /**
   * 16:9 帧锁定：滚动只能发生在这个 16:9 框内部的页面容器里，
   * #stage / .app / 文档 一旦被谁滚动就立刻归位（这是设置页、搜索页偏向右下的根因）。
   */
  function guardFrame() {
    var stage = document.getElementById('stage');
    var appEl = document.getElementById('app');
    function reset() {
      if (window.pageXOffset || window.pageYOffset) window.scrollTo(0, 0);
      if (stage && (stage.scrollLeft || stage.scrollTop)) { stage.scrollLeft = 0; stage.scrollTop = 0; }
      if (appEl && (appEl.scrollLeft || appEl.scrollTop)) { appEl.scrollLeft = 0; appEl.scrollTop = 0; }
    }
    document.addEventListener('scroll', function (e) {
      var t = e.target;
      if (t === document || t === document.documentElement || t === document.body) { reset(); return; }
      if (t === stage || t === appEl) { reset(); return; }
      /* 页面容器只允许纵向滚动，横向一律归零，避免整页被推进右侧 */
      if (el.screens && t === el.screens && el.screens.scrollLeft) el.screens.scrollLeft = 0;
    }, true);
    window.addEventListener('resize', reset, false);
    window.addEventListener('orientationchange', reset, false);
    reset();
  }

  /* ============================ 滚动进度 ============================ */

  /* 2026-10-29：scrollHeight/clientHeight 是布局依赖属性，每帧读一次就
     每帧强制一次全量布局（真机实测多花 ~7ms/帧）。滚动条 max 值几乎不变，
     缓存起来、每 1s 或 resize 时才重算。 */
  var meterMax = 0, meterMaxAt = 0;
  /* 底部进度条已被 base.css 的 `.page-meter { display:none }` 下线。
     它下面的 scrollHeight / scrollTop 都是布局依赖属性：每切一次页、每滚一帧
     读一次就等于强制一次全量布局（切页那次同步耗时里差不多一半是这个）。
     这里懒探一次可见性，不可见就整段不执行；想恢复进度条删掉那条 display:none 即可。 */
  var meterOn = null;
  function meterEnabled() {
    if (meterOn === null) meterOn = !!(el.meter && el.meter.offsetWidth > 0);
    return meterOn;
  }
  function updateMeter() {
    if (!meterEnabled() || !el.fill || !el.screens) return;
    var sc = el.screens;
    var now = Date.now();
    if (!meterMax || now - meterMaxAt > 1000) {
      meterMax = sc.scrollHeight - sc.clientHeight;
      meterMaxAt = now;
    }
    var top = sc.scrollTop || 0;
    var p = meterMax > 12 ? top / meterMax : 0;
    el.fill.style.width = (6 + p * 94) + '%';
    el.meter.classList.toggle('is-hidden', meterMax <= 12 || !!S.overlay);
  }

  function bindScroll() {
    var ticking = false;
    var sc = el.screens || window;
    /* 进度条不可见时（meterEnabled() 为 false）就别在每个滚动帧里折腾它 */
    var meterOff = !meterEnabled();
    sc.addEventListener('scroll', function () {
      if (ticking) return;
      ticking = true;
      (window.requestAnimationFrame || function (fn) { setTimeout(fn, 40); })(function () {
        ticking = false;
        if (!meterOff) updateMeter();
        /* 滚到哪里补到哪里：每 200ms 最多扫一次，够跟手又不至于每帧都遍历卡片。
           只扫当前这一屏：以前传 #screens，会把 5 个 screen 里所有 hidden 卡片
           （ret 0×0）一起 querySelectorAll + 逐张 getBoundingClientRect，
           而 hidden 屏的卡永远不会变 near，每次滚动都白扫一遍。 */
        var now = Date.now();
        if (now - lazyLast > 200) {
          lazyLast = now;
          var actScr = document.querySelector('#screens .screen.is-active');
          lazyScan(actScr || el.screens);
        }
      });
    }, { passive: true });
    window.addEventListener('resize', function () { meterMax = 0; if (!meterOff) updateMeter(); });
    /* scroll stopped: prewarm next row poster decode; any key press cancels it */
    sc.addEventListener('scroll', warmNextSoon, { passive: true });
    document.addEventListener('keydown', function () {
      clearTimeout(warmTimer);
      warmSeq++;
    }, true);
  }

  /* ============================ 开屏 ============================ */

  /* 开屏结束 / 无开屏时：聚焦首页播放按钮 */
  function focusHome() {
    Focus.setScope(document.body);
    var playBtn = document.querySelector('#screen-home .btn-play');
    /* 海报墙关闭：首页没有播放按钮，落点改到放映厅（开机直接聚焦放映厅） */
    if (!playBtn && !homeWallOn()) playBtn = document.querySelector('#screen-hall [data-focusable]');
    Focus.focus(playBtn || Focus.all()[0], { scroll: false });
    pageFocus = document.querySelector('#screen-home .btn-play') || playBtn;
  }

  /* 通知原生层撤掉启动图（冷启动时盖在 WebView 上面那张 Logo），
     WebView 已经画出开屏页了，两边都是黑底 + Logo，撤掉是无缝的 */
  function nativeSplashDone() {
    try {
      var N = window.PossiNative;
      if (N && typeof N.splashDone === 'function') N.splashDone();
    } catch (err) { /* 老版本宿主没有这个方法，忽略 */ }
  }

  /* 等「内部组件全部就绪」再淡出开屏：
     字体 / Logo 解码 / 源仓库配置 / 站点首页数据 / 豆瓣热播，五样齐了才进主页。
     另外留一个 9s 兜底，网络彻底不通时也不能永远卡在开屏页。 */
  function startBoot(done, jobs) {
    var boot = document.getElementById('boot');
    var status = document.getElementById('boot-status');
    var skip = /[?&](nosplash=1|open=|keys=|qa=|route=|play=)/.test(window.location.search);

    if (!boot || skip) {
      if (boot && boot.parentNode) boot.parentNode.removeChild(boot);
      document.body.classList.remove('is-booting');
      done();
      return;
    }

    var MIN_MS = 1200;     // 最短展示，避免一闪而过
    /* 兜底：任何组件卡住都不能超过这个时间。
       2026-10-29 从 9s 放宽到 40s —— 开屏现在要等的东西变多了
       （源仓库 + 站点首页 + 豆瓣热播 + 音乐源），9 秒经常在音乐源还没回来时就放行，
       用户看到的是「刚进来音乐页是空的、过一会儿才刷出来」。 */
    var HARD_MS = 40000;
    var bootParam = /[?&]boot=(\d+)/.exec(window.location.search);
    if (bootParam) {
      /* 调试：?boot=6000 延长开屏，方便真机截图 / 录屏 */
      MIN_MS = Math.max(1000, Math.min(12000, parseInt(bootParam[1], 10) || 0));
      HARD_MS = MIN_MS + 4000;
    }
    var t0 = Date.now();
    var pending = { font: 1, logo: 1 };
    (jobs || []).forEach(function (j) { if (j && j.promise) pending[j.key] = 1; });
    var finished = false;
    var statusTimer = null;

    function setStatus(text) {
      if (status && text && status.textContent !== text) status.textContent = text;
    }

    function release() {
      if (finished) return;
      finished = true;
      if (statusTimer) { clearInterval(statusTimer); statusTimer = null; }
      done();
      boot.classList.add('is-leaving');
      document.body.classList.remove('is-booting');
      setTimeout(function () {
        if (boot.parentNode) boot.parentNode.removeChild(boot);
      }, 720);
    }

    function waiting() {
      var n = 0;
      for (var k in pending) { if (pending[k]) n++; }
      return n;
    }

    function tryFinish() {
      if (finished) return;
      if (waiting() > 0) return;
      var now = Date.now() - t0;
      if (now < MIN_MS) { setTimeout(tryFinish, MIN_MS - now); return; }
      release();
    }

    function mark(key) {
      if (!pending[key]) return;
      delete pending[key];
      tryFinish();
    }

    /* 字体就绪（WebView 上可能没有 FontFaceSet，直接放行） */
    if (document.fonts && document.fonts.ready && document.fonts.ready.then) {
      document.fonts.ready.then(function () { mark('font'); },
        function () { mark('font'); });
    } else {
      mark('font');
    }

    /* Logo 解码完成，避免淡出时闪白 */
    var logo = document.getElementById('boot-logo');
    if (logo && !logo.complete) {
      logo.addEventListener('load', function () { mark('logo'); });
      logo.addEventListener('error', function () { mark('logo'); });
    } else {
      mark('logo');
    }

    /* 各路数据组件：成功失败都算就绪，只有「还没回来」才等。
       每个 job 带独立超时 —— 音乐源是串行初始化（单源最多 6 秒），几个源叠起来
       可能到二十几秒，但不能让它把整个开屏拖死（总兜底 40s 还要留余量）。
       字体 / Logo 也加保险：Chrome 62 上 document.fonts.ready 偶尔不 resolve。 */
    var JOB_TIMEOUT = { font: 5000, logo: 5000, source: 25000, douban: 20000, music: 35000, assets: 12000 };
    (jobs || []).forEach(function (j) {
      if (!j || !j.promise) return;
      var key = j.key;
      var to = setTimeout(function () { mark(key); }, JOB_TIMEOUT[key] || 20000);
      j.promise.then(function () { clearTimeout(to); mark(key); },
                     function () { clearTimeout(to); mark(key); });
    });
    setTimeout(function () { mark('font'); }, JOB_TIMEOUT.font);
    setTimeout(function () { mark('logo'); }, JOB_TIMEOUT.logo);

    /* 状态文案跟着「还在等谁」走，而不是按固定秒数猜。
       以前是 0.7s 显示「连接源仓库」、1.6s 显示「准备首页」，跟真实进度无关 ——
       网络慢的时候那句提示就那么挂着，用户根本不知道卡在哪一步。 */
    var STAGE_TEXT = {
      source: '正在连接源仓库…',
      douban: '正在加载首页数据…',
      music: '正在加载音乐源…'
    };
    var STAGE_ORDER = ['source', 'douban', 'music'];
    function refreshStatus() {
      if (finished) return;
      var stage = null;
      for (var i = 0; i < STAGE_ORDER.length; i++) {
        if (pending[STAGE_ORDER[i]]) { stage = STAGE_ORDER[i]; break; }
      }
      setStatus(stage ? STAGE_TEXT[stage] : '正在准备界面…');
    }
    setStatus('正在加载组件…');
    statusTimer = setInterval(refreshStatus, 350);
    setTimeout(refreshStatus, 600);

    /* 兜底 */
    setTimeout(function () {
      if (finished) return;
      pending = {};
      release();
    }, HARD_MS);

    tryFinish();
  }

  /* ============================ 启动 ============================ */

  function init() {
    document.body.classList.add('is-ready');
    /* 多仓迁移要在任何读 S.prefs.tvbox 的地方之前跑完 */
    migrateRepos();
    /* WebView 画出第一帧（开屏页）之后就撤掉原生启动图：
       原生那张是黑底 + 居中 Logo，和开屏页是同一套视觉，撤掉是无缝的。
       用两次 rAF 确保这一帧真的合成过了，否则会闪一下白/黑。 */
    /* WebView 画出第一帧（开屏页）之后就撤掉原生启动图：
       原生那层和开屏页现在是同一套元素（同 Logo / 同字标 / 同加载环 / 同尺寸），
       撤掉是无缝的。用两次 rAF 确保这一帧真的合成过了，否则会闪一下白/黑。
       调试：?splashhold=5000 让原生图多停几秒，方便截图核对两层是否对齐。 */
    var holdParam = /[?&]splashhold=(\d+)/.exec(window.location.search);
    if (holdParam) {
      setTimeout(nativeSplashDone, Math.min(15000, parseInt(holdParam[1], 10) || 0));
    } else {
      requestAnimationFrame(function () {
        requestAnimationFrame(nativeSplashDone);
      });
    }
    el.topbar.innerHTML = topbarHTML();
    el.screens.innerHTML =
      '<section class="screen home' + (homeWallOn() ? ' is-active' : '') + '" id="screen-home">' + homeHTML() + '</section>' +
      '<section class="screen live" id="screen-live">' + liveHTML() + '</section>' +
      /* 首页可见时放映厅先留空壳：开机少排 60 张隐藏卡，第一次进放映厅
         再按 HALL_CHUNK=24 分块铺，避免切过去那一下一次排完整面墙 */
      '<section class="screen hall' + (homeWallOn() ? '' : ' is-active') + '" id="screen-hall">' + (homeWallOn() ? hallHTML(true) : hallHTML()) + '</section>' +
      '<section class="screen drive" id="screen-drive">' + driveHTML() + '</section>' +
      '<section class="screen music" id="screen-music">' + musicHTML() + '</section>';

    /* 开机时 hallHTML() 已经把整面墙按当时数据画出来了：把签名记下来，
       第一次进放映厅数据没变就直接复用，不再白重建一次 80 张卡
       （2026-12-19 真机实测 go('hall') 同步 132ms，大半耗在这份重复重建）。 */
    try { hallSig = hallSignatureOf(hallList()); } catch (e) {}

    /* 首屏磨砂墙立刻换成缩图版本，别让整块 blur(46px) 在开机阶段空转 */
    var firstWall = document.getElementById('home-wall');
    if (firstWall && heroWallKey) setWall(firstWall, heroWallKey);

    applyPrefs();
    wireRailNav();
    bindKeys();
    bindClicks();
    guardFrame();
    bindScroll();
    startClock();
    window.addEventListener('resize', function () { fitRoot(); ensureFit(); }, false);
    window.addEventListener('orientationchange', function () { fitRoot(); ensureFit(); }, false);
    /* 从内置播放器返回时 WebView 不会重载页面，但「继续观看」的进度已经变了
       （原生在 onStop 里写进 SharedPreferences），回到前台重排一次首页。 */
    document.addEventListener('visibilitychange', function () {
      if (document.hidden) return;
      if (S.route === 'home' && !S.stack.length) refreshHomeRows();
    }, false);
    restartHeroTimer();
    /* 内置精选海报也要参与比例自适应，避免海报墙比例跳变 */
    adaptPosterRatio(curatedItems());

    /* 音乐源：以前是「丢后台、2.5 秒后才开始载，绝对不能挡开屏」。
       用户现在的诉求反过来 —— 音乐源没就绪不要进操作界面，
       所以这里只起一次载入，真正的等待放在下面 jobs 的 music 项里。
       ensure() 是幂等的：重复调用拿到的是同一个 bootPromise，不会重复初始化。
       注意「星空源」这类混淆到死循环的源会锁主线程 —— 这个只能靠
       lx-manager 的 pending 标记和开屏 job 超时兜底，见那边的注释。 */
    var lmEarly = lxMgr();
    if (lmEarly) {
      lmEarly.ensure().then(function () {
        if (S.route === 'music') refreshMusicScreen();
      }).catch(function () { /* 载入失败不影响其他功能 */ });
    }

    Focus.setScope(document.body);

    var heroParam = /[?&]hero=(\d+)/.exec(window.location.search);
    if (heroParam) {
      var heroEl = document.querySelector('.hero');
      if (heroEl) heroEl.style.height = heroParam[1] + 'px';
    }

    /* 开屏期间把「源仓库配置 + 站点首页」都拉回来，组件齐了才进主页。
       失败也 resolve（返回 null），网络抖一下就卡在开屏页反而更糟。 */
    var jobs = [];
    var sourceJob = null;
    if (S.prefs.tvbox) {
      /* 失败先重试一次再放弃：极米/电视盒冷启动时网络栈常常还没就绪，
         第一次请求直接超时，一次判死会让首页空着进门 —— 用户要的是「源仓库连上再进」。 */
      function loadSourceRetry(n) {
        return ensureSource().catch(function () {
          if (n <= 0) return null;
          return new Promise(function (res) {
            setTimeout(function () { res(loadSourceRetry(n - 1)); }, 1600);
          });
        });
      }
      sourceJob = loadSourceRetry(1).then(function (cfg) {
        if (!cfg) return null;
        var site = activeSite();
        if (!site) return null;
        /* 站点首页不再卡着开屏等：
           以前开屏必须等 spider 首页回来，快的 2 秒、慢的 8~10 秒，
           遥控按下去半天没反应，看着就像「跑不动」。
           现在本地有上一份（loadSiteHome 里已同步铺好）就直接算就绪，
           真正的网络刷新丢后台，回来再替换；没缓存才老老实实等一次。 */
        if (S.source.homeLoading) {
          /* loadSource 里已经起了一次首页请求：有内容就算就绪，别重复发一遍 */
          return (S.source.homeItems || []).length ? S.source.homeItems : S.source.homePromise;
        }
        var cached = (S.source.homeApi === site.key && !!(S.source.homeItems || []).length) ||
          homeCacheRestore(site);
        if (!cached) return loadSiteHome(site, true);
        /* 刚看过（10 分钟内）的站点就别再拉一遍：省一次 spider 请求，
           也避免用户刚进首页、海报行就被刷新替换掉导致光标跳回播放按钮 */
        if (Date.now() - (S.source.homeCachedAt || 0) > 10 * 60 * 1000) {
          loadSiteHome(site, true, true);
        }
        return S.source.homeItems;
      }, function () { return null; });
      jobs.push({ key: 'source', promise: sourceJob });
    }

    /* 豆瓣热播（首页海报行的主内容）：一起等，回来就上屏 */
    var doubanJob = loadDouban(true);
    jobs.push({ key: 'douban', promise: doubanJob });

    /* 「加载类」资源（二维码 59KB + 拼音索引 262KB + 注音表）：index.html 里
       开屏一出现就开始下，这里把整条加载链纳入开屏等待 —— 进门时它们已经解析完，
       搜索框打首字母 / 扫码弹层不用再临时补载。失败也会 resolve，不会卡开屏。 */
    if (window.__possiAssetsReady) jobs.push({ key: 'assets', promise: window.__possiAssetsReady });

    /* 海报预热：放映厅的内容要等源仓库 / 豆瓣回来才知道是什么，
       所以等这两路齐了再抓前两屏那二十来张，趁开屏把它们塞进磁盘缓存。
       注意它不占开屏的等待位（不 push 成 job）：开屏本身就要 8 秒上下，
       预热这 1~2 秒基本都在这段时间里并行跑完 —— 进门时缓存已经在了；
       万一开屏结束得更早，剩下的几张仍旧由滚动时的懒加载补，体验和以前一样。
       内部封顶 4 秒（见 prewarmPosters），慢网络也不会无限拖下去。 */
    var warmDeps = [doubanJob];
    if (sourceJob) warmDeps.push(sourceJob);
    Promise.all(warmDeps).then(prewarmPosters, prewarmPosters);

    /* 音乐源：用户明确要求「音乐源加载成功后再进操作界面」，所以纳入开屏等待。
       串行初始化会比较久（单源最多 6 秒），但这是明确要的等待；
       超时保护在 startBoot 的 JOB_TIMEOUT.music（35s）。 */
    if (lmEarly) jobs.push({ key: 'music', promise: lmEarly.ensure() });

    /* 日出日落模式：每 5 分钟按系统时间重新判断一次明暗 */
    setInterval(function () {
      if ((S.prefs.theme || '') === '跟随日出日落') applyTheme();
    }, 5 * 60 * 1000);

    startBoot(function () {
      S.booting = false;
      focusHome();
      afterReady();
      updateMeter();
    }, jobs);
  }

  /* 开屏结束（或跳过开屏）后的调试 / 直达参数 */
  function afterReady() {
    /* 图片缓存 / 开机自启的真值在原生 SharedPreferences 里
       （开机自启要在 Activity 起来之前就能读到，所以只能存原生那份）。
       启动时拉一次覆盖本地副本，避免两边说法不一致。 */
    syncNativePrefs();

    /* 调试：?tvbox=<urlencoded 配置地址> 临时覆盖源仓库并立即载入 */
    var tvboxParam = /[?&]tvbox=([^&]+)/.exec(window.location.search);
    if (tvboxParam) {
      var tvboxUrl = '';
      try { tvboxUrl = decodeURIComponent(tvboxParam[1]); } catch (e) { tvboxUrl = tvboxParam[1]; }
      if (tvboxUrl) {
        S.prefs.tvbox = tvboxUrl;
        API.savePrefs(S.prefs);
        S.source.config = null;
        loadSource(true, true).catch(function () {});
      }
    }

    /* ?open=settings|search|player|config 直接打开弹层；?qa=settings 等价（单参数，方便 adb 调试） */
    var openParam = /[?&](?:open|qa)=([a-z]+)/.exec(window.location.search);
    console.log('[Possi] afterReady open=' + (openParam ? openParam[1] : '-'));
    if (openParam) {
      var name = openParam[1];
      try {
        if (name === 'settings') openOverlay('settings');
        else if (name === 'search') openSearch();
        else if (name === 'player') openPlayer(D.hero.id);
        else if (name === 'config') openConfig('api');
        else if (name === 'sources') openSources('sites');
        else if (name === 'lives' || name === 'channels') openSources('lives');
        else if (name === 'cache') { loadCacheInfo(true); openOverlay('cache'); }
        else if (name === 'feedback') openOverlay('feedback');
        else if (name === 'guide') { S.guideStep = 0; openOverlay('guide'); }
        else if (name === 'drive' || name === 'music' || name === 'hall') go(name);
      } catch (err) {
        console.log('[Possi] open failed: ' + (err && err.message ? err.message : err));
      }
    }
    /* ?route=hall|drive|music 直达页面 */
    var routeParam = /[?&]route=([a-z]+)/.exec(window.location.search);
    if (routeParam) go(routeParam[1]);
    /* 启动页（设置 → 高级 → 启动页）：调试参数优先，没带参数才按偏好落页 */
    else if (!openParam) applyStartPage();

    /* 调试：?search=片名 直接带关键词搜一次（不用遥控敲键盘） */
    var searchParam = /[?&]search=([^&]+)/.exec(window.location.search);
    if (searchParam) {
      var kw = '';
      try { kw = decodeURIComponent(searchParam[1]); } catch (e) { kw = searchParam[1]; }
      if (kw) {
        openSearch();
        S.search.query = kw;
        updateSearchQuery();
        runSearch({ focusFirst: false });
      }
    }

    /* 调试：?play=<urlencoded 播放地址> 直接交给 Media3 内置播放器 */
    var playParam = /[?&]play=([^&]+)/.exec(window.location.search);
    if (playParam) {
      var playUrl = '';
      try { playUrl = decodeURIComponent(playParam[1]); } catch (e) { playUrl = playParam[1]; }
      /* 可选 &pt=<片名>：截图时想要一个像样的标题，而不是「调试播放」 */
      var ptParam = /[?&]pt=([^&]+)/.exec(window.location.search);
      var playTitle = '调试播放';
      if (ptParam) {
        try { playTitle = decodeURIComponent(ptParam[1]); } catch (e2) { playTitle = ptParam[1]; }
      }
      /* 可选 &eps=N：造 N 条假集数，用来验证播放器的「选集 / 下一集」面板
         （真机上的蜘蛛源不方便每次重跑，调试参数一步到位） */
      var epsParam = /[?&]eps=(\d+)/.exec(window.location.search);
      if (epsParam && playUrl) {
        var epN = parseInt(epsParam[1], 10) || 0;
        var fakeEps = [];
        for (var ei = 0; ei < epN; ei++) fakeEps.push({ name: '第 ' + (ei + 1) + ' 集', url: playUrl });
        S.detail.episodes = fakeEps;
        S.detail.lineIdx = 0;
        S.detail.lines = [{ from: '夸父智能', eps: fakeEps }];
        S.detail.item = {
          title: playTitle,
          desc: '范闲自澹州北上京都，一路杀机四伏，也一路逢凶化吉。',
          siteName: '玩偶哥哥'
        };
      }
      if (playUrl) playUrlItem({ id: 'debug', title: playTitle, url: playUrl, type: '视频' });
    }

    /* 调试：?mq=关键词 直接搜一次音乐；&mplay=0 自动播第一首；&mlyric=1 打开歌词页
       （遥控器打字太慢，真机截图靠这个参数一步到位） */
    var mqParam = /[?&]mq=([^&]+)/.exec(window.location.search);
    if (mqParam) {
      var mq = '';
      try { mq = decodeURIComponent(mqParam[1]); } catch (e) { mq = mqParam[1]; }
      if (S.route !== 'music') go('music');
      musicSearch(mq);
      var mplayParam = /[?&]mplay=(\d+)/.exec(window.location.search);
      var mlyricParam = /[?&]mlyric=1/.test(window.location.search);
      if (mplayParam || mlyricParam) {
        var tries = 0;
        var wait = setInterval(function () {
          tries++;
          if (S.music.list.length) {
            clearInterval(wait);
            if (mplayParam) musicPlay(Math.min(parseInt(mplayParam[1], 10) || 0, S.music.list.length - 1));
            if (mlyricParam) setTimeout(function () { openOverlay('lyric'); }, 2200);
          } else if (tries > 40) {
            clearInterval(wait);
          }
        }, 250);
      }
    }

    /* 调试：?dav=<urlencoded WebDAV 地址>&davuser=&davpass= 直接连接云盘目录 */
    var davParam = /[?&]dav=([^&]+)/.exec(window.location.search);
    if (davParam) {
      var davUrl = '';
      try { davUrl = decodeURIComponent(davParam[1]); } catch (e) { davUrl = davParam[1]; }
      var davUser = /[?&]davuser=([^&]*)/.exec(window.location.search);
      var davPass = /[?&]davpass=([^&]*)/.exec(window.location.search);
      if (davUrl) {
        S.prefs.davUrl = davUrl;
        if (davUser) { try { S.prefs.davUser = decodeURIComponent(davUser[1]); } catch (e) { } }
        if (davPass) { try { S.prefs.davPass = decodeURIComponent(davPass[1]); } catch (e) { } }
        API.savePrefs(S.prefs);
        if (S.route !== 'drive') go('drive');
        loadDav('video', '', true);
      }
    }

    /* 预览调试：?instant=1 关掉滚动缓动（无头 Edge 的虚拟时间里 rAF 不跑，
       不关的话截图永远是「焦点移了、页面没滚」）。只影响预览，真机无副作用。 */
    if (/[?&]instant=1/.test(window.location.search)) window.__possiInstantScroll = true;

    /* 预览调试：?keys=down,down,right 模拟遥控按键序列。
       首帧常常还没有任何焦点（首屏数据还在路上），早发的按键会被直接丢掉，
       所以先等页面上出现 .is-focused 再开始发，最多等 4 秒。 */
    var keysParam = /[?&]keys=([a-z,]+)/.exec(window.location.search);
    if (keysParam) {
      var seq = keysParam[1].split(',');
      var step = 0;
      var waitTries = 0;
      setTimeout(function press() {
        if (step >= seq.length) return;
        if (!document.querySelector('.is-focused') && waitTries++ < 20) {
          setTimeout(press, 200);
          return;
        }
        var map = {
          up: ['ArrowUp', 38], down: ['ArrowDown', 40],
          left: ['ArrowLeft', 37], right: ['ArrowRight', 39],
          enter: ['Enter', 13], escape: ['Escape', 27], back: ['Backspace', 8]
        };
        var token = seq[step++];
        var m = map[token];
        if (!m && /^[a-z0-9]$/.test(token)) {
          m = [token, token.toUpperCase().charCodeAt(0)];
        }
        if (m) {
          var ev = new KeyboardEvent('keydown', {
            key: m[0], keyCode: m[1], which: m[1], bubbles: true, cancelable: true
          });
          document.dispatchEvent(ev);
        }
        setTimeout(press, 200);
      }, 500);
    }

    /* 调试：?resume=demo 用假记录看「继续观看」行的版式。
       真机上是播放器 onStop 写进原生 SharedPreferences 的真实进度。 */
    if (/[?&]resume=demo/.test(window.location.search)) {
      window.__possiDemoResume = [
        { id: 'd1', title: '唐朝诡事录之长安', url: 'http://demo/1', pos: 1380000, dur: 2700000,
          poster: 'img/poster/tang.jpg' },
        { id: 'd2', title: '蜘蛛侠：纵横宇宙', url: 'http://demo/2', pos: 600000, dur: 8400000,
          poster: 'img/poster/spiderman.jpg' },
        { id: 'd3', title: '疯狂动物城', url: 'http://demo/3', pos: 5100000, dur: 6480000,
          poster: 'img/poster/zootopia.jpg' },
        /* 没有海报的记录：验证深色底兜底样式 */
        { id: 'd4', title: '未命名片源', url: 'http://demo/4', pos: 900000, dur: 3600000 }
      ];
      refreshHomeRows();
    }

    /* 首次使用自动弹一次引导。带 ?open= / ?keys= 的调试启动不弹，
       否则会抢走调试想要的焦点和截图。设置里「重新查看引导」随时能重开。 */
    if (!S.prefs.guideDone && !openParam && !keysParam && !/[?&]resume=demo/.test(window.location.search)) {
      setTimeout(function () {
        if (S.stack.length) return;   /* 用户已经点开别的东西了，别硬弹 */
        S.guideStep = 0;
        openOverlay('guide');
      }, 900);
    }

    /* 进主界面后趁空闲把「空态搜索浮层」预建+预栅格一份藏在 opacity:0 里：
       用户第一次按搜索时直接淡入，不再现场卡 200~400ms。有引导弹层时跳过，
       等关闭浮层时 finishDom 会再排一次。 */
    if (!openParam && !keysParam) { scheduleSearchWarm(900); scheduleHallPrewarm(2600); }

    /* 启动后静默检查一次 GitHub Release 更新：每天最多一次，
       发现新版本只弹一条 toast 提示，不主动弹层打断观看。
       带 ?keys= / ?open= / ?noautoupdate 的调试启动跳过。 */
    if (!openParam && !keysParam && !/[?&]noautoupdate=1/.test(window.location.search)) {
      setTimeout(function () {
        if (!S.prefs.guideDone) return;
        if (S.stack.length || S.overlay) return;
        var last = 0;
        try { last = Number(localStorage.getItem('possi.update.checkedAt') || 0) || 0; } catch (e) {}
        if (Date.now() - last < 24 * 3600 * 1000) return;
        try { localStorage.setItem('possi.update.checkedAt', String(Date.now())); } catch (e) {}
        checkUpdate(true);
      }, 5000);
    }

    /* 预览调试：?qa=1 显示当前焦点 / 滚动 / 弹层状态，便于截图核对。
       每 400ms 重画一次 —— 只看一次的话，异步重画把焦点弄丢的过程完全看不到。 */
    if (/[?&]qa=1/.test(window.location.search)) {
      var qaBox = null;
      var paintQa = function () {
        if (!qaBox) {
          qaBox = document.createElement('div');
          qaBox.style.cssText = 'position:fixed;left:50%;transform:translateX(-50%);top:6.5rem;' +
            'z-index:9999;background:rgba(0,0,0,.88);color:#7cf;padding:.5rem .8rem;' +
            'font:600 .75rem/1.6 ui-monospace,monospace;white-space:pre;border-radius:.6rem;' +
            'max-width:80vw;overflow:hidden;pointer-events:none';
          document.body.appendChild(qaBox);
        }
        var f = Focus.current();
        var fr = f ? f.getBoundingClientRect() : null;
        var dbg = Focus.debug('down').slice(0, 4).map(function (d) {
          return d.label.slice(0, 18) + ' s=' + d.score + ' r=' + d.rect.join(',');
        }).join('\n');
        qaBox.textContent = 'FOCUS: ' + (f
          ? f.tagName + '.' + (f.className || '') + ' act=' + (f.getAttribute('data-action') || '-') +
            ' key=' + (f.getAttribute('data-key') || '-') +
            ' inDoc=' + document.contains(f)
          : 'none') +
          '\nRECT: ' + (fr ? [fr.left, fr.top, fr.width, fr.height].map(Math.round).join(',') : '-') +
          '\nBS: ' + (f ? getComputedStyle(f).boxShadow : '-') +
          ' FX: ' + (document.body.getAttribute('data-fx') || '-') +
          '\nVP: ' + window.innerWidth + 'x' + window.innerHeight +
          ' doc=' + document.documentElement.clientWidth + 'x' + document.documentElement.clientHeight +
          ' dpr=' + (window.devicePixelRatio || 1) +
          ' rem=' + getComputedStyle(document.documentElement).fontSize +
          '\nSCROLL win=' + (window.pageYOffset | 0) +
          ' doc=' + (document.documentElement.scrollTop | 0) +
          ' body=' + (document.body.scrollTop | 0) +
          ' se=' + (document.scrollingElement ? document.scrollingElement.tagName : '-') +
          '\nSCREENS: ' + (function () {
            var el = document.getElementById('screens');
            if (!el) return '-';
            return 'top=' + (el.scrollTop | 0) +
              ' sh=' + el.scrollHeight + ' ch=' + el.clientHeight +
              ' oy=' + getComputedStyle(el).overflowY;
          })() +
          '\nOVERLAY: ' + S.overlay +
          '  POSTER: ' + (getComputedStyle(document.documentElement)
            .getPropertyValue('--poster-pad').replace(/^\s+|\s+$/g, '') || '-') +
          '\nSITE: ' + ((activeSite() && activeSite().name) || '-') +
          ' items=' + ((S.source.homeItems || []).length) +
          '\nDOWN: \n' + dbg;
      };
      setTimeout(function () {
        paintQa();
        setInterval(paintQa, 400);
      }, 2600);
    }
  }

  window.Possi = window.Polaris = {
    go: go,
    back: goBack,
    openSearch: openSearch,
    /* 直接带关键词搜一次（调试 / 深链用，避免遥控敲键盘） */
    search: function (q) {
      openSearch();
      S.search.query = String(q || '');
      updateSearchQuery();
      runSearch({ focusFirst: false });
    },
    openSettings: function () { openOverlay('settings'); },
    /* 音乐调试口：电视上开不了 DevTools，换源 / 歌词这些只能从这里验 */
    musicSearch: function (q) { musicSearch(q); },
    musicTab: function (k) { S.music.tab = k || 'song'; refreshMusicScreen(); return S.music.tab; },
    musicLyric: function () { if (S.music.cur < 0) return 'no-song'; openOverlay('lyric'); return 'ok'; },
    musicToggle: function () { musicToggle(); return S.music.playing; },
    musicState: function () {
      var m = S.music;
      return {
        mode: m.mode, tab: m.tab, q: m.q, n: m.list.length, queue: m.queue.length,
        cur: m.cur, playing: m.playing, t: Math.round(m.t), dur: Math.round(m.dur),
        tryIdx: m.tryIdx, alts: m.altSrcs.slice(), cover: !!m.cover,
        lines: m.lines.length, line: m.line, err: m.error
      };
    },
    /* 拼音检索调试口：电视上开不了 DevTools，只能从这里看「SHD」被翻译成了什么 */
    py: function (q, mode) {
      return window.PossiPY ? window.PossiPY.resolve(q, mode) : null;
    },
    pySize: function () { return window.PossiPY ? window.PossiPY.size() : 0; },
    pyStats: function () { return window.PossiPY ? window.PossiPY.stats() : null; },
    pyLearn: function (name, kind) {
      return window.PossiPY ? window.PossiPY.learn(name, kind) : false;
    },
    pyClear: function () { if (window.PossiPY) window.PossiPY.clearLearned(); },
    openSources: function (view) { openSources(view || 'sites'); },
    openPlayer: openPlayer,
    play: playUrlItem,
    reloadSource: function () { return loadSource(true, false); },
    loadDav: loadDav,
    closeAll: closeAllOverlays,
    /* 海报图补水队列的现场（电视上没法开 DevTools，只能从这里看） */
    lazy: function () {
      return { pend: lazyPend.length, busy: lazyBusy, applied: lazyApplied, failed: lazyFailed };
    },
    state: function () {
      var f = Focus.current();
      var r = f ? f.getBoundingClientRect() : null;
      var cfg = S.source.config;
      var site = activeSite();
      return {
        route: S.route,
        overlay: S.overlay,
        stack: S.stack.slice(),
        booting: S.booting,
        posterPad: S.posterPad || null,
        focus: f ? (f.tagName + '.' + (f.className || '') + ' act=' +
          (f.getAttribute('data-action') || '-') + ' id=' + (f.getAttribute('data-id') || '-')) : 'none',
        rect: r ? [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)] : null,
        scroll: Math.round(window.pageYOffset),
        search: { query: S.search.query, count: S.search.items.length, source: S.search.source,
          loading: S.search.loading, cands: (S.search.cands || []).slice(),
          tried: S.search.tried || '',
          groups: (S.search.groups || []).map(function (g) {
            return { key: g.key, name: g.name, n: g.items.length, error: g.error || '' };
          }) },
        sites: siteList().map(function (s) {
          return { k: s.key, n: s.name, kind: s.kind, api: s.api, searchable: !!s.searchable };
        }),
        source: {
          loading: S.source.loading,
          error: S.source.error,
          candidates: S.source.candidates.length,
          homeItems: (S.source.homeItems || []).length,
          sites: cfg ? cfg.sites.length : 0,
          lives: cfg ? cfg.lives.length : 0,
          site: site ? site.name : ''
        },
        dav: { path: S.dav.path, entries: S.dav.entries.length, error: S.dav.error },
        musicDav: { path: S.musicDav.path, entries: S.musicDav.entries.length, error: S.musicDav.error }
      };
    }
  };

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
  } else {
    init();
  }
})();

