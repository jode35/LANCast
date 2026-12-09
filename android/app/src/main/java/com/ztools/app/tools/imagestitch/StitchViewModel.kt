package com.ztools.app.tools.imagestitch

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ztools.app.tools.imagestitch.logic.ImageStitch
import com.ztools.app.tools.qrcode.data.ImageSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 图片拼接的 ViewModel：选多张图 → 按方向拼成一张 → 保存到相册。 */
class StitchViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext

    private val _images = MutableStateFlow<List<Bitmap>>(emptyList())
    val images: StateFlow<List<Bitmap>> = _images.asStateFlow()

    private val _direction = MutableStateFlow(ImageStitch.Direction.HORIZONTAL)
    val direction: StateFlow<ImageStitch.Direction> = _direction.asStateFlow()

    private val _gap = MutableStateFlow(0)
    val gap: StateFlow<Int> = _gap.asStateFlow()

    private val _result = MutableStateFlow<Bitmap?>(null)
    val result: StateFlow<Bitmap?> = _result.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun setDirection(value: ImageStitch.Direction) {
        _direction.value = value
    }

    fun setGap(value: Int) {
        _gap.value = value.coerceIn(0, 20)
    }

    fun addUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            var outOfMemory = false
            val decoded = uris.mapNotNull { uri ->
                val result = runCatching { decodeFullSize(uri) }
                if (result.exceptionOrNull() is OutOfMemoryError) outOfMemory = true
                result.getOrNull()
            }
            if (outOfMemory) _messages.emit("图片太大，内存不足")
            else if (decoded.size < uris.size) _messages.emit("有 ${uris.size - decoded.size} 张图读不出来，已跳过")
            _images.value = _images.value + decoded
            _result.value = null
        }
    }

    fun removeAt(index: Int) {
        val list = _images.value.toMutableList()
        if (index in list.indices) {
            list.removeAt(index).recycle()
            _images.value = list
            _result.value = null
        }
    }

    fun clearAll() {
        _images.value.forEach { it.recycle() }
        _images.value = emptyList()
        _result.value = null
    }

    fun generate() {
        val images = _images.value
        if (images.size < 2) return
        viewModelScope.launch(Dispatchers.Default) {
            _busy.value = true
            try {
                val sizes = images.map { ImageStitch.Size(it.width, it.height) }
                val layout = ImageStitch.layout(sizes, _direction.value, _gap.value)
                    ?: throw IllegalStateException("至少选 2 张图")
                val out = Bitmap.createBitmap(layout.output.width, layout.output.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(Color.WHITE)
                images.forEachIndexed { index, bitmap ->
                    val p = layout.placements[index]
                    canvas.drawBitmap(bitmap, null, android.graphics.Rect(p.x, p.y, p.x + p.width, p.y + p.height), null)
                }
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
                ImageSaver.saveToGallery(appContext, bitmap, "stitch_${System.currentTimeMillis()}")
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
