package com.aitv.launcher.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import com.aitv.launcher.Prefs
import com.aitv.launcher.R
import com.aitv.launcher.databinding.ActivityVoiceBinding
import com.aitv.launcher.util.immersive
import com.aitv.launcher.voice.AiIntentResolver
import com.aitv.launcher.voice.AsrEngine
import com.aitv.launcher.voice.AsrListener
import com.aitv.launcher.voice.AsrSession
import com.aitv.launcher.voice.Speaker
import com.aitv.launcher.voice.VoiceCommand
import com.aitv.launcher.voice.VoiceExecutor
import com.aitv.launcher.voice.WakeService

/**
 * 小智的语音面板：盖在当前页面上，「在呢，请说」→ 听一句话 → 执行 → 自动关闭。
 *
 * 唤醒词由 WakeService 常驻监听负责，这个页面只处理「一次指令」，
 * 打开期间会让常驻监听让出麦克风，关掉后再交还。
 */
class VoiceActivity : BaseActivity() {

    private lateinit var binding: ActivityVoiceBinding
    private val handler = Handler(Looper.getMainLooper())
    private var session: AsrSession? = null
    private var done = false
    private var retried = false
    private var aiAnswered = false
    private var aiTimeout: Runnable? = null

    private val timeout = Runnable {
        if (!done) {
            state("没听到声音")
            finishSoon(700)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.aitv.launcher.App.log("语音面板 onCreate")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        binding = ActivityVoiceBinding.inflate(layoutInflater)
        setContentView(binding.root)
        immersive()
        // 面板开着的时候麦克风归它用，常驻唤醒先让开
        WakeService.pauseListening()

        // 调试 / 自动化入口：直接把一段文本当作识别结果
        val injected = intent.getStringExtra(EXTRA_TEXT).orEmpty()
        if (injected.isNotBlank()) {
            handleText(injected)
            return
        }

        Speaker.beep()
        state("在呢，请说")
        startListening()
        handler.postDelayed(timeout, LISTEN_TIMEOUT)
    }

    private fun startListening() {
        if (!com.aitv.launcher.voice.hasMicPermission(this)) {
            state("没有麦克风权限，去设置里打开")
            finishSoon(1600)
            return
        }
        val engine = AsrEngine.create(this)
        if (!engine.isAvailable()) {
            state(if (Prefs.voiceAsrMode == "cloud") "云端识别还没配置好" else "这台电视没有系统语音识别")
            finishSoon(1800)
            return
        }
        session = engine.open(
            AsrListener(
                onPartial = { text ->
                    if (!done) {
                        binding.voiceText.text = text
                        state("听着呢…")
                        handler.removeCallbacks(timeout)
                        handler.postDelayed(timeout, LISTEN_TIMEOUT)
                    }
                },
                onFinal = { text -> if (!done) handleText(text) },
                onSpeechStart = { state("听着呢…") },
                onError = { message -> if (!done) state(message) }
            )
        ).also { it.start() }
    }

    private fun handleText(raw: String) {
        val text = raw.trim()
        if (text.isBlank()) return
        binding.voiceText.text = text
        if (VoiceCommand.stripWake(text, Prefs.voiceWakeWord).isBlank()) {
            // 只喊了「小智」，没有指令：再等一句
            if (!retried) {
                retried = true
                state("请说指令")
                binding.voiceText.text = ""
                return
            }
            state("没听清要做什么")
            finishSoon(900)
            return
        }
        done = true
        handler.removeCallbacks(timeout)
        session?.cancel()
        session = null

        val command = VoiceCommand.parse(text, Prefs.voiceWakeWord)
        com.aitv.launcher.App.log("小智：$text → $command")

        // 本地规则只落到「按名字开应用」这种低置信结果时，再让设置里配置的大模型理解一次
        if (command is VoiceCommand.OpenApp && AiIntentResolver.available(this)) {
            state("小智在想…")
            val fallback = command
            aiTimeout = Runnable {
                if (!aiAnswered) {
                    aiAnswered = true
                    com.aitv.launcher.App.log("大模型超时，退回本地规则")
                    runCommand(fallback)
                }
            }
            aiTimeout?.let { handler.postDelayed(it, AI_TIMEOUT) }
            AiIntentResolver.resolve(this, text) { resolved ->
                runOnUiThread {
                    if (aiAnswered) return@runOnUiThread
                    aiAnswered = true
                    aiTimeout?.let { handler.removeCallbacks(it) }
                    runCommand(resolved ?: fallback)
                }
            }
            return
        }
        runCommand(command)
    }

    private fun runCommand(command: VoiceCommand) {
        val reply = VoiceExecutor.execute(this, command)
        state(reply)
        com.aitv.launcher.App.log("小智回答：$reply")
        Speaker.speak(reply)
        finishSoon(2600)
    }

    private fun state(text: String) {
        binding.voiceState.text = text
    }

    private fun finishSoon(delayMs: Long) {
        handler.postDelayed({
            if (!isFinishing) finish()
        }, delayMs)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            done = true
            handler.removeCallbacks(timeout)
            finish()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        session?.cancel()
        session = null
        WakeService.resumeListening()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TEXT = "voice_text"
        private const val LISTEN_TIMEOUT = 8000L
        /** 等大模型最多这么久，超时就按本地规则执行，避免面板一直挂着 */
        private const val AI_TIMEOUT = 6000L

        fun open(context: Context) {
            val intent = Intent(context, VoiceActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
            )
            context.startActivity(intent)
        }

        /** 调试用：把一段文本当成识别结果直接执行 */
        fun openWithText(context: Context, text: String) {
            val intent = Intent(context, VoiceActivity::class.java)
                .putExtra(EXTRA_TEXT, text)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            context.startActivity(intent)
        }
    }
}
