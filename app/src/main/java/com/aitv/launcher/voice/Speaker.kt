package com.aitv.launcher.voice

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.aitv.launcher.App
import com.aitv.launcher.Prefs
import java.util.Locale

/**
 * 小智的声音：唤醒用短提示音（不干扰录音），执行结果用系统 TTS 播报。
 * 电视没有中文 TTS 引擎时静默降级，界面上的文字照常显示。
 */
object Speaker {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending: String? = null
    private var tone: ToneGenerator? = null

    fun beep(high: Boolean = true) {
        try {
            val gen = tone ?: ToneGenerator(AudioManager.STREAM_MUSIC, 70).also { tone = it }
            gen.startTone(if (high) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK, 130)
        } catch (t: Throwable) {
            // 没有音频输出也无所谓
        }
    }

    fun speak(text: String) {
        if (text.isBlank() || !Prefs.voiceTtsEnabled) return
        val engine = ensureEngine()
        if (engine == null) {
            pending = text
            return
        }
        if (!ready) {
            pending = text
            return
        }
        runCatching {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "mytv-voice")
        }
    }

    private fun ensureEngine(): TextToSpeech? {
        tts?.let { return it }
        return try {
            val engine = TextToSpeech(App.ctx) { status ->
                ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    tts?.language = Locale.SIMPLIFIED_CHINESE
                    tts?.setSpeechRate(1.05f)
                    pending?.let { text ->
                        pending = null
                        runCatching { tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "mytv-voice") }
                    }
                }
            }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) = Unit
                @Deprecated("兼容旧系统")
                override fun onError(utteranceId: String?) = Unit
            })
            tts = engine
            engine
        } catch (t: Throwable) {
            null
        }
    }

    fun shutdown() {
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        ready = false
        runCatching { tone?.release() }
        tone = null
    }

    fun speakIn(ctx: Context, text: String) = speak(text)
}