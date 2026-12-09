package com.ztools.app.tools.imagecolor

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.palette.graphics.Palette
import com.ztools.app.tools.imagecolor.logic.ThemeColor
import com.ztools.app.tools.imagecolor.logic.ThemeColor.ThemeSwatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 图片主题色：选一张图，用 androidx.palette.Palette 取主色/活力色/柔和色。
 * 原版（只音 ImageColorActivity）用的就是 Palette，包内有 palette 23 个类。
 * 取色在后台线程跑，结果按像素占比从多到少排。
 */
class ImageColorViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext

    private val _bitmap = MutableStateFlow<Bitmap?>(null)
    val bitmap: StateFlow<Bitmap?> = _bitmap.asStateFlow()

    private val _swatches = MutableStateFlow<List<ThemeSwatch>>(emptyList())
    val swatches: StateFlow<List<ThemeSwatch>> = _swatches.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun setImage(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { decodeFullSize(uri) }
            val bitmap = result.getOrNull()
            if (bitmap == null) {
                if (result.exceptionOrNull() is OutOfMemoryError) _messages.emit("图片太大，内存不足")
                else _messages.emit("图片读取失败，换一张试试")
                return@launch
            }
            _bitmap.value = bitmap
            extractColors(bitmap)
        }
    }

    private fun extractColors(bitmap: Bitmap) {
        viewModelScope.launch(Dispatchers.Default) {
            _busy.value = true
            try {
                val palette = Palette.from(bitmap).generate()
                val found = listOfNotNull(
                    palette.vibrantSwatch?.let { ThemeSwatch("活力色", ThemeColor.formatHex(it.rgb), it.population) },
                    palette.darkVibrantSwatch?.let { ThemeSwatch("深活力色", ThemeColor.formatHex(it.rgb), it.population) },
                    palette.lightVibrantSwatch?.let { ThemeSwatch("浅活力色", ThemeColor.formatHex(it.rgb), it.population) },
                    palette.mutedSwatch?.let { ThemeSwatch("柔和色", ThemeColor.formatHex(it.rgb), it.population) },
                    palette.darkMutedSwatch?.let { ThemeSwatch("深柔和色", ThemeColor.formatHex(it.rgb), it.population) },
                    palette.lightMutedSwatch?.let { ThemeSwatch("浅柔和色", ThemeColor.formatHex(it.rgb), it.population) },
                    palette.dominantSwatch?.let { ThemeSwatch("主色", ThemeColor.formatHex(it.rgb), it.population) },
                ).distinctBy { it.hex }
                _swatches.value = ThemeColor.rankSwatches(found)
                if (found.isEmpty()) _messages.emit("这张图取不到主题色，换一张试试")
            } catch (e: Exception) {
                _messages.emit("取色失败：${e.message ?: "未知错误"}")
            } finally {
                _busy.value = false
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
