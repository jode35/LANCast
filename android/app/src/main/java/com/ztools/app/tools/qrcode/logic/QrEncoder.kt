package com.ztools.app.tools.qrcode.logic

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.WriterException
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * 文本/链接 → 标准 QR Code(基于 ZXing,纯离线)。
 *
 * - 保留深色码点 + 白色底的识别语义,四周至少 4 个模块的留白(QR 规范要求的 quiet zone)。
 * - 含中文等非 ASCII 字符时,明确声明 UTF-8 字符集;纯 ASCII(典型的网址)不写字符集声明,
 *   这样码里就是最朴素的字节流,几乎所有扫码软件都能读。
 * - 先用纠错等级 M(扫码更稳),装不下再退到 L(容量更大);都装不下才提示"太长"。
 */
object QrEncoder {
    /** QR 规范规定的最小留白,单位:模块。 */
    const val QUIET_ZONE_MODULES = 4

    /** 固定输出为2048×2048像素。 */
    const val DEFAULT_IMAGE_SIZE = 2048
    /** 应用界面仅提供2048×2048像素，不再选择其他尺寸。 */
    val IMAGE_SIZES = listOf(DEFAULT_IMAGE_SIZE)

    sealed interface Result {
        /** [content] 是去掉首尾空白后真正编码进二维码的内容。 */
        data class Success(val content: String, val matrix: BitMatrix) : Result

        data object Empty : Result

        data class TooLong(val byteLength: Int) : Result

        data object Failed : Result
    }

    fun utf8ByteLength(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    fun encode(input: String, imageSize: Int = DEFAULT_IMAGE_SIZE): Result {
        val content = input.trim()
        if (content.isEmpty()) return Result.Empty

        var dataTooBig = false
        for (level in listOf(ErrorCorrectionLevel.M, ErrorCorrectionLevel.L)) {
            try {
                val matrix = QRCodeWriter().encode(
                    content,
                    BarcodeFormat.QR_CODE,
                    imageSize,
                    imageSize,
                    hintsFor(content, level),
                )
                return Result.Success(content, matrix)
            } catch (e: WriterException) {
                // ZXing 在内容超出该纠错等级的最大容量时抛出 WriterException("Data too big")
                dataTooBig = true
            } catch (e: IllegalArgumentException) {
                return Result.Failed
            }
        }
        return if (dataTooBig) Result.TooLong(utf8ByteLength(content)) else Result.Failed
    }

    private fun hintsFor(content: String, level: ErrorCorrectionLevel): Map<EncodeHintType, Any> {
        val hints = HashMap<EncodeHintType, Any>()
        hints[EncodeHintType.ERROR_CORRECTION] = level
        hints[EncodeHintType.MARGIN] = QUIET_ZONE_MODULES
        if (content.any { it.code > 0x7F }) {
            hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
        }
        return hints
    }
}
