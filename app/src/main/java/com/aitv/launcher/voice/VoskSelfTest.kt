package com.aitv.launcher.voice

import android.content.Context
import android.os.SystemClock
import com.aitv.launcher.App
import org.json.JSONObject
import org.vosk.Recognizer
import java.io.File

/**
 * 离线识别自检：把一段 16k 单声道 16bit 的 WAV 直接喂给识别器，
 * 结果写到同目录的 asr_test.txt。只在调试时放文件触发，正常使用不会走这里。
 */
object VoskSelfTest {

    /** 排查麦克风：放了 mic_dump.on 就录 6 秒到 mic_dump.wav，并写一份音量统计 */
    fun recordIfRequested(ctx: Context) {
        val dir = ctx.getExternalFilesDir(null) ?: return
        val flag = File(dir, "mic_dump.on")
        if (!flag.exists()) return
        flag.delete()
        Thread {
            val out = File(dir, "mic_dump.wav")
            val stat = File(dir, "mic_dump.txt")
            val sb = StringBuilder()
            val sources = listOf(
                android.media.MediaRecorder.AudioSource.MIC to "MIC",
                android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION",
                android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION to "VOICE_COMMUNICATION",
                android.media.MediaRecorder.AudioSource.DEFAULT to "DEFAULT"
            )
            var bestBytes: ByteArray? = null
            var bestRms = -1.0
            for ((src, name) in sources) {
                try {
                    val sampleRate = 16000
                    val minBuf = android.media.AudioRecord.getMinBufferSize(
                        sampleRate,
                        android.media.AudioFormat.CHANNEL_IN_MONO,
                        android.media.AudioFormat.ENCODING_PCM_16BIT
                    )
                    val rec = android.media.AudioRecord(
                        src, sampleRate,
                        android.media.AudioFormat.CHANNEL_IN_MONO,
                        android.media.AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, 6400) * 2
                    )
                    sb.append("$name state=").append(rec.state).append('\n')
                    if (rec.state != android.media.AudioRecord.STATE_INITIALIZED) {
                        rec.release()
                        continue
                    }
                    rec.startRecording()
                    val chunk = ShortArray(3200)
                    val pcm = java.io.ByteArrayOutputStream()
                    var maxRms = 0.0
                    var sumRms = 0.0
                    var ticks = 0
                    val end = System.currentTimeMillis() + 4000
                    while (System.currentTimeMillis() < end) {
                        val n = rec.read(chunk, 0, chunk.size)
                        if (n <= 0) { sb.append("$name read=").append(n).append('\n'); continue }
                        var s = 0.0
                        for (i in 0 until n) s += chunk[i].toDouble() * chunk[i]
                        val rms = Math.sqrt(s / n)
                        maxRms = maxOf(maxRms, rms)
                        sumRms += rms
                        ticks++
                        for (i in 0 until n) {
                            val v = chunk[i].toInt()
                            pcm.write(v and 0xFF)
                            pcm.write((v shr 8) and 0xFF)
                        }
                    }
                    rec.stop()
                    rec.release()
                    sb.append("$name ticks=").append(ticks)
                        .append(" avgRms=").append(if (ticks > 0) String.format("%.1f", sumRms / ticks) else "0")
                        .append(" maxRms=").append(String.format("%.1f", maxRms)).append('\n')
                    val avg = if (ticks > 0) sumRms / ticks else 0.0
                    if (avg > bestRms) {
                        bestRms = avg
                        bestBytes = pcm.toByteArray()
                    }
                } catch (t: Throwable) {
                    sb.append("$name ERROR ").append(t).append('\n')
                }
            }
            bestBytes?.let { writeWav(out, it, 16000) }
            sb.append("bytes=").append(bestBytes?.size ?: 0).append('\n')
            stat.writeText(sb.toString())
        }.apply { isDaemon = true; name = "mic-dump" }.start()
    }

    private fun writeWav(file: File, pcm: ByteArray, sampleRate: Int) {
        val out = java.io.ByteArrayOutputStream()
        fun le32(v: Int) = byteArrayOf(
            (v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte(),
            ((v shr 16) and 0xFF).toByte(), ((v shr 24) and 0xFF).toByte()
        )
        fun le16(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())
        out.write("RIFF".toByteArray())
        out.write(le32(pcm.size + 36))
        out.write("WAVEfmt ".toByteArray())
        out.write(le32(16)); out.write(le16(1)); out.write(le16(1))
        out.write(le32(sampleRate)); out.write(le32(sampleRate * 2))
        out.write(le16(2)); out.write(le16(16))
        out.write("data".toByteArray()); out.write(le32(pcm.size))
        out.write(pcm)
        file.writeBytes(out.toByteArray())
    }

    /** 外部目录放了 probe.wav 就依次用「全量 / 单词语法 / 多词语法」三种识别器跑同一段音频，
     *  把文本和耗时写到 probe.txt，用来确认限定词表在这台机器上到底能不能用、快多少 */
    fun probeIfRequested(ctx: Context) {
        val dir = ctx.getExternalFilesDir(null) ?: return
        val wav = File(dir, "probe.wav")
        if (!wav.exists()) return
        val out = File(dir, "probe.txt")
        Thread {
            val sb = StringBuilder()
            val grams = listOf<String?>(
                null,
                "[\"小智\"]",
                "[\"小智\",\"小志\",\"角质\",\"你好\"]"
            )
            for (g in grams) {
                val t0 = SystemClock.elapsedRealtime()
                val txt = try {
                    recognizeWith(ctx, wav, g)
                } catch (t: Throwable) {
                    "ERROR ${t.javaClass.simpleName}: ${t.message}"
                }
                sb.append("grammar=$g cost=${SystemClock.elapsedRealtime() - t0}ms text=[$txt]\n")
            }
            out.writeText(sb.toString())
            App.log("grammar 探测完成")
            wav.delete()
        }.apply { isDaemon = true; name = "vosk-probe" }.start()
    }

    private fun recognizeWith(ctx: Context, wav: File, grammar: String?): String {
        val dir = VoskModel.ready(ctx) ?: return "MODEL_NOT_READY"
        val model = VoskModel.model(dir)
        val bytes = wav.readBytes()
        val pcm = if (bytes.size > 44) bytes.copyOfRange(44, bytes.size) else bytes
        val text = StringBuilder()
        val rec = if (grammar == null) Recognizer(model, 16000.0f)
        else Recognizer(model, 16000.0f, grammar)
        rec.use {
            var offset = 0
            val step = 3200
            while (offset < pcm.size) {
                val end = minOf(offset + step, pcm.size)
                val chunk = pcm.copyOfRange(offset, end)
                if (rec.acceptWaveForm(chunk, chunk.size)) {
                    val t = runCatching { JSONObject(rec.finalResult).optString("text") }.getOrDefault("")
                    if (t.isNotBlank()) text.append(t).append(' ')
                } else {
                    val p = runCatching { JSONObject(rec.partialResult).optString("partial") }.getOrDefault("")
                    if (p.isNotBlank()) text.append(p).append(' ')
                }
                offset = end
            }
            val tail = runCatching { JSONObject(rec.finalResult).optString("text") }.getOrDefault("")
            if (tail.isNotBlank()) text.append(tail)
        }
        return text.toString().trim()
    }

    fun runIfRequested(ctx: Context) {
        val dir = ctx.getExternalFilesDir(null) ?: return
        val wav = File(dir, "asr_test.wav")
        if (!wav.exists()) return
        val out = File(dir, "asr_test.txt")
        Thread {
            val result = try {
                recognize(ctx, wav)
            } catch (t: Throwable) {
                "ERROR ${t.javaClass.simpleName}: ${t.message}"
            }
            out.writeText(result)
            App.log("小智自检结果：$result")
            wav.delete()
        }.apply { isDaemon = true; name = "vosk-selftest" }.start()
    }

    fun recognize(ctx: Context, wav: File): String {
        val dir = VoskModel.ready(ctx) ?: return "MODEL_NOT_READY"
        val model = VoskModel.model(dir)
        val bytes = wav.readBytes()
        // 跳过 44 字节 WAV 头
        val pcm = if (bytes.size > 44) bytes.copyOfRange(44, bytes.size) else bytes
        val text = StringBuilder()
        Recognizer(model, 16000.0f).use { rec ->
            var offset = 0
            val step = 3200
            while (offset < pcm.size) {
                val end = minOf(offset + step, pcm.size)
                val chunk = pcm.copyOfRange(offset, end)
                if (rec.acceptWaveForm(chunk, chunk.size)) {
                    val t = runCatching { JSONObject(rec.finalResult).optString("text") }.getOrDefault("")
                    if (t.isNotBlank()) text.append(t).append(' ')
                }
                offset = end
            }
            val tail = runCatching { JSONObject(rec.finalResult).optString("text") }.getOrDefault("")
            if (tail.isNotBlank()) text.append(tail)
        }
        return text.toString().trim()
    }
}

