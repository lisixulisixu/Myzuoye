package com.example.myzuoye

import com.example.myzuoye.ui.FramePacing
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 帧率门控的纯逻辑测试。
 *
 * 这里的价值是把「30fps 到底是什么节奏」钉死：60Hz 屏幕上应该是「画一帧、跳一帧」，
 * 而不是每帧都画（那就是 60fps，省电优化就白做了），也不能跳太多（会卡成 PPT）。
 */
class FramePacingTest {

    private val vsync60 = 1_000_000_000L / 60      // 16.67ms
    private val vsync120 = 1_000_000_000L / 120    // 8.33ms

    @Test
    fun firstFrameAfterIdleDraws() {
        // lastDrawn 是很久以前（刚启动/刚从后台回来）：第一帧必须立刻画
        assertTrue(FramePacing.due(1_000_000_000L, 0L))
        // 而循环刚启动时间戳几乎相同的那一帧，等下一个周期再画就行，不必抢跑
        assertFalse(FramePacing.due(123L, 0L))
    }

    @Test
    fun skipsEveryOtherVsyncOn60Hz() {
        var last = 0L
        val drawn = mutableListOf<Long>()
        // 模拟 6 秒（360 帧 vsync），统计真正画了几帧
        for (i in 1..360) {
            val now = i * vsync60
            if (FramePacing.due(now, last)) {
                drawn.add(now)
                last = now
            }
        }
        // 6 秒 × 30fps ≈ 180 帧，允许 ±5 的舍入误差
        assertTrue("6 秒画了 ${drawn.size} 帧，期望约 180", drawn.size in 175..185)
        // 相邻两帧必须隔至少一个目标周期（含容差），不能出现「连画两帧」把 30fps 变成 45fps
        drawn.zipWithNext().forEach { (a, b) ->
            assertTrue(
                "相邻两帧只隔了 ${(b - a) / 1_000_000}ms",
                b - a >= FramePacing.INTERVAL_NS - FramePacing.SLACK_NS
            )
        }
    }

    @Test
    fun stillCapsOn120HzDisplay() {
        var last = 0L
        var count = 0
        for (i in 1..1200) { // 10 秒
            val now = i * vsync120
            if (FramePacing.due(now, last)) {
                count++
                last = now
            }
        }
        assertTrue("120Hz 上 10 秒画了 $count 帧，期望约 300", count in 295..305)
    }

    @Test
    fun longStallDoesNotSwallowNextFrame() {
        // 主线程卡了 500ms：卡完的第一帧必须立刻画出来，不能因为「没到间隔」继续跳过
        val last = 1_000_000_000L
        assertTrue(FramePacing.due(last + 500_000_000L, last))
    }

    @Test
    fun justUnderIntervalIsSkipped() {
        val last = 5_000_000_000L
        // 容差之外还差一点：继续跳过
        assertFalse(FramePacing.due(last + FramePacing.INTERVAL_NS - FramePacing.SLACK_NS - 1, last))
        // 正好进入容差窗口：开始画
        assertTrue(FramePacing.due(last + FramePacing.INTERVAL_NS - FramePacing.SLACK_NS, last))
    }
}
