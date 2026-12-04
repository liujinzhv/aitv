package com.aitv.launcher

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.aitv.launcher.lock.KioskController
import com.aitv.launcher.lock.LockController
import com.aitv.launcher.lock.LockState
import com.aitv.launcher.media.ImageLoader
import com.aitv.launcher.ui.CatOverlay
import com.aitv.launcher.ui.LockScreenActivity
import com.aitv.launcher.util.SelectionFx

class App : Application() {

    private var resumedActivity: Activity? = null
    private val handler = Handler(Looper.getMainLooper())

    private val lockTick = object : Runnable {
        override fun run() {
            val activity = resumedActivity
            if (activity != null && activity !is LockScreenActivity && !LockState.locked) {
                LockController.checkAndLock(activity)
            }
            handler.postDelayed(this, LOCK_CHECK_INTERVAL)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        KioskController.prepare(this)
        installCrashLogger()
        // 常驻唤醒改成默认关闭：升级上来的老机器也先关一次，之后由用户在设置里自己开
        if (!Prefs.wakeOffMigrated) {
            Prefs.voiceWakeEnabled = false
            runCatching { com.aitv.launcher.voice.WakeService.stop(this) }
            Prefs.wakeOffMigrated = true
        }
        // 宠物被删除后可能残留的年级 / 欠缺知识点 / 答题记录 / 地块，启动时后台清一遍
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            Thread {
                runCatching { com.aitv.launcher.growth.QuizStore.purgeOrphans() }
                runCatching { com.aitv.launcher.growth.FarmStore.purgeOrphans() }
            }.start()
        }, 2000L)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {            override fun onActivityCreated(activity: Activity, savedInstanceState: android.os.Bundle?) = Unit

            override fun onActivityStarted(activity: Activity) = Unit

            override fun onActivityResumed(activity: Activity) {
                resumedActivity = activity
                // 每个页面统一补上「选中 / 焦点」效果（放大 + 描边）
                activity.window?.decorView?.post {
                    runCatching { SelectionFx.decorate(activity.window.decorView) }
                }
                // 浮动小猫：跟着页面走；长按菜单键直接唤起语音
                runCatching {
                    CatOverlay.installKeyHook(activity)
                    CatOverlay.attach(activity)
                }
                if (activity is LockScreenActivity) {
                    LockState.locked = true
                } else if (LockState.locked) {
                    // 用户从答题页按 Home 回到桌面/设置页时，重新盖住。
                    LockController.show(activity)
                } else {
                    LockController.touch()
                }
                handler.removeCallbacks(lockTick)
                handler.postDelayed(lockTick, LOCK_CHECK_INTERVAL)
            }

            override fun onActivityPaused(activity: Activity) {
                runCatching { CatOverlay.detach(activity) }
                if (resumedActivity === activity) resumedActivity = null
                handler.removeCallbacks(lockTick)
            }

            override fun onActivityStopped(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(activity: Activity, outState: android.os.Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) {
                runCatching { CatOverlay.detach(activity) }
                if (resumedActivity === activity) resumedActivity = null
            }
        })
    }

    /** 这台电视读不到 logcat，未捕获异常只能落到文件里 */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                logWarn("崩溃 thread=${thread.name}", throwable)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    /** 任意自家页面是否在前台：开机兜底闹钟用它判断「用户已经在用了，别再抢前台」 */
    fun hasVisibleUi(): Boolean = resumedActivity != null

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        ImageLoader.trimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            App.log("trim memory level=$level")
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        ImageLoader.clear()
    }

    companion object {
        private const val LOCK_CHECK_INTERVAL = 15_000L
        private lateinit var instance: App

        val ctx: Context
            get() = instance.applicationContext

        fun log(msg: String) {
            Log.d("MyTV", msg)
            writeDebug("D $msg")
        }

        fun logWarn(msg: String, t: Throwable? = null) {
            Log.w("MyTV", msg, t)
            val detail = t?.let {
                it.stackTraceToString().lineSequence().take(12).joinToString(" | ")
            }.orEmpty()
            writeDebug("W $msg $detail")
        }

        /**
         * 这台 TCL 的 logcat 读不到第三方应用日志，排查只能落到外部目录。
         * 放一个 app_log.on 才写，正常使用不产生文件。
         */
        private fun writeDebug(line: String) {
            runCatching {
                if (!::instance.isInitialized) return
                val dir = instance.getExternalFilesDir(null) ?: return
                if (!java.io.File(dir, "app_log.on").exists()) return
                val f = java.io.File(dir, "app_log.txt")
                val ts = android.text.format.DateFormat.format("HH:mm:ss", System.currentTimeMillis())
                f.appendText("$ts $line\n")
                if (f.length() > 60_000) {
                    f.writeText(f.readLines().takeLast(200).joinToString("\n", postfix = "\n"))
                }
            }
        }

        fun isUiVisible(): Boolean = runCatching { instance.hasVisibleUi() }.getOrDefault(false)
    }
}
