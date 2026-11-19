// 通过 Chrome DevTools Protocol 查询极米 WebView 的页面状态
const TARGET_ID = process.argv[2] || '3acbcca6-b7aa-4e3e-ab92-fcfeb9631278';
const WS = `ws://127.0.0.1:9333/devtools/page/${TARGET_ID}`;

const expr = `(function(){
  function info(sel){
    var e = document.querySelector(sel);
    if (!e) return sel + ': (missing)';
    var r = e.getBoundingClientRect();
    var cs = getComputedStyle(e);
    return sel + ': ' + Math.round(r.width) + 'x' + Math.round(r.height)
      + ' @' + Math.round(r.left) + ',' + Math.round(r.top)
      + ' display=' + cs.display + ' opacity=' + cs.opacity + ' vis=' + cs.visibility;
  }
  var out = [];
  out.push('title=' + document.title);
  out.push('url=' + location.href);
  out.push('body.children=' + document.body.children.length);
  out.push('html.len=' + document.documentElement.innerHTML.length);
  out.push('body.class=' + document.body.className);
  out.push('body.theme=' + (document.body.getAttribute('data-theme') || ''));
  ['#stage','#screen-home','#screen-home .hero','#screen-home .hero-bg',
   '#screen-home .home-wall','#screen-home .rows','.boot','#splash','.topbar',
   '#screen-home .rail','.poster-card'].forEach(function(s){ out.push(info(s)); });
  return out.join('\\n');
})()`;

console.log('connecting', WS);
const ws = new WebSocket(WS);
let done = false;

function finish(code) {
  if (done) return;
  done = true;
  try { ws.close(); } catch (e) {}
  setTimeout(() => process.exit(code), 150);
}

ws.addEventListener('open', () => {
  console.log('OPEN');
  ws.send(JSON.stringify({ id: 1, method: 'Runtime.enable', params: {} }));
  setTimeout(() => {
    ws.send(JSON.stringify({
      id: 2, method: 'Runtime.evaluate',
      params: { expression: expr, returnByValue: true, awaitPromise: false }
    }));
  }, 300);
});

ws.addEventListener('message', (ev) => {
  const msg = JSON.parse(ev.data);
  if (msg.id === 2) {
    const v = msg.result && msg.result.result && msg.result.result.value;
    console.log('--- STATE ---');
    console.log(v !== undefined ? v : JSON.stringify(msg.result));
    finish(0);
  }
  if (msg.method === 'Runtime.exceptionThrown') {
    console.log('EXC', JSON.stringify(msg.params.exceptionDetails).slice(0, 300));
  }
  if (msg.method === 'Runtime.consoleAPICalled') {
    const a = (msg.params.args || []).map(x => x.value).join(' ');
    console.log('CONSOLE[' + msg.params.type + ']', a);
  }
});

ws.addEventListener('error', (e) => { console.log('WS ERROR', e.message || String(e)); finish(1); });
ws.addEventListener('close', () => { console.log('CLOSED'); finish(0); });
setTimeout(() => { console.log('TIMEOUT'); finish(1); }, 9000);
