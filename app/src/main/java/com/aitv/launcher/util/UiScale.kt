package com.aitv.launcher.util

import android.content.Context
import android.content.res.Configuration
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 屏幕适配：整套界面按 1280x720dp 的电视画布设计。
 *
 * 电视（1920x1080 / 240dpi，density 1.5）本来就等于 1280x720dp，不做任何改动；
 * 装到手机这种高密度小屏上时，按「宽高都能装下设计画布」的比例整体缩放 density，
 * 保证内容不被裁掉、字号与卡片比例跟电视一致，而不是简单按手机自己的 dp 硬挤。
 */
object UiScale {

    private const val DESIGN_W = 1280f
    private const val DESIGN_H = 720f

    /** 缩放比例已经接近 1 就不折腾，避免电视上出现细微差异 */
    private const val TOLERANCE = 0.05f

    fun wrap(base: Context): Context {
        return try {
            val dm = DisplayMetrics()
            val wm = base.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return base
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            val longSide = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
            val shortSide = minOf(dm.widthPixels, dm.heightPixels).toFloat()
            if (longSide <= 0f || shortSide <= 0f) return base

            // 界面全部是横屏，长边当宽，短边当高
            val target = min(longSide / DESIGN_W, shortSide / DESIGN_H)
            val current = base.resources.displayMetrics.density
            if (current <= 0f) return base
            if (abs(target - current) / current < TOLERANCE) return base

            val config = Configuration(base.resources.configuration)
            config.densityDpi = (target * 160f).roundToInt()
            base.createConfigurationContext(config)
        } catch (t: Throwable) {
            base
        }
    }

    /**
     * 手机竖屏：密度用系统原生值，不做 1280x720 缩放；
     * 但要强制把 Configuration.orientation 标成竖向，否则刚启动那一帧如果还是横向，
     * 会加载到 layout/ 里的电视横版布局，转屏后不再重建就一直是横版的样子。
     */
    fun portrait(base: Context): Context {
        return try {
            val config = Configuration(base.resources.configuration)
            if (config.orientation == Configuration.ORIENTATION_PORTRAIT) {
                base
            } else {
                config.orientation = Configuration.ORIENTATION_PORTRAIT
                if (config.screenWidthDp > 0 && config.screenWidthDp < config.screenHeightDp) {
                    val w = config.screenWidthDp
                    config.screenWidthDp = config.screenHeightDp
                    config.screenHeightDp = w
                }
                base.createConfigurationContext(config)
            }
        } catch (t: Throwable) {
            base
        }
    }
}
