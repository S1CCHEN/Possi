/* ==========================================================================
   Possi · lx-crypto.js
   洛雪音源脚本要用的加密/编解码工具集（纯 JS，不依赖原生）

   为什么要自己实现：
   洛雪的自定义源脚本里，`globalThis.lx.utils` 是宿主提供的，脚本直接拿来算
   签名（网易云 weapi 的 AES-ECB、QQ 的 md5、部分源的 RSA）。我们不是洛雪，
   没有 Node 的 crypto 模块，WebView 里也没有，所以这些必须自己写一份。

   实现范围（对齐洛雪 utils 的真实签名）：
     crypto.md5(str)                       -> 32 位小写 hex
     crypto.randomBytes(n)                 -> ArrayBuffer
     crypto.aesEncrypt(buf, mode, k, iv)   -> ArrayBuffer（pkcs7）
     crypto.aesDecrypt(buf, mode, k, iv)   -> ArrayBuffer
     crypto.rsaEncrypt(buf, pem)           -> ArrayBuffer（PKCS#1 v1.5）
     buffer.from(data, enc)                -> ArrayBuffer
     buffer.bufToString(buf, fmt)          -> string

   mode 形如 'aes-128-ecb' / 'aes-128-cbc' / 'aes-192-cbc' / 'aes-256-ecb'。
   ========================================================================== */

