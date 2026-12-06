package com.aitv.launcher.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.Window

/**
 * 「长按菜单键 / 长按确认键」直接唤起语音面板，不需要先喊唤醒词。
 * 短按菜单键不再有功能。
 *
 * 以前这里还挂着一只浮动小猫，现已去掉，只保留按键代理。
 */
object VoiceKeyHook {

    private const val LONG_PRESS_MS = 550L
    private val main = Handler(Looper.getMainLooper())

    /**
     * 这些页面不拦「长按确认键」：
     * 直播列表长按 OK 是收藏、图片页长按 OK 是设为壁纸，播放器菜单键另有用途，语音页自己就是面板。
     */
    private val NO_LONG_PRESS_INTERCEPT = setOf(
        "VideoPlayerActivity",
        "LiveActivity",
        "PhotoViewActivity",
        "VoiceActivity",
        "LockScreenActivity",
        "WordMatchActivity",
        "WordQuizActivity",
        "WordStudyActivity",
        "HomeworkActivity"
    )

    /** 长按确认键：直接开语音面板（一句话就执行，不用唤醒词） */
    fun openVoice(activity: Activity) {
        if (activity.isFinishing || activity.javaClass.simpleName == "VoiceActivity") return
        main.postDelayed({
            if (!activity.isFinishing) {
                runCatching { VoiceActivity.open(activity) }
            }
        }, 120)
    }

    /** 给窗口装一个只拦「长按菜单键 / 长按确认键」的代理，其余按键原样放行 */
    fun install(activity: Activity) {
        if (activity.javaClass.simpleName in NO_LONG_PRESS_INTERCEPT) return
        val window: Window = activity.window ?: return
        val current = window.callback ?: return
        if (current is LongPressInterceptor) return
        window.callback = LongPressInterceptor(current) { openVoice(activity) }
    }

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
                // 菜单键：短按没有功能，长按 550ms 唤起语音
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

