package com.aitv.launcher.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.aitv.launcher.Prefs

/** 识别回调：partial 用于唤醒词抢先判断，final 是一句话的最终结果 */
class AsrListener(
    val onPartial: (String) -> Unit = {},
    val onFinal: (String) -> Unit = {},
    val onSpeechStart: () -> Unit = {},
    val onError: (String) -> Unit = {},
    /** 在录音线程直接回调，不经主线程，避免界面卡顿时把唤醒响应拖慢几秒 */
    val onPartialRaw: (String) -> Unit = {}
)

interface AsrSession {
    fun start()

    /** 停下来并把已听到的内容按 final 交出去 */
    fun stop()

    /** 直接丢弃，不再回调 */
    fun cancel()
}

interface AsrEngine {
    fun isAvailable(): Boolean
    fun open(listener: AsrListener): AsrSession

    companion object {
        fun create(ctx: Context, wakeGrammar: String? = null): AsrEngine {
            val cloud = CloudAsrEngine(ctx)
            val offline = VoskAsrEngine(ctx, wakeGrammar)
            when (Prefs.voiceAsrMode) {
                "cloud" -> return cloud
                "offline" -> return offline
            }
            val system = SystemAsrEngine(ctx)
            // 电视没有系统语音识别（这台 TCL 就没有）时，用包内离线模型兜底；
            // 离线模型还没解压完、云端又配好了，才退到云端。
            return when {
                system.isAvailable() -> system
                offline.isAvailable() -> offline
                cloud.isAvailable() -> cloud
                else -> offline
            }
        }
    }
}

/**
 * 系统自带语音识别（电视多是厂商预置的语音引擎）。
 * 一句话结束后自动续听，形成常驻监听。
 */
class SystemAsrEngine(private val ctx: Context) : AsrEngine {

    override fun isAvailable(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(ctx)
    } catch (t: Throwable) {
        false
    }

    override fun open(listener: AsrListener): AsrSession = Session(listener)

    private inner class Session(private val listener: AsrListener) : RecognitionListener, AsrSession {

        private val main = Handler(Looper.getMainLooper())
        private var recognizer: SpeechRecognizer? = null
        private var stopped = false
        private var restarting = false
        private var silenceCount = 0
        private var lastText = ""

        private val restart = Runnable { begin() }

        override fun start() {
            main.post { begin() }
        }

        private fun begin() {
            if (stopped) return
            if (recognizer == null) {
                recognizer = try {
                    SpeechRecognizer.createSpeechRecognizer(ctx).also { it.setRecognitionListener(this) }
                } catch (t: Throwable) {
                    listener.onError("系统语音识别不可用")
                    return
                }
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1000)
            }
            lastText = ""
            silenceCount = 0
            runCatching { recognizer?.startListening(intent) }
        }

        override fun stop() {
            stopped = true
            main.post {
                main.removeCallbacks(restart)
                runCatching { recognizer?.stopListening() }
                if (lastText.isNotBlank()) listener.onFinal(lastText)
                release()
            }
        }

        override fun cancel() {
            stopped = true
            main.post {
                main.removeCallbacks(restart)
                runCatching { recognizer?.cancel() }
                release()
            }
        }

        private fun release() {
            runCatching { recognizer?.destroy() }
            recognizer = null
        }

        private fun scheduleRestart(delayMs: Long) {
            if (stopped || restarting) return
            restarting = true
            main.postDelayed({
                restarting = false
                begin()
            }, delayMs)
        }

        override fun onReadyForSpeech(params: Bundle?) = Unit

        override fun onBeginningOfSpeech() {
            listener.onSpeechStart()
        }

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            // 静音超时在常驻监听里是常态，不算错误，直接续听
            if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
            ) {
                scheduleRestart(300)
            } else {
                scheduleRestart(1200)
            }
        }

        override fun onResults(results: Bundle?) {
            val text = firstResult(results)
            if (text.isNotBlank()) listener.onFinal(text) else listener.onFinal(lastText)
            lastText = ""
            scheduleRestart(180)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = firstResult(partialResults)
            if (text.isNotBlank()) {
                lastText = text
                listener.onPartial(text)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        private fun firstResult(bundle: Bundle?): String =
            bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull { it.isNotBlank() }
                ?.trim()
                .orEmpty()
    }
}

internal fun hasMicPermission(ctx: Context): Boolean =
    ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/** 给设置页展示用：这台电视到底有没有系统语音识别服务 */
object SystemAsrProbe {
    val available: Boolean
        get() = runCatching {
            SpeechRecognizer.isRecognitionAvailable(com.aitv.launcher.App.ctx)
        }.getOrDefault(false)
}