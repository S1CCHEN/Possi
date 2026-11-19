// Run a JS expression (read from a file, to dodge shell quoting) inside a
// device WebView over the Chrome DevTools Protocol.
// usage: node tools/cdp-run.mjs <exprFile> <targetId> [port]
import fs from 'fs';

const exprFile = process.argv[2];
const targetId = process.argv[3];
const port = process.argv[4] || '9333';
if (!exprFile || !targetId) {
  console.log('usage: node cdp-run.mjs <exprFile> <targetId> [port]');
  process.exit(1);
}

const expr = fs.readFileSync(exprFile, 'utf8');
const ws = new WebSocket(`ws://127.0.0.1:${port}/devtools/page/${targetId}`);
let done = false;
function finish(code) {
  if (done) return;
  done = true;
  try { ws.close(); } catch (e) {}
  setTimeout(() => process.exit(code), 150);
}

ws.addEventListener('open', () => {
  ws.send(JSON.stringify({ id: 1, method: 'Runtime.enable', params: {} }));
  setTimeout(() => {
    ws.send(JSON.stringify({
      id: 2,
      method: 'Runtime.evaluate',
      params: { expression: expr, returnByValue: true, awaitPromise: true }
    }));
  }, 250);
});

ws.addEventListener('message', (ev) => {
  const m = JSON.parse(ev.data);
  if (m.id === 2) {
    if (m.result && m.result.exceptionDetails) {
      console.log('EXCEPTION ' + JSON.stringify(m.result.exceptionDetails).slice(0, 600));
    } else {
      const v = m.result && m.result.result && m.result.result.value;
      console.log(typeof v === 'string' ? v : JSON.stringify(v));
    }
    finish(0);
  }
});
ws.addEventListener('error', (e) => { console.log('WS ERROR ' + (e.message || String(e))); finish(1); });
const limit = parseInt(process.env.CDP_TIMEOUT_MS || '12000', 10) || 12000;
setTimeout(() => { console.log('TIMEOUT'); finish(1); }, limit);
