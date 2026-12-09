package com.ztools.app.tools.qrcode.logic

import com.google.zxing.BinaryBitmap
import com.google.zxing.ChecksumException
import com.google.zxing.DecodeHintType
import com.google.zxing.FormatException
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * 灰度图 → 文本(基于 ZXing,纯离线)。输入是 [LuminanceSource],
 * 所以相机帧、相册图片、单元测试里的合成图都走同一条识别路径。
 */
object QrDecoder {
    enum class Effort {
        /** 只用一种二值化方式,给相机逐帧识别用,速度优先。 */
        QUICK,

        /** 依次尝试多种二值化方式和反色,给相册图片用,成功率优先。 */
        THOROUGH,
    }

    sealed interface Outcome {
        data class Found(val text: String) : Outcome

        /** 没有发现二维码。 */
        data object NotFound : Outcome

        /** 发现了二维码的定位图案,但纠错后仍然读不出内容(太模糊或已损坏)。 */
        data object Unreadable : Outcome
    }

    private val hints: Map<DecodeHintType, Any> = mapOf(DecodeHintType.TRY_HARDER to true)

    fun decode(source: LuminanceSource, effort: Effort = Effort.THOROUGH): Outcome {
        var sawDamagedCode = false
        for (candidate in candidates(source, effort)) {
            try {
                val text = QRCodeReader().decode(candidate, hints).text
                if (!text.isNullOrEmpty()) return Outcome.Found(text)
            } catch (e: ReaderException) {
                if (e is ChecksumException || e is FormatException) sawDamagedCode = true
            } catch (e: RuntimeException) {
                // ZXing 对极少数畸形图像可能抛出运行时异常,当作这一种方式失败,继续下一种
            }
        }
        return if (sawDamagedCode) Outcome.Unreadable else Outcome.NotFound
    }

    private fun candidates(source: LuminanceSource, effort: Effort): Sequence<BinaryBitmap> = sequence {
        yield(BinaryBitmap(HybridBinarizer(source)))
        if (effort == Effort.THOROUGH) {
            yield(BinaryBitmap(GlobalHistogramBinarizer(source)))
            val inverted = invertedCopy(source)
            yield(BinaryBitmap(HybridBinarizer(inverted)))
            yield(BinaryBitmap(GlobalHistogramBinarizer(inverted)))
        }
    }

    /** 反色(深底浅码)。自己复制一份亮度数据,只依赖 ZXing 最稳定的 API。 */
    private fun invertedCopy(source: LuminanceSource): LuminanceSource {
        val original = source.matrix
        val width = source.width
        val height = source.height
        val inverted = ByteArray(original.size)
        for (i in original.indices) {
            inverted[i] = (255 - (original[i].toInt() and 0xFF)).toByte()
        }
        return PlanarYUVLuminanceSource(inverted, width, height, 0, 0, width, height, false)
    }
}
