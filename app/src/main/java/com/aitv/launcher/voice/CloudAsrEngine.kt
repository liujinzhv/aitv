package com.aitv.launcher.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import com.aitv.launcher.Prefs
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 云端识别：本地做静音切句，只把「有人说话」的那一段编成 WAV，
 * 发到 OpenAI 兼容的 /audio/transcriptions 接口（whisper-1 / SenseVoice 之类）。
 * 复用设置里的服务地址与 Key，模型名单独配置。
 */
class CloudAsrEngine(private val ctx: android.content.Context) : AsrEngine {

    override fun isAvailable(): Boolean =
        Prefs.aiBaseUrl.isNotBlank() && Prefs.aiApiKey.isNotBlank() && Prefs.voiceAsrModel.isNotBlank()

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
                name = "cloud-asr"
                isDaemon = true
                start()
            }
        }

        override fun stop() {
            stopped = true
            // 打断阻塞中的 read，让录音线程自己收尾释放麦克风
            runCatching { record?.stop() }
            thread?.join(250)
            thread = null
            releaseRecorder()
        }

        override fun cancel() = stop()

        @SuppressLint("MissingPermission")
        private fun loop() {
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val bufSize = max(minBuf, sampleRate / 2)
            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC, sampleRate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize * 2
                )
            } catch (t: Throwable) {
                listener.onError("麦克风打不开")
                return
            }
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                listener.onError("麦克风初始化失败")
                recorder.release()
                return
            }
            record = recorder
            runCatching { recorder.startRecording() }

            val chunk = ShortArray(1600) // 100ms
            val preRoll = ArrayDeque<ShortArray>()
            var capture: ByteArrayOutputStream? = null
            var silentFrames = 0
            var loudFrames = 0
            var noiseFloor = 180.0
            var capturedFrames = 0

            try {
                while (!stopped) {
                    val n = recorder.read(chunk, 0, chunk.size)
                    if (n <= 0) {
                        if (n == AudioRecord.ERROR_INVALID_OPERATION || n == AudioRecord.ERROR_DEAD_OBJECT) break
                        continue
                    }
                    val piece = chunk.copyOf(n)
                    val rms = rms(piece)

                    if (capture == null) {
                        // 静音期：持续校准环境噪声
                        if (rms < noiseFloor * 1.6) {
                            noiseFloor = noiseFloor * 0.95 + rms * 0.05
                        }
                        preRoll.addLast(piece)
                        if (preRoll.size > 4) preRoll.removeFirst()
                        val threshold = max(420.0, noiseFloor * 2.6)
                        if (rms > threshold) {
                            loudFrames++
                            if (loudFrames >= 2) {
                                // 有人开口：把前 400ms 一起带上，避免吃掉第一个字
                                val out = ByteArrayOutputStream()
                                for (p in preRoll) out.write(pcmBytes(p))
                                capture = out
                                capturedFrames = preRoll.size
                                silentFrames = 0
                                preRoll.clear()
                                main.post { listener.onSpeechStart() }
                            }
                        } else {
                            loudFrames = 0
                        }
                        continue
                    }

                    val out = capture ?: continue
                    out.write(pcmBytes(piece))
                    capturedFrames++
                    // 结尾静音 / 超长强制切句
                    if (rms < max(360.0, noiseFloor * 2.2)) silentFrames++ else silentFrames = 0
                    if (silentFrames >= 7 || capturedFrames >= 80) {
                        val data = out.toByteArray()
                        capture = null
                        loudFrames = 0
                        silentFrames = 0
                        capturedFrames = 0
                        if (data.size > sampleRate / 2) {
                            recognize(data, sampleRate)
                        }
                    }
                }
            } catch (t: Throwable) {
                listener.onError("录音中断：${t.javaClass.simpleName}")
            } finally {
                runCatching { recorder.stop() }
                recorder.release()
                record = null
            }
        }

        private fun recognize(pcm: ByteArray, sampleRate: Int) {
            Thread {
                val text = CloudAsr.transcribe(pcm, sampleRate)
                if (text.isNotBlank()) main.post { listener.onFinal(text) }
            }.apply { isDaemon = true }.start()
        }

        private fun releaseRecorder() {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            record = null
        }
    }

    private fun rms(data: ShortArray): Double {
        if (data.isEmpty()) return 0.0
        var sum = 0.0
        for (v in data) sum += v.toDouble() * v
        return sqrt(sum / data.size)
    }

    private fun pcmBytes(data: ShortArray): ByteArray {
        val out = ByteArray(data.size * 2)
        for (i in data.indices) {
            val v = data[i].toInt()
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }
}

/** 一次性的云端转写：给常驻监听和语音面板共用 */
object CloudAsr {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    fun endpoint(): String {
        val base = Prefs.aiBaseUrl.trim().trimEnd('/')
        if (base.isBlank()) return ""
        return when {
            base.endsWith("/audio/transcriptions") -> base
            base.endsWith("/v1") -> "$base/audio/transcriptions"
            else -> "$base/v1/audio/transcriptions"
        }
    }

    fun transcribe(pcm16: ByteArray, sampleRate: Int): String {
        val url = endpoint()
        if (url.isBlank() || Prefs.aiApiKey.isBlank()) return ""

        val wav = wrapWav(pcm16, sampleRate)
        val temp = File.createTempFile("mytv-voice-", ".wav", com.aitv.launcher.App.ctx.cacheDir)
        return try {
            temp.writeBytes(wav)
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("model", Prefs.voiceAsrModel.ifBlank { "whisper-1" })
                .addFormDataPart("language", "zh")
                .addFormDataPart("response_format", "json")
                .addFormDataPart("file", temp.name, temp.asRequestBody("audio/wav".toMediaType()))
                .build()
            val request = Request.Builder()
                .url(url)
                .addHeader("Authorization", "Bearer " + Prefs.aiApiKey)
                .post(body)
                .build()
            client.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) return ""
                runCatching { JSONObject(raw).optString("text") }.getOrDefault("").trim()
            }
        } catch (t: Throwable) {
            ""
        } finally {
            runCatching { temp.delete() }
        }
    }

    private fun wrapWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val dataLen = pcm.size
        val totalLen = dataLen + 36
        fun le32(v: Int) = byteArrayOf(
            (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
            ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte()
        )
        fun le16(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())
        out.write("RIFF".toByteArray())
        out.write(le32(totalLen))
        out.write("WAVEfmt ".toByteArray())
        out.write(le32(16))
        out.write(le16(1))
        out.write(le16(1))
        out.write(le32(sampleRate))
        out.write(le32(sampleRate * 2))
        out.write(le16(2))
        out.write(le16(16))
        out.write("data".toByteArray())
        out.write(le32(dataLen))
        out.write(pcm)
        return out.toByteArray()
    }
}