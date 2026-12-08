package com.aitv.launcher.voice

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import com.aitv.launcher.Prefs
import com.aitv.launcher.launcher.AppRepo
import com.aitv.launcher.ui.AllAppsActivity
import com.aitv.launcher.ui.BrowserActivity
import com.aitv.launcher.ui.DownloadActivity
import com.aitv.launcher.ui.GalleryActivity
import com.aitv.launcher.ui.GrowthActivity
import com.aitv.launcher.ui.LiveActivity
import com.aitv.launcher.ui.MainActivity
import com.aitv.launcher.ui.MediaActivity
import com.aitv.launcher.ui.MusicActivity
import com.aitv.launcher.ui.SettingsActivity
import com.aitv.launcher.ui.VideoActivity
import com.aitv.launcher.weather.WeatherRepo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 把 VoiceCommand 落到具体动作上，并给出一句「小智」要说的话。
 * 所有 startActivity 都从语音面板发起，面板随后自己关闭。
 */
object VoiceExecutor {

    const val LIVE_ACTION = "com.aitv.launcher.voice.LIVE"
    const val LIVE_CMD = "voice_cmd"
    const val LIVE_CMD_NEXT = "next"
    const val LIVE_CMD_PREV = "prev"

    fun execute(activity: Activity, command: VoiceCommand): String {
        return try {
            when (command) {
                is VoiceCommand.OpenPage -> openPage(activity, command.page)
                is VoiceCommand.OpenApp -> openApp(activity, command.label)
                is VoiceCommand.Live -> live(activity, command)
                is VoiceCommand.Player -> player(activity, command)
                is VoiceCommand.Tell -> tell(command.text)
                is VoiceCommand.Say -> command.text.ifBlank { "这个我还不太懂" }
                is VoiceCommand.Device -> {
                    val result = DeviceTools.run(
                        activity,
                        DeviceTools.Call(
                            kind = DeviceTools.Kind.of(command.type) ?: DeviceTools.Kind.PLAY,
                            module = DeviceTools.Module.of(command.module),
                            value = command.value,
                            key = command.key
                        )
                    )
                    result.speech
                }
                is VoiceCommand.Tool -> DeviceTools.invoke(activity, command.name, command.args).speech
                VoiceCommand.GoHome -> {
                    activity.startActivity(
                        Intent(activity, MainActivity::class.java).addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        )
                    )
                    "好，回桌面"
                }
                VoiceCommand.Back -> "好的，按遥控器返回键退出当前页面"
                VoiceCommand.Unknown -> "没听清，再说一次"
            }
        } catch (t: Throwable) {
            "执行失败：${t.javaClass.simpleName}"
        }
    }

    private fun openPage(activity: Activity, page: VoiceCommand.Page): String {
        val target: Class<*> = when (page) {
            VoiceCommand.Page.LIVE -> LiveActivity::class.java
            VoiceCommand.Page.MEDIA -> MediaActivity::class.java
            VoiceCommand.Page.MUSIC -> MusicActivity::class.java
            VoiceCommand.Page.VIDEO -> VideoActivity::class.java
            VoiceCommand.Page.GALLERY -> GalleryActivity::class.java
            VoiceCommand.Page.GROWTH -> GrowthActivity::class.java
            VoiceCommand.Page.APPS -> AllAppsActivity::class.java
            VoiceCommand.Page.SETTINGS -> SettingsActivity::class.java
            VoiceCommand.Page.DOWNLOAD -> DownloadActivity::class.java
            VoiceCommand.Page.BROWSER -> BrowserActivity::class.java
        }
        activity.startActivity(Intent(activity, target))
        return "正在打开${page.title}"
    }

    private fun openApp(activity: Activity, label: String): String {
        val keyword = label.replace("打开", "").replace("启动", "").replace("应用", "").trim()
        if (keyword.isBlank()) return "要打开哪个应用？"
        val apps = AppRepo.load(activity)
        val hit = apps.firstOrNull { it.label == keyword }
            ?: apps.firstOrNull { it.label.contains(keyword, true) }
            ?: apps.firstOrNull { keyword.contains(it.label, true) && it.label.length >= 2 }
        if (hit == null) return "没找到叫${keyword}的应用"
        return if (AppRepo.launch(activity, hit.packageName)) "正在打开${hit.label}" else "打不开${hit.label}"
    }

    private fun live(activity: Activity, command: VoiceCommand.Live): String {
        when (command.action) {
            VoiceCommand.LiveAction.NEXT, VoiceCommand.LiveAction.PREV -> {
                val cmd = if (command.action == VoiceCommand.LiveAction.NEXT) LIVE_CMD_NEXT else LIVE_CMD_PREV
                val intent = Intent(LIVE_ACTION).setPackage(activity.packageName)
                    .putExtra(LIVE_CMD, cmd)
                if (LiveActivity.isAlive()) {
                    activity.sendBroadcast(intent)
                } else {
                    // 直播页不在栈里：先打开频道墙，再把换台指令补发过去
                    activity.startActivity(Intent(activity, LiveActivity::class.java))
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        runCatching { activity.sendBroadcast(intent) }
                    }, 1_200L)
                }
                return if (command.action == VoiceCommand.LiveAction.NEXT) "换下一个台" else "换上一个台"
            }
            VoiceCommand.LiveAction.BY_NAME, VoiceCommand.LiveAction.OPEN -> {
                val name = command.target.ifBlank { "" }
                val intent = Intent(activity, LiveActivity::class.java)
                    .putExtra(LiveActivity.EXTRA_CHANNEL_NAME, name)
                activity.startActivity(intent)
                return if (name.isBlank()) "打开直播" else "找$name"
            }
        }
    }

    private fun player(activity: Activity, command: VoiceCommand.Player): String {
        val am = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return when (command.action) {
            VoiceCommand.PlayerAction.VOLUME_UP -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "音量 ${currentVolume(am)}"
            }
            VoiceCommand.PlayerAction.VOLUME_DOWN -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                "音量 ${currentVolume(am)}"
            }
            VoiceCommand.PlayerAction.MUTE -> {
                val muted = !isMuted(am)
                setMuted(am, muted)
                if (muted) "已静音" else "已恢复声音"
            }
            VoiceCommand.PlayerAction.VOLUME_SET -> {
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val target = (command.value / 100f * max).toInt().coerceIn(0, max)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
                "音量 ${command.value}"
            }
            VoiceCommand.PlayerAction.PLAY_PAUSE -> {
                sendMediaKey(activity, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                "好"
            }
        }
    }

    private fun sendMediaKey(activity: Activity, code: Int) {
        val am = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    private fun currentVolume(am: AudioManager): Int {
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return (cur * 100f / max).toInt().coerceIn(0, 100)
    }

    private fun isMuted(am: AudioManager): Boolean = if (Build.VERSION.SDK_INT >= 23) {
        am.isStreamMute(AudioManager.STREAM_MUSIC)
    } else {
        am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
    }

    private fun setMuted(am: AudioManager, muted: Boolean) {
        if (Build.VERSION.SDK_INT >= 23) {
            am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (muted) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE,
                0
            )
        } else {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (muted) am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            else am.setStreamVolume(AudioManager.STREAM_MUSIC, max / 2, 0)
        }
    }

    private fun tell(kind: String): String {
        val now = Date()
        return when (kind) {
            "time" -> "现在是 " + SimpleDateFormat("H点mm分", Locale.CHINA).format(now)
            "date" -> {
                val week = arrayOf("星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六")
                "今天是 " + SimpleDateFormat("M月d日", Locale.CHINA).format(now) + " " +
                    week[(java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_WEEK) - 1).coerceIn(0, 6)]
            }
            "weather" -> {
                val info = WeatherRepo.cached()
                if (info == null) "${Prefs.city}的天气还没拿到，稍后再问一次"
                else "${info.city}现在${info.desc}，${info.temp}度，${info.low}到${info.high}度"
            }
            else -> kind
        }
    }

    /** 语音面板关闭后交给系统主线程用的空 Bundle，避免个别机型 onNewIntent 判空 */
    val emptyExtras: Bundle = Bundle()
}
