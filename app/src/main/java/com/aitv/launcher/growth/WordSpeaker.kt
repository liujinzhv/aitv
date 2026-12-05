package com.aitv.launcher.growth

import android.speech.tts.TextToSpeech
import com.aitv.launcher.App
import java.util.Locale

/**
 * 英文单词发音：单独一条 TTS 通道，固定用美式英语，不跟 [com.aitv.launcher.voice.Speaker] 的中文播报抢引擎。
 *
 * 电视上没有英文语音包 / 没有 TTS 引擎时静默降级：音标照常显示，只是不出声。
 */
object WordSpeaker {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var broken = false
    private var pending: String? = null

    /** 进游戏页先预热，第一次点词就不用等引擎初始化 */
    fun warm() {
        if (broken) return
        ensure()
    }

    fun speak(word: String) {
        val text = word.trim()
        if (text.isEmpty() || broken) return
        val engine = ensure() ?: return
        if (!ready) {
            pending = text
            return
        }
        runCatching {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE)
        }
    }

    private fun ensure(): TextToSpeech? {
        tts?.let { return it }
        return try {
            val engine = TextToSpeech(App.ctx) { status ->
                if (status != TextToSpeech.SUCCESS) {
                    broken = true
                    return@TextToSpeech
                }
                val current = tts ?: return@TextToSpeech
                val us = runCatching { current.setLanguage(Locale.US) }.getOrDefault(-1)
                if (us == TextToSpeech.LANG_MISSING_DATA || us == TextToSpeech.LANG_NOT_SUPPORTED) {
                    val uk = runCatching { current.setLanguage(Locale.UK) }.getOrDefault(-1)
                    if (uk == TextToSpeech.LANG_MISSING_DATA || uk == TextToSpeech.LANG_NOT_SUPPORTED) {
                        // 没有英文语音包：不报错、不弹窗，只是不出声
                        broken = true
                        return@TextToSpeech
                    }
                }
                runCatching { current.setSpeechRate(0.9f) }
                ready = true
                pending?.let { text ->
                    pending = null
                    runCatching { current.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE) }
                }
            }
            tts = engine
            engine
        } catch (t: Throwable) {
            broken = true
            null
        }
    }

    private const val UTTERANCE = "mytv-word-en"
}
