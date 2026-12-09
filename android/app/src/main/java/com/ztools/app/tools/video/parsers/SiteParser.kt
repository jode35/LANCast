package com.ztools.app.tools.video.parsers

import android.net.Uri
import com.ztools.app.core.ParseResult

interface SiteParser {
    val name: String
    fun matches(url: String): Boolean
    suspend fun parse(url: String): ParseResult
}

fun hostOf(url: String): String = try {
    Uri.parse(url).host.orEmpty().lowercase()
} catch (e: Exception) {
    ""
}

fun hostIs(url: String, vararg domains: String): Boolean {
    val h = hostOf(url)
    return domains.any { h == it || h.endsWith(".$it") }
}
