package com.aitv.launcher.ui

import android.app.Activity
import android.content.Context
import com.aitv.launcher.util.UiScale

/**
 * 所有页面的基类：统一做屏幕适配，电视保持原样，手机上按画布比例整体缩放。
 */
open class BaseActivity : Activity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(UiScale.wrap(newBase))
    }
}
