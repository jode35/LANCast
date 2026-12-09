'use strict';
const { app, BrowserWindow, session, desktopCapturer, screen, powerSaveBlocker, ipcMain, dialog, shell, globalShortcut, Menu } = require('electron');
const path = require('path');
const fs = require('fs');

/* 单实例：资源管理器「发送到 → 瞬流Pro」会带着文件路径再拉起一个进程；只保留第一个，
   后来的把文件转交给它（second-instance 事件）后退出 */
function fileArgs(argv) {
  const out = [];
  for (const a of argv.slice(1)) {
    if (!a || a.startsWith('-')) continue;
    try { if (fs.existsSync(a) && fs.statSync(a).isFile()) out.push(a); } catch {}
  }
  return out;
}
let pendingShareFiles = fileArgs(process.argv);
const gotLock = app.requestSingleInstanceLock();
if (!gotLock) { app.quit(); }
else {
  app.on('second-instance', (e, argv) => {
    const files = fileArgs(argv);
    if (win && !win.isDestroyed()) {
      if (!win.isVisible()) win.show();
      if (win.isMinimized()) win.restore();
      win.focus();
      if (files.length) win.webContents.send('share-files', files);
    } else if (files.length) pendingShareFiles = files;
  });
}

// 窗口被最小化/遮挡时也不要降低定时器与渲染优先级（投屏时很重要）
app.commandLine.appendSwitch('disable-renderer-backgrounding');
app.commandLine.appendSwitch('disable-background-timer-throttling');
app.commandLine.appendSwitch('disable-backgrounding-occluded-windows');
// 被别的窗口盖住 / 最小化时，Chromium 会把页面判成「不可见」并降低优先级：控制电脑时对方一最大化别的窗口、盖住瞬流窗口，投屏就可能顿住
app.commandLine.appendSwitch('disable-features', 'CalculateNativeWinOcclusion');
// 让部分被 Chromium 黑名单误伤的显卡也能走硬件编解码
app.commandLine.appendSwitch('ignore-gpu-blocklist');

let win = null;
let psb = null;
let ctlLive = false;        // 本机正被对方控制中
let quitting = false;      // 真的要退出（托盘 / 系统关机 / app.quit）
const END_KEY = 'CommandOrControl+Alt+Shift+Q';
/* 被控期间不再显示屏幕顶部的「正在被控制」提示条；终止方式保留全局热键 Ctrl+Alt+Shift+Q（以及观看方 / 本机主窗口里结束会话）。 */
function ctlBanner(on) {
  if (on) { try { globalShortcut.register(END_KEY, () => { if (win && !win.isDestroyed()) win.webContents.send('ctl-end'); }); } catch {} }
  else { try { globalShortcut.unregister(END_KEY); } catch {} }
}
let privacyWins = [], privacyKey = false;   // 隐私黑屏的黑幕窗口们 / 本功能是否注册了结束热键
const PRIVACY_HTML = 'data:text/html;charset=utf-8,' + encodeURIComponent('<!doctype html><meta charset="utf-8"><body style="margin:0;height:100vh;background:#000;display:flex;align-items:center;justify-content:center;font-family:\'Microsoft YaHei UI\',\'Segoe UI\',sans-serif"><div style="text-align:center;color:#39424d"><div style="font-size:22px;letter-spacing:2px">隐私保护中</div><div style="font-size:13px;margin-top:10px;color:#2b333c">本机屏幕已黑屏 · 远程画面不受影响 · 按 Ctrl+Alt+Shift+Q 可在本机结束</div></div></body>');
/* 隐私黑屏（用户点名，对照 UU 远程的黑屏隐私保护、RustDesk 隐私模式 1 的做法）：被投屏 / 被控制且用户开了开关时，
   每块显示器盖一张全屏黑幕；黑幕打了「采集排除」标记（setContentProtection → WDA_EXCLUDEFROMCAPTURE），
   本机采集走 Chromium 的 DXGI/WGC 管线、会自动绕开黑幕，所以控制端看到的仍是真实桌面，本机这边全黑。
   黑幕 focusable:false —— 不抢焦点，远程注入的键鼠仍然落在原来聚焦的窗口上；本机退出靠同一个结束热键。 */
