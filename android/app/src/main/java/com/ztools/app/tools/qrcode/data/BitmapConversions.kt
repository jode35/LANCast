package com.ztools.app.tools.qrcode.data

import android.graphics.Bitmap
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.BitMatrix

/** ZXing 的矩阵 → ARGB 像素。默认黑码白底,前景色可调整,背景保持纯白。 */
fun BitMatrix.toArgbPixels(
    foregroundColor: Int = 0xFF000000.toInt(),
    backgroundColor: Int = 0xFFFFFFFF.toInt(),
): IntArray {
    val w = width
    val h = height
    val pixels = IntArray(w * h)
    for (y in 0 until h) {
        val offset = y * w
        for (x in 0 until w) {
            pixels[offset + x] = if (get(x, y)) foregroundColor else backgroundColor
        }
    }
    return pixels
}

/** QR 矩阵转为不带透明通道的 PNG 位图。 */
fun BitMatrix.toBitmap(
    foregroundColor: Int = 0xFF000000.toInt(),
    backgroundColor: Int = 0xFFFFFFFF.toInt(),
): Bitmap {
    val pixels = toArgbPixels(foregroundColor, backgroundColor)
    val w = width
    val h = height
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
}

/**
 * 位图 → 亮度数据。逐行读取像素,只额外占用 宽×高 字节,比一次性取出整张 Int 数组省内存。
 * 带透明度的像素按"垫在白纸上"处理,所以透明底的二维码 PNG 也能识别。
 */
fun Bitmap.toLuminanceSource(): LuminanceSource {
    val w = width
    val h = height
    val luminance = ByteArray(w * h)
    val row = IntArray(w)
    for (y in 0 until h) {
        getPixels(row, 0, w, 0, y, w, 1)
        val base = y * w
        for (x in 0 until w) {
            val p = row[x]
            val alpha = p ushr 24
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            // 整数近似 0.299R + 0.587G + 0.114B
            var l = (306 * r + 601 * g + 117 * b) shr 10
            if (alpha < 255) {
                l = (l * alpha + 255 * (255 - alpha)) / 255
            }
            luminance[base + x] = l.toByte()
        }
    }
    return PlanarYUVLuminanceSource(luminance, w, h, 0, 0, w, h, false)
}
