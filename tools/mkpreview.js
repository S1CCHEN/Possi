// 从 app.js 里取出 armSVG()，生成一张放大预览页，便于快速迭代造型
const fs = require('fs');
const path = 'C:/Users/siche/Desktop/Possi_V1.3_备份_20261028_1856/web/js/app.js';
const src = fs.readFileSync(path, 'utf8');
const m = src.match(/function armSVG\(\) \{([\s\S]*?)\n  \}\n/);
if (!m) { console.error('armSVG not found'); process.exit(1); }
const fn = new Function(m[1]);
const svg = fn();
const html = `<!doctype html><html><body style="margin:0;background:#6f7a86;display:flex;align-items:center;justify-content:center;height:100vh">
<div style="width:560px;height:653px">${svg.replace('<svg ', '<svg style="width:100%;height:100%;overflow:visible" ')}</div>
</body></html>`;
fs.writeFileSync('C:/Users/siche/Desktop/Possi_V1.3_备份_20261028_1856/tools/arm-preview.html', html);
console.log('preview written, svg ' + svg.length + ' chars');
