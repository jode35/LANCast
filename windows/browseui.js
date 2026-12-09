'use strict';
/* 文件浏览页（电脑端客户端）：界面与手机端一致，严格照用户指定的文件管理器首页——
 * 浅灰底、白色大圆角卡、彩色分类格（图片/视频/音频/文档/安装包/压缩包/收藏）、快捷访问一排。
 * 数据走 browse.js 的协议（BW.createClient），对方可以是手机也可以是电脑。 */
(function () {
  const $ = s => document.querySelector(s);
  const fs = require('fs');
  const path = require('path');
  const os = require('os');

  const PATHS = {
    image: 'M5 3 H19 Q21 3 21 5 V19 Q21 21 19 21 H5 Q3 21 3 19 V5 Q3 3 5 3 Z M3 17 L9 11 L13 15 L16 12 L21 17 M8.2 8.2 H8.21',
    play: 'M8.5 5.8 L18 12 L8.5 18.2 Z',
    music: 'M10 19 V7.5 L19 5.5 V17 M10 19 A2.6 2.6 0 1 1 7.4 16.4 A2.6 2.6 0 1 1 10 19 M19 17 A2.6 2.6 0 1 1 16.4 14.4 A2.6 2.6 0 1 1 19 17',
    file: 'M14 3 H7.5 Q5.5 3 5.5 5 V19 Q5.5 21 7.5 21 H16.5 Q18.5 21 18.5 19 V7.5 Z M14 3 V6.5 Q14 7.5 15 7.5 H18.5',
    android: 'M6.5 11.5 A5.5 5 0 0 1 17.5 11.5 M6.5 11.5 V17 Q6.5 19 8.5 19 H15.5 Q17.5 19 17.5 17 V11.5 M9.2 6.8 L10.6 9.2 M14.8 6.8 L13.4 9.2 M10 14 H10.01 M14 14 H14.01',
    zip: 'M14 3 H7.5 Q5.5 3 5.5 5 V19 Q5.5 21 7.5 21 H16.5 Q18.5 21 18.5 19 V7.5 Z M10.8 3 V5.5 H13.2 V3 M10.8 8 H13.2 V10.5 H10.8 Z',
    star: 'M12 4 L14.3 9.2 L20 9.9 L15.9 13.8 L17 19.4 L12 16.7 L7 19.4 L8.1 13.8 L4 9.9 L9.7 9.2 Z',
    chat: 'M4 6 Q4 4 6 4 H18 Q20 4 20 6 V13.5 Q20 15.5 18 15.5 H9.5 L4.8 19.5 V6 Z M8.3 9.8 H8.31 M12 9.8 H12.01 M15.7 9.8 H15.71',
    smile: 'M12 3 A9 9 0 1 1 12 21 A9 9 0 1 1 12 3 Z M8 14 Q12 18 16 14 M9 9.6 H9.01 M15 9.6 H15.01',
    crop: 'M6.5 3.5 V6.5 H3.5 M14.5 3.5 H17.5 V6.5 M17.5 14.5 V17.5 H14.5 M6.5 20.5 V17.5 H3.5 M3.5 10.5 H10.5 V17.5 M13.5 6.5 V13.5 H20.5',
    grid: 'M5 5 H10 V10 H5 Z M14 5 H19 V10 H14 Z M5 14 H10 V19 H5 Z M14 14 H19 V19 H14 Z',
    folder: 'M3 7 Q3 5 5 5 H9 L11.2 7.2 H19 Q21 7.2 21 9.2 V17 Q21 19 19 19 H5 Q3 19 3 17 Z',
    download: 'M12 4 V14.5 M7.5 10.8 L12 15.3 L16.5 10.8 M4.5 19.5 H19.5',
    search: 'M11 5 A6 6 0 1 1 11 17 A6 6 0 1 1 11 5 M15.3 15.3 L20 20',
    back: 'M15 5 L8 12 L15 19',
  };
  const svg = (kind, color, size) => '<svg viewBox="0 0 24 24" width="' + size + '" height="' + size + '" fill="none" stroke="' + color + '" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round"><path d="' + (PATHS[kind] || PATHS.file) + '"/></svg>';
  const CATS = {
    img: ['图片', '#4E9AF1', 'image'], vid: ['视频', '#E85D68', 'play'], aud: ['音频', '#3A3F4A', 'music'],
    doc: ['文档', '#F2C230', 'file'], apk: ['安装包', '#57B25E', 'android'], zip: ['压缩包', '#F0B429', 'zip'],
    fav: ['收藏', '#4E9AF1', 'star'], all: ['全部文件', '#2FA8A0', 'folder'],
    shot: ['截屏', '#4E7FE0', 'crop'], app: ['应用集', '#4E7FE0', 'grid'], desk: ['桌面', '#4E7FE0', 'folder'], dl: ['下载', '#2FA8A0', 'download'],
  };
  const MAIN = ['img', 'vid', 'aud', 'doc', 'apk', 'zip', 'fav', 'all'];

  let client = null, session = null, peer = null, cat = null;
  let items = [], total = 0, counts = {};
  let dirEntries = [], dirStack = [];   // dir 模式：文件夹条目 + 路径面包屑 [{token, name}]
  const thumbUrls = new Map();
  let pvItem = null, pvBlob = null, pvUrl = null;

  const page = () => $('#browsePage'), body = () => $('#bwBody'), status = () => $('#bwStatus');
  function recvDir() {
    const d = LS.get('recvDir', '') || path.join(os.homedir(), 'Downloads', '瞬流');
    try { fs.mkdirSync(d, { recursive: true }); } catch (e) {}
    return d;
  }
  function fmtSize(n) {
    if (!n) return '—';
    if (n < 1024) return n + ' B';
    if (n < 1048576) return (n / 1024).toFixed(1) + ' KB';
    if (n < 1073741824) return (n / 1048576).toFixed(1) + ' MB';
    return (n / 1073741824).toFixed(2) + ' GB';
  }
  function fmtDate(ts) { if (!ts) return ''; const d = new Date(ts); return d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0'); }
  function itemIcon(it) { return it.mime.startsWith('image/') ? 'image' : it.mime.startsWith('video/') ? 'play' : it.mime.startsWith('audio/') ? 'music' : it.id.startsWith('app:') ? 'android' : 'file'; }
  function itemColor(it) { return it.mime.startsWith('image/') ? '#4E9AF1' : it.mime.startsWith('video/') ? '#E85D68' : it.mime.startsWith('audio/') ? '#3A3F4A' : it.id.startsWith('app:') ? '#57B25E' : /\.(zip|rar|7z)$/i.test(it.name) ? '#F0B429' : '#F2C230'; }

  async function open(p) {
    peer = p; cat = null; items = []; total = 0; counts = {}; thumbUrls.clear();
    page().hidden = false;
    status().textContent = '正在连接「' + p.name + '」…';
    body().innerHTML = '';
    try {
      session = await connectTo(p.ip, p.port || PORT, p.pin, 'browse');
      client = BW.createClient(BW.clientChannel(session));
      const cats = await client.cats();
      if (cats) for (const c of cats) counts[c.id] = c.n;
      status().textContent = '正在浏览「' + p.name + '」的文件';
      renderHome();
    } catch (e) {
      status().textContent = '连接失败：对方不在线，或版本不支持文件浏览';
    }
  }
  function close() {
    if (session) { try { session.close('浏览关闭'); } catch (e) {} }
    session = null; client = null;
    $('#bwPreview').hidden = true;
    page().hidden = true;
  }
  function handleBack() {
    if (!$('#bwPreview').hidden) { $('#bwPreview').hidden = true; return; }
    if (cat === 'dir') {
      if (dirStack.length > 1) { dirStack.pop(); loadDir(); }
      else { cat = null; dirStack = []; dirEntries = []; items = []; renderHome(); status().textContent = '正在浏览「' + (peer ? peer.name : '') + '」的文件'; }
      return;
    }
    if (cat) { cat = null; items = []; renderHome(); status().textContent = '正在浏览「' + (peer ? peer.name : '') + '」的文件'; return; }
    close();
  }

  function tile(id, boxed) {
    const [label, color, icon] = CATS[id] || [id, '#8A919C', 'file'];
    const n = counts[id];
    const cnt = n == null ? '' : n === -2 ? '所有文件' : n < 0 ? '未授权' : n.toLocaleString('zh-CN') + ' 项';
    const d = document.createElement('div');
    d.className = 'bw-tile';
    d.innerHTML = (boxed
      ? '<div class="bw-tile-box" style="background:' + color + '">' + svg(icon, '#fff', 32) + '</div>'
      : '<div class="bw-tile-plain">' + svg(icon, color, 38) + '</div>')
      + '<div class="bw-tile-name">' + label + '</div><div class="bw-tile-count">' + cnt + '</div>';
    d.onclick = () => { if (id === 'all') { dirStack = []; openDir('', '全部文件'); } else openCat(id); };
    return d;
  }
  function renderHome() {
    const b = body(); b.innerHTML = '';
    if (client && client.noPerm) {
      const tip = document.createElement('div'); tip.className = 'bw-tip'; tip.style.marginBottom = '12px';
      tip.textContent = '对方手机还没给瞬流授权「照片和视频」，所以图片、视频、音频、文档这些分类都是空的。请在对方手机上打开：瞬流 → 设置 → 文件浏览 → 点「授权照片 / 视频 / 音频」，允许后重新打开这里。';
      b.appendChild(tip);
    }
    const card1 = document.createElement('div'); card1.className = 'bw-card';
    const g1 = document.createElement('div'); g1.className = 'bw-grid';
    for (const id of MAIN) g1.appendChild(tile(id, true));
    card1.appendChild(g1); b.appendChild(card1);
    const quick = Object.keys(counts).filter(id => !MAIN.includes(id));
    if (quick.length) {
      const card2 = document.createElement('div'); card2.className = 'bw-card';
      const head = document.createElement('div'); head.className = 'bw-quick-head';
      head.innerHTML = '<span>快捷访问</span>';
      card2.appendChild(head);
      const g2 = document.createElement('div'); g2.className = 'bw-grid';
      for (const id of quick) g2.appendChild(tile(id, false));
      card2.appendChild(g2); b.appendChild(card2);
    }
  }

  async function openCat(c) {
    if (!client) return;
    cat = c; items = []; total = 0;
    const label = (CATS[c] || [c])[0];
    status().textContent = '正在读取' + label + '…';
    body().innerHTML = '<div class="bw-list-title">' + label + '</div>';
    const res = await client.list(c, 0, 60);
    if (cat !== c) return;
    if (!res) { status().textContent = '读取失败'; return; }
    total = res.total || 0;
    items = res.items || [];
    status().textContent = '「' + (peer ? peer.name : '') + '」的' + label + ' · 共 ' + total + ' 项';
    renderItems('');
  }

  async function doSearch(q) {
    if (!client) return;
    q = (q || '').trim();
    if (!q) { if (cat === 'search') { cat = null; renderHome(); } return; }
    cat = 'search'; items = [];
    body().innerHTML = '<div class="bw-list-title">搜索「' + q.replace(/</g, '&lt;') + '」</div>';
    status().textContent = '正在搜索…';
    const res = await client.search(q);
    if (cat !== 'search') return;
    if (!res) { status().textContent = '搜索失败'; return; }
    total = res.total || 0; items = res.items || [];
    status().textContent = '找到 ' + total + ' 项';
    renderItems('');
  }

  function starBtn(it) {
    const s = document.createElement('button');
    s.className = 'bw-star' + (it.fav ? ' on' : '');
    s.textContent = it.fav ? '★' : '☆';
    s.title = '收藏（存在对方设备上）';
    s.onclick = async e => {
      e.stopPropagation();
      it.fav = !it.fav;
      s.textContent = it.fav ? '★' : '☆';
      s.classList.toggle('on', it.fav);
      if (client) client.fav(it.id, it.fav);
      if (cat === 'fav' && !it.fav) renderItems('');
    };
    return s;
  }

  function renderItems(filter) {
    const b = body();
    const title = b.querySelector('.bw-list-title');
    b.innerHTML = '';
    if (title) b.appendChild(title);
    if (cat === 'dir' && !filter) for (const e of dirEntries) b.appendChild(dirRow(e));
    const show = filter ? items.filter(it => it.name.toLowerCase().includes(filter.toLowerCase())) : items;
    if (!show.length) {
      const e = document.createElement('div'); e.className = 'bw-empty'; e.textContent = '这里还没有内容';
      b.appendChild(e); return;
    }
    const gridMode = cat === 'img' || cat === 'shot' || cat === 'app';
    if (gridMode) {
      const g = document.createElement('div'); g.className = 'bw-items-grid';
      for (const it of show) {
        const cell = document.createElement('div'); cell.className = 'bw-cell';
        cell.innerHTML = '<div class="bw-cell-ph">' + svg(itemIcon(it), '#fff', 30) + '</div>';
        const img = document.createElement('img'); img.className = 'bw-cell-img'; img.hidden = true;
        cell.appendChild(img);
        cell.appendChild(starBtn(it));
        cell.appendChild(dlBtn(it));
        cell.title = it.name;
        cell.onclick = () => onItemClick(it);
        g.appendChild(cell);
        loadThumb(it, img, cell.querySelector('.bw-cell-ph'));
      }
      b.appendChild(g);
    } else {
      for (const it of show) {
        const row = document.createElement('div'); row.className = 'bw-row';
        const box = document.createElement('div'); box.className = 'bw-row-box'; box.style.background = itemColor(it);
        box.innerHTML = svg(itemIcon(it), '#fff', 24);
        const img = document.createElement('img'); img.className = 'bw-row-img'; img.hidden = true;
        box.appendChild(img);
        row.appendChild(box);
        const mid = document.createElement('div'); mid.className = 'bw-row-mid';
        const nm = document.createElement('div'); nm.className = 'bw-row-name'; nm.textContent = it.name;
        const meta = document.createElement('div'); meta.className = 'bw-row-meta'; meta.textContent = fmtSize(it.size) + ' · ' + fmtDate(it.ts);
        mid.appendChild(nm); mid.appendChild(meta);
        row.appendChild(mid);
        row.appendChild(dlBtn(it));
        row.appendChild(actBtn('改名', '#2F7CD6', () => doRename(it.id, '', it.name)));
        row.appendChild(actBtn('删除', '#C93A3A', () => doDelete(it.id, '', it.name)));
        row.appendChild(starBtn(it));
        row.onclick = () => onItemClick(it);
        b.appendChild(row);
        loadThumb(it, img, box);
      }
    }
    if (!filter && items.length < total && cat !== 'search') {
      const more = document.createElement('button');
      more.className = 'bw-more';
      more.textContent = '加载更多（已显示 ' + items.length + ' / ' + total + '）';
      more.onclick = async () => {
        const res = await client.list(cat, items.length, 60);
        if (res && res.items) { items = items.concat(res.items); renderItems(''); }
      };
      b.appendChild(more);
    }
  }

  async function loadThumb(it, img, ph) {
    if (!client) return;
    if (thumbUrls.has(it.id)) { img.src = thumbUrls.get(it.id); img.hidden = false; if (ph) ph.style.visibility = 'hidden'; return; }
    const buf = await client.thumb(it.id);
    if (!buf) return;
    const url = URL.createObjectURL(new Blob([buf], { type: 'image/jpeg' }));
    thumbUrls.set(it.id, url);
    img.src = url; img.hidden = false;
    if (ph) ph.style.visibility = 'hidden';
  }

  function onItemClick(it) {
    if (it.mime.startsWith('image/') || it.mime.startsWith('video/') || it.id.startsWith('app:')) preview(it);
    // 其他文件不再一点就下载：用每个文件自己的「下载」按钮（行内 ↓）
  }

  async function preview(it) {
    if (!client) return;
    status().textContent = '正在加载预览…';
    const chunks = [];
    const meta = await client.get(it.id, buf => chunks.push(buf));
    status().textContent = '';
    if (!meta) { toast('预览加载失败'); return; }
    closePreview();
    pvItem = it;
    pvBlob = new Blob(chunks, { type: it.mime || 'image/jpeg' });
    pvUrl = URL.createObjectURL(pvBlob);
    const isVid = (it.mime || '').startsWith('video/');
    const img = $('#bwPreviewImg'), vid = $('#bwPreviewVid');
    img.hidden = isVid; vid.hidden = !isVid;
    $('#bwPvDownload').textContent = isVid ? '下载视频' : '下载原图';
    if (isVid) {
      vid.onerror = () => { toast('此视频格式无法在线播放，可用下载按钮下载后观看'); closePreview(); };
      vid.src = pvUrl;
      vid.play().catch(() => {});
    } else img.src = pvUrl;
    $('#bwPreview').hidden = false;
  }

  function closePreview() {
    const vid = $('#bwPreviewVid');
    if (vid) { vid.onerror = null; try { vid.pause(); } catch (e) {} vid.removeAttribute('src'); try { vid.load(); } catch (e) {} vid.hidden = true; }
    const img = $('#bwPreviewImg');
    if (img) img.removeAttribute('src');
    if (pvUrl) { URL.revokeObjectURL(pvUrl); pvUrl = null; }
    pvItem = null; pvBlob = null;
    const pv = $('#bwPreview'); if (pv) pv.hidden = true;
  }

  function dlBtn(it) {
    const s = document.createElement('button');
    s.className = 'bw-dl';
    s.innerHTML = svg('download', '#fff', 15);
    s.title = '下载到接收文件夹';
    s.onclick = e => { e.stopPropagation(); download(it, null); };
    return s;
  }

  function dirRow(e) {
    const row = document.createElement('div'); row.className = 'bw-row';
    const box = document.createElement('div'); box.className = 'bw-row-box'; box.style.background = '#2FA8A0'; box.innerHTML = svg('folder', '#fff');
    const mid = document.createElement('div'); mid.className = 'bw-row-mid';
    const nm = document.createElement('div'); nm.className = 'bw-row-name'; nm.textContent = e.name;
    mid.appendChild(nm);
    const arrow = document.createElement('div'); arrow.className = 'bw-row-meta'; arrow.textContent = '›';
    row.append(box, mid, actBtn('改名', '#2F7CD6', () => doRename('', e.path, e.name)), actBtn('删除', '#C93A3A', () => doDelete('', e.path, e.name)), arrow);
    row.onclick = () => openDir(e.path, e.name);
    return row;
  }
  function openDir(token, name) { dirStack.push({ token, name }); loadDir(); }
  async function loadDir() {
    if (!client) return;
    cat = 'dir';
    const crumb = dirStack.map(c => c.name).join(' / ');
    items = []; dirEntries = []; total = 0;
    const b = body(); b.innerHTML = '';
    const t = document.createElement('div'); t.className = 'bw-list-title'; t.textContent = crumb || '全部文件';
    b.appendChild(t);
    const nb = document.createElement('button');
    nb.className = 'bw-newdir';
    nb.textContent = '＋ 新建文件夹';
    nb.onclick = async () => {
      if (!client) return;
      const nn = await bwPrompt('新建文件夹', '', '文件夹名字', '新建');
      if (!nn) return;
      const cur = dirStack.length ? dirStack[dirStack.length - 1].token : '';
      const r = await client.mkdir(cur, nn);
      if (r && r.op === 'ok') { toast('已新建：' + nn); if (cat === 'dir') loadDir(); }
      else toast(msgOf(r, '新建失败'));
    };
    b.appendChild(nb);
    status().textContent = '正在读取目录…';
    const r = await client.dir(dirStack.length ? dirStack[dirStack.length - 1].token : '');
    if (cat !== 'dir') return;
    if (!r) { status().textContent = '目录读取失败（连接中断？）'; return; }
    if (r.op === 'grantfs') {
      status().textContent = '';
      const tip = document.createElement('div'); tip.className = 'bw-tip';
      tip.textContent = '对方还没给瞬流开「所有文件访问」，暂时看不了全部文件。请在对方手机上打开：瞬流 → 设置 → 文件浏览 → 「开启所有文件访问」，在系统页面里允许。';
      b.appendChild(tip);
      return;
    }
    if (r.op !== 'dir') { status().textContent = '目录读取失败'; return; }
    status().textContent = '';
    dirEntries = (r.entries || []).filter(e => e.dir);
    items = (r.entries || []).filter(e => !e.dir);
    total = items.length;
    renderItems('');
  }

  /* ── 文件管理（删除 / 改名 / 新建）：与手机端一一对齐，协议用 browse.js 的 del/rename/mkdir ── */
  function msgOf(r, fb) { return (r && r.msg) ? r.msg : fb; }
  function refreshAfterWrite() {
    if (cat === 'dir') loadDir();
    else if (cat && cat !== 'search') openCat(cat);
  }
  async function doRename(id, path, name) {
    if (!client) return;
    const nn = await bwPrompt('改名', name, '', '改名');
    if (nn === null || nn === '' || nn === name) return;
    const r = await client.rename(id, path, nn);
    if (r && r.op === 'ok') { toast('已改名'); refreshAfterWrite(); }
    else toast(msgOf(r, '改名失败'));
  }
  async function doDelete(id, path, name) {
    if (!client) return;
    const ok = await bwConfirm('删除', '确定删除「' + name + '」？\n删掉就找不回来了。', '删除');
    if (!ok) return;
    const r = await client.del(id, path);
    if (r && r.op === 'ok') { toast('已删除：' + name); refreshAfterWrite(); }
    else toast(msgOf(r, '删除失败'));
  }
  function actBtn(label, color, fn) {
    const s = document.createElement('button');
    s.className = 'bw-act';
    s.style.color = color;
    s.textContent = label;
    s.onclick = e => { e.stopPropagation(); fn(); };
    return s;
  }
  let bwModalRes = null;
  function bwModal(o) {
    return new Promise(res => {
      bwModalRes = res;
      $('#bwModalTitle').textContent = o.title;
      const m = $('#bwModalMsg');
      m.hidden = !o.msg; if (o.msg) m.textContent = o.msg;
      const inp = $('#bwModalInput');
      if (o.input !== undefined) { inp.hidden = false; inp.value = o.input; inp.placeholder = o.placeholder || ''; }
      else inp.hidden = true;
      $('#bwModalOk').textContent = o.ok || '确定';
      $('#bwModal').hidden = false;
      if (o.input !== undefined) setTimeout(() => { inp.focus(); inp.select(); }, 30);
    });
  }
  function bwModalDone(v) {
    $('#bwModal').hidden = true;
    const r = bwModalRes; bwModalRes = null;
    if (r) r(v);
  }
  function bwPrompt(title, value, placeholder, okLabel) { return bwModal({ title, input: value, placeholder, ok: okLabel }); }
  function bwConfirm(title, msg, okLabel) { return bwModal({ title, msg, ok: okLabel }).then(v => v !== null); }

  async function download(it, blob) {
    const dir = recvDir();
    const name = it.id.startsWith('app:') && !/\.apk$/i.test(it.name) ? it.name + '.apk' : it.name;
    const dest = path.join(dir, name.replace(/[\\/:*?"<>|]/g, '_'));
    try {
      if (blob) {
        fs.writeFileSync(dest, Buffer.from(await blob.arrayBuffer()));
        toast('已保存到接收文件夹：' + name);
        return;
      }
      toast('开始下载：' + it.name);
      const ws = fs.createWriteStream(dest);
      const meta = await client.get(it.id, buf => ws.write(buf));
      ws.end();
      if (!meta) { try { fs.unlinkSync(dest); } catch (e) {} toast('下载失败：' + it.name); return; }
      toast('已保存到接收文件夹：' + name);
    } catch (e) { toast('下载失败：' + (e.message || e)); }
  }

  function init() {
    $('#bwBack').innerHTML = svg('back', '#1D2129', 20);
    $('#bwBack').onclick = handleBack;
    $('#bwSearchIcon').innerHTML = svg('search', '#9AA0A6', 19);
    const inp = $('#bwSearch');
    inp.addEventListener('keydown', e => { if (e.key === 'Enter') doSearch(inp.value); });
    inp.addEventListener('input', () => { if (cat && cat !== 'search') renderItems(inp.value.trim()); });
    $('#bwPreview').addEventListener('click', e => { if (e.target.id === 'bwPreview' || e.target.id === 'bwPreviewImg') closePreview(); });
    $('#bwPvDownload').onclick = () => { const it = pvItem, b = pvBlob; closePreview(); if (it && b) download(it, b); };
    $('#bwPvClose').onclick = () => closePreview();
    $('#bwModalOk').onclick = () => { const inp = $('#bwModalInput'); bwModalDone(inp.hidden ? '' : inp.value.trim()); };
    $('#bwModalCancel').onclick = () => bwModalDone(null);
    $('#bwModalInput').addEventListener('keydown', e => { if (e.key === 'Enter') $('#bwModalOk').click(); });
    $('#bwModal').addEventListener('click', e => { if (e.target.id === 'bwModal') bwModalDone(null); });
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init); else init();

  window.BWUI = { open, close };
})();
