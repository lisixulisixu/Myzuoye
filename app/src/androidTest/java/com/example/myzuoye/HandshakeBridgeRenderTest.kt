package com.example.myzuoye

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.myzuoye.ui.HANDSHAKE_FOCUS_Y
import com.example.myzuoye.ui.HandshakeBridgeView
import com.example.myzuoye.ui.HandshakeTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 「握手光桥」的离屏渲染验收。
 *
 * 一次性特效只有 1.4 秒，真机上很难截图取证，所以这里把时间轴钉在几个关键帧上
 * 直接画到 Bitmap：冲到一半、刚撞上、光带拉开、已经结束。
 * 既断言「该亮的地方真的亮了」（不是空图），也把 PNG 导出来供人工看构图。
 */
@RunWith(AndroidJUnit4::class)
class HandshakeBridgeRenderTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val width = 1080
    private val height = 2000

    /** 视觉中心：直接取被测算法的值，改了位置测试自动跟上 */
    private val cy = (height * HANDSHAKE_FOCUS_Y).toInt()

    private fun renderAt(elapsedMs: Long): Bitmap {
        val view = HandshakeBridgeView(context)
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        view.debugPose(elapsedMs)

        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        return bmp
    }

    private fun litPixels(bmp: Bitmap): Int {
        var n = 0
        for (y in 0 until bmp.height step 2) {
            for (x in 0 until bmp.width step 2) {
                if (Color.alpha(bmp.getPixel(x, y)) > 16) n++
            }
        }
        return n
    }

    /** 中心行上被点亮的像素，按 x 排好，用来判断光带铺开多宽 */
    private fun litOnRow(bmp: Bitmap, y: Int): List<Int> {
        val xs = mutableListOf<Int>()
        for (x in 0 until bmp.width) {
            if (Color.alpha(bmp.getPixel(x, y)) > 16) xs.add(x)
        }
        return xs
    }

    @Test
    fun approachFrameHasLightOnBothSides() {
        val bmp = renderAt(120)
        val xs = litOnRow(bmp, cy)
        val half = width / 2
        assertTrue("左侧没有光点：${xs.take(5)}", xs.any { it < half / 2 })
        assertTrue("右侧没有光点：${xs.takeLast(5)}", xs.any { it > half + half / 2 })
        bmp.recycle()
    }

    @Test
    fun impactFrameDrawsExpandingRing() {
        val bmp = renderAt(430)
        val cx = width / 2
        // 沿中心行往两侧扫，ring 在某个距离上应该是亮的
        var hit = false
        for (offset in 100 until 400 step 4) {
            val left = Color.alpha(bmp.getPixel(cx - offset, cy))
            if (left > 16) hit = true
        }
        assertTrue("冲击波没画出来（中心两侧 100~400px 全是空的）", hit)
        bmp.recycle()
    }

    @Test
    fun bandFrameSpansMostOfTheWidth() {
        val bmp = renderAt(900)
        val xs = litOnRow(bmp, cy)
        assertTrue("光带没铺开：只有 ${xs.size} 个亮点", xs.size > width / 2)
        // 光带是左右对称的：两端都应该落在画面内，且越过中心
        assertTrue("光带没到左边", xs.first() < width / 4)
        assertTrue("光带没到右边", xs.last() > width * 3 / 4)
        bmp.recycle()
    }

    @Test
    fun finishedFrameIsCompletelyTransparent() {
        val bmp = renderAt(HandshakeTimeline.TOTAL_MS)
        assertEquals("播完应该一点都不剩", 0, litPixels(bmp))
        bmp.recycle()
    }

    @Test
    fun neverFloodsTheScreen() {
        // 特效是「一道光」，不该变成整屏洗白：最亮的一帧也只覆盖小部分面积
        val bmp = renderAt(900)
        val lit = litPixels(bmp)
        val total = (width / 2) * (height / 2)
        assertTrue("亮面太大，像整屏闪白：$lit/$total", lit < total / 6)
        bmp.recycle()
    }

    @Test
    fun exportsKeyFrames() {
        val dir = File(context.filesDir, "handshake_preview").apply { mkdirs() }
        listOf(120L, 320L, 430L, 900L, 1300L).forEach { t ->
            val bmp = renderAt(t)
            File(dir, "frame_$t.png").outputStream().use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bmp.recycle()
        }
        assertTrue(File(dir, "frame_900.png").length() > 5_000)
    }
}
