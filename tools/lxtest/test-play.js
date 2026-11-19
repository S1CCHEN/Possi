/* 关键验证：内置接口拿不到直链的歌，wy 自定义源能不能补上 */
const fs = require('fs');
const path = require('path');
const https = require('https');
const http = require('http');
const zlib = require('zlib');

const ROOT = path.join(__dirname, '..', '..');
const SRC_DIR = 'C:/D/迅雷下载/【软件】CeruMusic 电脑端全能音乐神器/lxmusic_source-master';
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36';

const win = {};
win.window = win;
win.crypto = require('crypto').webcrypto;
win.console = { log() {}, warn() {}, error() {} };
win.document = { getElementsByTagName: () => [{ innerText: '' }], createElement: () => ({ style: {} }), addEventListener: () => {} };
win.setTimeout = setTimeout; win.clearTimeout = clearTimeout;

win.PossiAPI = {
  httpRequest(method, url, headersJson, body, timeout, cb) {
    let headers = {};
    try { headers = JSON.parse(headersJson || '{}'); } catch (e) {}
    go(method, url, headers, body, timeout, 0, cb);
  }
};
function go(method, url, headers, body, timeout, hop, cb) {
  let u; try { u = new URL(url); } catch (e) { return cb('bad url'); }
  const lib = u.protocol === 'https:' ? https : http;
  const req = lib.request({
    method, hostname: u.hostname, port: u.port || (u.protocol === 'https:' ? 443 : 80),
    path: u.pathname + u.search, headers, timeout: (timeout || 20) * 1000, rejectUnauthorized: false
  }, (res) => {
    const loc = res.headers.location;
    if (loc && res.statusCode >= 300 && res.statusCode < 400 && hop < 5) {
      res.resume(); return go(method, new URL(loc, url).toString(), headers, body, timeout, hop + 1, cb);
    }
    const cs = []; res.on('data', c => cs.push(c));
    res.on('end', () => {
      let buf = Buffer.concat(cs);
      const enc = (res.headers['content-encoding'] || '').toLowerCase();
      try {
        if (enc === 'gzip') buf = zlib.gunzipSync(buf);
        else if (enc === 'deflate') buf = zlib.inflateSync(buf);
        else if (enc === 'br') buf = zlib.brotliDecompressSync(buf);
      } catch (e) {}
      cb(null, res.statusCode, JSON.stringify(res.headers), buf.toString('utf8'));
    });
  });
  req.on('error', e => cb(e.message));
  req.on('timeout', () => { req.destroy(); cb('timeout'); });
  if (body) req.write(body);
  req.end();
}
process.on('unhandledRejection', () => {});

function loadMod(file, name) {
  const code = fs.readFileSync(path.join(ROOT, 'web', 'js', file), 'utf8');
  return new Function('window', 'globalThis', code + '\nreturn window.' + name + ';')(win, win);
}
loadMod('lx-crypto.js', 'PossiLxCrypto');
const LX = loadMod('lx-runtime.js', 'PossiLx');

function plain(url, timeout = 15000) {
  return new Promise((res, rej) => {
    win.PossiAPI.httpRequest('GET', url, '{"User-Agent":"' + UA + '"}', '', 15,
      (e, st, h, t) => e ? rej(new Error(e)) : res(t));
  });
}

async function main() {
  console.log('=== 载入音源 ===');
  for (const f of ['monster.js', '小熊猫音源1.1.2.js', '野花音源.js']) {
    const p = path.join(SRC_DIR, f);
    if (!fs.existsSync(p)) continue;
    const r = await LX.loadScript({ id: f, name: f, code: fs.readFileSync(p, 'utf8') });
    console.log((r.ok ? '  OK ' : '  x  ') + f + (r.ok ? ' -> ' + r.sources.map(s => s.key).join(',') : ' : ' + r.error));
  }
  console.log('可用: ' + LX.availableSources().map(s => s.key).join(' '));

  /* 找一批歌：内置接口搜到，但 url 拿不到 */
  const kws = ['周杰伦 稻香', '陈奕迅 富士山下', 'Taylor Swift Anti-Hero', '林俊杰 江南', '五月天 倔强'];
  const rows = [];
  for (const kw of kws) {
    let list;
    try {
      const t = await plain('https://music-api.gdstudio.xyz/api.php?types=search&source=netease&name=' +
        encodeURIComponent(kw) + '&count=3&pages=1');
      list = JSON.parse(t);
    } catch (e) { continue; }
    for (const s of (list || []).slice(0, 2)) {
      let inner = '';
      try {
        const t2 = await plain('https://music-api.gdstudio.xyz/api.php?types=url&source=netease&id=' +
          s.url_id + '&br=320');
        const o = JSON.parse(t2);
        inner = o.url || '';
      } catch (e) {}
      rows.push({ kw, name: s.name, artist: (s.artist || []).join('/'), songmid: s.url_id, inner });
    }
  }

  console.log('\n=== 内置接口直链情况 ===');
  for (const r of rows) {
    console.log('  ' + (r.inner ? '有' : '无') + '  ' + r.name + ' - ' + r.artist +
      '  [' + r.songmid + ']');
  }

  const missing = rows.filter(r => !r.inner);
  if (!missing.length) {
    console.log('\n（这批歌内置接口都能拿到直链，换一批再试）');
    return;
  }

  console.log('\n=== 用 wy 自定义源补 ' + missing.length + ' 首 ===');
  for (const r of missing) {
    try {
      const got = await LX.musicUrl('wy', {
        songmid: r.songmid, songId: r.songmid, id: r.songmid,
        name: r.name, singer: r.artist, title: r.name,
        albumName: '', albumId: '', source: 'wy'
      }, '320k');
      console.log('  ✓ ' + r.name + '  [' + got.type + '] ' + got.url.slice(0, 90));
    } catch (e) {
      console.log('  ✗ ' + r.name + '  ' + e.message.slice(0, 140));
    }
  }
}

main().catch(e => console.error('崩了', e));
