package com.lancast.app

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
    fun secret(): String = Link.prefs.getString("relay_secret", "") ?: ""
    fun configured(): Boolean = enabled() && host().isNotEmpty()

    private fun keyFor(id: String): String {
        val s = secret()
        return if (s.isEmpty()) "" else P.hmacHex(s, id)
    }

    @Volatile private var ctl: Socket? = null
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
        if (configured() && !loopOn) start()
    }

    private fun loop() {
        var backoff = 3000L
        while (true) {
            if (!configured()) { loopOn = false; return }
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
