package com.lancast.app

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 瞬流「安全聊天」——加密与消息校验。与 Windows 端 windows/chatcrypto.js 逐字节一致（两端已互相对跑验证），
 * 规范见 docs/PROTOCOL.md 第 14 节。
 *
 * 会话密钥：双方各发一个本连接专用的 P-256 临时公钥（65 字节未压缩点，hex）→ ECDH 得到 Z →
 *   prk     = HMAC-SHA256(key = utf8(服务端nonce + ":" + 客户端cn), msg = Z ‖ utf8(服务端配对密钥 + ":" + 客户端配对密钥))
 *   key_c2s = HMAC(prk, "lancast-chat-v1 c2s " + 客户端epk + " " + 服务端epk + 0x01)
 *   key_s2c = HMAC(prk, "lancast-chat-v1 s2c " + 客户端epk + " " + 服务端epk + 0x01)
 *   sas     = HMAC(prk, "lancast-chat-v1 sas" + 0x01) 前 6 字节 → 12 位数字「安全码」
 * 双方的配对密钥都参与派生：中间人（不知道配对密钥）、冒充别人 ID 的已配对设备（不知道对方自己的密钥）都算不出同一把钥匙。
 *
 * 消息帧正文 = u64 计数器(大端) ‖ AES-256-GCM 密文 ‖ 16 字节标签；IV = 4 个 0 字节 ‖ 计数器；AAD = 计数器的 8 个字节；
 * 两个方向各用各的密钥；接收方要求计数器严格递增（防重放），解密失败就断开。
 */
object ChatCrypto {
    const val T_CHAT_KEY = 48
    const val T_CHAT_MSG = 49
    const val T_CHAT_VOICE = 50          // 语音通话的原始 PCM 帧（docs/PROTOCOL.md 第 16 节）
    const val MAX_TEXT = 20000
    const val T_CHAT_VIDEO = 51          // 视频通话的 JPEG 帧（VoiceCall.kt 里的 VideoCodec 说明帧格式）
    const val MAX_FRAME = 256 * 1024     // 一帧（密文）最大 256 KiB：2 万字全是 emoji 时约 80 KiB，64 KiB 装不下
    /** 头像同步（docs/PROTOCOL.md 第 20 节）：缩略图（正方形 JPEG）按块经加密聊天连接传输 */
    const val AV_MAX_BYTES = 30 * 1024 * 1024      // 无损头像：分享原图字节，上限与本机头像一致（30MB）
    const val AV_CHUNK = 24 * 1024
    const val AV_MAX_CHUNKS = (AV_MAX_BYTES + AV_CHUNK - 1) / AV_CHUNK
    const val MAX_VIDEO_FRAME = 4 * 1024 * 1024

    private val rnd = SecureRandom()

    /** 一次连接专用的临时密钥对；pub = "04" + X + Y（130 个 hex 字符） */
    class Eph(val priv: PrivateKey, val pub: String)

    class Keys(val txKey: ByteArray, val rxKey: ByteArray, val sas: String)

    /** 解出来的明文消息（已按规则整理过，字段都限了长） */
    class Plain(
        val t: String,                       // m 文字 | s 表情包 | a 回执 | d 撤回 | da 撤回回执 | hi 问候
        val id: String = "",
        val ts: Long = 0L,
        val x: String = "",
        val e: String = "",
        val c: String = "",
        val bg: List<String> = emptyList(),
        val name: String = "",
        val op: String = "",                 // t = vc（语音通话信令）时：invite | accept | reject | busy | end
        val vid: Boolean = false,            // t = vc：这通电话带视频
        val gid: String = "",                // t = gm（五子棋对战）：本局的编号
        val side: Int = 1,                   // t = gm, op = invite：邀请方执哪色（1 黑 2 白）
        val turn: Int = 1,                   // t = gm, op = invite：第一局谁先手
        val d: JSONObject? = null,           // t = gm, op = g：对局里的一条消息（已清洗）
        val h: String = "",                  // t = avh / avr / avd：头像缩略图哈希（SHA-256 前 32 位 hex；avh 里空串 = 没有头像）
        val i: Int = 0,                      // t = avd：块序号
        val n: Int = 0,                      // t = avd：总块数
        val b: ByteArray = ByteArray(0)      // t = avd：这一块的数据
    )

    class Opened(val ctr: Long, val obj: JSONObject)
    class OpenedBin(val ctr: Long, val buf: ByteArray)

