#!/usr/bin/env python3
"""LANCast 中继服务器（WebSocket 版），只用 Python 标准库，无需装任何依赖。

原理：两台设备都从外网连到这台中继（wss://.../relay），中继按设备 ID
把两条连接拼在一起，双向转发原始字节。LANCast 原有的握手（PIN 的
HMAC 挑战应答）照样在拼好的通道里跑，中继看不到 PIN，也冒充不了设备。

连接方式：GET /relay?token=<中继口令>&id=<本机设备ID>&target=<对方设备ID>
  token 不对 -> 403；缺 id/target -> 400。
  target=* 表示“监听者”：本机常驻等别人来连（不指定对方是谁）。
配对规则：拨号方 A 连进来要找 B，监听方 B（target=*）在等任何人，
  两条连上就拼在一起。先到的等后到的，最多等 60 秒，超时断开。
  同一对设备可以同时拼多条（投屏一条、传文件又一条，各拼各的）。
运行：RELAY_PORT=8080 RELAY_TOKEN=xxx python3 relay.py
"""
import base64
import hashlib
import os
import socket
import struct
import threading
import time
from urllib.parse import urlparse, parse_qs

PORT = int(os.environ.get("RELAY_PORT", "8080"))
TOKEN = os.environ.get("RELAY_TOKEN", "")
PENDING_TIMEOUT = 60

pending = {}          # (id, target) -> [Link, ...]（列表：同一台设备可同时挂多条监听连接，投屏、传文件各占一条）
pending_lock = threading.Lock()


def log(*args):
    print(time.strftime("[%H:%M:%S]"), *args, flush=True)


class Link:
    def __init__(self, conn):
        self.conn = conn
        self.peer_conn = None
        self.peer_link = None
        self.paired = threading.Event()
        self.done = threading.Event()


