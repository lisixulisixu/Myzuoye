package com.example.myzuoye

import com.example.myzuoye.scan.QrAnalyzer
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 相机扫码的帧识别逻辑（把 QR 矩阵当成相机 Y 平面喂进去）。
 *
 * 真实相机帧是横向的（后摄 sensor 90°），这里直接构造旋转过的 Y 平面，
 * 保证横躺的码也能认出来。
 */
class QrAnalyzerTest {

    /** 用 ZXing 生成一张二维码，转成「白底黑码」的 Y 平面（0 黑 / 255 白） */
    private fun qrY(content: String, size: Int): ByteArray {
        val matrix = QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            size,
            size,
            mapOf(EncodeHintType.MARGIN to 2)
        )
        val y = ByteArray(size * size) { 255.toByte() }
        for (yy in 0 until size) {
            for (xx in 0 until size) {
                if (matrix.get(xx, yy)) y[yy * size + xx] = 0
            }
        }
        return y
    }

    /** 顺时针旋转 90° */
    private fun rotate90(src: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size * size)
        for (yy in 0 until size) {
            for (xx in 0 until size) {
                out[xx * size + (size - 1 - yy)] = src[yy * size + xx]
            }
        }
        return out
    }

    @Test
    fun decodesShareLinkFromYPlane() {
        val text = "wfshare://192.168.1.23:8988?c=1234"
        assertEquals(text, QrAnalyzer.decodeY(qrY(text, 360), 360, 360))
    }

    @Test
    fun decodesRotatedCameraFrame() {
        val text = "wfshare://10.0.2.16:8988"
        val size = 360
        val rotated = rotate90(qrY(text, size), size)
        assertEquals(text, QrAnalyzer.decodeY(rotated, size, size))
    }

    @Test
    fun ignoresBlankFrameAndBadInput() {
        // 纯白帧（没对准二维码）：不能把空白当结果
        assertNull(QrAnalyzer.decodeY(ByteArray(100 * 100) { 255.toByte() }, 100, 100))
        // 数据长度不够：安全返回 null，不能越界
        assertNull(QrAnalyzer.decodeY(ByteArray(10), 100, 100))
        assertNull(QrAnalyzer.decodeY(ByteArray(0), 0, 0))
    }
}
