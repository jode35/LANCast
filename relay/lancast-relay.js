'use strict';
/*
 * 瞬流Pro 自定义中继服务器（单文件，零依赖，Node.js ≥ 14）
 *
 * 用途：两台瞬流设备不在同一网络、直连不通时，双方都连到这台中继，
 * 中继只做 TCP 拼接转发，不解析、不保存任何会话内容（会话本身由配对密钥认证）。
 *
 * 部署：把本文件放到任意有公网地址的机器上：
 *   node lancast-relay.js                # 默认监听 47802
 *   PORT=47802 RELAY_SECRET=你的密钥 node lancast-relay.js
 * 然后在两台设备的瞬流「设置 → 跨网络中继」里填上这台机器的地址、端口和相同的密钥。
 *
 * 协议（第一行是 JSON，\n 结尾；之后是原始字节流）：
 *   被连接方： {"a":"reg","id":"<本机设备ID>","k":hmac}  → 服务器回 {"a":"ok"}；
 *             之后服务器会推 {"a":"dial","tok":"…"}，收到后新开一条连接发 {"a":"data","tok":"…"} 即被拼接。
 *             客户端每 30 秒发 {"a":"ping"}，服务器回 {"a":"pong"}；120 秒无消息断开。
 *   发起方：   {"a":"want","id":"<对方设备ID>","k":hmac} → 拼接成功回 {"a":"ok"}，失败回 {"a":"err","msg":"…"}。
 *   k = HMAC-SHA256(密钥, 设备ID) 的 hex；服务器没设 RELAY_SECRET 时不校验。
 */
const net = require('net');
const crypto = require('crypto');

const PORT = Number(process.env.PORT || 47802);
const SECRET = process.env.RELAY_SECRET || '';
const keyFor = id => SECRET ? crypto.createHmac('sha256', SECRET).update(String(id)).digest('hex') : '';

const ctl = new Map();       // 设备ID → 控制连接 socket
const pending = new Map();   // tok → { sock（发起方）, timer }

function sendLine(sock, obj) { try { sock.write(JSON.stringify(obj) + '\n'); } catch {} }

/* 读第一行 JSON；读完把多读的字节 unshift 回流里，再回调 */
function readHeader(sock, cb) {
  let buf = Buffer.alloc(0), done = false;
  const to = setTimeout(() => fin(null), 10000);
  function fin(j, rest) { if (done) return; done = true; clearTimeout(to); sock.removeListener('data', onData); sock.removeListener('close', onClose); if (rest && rest.length) sock.unshift(rest); cb(j); }
  function onClose() { fin(null); }
  function onData(d) {
    buf = Buffer.concat([buf, d]);
    if (buf.length > 4096) { fin(null); return; }
    const i = buf.indexOf(10);
    if (i < 0) return;
    let j = null; try { j = JSON.parse(buf.slice(0, i).toString('utf8')); } catch {}
    fin(j, buf.slice(i + 1));
  }
  sock.on('data', onData); sock.on('close', onClose);
}

function splice(a, b) {
  a.pipe(b); b.pipe(a);
  const die = () => { try { a.destroy(); } catch {} try { b.destroy(); } catch {} };
  a.on('error', die); b.on('error', die);
  a.on('close', die); b.on('close', die);
}

const server = net.createServer(sock => {
  sock.setNoDelay(true);
  readHeader(sock, j => {
    if (!j || typeof j.a !== 'string') { sock.destroy(); return; }
    if (j.a === 'reg') {
      const id = String(j.id || '');
      if (!id || (SECRET && j.k !== keyFor(id))) { sendLine(sock, { a: 'err', msg: '登记失败（密钥不对）' }); sock.end(); return; }
      const old = ctl.get(id); if (old && old !== sock) { try { old.destroy(); } catch {} }
      ctl.set(id, sock);
      sendLine(sock, { a: 'ok' });
      console.log('[relay] registered', id);
      let buf = Buffer.alloc(0), lastSeen = Date.now();
      const iv = setInterval(() => { if (Date.now() - lastSeen > 120000) { try { sock.destroy(); } catch {} } }, 30000);
      sock.on('data', d => {
        buf = Buffer.concat([buf, d]);
        let i; while ((i = buf.indexOf(10)) >= 0) {
          const line = buf.slice(0, i).toString('utf8'); buf = buf.slice(i + 1);
          lastSeen = Date.now();
          let m = null; try { m = JSON.parse(line); } catch {}
          if (m && m.a === 'ping') sendLine(sock, { a: 'pong' });
        }
        if (buf.length > 4096) buf = Buffer.alloc(0);
      });
      sock.on('close', () => { clearInterval(iv); if (ctl.get(id) === sock) ctl.delete(id); console.log('[relay] unregistered', id); });
      sock.on('error', () => {});
      return;
    }
    if (j.a === 'want') {
      const id = String(j.id || '');
      if (!id || (SECRET && j.k !== keyFor(id))) { sendLine(sock, { a: 'err', msg: '密钥不对' }); sock.end(); return; }
      const target = ctl.get(id);
      if (!target) { sendLine(sock, { a: 'err', msg: '对方没有连上中继' }); sock.end(); return; }
      const tok = crypto.randomBytes(8).toString('hex');
      const timer = setTimeout(() => { pending.delete(tok); sendLine(sock, { a: 'err', msg: '对方响应超时' }); try { sock.end(); } catch {} }, 20000);
      pending.set(tok, { sock, timer });
      sock.on('close', () => { const p = pending.get(tok); if (p) { clearTimeout(p.timer); pending.delete(tok); } });
      sendLine(target, { a: 'dial', tok });
      return;
    }
    if (j.a === 'data') {
      const p = pending.get(String(j.tok || ''));
      if (!p) { sock.destroy(); return; }
      pending.delete(String(j.tok)); clearTimeout(p.timer);
      sendLine(p.sock, { a: 'ok' });
      console.log('[relay] spliced a session');
      splice(p.sock, sock);
      return;
    }
    sock.destroy();
  });
});

server.listen(PORT, () => console.log('[relay] lancast relay listening on port ' + PORT + (SECRET ? ' (secret on)' : ' (no secret)')));
