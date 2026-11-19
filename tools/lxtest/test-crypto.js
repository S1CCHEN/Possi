/* 用 Node 内置 crypto 当标准答案，逐个比对 lx-crypto 的实现 */
const fs = require('fs');
const path = require('path');
const nodeCrypto = require('crypto');

const SRC = path.join(__dirname, '..', '..', 'web', 'js', 'lx-crypto.js');
const code = fs.readFileSync(SRC, 'utf8');

/* 造一个最小 window，让浏览器模块能在 Node 里跑 */
const sandbox = { window: { crypto: nodeCrypto.webcrypto } };
const fn = new Function('window', code + '\nreturn window.PossiLxCrypto;');
const LX = fn(sandbox.window);

let pass = 0, fail = 0;
function eq(name, got, want) {
  const ok = String(got) === String(want);
  if (ok) { pass++; console.log('  ok   ' + name); }
  else { fail++; console.log('  FAIL ' + name + '\n       got  ' + got + '\n       want ' + want); }
}

function ab2buf(ab) { return Buffer.from(new Uint8Array(ab)); }

console.log('== MD5 ==');
const md5Cases = ['', 'abc', 'hello world', '中文测试', 'a'.repeat(1000),
  '{"a":1,"b":[1,2,3]}', 'x'.repeat(55), 'x'.repeat(56), 'x'.repeat(64), 'x'.repeat(65)];
for (const c of md5Cases) {
  const want = nodeCrypto.createHash('md5').update(c, 'utf8').digest('hex');
  eq('md5(' + JSON.stringify(c.slice(0, 18)) + (c.length > 18 ? '…' : '') + ')', LX.md5(c), want);
}

console.log('== AES-128-ECB ==');
{
  const key = 'e82ckenh8dichen8';           // 网易云 weapi 的固定 key
  const iv = '';
  const plain = '{"csrf_token":""}';
  const c = nodeCrypto.createCipheriv('aes-128-ecb', Buffer.from(key), null);
  const want = Buffer.concat([c.update(plain, 'utf8'), c.final()]).toString('hex');
  const got = LX.bytesToHex(new Uint8Array(LX.aesEncrypt(plain, 'aes-128-ecb', key, iv)));
  eq('aes-128-ecb encrypt', got, want);
  const back = LX.bufToString(LX.aesDecrypt(LX.hexToBytes(want).buffer, 'aes-128-ecb', key, iv), 'utf8');
  eq('aes-128-ecb decrypt', back, plain);
}

console.log('== AES-128-CBC ==');
{
  const key = '0123456789abcdef';
  const iv = 'abcdef0123456789';
  const plain = 'the quick brown fox jumps over the lazy dog';
  const c = nodeCrypto.createCipheriv('aes-128-cbc', Buffer.from(key), Buffer.from(iv));
  const want = Buffer.concat([c.update(plain, 'utf8'), c.final()]).toString('hex');
  const got = LX.bytesToHex(new Uint8Array(LX.aesEncrypt(plain, 'aes-128-cbc', key, iv)));
  eq('aes-128-cbc encrypt', got, want);
  const back = LX.bufToString(LX.aesDecrypt(LX.hexToBytes(want).buffer, 'aes-128-cbc', key, iv), 'utf8');
  eq('aes-128-cbc decrypt', back, plain);
}

console.log('== AES-256-CBC ==');
{
  const key = '0123456789abcdef0123456789abcdef';
  const iv = 'abcdef0123456789';
  const plain = '洛雪音源签名测试 / roundtrip';
  const c = nodeCrypto.createCipheriv('aes-256-cbc', Buffer.from(key), Buffer.from(iv));
  const want = Buffer.concat([c.update(plain, 'utf8'), c.final()]).toString('hex');
  const got = LX.bytesToHex(new Uint8Array(LX.aesEncrypt(plain, 'aes-256-cbc', key, iv)));
  eq('aes-256-cbc encrypt', got, want);
  const back = LX.bufToString(LX.aesDecrypt(LX.hexToBytes(want).buffer, 'aes-256-cbc', key, iv), 'utf8');
  eq('aes-256-cbc decrypt', back, plain);
}

