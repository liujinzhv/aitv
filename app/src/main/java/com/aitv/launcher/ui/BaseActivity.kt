package com.aitv.launcher.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.os.Bundle
import com.aitv.launcher.usage.UsageLog
import com.aitv.launcher.util.DeviceMode
import com.aitv.launcher.util.UiScale

/**
 * 所有页面的基类：
 * 电视上保持原来的横版界面（按 1280x720dp 画布做密度适配）；
 * 手机上默认锁竖屏、用 layout-port 里单独排的手机布局，密度用系统原生值。
 *
 * 例外：萌宠家园、开心农场这类"游戏场景"页面，手机上也强制横屏并按电视画布缩放，
 * 子类把 [gameLandscape] 覆盖成 true 即可。
 */
open class BaseActivity : Activity() {

    /** 游戏类页面：手机上也要横屏 */
    protected open val gameLandscape: Boolean = false

    /** 当前是不是手机竖屏形态，子类按它决定卡片怎么排 */
    protected var isPhonePortrait = false
        private set

    override fun attachBaseContext(newBase: Context) {
        val phone = DeviceMode.isPhone(newBase)
        isPhonePortrait = phone && !gameLandscape
        super.attachBaseContext(
            if (isPhonePortrait) UiScale.portrait(newBase) else UiScale.wrap(newBase)
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        requestedOrientation = if (isPhonePortrait) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        super.onCreate(savedInstanceState)
    }

    /** 使用记录里显示的名字，子类要特殊叫法时覆盖 */
    protected open val usageModule: String
        get() = UsageLog.labelFor(javaClass)

    override fun onResume() {
        super.onResume()
        UsageLog.begin(this, usageModule)
    }

    override fun onPause() {
        UsageLog.end(this, usageModule)
        super.onPause()
    }
}
