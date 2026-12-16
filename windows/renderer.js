'use strict';
/* 瞬流 Windows 端（渲染进程）
 * 传输：TCP 47800（视频/音频/控制复用一条连接）；发现：UDP 广播 47801
 * 视频：H.264 (Annex-B)，WebCodecs 硬件编解码，发送端拥塞时丢帧并等下一个关键帧（不花屏）
 * 音频：无损 PCM（Windows→手机为 float32，手机→Windows 为 int16），不经过任何有损编码
 * 文件互传：见 filexfer.js（同一个 TCP 47800 端口，握手时 mode = "file"，不占用投屏会话）
 * 配对：手机扫描本机二维码（mode = "pair"），双方交换密钥，之后互传/投屏无需输入任何 PIN
 * 屏幕控制：握手 v2 + T_INPUT(22)。本机作被控方时，指令交给主进程（inject.js）用 SendInput 执行；
 *           本机作观看方时，鼠标 / 键盘由 controller.js 编码后发给对方（安卓：触摸语义；Windows：鼠标键盘语义）。详见 docs/PROTOCOL.md 第 11、12 节
 */
const net = require('net');
const dgram = require('dgram');
const os = require('os');
const crypto = require('crypto');
const { ipcRenderer, clipboard } = require('electron');
const proto = require('./proto');                 // 握手 v2（身份证明 / 能力 / 控制授权）
const { RemoteControl } = require('./controller'); // 观看方：鼠标键盘 → 控制指令
/* 被控端的输入注入（SendInput）必须在「渲染进程」里执行，不能放在主进程：
 * 主进程的线程同时是瞬流自己窗口的 UI 线程。对方点瞬流窗口的最小化 / 最大化 / 关闭时，Windows 会在这个线程里进入「按钮跟踪」的模态循环，
 * 一直等到鼠标抬起才返回；而「抬起」指令正排在同一个线程的队列里 → 永远轮不到执行，整个控制就死锁了（鼠标键一直按着、画面和操作全卡死）。
 * 渲染进程是独立进程，不会被这个模态循环卡住；而且少了「渲染进程 → 主进程」一跳 IPC，指令到执行更快。 */
const { createInjector } = require('./inject');
const { factories: injFactories } = require('./inject-win');
let injBlockedCb = null;
const injector = createInjector({
  factories: injFactories,
  log: m => console.log('[inject]', m),
  onBlocked: () => { if (injBlockedCb) injBlockedCb(); }
});
const LL = require('./lossless');
/* ── 统一全屏管理（用户点名：所有全屏按钮都必须是真全屏，且互相独立、互不干扰）──
 * 物理全屏只有一个：主进程 setFullScreen（系统级真全屏）。独立性靠「归属」：
 * 谁进入的归谁；一个功能收起 / 结束时只退自己占着的全屏，绝不替别人退；
 * 别人占着时点我的全屏按钮 = 接管归属（窗口不动、不闪烁），再点一次才退出。
 * 状态以主进程广播的 fs-state 为准，各功能只订阅自己的归属状态。 */
const FS = (() => {
  let on = false;        // 窗口当前是否全屏（主进程为准）
  let owner = null;      // 当前归属：'chat' | 'music' | 'viewer' | 'call' | 'app'（应用基线） | null
  let enteredWindow = false;   // 当前全屏是不是某个功能从窗口模式拉起来的：是 → 该功能退出时真关全屏；否（应用基线）→ 退出只把归属还给 'app'，窗口保持全屏
  const subs = {};
  function notify() { for (const k in subs) { try { subs[k](on && owner === k); } catch {} } }
  ipcRenderer.on('fs-state', (e, st) => {
    if (!st) return;
    if (st.ok === false) { toast('全屏失败：' + (st.error || '未知原因')); return; }
    on = !!st.on;
    if (!on) { owner = null; enteredWindow = false; }
    else if (owner === null) owner = 'app';   // 全屏开着但没人认领 = 应用基线全屏（打开软件就是这个状态）
    notify();
  });
  function enter(me) {
    if (!on) { owner = me; enteredWindow = true; try { ipcRenderer.send('fs-set', true); } catch {} }
    else if (owner !== me) { owner = me; notify(); }
  }
  function exitIfMine(me) {
    if (on && owner === me) {
      if (enteredWindow) { try { ipcRenderer.send('fs-set', false); } catch {} }
      else { owner = 'app'; notify(); }   // 基线全屏下退出功能全屏：归属还给应用，窗口保持全屏、不闪不跳
    }
  }
  return {
    on: () => on,
    owner: () => owner,
    enter,
    exitIfMine,
    toggle(me) { if (on && owner === me) exitIfMine(me); else enter(me); },
    subscribe(me, cb) { subs[me] = cb; },
  };
})();                 // 「极致无损」：原始像素 + 差异块 + DEFLATE（纯无损），见 docs/PROTOCOL.md 6.1
const NU = require('./netutil');                  // 网络地址分类 / 排序 / 并行探测 / 配对链接（蒲公英等虚拟局域网适配），见 docs/PROTOCOL.md 第 15 节

const PORT = 47800, DISC_PORT = 47801;
const T = { HELLO: 1, CHALLENGE: 2, ACCEPT: 3, REJECT: 4, CTRL: 5, VCONFIG: 16, VFRAME: 17, ACONFIG: 18, ADATA: 19, PING: 20, PONG: 21, INPUT: 22 };
const QUALITY = {
  lossless: { bpp: 0.30, max: 100e6, min: 10e6 },
  balanced: { bpp: 0.16, max: 50e6, min: 6e6 },
  smooth:   { bpp: 0.08, max: 25e6, min: 4e6 }
};
const QUALITY_HINT = {
  extreme: '该模式为极致模式，对设备性能和网速要求极高，易出现黑屏、卡顿等问题，按需开启！'
};
const $ = s => document.querySelector(s);
const clamp = (v, a, b) => Math.min(b, Math.max(a, v));
const even = n => Math.max(2, Math.floor(n / 2) * 2);
const LS = {
  get(k, d) { try { const v = localStorage.getItem(k); return v === null ? d : v; } catch { return d; } },
  set(k, v) { try { localStorage.setItem(k, String(v)); } catch {} }
};

function newPin() { const p = String(crypto.randomInt(0, 10000000000)).padStart(10, '0'); LS.set('pin', p); return p; }   // 10 位（旧版 6 位继续可用）：设备经虚拟局域网暴露给更大范围，抓到一次握手包就能离线穷举 6 位的密钥
let myId = LS.get('id', null);
if (!myId) { myId = crypto.randomBytes(8).toString('hex'); LS.set('id', myId); }
let myPin = LS.get('pin', null) || newPin();
let myName = (LS.get('name', '') || '').trim() || os.hostname();   // 设备名称：可在「本机」卡片里改，默认电脑名

/* 头像：用户选的图片原文件逐字节保存（不重新编码、不压缩、不改尺寸 = 严格无损）；
 * 显示时与主流社交媒体一致：按 EXIF 方向转正 → 居中裁成正方形（object-fit:cover）→ 圆形裁切。 */
const AVATAR_MAX = 30 * 1024 * 1024;
let avatarUrl = '';
function avatarPath() { const d = ipcRenderer.sendSync('get-path', 'userData'); return d ? require('path').join(d, 'avatar.orig') : ''; }
function renderAvatar() {
  const fs = require('fs'), img = $('#avImg'), ph = $('#avPh'), clr = $('#avClear');
  if (!img) return;
  ph.innerHTML = AV_ICON.pc;                                   // 本机没设头像：显示电脑图标
  if (avatarUrl) { URL.revokeObjectURL(avatarUrl); avatarUrl = ''; }
  try {
    const p = avatarPath();
    if (p && fs.existsSync(p)) avatarUrl = URL.createObjectURL(new Blob([fs.readFileSync(p)]));
  } catch {}
  img.hidden = !avatarUrl; ph.hidden = !!avatarUrl; clr.hidden = !avatarUrl;
  img.onerror = () => { if (!avatarUrl) return; img.hidden = true; ph.hidden = false; ph.innerHTML = AV_ICON.pc; };   // 本机原图解不出来：显示电脑图标（「移除」仍可用）
  if (avatarUrl) img.src = avatarUrl;
  img.style.cursor = avatarUrl ? 'zoom-in' : ''; img.title = avatarUrl ? '点击查看原图' : '';
  img.onclick = () => { if (avatarUrl) showAvatarFull(avatarUrl); };       // 本机原图：无损、完整不裁剪（与安卓 viewMine 一致）
}

/* 全屏查看头像（与安卓 Avatar.show 一致）：黑底、完整不裁剪；滚轮 / 双指缩放（1~8 倍）、放大后拖动，单击或 Esc 关闭。
 * 本机 = 原图（逐字节无损）；对方 = 对方分享过来的那份（docs/PROTOCOL.md 第 20 节）。 */
let avViewer = null;
function showAvatarFull(url) {
  if (!url) return;
  if (avViewer) avViewer.close();
  const ov = document.createElement('div'); ov.id = 'avViewer';
  const im = document.createElement('img'); im.alt = ''; im.draggable = false;
  im.onerror = () => { close(); toast('这张图片无法显示'); };
  im.src = url;
  ov.appendChild(im); document.body.appendChild(ov);
  let s = 1, tx = 0, ty = 0, moved = false, drag = null;
  const pts = new Map(); let pinch = null;
  const apply = () => { im.style.transform = 'translate(' + tx + 'px,' + ty + 'px) scale(' + s + ')'; im.style.cursor = s > 1.01 ? 'grab' : 'zoom-out'; };
  const zoomAt = (ns, px, py) => {                            // 以 (px, py)（相对画面中心）为不动点缩放
    ns = Math.min(8, Math.max(1, ns)); const k = ns / s;
    tx = px - (px - tx) * k; ty = py - (py - ty) * k; s = ns;
    if (s <= 1.02) { s = 1; tx = ty = 0; }
    apply();
  };
  const rel = e => { const r = ov.getBoundingClientRect(); return [e.clientX - r.left - r.width / 2, e.clientY - r.top - r.height / 2]; };
  ov.addEventListener('wheel', e => { e.preventDefault(); const [px, py] = rel(e); zoomAt(s * (e.deltaY < 0 ? 1.15 : 1 / 1.15), px, py); }, { passive: false });
  ov.addEventListener('pointerdown', e => {
    ov.setPointerCapture(e.pointerId); pts.set(e.pointerId, [e.clientX, e.clientY]); moved = pts.size > 1 ? true : false;
    if (pts.size === 1) drag = { x: e.clientX, y: e.clientY, tx, ty };
    else if (pts.size === 2) { const [a, b] = [...pts.values()]; pinch = { d: Math.hypot(a[0] - b[0], a[1] - b[1]) || 1, s }; drag = null; }
  });
  ov.addEventListener('pointermove', e => {
    if (!pts.has(e.pointerId)) return; pts.set(e.pointerId, [e.clientX, e.clientY]);
    if (pts.size >= 2 && pinch) {
      const [a, b] = [...pts.values()], d = Math.hypot(a[0] - b[0], a[1] - b[1]);
      const r = ov.getBoundingClientRect(); zoomAt(pinch.s * d / pinch.d, (a[0] + b[0]) / 2 - r.left - r.width / 2, (a[1] + b[1]) / 2 - r.top - r.height / 2); return;
    }
    if (drag) {
      const dx = e.clientX - drag.x, dy = e.clientY - drag.y;
      if (Math.hypot(dx, dy) > 6) moved = true;
      if (s > 1.01) { tx = drag.tx + dx; ty = drag.ty + dy; apply(); }
    }
  });
  const up = e => {
    if (!pts.has(e.pointerId)) return; pts.delete(e.pointerId);
    if (pts.size < 2) pinch = null;
    if (pts.size === 0) { const wasClick = !moved && e.type === 'pointerup'; drag = null; if (wasClick) close(); }
    else if (pts.size === 1) { const [x, y] = [...pts.values()][0]; drag = { x, y, tx, ty }; }
  };
  ov.addEventListener('pointerup', up); ov.addEventListener('pointercancel', up);
  const onKey = e => { if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); close(); } };
  function close() { document.removeEventListener('keydown', onKey, true); ov.remove(); if (avViewer && avViewer.ov === ov) avViewer = null; }
  document.addEventListener('keydown', onKey, true);
  apply(); avViewer = { ov, close };
}

/* ───────── 头像同步（docs/PROTOCOL.md 第 20 节）─────────
 * 本机头像原文件逐字节无损保存，并原样分享给对方。
 * 对方头像缓存在 userData/peer-avatars/<设备ID>.jpg，哈希记在 LS 的 pav:<设备ID>。 */
let avMine = null;                                   // { h, buf } 缓存
const avPeerUrls = new Map();                        // peerId → { h, url }
function userDataDir() { return ipcRenderer.sendSync('get-path', 'userData') || ''; }
function avSafeId(id) { return String(id || '').replace(/[^0-9a-zA-Z_-]/g, '').slice(0, 64); }
function peerAvPath(id) {
  const d = userDataDir(), sid = avSafeId(id); if (!d || !sid) return '';
  const dir = require('path').join(d, 'peer-avatars');
  try { require('fs').mkdirSync(dir, { recursive: true }); } catch {}
  return require('path').join(dir, sid + '.jpg');
}
function avatarMine() {                              // 给聊天 hub 用：{ h, buf } 或 null —— 无损：直接分享 avatar.orig 原文件字节
  const fs = require('fs'), p = avatarPath();
  try {
    if (!p || !fs.existsSync(p)) return null;
    const st = fs.statSync(p), mt = st.mtimeMs + ':' + st.size;
    if (!avMine || avMine.mt !== mt) { const buf = fs.readFileSync(p); avMine = { mt, buf, h: require('crypto').createHash('sha256').update(buf).digest('hex').slice(0, 32) }; }
    return avMine;
  } catch { return null; }
}
function announceAvatar() {                           // 头像变了：清缓存并通知所有已连上的对方
  avMine = null;
  try { if (window.CH && CH.hub) CH.hub.announceAvatar(); } catch {}
}
/* ───────── 主页介绍（docs/PROTOCOL.md 第 21 节）：本机存 LS 'bio:mine'，对方的存 'bio:<设备ID>' ───────── */
const BIO_MAX = 200;
function bioMine() { return String(LS.get('bio:mine', '') || ''); }
function peerBio(id) { return String(LS.get('bio:' + avSafeId(id), '') || ''); }
function setPeerBio(id, t) { LS.set('bio:' + avSafeId(id), String(t || '').trim().slice(0, 800)); }
function initBio() {
  const ta = $('#bioIn'), cnt = $('#bioCnt');
  ta.value = bioMine();
  const upd = () => { cnt.textContent = [...ta.value].length + ' / ' + BIO_MAX; };
  ta.oninput = () => { const a = [...ta.value]; if (a.length > BIO_MAX) ta.value = a.slice(0, BIO_MAX).join(''); upd(); };
  upd();
  $('#bioSave').onclick = () => {
    const t = [...ta.value.trim()].slice(0, BIO_MAX).join('');
    LS.set('bio:mine', t); ta.value = t; upd();
    try { if (window.CH && CH.hub) CH.hub.announceBio(); } catch {}
    toast(t ? '主页介绍已保存' : '已清空主页介绍');
  };
}
function peerAvatarHash(id) {
  const h = LS.get('pav:' + avSafeId(id), '') || '';
  if (!h) return '';
  try { const p = peerAvPath(id), st = p && require('fs').statSync(p); if (!st || !st.size) return ''; } catch { return ''; }   // 缓存文件丢了 / 空了：当作没有，下次对方通告时会重新请求
  return h;
}
function setPeerAvatar(id, h, buf) {
  const fs = require('fs'), p = peerAvPath(id); if (!p) return;
  try {
    if (!h || !buf) { try { fs.unlinkSync(p); } catch {} LS.set('pav:' + avSafeId(id), ''); }
    else { fs.writeFileSync(p, buf); LS.set('pav:' + avSafeId(id), h); }
  } catch {}
  const old = avPeerUrls.get(id); if (old) { URL.revokeObjectURL(old.url); avPeerUrls.delete(id); }
}
function peerAvatarUrl(id) {                         // 没有头像返回 ''
  const h = peerAvatarHash(id); if (!h) return '';
  const c = avPeerUrls.get(id); if (c && c.h === h) return c.url;
  try {
    const p = peerAvPath(id), fs = require('fs');
    if (!p || !fs.existsSync(p)) return '';
    const url = URL.createObjectURL(new Blob([fs.readFileSync(p)]));
    if (c) URL.revokeObjectURL(c.url);
    avPeerUrls.set(id, { h, url }); return url;
  } catch { return ''; }
}
/* 没有头像、或头像解不出来（文件损坏 / 浏览器不支持的格式，如 HEIC）时：按对方设备类型显示电脑 / 手机图标；不再显示名字首字；只有明确是安卓才用手机图标，其余按电脑。
 * 解不出来的头像按 设备ID|哈希 记下来，重绘列表时直接显示图标，不再闪一下空白。 */
