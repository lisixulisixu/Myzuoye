package com.example.myzuoye.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.provider.Settings
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 特效的视觉中心高度比例。
 *
 * 定 0.36 而不是屏幕正中：正中那一行正好压着「断开 / 玩游戏」两个按钮，
 * 光带扫过去会把按钮文字洗白；0.36 落在四步进度条和按钮之间的空档里，
 * 既有存在感又不影响读数。
 */
internal const val HANDSHAKE_FOCUS_Y = 0.36f

/**
 * 「握手光桥」：通道建立成功那一瞬的一次性特效。
 *
 * 为什么做这个：连接成功是这款应用最值得庆祝的一帧，但之前只有一行文字从
 * 「正在连接」变成「已连接」。这里把「两台手机点对点对上了」这件事演出来——
 * 两道光线从屏幕两侧冲进来撞在一起，迸出冲击波与碎光，然后拉出一条光带。
 *
 * 几条约束（都在代码里落实了）：
 * - **一次性**：播完 1.4 秒自己停掉帧循环，不做常驻动画，所以这里保持 60fps 也不心疼；
 * - **不拦触摸**：View 不可点击也不获取焦点，事件照常落到下面的按钮上；
 * - **尊重无障碍**：系统关闭动画时直接不播，不做「减量版」；
 * - **零分配绘制**：Paint 与矩形预分配，光带渐变只在尺寸变化时重建。
 */
class HandshakeBridgeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private companion object {
        /** 光点半径（dp） */
        const val DOT_DP = 6f

        /** 光带核心线厚度（dp） */
        const val CORE_DP = 3f

        /** 光带柔光总高（dp） */
        const val HALO_DP = 30f

        /** 碎光数量 */
        const val SPARKS = 10

        /** 冲击波最大半径（占屏幕短边的比例） */
        const val RING_SPREAD = 0.34f

