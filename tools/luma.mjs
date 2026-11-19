// 读 PNG（8bit RGB/RGBA，非隔行），算每行平均亮度，找纵向突变
// 用法: node tools/luma.mjs <png> [csvOut]
import fs from 'fs';
import zlib from 'zlib';

const file = process.argv[2];
const csv = process.argv[3];
const buf = fs.readFileSync(file);
if (buf.readUInt32BE(0) !== 0x89504e47) { console.log('NOT_PNG'); process.exit(1); }
let off = 8, w = 0, h = 0, bd = 0, ct = 0, idat = [];
while (off < buf.length) {
  const len = buf.readUInt32BE(off);
  const type = buf.toString('ascii', off + 4, off + 8);
  const data = buf.subarray(off + 8, off + 8 + len);
  if (type === 'IHDR') { w = data.readUInt32BE(0); h = data.readUInt32BE(4); bd = data[8]; ct = data[9]; }
  else if (type === 'IDAT') idat.push(data);
  else if (type === 'IEND') break;
  off += 12 + len;
}
if (bd !== 8) { console.log('UNSUPPORTED bitdepth ' + bd); process.exit(1); }
const ch = ct === 6 ? 4 : ct === 2 ? 3 : ct === 0 ? 1 : 0;
if (!ch) { console.log('UNSUPPORTED colortype ' + ct); process.exit(1); }
const raw = zlib.inflateSync(Buffer.concat(idat));
const stride = w * ch;
const out = Buffer.alloc(h * stride);
let p = 0;
for (let y = 0; y < h; y++) {
  const ft = raw[p++];
  const row = raw.subarray(p, p + stride); p += stride;
  const prev = y > 0 ? out.subarray((y - 1) * stride, y * stride) : Buffer.alloc(stride);
  const cur = out.subarray(y * stride, (y + 1) * stride);
  for (let x = 0; x < stride; x++) {
    const a = x >= ch ? cur[x - ch] : 0, b = prev[x], c = x >= ch ? prev[x - ch] : 0;
    let v = row[x];
    if (ft === 1) v += a; else if (ft === 2) v += b; else if (ft === 3) v += ((a + b) >> 1);
    else if (ft === 4) { const pp = a + b - c, pa = Math.abs(pp - a), pb = Math.abs(pp - b), pc = Math.abs(pp - c); v += (pa <= pb && pa <= pc) ? a : (pb <= pc ? b : c); }
    cur[x] = v & 255;
  }
}
const luma = new Array(h).fill(0);
for (let y = 0; y < h; y++) {
  let s = 0, n = 0;
  for (let x = 0; x < w; x += 4) {
    const i = y * stride + x * ch;
    s += ch === 1 ? out[i] : 0.299 * out[i] + 0.587 * out[i + 1] + 0.114 * out[i + 2];
    n++;
  }
  luma[y] = s / n;
}
const jumps = [];
for (let y = 2; y < h - 2; y++) {
  const d = Math.abs((luma[y + 2] + luma[y + 1]) / 2 - (luma[y - 1] + luma[y - 2]) / 2);
  jumps.push({ y, pct: +(100 * y / h).toFixed(1), jump: +d.toFixed(2), luma: +luma[y].toFixed(1) });
}
console.log(`FILE ${file} ${w}x${h} ch=${ch}`);
jumps.sort((a, b) => b.jump - a.jump).slice(0, 12).forEach(j =>
  console.log(`  y=${String(j.y).padStart(4)}  ${String(j.pct).padStart(5)}%  dLuma=${String(j.jump).padStart(6)}  luma=${j.luma}`));
if (csv) fs.writeFileSync(csv, luma.map((v, y) => `${y},${v.toFixed(1)}`).join('\n'));
