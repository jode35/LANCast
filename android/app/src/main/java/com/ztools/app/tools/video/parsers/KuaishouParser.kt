package com.ztools.app.tools.video.parsers

import com.ztools.app.core.Http
import com.ztools.app.core.Kind
import com.ztools.app.core.Option
import com.ztools.app.core.ParseException
import com.ztools.app.core.ParseResult
import com.ztools.app.core.Txt
import com.ztools.app.core.jarr
import com.ztools.app.core.jlong
import com.ztools.app.core.jobj
import com.ztools.app.core.jstr
import com.ztools.app.core.strings
import org.json.JSONObject

/** 快手：落地页里的 window.INIT_STATE 带有 mainMvUrls（无水印原视频）。 */
object KuaishouParser : SiteParser {
    override val name = "快手"

    private val INIT_RE = Regex(
        "window\\.INIT_STATE\\s*=\\s*(\\{.*?\\})\\s*</script>", RegexOption.DOT_MATCHES_ALL
    )

    override fun matches(url: String): Boolean =
        hostIs(url, "kuaishou.com", "chenzhongtech.com", "gifshow.com")

    override suspend fun parse(url: String): ParseResult {
        val hdr = mapOf(
            "User-Agent" to Http.UA_IPHONE,
            "Cookie" to "did=web_" + Txt.randHex(32) + "; didv=" + System.currentTimeMillis(),
            "Referer" to "https://www.kuaishou.com/",
        )
        val html = Http.get(url, hdr).body

        var title = ""
        var author = ""
        var cover: String? = null
        var video: String? = null
        var dur = 0L
        val images = ArrayList<String>()

        val m = INIT_RE.find(html)
        if (m != null) {
            val root = try { JSONObject(Txt.jsonLoose(m.groupValues[1])) } catch (e: Exception) { null }
            if (root != null) {
                for (k in root.keys()) {
                    val v = root.optJSONObject(k) ?: continue
                    val photo = v.optJSONObject("photo") ?: continue
                    title = jstr(photo, "caption")
                    author = jstr(photo, "userName")
                    cover = jstr(photo, "coverUrls.0.url").ifBlank { null }
                    video = jstr(photo, "mainMvUrls.0.url").ifBlank { null }
                    dur = jlong(photo, "duration") / 1000
                    val atlas = v.optJSONObject("atlas")
                        ?: jobj(photo, "atlas")
                        ?: jobj(photo, "ext_params.atlas")
                    if (atlas != null) {
                        val list = jarr(atlas, "list")?.strings().orEmpty()
                        val cdn = jstr(atlas, "cdn.0").ifBlank { jstr(atlas, "cdnList.0.cdn") }
                        if (cdn.isNotBlank()) {
                            for (p in list) images.add("https://$cdn$p")
                        }
                    }
                    break
                }
            }
        }

        // 兜底：直接在 HTML 里抠字段
        if (video == null && images.isEmpty()) {
            val pu = Regex("\"(?:photoUrl|srcNoMark|mp4Url)\"\\s*:\\s*\"(.*?)\"").find(html)?.groupValues?.get(1)
            if (pu != null) video = Txt.unescapeUrl(pu)
            if (title.isEmpty()) {
                val cap = Regex("\"caption\"\\s*:\\s*\"(.*?)\"").find(html)?.groupValues?.get(1)
                if (cap != null) title = Txt.jsonUnescape(cap)
            }
        }
        if (video == null && images.isEmpty()) {
            throw ParseException("快手页面没有返回视频数据（可能触发了风控验证，换个网络或稍后再试）")
        }

        val dl = mapOf("User-Agent" to Http.UA_IPHONE, "Referer" to "https://www.kuaishou.com/")
        val opts = ArrayList<Option>()
        val v = video
        if (v != null) opts.add(Option("无水印原画", Kind.VIDEO, v, ext = "mp4", headers = dl))
        for ((i, u) in images.withIndex()) {
            opts.add(Option("图片 ${i + 1}", Kind.IMAGE, u, ext = "jpg", headers = dl, index = i + 1))
        }
        return ParseResult("快手", title.ifBlank { "快手作品" }, author, cover, dur, url, opts)
    }
}
