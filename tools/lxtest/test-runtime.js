/* 用真实洛雪音源脚本测运行时：能否加载、能否注册源、能否真的拿到播放地址 */
const fs = require('fs');
const path = require('path');
const https = require('https');
const http = require('http');
const zlib = require('zlib');

const ROOT = path.join(__dirname, '..', '..');
const SRC_DIR = 'C:/D/迅雷下载/【软件】CeruMusic 电脑端全能音乐神器/lxmusic_source-master';

/* ---------- 造浏览器环境 ---------- */
const win = {};
win.window = win;
win.crypto = require('crypto').webcrypto;
win.console = console;
win.document = {
  getElementsByTagName: () => [{ innerText: '' }],
  createElement: () => ({ style: {} }),
  addEventListener: () => {}
};
win.setTimeout = setTimeout;
win.clearTimeout = clearTimeout;
win.Promise = Promise;

/* 原生 HTTP 桥：模拟 PossiAPI.httpRequest(method,url,headersJson,body,timeout,cb)
   rejectUnauthorized:false 对应 Android 侧 Net.installTrustAll() 的兜底 */
win.PossiAPI = {
  httpRequest(method, url, headersJson, body, timeout, cb) {
    let headers = {};
    try { headers = JSON.parse(headersJson || '{}'); } catch (e) {}
    send(method, url, headers, body, timeout, 0, cb);
  }
};

/* Android 的 HttpURLConnection 默认跟随重定向，这里也要跟上，
   否则源脚本会把 301 当成失败（长青音源就是这么被打崩的） */
function send(method, url, headers, body, timeout, hop, cb) {
  let u;
  try { u = new URL(url); } catch (e) { return cb('URL 不合法: ' + url); }
  const lib = u.protocol === 'https:' ? https : http;
  const req = lib.request({
    method, hostname: u.hostname, port: u.port || (u.protocol === 'https:' ? 443 : 80),
    path: u.pathname + u.search, headers,
    timeout: (timeout || 20) * 1000, rejectUnauthorized: false
  }, (res) => {
    const loc = res.headers.location;
    if (loc && res.statusCode >= 300 && res.statusCode < 400 && hop < 5) {
      res.resume();
      return send(method, new URL(loc, url).toString(), headers, body, timeout, hop + 1, cb);
    }
    const chunks = [];
    res.on('data', c => chunks.push(c));
    res.on('end', () => {
      let buf = Buffer.concat(chunks);
      const enc = (res.headers['content-encoding'] || '').toLowerCase();
      try {
        if (enc === 'gzip') buf = zlib.gunzipSync(buf);
        else if (enc === 'deflate') buf = zlib.inflateSync(buf);
        else if (enc === 'br') buf = zlib.brotliDecompressSync(buf);
      } catch (e) {}
      const hdr = {};
      for (const k of Object.keys(res.headers)) hdr[k] = res.headers[k];
      cb(null, res.statusCode, JSON.stringify(hdr), buf.toString('utf8'));
    });
  });
  req.on('error', e => cb(e.message));
  req.on('timeout', () => { req.destroy(); cb('timeout'); });
  if (body) req.write(body);
  req.end();
}

/* 脚本内部可能有没接住的 rejection（比如主动 reject 一个更新提示），
   浏览器里只是警告，Node 里会直接杀进程，这里兜住 */
process.on('unhandledRejection', (e) => {
  console.log('  [脚本内部未处理] ' + ((e && e.message) || e));
});

function loadMod(file, exportName) {
  const code = fs.readFileSync(path.join(ROOT, 'web', 'js', file), 'utf8');
  const fn = new Function('window', 'globalThis', code + '\nreturn window.' + exportName + ';');
  return fn(win, win);
}
loadMod('lx-crypto.js', 'PossiLxCrypto');
const LX = loadMod('lx-runtime.js', 'PossiLx');

const DEFAULT_FILES = [
  '小熊猫音源1.1.2.js',
  '野花音源.js',
  'monster.js',
  '长青SVIP音源 v1.0.0.js',
  '星空源 v1.1.js',
  '六音自定义源.js'
];

async function main() {
  console.log('运行时 LX_VERSION =', LX.LX_VERSION, '\n');

  const files = process.argv.slice(2).length ? process.argv.slice(2) : DEFAULT_FILES;
  let okCount = 0, badCount = 0;

  for (const f of files) {
    const p = path.join(SRC_DIR, f);
    if (!fs.existsSync(p)) { console.log('[跳过] ' + f + '（文件不存在）\n'); continue; }
    const code = fs.readFileSync(p, 'utf8');
    console.log('=== ' + f + '  (' + (code.length / 1024).toFixed(0) + ' KB) ===');
    const t0 = Date.now();
    const script = { id: 'test-' + f, name: f, code, enabled: true };
    let r;
    try {
      r = await LX.loadScript(script);
    } catch (e) {
      console.log('  加载抛异常: ' + e.message + '\n');
      badCount++;
      continue;
    }
    const ms = Date.now() - t0;
    if (!r.ok) {
      console.log('  x ' + r.error + '  (' + ms + 'ms)\n');
      badCount++;
      continue;
    }
    okCount++;
    console.log('  OK ' + script.name + (script.version ? ' ' + script.version : '') + '  (' + ms + 'ms)');
    console.log('     源: ' + r.sources.map(s =>
      s.key + '[' + (s.qualitys || []).join('|') + ']').join('  ') + '\n');
  }

  console.log('--- 汇总 ---');
  console.log('可加载 ' + okCount + ' / 失败 ' + badCount);
  const avail = LX.availableSources();
  console.log('可用源: ' + (avail.length
    ? avail.map(s => s.key + '×' + s.count).join('  ')
    : '（无）'));

  /* ---------- 真调 musicUrl ---------- */
  if (process.env.LX_TEST_PLAY) {
    const [key, songmid, name, singer] = process.env.LX_TEST_PLAY.split('|');
    console.log('\n=== 试取播放地址 ' + key + ' / ' + (name || songmid) + ' ===');
    try {
      const r = await LX.musicUrl(key, {
        songmid, songId: songmid, id: songmid, hash: songmid,
        name: name || '', singer: singer || '', title: name || '',
        albumName: '', albumId: '', source: key
      }, '320k');
      console.log('  OK [' + r.type + '] by ' + r.by);
      console.log('  ' + r.url.slice(0, 180));
    } catch (e) {
      console.log('  x ' + e.message);
    }
  }
}

main().catch(e => { console.error('测试崩了:', e); process.exit(1); });
