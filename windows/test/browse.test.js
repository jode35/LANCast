'use strict';
/* 文件浏览协议（browse.js）：内存管道把客户端和服务端对接，
 * 验证分类计数、分页、搜索、收藏增删、缩略图缺省、文件下载字节一致。 */
const assert = require('assert');
const fs = require('fs');
const os = require('os');
const path = require('path');
const BW = require('../browse.js');

function pipePair() {
  const a = { json: null, bin: null }, b = { json: null, bin: null };
  const mk = (me, other) => ({
    sendJson: o => setImmediate(() => { if (other.json) other.json(JSON.parse(JSON.stringify(o))); }),
    sendBin: buf => setImmediate(() => { if (other.bin) other.bin(Buffer.from(buf)); }),
    onJson: cb => { me.json = cb; }, onBin: cb => { me.bin = cb; }, onClose: () => {},
  });
  return [mk(a, b), mk(b, a)];
}

(async () => {
  const home = fs.mkdtempSync(path.join(os.tmpdir(), 'bw-home-'));
  const mk = (rel, content) => { const p = path.join(home, rel); fs.mkdirSync(path.dirname(p), { recursive: true }); fs.writeFileSync(p, content); return p; };
  const jpgPath = mk('Pictures/a.jpg', Buffer.alloc(5000, 7));
  mk('Pictures/sub/b.png', 'pngdata');
  mk('Videos/c.mp4', 'videodata');
  mk('Music/d.mp3', 'audiodata');
  mk('Documents/e.pdf', 'pdfdata');
  mk('Downloads/f.zip', 'zipdata');
  mk('Desktop/g.txt', 'textdata');
  mk('Desktop/setup.exe', 'exedata');

  let favs = [];
  const favStore = { get: () => favs.slice(), set: a => { favs = a.slice(); } };
  const server = BW.createServer({ home, favStore, thumbFor: () => null, allow: () => true });
  const [chS, chC] = pipePair();
  server.handle(chS);
  const client = BW.createClient(chC);

  // 1) 分类计数
  const cats = await client.cats();
  const byId = {}; for (const c of cats) byId[c.id] = c.n;
  assert.strictEqual(byId.img, 2, 'img count');
  assert.strictEqual(byId.vid, 1, 'vid count');
  assert.strictEqual(byId.aud, 1, 'aud count');
  assert.strictEqual(byId.doc, 2, 'doc count (pdf + txt)');
  assert.strictEqual(byId.apk, 1, 'apk count (exe)');
  assert.strictEqual(byId.zip, 1, 'zip count');
  assert.strictEqual(byId.fav, 0, 'fav count 0');
  assert.strictEqual(byId.desk, 2, 'desk count (txt + exe)');
  assert.strictEqual(byId.dl, 1, 'dl count (zip)');

  // 2) 列表与分页
  const l1 = await client.list('img', 0, 1);
  assert.strictEqual(l1.total, 2);
  assert.strictEqual(l1.items.length, 1);
  const l2 = await client.list('img', 1, 10);
  assert.strictEqual(l2.items.length, 1);
  assert.notStrictEqual(l1.items[0].id, l2.items[0].id);

  // 3) 缩略图缺省（thumbFor 返回 null → nothumb → client null）
  const target = (await client.list('img', 0, 10)).items.find(i => i.name === 'a.jpg');
  assert.ok(target, 'a.jpg listed');
  assert.strictEqual(await client.thumb(target.id), null);

  // 4) 下载字节一致
  const chunks = [];
  const meta = await client.get(target.id, b => chunks.push(b));
  assert.ok(meta && meta.size === 5000, 'meta size');
  const got = Buffer.concat(chunks);
  assert.strictEqual(got.length, 5000);
  assert.ok(got.equals(fs.readFileSync(jpgPath)), 'bytes equal');

  // 5) 收藏：加上 → fav 列表出现 → 取消 → 消失
  await client.fav(target.id, true);
  const lf = await client.list('fav', 0, 10);
  assert.strictEqual(lf.total, 1);
  assert.strictEqual(lf.items[0].name, 'a.jpg');
  assert.strictEqual(lf.items[0].fav, true);
  await client.fav(target.id, false);
  const lf2 = await client.list('fav', 0, 10);
  assert.strictEqual(lf2.total, 0);

  // 6) 搜索
  // dir （全部文件）: 根目录列出入口、能下钻、cats 里 all=-2
  const d0 = await client.dir('');
  assert.ok(d0 && d0.op === 'dir' && d0.entries.some(e => e.dir), 'dir root should list directories');
  const d1 = await client.dir(d0.entries[0].path);
  assert.ok(d1 && d1.op === 'dir' && Array.isArray(d1.entries), 'dir descend failed');
  const catsArr = await client.cats();
  const allCat = catsArr.find(c => c.id === 'all');
  assert.ok(allCat && allCat.n === -2, 'cats should include all=-2');

  const s1 = await client.search('setup');
  assert.strictEqual(s1.total, 1);
  assert.strictEqual(s1.items[0].name, 'setup.exe');
  const s0 = await client.search('不存在的东西xyz');
  assert.strictEqual(s0.total, 0);

  // 7) allow=false 时报错
  const server2 = BW.createServer({ home, favStore, thumbFor: () => null, allow: () => false });
  const [chS2, chC2] = pipePair();
  server2.handle(chS2);
  const client2 = BW.createClient(chC2);
  const denied = await client2.list('img', 0, 10);
  assert.strictEqual(denied.op, 'err');

  // 6) 并发回归：多张缩略图同时请求不能串位/超时（旧 client 共用单个 waiter 的真 bug，审计复现）
  {
    const [chS2, chC2] = pipePair();
    const server2 = BW.createServer({ home, favStore, thumbFor: fp => Buffer.from('THUMB:' + path.basename(fp)), allow: () => true });
    server2.handle(chS2);
    const client2 = BW.createClient(chC2);
    const imgs = (await client2.list('img', 0, 10)).items;
    assert.strictEqual(imgs.length, 2);
    const dlChunks = [];
    const [t0, t1, meta2] = await Promise.all([
      client2.thumb(imgs[0].id), client2.thumb(imgs[1].id),
      client2.get(imgs[0].id, b => dlChunks.push(b)),
    ]);
    assert.ok(t0 && t0.toString() === 'THUMB:' + imgs[0].name, 'thumb0 mismatch: ' + (t0 && t0.toString()));
    assert.ok(t1 && t1.toString() === 'THUMB:' + imgs[1].name, 'thumb1 mismatch: ' + (t1 && t1.toString()));
    assert.ok(meta2 && Buffer.concat(dlChunks).length === meta2.size, 'concurrent get integrity');
  }

  fs.rmSync(home, { recursive: true, force: true });
  // 7) 文件管理：del / rename / mkdir + 关闭开关时拒绝 + 非空文件夹拒绝（独立夹具：前面小节已删掉共享 home）
  {
    const home2 = fs.mkdtempSync(path.join(os.tmpdir(), 'bw-home2-'));
    const p2 = (rel, content) => { const fp = path.join(home2, rel); fs.mkdirSync(path.dirname(fp), { recursive: true }); fs.writeFileSync(fp, content); };
    p2('Pictures/a.jpg', 'jpgdata');
    const [chS3, chC3] = pipePair();
    let writeOn = true;
    BW.createServer({ home: home2, favStore, thumbFor: () => null, allow: () => true, allowWrite: () => writeOn }).handle(chS3);
    const client3 = BW.createClient(chC3);
    const root = await client3.dir('');
    const homeTok = root.entries[0].path;
    const mk = await client3.mkdir(homeTok, '新文件夹');
    assert.ok(mk && mk.op === 'ok', 'mkdir: ' + JSON.stringify(mk));
    const l1 = await client3.dir(homeTok);
    const dirEnt = l1.entries.find(e => e.dir && e.name === 'Pictures');
    assert.ok(dirEnt, 'Pictures dir entry');
    const picList = await client3.dir(dirEnt.path);
    const aEnt = picList.entries.find(e => !e.dir && e.name === 'a.jpg');
    assert.ok(aEnt, 'a.jpg in dir mode');
    const rn = await client3.rename(aEnt.id, '', 'a2.jpg');
    assert.ok(rn && rn.op === 'ok', 'rename: ' + JSON.stringify(rn));
    assert.ok(fs.existsSync(path.join(home2, 'Pictures', 'a2.jpg')), 'renamed on disk');
    const newDir = l1.entries.find(e => e.dir && e.name === '新文件夹');
    const del = await client3.del('', newDir.path);
    assert.ok(del && del.op === 'ok', 'del empty dir: ' + JSON.stringify(del));
    const delFull = await client3.del('', dirEnt.path);
    assert.ok(delFull && delFull.op === 'err', 'non-empty dir must be refused');
    writeOn = false;
    const blocked = await client3.del(aEnt.id, '');
    assert.ok(blocked && blocked.op === 'err' && /关闭了文件管理/.test(blocked.msg), 'write-off gate: ' + JSON.stringify(blocked));
    writeOn = true;
    const picList2 = await client3.dir(dirEnt.path);
    const a2 = picList2.entries.find(e => !e.dir && e.name === 'a2.jpg');
    const delFile = await client3.del(a2.id, '');
    assert.ok(delFile && delFile.op === 'ok', 'del file: ' + JSON.stringify(delFile));
    assert.ok(!fs.existsSync(path.join(home2, 'Pictures', 'a2.jpg')), 'deleted on disk');
    fs.rmSync(home2, { recursive: true, force: true });
  }

  console.log('browse tests passed');
})().catch(e => { console.error(e); process.exit(1); });
