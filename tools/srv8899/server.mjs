import http from 'http';
import fs from 'fs';
import path from 'path';
const dir = process.argv[2] || '.';
const mime = { '.mp4': 'audio/mp4', '.m4a': 'audio/mp4', '.mp3': 'audio/mpeg', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png' };
http.createServer((req, res) => {
  const rel = decodeURIComponent(req.url.split('?')[0]).replace(/^\//, '') || 'a.mp4';
  const p = path.join(dir, rel);
  fs.readFile(p, (e, d) => {
    if (e) { res.writeHead(404); res.end('not found'); return; }
    res.writeHead(200, {
      'Content-Type': mime[path.extname(p).toLowerCase()] || 'application/octet-stream',
      'Access-Control-Allow-Origin': '*',
      'Accept-Ranges': 'bytes',
      'Content-Length': d.length
    });
    res.end(d);
  });
}).listen(8898, '0.0.0.0', () => console.log('mock srv up on 8899'));
