// CDP: inject a stub before page scripts run, then reload, then evaluate a
// collection expression. Usage:
//   node cdp-bootstub.mjs <targetId> <port> <stubFile> <evalFile> [waitMs]
import fs from 'fs';

const targetId = process.argv[2];
const port = process.argv[3] || '9350';
const stubFile = process.argv[4];
const evalFile = process.argv[5];
const waitMs = parseInt(process.argv[6] || '25000', 10);
if (!targetId || !stubFile || !evalFile) {
  console.log('usage: node cdp-bootstub.mjs <targetId> <port> <stubFile> <evalFile> [waitMs]');
  process.exit(1);
}
const stubSrc = fs.readFileSync(stubFile, 'utf8');
const evalSrc = fs.readFileSync(evalFile, 'utf8');

const ws = new WebSocket(`ws://127.0.0.1:${port}/devtools/page/${targetId}`);
let id = 0;
const pending = {};
function send(method, params) {
  return new Promise((res, rej) => {
    const mid = ++id;
    pending[mid] = { res, rej };
    ws.send(JSON.stringify({ id: mid, method, params }));
  });
}
let finished = false;
function finish(code, out) {
  if (finished) return;
  finished = true;
  if (out) console.log(out);
  try { ws.close(); } catch (e) {}
  setTimeout(() => process.exit(code), 150);
}
const limit = parseInt(process.env.CDP_TIMEOUT_MS || '60000', 10) || 60000;
setTimeout(() => finish(1, 'TIMEOUT'), limit);

ws.addEventListener('message', (ev) => {
  const m = JSON.parse(ev.data);
  if (m.id && pending[m.id]) {
    if (m.error) pending[m.id].rej(new Error(JSON.stringify(m.error)));
    else pending[m.id].res(m.result);
    delete pending[m.id];
  }
});
ws.addEventListener('error', (e) => finish(1, 'WS ERROR ' + (e.message || String(e))));
ws.addEventListener('open', async () => {
  try {
    await send('Page.enable', {});
    await send('Runtime.enable', {});
    await send('Page.addScriptToEvaluateOnNewDocument', { source: stubSrc });
    await send('Page.reload', { ignoreCache: true });
    await new Promise(r => setTimeout(r, waitMs));
    const r = await send('Runtime.evaluate', {
      expression: evalSrc, returnByValue: true, awaitPromise: true
    });
    if (r.exceptionDetails) finish(1, 'EXCEPTION ' + JSON.stringify(r.exceptionDetails).slice(0, 600));
    else finish(0, String(r.result && r.result.result && r.result.result.value));
  } catch (e) {
    finish(1, 'ERR ' + (e.message || String(e)));
  }
});
