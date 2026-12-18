/* ==========================================================================
   旧内核兼容层（Chrome < 84）
   目标机型：极米投影仪 XGIMI TV（Android 8.0 / WebView Chrome 62）
   Chrome 62 的 CSS 解析器会直接丢掉 `gap` 声明（flex 要 84+、grid 要 66+），
   导致所有间距归零（海报紧贴、胶囊粘在一起）。
   css/gap-compat.css 里是构建时生成的兜底规则：
     grid 容器 -> grid-gap，flex 容器 -> 子项 margin，靠 .no-flexgap 生效。
   只要能测出 flex gap 可用，就说明内核 >= 84，grid gap 自然也支持，无需兜底。
   ========================================================================== */
(function () {
  'use strict';

  function flexGapSupported() {
    try {
      var d = document.createElement('div');
      d.style.cssText = 'display:flex;gap:10px;position:absolute;left:-9999px;top:0;width:100px';
      d.innerHTML = '<i style="width:10px;flex:none"></i><i style="width:10px;flex:none"></i>';
      document.body.appendChild(d);
      var a = d.children[0].getBoundingClientRect();
      var b = d.children[1].getBoundingClientRect();
      var gap = Math.round(b.left - a.right);
      document.body.removeChild(d);
      return gap >= 9;
    } catch (e) {
      return true;
    }
  }

  var NEED_FALLBACK = false;
  try {
    if (!flexGapSupported()) {
      document.documentElement.classList.add('no-flexgap');
      NEED_FALLBACK = true;
    }
  } catch (e) {}

  /* ==========================================================================
     裸文本子项兜底
     gap-compat.css 的 flex 规则写的是 `> *:not(:last-child)`，只能命中元素。
     像 [图标][文字] 这种把文字直接写在容器里的，文字是一个匿名 flex 项，
     选择器命不中 —— 结果就是最后一对永远贴死（电视上「☐ 外观」「▶ 播放」
     「头像 Possi 用户」全是这个毛病，模拟器上 gap 正常所以看不出来）。
     这里把这类容器里的裸文本包成 <span>，兜底规则就能生效。
     只在 .no-flexgap（Chrome < 84）下跑，新内核完全不受影响。
     ========================================================================== */
  if (NEED_FALLBACK) {
    var SEL_CACHE = null;

    /* 规则形如 `.no-flexgap .sh-user > *:not(:last-child) { margin-right: ... }`。
       注意 Chrome 62 序列化时会把 `> *` 缩成 `> `（语义等价），
       所以这里必须容错 `*` 可有可无，不能拿字符串死比。 */
    var RE_FLEX = /^\.no-flexgap\s+([\s\S]+?)\s*>\s*(?:\*\s*)?:\s*not\(\s*:\s*last-child\s*\)/i;

    function flexSelectors() {
      if (SEL_CACHE) return SEL_CACHE;
      var out = [];
      var sheets = document.styleSheets || [];
      for (var i = 0; i < sheets.length; i++) {
        var rules = null;
        try { rules = sheets[i].cssRules; } catch (e) { rules = null; }
        if (!rules) continue;
        for (var j = 0; j < rules.length; j++) {
          var sel = rules[j].selectorText;
          if (!sel) continue;
          var m = RE_FLEX.exec(String(sel));
          if (!m) continue;
          var base = m[1].replace(/^\s+|\s+$/g, '');
          if (base && out.indexOf(base) < 0) out.push(base);
        }
      }
      SEL_CACHE = out;
      return out;
    }

    /* 按「基座选择器里最后一个类名」给规则分桶（.sh-user / .hud-pill / .poster-foot…）。
       以前每个新增节点都要对 120 多条规则逐条 matches()：设置页 / 搜索页一次
       innerHTML 重绘几百个节点就是几万次选择器匹配，Chrome 62 上重绘要卡一下。
       分桶后一个节点只测自己 classList 命中的那 1~3 条规则，结果完全一致。 */
    var SEL_INDEX = null;
    function flexIndex() {
      if (SEL_INDEX) return SEL_INDEX;
      var list = flexSelectors();
      var idx = { any: [] };
      for (var i = 0; i < list.length; i++) {
        var sel = list[i];
        var re = /\.([A-Za-z0-9_-]+)/g;
        var m, last = '';
        while ((m = re.exec(sel))) last = m[1];
        if (!last) { idx.any.push(sel); continue; }
        (idx[last] || (idx[last] = [])).push(sel);
      }
      SEL_INDEX = idx;
      return idx;
    }

    function matchesList(el, fn, list) {
      for (var i = 0; i < list.length; i++) {
        try { if (fn.call(el, list[i])) return true; } catch (e) {}
      }
      return false;
    }

    function matchesAny(el, idx) {
      var fn = el.matches || el.webkitMatchesSelector || el.msMatchesSelector;
      if (!fn) return false;
      var cls = el.classList;
      if (cls && cls.length) {
        for (var c = 0; c < cls.length; c++) {
          var bucket = idx[cls[c]];
          if (bucket && matchesList(el, fn, bucket)) return true;
        }
      }
      return idx.any.length ? matchesList(el, fn, idx.any) : false;
    }

    /* 把容器里的裸文本包成 span。纯文字容器（没有元素子项）不用管，
       它本来就不需要间距。 */
    function wrapText(el) {
      var hasEl = false;
      var texts = [];
      for (var n = el.firstChild; n; n = n.nextSibling) {
        if (n.nodeType === 1) hasEl = true;
        else if (n.nodeType === 3 && n.nodeValue && n.nodeValue.replace(/\s+/g, '')) {
          texts.push(n);
        }
      }
      if (!hasEl || !texts.length) return;
      for (var i = 0; i < texts.length; i++) {
        var t = texts[i];
        var sp = document.createElement('span');
        sp.className = 'fx-gap-t';
        /* 首尾空白交给 margin 处理，避免和 gap 叠加出双倍间距 */
        sp.textContent = t.nodeValue.replace(/^\s+|\s+$/g, '');
        el.replaceChild(sp, t);
      }
    }

    function scan(root) {
      var list = flexSelectors();
      if (!list.length || !root) return;
      var idx = flexIndex();
      if (root.nodeType === 1 && matchesAny(root, idx)) wrapText(root);
      if (!root.querySelectorAll) return;
      var kids = root.querySelectorAll('*');
      for (var i = 0; i < kids.length; i++) {
        if (matchesAny(kids[i], idx)) wrapText(kids[i]);
      }
    }

    function boot() {
      scan(document.body);
      if (!window.MutationObserver) return;
      /* 应用是整屏 innerHTML 重绘的，所以盯着新增子树做增量处理。
         包完的 span 不会再命中选择器，不会自我循环。 */
      var mo = new MutationObserver(function (muts) {
        for (var i = 0; i < muts.length; i++) {
          var added = muts[i].addedNodes;
          for (var j = 0; j < added.length; j++) {
            if (added[j].nodeType === 1) scan(added[j]);
          }
        }
      });
      mo.observe(document.body, { childList: true, subtree: true });
    }

    if (document.readyState === 'loading') {
      document.addEventListener('DOMContentLoaded', boot);
    } else {
      boot();
    }
  }
})();