const AV_ICON = {
  pc: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="3" y="4" width="18" height="12" rx="2"/><path d="M8 20h8M12 16v4"/></svg>',
  phone: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="7" y="2.5" width="10" height="19" rx="2.2"/><path d="M11 18.5h2"/></svg>'
};
const avBad = new Set();
function peerPlatform(id) { try { const r = loadPairs().find(x => x.id === id); return r ? String(r.platform || '') : ''; } catch { return ''; } }
function avatarFallback(el, id) {
  el.textContent = ''; el.classList.add('devfb');
  el.innerHTML = peerPlatform(id) === 'android' ? AV_ICON.phone : AV_ICON.pc;      // 只有明确是安卓才用手机图标，其余（含旧配对记录没写类型）按电脑，与默认平台 windows 一致
  el.style.cursor = ''; el.removeAttribute('title'); el.onclick = null;       // 没有可看的大图了：不再响应点击
}
function fillAvatarEl(el, id, name, clickable) {    // 在 .pav 元素里显示对方头像（没有头像 / 解不出来就显示设备图标）；clickable = 点击全屏查看大图
  const url = peerAvatarUrl(id), key = id + '|' + peerAvatarHash(id);
  el.textContent = ''; el.classList.remove('devfb');
  el.style.cursor = ''; el.removeAttribute('title'); el.onclick = null;
  if (!url) { avatarFallback(el, id); return; }                       // 对方没设头像：同样显示设备图标
  if (avBad.has(key)) { avatarFallback(el, id); return; }
  const im = document.createElement('img'); im.alt = '';
  const bad = () => { if (im.parentNode !== el) return; avBad.add(key); avatarFallback(el, id); };
  im.onerror = bad; im.onload = () => { if (!im.naturalWidth) bad(); };
  im.src = url; el.appendChild(im);
  if (clickable) { el.style.cursor = 'zoom-in'; el.title = '点击查看头像'; el.onclick = e => { e.stopPropagation(); showAvatarFull(peerAvatarUrl(id) || url); }; }
}
function initAvatar() {
  const fs = require('fs');
  $('#avPick').onclick = () => $('#avFile').click();
  const nameIn = $('#nameIn');                                  // 设备名称：保存后用于配对二维码、发现广播和聊天；留空 = 恢复为电脑名
  nameIn.value = myName;
  $('#nameSave').onclick = () => {
    const v = nameIn.value.trim().slice(0, 40);
    if (v && v !== os.hostname()) LS.set('name', v); else { try { localStorage.removeItem('name'); } catch {} }
    myName = v || os.hostname(); nameIn.value = myName;
    drawQr(true); try { if (window.CH && CH.hub) CH.hub.announceName(); } catch {}
    toast('设备名称已保存');
  };
  nameIn.onkeydown = e => { if (e.key === 'Enter') $('#nameSave').click(); };
  $('#avFile').onchange = e => {
    const f = e.target.files && e.target.files[0]; e.target.value = '';
    if (!f) return;
    if (f.size > AVATAR_MAX) return toast('图片超过 30MB，请换一张');
    const u = URL.createObjectURL(f), t = new Image();
    t.onload = () => {
      URL.revokeObjectURL(u);
      f.arrayBuffer().then(ab => { fs.writeFileSync(avatarPath(), Buffer.from(ab)); renderAvatar(); toast('头像已更新'); return announceAvatar(); })
        .catch(err => toast('保存头像失败：' + err.message));
    };
    t.onerror = () => { URL.revokeObjectURL(u); toast('无法使用这张图片'); };
    t.src = u;
  };
  $('#avClear').onclick = () => { try { fs.unlinkSync(avatarPath()); } catch {} renderAvatar(); announceAvatar(); };
  renderAvatar();
  
}

function avcCodec(w, h, fps) {            // 按分辨率*帧率选 H.264 High Profile 的 Level
  const mbps = Math.ceil(w / 16) * Math.ceil(h / 16) * fps;
  const lv = mbps <= 245760 ? 0x28 : mbps <= 522240 ? 0x2A : mbps <= 589824 ? 0x32 : mbps <= 983040 ? 0x33 : 0x34;
  return 'avc1.6400' + lv.toString(16).toUpperCase().padStart(2, '0');
}

/* ───────────────────────── 会话（TCP 封包） ─────────────────────────
 * 包头 16 字节(大端)：type u8 | flags u8 | reserved u16 | len u32 | pts u64(微秒)
 */
class Session {
  constructor(sock, isServer) {
    this.sock = sock; this.isServer = isServer; this.alive = true; this.state = 'init';
    this.chunks = []; this.have = 0;
    this.peerName = ''; this.peerPlatform = ''; this.mode = '';
    this.early = []; this.onPacket = (...a) => this.early.push(a);
    this.onClose = null; this.onCongestion = null;
    this.lastRx = Date.now(); this.rtt = 0; this.needKey = false; this.maxBacklog = 600000;
    sock.setNoDelay(true);
    sock.on('data', d => { this.lastRx = Date.now(); this._onData(d); });
    sock.on('error', e => this.close('连接错误: ' + e.message));
    sock.on('close', () => this.close('连接已断开'));
    this.timer = setInterval(() => {
      if (!this.alive || this.state !== 'ready') return;
      this._w(this._hdr(Buffer.allocUnsafe(16), T.PING, 0, performance.now() * 1000, 0));
      if (Date.now() - this.lastRx > this.idleLimit()) this.close('连接超时');
    }, 1000);
  }
  /* 心跳超时：对方在本机的真实局域网里 → 6 秒没动静就算断了；经虚拟局域网 / 移动网络（蜂窝切换、中继抖动都很常见）→ 放宽到 15 秒 */
  idleLimit() {
    if (this._lim) return this._lim;
    const ra = String(this.sock.remoteAddress || '').replace(/^::ffff:/, '');
    if (!ra) return 6000;
    return (this._lim = NU.isLanPeer(ra, myLocals()) ? 6000 : 15000);
  }
  attach(fn) { this.onPacket = fn; const e = this.early; this.early = []; for (const a of e) fn(...a); }
  /* 把底层 socket 交给文件互传使用：停止心跳和包解析，并把已读入但尚未处理的字节还给 socket */
  detach() {
    clearInterval(this.timer); this.detached = true; this.onClose = null; this.onPacket = () => {};
    const sock = this.sock; sock.removeAllListeners('data');
    const left = this.chunks.length ? Buffer.concat(this.chunks, this.have) : null;
    this.chunks = []; this.have = 0; sock.pause();
    if (left && left.length) sock.unshift(left);
    return sock;
  }
  _hdr(b, type, flags, pts, len) {
    b[0] = type; b[1] = flags; b.writeUInt16BE(0, 2); b.writeUInt32BE(len, 4);
    pts = Math.max(0, Math.floor(pts || 0));
    b.writeUInt32BE(Math.floor(pts / 4294967296) >>> 0, 8); b.writeUInt32BE(pts >>> 0, 12);
    return b;
  }
  _w(b) { if (this.alive) this.sock.write(b); }
  _merge() { if (this.chunks.length > 1) this.chunks = [Buffer.concat(this.chunks, this.have)]; }
  _onData(d) {
    this.chunks.push(d); this.have += d.length;
    for (;;) {
      if (this.have < 16) return;
      if (this.chunks[0].length < 16) this._merge();
      const len = this.chunks[0].readUInt32BE(4);
      if (len > 64 * 1024 * 1024) { this.close('收到非法数据'); return; }
      if (this.have < 16 + len) return;
      this._merge();
      const b = this.chunks[0];
      const type = b[0], flags = b[1];
      const pts = b.readUInt32BE(8) * 4294967296 + b.readUInt32BE(12);
      const payload = b.subarray(16, 16 + len);
      const rest = b.subarray(16 + len);
      this.chunks = rest.length ? [rest] : []; this.have = rest.length;
      this._dispatch(type, flags, pts, payload);
      if (!this.alive) return;
    }
  }
  _dispatch(t, f, pts, pl) {
    if (t === T.PING) { this._w(this._hdr(Buffer.allocUnsafe(16), T.PONG, 0, pts, 0)); return; }
    if (t === T.PONG) { this.rtt = (performance.now() * 1000 - pts) / 1000; return; }
    try { this.onPacket(t, f, pts, pl); } catch (e) { console.error('packet handler', e); }
  }
  sendJson(type, obj) {
    const body = Buffer.from(JSON.stringify(obj), 'utf8');
    const b = this._hdr(Buffer.allocUnsafe(16 + body.length), type, 0, 0, body.length);
    body.copy(b, 16); this._w(b);
  }
  sendCtrl(obj) { this.sendJson(T.CTRL, obj); }
  /* 原样发一帧（安全聊天用：正文是已经加密好的字节）。 */
  sendFrame(type, payload) {
    const b = this._hdr(Buffer.allocUnsafe(16 + payload.length), type, 0, 0, payload.length);
    payload.copy(b, 16); this._w(b);
  }
  sendAudio(b) { if (this.alive && this.sock.writableLength < 2e6) this.sock.write(b); }
  /* 视频：发送队列超过阈值 = 网络跟不上 → 丢弃该帧，并且在下一个关键帧到来前丢弃所有后续帧 */
  sendVideo(chunk) {
    if (!this.alive) return;
    const key = chunk.type === 'key', size = chunk.byteLength;
    if (this.needKey && !key) return;
    const q = this.sock.writableLength;
    if (q > 0 && q + size > this.maxBacklog) {
      this.needKey = true;
      if (this.onCongestion) this.onCongestion();
      return;
    }
    if (key) this.needKey = false;
    const b = this._hdr(Buffer.allocUnsafe(16 + size), T.VFRAME, key ? 1 : 0, chunk.timestamp, size);
    chunk.copyTo(b.subarray(16));
    this.sock.write(b);
  }
  /* 极致无损：整帧不丢、不降码率（丢了就断了差异链）。是否发送由调用方根据 writableLength 决定 */
  sendLossless(payload, full, pts) {
    if (!this.alive) return;
    const b = this._hdr(Buffer.allocUnsafe(16 + payload.length), T.VFRAME, full ? 1 : 0, pts, payload.length);
    payload.copy(b, 16); this.sock.write(b);
  }
  close(reason) {
    if (!this.alive) return;
    this.alive = false; clearInterval(this.timer);
    try { this.sock.destroy(); } catch {}
    if (this.onClose) { const f = this.onClose; this.onClose = null; f(reason); }
  }
}

/* ───────────────────────── 界面辅助 ───────────────────────── */
function setStatus(msg, err) { const e = $('#status'); e.textContent = msg; e.className = err ? 'err' : ''; }
function showViewer(on) { $('#home').hidden = on; $('#viewer').hidden = !on; V.dirty = true; if (typeof barSetHidden === 'function' && barHidden) barSetHidden(false); }
function ask(title, msg, opts = {}) {
  return new Promise(res => {
    $('#mt').textContent = title; $('#mm').textContent = msg;
    const inp = $('#mi'); inp.hidden = !opts.input; inp.value = opts.value || ''; inp.placeholder = opts.placeholder || '';
    inp.maxLength = opts.maxlength || 12; inp.inputMode = opts.plain ? 'text' : 'numeric'; inp.style.letterSpacing = opts.plain ? 'normal' : '';
    inp.onkeydown = e => { if (e.key === 'Enter' && !e.isComposing) { e.preventDefault(); const f = $('#mb').firstChild; if (f) f.click(); } };
    const box = $('#mb'); box.innerHTML = '';
    const mc = $('#mc');                                   // 选项列表（可选）：一行一个选项，行间细线；点哪行 res({ i: 行号 })
    if (mc) {
      mc.innerHTML = ''; mc.hidden = !(opts.choices && opts.choices.length);
      (opts.choices || []).forEach((c, i) => {
        const b = document.createElement('button'); b.type = 'button'; b.className = 'opt';
        const ic = document.createElement('span'); ic.className = 'oi'; ic.textContent = c.icon || '';
        const tx = document.createElement('span'); tx.className = 'ot';
        const nm = document.createElement('b'); nm.textContent = c.name || '';
        const ds = document.createElement('span'); ds.textContent = c.desc || '';
        tx.appendChild(nm); tx.appendChild(ds);
        const ch = document.createElement('span'); ch.className = 'oc'; ch.textContent = '›';
        b.appendChild(ic); b.appendChild(tx); b.appendChild(ch);
        b.onclick = () => { $('#modal').hidden = true; res({ i, v: '', raw: '' }); };
        mc.appendChild(b);
      });
    }
    (opts.buttons || ['确定']).forEach((t, i) => {
      const b = document.createElement('button'); b.textContent = t; if (i === 0 && !(opts.choices && opts.choices.length)) b.className = 'primary';
      b.onclick = () => { $('#modal').hidden = true; res({ i: (opts.choices && opts.choices.length) ? -1 : i, v: inp.value.trim(), raw: inp.value }); };
      box.appendChild(b);
    });
    $('#modal').hidden = false; if (opts.input) inp.focus();
  });
}

/* ───────────────────────── 设备发现 + 服务端 ───────────────────────── */
const peers = new Map();
let cur = null;            // 当前会话：{ stop(reason) }
let reserved = false;      // 正在连接/等待用户确认
const isBusy = () => !!cur || reserved;

/* ───────────────────────── 扫码配对 ─────────────────────────
 * 二维码内容（= 「配对链接」，可复制粘贴）：lancast://pair?v=2&id=本机ID&n=名称&p=配对密钥&port=端口&ip=IP1,IP2（局域网地址在前，虚拟局域网地址在后）
 * 手机扫码后，用「配对密钥」连到本机（mode = "pair"），并把手机自己的配对密钥加密后一起交给本机，
 * 于是双方都拿到了对方的密钥：之后手机 → 电脑、电脑 → 手机的文件互传和投屏都不用再输入任何 PIN。
 * 手机的密钥用「本机密钥 + 一次性随机数」派生的流密码加密，旁听局域网流量的人拿不到。
 */
function myLocals() { return NU.localAddrs(os.networkInterfaces()); }   // 本机的可用 IPv4：{ ip, prefix, iface, kind: lan | overlay | junk }
/* 二维码 / 配对链接里放的本机地址：真实局域网在前，虚拟局域网（蒲公英 / ZeroTier / Tailscale 等）在后；
 * 虚拟机、Docker、蓝牙一类的网卡只有别无选择时才用。 */
