package com.aitv.launcher.voice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import com.aitv.launcher.App
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * 离线识别：Vosk 小模型（中文），模型随 APK 打包，装机后拷到私有目录。
 *
 * 为什么需要它：这台 TCL 电视没有注册 android.speech.RecognitionService，
 * 系统识别根本不可用；云端识别又要用户自己配地址和 Key。
 * 离线引擎不联网、不用 Key，电视开机就能听。
 */
class VoskAsrEngine(private val ctx: Context, private val grammar: String? = null) : AsrEngine {

    override fun isAvailable(): Boolean = VoskModel.ready(ctx) != null

    override fun open(listener: AsrListener): AsrSession = Session(listener)

    private inner class Session(private val listener: AsrListener) : AsrSession {

        private val main = Handler(Looper.getMainLooper())
        private var thread: Thread? = null
        private var record: AudioRecord? = null

        @Volatile
        private var stopped = false

        override fun start() {
            if (thread != null) return
            stopped = false
            thread = Thread { loop() }.apply {
                name = "vosk-asr"
                isDaemon = true
                start()
            }
        }

        override fun stop() {
            stopped = true
            runCatching { record?.stop() }
            thread?.join(300)
            thread = null
            releaseRecorder()
        }

        override fun cancel() = stop()

        @android.annotation.SuppressLint("MissingPermission")
        private fun loop() {
            val sampleRate = 16000
            val dir = VoskModel.ready(ctx)
            if (dir == null) {
                main.post { listener.onError("离线语音模型还没准备好") }
                return
            }
            val model = try {
                VoskModel.model(dir)
            } catch (t: Throwable) {
                main.post { listener.onError("离线语音模型加载失败") }
                return
            }
            // 只监听唤醒词时用一个限定词表的识别器：解码空间从几万词缩到十几个词，
            // 在这台低主频电视上能省下大量算力，唤醒也更跟手。失败则退回全量识别。
            val recognizer = try {
                if (grammar != null) Recognizer(model, sampleRate.toFloat(), grammar)
                else Recognizer(model, sampleRate.toFloat())
            } catch (t: Throwable) {
                try {
                    Recognizer(model, sampleRate.toFloat())
                } catch (t2: Throwable) {
                    main.post { listener.onError("离线识别初始化失败") }
                    return
                }
            }

            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val bufSize = max(minBuf, sampleRate / 2)
            // 这台 TCL 电视固件只对语音通道放行麦克风数据：
            // AudioSource.MIC / DEFAULT 读到的是近乎静音的空流（实测 rms≈27），
            // VOICE_COMMUNICATION / VOICE_RECOGNITION 才能拿到真实声音。
            val recorder = openRecorder(sampleRate, bufSize) ?: run {
                main.post { listener.onError("麦克风打不开") }
                recognizer.close()
                return
            }
            val srcName = sourceName(recorder.audioSource)
            record = recorder
            runCatching { recorder.startRecording() }

            val chunk = ShortArray(3200) // 200ms
            val pcm = ByteArray(chunk.size * 2)
            App.log("小智识别启动 grammar=${if (grammar == null) "全量" else grammar}")
            var speaking = false
            var silentTicks = 0
            var levelTick = 0
            var skipped = 0
            val extDir = ctx.getExternalFilesDir(null)
            val levelOn = java.io.File(extDir ?: ctx.cacheDir, "mic_level.on")
            val levelLog = java.io.File(extDir ?: ctx.cacheDir, "mic_level.txt")
            runCatching {
                levelLog.appendText(
                    "loop-start src=$srcName ext=$extDir state=${recorder.state} buf=$bufSize\n"
                )
            }
            Thread {
                repeat(20) {
                    Thread.sleep(1000)
                    runCatching { levelLog.appendText("heartbeat $it skipped=$skipped\n") }
                }
            }.apply { isDaemon = true }.start()

            try {
                while (!stopped) {
                    val n = recorder.read(chunk, 0, chunk.size)
                    if (n <= 0) {
                        if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_DEAD_OBJECT) break
                        continue
                    }
                    val rms = rms(chunk, n)
                    if (!speaking) noiseFloor = noiseFloor * 0.9 + rms * 0.1
                    val gate = max(120.0, min(600.0, noiseFloor * 2.0 + 30.0))

                    // 限定词表时单块解码只要几毫秒，没必要为了省算力丢静音，
                    // 反而会把小声的「小智」当成噪声丢掉，唤醒就慢半拍
                    if (grammar == null && !speaking && rms <= gate) {
                        skipped++
                        // 隔约 4 秒补喂一块，免得识别器长时间没有输入、开口第一字丢掉
                        if (skipped % 20 != 0) continue
                    }

                    if (levelOn.exists() && (levelTick % 5 == 0)) {
                        runCatching { levelLog.appendText("n=$n rms=${rms.toInt()}\n") }
                        if (levelLog.length() > 8000) runCatching { levelLog.writeText("") }
                    }
                    levelTick++

                    val bytes = pcmBytes(chunk, n, pcm)

                    var finalText = ""
                    if (recognizer.acceptWaveForm(bytes, bytes.size)) {
                        finalText = textOf(recognizer.finalResult)
                    } else {
                        val rawPartial = runCatching { recognizer.partialResult }.getOrDefault("")
                        val partial = textOf(rawPartial, "partial")
                        if (levelOn.exists() && (levelTick % 3 == 0)) {
                            runCatching { levelLog.appendText("raw=$rawPartial\n") }
                        }
                        if (partial.isNotBlank()) {
                            val snapshot = partial
                            // 先在录音线程上判唤醒，不排队等主线程
                            listener.onPartialRaw(snapshot)
                            main.post { listener.onPartial(snapshot) }
                        }
                    }

                    if (rms > gate) {
                        if (!speaking) {
                            speaking = true
                            main.post { listener.onSpeechStart() }
                        }
                        silentTicks = 0
                    } else if (speaking) {
                        silentTicks++
                        if (silentTicks >= 5) { // 约 1 秒静音，收句
                            speaking = false
                            silentTicks = 0
                            val tail = textOf(recognizer.finalResult)
                            if (tail.isNotBlank()) {
                                main.post { listener.onFinal(tail) }
                            }
                        }
                    }

                    if (finalText.isNotBlank()) {
                        main.post { listener.onFinal(finalText) }
                    }
                }
            } catch (t: Throwable) {
                App.logWarn("小智录音中断 src=$srcName", t)
                main.post { listener.onError("录音中断：${t.javaClass.simpleName}") }
            } finally {
                App.log("小智录音循环结束 src=$srcName stopped=$stopped")
                runCatching { recorder.stop() }
                recorder.release()
                record = null
                runCatching { recognizer.close() }
            }
        }

