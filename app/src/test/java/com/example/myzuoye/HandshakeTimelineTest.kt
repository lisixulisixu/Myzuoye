package com.example.myzuoye

import com.example.myzuoye.ui.HandshakeTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「握手光桥」时间轴的纯逻辑测试。
 *
 * 这段动画只有 1.4 秒，肉眼很难判断「节奏对不对」，所以把节奏变成数字钉死：
 * 什么时候该冲、什么时候该撞、什么时候该拉光带、什么时候结束。
 */
class HandshakeTimelineTest {

    @Test
    fun phasesAreInOrderAndDoNotOverlap() {
        assertTrue(HandshakeTimeline.APPROACH_MS < HandshakeTimeline.IMPACT_MS)
        assertTrue(HandshakeTimeline.IMPACT_MS < HandshakeTimeline.TOTAL_MS)
    }

    @Test
    fun approachRunsFromZeroToOne() {
        assertEquals(0f, HandshakeTimeline.approach(0), 0.001f)
        assertTrue(HandshakeTimeline.approach(120) in 0.45f..0.55f)
        assertEquals(1f, HandshakeTimeline.approach(HandshakeTimeline.APPROACH_MS), 0.001f)
        // 撞上之后靠近进度就锁在 1，不会再往回退
        assertEquals(1f, HandshakeTimeline.approach(900), 0.001f)
    }

    @Test
    fun impactOnlyExistsAfterTheyMeet() {
        assertEquals(0f, HandshakeTimeline.impact(0), 0.001f)
        assertEquals(0f, HandshakeTimeline.impact(HandshakeTimeline.APPROACH_MS - 1), 0.001f)
        assertTrue(HandshakeTimeline.impact(430) in 0.45f..0.55f)
        assertEquals(1f, HandshakeTimeline.impact(HandshakeTimeline.IMPACT_MS), 0.001f)
    }

    @Test
    fun bandOnlyStartsAfterImpact() {
        assertEquals(0f, HandshakeTimeline.band(HandshakeTimeline.IMPACT_MS - 1), 0.001f)
        assertEquals(0f, HandshakeTimeline.band(HandshakeTimeline.IMPACT_MS), 0.001f)
        assertTrue(HandshakeTimeline.band(1010) in 0.45f..0.55f)
        assertEquals(1f, HandshakeTimeline.band(HandshakeTimeline.TOTAL_MS), 0.001f)
    }

    @Test
    fun finishesExactlyAtTotal() {
        assertFalse(HandshakeTimeline.finished(HandshakeTimeline.TOTAL_MS - 1))
        assertTrue(HandshakeTimeline.finished(HandshakeTimeline.TOTAL_MS))
        assertTrue(HandshakeTimeline.finished(HandshakeTimeline.TOTAL_MS + 500))
    }

    @Test
    fun fadeKeepsFullBrightnessThenFallsToZero() {
        assertEquals(1f, HandshakeTimeline.fade(0), 0.001f)
        assertEquals(1f, HandshakeTimeline.fade(HandshakeTimeline.IMPACT_MS), 0.001f)
        assertEquals(1f, HandshakeTimeline.fade(HandshakeTimeline.TOTAL_MS - 300L), 0.001f)
        assertTrue(HandshakeTimeline.fade(HandshakeTimeline.TOTAL_MS - 150L) in 0.45f..0.55f)
        assertEquals(0f, HandshakeTimeline.fade(HandshakeTimeline.TOTAL_MS), 0.001f)
        assertEquals(0f, HandshakeTimeline.fade(9999L), 0.001f)
    }

    @Test
    fun easingIsMonotonicAndAnchored() {
        assertEquals(0f, HandshakeTimeline.easeIn(0f), 0.001f)
        assertEquals(1f, HandshakeTimeline.easeIn(1f), 0.001f)
        assertEquals(0f, HandshakeTimeline.easeOut(0f), 0.001f)
        assertEquals(1f, HandshakeTimeline.easeOut(1f), 0.001f)

        // 缓入是「越来越快」：前半段走得比后半段少
        assertTrue(HandshakeTimeline.easeIn(0.5f) < 0.5f)
        // 缓出是「越来越慢」：前半段走得比后半段多
        assertTrue(HandshakeTimeline.easeOut(0.5f) > 0.5f)

        var last = -1f
        for (i in 0..20) {
            val v = HandshakeTimeline.easeIn(i / 20f)
            assertTrue("缓入必须单调不减", v >= last)
            last = v
        }
    }

    @Test
    fun progressIsClamped() {
        assertEquals(0f, HandshakeTimeline.progress(-100), 0.001f)
        assertEquals(1f, HandshakeTimeline.progress(99999), 0.001f)
    }
}