function lanIPs() { return NU.qrAddrs(myLocals()); }
function pairText() {
  return NU.buildPairLink({ id: myId, name: myName, pin: myPin, port: PORT, ips: lanIPs() });
}
let lastQr = '';
function drawQr(force) {
  const t = pairText();
  if (!force && t === lastQr) return;
  lastQr = t;
  $('#me').textContent = myName + '  ' + (NU.describeNet(myLocals()) || lanIPs().join(' / ') || '未连接网络');
  try { QR.toCanvas($('#qr'), t, { target: 172, margin: 4 }); }
  catch (e) { setStatus('二维码生成失败：' + e.message, true); }
}
function loadPairs() { try { const a = JSON.parse(LS.get('pairs', '[]')); return Array.isArray(a) ? a : []; } catch { return []; } }
/* 保存配对记录。同一台设备再次配对时，旧的地址不丢：并进备用地址列表（最多 6 个）——这样在家里用局域网配对过、
 * 出门后用虚拟局域网（蒲公英）连的时候，两条路都还记得。 */
function savePair(p) {
  const all = loadPairs(), old = all.find(x => x.id === p.id);
  const m = NU.mergeAddrs(p.ip, p.ips, old ? NU.recAddrs(old) : []);
  const a = all.filter(x => x.id !== p.id); a.push({ ...p, ip: m.ip, ips: m.ips }); LS.set('pairs', JSON.stringify(a));
}
/* 刚刚经由 host 连通并通过了认证：把这个地址排到最前，下次直接用 */
function notePath(pin, host) {
  const a = loadPairs(), i = a.findIndex(p => p.pin === pin);
  if (i < 0 || a[i].ip === host) return;
  const m = NU.mergeAddrs(host, a[i].ips, NU.recAddrs(a[i]));
  a[i] = { ...a[i], ip: m.ip, ips: m.ips }; LS.set('pairs', JSON.stringify(a));
}
/* 对方改了设备名称：只更新已配对记录里的名字，并刷新主页设备列表 */
function setPeerName(id, name) {
  const n = String(name || '').trim().slice(0, 64), a = loadPairs(), i = a.findIndex(p => p.id === id);
  if (!n || i < 0 || a[i].name === n) return;
  a[i] = { ...a[i], name: n }; LS.set('pairs', JSON.stringify(a));
  try { renderPeers(); } catch {}
}
function forgetPair(id) { LS.set('pairs', JSON.stringify(loadPairs().filter(x => x.id !== id))); }
/* 之前确认过对方是 v2 设备：以后连它就必须带正确的 proof（防降级）；验证通过一次后，旧配对自动升级成 v2 */
function pairRequiresProof(pin) { return loadPairs().some(p => p.pin === pin && (p.ver | 0) >= 2); }
function noteV2(pin) {
  const a = loadPairs();
  if (!a.some(p => p.pin === pin && (p.ver | 0) < 2)) return;
  LS.set('pairs', JSON.stringify(a.map(p => (p.pin === pin && (p.ver | 0) < 2) ? { ...p, ver: 2 } : p)));
}
/* 已配对设备 = 保存的配对记录 + 局域网发现到的最新 IP（手机换了 IP 也能自动跟上） */
function pairedDevices() {
  const now = Date.now(), locals = myLocals();
  return loadPairs().map(p => {
    const live = peers.get(p.id), online = !!live && now - live.seen < 6000, ip = live ? live.ip : p.ip;
    return { id: p.id, name: p.name || '未知设备', platform: p.platform, pin: p.pin,
      ip, ips: NU.recAddrs(p), port: live ? live.port : (p.port || PORT), online,
      via: online ? NU.pathLabel(ip, locals) : '' };          // 局域网直连 / 虚拟局域网 / 远程连接
  }).sort((a, b) => (b.online - a.online) || a.name.localeCompare(b.name));
}
function pairKey(secret, nonce) { return crypto.createHmac('sha256', secret).update(nonce + ':pair').digest(); }
function handlePair(s, j) {                 // 手机已用本机密钥通过认证；解出它自己的密钥并记下来
  let pin = '';
  try {
    const key = pairKey(myPin, s.nonce), enc = Buffer.from(String(j.pk || ''), 'hex');
    pin = Buffer.from(enc.map((b, i) => b ^ key[i % key.length])).toString('utf8');
  } catch {}
  const id = String(j.id || '');
  if (!/^\d{4,12}$/.test(pin) || !/^[0-9a-zA-Z]{4,64}$/.test(id)) { rejectAndClose(s, '配对信息不完整，请重新扫码'); return; }
  const ip = (s.sock.remoteAddress || '').replace(/^::ffff:/, '');
  const ips = NU.cleanIps(j.ips, NU.MAX_ADDRS).filter(x => x !== ip);      // 对方自己报的其他地址（局域网 + 虚拟局域网），记作备用
  savePair({ id, name: s.peerName, platform: s.peerPlatform, ip, ips, port: Number(j.port) || PORT, pin, ver: s.peerVer || 1 });
  acceptSession(s);
  ipcRenderer.send('focus');
  setStatus('已与「' + s.peerName + '」配对成功：现在可以互传文件、互相投屏了');
  renderPeers();
  setTimeout(() => s.close('配对完成'), 600);
}

/* ───────────────────────── 配对链接（不在一起 / 跨网络） ─────────────────────────
 * 二维码要面对面扫；用蒲公英等虚拟局域网跨网络互联时，两台设备往往不在一起。所以二维码里的内容同样可以当「配对链接」复制粘贴
 * （lancast://pair?...，各端都有「复制配对链接」/「粘贴配对链接」），收到链接的一方扮演「扫码的一方」：
 * 用链接里的密钥连到对方（mode = "pair"），同时把自己的密钥加密后交给对方，双方各自记下对方。链接里含配对密钥，请只发给你信任的人。 */
function connectPair(host, port, peerPin, wantId) {
  return new Promise((resolve, reject) => {
    const sock = net.connect({ host, port });
    const s = new Session(sock, false);
    const cn = crypto.randomBytes(16).toString('hex');
    let done = false, ch = null;
    const fail = e => { if (done) return; done = true; clearTimeout(to); s.close(e.message); reject(e); };
    const to = setTimeout(() => fail(new Error('连接 ' + host + ' 超时')), 10000);
    s.onClose = r => fail(new Error(r));
    s.onPacket = (t, f, pts, pl) => {
      let j = {}; try { j = JSON.parse(pl.toString('utf8')); } catch {}
      if (t === T.CHALLENGE) {
        ch = j;
        if (j.id === myId) { fail(new Error('这是本机，不能和自己配对')); return; }
        if (j.id && wantId && j.id !== wantId) { fail(new Error('对方不是链接里的那台设备（可能链接已过期，或这个地址被别的设备占用了）')); return; }
        s.sendJson(T.HELLO, proto.buildPairHello({ name: myName, id: myId, pin: peerPin, nonce: j.nonce, cn, myPin, port: PORT, ips: lanIPs() }));
      } else if (t === T.ACCEPT) {
        const r = ch ? proto.checkAccept({ challenge: ch, accept: j, pin: peerPin, cn, requiresProof: false }) : { ok: false, error: '协议不匹配' };
        if (!r.ok) { fail(new Error(r.error)); return; }
        done = true; clearTimeout(to); s.onClose = null; s.close('配对完成');
        resolve({ id: ch.id || wantId, name: String(ch.name || '未知设备').slice(0, 64), platform: String(ch.platform || 'windows').slice(0, 16), port, pin: peerPin, ver: r.peerVer });
      } else if (t === T.REJECT) fail(new Error(j.reason || '被拒绝'));
    };
  });
}
let linkBusy = false;
function setNetMsg(msg, err) { const e = $('#netMsg'); e.textContent = msg || ''; e.className = err ? 'err' : 'okmsg'; }
function copyLink() {
  try { clipboard.writeText(pairText()); setNetMsg('已复制本机的配对链接，发给另一台设备：手机点「粘贴配对链接」，电脑粘贴到首页「链接配对」里。链接里含配对密钥，请只发给你信任的人；刷新二维码后旧链接失效。'); }
  catch (e) { setNetMsg('复制失败：' + e.message, true); }
}
/* 图片里认二维码（v17.11）：jsQR 多尺度轮试（原图 / 1600 / 1000 / 640 四档宽度）× 正反相，任一认出即返回 */
function decodeQrImageFile(file) {
  return new Promise((resolve) => {
    let jsQR = null;
    try { jsQR = require('jsqr'); } catch { resolve(null); return; }
    const url = URL.createObjectURL(file);
    const img = new Image();
    img.onload = () => {
      URL.revokeObjectURL(url);
      try {
        const W = img.naturalWidth, H = img.naturalHeight;
        const widths = [W, 1600, 1000, 640].filter((w, i, a) => w >= 240 && a.indexOf(w) === i);
        for (const w of widths) {
          const scale = w / W, h = Math.max(1, Math.round(H * scale));
          const c = document.createElement('canvas'); c.width = w; c.height = h;
          const g = c.getContext('2d'); g.drawImage(img, 0, 0, w, h);
          const d = g.getImageData(0, 0, w, h);
          const r = jsQR(d.data, w, h, { inversionAttempts: 'attemptBoth' });
          if (r && r.data) { resolve(r.data); return; }
        }
        resolve(null);
      } catch { resolve(null); }
    };
    img.onerror = () => { URL.revokeObjectURL(url); resolve(null); };
    img.src = url;
  });
}

async function pairByLink() {
  if (linkBusy) return;
  let text = $('#linkIn').value;
  if (!String(text || '').trim()) { try { text = clipboard.readText(); } catch {} }       // 输入框是空的就读剪贴板
  const info = NU.parsePairLink(text);
  if (!info) { setNetMsg('这不是瞬流Pro的配对链接。请在另一台设备上点「复制配对链接」，再粘贴到这里（以 lancast://pair? 开头）。', true); return; }
  if (info.id === myId) { setNetMsg('这是本机自己的配对链接，请粘贴另一台设备的。', true); return; }
  linkBusy = true; $('#linkGo').disabled = true;
  try {
    const locals = myLocals();
    setNetMsg('正在连接「' + info.name + '」…');
    const reach = await NU.probe(NU.order(info.ips, locals), info.port, { connect: net.connect, all: true, timeoutMs: 3500 });
    if (!reach.length) throw new Error(NU.unreachableHint(locals, info.ips));
    let lastErr = null;
    for (const ip of reach) {                              // 按优先级逐个试连得通的地址；第一个配对成功的算数
      setNetMsg('正在与 ' + ip + ' 配对…');
      try {
        const peer = await connectPair(ip, info.port, info.pin, info.id);
        savePair({ ...peer, ip, ips: info.ips.filter(x => x !== ip) });
        setNetMsg('已与「' + peer.name + '」配对成功', false); setStatus('已与「' + peer.name + '」配对成功：现在可以互传文件、互相投屏了');
        $('#linkIn').value = ''; renderPeers(); return;
      } catch (e) { lastErr = e; if (/配对|密钥|失效/.test(e.message)) break; }   // 对方明确拒绝：换地址也没用
    }
    throw lastErr || new Error('配对失败');
  } catch (e) { setNetMsg('配对失败：' + e.message, true); }
  finally { linkBusy = false; $('#linkGo').disabled = false; }
}
/* 一键放行防火墙：蒲公英等虚拟网卡常被 Windows 归为「公用网络」，而系统弹窗默认只勾「专用网络」，虚拟局域网里的对方就连不进来。
 * 这里请求管理员权限（会弹 UAC），给 TCP 47800 / UDP 47801 加一条「所有网络类型」的入站放行规则。 */
function openFirewall() {
  if (process.platform !== 'win32') { setNetMsg('这个功能只用于 Windows。', true); return; }
  const cp = require('child_process');
  setNetMsg('请在弹出的「用户账户控制」里点「是」…');
  cp.execFile('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', NU.firewallPowerShell()], { windowsHide: true }, err => {
    if (err) { setNetMsg('没有获得管理员权限，防火墙未修改（可以右键瞬流Pro → 以管理员身份运行后再点一次）。', true); return; }
    cp.execFile('netsh', ['advfirewall', 'firewall', 'show', 'rule', 'name=' + NU.FW_RULES[0][0]], { windowsHide: true }, (e2, out) => {
      if (!e2 && /47800/.test(String(out))) setNetMsg('已放行：所有网络类型（含虚拟局域网）都允许 TCP 47800 / UDP 47801 入站。');
      else setNetMsg('命令已执行，但没能确认规则是否生效。可以在「Windows Defender 防火墙 → 高级设置 → 入站规则」里找 LANCast-TCP-47800。', true);
    });
  });
}


function broadcastAddrs() {
  const set = new Set(['255.255.255.255']), ifs = os.networkInterfaces();
  for (const k in ifs) for (const a of ifs[k]) {
    if (!(a.family === 'IPv4' || a.family === 4) || a.internal) continue;
    const ip = a.address.split('.').map(Number), m = a.netmask.split('.').map(Number);
    set.add(ip.map((x, i) => (x & m[i]) | (~m[i] & 255)).join('.'));
  }
  return [...set];
}
const usock = dgram.createSocket({ type: 'udp4', reuseAddr: true });
usock.on('error', e => console.warn('udp', e.message));
usock.on('message', (msg, rinfo) => {
  try {
    const j = JSON.parse(msg.toString());
    if (j.a !== 'lancast' || j.id === myId) return;
    /* 同一台设备可能同时从几条路被听到（局域网广播 + 虚拟局域网单播）：按优先级取一个地址，不要来回跳 */
    const now = Date.now(), prev = peers.get(j.id), addrs = new Map(prev && prev.addrs ? prev.addrs : []);
    addrs.set(rinfo.address, now);
    for (const [a, t] of addrs) if (now - t > 8000) addrs.delete(a);
    const ip = NU.order([...addrs.keys()], myLocals())[0] || rinfo.address;
    peers.set(j.id, { id: j.id, name: j.n, platform: j.p, ip, addrs, port: j.port || PORT, tag: typeof j.t === 'string' ? j.t : '', seen: now });
  } catch {}
});
usock.bind(DISC_PORT, () => { try { usock.setBroadcast(true); } catch {} });
setInterval(() => {
  const msg = Buffer.from(JSON.stringify({ a: 'lancast', id: myId, n: myName, p: 'windows', port: PORT }));   // t：匹配码的公开「房间号」（没开匹配码时不带）
  /* 局域网广播 + 对已配对设备的所有已知地址直接单播：虚拟局域网 / VPN 一般不转发广播，没有单播的话，跨网络时对方永远「不在线」 */
  const targets = new Set(broadcastAddrs());
  const locals = myLocals();
  for (const p of loadPairs()) for (const a of NU.recAddrs(p)) if (NU.shouldUnicast(a, locals)) targets.add(a);
  for (const ip of targets) usock.send(msg, DISC_PORT, ip, () => {});
}, 1500);

const server = net.createServer(onIncoming);
server.on('error', e => setStatus('监听 ' + PORT + ' 端口失败: ' + e.message + '（是否已开了第二个瞬流Pro？）', true));
server.listen(PORT, '0.0.0.0');

function acceptSession(s) {
  s.sendJson(T.ACCEPT, proto.buildAccept({ ctlReq: s.ctlReq, ctlAllowed: s.ctlAllowed, clientNonce: s.clientNonce, nonce: s.nonce, pin: myPin }));
  s.state = 'ready'; s.lastRx = Date.now();
}
function rejectAndClose(s, reason) { s.sendJson(T.REJECT, { reason }); setTimeout(() => s.close(reason), 300); }