def ws_accept(key):
    h = hashlib.sha1((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()
    return base64.b64encode(h).decode()


def recv_exact(conn, n):
    data = b""
    while len(data) < n:
        chunk = conn.recv(n - len(data))
        if not chunk:
            raise ConnectionError("closed")
        data += chunk
    return data


def read_frame(conn):
    """读一帧，返回 (opcode, payload)。"""
    b1, b2 = recv_exact(conn, 2)
    fin = b1 & 0x80
    opcode = b1 & 0x0F
    masked = b2 & 0x80
    ln = b2 & 0x7F
    if ln == 126:
        ln = struct.unpack(">H", recv_exact(conn, 2))[0]
    elif ln == 127:
        ln = struct.unpack(">Q", recv_exact(conn, 8))[0]
    mask = recv_exact(conn, 4) if masked else None
    payload = recv_exact(conn, ln) if ln else b""
    if mask:
        # 客户端帧必须带掩码：逐字节异或太慢，用大整数一次异或整块（C 实现）
        n = len(payload)
        m = (mask * ((n + 3) // 4))[:n]
        payload = (int.from_bytes(payload, "big") ^ int.from_bytes(m, "big")).to_bytes(n, "big")
    if not fin:
        raise ValueError("fragmented frame not supported")
    return opcode, payload


def send_frame(conn, opcode, payload):
    header = bytes([0x80 | opcode])
    ln = len(payload)
    if ln < 126:
        header += bytes([ln])
    elif ln < 65536:
        header += bytes([126]) + struct.pack(">H", ln)
    else:
        header += bytes([127]) + struct.pack(">Q", ln)
    conn.sendall(header + payload)


def splice(a, b):
    """双向转发 a<->b，直到一边断开。返回后两边都已关闭。"""
    stop = threading.Event()

    def pump(src, dst):
        try:
            while not stop.is_set():
                op, payload = read_frame(src)
                if op == 8:
                    break
                if op == 9:
                    send_frame(src, 10, payload)
                    continue
                if op in (1, 2):
                    send_frame(dst, 2, payload)
        except Exception:
            pass
        finally:
            stop.set()
            for c in (src, dst):
                try:
                    c.shutdown(socket.SHUT_RDWR)
                except Exception:
                    pass

    t = threading.Thread(target=pump, args=(b, a), daemon=True)
    t.start()
    pump(a, b)
    t.join(timeout=2)


def _take_mate(key):
    """取出 key 对应的最早一个等待者；没有返回 None；列表空了删 key。"""
    lst = pending.get(key)
    if not lst:
        return None
    m = lst.pop(0)
    if not lst:
        pending.pop(key, None)
    return m


def _remove_link(key, link):
    """把 link 从等待列表里摘掉（超时清理用）。"""
    lst = pending.get(key)
    if not lst:
        return
    try:
        lst.remove(link)
    except ValueError:
        pass
    if not lst:
        pending.pop(key, None)


def handle_client(conn, addr):
    link = Link(conn)
    my_id = tgt = ""
    try:
        req = b""
        while b"\r\n\r\n" not in req:
            chunk = conn.recv(4096)
            if not chunk:
                return
            req += chunk
            if len(req) > 8192:
                return
        head = req.split(b"\r\n\r\n", 1)[0].decode("latin1")
        lines = head.split("\r\n")
        method, target, _ = lines[0].split(" ", 2)
        headers = {}
        for ln in lines[1:]:
            if ":" in ln:
                k, v = ln.split(":", 1)
                headers[k.strip().lower()] = v.strip()
        u = urlparse(target)
        q = {k: v[0] for k, v in parse_qs(u.query).items()}
        if TOKEN and q.get("token", "") != TOKEN:
            conn.sendall(b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\n\r\n")
            log("拒绝", addr, "token 不对")
            return
        my_id, tgt = q.get("id", ""), q.get("target", "")
        if not my_id or not tgt or u.path != "/relay":
            conn.sendall(b"HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n")
            return
        key = headers.get("sec-websocket-key", "")
        if not key:
            conn.sendall(b"HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n")
            return
        conn.sendall(("HTTP/1.1 101 Switching Protocols\r\n"
                       "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                       "Sec-WebSocket-Accept: " + ws_accept(key) + "\r\n\r\n").encode())
        log("连入", my_id, "->", tgt, addr)

        # 配对：先到的等，后到的拼。拼好后由先到那方独占转发，
        # 后到那方只等结束，避免两边同时读同一个 socket。
        # 监听者用 target=*：拨号方找 (对方id, 自己id) 或 (对方id, *)；
        # 监听方到来时，找有没有正在等自己的拨号方。
        owner = False
        with pending_lock:
            mate = _take_mate((tgt, my_id))
            if mate is None:
                mate = _take_mate((tgt, "*"))
            if mate is None and tgt == "*":
                for k in list(pending.keys()):
                    if k[1] == my_id:
                        mate = _take_mate(k)
                        if mate is not None:
                            break
            if mate is None:
                pending.setdefault((my_id, tgt), []).append(link)
                owner = True
            else:
                link.peer_conn = mate.conn
                link.peer_link = mate
                mate.peer_conn = conn
                mate.peer_link = link
                mate.paired.set()

        if owner:
            # 等对方：每 1 秒顺带看一眼自己的 socket 还活着没有。
            # 监听连接断了（手机切网、App 被杀、云电脑暂停）也不会自己
            # 知道——不检查的话，死的连接会一直占着等待列表，吃掉下一
            # 个拨号方（拼上就断）。用 MSG_PEEK 只看不取，不会吞掉监
            # 听方先发的 CHALLENGE。
            conn.settimeout(1.0)
            paired = False
            deadline = time.time() + PENDING_TIMEOUT
            while True:
                if link.paired.wait(timeout=1.0):
                    paired = True
                    break
                if time.time() >= deadline:
                    break
                try:
                    if conn.recv(1, socket.MSG_PEEK) == b"":
                        break
                except socket.timeout:
                    continue
                except Exception:
                    break
            conn.settimeout(None)
            if not paired:
                with pending_lock:
                    _remove_link((my_id, tgt), link)
                log("超时" if time.time() >= deadline else "等待中掉线", my_id, "->", tgt, "对方没来")
                return
            log("拼通", my_id, "<->", tgt)
            splice(link.conn, link.peer_conn)
            log("断开", my_id, "<->", tgt)
            link.done.set()
            if link.peer_link is not None:
                link.peer_link.done.set()
        else:
            link.done.wait()
    except Exception as e:
        log("连接异常", addr, my_id, tgt, e)
    finally:
        try:
            conn.close()
        except Exception:
            pass


def main():
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("0.0.0.0", PORT))
    srv.listen(64)
    log(f"中继已启动，端口 {PORT}，token {'已设' if TOKEN else '未设（谁都能连）'}")
    while True:
        conn, addr = srv.accept()
        threading.Thread(target=handle_client, args=(conn, addr), daemon=True).start()


if __name__ == "__main__":
    main()
