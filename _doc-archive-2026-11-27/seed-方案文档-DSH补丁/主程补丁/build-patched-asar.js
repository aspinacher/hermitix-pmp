// build-patched-asar.js - 按 patch-spec.json 重建 app.asar
// 用法: ELECTRON_RUN_AS_NODE=1 "DeepSeek Harness.exe" build-patched-asar.js --asar <原档raw拷贝> --spec <patch-spec.json> --out <patched.bin>
// 只读原档; 产物写旁路文件; 逐文件 sha256 自校验; 任何锚点匹配次数异常立即中止且不产出。
'use strict';
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

function fail(msg) { console.error('[失败] ' + msg); process.exit(1); }
function argVal(name) { const i = process.argv.indexOf('--' + name); return i >= 0 ? process.argv[i + 1] : undefined; }
function sha256(buf) { return crypto.createHash('sha256').update(buf).digest('hex'); }

const asarPath = argVal('asar');
const specPath = argVal('spec');
const outPath = argVal('out');
if (!asarPath || !specPath || !outPath) fail('用法: --asar <原档> --spec <规格> --out <产物>');
if (path.resolve(outPath) === path.resolve(asarPath)) fail('产物与原档同路径, 拒绝');

const spec = JSON.parse(fs.readFileSync(specPath, 'utf8'));
if (spec.target !== 'lib/main.js') fail('spec.target 不是 lib/main.js: ' + spec.target);

// ---- 解析原档 ----
const fd = fs.openSync(asarPath, 'r');
const head = Buffer.alloc(8);
fs.readSync(fd, head, 0, 8, 0);
if (head.readUInt32LE(0) !== 4) fail('头部第一个 uint32 应为 4, 实际 ' + head.readUInt32LE(0) + ' (不是 asar?)');
const headerSize = head.readUInt32LE(4);
const hbuf = Buffer.alloc(headerSize);
fs.readSync(fd, hbuf, 0, headerSize, 8);
const jsonLen = hbuf.readUInt32LE(4);
const header = JSON.parse(hbuf.slice(8, 8 + jsonLen).toString('utf8'));
const dataBase = 8 + headerSize;

// 头部框架公式核对: pickle = [u32 P][u32 L][json(+pad)], H = 4 + P
const padOf = (n) => (4 - (n % 4)) % 4;
const withPad = 8 + jsonLen + padOf(4 + jsonLen);
const noPad = 8 + jsonLen;
let usePad;
if (headerSize === withPad) usePad = true;
else if (headerSize === noPad) usePad = false;
else fail('原档头大小与已知框架公式不符: headerSize=' + headerSize + ' withPad=' + withPad + ' noPad=' + noPad + ' (需人工核对框架)');
console.log('[头] headerSize=' + headerSize + ' jsonLen=' + jsonLen + ' 框架=' + (usePad ? '4字节对齐' : '无对齐'));

// ---- 文件清单 (保持原顺序) ----
const files = [];
(function walk(node, prefix) {
  for (const name of Object.keys(node.files || {})) {
    const child = node.files[name];
    const p = prefix ? prefix + '/' + name : name;
    if (child.files) walk(child, p);
    else files.push({ path: p, node: child });
  }
})(header, '');
console.log('[清单] 文件数=' + files.length);
const mainItem = files.find((f) => f.path === 'lib/main.js');
if (!mainItem) fail('清单中没有 lib/main.js');

// ---- 读原 main.js 并应用补丁 ----
const origMain = Buffer.alloc(mainItem.node.size);
fs.readSync(fd, origMain, 0, mainItem.node.size, dataBase + parseInt(mainItem.node.offset, 10));
let mainText = origMain.toString('utf8');
for (let i = 0; i < (spec.edits || []).length; i++) {
  const edit = spec.edits[i];
  const label = edit.label || ('edit#' + i);
  const parts = mainText.split(edit.find);
  const count = parts.length - 1;
  const expect = edit.expectCount === undefined ? 1 : edit.expectCount;
  if (count !== expect) fail(label + ' 匹配次数=' + count + ' 期望=' + expect + ' (文件未修改, 无产物)');
  mainText = parts.join(edit.replace);
  console.log('[补丁] ' + label + ' 应用成功');
}
const patchedMain = Buffer.from(mainText, 'utf8');
console.log('[补丁] main.js ' + origMain.length + 'B -> ' + patchedMain.length + 'B');

// ---- 新布局 (offset 为数据段内相对位置, 与 headerSize 无关) ----
const layout = [];
let pos = 0;
for (const f of files) {
  if (f.node.unpacked) { layout.push({ f: f, offset: null, size: 0 }); continue; }
  const size = f.path === 'lib/main.js' ? patchedMain.length : f.node.size;
  layout.push({ f: f, offset: pos, size: size });
  pos += size;
}
const dataTotal = pos;

