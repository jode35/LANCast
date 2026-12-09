'use strict';
/* 瞬流「安全聊天」界面（Windows 端，渲染进程）。
 * 与 renderer.js / filexfer.js 一样是页面里的普通脚本，直接使用它们的全局：connectTo / pairedDevices / peerAction / ask / toast / myId / myName / myPin / PORT。
 * 连接管理、加密、消息状态都在 chathub.js（有单元测试）；这里只负责：把真实的 Session 接给它、画界面、通知。
 * 「联通」：聊天窗口里的 发文件 = 现成的文件互传（FX），屏幕共享 = 现成的投屏 / 远程控制（peerAction）；
 *           传输中的文件会作为卡片出现在对话里，投屏期间聊天照常可用（观看投屏时新消息以提示条出现）。 */
(function () {
  if (typeof document === 'undefined' || !document.querySelector('#chat')) return;
  const { createHub } = require('./chathub');
  const VC = require('./voice');
  const CC = require('./chatcrypto');
  const MP = require('./preview');
  const DATA = window.CHAT_DATA || require('./chatdata');
  const { ipcRenderer } = require('electron');

  const el = $('#chat'), listEl = $('#chatList'), msgsEl = $('#chatMsgs'), input = $('#chatInput'), panel = $('#chatPanel');
  const S = { open: false, cur: null, tab: 'e0', rows: new Map(), noteT: 0, lastSig: '', lastTs: 0 };
  const KEEP_UNREAD_KEY = 'chat:unread';

  /* ───────── 存储 / Hub ───────── */
  const store = {
    load: id => { try { const a = JSON.parse(LS.get('chat:' + id, '[]')); return Array.isArray(a) ? a : []; } catch { return []; } },
    save: (id, a) => LS.set('chat:' + id, JSON.stringify(a)),
    loadUnread: () => { try { return JSON.parse(LS.get(KEEP_UNREAD_KEY, '{}')) || {}; } catch { return {}; } },
    saveUnread: o => LS.set(KEEP_UNREAD_KEY, JSON.stringify(o))
  };
  const hub = createHub({
    myId, myName: () => myName, onPeerName: (id, n) => setPeerName(id, n), myPin: () => myPin, store,
    peers: () => pairedDevices().map(p => ({ id: p.id, name: p.name, pin: p.pin, ip: p.ip, port: p.port, platform: p.platform, online: p.online })),
    dial: async p => {
      const s = await connectTo(p.ip, p.port || PORT, p.pin, 'chat');
      return { session: s, serverNonce: s.hsNonce, clientNonce: s.cn };
    },
    changed: () => schedule(),
    notify: onNotify,
    avatar: { mine: () => avatarMine(), peerHash: id => peerAvatarHash(id), onPeer: (id, h, buf) => setPeerAvatar(id, h, buf) },
    bio: { mine: () => bioMine(), onPeer: (id, t) => setPeerBio(id, t) }     // 头像互看（docs/PROTOCOL.md 第 20 节）
  });
  hub.onFileRecall = (peerId, fid) => FX.recallIncoming(peerId, fid);      // 对方撤回了他发来的文件：删掉本机保存的文件（与安卓端一致）
  setInterval(() => {
    hub.tick();
    if (S.open && S.cur && !hub.isConnected(S.cur) && !hub.connections(S.cur)) { const p = peerOf(S.cur); if (p && p.online) hub.ensure(S.cur); }
    refreshHeader();
  }, 1000);

  const CH = window.CH = {
    unread: id => hub.unread(id),
    /* 对方（本机作服务端）以 mode = "chat" 连进来：必须是已配对设备、且是 v2（有 clientNonce）才接受 */
    check(s) {
      if (!s.peerId) return '对方没有提供设备 ID，请升级对方的瞬流Pro';
      if (s.peerVer < 2 || !s.clientNonce) return '对方版本不支持安全聊天，请升级';
      if (!loadPairs().some(p => p.id === s.peerId)) return '本机没有和你配对，请先配对';
      return '';
    },
    onIncoming(s) {
      const pr = loadPairs().find(p => p.id === s.peerId);
      hub.attach(s, { peerId: s.peerId, isClient: false, serverNonce: s.nonce, clientNonce: s.clientNonce, pin: myPin + ':' + (pr ? pr.pin : ''), peerName: s.peerName });
    },
    forget(id) { call.peerGone(id); game.peerGone(id); hub.dropPeer(id); if (S.cur === id) S.cur = null; schedule(); },
    open(id) { openChat(id); },
    hub
  };

/* ───────── 无损语音通话 ─────────
   信令 / 音频走同一条加密聊天连接（hub.sendSignal / hub.sendVoice），引擎和状态机在 voice.js。 */
  const callBar = $('#callBar'), callTx = callBar.querySelector('.tx');
  const call = VC.createCall({
    hub, makeEngine: VC.createBrowserEngine,
    makeVideo: o => VC.createBrowserVideo(Object.assign({ onLocalStream: s => { const v = $('#vidSelf'); v.srcObject = s; v.play().catch(() => {}); } }, o)),
    onVideo: (id, f) => showRemote(f),
    onState: st => { onCallState(st); }
  });
  hub.voice = { onSignal: (id, m) => call.onSignal(id, m), onAudio: (id, b) => call.onAudio(id, b), onVideo: (id, b) => call.onVideo(id, b) };

  /* 视频：只解码最新一帧（解码慢就自动跳帧）；旋转按帧头转正（安卓竖屏拍的画面带旋转） */
  const vidCv = $('#vidRemote');
  /* 画面比例：和投屏观看窗口同一套规则 —— 自动（被裁掉的面积 ≤ 22% 就铺满，否则完整显示）/ 完整显示 / 铺满；双击画面切换 */
  const VID = { mode: 0, cover: false };
  function applyVidFit() {
    const box = $('#videoBox'), W = box.clientWidth, H = box.clientHeight, w = vidCv.width, h = vidCv.height;
    if (!W || !H || !w || !h) return;
    const fit = Math.min(W / w, H / h), fill = Math.max(W / w, H / h), ratio = fill / fit;
    VID.cover = VID.mode === 1 ? false : VID.mode === 2 ? true : (1 - 1 / ratio) <= 0.22;
    vidCv.style.objectFit = VID.cover ? 'cover' : 'contain';
  }
  $('#videoBox').addEventListener('dblclick', e => { if (e.target.closest('#vidBtns')) return; VID.mode = VID.cover ? 1 : 2; applyVidFit(); });
  $('#vidSize').onclick = () => { const b = $('#videoBox'); b.classList.toggle('mini'); $('#vidSize').textContent = b.classList.contains('mini') ? '放大' : '缩小'; applyVidFit(); };
  window.addEventListener('resize', applyVidFit);
  /* 真全屏（对齐安卓端）：窗口进入系统级全屏（任务栏 / 标题栏都收起，和投屏观看的「全屏」同一套），通话条 / 聊天界面全部收起，
     视频独占整个屏幕；静音 / 挂断 / 通话时长浮在画面上（3 秒不动鼠标自动淡出）。Esc 或「退出全屏」恢复；通话结束自动退出；全屏期间屏幕常亮。 */
  let vidFull = false, vidIdleT = 0;
  let callFsOn = false;   // 通话全屏状态（主进程 setFullScreen 的实际结果；原来用 requestFullscreen，同样会被静默拒绝）
  function vidWake() {
    const b = $('#videoBox'); b.classList.remove('idle'); clearTimeout(vidIdleT);
    if (vidFull) vidIdleT = setTimeout(() => $('#videoBox').classList.add('idle'), 3000);
  }
  function setVidFull(on) {
    on = !!on && !$('#videoBox').hidden;
    if (on === vidFull) return;
    vidFull = on;
    if (document.body) document.body.classList.toggle('vfull', on);
    VID.mode = 0;                                       // 版面变了：画面比例回到自动（和安卓端一致）
    $('#vidFull').textContent = on ? '退出全屏' : '全屏';
    try { if (on) ipcRenderer.send('keep-awake', true); else if ($('#viewer').hidden) ipcRenderer.send('keep-awake', false); } catch {}
    if (on) FS.enter('call'); else FS.exitIfMine('call');
    vidWake(); applyVidFit();
  }
  $('#vidFull').onclick = () => setVidFull(!vidFull);
  $('#vidMute').onclick = () => call.mute(!call.state.muted);
  $('#vidHang').onclick = () => call.hangup();
  $('#videoBox').addEventListener('mousemove', vidWake);
  $('#videoBox').addEventListener('mousedown', vidWake);
  FS.subscribe('call', mine => {   // 全屏归属变化：归通话时视频全屏态成立；被接管 / 退出时同步收起视频全屏版面
    callFsOn = mine;
    const cf = $('#cfFs'); if (cf) cf.textContent = mine ? '退出全屏' : '全屏';
    if (!mine && vidFull) setVidFull(false); else applyVidFit();
  });
  let rxBusy = false, rxPending = null;
  async function showRemote(f) {
    if (rxBusy) { rxPending = f; return; }
    rxBusy = true;
    try {
      const bmp = await createImageBitmap(new Blob([f.jpeg], { type: 'image/jpeg' }));
      const sw = f.rot % 180 !== 0, W = sw ? bmp.height : bmp.width, H = sw ? bmp.width : bmp.height;
      if (vidCv.width !== W) vidCv.width = W; if (vidCv.height !== H) vidCv.height = H;
      const g = vidCv.getContext('2d'); g.save(); g.translate(W / 2, H / 2); g.rotate(f.rot * Math.PI / 180); g.drawImage(bmp, -bmp.width / 2, -bmp.height / 2); g.restore(); bmp.close();
      $('#vidHint').hidden = true;
      applyVidFit();
    } catch {}
    rxBusy = false;
    if (rxPending) { const p = rxPending; rxPending = null; showRemote(p); }
  }
  let lastPhase = 'idle', callTimer = 0;
  const mmss = ms => { const s = Math.max(0, Math.floor(ms / 1000)); return pad(Math.floor(s / 60)) + ':' + pad(s % 60); };
  function callName() { const p = call.state.peerId && peerOf(call.state.peerId); return p ? p.name : '对方'; }
  let callMin = false, endedUntil = 0, cfName = '对方', cfPeerId = '';
  function paintCall() {
    const st = call.state;
    if (st.phase === 'idle') callMin = false;
    const ended = st.phase === 'idle' && Date.now() < endedUntil;
    const cover = st.phase !== 'idle' && !callMin;   // 全屏通话页（仿微信）盖着时，顶部通话条收起；视频通话接通后也用这一页（背景透明露出视频）
    const vcall = cover && st.phase === 'active' && st.video;
    if (document.body) document.body.classList.toggle('vcall', vcall);
    if (vcall !== !!paintCall.vc) { paintCall.vc = vcall; try { if (vcall) ipcRenderer.send('keep-awake', true); else if ($('#viewer').hidden && !vidFull) ipcRenderer.send('keep-awake', false); } catch {} }
    callBar.hidden = st.phase === 'idle' || cover;
    callBar.className = st.phase === 'ringing' ? 'ring' : '';
    $('#callAns').hidden = st.phase !== 'ringing';
    $('#callMute').hidden = st.phase !== 'active';
    $('#callMute').textContent = st.muted ? '🔇 取消静音' : '🎙 静音';
    $('#callEnd').textContent = st.phase === 'ringing' ? '拒绝' : st.phase === 'calling' ? '取消' : '挂断';
    callTx.textContent = st.phase === 'calling' ? (st.video ? '📹' : '📞') + ' 正在呼叫「' + callName() + '」…'
      : st.phase === 'ringing' ? (st.video ? '📹「' + callName() + '」邀请你视频通话' : '📞「' + callName() + '」邀请你无损语音通话')
      : st.phase === 'active' ? (st.video ? '📹 与「' + callName() + '」视频中 ' + mmss(Date.now() - st.since) + ' · 音频无损 PCM · 画质：' + VC.tierOf(st.tier).name + ''
        : '🎙 与「' + callName() + '」通话中 ' + mmss(Date.now() - st.since) + ' · 无损 PCM 48 kHz / 16 bit') : '';
    const sb = $('#chatScreen'); if (sb) sb.classList.toggle('on', st.phase === 'active');
    // 视频悬浮窗：只有通话中的视频通话才显示
    const box = $('#videoBox'), showVid = st.phase === 'active' && st.video;
    box.hidden = !showVid;
    if (showVid) {
      $('#vidCam').textContent = st.camOn ? '关摄像头' : '开摄像头';
      $('#vidMute').textContent = st.muted ? '取消静音' : '静音';
      $('#vidInfo').textContent = '📹 ' + mmss(Date.now() - st.since) + ' · ' + VC.tierOf(st.tier).name + (st.muted ? ' · 已静音' : '');
      $('#vidSelf').hidden = !(st.camOk && st.camOn);
      const stale = !st.lastVideoRx || Date.now() - st.lastVideoRx > 3000;
      $('#vidHint').hidden = !stale; $('#vidHint').textContent = st.lastVideoRx ? '对方摄像头已关闭 / 画面中断' : '等待对方画面…';
      if (stale) vidCv.getContext('2d').clearRect(0, 0, vidCv.width, vidCv.height);
    } else { setVidFull(false); VID.mode = 0; const v = $('#vidSelf'); if (v.srcObject) v.srcObject = null; vidCv.getContext('2d').clearRect(0, 0, vidCv.width, vidCv.height); }
    if (document.body) document.body.style.paddingTop = st.phase === 'idle' || cover ? '' : '44px';
    const cf = $('#callFull'); cf.hidden = !(cover || ended);
    if (!cf.hidden) {
      if (st.phase !== 'idle') { cfName = callName(); if (st.peerId) cfPeerId = st.peerId; }
      const ring = st.phase === 'ringing';
      cf.classList.toggle('ended', ended);
      cf.classList.toggle('vid', vcall);
      cf.querySelector('.cfTn').textContent = cfName;
      cf.querySelector('.cfTt').textContent = mmss(Date.now() - st.since) + ' · ' + VC.tierOf(st.tier).name + (st.muted ? ' · 已静音' : '');
      $('#cfCamB').hidden = !vcall;
      $('#cfCam').classList.toggle('off', !st.camOn); $('#cfCam').querySelector('.slash').hidden = !!st.camOn;
      $('#cfCamL').textContent = st.camOn ? '摄像头已开' : '摄像头已关';
      $('#cfFs').textContent = callFsOn ? '退出全屏' : '全屏';
      { const av = cf.querySelector('.cfAv'), sg = cfPeerId + '|' + (cfPeerId ? peerAvatarHash(cfPeerId) : '') + '|' + cfName;
        if (av.dataset.sg !== sg) { av.dataset.sg = sg; fillAvatarEl(av, cfPeerId, cfName, true); } }     // 通话页也显示对方头像（没有头像才显示首字）
      cf.querySelector('.cfName').textContent = cfName;
      cf.querySelector('.cfSub').textContent = st.video ? '视频通话' : '无损 PCM · 48 kHz / 16 bit';
      cf.querySelector('.cfSt').textContent = ended ? st.reason : st.phase === 'calling' ? '正在等待对方接受邀请…' : ring ? (st.video ? '邀请你视频通话' : '邀请你语音通话') : mmss(Date.now() - st.since);
      $('#cfMicB').hidden = ring; $('#cfAnsB').hidden = !ring;
      $('#cfMic').classList.toggle('off', !!st.muted); $('#cfMic').querySelector('.slash').hidden = !st.muted;
      $('#cfMicL').textContent = st.muted ? '麦克风已关' : '麦克风已开';
      $('#cfEndL').textContent = ring ? '拒绝' : (st.phase === 'calling' || ended) ? '取消' : '挂断';
    }
  }
  function onCallState(st) {
    if (st.phase === 'idle' && lastPhase !== 'idle' && st.reason && (lastPhase === 'calling' || st.reason.startsWith('对方'))) { endedUntil = Date.now() + 1800; setTimeout(paintCall, 1900); }   // 对方拒绝 / 没接 / 挂断：全屏页停留一会儿
    paintCall();
    if (st.phase === 'ringing' && lastPhase !== 'ringing') {                  // 来电：弹到前台、切到对方的聊天
      const nm = callName();
      try { ipcRenderer.send('flash'); } catch {}
      if (!document.hasFocus()) { try { const n = new Notification(nm, { body: st.video ? '邀请你视频通话' : '邀请你无损语音通话', silent: false }); n.onclick = () => { ipcRenderer.send('focus'); }; } catch {} }
      if ($('#viewer').hidden) openChat(st.peerId);
    }
    if (st.phase === 'idle' && lastPhase !== 'idle' && st.reason) toast('📞 ' + st.reason);
    lastPhase = st.phase;
    clearInterval(callTimer); callTimer = st.phase === 'active' ? setInterval(paintCall, 1000) : 0;
  }
  setInterval(() => call.tick(), 1000);
  $('#callAns').onclick = () => call.answer();
  $('#cfAns').onclick = () => call.answer();
  $('#cfMic').onclick = () => call.mute(!call.state.muted);
  $('#cfEnd').onclick = () => { const ph = call.state.phase; if (ph === 'ringing') call.decline(); else call.hangup(); };
  $('#cfMin').onclick = () => { callMin = true; paintCall(); };
  $('#cfCam').onclick = () => call.camera(!call.state.camOn);
  $('#cfTier').onclick = async () => { const t = await pickTier(call.state.tier); if (t >= 0) { localStorage.setItem('video:tier', String(t)); call.setTier(t); } };
  $('#cfFs').onclick = () => FS.toggle('call');   // 系统级真全屏（统一 FS 管理，与聊天 / 音乐 / 投屏同一套机制、归属独立）
  document.addEventListener('fullscreenchange', () => { if (call.state.phase !== 'idle') paintCall(); });
  callTx.onclick = () => { callMin = false; paintCall(); };
  $('#callMute').onclick = () => call.mute(!call.state.muted);
  $('#callEnd').onclick = () => { const ph = call.state.phase; if (ph === 'ringing') call.decline(); else call.hangup(); };
  const startVoice = () => {
    const p = S.cur && peerOf(S.cur); if (!p) return;
    if (call.state.phase !== 'idle') { toast('已经有一通电话了'); return; }
    if (!p.online) { toast('对方当前不在线，无法通话'); return; }
    hub.ensure(p.id); call.start(p.id);
  };
  /* 画质四档弹窗（和安卓端一致）。发起视频通话前选；通话中点「画质」也能改（立刻生效） */
  async function pickTier(cur) {
    const r = await ask('视频画质', '音频始终是无损 PCM，这里只选画面。\n当前：' + VC.tierOf(cur).name, { buttons: VC.TIERS.map(t => t.name).concat(['取消']) });
    if (r.i >= VC.TIERS.length) return -1;
    if (VC.TIERS[r.i].native) {                       // 超高画质（原生分辨率、JPEG q100）：和投屏的极致档一样，先讲清楚风险，确认了才选
      const c = await ask(VC.TIERS[r.i].name, QUALITY_HINT.extreme + '\n\n原生分辨率、不限帧率、JPEG 质量 100；画面细节最多，但对设备性能和网速要求极高。', { buttons: ['开启', '取消'] });
      if (c.i !== 0) return -1;
    }
    return r.i;
  }
  const savedTier = () => {                           // 没单独选过视频画质时，沿用投屏画质设置
    const n = parseInt(localStorage.getItem('video:tier'), 10);
    if (Number.isInteger(n) && n >= 0 && n < VC.TIERS.length) return n;
    const i = ['lossless', 'balanced', 'smooth', 'extreme'].indexOf(localStorage.getItem('quality'));
    return i >= 0 ? i : 0;
  };
  const startVideo = async () => {
    const p = S.cur && peerOf(S.cur); if (!p) return;
    if (call.state.phase !== 'idle') { toast('已经有一通电话了'); return; }
    if (!p.online) { toast('对方当前不在线，无法通话'); return; }
    const t = await pickTier(savedTier()); if (t < 0) return;
    localStorage.setItem('video:tier', String(t));
    if (call.state.phase !== 'idle') return;
    hub.ensure(p.id); call.start(p.id, { video: true, tier: t });
  };
  $('#vidTier').onclick = async () => { const t = await pickTier(call.state.tier); if (t >= 0) { localStorage.setItem('video:tier', String(t)); call.setTier(t); } };
  $('#vidCam').onclick = () => call.camera(!call.state.camOn);

  /* ───────── 工具 ───────── */
  const peerOf = id => pairedDevices().find(p => p.id === id) || null;
  const pad = n => String(n).padStart(2, '0');
  const hm = ts => { const d = new Date(ts); return pad(d.getHours()) + ':' + pad(d.getMinutes()); };
  /* 日期标签（与安卓 dayLabel 一致）：今天 / 昨天 / 本年的「M月d日」/ 往年的「yyyy年M月d日」 */
  const dayKey = ts => new Date(ts).toDateString();
  function dayLabel(ts) {
    const d = new Date(ts), now = new Date();
    if (d.toDateString() === now.toDateString()) return '今天';
    if (d.toDateString() === new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1).toDateString()) return '昨天';
    return (d.getFullYear() === now.getFullYear() ? '' : d.getFullYear() + '年') + (d.getMonth() + 1) + '月' + d.getDate() + '日';
  }
  const CHECK2 = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M2 12.8 L6.4 17.2 L15.6 6.8 M10.2 15.2 L12.4 17.2 L21.8 6.8"/></svg>';      // 「已送达」双勾（安卓 check2 图标）
  const COPY = '<svg viewBox="0 0 24 24" aria-hidden="true"><rect x="9" y="9" width="12" height="12" rx="2"/><path d="M5 15V5a2 2 0 0 1 2-2h10"/></svg>';      // 复制图标（两张重叠的纸）
  const CHECK = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20 6L9 17l-5-5"/></svg>';      // 对勾
  const preview = m => m.k === 's' ? '[表情包] ' + (m.c || m.e) : String(m.x || '').replace(/\s+/g, ' ').slice(0, 40);
  let rt = 0;
  function schedule() { if (rt) return; rt = setTimeout(() => { rt = 0; render(); }, 120); }

  /* ───────── 通知 ───────── */
  function onNotify({ peerId, name, msg }) {
    const looking = S.open && S.cur === peerId && document.hasFocus();
    if (looking) return;
    updateBadge();
    if (!$('#viewer').hidden) { toast('💬 ' + name + '：' + preview(msg)); return; }       // 正在看对方屏幕：用提示条
    try { ipcRenderer.send('flash'); } catch {}
    if (!document.hasFocus()) {
      try { const n = new Notification(name, { body: preview(msg), silent: false }); n.onclick = () => { ipcRenderer.send('focus'); openChat(peerId); }; } catch {}
    }
  }
  function updateBadge() {
    const n = hub.totalUnread(), b = $('#chatBadge');
    b.hidden = !n; b.textContent = n > 99 ? '99+' : n;
    document.title = n ? '（' + n + '）瞬流Pro' : '瞬流Pro';
  }

  /* ───────── 显示 / 隐藏 ───────── */
  function openChat(id) {
    const list = pairedDevices();
    S.open = true;
    S.cur = id && list.some(p => p.id === id) ? id : (S.cur && list.some(p => p.id === S.cur) ? S.cur : (list[0] && list[0].id) || null);
    $('#home').hidden = true; el.hidden = false; $('#viewer').hidden = true;
    hub.viewing = S.cur; if (S.cur) { hub.markRead(S.cur); hub.ensure(S.cur); }
    S.rows.clear(); msgsEl.innerHTML = ''; panel.hidden = true;
    try { render(true); } catch (e) { closeChat(); return; }   // 渲染异常时退回主页，绝不留一个空白页把用户困住
    input.focus();
  }
  function closeChat() {
    S.open = false; hub.viewing = null; el.hidden = true; $('#home').hidden = false; panel.hidden = true;
    renderPeers(); updateBadge();
  }
  /* 投屏（观看）会盖住整个窗口：开始时让位，结束后如果之前在聊天，回到聊天 */
  const origShowViewer = window.showViewer;
  window.showViewer = function (on) {
    origShowViewer(on);
    if (on) { el.hidden = true; if (S.open) hub.viewing = null; }
    else if (S.open) { $('#home').hidden = true; el.hidden = false; hub.viewing = S.cur; if (S.cur) hub.markRead(S.cur); render(true); }
  };
  /* 聊天窗口里也要看得到「连接中 / 正忙 / 失败」之类的状态提示（原来的状态栏在首页，聊天时看不到） */
  const origSetStatus = window.setStatus;
  window.setStatus = function (msg, err) {
    origSetStatus(msg, err);
    if (!S.open) return;
    const n = $('#chatNote'); n.textContent = msg; n.className = err ? 'err' : ''; n.hidden = !msg;
    clearTimeout(S.noteT); S.noteT = setTimeout(() => { n.hidden = true; }, 7000);
  };

  /* ───────── 渲染 ───────── */
  function refreshHeader() {
    if (!S.open) return;
    const p = S.cur ? peerOf(S.cur) : null;
    $('#chatTitle').textContent = p ? p.name : '选择一台设备开始聊天';
    const hav = $('#chatAv'); hav.hidden = !p; if (p) { const sg = p.id + '|' + peerAvatarHash(p.id) + '|' + p.name; if (hav.dataset.sg !== sg) { hav.dataset.sg = sg; fillAvatarEl(hav, p.id, p.name, true); } }
    { const bb = $('#chatBio'), t = p ? peerBio(p.id) : ''; bb.hidden = !t; if (bb.textContent !== t) bb.textContent = t; }      // 对方的主页介绍：聊天页顶部醒目横幅
    const sub = $('#chatSub');
    if (!p) { sub.textContent = ''; sub.className = ''; }
    else if (hub.isConnected(p.id)) { sub.textContent = '🔒 端到端加密 · 已连接'; sub.className = 'up'; }
    else if (p.online) { sub.textContent = '🔒 端到端加密 · 对方在线，正在建立加密连接…'; sub.className = ''; }
    else { sub.textContent = '对方当前不在线（发出的消息在对方上线后无法补发，30 秒后会标记失败，可点击重试）'; sub.className = ''; }
    const pr = p ? hub.pendingRecalls(p.id) : 0;
    if (pr) sub.textContent += ' · 有 ' + pr + ' 条撤回等对方上线后生效';
    for (const id of ['#chatFile', '#chatClip', '#chatScreen', '#chatMore', '#chatSend', '#chatEmoji', '#chatStk']) $(id).disabled = !p;
    input.disabled = !p;
  }
  function renderList() {
    const list = pairedDevices().map(p => {
      const a = hub.messages(p.id), last = a.length ? a[a.length - 1] : null;
      return { p, last, ts: last ? last.ts : 0 };
    }).sort((a, b) => (b.p.online - a.p.online) || (b.ts - a.ts) || a.p.name.localeCompare(b.p.name));
    const sig = JSON.stringify(list.map(x => [x.p.id, x.p.name, x.p.online, hub.unread(x.p.id), x.last && x.last.id, x.last && x.last.st, x.p.id === S.cur, peerAvatarHash(x.p.id), peerBio(x.p.id)]));
    if (sig === S.lastSig) return; S.lastSig = sig;
    listEl.innerHTML = '';
    if (!list.length) { const d = document.createElement('div'); d.className = 'empty'; d.style.padding = '14px'; d.textContent = '还没有配对的设备。先在首页配对（手机扫码 / 电脑匹配码）。'; listEl.appendChild(d); return; }
    for (const { p, last } of list) {
      const d = document.createElement('div'); d.className = 'ci' + (p.id === S.cur ? ' on' : '');
      d.innerHTML = '<span class="pav"></span><span class="dot"></span><div class="nm"><b></b><span></span></div>';
      fillAvatarEl(d.querySelector('.pav'), p.id, p.name, true);      // 聊天列表头像也能点开：无损大图，滚轮 / 双指缩放
      d.querySelector('.dot').classList.toggle('up', p.online);
      d.querySelector('b').textContent = p.name;
      d.querySelector('.nm span').textContent = last ? (last.from === 'me' ? '我：' : '') + preview(last) : (p.online ? '在线' : '离线');
      const n = hub.unread(p.id);
      if (n) { const b = document.createElement('span'); b.className = 'badge'; b.textContent = n > 99 ? '99+' : n; b.style.cssText = 'margin:0;font-size:11px;color:#fff'; d.appendChild(b); }
      d.onclick = () => { if (S.cur === p.id) return; S.cur = p.id; hub.viewing = p.id; hub.markRead(p.id); hub.ensure(p.id); S.rows.clear(); msgsEl.innerHTML = ''; render(true); input.focus(); };
      listEl.appendChild(d);
    }
  }
  function stickerEl(m) {
    const d = document.createElement('div'); d.className = 'stk';
    const bg = Array.isArray(m.bg) && m.bg.length === 2 ? m.bg : ['#fff3c4', '#ffd37a'];
    d.style.background = 'linear-gradient(160deg,' + bg[0] + ',' + bg[1] + ')';
    const e = document.createElement('div'); e.className = 'em'; e.textContent = m.e;
    const c = document.createElement('div'); c.className = 'cap'; c.textContent = m.c || '';
    d.appendChild(e); d.appendChild(c); return d;
  }
  /* 复制一条文本消息：优先 Clipboard API，失败时用临时 textarea + execCommand 兜底；成功后按钮短暂显示“已复制” */
  async function copyMsgText(t, btn) {
    let ok = false;
    try { await navigator.clipboard.writeText(t); ok = true; } catch (e) { /* 走兜底 */ }
    if (!ok) {
      try { const ta = document.createElement('textarea'); ta.value = t; ta.style.cssText = 'position:fixed;opacity:0'; document.body.appendChild(ta); ta.select(); ok = document.execCommand('copy'); ta.remove(); } catch (e) { ok = false; }
    }
    if (!ok) return;
    btn.classList.add('done');
    btn.innerHTML = CHECK + '<span>已复制</span>'; toast('已复制');
    setTimeout(() => { btn.classList.remove('done'); btn.innerHTML = COPY + '<span>复制</span>'; }, 1200);
  }
  function msgRow(m) {
    const box = document.createElement('div'); box.className = 'cm ' + (m.from === 'me' ? 'me' : 'peer');
    let cp = null;      // 复制按钮：独立小药丸，挂在气泡下面，不塞进气泡里
    const body = m.k === 's' ? stickerEl(m) : (() => { const b = document.createElement('div'); b.className = 'bub'; b.textContent = m.x; cp = document.createElement('button'); cp.type = 'button'; cp.className = 'cp'; cp.innerHTML = COPY + '<span>复制</span>'; cp.title = '复制这条消息'; cp.onclick = () => copyMsgText(m.x, cp); return b; })();
    box.appendChild(body);
    if (cp) box.appendChild(cp);
    const line = document.createElement('div'); line.className = 'st'; box.appendChild(line);
    const t = document.createElement('span'); line.appendChild(t);                                  // 时间 HH:mm
    const st = document.createElement('span'); st.className = 'sx'; line.appendChild(st);           // 「 · 发送中…」/「 · ❗ 未送达，点此重试」
    const tk = document.createElement('span'); tk.className = 'tk'; tk.innerHTML = CHECK2; tk.hidden = true; line.appendChild(tk);     // 已送达的双勾
    let rc = null;
    if (m.from === 'me') {                                    // 撤回：只有自己发的消息有，没有时间限制，两边一起删
      rc = document.createElement('span'); rc.className = 'rc'; rc.textContent = '撤回'; rc.title = '从你和对方的聊天记录里一起删除这条消息';
      rc.onclick = () => recallMsg(m.id);
      line.appendChild(rc);
    }
    return { box, t, st, tk, line, rc, kind: 'm' };
  }
  /* 文件类型徽章 · 方向 B 纯色符号型（用户 2026-12-09 选定；与手机端同一张表，颜色/符号/文字逐项一致）：
   * 44×44 品牌色圆角底 + 右上深色折角 + 白色符号 + 底部小标签；办公类用大号字母本身作符号。
   * 配色取各格式通行识别色（参考 GitHub 开源项目 file-icon-vectors 的 vivid 系列）。 */
  function fileTypeOf(name) {
    const dot = String(name).lastIndexOf('.');
    const ext = dot > 0 ? String(name).slice(dot + 1).toLowerCase() : '';
    const L = ext.toUpperCase().slice(0, 4);
    switch (ext) {
      case 'pdf': return ['#E2574C', 'text', 'PDF', true];
      case 'doc': case 'docx': case 'rtf': case 'odt': return ['#2B579A', 'text', 'DOC', true];
      case 'xls': case 'xlsx': case 'csv': case 'ods': return ['#217346', 'text', 'XLS', true];
      case 'ppt': case 'pptx': case 'odp': return ['#D24726', 'text', 'PPT', true];
      case 'txt': case 'md': case 'log': return ['#8A919C', 'text', 'TXT', true];
      case 'html': case 'htm': return ['#E34F26', 'code', 'HTML', false];
      case 'epub': return ['#6D4C41', 'text', 'EPUB', true];
      case 'mobi': return ['#6D4C41', 'text', 'MOBI', true];
      case 'jpg': case 'jpeg': case 'png': case 'gif': case 'webp': case 'bmp': case 'heic': return ['#4E9AF1', 'mount', L, false];
      case 'svg': return ['#4E9AF1', 'text', 'SVG', true];
      case 'mp4': case 'mkv': case 'mov': case 'avi': case 'webm': case 'flv': return ['#E85D68', 'play', L, false];
      case 'mp3': case 'flac': case 'wav': case 'm4a': case 'ogg': case 'aac': case 'opus': return ['#8067C4', 'note', L, false];
      case 'zip': case 'rar': case '7z': case 'tar': case 'gz': case 'bz2': case 'xz': return ['#F0B429', 'zipper', 'ZIP', false];
      case 'apk': return ['#57B25E', 'text', 'APK', true];
      case 'exe': return ['#4A6FA5', 'win', 'EXE', false];
      case 'msi': return ['#4A6FA5', 'win', 'MSI', false];
      case 'iso': case 'dmg': return ['#7A8CA3', 'disc', L, false];
      case 'js': case 'ts': case 'py': case 'java': case 'c': case 'cpp': case 'h': case 'json': case 'css': case 'sh': case 'go': case 'rs': case 'xml': case 'php': return ['#3A3F4A', 'braces', L, false];
      case 'ttf': case 'otf': case 'woff': case 'woff2': return ['#5F6368', 'text', 'Aa', true];
      case 'psd': return ['#3D7BD6', 'text', 'PS', true];
      case 'ai': return ['#ED8B00', 'text', 'Ai', true];
      case 'db': case 'sqlite': case 'sql': case 'mdb': return ['#54808F', 'db', L, false];
      case 'torrent': return ['#5B8C5A', 'magnet', 'BT', false];
      default: return ['#B0B7BF', 'doc', ext ? L : 'FILE', false];
    }
  }
  function darken(hex, f) {
    const n = parseInt(hex.slice(1), 16);
    return 'rgb(' + Math.round(((n >> 16) & 255) * f) + ',' + Math.round(((n >> 8) & 255) * f) + ',' + Math.round((n & 255) * f) + ')';
  }
  function glyphSvg(kind) {
    switch (kind) {
      case 'play': return '<polygon points="17.5,12.5 17.5,27.5 29,20" fill="#fff"/>';
      case 'note': return '<g fill="#fff"><ellipse cx="16.5" cy="27" rx="4.6" ry="3.4"/><rect x="20.2" y="11" width="2.2" height="16.5"/><polygon points="22.4,11 29.5,14.2 29.5,19.2 22.4,16"/></g>';
      case 'code': return '<text x="22" y="25.5" font-size="12.5" font-weight="700" fill="#fff" text-anchor="middle">&lt;/&gt;</text>';
      case 'braces': return '<text x="22" y="26" font-size="14" font-weight="700" fill="#fff" text-anchor="middle">{ }</text>';
      case 'win': return '<g fill="#fff"><rect x="13" y="10.5" width="8" height="8"/><rect x="23" y="10.5" width="8" height="8"/><rect x="13" y="20.5" width="8" height="8"/><rect x="23" y="20.5" width="8" height="8"/></g>';
      case 'disc': return '<g fill="none" stroke="#fff" stroke-width="2.4"><circle cx="22" cy="19.5" r="8.5"/></g><circle cx="22" cy="19.5" r="2.6" fill="#fff"/>';
      case 'db': return '<g fill="none" stroke="#fff" stroke-width="2.2"><ellipse cx="22" cy="12" rx="8.5" ry="3.2"/><path d="M13.5 12 v13 a8.5 3.2 0 0 0 17 0 V12"/><path d="M13.5 18.5 a8.5 3.2 0 0 0 17 0"/></g>';
      case 'zipper': { let r = ''; for (let i = 0; i < 5; i++) { const cx = i % 2 ? 20 : 24; r += '<rect x="' + (cx - 3) + '" y="' + (9.5 + i * 3.8) + '" width="6" height="2.1" fill="#fff"/>'; } return r; }
      case 'mount': return '<g fill="#fff"><circle cx="16.5" cy="13.5" r="2.6"/><polygon points="11,28 19.5,16.5 23.5,21.5 26.5,14.5 33,28"/></g>';
      case 'magnet': return '<path d="M16 10.5 V20 a6 6 0 0 0 12 0 V10.5" fill="none" stroke="#fff" stroke-width="4.6"/><rect x="13.7" y="8" width="4.6" height="5" fill="#fff"/><rect x="25.7" y="8" width="4.6" height="5" fill="#fff"/>';
      case 'doc': return '<g fill="none" stroke="#fff" stroke-width="2"><rect x="15" y="8.5" width="14" height="21" rx="2"/><line x1="18.5" y1="15.5" x2="25.5" y2="15.5"/><line x1="18.5" y1="19.5" x2="25.5" y2="19.5"/><line x1="18.5" y1="23.5" x2="23" y2="23.5"/></g>';
      default: return '';
    }
  }
  function badgeSvg(name) {
    const t = fileTypeOf(name), color = t[0], kind = t[1], label = t[2], big = t[3];
    let inner = '<rect width="44" height="44" fill="' + color + '"/><polygon points="33,0 44,11 33,11" fill="' + darken(color, 0.78) + '"/>';
    if (big) {
      const fs = label.length <= 2 ? 15 : label.length === 3 ? 13 : 10.5;
      inner += '<text x="22" y="' + (22 + fs * 0.36) + '" font-size="' + fs + '" font-weight="700" fill="#fff" text-anchor="middle">' + label + '</text>';
    } else {
      inner += glyphSvg(kind);
      inner += '<text x="22" y="40" font-size="8" font-weight="700" fill="#fff" text-anchor="middle">' + label + '</text>';
    }
    return '<svg viewBox="0 0 44 44" width="44" height="44">' + inner + '</svg>';
  }
  function fileRow() {
    const box = document.createElement('div'); box.className = 'cf';
    box.innerHTML = '<div class="ft"><span class="cfb"></span><b></b><span class="cfd"></span></div><progress max="1000" value="0"></progress><div class="fs"><span class="fi"></span><span class="fb"></span></div>';
    return { box, badge: box.querySelector('.cfb'), n: box.querySelector('b'), d: box.querySelector('.cfd'), p: box.querySelector('progress'), i: box.querySelector('.fi'), b: box.querySelector('.fb'), btn: '', pv: null, pvKey: '', badgeKey: '', kind: 'f' };
  }
  function updateMsg(r, m) {
    r.t.textContent = hm(m.ts);
    if (m.from === 'me') {
      r.st.textContent = m.st === 'failed' ? ' · ❗ 未送达，点此重试' : m.st === 'sent' ? '' : ' · 发送中…';
      r.tk.hidden = m.st !== 'sent';
      r.line.className = 'st' + (m.st === 'failed' ? ' bad' : '');
      r.st.onclick = m.st === 'failed' ? () => hub.retry(S.cur, m.id) : null;
    } else { r.st.textContent = ''; r.tk.hidden = true; r.line.className = 'st'; }
  }
  function openMedia(x, k, src) {
    MP.open({ path: src, name: x.name, size: x.size, kind: k, onRecall: x.dir === 'send' && x.state === 'done' ? () => recallFile(x) : null });
  }
  function updateFile(r, x) {
    const active = FX.ACTIVE.has(x.state);
    const k = MP.kind(x.name), src = FX.localPath(x);
    // 图片 / 视频：对方发来的要等校验通过（done）才有可预览的文件；我发的从一开始就能看到原文件
    const media = !!k && !!src && (x.state === 'done' || x.dir === 'send');
    r.box.className = 'cf ' + (x.dir === 'send' ? 'me' : 'peer') + (media ? ' media' : '');
    if (media) {
      const key = src + '|' + k;
      if (r.pvKey !== key) {
        if (r.pv) r.pv.el.remove();
        r.pv = MP.thumb(src, k, () => openMedia(x, k, src)); r.pvKey = key;
        r.box.insertBefore(r.pv.el, r.box.querySelector('.fs'));
      }
      r.pv.setOverlay(x.state === 'done' ? '' : FX.stateText(x));       // 发送中 / 等对方确认 / 失败：盖一层状态，缩略图依然能看
    } else if (r.pv) { r.pv.el.remove(); r.pv = null; r.pvKey = ''; }
    const bk = badgeSvg(x.name);
    if (r.badgeKey !== bk) { r.badgeKey = bk; r.badge.innerHTML = bk; }
    r.n.textContent = x.name;
    r.d.textContent = '';
    r.p.value = x.size ? Math.min(1000, Math.round(x.done / x.size * 1000)) : (x.state === 'done' ? 1000 : 0);
    r.p.className = x.state;
    r.i.textContent = hm(x.t0) + ' · ' + FX.stateText(x);
    r.i.style.color = x.state === 'failed' ? 'var(--warn)' : x.state === 'done' ? 'var(--ok)' : 'var(--muted)';
    const wants = active ? ['cancel'] : x.state === 'done' ? (x.dir === 'send' ? ['recall'] : (x.saved ? ['show'] : [])) : ['remove'];
    const key = wants.join(',');
    if (r.btn !== key) {
      r.btn = key; r.b.innerHTML = '';
      const defs = {
        cancel: ['取消', () => FX.cancelX(x)],
        show: ['在文件夹中显示', () => ipcRenderer.send('show-item', x.saved)],
        recall: ['撤回', () => recallFile(x)],
        remove: ['删除', () => FX.removeLocal(x)]
      };
      for (const w of wants) { const b = document.createElement('button'); b.textContent = defs[w][0]; b.onclick = defs[w][1]; r.b.appendChild(b); }
    }
  }
  /* 撤回自己发出的文件：本机立刻删掉；对方（新版本的安卓 / 电脑版）会把已保存的文件一并删除，对方不在线就等它上线 */
  async function recallFile(x) {
    const p = peerOf(x.peerId), who = p ? '「' + p.name + '」' : '对方';
    const r = await ask('撤回这个文件？', '撤回后，这个文件会从你和' + who + '的聊天里一起消失，没有时间限制。\n\n' +
      '对方使用新版本的瞬流Pro（安卓版 / 电脑版）时，已经保存到对方设备里的文件也会被一并删除（对方现在不在线，会在上线后自动执行）；对方使用不认识文件撤回的旧版本时，只会撤掉聊天记录，已保存的文件不会被删除。已经被对方转发、另存或截图的内容无法收回。' +
      (FX.ACTIVE.has(x.state) ? '\n\n这个文件还在传输中，撤回会中止本批其余尚未完成的文件。' : ''), { buttons: ['撤回', '取消'] });
    if (r.i === 0) { FX.recallSent(x); render(); }
  }
  async function recallMsg(msgId) {
    const id = S.cur; if (!id) return;
    const p = peerOf(id), who = p ? '「' + p.name + '」' : '对方';
    const r = await ask('撤回这条消息？', '撤回后，这条消息会从你和' + who + '的聊天记录里一起删除，没有时间限制，对方看不到任何痕迹。\n\n（如果对方现在不在线，会在对方上线后自动撤回。已经被对方复制、截图的内容无法收回。）', { buttons: ['撤回', '取消'] });
    if (r.i === 0) { hub.recall(id, msgId); render(); }
  }
  /* 贴底：用户停在底部附近（或刚发了消息）时，新消息、图片 / 视频缩略图加载撑高后都继续滚到最新；用户主动往上翻时不打断 */
  let stick = true;
  const toEnd = () => { msgsEl.scrollTop = msgsEl.scrollHeight; };
  msgsEl.addEventListener('scroll', () => { stick = msgsEl.scrollHeight - msgsEl.scrollTop - msgsEl.clientHeight < 80; }, { passive: true });
  const follow = () => { if (stick) requestAnimationFrame(toEnd); };
  for (const ev of ['load', 'loadedmetadata', 'error']) msgsEl.addEventListener(ev, follow, true);      // 媒体事件不冒泡，用捕获阶段接
  function renderMsgs(force) {
    const id = S.cur;
    if (!id) { msgsEl.innerHTML = ''; S.rows.clear(); return; }
    const items = [];
    for (const m of hub.messages(id)) items.push({ key: 'm' + m.id, ts: m.ts, m });
    for (const x of FX.xfers || []) if (x.peerId === id) items.push({ key: 'x' + x.seq, ts: x.t0, x, seq: x.seq });
    items.sort((a, b) => (a.ts - b.ts) || ((b.seq | 0) - (a.seq | 0)));
    const near = msgsEl.scrollHeight - msgsEl.scrollTop - msgsEl.clientHeight < 80;
    // 最新一条是「我刚发的」（文字 / 表情包 / 文件）→ 一定滚到底；对方发来的新消息只在本来就停在底部附近时才跟着滚
    const last = items[items.length - 1];
    const ownNew = !!last && (last.m ? last.m.from === 'me' : last.x.dir === 'send') && last.ts > S.lastTs;
    S.lastTs = last ? last.ts : 0;
    const keep = new Set();
    for (const it of items) {
      keep.add(it.key);
      let r = S.rows.get(it.key);
      if (!r) { r = it.m ? msgRow(it.m) : fileRow(); S.rows.set(it.key, r); }
      if (it.m) updateMsg(r, it.m); else updateFile(r, it.x);
    }
    let i = 0;
    const empty = document.getElementById('chatEmpty');
    if (items.length && empty) empty.remove();
    /* 日期标签：每天第一条前面插一个（今天 / 昨天 / M月d日），和安卓一样；标签也按 key 复用，不用每次重画 */
    const seq = []; let lastDay = null;
    for (const it of items) {
      const dk = dayKey(it.ts);
      if (dk !== lastDay) {
        lastDay = dk; const ck = 'd' + dk; keep.add(ck);
        let c = S.rows.get(ck);
        if (!c) { const d = document.createElement('div'); d.className = 'dchip'; c = { box: d, kind: 'd' }; S.rows.set(ck, c); }
        c.box.textContent = dayLabel(it.ts); seq.push(c.box);
      }
      seq.push(S.rows.get(it.key).box);
    }
    for (const [k, r] of [...S.rows]) if (!keep.has(k)) { r.box.remove(); S.rows.delete(k); }
    for (const b of seq) { if (msgsEl.children[i] !== b) msgsEl.insertBefore(b, msgsEl.children[i] || null); i++; }
    if (!items.length && !empty) {
      const d = document.createElement('div'); d.id = 'chatEmpty';
      d.innerHTML = '🔒 消息端到端加密，只在你们两台设备之间传递。<br>打个招呼，或者发个表情包吧～<br><span style="color:var(--cc-meta);font-size:12px">也可以把文件直接拖进这个窗口</span>';
      msgsEl.appendChild(d);
    }
    if (force || ownNew || near) { stick = true; toEnd(); requestAnimationFrame(toEnd); }
  }
  function render(force) {
    if (call.state.phase !== 'idle') paintCall();     // 头像刚同步完时，响铃 / 呼叫中的通话页也要跟着换
    if (!S.open) { updateBadge(); return; }
    if (S.cur && hub.viewing === S.cur && hub.unread(S.cur)) hub.markRead(S.cur);
    renderList(); refreshHeader(); renderMsgs(force); updateBadge();
  }
  FX.onChange = () => { if (S.open) schedule(); };

  /* ───────── 输入 / 表情面板 ───────── */
  function send() {
    const t = input.value;
    if (!S.cur || !t.trim()) return;
    const n = [...t].length;
    if (n > CC.MAX_TEXT) {                                    // 超长不再悄悄截断：明确提示，内容留在输入框里
      toast('这条消息有 ' + n + ' 字，超过单条上限 ' + CC.MAX_TEXT + ' 字。为避免内容被截断，没有发送，请拆成几条再发（内容还在输入框里）'); return;
    }
    hub.sendText(S.cur, t); input.value = ''; autoGrow(); render(true); input.focus();
  }
  function autoGrow() { input.style.height = 'auto'; input.style.height = Math.min(120, input.scrollHeight) + 'px'; }
  input.addEventListener('input', autoGrow);
  input.addEventListener('keydown', e => { if (e.key === 'Enter' && !e.shiftKey && !e.isComposing && e.keyCode !== 229) { e.preventDefault(); send(); } });
  $('#chatSend').onclick = send;

  function insertAtCursor(s) {
    const a = input.selectionStart, b = input.selectionEnd, v = input.value;
    input.value = v.slice(0, a) + s + v.slice(b); input.selectionStart = input.selectionEnd = a + s.length; autoGrow(); input.focus();
  }
  function buildPanel() {
    const tabs = $('#chatTabs'), grid = $('#chatGrid'); tabs.innerHTML = '';
    const defs = DATA.EMOJI_GROUPS.map((g, i) => ({ id: 'e' + i, name: g.name })).concat([{ id: 's', name: '🖼️ 表情包' }]);
    for (const d of defs) {
      const b = document.createElement('button'); b.textContent = d.name; b.className = S.tab === d.id ? 'on' : '';
      b.onclick = () => { S.tab = d.id; buildPanel(); };
      tabs.appendChild(b);
    }
    grid.innerHTML = '';
    if (S.tab === 's') {
      grid.className = 'stk';
      for (const st of DATA.STICKERS) {
        const b = document.createElement('button'); b.className = 's'; b.title = st.c;
        b.style.background = 'linear-gradient(160deg,' + st.bg[0] + ',' + st.bg[1] + ')';
        b.innerHTML = '<div class="em"></div><div class="cap"></div>';
        b.querySelector('.em').textContent = st.e; b.querySelector('.cap').textContent = st.c;
        b.onclick = () => { if (S.cur) { hub.sendSticker(S.cur, st); panel.hidden = true; render(true); input.focus(); } };
        grid.appendChild(b);
      }
    } else {
      grid.className = 'emo';
      const g = DATA.EMOJI_GROUPS[Number(S.tab.slice(1))] || DATA.EMOJI_GROUPS[0];
      for (const e of g.list) { const b = document.createElement('button'); b.className = 'e'; b.textContent = e; b.onclick = () => insertAtCursor(e); grid.appendChild(b); }
    }
  }
  function togglePanel(tab) {
    const same = !panel.hidden && ((tab === 's') === (S.tab === 's'));
    if (same) { panel.hidden = true; if (stick) requestAnimationFrame(toEnd); return; }
    if (tab === 's') S.tab = 's'; else if (S.tab === 's') S.tab = 'e0';
    buildPanel(); panel.hidden = false;
    if (stick) requestAnimationFrame(toEnd);
  }
  $('#chatEmoji').onclick = () => togglePanel('e');
  $('#chatStk').onclick = () => togglePanel('s');
  document.addEventListener('mousedown', e => {
    if (panel.hidden) return;
    const t = e.target;
    if (!panel.contains(t) && !(t.closest && t.closest('#chatEmoji, #chatStk'))) { panel.hidden = true; if (stick) requestAnimationFrame(toEnd); }
  });

  /* ───────── 联通：文件 / 屏幕共享 / 更多 ───────── */
  const pickFile = () => { const p = S.cur && peerOf(S.cur); if (p) FX.pickAndSend(p); };
  $('#chatFile').onclick = pickFile; $('#chatClip').onclick = pickFile;      // 顶栏文件键 + 输入栏回形针（和安卓一样两处都有）
  /* 聊天窗全屏：走统一 FS 管理（renderer.js）→ 主进程 setFullScreen 真全屏；归属独立，状态只同步聊天自己的按钮。
   * 之前用渲染进程 requestFullscreen()，在 Electron 里常被拒还静默失败（.catch(() => {}) 全吞了），点了一点反应没有。 */
  const FULL_IN = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 9 V5 Q4 4 5 4 H9 M15 4 H19 Q20 4 20 5 V9 M20 15 V19 Q20 20 19 20 H15 M9 20 H5 Q4 20 4 19 V15"/></svg>';
  const FULL_OUT = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M9 4 V8 Q9 9 8 9 H4 M20 9 H16 Q15 9 15 8 V4 M15 20 V16 Q15 15 16 15 H20 M4 15 H8 Q9 15 9 16 V20"/></svg>';
  const chatFullBtn = $('#chatFull');
  let chatFullOn = false;
  function syncChatFull(on) {
    chatFullOn = !!on;
    if (!chatFullBtn) return;
    chatFullBtn.innerHTML = chatFullOn ? FULL_OUT : FULL_IN;
    chatFullBtn.title = chatFullOn ? '退出全屏' : '全屏';
    chatFullBtn.setAttribute('aria-label', chatFullOn ? '退出全屏' : '全屏');
    chatFullBtn.classList.toggle('on', chatFullOn);
  }
  function toggleChatFull() { FS.toggle('chat'); }
  if (chatFullBtn) {
    chatFullBtn.onclick = toggleChatFull;
    FS.subscribe('chat', on => syncChatFull(on));
    document.addEventListener('keydown', e => { if (e.key === 'Escape' && chatFullOn && panel.hidden) toggleChatFull(); });   // Esc 退出全屏（表情面板开着时 Esc 先关面板）
    syncChatFull(false);
  }
  /* 屏幕共享 / 语音通话 / 视频通话 合成一个入口：点开后用文字讲清楚三种功能再选 */
  /* ───────── 五子棋对战 ─────────
     邀请 / 同意走加密聊天连接（hub.sendGame），状态机在 gomoku.js；同意后主进程开一个独立的棋盘窗口（gomoku.html），
     落子 / 悔棋 / 聊天等对局消息：棋盘窗口 → 主进程 → 这里 → 对方，反方向同理。 */
  const GM = require('./gomoku');
  let gmLast = 'idle', gmAsking = false;
  const game = GM.createGame({
    hub, myId,
    peerName: id => { const p = peerOf(id); return p ? p.name : '对方'; },
    open: info => ipcRenderer.send('game-open', info),
    close: () => ipcRenderer.send('game-close'),
    deliver: d => ipcRenderer.send('game-in', d),
    onState: st => onGameState(st)
  });
  hub.game = { onSignal: (id, m) => game.onSignal(id, m) };
  ipcRenderer.on('game-out', (e, d) => game.fromWindow(CC.sanitizeGameData(d)));      // 棋盘窗口发出的消息也过一遍白名单清洗（与安卓端 Gomoku.fromWindow 一致；不合法的丢弃）
  ipcRenderer.on('game-closed', () => game.windowClosed());
  setInterval(() => game.tick(), 1000);
  function gameName() { const p = game.state.peerId && peerOf(game.state.peerId); return p ? p.name : '对方'; }
  async function onGameState(st) {
    const ph = st.phase;
    if (ph === 'invited' && gmLast !== 'invited') {                           // 对方邀请我
      gmLast = ph;
      const nm = gameName(), gid = st.gid;
      try { ipcRenderer.send('flash'); } catch {}
      if (!document.hasFocus()) { try { const n = new Notification(nm, { body: '邀请你来一局「智斗五子棋·文房雅趣」', silent: false }); n.onclick = () => { ipcRenderer.send('focus'); }; } catch {} }
      gmAsking = true;
      const r = await ask('智斗五子棋·文房雅趣', '「' + nm + '」邀请你来一局「智斗五子棋·文房雅趣」。\n\n同意后会各自弹出独立的棋盘窗口，黑白方已随机分好。', { buttons: ['接受', '拒绝'] });
      gmAsking = false;
      if (game.state.phase === 'invited' && game.state.gid === gid) { if (r.i === 0) game.accept(); else game.decline(); }
      return;
    }
    if (ph !== 'invited' && gmAsking) { if (typeof dismissAsk === 'function') dismissAsk(); else $('#modal').hidden = true; gmAsking = false; }   // 对方撤回了邀请：收起询问框并结算挂起的 ask（直接 hidden 会让它永远不 resolve）
    if (ph === 'inviting' && gmLast !== 'inviting') toast('🎮 已向「' + gameName() + '」发出「智斗五子棋·文房雅趣」邀请，等待对方同意…');
    if (ph === 'playing' && gmLast !== 'playing') toast('🎮 对局开始，棋盘已在新窗口打开');
    if ((ph === 'idle' || ph === 'ended') && gmLast !== ph && st.reason) toast('🎮 ' + st.reason);
    gmLast = ph;
  }
  const startGomoku = async () => {
    const p = S.cur && peerOf(S.cur); if (!p) return;
    const ph = game.state.phase;
    if (ph === 'playing') { ipcRenderer.send('game-focus'); return; }
    if (ph === 'inviting') {
      const r = await ask('智斗五子棋·文房雅趣', '已经向「' + gameName() + '」发出邀请，正在等待对方回应。', { buttons: ['继续等待', '取消邀请'] });
      if (r.i === 1) game.cancelInvite();
      return;
    }
    if (ph !== 'idle' && ph !== 'ended') { toast('已经有一个「智斗五子棋·文房雅趣」邀请 / 对局了'); return; }
    if (ph === 'ended') game.windowClosed();
    if (!p.online) { toast('对方当前不在线，无法邀请'); return; }
    hub.ensure(p.id); game.invite(p.id);
  };
  $('#chatScreen').onclick = async () => {
    const p = S.cur && peerOf(S.cur); if (!p) return;
    const r = await ask('选择一种连接方式', '点一行即可开始：', {
      choices: [
        { icon: '🖥', name: '屏幕共享', desc: '看对方的屏幕，或把我的屏幕投给对方；可以申请远程控制鼠标键盘。' },
        { icon: '🎮', name: '智斗五子棋·文房雅趣', desc: '向对方发起对战邀请，对方同意后各自弹出独立的棋盘窗口，黑白随机，落子 / 悔棋 / 聊天实时同步。' },
        { icon: '📞', name: '语音通话', desc: '无损音质（原始 PCM），不压缩，支持扬声器外放（已开启回声消除）。' },
        { icon: '📹', name: '视频通话', desc: '音频同样无损，画面有四档画质可选，可开关摄像头。' }
      ],
      buttons: ['取消']
    });
    if (r.i === 0) peerAction(p);
    else if (r.i === 1) startGomoku();
    else if (r.i === 2) startVoice();
    else if (r.i === 3) startVideo();
  };
  $('#chatMore').onclick = async () => {
    const p = S.cur && peerOf(S.cur); if (!p) return;
    const r = await ask(p.name, '聊天设置', { buttons: ['查看安全码', '清空聊天记录', '关闭'] });
    if (r.i === 0) {
      const sas = hub.sas(p.id);
      await ask('安全码', sas ? '安全码：' + sas + '\n\n两台设备上显示的安全码应当完全一致。聊天内容用本次连接的临时密钥加密（P-256 密钥交换 + AES-256-GCM），并且绑定了你们配对时交换的密钥，局域网里的其他人看不到、也改不了。'
        : '还没有建立加密连接（对方可能不在线）。', { buttons: ['知道了'] });
    } else if (r.i === 1) {
      const c = await ask('清空聊天记录', '只清空本机上和「' + p.name + '」的聊天记录，对方那边不受影响。', { buttons: ['清空', '取消'] });
      if (c.i === 0) hub.clear(p.id);
    }
  };
  /* 拖文件进聊天窗口：直接发给当前聊天对象（不再弹「发给哪台设备」） */
  let dd = 0;
  el.addEventListener('dragenter', e => { dd++; el.classList.add('dropping'); });
  el.addEventListener('dragleave', () => { dd = Math.max(0, dd - 1); if (!dd) el.classList.remove('dropping'); });
  el.addEventListener('drop', e => {
    e.preventDefault(); e.stopPropagation(); dd = 0; el.classList.remove('dropping');
    const p = S.cur && peerOf(S.cur); if (!p) return;
    const { webUtils } = require('electron');
    const files = [...(e.dataTransfer ? e.dataTransfer.files : [])].map(f => { try { return webUtils.getPathForFile(f) || f.path; } catch { return f.path; } }).filter(Boolean);
    if (files.length) FX.sendTo(p, files);
  });

  $('#chatBack').onclick = closeChat;
  $('#openChat').onclick = () => openChat(null);
  window.addEventListener('focus', () => { if (S.open && S.cur) { hub.markRead(S.cur); } });
  window.addEventListener('keydown', e => { if (e.key === 'Escape' && S.open && !panel.hidden) panel.hidden = true; });
  updateBadge(); refreshHeader();
})();