/* 本机输入控制模块（koffi / PowerShell）是否可用；授权「被控制」之前先确认，免得答应了却控制不了 */
async function ctlBackendOk() {
  let st = { ok: false, error: '未知错误' };
  try { st = injector.init(); } catch (e) { st = { ok: false, error: e.message }; }
  if (!st.ok) await ask('无法开启控制', '本机的输入控制模块不可用（' + st.error + '）。这次只能查看，不能控制。', { buttons: ['知道了'] });
  return st.ok;
}
/* 对方（pull）请求查看本机屏幕：返回 { allow, ctl } */
async function askPullConsent(s) {
  if (!s.ctlReq) {
    const r = await ask('屏幕共享请求', '「' + s.peerName + '」请求查看本机屏幕，允许吗？', { buttons: ['允许', '拒绝'] });
    return { allow: r.i === 0, ctl: false };
  }
  const r = await ask('屏幕共享请求',
    '「' + s.peerName + '」请求查看并控制本机（鼠标、键盘）。\n按 Ctrl+Alt+Shift+Q 可随时终止。\n注意：对方能操作你的整台电脑，请只允许你认识的设备。',
    { buttons: ['允许查看并控制', '仅允许查看', '拒绝'] });
  if (r.i === 2) return { allow: false, ctl: false };
  if (r.i === 0) return { allow: true, ctl: await ctlBackendOk() };
  return { allow: true, ctl: false };
}

function onIncoming(sock) {
  const s = new Session(sock, true);
  s.nonce = crypto.randomBytes(16).toString('hex');
  s.sendJson(T.CHALLENGE, proto.buildChallenge(s.nonce, myName, myId));
  const hs = setTimeout(() => { if (s.state === 'init') s.close('握手超时'); }, 8000);
  s.onPacket = (t, f, pts, pl) => {
    if (t !== T.HELLO || s.state !== 'init') return;
    clearTimeout(hs);
    let j; try { j = JSON.parse(pl.toString('utf8')); } catch { s.close('协议错误'); return; }
    const hello = proto.readHello(j, s.nonce, myPin);
    if (!hello) { s.sendJson(T.REJECT, { reason: '配对已失效，请重新配对（扫码或链接配对）' }); setTimeout(() => s.close('配对已失效'), 1500); return; }
    s.peerVer = hello.peerVer; s.peerId = hello.peerId; s.peerCaps = hello.peerCaps; s.clientNonce = hello.clientNonce;
    s.ctlReq = hello.ctlReq;               // pull：对方请求控制本机（要本人同意）
    s.canControl = hello.ctlGrant;         // push：对方允许本机控制它
    s.ctlAllowed = false;
    s.peerName = j.name || '未知设备'; s.peerPlatform = j.platform || ''; s.mode = j.mode; s.state = 'auth';
    if (j.mode === 'pair') { handlePair(s, j); return; }   // 手机扫码配对：不占用投屏会话
    if (j.mode === 'file') {                // 文件互传：不占用投屏会话，可与投屏同时进行
      if (window.FX && window.FX.onIncoming) { acceptSession(s); window.FX.onIncoming(s); } else rejectAndClose(s, '对方版本不支持文件传输');
      return;
    }
    if (j.mode === 'chat') {                // 安全聊天：不占用投屏会话，可与投屏、文件传输同时进行（见 chatui.js / docs/PROTOCOL.md 第 14 节）
      const err = window.CH && window.CH.check ? window.CH.check(s) : '对方版本不支持安全聊天';
      if (err) { rejectAndClose(s, err); return; }
      acceptSession(s); window.CH.onIncoming(s);
      return;
    }
    if (j.mode === 'music') {               // 沉浸音乐：手机发无损音频 + 歌曲信息，本机渲染播放器（不占用投屏会话，见 musicui.js / docs/PROTOCOL.md 第 23 节）
      if (!window.MU) { rejectAndClose(s, '对方版本不支持沉浸音乐'); return; }
      acceptSession(s); window.MU.onIncoming(s, j);
      return;
    }
    if (j.mode === 'browse') {              // 设备文件浏览：对方浏览本机的分类文件（不占用投屏会话，见 browse.js）
      if (!window.BW) { rejectAndClose(s, '对方版本不支持文件浏览'); return; }
      acceptSession(s); serveBrowse(s);
      return;
    }
    if (isBusy()) { rejectAndClose(s, '对方正忙'); return; }
    ipcRenderer.send('focus');
    if (j.mode === 'push') {                // 对方要把屏幕投到本机
      acceptSession(s); startViewer(s);
    } else if (j.mode === 'pull') {         // 对方要看本机屏幕：先征得本人同意（可能还要同意被控制）
      reserved = true;
      askPullConsent(s).then(r => {
        reserved = false;
        if (!s.alive) return;
        if (r.allow && !cur) { s.ctlAllowed = r.ctl; acceptSession(s); startSource(s); } else rejectAndClose(s, '对方拒绝了请求');
      });
    } else rejectAndClose(s, '未知模式');
  };
}

/* 主动连接对方。mode: 'pull' = 我要看对方屏幕；'push' = 我把屏幕投给对方
 * opt.ctl: 'req'（pull 时请求控制对方）| 'grant'（push 时允许对方控制本机）；只在对方是 v2 时生效 */
/* 已配对的设备可能有几个地址（局域网 + 虚拟局域网）：把传入的 host 和这台设备的其他已知地址一起并行探测，走优先级最高且连得通的那个。
 * 只有一个地址时不探测；全都探测不通就还用 host 去连（报出正常的连接错误）。 */
async function resolveHost(host, port, pin) {
  const rec = loadPairs().find(p => p.pin === pin);
  if (!rec) return host;
  const live = peers.get(rec.id);
  const cands = NU.order([host, ...(live ? (live.addrs ? [...live.addrs.keys()] : [live.ip]) : []), ...NU.recAddrs(rec)], myLocals());
  if (cands.length < 2) return host;
  const ok = await NU.probe(cands, port, { connect: net.connect });
  return ok.length ? ok[0] : host;
}
function connectTo(host, port, pin, mode, opt = {}) {
  return resolveHost(host, port, pin).then(h => connectToHost(h, port, pin, mode, opt)).catch(err => {
    if (mode === 'pair') throw err;                       // 配对不走中继（对方还没登记过）
    const rec = loadPairs().find(p => p.pin === pin);
    const c = Relay.cfg();
    if (!rec || !c.on || !c.host) throw err;
    // 直连不通 → 经中继跨网络连接（中继只拼接转发，会话仍由配对密钥认证）
    return Relay.dial(rec.id).then(sock => handshakeSock(sock, null, port, pin, mode, opt)).catch(() => { throw err; });
  });
}

function connectToHost(host, port, pin, mode, opt = {}) {
  return new Promise((resolve, reject) => {
    const sock = net.connect({ host, port });
    const s = new Session(sock, false);
    const cn = crypto.randomBytes(16).toString('hex');
    let done = false, ch = null;
    const fail = e => { if (done) return; done = true; clearTimeout(to); s.close(e.message); reject(e); };
    const to = setTimeout(() => fail(new Error('连接超时')), mode === 'pull' ? 70000 : 8000);
    sock.on('error', fail);
    s.onClose = r => fail(new Error(r));
    s.onPacket = (t, f, pts, pl) => {
      if (t === T.CHALLENGE) {
        let j; try { j = JSON.parse(pl.toString('utf8')); } catch { fail(new Error('对方发来的握手数据损坏')); return; }
        ch = j; s.peerName = j.name; s.peerPlatform = j.platform; s.peerId = j.id || ''; s.peerCaps = proto.parseCaps(j.caps);
        s.sendJson(T.HELLO, proto.buildHello({ name: myName, id: myId, mode, pin, nonce: j.nonce, ctl: opt.ctl, cn }));
      } else if (t === T.ACCEPT) {
        let a = {}; try { a = JSON.parse(pl.toString('utf8')); } catch {}
        const r = ch ? proto.checkAccept({ challenge: ch, accept: a, pin, cn, requiresProof: pairRequiresProof(pin), ctl: opt.ctl })
                     : { ok: false, error: '协议不匹配' };
        if (!r.ok) { fail(new Error(r.error)); return; }
        if (r.proofOk) noteV2(pin);
        notePath(pin, host);                                       // 这个地址通了：下次优先用
        s.peerVer = r.peerVer; s.canControl = r.canControl;        // canControl：对方同意了我控制它
        s.hsNonce = ch.nonce; s.cn = cn;                           // 握手里的两个随机数：安全聊天用它们派生会话密钥
        done = true; clearTimeout(to); s.state = 'ready'; s.lastRx = Date.now();
        s.onClose = null; s.onPacket = (...a2) => s.early.push(a2); resolve(s);
      } else if (t === T.REJECT) {
        let r = '被拒绝'; try { r = JSON.parse(pl.toString('utf8')).reason || r; } catch {}
        fail(new Error(r));
      }
    };
  });
}

const Relay = (() => {
  let ctl = null, alive = false, retryMs = 3000, pingTimer = null, stopped = true;
  const cfg = () => ({ on: LS.get('relayOn', '0') === '1', host: (LS.get('relayHost', '') || '').trim(), port: Number(LS.get('relayPort', '47802')) || 47802, secret: (LS.get('relaySecret', '') || '').trim() });
  const keyFor = id => { const s = cfg().secret; return s ? crypto.createHmac('sha256', s).update(String(id)).digest('hex') : ''; };
  function start() { stop(); const c = cfg(); if (!c.on || !c.host) return; stopped = false; openCtl(); }
  function stop() { stopped = true; if (pingTimer) { clearInterval(pingTimer); pingTimer = null; } if (ctl) { try { ctl.destroy ? ctl.destroy() : ctl.close(); } catch {} ctl = null; } alive = false; }

  /* ── WebSocket 中继（Cloudflare 版）：地址填 wss://… 或 relay.zgnbxcad.cv 时走这里，
   * 协议与 TCP 版一致（文本帧 JSON 控制 + 二进制帧字节流）。数据通道包装成 Duplex，
   * Session/文件互传代码一行不用改。 ── */
  const isWs = h => /^wss?:\/\//i.test(h) || h.toLowerCase() === 'relay.zgnbxcad.cv';
  const wsUrl = h => h.toLowerCase() === 'relay.zgnbxcad.cv' ? 'wss://relay.zgnbxcad.cv/ws' : h;
  function wsSock() {
    const { Duplex } = require('stream');
    const d = new Duplex({
      read() {},
      write(chunk, enc, cb) {
        const ws = d._ws;
        if (!ws || ws.readyState !== 1) { cb(new Error('中继已断开')); return; }
        let off = 0;
        const step = () => {
          if (ws.readyState !== 1) { cb(new Error('中继已断开')); return; }
          if (ws.bufferedAmount > 4 * 1024 * 1024) { setTimeout(step, 10); return; }  // 背压
          const n = Math.min(chunk.length - off, 65536);
          try { ws.send(chunk.subarray(off, off + n)); } catch (e) { cb(e); return; }
          off += n;
          if (off < chunk.length) step(); else cb();
        };
        step();
      },
    });
    d.remoteAddress = '1.1.1.1';            // 非局域网 → Session 用 15 秒心跳超时
    d.setNoDelay = () => {};
    const origDestroy = d.destroy.bind(d);
    d.destroy = err => { try { if (d._ws) d._ws.close(); } catch {} return origDestroy(err); };
    return d;
  }
  function wsOpen(url, onText, sock, onDead) {
    const ws = new WebSocket(url);
    ws.binaryType = 'arraybuffer';
    ws.onmessage = e => {
      if (typeof e.data === 'string') onText(e.data);
      else if (sock) sock.push(Buffer.from(e.data));
    };
    ws.onclose = () => { if (sock) sock.push(null); onDead && onDead(); };
    ws.onerror = () => {};
    return ws;
  }
  function openCtlWs(c) {
    let dead = false;
    const ws = wsOpen(wsUrl(c.host), text => {
      let j; try { j = JSON.parse(text); } catch { return; }
      if (j.a === 'ok') {
        alive = true; retryMs = 3000;
        setStatus('中继已连接：不在同一网络也能互联');
        if (pingTimer) clearInterval(pingTimer);
        pingTimer = setInterval(() => { try { ws.send('{"a":"ping"}'); } catch {} }, 25000);
      } else if (j.a === 'dial' && j.tok) openData(String(j.tok));
      else if (j.a === 'err') setStatus('中继登记失败：' + (j.msg || ''), true);
    }, null, () => {
      if (dead) return; dead = true;
      if (pingTimer) { clearInterval(pingTimer); pingTimer = null; }
      alive = false; if (ctl === ws) ctl = null;
      if (!stopped) { retryMs = Math.min(retryMs * 2, 30000); setTimeout(openCtl, retryMs); }
    });
    ctl = ws;
    ws.onopen = () => { try { ws.send(JSON.stringify({ a: 'reg', id: myId, k: keyFor(myId) })); } catch {} };
  }
  function openCtl() {
    if (stopped) return;
    const c = cfg();
    if (isWs(c.host)) { openCtlWs(c); return; }
    const sock = net.connect({ host: c.host, port: c.port });
    ctl = sock;
    let buf = Buffer.alloc(0);
    sock.on('connect', () => { try { sock.write(JSON.stringify({ a: 'reg', id: myId, k: keyFor(myId) }) + '\n'); } catch {} });
    sock.on('data', d => {
      buf = Buffer.concat([buf, d]);
      let i; while ((i = buf.indexOf(10)) >= 0) { const line = buf.slice(0, i).toString('utf8'); buf = buf.slice(i + 1); onLine(line); }
      if (buf.length > 8192) buf = Buffer.alloc(0);
    });
    function onLine(line) {
      let j; try { j = JSON.parse(line); } catch { return; }
      if (j.a === 'ok') {
        alive = true; retryMs = 3000;
        setStatus('中继已连接：不在同一网络也能互联');
        if (pingTimer) clearInterval(pingTimer);
        pingTimer = setInterval(() => { try { sock.write('{"a":"ping"}\n'); } catch {} }, 30000);
      } else if (j.a === 'dial' && j.tok) openData(String(j.tok));
      else if (j.a === 'err') setStatus('中继登记失败：' + (j.msg || ''), true);
    }
    const dead = () => {
      if (pingTimer) { clearInterval(pingTimer); pingTimer = null; }
      alive = false; if (ctl === sock) ctl = null;
      if (!stopped) { retryMs = Math.min(retryMs * 2, 30000); setTimeout(openCtl, retryMs); }
    };
    sock.on('error', () => {});
    sock.on('close', dead);
  }
  function openData(tok) {
    const c = cfg();
    if (isWs(c.host)) {
      const sock = wsSock();
      const ws = wsOpen(wsUrl(c.host), () => {}, sock, null);
      sock._ws = ws;
      ws.onopen = () => { try { ws.send(JSON.stringify({ a: 'data', tok })); } catch {} onIncoming(sock); };
      return;
    }
    const sock = net.connect({ host: c.host, port: c.port });
    sock.on('connect', () => { try { sock.write(JSON.stringify({ a: 'data', tok }) + '\n', () => onIncoming(sock)); } catch {} });
    sock.on('error', () => {});
  }
  function dial(peerId, timeoutMs = 25000) {
    return new Promise((resolve, reject) => {
      const c = cfg();
      if (!c.on || !c.host) { reject(new Error('未配置中继')); return; }
      if (isWs(c.host)) {
        const sock = wsSock();
        let done = false;
        const to = setTimeout(() => fin(new Error('中继连接超时')), timeoutMs);
        function fin(e, s2) { if (done) return; done = true; clearTimeout(to); if (e) { try { sock.destroy(); } catch {} reject(e); } else resolve(s2); }
        const ws = wsOpen(wsUrl(c.host), text => {
          let j; try { j = JSON.parse(text); } catch { return; }
          if (j.a === 'ok') fin(null, sock);
          else if (j.a === 'err') fin(new Error('中继：' + (j.msg || '对方不在线')));
        }, sock, () => fin(new Error('中继已断开')));
        sock._ws = ws;
        ws.onopen = () => { try { ws.send(JSON.stringify({ a: 'want', id: peerId, k: keyFor(peerId) })); } catch (e) { fin(e); } };
        return;
      }
      const sock = net.connect({ host: c.host, port: c.port });
      let buf = Buffer.alloc(0), done = false;
      const to = setTimeout(() => fin(new Error('中继连接超时')), timeoutMs);
      function fin(e, s) { if (done) return; done = true; clearTimeout(to); sock.removeAllListeners('data'); if (e) { try { sock.destroy(); } catch {} reject(e); } else resolve(s); }
      sock.on('error', e => fin(new Error('中继不可达：' + e.message)));
      sock.on('connect', () => { try { sock.write(JSON.stringify({ a: 'want', id: peerId, k: keyFor(peerId) }) + '\n'); } catch (e) { fin(e); } });
      sock.on('data', d => {
        buf = Buffer.concat([buf, d]);
        const i = buf.indexOf(10);
        if (i < 0) return;
        const line = buf.slice(0, i).toString('utf8');
        const rest = buf.slice(i + 1);
        let j; try { j = JSON.parse(line); } catch { fin(new Error('中继协议错误')); return; }
        if (j.a === 'ok') { if (rest.length) sock.unshift(rest); fin(null, sock); }
        else fin(new Error('中继：' + (j.msg || '对方不在线')));
      });
    });
  }
  return { start, stop, dial, cfg, get alive() { return alive; } };
})();

