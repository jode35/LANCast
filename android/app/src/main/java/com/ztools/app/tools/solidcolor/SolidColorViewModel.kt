package com.ztools.app.tools.solidcolor

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ztools.app.tools.qrcode.data.ImageSaver
import com.ztools.app.tools.solidcolor.logic.SolidColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 纯色图制作的 ViewModel：选颜色和尺寸 → 生成纯色图 → 保存到相册。 */
class SolidColorViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext

    data class SizePreset(val label: String, val width: Int, val height: Int)

    val presets = listOf(
        SizePreset("正方形 1080×1080", 1080, 1080),
        SizePreset("横屏 1920×1080", 1920, 1080),
        SizePreset("竖屏 1080×1920", 1080, 1920),
        SizePreset("头像 512×512", 512, 512),
        SizePreset("手机壁纸 1080×2048", 1080, 2048),
    )

    private val _color = MutableStateFlow(0xFF2196F3.toInt())
    val color: StateFlow<Int> = _color.asStateFlow()

    private val _hexInput = MutableStateFlow("#2196F3")
    val hexInput: StateFlow<String> = _hexInput.asStateFlow()

    private val _width = MutableStateFlow(1080)
    val width: StateFlow<Int> = _width.asStateFlow()

    private val _height = MutableStateFlow(1080)
    val height: StateFlow<Int> = _height.asStateFlow()

    private val _result = MutableStateFlow<Bitmap?>(null)
    val result: StateFlow<Bitmap?> = _result.asStateFlow()

    /** 生成结果实际用的颜色：改参数不再清掉结果，所以标签要记生成时的颜色，不能用当前颜色。 */
    private val _resultColor = MutableStateFlow<Int?>(null)
    val resultColor: StateFlow<Int?> = _resultColor.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** 选色弹窗确认后直接改颜色（同时同步色值输入框）。 */
    fun setColor(argb: Int) {
        _color.value = argb or (0xFF shl 24)
        _hexInput.value = SolidColor.toHex(_color.value)
    }

    fun setHexInput(value: String) {
        _hexInput.value = value
        SolidColor.parseHex(value)?.let { _color.value = it }
    }

    fun setChannel(channel: Int, value: Int) {
        // channel: 0=R, 1=G, 2=B
        val c = _color.value
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        _color.value = 0xFF000000.toInt() or
            ((if (channel == 0) value else r) shl 16) or
            ((if (channel == 1) value else g) shl 8) or
            (if (channel == 2) value else b)
        _hexInput.value = SolidColor.toHex(_color.value)
    }

    fun applyPreset(preset: SizePreset) {
        _width.value = preset.width
        _height.value = preset.height
    }

    fun setWidth(value: String) {
        value.toIntOrNull()?.let { _width.value = SolidColor.clampSide(it) }
    }

    fun setHeight(value: String) {
        value.toIntOrNull()?.let { _height.value = SolidColor.clampSide(it) }
    }

    fun generate() {
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val w = SolidColor.clampSide(_width.value)
                val h = SolidColor.clampSide(_height.value)
                val pixels = SolidColor.makePixels(w, h, _color.value)
                val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                out.setPixels(pixels, 0, w, 0, 0, w, h)
                _resultColor.value = _color.value
                _result.value = out
            } catch (e: OutOfMemoryError) {
                _messages.emit("尺寸太大，内存不够，换小一点的尺寸")
            } catch (e: Exception) {
                _messages.emit("生成失败：${e.message ?: "未知错误"}")
            }
        }
    }

    fun saveResult() {
        val bitmap = _result.value ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                ImageSaver.saveToGallery(appContext, bitmap, "solid_${System.currentTimeMillis()}")
                _messages.emit("已保存到相册 Pictures/瞬流")
            } catch (e: Exception) {
                _messages.emit("保存失败：${e.message ?: "未知错误"}")
            }
        }
    }
}
