/* ==========================================================================
   Possi · 拼音检索
   --------------------------------------------------------------------------
   为什么要有这个文件：
     影视 / 音乐接口都不认「拼音前缀」——传 SHDXFN 能精确命中「说好的幸福呢」，
     传 SHD 却只会返回一首英文歌叫 SHD，传 shuohaodexingfu 直接 0 条。
     所以本地存一份「首字母 / 全拼 -> 中文名」的索引（pinyin-index.js），
     用户打 SHD 时我们先在本地做前缀匹配，再拿中文名去搜接口，命中率最高。

   三级数据（命中优先级从高到低）：
     1. 学习库 —— 这台机器上真的搜过 / 真的展示过的片名歌名，存在 localStorage，
                  「搜过一次，下次打首字母就出来」。汉字注音靠 py-char.js 那张单字表。
     2. 静态索引 —— pinyin-index.js，音乐 5000 首（抓的）+ 影视 700 部（人工种子库）。
     3. 都不中 —— 原样交给接口，所以输英文片名、演员名、年份完全不受影响。

   对外：
     PossiPY.resolve(q, opts)   把输入解析成 { q, cands, hit, ... }
     PossiPY.learn(name, kind)  把一条真实片名 / 歌名收进学习库
     PossiPY.learnAll(list, kind)
     PossiPY.preview(q, opts)   一句话提示，给搜索框那行小字用
     PossiPY.size() / stats()   调试用

   opts: { kind: 'film' | 'music' }  —— 当前场景，排序时同类型的排前面。
         传字符串也认（'film' / 'music'），历史调用方式不会坏。
   ========================================================================== */
