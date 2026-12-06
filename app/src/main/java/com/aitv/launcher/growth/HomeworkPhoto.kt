package com.aitv.launcher.growth

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import com.aitv.launcher.App
import java.io.File
import java.io.FileOutputStream
import kotlin.math.roundToInt

/**
 * 作业照片处理：把多张照片按拍摄顺序纵向拼成一张长图，再压成 JPEG。
 *
 * 为什么要拼：小模型一次看一张大图比分多次看更省时间，而且上下文里题目顺序不会乱。
 */
object HomeworkPhoto {

    private const val TARGET_WIDTH = 1100
    private const val MAX_TOTAL_HEIGHT = 5000
    private const val GAP = 12

    /**
     * 关键约束：小模型（mimo-v2.6）看图按像素折算 token，约 784 像素/token。
     * 超过 3M 像素就会撞上下文上限直接 400，所以整图总像素必须压在这个预算内。
     */
    private const val MAX_TOTAL_PIXELS = 2_200_000.0

    /** 读一张照片，按目标宽度等比缩放 */
    private fun loadScaled(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching {
            App.ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = maxOf(1, (bounds.outWidth.toFloat() / TARGET_WIDTH).roundToInt())
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = runCatching {
            App.ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        }.getOrNull() ?: return null
        val scale = TARGET_WIDTH.toFloat() / raw.width
        val h = (raw.height * scale).roundToInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(raw, TARGET_WIDTH, h, true)
        if (scaled !== raw) raw.recycle()
        return scaled
    }

    /**
     * 拼接多张照片，返回临时文件；没有可用照片返回 null。
     * 总高度超过上限时按比例整体缩小，避免发出去太大。
     */
    fun stitch(uris: List<Uri>): File? {
        val bitmaps = uris.mapNotNull { loadScaled(it) }
        if (bitmaps.isEmpty()) return null
        return try {
            val total = bitmaps.sumOf { it.height } + GAP * (bitmaps.size - 1)
            var scale = if (total > MAX_TOTAL_HEIGHT) MAX_TOTAL_HEIGHT.toFloat() / total else 1f
            // 再按像素预算收一次：宽度 * 高度 不能超过 MAX_TOTAL_PIXELS
            val pixels = TARGET_WIDTH * total * scale * scale
            if (pixels > MAX_TOTAL_PIXELS) scale *= (MAX_TOTAL_PIXELS / pixels).toFloat()
            val width = (TARGET_WIDTH * scale).roundToInt().coerceAtLeast(64)
            val height = (total * scale).roundToInt().coerceAtLeast(64)
            val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            var y = 0f
            bitmaps.forEach { bmp ->
                val h = bmp.height * scale
                canvas.drawBitmap(bmp, null, android.graphics.RectF(0f, y, width.toFloat(), y + h), paint)
                y += h + GAP * scale
            }
            val file = File(App.ctx.cacheDir, "homework_stitch.jpg")
            FileOutputStream(file).use { out.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            out.recycle()
            file
        } finally {
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
        }
    }
}
