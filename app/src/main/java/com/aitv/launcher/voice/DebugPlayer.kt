package com.aitv.launcher.voice

import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import com.aitv.launcher.App
import java.io.File

/**
 * 调试用播放器：外部目录里放了 play_wake.wav 就开机播一遍，
 * 用来在没有真人说话的情况下验证「电视扬声器 → 电视麦克风 → 唤醒」整条链路。
 */
object DebugPlayer {

    fun playIfRequested(ctx: Context) {
        val dir = ctx.getExternalFilesDir(null) ?: return
        val wav = File(dir, "play_wake.wav")
        if (!wav.exists()) return
        // 等常驻监听把模型加载好、麦克风打开再放，避免抢跑
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            play(ctx, wav)
        }, 7000)
    }

    private fun play(ctx: Context, wav: File) {
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            runCatching { am.setStreamVolume(AudioManager.STREAM_MUSIC, max, 0) }
            val player = MediaPlayer()
            player.setAudioStreamType(AudioManager.STREAM_MUSIC)
            player.setDataSource(wav.absolutePath)
            player.setVolume(1f, 1f)
            player.setOnCompletionListener {
                App.log("调试播放完成")
                runCatching { player.release() }
                wav.delete()
            }
            player.prepare()
            player.start()
            App.log("调试播放开始：${wav.name}")
        } catch (t: Throwable) {
            App.logWarn("调试播放失败", t)
        }
    }
}
