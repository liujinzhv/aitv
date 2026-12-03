package com.aitv.launcher.growth

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 萌宠家园的主场景：按当前作息时间画不同的房间，宠物在里面吃饭、上课、写作业、刷牙、睡觉。
 *
 * - 院子 / 客厅：早饭、午饭、晚饭和自由活动，多只宠物在同一画面里，可以互相问候；
 * - 教室：上午下午上课，每只宠物一张课桌；
 * - 书桌：写作业，各在各的房间；
 * - 窝：刷牙、午睡；
 * - 夜晚大房间：所有宠物都在自己的窝里睡觉；
 * - 生病的宠物不出现在互动场景，其他场景都在窝里打吊瓶。
 */
class SceneView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var pets: List<Pet> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    var slot: SlotTime = SlotTime(SceneSlot.FREE, 20 * 60, 21 * 60)
        set(value) {
            field = value
            invalidate()
        }

    var place: ScenePlace = ScenePlace.NEST
        set(value) {
            field = value
            invalidate()
        }

    /** 互动场景选的是院子还是客厅 */
    var outdoor: Boolean = true

    var selectedIndex: Int = 0
        set(value) {
            field = value
            invalidate()
        }

    /** 宠物 id → 头上气泡文字 */
    var bubbles: Map<String, String> = emptyMap()
        set(value) {
            field = value
            invalidate()
        }

    /** 生病留在窝里的宠物名字，画在场景底部提示 */
    var restingNames: List<String> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private val petRect = RectF()

    private val phase: Float
        get() = (SystemClock.uptimeMillis() % 4000L) / 4000f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        when (place) {
            ScenePlace.MEAL -> if (outdoor) drawYard(canvas, w, h) else drawLiving(canvas, w, h)
            ScenePlace.CLASS -> drawClassroom(canvas, w, h)
            ScenePlace.HOMEWORK -> drawStudy(canvas, w, h)
            ScenePlace.NEST -> drawBedroom(canvas, w, h, night = false)
            ScenePlace.SLEEP -> drawBedroom(canvas, w, h, night = true)
        }

        if (pets.isEmpty()) {
            drawEmpty(canvas, w, h)
            return
        }

        val n = pets.size
        val cols = if (n <= 4) n else 4
        val rows = (n + cols - 1) / cols
        val cellW = w / cols
        val cellH = h * if (rows == 1) 1f else 0.5f
        val petW = min(cellW * 0.62f, cellH * 0.46f)
        val t = phase

        pets.forEachIndexed { index, pet ->
            val row = index / cols
            val col = index % cols
            val cx = cellW * (col + 0.5f)
            val baseline = h * (if (rows == 1) 0.80f else if (row == 0) 0.45f else 0.94f)
            val left = cx - petW / 2f
            val top = baseline - petW * 1.05f
            petRect.set(left, top, left + petW, baseline)

            val sick = pet.sick
            // 生病的宠物只在自己的窝里：先用一块干净的房间底盖住本节场景（教室/院子/卧室），
            // 只留窝、被子、吊瓶，不再叠任何课堂或客厅道具
            if (sick) {
                val cellLeft = cellW * col
                val cellTop = h * (if (rows == 1) 0f else if (row == 0) 0f else 0.5f)
                val cellBottom = h * (if (rows == 1) 1f else if (row == 0) 0.5f else 1f)
                drawSickNest(canvas, cellLeft, cellTop, cellLeft + cellW, cellBottom, petRect)
            }
            val pose = when {
                sick -> PetPose.SICK
                place == ScenePlace.SLEEP -> PetPose.SLEEP
                place == ScenePlace.CLASS -> PetPose.CLASS
                place == ScenePlace.HOMEWORK -> PetPose.DESK
                slot.slot == SceneSlot.BRUSH_AM || slot.slot == SceneSlot.BRUSH_PM -> PetPose.BRUSH
                slot.slot == SceneSlot.BREAKFAST || slot.slot == SceneSlot.LUNCH ||
                    slot.slot == SceneSlot.DINNER -> PetPose.EAT
                slot.slot == SceneSlot.NAP -> PetPose.SLEEP
                else -> PetPose.STAND
            }

            drawPetSpot(canvas, petRect, pose, sick, index == selectedIndex, t)
            PetArt.draw(
                canvas, paint, path, RectF(petRect), pet.petKind, pet.skinIndex, pose, t + index * 0.07f
            )

            if (pose == PetPose.SLEEP) drawZzz(canvas, petRect, t + index * 0.1f)
            if (sick) drawIv(canvas, petRect, t)

            drawNameTag(canvas, pet, petRect, index == selectedIndex)
            bubbles[pet.id]?.takeIf { it.isNotBlank() }?.let { text ->
                drawBubble(canvas, text, petRect, w, h, cellW)
            }
        }

        if (restingNames.isNotEmpty()) {
            val text = restingNames.joinToString("、") + " 生病了，在窝里打吊瓶休息"
            paint.textSize = h * 0.032f
            val tw = paint.measureText(text)
            val boxW = tw + h * 0.06f
            rect.set(w / 2f - boxW / 2f, h - h * 0.10f, w / 2f + boxW / 2f, h - h * 0.035f)
            paint.color = 0xF2FFF7EC.toInt()
            canvas.drawRoundRect(rect, h * 0.03f, h * 0.03f, paint)
            paint.color = 0xFFB4693C.toInt()
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(text, w / 2f, rect.centerY() + paint.textSize * 0.35f, paint)
            paint.textAlign = Paint.Align.LEFT
        }
    }

    // ---------- 背景 ----------

    private fun drawYard(canvas: Canvas, w: Float, h: Float) {
        // 天空
        paint.shader = LinearGradient(0f, 0f, 0f, h * 0.72f,
            intArrayOf(0xFFBFE0F5.toInt(), 0xFFE8F4E2.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h * 0.72f, paint)
        paint.shader = null

        // 太阳
        paint.color = 0xFFFFE08A.toInt()
        canvas.drawCircle(w * 0.86f, h * 0.15f, h * 0.055f, paint)
        paint.color = 0x33FFD45C
        canvas.drawCircle(w * 0.86f, h * 0.15f, h * 0.085f, paint)

        // 云
        paint.color = 0xE6FFFFFF.toInt()
        cloud(canvas, w * 0.18f, h * 0.13f, h * 0.05f)
        cloud(canvas, w * 0.62f, h * 0.09f, h * 0.04f)

        // 草地
        paint.color = 0xFFCDE8B5.toInt()
        canvas.drawRect(0f, h * 0.62f, w, h, paint)
        paint.color = 0xFFBFDDA4.toInt()
        canvas.drawRect(0f, h * 0.62f, w, h * 0.65f, paint)

        // 栅栏
        paint.color = 0xFFF1E0C4.toInt()
        canvas.drawRect(0f, h * 0.50f, w, h * 0.545f, paint)
        var x = w * 0.02f
        while (x < w) {
            canvas.drawRoundRect(RectF(x, h * 0.455f, x + w * 0.012f, h * 0.60f), h * 0.006f, h * 0.006f, paint)
            x += w * 0.055f
        }

        // 树
        paint.color = 0xFFB98A5E.toInt()
        canvas.drawRoundRect(RectF(w * 0.06f, h * 0.42f, w * 0.085f, h * 0.66f), h * 0.012f, h * 0.012f, paint)
        paint.color = 0xFF9FCF8B.toInt()
        canvas.drawCircle(w * 0.072f, h * 0.40f, h * 0.075f, paint)
        paint.color = 0xFF8FC47C.toInt()
        canvas.drawCircle(w * 0.035f, h * 0.44f, h * 0.05f, paint)
        canvas.drawCircle(w * 0.11f, h * 0.44f, h * 0.052f, paint)

        // 野花
        paint.color = 0xFFFFF3D6.toInt()
        listOf(0.30f, 0.47f, 0.73f, 0.90f).forEach { fx ->
            canvas.drawCircle(w * fx, h * 0.955f, h * 0.012f, paint)
            paint.color = 0xFFFFD45C.toInt()
            canvas.drawCircle(w * fx, h * 0.955f, h * 0.005f, paint)
            paint.color = 0xFFFFF3D6.toInt()
        }
    }

    private fun cloud(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        canvas.drawCircle(cx, cy, r, paint)
        canvas.drawCircle(cx + r * 1.1f, cy + r * 0.15f, r * 0.85f, paint)
        canvas.drawCircle(cx - r * 1.1f, cy + r * 0.2f, r * 0.7f, paint)
        canvas.drawRoundRect(RectF(cx - r * 1.6f, cy, cx + r * 1.7f, cy + r * 0.9f), r, r, paint)
    }

    private fun drawLiving(canvas: Canvas, w: Float, h: Float) {
        // 墙面
        paint.color = 0xFFF6ECDD.toInt()
        canvas.drawRect(0f, 0f, w, h * 0.72f, paint)
        paint.color = 0xFFEADCC7.toInt()
        canvas.drawRect(0f, h * 0.72f, w, h, paint)
        paint.color = 0xFFDCC9AE.toInt()
        canvas.drawRect(0f, h * 0.715f, w, h * 0.735f, paint)

        // 窗
        paint.color = 0xFFD8E9F3.toInt()
        canvas.drawRoundRect(RectF(w * 0.06f, h * 0.10f, w * 0.26f, h * 0.46f), h * 0.02f, h * 0.02f, paint)
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawRect(w * 0.158f, h * 0.10f, w * 0.164f, h * 0.46f, paint)
        canvas.drawRect(w * 0.06f, h * 0.275f, w * 0.26f, h * 0.285f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = h * 0.012f
        paint.color = 0xFFF3E4CE.toInt()
        canvas.drawRoundRect(RectF(w * 0.06f, h * 0.10f, w * 0.26f, h * 0.46f), h * 0.02f, h * 0.02f, paint)
        paint.style = Paint.Style.FILL

        // 沙发
        paint.color = 0xFFD9A88E.toInt()
        canvas.drawRoundRect(RectF(w * 0.66f, h * 0.40f, w * 0.95f, h * 0.72f), h * 0.035f, h * 0.035f, paint)
        paint.color = 0xFFE7BE9F.toInt()
        canvas.drawRoundRect(RectF(w * 0.675f, h * 0.44f, w * 0.935f, h * 0.60f), h * 0.03f, h * 0.03f, paint)
        paint.color = 0xFFCBA084.toInt()
        canvas.drawRoundRect(RectF(w * 0.65f, h * 0.62f, w * 0.96f, h * 0.74f), h * 0.03f, h * 0.03f, paint)

        // 地毯
        paint.color = 0xFFEFD9C1.toInt()
        canvas.drawOval(RectF(w * 0.30f, h * 0.74f, w * 0.72f, h * 0.95f), paint)
        paint.color = 0xFFE6C9AA.toInt()
        canvas.drawOval(RectF(w * 0.36f, h * 0.78f, w * 0.66f, h * 0.92f), paint)

        // 绿植
        paint.color = 0xFFB9825C.toInt()
        canvas.drawRoundRect(RectF(w * 0.02f, h * 0.66f, w * 0.065f, h * 0.78f), h * 0.01f, h * 0.01f, paint)
        paint.color = 0xFF8CC47F.toInt()
        canvas.drawCircle(w * 0.043f, h * 0.62f, h * 0.045f, paint)
        canvas.drawCircle(w * 0.025f, h * 0.66f, h * 0.033f, paint)
        canvas.drawCircle(w * 0.062f, h * 0.66f, h * 0.033f, paint)
    }

    private fun drawClassroom(canvas: Canvas, w: Float, h: Float) {
        paint.color = 0xFFF3EDDE.toInt()
        canvas.drawRect(0f, 0f, w, h * 0.70f, paint)
        paint.color = 0xFFE3D6BF.toInt()
        canvas.drawRect(0f, h * 0.70f, w, h, paint)

        // 黑板
        paint.color = 0xFF6F5B45.toInt()
        canvas.drawRoundRect(RectF(w * 0.26f, h * 0.07f, w * 0.74f, h * 0.50f), h * 0.02f, h * 0.02f, paint)
        paint.color = 0xFF3F6B57.toInt()
        canvas.drawRoundRect(RectF(w * 0.275f, h * 0.09f, w * 0.725f, h * 0.475f), h * 0.015f, h * 0.015f, paint)
        paint.color = 0xCCFFFFFF.toInt()
        paint.textSize = h * 0.055f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("今天也要加油呀", w * 0.5f, h * 0.24f, paint)
        paint.textSize = h * 0.032f
        paint.color = 0x99FFFFFF.toInt()
        canvas.drawText("1 + 1 = 2     春  眠  不  觉  晓", w * 0.5f, h * 0.35f, paint)
        paint.textAlign = Paint.Align.LEFT

        // 黑板槽
        paint.color = 0xFFB08F6B.toInt()
        canvas.drawRect(w * 0.26f, h * 0.50f, w * 0.74f, h * 0.525f, paint)
    }

    private fun drawStudy(canvas: Canvas, w: Float, h: Float) {
        paint.color = 0xFFF7EEDC.toInt()
        canvas.drawRect(0f, 0f, w, h * 0.72f, paint)
        paint.color = 0xFFE9D8BE.toInt()
        canvas.drawRect(0f, h * 0.72f, w, h, paint)

        // 窗与月亮贴纸
        paint.color = 0xFFCDE3F2.toInt()
        canvas.drawRoundRect(RectF(w * 0.05f, h * 0.10f, w * 0.22f, h * 0.44f), h * 0.02f, h * 0.02f, paint)
        paint.color = 0xFFFFD45C.toInt()
        canvas.drawCircle(w * 0.16f, h * 0.22f, h * 0.035f, paint)
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(w * 0.175f, h * 0.21f, h * 0.030f, paint)

        // 书架
        paint.color = 0xFFC79A6E.toInt()
        canvas.drawRoundRect(RectF(w * 0.80f, h * 0.22f, w * 0.96f, h * 0.62f), h * 0.012f, h * 0.012f, paint)
        paint.color = 0xFFB08055.toInt()
        canvas.drawRect(w * 0.80f, h * 0.37f, w * 0.96f, h * 0.39f, paint)
        canvas.drawRect(w * 0.80f, h * 0.50f, w * 0.96f, h * 0.52f, paint)
        paint.color = 0xFF7FA9D8.toInt()
        canvas.drawRoundRect(RectF(w * 0.815f, h * 0.25f, w * 0.835f, h * 0.36f), h * 0.004f, h * 0.004f, paint)
        paint.color = 0xFFE08C7E.toInt()
        canvas.drawRoundRect(RectF(w * 0.84f, h * 0.27f, w * 0.86f, h * 0.36f), h * 0.004f, h * 0.004f, paint)
        paint.color = 0xFF8FBF8A.toInt()
        canvas.drawRoundRect(RectF(w * 0.865f, h * 0.26f, w * 0.885f, h * 0.36f), h * 0.004f, h * 0.004f, paint)
        paint.color = 0xFFD9B36C.toInt()
        canvas.drawRoundRect(RectF(w * 0.89f, h * 0.28f, w * 0.91f, h * 0.36f), h * 0.004f, h * 0.004f, paint)
    }

    private fun drawBedroom(canvas: Canvas, w: Float, h: Float, night: Boolean) {
        if (night) {
            paint.shader = LinearGradient(0f, 0f, 0f, h,
                intArrayOf(0xFF2E3552.toInt(), 0xFF4A4363.toInt()), null, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null

            // 月亮和星星
            paint.color = 0xFFFFE7A3.toInt()
            canvas.drawCircle(w * 0.87f, h * 0.16f, h * 0.055f, paint)
            paint.color = 0xFF3A3F5C.toInt()
            canvas.drawCircle(w * 0.895f, h * 0.145f, h * 0.045f, paint)
            paint.color = 0xCCFFFFFF.toInt()
            listOf(0.10f to 0.12f, 0.22f to 0.22f, 0.35f to 0.10f, 0.58f to 0.18f, 0.70f to 0.09f).forEach { (fx, fy) ->
                canvas.drawCircle(w * fx, h * fy, h * 0.006f, paint)
            }
            // 地板
            paint.color = 0xFF3B3550.toInt()
            canvas.drawRect(0f, h * 0.74f, w, h, paint)
            paint.color = 0xFF463F5E.toInt()
            canvas.drawRect(0f, h * 0.735f, w, h * 0.755f, paint)
        } else {
            paint.color = 0xFFF7EBD7.toInt()
            canvas.drawRect(0f, 0f, w, h * 0.74f, paint)
            paint.color = 0xFFEAD9BE.toInt()
            canvas.drawRect(0f, h * 0.74f, w, h, paint)
            // 窗
            paint.color = 0xFFD6E9F5.toInt()
            canvas.drawRoundRect(RectF(w * 0.06f, h * 0.12f, w * 0.24f, h * 0.46f), h * 0.02f, h * 0.02f, paint)
            paint.color = 0xFFFFFFFF.toInt()
            canvas.drawRect(w * 0.146f, h * 0.12f, w * 0.154f, h * 0.46f, paint)
        }

        // 挂钟/装饰
        paint.color = if (night) 0x33FFFFFF else 0x33A78B62
        canvas.drawCircle(w * 0.50f, h * 0.10f, h * 0.04f, paint)

        // 踢脚线
        paint.color = if (night) 0xFF5A5273.toInt() else 0xFFDCC9AE.toInt()
        canvas.drawRect(0f, h * 0.705f, w, h * 0.74f, paint)

        // 地毯（宠物们的窝都放在上面）
        paint.color = if (night) 0xFF5E5478.toInt() else 0xFFF0DCC2.toInt()
        canvas.drawOval(RectF(w * 0.08f, h * 0.80f, w * 0.92f, h * 0.97f), paint)
        paint.color = if (night) 0xFF6A5F86.toInt() else 0xFFF7E8D2.toInt()
        canvas.drawOval(RectF(w * 0.13f, h * 0.83f, w * 0.87f, h * 0.94f), paint)

        // 墙上的画
        paint.color = if (night) 0xFF6E6488.toInt() else 0xFFFFFFFF.toInt()
        canvas.drawRoundRect(RectF(w * 0.70f, h * 0.12f, w * 0.80f, h * 0.30f), h * 0.01f, h * 0.01f, paint)
        paint.color = if (night) 0xFF8FB0D8.toInt() else 0xFFBFD9EA.toInt()
        canvas.drawRoundRect(RectF(w * 0.71f, h * 0.135f, w * 0.79f, h * 0.285f), h * 0.008f, h * 0.008f, paint)
        paint.color = if (night) 0xFFF5E3A8.toInt() else 0xFFFFD45C.toInt()
        canvas.drawCircle(w * 0.755f, h * 0.19f, h * 0.018f, paint)

        // 玩具箱和球
        paint.color = if (night) 0xFF7A6A5E.toInt() else 0xFFC99B6C.toInt()
        canvas.drawRoundRect(RectF(w * 0.455f, h * 0.66f, w * 0.545f, h * 0.74f), h * 0.012f, h * 0.012f, paint)
        paint.color = if (night) 0xFFE08C7E.toInt() else 0xFFE38B6B.toInt()
        canvas.drawCircle(w * 0.575f, h * 0.725f, h * 0.022f, paint)
        paint.color = if (night) 0xFF8FB0D8.toInt() else 0xFF7FB5E6.toInt()
        canvas.drawCircle(w * 0.62f, h * 0.735f, h * 0.016f, paint)

        if (night) {
            // 小夜灯的光晕
            paint.color = 0x33FFE7A3
            canvas.drawCircle(w * 0.12f, h * 0.62f, h * 0.11f, paint)
            paint.color = 0xFFFFE7A3.toInt()
            canvas.drawRoundRect(RectF(w * 0.10f, h * 0.60f, w * 0.14f, h * 0.66f), h * 0.01f, h * 0.01f, paint)
        }
    }

    // ---------- 宠物周围的道具 ----------

    /** 生病宠物专属的小房间：一面墙、一块地垫，只放窝，不出现教室/院子等其它背景 */
    private fun drawSickNest(
        canvas: Canvas,
        cellLeft: Float,
        cellTop: Float,
        cellRight: Float,
        cellBottom: Float,
        r: RectF
    ) {
        val inset = (cellRight - cellLeft) * 0.015f
        val box = RectF(cellLeft + inset, cellTop + inset, cellRight - inset, cellBottom - inset)
        paint.color = 0xFFF8F1E6.toInt()
        canvas.drawRoundRect(box, box.height() * 0.05f, box.height() * 0.05f, paint)

        // 墙脚线和地板
        val floorY = box.top + box.height() * 0.66f
        paint.color = 0xFFEDDFCB.toInt()
        canvas.drawRect(box.left, floorY, box.right, box.bottom, paint)
        paint.color = 0xFFDCCBB4.toInt()
        canvas.drawRect(box.left, floorY, box.right, floorY + box.height() * 0.018f, paint)

        // 窝下的小地垫
        paint.color = 0xFFF0DCC2.toInt()
        canvas.drawOval(RectF(
            r.centerX() - r.width() * 0.72f, r.bottom - r.height() * 0.10f,
            r.centerX() + r.width() * 0.72f, r.bottom + r.height() * 0.08f
        ), paint)
    }

    private fun drawPetSpot(canvas: Canvas, r: RectF, pose: PetPose, sick: Boolean, selected: Boolean, t: Float) {
        val cx = r.centerX()
        val footY = r.bottom

        // 窝：睡觉、生病、在家刷牙午睡
        val inNest = pose == PetPose.SLEEP || pose == PetPose.SICK ||
            place == ScenePlace.NEST
        if (inNest) {
            paint.color = 0xFFE3C39B.toInt()
            canvas.drawOval(RectF(cx - r.width() * 0.62f, footY - r.height() * 0.22f,
                cx + r.width() * 0.62f, footY + r.height() * 0.06f), paint)
            paint.color = 0xFFF6E3C8.toInt()
            canvas.drawOval(RectF(cx - r.width() * 0.48f, footY - r.height() * 0.18f,
                cx + r.width() * 0.48f, footY + r.height() * 0.02f), paint)
            if (pose == PetPose.SLEEP || pose == PetPose.SICK) {
                // 小被子只盖住身体下半截
                paint.color = 0xFF9DB6E8.toInt()
                canvas.drawRoundRect(RectF(cx - r.width() * 0.40f, footY - r.height() * 0.055f,
                    cx + r.width() * 0.40f, footY + r.height() * 0.005f), r.height() * 0.03f, r.height() * 0.03f, paint)
            }
        }

        // 地垫高亮选中
        if (selected) {
            paint.color = 0x553B82F6
            canvas.drawOval(RectF(cx - r.width() * 0.60f, footY - r.height() * 0.05f,
                cx + r.width() * 0.60f, footY + r.height() * 0.10f), paint)
        }

        when (pose) {
            PetPose.EAT -> {
                // 饭碗
                val bowlY = footY - r.height() * 0.04f
                paint.color = 0xFFE38B6B.toInt()
                canvas.drawRoundRect(RectF(cx + r.width() * 0.18f, bowlY - r.height() * 0.07f,
                    cx + r.width() * 0.46f, bowlY), r.height() * 0.03f, r.height() * 0.03f, paint)
                paint.color = 0xFFF6D7A6.toInt()
                canvas.drawOval(RectF(cx + r.width() * 0.18f, bowlY - r.height() * 0.095f,
                    cx + r.width() * 0.46f, bowlY - r.height() * 0.055f), paint)
                paint.color = 0xFFB5654A.toInt()
                canvas.drawCircle(cx + r.width() * 0.27f, bowlY - r.height() * 0.077f, r.height() * 0.012f, paint)
                canvas.drawCircle(cx + r.width() * 0.36f, bowlY - r.height() * 0.080f, r.height() * 0.010f, paint)
            }
            PetPose.BRUSH -> {
                // 牙刷和泡泡
                val by = footY - r.height() * 0.05f
                paint.color = 0xFF7FB5E6.toInt()
                canvas.drawRoundRect(RectF(cx + r.width() * 0.24f, by - r.height() * 0.13f,
                    cx + r.width() * 0.30f, by - r.height() * 0.02f), r.height() * 0.02f, r.height() * 0.02f, paint)
                paint.color = 0xFFFFFFFF.toInt()
                canvas.drawRoundRect(RectF(cx + r.width() * 0.225f, by - r.height() * 0.16f,
                    cx + r.width() * 0.315f, by - r.height() * 0.125f), r.height() * 0.015f, r.height() * 0.015f, paint)
                repeat(3) { i ->
                    val bx = cx + r.width() * (0.34f + i * 0.06f)
                    val byy = by - r.height() * (0.18f + 0.04f * sin((t + i * 0.2f) * Math.PI * 2).toFloat())
                    paint.color = 0x88FFFFFF.toInt()
                    canvas.drawCircle(bx, byy, r.height() * 0.022f, paint)
                }
            }
            PetPose.CLASS, PetPose.DESK -> {
                // 课桌 / 书桌
                val deskTop = footY - r.height() * 0.06f
                paint.color = 0xFFC99B6C.toInt()
                canvas.drawRoundRect(RectF(cx - r.width() * 0.55f, deskTop,
                    cx + r.width() * 0.55f, deskTop + r.height() * 0.05f), r.height() * 0.012f, r.height() * 0.012f, paint)
                paint.color = 0xFFB0804F.toInt()
                canvas.drawRect(cx - r.width() * 0.48f, deskTop + r.height() * 0.05f,
                    cx - r.width() * 0.44f, deskTop + r.height() * 0.16f, paint)
                canvas.drawRect(cx + r.width() * 0.44f, deskTop + r.height() * 0.05f,
                    cx + r.width() * 0.48f, deskTop + r.height() * 0.16f, paint)
                // 书本
                paint.color = 0xFFF7F2E6.toInt()
                canvas.drawRoundRect(RectF(cx + r.width() * 0.12f, deskTop - r.height() * 0.035f,
                    cx + r.width() * 0.42f, deskTop + r.height() * 0.005f), r.height() * 0.006f, r.height() * 0.006f, paint)
                paint.color = 0xFFE07A6A.toInt()
                canvas.drawRect(cx + r.width() * 0.12f, deskTop - r.height() * 0.035f,
                    cx + r.width() * 0.155f, deskTop + r.height() * 0.005f, paint)
                if (pose == PetPose.DESK) {
                    // 小台灯
                    paint.color = 0xFF5C6B7A.toInt()
                    canvas.drawRect(cx - r.width() * 0.44f, deskTop - r.height() * 0.10f,
                        cx - r.width() * 0.425f, deskTop + r.height() * 0.01f, paint)
                    paint.color = 0xFFFFD98A.toInt()
                    path.reset()
                    path.moveTo(cx - r.width() * 0.46f, deskTop - r.height() * 0.165f)
                    path.lineTo(cx - r.width() * 0.35f, deskTop - r.height() * 0.165f)
                    path.lineTo(cx - r.width() * 0.30f, deskTop - r.height() * 0.10f)
                    path.lineTo(cx - r.width() * 0.50f, deskTop - r.height() * 0.10f)
                    path.close()
                    canvas.drawPath(path, paint)
                }
            }
            else -> Unit
        }
    }

    private fun drawZzz(canvas: Canvas, r: RectF, t: Float) {
        paint.textSize = r.height() * 0.13f
        paint.color = 0xCC7A6A56.toInt()
        val x = r.right - r.width() * 0.10f
        val y = r.bottom - r.height() * 0.95f
        canvas.drawText("z", x, y, paint)
        paint.textSize = r.height() * 0.09f
        canvas.drawText("z", x + r.width() * 0.10f, y - r.height() * 0.12f, paint)
        canvas.drawText("z", x + r.width() * 0.18f, y - r.height() * 0.22f, paint)
    }

    private fun drawIv(canvas: Canvas, r: RectF, t: Float) {
        val x = r.left - r.width() * 0.02f
        val top = r.top - r.height() * 0.10f
        val bottom = r.bottom - r.height() * 0.02f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r.height() * 0.014f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0xFF9AA5B1.toInt()
        canvas.drawLine(x, top, x, bottom, paint)
        canvas.drawLine(x, top, x + r.width() * 0.16f, top, paint)
        paint.style = Paint.Style.FILL

        // 药瓶
        paint.color = 0xFFDDF0E4.toInt()
        canvas.drawRoundRect(RectF(x + r.width() * 0.02f, top + r.height() * 0.01f,
            x + r.width() * 0.14f, top + r.height() * 0.15f), r.height() * 0.02f, r.height() * 0.02f, paint)
        paint.color = 0xFF8FC9A8.toInt()
        canvas.drawRoundRect(RectF(x + r.width() * 0.02f, top + r.height() * 0.08f,
            x + r.width() * 0.14f, top + r.height() * 0.15f), r.height() * 0.015f, r.height() * 0.015f, paint)

        // 输液管
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r.height() * 0.008f
        paint.color = 0xCC8FC9A8.toInt()
        path.reset()
        path.moveTo(x + r.width() * 0.08f, top + r.height() * 0.15f)
        path.cubicTo(
            x + r.width() * 0.08f, top + r.height() * 0.30f,
            x + r.width() * 0.28f, top + r.height() * 0.40f,
            x + r.width() * 0.24f, top + r.height() * 0.55f
        )
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL

        // 滴液动画
        val drop = (t * 3f) % 1f
        paint.color = 0xFF9AD3B4.toInt()
        canvas.drawCircle(x + r.width() * 0.08f, top + r.height() * (0.17f + drop * 0.10f), r.height() * 0.012f, paint)
    }

    private fun drawNameTag(canvas: Canvas, pet: Pet, r: RectF, selected: Boolean) {
        val text = pet.name
        paint.textSize = r.height() * 0.085f
        val tw = paint.measureText(text)
        val padH = r.height() * 0.035f
        val boxW = tw + padH * 2
        val boxH = paint.textSize * 1.9f
        val left = r.centerX() - boxW / 2f
        val top = r.bottom + r.height() * 0.03f
        rect.set(left, top, left + boxW, top + boxH)

        paint.color = if (selected) 0xFF3B82F6.toInt() else 0xE6FFFFFF.toInt()
        canvas.drawRoundRect(rect, boxH / 2f, boxH / 2f, paint)
        paint.color = if (selected) Color.WHITE else 0xFF4A4036.toInt()
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(text, rect.centerX(), rect.centerY() + paint.textSize * 0.36f, paint)
        paint.textAlign = Paint.Align.LEFT

        // 健康小圆点
        paint.color = when {
            pet.health >= 80 -> 0xFF63B26B.toInt()
            pet.health >= 60 -> 0xFFE0A93C.toInt()
            else -> 0xFFD9534F.toInt()
        }
        canvas.drawCircle(rect.right + boxH * 0.35f, rect.centerY(), boxH * 0.16f, paint)
    }

    private fun drawBubble(canvas: Canvas, text: String, petRect: RectF, w: Float, h: Float, cellW: Float) {
        paint.textSize = h * 0.0255f
        val maxWidth = min(cellW * 0.88f, w * 0.34f)
        val lines = wrap(text, maxWidth - h * 0.04f)
        val lineHeight = paint.textSize * 1.32f
        val boxW = maxWidth
        val boxH = lineHeight * lines.size + h * 0.030f
        var left = petRect.centerX() - boxW / 2f
        left = left.coerceIn(h * 0.02f, w - boxW - h * 0.02f)
        val top = (petRect.top - boxH - h * 0.02f).coerceAtLeast(h * 0.01f)
        rect.set(left, top, left + boxW, top + boxH)

        paint.color = 0xF7FFFDF7.toInt()
        canvas.drawRoundRect(rect, h * 0.022f, h * 0.022f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = h * 0.003f
        paint.color = 0xFFE7D7C0.toInt()
        canvas.drawRoundRect(rect, h * 0.022f, h * 0.022f, paint)
        paint.style = Paint.Style.FILL

        // 小三角
        path.reset()
        path.moveTo(petRect.centerX() - h * 0.014f, rect.bottom)
        path.lineTo(petRect.centerX() + h * 0.014f, rect.bottom)
        path.lineTo(petRect.centerX(), rect.bottom + h * 0.018f)
        path.close()
        paint.color = 0xF7FFFDF7.toInt()
        canvas.drawPath(path, paint)

        paint.color = 0xFF5A4B3C.toInt()
        lines.forEachIndexed { i, line ->
            canvas.drawText(line, rect.left + h * 0.02f, rect.top + h * 0.022f + paint.textSize * (i + 0.98f), paint)
        }
    }

    private fun wrap(text: String, maxWidth: Float): List<String> {
        val result = mutableListOf<String>()
        var line = StringBuilder()
        text.forEach { ch ->
            if (ch == '\n') {
                result.add(line.toString())
                line = StringBuilder()
                return@forEach
            }
            line.append(ch)
            if (paint.measureText(line.toString()) > maxWidth && line.length > 1) {
                line.deleteCharAt(line.length - 1)
                result.add(line.toString())
                line = StringBuilder().append(ch)
            }
        }
        if (line.isNotEmpty()) result.add(line.toString())
        return if (result.isEmpty()) listOf("") else result.take(4)
    }

    private fun drawEmpty(canvas: Canvas, w: Float, h: Float) {
        paint.textSize = h * 0.05f
        paint.color = 0xFF9A8B78.toInt()
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("这里还空着，去家长设置领养一只小宠物吧", w / 2f, h * 0.52f, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    init {
        // 持续刷新做呼吸、眨眼、滴液这些小动画
        postOnAnimation(object : Runnable {
            override fun run() {
                invalidate()
                postOnAnimation(this)
            }
        })
    }
}