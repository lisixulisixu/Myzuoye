package com.example.myzuoye.ui

/**
 * 「握手光桥」的时间轴。
 *
 * 连接成功的一瞬间放一次，1.4 秒后自己消失，不进常驻界面——这是刻意的：
 * 常驻特效看两天就腻，而且会跟背景、进度条抢注意力；一次性特效反而每次都值钱。
 *
 * 三段：
 * - 0 ~ 240ms   两道光线从屏幕左右边缘相向冲进来（加速，撞上才有劲）
 * - 240 ~ 620ms 对撞：两层冲击波向外扩、八颗碎光四散、中心亮斑收缩
 * - 620 ~ 1400ms 光带从中心拉开到整屏宽，末尾 300ms 整体淡出
 *
 * 全部是纯函数，方便单测把节奏钉死；真正的绘制在 [HandshakeBridgeView]。
 */
object HandshakeTimeline {

    /** 光线冲到中心耗时 */
    const val APPROACH_MS = 240L

    /** 冲击波结束、光带开始的时间点 */
    const val IMPACT_MS = 620L

    /** 整段特效时长 */
    const val TOTAL_MS = 1400L

    /** 整体进度 0..1 */
    fun progress(elapsedMs: Long): Float =
        (elapsedMs.toFloat() / TOTAL_MS).coerceIn(0f, 1f)

    /** 靠近阶段 0..1，对撞后固定 1 */
    fun approach(elapsedMs: Long): Float =
        (elapsedMs.toFloat() / APPROACH_MS).coerceIn(0f, 1f)

    /** 冲击波 0..1，对撞之前是 0 */
    fun impact(elapsedMs: Long): Float =
        ((elapsedMs - APPROACH_MS).toFloat() / (IMPACT_MS - APPROACH_MS)).coerceIn(0f, 1f)

    /** 光带 0..1，对撞结束前是 0 */
    fun band(elapsedMs: Long): Float =
        ((elapsedMs - IMPACT_MS).toFloat() / (TOTAL_MS - IMPACT_MS)).coerceIn(0f, 1f)

    /** 播完了没有 */
    fun finished(elapsedMs: Long): Boolean = elapsedMs >= TOTAL_MS

    /**
     * 整体透明度：最后 300ms 淡出。
     *
     * 不做「越来越淡」是因为前面两段需要满亮度才有冲击力；
     * 只有收尾需要软着陆，硬切会像画面闪了一下。
     */
    fun fade(elapsedMs: Long): Float {
        val fadeStart = TOTAL_MS - 300L
        if (elapsedMs <= fadeStart) return 1f
        return (1f - (elapsedMs - fadeStart).toFloat() / 300f).coerceIn(0f, 1f)
    }

    /** 加速冲进来：t² 前段慢、后段快 */
    fun easeIn(t: Float): Float = t * t

    /** 快速展开再收尾：1-(1-t)³ */
    fun easeOut(t: Float): Float {
        val k = 1f - t.coerceIn(0f, 1f)
        return 1f - k * k * k
    }
}
