package com.lancast.app

import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.concurrent.thread

/**
 * 跨网络中继客户端（自定义中继配置）：用户在设置里填自己的中继服务器（地址/端口/密钥，两台设备填一样）。
 * 本机在中继上登记自己的设备 ID 并长连接保活；直连不通时，Session.connect 经中继按设备 ID 找到对方、
 * 由中继把两条 TCP 拼起来，会话协议原样跑（中继看不到内容，会话仍由配对密钥认证）。
 * 中继服务器程序：软件包 relay/lancast-relay.js（单文件、零依赖）。
 * 协议：第一行 JSON（\n 结尾）——reg 登记 / want 找人 / data 数据通道 / ping 保活；之后是原始字节流。
 */
object Relay {
    fun enabled(): Boolean = Link.prefs.getBoolean("relay_on", false)
    fun host(): String = Link.prefs.getString("relay_host", "")?.trim() ?: ""
    fun port(): Int = (Link.prefs.getString("relay_port", "47802") ?: "47802").toIntOrNull() ?: 47802
    fun secret(): String = (Link.prefs.getString("relay_secret", "") ?: "").trim()
    fun configured(): Boolean = enabled() && host().isNotEmpty()

    private fun keyFor(id: String): String {
        val s = secret()
        return if (s.isEmpty()) "" else P.hmacHex(s, id)
    }

    @Volatile private var ctl: Socket? = null
    @Volatile private var ctlWs: okhttp3.WebSocket? = null
    @Volatile private var loopOn = false
    @Volatile private var errMsg: String? = null

    fun start() {
        if (!configured() || loopOn) return
        loopOn = true
        thread(name = "relay-ctl", isDaemon = true) { loop() }
    }

    /** 设置变了：断开现有控制连接，循环会按新配置重连 */
    fun restart() {
        errMsg = null
        try { ctl?.close() } catch (ignored: Exception) { }
        ctl = null
        try { ctlWs?.close(1000, "restart") } catch (ignored: Exception) { }
        ctlWs = null
        if (configured() && !loopOn) start()
    }

