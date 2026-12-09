package com.ztools.app.tools.watermark

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ztools.app.tools.qrcode.data.ImageSaver
import com.ztools.app.tools.watermark.logic.Watermark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 图片水印的 ViewModel：选一张图 → 文字水印平铺满整张图 → 保存到相册。
 * 做法照只音 WatermarkView：文字绕图中心旋转（默认 -30°），砖缝式平铺；
 * 透明度 0-255（默认 125）、角度 0-360（默认 30）、大小 5-50（默认 20）、间距 0-10（默认 4）。
 * 不加粗、不加阴影，和只音一样只靠透明度。
 */
class WatermarkViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext

    private val _source = MutableStateFlow<Bitmap?>(null)
    val source: StateFlow<Bitmap?> = _source.asStateFlow()

    private val _text = MutableStateFlow("")
    val text: StateFlow<String> = _text.asStateFlow()

    /** 透明度 0-255，默认 125（只音 seekbar1 的默认值）。 */
    private val _alpha = MutableStateFlow(125)
    val alpha: StateFlow<Int> = _alpha.asStateFlow()

    /** 角度 0-360，默认 30；生成时按 -30° 旋转（只音 seekbar2 取负值）。 */
    private val _angle = MutableStateFlow(30)
    val angle: StateFlow<Int> = _angle.asStateFlow()

    /** 大小 5-50，默认 20（只音 seekbar3 的默认值）。 */
    private val _size = MutableStateFlow(20)
    val size: StateFlow<Int> = _size.asStateFlow()

    /** 间距 0-10，默认 4（只音 seekbar4 的默认值，横纵同值）。 */
    private val _spacing = MutableStateFlow(4)
    val spacing: StateFlow<Int> = _spacing.asStateFlow()

    /** 水印文字颜色，默认白色（用丰富的选色弹窗选）。 */
    private val _textColorArgb = MutableStateFlow(0xFFFFFFFF.toInt())
    val textColorArgb: StateFlow<Int> = _textColorArgb.asStateFlow()

    private val _result = MutableStateFlow<Bitmap?>(null)
    val result: StateFlow<Bitmap?> = _result.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun setText(value: String) {
        _text.value = value
    }

    /** 清空水印文字并收起已生成的结果，避免留 stale 结果。 */
    fun clearText() {
        _text.value = ""
        _result.value = null
    }

    fun setAlpha(value: Int) {
        _alpha.value = value.coerceIn(0, 255)
    }

    fun setAngle(value: Int) {
        _angle.value = value.coerceIn(0, 360)
    }

    fun setSize(value: Int) {
        _size.value = value.coerceIn(5, 50)
    }

    fun setSpacing(value: Int) {
        _spacing.value = value.coerceIn(0, 10)
    }

    fun setTextColor(argb: Int) {
        _textColorArgb.value = argb or (0xFF shl 24)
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
        val text = _text.value.trim()
        if (text.isEmpty()) return
        viewModelScope.launch(Dispatchers.Default) {
            _busy.value = true
            try {
                val out = bitmap.copy(Bitmap.Config.ARGB_8888, true)
                val canvas = Canvas(out)
                val textSize = Watermark.textSizePx(_size.value.toFloat(), bitmap.width)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.textSize = textSize
                    textAlign = Paint.Align.CENTER
                    color = _textColorArgb.value
                    alpha = _alpha.value
                }
                val bounds = Rect()
                paint.getTextBounds(text, 0, text.length, bounds)
                val stepX = Watermark.stepX(bounds.width().toFloat(), textSize, _spacing.value.toFloat())
                val stepY = Watermark.stepY(bounds.height().toFloat(), textSize, _spacing.value.toFloat())
                canvas.save()
                canvas.rotate(-_angle.value.toFloat(), bitmap.width / 2f, bitmap.height / 2f)
                for (tile in Watermark.tileGrid(bitmap.width, bitmap.height, stepX, stepY)) {
                    canvas.drawText(text, tile.x, tile.y, paint)
                }
                canvas.restore()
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
                ImageSaver.saveToGallery(appContext, bitmap, "watermark_${System.currentTimeMillis()}")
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
