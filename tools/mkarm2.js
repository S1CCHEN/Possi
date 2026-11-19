const fs = require('fs');
const base = 'C:/Users/siche/Desktop/Possi_V1.3_备份_20261028_1856/';
const src = fs.readFileSync(base + 'web/js/app.js', 'utf8');
const m = src.match(/function armSVG\(\) \{([\s\S]*?)\n  \}\n/);
const svg = new Function(m[1])();
const pic = 'data:image/png;base64,' + fs.readFileSync(base + 'tools/srv8899/cover.png').toString('base64');
// 340px 唱片盒（34rem @12.8），完全复刻生产 CSS 的几何
function stage(rot, label) {
  return `<div style="position:relative;width:340px;height:340px;margin:20px 60px">
  <div style="position:absolute;inset:0;border-radius:50%;background:repeating-radial-gradient(circle at 50% 50%, rgba(255,255,255,.028) 0, rgba(255,255,255,.028) 1px, rgba(255,255,255,0) 1px, rgba(255,255,255,0) 7px), radial-gradient(circle at 50% 50%, #1c1c20 0%, #0b0b0d 55%, #1a1a1f 100%);box-shadow:0 30px 70px rgba(0,0,0,.65)"></div>
  <div style="position:absolute;left:18%;top:18%;width:64%;height:64%;border-radius:50%;background-image:url('${pic}');background-size:cover;box-shadow:0 0 0 .4rem rgba(0,0,0,.5)"></div>
  <div style="position:absolute;left:41%;top:41%;width:11.5%;height:11.5%;border-radius:50%;background:#08080a"></div>
  <div style="position:absolute;left:0;top:-30%;width:100%;height:130%;transform:rotate(${rot}deg);transform-origin:50% 3.85%">${svg.replace('<svg ', '<svg style="display:block;width:100%;height:100%" ')}</div>
  <div style="position:absolute;left:0;bottom:-30px;width:100%;text-align:center;color:#fff;font:12px sans-serif">${label}</div>
</div>`;
}
const html = `<!doctype html><html><body style="margin:0;background:#8a4a1e;display:flex;padding:60px 20px">
${stage(0, '播放（落针）')}${stage(-27, '暂停（抬起）')}
</body></html>`;
fs.writeFileSync(base + 'tools/arm-states.html', html);
console.log('ok');
