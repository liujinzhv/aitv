package com.aitv.launcher.util

import android.content.Context
import android.content.pm.PackageManager

/**
 * 设备形态判断：电视 / 手机。
 *
 * 电视（遥控器、横屏 720dp+）保持原来的横版电视界面；
 * 手机（有触摸屏且最小宽度 < 600dp）走竖屏界面，布局在 layout-port 里单独排。
 */
object DeviceMode {

    fun isPhone(ctx: Context): Boolean = try {
        val pm = ctx.packageManager
        val touch = pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
        val smallest = ctx.resources.configuration.smallestScreenWidthDp
        touch && smallest in 1..599
    } catch (t: Throwable) {
        false
    }
}
