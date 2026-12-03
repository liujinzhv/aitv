package com.aitv.launcher.growth

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/**
 * 宠物卡片上的单只形象，绘制逻辑在 [PetArt]，场景里也复用同一套画法。
 */
class PetView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var kind: PetKind = PetKind.CAT
        set(value) {
            field = value
            invalidate()
        }

    var skinIndex: Int = 0
        set(value) {
            field = value
            invalidate()
        }

    var sick: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var pose: PetPose = PetPose.SIT
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = min(w, h)
        // 让宠物落在视图中间偏下，卡片里看起来是坐着的
        rect.set(w / 2f - s * 0.5f, h / 2f - s * 0.18f, w / 2f + s * 0.5f, h / 2f + s * 0.82f)
        PetArt.draw(
            canvas, paint, path, rect, kind, skinIndex,
            if (sick) PetPose.SICK else pose, 0.15f
        )
    }
}