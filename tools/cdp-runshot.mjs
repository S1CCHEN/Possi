// 同一条 CDP 连接：先执行表达式（等 Promise），再立刻截图。用法：
//   node cdp-runshot.mjs <exprFile> <targetId> <port> <outfile>
import fs from 'fs';
const exprFile = process.argv[2], targetId = process.argv[3], port = process.argv[4], out = process.argv[5];
const src = fs.readFileSync(exprFile, 'utf8');
const ws = new WebSocket(`ws://127.0.0.1:${port}/devtools/page/${targetId}`);
let id = 0; const pend = new Map();
const send = (m, p) => new Promise(res => { const i = ++id; pend.set(i, res); ws.send(JSON.stringify({ id: i, method: m, params: p || {} })); });
ws.addEventListener('message', ev => { const m = JSON.parse(ev.data); if (m.id && pend.has(m.id)) { pend.get(m.id)(m.result || {}); pend.delete(m.id); } });
const limit = parseInt(process.env.CDP_TIMEOUT_MS || '90000', 10);
const guard = setTimeout(() => { console.log('TIMEOUT'); process.exit(1); }, limit);
await new Promise(r => ws.addEventListener('open', r));
await send('Page.enable');
const r = await send('Runtime.evaluate', { expression: src, returnByValue: true, awaitPromise: true });
if (r.exceptionDetails) console.log('EXCEPTION ' + JSON.stringify(r.exceptionDetails).slice(0, 300));
else console.log(String(r.result && r.result.value));
const shot = await send('Page.captureScreenshot', { format: 'png' });
if (shot.data) { fs.writeFileSync(out, Buffer.from(shot.data, 'base64')); console.log('SAVED ' + out); }
else console.log('NO_SHOT');
clearTimeout(guard);
process.exit(0);