    // ───────── 工具 ─────────
    fun hex(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) sb.append("%02x".format(x.toInt() and 0xFF))
        return sb.toString()
    }

    fun unhex(s: String): ByteArray {
        val r = ByteArray(s.length / 2)
        for (i in r.indices) r[i] = s.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        return r
    }

    private fun hmac(key: ByteArray, msg: ByteArray): ByteArray {
        val m = Mac.getInstance("HmacSHA256")
        m.init(SecretKeySpec(key, "HmacSHA256"))
        return m.doFinal(msg)
    }

    private fun fixed32(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        val out = ByteArray(32)
        val n = minOf(raw.size, 32)
        System.arraycopy(raw, raw.size - n, out, 32 - n, n)
        return out
    }

    fun newMsgId(): String {
        val b = ByteArray(8)
        rnd.nextBytes(b)
        return hex(b)
    }

    /** 按「字符」（Unicode 码点，和电脑端的 [...s] 一致）截断 */
    fun clip(s: String, n: Int): String {
        val cp = s.codePointCount(0, s.length)
        if (cp <= n) return s
        return s.substring(0, s.offsetByCodePoints(0, n))
    }

    // ───────── P-256 ─────────
    private val P = BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF", 16)
    private val B = BigInteger("5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B", 16)

    private val curve: ECParameterSpec by lazy {
        val ap = AlgorithmParameters.getInstance("EC")
        ap.init(ECGenParameterSpec("secp256r1"))
        ap.getParameterSpec(ECParameterSpec::class.java)
    }

    fun validPub(h: String): Boolean = h.length == 130 && h.startsWith("04") && h.all { (it in '0'..'9') || (it in 'a'..'f') }

    fun genEphemeral(): Eph {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), rnd)
        val kp = kpg.generateKeyPair()
        val w = (kp.public as ECPublicKey).w
        return Eph(kp.private, "04" + hex(fixed32(w.affineX)) + hex(fixed32(w.affineY)))
    }

    private fun decodePub(h: String): java.security.PublicKey {
        if (!validPub(h)) throw IllegalArgumentException("对方的密钥格式不对")
        val raw = unhex(h)
        val x = BigInteger(1, raw.copyOfRange(1, 33))
        val y = BigInteger(1, raw.copyOfRange(33, 65))
        // 点必须在曲线上（y² = x³ − 3x + b mod p），否则一律拒绝（防「无效曲线」攻击）
        if (x >= P || y >= P) throw IllegalArgumentException("对方的密钥不在曲线上")
        val lhs = y.multiply(y).mod(P)
        val rhs = x.multiply(x).multiply(x).subtract(x.multiply(BigInteger.valueOf(3))).add(B).mod(P)
        if (lhs != rhs) throw IllegalArgumentException("对方的密钥不在曲线上")
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), curve))
    }

    /** isClient：本端是否发起连接的一方；pin = 「服务端配对密钥:客户端配对密钥」。对端公钥非法时抛异常，调用方按「安全校验失败」处理。 */
    fun deriveSession(eph: Eph, peerPub: String, isClient: Boolean, serverNonce: String, clientNonce: String, pin: String): Keys {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(eph.priv)
        ka.doPhase(decodePub(peerPub), true)
        val z = ka.generateSecret()
        val zz = if (z.size == 32) z else fixed32(BigInteger(1, z))
        val epkC = if (isClient) eph.pub else peerPub
        val epkS = if (isClient) peerPub else eph.pub
        val prk = hmac((serverNonce + ":" + clientNonce).toByteArray(Charsets.UTF_8), zz + pin.toByteArray(Charsets.UTF_8))
        fun kdf(label: String): ByteArray = hmac(prk, ("lancast-chat-v1 $label$epkC $epkS").toByteArray(Charsets.UTF_8) + byteArrayOf(1))
        val c2s = kdf("c2s ")
        val s2c = kdf("s2c ")
        val sasRaw = hmac(prk, "lancast-chat-v1 sas".toByteArray(Charsets.UTF_8) + byteArrayOf(1)).copyOf(6)
        val num = BigInteger(1, sasRaw).mod(BigInteger.TEN.pow(12)).toString().padStart(12, '0')
        return Keys(if (isClient) c2s else s2c, if (isClient) s2c else c2s, num.chunked(4).joinToString(" "))
    }

    // ───────── 消息加解密 ─────────
    private fun ctrBytes(ctr: Long): ByteArray {
        val b = ByteArray(8)
        for (i in 0 until 8) b[7 - i] = ((ctr ushr (8 * i)) and 0xFF).toByte()
        return b
    }

    private fun ivOf(ctr: Long): ByteArray = ByteArray(4) + ctrBytes(ctr)

    fun seal(key: ByteArray, ctr: Long, obj: JSONObject): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ivOf(ctr)))
        c.updateAAD(ctrBytes(ctr))
        return ctrBytes(ctr) + c.doFinal(obj.toString().toByteArray(Charsets.UTF_8))
    }

    /** 任何问题（太短、计数器不递增、标签不对、不是 JSON 对象）都抛异常 */
    fun open(key: ByteArray, buf: ByteArray, lastCtr: Long): Opened {
        if (buf.size < 8 + 16 + 2 || buf.size > MAX_FRAME) throw IllegalArgumentException("消息长度不对")
        var big = 0L
        for (i in 0 until 8) big = (big shl 8) or (buf[i].toLong() and 0xFF)
        if (big < 0L || big > 9007199254740991L) throw IllegalArgumentException("计数器越界")
        if (big <= lastCtr) throw IllegalArgumentException("重复或过期的消息")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ivOf(big)))
        c.updateAAD(ctrBytes(big))
        val pt = c.doFinal(buf, 8, buf.size - 8)
        return Opened(big, JSONObject(String(pt, Charsets.UTF_8)))
    }

    /** 二进制版（语音帧用）：和 seal / open 共用同一个计数器序列与同一把密钥，格式完全一样，只是明文是原始字节 */
    fun sealBin(key: ByteArray, ctr: Long, plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ivOf(ctr)))
        c.updateAAD(ctrBytes(ctr))
        return ctrBytes(ctr) + c.doFinal(plain)
    }

    fun openBin(key: ByteArray, buf: ByteArray, lastCtr: Long, maxLen: Int = MAX_FRAME): OpenedBin {
        if (buf.size < 8 + 16 + 1 || buf.size > maxLen) throw IllegalArgumentException("消息长度不对")
        var big = 0L
        for (i in 0 until 8) big = (big shl 8) or (buf[i].toLong() and 0xFF)
        if (big < 0L || big > 9007199254740991L) throw IllegalArgumentException("计数器越界")
        if (big <= lastCtr) throw IllegalArgumentException("重复或过期的消息")
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ivOf(big)))
        c.updateAAD(ctrBytes(big))
        return OpenedBin(big, c.doFinal(buf, 8, buf.size - 8))
    }

    // ───────── 消息内容整理 ─────────
    private val ID_RE = Regex("^[0-9a-f]{8,32}$")
    private val COLOR_RE = Regex("^#[0-9a-fA-F]{6}$")
    private val AV_HASH_RE = Regex("^[0-9a-f]{32}$")
    private val B64_RE = Regex("^[A-Za-z0-9+/]*={0,2}$")
    val DEFAULT_BG = listOf("#fff3c4", "#ffd37a")

    private val GM_OPS = listOf("invite", "accept", "reject", "busy", "end")
    private val SY_RE = Regex("^[0-9,]{1,80}$")

    /** 五子棋对局消息的清洗（与 Windows 端 chatcrypto.js 的 sanitizeGameData 一致）：只放行白名单里的种类，所有数值限范围，不合法返回 null */
    fun sanitizeGameData(d: JSONObject): JSONObject? {
        fun int(obj: JSONObject, name: String, lo: Int, hi: Int): Int? {
            val v = obj.opt(name)
            val n: Long = when (v) { is Int -> v.toLong(); is Long -> v; else -> return null }
            return if (n >= lo && n <= hi) n.toInt() else null
        }
        val k = d.optString("k", "")
        when (k) {
            "mv" -> {
                val x = int(d, "x", 0, 14) ?: return null
                val y = int(d, "y", 0, 14) ?: return null
                val n = int(d, "n", 0, 225) ?: return null
                return JSONObject().put("k", "mv").put("x", x).put("y", y).put("n", n)
            }
            "ur", "ua", "fr" -> { val n = int(d, "n", 0, 225) ?: return null; return JSONObject().put("k", k).put("n", n) }
            "uc", "un", "fc", "fa", "fn", "sr", "sc", "sa", "sn", "rs" -> return JSONObject().put("k", k)
            "ng" -> {
                val t = int(d, "t", 1, 2) ?: return null
                val g = int(d, "g", 0, 1000000) ?: return null
                return JSONObject().put("k", "ng").put("t", t).put("g", g)
            }
            "ch" -> { val x = clip(d.optString("x", ""), 200); return if (x.isBlank()) null else JSONObject().put("k", "ch").put("x", x) }
            "sy" -> { val s = d.optString("s", ""); return if (SY_RE.matches(s)) JSONObject().put("k", "sy").put("s", s) else null }
            "st" -> {
                val arr = d.optJSONArray("m") ?: return null
                if (arr.length() > 225) return null
                val m = JSONArray()
                for (i in 0 until arr.length()) {
                    val v = arr.optJSONArray(i) ?: return null
                    if (v.length() != 3) return null
                    val x = int(JSONObject().put("v", v.opt(0)), "v", 0, 14) ?: return null
                    val y = int(JSONObject().put("v", v.opt(1)), "v", 0, 14) ?: return null
                    val p = int(JSONObject().put("v", v.opt(2)), "v", 1, 2) ?: return null
                    m.put(JSONArray().put(x).put(y).put(p))
                }
                val g = int(d, "g", 0, 1000000) ?: return null
                val t = int(d, "t", 1, 2) ?: return null
                val w = int(d, "w", 0, 2) ?: return null
                val a = int(d, "a", 0, 100000) ?: return null
                val b = int(d, "b", 0, 100000) ?: return null
                return JSONObject().put("k", "st").put("g", g).put("m", m).put("t", t).put("o", if (d.optInt("o", 0) != 0) 1 else 0).put("w", w).put("a", a).put("b", b)
                    .put("u", int(d, "u", 0, 2) ?: 0).put("f", int(d, "f", 0, 2) ?: 0).put("r", int(d, "r", 0, 2) ?: 0)
            }
        }
        return null
    }

    /** 把对方发来的明文整理成本机可以直接显示的消息；不合法返回 null（调用方丢弃）。所有字段都限长，颜色只接受 #rrggbb。 */
    fun sanitize(o: JSONObject, now: Long): Plain? {
        val t = o.optString("t", "")
        if (t == "a" || t == "d" || t == "da") {
            val id = o.optString("id", "")
            return if (ID_RE.matches(id)) Plain(t, id = id) else null
        }
        if (t == "vc") {                                          // 语音通话信令
            val op = o.optString("op", "")
            return if (op in listOf("invite", "accept", "reject", "busy", "end")) Plain("vc", op = op, vid = o.optBoolean("vid", false)) else null
        }
        if (t == "gm") {                                          // 五子棋对战（docs/PROTOCOL.md 第 19 节）
            val gid = o.optString("gid", "")
            if (!ID_RE.matches(gid)) return null
            val op = o.optString("op", "")
            if (op in GM_OPS) return Plain("gm", op = op, gid = gid, side = if (o.optInt("side", 1) == 2) 2 else 1, turn = if (o.optInt("turn", 1) == 2) 2 else 1)
            if (op == "g") {
                val dd = o.optJSONObject("d") ?: return null
                val d = sanitizeGameData(dd) ?: return null
                return Plain("gm", op = "g", gid = gid, d = d)
            }
            return null
        }
        if (t == "avh") {                                          // 头像通告：h = 缩略图哈希，空串 = 没有头像
            val h = o.optString("h", "")
            return if (h.isEmpty() || AV_HASH_RE.matches(h)) Plain("avh", h = h) else null
        }
        if (t == "avr") {                                          // 头像请求
            val h = o.optString("h", "")
            return if (AV_HASH_RE.matches(h)) Plain("avr", h = h) else null
        }
        if (t == "avd") {                                          // 头像数据块
            val h = o.optString("h", ""); val i = o.optInt("i", -1); val n = o.optInt("n", 0); val b = o.optString("b", "")
            if (!AV_HASH_RE.matches(h) || n < 1 || n > AV_MAX_CHUNKS || i < 0 || i >= n) return null
            if (b.isEmpty() || b.length > (AV_CHUNK + 2) / 3 * 4 + 4 || !B64_RE.matches(b)) return null
            val raw = try { java.util.Base64.getDecoder().decode(b) } catch (e: Exception) { return null }
            return Plain("avd", h = h, i = i, n = n, b = raw)
        }
        if (t == "bio") return Plain("bio", x = clip(o.optString("x", "").trim(), 200))        // 主页介绍：空串 = 清除
        if (t == "clip") {                                          // 剪贴板同步：只同步文字，上限 32000 字
            val x = clip(o.optString("x", ""), 32000)
            return if (x.isEmpty()) null else Plain("clip", x = x)
        }
        if (t == "hi") return Plain("hi", name = clip(o.optString("name", ""), 64), id = clip(o.optString("id", ""), 64))
        if (t != "m" && t != "s") return null
        val id = o.optString("id", "")
        if (!ID_RE.matches(id)) return null
        val rawTs = o.optLong("ts", now)
        val ts = if (rawTs < 0L) now else minOf(rawTs, now + 86_400_000L)
        if (t == "m") {
            val x = clip(o.optString("x", ""), MAX_TEXT)
            return if (x.isBlank()) null else Plain("m", id = id, ts = ts, x = x)
        }
        val e = clip(o.optString("e", ""), 16)
        val c = clip(o.optString("c", ""), 16)
        if (e.isEmpty()) return null
        val bgArr: JSONArray? = o.optJSONArray("bg")
        val colors = ArrayList<String>()
        if (bgArr != null) for (i in 0 until bgArr.length()) {
            val v = bgArr.optString(i, "")
            if (COLOR_RE.matches(v)) colors.add(v)
            if (colors.size >= 2) break
        }
        return Plain("s", id = id, ts = ts, e = e, c = c, bg = if (colors.size == 2) colors else DEFAULT_BG)
    }
}
