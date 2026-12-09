package com.ztools.app.tools.sketch

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ztools.app.tools.qrcode.data.ImageSaver
import com.ztools.app.tools.sketch.logic.ImageSketch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 图片转素描的 ViewModel：选一张图 → 转成铅笔素描 → 保存到相册。 */
class SketchViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext

    private val _source = MutableStateFlow<Bitmap?>(null)
    val source: StateFlow<Bitmap?> = _source.asStateFlow()

    /** 模糊半径，越大线条越粗、越柔和。 */
    private val _radius = MutableStateFlow(3)
    val radius: StateFlow<Int> = _radius.asStateFlow()

    private val _result = MutableStateFlow<Bitmap?>(null)
    val result: StateFlow<Bitmap?> = _result.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun setRadius(value: Int) {
        _radius.value = value.coerceIn(1, 10)
    }

    fun setImage(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { decodeFullSize(uri) }
            val decoded = result.getOrNull()
            if (decoded == null) {
                if (result.exceptionOrNull() is OutOfMemoryError) _messages.emit("图片太大，内存不足")
                else _messages.emit("这张图读不出来，换一张试试")
            } else {
                _source.value?.recycle()
                _source.value = decoded
                _result.value = null
            }
        }
    }

    fun generate() {
        val bitmap = _source.value ?: return
        viewModelScope.launch(Dispatchers.Default) {
            _busy.value = true
            try {
                val width = bitmap.width
                val height = bitmap.height
                val pixels = IntArray(width * height)
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                val sketched = ImageSketch.sketch(pixels, width, height, _radius.value)
                val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                out.setPixels(sketched, 0, width, 0, 0, width, height)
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
                ImageSaver.saveToGallery(appContext, bitmap, "sketch_${System.currentTimeMillis()}")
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
