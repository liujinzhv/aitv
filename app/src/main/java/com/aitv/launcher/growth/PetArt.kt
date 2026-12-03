package com.aitv.launcher.growth

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.min

/** 宠物在不同场景里的姿态 */
enum class PetPose { STAND, SIT, EAT, BRUSH, CLASS, DESK, SLEEP, SICK }

/**
 * 宠物形象的统一画法，萌宠卡和场景共用。
 * 全部用 Canvas 画，不依赖图片资源；猫 / 狗 / 兔三种轮廓，四套皮肤，可坐可睡。
 */
object PetArt {

    fun palette(kind: PetKind, skinIndex: Int): Triple<Int, Int, Int> = when (kind) {
        PetKind.CAT -> when (skinIndex) {
            1 -> Triple(0xFFC9CDD6.toInt(), 0xFFF0D5DA.toInt(), 0xFF4E8BD8.toInt())
            2 -> Triple(0xFF8B6A4E.toInt(), 0xFFE6B9A8.toInt(), 0xFFE0B45C.toInt())
            3 -> Triple(0xFF9DB6E8.toInt(), 0xFFE8DDF6.toInt(), 0xFFFFD45C.toInt())
            else -> Triple(0xFFF2B36B.toInt(), 0xFFF6C9C1.toInt(), 0xFFE0574E.toInt())
        }
        PetKind.DOG -> when (skinIndex) {
            1 -> Triple(0xFF8A6B4F.toInt(), 0xFFD8B49A.toInt(), 0xFF4E8BD8.toInt())
            2 -> Triple(0xFFE8C98A.toInt(), 0xFFF6E3BC.toInt(), 0xFFE0574E.toInt())
            3 -> Triple(0xFFAFB9C4.toInt(), 0xFFE3EAF1.toInt(), 0xFF8B5CF6.toInt())
            else -> Triple(0xFFC98B5A.toInt(), 0xFFF0D2B6.toInt(), 0xFFE0574E.toInt())
        }
        PetKind.RABBIT -> when (skinIndex) {
            1 -> Triple(0xFFDCD3C8.toInt(), 0xFFF3DCE0.toInt(), 0xFFE0574E.toInt())
            2 -> Triple(0xFFC6B4E6.toInt(), 0xFFEADFF7.toInt(), 0xFF8B5CF6.toInt())
            3 -> Triple(0xFFF6CEDC.toInt(), 0xFFFFE3EC.toInt(), 0xFFE0574E.toInt())
            else -> Triple(0xFFF5F1E8.toInt(), 0xFFF7D9D9.toInt(), 0xFF4E8BD8.toInt())
        }
    }

    /**
     * 在 [rect] 里画一只宠物。cx/cy 是头部中心，r 是头半径。
     * t 是 0..1 的动画相位，用来做呼吸和眨眼。
     */
    fun draw(
        canvas: Canvas,
        paint: Paint,
        path: Path,
        rect: RectF,
        kind: PetKind,
        skinIndex: Int,
        pose: PetPose,
        t: Float
    ) {
        val (fur, inner, accent) = palette(kind, skinIndex)
        val r = rect.width() * 0.27f
        val cx = rect.centerX()
        val bob = when (pose) {
            PetPose.SLEEP, PetPose.SICK -> 0f
            else -> kotlin.math.sin(t * Math.PI * 2).toFloat() * r * 0.03f
        }
        val cy = rect.bottom - r * 1.55f + bob
        val sick = pose == PetPose.SICK

        // 地面阴影
        paint.style = Paint.Style.FILL
        paint.color = 0x22000000
        rect.set(cx - r * 1.05f, cy + r * 1.12f, cx + r * 1.05f, cy + r * 1.35f)
        canvas.drawOval(rect, paint)

        // 身体：睡觉时压扁贴地
        paint.color = fur
        if (pose == PetPose.SLEEP) {
            rect.set(cx - r * 1.15f, cy + r * 0.55f, cx + r * 1.15f, cy + r * 1.28f)
            canvas.drawOval(rect, paint)
        } else {
            rect.set(cx - r * 0.92f, cy + r * 0.45f, cx + r * 0.92f, cy + r * 1.35f)
            canvas.drawOval(rect, paint)
            // 两只小爪子，坐着的时候露出来
            if (pose != PetPose.CLASS && pose != PetPose.DESK) {
                paint.color = lighten(fur)
                canvas.drawOval(RectF(cx - r * 0.62f, cy + r * 1.02f, cx - r * 0.14f, cy + r * 1.30f), paint)
                canvas.drawOval(RectF(cx + r * 0.14f, cy + r * 1.02f, cx + r * 0.62f, cy + r * 1.30f), paint)
            }
        }

        drawEars(canvas, paint, path, rect, kind, skinIndex, cx, cy, r, fur, inner)

        // 头
        paint.color = fur
        canvas.drawCircle(cx, cy, r, paint)

        // 额头浅色斑块
        paint.color = lighten(fur)
        rect.set(cx - r * 0.42f, cy - r * 0.68f, cx + r * 0.42f, cy + r * 0.18f)
        canvas.drawOval(rect, paint)

        if (kind == PetKind.DOG) {
            paint.color = 0x33FFFFFF
            rect.set(cx - r * 0.2f, cy + r * 0.02f, cx + r * 0.2f, cy + r * 0.58f)
            canvas.drawOval(rect, paint)
        }

        drawFace(canvas, paint, path, rect, kind, cx, cy, r, pose, t)

        // 腮红
        paint.color = if (sick) 0x33B9C7B4 else 0x66F08A8A
        canvas.drawCircle(cx - r * 0.62f, cy + r * 0.28f, r * 0.14f, paint)
        canvas.drawCircle(cx + r * 0.62f, cy + r * 0.28f, r * 0.14f, paint)

        drawAccessory(canvas, paint, path, cx, cy, r, skinIndex, accent)

        if (sick) drawSick(canvas, paint, path, cx, cy, r)
    }

