package com.aitv.launcher.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.aitv.launcher.App
import com.aitv.launcher.Prefs
import com.aitv.launcher.lock.LockState
import com.aitv.launcher.ui.MainActivity
import com.aitv.launcher.ui.VoiceActivity

/**
 * 小智的耳朵：前台服务常驻监听唤醒词，听到「小智」就把语音面板拉到最前面。
 *
 * 识别引擎可选：系统语音识别（多数电视自带）或云端识别（OpenAI 兼容接口）。
 * 唤醒词只在本机判断，命中后才开面板，不把整段环境声一直往云端传。
 */
class WakeService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var session: AsrSession? = null
    private var paused = false
    private var lastWakeAt = 0L
    private var wakeLock: PowerManager.WakeLock? = null
    private var errorCount = 0

    override fun onCreate() {
        super.onCreate()
        instance = this
        startForeground(NOTIFICATION_ID, buildNotification())
        acquireWakeLock()
        registerDebugTrigger()
        main.postDelayed({ listen() }, 500)
    }

    /** 调试入口：adb 发广播即可模拟一次唤醒，不用真人喊 */
    private fun registerDebugTrigger() {
        runCatching {
            registerReceiver(object : android.content.BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    App.log("小智：调试唤醒触发")
                    trigger()
                }
            }, android.content.IntentFilter(ACTION_DEBUG_WAKE))
        }.onFailure { App.logWarn("注册调试唤醒失败", it) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (session == null && !paused) main.postDelayed({ listen() }, 200)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun listen() {
        if (paused) return
        if (session != null) return
        if (!Prefs.voiceWakeEnabled) {
            stopSelf()
            return
        }
        if (!hasMicPermission(this)) {
            notifyState("没有麦克风权限，小智听不到你说话")
            return
        }
        val engine = AsrEngine.create(this, VoiceCommand.wakeGrammar(Prefs.voiceWakeWord))
        if (!engine.isAvailable()) {
            if (engine is VoskAsrEngine) {
                // 首次装机会把离线模型拷到私有目录，拷完自动接着听
                VoskModel.prepare(this)
                notifyState("小智正在准备离线语音，稍等一下")
                main.postDelayed({
                    if (!paused && Prefs.voiceWakeEnabled) listen()
                }, 4000)
            } else {
                notifyState("云端识别未配置，去设置里填地址和 Key")
            }
            return
        }
        session?.cancel()
        session = engine.open(
            AsrListener(
                onPartial = { text ->
                    logHeard("partial", text)
                },
                onPartialRaw = { text ->
                    checkWake(text, final = false)
                },
                onSpeechStart = {
                    logHeard("voice-start", "-")
                },
                onFinal = { text ->
                    errorCount = 0
                    logHeard("final", text)
                    checkWake(text, final = true)
                },
                onError = { message ->
                    errorCount++
                    if (errorCount == 1) App.log("小智监听异常：$message")
                    // 连续失败时退避重开，避免死循环占满 CPU
                    main.postDelayed({
                        if (!paused && Prefs.voiceWakeEnabled) {
                            session?.cancel()
                            session = null
                            listen()
                        }
                    }, if (errorCount > 3) 5000 else 1200)
                }
            )
        ).also { it.start() }
        notifyState("小智在听，说「${Prefs.voiceWakeWord}」唤醒")
    }

    private fun checkWake(text: String, final: Boolean) {
        if (text.isBlank()) return
        if (!VoiceCommand.containsWake(text, Prefs.voiceWakeWord)) return
        trigger()
    }

    private fun trigger() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastWakeAt < WAKE_COOLDOWN) {
            App.log("小智：冷却中，忽略")
            return
        }
        lastWakeAt = now
        App.log("小智：命中唤醒词，开始拉起面板")
        if (LockState.locked) {
            App.log("锁屏状态下忽略小智唤醒")
            return
        }
        pause()
        Speaker.beep()
        val intent = Intent(this, VoiceActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
        )
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        val pending = PendingIntent.getActivity(this, 1002, intent, flags)

        // TCL 固件会拦「后台应用直接 startActivity」，所以三条路都走一遍：
        // 1) PendingIntent 由系统代发；2) 普通 startActivity；3) 全屏通知（系统代拉起）。
        runCatching { pending.send() }
            .onSuccess { App.log("小智：PendingIntent 已发送") }
            .onFailure { App.logWarn("小智：PendingIntent 发送失败", it) }
        try {
            startActivity(intent)
            App.log("小智：已请求拉起语音面板")
        } catch (t: Throwable) {
            App.logWarn("小智面板拉不起来", t)
        }
        showFullScreenNotification(pending)
    }

    /** 全屏通知：通知系统替我们在后台拉起语音面板（绕过第三方后台启动限制） */
    private fun showFullScreenNotification(pending: PendingIntent) {
        runCatching {
            val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                manager.getNotificationChannel(CHANNEL_FULL) == null
            ) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_FULL, "小智唤醒", NotificationManager.IMPORTANCE_HIGH).apply {
                        setShowBadge(false)
                        lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    }
                )
            }
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(this, CHANNEL_FULL)
            } else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
            val n = builder
                .setContentTitle("小智在呢")
                .setContentText("请说指令")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(pending)
                .setFullScreenIntent(pending, true)
                .setAutoCancel(true)
                .setPriority(Notification.PRIORITY_HIGH)
                .build()
            manager.notify(FULL_NOTIFICATION_ID, n)
            App.log("小智：全屏通知已发出")
            main.postDelayed({ runCatching { manager.cancel(FULL_NOTIFICATION_ID) } }, 4000)
        }.onFailure { App.logWarn("小智：全屏通知失败", it) }
    }

    private fun pause() {
        paused = true
        session?.cancel()
        session = null
    }

    private fun resume() {
        if (!Prefs.voiceWakeEnabled) return
        paused = false
        main.postDelayed({
            if (!paused && Prefs.voiceWakeEnabled && session == null) listen()
        }, 400)
    }

    private fun acquireWakeLock() {
        if (wakeLock != null) return
        wakeLock = runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mytv:voice").apply {
                setReferenceCounted(false)
                acquire(12 * 60 * 60 * 1000L)
            }
        }.getOrNull()
    }

    private fun buildNotification(stateText: String = "说「${Prefs.voiceWakeWord}」唤醒"): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "小智语音", NotificationManager.IMPORTANCE_MIN).apply {
                        description = "小智常驻监听唤醒词时显示"
                        setShowBadge(false)
                    }
                )
            }
        }
        val pending = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            pendingFlag()
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("小智在听")
            .setContentText(stateText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pending)
            .setOngoing(true)
            .setPriority(Notification.PRIORITY_MIN)
            .build()
    }

    private fun pendingFlag(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE
        else PendingIntent.FLAG_UPDATE_CURRENT

    private fun notifyState(text: String) {
        runCatching {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(text))
            App.log("小智：$text")
        }
    }

    /** 排查用：把听到的内容写到外部目录，方便 adb 拉取（只有 wake_log.on 存在时才写） */
    private fun logHeard(kind: String, text: String) {
        if (text.isBlank()) return
        runCatching {
            val dir = getExternalFilesDir(null) ?: return
            if (!java.io.File(dir, "wake_log.on").exists()) return
            val f = java.io.File(dir, "wake_log.txt")
            val line = "${android.text.format.DateFormat.format("HH:mm:ss.SSS", System.currentTimeMillis())} $kind $text\n"
            f.appendText(line)
            if (f.length() > 20_000) {
                val keep = f.readLines().takeLast(80)
                f.writeText(keep.joinToString("\n", postfix = "\n"))
            }
        }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        session?.cancel()
        session = null
        runCatching { wakeLock?.release() }
        wakeLock = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.aitv.launcher.voice.START"
        const val ACTION_STOP = "com.aitv.launcher.voice.STOP"
        const val ACTION_DEBUG_WAKE = "com.aitv.launcher.voice.DEBUG_WAKE"
        private const val CHANNEL_ID = "mytv_voice"
        private const val CHANNEL_FULL = "mytv_voice_full"
        private const val NOTIFICATION_ID = 4310
        private const val FULL_NOTIFICATION_ID = 4311
        private const val WAKE_COOLDOWN = 2500L

        @Volatile
        private var instance: WakeService? = null

        fun isRunning(): Boolean = instance != null

        fun start(ctx: Context) {
            if (!Prefs.voiceWakeEnabled) return
            val intent = Intent(ctx, WakeService::class.java).setAction(ACTION_START)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(intent)
                else ctx.startService(intent)
            } catch (t: Throwable) {
                App.logWarn("小智服务启动失败", t)
            }
        }

        fun stop(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, WakeService::class.java))
            } catch (t: Throwable) {
                App.logWarn("小智服务停止失败", t)
            }
        }

        /** 语音面板要用麦克风，先把常驻监听让开 */
        fun pauseListening() {
            instance?.pause()
        }

        /** 面板关掉后把麦克风交还给常驻监听 */
        fun resumeListening() {
            instance?.resume()
        }
    }
}