(function (w) {
  'use strict';

  /* 索引是 [[首字母, 全拼, 中文名, kind?], ...]。kind 只在影视条目上出现（0）。
     文件没加载 / 格式不对就当空索引，功能整体退化成「原样搜」，
     不会因为少一个文件就白屏 */
  var E = (w.POSSI_PY_INDEX && w.POSSI_PY_INDEX.length) ? w.POSSI_PY_INDEX : [];
  var N = E.length;

  /* 0 = 首字母键，1 = 全拼键，2 = 中文名，3 = 类型 */
  var K_INI = 0, K_FULL = 1, K_NAME = 2, K_KIND = 3;

  var FILM = 0, MUSIC = 1;

  function kindOfRow(row) {
    /* 缺省是音乐：索引里 90% 是歌，影视条目才带第 4 位 */
    return row[K_KIND] === FILM ? FILM : MUSIC;
  }

  /* ---------------- 汉字注音（py-char.js） ----------------
     3890 个常用字的一张对照表，运行时遇到新片名能立刻算出首字母。
     表没加载就当没有：学习功能退化成「只认已收录」，不影响静态索引 */
  var CH = null;

  function charMap() {
    if (CH) return CH;
    CH = {};
    var cs = w.POSSI_PY_CHARS || '';
    var is = w.POSSI_PY_INIT || '';
    var n = cs.length < is.length ? cs.length : is.length;
    for (var i = 0; i < n; i++) {
      if (!CH[cs.charAt(i)]) CH[cs.charAt(i)] = is.charAt(i);
    }
    return CH;
  }

  /** 中文名 -> 首字母大写串（英文 / 数字保留并大写，标点空格丢掉） */
  function initialsOf(name) {
    var map = charMap();
    var out = [];
    for (var i = 0; i < name.length; i++) {
      var ch = name.charAt(i);
      var ini = map[ch];
      if (ini) { out.push(ini); continue; }
      if (/[0-9A-Za-z]/.test(ch)) out.push(ch.toUpperCase());
      /* 既不在表里也不是字母数字：标点 / 空格 / 日文假名，直接跳过 */
    }
    return out.join('');
  }

  /* ---------------- 学习库 ----------------
     存法：[{n:名字, i:首字母, k:类型, c:命中次数, t:最近时间}]
     上限 1500 条，满了先丢「最久没用 + 用得最少」的。
     放 localStorage 而不是 prefs：它是可选缓存，坏了丢了都不影响主流程。 */
  var LKEY = 'possi.py.learn.v1';
  var LMAX = 2400;
  var learned = null;
  var learnedDirty = false;
  var learnedUnsorted = false;
  var saveTimer = 0;

  function loadLearned() {
    if (learned) return learned;
    learned = [];
    try {
      var raw = w.localStorage.getItem(LKEY);
      if (raw) {
        var arr = JSON.parse(raw);
        if (arr && arr.length) {
          for (var i = 0; i < arr.length; i++) {
            var it = arr[i];
            if (!it || !it.n || !it.i) continue;
            learned.push({
              n: String(it.n), i: String(it.i),
              k: it.k === FILM ? FILM : MUSIC,
              c: it.c * 1 || 1, t: it.t * 1 || 0
            });
          }
        }
      }
    } catch (e) { learned = learned || []; }
    /* 最近用过的排前面：学习库里的顺序就是「这台机器上最常用」的顺序 */
    sortLearned();
    return learned;
  }

  function sortLearned() {
    learned.sort(function (a, b) {
      if (b.c !== a.c) return b.c - a.c;
      return b.t - a.t;
    });
    learnedUnsorted = false;
  }

  /* 首页一屏 24 张海报、搜索结果 30 首，学一次就排一次序太浪费。
     标记一下，等真要扫（resolve）的时候排一次就够 */
  function needSort() { learnedUnsorted = true; }

  function saveLearnedSoon() {
    learnedDirty = true;
    if (saveTimer) return;
    saveTimer = setTimeout(function () {
      saveTimer = 0;
      if (!learnedDirty) return;
      learnedDirty = false;
      try {
        w.localStorage.setItem(LKEY, JSON.stringify(learned));
      } catch (e) { /* 隐私模式 / 配额满：这一轮不落盘，不影响本次搜索 */ }
    }, 1200);
  }

  /* 静态索引里已有的名字建一个 Set，避免学习库把同一部片存两遍 */
  var staticNames = null;
  function hasStatic(name) {
    if (!staticNames) {
      staticNames = {};
      for (var i = 0; i < N; i++) staticNames[E[i][K_NAME]] = 1;
    }
    return !!staticNames[name];
  }

  function normName(name) {
    var s = String(name == null ? '' : name).replace(/^\s+|\s+$/g, '');
    /* 「说好的幸福呢 (Live)」「肖申克的救赎【国语】」这种尾巴去掉，
       否则同一部片会存成好几条，学习库很快被撑爆 */
    s = s.replace(/\s*[\(（\[【].*?[\)）\]】]/g, '').replace(/\s+/g, ' ').trim();
    return s;
  }

  /**
   * 收一条真实片名 / 歌名进学习库。
   * @param {string} name 中文名（英文名也收，但只按字母匹配）
   * @param {number} kind 0=影视 1=音乐
   */
  function learn(name, kind) {
    var s = normName(name);
    if (!s || s.length < 2 || s.length > 24) return false;
    /* 纯符号 / 纯标点的垃圾标题不要 */
    if (!/[0-9A-Za-z\u4e00-\u9fff]/.test(s)) return false;
    var k = (kind === FILM) ? FILM : MUSIC;
    var ini = initialsOf(s);
    if (ini.length < 2) return false;
    if (hasStatic(s)) return false;            /* 静态索引里已经有了 */

    loadLearned();
    for (var i = 0; i < learned.length; i++) {
      if (learned[i].n === s) {
        learned[i].c++;
        learned[i].t = Date.now();
        learned[i].k = k;
        needSort();
        saveLearnedSoon();
        return true;
      }
    }
    learned.push({ n: s, i: ini, k: k, c: 1, t: Date.now() });
    needSort();
    if (learned.length > LMAX) {
      sortLearned();
      learned.length = LMAX;
    }
    saveLearnedSoon();
    return true;
  }

  /** 批量收：搜索结果一屏二十张海报，逐个 learn 一次就够 */
  function learnAll(list, kind) {
    if (!list || !list.length) return 0;
    var n = 0;
    for (var i = 0; i < list.length; i++) {
      var it = list[i];
      if (!it) continue;
      var name = typeof it === 'string' ? it : (it.title || it.name || '');
      if (learn(name, kind)) n++;
    }
    return n;
  }

  /** 学习库里的某条被点用了一次（用户按了「你可能在找」里的那一个） */
  function bump(name) {
    var s = normName(name);
    loadLearned();
    for (var i = 0; i < learned.length; i++) {
      if (learned[i].n === s) {
        learned[i].c++;
        learned[i].t = Date.now();
        needSort();
        saveLearnedSoon();
        return;
      }
    }
  }

  /* ---------------- 静态索引的二分表 ---------------- */

  var ordIni = null, ordFull = null;
  /* 宽松匹配的加速表（build 时一次算好，只增加约 1ms 启动成本）：
     · MASKS[i]：该行首字母串的 A–Z 位图，子序列匹配前先按位图过滤，
       少了任一必需字母直接跳过，省掉 90% 的 isSubsequence 调用；
     · NEARB[首字母+长度]：近似匹配要求「等长且首字母相同」，按桶取候选
       只扫几行，不再扫完整张 5700 行表；
     · PREFIX_MAX：前缀命中只留前 90 条（最终候选最多 12 条），
       输入 SH 这类高频前缀时不再为几百条命中全量建对象 + 全量排序。 */
  var MASKS = null, NEARB = null;
  var PREFIX_MAX = 90;

  function build() {
    if (ordIni) return;
    ordIni = new Array(N);
    ordFull = new Array(N);
    for (var i = 0; i < N; i++) { ordIni[i] = i; ordFull[i] = i; }
    /* 只排下标数组，不动原数组 —— 原数组的先后就是接口给的热度序，
       命中优先级还要靠它做同分排序，排掉了就没法还原 */
    ordIni.sort(function (a, b) {
      var x = E[a][K_INI], y = E[b][K_INI];
      return x < y ? -1 : x > y ? 1 : (a - b);
    });
    ordFull.sort(function (a, b) {
      var x = E[a][K_FULL], y = E[b][K_FULL];
      return x < y ? -1 : x > y ? 1 : (a - b);
    });
    MASKS = new Array(N);
    NEARB = {};
    for (var j = 0; j < N; j++) {
      var ini = E[j][K_INI] || '';
      var m = 0;
      for (var k = 0; k < ini.length; k++) {
        var cc = ini.charCodeAt(k);
        if (cc >= 65 && cc <= 90) m |= 1 << (cc - 65);
        else if (cc >= 97 && cc <= 122) m |= 1 << (cc - 97);
      }
      MASKS[j] = m;
      var bucketKey = ini.charAt(0) + ini.length;
      (NEARB[bucketKey] || (NEARB[bucketKey] = [])).push(j);
    }
  }

  /** 二分找第一个 >= q 的位置，然后顺着往下扫，扫到不是前缀为止 */
  function scanPrefix(ord, col, q, out) {
    var lo = 0, hi = ord.length;
    while (lo < hi) {
      var m = (lo + hi) >> 1;
      if (E[ord[m]][col] < q) lo = m + 1;
      else hi = m;
    }
    for (var i = lo; i < ord.length && out.length < PREFIX_MAX; i++) {
      var idx = ord[i];
      var key = E[idx][col];
      if (key.lastIndexOf(q, 0) !== 0) break;
      out.push({
        key: key,
        name: E[idx][K_NAME],
        ord: idx,
        kind: kindOfRow(E[idx]),
        learned: false,
        tier: 0
      });
    }
  }

  /* ---------------- 宽松匹配 ----------------
     用户打的首字母不一定跟字面对得上：
       · 少打一两个字母：打 FZLM 想找「复仇者联盟」（拼音是 FCZLM）
       · 多音字读错 / 听错一个音：MCDJJ 打成 MZDJJ
     精确前缀没命中（或命中的还没填满一屏）时才补两轮，且排在精确命中之后：
       1. 子序列 —— 输入的字母按顺序出现在键里就行，中间可以跳过
       2. 近似   —— 长度相同、只有一处不同，且首字母必须一样
     这两轮是「打错一点也能搜到」的兜底，不是主路径：命中太多反而会盖掉准确结果，
     所以只在前缀结果少于 4 条时触发，最多补 60 条。
     ------------------------------------------------------------------ */

  function isSubsequence(q, key) {
    if (q.length >= key.length) return false;
    var i = 0;
    for (var j = 0; j < key.length && i < q.length; j++) {
      if (key.charAt(j) === q.charAt(i)) i++;
    }
    return i === q.length;
  }

  function nearOne(q, key) {
    if (q.length !== key.length || q.length < 3) return false;
    if (q.charAt(0) !== key.charAt(0)) return false;
    var diff = 0;
    for (var i = 1; i < q.length; i++) {
      if (q.charAt(i) !== key.charAt(i) && ++diff > 1) return false;
    }
    return diff === 1;
  }

  var LOOSE_MAX = 60;

  function scanLoose(q, qmask, seen, out) {
    var added = 0;
    for (var i = 0; i < N && added < LOOSE_MAX; i++) {
      var row = E[i];
      var name = row[K_NAME];
      if (seen[name]) continue;
      if ((MASKS[i] & qmask) !== qmask) continue;
      var key = row[K_INI];
      if (key.length <= q.length) continue;
      if (isSubsequence(q, key)) {
        seen[name] = 1;
        out.push({ key: key, name: name, ord: i, kind: kindOfRow(row), learned: false, tier: 1 });
        added++;
      }
    }
    /* 学习库也要过一遍：刚搜过的片名比静态索引更该被命中 */
    loadLearned();
    for (var j = 0; j < learned.length && added < LOOSE_MAX; j++) {
      var it = learned[j];
      if (seen[it.n]) continue;
      if (isSubsequence(q, it.i)) {
        seen[it.n] = 1;
        out.push({ key: it.i, name: it.n, ord: j, kind: it.k, learned: true, tier: 1 });
        added++;
      }
    }
  }

  function scanNear(q, seen, out) {
    var added = 0;
    /* nearOne 要求长度相同、首字母相同、长度 >= 3：直接查桶，不再扫全表 */
    if (q.length >= 3) {
      var bucket = NEARB[q.charAt(0) + q.length];
      if (bucket) {
        for (var bi = 0; bi < bucket.length && added < LOOSE_MAX; bi++) {
          var idx = bucket[bi];
          var row = E[idx];
          var name = row[K_NAME];
          if (seen[name]) continue;
          if (nearOne(q, row[K_INI])) {
            seen[name] = 1;
            out.push({ key: row[K_INI], name: name, ord: idx, kind: kindOfRow(row), learned: false, tier: 2 });
            added++;
          }
        }
      }
    }
    loadLearned();
    for (var j = 0; j < learned.length && added < LOOSE_MAX; j++) {
      var it = learned[j];
      if (seen[it.n]) continue;
      if (nearOne(q, it.i)) {
        seen[it.n] = 1;
        out.push({ key: it.i, name: it.n, ord: j, kind: it.k, learned: true, tier: 2 });
        added++;
      }
    }
  }

  /** 学习库是线性扫：条数在 2400 以内，比二分表省事，也不怕它插新数据 */
  function scanLearned(q, low, out) {
    loadLearned();
    if (learnedUnsorted) sortLearned();
    for (var i = 0; i < learned.length; i++) {
      var it = learned[i];
      if (it.i.lastIndexOf(q, 0) === 0 || it.i.lastIndexOf(low, 0) === 0) {
        out.push({ key: it.i, name: it.n, ord: i, kind: it.k, learned: true, tier: 0 });
      }
    }
  }

  /**
   * 排序（同分才是顺序问题，这里先把「明显更该选」的挑出来）：
   *   1. 精确等值 —— 用户把整串打全了，第一个必须是他打的
   *   2. 同类型优先 —— 在影视页就先把片名顶上来，在音乐页先把歌名顶上来。
   *      以前不分类型，打 SH 时「神魂颠倒」（歌）会把「生化危机」压在下面
   *   3. 学习库优先 —— 这台机器上真搜过的，八成还想搜同一个
   *   4. 原索引顺序 —— 生成的顺序就是热度序（joox 本人曲目 / 人工种子库热度）
   */
  function rank(list, input, want) {
    list.sort(function (a, b) {
      var ax = a.key === input ? 0 : 1, bx = b.key === input ? 0 : 1;
      if (ax !== bx) return ax - bx;
      /* tier：0 精确前缀 / 1 子序列 / 2 近似，永远排在后面 */
      if ((a.tier || 0) !== (b.tier || 0)) return (a.tier || 0) - (b.tier || 0);
      var ak = kindScore(a, want), bk = kindScore(b, want);
      if (ak !== bk) return ak - bk;
      var al = a.learned ? 0 : 1, bl = b.learned ? 0 : 1;
      if (al !== bl) return al - bl;
      var aa = /[^\x00-\x7f]/.test(a.name) ? 0 : 1;
      var ba = /[^\x00-\x7f]/.test(b.name) ? 0 : 1;
      if (aa !== ba) return aa - ba;
      return a.ord - b.ord;
    });
    return list;
  }

  function kindScore(c, want) {
    if (want !== FILM && want !== MUSIC) return 0;
    return c.kind === want ? 0 : 1;
  }

  function dedupe(list, limit) {
    var seen = {}, out = [];
    for (var i = 0; i < list.length; i++) {
      var n = list[i].name;
      if (seen[n]) continue;
      seen[n] = 1;
      out.push(list[i]);
      if (limit && out.length >= limit) break;
    }
    return out;
  }

  var CAND_MAX = 12;

  var EMPTY = { q: '', cands: [], hit: false, exact: false, mode: '', input: '', kind: '' };

  function optsKind(opts) {
    if (!opts) return '';
    if (typeof opts === 'string') {
      if (opts === 'film' || opts === 'movie') return FILM;
      if (opts === 'music' || opts === 'song') return MUSIC;
      return '';
    }
    return (opts.kind === FILM || opts.kind === 'film') ? FILM
      : (opts.kind === MUSIC || opts.kind === 'music') ? MUSIC : '';
  }

  /**
   * @param {string} raw  搜索框里的原始输入
   * @param {object|string} opts { kind: 'film' | 'music' }
   * @returns {{q:string, cands:Array, hit:boolean, exact:boolean, mode:string, input:string, kind:number|string}}
   *          q 是「真正拿去搜接口的串」：命中就是中文名，没命中就是原样
   */
  function resolve(raw, opts) {
    var s = String(raw == null ? '' : raw).replace(/^\s+|\s+$/g, '');
    if (!s) return EMPTY;
    /* 已经有中文（或任何非 ASCII）就不用猜了，原样搜 */
    if (/[^\x00-\x7f]/.test(s)) {
      return { q: s, cands: [], hit: false, exact: false, mode: '', input: s, kind: '' };
    }
    /* 纯符号（比如只有一个空格、一个 -）也别猜 */
    var letters = s.replace(/[^0-9A-Za-z]/g, '');
    if (!letters) return { q: s, cands: [], hit: false, exact: false, mode: '', input: s, kind: '' };
    /* 这里不再要求 !N：索引文件万一没加载，学习库还能单独顶一阵 */
    if (letters.length < 2) {
      return { q: s, cands: [], hit: false, exact: false, mode: '', input: s, kind: '' };
    }

    var want = optsKind(opts);
    build();

    var up = letters.toUpperCase();
    var low = letters.toLowerCase();

    /* 两套键都扫一遍再统一排序：按了「首字母」却打了全拼，或反过来，都能命中。
       学习库里存的是首字母串，比较时大小写两版都试 */
    /* 一次打到位的查询：直接按输入扫。命中为空时再逐级往回退一个字 ——
       用户常这么打：简称后面接着打（SPDYX 想找「蜘蛛侠：英雄无归」，
       索引里只有 SPD）。每退一个字都当一次独立查询，命中就停。 */
    var hit = [];
    var probes = [up];
    if (/^[A-Z]{4,}$/.test(up)) {
      for (var tl = up.length - 1; tl >= 3; tl--) probes.push(up.slice(0, tl));
    }
    for (var pi = 0; pi < probes.length && !hit.length; pi++) {
      var pq = probes[pi];
      hit = [];
      scanPrefix(ordIni, K_INI, pq, hit);
      scanPrefix(ordFull, K_FULL, pq.toLowerCase(), hit);
      scanLearned(pq, pq.toLowerCase(), hit);
    }
    /* 精确前缀不够一屏，再补宽松匹配：少打字母、多音字读错都能捞回来 */
    if (hit.length < 4) {
      var seen = {};
      for (var si = 0; si < hit.length; si++) seen[hit[si].name] = 1;
      var qmask = 0;
      for (var qi = 0; qi < up.length; qi++) {
        var qc = up.charCodeAt(qi);
        if (qc >= 65 && qc <= 90) qmask |= 1 << (qc - 65);
      }
      scanLoose(up, qmask, seen, hit);
      if (hit.length < 4) scanNear(up, seen, hit);
    }
    if (!hit.length) {
      return { q: s, cands: [], hit: false, exact: false, mode: '', input: s, kind: want };
    }

    /* 场景隔离（硬过滤，不是排序优先）：
       音乐页只出歌名 / 歌手 / 专辑，影视页只出片名。
       同一个首字母键两边经常都有条目（打 SHD 音乐页是「说好的幸福呢」、
       影视页是「生活大爆炸」），以前只靠排序把同类的往前放，另一类还是会
       混进候选条里 —— 用户在音乐页看见电影名、在影视页看见歌名，只会觉得猜错了。
       过滤后一个不剩就当没命中：原样把输入交给接口，别把用户的搜索吞了 */
    if (want === FILM || want === MUSIC) {
      var sameKind = [];
      for (var ki = 0; ki < hit.length; ki++) {
        if (hit[ki].kind === want) sameKind.push(hit[ki]);
      }
      if (!sameKind.length) {
        return { q: s, cands: [], hit: false, exact: false, mode: '', input: s, kind: want };
      }
      hit = sameKind;
    }

    rank(hit, up, want);
    var exact = hit[0].key === up || hit[0].key === low;
    var list = dedupe(hit, CAND_MAX);
    /* 排序后第一个可能被去重掉了（学习库和静态索引存了同一个名字），
       所以 q 从去重后的表里取 */
    var top = list[0];
    return {
      q: top.name,
      cands: list,
      hit: true,
      exact: exact,
      mode: top.key === up ? 'initial' : 'full',
      input: up,
      kind: want
    };
  }

  /** 搜索框那行小字：SHD → 说好的幸福呢（共 4 个候选） */
  function preview(raw, opts) {
    var r = resolve(raw, opts);
    if (!r.hit) return '';
    var txt = r.input + ' → ' + r.q;
    if (r.cands.length > 1) txt += '（共 ' + r.cands.length + ' 个候选）';
    return txt;
  }

  function size() { return N; }

  function stats() {
    loadLearned();
    return { static: N, learned: learned.length };
  }

  function clearLearned() {
    learned = [];
    learnedDirty = true;
    try { w.localStorage.removeItem(LKEY); } catch (e) { /* ignore */ }
  }

  w.PossiPY = {
    resolve: resolve,
    preview: preview,
    learn: learn,
    learnAll: learnAll,
    bump: bump,
    initialsOf: initialsOf,
    size: size,
    stats: stats,
    clearLearned: clearLearned
  };
})(window);
