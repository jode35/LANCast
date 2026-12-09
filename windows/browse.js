'use strict';
/* 设备文件浏览（mode = "browse"，与安卓端 Browse.kt 同一协议）：
 * 已配对设备互相浏览对方的分类文件（图片/视频/音频/文档/安装包/压缩包/收藏 + 快捷访问），
 * 可看缩略图、把文件下载到本机。请求严格一问一答。
 * channel 抽象：{ sendJson(obj), sendBin(buf), onJson(cb), onBin(cb), onClose(cb) }，
 * 渲染层把 Session 适配成 channel（见 serveSession / clientChannel），测试用内存管道。 */
const fs = require('fs');
const path = require('path');
/* 注意：本文件是经典脚本，与 renderer.js 共享全局词法作用域——renderer.js 已声明 const os，
 * 这里再声明同名 const 会让整个文件在真实页面里直接抛错死掉（v17.20 曾差点中招）。
 * 需要 os 时局部 require，不占全局名。 */

const T_REQ = 70, T_RES = 71, T_BIN = 72;
const EXT = {
  img: ['.jpg', '.jpeg', '.png', '.gif', '.webp', '.bmp', '.heic', '.avif'],
  vid: ['.mp4', '.mkv', '.mov', '.avi', '.webm', '.flv', '.wmv', '.m4v'],
  aud: ['.mp3', '.flac', '.wav', '.m4a', '.ogg', '.ape', '.aac', '.opus'],
  doc: ['.pdf', '.doc', '.docx', '.xls', '.xlsx', '.ppt', '.pptx', '.txt', '.md', '.csv', '.rtf'],
  apk: ['.exe', '.msi', '.apk'],
  zip: ['.zip', '.rar', '.7z', '.tar', '.gz', '.bz2', '.xz', '.tgz'],
};
const MIME = { '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png', '.gif': 'image/gif', '.webp': 'image/webp', '.bmp': 'image/bmp', '.mp4': 'video/mp4', '.mkv': 'video/x-matroska', '.mov': 'video/quicktime', '.avi': 'video/x-msvideo', '.webm': 'video/webm', '.mp3': 'audio/mpeg', '.flac': 'audio/flac', '.wav': 'audio/wav', '.m4a': 'audio/mp4', '.ogg': 'audio/ogg', '.pdf': 'application/pdf', '.zip': 'application/zip', '.rar': 'application/x-rar-compressed', '.7z': 'application/x-7z-compressed', '.apk': 'application/vnd.android.package-archive', '.exe': 'application/x-msdownload', '.txt': 'text/plain' };
const MAIN_CATS = ['img', 'vid', 'aud', 'doc', 'apk', 'zip', 'fav', 'all'];
const QUICK_CATS = ['desk', 'dl'];   // 电脑端快捷访问（手机端是截屏/应用集，由对方自己上报）

function classify(name) {
  const l = String(name).toLowerCase();
  for (const c of ['img', 'vid', 'aud', 'doc', 'apk', 'zip']) if (EXT[c].some(e => l.endsWith(e))) return c;
  return null;
}
function mimeOf(name) { return MIME[path.extname(String(name)).toLowerCase()] || 'application/octet-stream'; }
function encId(prefix, p) { return prefix + ':' + Buffer.from(p, 'utf8').toString('base64url'); }
function encDir(p) { return Buffer.from(p, 'utf8').toString('base64url'); }
function driveRoots() {
  if (process.platform !== 'win32') return [];
  const out = [];
  for (let i = 67; i <= 90; i++) { const d = String.fromCharCode(i) + ':\\'; try { if (fs.existsSync(d)) out.push(d); } catch {} }
  return out;
}
function decId(id) {
  const i = String(id).indexOf(':');
  if (i < 0) return null;
  try { return Buffer.from(String(id).slice(i + 1), 'base64url').toString('utf8'); } catch (e) { return null; }
}