/* 文件浏览服务端：对方浏览本机时，按分类提供图片/视频/音频/文档/安装包/压缩包/收藏与桌面/下载 */
function serveBrowse(s) {
  const favStore = {
    get: () => { try { const a = JSON.parse(LS.get('browseFavs', '[]')); return Array.isArray(a) ? a : []; } catch { return []; } },
    set: a => LS.set('browseFavs', JSON.stringify(a)),
  };
  const thumbFor = p => {
    try {
      if (!/\.(jpg|jpeg|png|gif|webp|bmp)$/i.test(p)) return null;
      const { nativeImage } = require('electron');
      const img = nativeImage.createFromPath(p);
      if (img.isEmpty()) return null;
      const sz = img.getSize();
      return (sz.width > 360 ? img.resize({ width: 360, quality: 'good' }) : img).toJPEG(80);
    } catch { return null; }
  };
  BW.createServer({ home: os.homedir(), favStore, thumbFor, allow: () => LS.get('browseAllow', '1') === '1', allowWrite: () => LS.get('browseWrite', '1') === '1' }).handle(BW.serverChannel(s));
}

async function connect(host, port, pin, mode, opt = {}) {
  if (isBusy()) { setStatus('正忙，请先结束当前会话', true); return; }
  reserved = true;
  setStatus(mode === 'pull' ? '连接中，等待对方允许…' : '连接中…');
  try {
    const s = await connectTo(host, port, pin, mode, opt);
    reserved = false;
    if (mode === 'pull') startViewer(s);
    else { s.ctlAllowed = opt.ctl === 'grant'; startSource(s); }
  } catch (e) { reserved = false; setStatus('连接失败：' + e.message, true); }
}

/* ───────────────────────── 发送端：本机屏幕 + 系统声音 → 对方 ───────────────────────── */
window.__capture = async c => { window.__capStream = await navigator.mediaDevices.getDisplayMedia(c); };   // 由主进程以「用户手势」身份调用
async function startSource(s) {
  let qk = $('#quality').value, fallbackNote = '';
  let extreme = qk === 'extreme';
  if (extreme && !(s.peerCaps || []).includes('lossless')) {        // 对方是旧版，看不懂无损格式：退回「视觉无损（高码率）」
    extreme = false; qk = 'lossless'; fallbackNote = '（对方版本不支持「极致无损」，已改用「视觉无损（高码率）」）';
  }
  const q = QUALITY[qk] || QUALITY.lossless;
  const maxRes = extreme ? 0 : (Number($('#maxres').value) || 0);      // 极致无损永远是原生分辨率
  const wantAudio = $('#audioOn').checked;
  const privacyOn = $('#privacyOn').checked;
  const fps = extreme ? 0 : 60;                          // 0 = 不限帧率，跟随屏幕刷新
  let running = true, stream = null, enc = null, encCfg = null, vReader = null, aReader = null;
  let cfgW = 0, cfgH = 0, bitrate = 0, target = 0, forceKey = true, frameNo = 0, lastEnc = 0, lastFrame = null, lastCong = 0;
  let ivRepeat = 0, ivRecover = 0;
  let llW = 0, llH = 0, llCur = null, llPrev = null, llFull = true, llBusy = false, llFb = false, llCanvas = null;   // 极致无损（见下面 llSend）
  const ctlOn = !!s.ctlAllowed;                          // 本次会话对方被允许控制本机
  /* 被控制时缓冲收紧到 ~70ms：宁可偶尔丢帧等关键帧，也不要让操作和画面之间拖出尾巴 */
  const setBacklog = () => { s.maxBacklog = Math.max(300000, bitrate / 8 * (ctlOn ? 0.07 : 0.15)); };
  const onBlocked = () => { try { if (s.alive) s.sendCtrl({ cmd: 'ctl_err', reason: 'blocked' }); } catch {} };
  if (ctlOn) { injBlockedCb = onBlocked; injector.setActive(true); ipcRenderer.send('ctl-active', { on: true, name: s.peerName }); }

  const stop = reason => {
    if (!running) return; running = false;
    if (ctlOn) { injector.setActive(false); injBlockedCb = null; ipcRenderer.send('ctl-active', { on: false }); }
    clearInterval(ivRepeat); clearInterval(ivRecover);
    try { if (vReader) vReader.cancel().catch(() => {}); } catch {}
    try { if (aReader) aReader.cancel().catch(() => {}); } catch {}
    try { if (stream) stream.getTracks().forEach(t => t.stop()); } catch {}
    try { if (enc && enc.state !== 'closed') enc.close(); } catch {}
    if (lastFrame) { try { lastFrame.close(); } catch {} lastFrame = null; }
    try { if (s.alive) s.sendCtrl({ cmd: 'stop', reason }); } catch {}
    setTimeout(() => s.close(reason), 250);
    ipcRenderer.send('privacy-screen', false);
    ipcRenderer.send('keep-awake', false);
    cur = null; $('#stopBtn').hidden = true; showViewer(false); setStatus('投屏已结束：' + reason);
  };
  cur = { stop, ctl: ctlOn };
  s.onClose = r => stop(r);
  $('#stopBtn').hidden = false; setStatus('正在把本机屏幕投给「' + s.peerName + '」…' + (extreme ? '（极致无损 Beta）' : '') + (ctlOn ? '（对方可以控制本机）' : '') + fallbackNote);
  ipcRenderer.send('keep-awake', true);
  s.attach((t, f, pts, pl) => {
    if (t === T.INPUT) {                                  // 屏幕控制指令：只有本机用户同意过的会话才执行
      if (ctlOn && pl.length <= 16384) { try { injector.handle(JSON.parse(pl.toString('utf8'))); } catch {} }
      return;
    }
    if (t !== T.CTRL) return;
    try { const j = JSON.parse(pl.toString('utf8')); if (j.cmd === 'keyframe') { forceKey = true; if (extreme) { llFull = true; llKick(null); } } else if (j.cmd === 'stop') stop('对方结束了投屏'); } catch {}
  });

  try {
    const vc = { frameRate: extreme ? { ideal: 120, max: 240 } : { ideal: fps, max: fps }, cursor: 'always' };   // 被控制时对方要看到鼠标指针
    if (maxRes) { vc.width = { max: Math.round(maxRes * 16 / 9) }; vc.height = { max: maxRes }; }
    await ipcRenderer.invoke('capture', JSON.stringify({ video: vc, audio: wantAudio }));
    stream = window.__capStream; window.__capStream = null;
    if (!stream) throw new Error('没有拿到屏幕流');
  } catch (e) { stop('无法捕获本机屏幕: ' + e.message); return; }
  if (privacyOn) ipcRenderer.send('privacy-screen', true);
  if (!running) { stream.getTracks().forEach(t => t.stop()); return; }
  stream.getVideoTracks()[0].onended = () => stop('屏幕捕获已结束');

  /* ── 极致无损：原生分辨率 + 源帧率，原始像素 + 差异块 + DEFLATE，不经过任何有损编码 ──
   * 每帧都和「上一次已发出的画面」比较；网络 / 编码来不及时整帧丢弃（不动参考画面），
   * 下一帧会把累计的变化一起发出去，所以差异链不会断，也不会花屏。 */
  const LL_QUEUE_MAX = 128 * 1024;                          // 发送队列里还压着超过这个数 = 网络没写完上一帧，这一帧直接丢
  async function llRead(f, dst, w, h) {
    if (!llFb) {
      try { await f.copyTo(dst, { format: 'RGBA', layout: [{ offset: 0, stride: w * 4 }] }); return; } catch { llFb = true; }
    }
    if (!llCanvas || llCanvas.width !== w || llCanvas.height !== h) llCanvas = new OffscreenCanvas(w, h);   // 兜底：画到画布再读回
    const c = llCanvas.getContext('2d', { willReadFrequently: true }); c.drawImage(f, 0, 0);
    dst.set(new Uint32Array(c.getImageData(0, 0, w, h).data.buffer));
  }
  async function llSend(f) {                                // f 为 null：静止画面上对方要关键帧，用已发出的画面重发整幅
    let src, prev, full;
    if (f) {
      const vr = f.visibleRect, w = vr ? vr.width : f.displayWidth, h = vr ? vr.height : f.displayHeight;
      if (w !== llW || h !== llH) {
        llW = w; llH = h; llCur = new Uint32Array(w * h); llPrev = null; llFull = true;
        s.sendJson(T.VCONFIG, { codec: 'lossless', width: w, height: h, fps: 0, tile: LL.TILE, pix: 'rgb24' });
      }
      await llRead(f, llCur, w, h);
      src = llCur; prev = llPrev; full = llFull || !llPrev;
    } else { if (!llPrev) return; src = llPrev; prev = null; full = true; }
    const payload = await LL.encode(src, prev, llW, llH, full);
    if (!running || !payload) return;
    s.sendLossless(payload, full, Math.round(performance.now() * 1000)); llFull = false;
    if (f) { const t = llPrev; llPrev = llCur; llCur = t || new Uint32Array(llW * llH); }
  }
  function llKick(f) {                                      // 忙 / 积压 → 丢掉这一帧
    if (llBusy || s.sock.writableLength > LL_QUEUE_MAX) { if (f) f.close(); return; }
    if (!f && !llFull) return;
    llBusy = true;
    llSend(f).catch(e => { console.warn('lossless send', e); llFull = true; }).finally(() => { llBusy = false; if (f) f.close(); });
  }

  async function makeEncoder(w, h) {
    const base = { codec: avcCodec(w, h, fps), width: w, height: h, bitrate, framerate: fps, latencyMode: 'realtime', avc: { format: 'annexb' } };
    for (const bm of ['constant', undefined]) for (const hw of ['prefer-hardware', 'no-preference']) {
      const c = { ...base, hardwareAcceleration: hw }; if (bm) c.bitrateMode = bm;
      try { const r = await VideoEncoder.isConfigSupported(c); if (r.supported) return c; } catch {}
    }
    return null;
  }
  async function ensureEncoder(f) {
    const w = even(f.displayWidth), h = even(f.displayHeight);
    if (enc && enc.state === 'configured' && w === cfgW && h === cfgH) return true;
    if (enc) { try { enc.close(); } catch {} enc = null; }
    cfgW = w; cfgH = h;
    target = Math.round(clamp(w * h * fps * q.bpp, q.min, q.max)); bitrate = target;
    setBacklog();
    encCfg = await makeEncoder(w, h);
    if (!encCfg) { stop('本机不支持 H.264 编码，请更新显卡驱动'); return false; }
    const e = new VideoEncoder({
      output: chunk => { if (enc === e) s.sendVideo(chunk); },
      error: err => { console.warn('encoder error', err); if (enc === e) { enc = null; forceKey = true; } }
    });
    e.configure(encCfg); enc = e; frameNo = 0; forceKey = true;
    s.sendJson(T.VCONFIG, { codec: 'h264', width: w, height: h, fps });
    return true;
  }
  function encodeFrame(f) {
    if (!enc || enc.state !== 'configured') return;
    if (enc.encodeQueueSize > 3) return;                 // 编码器来不及：丢输入帧（不影响参考链）
    const key = forceKey || frameNo % (fps * 2) === 0;   // 至少每 2 秒一个关键帧
    forceKey = false; frameNo++; lastEnc = performance.now();
    try { enc.encode(f, key ? { keyFrame: true } : undefined); } catch { forceKey = true; }
  }
  function reconfig() {
    if (!enc || enc.state !== 'configured') return;
    try { encCfg.bitrate = bitrate; enc.configure(encCfg); forceKey = true; } catch {}
  }
  s.onCongestion = () => {                               // 网络拥塞：降码率 25%，并请求新的关键帧
    const now = performance.now(); if (now - lastCong < 800) return; lastCong = now;
    bitrate = Math.max(q.min, Math.round(bitrate * 0.75)); setBacklog();
    reconfig(); forceKey = true;
  };
  ivRecover = setInterval(() => {                        // 网络恢复：每 3 秒回升 12%
    if (performance.now() - lastCong < 4000 || bitrate >= target) return;
    bitrate = Math.min(target, Math.round(bitrate * 1.12)); setBacklog(); reconfig();
  }, 3000);
  ivRepeat = setInterval(() => {                         // 画面静止时每 ≥200ms 重发一帧，保证对方随时能拿到关键帧（防黑屏）
    if (!running || !lastFrame || !enc || enc.state !== 'configured' || performance.now() - lastEnc < 200) return;
    let c = null;
    try { c = new VideoFrame(lastFrame, { timestamp: Math.round(performance.now() * 1000) }); encodeFrame(c); } catch {} finally { if (c) c.close(); }
  }, 100);

  vReader = new MediaStreamTrackProcessor({ track: stream.getVideoTracks()[0] }).readable.getReader();
  (async () => {
    try {
      for (;;) {
        const { value: f, done } = await vReader.read();
        if (done || !running) { if (f) f.close(); break; }
        if (extreme) { llKick(f); continue; }                 // 异步处理，读取循环不阻塞：来不及的帧直接丢
        const ok = (enc && enc.state === 'configured' && even(f.displayWidth) === cfgW && even(f.displayHeight) === cfgH) || await ensureEncoder(f);
        if (!running) { f.close(); break; }
        if (ok) encodeFrame(f);
        if (lastFrame) lastFrame.close();
        lastFrame = f;
      }
    } catch (e) { if (running) stop('捕获中断: ' + e.message); }
  })();

  const at = stream.getAudioTracks()[0];
  if (at) {
    aReader = new MediaStreamTrackProcessor({ track: at }).readable.getReader();
    (async () => {
      let sent = null;
      try {
        for (;;) {
          const { value: ad, done } = await aReader.read();
          if (done || !running) { if (ad) ad.close(); break; }
          const ch = Math.min(ad.numberOfChannels, 2), n = ad.numberOfFrames, rate = ad.sampleRate;
          if (!sent || sent.rate !== rate || sent.ch !== ch) { sent = { rate, ch }; s.sendJson(T.ACONFIG, { rate, ch, fmt: 'f32' }); }
          const buf = Buffer.alloc(16 + n * ch * 4);
          s._hdr(buf, T.ADATA, 0, ad.timestamp, n * ch * 4);
          const f32 = new Float32Array(buf.buffer, buf.byteOffset + 16, n * ch);
          const tmp = new Float32Array(n);
          for (let p = 0; p < ch; p++) {
            ad.copyTo(tmp, { planeIndex: p, format: 'f32-planar' });
            for (let i = 0, k = p; i < n; i++, k += ch) f32[k] = tmp[i];
          }
          ad.close();
          s.sendAudio(buf);
        }
      } catch (e) { /* 音频出问题不影响画面 */ }
    })();
  }
}