    private fun drawEars(
        canvas: Canvas, paint: Paint, path: Path, rect: RectF,
        kind: PetKind, skinIndex: Int, cx: Float, cy: Float, r: Float, fur: Int, inner: Int
    ) {
        when (kind) {
            PetKind.CAT -> {
                paint.color = fur
                path.reset()
                path.moveTo(cx - r * 0.92f, cy - r * 0.42f)
                path.lineTo(cx - r * 0.74f, cy - r * 1.28f)
                path.lineTo(cx - r * 0.22f, cy - r * 0.86f)
                path.close()
                canvas.drawPath(path, paint)
                path.reset()
                path.moveTo(cx + r * 0.92f, cy - r * 0.42f)
                path.lineTo(cx + r * 0.74f, cy - r * 1.28f)
                path.lineTo(cx + r * 0.22f, cy - r * 0.86f)
                path.close()
                canvas.drawPath(path, paint)

                paint.color = inner
                path.reset()
                path.moveTo(cx - r * 0.82f, cy - r * 0.52f)
                path.lineTo(cx - r * 0.72f, cy - r * 1.06f)
                path.lineTo(cx - r * 0.38f, cy - r * 0.8f)
                path.close()
                canvas.drawPath(path, paint)
                path.reset()
                path.moveTo(cx + r * 0.82f, cy - r * 0.52f)
                path.lineTo(cx + r * 0.72f, cy - r * 1.06f)
                path.lineTo(cx + r * 0.38f, cy - r * 0.8f)
                path.close()
                canvas.drawPath(path, paint)
            }
            PetKind.DOG -> {
                paint.color = if (skinIndex == 1) 0xFF6F543D.toInt() else darken(fur)
                rect.set(cx - r * 1.18f, cy - r * 1.0f, cx - r * 0.52f, cy + r * 0.78f)
                canvas.drawOval(rect, paint)
                rect.set(cx + r * 0.52f, cy - r * 1.0f, cx + r * 1.18f, cy + r * 0.78f)
                canvas.drawOval(rect, paint)
                paint.color = 0x44FFFFFF
                rect.set(cx - r * 1.04f, cy - r * 0.62f, cx - r * 0.66f, cy + r * 0.42f)
                canvas.drawOval(rect, paint)
                rect.set(cx + r * 0.66f, cy - r * 0.62f, cx + r * 1.04f, cy + r * 0.42f)
                canvas.drawOval(rect, paint)
            }
            PetKind.RABBIT -> {
                paint.color = fur
                rect.set(cx - r * 0.62f, cy - r * 2.15f, cx - r * 0.18f, cy - r * 0.62f)
                canvas.drawOval(rect, paint)
                rect.set(cx + r * 0.18f, cy - r * 2.15f, cx + r * 0.62f, cy - r * 0.62f)
                canvas.drawOval(rect, paint)
                paint.color = inner
                rect.set(cx - r * 0.51f, cy - r * 1.95f, cx - r * 0.29f, cy - r * 0.8f)
                canvas.drawOval(rect, paint)
                rect.set(cx + r * 0.29f, cy - r * 1.95f, cx + r * 0.51f, cy - r * 0.8f)
                canvas.drawOval(rect, paint)
            }
        }
    }

