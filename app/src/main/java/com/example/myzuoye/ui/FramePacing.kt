package com.example.myzuoye.ui

/**
 * 背景类动画的帧率门控。
 *
 * 为什么需要：主界面底部有一层 20 秒一个周期的流动背景，顶部还有一帧一画的光点封面。
 * 这两个动画都「慢」，但之前是跟着 60Hz 满帧跑的 —— 实测待机界面（什么都没做）
 * 10 秒渲染 619 帧、CPU 占 52~62%，纯粹是给装饰性动画烧电。
 *
 * 30fps 对这类慢速流动在视觉上分辨不出来（每帧位移只有原来的 1/2，单帧位移本来就
 * 不到 1px），但渲染次数直接砍半。玩法里的小游戏（`PixelRunnerView`）不参与，
 * 它的操作手感需要满帧。
 */
object FramePacing {

    /** 目标帧率 */
    const val TARGET_FPS = 30

    /** 两帧之间至少要隔多久（纳秒） */
    const val INTERVAL_NS = 1_000_000_000L / TARGET_FPS

    /**
     * 判定容差。
     *
     * 60Hz 上「每两帧画一次」的距离是 2 × 16.667ms = 33.333332ms，
     * 比 [INTERVAL_NS]（33.333333ms）正好少 1 纳秒 —— 严格比较会判成「还没到」，
     * 于是隔三帧才画，实际掉到 20fps。留 2ms 容差，既不会把 45fps 放进来，
     * 也不会被这种整数取整误差骗到。
     */
    const val SLACK_NS = 2_000_000L

    /**
     * 这一帧该不该真的画。
     *
     * `nowNanos` 用 Choreographer 的 frameTimeNanos（System.nanoTime 基准），
     * `lastDrawnNanos` 是上一次真正画完的时间点。跳过的帧只重新排队，
     * 不推进动画相位、也不 invalidate —— 省下的正是渲染本身。
     */
    fun due(nowNanos: Long, lastDrawnNanos: Long): Boolean =
        nowNanos - lastDrawnNanos >= INTERVAL_NS - SLACK_NS
}
