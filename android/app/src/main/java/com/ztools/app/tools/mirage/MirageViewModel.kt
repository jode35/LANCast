package com.ztools.app.tools.mirage

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ztools.app.tools.mirage.logic.MirageTank
import com.ztools.app.tools.qrcode.data.ImageSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 隐藏图制作的 ViewModel：选两张图 → 按幻影坦克公式融合 → 保存到相册。
 * 融合计算在后台线程跑，结果是 ARGB_8888 的灰度图。
 */
class MirageViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext

    private val _surface = MutableStateFlow<Bitmap?>(null)
    val surface: StateFlow<Bitmap?> = _surface.asStateFlow()

    private val _hidden = MutableStateFlow<Bitmap?>(null)
    val hidden: StateFlow<Bitmap?> = _hidden.asStateFlow()

    private val _factor = MutableStateFlow(1.0f)
    val factor: StateFlow<Float> = _factor.asStateFlow()

    private val _result = MutableStateFlow<Bitmap?>(null)
    val result: StateFlow<Bitmap?> = _result.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun setFactor(value: Float) {
        // 原版 f 有效范围 0.0-1.0，超出会报错；这里直接钳住
        _factor.value = value.coerceIn(0f, 1f)
    }

    fun setSurface(uri: Uri) = loadImage(uri, isSurface = true)

    fun setHidden(uri: Uri) = loadImage(uri, isSurface = false)

    private fun loadImage(uri: Uri, isSurface: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { decodeFullSize(uri) }
            val bitmap = result.getOrNull()
            if (bitmap == null) {
                if (result.exceptionOrNull() is OutOfMemoryError) _messages.emit("图片太大，内存不足")
                else _messages.emit("图片读取失败，换一张试试")
                return@launch
            }
            if (isSurface) _surface.value = bitmap else _hidden.value = bitmap
            _result.value = null
        }
    }

    /** 生成隐藏图：输出尺寸用表图原尺寸，里图缩放到表图尺寸（和原版 m28923 一致）。 */
    fun generate() {
        val surface = _surface.value
        val hidden = _hidden.value
        if (surface == null || hidden == null) return
        viewModelScope.launch(Dispatchers.Default) {
            _busy.value = true
            try {
                val width = surface.width
                val height = surface.height
                val s = surface
                val h = if (hidden.width == width && hidden.height == height) hidden
                    else Bitmap.createScaledBitmap(hidden, width, height, true)
                val sPixels = IntArray(width * height).also { s.getPixels(it, 0, width, 0, 0, width, height) }
                val hPixels = IntArray(width * height).also { h.getPixels(it, 0, width, 0, 0, width, height) }
                val outPixels = MirageTank.blend(sPixels, hPixels, _factor.value)
                val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                out.setPixels(outPixels, 0, width, 0, 0, width, height)
                _result.value = out
            } catch (e: OutOfMemoryError) {
                _messages.emit("图片太大，内存不够，换张小图试试")
            } catch (e: Exception) {
                _messages.emit("生成失败：${e.message ?: "未知错误"}")
            } finally {
                _busy.value = false
            }
        }
    }

    fun saveResult() {
        val bitmap = _result.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                ImageSaver.saveToGallery(appContext, bitmap, "mirage_${System.currentTimeMillis()}")
                _messages.emit("已保存到相册 Pictures/瞬流")
            } catch (e: Exception) {
                _messages.emit("保存失败：${e.message ?: "未知错误"}")
            }
        }
    }

    /** 原尺寸解码，不做任何缩放（严格无损）；超大图可能 OOM，调用方要处理。 */
    private fun decodeFullSize(uri: Uri): Bitmap? {
        val opts = BitmapFactory.Options().apply {
            inSampleSize = 1
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return appContext.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
    }
}