function privacyScreen(on) {
  if (on) {
    if (privacyWins.length) return;
    for (const d of screen.getAllDisplays()) {
      try {
        const w = new BrowserWindow({ x: d.bounds.x, y: d.bounds.y, width: d.bounds.width, height: d.bounds.height,
          frame: false, backgroundColor: '#000000', resizable: false, movable: false, minimizable: false, maximizable: false,
          closable: false, focusable: false, skipTaskbar: true, alwaysOnTop: true, hasShadow: false,
          webPreferences: { nodeIntegration: false, contextIsolation: true } });
        w.setContentProtection(true);
        w.setIgnoreMouseEvents(true);            // 黑幕必须对鼠标透明：远程注入走 SendInput、和真实鼠标一样按「最上层窗口」投递，黑幕不让开的话点击 / 滚轮 / 拖动全被它吃掉（ui44 实测：按钮点不动）；让开后点击穿透到下面的真实桌面，键盘本来就不受影响（黑幕不抢焦点）
        w.setAlwaysOnTop(true, 'screen-saver');
        w.loadURL(PRIVACY_HTML);
        w.showInactive();
        privacyWins.push(w);
      } catch {}
    }
    try { privacyKey = !!globalShortcut.register(END_KEY, () => { if (win && !win.isDestroyed()) win.webContents.send('ctl-end'); }); } catch { privacyKey = false; }
  } else {
    for (const w of privacyWins) { try { w.destroy(); } catch {} }
    privacyWins = [];
    if (privacyKey) { try { globalShortcut.unregister(END_KEY); } catch {} privacyKey = false; }
  }
}
let gameWin = null, gameInit = null, gameReady = false, gameQ = [], gameClosing = false;   // 五子棋对战窗口
function closeGameWin(silent) {
  if (!gameWin || gameWin.isDestroyed()) { gameWin = null; return; }
  gameClosing = !!silent;
  try { gameWin.destroy(); } catch {}
  gameClosing = false; gameWin = null;
}
let psbM = null;          // 沉浸音乐播放期间阻止应用被系统挂起（屏幕可以熄灭）；与文件传输各用各的，互不覆盖
let psbX = null;          // 文件传输期间阻止系统休眠（屏幕可以熄灭）

function createWindow() {
  win = new BrowserWindow({
    width: 1120,
    height: 740,
    minWidth: 760,
    minHeight: 520,
    backgroundColor: '#e9edf1',
    title: '瞬流Pro',
    icon: path.join(__dirname, 'icon.png'),
    autoHideMenuBar: true,
    frame: false,                 // 不要系统标题栏（用户点名去掉顶部那条）：拖动区和窗口按钮由页面自己提供（win-min / win-max / win-close）
    webPreferences: {
      nodeIntegration: true,      // 渲染进程直接使用 net / dgram / crypto（只加载本地页面）
      contextIsolation: false,
      backgroundThrottling: false
    }
  });
  win.on('focus', () => { try { win.flashFrame(false); } catch {} });
  win.on('closed', () => privacyScreen(false));
  /* 被控制期间，对方在电脑画面里点瞬流窗口右上角的「×」不应该把整个程序关掉（关掉 = 连接断开 = 对方失去控制）：改成最小化。
   * 想真正退出：先结束会话（本机主窗口「结束当前会话」，或全局热键 Ctrl+Alt+Shift+Q），再关窗口。 */
  win.on('close', e => { if (ctlLive && !quitting) { e.preventDefault(); try { win.minimize(); } catch {} } });
  win.on('session-end', () => { quitting = true; });
  win.on('enter-full-screen', () => { try { if (!win.isDestroyed()) win.webContents.send('fs-state', { ok: true, on: true }); } catch {} });   // 系统触发的全屏也要同步回页面
  win.on('leave-full-screen', () => { try { if (!win.isDestroyed()) win.webContents.send('fs-state', { ok: true, on: false }); } catch {} });
  win.loadFile('index.html');
}