/* ───────────────────────── 接收端：对方屏幕 → 本机窗口 ───────────────────────── */
const AUDIO_WORKLET = `
class PCM extends AudioWorkletProcessor {
  constructor() {
    super(); this.q = []; this.n = 0; this.off = 0; this.on = false; this.pre = 1920; this.max = 7680; this.trim = 3840;
    this.port.onmessage = e => {
      const d = e.data;
      if (d.cfg) { this.pre = d.cfg.pre; this.max = d.cfg.max; this.trim = d.cfg.trim; return; }
      this.q.push(d); this.n += d.l.length;
      if (this.n > this.max) {              // 积压过多（>160ms）：丢掉最旧的，把延迟拉回来
        while (this.n > this.trim && this.q.length > 1) { const x = this.q.shift(); this.n -= x.l.length - this.off; this.off = 0; }
      }
    };
  }
  process(inputs, outputs) {
    const o = outputs[0], L = o[0], R = o[1] || o[0], len = L.length;
    if (!this.on) { if (this.n >= this.pre) this.on = true; else return true; }
    let i = 0;
    while (i < len && this.q.length) {
      const c = this.q[0], take = Math.min(c.l.length - this.off, len - i);
      L.set(c.l.subarray(this.off, this.off + take), i);
      if (R !== L) R.set(c.r.subarray(this.off, this.off + take), i);
      i += take; this.off += take; this.n -= take;
      if (this.off >= c.l.length) { this.q.shift(); this.off = 0; }
    }
    if (i < len) { this.on = false; this.pre = Math.min(this.pre + 480, this.max >> 1); }   // 欠载：重新缓冲，并略增预缓冲
    return true;
  }
}
registerProcessor('pcm', PCM);`;

class AudioOut {
  constructor(cfg) {
    this.cfg = cfg; this.node = null; this.pendingMsgs = [];
    this.ctx = new AudioContext({ sampleRate: cfg.rate, latencyHint: 'interactive' });
    const url = URL.createObjectURL(new Blob([AUDIO_WORKLET], { type: 'application/javascript' }));
    this.ctx.audioWorklet.addModule(url).then(() => {
      URL.revokeObjectURL(url);
      this.node = new AudioWorkletNode(this.ctx, 'pcm', { outputChannelCount: [2] });
      const r = cfg.rate;
      this.node.port.postMessage({ cfg: { pre: Math.round(r * 0.04), max: Math.round(r * 0.16), trim: Math.round(r * 0.08) } });
      this.node.connect(this.ctx.destination);
      for (const m of this.pendingMsgs) this._post(m);
      this.pendingMsgs = []; this.ctx.resume();
    }).catch(e => console.warn('audio worklet', e));
  }
  _post(m) { this.node.port.postMessage(m, m.r === m.l ? [m.l.buffer] : [m.l.buffer, m.r.buffer]); }
  push(pl) {
    const ch = this.cfg.ch, ab = pl.buffer.slice(pl.byteOffset, pl.byteOffset + pl.length);   // 复制以保证对齐
    let n, l, r;
    if (this.cfg.fmt === 'f32') {
      const f = new Float32Array(ab); n = (f.length / ch) | 0;
      l = new Float32Array(n); r = ch > 1 ? new Float32Array(n) : l;
      for (let i = 0, k = 0; i < n; i++, k += ch) { l[i] = f[k]; if (ch > 1) r[i] = f[k + 1]; }
    } else if (this.cfg.fmt === 's24') {
      const u = new Uint8Array(ab); n = (u.length / (3 * ch)) | 0;
      l = new Float32Array(n); r = ch > 1 ? new Float32Array(n) : l;
      const rd = p => ((u[p] | (u[p + 1] << 8) | (u[p + 2] << 16)) << 8 >> 8) / 8388608;
      for (let i = 0, k = 0; i < n; i++, k += 3 * ch) { l[i] = rd(k); if (ch > 1) r[i] = rd(k + 3); }
    } else {
      const f = new Int16Array(ab); n = (f.length / ch) | 0;
      l = new Float32Array(n); r = ch > 1 ? new Float32Array(n) : l;
      for (let i = 0, k = 0; i < n; i++, k += ch) { l[i] = f[k] / 32768; if (ch > 1) r[i] = f[k + 1] / 32768; }
    }
    const m = { l, r };
    if (this.node) this._post(m); else if (this.pendingMsgs.length < 100) this.pendingMsgs.push(m);
  }
  close() { try { this.ctx.close(); } catch {} }
}

/* 画面铺满策略（参考 YouTube）：
 *  - 完整显示(fit)：整幅画面可见，多余部分填充纯黑
 *  - 铺满裁剪(fill)：放大到填满窗口，裁掉超出的边缘，可拖动平移、滚轮缩放
 *  - 自动：被裁掉的面积 ≤ 阈值才铺满（例如 16:9 → 20:9 约裁 20%），否则完整显示（例如竖屏手机 → 横屏电脑）
 */
const V = { mode: 0, rel: 1, px: 0, py: 0, dirty: true, thr: Number(LS.get('thr', 22)) / 100 };   // mode: 0 自动 1 完整 2 铺满 3 手动
let lastL = null;
function layout(w, h, W, H) {
  const fit = Math.min(W / w, H / h), fill = Math.max(W / w, H / h), ratio = fill / fit;
  const rel = V.mode === 1 ? 1 : V.mode === 2 ? ratio : V.mode === 3 ? V.rel : ((1 - 1 / ratio) <= V.thr ? ratio : 1);
  const dw = w * fit * rel, dh = h * fit * rel;
  const mx = Math.max(0, (dw - W) / 2), my = Math.max(0, (dh - H) / 2);
  V.px = clamp(V.px, -mx, mx); V.py = clamp(V.py, -my, my);
  return (lastL = { dw, dh, dx: (W - dw) / 2 + V.px, dy: (H - dh) / 2 + V.py, rel, ratio });
}
const cv = $('#cv'), cctx = cv.getContext('2d', { alpha: false });
function draw(frame) {
  const dpr = window.devicePixelRatio || 1, W = cv.clientWidth, H = cv.clientHeight;
  if (cv.width !== Math.round(W * dpr) || cv.height !== Math.round(H * dpr)) { cv.width = Math.round(W * dpr); cv.height = Math.round(H * dpr); }
  cctx.setTransform(dpr, 0, 0, dpr, 0, 0);
  const L = layout(frame.displayWidth, frame.displayHeight, W, H);
  if (L.dw < W - 1 || L.dh < H - 1) { cctx.fillStyle = '#000'; cctx.fillRect(0, 0, W, H); }   // 画面之外填纯黑
  cctx.imageSmoothingEnabled = true; cctx.imageSmoothingQuality = 'high';
  cctx.drawImage(frame.src || frame, L.dx, L.dy, L.dw, L.dh);
}

class Viewer {
  constructor(s) {
    this.s = s; this.dec = null; this.gen = 0; this.cfg = null; this.waitKey = true; this.stopped = false;
    this.cur = null; this.pending = null; this.dirty = true; this.frames = 0; this.bytes = 0; this.lastStat = performance.now(); this.audio = null;
    this.raf = requestAnimationFrame(() => this.tick());
    this.statTimer = setInterval(() => this.updateStats(), 1000);
  }
  onPacket(t, f, pts, pl) {
    try { this._onPacket(t, f, pts, pl); } catch (e) { console.warn('viewer packet', t, e && e.message); if (t === T.VCONFIG) this.stop('对方发来的投屏参数无法解析'); }   // 单个坏包不能把整条连接的收包循环打断
  }
  _onPacket(t, f, pts, pl) {
    switch (t) {
      case T.VCONFIG: this.cfg = JSON.parse(pl.toString('utf8')); V.px = V.py = 0; if (this.cfg.codec === 'lossless') this.initLossless(); else { this.llOff(); this.initDecoder(); } break;
      case T.VFRAME: this.bytes += pl.length; if (this.ll) this.feedLossless(f & 1, pl); else this.feed(f & 1, pts, pl); break;
      case T.ACONFIG: if (this.audio) this.audio.close(); this.audio = new AudioOut(JSON.parse(pl.toString('utf8'))); break;
      case T.ADATA: if (this.audio) this.audio.push(pl); break;
      case T.CTRL: {
        const j = JSON.parse(pl.toString('utf8'));
        if (j.cmd === 'stop') this.stop(j.reason || '对方结束了投屏');
        else if (j.cmd === 'ctl_err') toast(CTL_ERR[j.reason] || '对方无法执行控制指令');
        break;
      }
    }
  }
  needKey() { this.waitKey = true; this.s.sendCtrl({ cmd: 'keyframe' }); }
  /* ── 极致无损：收到的是原始像素差异块，解到一块离屏画布上，再整幅画出来（见 lossless.js） ── */
  llOff() { this.ll = null; this.llGen = (this.llGen | 0) + 1; }
  initLossless() {
    this.closeDecoder(); this.gen++;
    const c = this.cfg, cvs = document.createElement('canvas'); cvs.width = c.width; cvs.height = c.height;
    const dec = new LL.Decoder(c.width, c.height), ctx = cvs.getContext('2d', { alpha: false });
    const img = new ImageData(new Uint8ClampedArray(dec.px.buffer), c.width, c.height);
    this.llOff();
    this.ll = { dec, ctx, img, gen: this.llGen, chain: Promise.resolve(), pending: 0, wait: true,
      frame: { displayWidth: c.width, displayHeight: c.height, src: cvs, close() {} } };
    if (this.cur) { this.cur.close(); this.cur = null; } if (this.pending) { this.pending.close(); this.pending = null; }
    this.waitKey = true;                                          // 发送端在 VCONFIG 之后第一帧一定是整幅，不用再要
  }
  feedLossless(full, pl) {
    const L = this.ll; if (!L) return;
    if (L.wait && !full) return;                                  // 没拿到整幅之前不处理差异帧
    if (L.pending > 8 && !full) {                                 // 解码跟不上：丢掉后续差异帧，向对方要一幅整幅（差异链不能带洞）
      if (!L.wait) { L.wait = true; this.s.sendCtrl({ cmd: 'keyframe' }); }
      return;
    }
    if (full) L.wait = false;
    const data = Buffer.from(pl);                                 // 拷贝：pl 是接收缓冲区的一段，异步解码期间不能被复用
    L.pending++;
    L.chain = L.chain.then(async () => {
      if (this.llGen !== L.gen || this.stopped) return;
      const r = await L.dec.apply(data, full);
      if (this.llGen !== L.gen || this.stopped) return;
      if (r.y1 > r.y0) L.ctx.putImageData(L.img, 0, 0, 0, r.y0, L.dec.w, r.y1 - r.y0);
      this.frames++; this.pending = L.frame; this.dirty = true;
    }).catch(e => {
      console.warn('lossless decode', e.message);
      if (!L.wait) { L.wait = true; this.s.sendCtrl({ cmd: 'keyframe' }); }
    }).finally(() => { L.pending--; });
  }
  closeDecoder() { const d = this.dec; this.dec = null; try { if (d && d.state !== 'closed') d.close(); } catch {} }
  async initDecoder() {
    this.closeDecoder();
    const c = this.cfg, gen = ++this.gen;
    for (const hw of ['prefer-hardware', 'no-preference']) {
      const conf = { codec: avcCodec(c.width, c.height, c.fps || 60), codedWidth: c.width, codedHeight: c.height, optimizeForLatency: true, hardwareAcceleration: hw };
      try {
        const r = await VideoDecoder.isConfigSupported(conf);
        if (gen !== this.gen || this.stopped) return;
        if (!r.supported) continue;
        const d = new VideoDecoder({
          output: fr => this.onFrame(fr),
          error: e => { console.warn('decoder error', e); if (this.dec === d) { this.dec = null; setTimeout(() => { if (!this.stopped) this.initDecoder(); }, 50); } }
        });
        d.configure(conf); this.dec = d; this.needKey(); return;
      } catch (e) { /* 试下一种 */ }
    }
    this.stop('本机无法解码 H.264');
  }
  feed(key, pts, data) {
    const d = this.dec; if (!d || d.state !== 'configured') return;
    if (this.waitKey && !key) return;                                  // 未拿到关键帧前不送解码器 → 不会花屏
    if (d.decodeQueueSize > 4 && !key) { this.needKey(); return; }     // 解码跟不上：丢到下一个关键帧
    if (key) this.waitKey = false;
    try { d.decode(new EncodedVideoChunk({ type: key ? 'key' : 'delta', timestamp: pts, data })); } catch { this.needKey(); }
  }
  onFrame(f) { this.frames++; if (this.pending) this.pending.close(); this.pending = f; }
  tick() {
    if (this.stopped) return;
    this.raf = requestAnimationFrame(() => this.tick());
    if (this.pending) { if (this.cur) this.cur.close(); this.cur = this.pending; this.pending = null; this.dirty = true; }
    if (this.cur && (this.dirty || V.dirty)) { this.dirty = false; V.dirty = false; draw(this.cur); }
  }
  updateStats() {
    const now = performance.now(), dt = (now - this.lastStat) / 1000; this.lastStat = now;
    const fps = this.frames / dt, mbps = this.bytes * 8 / dt / 1e6; this.frames = 0; this.bytes = 0;
  }
  stop(reason) {
    if (this.stopped) return; this.stopped = true;
    cancelAnimationFrame(this.raf); clearInterval(this.statTimer);
    this.closeDecoder(); this.llOff();
    if (this.cur) { this.cur.close(); this.cur = null; } if (this.pending) { this.pending.close(); this.pending = null; }
    if (this.audio) this.audio.close();
    try { if (this.s.alive) this.s.sendCtrl({ cmd: 'stop' }); } catch {}
    setTimeout(() => this.s.close(reason), 250);
    FS.exitIfMine('viewer');
    ctlEnable(false); CTL.s = null; $('#bar [data-act="ctl"]').hidden = true; $('#ctlTools').innerHTML = '';
    ipcRenderer.send('keep-awake', false);
    cur = null; $('#stopBtn').hidden = true; showViewer(false); setStatus('已断开：' + reason);
  }
}
function startViewer(s) {
  const v = new Viewer(s);
  cur = { stop: r => v.stop(r) };
  s.onClose = r => v.stop(r);
  V.px = V.py = 0; V.mode = 0; V.dirty = true;
  ipcRenderer.send('keep-awake', true);
  ctlSetup(s);
  showViewer(true); syncBar(); $('#stopBtn').hidden = false; setStatus('正在查看「' + s.peerName + '」的屏幕');
  s.attach((t, f, pts, pl) => v.onPacket(t, f, pts, pl));
}

/* ───────────────────────── 悬浮工具栏：长按后可拖到任意位置 ─────────────────────────
 * 布局不变；按住工具栏约 0.4 秒不动 → 进入拖动，位置按「剩余空间的比例」记住，窗口缩放 / 全屏后仍然夹在窗口内。 */
