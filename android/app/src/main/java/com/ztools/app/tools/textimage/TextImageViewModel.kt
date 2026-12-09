package com.ztools.app.tools.textimage

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ztools.app.tools.qrcode.data.ImageSaver
import com.ztools.app.tools.textimage.logic.TextImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 图片文字化的 ViewModel：选一张图 → 用文字铺满整张图 → 保存到相册。 */
class TextImageViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext

    private val _source = MutableStateFlow<Bitmap?>(null)
    val source: StateFlow<Bitmap?> = _source.asStateFlow()

    private val _text = MutableStateFlow("ZTOOLS")
    val text: StateFlow<String> = _text.asStateFlow()

    /** 字号（像素），默认 16。 */
    private val _fontSize = MutableStateFlow(16)
    val fontSize: StateFlow<Int> = _fontSize.asStateFlow()

    /** 图片文字化的底色，默认白色（用丰富的选色弹窗选）。 */
    private val _backgroundArgb = MutableStateFlow(0xFFFFFFFF.toInt())
    val backgroundArgb: StateFlow<Int> = _backgroundArgb.asStateFlow()

    private val _result = MutableStateFlow<Bitmap?>(null)
    val result: StateFlow<Bitmap?> = _result.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun setText(value: String) {
        _text.value = value
    }

    /** 清空铺图文字并收起已生成的结果，避免留 stale 结果。 */
    fun clearText() {
        _text.value = ""
        _result.value = null
    }

    fun setFontSize(value: Int) {
        // 最小 4px：只音的最小值就是 4，字越小格子越密，人像越像（8px 时五官会被一个格子吞掉）。
        _fontSize.value = value.coerceIn(4, 40)
    }

    fun setBackgroundColor(argb: Int) {
        _backgroundArgb.value = argb or (0xFF shl 24)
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
        val text = _text.value
        if (text.isEmpty()) return
        viewModelScope.launch(Dispatchers.Default) {
            _busy.value = true
            try {
                val width = bitmap.width
                val height = bitmap.height
                val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(_backgroundArgb.value)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = _fontSize.value.toFloat()
                    style = Paint.Style.FILL
                }
                val fm = paint.fontMetrics
                val rowHeight = fm.descent - fm.ascent
                val baselineOffset = -fm.ascent
                val charWidth = paint.measureText(text[0].toString())
                val pixels = IntArray(width * height)
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                val cells = TextImage.cells(width, height, rowHeight, charWidth, text.length)
                for (cell in cells) {
                    paint.color = pixels[cell.sampleY * width + cell.sampleX]
                    canvas.drawText(
                        text[cell.charIndex].toString(),
                        cell.x,
                        cell.y + baselineOffset,
                        paint,
                    )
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
                ImageSaver.saveToGallery(appContext, bitmap, "textimage_${System.currentTimeMillis()}")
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
