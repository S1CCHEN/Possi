// 在 Node 里跑 web/js/music.js：用 fetch 冒充原生桥，验证搜索/直链/歌词/封面
// 用法：node music-harness.mjs
import fs from 'fs';
import vm from 'vm';

const code = fs.readFileSync('../web/js/music.js', 'utf8');

function httpText(url, ua, timeoutSec) {
  const ac = new AbortController();
  const t = setTimeout(() => ac.abort(), (timeoutSec || 18) * 1000);
  return fetch(url, {
    signal: ac.signal,
    headers: {
      'User-Agent': ua || 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0',
      'Referer': 'https://music.163.com/'
    }
  }).then(async r => {
    const txt = await r.text();
    if (!r.ok) throw new Error('HTTP ' + r.status);
    return txt;
  }).finally(() => clearTimeout(t));
}

const win = { PossiAPI: { httpText } };
const ctx = vm.createContext({ window: win, console, setTimeout, clearTimeout, Promise, fetch, encodeURIComponent, decodeURIComponent, JSON, Number, String, Object, Array, Math, Date, RegExp, Error });
vm.runInContext(code, ctx);
const PM = win.PossiMusic;

const songs = process.argv.slice(2).length ? process.argv.slice(2) : ['晴天', '青花瓷', '孤勇者', '起风了', '演员'];
const rows = [];

for (const q of songs) {
  const row = { q };
  let t = Date.now();
  let list;
  try {
    list = await PM.search(q);
    row.searchMs = Date.now() - t;
    row.n = list.length;
    row.top = list.slice(0, 3).map(s => `${s.name}/${s.artist}/${s.source}`).join(' | ');
  } catch (e) {
    row.searchErr = e.message;
    rows.push(row); continue;
  }
  const s = list[0];
  if (!s) { rows.push(row); continue; }

  t = Date.now();
  try {
    const u = await PM.url(s);
    row.urlMs = Date.now() - t;
    row.via = PM.lastUrlInfo().via;
    row.host = String(u).split('/')[2];
    // 只验证可下载性（Range 取 1 字节）
    const head = await fetch(u, { headers: { Range: 'bytes=0-0' }, signal: AbortSignal.timeout(9000) });
    row.audio = head.status + ' ' + (head.headers.get('content-type') || '');
  } catch (e) {
    row.urlMs = Date.now() - t;
    row.urlErr = String(e.message || e).slice(0, 110);
  }

  t = Date.now();
  try {
    const lr = await PM.lyric(s);
    row.lyricMs = Date.now() - t;
    row.lrc = (lr.lrc || '').split('\n').length + '行';
  } catch (e) {
    row.lyricErr = String(e.message || e).slice(0, 50);
  }

  t = Date.now();
  try {
    const pic = await PM.pic(s);
    row.picMs = Date.now() - t;
    row.pic = pic ? String(pic).slice(0, 60) : '(空)';
  } catch (e) {
    row.picErr = String(e.message || e).slice(0, 50);
  }
  rows.push(row);
}

console.log(JSON.stringify(rows, null, 1));
