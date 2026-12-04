package com.aitv.launcher.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.abs
import kotlin.math.sin

/**
 * 桌面上那只浮动的小猫：一直轻轻跳，选中的时候弹一下并亮一圈。
 *
 * 画得尽量省：所有颜色/画笔/路径都是成员复用，坐标全部按 min(宽,高) 归一化，
 * 只在可见（attach 且 start）的时候跑动画，页面一切走就 stop。
 */
class FloatingCatView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val altPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val earPath = Path()
    private val tailPath = Path()
    private val tmpRect = RectF()

    private var animator: ValueAnimator? = null
    private var phase = 0f
    private var selected = false
    private var selectedAt = 0L

    init {
        isFocusable = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        // 小面积 + 硬件层：动画期间只是重绘这一张纹理，不影响下面的列表/视频
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    /** 被长按菜单键选中：亮圈 + 连跳两下 */
    fun select() {
        selected = true
        selectedAt = SystemClock.uptimeMillis()
        invalidate()
        postDelayed({ selected = false; invalidate() }, 900)
    }

    fun start() {
        if (animator != null) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun stop() {
        animator?.cancel()
        animator = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height).toFloat()
        if (s <= 0f) return
        val cx = width / 2f
        val groundY = height * 0.86f

        // 跳动：0 在落地、1 在最高点
        val beat = ((sin(2 * Math.PI * phase - Math.PI / 2) + 1) / 2).toFloat()
        val lift = -beat * s * 0.13f
        val sy = 1f + 0.07f * beat - 0.11f * (1f - beat)
        val sx = 1f / sy

        // 落地影子
        bodyPaint.color = Color.argb((46 * (1f - beat * 0.55f)).toInt(), 30, 34, 40)
        bodyPaint.style = Paint.Style.FILL
        canvas.drawOval(
            cx - s * 0.20f * (1f - beat * 0.25f),
            groundY - s * 0.035f,
            cx + s * 0.20f * (1f - beat * 0.25f),
            groundY + s * 0.035f,
            bodyPaint
        )

        if (selected) {
            // 选中光圈
            val since = SystemClock.uptimeMillis() - selectedAt
            val fade = (1f - since / 900f).coerceIn(0f, 1f)
            linePaint.color = Color.argb((150 * fade).toInt(), 76, 155, 245)
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeWidth = s * 0.035f
            canvas.drawCircle(cx, groundY - s * 0.42f, s * 0.42f, linePaint)
        }

        canvas.save()
        canvas.translate(cx, groundY + lift)
        canvas.scale(sx, sy)

        drawTail(canvas, s, phase)
        drawBody(canvas, s)
        drawHead(canvas, s, SystemClock.uptimeMillis())
        drawPaws(canvas, s)

        canvas.restore()
    }

    private fun drawTail(canvas: Canvas, s: Float, p: Float) {
        val swing = sin((2 * Math.PI * p).toFloat() + 0.8f) * s * 0.035f
        tailPath.reset()
        tailPath.moveTo(s * 0.18f, -s * 0.30f)
        tailPath.quadTo(s * 0.40f, -s * 0.34f + swing, s * 0.36f, -s * 0.10f + swing * 0.4f)
        altPaint.color = CAT_MAIN
        altPaint.style = Paint.Style.STROKE
        altPaint.strokeWidth = s * 0.055f
        canvas.drawPath(tailPath, altPaint)
        altPaint.color = CAT_TIP
        altPaint.strokeWidth = s * 0.030f
        canvas.drawPath(tailPath, altPaint)
    }

    private fun drawBody(canvas: Canvas, s: Float) {
        bodyPaint.color = CAT_MAIN
        bodyPaint.style = Paint.Style.FILL
        tmpRect.set(-s * 0.20f, -s * 0.30f, s * 0.20f, s * 0.03f)
        canvas.drawOval(tmpRect, bodyPaint)

        altPaint.color = CAT_CREAM
        altPaint.style = Paint.Style.FILL
        tmpRect.set(-s * 0.12f, -s * 0.24f, s * 0.12f, s * 0.01f)
        canvas.drawOval(tmpRect, altPaint)

        // 项圈
        linePaint.color = ACCENT
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = s * 0.016f
        tmpRect.set(-s * 0.15f, -s * 0.335f, s * 0.15f, -s * 0.28f)
        canvas.drawArc(tmpRect, 15f, 150f, false, linePaint)
    }

    private fun drawHead(canvas: Canvas, s: Float, now: Long) {
        val r = s * 0.21f
        val cy = -s * 0.50f

        // 耳朵
        bodyPaint.color = CAT_MAIN
        bodyPaint.style = Paint.Style.FILL
        earPath.reset()
        earPath.moveTo(-r * 0.95f, cy - r * 0.45f)
        earPath.lineTo(-r * 0.35f, cy - r * 1.05f)
        earPath.lineTo(-r * 0.05f, cy - r * 0.55f)
        earPath.close()
        canvas.drawPath(earPath, bodyPaint)
        earPath.reset()
        earPath.moveTo(r * 0.95f, cy - r * 0.45f)
        earPath.lineTo(r * 0.35f, cy - r * 1.05f)
        earPath.lineTo(r * 0.05f, cy - r * 0.55f)
        earPath.close()
        canvas.drawPath(earPath, bodyPaint)

        altPaint.color = CAT_PINK
        altPaint.style = Paint.Style.FILL
        earPath.reset()
        earPath.moveTo(-r * 0.72f, cy - r * 0.50f)
        earPath.lineTo(-r * 0.38f, cy - r * 0.88f)
        earPath.lineTo(-r * 0.18f, cy - r * 0.58f)
        earPath.close()
        canvas.drawPath(earPath, altPaint)
        earPath.reset()
        earPath.moveTo(r * 0.72f, cy - r * 0.50f)
        earPath.lineTo(r * 0.38f, cy - r * 0.88f)
        earPath.lineTo(r * 0.18f, cy - r * 0.58f)
        earPath.close()
        canvas.drawPath(earPath, altPaint)

        // 脸
        bodyPaint.color = CAT_MAIN
        canvas.drawCircle(0f, cy, r, bodyPaint)

        // 嘴部底色
        altPaint.color = CAT_CREAM
        tmpRect.set(-r * 0.55f, cy + r * 0.05f, r * 0.55f, cy + r * 0.62f)
        canvas.drawOval(tmpRect, altPaint)

        // 眼睛（每 5 秒眨一下）
        val blink = (now % 5000L) < 110L
        if (blink) {
            linePaint.color = CAT_DARK
            linePaint.style = Paint.Style.STROKE
            linePaint.strokeWidth = s * 0.018f
            canvas.drawArc(-r * 0.62f, cy - r * 0.24f, -r * 0.22f, cy - r * 0.02f, 0f, 180f, false, linePaint)
            canvas.drawArc(r * 0.22f, cy - r * 0.24f, r * 0.62f, cy - r * 0.02f, 0f, 180f, false, linePaint)
        } else {
            bodyPaint.color = CAT_DARK
            bodyPaint.style = Paint.Style.FILL
            canvas.drawCircle(-r * 0.42f, cy - r * 0.12f, r * 0.13f, bodyPaint)
            canvas.drawCircle(r * 0.42f, cy - r * 0.12f, r * 0.13f, bodyPaint)
            bodyPaint.color = Color.WHITE
            canvas.drawCircle(-r * 0.38f, cy - r * 0.17f, r * 0.045f, bodyPaint)
            canvas.drawCircle(r * 0.46f, cy - r * 0.17f, r * 0.045f, bodyPaint)
        }

        // 鼻子
        bodyPaint.color = CAT_PINK
        bodyPaint.style = Paint.Style.FILL
        earPath.reset()
        earPath.moveTo(-r * 0.10f, cy + r * 0.22f)
        earPath.lineTo(r * 0.10f, cy + r * 0.22f)
        earPath.lineTo(0f, cy + r * 0.34f)
        earPath.close()
        canvas.drawPath(earPath, bodyPaint)

        // 胡须
        linePaint.color = Color.argb(150, 80, 62, 50)
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = s * 0.008f
        canvas.drawLine(-r * 0.55f, cy + r * 0.36f, -r * 1.05f, cy + r * 0.28f, linePaint)
        canvas.drawLine(-r * 0.55f, cy + r * 0.44f, -r * 1.02f, cy + r * 0.50f, linePaint)
        canvas.drawLine(r * 0.55f, cy + r * 0.36f, r * 1.05f, cy + r * 0.28f, linePaint)
        canvas.drawLine(r * 0.55f, cy + r * 0.44f, r * 1.02f, cy + r * 0.50f, linePaint)
    }

    private fun drawPaws(canvas: Canvas, s: Float) {
        altPaint.color = CAT_CREAM
        altPaint.style = Paint.Style.FILL
        tmpRect.set(-s * 0.15f, -s * 0.045f, -s * 0.03f, s * 0.035f)
        canvas.drawOval(tmpRect, altPaint)
        tmpRect.set(s * 0.03f, -s * 0.045f, s * 0.15f, s * 0.035f)
        canvas.drawOval(tmpRect, altPaint)
    }

    private companion object {
        val CAT_MAIN = Color.parseColor("#F2A75E")
        val CAT_TIP = Color.parseColor("#FFD39B")
        val CAT_CREAM = Color.parseColor("#FFE9CF")
        val CAT_PINK = Color.parseColor("#F2907E")
        val CAT_DARK = Color.parseColor("#3B2B22")
        val ACCENT = Color.parseColor("#4C9BF5")
    }
}
