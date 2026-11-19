// 用法: node tools/cdp-eval.mjs <port> <file1.js> [file2.js ...]
// 依次求值每个文件（文件内容必须是一个完整表达式，IIFE 直接返回值即可），
// 每个之间等 1.5 秒；最后一个之前若给了 --wait=NN 可自定义等待。
import fs from 'fs';

const port = process.argv[2];
const files = process.argv.slice(3).filter(a => !a.startsWith('--'));
const waitArg = process.argv.find(a => a.startsWith('--wait='));
const waitMs = waitArg ? Number(waitArg.split('=')[1]) : 1500;

async function getTarget() {
  for (let i = 0; i < 10; i++) {
    try {
      const r = await fetch(`http://127.0.0.1:${port}/json`);
      const list = await r.json();
      const p = list.filter(x => x.type === 'page' && /android_asset/.test(x.url))[0]
        || list.filter(x => x.type === 'page')[0];
      if (p) return p.id;
    } catch (e) { /* retry */ }
    await new Promise(r => setTimeout(r, 500));
  }
  return '';
}

// 复用一条 WS 多轮求值：每次 reconnect 都可能被 adb forward 的抖动打断
function makeSession(targetId) {
  const ws = new WebSocket(`ws://127.0.0.1:${port}/devtools/page/${targetId}`);
  let nextId = 0;
  const pending = new Map();
  let opened = false;
  ws.addEventListener('message', (ev) => {
    const m = JSON.parse(ev.data);
    if (m.id && pending.has(m.id)) { pending.get(m.id)(m.result || {}); pending.delete(m.id); }
  });
  ws.addEventListener('error', () => {
    pending.forEach(fn => fn({ error: 'WSERR' }));
    pending.clear();
  });
  const ready = new Promise((res, rej) => {
    ws.addEventListener('open', () => { opened = true; res(); });
    setTimeout(() => { if (!opened) rej(new Error('open timeout')); }, 8000);
  });
  return {
    ready,
    evaluate(expression) {
      return new Promise((resolve) => {
        const id = ++nextId;
        pending.set(id, (r) => {
          if (r.error) return resolve(r.error);
          if (r.exceptionDetails) return resolve('EXC ' + (r.exceptionDetails.exception && r.exceptionDetails.exception.description || r.exceptionDetails.text));
          resolve(r.result ? String(r.result.value) : 'NORESULT');
        });
        ws.send(JSON.stringify({ id, method: 'Runtime.evaluate', params: { expression, returnByValue: true, awaitPromise: true } }));
        setTimeout(() => { if (pending.has(id)) { pending.delete(id); resolve('TIMEOUT'); } }, 20000);
      });
    },
    close() { try { ws.close(); } catch (e) {} }
  };
}

function evaluateOnce(targetId, expression) {
  return new Promise((resolve) => {
    const ws = new WebSocket(`ws://127.0.0.1:${port}/devtools/page/${targetId}`);
    let done = false;
    const finish = (v) => { if (!done) { done = true; try { ws.close(); } catch (e) {} resolve(v); } };
    ws.addEventListener('open', () => {
      ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate', params: { expression, returnByValue: true, awaitPromise: true } }));
    });
    ws.addEventListener('message', (ev) => {
      const m = JSON.parse(ev.data);
      if (m.id === 1) {
        const r = m.result || {};
        if (r.exceptionDetails) return finish('EXC ' + (r.exceptionDetails.exception && r.exceptionDetails.exception.description || r.exceptionDetails.text));
        return finish(r.result ? String(r.result.value) : 'NORESULT');
      }
    });
    ws.addEventListener('error', () => finish('WSERR'));
    setTimeout(() => finish('TIMEOUT'), 20000);
  });
}

const target = await getTarget();
if (!target) { console.log('NO_TARGET'); process.exit(1); }
let session;
try {
  session = makeSession(target);
  await session.ready;
} catch (e) {
  // 开不出长连接就退回每次新建（老办法）
  for (const f of files) {
    console.log(`[${f}] ` + await evaluateOnce(target, fs.readFileSync(f, 'utf8')));
    if (files.indexOf(f) < files.length - 1) await new Promise(r => setTimeout(r, waitMs));
  }
  process.exit(0);
}
for (const f of files) {
  const out = await session.evaluate(fs.readFileSync(f, 'utf8'));
  console.log(`[${f}] ${out}`);
  if (files.indexOf(f) < files.length - 1) await new Promise(r => setTimeout(r, waitMs));
}
session.close();
process.exit(0);
