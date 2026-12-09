package com.ztools.app.tools.shorturl

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 界面上展示的一次生成结果。 */
data class UiResult(
    val longUrl: String,
    val shortUrl: String,
    val serviceLabel: String,
    val fromHistory: Boolean,
    val autoCopied: Boolean,
)

class ShortUrlViewModel(app: Application) : AndroidViewModel(app) {

    private val store = ShortUrlStore(app)

    // ---- 输入
    var input by mutableStateOf("")
    var alias by mutableStateOf("")

    // ---- 偏好（改动即保存）
    var service by mutableStateOf(store.loadService())
        private set
    var customTemplate by mutableStateOf(store.loadCustomTemplate())
        private set
    var autoCopy by mutableStateOf(store.loadAutoCopy())
        private set

    // ---- 状态
    var loading by mutableStateOf(false)
        private set
    var progressText by mutableStateOf("")
        private set
    var result by mutableStateOf<UiResult?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    fun clearOutput() {
        result = null
        error = null
    }

    val history = mutableStateListOf<HistoryItem>().apply { addAll(store.loadHistory()) }

    val aliasSupported: Boolean
        get() = ShortenerEngine.supportsAlias(service, customTemplate)

    private var job: Job? = null
    private var generation = 0

    fun selectService(selected: ServiceId) {
        service = selected
        store.saveService(selected)
    }

    fun updateCustomTemplate(template: String) {
        customTemplate = template
        store.saveCustomTemplate(template)
    }

    fun updateAutoCopy(enabled: Boolean) {
        autoCopy = enabled
        store.saveAutoCopy(enabled)
    }

    fun shorten() {
        if (loading) return
        error = null
        result = null

        val normalized = UrlUtils.normalize(input)
        if (normalized == null) {
            error = "请输入有效的网址，例如 https://example.com/abc"
            return
        }
        val aliasTrim = alias.trim()
        if (aliasSupported && aliasTrim.isNotEmpty() && !UrlUtils.isValidAlias(aliasTrim)) {
            error = "自定义后缀需为 5–30 位字母、数字或下划线"
            return
        }
        // 当前服务不支持后缀时，忽略后缀输入
        val effectiveAlias = if (aliasSupported) aliasTrim else ""

        input = normalized
        val selected = service

        // 同一个链接已经生成过：直接用历史结果，不重复请求
        if (effectiveAlias.isEmpty() && selected != ServiceId.Custom) {
            val cached = history.firstOrNull {
                it.longUrl == normalized && it.service == selected.label
            }
            if (cached != null) {
                showResult(normalized, cached.shortUrl, cached.service, fromHistory = true)
                return
            }
        }

        loading = true
        progressText = "正在生成…"
        val gen = ++generation
        job = viewModelScope.launch {
            try {
                val r = ShortenerEngine.shorten(
                    longUrl = normalized,
                    alias = effectiveAlias,
                    service = selected,
                    customTemplate = customTemplate,
                    onTrying = { progressText = "正在使用 ${it.label}…" },
                )
                showResult(normalized, r.shortUrl, r.service.label, fromHistory = false)
                addHistory(HistoryItem(normalized, r.shortUrl, r.service.label, System.currentTimeMillis()))
            } catch (e: CancellationException) {
                throw e
            } catch (e: ShortenException) {
                error = e.message
            } catch (e: Exception) {
                error = "生成失败：" + (e.message ?: e.javaClass.simpleName)
            } finally {
                if (gen == generation) loading = false
            }
        }
    }

    fun cancel() {
        generation++
        job?.cancel()
        job = null
        loading = false
    }

    /** 从别的 App「分享」过来的文本：取出链接，直接生成。 */
    fun onSharedText(text: String) {
        cancel()
        input = UrlUtils.extractUrl(text) ?: text.trim().take(2048)
        alias = ""
        shorten()
    }

    fun useHistory(item: HistoryItem) {
        cancel()
        input = item.longUrl
        alias = ""
        error = null
        result = UiResult(item.longUrl, item.shortUrl, item.service, fromHistory = true, autoCopied = false)
    }

    fun deleteHistory(item: HistoryItem) {
        history.remove(item)
        store.saveHistory(history.toList())
    }

    fun clearHistory() {
        history.clear()
        store.saveHistory(emptyList())
    }

    private fun showResult(longUrl: String, shortUrl: String, serviceLabel: String, fromHistory: Boolean) {
        val copied = autoCopy && Actions.copy(getApplication<Application>(), shortUrl)
        result = UiResult(longUrl, shortUrl, serviceLabel, fromHistory, copied)
    }

    private fun addHistory(item: HistoryItem) {
        history.removeAll { it.shortUrl == item.shortUrl }
        history.add(0, item)
        while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
        store.saveHistory(history.toList())
    }

    private companion object {
        const val MAX_HISTORY = 100
    }
}
