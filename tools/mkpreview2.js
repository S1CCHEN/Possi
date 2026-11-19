// 生成带唱片的版面预览：盒子定位与生产 CSS 完全一致，便于核对造型与落点
const fs = require('fs');
const path = 'C:/Users/siche/Desktop/Possi_V1.3_备份_20261028_1856/web/js/app.js';
const src = fs.readFileSync(path, 'utf8');
const m = src.match(/function armSVG\(\) \{([\s\S]*?)\n  \}\n/);
const svg = new Function(m[1])();
const inner = svg.replace('<svg ', '<svg style="width:100%;height:100%;overflow:visible" ');
const html = `<!doctype html><html><body style="margin:0;background:#5c6672;display:flex;align-items:center;justify-content:center;height:100vh">
<div style="position:relative;width:560px;height:560px">
  <div style="position:absolute;left:0;top:0;width:100%;height:100%;border-radius:50%;background:radial-gradient(circle,#1a1a1f 0%,#0d0d11 60%,#15151a 100%)"></div>
  <div style="position:absolute;left:50%;top:50%;width:54%;height:54%;transform:translate(-50%,-50%);border-radius:50%;background:linear-gradient(135deg,#fff 0 50%,#9ad2e8 50% 100%)"></div>
  <div style="position:absolute;top:-40%;left:40%;width:48%;height:56%">${inner}</div>
</div></body></html>`;
fs.writeFileSync('C:/Users/siche/Desktop/Possi_V1.3_备份_20261028_1856/tools/arm-layout.html', html);
console.log('layout preview written');