        val ACCENT = 0xFF60A5FA.toInt()
        val CORE = 0xFFBFDBFE.toInt()
        val CYAN = 0xFF22D3EE.toInt()
    }

    private val density = resources.displayMetrics.density

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val bandRect = RectF()

    /**
     * 光带的竖向渐变：中间亮、上下淡出。
     *
     * 只画一条圆角矩形的话，看起来就是一根 UI 分隔线；加了竖向衰减才像「一道光」。
     * 渐变只跟尺寸有关，所以在 [onSizeChanged] 里建一次，之后每帧只改 alpha。
     */
    private var beamShader: Shader? = null

    private var playing = false
    private var startNanos = 0L
    private var elapsedMs = 0L

    /** 系统关闭动画时不播（无障碍偏好） */
    private val animationsOff: Boolean by lazy {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!playing) return
            elapsedMs = (frameTimeNanos - startNanos) / 1_000_000L
            if (HandshakeTimeline.finished(elapsedMs)) {
                stop()
                return
            }
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    /** 播一次。正在播的时候再调用会被忽略，避免连点叠成两层 */
    fun play() {
        if (playing || animationsOff || !isAttachedToWindow) return
        playing = true
        elapsedMs = 0L
        startNanos = System.nanoTime()
        Choreographer.getInstance().postFrameCallback(frameCallback)
        invalidate()
    }

    fun stop() {
        if (!playing) return
        playing = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stop()
    }

    /**
     * 仅测试用：把时间轴钉在某一刻再绘制。
     *
     * 测试环境没有真实的帧时钟（也不该等 1.4 秒），这样能对「冲到一半」「刚撞上」
     * 「光带拉开」这些关键帧做确定性渲染验收。
     */
    internal fun debugPose(elapsedMs: Long) {
        playing = true
        this.elapsedMs = elapsedMs
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        val cy = h * HANDSHAKE_FOCUS_Y
        val halfH = HALO_DP * density / 2f
        beamShader = LinearGradient(
            0f, cy - halfH, 0f, cy + halfH,
            intArrayOf(0x0060A5FA, ACCENT, 0x0060A5FA),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!playing) return

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 和流动背景的视觉中心对齐，光带才会像「从画面里长出来」
        val cx = w / 2f
        val cy = h * HANDSHAKE_FOCUS_Y
        val fade = HandshakeTimeline.fade(elapsedMs)
        val shortSide = min(w, h)

        drawApproach(canvas, w, cx, cy, fade)
        drawImpact(canvas, cx, cy, shortSide, fade)
        drawBand(canvas, w, cx, cy, fade)
    }

    /**
     * 第一段：两道光线从屏幕外冲进来。
     *
     * 用 t² 缓动而不是线性：线性看着像匀速平移，缓入才有「被吸过去撞上」的力。
     */
    private fun drawApproach(canvas: Canvas, w: Float, cx: Float, cy: Float, fade: Float) {
        val k = HandshakeTimeline.approach(elapsedMs)
        if (k >= 1f) return

        val eased = HandshakeTimeline.easeIn(k)
        val leftX = -DOT_DP * density + (cx + DOT_DP * density) * eased
        val rightX = w + DOT_DP * density - (w + DOT_DP * density - cx) * eased
        if (leftX > cx || rightX < cx) return

        drawComet(canvas, leftX, cy, 1f, fade)
        drawComet(canvas, rightX, cy, -1f, fade)
    }

    /** 一颗光点 + 身后五级拖尾；方向 1 表示朝右飞，尾巴在左边 */
    private fun drawComet(canvas: Canvas, x: Float, y: Float, dir: Float, fade: Float) {
        val d = density
        for (i in 5 downTo 1) {
            val gap = DOT_DP * d * 1.9f * i
            trailPaint.color = ACCENT
            trailPaint.alpha = (((92 - i * 16) * fade).toInt()).coerceIn(6, 255)
            canvas.drawCircle(x - dir * gap, y, DOT_DP * d * (0.85f - i * 0.13f), trailPaint)
        }
        dotPaint.color = CORE
        dotPaint.alpha = (255 * fade).toInt()
        canvas.drawCircle(x, y, DOT_DP * d, dotPaint)
    }

    /**
     * 第二段：对撞。
     *
     * 两圈冲击波必须**错开半径**才对：同心且半径差得远的两圈会读成「靶心」，
     * 只有一快一慢、差半拍，才像「波推出去」。
     */
    private fun drawImpact(canvas: Canvas, cx: Float, cy: Float, shortSide: Float, fade: Float) {
        val k = HandshakeTimeline.impact(elapsedMs)
        if (k <= 0f || k >= 1f) return

        val d = density
        val maxR = shortSide * RING_SPREAD

        // 外圈：一开始就冲，扩张最快
        ringPaint.strokeWidth = 2.4f * d
        ringPaint.color = ACCENT
        ringPaint.alpha = ((1f - k) * 225 * fade).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, 18f * d + maxR * HandshakeTimeline.easeOut(k), ringPaint)

        // 内圈：慢半拍、最终也只到外圈的六成，两圈拉得开
        val k2 = ((k - 0.16f) / 0.84f).coerceIn(0f, 1f)
        if (k2 in 0.001f..0.999f) {
            ringPaint.strokeWidth = 1.8f * d
            ringPaint.alpha = ((1f - k2) * 170 * fade).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, 8f * d + maxR * 0.58f * HandshakeTimeline.easeOut(k2), ringPaint)
        }

        // 碎光：maxR 本身就是像素，别再乘一次 density（踩过这个坑，光点全飞出屏幕）
        for (i in 0 until SPARKS) {
            val angle = (Math.PI * 2 * i / SPARKS).toFloat() + 0.18f
            val dist = 26f * d + maxR * 1.12f * HandshakeTimeline.easeOut(k)
            sparkPaint.color = if (i % 3 == 0) CYAN else CORE
            sparkPaint.alpha = ((1f - k) * 225 * fade).toInt().coerceIn(0, 255)
            canvas.drawCircle(
                cx + cos(angle) * dist,
                cy + sin(angle) * dist,
                (3.4f - 2f * k) * d,
                sparkPaint
            )
        }

        // 中心：亮斑逐步收缩 + 两道横向短芒，横向元素让「撞击」有方向感
        dotPaint.color = CORE
        dotPaint.alpha = ((1f - k) * 235 * fade).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, (17f - 11f * k) * d, dotPaint)

        val flare = 62f * d * (1f - k)
        if (flare > 1f) {
            corePaint.color = CORE
            corePaint.alpha = ((1f - k) * 150 * fade).toInt().coerceIn(0, 255)
            bandRect.set(cx - flare, cy - 1.2f * d, cx + flare, cy + 1.2f * d)
            canvas.drawRoundRect(bandRect, 1.2f * d, 1.2f * d, corePaint)
        }
    }

    /**
     * 第三段：光带从中心拉开。
     *
     * 四层叠出「一道光」：竖向渐变柔光 → 细亮芯 → 两端光珠 → 珠子外的淡淡光晕。
     */
    private fun drawBand(canvas: Canvas, w: Float, cx: Float, cy: Float, fade: Float) {
        val b = HandshakeTimeline.band(elapsedMs)
        if (b <= 0f) return

        val d = density
        val half = w / 2f * HandshakeTimeline.easeOut(b)
        if (half < 1f) return
        val alpha = (255 * fade * (1f - 0.3f * b)).toInt().coerceIn(0, 255)
        val halfH = HALO_DP * d / 2f

        beamShader?.let { shader ->
            bandPaint.shader = shader
            bandPaint.alpha = (alpha * 0.8f).toInt().coerceIn(0, 255)
            canvas.drawRect(cx - half, cy - halfH, cx + half, cy + halfH, bandPaint)
            // 再套一层更宽的柔光：真机上单层渐变太薄，加宽之后才有「扫过屏幕」的存在感
            bandPaint.alpha = (alpha * 0.3f).toInt().coerceIn(0, 255)
            canvas.drawRect(cx - half, cy - halfH * 1.9f, cx + half, cy + halfH * 1.9f, bandPaint)
        }

        corePaint.color = CORE
        corePaint.alpha = alpha
        bandRect.set(cx - half, cy - CORE_DP * d / 2f, cx + half, cy + CORE_DP * d / 2f)
        canvas.drawRoundRect(bandRect, CORE_DP * d / 2f, CORE_DP * d / 2f, corePaint)

        // 两端：光珠 + 光晕，让光带看起来「有端点」而不是被裁断的矩形
        listOf(cx - half, cx + half).forEach { x ->
            trailPaint.color = ACCENT
            trailPaint.alpha = (alpha * 0.38f).toInt().coerceIn(0, 255)
            canvas.drawCircle(x, cy, 10f * d, trailPaint)
            dotPaint.color = Color.WHITE
            dotPaint.alpha = alpha
            canvas.drawCircle(x, cy, 3.6f * d, dotPaint)
        }
    }
}