// ---- 新 header JSON (深拷贝保键序; unpacked 条目原样保留) ----
const newHeader = JSON.parse(JSON.stringify(header));
for (const item of layout) {
  const segs = item.f.path.split('/');
  let n = newHeader;
  for (const s of segs.slice(0, -1)) n = n.files[s];
  const entry = n.files[segs[segs.length - 1]];
  if (item.offset === null) continue;
  entry.offset = String(item.offset);
  entry.size = item.size;
}
const jsonBuf = Buffer.from(JSON.stringify(newHeader), 'utf8');
const newJsonLen = jsonBuf.length;
const newPad = usePad ? padOf(4 + newJsonLen) : 0;
const P = 4 + newJsonLen + newPad;
const H = 4 + P;
const dataStart = 8 + H;
console.log('[新头] headerSize=' + H + ' jsonLen=' + newJsonLen + ' 数据段=' + dataTotal + 'B');

// ---- 写出: 先数据段, 再头 ----
const outFd = fs.openSync(outPath, 'w');
try {
  let wpos = dataStart;
  for (const item of layout) {
    if (item.offset === null) continue;
    let buf;
    if (item.f.path === 'lib/main.js') {
      buf = patchedMain;
    } else {
      buf = Buffer.alloc(item.f.node.size);
      fs.readSync(fd, buf, 0, item.f.node.size, dataBase + parseInt(item.f.node.offset, 10));
    }
    if (buf.length !== item.size) fail('布局尺寸不一致: ' + item.f.path);
    fs.writeSync(outFd, buf, 0, buf.length, wpos);
    wpos += buf.length;
  }
  if (wpos !== dataStart + dataTotal) fail('数据段总长校验失败');
  const b4 = Buffer.alloc(4);
  b4.writeUInt32LE(4, 0); fs.writeSync(outFd, b4, 0, 4, 0);
  b4.writeUInt32LE(H, 0); fs.writeSync(outFd, b4, 0, 4, 4);
  b4.writeUInt32LE(P, 0); fs.writeSync(outFd, b4, 0, 4, 8);
  b4.writeUInt32LE(newJsonLen, 0); fs.writeSync(outFd, b4, 0, 4, 12);
  fs.writeSync(outFd, jsonBuf, 0, newJsonLen, 16);
  if (newPad > 0) fs.writeSync(outFd, Buffer.alloc(newPad), 0, newPad, 16 + newJsonLen);
} finally { fs.closeSync(outFd); }

// ---- 自校验: 重新解析产物, 逐文件比对哈希 ----
function parseArchive(p) {
  const f2 = fs.openSync(p, 'r');
  const h2 = Buffer.alloc(8);
  fs.readSync(f2, h2, 0, 8, 0);
  const hs = h2.readUInt32LE(4);
  const hb = Buffer.alloc(hs);
  fs.readSync(f2, hb, 0, hs, 8);
  const jl = hb.readUInt32LE(4);
  const hd = JSON.parse(hb.slice(8, 8 + jl).toString('utf8'));
  fs.closeSync(f2);
  return { header: hd, dataBase: 8 + hs };
}
function collect(node, prefix, out) {
  for (const name of Object.keys(node.files || {})) {
    const child = node.files[name];
    const p = prefix ? prefix + '/' + name : name;
    if (child.files) collect(child, p, out);
    else out.push({ path: p, node: child });
  }
  return out;
}
const newArch = parseArchive(outPath);
const newFiles = collect(newArch.header, '', []);
const origFiles = collect(header, '', []);
if (newFiles.length !== origFiles.length) fail('产物清单数不一致: ' + newFiles.length + ' vs ' + origFiles.length);
const origMap = new Map(origFiles.map((f) => [f.path, f]));
const nfd = fs.openSync(outPath, 'r');
let checked = 0, unpackedCount = 0, mismatch = 0;
try {
  for (const nf of newFiles) {
    const of = origMap.get(nf.path);
    if (!of) fail('产物多出文件: ' + nf.path);
    if (!!nf.node.unpacked !== !!of.node.unpacked) fail('unpacked 标志不一致: ' + nf.path);
    if (nf.node.unpacked) { unpackedCount++; continue; }
    const ob = Buffer.alloc(of.node.size);
    fs.readSync(fd, ob, 0, of.node.size, dataBase + parseInt(of.node.offset, 10));
    const nb = Buffer.alloc(nf.node.size);
    fs.readSync(nfd, nb, 0, nf.node.size, newArch.dataBase + parseInt(nf.node.offset, 10));
    const expected = nf.path === 'lib/main.js' ? sha256(patchedMain) : sha256(ob);
    if (sha256(nb) !== expected) { mismatch++; console.error('[校验失败] ' + nf.path); }
    checked++;
  }
} finally { fs.closeSync(nfd); fs.closeSync(fd); }
if (mismatch > 0) fail('哈希不匹配 ' + mismatch + ' 个文件, 产物不可信: ' + outPath);
const outStat = fs.statSync(outPath);
console.log('[自校验] 通过: ' + checked + ' 个文件逐字节全等, unpacked ' + unpackedCount + ' 个(不进归档)');
console.log('[产物] ' + outPath + ' ' + outStat.size + 'B (原档 ' + fs.statSync(asarPath).size + 'B)');
console.log('[完成] 下一步: 改名为 app-patched.asar 并做 Electron 读取器交叉验证');