app.whenReady().then(() => {
  Menu.setApplicationMenu(null);     // 去掉默认菜单：否则控制对方时 Ctrl+R 之类的按键会被本机菜单抢走
  /* 在资源管理器右键「发送到」里注册「瞬流Pro」：选中文件 → 发送到 → 瞬流Pro → 选设备发送 */
  if (app.isPackaged) {
    try {
      const sendToDir = path.join(app.getPath('appData'), 'Microsoft', 'Windows', 'SendTo');
      fs.mkdirSync(sendToDir, { recursive: true });
      shell.writeShortcutLink(path.join(sendToDir, '瞬流Pro.lnk'), 'create', { target: process.execPath, description: '用瞬流Pro发送文件' });
    } catch {}
  }
  // getDisplayMedia 不弹选择框：直接抓主屏 + 系统音频回环（WASAPI loopback，无损 PCM）
  session.defaultSession.setDisplayMediaRequestHandler(async (req, cb) => {
    try {
      const srcs = await desktopCapturer.getSources({ types: ['screen'] });
      const pid = String(screen.getPrimaryDisplay().id);
      const src = srcs.find(s => s.display_id === pid) || srcs[0];
      cb({ video: src, audio: 'loopback' });
    } catch (e) {
      cb({});
    }
  }, { useSystemPicker: false });
  // 工具栏二维码扫码要调摄像头：只放行主窗口的 media（摄像头/麦克风）请求，其他权限一律拒绝
  session.defaultSession.setPermissionRequestHandler((webContents, permission, callback) => {
    callback(permission === 'media' && win != null && webContents === win.webContents);
  });

  ipcMain.on('keep-awake', (e, on) => {
    if (on && psb === null) psb = powerSaveBlocker.start('prevent-display-sleep');
    if (!on && psb !== null) { powerSaveBlocker.stop(psb); psb = null; }
  });

  // ── 文件互传需要的系统对话框 / 路径 / 防休眠 ──
  ipcMain.on('keep-awake-xfer', (e, on) => {
    if (on && psbX === null) psbX = powerSaveBlocker.start('prevent-app-suspension');
    if (!on && psbX !== null) { powerSaveBlocker.stop(psbX); psbX = null; }
  });
  // 沉浸音乐：播放期间 ① 阻止应用被系统挂起 ② 接管键盘媒体键（播放/暂停、上一首、下一首）③ 渲染进程保持高优先级
  const MEDIA_KEYS = { MediaPlayPause: 'toggle', MediaNextTrack: 'next', MediaPreviousTrack: 'prev' };
  ipcMain.on('keep-awake-music', (e, on) => {
    if (on && psbM === null) psbM = powerSaveBlocker.start('prevent-app-suspension');
    if (!on && psbM !== null) { powerSaveBlocker.stop(psbM); psbM = null; }
    for (const [acc, k] of Object.entries(MEDIA_KEYS)) {
      try {
        if (on) globalShortcut.register(acc, () => { if (win && !win.isDestroyed()) win.webContents.send('music-key', k); });
        else globalShortcut.unregister(acc);
      } catch {}
    }
    try { if (win && !win.isDestroyed()) win.webContents.setBackgroundThrottling(false); } catch {}
  });
  ipcMain.on('get-path', (e, name) => { try { e.returnValue = app.getPath(name); } catch { e.returnValue = ''; } });
  ipcMain.handle('pick-files', async () => {
    const r = await dialog.showOpenDialog(win, { title: '选择要发送的文件', properties: ['openFile', 'multiSelections'] });
    return r.canceled ? [] : r.filePaths;
  });
  ipcMain.handle('pick-folder', async (e, def) => {
    const r = await dialog.showOpenDialog(win, { title: '选择接收文件的保存位置', defaultPath: def || undefined, properties: ['openDirectory', 'createDirectory'] });
    return r.canceled ? '' : r.filePaths[0];
  });
  ipcMain.on('open-folder', (e, p) => { if (p) shell.openPath(p); });
  ipcMain.on('show-item', (e, p) => { if (p) shell.showItemInFolder(p); });
  ipcMain.on('open-item', (e, p) => { if (p) shell.openPath(p); });      // 聊天里的图片 / 视频预览：内核打不开的格式交给系统默认程序

  // Chromium 要求 getDisplayMedia 必须在「用户手势」中调用；网络事件触发的调用没有手势，
  // 所以由主进程用 userGesture=true 的方式在页面里执行（页面把流存到 window.__capStream）。
  ipcMain.handle('capture', (e, json) => win.webContents.executeJavaScript('window.__capture(' + json + ')', true));

  // ── 屏幕控制（本机被控）──
  // 输入注入（inject.js）在渲染进程里执行，见 renderer.js 顶部的说明；主进程只管全局热键和「被控期间关窗口 = 最小化」
  ipcMain.on('ctl-active', (e, info) => { ctlLive = !!(info && info.on); ctlBanner(ctlLive); });
  ipcMain.on('privacy-screen', (e, on) => privacyScreen(!!on));
  ipcMain.on('ctl-end', () => { if (win && !win.isDestroyed()) win.webContents.send('ctl-end'); });

  ipcMain.on('flash', () => { try { if (win && !win.isDestroyed() && !win.isFocused()) win.flashFrame(true); } catch {} });   // 收到聊天消息：任务栏图标闪烁
  ipcMain.on('focus', () => { if (!win) return; if (win.isMinimized()) win.restore(); win.show(); win.focus(); });
  ipcMain.on('win-min', () => { if (win && !win.isDestroyed()) win.minimize(); });
  ipcMain.on('win-max', () => { if (win && !win.isDestroyed()) { if (win.isMaximized()) win.unmaximize(); else win.maximize(); } });
  ipcMain.on('win-close', () => { if (win && !win.isDestroyed()) win.close(); });

  // 统一全屏通道（用户点名：所有全屏按钮统一、都是真全屏、且互相独立不干扰）：
  // 聊天 / 音乐 / 投屏 / 通话共用这一条 —— 主进程 setFullScreen（系统级真全屏：无标题栏、无任务栏）；
  // 状态统一广播 fs-state，各功能在页面里按「归属」各自同步（归属逻辑在 renderer.js 的 FS 管理器）。
  // 渲染进程的 requestFullscreen() 在 Electron 里常被拒还静默失败，点了没反应，所以一律走主进程。
  ipcMain.on('fs-set', (e, on) => {
    if (!win || win.isDestroyed()) { try { e.sender.send('fs-state', { ok: false, on: false, error: '窗口不存在' }); } catch {} return; }
    try {
      win.setFullScreen(!!on);
      e.sender.send('fs-state', { ok: true, on: win.isFullScreen() });
    } catch (err) {
      console.error('[fullscreen] setFullScreen 失败', err);
      try { e.sender.send('fs-state', { ok: false, on: win.isFullScreen(), error: String((err && err.message) || err) }); } catch {}
    }
  });

  // ── 五子棋对战：独立窗口（gomoku.html + gomoku-preload.js）。消息经主进程在「主窗口 ⇄ 棋盘窗口」之间转发 ──
  ipcMain.on('game-open', (e, info) => {
    if (!win || e.sender !== win.webContents || !info) return;
    closeGameWin(true);
    gameInit = { side: info.side === 2 ? 2 : 1, turn: info.turn === 2 ? 2 : 1, host: !!info.host, peerName: String(info.peerName || '对方').slice(0, 64), gid: String(info.gid || '') };
    gameReady = false; gameQ = [];
    const gw = gameWin = new BrowserWindow({
      width: 1240, height: 900, minWidth: 360, minHeight: 560,
      backgroundColor: '#e6d8bb', title: '智斗五子棋·文房雅趣 · 瞬流Pro', icon: path.join(__dirname, 'icon.png'), autoHideMenuBar: true,
      webPreferences: { preload: path.join(__dirname, 'gomoku-preload.js'), contextIsolation: true, nodeIntegration: false, sandbox: true, backgroundThrottling: false }
    });
    gw.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
    gw.on('closed', () => {
      const mine = gw === gameWin;
      if (mine) { gameWin = null; gameReady = false; gameQ = []; }
      if (mine && !gameClosing && win && !win.isDestroyed()) win.webContents.send('game-closed');
    });
    gw.loadFile('gomoku.html');
    try { gw.focus(); } catch {}
  });
  ipcMain.on('game-init', e => { e.returnValue = gameWin && e.sender === gameWin.webContents ? gameInit : null; });
  ipcMain.on('game-ready', e => {
    if (!gameWin || e.sender !== gameWin.webContents) return;
    gameReady = true;
    for (const d of gameQ) gameWin.webContents.send('game-msg', d);
    gameQ = [];
  });
  ipcMain.on('game-send', (e, d) => { if (gameWin && e.sender === gameWin.webContents && win && !win.isDestroyed()) win.webContents.send('game-out', d); });
  ipcMain.on('game-in', (e, d) => {
    if (!win || e.sender !== win.webContents || !gameWin) return;
    if (gameReady) gameWin.webContents.send('game-msg', d); else if (gameQ.length < 500) gameQ.push(d);
  });
  ipcMain.on('game-close', e => { if (win && e.sender === win.webContents) closeGameWin(true); });
  ipcMain.on('game-focus', e => { if (gameWin && !gameWin.isDestroyed()) { if (gameWin.isMinimized()) gameWin.restore(); gameWin.show(); gameWin.focus(); } });

  createWindow();
  if (pendingShareFiles.length) {
    const files = pendingShareFiles; pendingShareFiles = [];
    win.webContents.on('did-finish-load', () => { try { win.webContents.send('share-files', files); } catch {} });
  }
});

app.on('before-quit', () => { quitting = true; });
app.on('will-quit', () => { try { globalShortcut.unregisterAll(); } catch {} });
app.on('window-all-closed', () => app.quit());
