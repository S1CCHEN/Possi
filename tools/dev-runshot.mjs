// 真机 WebView：跑表达式 + 截图（一条 CDP 连接）。用法：
//   node dev-runshot.mjs <port> <exprFile> <out.png>
import fs from 'fs';

const port = process.argv[2];
const exprFile = process.argv[3];
const out = process.argv[4] || 'shots/dev.png';

async function targetPage() {
  const list = await (await fetch(`http://127.0.0.1:${port}/json`)).json();
  return list.filter(x => x.type === 'page' && /android_asset/.test(x.url))[0]
    || list.filter(x => x.type === 'page')[0];
}

function connect(page) {
  const ws = new WebSocket(`ws://127.0.0.1:${port}/devtools/page/${page.id}`);
  let id = 0;
  const pending = new Map();
  ws.addEventListener('message', ev => {
    const m = JSON.parse(ev.data);
    if (m.id && pending.has(m.id)) { pending.get(m.id)(m.result || {}); pending.delete(m.id); }
  });
  const send = (method, params) => new Promise(res => {
    const i = ++id; pending.set(i, res);
    ws.send(JSON.stringify({ id: i, method, params: params || {} }));
  });
  const open = new Promise(res => ws.addEventListener('open', res));
  return { ws, send, open };
}

let page = await targetPage();
if (!page) { console.log('NO_TARGET'); process.exit(1); }
console.log('TARGET ' + page.url);

let c = connect(page);
await c.open;
await c.send('Page.enable');
const src = fs.readFileSync(exprFile, 'utf8');
const r = await c.send('Runtime.evaluate', {
  expression: src, returnByValue: true, awaitPromise: true, userGesture: true
});
if (r.exceptionDetails) console.log('EXC ' + JSON.stringify(r.exceptionDetails).slice(0, 400));
else console.log('RES ' + String(r.result && r.result.value));

// 截图：连丢了就重连重试（投影仪空闲会把页面挂起）
await c.send('Page.bringToFront');
console.log('OVL ' + await c.send('Runtime.evaluate', { expression:
  "(function(){var o=[].slice.call(document.querySelectorAll('.overlay'));return JSON.stringify(o.map(function(x){return x.id+':'+getComputedStyle(x).display+':'+(x.className.indexOf('is-open')>=0)}))})()",
  returnByValue: true }).then(r=>String(r.result&&r.result.value)));
const withTimeout = (p, ms) => Promise.race([p, new Promise(r => setTimeout(() => r({ __timeout: true }), ms))]);
let ok = false;
for (let i = 0; i < 3 && !ok; i++) {
  try {
    await new Promise(res => setTimeout(res, 350));
    if (i) { try { c.ws.close(); } catch (e) {} c = connect(page); await c.open; await c.send('Page.enable'); }
    const shot = await withTimeout(c.send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false }), 6000);
    if (shot.__timeout) { console.log('SHOT_TIMEOUT'); continue; }
    if (shot.data) {
      fs.writeFileSync(out, Buffer.from(shot.data, 'base64'));
      console.log('SAVED ' + out + ' ' + fs.statSync(out).size);
      ok = true;
    } else console.log('NO_DATA ' + JSON.stringify(shot).slice(0, 160));
  } catch (e) { console.log('SHOT_ERR ' + String(e).slice(0, 160)); }
}
process.exit(0);
