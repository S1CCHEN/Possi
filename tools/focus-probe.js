setTimeout(function () {
  var out = [];
  try {
    out.push('Focus=' + (typeof window.Focus));
    if (typeof window.Focus === 'undefined') throw new Error('Focus missing');

    function dump(el) {
      var r = el.getBoundingClientRect();
      var cs = getComputedStyle(el);
      return {
        cls: (el.className || '') + '',
        act: el.getAttribute('data-action') || '',
        rect: [Math.round(r.left), Math.round(r.top), Math.round(r.width), Math.round(r.height)],
        op: cs.opacity, pe: cs.pointerEvents
      };
    }

    var scr = document.querySelector('#stage .screens');
    // 复现用户截图：把首页滚动到 hero 被裁一半的位置
    var targetScroll = 495;
    if (scr) { scr.scrollTop = targetScroll; }
    out.push('screens scrollTop=' + (scr ? Math.round(scr.scrollTop) : 'n/a') + ' (want ' + targetScroll + ')');

    var rows = document.querySelectorAll('#screen-home .rail');
    out.push('rails=' + rows.length);
    var cards = document.querySelectorAll('#screen-home .rail-track .poster-card');
    out.push('poster-cards=' + cards.length);

    function step(label, startEl, times, dir) {
      dir = dir || 'up';
      out.push('=== ' + label + ' ===');
      Focus.focus(startEl, { scroll: false });
      out.push('  start=' + JSON.stringify(dump(startEl)));
      out.push('  -- candidates for ' + dir.toUpperCase() + ' --');
      Focus.debug(dir).forEach(function (d) {
        out.push('    ' + d.label + ' score=' + d.score + ' rect=' + d.rect.join(','));
      });
      for (var i = 0; i < times; i++) {
        var ok = Focus.move(dir);
        var cur = Focus.current();
        out.push('  move' + i + ' ok=' + ok + ' -> ' + (cur ? (cur.className + '').split(' ')[0] + '[' + (cur.getAttribute('data-action') || '') + '] rect=' + [Math.round(cur.getBoundingClientRect().left), Math.round(cur.getBoundingClientRect().top), Math.round(cur.getBoundingClientRect().width), Math.round(cur.getBoundingClientRect().height)].join(',') : 'null'));
      }
      out.push('  scrollTop now=' + (scr ? Math.round(scr.scrollTop) : 'n/a'));
    }

    if (cards.length >= 7) {
      // 第 1 行第 1 张
      step('A. row1 col1 UP', cards[0], 4);
      // 第 2 行第 1 张（豆瓣行）
      var row2 = document.querySelectorAll('#screen-home .rail')[1];
      var row2card = row2 ? row2.querySelector('.poster-card') : null;
      if (row2card) step('B. row2 col1 UP', row2card, 4);
      // 播放按钮往下能不能回到海报行
      var play = document.querySelector('.hero-actions .btn-play');
      if (play) step('C. hero play DOWN', play, 3, 'down');
      // 第 1 行最右一张按右键（行尾不能卡死）
      var row1cards = document.querySelectorAll('#screen-home .rail')[0].querySelectorAll('.poster-card');
      step('D. row1 last RIGHT', row1cards[row1cards.length - 1], 2, 'right');
    } else {
      out.push('NOT ENOUGH CARDS');
    }
  } catch (e) {
    out.push('ERROR ' + (e && e.message ? e.message : e));
  }

  var pre = document.createElement('pre');
  pre.id = 'fprobe';
  pre.textContent = 'FPROBE[' + JSON.stringify(out) + ']ENDFP';
  document.body.appendChild(pre);
}, 3200);