    private fun drawFace(
        canvas: Canvas, paint: Paint, path: Path, rect: RectF,
        kind: PetKind, cx: Float, cy: Float, r: Float, pose: PetPose, t: Float
    ) {
        val sleeping = pose == PetPose.SLEEP || pose == PetPose.SICK
        if (sleeping) {
            paint.color = 0xFF2C2622.toInt()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = r * 0.08f
            paint.strokeCap = Paint.Cap.ROUND
            rect.set(cx - r * 0.55f, cy - r * 0.22f, cx - r * 0.2f, cy + r * 0.05f)
            canvas.drawArc(rect, 200f, 140f, false, paint)
            rect.set(cx + r * 0.2f, cy - r * 0.22f, cx + r * 0.55f, cy + r * 0.05f)
            canvas.drawArc(rect, 200f, 140f, false, paint)
            paint.style = Paint.Style.FILL
        } else {
            // 每 4 秒眨一次眼
            val blink = (t % 1f) > 0.965f
            paint.color = 0xFF2C2622.toInt()
            if (blink) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = r * 0.07f
                paint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(cx - r * 0.47f, cy - r * 0.08f, cx - r * 0.27f, cy - r * 0.08f, paint)
                canvas.drawLine(cx + r * 0.27f, cy - r * 0.08f, cx + r * 0.47f, cy - r * 0.08f, paint)
                paint.style = Paint.Style.FILL
            } else {
                canvas.drawCircle(cx - r * 0.37f, cy - r * 0.08f, r * 0.115f, paint)
                canvas.drawCircle(cx + r * 0.37f, cy - r * 0.08f, r * 0.115f, paint)
                paint.color = 0xFFFFFFFF.toInt()
                canvas.drawCircle(cx - r * 0.33f, cy - r * 0.12f, r * 0.04f, paint)
                canvas.drawCircle(cx + r * 0.41f, cy - r * 0.12f, r * 0.04f, paint)
            }
        }

        // 鼻子
        paint.color = 0xFFEB8F97.toInt()
        path.reset()
        path.moveTo(cx - r * 0.09f, cy + r * 0.2f)
        path.lineTo(cx + r * 0.09f, cy + r * 0.2f)
        path.lineTo(cx, cy + r * 0.3f)
        path.close()
        canvas.drawPath(path, paint)

        // 嘴巴
        paint.color = 0xFF6B4B45.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.05f
        paint.strokeCap = Paint.Cap.ROUND
        rect.set(cx - r * 0.16f, cy + r * 0.28f, cx, cy + r * 0.46f)
        canvas.drawArc(rect, 0f, 110f, false, paint)
        rect.set(cx, cy + r * 0.28f, cx + r * 0.16f, cy + r * 0.46f)
        canvas.drawArc(rect, 70f, 110f, false, paint)
        paint.style = Paint.Style.FILL

        if (kind == PetKind.RABBIT) {
            paint.color = 0xFFFFFFFF.toInt()
            rect.set(cx - r * 0.1f, cy + r * 0.4f, cx - r * 0.01f, cy + r * 0.58f)
            canvas.drawRect(rect, paint)
            rect.set(cx + r * 0.01f, cy + r * 0.4f, cx + r * 0.1f, cy + r * 0.58f)
            canvas.drawRect(rect, paint)
        }

        if (kind == PetKind.DOG) {
            paint.color = 0xFFF08A92.toInt()
            rect.set(cx + r * 0.09f, cy + r * 0.42f, cx + r * 0.27f, cy + r * 0.6f)
            canvas.drawOval(rect, paint)
        }

