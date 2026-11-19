/* ==========================================================================
   Possi · lx-runtime.js
   洛雪（LX Music）自定义音源脚本的运行时宿主

   背景：
   洛雪的自定义源不是「配置」，而是**一段会被 eval 的 JS**。脚本开头就写
   `const { EVENT_NAMES, on, send, request, utils } = globalThis.lx`，
   然后靠 `on('request', ...)` 挂回调、`send('inited', {...})` 声明自己支持哪些源。
   也就是说，想让它跑起来，我们必须**假装自己是洛雪**，把 globalThis.lx 造出来。

   能力边界（很重要，别误解）：
   自定义源只提供 musicUrl / lyric / pic 三种 action，**不提供搜索**。
   搜索是洛雪客户端内置的，脚本里没有。所以：
     - 搜索  → 走 music.js 内置接口
     - 播放  → 内置接口拿不到直链时，逐个问已启用的源
   这才是它真正的价值：把「搜得到但播不了」的歌救回来。

   安全：
   脚本来自用户主动导入，等同用户自己装插件，这里不做沙箱隔离，
   但要保证单个脚本炸了不影响别的脚本 —— 每个脚本独立 try/catch。
   ========================================================================== */

window.PossiLx = (function () {
  'use strict';

  var C = window.PossiLxCrypto;

  /* 洛雪宿主版本号。脚本会读它做兼容判断，报太低会被拒绝 */
  var LX_VERSION = '2.6.0';
  var ENV_UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
               '(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36';

  var EVENT_NAMES = {
    request: 'request',
    inited: 'inited',
    updateAlert: 'updateAlert'
  };

  /* source key -> 名称（洛雪固定这几个 key） */
  var SRC_LABEL = {
    kw: '酷我音乐', kg: '酷狗音乐', tx: 'QQ音乐',
    wy: '网易云音乐', mg: '咪咕音乐', qsvip: '汽水VIP', local: '本地音乐'
  };

  /* 源注册表：{ key: [impl, impl...] }，同 key 多脚本按加载顺序 fallback */
  var reg = {};
  /* 已加载脚本：{ id, name, version, author, desc, code, ok, error, sourceKeys } */
  var scripts = [];

  /* ======================== 脚本元信息 ======================== */

  /** 从脚本开头的注释块里抠 @name/@version/@author，抠不到就用文件名 */
  function parseMeta(code, fallbackName) {
    var meta = { name: fallbackName || '未命名音源', version: '', author: '', desc: '' };
    var head = String(code || '').slice(0, 4000);
    function pick(tag) {
      var re = new RegExp('@' + tag + '\\s+([^\\r\\n*]+)', 'i');
      var m = re.exec(head);
      return m ? m[1].replace(/\s+$/, '').replace(/^\s+/, '') : '';
    }
    var n = pick('name');
    if (n) meta.name = n;
    meta.version = pick('version');
    meta.author = pick('author');
    meta.desc = pick('description');
    return meta;
  }

  /* ======================== HTTP 桥 ======================== */

  /**
   * 洛雪的 request(url, options, callback) 语义：
   *   options = { method, headers, body, form, formData, timeout, follow_max }
   *   callback(err, resp)，resp = { statusCode, headers, body }
   * resp.body 在洛雪里会被自动 JSON.parse（脚本直接当对象用）。
   *
   * owner 是这个请求属于哪个脚本。脚本的回调里抛错必须就地吃掉：
   * 它是在网络线程/异步回调里跑的，不接住就会一路冒到进程顶层。
   */
  function doRequest(url, options, cb, owner) {
    options = options || {};
    var method = String(options.method || 'GET').toUpperCase();
    var headers = options.headers || {};
    var body = options.body;
    var timeout = Math.max(3, Math.min(60, options.timeout || 20));

    function safeCb(err, resp) {
      try {
        cb(err, resp);
      } catch (e) {
        if (owner) {
          owner.lastError = (e && e.message) ? e.message : String(e);
        }
      }
    }

    /* form 是对象 → 转 urlencoded */
    if (!body && options.form) {
      var parts = [];
      for (var k in options.form) {
        if (!Object.prototype.hasOwnProperty.call(options.form, k)) continue;
        parts.push(encodeURIComponent(k) + '=' + encodeURIComponent(options.form[k]));
      }
      body = parts.join('&');
      if (!hasHeader(headers, 'content-type')) {
        headers = withHeader(headers, 'Content-Type', 'application/x-www-form-urlencoded');
      }
    }

    if (typeof body === 'string' && body.length && !hasHeader(headers, 'content-type')) {
      headers = withHeader(headers, 'Content-Type', 'application/json');
    }

    var api = window.PossiAPI;
    if (!api) { safeCb(new Error('网络层不可用')); return; }

    /* 优先用原生通用请求（能带 header / body / 方法）；老桥只有 GET，降级 */
    if (api.httpRequest) {
      api.httpRequest(method, url, JSON.stringify(headers),
        body == null ? '' : String(body), timeout,
        function (err, status, respHeaders, text) {
          if (err) { safeCb(new Error(String(err))); return; }
          safeCb(null, packResp(status, respHeaders, text));
        });
      return;
    }

    if (method === 'GET' && api.httpText) {
      api.httpText(url, headers['User-Agent'] || ENV_UA, timeout).then(function (text) {
        safeCb(null, packResp(200, '', text));
      }).catch(function (e) {
        safeCb(e || new Error('请求失败'));
      });
      return;
    }

    safeCb(new Error('当前版本不支持 ' + method + ' 请求，需要更新应用'));
  }

  function hasHeader(h, name) {
    var low = name.toLowerCase();
    for (var k in h) {
      if (Object.prototype.hasOwnProperty.call(h, k) && k.toLowerCase() === low) return true;
    }
    return false;
  }

  function withHeader(h, name, value) {
    var out = {};
    for (var k in h) {
      if (Object.prototype.hasOwnProperty.call(h, k)) out[k] = h[k];
    }
    out[name] = value;
    return out;
  }

  /** 组洛雪那套 resp 结构，body 尽量给对象 */
  function packResp(status, headersText, text) {
    var headers = {};
    if (headersText) {
      try {
        var h = typeof headersText === 'string' ? JSON.parse(headersText) : headersText;
        for (var k in h) {
          if (Object.prototype.hasOwnProperty.call(h, k)) {
            headers[String(k).toLowerCase()] = h[k];
          }
        }
      } catch (e) { /* 解析不了就当没有 */ }
    }
    var body = text;
    var s = String(text == null ? '' : text).replace(/^\uFEFF/, '').replace(/^\s+/, '');
    if (s && (s.charAt(0) === '{' || s.charAt(0) === '[')) {
      try { body = JSON.parse(s); } catch (e2) { body = text; }
    }
    return {
      statusCode: parseInt(status, 10) || 200,
      headers: headers,
      body: body
    };
  }

  /* ======================== lx 宿主对象 ======================== */

  /**
   * 造一个 lx 宿主对象。
   * onInited：脚本调 send('inited') 时回调 —— 有的源是同步声明，
   * 有的要先请求配置接口，在回调里才声明，所以这里必须是回调而不是返回值。
   */
  function makeLx(script, onInited) {
    var requestHandler = null;
    var alertHandler = null;
    var fired = false;

    var lx = {
      EVENT_NAMES: EVENT_NAMES,
      version: LX_VERSION,
      env: ENV_UA,
      currentScriptInfo: {
        name: script.name,
        description: script.desc || '',
        version: script.version || '',
        author: script.author || '',
        homepage: '',
        rawScript: script.code
      },
      on: function (name, handler) {
        if (name === EVENT_NAMES.request) requestHandler = handler;
        else if (name === EVENT_NAMES.updateAlert) alertHandler = handler;
        /* 别的自定义事件先忽略，洛雪也只认这两种 */
      },
      send: function (name, data) {
        if (name === EVENT_NAMES.inited) {
          if (fired) return;
          fired = true;
          try { onInited(data || {}, requestHandler); } catch (e) {
            script.lastError = (e && e.message) ? e.message : String(e);
          }
        } else if (name === EVENT_NAMES.updateAlert && alertHandler) {
          try { alertHandler(data); } catch (e) { /* ignore */ }
        }
      },
      request: function (url, options, cb) {
        doRequest(url, options, cb, script);
      },
      utils: {
        crypto: {
          md5: C.md5,
          randomBytes: C.randomBytes,
          aesEncrypt: C.aesEncrypt,
          aesDecrypt: C.aesDecrypt,
          rsaEncrypt: C.rsaEncrypt
        },
        buffer: {
          from: C.bufferFrom,
          bufToString: C.bufToString
        },
        /* 少数源用 zlib 解压，我们没实现，给个会明确报错的占位，
           总比 undefined 报 "xxx is not a function" 好排查 */
        zlib: {
          inflate: function () { throw new Error('本应用暂不支持 zlib 解压，这个音源需要更新'); },
          deflate: function () { throw new Error('本应用暂不支持 zlib 解压，这个音源需要更新'); }
        }
      }
    };

    return { lx: lx, getRequestHandler: function () { return requestHandler; } };
  }

  /* ======================== 加载脚本 ======================== */

  /**
   * 把 inited 里声明的源注册进全局表。
   * 抽出来是因为「超时之后迟到的 inited」也要走这条路 —— 源晚到但确实能用，
   * 不能因为超时就丢掉。
   */
  function registerSources(script, inited, requestHandler) {
    if (!requestHandler) {
      script.ok = false;
      script.error = '脚本没有注册 request 回调，拿不到播放地址';
      script.sourceKeys = [];
      return { ok: false, sources: [], error: script.error };
    }
    var declared = (inited && inited.sources) || {};
    var list = [];
    var keys = [];
    for (var key in declared) {
      if (!Object.prototype.hasOwnProperty.call(declared, key)) continue;
      var d = declared[key] || {};
      list.push({
        key: key,
        name: d.name || SRC_LABEL[key] || key,
        qualitys: d.qualitys || [],
        actions: d.actions || ['musicUrl']
      });
      keys.push(key);
    }
    if (!list.length) {
      script.ok = false;
      script.error = '脚本声明了 inited 但里面没有可用的源';
      script.sourceKeys = [];
      return { ok: false, sources: [], error: script.error };
    }

    /* 注册到全局表，同一 key 支持多个实现，按加载顺序 fallback */
    for (var i = 0; i < list.length; i++) {
      var item = list[i];
      if (!reg[item.key]) reg[item.key] = [];
      /* 同一个脚本重复加载时先摘掉旧的，避免越点越多 */
      reg[item.key] = reg[item.key].filter(function (x) {
        return x.scriptId !== script.id;
      });
      reg[item.key].push({
        scriptId: script.id,
        scriptName: script.name,
        qualitys: item.qualitys,
        actions: item.actions,
        handler: requestHandler
      });
    }

    script.ok = true;
    script.error = '';
    script.sourceKeys = keys;
    script.sources = list;
    return { ok: true, sources: list, error: '' };
  }

  /**
   * 执行一段音源脚本。
   *
   * 为什么是异步：一部分源（六音、野花、长青等）初始化时要先请求自己的配置接口，
   * 在回调里才 send(inited)。同步写法会看到「没有声明音源」而误判为坏源。
   * 所以这里同步执行脚本，然后最多等 6 秒收 inited。
   *
   * 返回 Promise<{ ok, sources, error }>，失败不 reject —— 错误留在结果里给界面显示。
   */
  function loadScript(script) {
    return new Promise(function (resolve) {
      var meta = parseMeta(script.code, script.name);
      script.name = meta.name || script.name;
      script.version = meta.version || script.version || '';
      script.author = meta.author || script.author || '';
      script.desc = meta.desc || script.desc || '';
      script.lastError = '';

      var resolved = false;
      var timer = null;

      function settle(result) {
        if (resolved) return;
        resolved = true;
        if (timer) { clearTimeout(timer); timer = null; }
        resolve(result);
      }

      function onInited(inited, requestHandler) {
        var result = registerSources(script, inited, requestHandler);
        /* 超时之后迟到的也走这里：源照样注册上了，只是 Promise 已经结束 */
        settle(result);
      }

      var host = makeLx(script, onInited);

      /* 脚本顶层读 globalThis.lx，所以必须临时挂到 window 上。
         脚本串行加载，不会互相踩；执行完立刻还原。 */
      var prev = window.lx;
      window.lx = host.lx;
      try {
        /* new Function 比 eval 干净：脚本里的 var/function 不会漏到全局 */
        var fn = new Function('globalThis', 'window', 'document', 'console',
          '"use strict";\n' + script.code + '\n');
        /* 有些源会读 document.getElementsByTagName('script')[0].innerText 当 rawScript，
           这里给一个假的，避免它直接抛 TypeError */
        var fakeDoc = {
          getElementsByTagName: function () {
            return [{ innerText: script.code, text: script.code }];
          },
          createElement: function () { return { style: {} }; },
          addEventListener: function () { }
        };
        fn.call(window, window, window, fakeDoc, window.console);
      } catch (e) {
        script.ok = false;
        script.error = '脚本执行出错：' + ((e && e.message) ? e.message : String(e));
        script.sourceKeys = [];
        settle({ ok: false, sources: [], error: script.error });
        return;
      } finally {
        window.lx = prev;
      }

      /* 同步就 send(inited) 的源，这里已经结束了 */
      if (resolved) return;

      timer = setTimeout(function () {
        if (resolved) return;
        script.ok = false;
        script.error = script.lastError
          ? ('初始化失败：' + script.lastError)
          : '初始化超时：6 秒内没有声明音源，可能它依赖的接口连不上';
        settle({ ok: false, sources: [], error: script.error });
      }, 6000);
    });
  }

  /* ======================== 调用源 ======================== */

  /**
   * 问某个源的某个 action。
   * info: { type: '320k', musicInfo: { songmid, name, singer, ... } }
   * 返回 Promise，失败时 reject 的 Error 里带脚本名，方便定位是哪个源坏了。
   */
  function callOne(impl, action, info) {
    return new Promise(function (resolve, reject) {
      var timer = setTimeout(function () {
        reject(new Error(impl.scriptName + ' 响应超时'));
      }, 20000);
      function done(err, data) {
        clearTimeout(timer);
        if (err) reject(new Error(impl.scriptName + '：' + ((err && err.message) || err)));
        else resolve(data);
      }
      var ret;
      try {
        ret = impl.handler({
          source: info.source,
          action: action,
          info: { type: info.type, musicInfo: info.musicInfo }
        });
      } catch (e) {
        done(e);
        return;
      }
      if (!ret || typeof ret.then !== 'function') {
        done(new Error('源返回的不是 Promise'));
        return;
      }
      ret.then(function (v) { done(null, v); }, function (e) { done(e); });
    });
  }

  /**
   * 按顺序试一组实现，第一个成功就返回。
   * 全失败时把每个源的错误都带上 —— 用户看到「A 失败 / B 失败」比「播放失败」有用。
   */
  function callChain(impls, action, info) {
    if (!impls || !impls.length) {
      return Promise.reject(new Error('没有可用的音源'));
    }
    var errs = [];
    var i = 0;
    function next() {
      if (i >= impls.length) {
        return Promise.reject(new Error(errs.join(' / ') || '所有音源都失败了'));
      }
      var impl = impls[i++];
      return callOne(impl, action, info).catch(function (e) {
        errs.push((e && e.message) || String(e));
        return next();
      });
    }
    return next();
  }

  /**
   * 取某源的实现列表，按音质从高到低排好序。
   *
   * 这里必须返回**全部**实现而不是只留一档：
   * 支持 320k 的源可能自己坏了（实测 monster 的 wy 就抛 text is not defined），
   * 这时要能退到只支持 128k 的别的源，否则一个坏源等于整条链路断掉。
   */
  function implsFor(key, wantType) {
    var raw = reg[key] || [];
    /* 连续失败 3 次的实现本轮会话内不再参与（见 musicUrl 里的熔断）。
       实测「示例音源 / 小熊猫 / monster」这三个失效源每次都卡到 20 秒超时，
       排在能用的源后面等于每首歌白等一分多钟。 */
    var list = [];
    for (var z = 0; z < raw.length; z++) {
      if (!raw[z].dead) list.push(raw[z]);
    }
    if (!list.length) return [];

    var tiers = ['320k', '128k', 'flac', 'flac24bit'];
    var start = tiers.indexOf(wantType);
    if (start < 0) start = 0;
    var order = [];
    for (var i = start; i < tiers.length; i++) order.push(tiers[i]);
    for (var j = 0; j < start; j++) order.push(tiers[j]);

    var out = [];
    var used = {};
    for (var t = 0; t < order.length; t++) {
      for (var k = 0; k < list.length; k++) {
        if (used[k]) continue;
        var q = list[k].qualitys || [];
        if (q.indexOf(order[t]) >= 0) {
          used[k] = true;
          out.push({ impl: list[k], type: order[t] });
        }
      }
    }
    /* 没声明 qualitys 的源放最后，让它自己决定 */
    for (var m = 0; m < list.length; m++) {
      if (!used[m]) out.push({ impl: list[m], type: wantType });
    }
    return out;
  }

  /** 拿播放地址：跨脚本 fallback */
  function musicUrl(key, musicInfo, wantType) {
    var pairs = implsFor(key, wantType);
    if (!pairs.length) {
      return Promise.reject(new Error('还没有导入支持 ' + (SRC_LABEL[key] || key) + ' 的音源'));
    }
    var errs = [];
    var i = 0;
    function next() {
      if (i >= pairs.length) {
        return Promise.reject(new Error(errs.join(' / ') || '拿不到播放地址'));
      }
      var p = pairs[i++];
      return callOne(p.impl, 'musicUrl', {
        source: key, type: p.type, musicInfo: musicInfo
      }).then(function (url) {
        if (!url || typeof url !== 'string') {
          errs.push(p.impl.scriptName + ' 返回了空地址');
          return next();
        }
        return { url: url, type: p.type, by: p.impl.scriptName };
      }).catch(function (e) {
        /* 熔断：连续失败 3 次就拉黑，这次会话里不再问它 */
        p.impl.fails = (p.impl.fails || 0) + 1;
        if (p.impl.fails >= 3) p.impl.dead = true;
        errs.push((e && e.message) || String(e));
        return next();
      });
    }
    return next();
  }

  /** 拿歌词：优先 lxlyric（逐字），退回 lrc */
  function lyric(key, musicInfo) {
    var list = reg[key] || [];
    if (!list.length) return Promise.reject(new Error('没有支持该源歌词的音源'));
    return callChain(list, 'lyric', { source: key, type: null, musicInfo: musicInfo })
      .then(function (r) {
        if (!r || typeof r !== 'object') throw new Error('歌词格式不对');
        return {
          lrc: r.lyric || '',
          tlrc: r.tlyric || '',
          rlrc: r.rlyric || '',
          lxlyric: r.lxlyric || ''
        };
      });
  }

  function pic(key, musicInfo) {
    var list = reg[key] || [];
    if (!list.length) return Promise.reject(new Error('没有支持该源封面的音源'));
    return callChain(list, 'pic', { source: key, type: null, musicInfo: musicInfo })
      .then(function (u) {
        if (!u || typeof u !== 'string') throw new Error('封面地址为空');
        return u;
      });
  }

  /* ======================== 对外 ======================== */

  function reset() {
    reg = {};
    scripts = [];
  }

  /**
   * 批量装载（启动时从原生目录读回来的脚本）。
   * 串行执行而不是并发：脚本会临时改写 window.lx，并发会互相踩。
   * 返回 Promise<[{ id, ok, error, sources }]>
   */
  function loadAll(list) {
    reset();
    var out = [];
    var i = 0;

    function step() {
      if (i >= (list || []).length) return Promise.resolve(out);
      var s = list[i++];
      if (!s || !s.code) return step();
      if (s.enabled === false) {
        /* 禁用的源也要保留元信息，但不执行、不注册 */
        var meta = parseMeta(s.code, s.name);
        scripts.push({
          id: s.id, name: meta.name || s.name, version: meta.version,
          author: meta.author, desc: meta.desc, code: s.code,
          enabled: false, ok: false, error: '已禁用', sourceKeys: [], sources: []
        });
        return step();
      }
      s.enabled = true;
      return loadScript(s).then(function (r) {
        scripts.push(s);
        out.push({ id: s.id, ok: r.ok, error: r.error, sources: r.sources });
        return step();
      });
    }

    return step();
  }

  /** 当前可用的源 key 列表（去重，带名称与音质） */
  function availableSources() {
    var out = [];
    for (var key in reg) {
      if (!Object.prototype.hasOwnProperty.call(reg, key)) continue;
      var impls = reg[key];
      if (!impls.length) continue;
      var qualitys = [];
      for (var i = 0; i < impls.length; i++) {
        var q = impls[i].qualitys || [];
        for (var j = 0; j < q.length; j++) {
          if (qualitys.indexOf(q[j]) < 0) qualitys.push(q[j]);
        }
      }
      out.push({
        key: key,
        name: SRC_LABEL[key] || key,
        qualitys: qualitys,
        count: impls.length,
        scripts: impls.map(function (x) { return x.scriptName; })
      });
    }
    return out;
  }

  function has(key) {
    return !!(reg[key] && reg[key].length);
  }

  function scriptList() {
    return scripts.map(function (s) {
      return {
        id: s.id, name: s.name, version: s.version, author: s.author,
        desc: s.desc, enabled: s.enabled !== false, ok: !!s.ok,
        error: s.error || '', sourceKeys: s.sourceKeys || []
      };
    });
  }

  return {
    LX_VERSION: LX_VERSION,
    SRC_LABEL: SRC_LABEL,
    parseMeta: parseMeta,
    loadScript: loadScript,
    loadAll: loadAll,
    reset: reset,
    musicUrl: musicUrl,
    lyric: lyric,
    pic: pic,
    availableSources: availableSources,
    has: has,
    scriptList: scriptList
  };
})();
