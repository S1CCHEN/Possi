/* ==========================================================================
   Polaris Player · focus.js
   电视遥控焦点引擎：空间导航（上下左右）+ 苹果式缩放聚焦 + 自动滚动
   ========================================================================== */

window.Focus = (function () {
  'use strict';

  var SEL = '[data-focusable]';
  var scopeEl = document.body;
  var current = null;

  /* 2026-12-19：以前每个候选都调一次 getComputedStyle 判 visibility /
     display / opacity。极米真机实测 85 个可聚焦元素一次 collect() 里
     getComputedStyle 占 14.5ms（rect 只占 1ms）—— 上下键跨海报行时整屏
     扫描直接 30ms，掉到 30fps。
     这里改成不碰计算样式，只做零成本的语义判断：
       · display:none（含祖先）→ rect 宽高必为 0，已被尺寸判断拦掉；
       · visibility:hidden → 只有 body.is-veiled 下的 .screen，collect 的
         cull 已经按 activeScreen/veiled 直接排除了；
       · opacity:0 的幽灵控件 → 目前只有歌词页的 .lc-back.is-ghost
         （以及退场动画中的 .is-leaving 浮层），按类名排掉即可。
     行为与原实现对齐，但一次方向键省下 10~30ms 主线程。 */
  function isVisible(el, rect) {
    if (!el || el.disabled) return false;
    if (el.closest('[hidden], .is-leaving, [data-warm]')) return false;
    var r = rect || el.getBoundingClientRect();
    if (r.width <= 2 || r.height <= 2) return false;
    if (el.classList && el.classList.contains('is-ghost') &&
        el.classList.contains('lc-back')) return false;
    return true;
  }

  function all() {
    var nodes = Array.prototype.slice.call(scopeEl.querySelectorAll(SEL));
    return nodes.filter(function (el) {
      /* data-nav-skip：纯装饰或极细的控件（如右侧轮播指示条）不参与方向键导航。
         否则从海报行往上按时，焦点会飞到屏幕最右侧那条 8px 的小条上 ——
         视觉上就像「光标不见了、按不上去了」。 */
      if (el.hasAttribute('data-nav-skip')) return false;
      return isVisible(el);
    });
  }

  /* 一次把「元素 + 它的位置」都取好。
     放映厅一屏 180 张卡：以前 move() 先 all() 读一遍 rect，scoreFor() 里再读一遍，
     一次方向键就是 360 次布局查询；改成各读一次，滚动时少一半开销。 */
  function collect() {
    var nodes = scopeEl.querySelectorAll(SEL);
    var out = [];
    /* 先按「这个元素属于哪一页」预筛，再读 rect。
       放映厅一屏 186 个可聚焦元素，其中一半躺在别的 .screen 里 ——
       它们最后一定会被 isVisible 丢掉（display:none 的 rect 是 0），
       但每丢一个都要付一次 getBoundingClientRect（一次方向键几十次布局查询）。
       这里用 Node.contains()（纯树遍历，不碰布局）先一步排除：
         · 不属于当前 .screen 的（别的页面）→ 跳过
         · body.is-veiled（整屏浮层打开了，CSS 把 .screen 设成 visibility:hidden）→ 跳过
       浮层自己的元素挂在 #overlay-root 下，不在 #screens 里，不会被误伤。
       拿不到 is-active 时（开屏阶段）不加这层筛选，行为和以前完全一致。 */
    var root = document.getElementById('screens');
    var active = root ? root.querySelector('.screen.is-active') : null;
    var veiled = document.body.classList.contains('is-veiled');
    var cull = !!(root && active);
    for (var i = 0; i < nodes.length; i++) {
      var el = nodes[i];
      if (el.hasAttribute('data-nav-skip')) continue;
      if (cull && root.contains(el) && (veiled || !active.contains(el))) continue;
      var r = el.getBoundingClientRect();
      if (!isVisible(el, r)) continue;
      out.push({ el: el, rect: r });
    }
    return out;
  }

  function setScope(el) {
    scopeEl = el || document.body;
  }

  /* ---------------- 平滑滚动（遥控上下键用） ----------------
     手感目标：像鼠标滚轮一样「连续挪」，不是一次瞬移。
     做法：自己算最小位移，再用 requestAnimationFrame 缓动滚过去，
     连按时新指令从当前滚动位置续着走，不会回弹也不会打架。 */
  function easeOutCubic(t) { return 1 - Math.pow(1 - t, 3); }
  /* 起步慢、中段快、收尾慢：极米滚动时只有 20~30fps，一帧就是一大步。
     easeOutCubic 把 36% 的位移压在最后一帧的上一帧上（325px 里第一帧就要走
     117px），掉帧时看起来就是「先猛跳一下再挪」，还是割裂。
     两头缓的曲线把位移摊到每一帧，同样掉帧，肉眼却是匀速滑过去。 */
  function easeInOutSine(t) { return .5 - Math.cos(Math.PI * t) / 2; }
  /* 起手就快、尾段收住。时长只有 100ms 上下时，慢起步会让人以为「没反应」，
     所以兼容模式用这条而不是 easeInOutSine。 */
  function easeOutQuad(t) { return 1 - (1 - t) * (1 - t); }

  function clampNum(v, a, b) { return v < a ? a : (v > b ? b : v); }

  function animScroll(node, prop, to, dur) {
    var max = scrollMax(node, prop);
    if (!(max > 0)) return;
    to = clampNum(to, 0, max);
    /* 截图工具（无头 Edge + --virtual-time-budget）里 rAF 不推进，
       缓动永远停在第 0 帧，拍出来的页面「焦点动了、页面没滚」。
       ?instant=1 只给预览脚本用，真机上永远不会置这个标记。 */
    if (window.__possiInstantScroll) { node[prop] = to; return; }
    /* 兼容模式（原「低」）：短动画，不再瞬移。
       瞬移看着就是「跳」，而且那一帧要把整段新露出的区域一次画完
       （300px 条带压在一帧里）；拆成 7~8 帧，每帧只多画 40px，
       总绘制面积没变，但每帧压力小、观感连续。
       时长压到 60~120ms，按键到落位依然是「即刻」的感觉。
       2026-10-29 四轮：用户反馈兼容模式整体生硬（切屏、光标、滚动）。 */
    var lowFx = (document.body.getAttribute('data-fx') || '') === 'low';
    var st = node.__anim || (node.__anim = {});
    var prev = st[prop];
    /* 上一段还没滚完就又按了一下：这段要用「立刻起步」的曲线，
       否则每次连按都会在原地先顿一下（缓入段又从头算一遍）。 */
    var cont = !!(prev && prev.running);
    if (prev && prev.raf) cancelAnimationFrame(prev.raf);
    if (prev) prev.running = false;
    var from = node[prop];
    var span = to - from;
    if (Math.abs(span) < 1) return;
    /* 位移越大给的时间越长，最多 520ms。
       第一版是 120+span*0.3（325px 只有 217ms），极米实测这段动画只画出
       5 帧左右 —— 325px 分 5 步走，看起来就是「顿两下跳过去」。
       现在 325px≈359ms，同样的位移能画出十几帧，肉眼就是连续滑行；
       最远的跨屏也能在 520ms 内收住，不会慢吞吞。 */
    var ms = dur || Math.min(520, 180 + Math.abs(span) * 0.55);
    /* 性能优化档位（设置 → 性能优化）会改这个系数：
       流畅优先 0.62（动画更短）、画质优先 1.25（滑得更从容）。 */
    if (window.__possiEaseScale) ms = Math.min(680, ms * window.__possiEaseScale);
    /* 兼容模式再压一档，且放在系数之后覆盖 —— 本档已经是最省的形态，
       不该再被「画质优先 ×1.25」拉长。300px→112ms，60px→74ms。 */
    if (lowFx) {
      /* 位移还没一行字高就别动画了，直接落位：省下几帧，用户也看不出来 */
      if (Math.abs(span) < 8) { node[prop] = Math.round(to); return; }
      ms = Math.min(120, 64 + Math.abs(span) * 0.16);
    }
    var box = { raf: 0, t0: 0, last: from, running: true };
    st[prop] = box;
    var ease = lowFx ? easeOutQuad : (cont ? easeOutCubic : easeInOutSine);
    function step(ts) {
      if (st[prop] !== box) return;
      /* 外部改过位置（切屏重置 scrollTop、手指拖动）就自动让位 */
      if (Math.abs(node[prop] - box.last) > 6) { st[prop] = null; box.running = false; return; }
      if (!box.t0) box.t0 = ts;
      var p = (ts - box.t0) / ms;
      if (p > 1) p = 1;
      if (p < 0) p = 0;
      /* 2026-10-29：位置必须取整。小数 scrollTop/scrollLeft 是亚像素偏移，
         Chrome 没法复用已栅格化的 tile，每帧整屏重栅格化（Mali-G51 十几 ms 起）。
         取整后滚动只是移动已画好的图，成本差一个量级。 */
      node[prop] = Math.round(from + span * ease(p));
      box.last = node[prop];
      if (p < 1) box.raf = requestAnimationFrame(step);
      else box.running = false;
    }
    box.raf = requestAnimationFrame(step);
  }

  /* 找最近的「能纵向滚动」的祖先（首页/放映厅是 #screens，设置页是 .set-main…） */
  function scrollerOf(node) {
    /* 同一张卡的滚动祖先不会变：缓存到节点上，省掉每按一次方向键就沿祖先链
       getComputedStyle + scrollHeight 的一串布局读取（26ms 的 move 里有一部分在这里）。
       找到的滚动容器顺手记到沿途祖先上（如 .rail-track / .rows），同一行 /
       同一屏的其他卡下一键直接命中缓存，不用每张卡都重新爬一遍。 */
    var cached = node.__possiSc;
    if (cached && document.contains(cached)) return cached;
    var box = node.parentElement;
    var chain = [];
    while (box && box !== document.body && box !== document.documentElement) {
      var pc = box.__possiSc;
      if (pc && document.contains(pc)) {
        for (var c = 0; c < chain.length; c++) { try { chain[c].__possiSc = pc; } catch (e) {} }
        try { node.__possiSc = pc; } catch (e2) {}
        return pc;
      }
      var cs = getComputedStyle(box);
      if (/(auto|scroll)/.test(cs.overflowY) && box.scrollHeight > box.clientHeight + 4) {
        for (var k = 0; k < chain.length; k++) { try { chain[k].__possiSc = box; } catch (e3) {} }
        try { node.__possiSc = box; } catch (e4) {}
        return box;
      }
      chain.push(box);
      box = box.parentElement;
    }
    return null;
  }

  /* 滚动上限缓存：布局没变时 scrollHeight - clientHeight 是常量，但直接读会
     在上一帧焦点样式还没结算时强制一次 layout（真机纵向 move 里占 ~10ms）。
     用 layoutGen 标记 DOM 结构版本（MutationObserver + 切屏/窗口变化显式递增），
     连按时只在第一键算一次真实上限，后续键零强制布局；一旦分块插卡 / 切屏 /
     改窗口尺寸，版本变了立刻重算，不会把滚动范围卡在旧值上。 */
  var layoutGen = 0;
  function invalidateScroll() { layoutGen++; }
  if (typeof MutationObserver !== 'undefined') {
    try {
      new MutationObserver(function () { layoutGen++; }).observe(document.documentElement, {
        childList: true, subtree: true
      });
    } catch (e) {}
  }
  window.addEventListener('resize', invalidateScroll, false);

  function scrollMax(node, prop) {
    var st = node.__possiMax;
    var now = Date.now();
    if (st && st.gen === layoutGen && st.prop === prop && now - st.t < 600) return st.v;
    var v = prop === 'scrollTop'
      ? node.scrollHeight - node.clientHeight
      : node.scrollWidth - node.clientWidth;
    node.__possiMax = { prop: prop, v: v, t: now, gen: layoutGen };
    return v;
  }

  /* 根字号 = 舞台宽/100（1920 下 19.2px）。这里每次现读、不做缓存：
     fitRoot() 会被 resize / 改字号偏好两条路径调用，后者不触发 resize，
     缓存一份就等于「改了字号之后底部留白还是旧值」。而 scrollToEl 本来
     就要调 getBoundingClientRect（强制一次样式解析），多读一个 fontSize
     不增加flush次数。 */
  function remPx() {
    var fs = parseFloat(getComputedStyle(document.documentElement).fontSize);
    return fs > 0 ? fs : 16;
  }

  /* 顶栏是浮在页面上的，卡片滚到最上面会被它盖住：留出顶栏高度再判断 */
  function topInset(scrollerRect) {
    if (document.body.classList.contains('is-veiled')) return 10;
    var tb = document.querySelector('#stage .topbar');
    if (!tb) return 10;
    var tr = tb.getBoundingClientRect();
    if (tr.height < 8 || tr.bottom <= scrollerRect.top) return 10;
    return Math.max(10, tr.bottom - scrollerRect.top + 8);
  }

  function scrollToEl(el) {
    var rail = el.closest('.rail-track');
    /* 海报卡把父级一起滚入视口，保证卡下方的排名信息不被裁掉 */
    var target = el;
    if (el.classList && el.classList.contains('poster-card') &&
        el.parentElement && el.parentElement.classList.contains('poster-item')) {
      target = el.parentElement;
    }
    /* 设置页 / 源面板的行是「标题 + 控件」在上、「说明」整行铺在下面。
       焦点落在行尾的小按钮（配置 / 复制 / 刷新）上时，只把按钮滚进视野会让
       说明文字留在屏幕外 —— 用户按下键只看到按钮、看不到那行写了什么。
       这里把滚动目标提升到最近的整行，保证标题和说明一起进视野。 */
    if (!rail) {
      var rowEl = el.closest('.row');
      if (rowEl && (!target || target === el)) target = rowEl;
    }

    var r = target.getBoundingClientRect();

    /* 纵向：只补「差多少」，绝不整页顶一段。
       以前这里用 scrollIntoView({block:'nearest'})，Chrome 62 在
       「横向轨道 + 整页纵向滚动」这种嵌套容器里会整页顶一大段：
       首页按一下下键，hero 直接消失、一次跨两行，用户看到的就是「割裂」。 */
    var scroller = scrollerOf(target);
    if (scroller) {
      var sr = scroller.getBoundingClientRect();
      var padTop = topInset(sr);
      /* 底部留白默认为 12px；数据页可以写 data-pad-bot="2.4"（单位 rem）覆盖。
         音乐页要 2.4rem≈46px：scrollToEl 是「只补差不居中」，底部留白全靠它，
         留 12px 的话最后一行会贴着容器底边，「下面还有」这条唯一线索就没了。 */
      var padBot = 12;
      var pbAttr = scroller.getAttribute('data-pad-bot');
      if (pbAttr) padBot = parseFloat(pbAttr) * remPx();
      var bandTop = sr.top + padTop;
      var bandBot = sr.bottom - padBot;
      var dy = 0;
      /* 首页剧照区：焦点落到 hero 里的按钮（播放 / 加片单 / 声音）时，
         要看到的是「整张剧照」，不是一条压在裁切边缘上的按钮带。
         所以不按按钮自身补位移，而是把 hero 顶边对齐可视区顶边：
         #screens 已经滚到顶时 dy 会被 clamp 成 0，什么也不动。 */
      var hero = el.closest ? el.closest('.hero') : null;
      if (hero) {
        dy = hero.getBoundingClientRect().top - bandTop;
      } else if (r.height > bandBot - bandTop) dy = r.top - bandTop; /* 比可视区还高：贴顶 */
      else if (r.top < bandTop) dy = r.top - bandTop;           /* 被顶栏盖住 / 上方出界 */
      else if (r.bottom > bandBot) dy = r.bottom - bandBot;     /* 下方出界 */
      if (dy) animScroll(scroller, 'scrollTop', scroller.scrollTop + dy);
    }

    /* 横向：缓动到轨道正中（和原来 inline:'center' 落点一致，只是有过渡） */
    if (rail) {
      var rr = rail.getBoundingClientRect();
      var dx = (r.left + r.width / 2) - (rr.left + rr.width / 2);
      if (dx) animScroll(rail, 'scrollLeft', rail.scrollLeft + dx);
    }
  }

  function focus(el, opts) {
    opts = opts || {};
    /* 传选择器字符串也认 —— 以前 focus('.x .y') 会把字符串直接塞进 current，
       之后 document.contains(current) 在 Chrome 62 上直接抛 TypeError
       （"parameter 1 is not of type 'Node'"），整个关闭浮层的流程就断了。 */
    if (typeof el === 'string') el = scopeEl.querySelector(el) || document.querySelector(el);
    if (!el) return;
    if (el === current) {
      if (opts.scroll !== false) scrollToEl(el);
      return;
    }
    /* 真机实测：在切换 .is-focused 之后马上读 getBoundingClientRect /
       getComputedStyle，会强制把整页样式与布局同步刷新一遍（极米上 4~20ms/次）。
       所以把要用的几何信息全部提前到改类名之前读好：此时上一帧已经渲染完，
       读取几乎零成本；改完类名后只写样式，不做任何同步布局查询。 */
    var r = opts.rect || el.getBoundingClientRect();
    var br = getComputedStyle(el).borderTopLeftRadius;
    if (opts.scroll !== false) scrollToEl(el);
    if (current) current.classList.remove('is-focused');
    current = el;
    el.classList.add('is-focused');
    ringTo(el, r, br);
    document.dispatchEvent(new CustomEvent('focus:change', { detail: { el: el } }));
  }

  function clear() {
    if (current) current.classList.remove('is-focused');
    current = null;
    ringHide();
  }

  /* ---------------- 共享焦点环（仅兼容模式） ----------------
     样式见 fx.css 的 .focus-ring。设计取舍：
     · 只服务卡片类（poster-card / s-card）。按钮胶囊的焦点自带反色背景，
       再叠一个环反而花；它们继续走各自原有的样式。
     · 位置只写 transform（纯合成通道）；尺寸与圆角在切换瞬间设定，
       一次 layout，且 absolute 元素不进文档流，不进每帧预算。
     · 滚动中摘掉过渡（.is-tracking），否则框会拖在卡片后面。 */
  var ringEl = null;
  var ringShown = false;
  var ringScrolling = false;
  var ringTrackTimer = 0;
  var ringRaf = 0;
  var ringW = 0;
  var ringH = 0;
  var ringBR = '';
  var ringTf = '';

  function ringMode() {
    /* body.no-ring 是保险开关：真机上如果环的追踪反而拖慢滚动，
       加这个类就退回到「卡片自己缩放」的老样子，JS 也一并早退（零成本）。 */
    if (document.body.classList.contains('no-ring')) return false;
    return (document.body.getAttribute('data-fx') || '') === 'low';
  }

  function ringWanted(el) {
    if (!el || !el.classList || !ringMode()) return false;
    if (!document.contains(el)) return false;
    return el.classList.contains('poster-card') || el.classList.contains('s-card');
  }

  function ringHost() {
    if (!ringEl) {
      ringEl = document.createElement('div');
      ringEl.className = 'focus-ring';
      document.body.appendChild(ringEl);
    }
    return ringEl;
  }

  function ringHide() {
    if (ringEl) ringEl.classList.remove('is-on');
    ringShown = false;
  }

  /* 低档卡片的聚焦缩放倍率与变换原点（对应 CSS 原始规则）：
       · .poster-card：scale(1.07)，transform-origin: center bottom（screens.css:245）
         —— 向上长高，所以环的 y 要按整个高度差往上挪；
       · .s-card：scale(1.07)，默认 transform-origin: center center。
     焦点环是单个固定层，跟着一起 translate3d + scale 即可，
     不需要在换焦点时再读一次缩放后的布局。 */
  function ringCfg(el) {
    if (el && el.classList) {
      if (el.classList.contains('poster-card')) return { s: 1.07, ox: 0.5, oy: 1 };
      if (el.classList.contains('s-card')) return { s: 1.07, ox: 0.5, oy: 0.5 };
    }
    return { s: 1, ox: 0.5, oy: 0.5 };
  }

  /* 已聚焦且带缩放的卡片，getBoundingClientRect 返回的是放大后的框；
     按 CSS 的变换原点反推未缩放的原始框，才能保证焦点环与卡片严丝合缝。 */
  function rawRingRect(r, cfg) {
    if (cfg.s === 1) return r;
    var w = r.width / cfg.s;
    var h = r.height / cfg.s;
    return {
      left: r.left + w * cfg.ox * (cfg.s - 1),
      top: r.top + h * cfg.oy * (cfg.s - 1),
      width: w,
      height: h
    };
  }

  /* 把未缩放的原始框 + 缩放倍率/原点换算成环的宽高与 transform。
     环的 transform-origin 固定为 0 0，先平移到放大后框的左上角，再 scale。 */
  function ringBox(r, cfg) {
    var s = cfg.s;
    var w = Math.round(r.width);
    var h = Math.round(r.height);
    var x = Math.round(r.left - r.width * cfg.ox * (s - 1));
    var y = Math.round(r.top - r.height * cfg.oy * (s - 1));
    return {
      w: w, h: h,
      tf: 'translate3d(' + x + 'px,' + y + 'px,0)' + (s !== 1 ? ' scale(' + s + ')' : '')
    };
  }

  /* snap=true：贴上就不松开过渡（滚动用）；false：走滑动过渡（焦点切换用） */
  function ringPlace(el, snap, rect, preBr) {
    var rg = ringHost();
    var cfg = ringCfg(el);
    var r = rect || rawRingRect(el.getBoundingClientRect(), cfg);
    if (r.width < 2 || r.height < 2) { ringHide(); return; }
    /* 先把要读的样式读完，再统一写焦点环的样式：
       真机（极米 Chrome 62）实测，每写一次 style 再读一次布局都会触发一次
       全页样式/布局刷新；width/height/圆角在同一行卡片间根本不变，
       把它们缓存起来、只更新 transform。读属性优先用 focus() 在改类名之前
       预先取好的快照（rect / preBr），保证这里零布局查询。 */
    var br = preBr !== undefined ? preBr : getComputedStyle(el).borderTopLeftRadius;
    var first = !ringShown;
    if (snap || first) rg.classList.add('is-tracking');
    /* 换焦点时立即恢复可见：滚动淡出只针对「焦点不动、内容在滚」的情况 */
    clearTimeout(ringTrackTimer);
    if (ringScrolling) {
      ringScrolling = false;
      rg.classList.remove('is-scrolling');
    }
    var box = ringBox(r, cfg);
    var w = box.w;
    var h = box.h;
    if (ringW !== w) { ringW = w; rg.style.width = w + 'px'; }
    if (ringH !== h) { ringH = h; rg.style.height = h + 'px'; }
    if (br && ringBR !== br) { ringBR = br; rg.style.borderRadius = br; }
    var tf = box.tf;
    if (ringTf !== tf) { ringTf = tf; rg.style.transform = tf; }
    if (!ringShown) rg.classList.add('is-on');
    ringShown = true;
    if (first) {
      /* 读一次布局把环按到位再放开过渡，
         否则第一帧会从 (0,0) 滑过来（看起来像从右下角飞入） */
      void rg.offsetWidth;
      if (!snap) rg.classList.remove('is-tracking');
    }
  }

  function ringTo(el, rect, preBr) {
    if (!ringWanted(el)) { ringHide(); return; }
    ringPlace(el, false, rect, preBr);
  }

  /* 滚动时环淡出，停下来再定位。
     为什么不逐帧跟随：对照实验（极米真机）——环可见 36ms、环 display:none
     但 JS 仍在跑 34ms，两者一样差，说明成本在「每帧 getBoundingClientRect
     + 写 style」，不在绘制。之前不带环时滚动 p50 是 5ms。
     所以滚动期间只做一次 class 切换（淡出），零 rect 读取、零 style 写入。 */
  function ringTrack() {
    if (!ringShown || !ringEl) return;
    if (!ringMode()) { ringHide(); return; }
    if (!ringScrolling) {
      ringScrolling = true;
      ringEl.classList.add('is-scrolling');
    }
    clearTimeout(ringTrackTimer);
    ringTrackTimer = setTimeout(ringSettle, 130);
  }

  function ringSettle() {
    ringScrolling = false;
    if (!ringEl || !current || !ringMode()) return;
    if (!document.contains(current)) { ringHide(); return; }
    var r = current.getBoundingClientRect();
    if (r.width < 2 || r.height < 2) { ringHide(); return; }
    /* 统一走 ringPlace：它内部会把"已缩放后的框"还原成原始框，
       再按 ringScale 重新拼 translate3d + scale，尺寸/缓存口径一致 */
    ringPlace(current, true);
    requestAnimationFrame(function () { if (ringEl) ringEl.classList.remove('is-tracking'); });
  }

  /* scroll 不冒泡，但 capture 阶段能拿到所有滚动容器（首页 #screens、每行 rail-track） */
  window.addEventListener('scroll', function () {
    if (!ringShown) return;
    if (ringRaf) return;
    ringRaf = requestAnimationFrame(function () { ringRaf = 0; ringTrack(); });
  }, true);

  /* 切换特效档位后重新判断：非兼容模式直接收掉环 */
  function ringRefresh() {
    if (!ringMode()) { ringHide(); return; }
    if (current) ringTo(current);
  }

  function center(r) {
    return { x: r.left + r.width / 2, y: r.top + r.height / 2 };
  }

  function overlap(a, b, axis) {
    if (axis === 'y') {
      return Math.max(0, Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top));
    }
    return Math.max(0, Math.min(a.right, b.right) - Math.max(a.left, b.left));
  }

  /* curRail：当前焦点所在的那条横向轨道，由调用方算一次传进来。
     以前每次打分都重新 current.closest('.rail-track')，一屏 80 个候选就是
     80 次重复的祖先遍历 —— 同一帧里这个答案不会变。 */
  function scoreFor(el, dir, c, cc, rect, curRail) {
    var r = rect || el.getBoundingClientRect();
    var ec = center(r);
    var axis = (dir === 'up' || dir === 'down') ? 'y' : 'x';
    var primary;
    var secondary;

    if (dir === 'left') {
      if (r.right > c.left + 2) return null;
      /* 左右只在「同一视觉行」里找：垂直方向没有重叠就不算邻居，
         否则从海报行最右边按右键会跳到屏幕右上角的头像上 */
      if (overlap(c, r, 'y') <= 0) return null;
      primary = c.left - r.right;
      secondary = Math.abs(ec.y - cc.y);
    } else if (dir === 'right') {
      if (r.left < c.right - 2) return null;
      if (overlap(c, r, 'y') <= 0) return null;
      primary = r.left - c.right;
      secondary = Math.abs(ec.y - cc.y);
    } else if (dir === 'up') {
      if (r.bottom > c.top + 2) return null;
      primary = c.top - r.bottom;
      secondary = Math.abs(ec.x - cc.x);
    } else {
      if (r.top < c.bottom - 2) return null;
      primary = r.top - c.bottom;
      secondary = Math.abs(ec.x - cc.x);
    }
    if (primary < -2) return null;

    /* 水平/垂直偏差只作次要权重：权重过高会让「斜上方很远」的元素
       打败「正上方很近」的元素（例如从海报往上时被左上角状态胶囊抢走焦点） */
    var score = primary + secondary * 0.55 - overlap(c, r, axis) * 0.34;

    /* 同一行的兄弟卡片优先，避免视线跳行 */
    var sameRow = curRail && curRail === el.closest('.rail-track');
    if (sameRow) score -= 10;

    return score;
  }

  /* 横向轨道快速路径：同一 .rail-track 里卡片是按 DOM 顺序单排排列的，
     左右键只需要找当前卡前/后最近的一个可见可聚焦项，不必像 move() 那样
     把整页 80+ 个可聚焦元素的 rect 全量读一遍。
     真机实测（极米 Chrome 62）：一次 move() 里 collect() 要读 ~73 次
     getBoundingClientRect，主线程被同步布局查询占掉 30ms+，每按一次掉到 30fps；
     这里只读 2~3 次 rect，主线程耗时降到几毫秒。找不到时返回 null，
     交回原来的全量几何打分逻辑，行为保持不变。 */
  function railNeighbor(dir) {
    if (!current || !current.closest) return null;
    var rail = current.closest('.rail-track');
    if (!rail || !rail.contains(current)) return null;
    var nodes = rail.querySelectorAll(SEL);
    var idx = -1;
    for (var i = 0; i < nodes.length; i++) {
      if (nodes[i] === current) { idx = i; break; }
    }
    if (idx < 0) return null;
    var curR = current.getBoundingClientRect();
    if (curR.width < 2 || curR.height < 2) return null;
    var cc = curR.top + curR.height / 2;
    var step = dir === 'left' ? -1 : 1;
    for (var j = idx + step; j >= 0 && j < nodes.length; j += step) {
      var cand = nodes[j];
      if (cand.hasAttribute('data-nav-skip')) continue;
      var cr = cand.getBoundingClientRect();
      if (!isVisible(cand, cr)) continue;
      /* 只认与当前卡在同一视觉行的邻居（兼容轨道里夹了竖排小控件的情况） */
      if (cr.top > cc || cr.bottom < cc) continue;
      return { el: cand, rect: cr };
    }
    return null;
  }

  function move(dir) {
    if (!current || !document.contains(current) || !isVisible(current)) {
      var firsts = collect();
      if (!firsts.length) return false;
      focus(firsts[0].el);
      return true;
    }

    var custom = current.getAttribute('data-nav-' + dir);
    /* data-nav-xx="none" 是「这个方向彻底封死」，和滚动状态无关，先处理 */
    if (custom === 'none') return false;

    /* 硬 pin：data-nav-hard-<dir>。极少数规格落点（音乐页「末行 ↓ 进播放条」）
       不能被下面的 lockIn 拦住 —— 列表随时还能往下滚，所以那句
       `if (custom && !lockIn)` 永远不成立，焦点会按几何打分 wrap 回列表顶部。
       没写这个属性的页面行为与此前逐字节一致。 */
    if (custom && current.getAttribute('data-nav-hard-' + dir)) {
      var hard = scopeEl.querySelector(custom);
      if (hard && isVisible(hard)) { focus(hard); return true; }
    }

    /* 横向：先走同轨道 DOM 顺序的快速路径 */
    if (!custom && (dir === 'left' || dir === 'right')) {
      var near = railNeighbor(dir);
      if (near) { focus(near.el, { rect: near.rect }); return true; }
    }

    var pairs = collect();
    if (!pairs.length) return false;

    var c = null;
    var i;
    for (i = 0; i < pairs.length; i++) {
      if (pairs[i].el === current) { c = pairs[i].rect; break; }
    }
    if (!c) c = current.getBoundingClientRect();
    var cc = center(c);
    var best = null;
    var bestScore = Infinity;

    /* 这一屏还能不能往这个方向滚？
       海报墙滚了一段后按上键时，上方那行还在屏幕外，而顶栏导航是浮在内容
       之上的 —— 纯算几何距离，顶栏比上方那行「近」得多，焦点就被顶栏抢走，
       用户看到的是「按上不滚墙、光标直接跳到导航栏，再按一次才滚」。
       规则：只要还能滚，就只在滚动容器内部走；滚到顶（或到底）才把候选
       放开到容器外 —— 那时按上才是回顶栏导航。 */
    var sc = scrollerOf(current);
    var lockIn = false;
    if (sc && (dir === 'up' || dir === 'down')) {
      var maxTop = scrollMax(sc, 'scrollTop');
      lockIn = dir === 'up' ? sc.scrollTop > 4 : sc.scrollTop < maxTop - 4;
    }

    /* 页面自己写的 data-nav-up/down（放映厅首行回导航、设置页首行回侧栏）
       也遵守上面的规则：还能滚就先滚，别一步跨出容器。 */
    if (custom && !lockIn) {
      if (custom === 'none') return false;
      var target = scopeEl.querySelector(custom);
      if (target && isVisible(target)) {
        focus(target);
        return true;
      }
    }

    /* 当前焦点所在的横向轨道：下面给几十个候选打分时共用一个结果 */
    var curRail = current.closest('.rail-track');
    for (i = 0; i < pairs.length; i++) {
      var item = pairs[i];
      if (item.el === current) continue;
      if (lockIn && !sc.contains(item.el)) continue;
      var score = scoreFor(item.el, dir, c, cc, item.rect, curRail);
      if (score === null) continue;
      if (score < bestScore) {
        bestScore = score;
        best = item.el;
      }
    }

    if (!best) {
      /* 容器里上方已经没东西了（比如正停在第一行、滚动动画还没收尾）：
         先把这一屏补滚到顶，下一次按上才回导航栏 */
      if (lockIn && dir === 'up') {
        animScroll(sc, 'scrollTop', 0);
        return true;
      }
      return false;
    }
    focus(best);
    return true;
  }

  function activate() {
    if (!current) return false;
    current.click();
    return true;
  }

  function refresh(preferred) {
    var items = all();
    if (!items.length) {
      clear();
      return;
    }
    if (current && items.indexOf(current) !== -1) return;
    var el = null;
    if (preferred) el = scopeEl.querySelector(preferred);
    if (!el || items.indexOf(el) === -1) el = items[0];
    focus(el, { scroll: false });
  }

  /* 鼠标 / 触屏预览时同步焦点（电视端无副作用） */
  document.addEventListener('pointerover', function (e) {
    if (e.pointerType && e.pointerType !== 'mouse') return;
    var el = e.target.closest(SEL);
    if (el && isVisible(el)) focus(el, { scroll: false });
  });

  /* 点击后把焦点停到被点元素上 */
  document.addEventListener('click', function (e) {
    var el = e.target.closest(SEL);
    if (el) focus(el, { scroll: false });
  });

  return {
    setScope: setScope,
    focus: focus,
    clear: clear,
    invalidateScroll: invalidateScroll,
    move: move,
    activate: activate,
    refresh: refresh,
    all: all,
    current: function () { return current; },
    /* 切特效档位后调用：兼容模式要重新摆环，其它档位直接收掉 */
    ringRefresh: ringRefresh,
    debug: function (dir) {
      if (!current) return [];
      var c = current.getBoundingClientRect();
      var cc = center(c);
      var curRail = current.closest('.rail-track');
      return all().filter(function (el) { return el !== current; }).map(function (el) {
        var s = scoreFor(el, dir || 'down', c, cc, null, curRail);
        var r = el.getBoundingClientRect();
        return {
          label: (el.getAttribute('data-id') || el.className || el.tagName) + '',
          score: s === null ? null : Math.round(s),
          rect: [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)]
        };
      }).sort(function (a, b) {
        if (a.score === null) return 1;
        if (b.score === null) return -1;
        return a.score - b.score;
      }).slice(0, 8);
    }
  };
})();