        if (kind == PetKind.CAT) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = r * 0.035f
            paint.color = 0x99FFFFFF.toInt()
            canvas.drawLine(cx - r * 0.35f, cy + r * 0.3f, cx - r * 0.78f, cy + r * 0.22f, paint)
            canvas.drawLine(cx - r * 0.35f, cy + r * 0.42f, cx - r * 0.8f, cy + r * 0.44f, paint)
            canvas.drawLine(cx + r * 0.35f, cy + r * 0.3f, cx + r * 0.78f, cy + r * 0.22f, paint)
            canvas.drawLine(cx + r * 0.35f, cy + r * 0.42f, cx + r * 0.8f, cy + r * 0.44f, paint)
            paint.style = Paint.Style.FILL
        }
    }

    private fun drawAccessory(
        canvas: Canvas, paint: Paint, path: Path, cx: Float, cy: Float, r: Float,
        skinIndex: Int, accent: Int
    ) {
        paint.color = accent
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.14f
        val rect = RectF(cx - r * 0.5f, cy + r * 0.72f, cx + r * 0.5f, cy + r * 1.0f)
        canvas.drawArc(rect, 15f, 150f, false, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFD45C.toInt()
        canvas.drawCircle(cx, cy + r * 1.02f, r * 0.11f, paint)
        paint.color = 0xFFFFF3C4.toInt()
        canvas.drawCircle(cx - r * 0.03f, cy + r * 0.99f, r * 0.04f, paint)

        if (skinIndex >= 2) {
            paint.color = accent
            path.reset()
            path.moveTo(cx + r * 0.52f, cy - r * 0.86f)
            path.lineTo(cx + r * 0.86f, cy - r * 1.06f)
            path.lineTo(cx + r * 0.86f, cy - r * 0.62f)
            path.close()
            canvas.drawPath(path, paint)
            path.reset()
            path.moveTo(cx + r * 0.52f, cy - r * 0.86f)
            path.lineTo(cx + r * 0.18f, cy - r * 1.06f)
            path.lineTo(cx + r * 0.18f, cy - r * 0.62f)
            path.close()
            canvas.drawPath(path, paint)
            paint.color = 0xFFFFD45C.toInt()
            canvas.drawCircle(cx + r * 0.52f, cy - r * 0.85f, r * 0.09f, paint)
        }

        if (skinIndex >= 3) {
            paint.color = 0xFFFFD45C.toInt()
            path.reset()
            path.moveTo(cx - r * 0.34f, cy - r * 0.88f)
            path.lineTo(cx - r * 0.38f, cy - r * 1.24f)
            path.lineTo(cx - r * 0.1f, cy - r * 1.04f)
            path.lineTo(cx, cy - r * 1.32f)
            path.lineTo(cx + r * 0.1f, cy - r * 1.04f)
            path.lineTo(cx + r * 0.38f, cy - r * 1.24f)
            path.lineTo(cx + r * 0.34f, cy - r * 0.88f)
            path.close()
            canvas.drawPath(path, paint)
        }
    }

    private fun drawSick(canvas: Canvas, paint: Paint, path: Path, cx: Float, cy: Float, r: Float) {
        paint.color = 0xFF79B8F2.toInt()
        path.reset()
        path.moveTo(cx + r * 0.78f, cy - r * 0.52f)
        path.quadTo(cx + r * 0.98f, cy - r * 0.18f, cx + r * 0.78f, cy - r * 0.12f)
        path.quadTo(cx + r * 0.58f, cy - r * 0.18f, cx + r * 0.78f, cy - r * 0.52f)
        canvas.drawPath(path, paint)
        paint.color = 0xFF9AA5B1.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.06f
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(cx - r * 0.12f, cy - r * 1.42f, cx - r * 0.12f, cy - r * 1.18f, paint)
        canvas.drawLine(cx + r * 0.03f, cy - r * 1.5f, cx + r * 0.03f, cy - r * 1.16f, paint)
        canvas.drawLine(cx + r * 0.18f, cy - r * 1.42f, cx + r * 0.18f, cy - r * 1.18f, paint)
        paint.style = Paint.Style.FILL
    }

    private fun lighten(color: Int): Int = Color.rgb(
        (Color.red(color) + (255 - Color.red(color)) * 0.35f).toInt(),
        (Color.green(color) + (255 - Color.green(color)) * 0.35f).toInt(),
        (Color.blue(color) + (255 - Color.blue(color)) * 0.35f).toInt()
    )

    private fun darken(color: Int): Int = Color.rgb(
        (Color.red(color) * 0.72f).toInt(),
        (Color.green(color) * 0.72f).toInt(),
        (Color.blue(color) * 0.72f).toInt()
    )
}