    private fun loop() {
        var backoff = 3000L
        while (true) {
            if (!configured()) { loopOn = false; return }
            if (WsRelay.isWs(host())) {
                val t0 = System.currentTimeMillis()
                val fatal = try {
                    WsRelay.ctlLoop(
                        WsRelay.url(host()),
                        JSONObject().put("a", "reg").put("id", Link.id).put("k", keyFor(Link.id)).toString(),
                        onDial = { tok -> openData(tok) },
                        register = { ctlWs = it }
                    )
                } catch (e: Exception) { false }
                if (fatal) { errMsg = "中继拒绝登记（密钥不对）"; loopOn = false; return }
                if (System.currentTimeMillis() - t0 > 60_000) backoff = 3000L   // 稳定连过一分钟再断，退避从头算
                try { Thread.sleep(backoff) } catch (ignored: InterruptedException) { }
                backoff = minOf(backoff * 2, 30_000L)
                continue
            }
            try {
                val s = Socket()
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(host(), port()), 8000)
                s.soTimeout = 40_000
                ctl = s
                val out = s.getOutputStream()
                out.write((JSONObject().put("a", "reg").put("id", Link.id).put("k", keyFor(Link.id)).toString() + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
                backoff = 3000L
                val inp = BufferedInputStream(s.getInputStream(), 4096)
                var pings = 0
                var dead = false
                while (!dead) {
                    val line: String?
                    try { line = readLine(inp) }
                    catch (e: RetryPing) {                       // 40 秒没动静：发一次保活；连发 3 次都没回音就当断了，重连
                        if (++pings >= 3) break
                        try { out.write("{\"a\":\"ping\"}\n".toByteArray(Charsets.UTF_8)); out.flush() } catch (ignored: Exception) { break }
                        continue
                    }
                    if (line == null) break
                    pings = 0
                    val j = try { JSONObject(line) } catch (e: Exception) { null }
                    if (j != null && j.optString("a") == "err") {
                        // 密钥错等致命错误：停掉控制循环，不再每 3 秒静默重连死循环（设置改对后 restart 会重新拉起）
                        errMsg = j.optString("msg", "中继拒绝登记")
                        try { s.close() } catch (ignored: Exception) { }
                        if (ctl === s) ctl = null
                        loopOn = false
                        return
                    }
                    if (j != null && j.optString("a") == "dial") {
                        val tok = j.optString("tok")
                        if (tok.isNotEmpty()) openData(tok)
                    }
                }
                try { s.close() } catch (ignored: Exception) { }
                if (ctl === s) ctl = null
                try { Thread.sleep(3000) } catch (ignored: InterruptedException) { }
            } catch (e: Exception) {
                try { ctl?.close() } catch (ignored: Exception) { }
                ctl = null
                try { Thread.sleep(backoff) } catch (ignored: InterruptedException) { }
                backoff = minOf(backoff * 2, 30_000L)
            }
        }
    }

    private class RetryPing : Exception()

    /** 逐字节读一行（不能用缓冲读整块：控制连接流量极小，逐字节最稳妥）。读超时抛 RetryPing。
     *  按字节收齐后整体 UTF-8 解码——逐字节转 char 会把中文错误信息拼成乱码（审计指出）。 */
    private fun readLine(inp: InputStream): String? {
        val buf = java.io.ByteArrayOutputStream()
        while (true) {
            val b = try { inp.read() } catch (e: java.net.SocketTimeoutException) { throw RetryPing() }
            if (b < 0) return null
            if (b == 10) return String(buf.toByteArray(), Charsets.UTF_8)
            buf.write(b)
            if (buf.size() > 4096) return null
        }
    }

    /** 中继说「有人找你」：新开一条数据连接交给会话入口，和局域网直连进来的连接一样处理 */
    private fun openData(tok: String) {
        if (WsRelay.isWs(host())) { WsRelay.openData(WsRelay.url(host()), tok); return }
        thread(name = "relay-data", isDaemon = true) {
            try {
                val s = Socket()
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(host(), port()), 8000)
                val out = s.getOutputStream()
                out.write((JSONObject().put("a", "data").put("tok", tok).toString() + "\n").toByteArray(Charsets.UTF_8))
                out.flush()
                Link.onRelaySocket(s)
            } catch (ignored: Exception) { }
        }
    }

    /** 发起方：向中继要人，成功返回已拼接好的 socket（流位置正好在会话字节流开头） */
    fun dial(peerId: String, timeoutMs: Int = 25000): Socket {
        if (WsRelay.isWs(host())) return WsRelay.dial(WsRelay.url(host()), peerId, keyFor(peerId), timeoutMs)
        val s = Socket()
        s.tcpNoDelay = true
        s.connect(InetSocketAddress(host(), port()), 8000)
        s.soTimeout = timeoutMs
        val out = s.getOutputStream()
        out.write((JSONObject().put("a", "want").put("id", peerId).put("k", keyFor(peerId)).toString() + "\n").toByteArray(Charsets.UTF_8))
        out.flush()
        val inp = s.getInputStream()          // 逐字节读状态行：行后面的字节就是会话流，一字节都不能多读
        val buf = java.io.ByteArrayOutputStream()
        try {
            while (true) {
                val b = inp.read()
                if (b < 0) { try { s.close() } catch (ignored: Exception) { }; throw IOException("中继已断开") }
                if (b == 10) break
                buf.write(b)
                if (buf.size() > 4096) { try { s.close() } catch (ignored: Exception) { }; throw IOException("中继协议错误") }
            }
        } catch (e: java.net.SocketTimeoutException) {
            try { s.close() } catch (ignored: Exception) { }
            throw IOException("中继超时（对方可能不在线）")
        }
        val j = try { JSONObject(String(buf.toByteArray(), Charsets.UTF_8)) } catch (e: Exception) { throw IOException("中继协议错误") }
        if (j.optString("a") != "ok") {
            val msg = j.optString("msg", "对方不在线")
            try { s.close() } catch (ignored: Exception) { }
            throw IOException("中继：$msg")
        }
        s.soTimeout = 0
        return s
    }