window.PossiLxCrypto = (function () {
  'use strict';

  /* ======================== 字节工具 ======================== */

  function toBytes(data, enc) {
    if (data == null) return new Uint8Array(0);
    if (data instanceof Uint8Array) return data;
    if (data instanceof ArrayBuffer) return new Uint8Array(data);
    if (typeof data === 'string') {
      if (enc === 'hex') return hexToBytes(data);
      if (enc === 'base64') return b64ToBytes(data);
      return utf8ToBytes(data);
    }
    if (data.buffer instanceof ArrayBuffer) {
      return new Uint8Array(data.buffer, data.byteOffset || 0, data.length);
    }
    return utf8ToBytes(String(data));
  }

  function utf8ToBytes(s) {
    s = String(s);
    var out = [];
    for (var i = 0; i < s.length; i++) {
      var c = s.charCodeAt(i);
      if (c < 0x80) out.push(c);
      else if (c < 0x800) {
        out.push(0xc0 | (c >> 6), 0x80 | (c & 0x3f));
      } else if (c >= 0xd800 && c <= 0xdbff && i + 1 < s.length) {
        var c2 = s.charCodeAt(++i);
        var cp = 0x10000 + ((c - 0xd800) << 10) + (c2 - 0xdc00);
        out.push(0xf0 | (cp >> 18), 0x80 | ((cp >> 12) & 0x3f),
                 0x80 | ((cp >> 6) & 0x3f), 0x80 | (cp & 0x3f));
      } else {
        out.push(0xe0 | (c >> 12), 0x80 | ((c >> 6) & 0x3f), 0x80 | (c & 0x3f));
      }
    }
    return new Uint8Array(out);
  }

  function bytesToUtf8(b) {
    var out = '';
    var i = 0;
    while (i < b.length) {
      var c = b[i++];
      if (c < 0x80) out += String.fromCharCode(c);
      else if (c < 0xe0) out += String.fromCharCode(((c & 0x1f) << 6) | (b[i++] & 0x3f));
      else if (c < 0xf0) {
        out += String.fromCharCode(((c & 0x0f) << 12) | ((b[i++] & 0x3f) << 6) | (b[i++] & 0x3f));
      } else {
        var cp = ((c & 0x07) << 18) | ((b[i++] & 0x3f) << 12) |
                 ((b[i++] & 0x3f) << 6) | (b[i++] & 0x3f);
        cp -= 0x10000;
        out += String.fromCharCode(0xd800 + (cp >> 10), 0xdc00 + (cp & 0x3ff));
      }
    }
    return out;
  }

  var HEXC = '0123456789abcdef';

  function bytesToHex(b) {
    var s = '';
    for (var i = 0; i < b.length; i++) {
      s += HEXC.charAt(b[i] >> 4) + HEXC.charAt(b[i] & 15);
    }
    return s;
  }

  function hexToBytes(h) {
    h = String(h).replace(/[^0-9a-fA-F]/g, '');
    if (h.length & 1) h = '0' + h;
    var out = new Uint8Array(h.length >> 1);
    for (var i = 0; i < out.length; i++) {
      out[i] = parseInt(h.substr(i * 2, 2), 16);
    }
    return out;
  }

  var B64C = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';

  function bytesToB64(b) {
    var s = '';
    var i;
    for (i = 0; i + 2 < b.length; i += 3) {
      var n = (b[i] << 16) | (b[i + 1] << 8) | b[i + 2];
      s += B64C.charAt((n >> 18) & 63) + B64C.charAt((n >> 12) & 63) +
           B64C.charAt((n >> 6) & 63) + B64C.charAt(n & 63);
    }
    var left = b.length - i;
    if (left === 1) {
      var n1 = b[i] << 16;
      s += B64C.charAt((n1 >> 18) & 63) + B64C.charAt((n1 >> 12) & 63) + '==';
    } else if (left === 2) {
      var n2 = (b[i] << 16) | (b[i + 1] << 8);
      s += B64C.charAt((n2 >> 18) & 63) + B64C.charAt((n2 >> 12) & 63) +
           B64C.charAt((n2 >> 6) & 63) + '=';
    }
    return s;
  }

  function b64ToBytes(str) {
    var s = String(str).replace(/[^A-Za-z0-9+/=]/g, '');
    var pad = 0;
    if (s.charAt(s.length - 1) === '=') pad++;
    if (s.charAt(s.length - 2) === '=') pad++;
    var out = new Uint8Array(((s.length / 4) | 0) * 3 - pad);
    var p = 0;
    for (var i = 0; i < s.length; i += 4) {
      var n = 0;
      for (var j = 0; j < 4; j++) {
        var ch = s.charAt(i + j);
        var v = ch === '=' ? 0 : B64C.indexOf(ch);
        if (v < 0) v = 0;
        n = (n << 6) | v;
      }
      if (p < out.length) out[p++] = (n >> 16) & 255;
      if (p < out.length) out[p++] = (n >> 8) & 255;
      if (p < out.length) out[p++] = n & 255;
    }
    return out;
  }

  function toAb(u8) {
    if (u8.byteOffset === 0 && u8.byteLength === u8.buffer.byteLength) return u8.buffer;
    return u8.slice().buffer;
  }

  /* ======================== MD5 ======================== */

  /* 每轮的左移位数 */
  var MD5_S = [7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
               5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
               4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
               6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21];

  /* K[i] = floor(abs(sin(i+1)) * 2^32)，这里直接算出来避免手抄错 */
  var MD5_K = (function () {
    var k = [];
    for (var i = 0; i < 64; i++) {
      k[i] = (Math.abs(Math.sin(i + 1)) * 4294967296) | 0;
    }
    return k;
  })();

  /**
   * MD5。入参可以是字符串（按 UTF-8 编码）或字节数组。
   * 返回 32 位小写 hex —— 洛雪脚本里都是直接当签名字符串用的。
   */
  function md5(data) {
    var msg = toBytes(data);
    var len = msg.length;
    /* 补位：0x80 后补 0，最后 8 字节存原始比特长度（小端） */
    var withPad = ((len + 8) >> 6) + 1;
    var total = withPad * 64;
    var buf = new Uint8Array(total);
    buf.set(msg);
    buf[len] = 0x80;
    var bitLen = len * 8;
    /* 比特长度超过 2^32 的极端情况这里不处理（音源签名不会那么长） */
    buf[total - 8] = bitLen & 255;
    buf[total - 7] = (bitLen >> 8) & 255;
    buf[total - 6] = (bitLen >> 16) & 255;
    buf[total - 5] = (bitLen >> 24) & 255;

    var a0 = 0x67452301, b0 = 0xefcdab89, c0 = 0x98badcfe, d0 = 0x10325476;

    for (var off = 0; off < total; off += 64) {
      var M = new Int32Array(16);
      for (var i = 0; i < 16; i++) {
        var p = off + i * 4;
        M[i] = buf[p] | (buf[p + 1] << 8) | (buf[p + 2] << 16) | (buf[p + 3] << 24);
      }
      var A = a0, B = b0, C = c0, D = d0;
      for (var j = 0; j < 64; j++) {
        var F, g;
        if (j < 16) { F = (B & C) | (~B & D); g = j; }
        else if (j < 32) { F = (D & B) | (~D & C); g = (5 * j + 1) & 15; }
        else if (j < 48) { F = B ^ C ^ D; g = (3 * j + 5) & 15; }
        else { F = C ^ (B | ~D); g = (7 * j) & 15; }
        F = (F + A + MD5_K[j] + M[g]) | 0;
        A = D;
        D = C;
        C = B;
        B = (B + ((F << MD5_S[j]) | (F >>> (32 - MD5_S[j])))) | 0;
      }
      a0 = (a0 + A) | 0;
      b0 = (b0 + B) | 0;
      c0 = (c0 + C) | 0;
      d0 = (d0 + D) | 0;
    }

    var out = new Uint8Array(16);
    var vals = [a0, b0, c0, d0];
    for (var q = 0; q < 4; q++) {
      out[q * 4] = vals[q] & 255;
      out[q * 4 + 1] = (vals[q] >> 8) & 255;
      out[q * 4 + 2] = (vals[q] >> 16) & 255;
      out[q * 4 + 3] = (vals[q] >> 24) & 255;
    }
    return bytesToHex(out);
  }

  /* ======================== AES ======================== */

  var SBOX = null;
  var INV_SBOX = null;

  function initSbox() {
    if (SBOX) return;
    SBOX = new Uint8Array(256);
    INV_SBOX = new Uint8Array(256);
    /* 用 GF(2^8) 求逆 + 仿射变换生成 S 盒，比手抄 256 个数字可靠 */
    var p = 1, q = 1;
    do {
      /* p 乘 3 */
      p = (p ^ ((p << 1) & 0xff) ^ ((p & 0x80) ? 0x1b : 0)) & 0xff;
      /* q 除 3（乘 0xf6） */
      q ^= (q << 1) & 0xff;
      q ^= (q << 2) & 0xff;
      q ^= (q << 4) & 0xff;
      if (q & 0x80) q ^= 0x09;
      q &= 0xff;
      var x = q ^ rotl8(q, 1) ^ rotl8(q, 2) ^ rotl8(q, 3) ^ rotl8(q, 4);
      SBOX[p] = (x ^ 0x63) & 0xff;
    } while (p !== 1);
    SBOX[0] = 0x63;
    for (var i = 0; i < 256; i++) INV_SBOX[SBOX[i]] = i;
  }

  function rotl8(x, shift) {
    return ((x << shift) | (x >> (8 - shift))) & 0xff;
  }

  function xtime(a) {
    return ((a << 1) ^ ((a & 0x80) ? 0x1b : 0)) & 0xff;
  }

  function gmul(a, b) {
    var p = 0;
    for (var i = 0; i < 8; i++) {
      if (b & 1) p ^= a;
      b >>= 1;
      a = xtime(a);
    }
    return p & 0xff;
  }

  /** 由原始 key 扩展出 (Nr+1)*16 字节轮密钥 */
  function expandKey(key) {
    var Nk = key.length >> 2;
    var Nr = Nk + 6;
    var w = new Uint8Array((Nr + 1) * 16);
    w.set(key);
    var rcon = 1;
    var temp = new Uint8Array(4);
    for (var i = Nk; i < (Nr + 1) * 4; i++) {
      temp[0] = w[(i - 1) * 4];
      temp[1] = w[(i - 1) * 4 + 1];
      temp[2] = w[(i - 1) * 4 + 2];
      temp[3] = w[(i - 1) * 4 + 3];
      if (i % Nk === 0) {
        /* RotWord + SubWord + Rcon */
        var t0 = temp[0];
        temp[0] = SBOX[temp[1]] ^ rcon;
        temp[1] = SBOX[temp[2]];
        temp[2] = SBOX[temp[3]];
        temp[3] = SBOX[t0];
        rcon = xtime(rcon);
      } else if (Nk > 6 && i % Nk === 4) {
        temp[0] = SBOX[temp[0]];
        temp[1] = SBOX[temp[1]];
        temp[2] = SBOX[temp[2]];
        temp[3] = SBOX[temp[3]];
      }
      w[i * 4] = w[(i - Nk) * 4] ^ temp[0];
      w[i * 4 + 1] = w[(i - Nk) * 4 + 1] ^ temp[1];
      w[i * 4 + 2] = w[(i - Nk) * 4 + 2] ^ temp[2];
      w[i * 4 + 3] = w[(i - Nk) * 4 + 3] ^ temp[3];
    }
    return { w: w, Nr: Nr };
  }

  function addRoundKey(s, w, round) {
    for (var i = 0; i < 16; i++) s[i] ^= w[round * 16 + i];
  }

  function subBytes(s, box) {
    for (var i = 0; i < 16; i++) s[i] = box[s[i]];
  }

  /* 状态按列存放：s[c*4+r] */
  function shiftRows(s) {
    var t = new Uint8Array(16);
    t.set(s);
    for (var r = 1; r < 4; r++) {
      for (var c = 0; c < 4; c++) {
        s[c * 4 + r] = t[((c + r) & 3) * 4 + r];
      }
    }
  }

  function invShiftRows(s) {
    var t = new Uint8Array(16);
    t.set(s);
    for (var r = 1; r < 4; r++) {
      for (var c = 0; c < 4; c++) {
        s[((c + r) & 3) * 4 + r] = t[c * 4 + r];
      }
    }
  }

  function mixColumns(s) {
    for (var c = 0; c < 4; c++) {
      var i = c * 4;
      var a0 = s[i], a1 = s[i + 1], a2 = s[i + 2], a3 = s[i + 3];
      s[i] = gmul(a0, 2) ^ gmul(a1, 3) ^ a2 ^ a3;
      s[i + 1] = a0 ^ gmul(a1, 2) ^ gmul(a2, 3) ^ a3;
      s[i + 2] = a0 ^ a1 ^ gmul(a2, 2) ^ gmul(a3, 3);
      s[i + 3] = gmul(a0, 3) ^ a1 ^ a2 ^ gmul(a3, 2);
    }
  }

  function invMixColumns(s) {
    for (var c = 0; c < 4; c++) {
      var i = c * 4;
      var a0 = s[i], a1 = s[i + 1], a2 = s[i + 2], a3 = s[i + 3];
      s[i] = gmul(a0, 14) ^ gmul(a1, 11) ^ gmul(a2, 13) ^ gmul(a3, 9);
      s[i + 1] = gmul(a0, 9) ^ gmul(a1, 14) ^ gmul(a2, 11) ^ gmul(a3, 13);
      s[i + 2] = gmul(a0, 13) ^ gmul(a1, 9) ^ gmul(a2, 14) ^ gmul(a3, 11);
      s[i + 3] = gmul(a0, 11) ^ gmul(a1, 13) ^ gmul(a2, 9) ^ gmul(a3, 14);
    }
  }

  function encryptBlock(block, kd) {
    var s = new Uint8Array(block);
    addRoundKey(s, kd.w, 0);
    for (var r = 1; r <= kd.Nr; r++) {
      subBytes(s, SBOX);
      shiftRows(s);
      if (r !== kd.Nr) mixColumns(s);
      addRoundKey(s, kd.w, r);
    }
    return s;
  }

  function decryptBlock(block, kd) {
    var s = new Uint8Array(block);
    addRoundKey(s, kd.w, kd.Nr);
    for (var r = kd.Nr - 1; r >= 0; r--) {
      invShiftRows(s);
      subBytes(s, INV_SBOX);
      addRoundKey(s, kd.w, r);
      if (r !== 0) invMixColumns(s);
    }
    return s;
  }

  function pkcs7Pad(b) {
    var n = 16 - (b.length % 16);
    var out = new Uint8Array(b.length + n);
    out.set(b);
    for (var i = b.length; i < out.length; i++) out[i] = n;
    return out;
  }

  function pkcs7Unpad(b) {
    if (!b.length) return b;
    var n = b[b.length - 1];
    if (n < 1 || n > 16 || n > b.length) return b;
    for (var i = b.length - n; i < b.length; i++) {
      if (b[i] !== n) return b;
    }
    return b.subarray(0, b.length - n);
  }

  /** 解析 'aes-128-ecb' 这类 mode 字符串 */
  function parseMode(mode) {
    var m = String(mode || 'aes-128-cbc').toLowerCase();
    var bits = 128;
    var mm = /aes-(\d+)/.exec(m);
    if (mm) bits = parseInt(mm[1], 10) || 128;
    var cbc = m.indexOf('cbc') >= 0;
    var ctr = m.indexOf('ctr') >= 0;
    var cfb = m.indexOf('cfb') >= 0;
    var ofb = m.indexOf('ofb') >= 0;
    return { bits: bits, cbc: cbc, ctr: ctr, cfb: cfb, ofb: ofb, ecb: !cbc && !ctr && !cfb && !ofb };
  }

  /** 把 key 规整到目标长度（Node 里长度不对会直接抛，这里按位补齐更宽容） */
  function fitKey(key, bits) {
    var need = bits >> 3;
    var k = toBytes(key);
    if (k.length === need) return k;
    var out = new Uint8Array(need);
    out.set(k.subarray(0, Math.min(k.length, need)));
    return out;
  }

  function aesEncrypt(data, mode, key, iv) {
    initSbox();
    var p = parseMode(mode);
    var kd = expandKey(fitKey(key, p.bits));
    var ivB = iv ? toBytes(iv) : null;
    var plain = pkcs7Pad(toBytes(data));

    /* 只实现 ECB / CBC —— 音源签名只用到这两种，其余模式按 ECB 兜底 */
    if (p.ecb || !ivB) {
      var outE = new Uint8Array(plain.length);
      for (var i = 0; i < plain.length; i += 16) {
        outE.set(encryptBlock(plain.subarray(i, i + 16), kd), i);
      }
      return toAb(outE);
    }

    var outC = new Uint8Array(plain.length);
    var prev = new Uint8Array(16);
    prev.set(ivB.subarray(0, 16));
    for (var j = 0; j < plain.length; j += 16) {
      var blk = new Uint8Array(16);
      for (var q = 0; q < 16; q++) blk[q] = plain[j + q] ^ prev[q];
      var enc = encryptBlock(blk, kd);
      outC.set(enc, j);
      prev = enc;
    }
    return toAb(outC);
  }

  function aesDecrypt(data, mode, key, iv) {
    initSbox();
    var p = parseMode(mode);
    var kd = expandKey(fitKey(key, p.bits));
    var ivB = iv ? toBytes(iv) : null;
    var cipher = toBytes(data);
    /* 密文必须是 16 的整数倍，多出来的截掉 */
    var useLen = cipher.length - (cipher.length % 16);
    if (!useLen) return new ArrayBuffer(0);
    cipher = cipher.subarray(0, useLen);

    var outD = new Uint8Array(useLen);
    if (p.ecb || !ivB) {
      for (var i = 0; i < useLen; i += 16) {
        outD.set(decryptBlock(cipher.subarray(i, i + 16), kd), i);
      }
      return toAb(pkcs7Unpad(outD));
    }

    var prev = new Uint8Array(16);
    prev.set(ivB.subarray(0, 16));
    for (var j = 0; j < useLen; j += 16) {
      var blk = cipher.subarray(j, j + 16);
      var dec = decryptBlock(blk, kd);
      for (var q = 0; q < 16; q++) outD[j + q] = dec[q] ^ prev[q];
      prev = new Uint8Array(blk);
    }
    return toAb(pkcs7Unpad(outD));
  }

  /* ======================== RSA ======================== */

  /**
   * PEM -> DER。只认 PUBLIC KEY（SPKI）和 RSA PUBLIC KEY（PKCS#1）两种。
   * 私钥加密场景音源里不存在，不做。
   */
  function pemToDer(pem) {
    var s = String(pem || '');
    var m = /-----BEGIN ([A-Z ]+)-----([\s\S]*?)-----END \1-----/.exec(s);
    if (!m) return null;
    var body = m[2].replace(/[^A-Za-z0-9+/=]/g, '');
    var der = b64ToBytes(body);
    return { label: m[1], der: der };
  }

  /** 极简 DER 读取器 */
  function DerReader(b, off) {
    this.b = b;
    this.p = off || 0;
  }
  DerReader.prototype.byte = function () { return this.b[this.p++]; };
  DerReader.prototype.peek = function () { return this.b[this.p]; };
  DerReader.prototype.len = function () {
    var l = this.b[this.p++];
    if (l & 0x80) {
      var n = l & 0x7f;
      l = 0;
      for (var i = 0; i < n; i++) l = (l << 8) | this.b[this.p++];
    }
    return l;
  };
  DerReader.prototype.tlv = function () {
    var tag = this.byte();
    var len = this.len();
    var start = this.p;
    this.p += len;
    return { tag: tag, start: start, len: len, end: start + len };
  };
  DerReader.prototype.skip = function () {
    this.tlv();
    return this;
  };

  function derToHexInt(b, start, len) {
    var h = bytesToHex(b.subarray(start, start + len)).replace(/^0+/, '');
    return h || '0';
  }

  /**
   * 从 DER 里把 (n, e) 抠出来。
   * SPKI: SEQUENCE { SEQUENCE { OID, NULL }, BIT STRING { SEQUENCE { INTEGER n, INTEGER e } } }
   * PKCS1: SEQUENCE { INTEGER n, INTEGER e }
   */
  function rsaPubFromDer(der) {
    var r = new DerReader(der);
    var top = r.tlv();               /* 外层 SEQUENCE */
    var r2 = new DerReader(der, top.start);
    var first = r2.tlv();

    if (first.tag === 0x02) {
      /* PKCS#1：直接就是两个 INTEGER */
      var nHex = derToHexInt(der, first.start, first.len);
      var e2 = r2.tlv();
      return { n: nHex, e: derToHexInt(der, e2.start, e2.len) };
    }

    /* SPKI：first 已经把 AlgorithmIdentifier 整个读完了，
       r2 的游标正停在 BIT STRING 的 tag 上，这里不要再 skip 一次
       （再跳一次就把 BIT STRING 整个吞掉，后面全越界） */
    var bits = r2.tlv();
    /* BIT STRING 首字节是未用位数，跳过 */
    var r3 = new DerReader(der, bits.start + 1);
    var seq = r3.tlv();
    var r4 = new DerReader(der, seq.start);
    var ni = r4.tlv();
    var ei = r4.tlv();
    return { n: derToHexInt(der, ni.start, ni.len), e: derToHexInt(der, ei.start, ei.len) };
  }

  /** BigInt 模幂。WebView 内核够新才有 BigInt，没有就走 rsaUnavailable */
  var hasBigInt = (function () {
    try { return typeof BigInt === 'function'; } catch (e) { return false; }
  })();

  function rsaEncrypt(data, pem) {
    if (!hasBigInt) {
      throw new Error('当前内核不支持 RSA（缺 BigInt），这个音源用不了');
    }
    var pd = pemToDer(pem);
    if (!pd) throw new Error('RSA 公钥格式不对（要 PEM）');
    var keys = rsaPubFromDer(pd.der);
    var n = BigInt('0x' + keys.n);
    var e = BigInt('0x' + keys.e);
    var kLen = (keys.n.length + 1) >> 1;

    var msg = toBytes(data);
    if (msg.length > kLen - 11) throw new Error('RSA 明文过长');

    /* PKCS#1 v1.5 填充：0x00 0x02 <非零随机> 0x00 <msg> */
    var psLen = kLen - msg.length - 3;
    var em = new Uint8Array(kLen);
    em[0] = 0x00;
    em[1] = 0x02;
    var filled = 0;
    var rnd = randomBytes(psLen * 2);
    var rndB = new Uint8Array(rnd);
    var ri = 0;
    while (filled < psLen) {
      var v = rndB[ri++ % rndB.length];
      if (v === 0) continue;
      em[2 + filled] = v;
      filled++;
    }
    em[2 + psLen] = 0x00;
    em.set(msg, 3 + psLen);

    var m = BigInt('0x' + bytesToHex(em));
    var c = modPow(m, e, n);
    var cHex = c.toString(16);
    while (cHex.length < kLen * 2) cHex = '0' + cHex;
    return toAb(hexToBytes(cHex));
  }

  function modPow(base, exp, mod) {
    var result = BigInt(1);
    var b = base % mod;
    var e = exp;
    while (e > BigInt(0)) {
      if (e & BigInt(1)) result = (result * b) % mod;
      b = (b * b) % mod;
      e >>= BigInt(1);
    }
    return result;
  }

  /* ======================== randomBytes ======================== */

  function randomBytes(n) {
    n = Math.max(0, parseInt(n, 10) || 0);
    var out = new Uint8Array(n);
    var c = window.crypto || window.msCrypto;
    if (c && c.getRandomValues) {
      /* getRandomValues 有 65536 上限，分段填 */
      for (var i = 0; i < n; i += 65536) {
        c.getRandomValues(out.subarray(i, Math.min(n, i + 65536)));
      }
      return toAb(out);
    }
    for (var j = 0; j < n; j++) out[j] = (Math.random() * 256) | 0;
    return toAb(out);
  }

  /* ======================== buffer ======================== */

  function bufFrom(data, enc) {
    if (data instanceof ArrayBuffer) return data;
    if (data instanceof Uint8Array) return toAb(data);
    if (typeof data === 'string') return toAb(toBytes(data, enc));
    if (data && typeof data.length === 'number') return toAb(new Uint8Array(data));
    return new ArrayBuffer(0);
  }

  function bufToString(buf, fmt) {
    var b = toBytes(buf);
    fmt = String(fmt || 'utf8').toLowerCase();
    if (fmt === 'hex') return bytesToHex(b);
    if (fmt === 'base64') return bytesToB64(b);
    if (fmt === 'latin1' || fmt === 'binary') {
      var s = '';
      for (var i = 0; i < b.length; i++) s += String.fromCharCode(b[i]);
      return s;
    }
    return bytesToUtf8(b);
  }

  return {
    md5: md5,
    aesEncrypt: aesEncrypt,
    aesDecrypt: aesDecrypt,
    rsaEncrypt: rsaEncrypt,
    randomBytes: randomBytes,
    bufferFrom: bufFrom,
    bufToString: bufToString,
    /* 内部工具，别的模块也要用 */
    toBytes: toBytes,
    bytesToHex: bytesToHex,
    hexToBytes: hexToBytes,
    bytesToB64: bytesToB64,
    b64ToBytes: b64ToBytes,
    bytesToUtf8: bytesToUtf8,
    utf8ToBytes: utf8ToBytes,
    toAb: toAb,
    hasBigInt: hasBigInt
  };
})();
