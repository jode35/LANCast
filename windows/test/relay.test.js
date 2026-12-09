'use strict';
/* 跨网络中继端到端：从 renderer.js 里原样抽出 Relay 模块（不改一字），连真实的中继服务器
 * （relay/lancast-relay.js 子进程），验证：登记、按设备 ID 拨号拼接、双向字节流、对方不在线、密钥错误。 */
const assert = require('assert'), fs = require('fs'), path = require('path'), vm = require('vm'), net = require('net'), crypto = require('crypto');
const { spawn } = require('child_process');
const PORT = 47913, SECRET = 'relay-test-secret';
const wait = ms => new Promise(r => setTimeout(r, ms));

function loadRelay(myId, store) {
  const src = fs.readFileSync(path.join(__dirname, '..', 'renderer.js'), 'utf8');
  const a = src.indexOf('const Relay = (() => {');
  const b = src.indexOf('\n})();', a);
  assert(a >= 0 && b > a, 'Relay 模块锚点丢失');
  const code = src.slice(a, b + 6);
  const incoming = [];
  const sandbox = {
    console, Buffer, setTimeout, clearTimeout, setInterval, clearInterval, net, crypto,
    myId,
    LS: { get: (k, d) => (store.has(k) ? store.get(k) : d), set: (k, v) => store.set(k, String(v)) },
    setStatus: () => {},
    onIncoming: sock => incoming.push(sock)
  };
  vm.createContext(sandbox);
  vm.runInContext(code + '\nthis.__Relay = Relay;', sandbox);
  return { Relay: sandbox.__Relay, incoming };
}

(async () => {
  const srv = spawn('node', [path.join(__dirname, '..', '..', 'relay', 'lancast-relay.js')], { env: { ...process.env, PORT: String(PORT), RELAY_SECRET: SECRET } });
  let fails = 0;
  const ok = (name, cond) => { console.log((cond ? 'PASS ' : 'FAIL ') + name); if (!cond) fails++; };
  try {
    await wait(700);
    const mk = (id, secret) => {
      const store = new Map([['relayOn', '1'], ['relayHost', '127.0.0.1'], ['relayPort', String(PORT)], ['relaySecret', secret]]);
      return loadRelay(id, store);
    };
    const B = mk('devB', SECRET);
    B.Relay.start();
    for (let i = 0; i < 40 && !B.Relay.alive; i++) await wait(100);
    ok('B 登记成功（alive）', B.Relay.alive);

    const A = mk('devA', SECRET);
    const sock = await A.Relay.dial('devB');
    ok('A 经中继拨通 B', !!sock);
    for (let i = 0; i < 40 && !B.incoming.length; i++) await wait(100);
    ok('B 收到中继送来的连接', B.incoming.length === 1);
    const bs = B.incoming[0];
    const gotByB = new Promise(r => bs.once('data', d => r(d.toString())));
    sock.write('PING-FROM-A');
    ok('A→B 字节流通', (await gotByB) === 'PING-FROM-A');
    const gotByA = new Promise(r => sock.once('data', d => r(d.toString())));
    bs.write('PONG-FROM-B');
    ok('B→A 字节流通', (await gotByA) === 'PONG-FROM-B');

    let errMsg = '';
    try { await A.Relay.dial('ghost-dev'); } catch (e) { errMsg = e.message; }
    ok('拨不在线设备被拒', errMsg.includes('没有连上中继'));

    const C = mk('devC', 'wrong-secret');
    errMsg = '';
    try { await C.Relay.dial('devB'); } catch (e) { errMsg = e.message; }
    ok('密钥错误被拒', errMsg.includes('密钥不对'));

    A.Relay.stop(); B.Relay.stop(); C.Relay.stop();
  } catch (e) {
    console.log('FAIL 异常: ' + e.stack); fails++;
  } finally { srv.kill(); }
  console.log(fails ? 'RELAY TESTS FAILED' : 'ALL RELAY TESTS PASSED');
  process.exit(fails ? 1 : 0);
})();