const barBox = $('#bar');
let barHidden = false, barEditT = 0;
let barTimer = 0, barDrag = false, barSX = 0, barSY = 0, barOX = 0, barOY = 0, barJust = false;
function placeBar(l, t) {
  const W = innerWidth - barBox.offsetWidth, H = innerHeight - barBox.offsetHeight;
  barBox.style.transform = 'none';
  barBox.style.left = Math.min(Math.max(0, l), Math.max(0, W)) + 'px';
  barBox.style.top = Math.min(Math.max(0, t), Math.max(0, H)) + 'px';
}
function restoreBar() {
  if (barDrag || barBox.offsetWidth === 0) return;
  let p = null; try { p = JSON.parse(LS.get('barpos', 'null')); } catch {}
  if (!p) return;
  placeBar(p.fx * (innerWidth - barBox.offsetWidth), p.fy * (innerHeight - barBox.offsetHeight));
}
barBox.title = '长按不放可拖动位置，并出现「隐藏」按钮';
/* 隐藏 / 显示：长按进入「可移动」状态时同时出现「隐藏」按钮（已隐藏时是「显示」），点它切换；4 秒没人点就收回。
 * 隐藏后整条工具栏消失，原处留一小块透明区域，再长按它会出现「显示」。隐藏状态不跨会话保存。 */
function barEditShow() {
  const b = $('#barHide'); b.hidden = false; b.textContent = barHidden ? '显示' : '隐藏';
  clearTimeout(barEditT); barEditT = setTimeout(barEditEnd, 4000);
}
function barEditEnd() { clearTimeout(barEditT); $('#barHide').hidden = true; }
function barSetHidden(v) {
  barHidden = !!v; barBox.classList.toggle('hid', barHidden); barEditEnd();
  placeBar(barBox.getBoundingClientRect().left, barBox.getBoundingClientRect().top);
}
$('#barHide').onclick = () => barSetHidden(!barHidden);
barBox.addEventListener('pointerdown', e => {
  if (e.button !== 0) return;
  barSX = e.clientX; barSY = e.clientY;
  clearTimeout(barTimer);
  if (!$('#barHide').hidden) { clearTimeout(barEditT); barEditT = setTimeout(barEditEnd, 4000); }
  barTimer = setTimeout(() => {
    barDrag = true; barBox.classList.add('drag'); barEditShow();
    const r = barBox.getBoundingClientRect(); barOX = r.left; barOY = r.top; placeBar(barOX, barOY);
    try { barBox.setPointerCapture(e.pointerId); } catch {}
  }, 400);
});
barBox.addEventListener('pointermove', e => {
  if (!barDrag) { if (Math.hypot(e.clientX - barSX, e.clientY - barSY) > 6) clearTimeout(barTimer); return; }
  placeBar(barOX + e.clientX - barSX, barOY + e.clientY - barSY);
});
const barEnd = () => {
  clearTimeout(barTimer);
  if (!barDrag) return;
  barDrag = false; barBox.classList.remove('drag'); barJust = true; setTimeout(() => { barJust = false; }, 80);
  const r = barBox.getBoundingClientRect(), fw = innerWidth - r.width, fh = innerHeight - r.height;
  LS.set('barpos', JSON.stringify({ fx: fw > 0 ? r.left / fw : 0, fy: fh > 0 ? r.top / fh : 0 }));
};
barBox.addEventListener('pointerup', barEnd);
barBox.addEventListener('pointercancel', barEnd);
barBox.addEventListener('click', e => { if (barJust) { e.stopPropagation(); e.preventDefault(); } }, true);   // 拖动结束不触发按钮
window.addEventListener('resize', restoreBar);

/* 控制相关的事件处理里一旦抛异常，就弹出来并计入诊断，而不是悄悄吞掉
 * （此前 controller.js 的 Illegal invocation 正是这样让触屏 / 鼠标「完全没反应」又毫无提示）。 */
const DIAG = { on: false, ev: 0, type: '-', sent: 0, err: '' };
function diagDraw() {
  if (!DIAG.on) return;
  const d = $('#diag'); d.hidden = false;
  d.textContent = '诊断 · 指针事件 ' + DIAG.ev + '（最近：' + DIAG.type + '）· 已发指令 ' + DIAG.sent + ' · ' + (DIAG.err || '无错误');
}
const guard = fn => function (e) {
  try { fn.call(this, e); } catch (err) {
    DIAG.err = '出错：' + (err && err.message || err); console.error('[control]', err);
    toast('控制出错：' + (err && err.message || err)); diagDraw();
  }
};
const diagEv = e => { DIAG.ev++; DIAG.type = e.pointerType + ' ' + e.type; diagDraw(); };
/* ───────────────────────── 查看窗口的交互 ───────────────────────── */
let viewerFsOn = false;   // 投屏全屏状态（统一 FS 管理器的归属状态：归投屏时才为真）
FS.subscribe('viewer', mine => { viewerFsOn = mine; syncBar(); });
function syncBar() {
  restoreBar();
  document.querySelectorAll('#bar [data-act]').forEach(b => {
    const a = b.dataset.act;
    b.classList.toggle('on', (a === 'auto' && V.mode === 0) || (a === 'fit' && V.mode === 1) || (a === 'fill' && V.mode === 2) ||
      (a === 'full' && viewerFsOn) || (a === 'ctl' && CTL.on));
    if (a === 'ctl') b.textContent = CTL.on ? '退出控制' : '控制';
    if (a === 'full') b.textContent = viewerFsOn ? '退出全屏' : '全屏';
  });
  $('#ctlTools').hidden = !CTL.on;
}
function viewAct(a) {
  if (a === 'auto') V.mode = 0; else if (a === 'fit') V.mode = 1; else if (a === 'fill') V.mode = 2;
  else if (a === 'full') { FS.toggle('viewer'); }
  else if (a === 'ctl') { ctlEnable(!CTL.on); return; }
  else if (a === 'quit') { if (cur) cur.stop('已断开'); return; }
  if (a === 'auto' || a === 'fit' || a === 'fill') V.px = V.py = 0;
  V.dirty = true; syncBar();
}
document.querySelectorAll('#bar [data-act]').forEach(b => b.onclick = () => viewAct(b.dataset.act));
window.addEventListener('keydown', e => {
  if ($('#viewer').hidden || e.target.tagName === 'INPUT' || CTL.on) return;     // 控制中键盘全部交给对方
  const k = e.key.toLowerCase();
  if (k === 'f') viewAct('full'); else if (k === 'q') viewAct('quit');
});
window.addEventListener('resize', () => { V.dirty = true; });
document.addEventListener('fullscreenchange', () => { V.dirty = true; syncBar(); });
let snapT = 0;
function snap() {                                // 缩放结束后吸附：接近完整显示/铺满时自动对齐，和 YouTube 捏合缩放一致
  if (!lastL) return;
  if (V.rel < 1.05) { V.mode = 1; V.px = V.py = 0; }
  else if (Math.abs(V.rel - lastL.ratio) / lastL.ratio < 0.05) { V.mode = 2; }
  V.dirty = true; syncBar();
}
cv.addEventListener('wheel', guard(e => {
  e.preventDefault();
  if (CTL.on) {                                   // 控制中：滚轮 = 对方滚动（DOM 单位换算成「格」）
    const p = ctlPoint(e, true);
    if (p && CTL.rc) {
      const k = e.deltaMode === 1 ? 1 / 3 : e.deltaMode === 2 ? 10 : 1 / 100;
      // 同时给「格数」和「画面比例」：安卓被控方用后者让内容跟着触控板 1:1 走（滚多少像素就滑多少），电脑被控方用前者
      const u = e.deltaMode === 1 ? 40 : e.deltaMode === 2 ? lastL.dh : 1;           // 行 / 页 → 像素
      CTL.rc.wheel(e.deltaX * k, e.deltaY * k, p[0], p[1], -e.deltaX * u / lastL.dw, -e.deltaY * u / lastL.dh);
    }
    return;
  }
  if (!lastL) return;
  V.rel = clamp(lastL.rel * Math.exp(-e.deltaY * 0.0015), 1, lastL.ratio * 4); V.mode = 3; V.dirty = true; syncBar();
  clearTimeout(snapT); snapT = setTimeout(snap, 180);
}), { passive: false });
let drag = null;
cv.addEventListener('mousedown', e => { if (!CTL.on) drag = { x: e.clientX, y: e.clientY }; });
window.addEventListener('mouseup', () => { drag = null; });
window.addEventListener('mousemove', e => {
  const vw = $('#viewer'); vw.classList.remove('idle'); clearTimeout(vw._t); vw._t = setTimeout(() => { if (!CTL.on) vw.classList.add('idle'); }, 2500);
  if (!drag) return;
  V.px += e.clientX - drag.x; V.py += e.clientY - drag.y; drag = { x: e.clientX, y: e.clientY }; V.dirty = true;
});
cv.addEventListener('dblclick', () => { if (!lastL || CTL.on) return; V.mode = lastL.rel > 1.01 ? 1 : 2; V.px = V.py = 0; V.dirty = true; syncBar(); });

/* ───────────────────────── 屏幕控制（观看方）─────────────────────────
 * 对方同意后（s.canControl）工具栏出现「控制」。开启后：鼠标 / 滚轮 / 键盘都交给对方。
 *   控制安卓：左键 = 手指（可拖动）、右键 = 返回、中键 = 主页、滚轮 = 滑动；打字走对方当前输入框
 *   控制电脑：鼠标键盘一一对应；中文输入法的结果以文字发送；工具栏有 Win / Alt+Tab / 复制粘贴 等常用键
 * 编码细节（合并、保活、时间戳）在 controller.js。 */
const CTL = { on: false, rc: null, s: null, kbdLast: '' };
const CTL_ERR = {
  no_service: '对方手机还没开启「瞬流Pro 屏幕控制」无障碍服务，暂时只能查看',
  no_injector: '对方电脑的输入控制模块不可用，暂时只能查看',
  blocked: '对方电脑拦截了输入（正在操作以管理员身份运行的窗口？）',
  no_focus: '手机上当前没有选中的输入框：请先用鼠标 / 手指点一下手机上的输入框，再打字'
};
let toastT = 0;
function toast(msg) { const t = $('#toast'); t.textContent = msg; t.hidden = false; clearTimeout(toastT); toastT = setTimeout(() => { t.hidden = true; }, 4000); }
const kbd = $('#kbd');
function kbdFocus() { if (CTL.on && $('#modal').hidden) { try { kbd.focus({ preventScroll: true }); } catch {} } }

function ctlSetup(s) {
  CTL.s = s; CTL.on = false;
  $('#bar [data-act="ctl"]').hidden = !s.canControl;
  const box = $('#ctlTools'); box.innerHTML = '';
  const add = (label, fn) => { const b = document.createElement('button'); b.textContent = label; b.onclick = () => { fn(); kbdFocus(); }; box.appendChild(b); };
  /* 统一：和安卓控制电脑时的菜单一致 —— 桌面 / 文字… / 全屏 / 退出控制 / 断开（对方是手机时「桌面」= 回主页） */
  add('桌面', () => CTL.rc && CTL.rc.combo('win+d'));
  add('文字…', sendTextDialog);
}
/* 「文字」：弹出输入框，把整段文字（含中文）发到对方当前获得焦点的输入框 */
async function sendTextDialog() {
  const desk = !(CTL.rc && CTL.rc.peerAndroid);
  const r = await ask('向对方输入文字', desk ? '文字会输入到电脑当前获得焦点的位置' : '需要先在对方手机上点中一个输入框',
    { input: true, plain: true, maxlength: 2000, placeholder: '要发送到对方的文字', buttons: ['发送', '发送并回车', '关闭'] });
  if (!CTL.rc || r.i > 1) return;
  if (r.raw) CTL.rc.text(r.raw);
  if (r.i === 1) CTL.rc.enter();
}
function ctlEnable(on) {
  on = !!on && !!CTL.s && !!CTL.s.canControl;
  if (on === CTL.on) return;
  CTL.on = on; resetTouches();
  if (on) {
    const s = CTL.s;
    CTL.rc = new RemoteControl(s.peerPlatform, cmd => { if (s.alive) { s.sendJson(T.INPUT, cmd); DIAG.sent++; diagDraw(); } });
    V.mode = 1; V.px = V.py = 0; kbd.value = ''; CTL.kbdLast = '';
    $('#viewer').classList.remove('idle');
    toast('控制中：左键 = 点击 / 拖动，右键 = 长按 / 右键，滚轮 = 滚动；输入法输入的文字会整段发送');
    kbdFocus();
  } else {
    if (CTL.rc) { CTL.rc.destroy(); CTL.rc = null; }
    try { kbd.blur(); } catch {}
  }
  V.dirty = true; syncBar();
}
/* 鼠标位置 → 对方画面里的 0..1 坐标。clampIt=false 时落在黑边上返回 null；
 * 但离画面边缘 EDGE_TOL 像素以内算「贴边」，照样夹到边上——否则要把光标顶到最上 / 最右才点得到最小化、关闭按钮，
 * 而鼠标一旦滑出画面哪怕 1 像素，对方的光标就停在原地，像撞上了一堵墙。 */
const EDGE_TOL = 14;
function ctlPoint(e, clampIt) {
  if (!lastL) return null;
  let x = (e.clientX - lastL.dx) / lastL.dw, y = (e.clientY - lastL.dy) / lastL.dh;
  if (x < 0 || x > 1 || y < 0 || y > 1) {
    if (!clampIt && (e.clientX < lastL.dx - EDGE_TOL || e.clientX > lastL.dx + lastL.dw + EDGE_TOL || e.clientY < lastL.dy - EDGE_TOL || e.clientY > lastL.dy + lastL.dh + EDGE_TOL)) return null;
    x = clamp(x, 0, 1); y = clamp(y, 0, 1);
  }
  return [x, y];
}
/* 触摸屏：单指 = 左键（手指）；两指移动 = 滚轮；多指时丢弃已按下的单指，免得误触 */
const touches = new Map();
let tScroll = null, tIgnore = false;
function resetTouches() { touches.clear(); tIgnore = false; tScroll = null; }       // 残留的触点会让之后的单指一直被当成「多指」而被忽略
function touchCentroid() { let x = 0, y = 0; for (const v of touches.values()) { x += v[0]; y += v[1]; } return [x / touches.size, y / touches.size]; }
cv.addEventListener('pointerdown', guard(e => {
  if (!CTL.on || !CTL.rc) return;
  diagEv(e);
  e.preventDefault();
  try { cv.setPointerCapture(e.pointerId); } catch {}
  if (e.pointerType === 'touch') {
    if (!touches.size) tIgnore = false;
    touches.set(e.pointerId, [e.clientX, e.clientY]);
    if (touches.size === 1) { const p = ctlPoint(e, false); if (p) CTL.rc.buttonDown(0, p[0], p[1], e.timeStamp); else tIgnore = true; }
    else if (touches.size === 2) { CTL.rc.release(); tIgnore = true; tScroll = touchCentroid(); }
    kbdFocus(); return;
  }
  const p = ctlPoint(e, false); if (!p) return;
  CTL.rc.buttonDown(e.button, p[0], p[1], e.timeStamp); kbdFocus();
}));
cv.addEventListener('pointermove', guard(e => {
  if (!CTL.on || !CTL.rc) return;
  if (DIAG.on) diagEv(e);
  if (e.pointerType === 'touch') {
    if (!touches.has(e.pointerId)) return;
    touches.set(e.pointerId, [e.clientX, e.clientY]);
    if (touches.size >= 2) {                                   // 两指：滑动 = 滚轮（每 40px 一格，内容跟手指走）
      const c = touchCentroid();
      if (tScroll) {
        const p = ctlPoint({ clientX: c[0], clientY: c[1] }, true);
        if (p) CTL.rc.wheel(-(c[0] - tScroll[0]) / 40, -(c[1] - tScroll[1]) / 40, p[0], p[1], (c[0] - tScroll[0]) / lastL.dw, (c[1] - tScroll[1]) / lastL.dh);
      }
      tScroll = c; return;
    }
    if (tIgnore) return;
  }
  const list = (e.getCoalescedEvents && e.getCoalescedEvents().length) ? e.getCoalescedEvents() : [e];
  const pts = [];
  for (const q of list) { const p = ctlPoint(q, e.buttons !== 0 || e.pointerType === 'touch'); if (p) pts.push([p[0], p[1], q.timeStamp]); }
  CTL.rc.move(pts);
}));
cv.addEventListener('pointerup', guard(e => {
  if (!CTL.on || !CTL.rc) return;
  diagEv(e);
  if (e.pointerType === 'touch') {
    if (!touches.has(e.pointerId)) return;
    const n = touches.size; touches.delete(e.pointerId);
    if (n >= 2) { tIgnore = true; tScroll = null; return; }
    if (tIgnore) { tIgnore = false; return; }
    const p = ctlPoint(e, true); if (p) CTL.rc.buttonUp(0, p[0], p[1], e.timeStamp);
    return;
  }
  const p = ctlPoint(e, true); if (p) CTL.rc.buttonUp(e.button, p[0], p[1], e.timeStamp);
}));
cv.addEventListener('pointercancel', guard(e => { diagEv(e); touches.delete(e.pointerId); if (!touches.size) { tIgnore = false; tScroll = null; } if (CTL.rc) CTL.rc.release(); }));
cv.addEventListener('contextmenu', e => { if (CTL.on) e.preventDefault(); });
window.addEventListener('blur', guard(() => { resetTouches(); if (CTL.rc) CTL.rc.release(); }));     // 切走窗口：松开所有还按着的键，免得对方「卡键」
kbd.addEventListener('blur', () => setTimeout(kbdFocus, 0));

