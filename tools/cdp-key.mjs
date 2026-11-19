// 往页面里注入脚本（Runtime.evaluate），再发一次可信 Enter 键。
// 为什么不直接 new KeyboardEvent：合成事件不触发浏览器默认行为，
// 而真机遥控的 Enter 是可信事件 —— 有些差异（比如 focus-on-click）只在可信路径出现。
// 用法: node tools/cdp-key.mjs <targetId> <port>
import process from 'process';

const targetId = process.argv[2];
const port = process.argv[3] || '9444';
if (!targetId) { console.log('usage: node cdp-key.mjs <targetId> [port]'); process.exit(1); }

const ws = new WebSocket(`ws://127.0.0.1:${port}/devtools/page/${targetId}`);
let id = 0;
const pending = new Map();
function send(method, params) {
  return new Promise((res) => {
    const mid = ++id;
    pending.set(mid, res);
    ws.send(JSON.stringify({ id: mid, method, params: params || {} }));
  });
}
ws.addEventListener('message', (ev) => {
  const m = JSON.parse(ev.data);
  if (m.id && pending.has(m.id)) { pending.get(m.id)(m.result); pending.delete(m.id); }
});
ws.addEventListener('open', async () => {
  await send('Runtime.enable');
  // 先装探针
  const fs = await import('fs');
  const js1 = fs.readFileSync('.tmp/_x1.js', 'utf8');
  const expr = '(function(){try { return (' + 'new Function(' + JSON.stringify(js1) + '))(); } catch(e){ return "ERR " + (e.message || e); } })()';
  const r1 = await send('Runtime.evaluate', { expression: expr, returnByValue: true });
  console.log('install:', JSON.stringify(r1.result && r1.result.value));
  // 可信 Enter：先按下，180ms 后抬起（真机遥控就是这么个节奏）
  if (!process.env.SKIP_KEY) {
    await send('Input.dispatchKeyEvent', { type: 'keyDown', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13, nativeVirtualKeyCode: 13 });
    await new Promise(r => setTimeout(r, 180));
    await send('Input.dispatchKeyEvent', { type: 'keyUp', key: 'Enter', code: 'Enter', windowsVirtualKeyCode: 13, nativeVirtualKeyCode: 13 });
    console.log('key sent');
  } else {
    console.log('key skipped');
  }
  await new Promise(r => setTimeout(r, 1600));
  const js2 = fs.readFileSync('.tmp/_x2.js', 'utf8');
  const expr2 = '(function(){try { return (' + 'new Function(' + JSON.stringify(js2) + '))(); } catch(e){ return "ERR " + (e.message || e); } })()';
  const r2 = await send('Runtime.evaluate', { expression: expr2, returnByValue: true });
  console.log('probe:', JSON.stringify(r2.result && r2.result.value, null, 1));
  process.exit(0);
});
setTimeout(() => { console.log('timeout'); process.exit(1); }, 20000);
