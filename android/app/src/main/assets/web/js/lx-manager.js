/* ==========================================================================
   Possi · lx-manager.js
   音源脚本的加载 / 管理 / 调用（夹在 lx-runtime 和界面之间）

   分工：
     lx-runtime  只懂「怎么把一段脚本跑起来、怎么问它要地址」
     lx-manager  懂「有哪些脚本、哪个能用、卡死了怎么办、什么时候重载」
     界面        只读 lx-manager 的状态，不碰脚本

   卡死防护（重要）：
   部分混淆过的音源在初始化时会进死循环（实测「星空源」必卡），主线程被
   锁死之后连 setTimeout 都不会跑，任何超时都救不回来。所以用「写标记」的办法：
     加载前  → 把该源标记为 pending
     加载成功 → 清掉标记
     下次启动 → 发现还是 pending，说明上次它把应用卡死了 → 自动禁用
   用户可以在设置里手动重新启用，等于给它一次重试机会。
   ========================================================================== */

window.PossiLxMgr = (function () {
  'use strict';

  var API = null;
  var LX = null;

  var state = {
    loading: false,
    total: 0,
    done: 0,
    current: '',
    loaded: false,
    error: ''
  };

  /* [{ id, name, size, enabled, pending, ok, error, sources:[...] }] */
  var items = [];

  var bootPromise = null;

  function api() {
    if (!API) API = window.PossiAPI || {};
    return API;
  }

  function rt() {
    if (!LX) LX = window.PossiLx || null;
    return LX;
  }

  /* ======================== 加载 ======================== */

  /**
   * 载入全部音源（幂等，重复调用拿到同一个 Promise）。
   * 串行执行：脚本会临时改写 window.lx，并发会互相踩。
   */
  function boot() {
    if (bootPromise) return bootPromise;
    var a = api();
    var r = rt();
    if (!r || !a.lxList) {
      state.loaded = true;
      state.error = '当前版本不支持自定义音源';
      bootPromise = Promise.resolve([]);
      return bootPromise;
    }

    var list = [];
    try { list = a.lxList() || []; } catch (e) { list = []; }

    /* 上次卡死的先摘出来：这些不执行，直接标成禁用 */
    var pend = {};
    try {
      var p = a.lxPending() || [];
      for (var i = 0; i < p.length; i++) pend[p[i]] = true;
    } catch (e) { pend = {}; }

    var todo = [];
    for (var j = 0; j < list.length; j++) {
      var it = list[j];
      var row = {
        id: it.id,
        name: it.name || it.id,
        size: it.size || 0,
        enabled: it.enabled !== false,
        pending: !!it.pending,
        ok: false,
        error: '',
        sources: [],
        crashed: false
      };
      if (pend[it.id]) {
        /* 上次加载它时应用卡死了，这次先不碰它 */
        row.crashed = true;
        row.enabled = false;
        row.error = '上次加载时卡死，已自动禁用（可在设置里重新启用）';
        if (a.lxSetEnabled) a.lxSetEnabled(it.id, false);
        if (a.lxClearPending) a.lxClearPending(it.id);
        items.push(row);
        continue;
      }
      items.push(row);
      if (row.enabled) todo.push(row);
    }

    state.total = todo.length;
    state.done = 0;
    state.loading = todo.length > 0;
    notify();

    var idx = 0;
    function step() {
      if (idx >= todo.length) {
        state.loading = false;
        state.loaded = true;
        state.current = '';
        notify();
        return Promise.resolve(items);
      }
      var row = todo[idx++];
      state.current = row.name;
      var code = '';
      try { code = a.lxRead ? String(a.lxRead(row.id) || '') : ''; } catch (e) { code = ''; }
      if (!code) {
        row.ok = false;
        row.error = '脚本文件读不出来';
        state.done++;
        return step();
      }

      if (a.lxMarkPending) a.lxMarkPending(row.id);

      return r.loadScript({
        id: row.id,
        name: row.name,
        code: code,
        enabled: true
      }).then(function (res) {
        if (a.lxClearPending) a.lxClearPending(row.id);
        row.ok = !!res.ok;
        row.error = res.error || '';
        row.sources = res.sources || [];
        state.done++;
        notify();
        return step();
      }).catch(function (e) {
        if (a.lxClearPending) a.lxClearPending(row.id);
        row.ok = false;
        row.error = (e && e.message) ? e.message : String(e);
        state.done++;
        notify();
        return step();
      });
    }

    bootPromise = step();
    return bootPromise;
  }

  /** 确保已加载（界面进入相关页面时调用） */
  function ensure() {
    if (bootPromise) return bootPromise;
    return boot();
  }

  /* ======================== 查询 ======================== */

  /** 状态变了就喊一声，界面自己决定要不要重绘 */
  function notify() {
    try {
      if (window.__possiLxChanged) window.__possiLxChanged();
    } catch (e) { /* 界面回调炸了不能影响加载 */ }
  }

  function snapshot() {
    var r = rt();
    return {
      loading: state.loading,
      loaded: state.loaded,
      total: state.total,
      done: state.done,
      current: state.current,
      error: state.error,
      items: items.map(function (x) {
        return {
          id: x.id, name: x.name, size: x.size, enabled: x.enabled,
          ok: x.ok, error: x.error, crashed: x.crashed,
          keys: (x.sources || []).map(function (s) { return s.key; })
        };
      }),
      sources: r ? r.availableSources() : []
    };
  }

  /** 当前有哪些平台的源可用（key 数组） */
  function availableKeys() {
    var r = rt();
    if (!r) return [];
    return r.availableSources().map(function (s) { return s.key; });
  }

  function has(key) {
    var r = rt();
    return r ? r.has(key) : false;
  }

  /* ======================== 调用 ======================== */

  /**
   * 拿播放地址。
   *
   * keys 是一串洛雪平台 key，按顺序试，第一个给出地址的就算数。
   * 不传就退回 ['wy']（老行为）。
   *
   * 为什么要传一串：搜索结果是网易云的库，每首歌只带网易云的 songmid。
   * 酷我/酷狗/咪咕/QQ 的脚本内部会拿歌名歌手或 songmid 自己去各自平台匹配，
   * 所以同一首歌能问出一条网易云没有的直链 —— 实测全豆要 v4.0 五个平台都能出。
   * 只问 wy 等于把这五个能力全扔了。
   *
   * 没有实现的 key 直接跳过：不然每个都是 http 请求超时才回来，
   * 五档一轮下来用户要对着转圈等一分半。
   */
  function playUrl(song, wantType, keys) {
    var r = rt();
    if (!r) return Promise.reject(new Error('音源模块未加载'));

    var want = (keys && keys.length) ? keys : ['wy'];
    var order = [];
    for (var i = 0; i < want.length; i++) {
      if (r.has(want[i])) order.push(want[i]);
    }
    if (!order.length) {
      return Promise.reject(new Error('还没有导入能用的音源'));
    }

    var info = {
      songmid: song.urlId || song.id,
      songId: song.urlId || song.id,
      id: song.urlId || song.id,
      hash: song.urlId || song.id,
      name: song.name || '',
      title: song.name || '',
      singer: song.artist || '',
      albumName: song.album || '',
      albumId: ''
    };

    var errs = [];
    var n = 0;
    function next() {
      if (n >= order.length) {
        return Promise.reject(new Error(errs.join(' / ') || '所有平台都没拿到地址'));
      }
      var key = order[n++];
      var one = {};
      for (var k in info) {
        if (Object.prototype.hasOwnProperty.call(info, k)) one[k] = info[k];
      }
      one.source = key;
      return r.musicUrl(key, one, wantType || '320k').then(function (res) {
        if (!res || !res.url) {
          errs.push((SRC_LABEL_NAME[key] || key) + ' 返回了空地址');
          return next();
        }
        return res;
      }).catch(function (e) {
        errs.push((e && e.message) ? e.message : String(e));
        return next();
      });
    }
    return next();
  }

  /** 报错时用中文平台名，别甩 kw/kg 这种 key 给用户看 */
  var SRC_LABEL_NAME = {
    kw: '酷我', kg: '酷狗', tx: 'QQ', wy: '网易云', mg: '咪咕',
    qsvip: '汽水VIP', local: '本地'
  };

  function lyric(song) {
    var r = rt();
    if (!r) return Promise.reject(new Error('音源模块未加载'));
    var key = song.lxKey || 'wy';
    if (!r.has(key)) return Promise.reject(new Error('没有歌词源'));
    return r.lyric(key, {
      songmid: song.urlId || song.id,
      songId: song.urlId || song.id,
      id: song.urlId || song.id,
      name: song.name || '',
      title: song.name || '',
      singer: song.artist || '',
      source: key
    });
  }

  function pic(song) {
    var r = rt();
    if (!r) return Promise.reject(new Error('音源模块未加载'));
    var key = song.lxKey || 'wy';
    if (!r.has(key)) return Promise.reject(new Error('没有封面源'));
    return r.pic(key, {
      songmid: song.urlId || song.id,
      songId: song.urlId || song.id,
      id: song.urlId || song.id,
      name: song.name || '',
      title: song.name || '',
      singer: song.artist || '',
      source: key
    });
  }

  /* ======================== 增删 ======================== */

  function reset() {
    bootPromise = null;
    items = [];
    state.loading = false;
    state.loaded = false;
    state.total = 0;
    state.done = 0;
    state.current = '';
    var r = rt();
    if (r) r.reset();
  }

  /** 导入一段脚本文本，成功后整表重载 */
  function importCode(fileName, code, name) {
    var a = api();
    if (!a.lxImport) return Promise.reject(new Error('当前版本不支持导入'));
    var id = a.lxImport(fileName || 'source.js', code, name || '');
    if (!id) return Promise.reject(new Error('保存失败（文件可能太大或目录不可写）'));
    reset();
    return boot().then(function () { return id; });
  }

  function remove(id) {
    var a = api();
    if (a.lxDelete) a.lxDelete(id);
    reset();
    return boot();
  }

  function setEnabled(id, on) {
    var a = api();
    if (a.lxSetEnabled) a.lxSetEnabled(id, !!on);
    /* 手动启用等于给它重试机会，pending 标记要清掉 */
    if (on && a.lxClearPending) a.lxClearPending(id);
    reset();
    return boot();
  }

  function reload() {
    reset();
    return boot();
  }

  /* ======================== 扫码导入 ======================== */

  function scanStart() {
    var a = api();
    if (a.lxScanStart) a.lxScanStart();
  }

  function scanStop() {
    var a = api();
    if (a.lxScanStop) a.lxScanStop();
  }

  /* 原生回调：服务起来了 / 起不来 / 有文件传进来 */
  window.__possiLxScan = function (url) {
    if (window.PossiLxMgr._onScan) window.PossiLxMgr._onScan(url);
  };
  window.__possiLxScanError = function (msg) {
    if (window.PossiLxMgr._onScanError) window.PossiLxMgr._onScanError(msg);
  };
  window.__possiLxImported = function (json) {
    var list = [];
    try { list = JSON.parse(json) || []; } catch (e) { list = []; }
    reset();
    boot().then(function () {
      if (window.PossiLxMgr._onImported) window.PossiLxMgr._onImported(list);
    });
  };

  return {
    boot: boot,
    ensure: ensure,
    snapshot: snapshot,
    availableKeys: availableKeys,
    has: has,
    playUrl: playUrl,
    lyric: lyric,
    pic: pic,
    importCode: importCode,
    remove: remove,
    setEnabled: setEnabled,
    reload: reload,
    reset: reset,
    scanStart: scanStart,
    scanStop: scanStop
  };
})();