/* ─────────────── 服务端（本机被浏览） ─────────────── */
function createServer(opts) {
  const home = opts.home;
  const favStore = opts.favStore;                    // { get(): string[], set(arr) }
  const thumbFor = opts.thumbFor || (() => null);    // (absPath) -> Buffer|null
  const allow = opts.allow || (() => true);
  const allowWrite = opts.allowWrite || (() => true);   // 删除/改名/新建：被浏览端单独开关（设置里可关）
  const DIRS = {
    Pictures: path.join(home, 'Pictures'), Videos: path.join(home, 'Videos'), Music: path.join(home, 'Music'),
    Documents: path.join(home, 'Documents'), Downloads: path.join(home, 'Downloads'), Desktop: path.join(home, 'Desktop'),
  };
  let cache = null;   // { cat: [item] }，item = {id,name,size,ts,mime,path}

  function walk(dir, recursive, cap, out) {
    let entries;
    try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch (e) { return; }
    for (const e of entries) {
      if (out.length >= cap) return;
      const p = path.join(dir, e.name);
      if (e.isDirectory()) { if (recursive) walk(p, true, cap, out); }
      else if (e.isFile()) {
        let st; try { st = fs.statSync(p); } catch (err) { continue; }
        out.push({ name: e.name, size: st.size, ts: st.mtimeMs, path: p });
      }
    }
  }
  function scan() {
    const cats = { img: [], vid: [], aud: [], doc: [], apk: [], zip: [], desk: [], dl: [] };
    const mediaRoots = { img: [DIRS.Pictures], vid: [DIRS.Videos], aud: [DIRS.Music] };
    for (const c of ['img', 'vid', 'aud']) {
      const raw = [];
      for (const r of mediaRoots[c]) walk(r, true, 20000, raw);
      for (const f of raw) if (classify(f.name) === c) cats[c].push(f);
    }
    const shared = [];
    for (const r of [DIRS.Documents, DIRS.Downloads, DIRS.Desktop]) walk(r, true, 30000, shared);
    for (const f of shared) { const c = classify(f.name); if (c === 'doc' || c === 'apk' || c === 'zip') cats[c].push(f); }
    for (const [cat, dir] of [['desk', DIRS.Desktop], ['dl', DIRS.Downloads]]) {
      const raw = []; walk(dir, false, 3000, raw);
      for (const f of raw) cats[cat].push(f);
    }
    for (const c of Object.keys(cats)) {
      cats[c].sort((a, b) => b.ts - a.ts);
      for (const f of cats[c]) { f.id = encId('w', f.path); f.mime = mimeOf(f.name); }
    }
    return cats;
  }
  function ensureScan() { if (!cache) cache = scan(); return cache; }
  function favItems() {
    const out = [];
    for (const p of favStore.get()) {
      let st; try { st = fs.statSync(p); } catch (e) { continue; }
      if (!st.isFile()) continue;
      out.push({ id: encId('w', p), name: path.basename(p), size: st.size, ts: st.mtimeMs, mime: mimeOf(p), path: p });
    }
    out.sort((a, b) => b.ts - a.ts);
    return out;
  }
  function resolve(id) {
    const p = decId(id);
    if (!p) return null;
    let st; try { st = fs.statSync(p); } catch (e) { return null; }
    if (!st.isFile()) return null;
    return { id, name: path.basename(p), size: st.size, ts: st.mtimeMs, mime: mimeOf(p), path: p };
  }
  function pub(it, favs) { return { id: it.id, name: it.name, size: it.size, ts: Math.round(it.ts), mime: it.mime, fav: favs.has(it.path) }; }

  function handle(ch) {
    let chain = Promise.resolve();
    ch.onJson(req => { chain = chain.then(() => serve(req)).catch(() => {}); });
    async function serve(req) {
      if (!allow()) { ch.sendJson({ op: 'err', msg: '对方已关闭文件浏览' }); return; }
      const favs = new Set(favStore.get());
      if (req.op === 'cats') {
        const c = ensureScan();
        const arr = [];
        for (const id of MAIN_CATS) arr.push({ id, n: id === 'all' ? -2 : id === 'fav' ? favItems().length : c[id].length });
        for (const id of QUICK_CATS) arr.push({ id, n: c[id].length });
        ch.sendJson({ op: 'cats', cats: arr });
      } else if (req.op === 'list') {
        const c = ensureScan();
        const all = req.cat === 'fav' ? favItems() : (c[req.cat] || []);
        const off = Math.max(0, Math.min(req.off | 0, all.length));
        const lim = Math.max(1, Math.min(req.lim | 0 || 60, 200));
        ch.sendJson({ op: 'list', cat: req.cat, total: all.length, items: all.slice(off, off + lim).map(it => pub(it, favs)) });
      } else if (req.op === 'thumb') {
        const it = resolve(req.id);
        const b = it ? thumbFor(it.path) : null;
        if (b) ch.sendBin(b); else ch.sendJson({ op: 'nothumb' });
      } else if (req.op === 'dir') {
        const token = String(req.path || '');
        if (!token) {
          const entries = [{ name: '用户文件夹', dir: true, path: encDir(home) }];
          for (const d of driveRoots()) entries.push({ name: d, dir: true, path: encDir(d) });
          ch.sendJson({ op: 'dir', path: '', entries });
        } else {
          let dirPath = '';
          try { dirPath = Buffer.from(token, 'base64url').toString('utf8'); } catch {}
          const entries = await new Promise(res => {
            fs.readdir(dirPath, { withFileTypes: true }, (err, ents) => {
              if (err) { res(null); return; }
              const list = [];
              const sorted = ents.filter(e => !e.name.startsWith('.'))
                .sort((a, b) => (Number(b.isDirectory()) - Number(a.isDirectory())) || a.name.localeCompare(b.name));
              for (const e of sorted.slice(0, 1000)) {
                const abs = path.join(dirPath, e.name);
                if (e.isDirectory()) list.push({ name: e.name, dir: true, path: encDir(abs) });
                else {
                  let st = null; try { st = fs.statSync(abs); } catch {}
                  list.push({ name: e.name, dir: false, id: encId('w', abs), size: st ? st.size : 0, ts: st ? Math.round(st.mtimeMs) : 0, mime: mimeOf(e.name), fav: favs.has(abs) });
                }
              }
              res(list);
            });
          });
          if (!entries) { ch.sendJson({ op: 'err', msg: '目录打不开' }); return; }
          ch.sendJson({ op: 'dir', path: token, entries });
        }
      } else if (req.op === 'fav') {
        const p = decId(req.id);
        if (p) {
          const arr = favStore.get().filter(x => x !== p);
          if (req.on) arr.push(p);
          favStore.set(arr);
        }
        ch.sendJson({ op: 'ok' });
      } else if (req.op === 'search') {
        const q = String(req.q || '').trim().toLowerCase();
        const hits = [];
        if (q) {
          const c = ensureScan();
          for (const cat of ['img', 'vid', 'aud', 'doc', 'apk', 'zip']) {
            for (const it of c[cat]) { if (it.name.toLowerCase().includes(q)) { hits.push(it); if (hits.length >= 200) break; } }
            if (hits.length >= 200) break;
          }
        }
        ch.sendJson({ op: 'list', cat: 'search', total: hits.length, items: hits.map(it => pub(it, favs)) });
      } else if (req.op === 'get') {
        const it = resolve(req.id);
        if (!it) { ch.sendJson({ op: 'err', msg: '文件读不到（可能已被删除）' }); return; }
        ch.sendJson({ op: 'file', name: it.name, size: it.size, mime: it.mime });
        let failed = false;
        await new Promise(done => {
          const rs = fs.createReadStream(it.path, { highWaterMark: 256 * 1024 });
          rs.on('data', d => ch.sendBin(d));
          rs.on('end', () => done());
          rs.on('error', () => { failed = true; done(); });   // 读流出错绝不能报 done：对方会把截断文件当完整文件收下
        });
        if (failed) { ch.sendJson({ op: 'err', msg: '读取文件出错' }); return; }
        ch.sendJson({ op: 'done' });
      } else if (req.op === 'del' || req.op === 'rename' || req.op === 'mkdir') {
        if (!allowWrite()) { ch.sendJson({ op: 'err', msg: '对方关闭了文件管理（删除 / 改名 / 新建）' }); return; }
        const decDir = t => { try { return Buffer.from(String(t || ''), 'base64url').toString('utf8'); } catch (e) { return ''; } };
        const srcPath = () => req.id ? decId(req.id) : (req.path ? decDir(req.path) : null);
        const okName = n => { n = String(n || '').trim(); return n && !/[\\/:*?"<>|]/.test(n) && n !== '.' && n !== '..' ? n : null; };
        try {
          if (req.op === 'mkdir') {
            const parent = req.path ? decDir(req.path) : '';
            const name = okName(req.name);
            if (!parent) { ch.sendJson({ op: 'err', msg: '先进入某个文件夹再新建' }); return; }
            if (!name) { ch.sendJson({ op: 'err', msg: '名字不合法' }); return; }
            const dest = path.join(parent, name);
            if (fs.existsSync(dest)) { ch.sendJson({ op: 'err', msg: '同名文件或文件夹已存在' }); return; }
            fs.mkdirSync(dest);
            ch.sendJson({ op: 'ok' });
          } else if (req.op === 'del') {
            const pth = srcPath();
            if (!pth) { ch.sendJson({ op: 'err', msg: '找不到这个文件' }); return; }
            const st = fs.lstatSync(pth);
            if (st.isDirectory()) fs.rmdirSync(pth); else fs.unlinkSync(pth);   // 文件夹非空时 rmdir 会抛错，走下面统一报错
            ch.sendJson({ op: 'ok' });
          } else {
            const pth = srcPath();
            const name = okName(req.name);
            if (!pth) { ch.sendJson({ op: 'err', msg: '找不到这个文件' }); return; }
            if (!name) { ch.sendJson({ op: 'err', msg: '名字不合法' }); return; }
            const dest = path.join(path.dirname(pth), name);
            if (fs.existsSync(dest)) { ch.sendJson({ op: 'err', msg: '同名文件已存在' }); return; }
            fs.renameSync(pth, dest);
            ch.sendJson({ op: 'ok' });
          }
        } catch (e) {
          ch.sendJson({ op: 'err', msg: req.op === 'del' ? '删除失败（文件夹非空或文件被占用）' : '操作失败：' + (e.message || e) });
        }
      } else {
        ch.sendJson({ op: 'err', msg: '未知请求' });
      }
    }
  }
  return { handle };
}

/* ─────────────── 客户端（本机浏览对方） ─────────────── */
function createClient(ch) {
  let noPermFlag = false;   // 对方（安卓）还没给瞬流媒体权限时，服务端在 cats 里带 noperm：分类计数全是 0，界面要给出原因而不是让人猜
  const queue = [];
  let waiter = null;
  function deliver(pkt) { if (waiter) { const w = waiter; waiter = null; w(pkt); } else queue.push(pkt); }
  ch.onJson(obj => deliver({ json: obj }));
  ch.onBin(buf => deliver({ bin: buf }));
  function next(timeoutMs) {
    if (queue.length) return Promise.resolve(queue.shift());
    return new Promise(res => {
      const w = pkt => { clearTimeout(to); res(pkt); };
      const to = setTimeout(() => { if (waiter === w) waiter = null; res(null); }, timeoutMs || 20000);
      waiter = w;
    });
  }
  /* 串行链：同一时刻只允许一个请求在途（服务端严格一问一答）。
   * 旧实现所有请求共用一个 waiter：列表页同时请求多张缩略图时后者覆盖前者的等待槽，
   * 响应张冠李戴、其余全部超时——这是浏览不稳定的真因之一（审计复现确认）。 */
  let chain = Promise.resolve();
  function enqueue(fn) { const r = chain.then(fn); chain = r.catch(() => {}); return r; }
  function request(obj, timeoutMs) {
    return enqueue(async () => { ch.sendJson(obj); const p = await next(timeoutMs); return p && p.json ? p.json : null; });
  }
  return {
    get noPerm() { return noPermFlag; },
    cats: async () => { const r = await request({ op: 'cats' }); if (r) noPermFlag = !!r.noperm; return r && r.cats ? r.cats : null; },
    list: (cat, off, lim) => request({ op: 'list', cat, off, lim }),
    search: q => request({ op: 'search', q }, 30000),
    dir: p => request({ op: 'dir', path: p }, 20000),
    fav: (id, on) => request({ op: 'fav', id, on }, 8000),
    del: (id, path) => request({ op: 'del', id, path }, 15000),
    rename: (id, path, name) => request({ op: 'rename', id, path, name }, 15000),
    mkdir: (path, name) => request({ op: 'mkdir', path, name }, 15000),
    thumb: id => enqueue(async () => { ch.sendJson({ op: 'thumb', id }); const p = await next(15000); return p && p.bin ? p.bin : null; }),
    /* 下载：onChunk(buf) 收内容；resolve 成 {name,size,mime} 或 null。整个下载占住串行链直到结束 */
    get: (id, onChunk) => enqueue(async () => {
      ch.sendJson({ op: 'get', id });
      const head = await next(20000);
      if (!head || !head.json || head.json.op !== 'file') return null;
      const meta = head.json;
      for (;;) {
        const p = await next(60000);
        if (!p) return null;
        if (p.bin) { if (onChunk) onChunk(p.bin); continue; }
        if (p.json && p.json.op === 'done') return meta;
        if (p.json && p.json.op === 'err') return null;
      }
    }),
  };
}

/* ─────────────── Session 适配（渲染层用） ─────────────── */
function serverChannel(s) {
  const cbs = { json: null, bin: null };
  const ch = {
    sendJson: o => s.sendJson(T_RES, o),
    sendBin: b => s.sendFrame(T_BIN, b),
    onJson: cb => { cbs.json = cb; }, onBin: cb => { cbs.bin = cb; }, onClose: () => {},
  };
  s.attach((t, f, pts, pl) => {
    if (t === T_REQ && cbs.json) { try { cbs.json(JSON.parse(pl.toString('utf8'))); } catch (e) {} }
  });
  return ch;
}
function clientChannel(s) {
  const cbs = { json: null, bin: null, close: null };
  const ch = {
    sendJson: o => s.sendJson(T_REQ, o),
    sendBin: b => s.sendFrame(T_BIN, b),
    onJson: cb => { cbs.json = cb; }, onBin: cb => { cbs.bin = cb; }, onClose: cb => { cbs.close = cb; },
  };
  s.attach((t, f, pts, pl) => {
    if (t === T_RES && cbs.json) { try { cbs.json(JSON.parse(pl.toString('utf8'))); } catch (e) {} }
    else if (t === T_BIN && cbs.bin) cbs.bin(pl);
  });
  s.onClose = () => { if (cbs.close) cbs.close(); };
  return ch;
}

const BW = { createServer, createClient, serverChannel, clientChannel, classify, mimeOf, MAIN_CATS, QUICK_CATS, T_REQ, T_RES, T_BIN };
if (typeof window !== 'undefined') window.BW = BW;
if (typeof module !== 'undefined' && module.exports) module.exports = BW;
