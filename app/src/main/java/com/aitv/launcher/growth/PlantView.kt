package com.aitv.launcher.growth

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.sin

/**
 * 农场里那棵植物：用 Canvas 画出来，按成长值分 5 个阶段，每个阶段一套自己的动画。
 *
 * 0-20 发芽期：小芽轻轻上下呼吸
 * 21-40 幼苗期：茎叶左右摇摆
 * 41-60 成长期：摆动更大
 * 61-80 结实期：果实一鼓一鼓
 * 81-100 成熟期：整棵发光、冒小星星
 *
 * 有虫子时，虫子在土面上爬动。
 */
class PlantView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var plant: String = ""
        private set
    var growth: Int = 0
        private set
    var bugs: Boolean = false
        private set

    private var phase = 0f
    private var animator: ValueAnimator? = null
    private var stageIndex = -1

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4C8B3F.toInt() }
    private val leafPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF5FAE4B.toInt() }
    private val leafDarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3F8C35.toInt() }
    private val carrotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE8833A.toInt() }
    private val carrotDarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD06E28.toInt() }
    private val cabbageInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFA8DE8A.toInt() }
    private val soilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF6B4B32.toInt() }
    private val soilTopPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8A6544.toInt() }
    private val bugPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF33251B.toInt() }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFE08A.toInt() }
    private val path = Path()

    fun bind(plant: String, growth: Int, bugs: Boolean) {
        this.plant = plant
        this.growth = growth.coerceIn(0, FarmStore.MAX_GROWTH)
        this.bugs = bugs
        val stage = stageOf(this.growth)
        if (stage != stageIndex) {
            stageIndex = stage
            startAnimation(stage)
        }
        invalidate()
    }

    fun clear() {
        plant = ""
        growth = 0
        bugs = false
        stageIndex = -1
        animator?.cancel()
        animator = null
        invalidate()
    }

    fun stageOf(growth: Int): Int = when {
        growth <= 20 -> 0
        growth <= 40 -> 1
        growth <= 60 -> 2
        growth <= 80 -> 3
        else -> 4
    }

    private fun startAnimation(stage: Int) {
        animator?.cancel()
        val duration = when (stage) {
            0 -> 2400L
            1 -> 2000L
            2 -> 1600L
            3 -> 1400L
            else -> 1200L
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = LinearInterpolator()
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 用正方形画布，保证植物和土堆在任何宽高比下都不被拉扁
        val s = minOf(w, h * 0.92f)
        val ox = (w - s) / 2f
        val oy = h * 0.5f - s * 0.5f
        val cx = ox + s * 0.5f
        val baseY = oy + s * 0.84f

        canvas.save()
        canvas.translate(ox, oy)
        drawScene(canvas, s, baseY - oy)
        canvas.restore()
    }

    private fun drawScene(canvas: Canvas, s: Float, baseY: Float) {
        val cx = s * 0.5f

        // 土堆
        canvas.drawOval(cx - s * 0.30f, baseY - s * 0.06f, cx + s * 0.30f, baseY + s * 0.08f, soilPaint)
        canvas.drawOval(cx - s * 0.24f, baseY - s * 0.06f, cx + s * 0.24f, baseY - s * 0.01f, soilTopPaint)

        if (plant.isBlank()) return

        val p = growth / FarmStore.MAX_GROWTH.toFloat()
        val size = 0.40f + 0.60f * p
        val stemH = s * (0.04f + 0.16f * size)

        // 每个阶段自己的动效
        val bob = sin(phase * Math.PI.toDouble() * 2.0).toFloat()
        val sway = when (stageIndex) {
            0 -> 0f
            1 -> 4f * bob
            2 -> 9f * bob
            3 -> 3f * bob
            else -> 2f * bob
        }
        val bobY = when (stageIndex) {
            0 -> bob * s * 0.008f
            else -> bob * s * 0.005f
        }
        val scale = when (stageIndex) {
            3 -> 1f + 0.05f * ((bob + 1f) / 2f)
            else -> 1f
        }

        canvas.save()
        canvas.translate(0f, bobY)
        canvas.rotate(sway, cx, baseY)
        canvas.scale(scale, scale, cx, baseY)

        if (stageIndex >= 2 && plant == "胡萝卜") {
            canvas.drawRect(cx - s * 0.010f, baseY - stemH, cx + s * 0.010f, baseY, stemPaint)
        }

        when (plant) {
            "胡萝卜" -> drawCarrot(canvas, cx, baseY, stemH, s, size)
            else -> drawCabbage(canvas, cx, baseY, stemH, s, size)
        }

        if (stageIndex == 4) drawGlow(canvas, cx, baseY - stemH * 0.7f, s)
        if (bugs) drawBugs(canvas, cx, baseY, s)

        canvas.restore()
    }

    private fun drawCarrot(canvas: Canvas, cx: Float, baseY: Float, stemH: Float, s: Float, size: Float) {
        // 根部从土里冒出来一截
        val rootW = s * 0.09f * size
        val rootTop = baseY - s * 0.04f * size
        val rootBottom = baseY + s * 0.05f * size
        path.reset()
        path.moveTo(cx - rootW, rootTop)
        path.lineTo(cx + rootW, rootTop)
        path.lineTo(cx, rootBottom)
        path.close()
        canvas.drawPath(path, carrotPaint)
        paint.color = carrotDarkPaint.color
        canvas.drawLine(cx - rootW * 0.5f, rootTop + rootW * 0.4f, cx - rootW * 0.2f, rootTop + rootW * 0.7f, paint)
        canvas.drawLine(cx + rootW * 0.5f, rootTop + rootW * 0.8f, cx + rootW * 0.2f, rootTop + rootW * 1.1f, paint)

        // 叶冠长在茎顶（还没有茎的发芽期就直接从土面冒出来）
        val crownY = if (stageIndex >= 2) baseY - stemH else rootTop - s * 0.01f
        val leafCount = 3 + stageIndex
        val leafH = s * (0.06f + 0.16f * size)
        for (i in 0 until leafCount) {
            val angle = -60.0 + 120.0 * (i.toDouble() / (leafCount - 1).coerceAtLeast(1))
            val rad = Math.toRadians(angle)
            val tipX = cx + (sin(rad) * leafH).toFloat()
            val tipY = crownY - (cos(rad) * leafH * 0.8f + leafH * 0.4f).toFloat()
            path.reset()
            path.moveTo(cx, crownY)
            path.quadTo((cx + tipX) / 2 - leafH * 0.16f, (crownY + tipY) / 2, tipX, tipY)
            path.quadTo((cx + tipX) / 2 + leafH * 0.16f, (crownY + tipY) / 2, cx, crownY)
            path.close()
            canvas.drawPath(path, if (i % 2 == 0) leafPaint else leafDarkPaint)
        }
    }

    private fun drawCabbage(canvas: Canvas, cx: Float, baseY: Float, stemH: Float, s: Float, size: Float) {
        val headR = s * 0.18f * size
        // 大白菜几乎没有明显的茎，菜球直接坐在土面上
        val cabStem = s * 0.03f
        val headY = baseY - cabStem - headR * 0.7f

        // 外层张开的叶片（在菜球下面扇形铺开）
        val leafCount = 4 + stageIndex / 2
        for (i in 0 until leafCount) {
            val angle = -48f + 96f * i / (leafCount - 1).coerceAtLeast(1)
            canvas.save()
            canvas.rotate(angle, cx, baseY - cabStem)
            paint.color = if (i % 2 == 0) 0xFF5A9E43.toInt() else 0xFF6FB94D.toInt()
            canvas.drawOval(
                cx - headR * 0.32f, baseY - cabStem - headR * 1.45f,
                cx + headR * 0.32f, baseY - cabStem + headR * 0.10f, paint
            )
            canvas.restore()
        }

        // 菜球本体：外深内浅
        paint.color = 0xFF5FAE4B.toInt()
        canvas.drawOval(cx - headR * 1.02f, headY - headR * 0.85f, cx + headR * 1.02f, headY + headR * 1.0f, paint)
        paint.color = 0xFF7BC65A.toInt()
        canvas.drawOval(
            cx - headR * 0.82f, headY - headR * 0.68f,
            cx + headR * 0.82f, headY + headR * 0.80f, paint
        )
        canvas.drawOval(
            cx - headR * 0.55f, headY - headR * 0.46f,
            cx + headR * 0.55f, headY + headR * 0.54f, cabbageInnerPaint
        )
        if (stageIndex >= 3) {
            paint.color = 0x33FFFFFF
            canvas.drawCircle(cx - headR * 0.30f, headY - headR * 0.30f, headR * 0.22f, paint)
        }
    }

    private fun drawGlow(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val alpha = (140 + 90 * (bob01() * 2f - 1f)).toInt().coerceIn(60, 230)
        val radius = s * 0.30f
        glowPaint.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(
                Color.argb(alpha, 255, 214, 120),
                Color.argb(60, 255, 214, 120),
                Color.argb(0, 255, 214, 120)
            ),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, glowPaint)
        val spin = phase * 360.0
        for (i in 0 until 3) {
            val a = Math.toRadians(spin + i * 120.0)
            val sx = cx + (cos(a) * s * 0.24f).toFloat()
            val sy = cy + (sin(a) * s * 0.14f).toFloat()
            canvas.drawCircle(sx, sy, s * 0.010f, starPaint)
        }
    }

    private fun bob01(): Float = (sin(phase * Math.PI.toDouble() * 2.0) + 1.0).toFloat() / 2f

    private fun drawBugs(canvas: Canvas, cx: Float, baseY: Float, s: Float) {
        val t = phase * Math.PI.toDouble() * 2.0
        for (i in 0 until 3) {
            val off = sin(t + i).toFloat()
            val y = baseY + s * 0.02f - (i * s * 0.02f) - off * s * 0.008f
            val x = cx + (i - 1) * s * 0.07f
            canvas.drawOval(x - s * 0.012f, y - s * 0.008f, x + s * 0.012f, y + s * 0.008f, bugPaint)
            paint.color = bugPaint.color
            canvas.drawLine(x - s * 0.005f, y - s * 0.008f, x - s * 0.012f, y - s * 0.017f, paint)
            canvas.drawLine(x + s * 0.005f, y - s * 0.008f, x + s * 0.012f, y - s * 0.017f, paint)
        }
    }
}
