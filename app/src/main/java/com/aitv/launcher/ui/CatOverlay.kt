package com.aitv.launcher.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * 全局浮动小猫 + 「长按菜单键」直接唤起语音。
 *
 * - 小猫是加在 decorView 上的一个不吃焦点的 View，跟着每个页面的 resume / pause 走，
 *   页面一停就摘掉并停动画，不在后台白跑。
 * - 视频播放页（VideoPlayerActivity / LiveActivity）、语音面板、锁屏、屏保、全屏看图不加猫。
 * - 长按菜单键（>=550ms）＝选中小猫并直接开语音面板，不需要先喊「小智」；短按菜单键不再有功能。
 */
object CatOverlay {

    private const val LONG_PRESS_MS = 550L
    private val main = Handler(Looper.getMainLooper())
    private var cat: FloatingCatView? = null
    private var host: ViewGroup? = null

    /** 这些页面不显示小猫（播放视频 / 全屏内容 / 已经在语音里） */
    private val HIDDEN_ON = setOf(
        "VideoPlayerActivity",
        "LiveActivity",
        "VoiceActivity",
        "LockScreenActivity",
        "IdleSlideshowActivity",
        "PhotoViewActivity",
        "BrowserActivity"
    )

    /**
     * 这些页面不拦「长按确认键」：
     * 直播列表长按 OK 是收藏、图片页长按 OK 是设为壁纸，播放器菜单键另有用途，语音页自己就是面板。
     */
    private val NO_LONG_PRESS_INTERCEPT = setOf(
        "VideoPlayerActivity",
        "LiveActivity",
        "PhotoViewActivity",
        "VoiceActivity",
        "LockScreenActivity"
    )

    fun attach(activity: Activity) {
        if (activity.javaClass.simpleName in HIDDEN_ON) {
            detach(activity)
            return
        }
        val decor = activity.window?.decorView as? ViewGroup ?: return
        val view = cat ?: runCatching { FloatingCatView(activity) }.getOrNull() ?: return
        cat = view
        if (view.parent === decor) {
            view.start()
            return
        }
        (view.parent as? ViewGroup)?.removeView(view)
        val size = dp(activity, 84)
        val lp = FrameLayout.LayoutParams(size, size).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            rightMargin = dp(activity, 34)
            bottomMargin = dp(activity, 250)
        }
        runCatching { decor.addView(view, lp) }.onSuccess {
            host = decor
            view.start()
        }
    }

    fun detach(activity: Activity) {
        val view = cat ?: return
        val container = view.parent as? ViewGroup ?: return
        if (activity.window?.decorView !== container) return
        view.stop()
        container.removeView(view)
        host = null
    }

    /** 长按确认键：选中猫 → 直接开语音面板（一句话就执行，不用唤醒词） */
    fun onLongConfirm(activity: Activity) {
        if (activity.isFinishing || activity.javaClass.simpleName == "VoiceActivity") return
        cat?.select()
        main.postDelayed({
            if (!activity.isFinishing) {
                runCatching { VoiceActivity.open(activity) }
            }
        }, 280)
    }

    /** 给窗口装一个只拦「长按确认键」的代理，其余按键原样放行（设置键/菜单键不再抢） */
    fun installKeyHook(activity: Activity) {
        if (activity.javaClass.simpleName in NO_LONG_PRESS_INTERCEPT) return
        val window: Window = activity.window ?: return
        val current = window.callback ?: return
        if (current is LongPressInterceptor) return
        window.callback = LongPressInterceptor(current) { onLongConfirm(activity) }
    }

    private fun dp(activity: Activity, value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private class LongPressInterceptor(
        private val delegate: Window.Callback,
        private val onLongPress: () -> Unit
    ) : Window.Callback by delegate {

        private var downAt = 0L
        private var fired = false
        private var menuFired = false

        private val menuTimeout = Runnable {
            if (!menuFired) {
                menuFired = true
                onLongPress()
            }
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_MENU) {
                // 菜单键：短按不再有功能，长按 550ms 选中小猫并唤起语音
                when (event.action) {
                    KeyEvent.ACTION_DOWN -> {
                        if (event.repeatCount == 0) {
                            menuFired = false
                            main.postDelayed(menuTimeout, LONG_PRESS_MS)
                        } else if (!menuFired) {
                            main.removeCallbacks(menuTimeout)
                            menuFired = true
                            onLongPress()
                        }
                    }

                    KeyEvent.ACTION_UP -> {
                        main.removeCallbacks(menuTimeout)
                        menuFired = false
                    }
                }
                return true
            }
            if (event.keyCode != KeyEvent.KEYCODE_DPAD_CENTER &&
                event.keyCode != KeyEvent.KEYCODE_ENTER
            ) {
                return delegate.dispatchKeyEvent(event)
            }
            when (event.action) {
                KeyEvent.ACTION_DOWN -> {
                    downAt = SystemClock.uptimeMillis()
                    // 有些遥控器按住会连发 repeat，先到这个就触发
                    if (event.repeatCount > 0 && !fired) {
                        fired = true
                        onLongPress()
                        return true
                    }
                }

                KeyEvent.ACTION_UP -> {
                    val held = SystemClock.uptimeMillis() - downAt
                    if (fired) {
                        fired = false
                        return true
                    }
                    if (held in LONG_PRESS_MS..3000L) {
                        fired = true
                        onLongPress()
                        return true
                    }
                }
            }
            return delegate.dispatchKeyEvent(event)
        }
    }
}
