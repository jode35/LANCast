package com.ztools.app.tools.video

import com.ztools.app.core.ParseException
import com.ztools.app.core.ParseResult
import com.ztools.app.core.Txt
import com.ztools.app.tools.video.parsers.KuaishouParser
import com.ztools.app.tools.video.parsers.MoriDouyinParser
import com.ztools.app.tools.video.parsers.SiteParser
import kotlinx.coroutines.CancellationException

/** 仅调度抖音和快手的专用解析器。 */
object Resolver {
    private val parsers: List<SiteParser> = listOf(MoriDouyinParser, KuaishouParser)

    /** 识别分享进来的抖音/快手链接，其他文本交给其他工具处理。 */
    fun looksLikeVideoLink(input: String): Boolean {
        val url = Txt.extractUrl(input) ?: return false
        return parsers.any { it.matches(url) }
    }

    suspend fun resolve(input: String): ParseResult {
        val url = Txt.extractUrl(input)
            ?: throw ParseException("没有找到链接：请粘贴抖音或快手分享文案/视频链接")
        val parser = parsers.firstOrNull { it.matches(url) }
            ?: throw ParseException("目前仅支持抖音和快手链接")
        try {
            return parser.parse(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw ParseException("${parser.name}：${e.message ?: e.javaClass.simpleName}")
        }
    }
}
