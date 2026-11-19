/* 把 npm 的 qrcode 核心打包成浏览器可直接用的一个文件（只留字节模式，去掉 dijkstra 分段优化）。
   产物：web/js/qrcode.js  暴露 window.PossiQR.matrix(text, ecLevel) -> {size, data:Uint8Array}

   用法： node tools/build-qrcode.mjs
   依赖： C:/Users/siche/.workbuddy-ai/binaries/node/workspace/node_modules/qrcode
*/
import fs from 'node:fs';
import path from 'node:path';

const SRC = 'C:/Users/siche/.workbuddy-ai/binaries/node/workspace/node_modules/qrcode/lib/core';
const OUT = path.resolve('web/js/qrcode.js');

const MODULES = [
  'utils', 'version-check', 'regex', 'error-correction-level', 'mode',
  'bit-buffer', 'bit-matrix', 'alignment-pattern', 'finder-pattern',
  'mask-pattern', 'error-correction-code', 'galois-field', 'polynomial',
  'reed-solomon-encoder', 'version', 'format-info', 'byte-data', 'qrcode'
];

let out = '';
out += '/* Possi · QR 编码器（vendor: node-qrcode 核心，MIT License / Kazuhiko Arase, Ryan Day）\n';
out += '   只保留字节模式：二维码里编的是局域网地址，纯 ASCII，不需要数字/汉字分段优化。\n';
out += '   由 tools/build-qrcode.mjs 生成，不要手改。 */\n';
out += 'window.PossiQR = (function () {\n';
out += "  'use strict';\n";
out += '  var __defs = {};\n  var __cache = {};\n';
out += '  function __req(name) {\n';
out += "    name = String(name).replace(/^\\.\\//, '');\n";
out += '    if (__cache[name]) return __cache[name].exports;\n';
out += '    var m = { exports: {} };\n';
out += '    __cache[name] = m;\n';
out += '    __defs[name](m, m.exports, __req);\n';
out += '    return m.exports;\n';
out += '  }\n';

for (const name of MODULES) {
  const code = fs.readFileSync(path.join(SRC, name + '.js'), 'utf8');
  out += `\n  __defs['${name}'] = function (module, exports, require) {\n`;
  out += code.split('\n').map((l) => (l ? '    ' + l : l)).join('\n');
  out += '\n  };\n';
}

// segments 替身：只用字节模式
out += `
  __defs['segments'] = function (module, exports, require) {
    var ByteData = require('byte-data');
    function wrap(data) { return [new ByteData(data)]; }
    module.exports = {
      fromArray: function (arr) { return arr; },
      rawSplit: wrap,
      fromString: function (data) { return wrap(data); }
    };
  };
`;

out += `
  var QRCore = __req('qrcode');
  var EC = __req('error-correction-level');

  /* 返回 { size, bits: Uint8Array(size*size) }，bits 里 1 = 黑块。
     ecLevel: 'L' | 'M' | 'Q' | 'H'，默认 M（屏幕上 15% 容错够用，尺寸也不至于太大） */
  function matrix(text, ecLevel) {
    var lvl = EC.from(String(ecLevel || 'M'));
    var sym = QRCore.create(String(text), { errorCorrectionLevel: lvl });
    var size = sym.modules.size;
    var data = sym.modules.data;
    var bits = new Uint8Array(size * size);
    for (var i = 0; i < bits.length; i++) bits[i] = data[i] ? 1 : 0;
    return { size: size, bits: bits };
  }

  return { matrix: matrix };
})();
`;

fs.writeFileSync(OUT, out, 'utf8');
console.log('wrote', OUT, (out.length / 1024).toFixed(1) + ' KB');