        private var noiseFloor = 60.0

        private fun openRecorder(sampleRate: Int, bufSize: Int): AudioRecord? {
            val sources = intArrayOf(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC
            )
            for (src in sources) {
                var r: AudioRecord? = null
                try {
                    r = AudioRecord(
                        src, sampleRate,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize * 2
                    )
                } catch (t: Throwable) {
                    r = null
                }
                if (r != null && r.state == AudioRecord.STATE_INITIALIZED) return r
                runCatching { r?.release() }
            }
            return null
        }

        private fun sourceName(src: Int): String = when (src) {
            MediaRecorder.AudioSource.VOICE_COMMUNICATION -> "VOICE_COMMUNICATION"
            MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION"
            MediaRecorder.AudioSource.MIC -> "MIC"
            else -> "src$src"
        }

        private fun textOf(json: String?, key: String = "text"): String {
            if (json.isNullOrBlank()) return ""
            return runCatching { JSONObject(json).optString(key) }.getOrDefault("").trim()
        }

        private fun releaseRecorder() {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            record = null
        }
    }

    private fun rms(data: ShortArray, n: Int): Double {
        if (n <= 0) return 0.0
        var sum = 0.0
        for (i in 0 until n) sum += data[i].toDouble() * data[i]
        return Math.sqrt(sum / n)
    }

    private fun pcmBytes(data: ShortArray, n: Int, out: ByteArray): ByteArray {
        for (i in 0 until n) {
            val v = data[i].toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }
}

/** 模型文件的落地与缓存 */
object VoskModel {

    private const val ASSET_DIR = "vosk-cn"
    private const val MARKER = ".ready"
    private const val MODEL_VERSION = "cn-0.22"

    @Volatile
    private var cached: Model? = null

    @Volatile
    private var copying = false

    private fun modelDir(ctx: Context): File =
        File(File(ctx.filesDir, "vosk"), MODEL_VERSION)

    /** 模型是否已经拷好；没拷好就后台开始拷，返回 null */
    fun ready(ctx: Context): File? {
        val dir = modelDir(ctx)
        if (File(dir, MARKER).exists() && File(dir, "am/final.mdl").exists()) return dir
        prepare(ctx)
        return null
    }

    fun model(dir: File): Model {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val m = Model(dir.absolutePath)
            cached = m
            return m
        }
    }

    /** 把 assets 里的模型拷到私有目录，只在第一次或版本变化时执行 */
    fun prepare(ctx: Context) {
        if (copying) return
        val dir = modelDir(ctx)
        if (File(dir, MARKER).exists() && File(dir, "am/final.mdl").exists()) return
        copying = true
        Thread {
            try {
                copyAssets(ctx, ASSET_DIR, dir)
                File(dir, MARKER).writeText("ok")
                App.log("小智：离线语音模型已就绪 ${dir.absolutePath}")
            } catch (t: Throwable) {
                App.logWarn("小智：离线语音模型解压失败", t)
            } finally {
                copying = false
            }
        }.apply { isDaemon = true; name = "vosk-copy" }.start()
    }

    private fun copyAssets(ctx: Context, assetPath: String, destDir: File) {
        val assets = ctx.assets
        val children = assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            destDir.parentFile?.mkdirs()
            destDir.writeBytes(assets.open(assetPath).use { it.readBytes() })
            return
        }
        destDir.mkdirs()
        for (name in children) {
            val childAsset = "$assetPath/$name"
            val childDest = File(destDir, name)
            val grandChildren = assets.list(childAsset).orEmpty()
            if (grandChildren.isEmpty()) {
                childDest.parentFile?.mkdirs()
                assets.open(childAsset).use { input ->
                    childDest.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                }
            } else {
                copyAssets(ctx, childAsset, childDest)
            }
        }
    }
}
