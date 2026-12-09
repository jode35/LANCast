package com.ztools.app.tools.video

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ztools.app.core.Kind
import com.ztools.app.core.Option
import com.ztools.app.core.ParseResult
import com.ztools.app.tools.video.download.DownloadCenter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class VideoViewModel : ViewModel() {
    var input by mutableStateOf("")
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var result by mutableStateOf<ParseResult?>(null)

    /** 当前选中的画质下标，默认 0 = 最佳 */
    var selected by mutableIntStateOf(0)

    var lastClip: String = ""
    private var job: Job? = null

    fun parse() {
        if (loading || input.isBlank()) return
        error = null
        result = null
        loading = true
        val text = input
        job = viewModelScope.launch {
            try {
                val r = Resolver.resolve(text)
                result = r
                selected = 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "解析失败"
            } finally {
                loading = false
            }
        }
    }

    fun cancel() {
        job?.cancel()
        loading = false
    }

    fun reset() {
        job?.cancel()
        loading = false
        error = null
        result = null
    }

    fun download(ctx: Context, opt: Option) {
        val r = result ?: return
        DownloadCenter.enqueue(ctx, r.platform, r.title, opt)
    }

    fun downloadCover(ctx: Context) {
        val r = result ?: return
        val cover = r.cover ?: return
        val opt = Option("封面", Kind.IMAGE, cover, ext = "jpg")
        DownloadCenter.enqueue(ctx, r.platform, r.title + "_封面", opt)
    }
}
