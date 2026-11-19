const fs = require('fs');
const sec = parseInt(process.argv[2] || '30', 10);
const sr = 8000, n = sr * sec;
const buf = Buffer.alloc(44 + n * 2);
buf.write('RIFF', 0); buf.writeUInt32LE(36 + n * 2, 4); buf.write('WAVE', 8);
buf.write('fmt ', 12); buf.writeUInt32LE(16, 16); buf.writeUInt16LE(1, 20);
buf.writeUInt16LE(1, 22); buf.writeUInt32LE(sr, 24); buf.writeUInt32LE(sr * 2, 28);
buf.writeUInt16LE(2, 32); buf.writeUInt16LE(16, 34);
buf.write('data', 36); buf.writeUInt32LE(n * 2, 40);
fs.writeFileSync('C:/Users/siche/Desktop/Possi_V1.3_备份_20261028_1856/tools/silence30.txt',
  'data:audio/wav;base64,' + buf.toString('base64'));
console.log('ok ' + sec + 's');
