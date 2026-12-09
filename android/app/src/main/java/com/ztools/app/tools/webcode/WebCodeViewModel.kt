package com.ztools.app.tools.webcode

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ztools.app.core.Http
import com.ztools.app.tools.webcode.logic.WebCode
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 网页源码获取：输入网址 → OkHttp GET 拉源码 → 展示 + 复制。
 * 非 2xx、网络异常、空响应都当错误报出来，不闪退。
 * 源码太大时只展示前 200_000 字（界面卡死比截断更糟），并提示被截断了。
 */
class WebCodeViewModel : ViewModel() {

    /** 源码展示上限（字符数），超了截断并提示。 */
    private val maxChars = 200_000

    private val _source = MutableStateFlow<String?>(null)
    val source: StateFlow<String?> = _source.asStateFlow()

    private val _info = MutableStateFlow<String?>(null)
    val info: StateFlow<String?> = _info.asStateFlow()

    private val _truncated = MutableStateFlow(false)
    val truncated: StateFlow<Boolean> = _truncated.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** 清空已拉取的源码及相关信息，供输入框的 ✕ 调用，避免留 stale 结果。 */
    fun clear() {
        _source.value = null
        _info.value = null
        _truncated.value = false
    }

    fun fetch(input: String) {
        val normalized = when (val r = WebCode.normalizeUrl(input)) {
            is WebCode.UrlResult.Ok -> r.url
            is WebCode.UrlResult.Failed -> {
                viewModelScope.launch { _messages.emit(r.message) }
                return
            }
        }
        viewModelScope.launch {
            _busy.value = true
            _source.value = null
            _info.value = null
            _truncated.value = false
            try {
                val resp = Http.get(normalized)
                if (resp.code !in 200..299) {
                    _messages.emit("请求失败：HTTP ${resp.code}")
                    return@launch
                }
                if (resp.body.isBlank()) {
                    _messages.emit("这个页面没有源码内容（空响应）")
                    return@launch
                }
                val title = WebCode.extractTitle(resp.body)
                _info.value = buildString {
                    append("状态 ${resp.code} · ${resp.body.length} 字符")
                    if (title != null) append(" · 标题：$title")
                    append(" · ${resp.url}")
                }
                if (resp.body.length > maxChars) {
                    _source.value = resp.body.take(maxChars)
                    _truncated.value = true
                } else {
                    _source.value = resp.body
                }
            } catch (e: Exception) {
                _messages.emit("拉取失败：${e.message ?: "网络错误"}")
            } finally {
                _busy.value = false
            }
        }
    }
}