console.log('== AES-192-ECB ==');
{
  const key = '0123456789abcdef01234567';
  const plain = 'medium key length test';
  const c = nodeCrypto.createCipheriv('aes-192-ecb', Buffer.from(key), null);
  const want = Buffer.concat([c.update(plain, 'utf8'), c.final()]).toString('hex');
  const got = LX.bytesToHex(new Uint8Array(LX.aesEncrypt(plain, 'aes-192-ecb', key, '')));
  eq('aes-192-ecb encrypt', got, want);
}

console.log('== base64 / hex / utf8 往返 ==');
{
  const s = '中文 + english + 123 / 符号';
  eq('utf8->b64', LX.bytesToB64(LX.utf8ToBytes(s)), Buffer.from(s, 'utf8').toString('base64'));
  eq('b64->utf8', LX.bytesToUtf8(LX.b64ToBytes(Buffer.from(s, 'utf8').toString('base64'))), s);
  const bin = nodeCrypto.randomBytes(37);
  eq('bin->hex', LX.bytesToHex(new Uint8Array(bin)), bin.toString('hex'));
  eq('bin->b64', LX.bytesToB64(new Uint8Array(bin)), bin.toString('base64'));
}

console.log('== RSA (PKCS#1 v1.5) ==');
{
  const { publicKey, privateKey } = nodeCrypto.generateKeyPairSync('rsa', {
    modulusLength: 1024,
    publicKeyEncoding: { type: 'spki', format: 'pem' },
    privateKeyEncoding: { type: 'pkcs8', format: 'pem' }
  });
  const msg = 'hello-rsa';
  const got = ab2buf(LX.rsaEncrypt(msg, publicKey));
  let dec;
  try {
    dec = nodeCrypto.privateDecrypt(
      { key: privateKey, padding: nodeCrypto.constants.RSA_PKCS1_PADDING }, got).toString('utf8');
  } catch (e) { dec = 'ERR ' + e.message; }
  eq('spki rsaEncrypt -> node decrypt', dec, msg);

  /* PKCS#1 格式（BEGIN RSA PUBLIC KEY）也要认 */
  const pkcs1 = publicKey.replace(/BEGIN PUBLIC KEY/, 'BEGIN RSA PUBLIC KEY')
                         .replace(/END PUBLIC KEY/, 'END RSA PUBLIC KEY');
  const derSpki = Buffer.from(publicKey.replace(/-----[^-]+-----/g, '').replace(/\s/g, ''), 'base64');
  /* 从 SPKI 里剥出 PKCS#1 再 base64，构造真正的 PKCS#1 PEM */
  const nodeCrypto2 = nodeCrypto;
  const pkcs1Pem = nodeCrypto2.createPublicKey(publicKey)
    .export({ type: 'pkcs1', format: 'pem' });
  const got2 = ab2buf(LX.rsaEncrypt(msg, pkcs1Pem));
  let dec2;
  try {
    dec2 = nodeCrypto.privateDecrypt(
      { key: privateKey, padding: nodeCrypto.constants.RSA_PKCS1_PADDING }, got2).toString('utf8');
  } catch (e) { dec2 = 'ERR ' + e.message; }
  eq('pkcs1 rsaEncrypt -> node decrypt', dec2, msg);
}

console.log('== buffer.from / bufToString ==');
{
  eq('from(hex)', LX.bytesToHex(new Uint8Array(LX.bufferFrom('deadbeef', 'hex'))), 'deadbeef');
  eq('from(base64)', LX.bytesToHex(new Uint8Array(LX.bufferFrom('3q2+7w==', 'base64'))), 'deadbeef');
  eq('toString(hex)', LX.bufToString(LX.bufferFrom('abc', 'utf8'), 'hex'), '616263');
  eq('toString(base64)', LX.bufToString(LX.bufferFrom('abc', 'utf8'), 'base64'), 'YWJj');
  eq('toString(utf8)', LX.bufToString(LX.bufferFrom('中文', 'utf8'), 'utf8'), '中文');
}

console.log('\n=== 结果：' + pass + ' 通过 / ' + fail + ' 失败 ===');
process.exit(fail ? 1 : 0);
