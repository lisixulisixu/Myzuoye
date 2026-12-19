package com.example.myzuoye.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * 相机帧里的二维码识别（纯 JVM，只依赖 ZXing core，便于单测）。
 *
 * 传入的是相机 YUV_420_888 的 Y 平面（亮度）：一行一个字节，不需要先转 RGB，
 * 单帧解码省一半以上耗时；QR 检测靠三个定位点，旋转 90° 的帧也能认出来。
 */
object QrAnalyzer {

    private val hints = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)
    )

    /**
     * @param y 亮度平面，长度至少 width * height
     * @return 识别到的二维码文本；不是二维码 / 太糊 / 帧数据不完整时返回 null
     */
    fun decodeY(y: ByteArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || y.size < width * height) return null
        return runCatching {
            val source = PlanarYUVLuminanceSource(y, width, height, 0, 0, width, height, false)
            val reader = MultiFormatReader().apply { setHints(hints) }
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
        }.getOrNull()
    }
}