const isIme = e => e.isComposing || e.keyCode === 229;
kbd.addEventListener('keydown', guard(e => {
  if (!CTL.on || !CTL.rc || isIme(e)) return;
  if (!CTL.rc.peerAndroid) { e.preventDefault(); CTL.rc.keyDown(e.keyCode); return; }      // 电脑：物理键 → 虚拟键码
  if (e.key === 'Enter') { e.preventDefault(); CTL.rc.enter(); }                       // 安卓：回车 / 退格走文字编辑指令
  else if (e.key === 'Backspace' && !kbd.value) { e.preventDefault(); CTL.rc.del(1); }
}));
kbd.addEventListener('keyup', e => { if (CTL.on && CTL.rc && !CTL.rc.peerAndroid && !isIme(e)) { e.preventDefault(); CTL.rc.keyUp(e.keyCode); } });
function kbdDiff() {                           // 安卓：把输入框内容的变化换算成「退格 n 次 + 追加文字」
  const now = kbd.value, old = CTL.kbdLast;
  let p = 0; const lim = Math.min(old.length, now.length);
  while (p < lim && old[p] === now[p]) p++;
  if (p > 0 && p < old.length && /[\uD800-\uDBFF]/.test(old[p - 1])) p--;           // 不劈开 emoji 的代理对
  const del = [...old.slice(p)].length;
  if (del) CTL.rc.del(del);
  const add = now.slice(p); if (add) CTL.rc.text(add);
  CTL.kbdLast = now;
  if (now.length > 400) { kbd.value = ''; CTL.kbdLast = ''; }
}
kbd.addEventListener('input', e => {
  if (!CTL.on || !CTL.rc) { kbd.value = ''; return; }
  if (!CTL.rc.peerAndroid) { if (!e.isComposing) kbd.value = ''; return; }              // 电脑：普通字母已由 keydown 处理；输入法结果等 compositionend
  if (!e.isComposing) kbdDiff();
});
kbd.addEventListener('compositionend', e => {
  if (!CTL.on || !CTL.rc) return;
  if (!CTL.rc.peerAndroid) { if (e.data) CTL.rc.text(e.data); kbd.value = ''; } else kbdDiff();
});

/* ───────────────────────── 主页 ───────────────────────── */
let peersSig = null;
function renderPeers() {
  const now = Date.now(); for (const [k, p] of peers) if (now - p.seen > 6000) peers.delete(k);
  const list = pairedDevices();
  const sig = list.map(p => [p.id, p.name, p.platform, p.ip, p.port, p.pin, p.online ? p.via : '', peerBio(p.id), peerAvatarHash(p.id), window.CH ? window.CH.unread(p.id) : 0].join('|')).join('~');
  if (sig === peersSig) return;   // 显示内容没变就不重建 DOM（原来每 1.5 秒全拆重建，深色按钮一直闪）
  peersSig = sig;
  const box = $('#peers'); box.innerHTML = '';
  if (!list.length) { box.innerHTML = '<div class="empty">还没有配对的设备。手机：打开瞬流Pro，点「扫描设备二维码」扫描左边的二维码；也可以把配对链接发给对方粘贴配对（手机、电脑都一样）。</div>'; return; }
  for (const p of list) {
    const d = document.createElement('div'); d.className = 'peer';
    d.innerHTML = '<span class="pav"></span><div class="nm"><b></b><span class="muted"></span><div class="pbio" hidden></div></div>';
    fillAvatarEl(d.querySelector('.pav'), p.id, p.name, true);     // 设备列表也显示对方头像（协议第 20 节），点击看大图
    d.querySelector('b').textContent = p.name;
    const mt = d.querySelector('.nm .muted');
    mt.textContent = (p.platform === 'android' ? '安卓 ' : p.platform === 'windows' ? 'Windows ' : '') + p.ip + (p.online ? ' · ' + p.via : ' · 暂时没发现（对方未打开瞬流Pro，或不在同一局域网 / 虚拟局域网）');
    mt.title = mt.textContent;   // 单行省略后，鼠标悬停还能看全这句说明
    { const pb = d.querySelector('.pbio'), bt = peerBio(p.id); if (bt) { pb.hidden = false; pb.textContent = bt; pb.title = '点击查看全文'; pb.onclick = () => ask(p.name + ' 的主页介绍', bt, { buttons: ['好'] }); } }
    const unread = window.CH ? window.CH.unread(p.id) : 0;
    const cb = document.createElement('button'); cb.textContent = '聊天' + (unread ? '（' + unread + '）' : ''); cb.className = 'primary';
    cb.title = '端到端加密聊天，可发表情包、文件，并随时发起屏幕共享'; cb.onclick = () => { if (window.CH) window.CH.open(p.id); };
    const fb = document.createElement('button'); fb.textContent = '发文件…'; fb.onclick = () => { if (window.FX && window.FX.pickAndSend) window.FX.pickAndSend(p); };
    const bb = document.createElement('button'); bb.textContent = '文件'; bb.title = '浏览这台设备的文件（图片/视频/文档等分类）'; bb.onclick = () => { if (window.BWUI) window.BWUI.open(p); };
    const b = document.createElement('button'); b.textContent = '投屏…'; b.className = 'primary'; b.onclick = () => peerAction(p);
    const ub = document.createElement('button'); ub.textContent = '取消配对'; ub.onclick = () => unpair(p);
    const btns = document.createElement('div'); btns.className = 'pbtns';   // 按钮单独成行（参考安卓端：文字区不和按钮抢横向宽度，介绍永远横向单行放得下）
    btns.appendChild(cb); btns.appendChild(fb); btns.appendChild(bb); btns.appendChild(b); btns.appendChild(ub);
    d.appendChild(btns); box.appendChild(d);
  }
}
async function peerAction(p) {
  const r = await ask(p.name, p.ip + ' · 请选择要做什么', { buttons: ['查看对方屏幕', '投出我的屏幕', '取消'] });
  if (r.i === 2) return;
  if (r.i === 0) { connect(p.ip, p.port, p.pin, 'pull', { ctl: 'req' }); return; }   // 查看时一并申请控制，对方本人决定给不给
  const g = await ask('投出我的屏幕', '要允许「' + p.name + '」控制本机（鼠标、键盘）吗？\nCtrl+Alt+Shift+Q 可随时终止。', { buttons: ['允许控制', '仅投屏', '取消'] });
  if (g.i === 2) return;
  const ctl = (g.i === 0 && await ctlBackendOk()) ? 'grant' : '';
  connect(p.ip, p.port, p.pin, 'push', { ctl });
}
async function unpair(p) {
  const r = await ask('取消配对', '确定取消与「' + p.name + '」的配对吗？之后需要重新配对（扫码或链接配对）才能再连接。', { buttons: ['取消配对', '保留'] });
  if (r.i === 0) { forgetPair(p.id); try { if (window.CH) window.CH.forget(p.id); } catch {} renderPeers(); }
}
function syncQuality() {                                // 第四档「极致无损」：显示说明；分辨率上限在该模式下无效（永远原生）
  const q = $('#quality').value, hint = $('#qualityHint');
  hint.textContent = QUALITY_HINT[q] || ''; hint.hidden = !QUALITY_HINT[q];
  $('#maxres').disabled = q === 'extreme';
}
function init() {
  drawQr(true);
  initAvatar();
  initBio();
  $('#resetPin').onclick = async () => {
    const r = await ask('刷新二维码', '刷新后，之前已配对的设备（手机、电脑）需要重新配对才能连接本机。', { buttons: ['刷新', '取消'] });
    if (r.i === 0) { myPin = newPin(); drawQr(true); }
  };
  for (const [id, key, def] of [['#quality', 'quality', 'lossless'], ['#maxres', 'maxres', '0']]) {
    const el = $(id); el.value = LS.get(key, def); el.onchange = () => { LS.set(key, el.value); syncQuality(); };
  }
  syncQuality();
  const thr = $('#thr'); thr.value = Math.round(V.thr * 100); $('#thrv').textContent = thr.value + '%';
  thr.oninput = () => { V.thr = thr.value / 100; $('#thrv').textContent = thr.value + '%'; LS.set('thr', thr.value); };
  const au = $('#audioOn'); au.checked = LS.get('audio', '1') === '1'; au.onchange = () => LS.set('audio', au.checked ? '1' : '0');
  const pv = $('#privacyOn'); pv.checked = LS.get('privacy', '0') === '1'; pv.onchange = () => LS.set('privacy', pv.checked ? '1' : '0');

  /* 剪贴板同步开关 / 文件浏览开关（与安卓端同一套设置语义） */
  const cs = $('#clipSync'); cs.checked = LS.get('clipSync', '1') === '1'; cs.onchange = () => LS.set('clipSync', cs.checked ? '1' : '0');
  const ba = $('#browseAllow'); ba.checked = LS.get('browseAllow', '1') === '1'; ba.onchange = () => LS.set('browseAllow', ba.checked ? '1' : '0');
  const bw = $('#browseWrite'); bw.checked = LS.get('browseWrite', '1') === '1'; bw.onchange = () => LS.set('browseWrite', bw.checked ? '1' : '0');
  /* 跨网络中继：填好即生效（改动后重新登记） */
  const rOn = $('#relayOn'), rHost = $('#relayHost'), rPort = $('#relayPort'), rSecret = $('#relaySecret');
  rOn.checked = LS.get('relayOn', '0') === '1'; rHost.value = LS.get('relayHost', ''); rPort.value = LS.get('relayPort', '47802'); rSecret.value = LS.get('relaySecret', '');
  const relayApply = () => { LS.set('relayOn', rOn.checked ? '1' : '0'); LS.set('relayHost', rHost.value.trim()); LS.set('relayPort', rPort.value.trim() || '47802'); LS.set('relaySecret', rSecret.value); Relay.start(); };
  rOn.onchange = relayApply; rHost.onchange = relayApply; rPort.onchange = relayApply; rSecret.onchange = relayApply;
  Relay.start();
  let lastClip = '', remoteClip = '';
  const clipOn = () => LS.get('clipSync', '1') === '1';
  const clipTimer = setInterval(() => {
    try {
      if (!window.CH || !CH.hub) return;
      if (!CH.hub.clipSink) {
        CH.hub.clipSink = (id, text) => { if (!clipOn() || !text) return; remoteClip = text; try { clipboard.writeText(text); } catch {} };
        CH.hub.clipProvider = () => { if (!clipOn()) return ''; try { return clipboard.readText() || ''; } catch { return ''; } };
      }
      if (!clipOn()) return;
      const t = clipboard.readText();
      if (t && t !== lastClip && t !== remoteClip) { lastClip = t; CH.hub.sendClip(t); }
    } catch {}
  }, 1200);
  /* 系统「发送到 → 瞬流Pro」：主进程把文件路径发来，等文件模块就绪后走选目标发送（可选群发） */
  let shareBuf = [];
  const drainShare = () => { if (shareBuf.length && window.FX && FX.sendTo) { const f = shareBuf; shareBuf = []; FX.sendTo(null, f); } };
  ipcRenderer.on('share-files', (e, files) => { if (Array.isArray(files)) { shareBuf.push(...files); drainShare(); } });
  setInterval(drainShare, 800);
  $('#stopBtn').onclick = () => { if (cur) cur.stop('已手动结束'); };
  $('#winMin').onclick = () => ipcRenderer.send('win-min');
  $('#winMax').onclick = () => ipcRenderer.send('win-max');
  $('#winClose').onclick = () => ipcRenderer.send('win-close');
  $('#copyLink').onclick = copyLink;
  $('#linkGo').onclick = pairByLink;
  /* 保存二维码 + 图片扫描（v17.11）：保存只存码本身的高清图；图片扫描认出配对码后走现成的链接配对流程 */
  function setImgMsg(t, err) { const el = $('#imgMsg'); if (el) { el.textContent = t || ''; el.style.color = err ? '#c0392b' : ''; } }
  const qrSaveBtn = $('#qrSave');
  if (qrSaveBtn) qrSaveBtn.onclick = () => {
    try {
      const c = document.createElement('canvas');
      QR.toCanvas(c, pairText(), { target: 1440, margin: 4 });
      const a = document.createElement('a');
      a.href = c.toDataURL('image/png');
      a.download = '瞬流配对二维码.png';
      a.click();
      setImgMsg('二维码已保存（高清图）：把它发给对方，对方点「图片扫描」选这张图就能配对。');
    } catch (e) { setImgMsg('保存二维码失败：' + e.message, true); }
  };
  const imgFileEl = $('#imgFile');
  if (imgFileEl && $('#imgPick')) {
    $('#imgPick').onclick = () => imgFileEl.click();
    imgFileEl.onchange = async () => {
      const f = imgFileEl.files && imgFileEl.files[0]; imgFileEl.value = '';
      if (!f) return;
      setImgMsg('正在识别图片里的二维码…');
      const text = await decodeQrImageFile(f);
      if (!text) { setImgMsg('图片里没认出二维码：请选对方发来的码图或截图原图，别用被压成小缩略图的图。', true); return; }
      const info = NU.parsePairLink(text);
      if (!info) { setImgMsg('认出的二维码不是瞬流Pro的配对码。', true); return; }
      if (info.id === myId) { setImgMsg('这是本机自己的二维码，请选另一台设备上的。', true); return; }
      setImgMsg('已认出配对码，正在配对…');
      $('#linkIn').value = text;
      await pairByLink();
      // 配对结果（含「对方的二维码已过期」）本来显示在链接卡片那边，同步一份到图片扫描这里，用户不用上下找
      const nm = $('#netMsg');
      if (nm && nm.textContent) setImgMsg(nm.textContent, nm.className === 'err');
    };
  }
  $('#linkIn').addEventListener('keydown', e => { if (e.key === 'Enter') pairByLink(); });
  $('#fwBtn').onclick = openFirewall;
  setInterval(renderPeers, 1500); renderPeers();
  setInterval(() => drawQr(false), 3000);          // 切换网络、IP 变了就自动刷新二维码
}
ipcRenderer.on('ctl-end', () => { if (cur) cur.stop(cur.ctl ? '已在本机结束了控制' : '已在本机结束投屏'); });   // 全局热键 Ctrl+Alt+Shift+Q（控制会话一直可用；隐私黑屏的投屏会话在本机看不到主窗口，也靠它退出）
window.addEventListener('beforeunload', () => { if (cur) cur.stop('窗口已关闭'); try { injector.close(); } catch {} });
init();
