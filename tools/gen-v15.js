const fs = require('fs');
const base = 'C:/Users/siche/Desktop/Possi_V1.3_备份_20261028_1856/';
const pic = 'data:image/png;base64,' + fs.readFileSync(base + 'tools/srv8899/cover.png').toString('base64');
const wav = fs.readFileSync(base + 'tools/silence30.txt', 'utf8').trim();
const LRC = [
  '[00:00.50]男：月色被打捞起',
  '[00:03.50]女：云开了结局',
  '[00:07.00]合：如传世的青花瓷自顾自美丽',
  '[00:11.00]男：你眼带笑意',
  '[00:15.00]女：色白花青的锦鲤跃然于碗底',
  '[00:19.00]合：临摹宋体落款时却惦记着你',
  '[00:23.00]男：在瓶底书汉隶仿前朝的飘逸',
  '[00:27.00]女：就当我为遇见你伏笔',
  '[00:31.00]合：天青色等烟雨 而我在等你'
].join('\\n');
const js = `(function () {
  function qs(u) {
    var o = {};
    String(u).replace(/[?&]([^=&]+)=([^&]*)/g, function (_, k, v) {
      try { o[k] = decodeURIComponent(v); } catch (e) { o[k] = v; }
      return '';
    });
    return o;
  }
  function S(id, name, artist, album) {
    return { id: id, name: name, artist: artist, album: album,
      pic_id: 'p' + id, url_id: 'u' + id, lyric_id: 'l' + id,
      source: 'netease', duration: 269000 };
  }
  var SONGS = [S('1', '青花瓷', '周杰伦', '我很忙'), S('2', '晴天', '周杰伦', '叶惠美')];
  var LRC = '${LRC}';
  var PIC = '${pic}';
  var AUDIO = '${wav}';
  var ORIG = window.PossiAPI;
  window.PossiAPI = {
    httpText: function (url) {
      var t = qs(url).types;
      if (t === 'search') return Promise.resolve(JSON.stringify(SONGS));
      if (t === 'url') return Promise.resolve(JSON.stringify({ url: AUDIO }));
      if (t === 'pic') return Promise.resolve(JSON.stringify({ url: PIC }));
      if (t === 'lyric') return Promise.resolve(JSON.stringify({ lyric: LRC }));
      return ORIG ? ORIG.httpText(url) : Promise.reject(new Error('no net'));
    }
  };
  try { window.PossiMusic.setPlaySrc('auto'); } catch (e) {}
  window.Possi.go('music');
  window.Possi.musicSearch('青花瓷');
  return new Promise(function (res) {
    var tries = 0;
    var timer = setInterval(function () {
      tries++;
      var row = document.querySelector('#screen-music .mz-song[data-i="0"]');
      if (row) {
        clearInterval(timer);
        window.Focus.focus(row);
        window.Focus.activate();
        setTimeout(function () {
          window.Possi.musicLyric();
          setTimeout(function () {
            var ov = document.getElementById('overlay-lyric');
            var head = document.querySelector('.lc2-head');
            var on = document.querySelector('.lc-line.is-on');
            var male = document.querySelector('.lc-line.is-male');
            var female = document.querySelector('.lc-line.is-female');
            var cv = document.getElementById('lc2-wave');
            var wavePx = 0;
            try {
              var g2 = cv.getContext('2d');
              var d2 = g2.getImageData(0, Math.max(0, cv.height - 30), cv.width, 30).data;
              for (var i2 = 3; i2 < d2.length; i2 += 4) if (d2[i2] > 4) wavePx++;
            } catch (e2) {}
            var lit = document.querySelectorAll('.lc-line');
            var visible = 0;
            for (var q = 0; q < lit.length; q++) {
              var r = lit[q].getBoundingClientRect();
              if (r.bottom > 0 && r.top < window.innerHeight) visible++;
            }
            res(JSON.stringify({
              resting: ov ? ov.className.indexOf('is-resting') >= 0 : null,
              headOpacity: head ? getComputedStyle(head).opacity : 'none',
              headRect: head ? Math.round(head.getBoundingClientRect().top) : -1,
              onFont: on ? getComputedStyle(on).fontSize + '/' + getComputedStyle(on).fontWeight : 'none',
              onColor: on ? getComputedStyle(on).color : 'none',
              offColor: male ? getComputedStyle(male).color : 'none',
              femaleColor: female ? getComputedStyle(female).color : 'none',
              align: on ? getComputedStyle(on).textAlign || getComputedStyle(document.getElementById('lc-scroll')).textAlign : 'none',
              rightInsetPct: on ? ((window.innerWidth - on.getBoundingClientRect().right) / window.innerWidth * 100).toFixed(1) : '-',
              visibleLines: visible,
              waveAlphaPx: wavePx,
              canvasH: cv ? cv.height : -1,
              playing: window.Possi.musicState().playing,
              lineIdx: window.Possi.musicState().line
            }));
          }, 6500);
        }, 2500);
        return;
      }
      if (tries > 20) { clearInterval(timer); res('no-rows'); }
    }, 1000);
  });
})()
`;
fs.writeFileSync(base + 'tools/_v15.js', js);
console.log('written ' + js.length);