    /** Session.connect 的兜底：直连失败后按 PIN 找到对方设备 ID，经中继再试一次 */
    fun tryConnect(pin: String, mode: String, name: String, ctl: String, extra: JSONObject?): Session? {
        if (!configured()) return null
        val peerId = Link.pairs().firstOrNull { it.pin == pin }?.id ?: return null
        return try {
            Session.connectOver(dial(peerId), pin, mode, name, ctl, extra)
        } catch (e: Exception) { null }
    }
}

/**
 * WebSocket 中继传输（Cloudflare 版）：地址填 wss://… 时走这里，协议与 TCP 版一致
 * （文本帧 JSON 控制消息 + 二进制帧字节流）。用项目已有的 OkHttp，不新增依赖。
 * 数据通道包装成 Socket 子类，Session/文件互传的代码一行不用改。
 */
object WsRelay {
    private val client = okhttp3.OkHttpClient.Builder()
        .pingInterval(25, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    fun isWs(host: String): Boolean =
        host.startsWith("wss://", true) || host.startsWith("ws://", true) || host.equals("relay.zgnbxcad.cv", true)

    fun url(host: String): String =
        if (host.equals("relay.zgnbxcad.cv", true)) "wss://relay.zgnbxcad.cv/ws" else host

    /** 一条已拼接（或待拼接）的数据通道，伪装成 Socket */
    class WsSocket : Socket() {
        @Volatile var ws: okhttp3.WebSocket? = null
        @Volatile private var closedFlag = false
        @Volatile var soTimeoutMs = 0
        private val queue = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
        private var cur: ByteArray? = null
        private var curPos = 0
        private val eof = ByteArray(0)

        fun feed(bytes: ByteArray) { if (!closedFlag) queue.offer(bytes) }
        fun feedEof() { queue.offer(eof) }

        private val input = object : InputStream() {
            override fun read(): Int {
                val b = ByteArray(1)
                val n = read(b, 0, 1)
                return if (n < 0) -1 else b[0].toInt() and 0xFF
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (cur == null || curPos >= cur!!.size) {
                    val chunk = if (soTimeoutMs > 0) {
                        queue.poll(soTimeoutMs.toLong(), java.util.concurrent.TimeUnit.MILLISECONDS)
                            ?: throw java.net.SocketTimeoutException("read timed out")
                    } else queue.take()
                    if (chunk.isEmpty()) { queue.offer(eof); return -1 }
                    cur = chunk; curPos = 0
                }
                val n = minOf(len, cur!!.size - curPos)
                System.arraycopy(cur!!, curPos, b, off, n)
                curPos += n
                return n
            }
        }

        private val output = object : java.io.OutputStream() {
            override fun write(b: Int) { write(byteArrayOf(b.toByte()), 0, 1) }
            override fun write(b: ByteArray, off: Int, len: Int) {
                val w = ws ?: throw IOException("中继已断开")
                var p = off; var left = len
                while (left > 0) {
                    // 背压：OkHttp 发送队列太深就等一等，别把内存吃光（文件互传会猛写）
                    while (w.queueSize() > 4L * 1024 * 1024 && !closedFlag) Thread.sleep(10)
                    if (closedFlag) throw IOException("中继已断开")
                    val n = minOf(left, 64 * 1024)
                    val ok = w.send(b.toByteString(p, n))
                    if (!ok) throw IOException("中继已断开")
                    p += n; left -= n
                }
            }
            override fun flush() { }
        }

        override fun getInputStream(): InputStream = input
        override fun getOutputStream(): java.io.OutputStream = output
        override fun setSoTimeout(timeout: Int) { soTimeoutMs = timeout }
        override fun getSoTimeout(): Int = soTimeoutMs
        override fun setTcpNoDelay(on: Boolean) { }
        override fun setKeepAlive(on: Boolean) { }
        override fun setSendBufferSize(size: Int) { }
        // 非局域网地址 → Session 用 15 秒心跳超时（中继抖动容忍），而不是局域网的 6 秒
        override fun getRemoteSocketAddress(): java.net.SocketAddress =
            InetSocketAddress(java.net.InetAddress.getByName("1.1.1.1"), 443)
        override fun isClosed(): Boolean = closedFlag
        override fun close() {
            if (closedFlag) return
            closedFlag = true
            feedEof()
            try { ws?.close(1000, "bye") } catch (ignored: Exception) { }
        }
    }

    private fun open(url: String, onText: (String) -> Unit, sock: WsSocket?, onDead: () -> Unit): okhttp3.WebSocket {
        val req = okhttp3.Request.Builder().url(url).build()
        return client.newWebSocket(req, object : okhttp3.WebSocketListener() {
            override fun onMessage(webSocket: okhttp3.WebSocket, text: String) { onText(text) }
            override fun onMessage(webSocket: okhttp3.WebSocket, bytes: okio.ByteString) { sock?.feed(bytes.toByteArray()) }
            override fun onClosed(webSocket: okhttp3.WebSocket, code: Int, reason: String) { sock?.feedEof(); onDead() }
            override fun onFailure(webSocket: okhttp3.WebSocket, t: Throwable, response: okhttp3.Response?) { sock?.feedEof(); onDead() }
        })
    }

    /** 控制连接：登记 + 收 dial。阻塞到断开/致命错误为止（在 Relay 的循环线程里调用）。
     *  返回 true = 致命错误（密钥错），不要自动重连；false = 普通断开，按退避重连。 */
    fun ctlLoop(url: String, regJson: String, onDial: (String) -> Unit, register: (okhttp3.WebSocket?) -> Unit): Boolean {
        val latch = java.util.concurrent.CountDownLatch(1)
        val fatalRef = java.util.concurrent.atomic.AtomicBoolean(false)
        val ws = open(url, onText = { text ->
            val j = try { JSONObject(text) } catch (e: Exception) { null }
            when (j?.optString("a")) {
                "ok" -> { }
                "dial" -> { val tok = j.optString("tok"); if (tok.isNotEmpty()) onDial(tok) }
                "err" -> { fatalRef.set(true); latch.countDown() }
            }
        }, sock = null, onDead = { latch.countDown() })
        register(ws)
        ws.send(regJson)
        // 保活：25 秒发一次 ping 文本帧（OkHttp 协议层 ping 之外再加一道，顺带探活）
        val pinger = thread(name = "relay-ws-ping", isDaemon = true) {
            while (latch.count > 0) {
                try { Thread.sleep(25_000) } catch (ignored: InterruptedException) { break }
                if (latch.count == 0L) break
                try { ws.send("{\"a\":\"ping\"}") } catch (ignored: Exception) { break }
            }
        }
        latch.await()
        pinger.interrupt()
        register(null)
        try { ws.close(1000, "bye") } catch (ignored: Exception) { }
        return fatalRef.get()
    }

    /** 数据通道（被找方）：连上、发 data，交给会话入口 */
    fun openData(url: String, tok: String) {
        val sock = WsSocket()
        val ws = open(url, onText = { }, sock = sock, onDead = { })
        sock.ws = ws
        ws.send(JSONObject().put("a", "data").put("tok", tok).toString())
        Link.onRelaySocket(sock)
    }

    /** 发起方：发 want，等 ok 后返回已拼接的 socket */
    fun dial(url: String, peerId: String, key: String, timeoutMs: Int): Socket {
        val sock = WsSocket()
        val latch = java.util.concurrent.CountDownLatch(1)
        val errRef = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val okRef = java.util.concurrent.atomic.AtomicBoolean(false)
        val ws = open(url, onText = { text ->
            val j = try { JSONObject(text) } catch (e: Exception) { null }
            when (j?.optString("a")) {
                "ok" -> { okRef.set(true); latch.countDown() }
                "err" -> { errRef.set(j.optString("msg", "对方不在线")); latch.countDown() }
            }
        }, sock = sock, onDead = { latch.countDown() })
        sock.ws = ws
        ws.send(JSONObject().put("a", "want").put("id", peerId).put("k", key).toString())
        if (!latch.await(timeoutMs.toLong(), java.util.concurrent.TimeUnit.MILLISECONDS)) {
            try { ws.close(1000, "timeout") } catch (ignored: Exception) { }
            throw IOException("中继超时（对方可能不在线）")
        }
        if (!okRef.get()) {
            try { ws.close(1000, "err") } catch (ignored: Exception) { }
            throw IOException("中继：" + (errRef.get() ?: "对方不在线"))
        }
        return sock
    }
}
